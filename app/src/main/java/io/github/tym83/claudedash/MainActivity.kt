package io.github.tym83.claudedash

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

class MainActivity : ComponentActivity() {

    private lateinit var pairing: Pairing
    private lateinit var root: FrameLayout
    private var web: WebView? = null
    private var pendingScript: String? = null

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        pairing = Pairing(this)
        root = FrameLayout(this)
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goBack()
        })
        if (!handle(intent)) {
            if (pairing.paired) showWeb(null) else showPair(null)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        web?.evaluateJavascript("typeof load === 'function' && load()", null)
    }

    /** Pairing links and notification taps. Returns true when the intent decided what to show. */
    private fun handle(intent: Intent?): Boolean {
        val data = intent?.data
        if (data != null && data.scheme == "claudedash") {
            pairWith(data.toString())
            return true
        }
        if (BuildConfig.DEBUG && intent?.action == ACTION_CHECK_NOW) {
            // Screenshot runs: poll the dashboard now instead of waiting for the 15-minute job.
            androidx.work.WorkManager.getInstance(this)
                .enqueue(androidx.work.OneTimeWorkRequestBuilder<NotifyWorker>().build())
            return false
        }
        if (!pairing.paired) return false
        val page = intent?.getStringExtra(EXTRA_PAGE)
        if (page == "projects" || page == "aeman") {
            run("S.page = '$page'; localStorage.setItem('page', '$page'); if (S.detail) closeDetail(); render(); scrollTo(0, 0)", null)
            return true
        }
        val project = intent?.getStringExtra(EXTRA_PROJECT)
        if (!project.isNullOrEmpty() && Regex("""[\w-]+""").matches(project)) {
            val view = intent.getStringExtra(EXTRA_VIEW)?.takeIf { it == "overview" || it == "chat" } ?: "chat"
            run("openDetail('$project', '$view')", if (view == "overview") "#$project" else "#$project/$view")
            return true
        }
        return false
    }

    /**
     * Runs a script in the loaded page, or loads the page first. Changing only the
     * hash of an already open page does not reopen it, so a notification tap or a
     * link has to call into the page directly.
     */
    private fun run(script: String, fragment: String?) {
        val w = web
        if (w == null) {
            showWeb(fragment)
            if (fragment == null) pendingScript = script
            return
        }
        w.evaluateJavascript(script, null)
    }

    // ------------------------------------------------------------ pairing

    private fun showPair(message: String?) {
        web?.destroy()
        web = null
        root.removeAllViews()
        val box = column()
        box.addView(text(getString(R.string.pair_title), 24f, bold = true))
        box.addView(text(getString(R.string.pair_text), 16f, secondary = true))
        if (message != null) box.addView(text(message, 15f).apply { setTextColor(getColor(R.color.accent)) })
        box.addView(button(getString(R.string.pair_scan), primary = true) { scan() })
        box.addView(button(getString(R.string.pair_paste)) {
            val clip = getSystemService(ClipboardManager::class.java).primaryClip
            pairWith(clip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty())
        })
        root.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    private fun scan() {
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(this, options).startScan()
            .addOnSuccessListener { pairWith(it.rawValue.orEmpty()) }
            .addOnFailureListener { showPair(getString(R.string.pair_failed, it.message ?: "")) }
    }

    private fun pairWith(text: String) {
        val link = Pairing.parse(text)
        if (link == null) return showPair(getString(R.string.pair_bad_link))
        if (!Pairing.isTailnet(link.url)) return showPair(getString(R.string.pair_not_tailnet))
        Thread {
            val result = runCatching { Pairing.exchange(link) }
            runOnUiThread {
                result.onSuccess { token ->
                    pairing.clear()
                    pairing.url = link.url
                    pairing.token = token
                    NotifyWorker.schedule(this)
                    if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    showWeb(null)
                }.onFailure { showPair(getString(R.string.pair_failed, it.message ?: "")) }
            }
        }.start()
    }

    // ------------------------------------------------------------ dashboard

    @SuppressLint("SetJavaScriptEnabled")
    private fun showWeb(fragment: String?) {
        val url = pairing.url ?: return showPair(null)
        val token = pairing.token ?: return showPair(null)
        val cookies = CookieManager.getInstance()
        cookies.setCookie(url, "dash_token=$token; Max-Age=315360000; Path=/; HttpOnly; SameSite=Strict")
        cookies.flush()
        NotifyWorker.schedule(this)
        val view = web ?: WebView(this).also { w ->
            w.settings.javaScriptEnabled = true
            w.settings.domStorageEnabled = true
            w.webViewClient = Client(Uri.parse(url).authority)
            root.removeAllViews()
            root.addView(w, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            web = w
        }
        view.loadUrl(url + "/" + (fragment ?: ""))
    }

    private fun showOffline() {
        web?.destroy()
        web = null
        root.removeAllViews()
        val box = column()
        box.addView(text(getString(R.string.offline_title), 22f, bold = true))
        box.addView(text(getString(R.string.offline_text), 16f, secondary = true))
        box.addView(button(getString(R.string.retry), primary = true) { showWeb(null) })
        box.addView(button(getString(R.string.unpair)) {
            pairing.clear()
            NotifyWorker.cancel(this)
            showPair(null)
        })
        root.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    private fun goBack() {
        val w = web ?: return finish()
        val js = "(function(){var m=document.querySelector('#phone.on');if(m){closePhone();return 1}" +
            "if(typeof S!=='undefined'&&S.detail){closeDetail();return 1}return 0})()"
        w.evaluateJavascript(js) { handled ->
            if (handled != "1") {
                if (w.canGoBack()) w.goBack() else finish()
            }
        }
    }

    private inner class Client(private val authority: String?) : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (request.url.authority == authority) return false
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
            return true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) showOffline()
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame && response.statusCode == 401) {
                pairing.clear()
                NotifyWorker.cancel(this@MainActivity)
                showPair(getString(R.string.unpaired))
            }
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = Unit

        override fun onPageFinished(view: WebView, url: String?) {
            val script = pendingScript ?: return
            pendingScript = null
            // Give the page's own start-up a moment before switching it.
            view.postDelayed({ view.evaluateJavascript(script, null) }, 800)
        }
    }

    // ------------------------------------------------------------ small views

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(28), dp(28), dp(28), dp(28))
    }

    private fun text(s: String, size: Float, bold: Boolean = false, secondary: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(getColor(if (secondary) R.color.ink2 else R.color.ink))
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, 0, 0, dp(14))
    }

    private fun button(label: String, primary: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        if (primary) {
            backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.accent))
            setTextColor(0xFFFFFFFF.toInt())
        }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(8) }
    }

    companion object {
        const val EXTRA_PROJECT = "project"
        const val EXTRA_VIEW = "view"
        const val EXTRA_PAGE = "page"
        const val ACTION_CHECK_NOW = "io.github.tym83.claudedash.CHECK_NOW"
    }
}
