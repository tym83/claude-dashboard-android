package io.github.tym83.claudedash

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/** Polls the dashboard for finished Claude answers and shows them as notifications. */
class NotifyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val pairing = Pairing(applicationContext)
        val url = pairing.url ?: return@withContext Result.success()
        val token = pairing.token ?: return@withContext Result.success()
        val json = try {
            val conn = URL("$url/api/events?after=${pairing.lastEvent}").openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.setRequestProperty("Authorization", "Bearer $token")
            if (conn.responseCode != 200) return@withContext Result.success()
            JSONObject(conn.inputStream.bufferedReader().readText())
        } catch (e: Exception) {
            return@withContext Result.success() // the Mac is asleep or Tailscale is off; try next time
        }
        val first = pairing.lastEvent == 0L
        val events = json.optJSONArray("events")
        if (!first && events != null) {
            for (i in 0 until events.length()) {
                show(events.getJSONObject(i))
            }
        }
        pairing.lastEvent = maxOf(pairing.lastEvent, json.optLong("last"))
        Result.success()
    }

    private fun show(e: JSONObject) {
        val ctx = applicationContext
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannel(ctx)
        val project = e.optString("project")
        val open = Intent(ctx, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_PROJECT, project)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(
            ctx, e.optLong("id").toInt(), open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = e.optString("text").ifEmpty { "Claude ответил" }
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(e.optString("title").ifEmpty { "Claude" })
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(ctx).notify(e.optLong("id").toInt(), n)
    }

    companion object {
        const val CHANNEL = "answers"
        private const val WORK = "claude-answers"

        fun ensureChannel(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, ctx.getString(R.string.channel_name), NotificationManager.IMPORTANCE_DEFAULT)
                        .apply { description = ctx.getString(R.string.channel_desc) }
                )
            }
        }

        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<NotifyWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun cancel(ctx: Context) = WorkManager.getInstance(ctx).cancelUniqueWork(WORK)
    }
}
