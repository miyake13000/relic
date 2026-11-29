package jp.miyake.relic

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.addCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

/**
 * ゲームを全画面で遊ぶ画面。一覧またはホーム画面のショートカットから開く。
 * 同時に開くゲームは 1 つ（別のゲームを開くと入れ替わる）。
 */
class GameActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_GAME_ID = "game_id"
        private const val STATE_GAME_ID = "state_game_id"
    }

    private val store by lazy { GameStore(this) }
    private lateinit var game: Game
    private lateinit var webView: WebView

    /** addDocumentStartJavaScript で登録したスクリプト（ゲーム・モード変更時に差し替える） */
    private val scriptHandlers = mutableListOf<ScriptHandler>()

    /** DOCUMENT_START_SCRIPT 非対応端末用：ページ読み込み完了時にトップフレームへ流す */
    private var fallbackScript: String? = null

    private var menuOpen = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val loaded = store.get(intent.getStringExtra(EXTRA_GAME_ID))
        if (loaded == null) {
            Toast.makeText(this, "このゲームは登録されていません", Toast.LENGTH_LONG).show()
            openList()
            return
        }
        game = loaded

        if (BuildConfig.DEBUG) {
            // PC の chrome://inspect からページ構造を調べられるようにする
            WebView.setWebContentsDebuggingEnabled(true)
        }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // パンチホール／ノッチ側まで描画する
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)

        webView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        setContentView(webView)
        setupWebView()
        installScripts()
        hideSystemBars()
        updateTaskLabel()

        // 戻るボタン：ゲーム中は誤って終了しないようメニューを出す
        onBackPressedDispatcher.addCallback(this) {
            if (!game.matches(webView.url) && webView.canGoBack()) webView.goBack() else showMenu()
        }

        val restored = savedInstanceState != null &&
            savedInstanceState.getString(STATE_GAME_ID) == game.id &&
            webView.restoreState(savedInstanceState) != null
        if (!restored) webView.loadUrl(game.url)
    }

    /** 起動中に別のゲーム（ショートカット・一覧）から開かれたとき */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val next = store.get(intent.getStringExtra(EXTRA_GAME_ID)) ?: return
        if (next.id == game.id) return
        switchTo(next)
    }

    private fun switchTo(next: Game) {
        game = next
        installScripts()
        updateTaskLabel()
        webView.stopLoading()
        webView.loadUrl("about:blank")
        webView.clearHistory()
        webView.loadUrl(game.url)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false) // window.open は同じ画面で開く
            // 画面幅＝CSS の viewport 幅にする（fit.js の計算を素直にするため）
            useWideViewPort = false
            loadWithOverviewMode = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = desktopUserAgent(userAgentString)
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            // ゲーム本体は別ドメインの iframe のことが多いので必須
            setAcceptThirdPartyCookies(webView, true)
        }

        webView.webChromeClient = object : WebChromeClient() { // alert / confirm も表示される
            override fun onReceivedTitle(view: WebView, title: String?) {
                updateNameFromTitle(view.url, title)
            }

            override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
                if (icon != null && game.matches(view.url) &&
                    Shortcuts.saveFavicon(this@GameActivity, game.id, icon)
                ) {
                    Shortcuts.update(this@GameActivity, game)
                }
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean {
                val uri = request.url
                return when (uri.scheme) {
                    "http", "https", "about" -> false
                    else -> {
                        // intent: / market: などは外部アプリへ
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                        true
                    }
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                fallbackScript?.let { view.evaluateJavascript(it, null) }
                CookieManager.getInstance().flush()
            }

            override fun onRenderProcessGone(
                view: WebView,
                detail: RenderProcessGoneDetail,
            ): Boolean {
                // 描画プロセスが落ちたら作り直す（メモリ不足など）
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
                recreate()
                return true
            }
        }
    }

    /** 名前を空欄で登録したゲームは、ゲームページのタイトルを名前にする（1 回だけ） */
    private fun updateNameFromTitle(pageUrl: String?, title: String?) {
        if (!game.nameAuto || title.isNullOrBlank() || !game.matches(pageUrl)) return
        if (title.startsWith("http") || title == pageUrl) return // タイトル未設定のページ
        val renamed = game.copy(name = Game.nameFromTitle(title), nameAuto = false)
        game = renamed
        store.save(renamed)
        Shortcuts.update(this, renamed)
        updateTaskLabel()
    }

    /** 端末の WebView の Chrome バージョンを保ったまま、Windows 版 Chrome の UA にする */
    private fun desktopUserAgent(default: String): String {
        val version = Regex("""Chrome/([\d.]+)""").find(default)?.groupValues?.get(1)
            ?: "130.0.0.0"
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/$version Safari/537.36"
    }

    private fun installScripts() {
        val config = JSONObject()
            .put("mode", game.mode)
            .put("origin", game.origin)
            .put("pathPrefix", game.pathPrefix)
        val ua = readAsset("desktop_ua.js")
        val fit = readAsset("fit.js").replace("__RELIC_CONFIG__", config.toString())

        scriptHandlers.forEach { it.remove() }
        scriptHandlers.clear()

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            // "*" = すべてのオリジン・すべてのフレーム（別ドメインの iframe 内も含む）
            scriptHandlers += WebViewCompat.addDocumentStartJavaScript(webView, ua, setOf("*"))
            scriptHandlers += WebViewCompat.addDocumentStartJavaScript(webView, fit, setOf("*"))
            fallbackScript = null
        } else {
            fallbackScript = ua + "\n" + fit
        }
    }

    private fun readAsset(name: String): String =
        assets.open(name).bufferedReader().use { it.readText() }

    @Suppress("DEPRECATION")
    private fun updateTaskLabel() {
        // 最近使ったアプリの一覧にゲーム名を表示する
        setTaskDescription(ActivityManager.TaskDescription(game.name.ifBlank { game.host }))
    }

    private fun showMenu() {
        if (menuOpen) return
        menuOpen = true

        val items = mutableListOf<Pair<String, () -> Unit>>()
        items += "再読み込み" to { webView.reload() }
        items += "表示モード：${FitMode.label(game.mode)}（切り替え）" to { chooseMode() }
        if (webView.canGoBack()) items += "前のページに戻る" to { webView.goBack() }
        items += "ゲームのページを開き直す" to { webView.loadUrl(game.url) }
        if (Shortcuts.isPinSupported(this)) {
            items += "ホーム画面に追加" to { Shortcuts.requestPin(this, game) }
        }
        if (!game.matches(webView.url)) {
            items += "このページを新しいゲームとして登録" to { registerCurrentPage() }
        }
        items += "ゲーム一覧" to { openList() }
        items += "終了" to { finishAndRemoveTask() }

        AlertDialog.Builder(this)
            .setTitle(game.name.ifBlank { game.host })
            .setItems(items.map { it.first }.toTypedArray()) { _, which -> items[which].second() }
            .setOnDismissListener {
                menuOpen = false
                hideSystemBars()
            }
            .show()
    }

    private fun chooseMode() {
        FitMode.showChooser(this, game.mode) { mode ->
            game = game.copy(mode = mode)
            store.save(game)
            installScripts()
            webView.reload()
            Toast.makeText(this, FitMode.label(mode), Toast.LENGTH_SHORT).show()
        }.setOnDismissListener { hideSystemBars() }
    }

    private fun registerCurrentPage() {
        val url = webView.url?.let { Game.normalizeUrl(it) } ?: return
        val title = webView.title?.takeIf { it.isNotBlank() && it != url }
        val added = Game.create(url, title?.let { Game.nameFromTitle(it) })
        store.save(added)
        AlertDialog.Builder(this)
            .setTitle("登録しました")
            .setMessage("「${added.name}」をゲーム一覧に追加しました。今すぐ切り替えますか？")
            .setPositiveButton("切り替える") { _, _ -> switchTo(added) }
            .setNegativeButton("あとで", null)
            .setOnDismissListener { hideSystemBars() }
            .show()
    }

    private fun openList() {
        startActivity(Intent(this, GameListActivity::class.java))
        finishAndRemoveTask()
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::webView.isInitialized) hideSystemBars()
    }

    override fun onResume() {
        super.onResume()
        if (!::webView.isInitialized) return
        webView.onResume()
        hideSystemBars()
    }

    override fun onPause() {
        if (::webView.isInitialized) webView.onPause()
        CookieManager.getInstance().flush() // ログイン状態を確実に保存
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::webView.isInitialized) return
        outState.putString(STATE_GAME_ID, game.id)
        webView.saveState(outState)
    }

    override fun onDestroy() {
        scriptHandlers.forEach { it.remove() }
        scriptHandlers.clear()
        if (::webView.isInitialized) webView.destroy()
        super.onDestroy()
    }
}
