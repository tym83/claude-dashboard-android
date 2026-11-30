package io.github.tym83.claudedash

import android.content.Context
import android.net.Uri
import android.os.Build
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URL

/** Where the dashboard lives and the token this phone got when it was paired. */
class Pairing(context: Context) {
    private val prefs = context.getSharedPreferences("pairing", Context.MODE_PRIVATE)

    var url: String?
        get() = prefs.getString("url", null)
        set(value) = prefs.edit().putString("url", value).apply()

    var token: String?
        get() = prefs.getString("token", null)
        set(value) = prefs.edit().putString("token", value).apply()

    var lastEvent: Long
        get() = prefs.getLong("lastEvent", 0)
        set(value) = prefs.edit().putLong("lastEvent", value).apply()

    val paired: Boolean get() = url != null && token != null

    fun clear() = prefs.edit().clear().apply()

    data class Link(val url: String, val code: String)

    companion object {
        /** Parses `claudedash://pair?url=http://100.x.y.z:7733&code=...`. */
        fun parse(text: String): Link? {
            val uri = Uri.parse(text.trim())
            if (uri.scheme != "claudedash" || uri.host != "pair") return null
            val url = uri.getQueryParameter("url")?.trimEnd('/') ?: return null
            val code = uri.getQueryParameter("code") ?: return null
            return Link(url, code)
        }

        /**
         * True when the URL points into the Tailscale address range 100.64.0.0/10.
         * Debug builds also accept loopback, so the app can be photographed on an
         * emulator against a local fixture (adb reverse).
         */
        fun isTailnet(url: String): Boolean {
            val host = Uri.parse(url).host ?: return false
            if (BuildConfig.DEBUG && host == "127.0.0.1") return true
            if (!Regex("""\d+\.\d+\.\d+\.\d+""").matches(host)) return false
            val addr = InetAddress.getByName(host) as? Inet4Address ?: return false
            val b = addr.address
            return (b[0].toInt() and 0xff) == 100 && (b[1].toInt() and 0xc0) == 64
        }

        /** Exchanges a one-time pairing code for a device token. Runs on a background thread. */
        fun exchange(link: Link): String {
            val conn = URL("${link.url}/api/pair").openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("X-Dashboard", "1")
            val name = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
            conn.outputStream.use {
                it.write(JSONObject().put("code", link.code).put("name", name).toString().toByteArray())
            }
            val ok = conn.responseCode == 200
            val body = (if (ok) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            val json = runCatching { JSONObject(body) }.getOrNull()
            if (!ok) throw IllegalStateException(json?.optString("error") ?: "HTTP ${conn.responseCode}")
            return json?.optString("token")?.takeIf { it.isNotEmpty() }
                ?: throw IllegalStateException("пустой ответ панели")
        }
    }
}
