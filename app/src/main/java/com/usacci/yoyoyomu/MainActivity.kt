package com.usacci.yoyoyomu // ← ご自身のパッケージ名に変更

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.ConnectivityManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.ByteArrayOutputStream
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var progressBar: android.widget.ProgressBar
    private lateinit var prefs: SharedPreferences

    private var downX = 0f
    private var downY = 0f
    private var pageLoadCount = 0
    private var isErrorShowing = false
    private var lastFailedUrl = "https://kakuyomu.jp"
    private var retryCount = 0
    private val maxRetryCount = 7

    private val adKeywords = listOf(
        "doubleclick", "googlesyndication", "googleadservices",
        "adservice", "adnxs", "criteo", "amazon-adsystem",
        "googletagmanager", "google-analytics", "impact-ad", "microad", "adingo"
    )

    private val longPressHandler = Handler(Looper.getMainLooper())
    private var isLongPressTriggered = false
    private val longPressRunnable = Runnable {
        isLongPressTriggered = true
        showSettingsDialog()
    }

    private val retryHandler = Handler(Looper.getMainLooper())
    private val retryRunnable = object : Runnable {
        override fun run() {
            if (isErrorShowing && getBool("auto_reload", true) && ::webView.isInitialized) {
                if (retryCount < maxRetryCount) {
                    retryCount++
                    webView.loadUrl(lastFailedUrl)
                }
            }
        }
    }

    private fun getBool(key: String, def: Boolean = true): Boolean = prefs.getBoolean(key, def)
    private fun getInt(key: String, def: Int): Int = prefs.getInt(key, def)

    @SuppressLint("MissingPermission")
    private fun isMeteredNetwork(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return cm.isActiveNetworkMetered
    }
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        prefs = getSharedPreferences("yoyo_settings", Context.MODE_PRIVATE)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        val rootLayout = android.widget.FrameLayout(this)

        progressBar = android.widget.ProgressBar(
            this,
            null,
            android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            visibility = android.view.View.GONE
            progressTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.BLACK)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.LTGRAY)
        }

        webView = WebView(this).apply {
            setOnLongClickListener { true }

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                textZoom = getInt("text_zoom", 100)
                userAgentString = userAgentString.replace("; wv", "")
            }
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

            webChromeClient = object : android.webkit.WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (isMeteredNetwork() && newProgress < 100) {
                        progressBar.visibility = android.view.View.VISIBLE
                        progressBar.progress = newProgress
                    } else {
                        progressBar.visibility = android.view.View.GONE
                    }
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    if (getBool("save_mobile_data", false) && isMeteredNetwork()) {
                        val host = request?.url?.host?.lowercase() ?: ""
                        if (adKeywords.any { host.contains(it) }) {
                            return WebResourceResponse(
                                "text/plain",
                                "UTF-8",
                                java.io.ByteArrayInputStream(ByteArray(0))
                            )
                        }
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val scheme = request?.url?.scheme ?: return false
                    return scheme != "http" && scheme != "https"
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    progressBar.visibility = android.view.View.GONE
                    if (url != null && (url.startsWith("http://") || url.startsWith("https://"))) {
                        isErrorShowing = false
                        retryCount = 0
                        lastFailedUrl = url
                        retryHandler.removeCallbacks(retryRunnable)
                        prefs.edit().putString("last_url", url).apply()

                        injectAppLinkHider()

                        if (getBool("auto_clear_history", true)) {
                            val maxHistory = getInt("max_history", 10)
                            pageLoadCount++
                            if (pageLoadCount >= maxHistory) {
                                pageLoadCount = 0
                                view?.clearHistory()
                            }
                        }
                    }
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        progressBar.visibility = android.view.View.GONE
                        isErrorShowing = true
                        lastFailedUrl = request.url?.toString() ?: "https://kakuyomu.jp"
                        showCustomErrorPage()
                    }
                }
            }
        }

        val barHeight = (4 * resources.displayMetrics.density).toInt()
        rootLayout.addView(
            webView,
            android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        rootLayout.addView(
            progressBar,
            android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                barHeight,
                Gravity.TOP
            )
        )
        setContentView(rootLayout)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        if (savedInstanceState == null) {
            val startUrl = if (getBool("restore_last_url", true)) {
                prefs.getString("last_url", "https://kakuyomu.jp") ?: "https://kakuyomu.jp"
            } else {
                "https://kakuyomu.jp"
            }
            lastFailedUrl = startUrl
            webView.loadUrl(startUrl)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        retryHandler.removeCallbacks(retryRunnable)
        longPressHandler.removeCallbacks(longPressRunnable)
    }

    private fun showCustomErrorPage() {
        val drawable = ContextCompat.getDrawable(this, R.drawable.yoyo)
        var iconTag = ""
        if (drawable != null) {
            val bitmap = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            val stream = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            val base64 = Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
            iconTag = "<img src=\"data:image/png;base64,$base64\" width=\"80\" height=\"80\" style=\"margin-bottom:20px;\">"
        }

        val autoReload = getBool("auto_reload", true)
        val isRetrying = autoReload && retryCount < maxRetryCount
        val subMsg = when {
            isRetrying -> "（回線が復帰次第、自動で再読み込みします：${retryCount}/${maxRetryCount}）"
            autoReload -> "（自動再読み込みを停止しました）"
            else -> ""
        }

        val pageHtml = buildString {
            append("<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">")
            append("<style>html,body{height:100%;margin:0;padding:0;overflow:hidden;box-sizing:border-box;}")
            append("body{display:flex;flex-direction:column;justify-content:center;align-items:center;")
            append("font-family:sans-serif;background:#fff;color:#111;text-align:center;padding:24px;}")
            append("p{font-size:16px;line-height:1.6;margin:0;}</style></head>")
            append("<body onclick=\"location.href='$lastFailedUrl'\">")
            append(iconTag)
            append("<p>オフラインです。<br>画面をタップして再読み込みしてください。</p>")
            if (subMsg.isNotEmpty()) {
                append("<p style=\"font-size:12px;color:#666;margin-top:12px;\">$subMsg</p>")
            }
            append("</body></html>")
        }

        runOnUiThread {
            webView.loadDataWithBaseURL(null, pageHtml, "text/html", "UTF-8", null)
            retryHandler.removeCallbacks(retryRunnable)
            if (isRetrying) {
                retryHandler.postDelayed(retryRunnable, 2000)
            }
        }
    }
    private fun showSettingsDialog() {
        val scrollView = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 36, 48, 24)
        }
        scrollView.addView(container)

        fun addCheckBox(label: String, key: String, defaultVal: Boolean = true): CheckBox {
            return CheckBox(this).apply {
                text = label
                isChecked = getBool(key, defaultVal)
                textSize = 15f
                setPadding(8, 16, 8, 16)
                container.addView(this)
            }
        }

        fun addNumberStepper(
            prefix: String,
            suffix: String,
            key: String,
            defaultVal: Int,
            step: Int,
            minVal: Int,
            maxVal: Int
        ): () -> Int {
            var currentVal = getInt(key, defaultVal)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(48, 4, 8, 20)
            }
            val valueText = TextView(this).apply {
                text = "$prefix [$currentVal]$suffix "
                textSize = 14f
            }
            val btnMinus = Button(this).apply {
                text = "-$step"
                minWidth = 100
                minimumWidth = 100
                setOnClickListener {
                    if (currentVal - step >= minVal) {
                        currentVal -= step
                        valueText.text = "$prefix [$currentVal]$suffix "
                    }
                }
            }
            val btnPlus = Button(this).apply {
                text = "+$step"
                minWidth = 100
                minimumWidth = 100
                setOnClickListener {
                    if (currentVal + step <= maxVal) {
                        currentVal += step
                        valueText.text = "$prefix [$currentVal]$suffix "
                    }
                }
            }
            row.addView(valueText)
            row.addView(btnMinus)
            row.addView(btnPlus)
            container.addView(row)
            return { currentVal }
        }

        val cbTapScroll = addCheckBox("作品本文でタップで瞬時にスクロール（カクヨムのタップでスクロール機能がオフの場合に有効）", "tap_scroll")

        val isVerticalTapMode = getBool("tap_mode_vertical", true)
        val radioGroup = android.widget.RadioGroup(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 0, 8, 12)
        }
        val rbVertical = android.widget.RadioButton(this).apply {
            id = android.view.View.generateViewId()
            text = "画面左側タップで進む・右側タップで戻る（縦組み向け）"
            textSize = 14f
            setPadding(4, 8, 4, 8)
        }
        val rbHorizontal = android.widget.RadioButton(this).apply {
            id = android.view.View.generateViewId()
            text = "画面下部タップで進む・上部タップで戻る（横組み向け）"
            textSize = 14f
            setPadding(4, 8, 4, 8)
        }
        radioGroup.addView(rbVertical)
        radioGroup.addView(rbHorizontal)
        radioGroup.check(if (isVerticalTapMode) rbVertical.id else rbHorizontal.id)
        container.addView(radioGroup)

        val getScrollStep = addNumberStepper("タップ時のスクロール量", "%", "scroll_step", 97, 1, 50, 100)

        val cbAutoClear = addCheckBox("履歴を自動削除", "auto_clear_history")
        val getMaxHistory = addNumberStepper("履歴の保持件数", "件", "max_history", 10, 1, 1, 100)

        val cacheRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(48, 0, 8, 20)
        }
        val btnClearCache = Button(this).apply {
            text = "画像キャッシュを削除"
            textSize = 14f
            setOnClickListener {
                webView.clearCache(true)
                android.widget.Toast.makeText(this@MainActivity, "画像キャッシュを削除しました", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        cacheRow.addView(btnClearCache)
        container.addView(cacheRow)

        val cbSideButton = addCheckBox("サイドボタンを使用してページをスクロール", "use_side_button")
        val cbHideOpenApp = addCheckBox("作品トップの「アプリで開く×」ボタンを非表示", "hide_open_app_btn")
        val cbHideAppBtn = addCheckBox("作品本文の「アプリで次のエピソードを読む」ボタンを非表示", "hide_app_btn")
        val cbHideAppPromo = addCheckBox("作品本文のアプリ誘導欄を非表示", "hide_app_promo")
        val cbSaveMobileData = addCheckBox("モバイル通信時（テザリング含む）に通信量を節約", "save_mobile_data", false)
        val cbRestoreUrl = addCheckBox("アプリを起動した際、最後に閲覧していたURLで再開", "restore_last_url")
        val cbAutoReload = addCheckBox("オフライン時に自動で再読み込み", "auto_reload")

        val getTextZoom = addNumberStepper("文字倍率", "%", "text_zoom", 100, 5, 70, 150)

        AlertDialog.Builder(this)
            .setTitle("ヨヨヨム 設定")
            .setView(scrollView)
            .setPositiveButton("保存") { _, _ ->
                val newZoom = getTextZoom()
                prefs.edit()
                    .putBoolean("tap_scroll", cbTapScroll.isChecked)
                    .putBoolean("tap_mode_vertical", rbVertical.isChecked)
                    .putInt("scroll_step", getScrollStep())
                    .putBoolean("auto_clear_history", cbAutoClear.isChecked)
                    .putInt("max_history", getMaxHistory())
                    .putBoolean("use_side_button", cbSideButton.isChecked)
                    .putBoolean("hide_open_app_btn", cbHideOpenApp.isChecked)
                    .putBoolean("hide_app_btn", cbHideAppBtn.isChecked)
                    .putBoolean("hide_app_promo", cbHideAppPromo.isChecked)
                    .putBoolean("save_mobile_data", cbSaveMobileData.isChecked)
                    .putBoolean("restore_last_url", cbRestoreUrl.isChecked)
                    .putBoolean("auto_reload", cbAutoReload.isChecked)
                    .putInt("text_zoom", newZoom)
                    .apply()

                webView.settings.textZoom = newZoom
                webView.reload()
            }
            .setNegativeButton("キャンセル", null)
            .show()
    }
    private fun injectAppLinkHider() {
        val hideOpenApp = getBool("hide_open_app_btn", true)
        val hideApp = getBool("hide_app_btn", true)
        val hideAppPromo = getBool("hide_app_promo", true)

        val js = """
            (function() {
                var hideOpenApp = $hideOpenApp;
                var hideApp = $hideApp;
                var hideAppPromo = $hideAppPromo;

                function hideUnwantedElements() {
                    var links = document.querySelectorAll('a, button, img');
                    for (var i = 0; i < links.length; i++) {
                        var el = links[i];
                        var text = (el.textContent || '').trim();
                        var href = (el.href || '').toLowerCase();
                        var alt = (el.getAttribute('alt') || '').toLowerCase();
                        var label = ((el.getAttribute('aria-label') || '') + ' ' + (el.title || '')).toLowerCase();

                        // 1. 作品本文の「アプリで次のエピソードを読む」ボタン非表示
                        if (hideApp && (text === 'アプリで次のエピソードを読む' || text.indexOf('アプリで読む') !== -1 || href.indexOf('kakuyomu://') === 0)) {
                            el.style.setProperty('display', 'none', 'important');
                        }

                        // 2. 作品トップ等の「アプリで開く×」ボタン非表示
                        if (hideOpenApp && (text === 'アプリで開く' || href.indexOf('kakuyomu://') === 0)) {
                            el.style.setProperty('display', 'none', 'important');
                            var nextEl = el.nextElementSibling;
                            if (nextEl && (nextEl.tagName === 'BUTTON' || nextEl.getAttribute('role') === 'button')) {
                                var nextText = (nextEl.textContent || '').trim();
                                if (nextText === '' || nextText === '×' || nextText === '✕' || nextText.length <= 2) {
                                    nextEl.style.setProperty('display', 'none', 'important');
                                }
                            }
                        }

                        // 3. SNS共有ボタン非表示
                        if (el.tagName !== 'IMG' && (
                            href.indexOf('twitter.com') !== -1 ||
                            href.indexOf('x.com') !== -1 ||
                            href.indexOf('facebook.com') !== -1 ||
                            href.indexOf('b.hatena.ne.jp') !== -1 ||
                            href.indexOf('line.me') !== -1 ||
                            label.indexOf('facebook') !== -1 ||
                            label.indexOf('シェア') !== -1
                        )) {
                            el.style.setProperty('display', 'none', 'important');
                            if (el.parentElement && el.parentElement.tagName === 'LI') {
                                el.parentElement.style.setProperty('display', 'none', 'important');
                            }
                        }
                    }

                    // 4. 末尾のフッターナビ（トップページ・マイページ・閲覧履歴・新着小説）より後のアプリ誘導欄を非表示
                    if (hideAppPromo) {
                        var allNodes = document.querySelectorAll('div, section, aside, footer');
                        for (var j = 0; j < allNodes.length; j++) {
                            var node = allNodes[j];
                            if (node.id === '__next' || node.tagName === 'BODY' || node.tagName === 'MAIN') continue;
                            var txt = node.textContent || '';

                            // 「閲覧履歴」や「新着小説」を含むフッターメニューの後ろにある兄弟要素を走査
                            if (txt.indexOf('トップページ') !== -1 && txt.indexOf('閲覧履歴') !== -1 && txt.indexOf('新着小説') !== -1) {
                                var sibling = node.nextElementSibling;
                                while (sibling) {
                                    var sibTxt = sibling.textContent || '';
                                    if (sibTxt.indexOf('アプリ') !== -1 || sibTxt.indexOf('見逃さない') !== -1 || sibTxt.indexOf('Google Play') !== -1) {
                                        sibling.style.setProperty('display', 'none', 'important');
                                    }
                                    sibling = sibling.nextElementSibling;
                                }
                            }

                            // 念のため、小説本文を含まずに「アプリの通知で最新話を見逃さない」を含む最も内側の枠も非表示
                            if (txt.indexOf('アプリの通知で最新話を見逃さない') !== -1 && txt.length < 500) {
                                node.style.setProperty('display', 'none', 'important');
                            }
                        }
                    }
                }
                hideUnwantedElements();
                setTimeout(hideUnwantedElements, 500);
                setTimeout(hideUnwantedElements, 1500);
                if (!window._kakuyomuObserver) {
                    window._kakuyomuObserver = new MutationObserver(hideUnwantedElements);
                    window._kakuyomuObserver.observe(document.body, { childList: true, subtree: true });
                }
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (getBool("use_side_button", true) && event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    turnPage(next = true)
                    return true
                }
                KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_VOLUME_UP -> {
                    turnPage(next = false)
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        when (ev.action) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                isLongPressTriggered = false
                longPressHandler.removeCallbacks(longPressRunnable)
                longPressHandler.postDelayed(longPressRunnable, 600)
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(ev.x - downX) > touchSlop || abs(ev.y - downY) > touchSlop) {
                    longPressHandler.removeCallbacks(longPressRunnable)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                longPressHandler.removeCallbacks(longPressRunnable)
                if (ev.action == MotionEvent.ACTION_UP && !isLongPressTriggered) {
                    val dx = abs(ev.x - downX)
                    val dy = abs(ev.y - downY)
                    if (dx < touchSlop && dy < touchSlop && getBool("tap_scroll", true)) {
                        handleTap(ev.x, ev.y)
                    }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }
    private fun handleTap(x: Float, y: Float) {
        val currentUrl = webView.url ?: return
        // 作品本文ページ（/episodes/ を含むURL）以外ではタップスクロールを無効化
        if (!currentUrl.contains("/episodes/")) return

        val density = resources.displayMetrics.density
        val cssX = x / density
        val cssY = y / density
        val isVerticalTapMode = getBool("tap_mode_vertical", true)

        val isNext = if (isVerticalTapMode) {
            // 縦組み向け：画面の左側70%タップで進む・右側30%タップで戻る
            x < webView.width.toFloat() * 0.7f
        } else {
            // 横組み向け：画面の下部70%タップで進む・上部30%タップで戻る
            y > webView.height.toFloat() * 0.3f
        }

        val js = """
            (function() {
                var el = document.elementFromPoint($cssX, $cssY);
                if (!el) return;
                if (el.closest('a, button, input, select, textarea, label, [role="button"], [role="radio"], [role="switch"], [role="dialog"]')) {
                    return;
                }
                var labels = document.querySelectorAll('div, p, span, h2, h3, dt');
                for (var i = 0; i < labels.length; i++) {
                    var t = (labels[i].innerText || '').trim();
                    if (t === '文字サイズ' || t === '行間' || t === '組み方向' || t === '背景色') {
                        var rect = labels[i].getBoundingClientRect();
                        if (rect.width > 0 && rect.height > 0 && rect.top >= 0 && rect.top < window.innerHeight) {
                            return;
                        }
                    }
                }
                setTimeout(function() {
                    ${buildScrollAndNextEpisodeScript(isNext, fromSideButton = false)};
                }, 50);
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun turnPage(next: Boolean) {
        val js = """
            (function() {
                return ${buildScrollAndNextEpisodeScript(next, fromSideButton = true)}
            })();
        """.trimIndent()

        webView.evaluateJavascript(js) { result ->
            if (result == "\"GO_BACK\"") {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else if (webView.url?.contains("/works/") == true) {
                    webView.loadUrl("https://kakuyomu.jp")
                }
            }
        }
    }

    private fun buildScrollAndNextEpisodeScript(next: Boolean, fromSideButton: Boolean): String {
        val stepRatio = getInt("scroll_step", 97) / 100.0
        val useSideButton = getBool("use_side_button", true)

        return """
            (function() {
                var isVertical = getComputedStyle(document.documentElement).writingMode.includes('vertical') ||
                                 getComputedStyle(document.body).writingMode.includes('vertical');
                var isEpisodePage = window.location.pathname.indexOf('/episodes/') !== -1;
                var autoNav = $useSideButton && isEpisodePage;

                if (isVertical) {
                    var maxScroll = document.documentElement.scrollWidth - window.innerWidth;
                    var currentLeft = Math.abs(window.scrollX || document.documentElement.scrollLeft || document.body.scrollLeft || 0);
                    var isAtStart = currentLeft <= 10;
                    var isAtEnd = (maxScroll <= 5) || (currentLeft >= maxScroll - 10);

                    if (!${next} && ${fromSideButton} && isAtStart) {
                        if (autoNav) {
                            var prevLink = findEpisodeLink(['前のエピソード', '前へ']);
                            if (prevLink) {
                                prevLink.click();
                                return "PREV_EPISODE";
                            }
                        }
                        return "GO_BACK";
                    }
                    if (${next} && isAtEnd && autoNav) {
                        var nextLink = findEpisodeLink(['次のエピソード', '次へ']);
                        if (nextLink) {
                            nextLink.click();
                            return "NEXT_EPISODE";
                        }
                        if (${fromSideButton} && goToWorkTop()) {
                            return "WORK_TOP";
                        }
                    }
                    var step = window.innerWidth * $stepRatio;
                    window.scrollBy({ left: ${if (next) "-step" else "step"}, behavior: 'instant' });
                } else {
                    var maxScrollY = Math.max(
                        document.documentElement.scrollHeight,
                        document.body.scrollHeight
                    ) - window.innerHeight;
                    var currentTop = Math.max(
                        window.scrollY || 0,
                        document.documentElement.scrollTop || 0,
                        document.body.scrollTop || 0
                    );
                    var isAtStartY = currentTop <= 15;
                    var isAtEndY = (maxScrollY <= 5) || (currentTop >= maxScrollY - 15);

                    if (!${next} && ${fromSideButton} && isAtStartY) {
                        if (autoNav) {
                            var prevLinkY = findEpisodeLink(['前のエピソード', '前へ']);
                            if (prevLinkY) {
                                prevLinkY.click();
                                return "PREV_EPISODE";
                            }
                        }
                        return "GO_BACK";
                    }
                    if (${next} && isAtEndY && autoNav) {
                        var nextLinkY = findEpisodeLink(['次のエピソード', '次へ']);
                        if (nextLinkY) {
                            nextLinkY.click();
                            return "NEXT_EPISODE";
                        }
                        if (${fromSideButton} && goToWorkTop()) {
                            return "WORK_TOP";
                        }
                    }
                    var stepY = window.innerHeight * $stepRatio;
                    window.scrollBy({ top: ${if (next) "stepY" else "-stepY"}, behavior: 'instant' });
                }
                return "SCROLLED";

                function findEpisodeLink(keywords) {
                    var links = document.querySelectorAll('a');
                    for (var i = 0; i < links.length; i++) {
                        var t = (links[i].innerText || '').trim();
                        if (t.indexOf('アプリ') !== -1 || links[i].offsetParent === null) continue;
                        for (var k = 0; k < keywords.length; k++) {
                            if (t.indexOf(keywords[k]) !== -1) {
                                return links[i];
                            }
                        }
                    }
                    return null;
                }

                function goToWorkTop() {
                    var match = window.location.pathname.match(/^\/works\/([^\/]+)\/episodes\//);
                    if (match && match[1]) {
                        window.location.href = '/works/' + match[1];
                        return true;
                    }
                    return false;
                }
            })()
        """.trimIndent()
    }
}