package com.sbb.browser

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.print.PrintAttributes
import android.print.PrintManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.ContentValues
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.*
import android.widget.*
import java.net.HttpURLConnection
import java.net.URL
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import com.google.android.gms.auth.api.phone.SmsRetriever
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status

class MainActivity : Activity() {
    private data class Tab(val web: WebView, var title: String = "تب جدید")
    private val tabs = mutableListOf<Tab>()
    private var active = 0
    private lateinit var address: EditText
    private lateinit var host: FrameLayout
    private lateinit var progress: ProgressBar
    private lateinit var tabTitle: TextView
    private lateinit var downloadsButton: Button
    private lateinit var scrollButton: Button
    private lateinit var tabsButton: Button
    private var tabsLongPressHandled = false
    private var appInBackground = false
    private lateinit var newsTopText: TextView
    private lateinit var newsBottomText: TextView
    private lateinit var newsPlayButton: Button
    private var newsRunning = true
    private val newsHandler = Handler(Looper.getMainLooper())
    private val newsExecutor = Executors.newSingleThreadExecutor()
    private val newsRefreshTask = object : Runnable {
        override fun run() {
            refreshNews()
            newsHandler.postDelayed(this, 30 * 60 * 1000L)
        }
    }
    private val documentExportRequest = 705
    private val dateFormat = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
    private val downloadHandler = Handler(Looper.getMainLooper())
    private val activeDownloadIds = linkedSetOf<Long>()
    private var activeBlobDownloads = 0
    private var activeSaveAsDownloads = 0
    private var downloadCompletionUntil = 0L
    private var downloadIndicatorFrame = false
    private var downloadPollRunning = false
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingWebPermission: PermissionRequest? = null
    private val webMediaPermissionRequest = 706
    private val smsConsentRequest = 707
    private var pendingOtpHost: String? = null
    private var smsReceiverRegistered = false
    private val fileRequest = 701
    private val prefs by lazy { getSharedPreferences("sbb", MODE_PRIVATE) }
    private val downloadExecutor = Executors.newSingleThreadExecutor()
    private data class PendingDownload(val url: String, val fileName: String, val mime: String, val userAgent: String, val cookies: String?, val referer: String?)
    private var pendingSaveAs: PendingDownload? = null
    private val saveAsRequest = 702
    private data class PendingPageSave(val web: WebView, val format: String, val fileName: String)
    private var pendingPageSave: PendingPageSave? = null
    private val pageSaveRequest = 703
    private val blobSaveAsRequest = 704
    private var pendingBlobFile: File? = null
    private val desktopUserAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(255, 224, 190)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Color.rgb(255, 218, 155)) }
        address = EditText(this).apply {
            setSingleLine(true); textSize = 14f; setTextColor(Color.BLACK); setPadding(dp(5), 0, dp(3), 0)
            hint = "https://"; setText("https://chatgpt.com/"); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
            setBackgroundColor(Color.WHITE)
            setOnEditorActionListener { _, action, _ -> if (action == android.view.inputmethod.EditorInfo.IME_ACTION_GO) { navigate(); true } else false }
        }
        top.addView(address, weight(1.65f, 48))
        top.addView(button("GO", 15f, Color.rgb(255,224,75)) { navigate() }, weight(.55f,48))
        top.addView(View(this).apply { setBackgroundColor(Color.rgb(150,125,75)) }, LinearLayout.LayoutParams(dp(1), dp(30)))
        downloadsButton = button("Downloads", 12f, Color.rgb(255,224,75)) { downloads() }
        top.addView(downloadsButton, weight(.82f,48))
        top.addView(button("Save\nPage", 13f, Color.rgb(255,183,115)) { savePage() }, weight(.72f,48))
        top.addView(View(this).apply { setBackgroundColor(Color.rgb(190,125,75)) }, LinearLayout.LayoutParams(dp(1), dp(32)))
        top.addView(button("Setup", 17f, Color.rgb(255,183,115)) { setup() }, weight(.72f,48))
        root.addView(top, LinearLayout.LayoutParams(-1, dp(50)))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Color.rgb(255,225,194)) }
        tabsButton = button("Tabs",20f,Color.rgb(255,132,0)) { openBlankTab() }
        tabsButton.setOnLongClickListener { showTabs(); true }
        row.addView(tabsButton, weight(.72f,52))
        tabTitle = TextView(this).apply { text = "نوار تب ها"; textSize = 25f; gravity = Gravity.CENTER; maxLines = 1; setTextColor(Color.rgb(28,76,105)); setBackgroundColor(Color.rgb(255,238,218)) }
        row.addView(tabTitle, LinearLayout.LayoutParams(0,dp(52),3f))
        row.addView(button("BACK",17f,Color.rgb(255,132,0)) { back() }, weight(.60f,52))
        row.addView(View(this).apply { setBackgroundColor(Color.rgb(190,125,75)) }, LinearLayout.LayoutParams(dp(1), dp(32)))
        row.addView(button("FORWARD",12f,Color.rgb(255,132,0)) { forward() }, weight(.72f,52))
        root.addView(row, LinearLayout.LayoutParams(-1,dp(54)))

        // Blue page-loading indicator: real WebView progress, immediately below row two.
        progress = ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(55,153,207))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(225,240,246)); visibility = View.GONE
        }
        root.addView(progress, LinearLayout.LayoutParams(-1,dp(3)))
        host = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        root.addView(host, LinearLayout.LayoutParams(-1,0,1f))

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Color.rgb(255,238,185)) }
        val items = listOf<Pair<String, () -> Unit>>(
            "Favorites" to { showFavorites() }, "History" to { showHistory() },
            "Text\nSize" to { textSize() }, "Full\nScreen" to { fullscreen() },
            "Copy" to { copy() }, "Past" to { paste() }, "Files" to { pageFile() }
        )
        // A single direction button replaces the former Up and Down pair.
        scrollButton = button("Down", 14f, Color.rgb(255,247,208)) {
            val goDown = scrollButton.text.toString().equals("Down", true)
            scroll(!goDown)
        }
        bottom.addView(scrollButton, LinearLayout.LayoutParams(0, dp(86), 0.85f))
        items.forEachIndexed { i, item ->
            bottom.addView(
                button(item.first, if(i==0||i==1) 10f else 14f, if(i%2==0) Color.rgb(255,247,208) else Color.rgb(255,239,180), item.second),
                LinearLayout.LayoutParams(0, dp(86), 0.85f)
            )
        }
        bottom.addView(View(this).apply { setBackgroundColor(Color.rgb(190,160,105)) }, LinearLayout.LayoutParams(dp(1), dp(62)))
        bottom.addView(
            button("Send",24f,Color.rgb(255,247,208)) { pageSend() },
            LinearLayout.LayoutParams(0,dp(86),1.70f)
        )
        root.addView(bottom, LinearLayout.LayoutParams(-1,dp(88)))
        val newsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(205,225,243))
            setPadding(dp(3), dp(2), dp(3), dp(2))
        }
        fun makeNewsRow(label: String): Pair<LinearLayout, TextView> {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            line.addView(TextView(this).apply {
                text = label; textSize = 10f; gravity = Gravity.CENTER
                setTextColor(Color.rgb(28,76,105)); setBackgroundColor(Color.rgb(225,238,248))
            }, LinearLayout.LayoutParams(dp(72), -1))
            val ticker = TextView(this).apply {
                text = "در حال دریافت آخرین خبرها..."; textSize = 12f; gravity = Gravity.CENTER_VERTICAL
                setTextColor(Color.rgb(20,52,76)); isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.MARQUEE
                marqueeRepeatLimit = -1; isSelected = true; setPadding(dp(7), 0, dp(7), 0)
            }
            line.addView(ticker, LinearLayout.LayoutParams(0, -1, 1f))
            return Pair(line, ticker)
        }
        val topNewsRow = makeNewsRow("هواشناسی • زلزله • سهام")
        val bottomNewsRow = makeNewsRow("سیاست • جهان • آسیا • اروپا")
        newsTopText = topNewsRow.second
        newsBottomText = bottomNewsRow.second
        newsPanel.addView(topNewsRow.first, LinearLayout.LayoutParams(-1, 0, 1f))
        newsPanel.addView(View(this).apply { setBackgroundColor(Color.rgb(170,195,215)) }, LinearLayout.LayoutParams(-1, dp(1)))
        newsPanel.addView(bottomNewsRow.first, LinearLayout.LayoutParams(-1, 0, 1f))
        newsPlayButton = button("توقف", 10f, Color.rgb(255,224,150)) { toggleNewsTicker() }
        val newsFrame = FrameLayout(this)
        newsFrame.addView(newsPanel, FrameLayout.LayoutParams(-1, -1))
        newsFrame.addView(newsPlayButton, FrameLayout.LayoutParams(dp(52), -1, Gravity.RIGHT or Gravity.CENTER_VERTICAL))
        // Keep the ticker controls at the far right without covering the scrolling text.
        newsPanel.setPadding(dp(3), dp(2), dp(56), dp(2))
        root.addView(newsFrame, LinearLayout.LayoutParams(-1, dp(70)))
        setContentView(root)
        registerSmsConsentReceiver()
        newTab("https://chatgpt.com/")
        newsHandler.post(newsRefreshTask)
    }

    private fun newTab(url: String) {
        val web = WebView(this)
        web.settings.javaScriptEnabled = true; web.settings.domStorageEnabled = true
        web.settings.loadsImagesAutomatically = true; web.settings.builtInZoomControls = true; web.settings.displayZoomControls = false
        web.settings.domStorageEnabled = true
        web.settings.databaseEnabled = true
        web.settings.javaScriptCanOpenWindowsAutomatically = true
        web.settings.setSupportMultipleWindows(false)
        web.settings.mediaPlaybackRequiresUserGesture = false
        web.settings.cacheMode = WebSettings.LOAD_DEFAULT
        web.settings.loadsImagesAutomatically = !lowPowerImagesDisabled()
        web.settings.blockNetworkImage = lowPowerImagesDisabled()
        web.settings.setSupportZoom(true)
        web.settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        web.settings.userAgentString = userAgentForUrl(url)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.addJavascriptInterface(BlobDownloadBridge(), "SBBDownloadBridge")
        web.addJavascriptInterface(OtpConsentBridge(web), "SBBOtpBridge")
        web.setOnScrollChangeListener { view, _, scrollY, _, _ ->
            if (isActive(web) && ::scrollButton.isInitialized) {
                val maxScroll = (web.contentHeight * web.scale - web.height).toInt().coerceAtLeast(0)
                scrollButton.text = if (scrollY >= maxScroll - dp(2)) "Up" else "Down"
                scrollButton.isEnabled = maxScroll > 0
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(v: WebView?, u: String?, icon: android.graphics.Bitmap?) { if (isActive(web)) { progress.progress=0; progress.visibility=View.VISIBLE; if (::scrollButton.isInitialized) scrollButton.text = "Down"; u?.let { address.setText(it) } } }
            override fun onPageFinished(v: WebView?, u: String?) {
                installBlobDownloadSupport(web)
                installOtpDetection(web)
                applyWebFont(web)
                if (isActive(web)) { progress.progress=100; progress.postDelayed({ if(progress.progress==100) progress.visibility=View.GONE },250); u?.let { address.setText(it); prefs.edit().putString("last",it).apply(); recordHistory(it) }; updateTitle() }
            }
            override fun shouldInterceptRequest(v: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val uri = request?.url
                if (uri?.host == "sbb-assets.local" && uri.path?.startsWith("/") == true) {
                    val fontName = uri.lastPathSegment ?: return null
                    val allowedFonts = setOf("Persian.ttf", "Thai.ttf", "Hindi.ttf", "Chinese.ttf", "French.ttf", "American.ttf", "Korean.ttf")
                    if (fontName in allowedFonts) {
                        return try {
                            val headers = mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "public, max-age=31536000")
                            WebResourceResponse("font/ttf", "binary", 200, "OK", headers, assets.open(fontName))
                        } catch (_: Exception) { null }
                    }
                }
                return super.shouldInterceptRequest(v, request)
            }
            override fun shouldOverrideUrlLoading(v: WebView?, r: WebResourceRequest?): Boolean {
                val uri=r?.url ?: return false
                if (uri.scheme == "http" || uri.scheme == "https") {
                    val path = (uri.lastPathSegment ?: "").lowercase(java.util.Locale.ROOT)
                    val extension = path.substringAfterLast('.', "")
                    val downloadExtensions = setOf("zip", "rar", "7z", "apk", "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "mp3", "wav", "m4a", "mp4", "mkv", "avi", "jpg", "jpeg", "png", "gif", "webp", "svg", "epub")
                    if (extension in downloadExtensions && r.isForMainFrame) {
                        showDownloadDialog(uri.toString(), web.settings.userAgentString, null, null, web)
                        return true
                    }
                    return false
                }
                return handleExternalUri(uri)
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(v: WebView?, p: Int) { if(isActive(web)) { progress.progress=p; progress.visibility=if(p in 1..99) View.VISIBLE else if(p==100) View.GONE else progress.visibility } }
            override fun onReceivedTitle(v: WebView?, title: String?) { tabs.firstOrNull{it.web===web}?.title=title ?: "تب جدید"; if(isActive(web)) updateTitle() }
            override fun onShowFileChooser(v: WebView?, cb: ValueCallback<Array<Uri>>?, params: FileChooserParams?): Boolean {
                fileCallback?.onReceiveValue(null); fileCallback=cb
                return try { startActivityForResult(params?.createIntent(),fileRequest); true } catch (_:Exception) { fileCallback=null; false }
            }
            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                runOnUiThread {
                    val requested = request.resources ?: emptyArray()
                    val androidPermissions = mutableListOf<String>()
                    if (requested.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) androidPermissions.add(android.Manifest.permission.CAMERA)
                    if (requested.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) androidPermissions.add(android.Manifest.permission.RECORD_AUDIO)
                    if (androidPermissions.isEmpty()) { request.deny(); return@runOnUiThread }
                    val missing = androidPermissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                    if (missing.isEmpty()) request.grant(requested)
                    else {
                        pendingWebPermission = request
                        requestPermissions(missing.toTypedArray(), webMediaPermissionRequest)
                    }
                }
            }
            override fun onPermissionRequestCanceled(request: PermissionRequest?) {
                if (pendingWebPermission === request) pendingWebPermission = null
            }
        }
        web.setDownloadListener { u, agent, disposition, mime, _ ->
            if (u.startsWith("blob:") || u.startsWith("data:")) {
                web.evaluateJavascript("window.SBBDownloadFromUrl && window.SBBDownloadFromUrl(${org.json.JSONObject.quote(u)}, ${org.json.JSONObject.quote(URLUtil.guessFileName(u, disposition, mime))}, ${org.json.JSONObject.quote(mime ?: "application/octet-stream")})", null)
            } else showDownloadDialog(u, agent, disposition, mime, web)
        }
        tabs.add(Tab(web)); active=tabs.lastIndex
        host.addView(web,FrameLayout.LayoutParams(-1,-1))
        if (lowPowerEnabled() && prefs.getBoolean("low_power_pause_tabs", true)) tabs.forEachIndexed { index, tab -> if (index != active) tab.web.onPause() }
        address.setText(url); web.loadUrl(url); updateTitle()
    }
    private fun mobileChromeUserAgent(): String {
        val base = WebSettings.getDefaultUserAgent(this)
        return if (base.contains("Chrome/", true)) base else base + " Chrome/131.0.0.0 Mobile Safari/537.36"
    }

    private fun userAgentForUrl(url: String): String {
        val hostName = Uri.parse(url).host?.lowercase().orEmpty()
        return if (hostName == "whatsapp.com" || hostName.endsWith(".whatsapp.com")) desktopUserAgent
        else if (prefs.getBoolean("desktop_mode", false)) desktopUserAgent else mobileChromeUserAgent()
    }

    private fun handleExternalUri(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return true
        val intent = when (scheme) {
            "tel" -> Intent(Intent.ACTION_DIAL, uri)
            "sms", "smsto", "mms", "mmsto" -> Intent(Intent.ACTION_SENDTO, uri)
            "mailto" -> Intent(Intent.ACTION_SENDTO, uri)
            "intent" -> try { Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME) } catch (_: Exception) { null }
            else -> Intent(Intent.ACTION_VIEW, uri)
        } ?: return true
        return try {
            startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            val fallback = try { Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME).getStringExtra("browser_fallback_url") } catch (_: Exception) { null }
            if (!fallback.isNullOrBlank() && (fallback.startsWith("https://") || fallback.startsWith("http://"))) {
                current()?.loadUrl(fallback)
            } else toast("برنامه‌ای برای این پیوند در دستگاه پیدا نشد")
            true
        } catch (_: Exception) {
            toast("بازکردن پیوند خارجی ممکن نشد")
            true
        }
    }

    private fun openBlankTab() {
        newTab("about:blank")
        toast("تب خالی جدید باز شد")
    }

    private inner class OtpConsentBridge(private val sourceWeb: WebView) {
        @JavascriptInterface
        fun requestSmsConsent() {
            runOnUiThread {
                val pageUri = Uri.parse(sourceWeb.url ?: "")
                val hostName = pageUri.host ?: return@runOnUiThread
                if (pageUri.scheme != "https") return@runOnUiThread
                if (pendingOtpHost == hostName) return@runOnUiThread
                pendingOtpHost = hostName
                try {
                    SmsRetriever.getClient(this@MainActivity).startSmsUserConsent(null)
                        .addOnFailureListener {
                            pendingOtpHost = null
                            runOnUiThread { toast("دریافت خودکار کد در این دستگاه در دسترس نیست؛ کد را دستی وارد کنید") }
                        }
                } catch (_: Exception) {
                    toast("سرویس دریافت کد پیامکی در دستگاه فعال نیست")
                }
            }
        }
    }

    private fun installOtpDetection(web: WebView) {
        val script = """(function(){
            if(window.__sbbOtpWatcher)return;window.__sbbOtpWatcher=true;
            if(location.protocol!=='https:')return;
            document.addEventListener('focusin',function(e){
                var x=e.target;if(!x||!(/^(INPUT|TEXTAREA)$/i.test(x.tagName)))return;
                var hint=((x.autocomplete||'')+' '+(x.name||'')+' '+(x.id||'')+' '+(x.placeholder||'')+' '+(x.getAttribute('aria-label')||'')).toLowerCase();
                if(x.autocomplete==='one-time-code'||/(otp|code|verify|verification|رمز|کد|تایید|تأیید)/i.test(hint)){
                    try{window.SBBOtpBridge.requestSmsConsent()}catch(_){}
                }
            },true);
        })();"""
        web.evaluateJavascript(script, null)
    }

    private fun registerSmsConsentReceiver() {
        if (smsReceiverRegistered) return
        val filter = IntentFilter(SmsRetriever.SMS_RETRIEVED_ACTION)
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(smsConsentReceiver, filter, SmsRetriever.SEND_PERMISSION, null, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(smsConsentReceiver, filter, SmsRetriever.SEND_PERMISSION, null)
            }
            smsReceiverRegistered = true
        } catch (_: Exception) {
            smsReceiverRegistered = false
        }
    }

    private val smsConsentReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != SmsRetriever.SMS_RETRIEVED_ACTION) return
            @Suppress("DEPRECATION")
            val status = intent.getParcelableExtra<Status>(SmsRetriever.EXTRA_STATUS)
            if (status?.statusCode == CommonStatusCodes.SUCCESS) {
                @Suppress("DEPRECATION")
                val consentIntent = intent.getParcelableExtra<Intent>(SmsRetriever.EXTRA_CONSENT_INTENT)
                if (consentIntent != null) {
                    try { startActivityForResult(consentIntent, smsConsentRequest) }
                    catch (_: Exception) { pendingOtpHost = null; toast("پنجره تأیید پیامک باز نشد") }
                }
            } else {
                pendingOtpHost = null
            }
        }
    }

    private fun acceptSmsCode(message: String?) {
        val hostName = pendingOtpHost
        pendingOtpHost = null
        if (message.isNullOrBlank() || hostName.isNullOrBlank()) return
        val currentWeb = current() ?: return
        if (Uri.parse(currentWeb.url ?: "").host != hostName) return
        val normalized = message
            .replace('۰','0').replace('۱','1').replace('۲','2').replace('۳','3').replace('۴','4')
            .replace('۵','5').replace('۶','6').replace('۷','7').replace('۸','8').replace('۹','9')
            .replace('٠','0').replace('١','1').replace('٢','2').replace('٣','3').replace('٤','4')
            .replace('٥','5').replace('٦','6').replace('٧','7').replace('٨','8').replace('٩','9')
        val code = Regex("(?<!\\\\d)\\\\d{4,8}(?!\\\\d)").findAll(normalized).lastOrNull()?.value ?: return
        val js = """(function(){var code=${org.json.JSONObject.quote(code)};var a=document.activeElement;
            var fields=[...document.querySelectorAll('input:not([type=hidden]),input[autocomplete="one-time-code"]')].filter(x=>x.offsetParent!==null);
            if(a&&a.tagName==='INPUT'&&a.maxLength===1&&fields.length>1){var group=fields.filter(x=>x.maxLength===1);if(group.length>=code.length){group.slice(0,code.length).forEach((x,i)=>{var setter=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;setter.call(x,code[i]);x.dispatchEvent(new Event('input',{bubbles:true}));x.dispatchEvent(new Event('change',{bubbles:true}))});return}}
            var target=(a&&/^(INPUT|TEXTAREA)$/.test(a.tagName))?a:fields.find(x=>x.autocomplete==='one-time-code'||/(otp|code|verify|رمز|کد)/i.test((x.name||'')+' '+(x.id||'')+' '+(x.placeholder||'')));
            if(target){var setter=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;setter.call(target,code);target.dispatchEvent(new Event('input',{bubbles:true}));target.dispatchEvent(new Event('change',{bubbles:true}))}
        })()"""
        currentWeb.evaluateJavascript(js, null)
        toast("کد پیامکی در کادر ورود قرار گرفت")
    }

    private fun installBlobDownloadSupport(web: WebView) {
        val script = """(function(){if(window.__sbbDlInstalled)return;window.__sbbDlInstalled=true;
            var queue=[],busy=false;
            function runNext(){if(busy||!queue.length)return;busy=true;var task=queue.shift();
              fetch(task.url).then(function(r){if(!r.ok)throw new Error('HTTP '+r.status);return r.blob();}).then(function(blob){
                var b=window.SBBDownloadBridge;if(!b)throw new Error('Download bridge unavailable');
                b.beginDownload(task.name||'download',task.mime||blob.type||'application/octet-stream');var size=49152,off=0;
                function next(){if(off>=blob.size){b.finishDownload();busy=false;runNext();return;}var reader=new FileReader(),part=blob.slice(off,Math.min(off+size,blob.size));
                  reader.onload=function(){try{var bytes=new Uint8Array(reader.result),str='';for(var i=0;i<bytes.length;i++)str+=String.fromCharCode(bytes[i]);b.appendDownloadChunk(btoa(str));off+=bytes.length;next();}catch(e){b.failDownload(String(e));busy=false;runNext();}};
                  reader.onerror=function(){b.failDownload('FileReader error');busy=false;runNext();};reader.readAsArrayBuffer(part);}
                next();
              }).catch(function(e){try{window.SBBDownloadBridge.failDownload(String(e));}catch(_){}busy=false;runNext();});
            }
            window.SBBDownloadFromUrl=function(url,name,mime){queue.push({url:url,name:name,mime:mime});runNext();};
            document.addEventListener('click',function(ev){var a=ev.target;while(a&&a.tagName!=='A')a=a.parentElement;if(!a)return;var href=a.href||'',dl=a.getAttribute('download');if((href.indexOf('blob:')===0||href.indexOf('data:')===0)&&(dl!==null||href.indexOf('blob:')===0)){ev.preventDefault();ev.stopImmediatePropagation();window.SBBDownloadFromUrl(href,dl||'download',a.type||'application/octet-stream');}},true);
        })();"""
        web.evaluateJavascript(script, null)
    }

    inner class BlobDownloadBridge {
        private var output: FileOutputStream? = null
        private var tempFile: File? = null
        private var fileName: String = "download"
        private var mimeType: String = "application/octet-stream"
        private var indicatorStarted = false

        @Synchronized @JavascriptInterface
        fun beginDownload(name: String?, mime: String?) {
            try {
                output?.close()
                fileName = cleanDownloadName(name ?: "download").ifBlank { "download" }
                mimeType = mime?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
                tempFile = File(cacheDir, "sbb_blob_${System.currentTimeMillis()}.part")
                output = FileOutputStream(tempFile!!, false)
                if (!indicatorStarted) { indicatorStarted = true; beginBlobDownloadIndicator() }
            } catch (e: Exception) { failDownload(e.message ?: "Cannot create temporary file") }
        }

        @Synchronized @JavascriptInterface
        fun appendDownloadChunk(base64: String?) {
            try {
                val bytes = Base64.decode(base64 ?: return, Base64.DEFAULT)
                output?.write(bytes) ?: throw IllegalStateException("Download was not initialized")
            } catch (e: Exception) { failDownload(e.message ?: "Cannot write download chunk") }
        }

        @Synchronized @JavascriptInterface
        fun finishDownload() {
            try {
                output?.flush(); output?.close(); output = null
                val file = tempFile ?: throw IllegalStateException("No downloaded file")
                val completedName = fileName
                val completedMime = mimeType
                tempFile = null
                if (indicatorStarted) { indicatorStarted = false; finishBlobDownloadIndicator(true) }
                runOnUiThread { publishBlobDownload(file, completedName, completedMime) }
            } catch (e: Exception) { failDownload(e.message ?: "Download could not finish") }
        }

        @Synchronized @JavascriptInterface
        fun failDownload(reason: String?) {
            try { output?.close() } catch (_: Exception) {}
            output = null
            tempFile?.delete(); tempFile = null
            if (indicatorStarted) { indicatorStarted = false; finishBlobDownloadIndicator(false) }
            runOnUiThread { toast("دانلود فایل صفحه ناموفق بود: ${reason ?: "خطا"}") }
        }
    }

    private fun publishBlobDownload(file: File, name: String, mime: String) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("ساخت فایل در پوشه Downloads ناموفق بود")
                contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                    ?: throw IllegalStateException("مسیر ذخیره باز نشد")
                values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
                file.delete(); toast("دانلود کامل شد: $name")
            } else {
                pendingBlobFile = file
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = mime; putExtra(Intent.EXTRA_TITLE, name)
                }
                startActivityForResult(intent, blobSaveAsRequest)
            }
        } catch (e: Exception) { file.delete(); toast("ذخیره فایل ناموفق بود: ${e.message ?: "خطا"}") }
    }

    private fun copyBlobToUri(file: File, uri: Uri) {
        try {
            contentResolver.openOutputStream(uri, "w")?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: throw IllegalStateException("مسیر ذخیره باز نشد")
            toast("دانلود کامل شد")
        } catch (e: Exception) { toast("ذخیره فایل ناموفق بود: ${e.message}") }
        finally { file.delete() }
    }

    private fun isActive(web:WebView)=tabs.getOrNull(active)?.web===web
    private fun lowPowerEnabled() = prefs.getBoolean("low_power", false)
    private fun lowPowerImagesDisabled() = lowPowerEnabled() && prefs.getBoolean("low_power_no_images", false)
    private fun applyLowPowerSettings() {
        tabs.forEachIndexed { index, tab ->
            tab.web.settings.loadsImagesAutomatically = !lowPowerImagesDisabled()
            tab.web.settings.blockNetworkImage = lowPowerImagesDisabled()
            if (appInBackground) tab.web.onPause()
            else if (index == active) tab.web.onResume()
            else if (lowPowerEnabled() && prefs.getBoolean("low_power_pause_tabs", true)) tab.web.onPause()
            else tab.web.onResume()
        }
    }
    private fun toggleLowPower() {
        prefs.edit().putBoolean("low_power", !lowPowerEnabled()).apply()
        applyLowPowerSettings()
        toast(if (lowPowerEnabled()) "حالت کم‌مصرف روشن شد" else "حالت عادی روشن شد")
    }
    private fun lowPowerSetup() {
        val checks = arrayOf("فعال‌سازی حالت کم‌مصرف", "جلوگیری از بارگذاری خودکار تصاویر در حالت کم‌مصرف", "مکث تب‌های غیرفعال")
        val values = booleanArrayOf(lowPowerEnabled(), prefs.getBoolean("low_power_no_images", false), prefs.getBoolean("low_power_pause_tabs", true))
        AlertDialog.Builder(this).setTitle("Low Power Mode")
            .setMultiChoiceItems(checks, values) { _, which, checked -> values[which] = checked }
            .setPositiveButton("ذخیره") { _, _ ->
                prefs.edit().putBoolean("low_power", values[0]).putBoolean("low_power_no_images", values[1]).putBoolean("low_power_pause_tabs", values[2]).apply()
                applyLowPowerSettings()
                toast("تنظیمات کم‌مصرف ذخیره شد")
            }.setNegativeButton("لغو", null).show()
    }
    private fun toggleNewsTicker() {
        newsRunning = !newsRunning
        newsTopText.isSelected = newsRunning
        newsBottomText.isSelected = newsRunning
        newsPlayButton.text = if (newsRunning) "توقف" else "اجرا"
        toast(if (newsRunning) "نمایش اخبار اجرا شد" else "نمایش اخبار متوقف شد")
    }

    private fun refreshNews() {
        if (!::newsTopText.isInitialized) return
        newsExecutor.execute {
            val weather = buildWeatherSummary()
            val quake = buildEarthquakeSummary()
            val feeds = listOf(
                "https://www.irna.ir/rss",
                "https://www.yjc.ir/fa/rss/allnews",
                "https://www.tasnimnews.ir/fa/rss/feed/0/0/8/1/TopStories",
                "https://news.google.com/rss/search?q=%DA%86%DB%8C%D9%86+OR+%DA%98%D8%A7%D9%BE%D9%86+OR+%D9%81%D8%B1%D8%A7%D9%86%D8%B3%D9%87&hl=fa&gl=IR&ceid=IR:fa",
                "https://news.google.com/rss/search?q=%D8%B3%D9%87%D8%A7%D9%85+%D8%B9%D8%AF%D8%A7%D9%84%D8%AA&hl=fa&gl=IR&ceid=IR:fa"
            )
            val headlines = mutableListOf<String>()
            feeds.forEach { feed -> try { headlines.addAll(readRssTitles(feed)) } catch (_: Exception) {} }
            val distinct = headlines.distinct().take(80)
            val justiceTerms = listOf("سهام عدالت", "سود سهام", "جاماندگان سهام", "واریز سود")
            val justice = distinct.filter { title -> justiceTerms.any { title.contains(it, true) } }.take(3)
            val worldTerms = listOf("چین", "ژاپن", "فرانسه", "پاریس", "توکیو", "پکن", "اروپا", "آمریکا", "جهان", "بین الملل", "بین‌الملل")
            val world = distinct.filter { title -> worldTerms.any { title.contains(it, true) } }.take(8)
            val political = distinct.filter { title -> !world.contains(title) }.take(5)
            val topLine = listOf(weather, quake, if (justice.isNotEmpty()) "سهام عدالت: ${justice.joinToString(" | ")}" else "سهام عدالت: خبر تازه‌ای در فیدهای بررسی‌شده پیدا نشد").filter { it.isNotBlank() }.joinToString("     •     ")
            val bottomLine = (political + world).distinct().take(12).joinToString("     •     ").ifBlank { "خبرهای سیاسی و بین‌المللی در حال دریافت است" }
            runOnUiThread {
                if (!isFinishing && ::newsTopText.isInitialized) {
                    newsTopText.text = topLine
                    newsBottomText.text = bottomLine
                    newsTopText.isSelected = newsRunning
                    newsBottomText.isSelected = newsRunning
                }
            }
        }
    }

    private fun fetchText(urlText: String): String {
        val connection = (URL(urlText).openConnection() as HttpURLConnection).apply {
            connectTimeout = 7000; readTimeout = 7000
            setRequestProperty("User-Agent", "SBB Android Browser/1.0")
            setRequestProperty("Accept", "application/rss+xml, application/xml, application/json, */*")
        }
        return try { connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() } } finally { connection.disconnect() }
    }

    private fun readRssTitles(feedUrl: String): List<String> {
        val xml = fetchText(feedUrl)
        val parser = android.util.Xml.newPullParser()
        parser.setInput(xml.reader())
        val result = mutableListOf<String>()
        var event = parser.eventType
        var insideItem = false
        while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT && result.size < 35) {
            when (event) {
                org.xmlpull.v1.XmlPullParser.START_TAG -> {
                    if (parser.name.equals("item", true) || parser.name.equals("entry", true)) insideItem = true
                    else if (insideItem && parser.name.equals("title", true)) {
                        val title = parser.nextText().replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
                        if (title.length > 8) result.add(title)
                    }
                }
                org.xmlpull.v1.XmlPullParser.END_TAG -> if (parser.name.equals("item", true) || parser.name.equals("entry", true)) insideItem = false
            }
            event = parser.next()
        }
        return result
    }

    private fun buildWeatherSummary(): String {
        val places = listOf(
            Triple("ایران/تهران", 35.6892, 51.3890),
            Triple("اروپا/پاریس", 48.8566, 2.3522),
            Triple("آمریکا/نیویورک", 40.7128, -74.0060)
        )
        return places.mapNotNull { place ->
            try {
                val url = "https://api.open-meteo.com/v1/forecast?latitude=${place.second}&longitude=${place.third}&current=temperature_2m,relative_humidity_2m&timezone=auto"
                val json = org.json.JSONObject(fetchText(url)).getJSONObject("current")
                "${place.first}: ${json.getDouble("temperature_2m").toInt()}°، رطوبت ${json.getInt("relative_humidity_2m")}٪"
            } catch (_: Exception) { null }
        }.joinToString(" | ").ifBlank { "هواشناسی: دریافت اطلاعات ممکن نشد" }
    }

    private fun buildEarthquakeSummary(): String {
        return try {
            val json = org.json.JSONObject(fetchText("https://earthquake.usgs.gov/earthquakes/feed/v1.0/summary/significant_day.geojson"))
            val features = json.optJSONArray("features")
            if (features == null || features.length() == 0) "زلزله مهم جهان: مورد مهمی در ۲۴ ساعت اخیر ثبت نشده"
            else {
                val props = features.getJSONObject(0).getJSONObject("properties")
                val magnitude = props.optDouble("mag", 0.0)
                val place = props.optString("place", "مکان نامشخص")
                "زلزله مهم جهان: ${String.format(java.util.Locale.US, "%.1f", magnitude)} ریشتر، $place"
            }
        } catch (_: Exception) { "زلزله مهم جهان: دریافت اطلاعات ممکن نشد" }
    }

    private fun current()=tabs.getOrNull(active)?.web
    private fun updateTitle(){ tabs.getOrNull(active)?.let { tabTitle.text=it.title.take(32); address.setText(it.web.url ?: address.text) } }
    private fun navigate(){ var u=address.text.toString().trim(); if(u.isEmpty())return; if(!u.contains("://")) u=if(u.contains(".")&&!u.contains(" "))"https://$u" else "https://www.google.com/search?q="+Uri.encode(u); current()?.let { it.settings.userAgentString = userAgentForUrl(u); it.loadUrl(u) }; address.clearFocus() }
    private fun back(){ current()?.let{if(it.canGoBack())it.goBack()} }
    private fun forward(){ current()?.let{if(it.canGoForward())it.goForward()} }
    private fun scroll(up:Boolean){
        val script = if (up) "window.scrollTo({top:0,left:0,behavior:'smooth'})" else "window.scrollTo({top:Math.max(document.documentElement.scrollHeight,document.body.scrollHeight),left:0,behavior:'smooth'})"
        current()?.evaluateJavascript(script, null)
    }
    private fun pageSend(){ current()?.evaluateJavascript("""(()=>{let b=[...document.querySelectorAll('button')].find(x=>!x.disabled&&(/send/i.test(x.getAttribute('aria-label')||'')||/send/i.test(x.getAttribute('data-testid')||'')));if(b)b.click()})()""",null) }
    private fun pageFile(){ current()?.evaluateJavascript("""(()=>{let b=[...document.querySelectorAll('button')].find(x=>{let s=((x.getAttribute('aria-label')||'')+' '+(x.getAttribute('data-testid')||'')).toLowerCase();return s.includes('attach')||s.includes('upload')||s.includes('file')});if(b)b.click()})()""",null) }
    private fun showDownloadDialog(url: String, userAgent: String?, disposition: String?, mimeType: String?, web: WebView) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            toast("این نوع پیوند دانلود مستقیم پشتیبانی نمی‌شود")
            return
        }
        val mime = mimeType?.takeIf { it.isNotBlank() && it != "application/octet-stream" } ?: "application/octet-stream"
        val guessed = URLUtil.guessFileName(url, disposition, mime).ifBlank { "download" }
        val urlInput = EditText(this).apply {
            setSingleLine(true)
            setText(url)
            hint = "پیوند دانلود؛ قابل ویرایش"
            textSize = 12f
        }
        val nameInput = EditText(this).apply {
            setSingleLine(true)
            setText(guessed)
            setSelection(text.length)
            hint = "نام فایل همراه پسوند"
        }
        val details = TextView(this).apply {
            text = "پیوند را در صورت نیاز ویرایش کنید؛ سپس Download یا Save As را انتخاب کنید.\nنوع محتوا: $mime"
            textSize = 12f
            setTextColor(Color.DKGRAY)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(details)
            addView(urlInput, LinearLayout.LayoutParams(-1, dp(52)))
            addView(nameInput, LinearLayout.LayoutParams(-1, dp(52)))
        }
        val dialog = AlertDialog.Builder(this).setTitle("Download / ویرایش نام فایل")
            .setView(content)
            .setNegativeButton("لغو", null)
            .setNeutralButton("Save As", null)
            .setPositiveButton("Download", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val chosen = cleanDownloadName(nameInput.text.toString())
                if (chosen.isBlank()) { nameInput.error = "نام فایل را وارد کن"; return@setOnClickListener }
                val editedUrl = normalizeDownloadUrl(urlInput.text.toString())
                if (editedUrl == null) { urlInput.error = "پیوند معتبر http یا https وارد کنید"; return@setOnClickListener }
                val item = PendingDownload(editedUrl, chosen, mime, userAgent ?: web.settings.userAgentString,
                    CookieManager.getInstance().getCookie(editedUrl), web.url)
                startDownloadManager(item)
                dialog.dismiss()
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val chosen = cleanDownloadName(nameInput.text.toString())
                if (chosen.isBlank()) { nameInput.error = "نام فایل را وارد کن"; return@setOnClickListener }
                val editedUrl = normalizeDownloadUrl(urlInput.text.toString())
                if (editedUrl == null) { urlInput.error = "پیوند معتبر http یا https وارد کنید"; return@setOnClickListener }
                pendingSaveAs = PendingDownload(editedUrl, chosen, mime, userAgent ?: web.settings.userAgentString,
                    CookieManager.getInstance().getCookie(editedUrl), web.url)
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = mime
                    putExtra(Intent.EXTRA_TITLE, chosen)
                }
                try { startActivityForResult(intent, saveAsRequest); dialog.dismiss() }
                catch (_: Exception) { pendingSaveAs = null; toast("پنجره Save As در دسترس نیست") }
            }
        }
        dialog.show()
    }

    private fun normalizeDownloadUrl(raw: String): String? {
        val value = raw.trim()
        if (value.isBlank()) return null
        val normalized = if (value.contains("://")) value else "https://$value"
        val uri = runCatching { Uri.parse(normalized) }.getOrNull() ?: return null
        return normalized.takeIf { uri.scheme == "http" || uri.scheme == "https" }
    }

    private fun cleanDownloadName(raw: String): String {
        val cleaned = raw.trim().replace(Regex("[\\\\/:*?\\\"<>|]"), "_").trim('.')
        return cleaned.take(180)
    }

    private fun startDownloadManager(item: PendingDownload) {
        try {
            val request = DownloadManager.Request(Uri.parse(item.url))
                .setMimeType(item.mime)
                .addRequestHeader("User-Agent", item.userAgent)
                .setTitle(item.fileName)
                .setDescription(item.url)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, item.fileName)
            item.cookies?.takeIf { it.isNotBlank() }?.let { request.addRequestHeader("Cookie", it) }
            item.referer?.takeIf { it.isNotBlank() }?.let { request.addRequestHeader("Referer", it) }
            val id = (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            activeDownloadIds.add(id)
            refreshDownloadIndicator()
            scheduleDownloadPolling()
            toast("دانلود آغاز شد: ${item.fileName}")
        } catch (e: Exception) { toast("شروع دانلود ناموفق بود: ${e.message ?: "خطا"}") }
    }

    private fun beginBlobDownloadIndicator() {
        runOnUiThread { activeBlobDownloads++; refreshDownloadIndicator() }
    }

    private fun finishBlobDownloadIndicator(success: Boolean) {
        runOnUiThread {
            activeBlobDownloads = (activeBlobDownloads - 1).coerceAtLeast(0)
            if (success) showDownloadCompletion()
            refreshDownloadIndicator()
        }
    }

    private fun showDownloadCompletion() {
        downloadCompletionUntil = System.currentTimeMillis() + 3000L
        refreshDownloadIndicator()
    }

    private fun refreshDownloadIndicator() {
        if (!::downloadsButton.isInitialized) return
        val downloading = activeDownloadIds.isNotEmpty() || activeBlobDownloads > 0 || activeSaveAsDownloads > 0
        val completed = !downloading && System.currentTimeMillis() < downloadCompletionUntil
        if (downloading) {
            downloadsButton.text = if (downloadIndicatorFrame) "Downloads ↓" else "Downloads"
            downloadsButton.alpha = if (downloadIndicatorFrame) 1f else 0.72f
            downloadsButton.setTextColor(Color.rgb(20, 52, 76))
        } else if (completed) {
            downloadsButton.text = "Downloads ●"
            downloadsButton.alpha = if (downloadIndicatorFrame) 1f else 0.35f
            downloadsButton.setTextColor(Color.rgb(0, 150, 65))
        } else {
            downloadsButton.text = "Downloads"
            downloadsButton.alpha = 1f
            downloadsButton.setTextColor(Color.rgb(20, 52, 76))
        }
        if (downloading || completed) {
            downloadIndicatorFrame = !downloadIndicatorFrame
            downloadHandler.removeCallbacks(downloadIndicatorTicker)
            downloadHandler.postDelayed(downloadIndicatorTicker, 300L)
        } else {
            downloadHandler.removeCallbacks(downloadIndicatorTicker)
        }
    }

    private val downloadIndicatorTicker = object : Runnable {
        override fun run() {
            refreshDownloadIndicator()
        }
    }

    private fun scheduleDownloadPolling() {
        if (downloadPollRunning) return
        downloadPollRunning = true
        downloadHandler.postDelayed(downloadPoller, 500L)
    }

    private val downloadPoller = object : Runnable {
        override fun run() {
            val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            val iterator = activeDownloadIds.iterator()
            var changed = false
            while (iterator.hasNext()) {
                val id = iterator.next()
                var finished = false
                var successful = false
                try {
                    manager.query(DownloadManager.Query().setFilterById(id)).use { cursor ->
                        if (cursor == null || !cursor.moveToFirst()) {
                            finished = true
                        } else {
                            val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                            if (status == DownloadManager.STATUS_SUCCESSFUL) { finished = true; successful = true }
                            else if (status == DownloadManager.STATUS_FAILED) finished = true
                        }
                    }
                } catch (_: Exception) { finished = true }
                if (finished) {
                    iterator.remove()
                    changed = true
                    if (successful) showDownloadCompletion()
                }
            }
            if (changed) refreshDownloadIndicator()
            if (activeDownloadIds.isNotEmpty()) downloadHandler.postDelayed(this, 500L)
            else { downloadPollRunning = false; refreshDownloadIndicator() }
        }
    }

    private fun saveAsToUri(item: PendingDownload, destination: Uri) {
        activeSaveAsDownloads++
        refreshDownloadIndicator()
        toast("در حال دریافت فایل...")
        downloadExecutor.execute {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(item.url).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 20000
                    readTimeout = 30000
                    setRequestProperty("User-Agent", item.userAgent)
                    item.cookies?.takeIf { it.isNotBlank() }?.let { setRequestProperty("Cookie", it) }
                    item.referer?.takeIf { it.isNotBlank() }?.let { setRequestProperty("Referer", it) }
                }
                val code = connection.responseCode
                if (code !in 200..299) throw Exception("HTTP $code")
                val input = BufferedInputStream(connection.inputStream)
                val output = contentResolver.openOutputStream(destination, "w") ?: throw Exception("مسیر ذخیره باز نشد")
                input.use { source -> BufferedOutputStream(output).use { target -> source.copyTo(target) } }
                runOnUiThread {
                    activeSaveAsDownloads = (activeSaveAsDownloads - 1).coerceAtLeast(0)
                    showDownloadCompletion()
                    refreshDownloadIndicator()
                    toast("ذخیره شد: ${item.fileName}")
                }
            } catch (e: Exception) {
                runOnUiThread {
                    activeSaveAsDownloads = (activeSaveAsDownloads - 1).coerceAtLeast(0)
                    refreshDownloadIndicator()
                    toast("ذخیره ناموفق بود: ${e.message ?: "خطای شبکه"}")
                }
            } finally { connection?.disconnect() }
        }
    }

    private fun showTabs() {
        val labels = tabs.mapIndexed { i, t -> "${i + 1}. ${t.title.take(24)}" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("مدیریت تب‌ها")
            .setItems(labels) { _, index ->
                active = index
                tabs.forEachIndexed { n, tab ->
                    tab.web.visibility = if (n == index) View.VISIBLE else View.GONE
                    if (n == index && !appInBackground) tab.web.onResume()
                    else if (lowPowerEnabled() && prefs.getBoolean("low_power_pause_tabs", true)) tab.web.onPause()
                }
                progress.visibility = View.GONE
                updateTitle()
            }
            .setPositiveButton("تب خالی جدید") { _, _ -> openBlankTab() }
            .setNeutralButton("بستن تب فعال") { _, _ -> closeTab() }
            .setNegativeButton("بستن", null).show()
    }
    private fun closeTab(){ if(tabs.size<=1){current()?.loadUrl("https://chatgpt.com/");return}; val old=tabs.removeAt(active);host.removeView(old.web);old.web.destroy();active=(active-1).coerceAtLeast(0);tabs.forEachIndexed{i,t->t.web.visibility=if(i==active)View.VISIBLE else View.GONE; if(i==active && !appInBackground)t.web.onResume() else if(lowPowerEnabled() && prefs.getBoolean("low_power_pause_tabs",true))t.web.onPause()};updateTitle() }
    private fun savePage(){
        val w=current()?:return
        val formats=arrayOf("Web Archive (.mhtml)","HTML page (.html)","Plain text (.txt)","PDF document (.pdf)")
        val extensions=arrayOf("mhtml","html","txt","pdf")
        val mimes=arrayOf("multipart/related","text/html","text/plain","application/pdf")
        val title=(w.title?:"SBB_Page").replace(Regex("[\\/:*?\"<>|]"),"_").take(70).ifBlank{"SBB_Page"}
        AlertDialog.Builder(this).setTitle("Save Page — انتخاب فرمت")
            .setItems(formats){_,which->
                val fileName=if(title.endsWith("."+extensions[which],true)) title else "$title.${extensions[which]}"
                if(which==3){
                    try { val pm=getSystemService(PRINT_SERVICE) as PrintManager; pm.print(fileName.removeSuffix(".pdf"),w.createPrintDocumentAdapter(fileName),PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).setResolution(PrintAttributes.Resolution("sbb", "SBB PDF", 300, 300)).setMinMargins(PrintAttributes.Margins.NO_MARGINS).build()) }
                    catch(e:Exception){toast("PDF در دسترس نیست: ${e.message}")}
                } else {
                    pendingPageSave=PendingPageSave(w,extensions[which],fileName)
                    val intent=Intent(Intent.ACTION_CREATE_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type=mimes[which];putExtra(Intent.EXTRA_TITLE,fileName)}
                    try{startActivityForResult(intent,pageSaveRequest)}catch(e:Exception){pendingPageSave=null;toast("پنجره Save As باز نشد")}
                }
            }.setNegativeButton("لغو",null).show()
    }
    private fun writePageToUri(item:PendingPageSave,uri:Uri){
        if(item.format=="mhtml"){
            val dir=cacheDir;val temp=java.io.File(dir,"SBB_${System.currentTimeMillis()}.mhtml")
            item.web.saveWebArchive(temp.absolutePath,false){path->runOnUiThread{
                if(path==null){toast("ذخیره MHTML ناموفق بود");return@runOnUiThread}
                try{contentResolver.openOutputStream(uri)?.use{out->temp.inputStream().use{it.copyTo(out)}};toast("صفحه با فرمت MHTML ذخیره شد")}
                catch(e:Exception){toast("ذخیره ناموفق بود: ${e.message}")}
                finally{temp.delete()}
            }}
        }else{
            val script=if(item.format=="txt") "document.body ? document.body.innerText : document.documentElement.innerText" else "'<!doctype html>\n'+document.documentElement.outerHTML"
            item.web.evaluateJavascript("(function(){return encodeURIComponent($script)})()") { encoded->
                try{
                    val value=android.net.Uri.decode(encoded?.trim('"')?:"")
                    contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use{it.write(value)}
                    toast(if(item.format=="txt")"متن صفحه ذخیره شد" else "صفحه HTML ذخیره شد")
                }catch(e:Exception){toast("ذخیره ناموفق بود: ${e.message}")}
            }
        }
    }
    private fun downloads(){ try{startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))}catch(_:Exception){toast("مدیریت دانلود در دسترس نیست")} }
    private fun copy(){ val cm=getSystemService(CLIPBOARD_SERVICE) as ClipboardManager;cm.setPrimaryClip(ClipData.newPlainText("URL",current()?.url?:address.text.toString()));toast("نشانی کپی شد") }
    private fun paste(){ val cm=getSystemService(CLIPBOARD_SERVICE) as ClipboardManager;if(cm.hasPrimaryClip())address.setText(cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?:"") }
    private fun textSize(){ AlertDialog.Builder(this).setTitle("Text Size").setItems(arrayOf("کوچک‌تر","بزرگ‌تر","اندازه عادی")){_,i->val js=when(i){0->"document.body.style.zoom='0.9'";1->"document.body.style.zoom='1.1'";else->"document.body.style.zoom='1'"};current()?.evaluateJavascript(js,null)}.show() }
    private fun fullscreen(){ val f=WindowManager.LayoutParams.FLAG_FULLSCREEN;if(window.attributes.flags and f!=0){window.clearFlags(f);window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_VISIBLE}else{window.addFlags(f);window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY} }
    private fun recordHistory(url: String) {
        if (url.isBlank() || url == "about:blank") return
        val list = readRecords("history")
        val now = System.currentTimeMillis()
        val title = tabs.firstOrNull { it.web === current() }?.title.orEmpty()
        val item = org.json.JSONObject().put("url", url).put("title", title).put("time", now)
        val updated = mutableListOf<org.json.JSONObject>()
        updated.add(item)
        list.filter { it.optString("url") != url }.take(149).forEach { updated.add(it) }
        writeRecords("history", updated)
    }

    private fun readRecords(key: String): MutableList<org.json.JSONObject> {
        val raw = prefs.getString(key, "") ?: ""
        val result = mutableListOf<org.json.JSONObject>()
        if (raw.isBlank()) return result
        try {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) result.add(arr.getJSONObject(i))
        } catch (_: Exception) {
            // Migrate the earlier newline-separated URL format.
            raw.split("\\n").filter { it.isNotBlank() }.forEach { url ->
                result.add(org.json.JSONObject().put("url", url).put("title", Uri.parse(url).host ?: url).put("time", 0L))
            }
        }
        return result
    }

    private fun writeRecords(key: String, records: List<org.json.JSONObject>) {
        val array = org.json.JSONArray()
        records.forEach { array.put(it) }
        prefs.edit().putString(key, array.toString()).apply()
    }

    private fun addFavorite() {
        val url = current()?.url?.takeIf { it.isNotBlank() && it != "about:blank" } ?: return
        val items = readRecords("favorites")
        if (items.none { it.optString("url") == url }) {
            items.add(0, org.json.JSONObject().put("url", url).put("title", current()?.title ?: Uri.parse(url).host))
            writeRecords("favorites", items.take(300))
            toast("نشانک ذخیره شد")
        } else toast("این صفحه قبلاً ذخیره شده است")
    }

    private fun showFavorites() {
        val items = readRecords("favorites")
        if (items.isEmpty()) {
            AlertDialog.Builder(this).setTitle("نشانک‌ها").setMessage("هنوز نشانی ذخیره نشده است.")
                .setPositiveButton("افزودن صفحه فعلی") { _, _ -> addFavorite() }
                .setNegativeButton("بستن", null).show()
            return
        }
        val labels = items.map { it.optString("title").ifBlank { Uri.parse(it.optString("url")).host ?: it.optString("url") } }.toTypedArray()
        AlertDialog.Builder(this).setTitle("نشانک‌ها")
            .setItems(labels) { _, index -> address.setText(items[index].optString("url")); navigate() }
            .setPositiveButton("افزودن صفحه فعلی") { _, _ -> addFavorite() }
            .setNeutralButton("حذف نشانک‌ها") { _, _ ->
                AlertDialog.Builder(this).setMessage("همه نشانک‌ها حذف شوند؟")
                    .setPositiveButton("حذف") { _, _ -> prefs.edit().remove("favorites").apply(); toast("نشانک‌ها حذف شدند") }
                    .setNegativeButton("لغو", null).show()
            }.setNegativeButton("بستن", null).show()
    }

    private fun showHistory() {
        val items = readRecords("history")
        if (items.isEmpty()) {
            AlertDialog.Builder(this).setTitle("History").setMessage("تاریخچه خالی است.")
                .setPositiveButton("باشه", null).show()
            return
        }
        val labels = items.map { item ->
            val url = item.optString("url")
            val hostName = Uri.parse(url).host ?: url
            val stamp = item.optLong("time", 0L)
            val date = if (stamp > 0L) dateFormat.format(java.util.Date(stamp)) else "تاریخ نامشخص"
            val kind = if (url.startsWith("https://")) "HTTPS" else if (url.startsWith("http://")) "HTTP" else "محلی"
            "$date  •  $kind\n$hostName"
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle("History • ${items.size}")
            .setItems(labels) { _, index -> address.setText(items[index].optString("url")); navigate() }
            .setNeutralButton("پاک‌کردن تاریخچه") { _, _ ->
                AlertDialog.Builder(this).setMessage("تاریخچه پاک شود؟")
                    .setPositiveButton("پاک‌کردن") { _, _ -> prefs.edit().remove("history").apply(); toast("تاریخچه پاک شد") }
                    .setNegativeButton("لغو", null).show()
            }.setNegativeButton("بستن", null).show()
    }

    private fun exportFavorites() {
        val items = readRecords("favorites")
        if (items.isEmpty()) { toast("نشانکی برای خروجی وجود ندارد"); return }
        val array = org.json.JSONArray()
        items.forEach { array.put(it) }
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "SBB_Bookmarks.json")
        }
        try {
            pendingExportJson = array.toString(2)
            startActivityForResult(intent, documentExportRequest)
        } catch (_: Exception) {
            pendingExportJson = null
            toast("ساخت فایل خروجی ممکن نشد")
        }
    }
    private var pendingExportJson: String? = null

    private fun chooseFont() {
        val fonts = arrayOf("خودکار؛ تشخیص زبان صفحه", "پیش‌فرض دستگاه", "فارسی", "تایلندی", "هندی", "چینی", "فرانسوی", "آمریکایی", "کره‌ای")
        val files = arrayOf("", "__device__", "Persian.ttf", "Thai.ttf", "Hindi.ttf", "Chinese.ttf", "French.ttf", "American.ttf", "Korean.ttf")
        AlertDialog.Builder(this).setTitle("فونت صفحه‌ها").setItems(fonts) { _, index ->
            prefs.edit().putString("web_font", files[index]).apply()
            applyWebFont(current())
            toast(if (index == 1) "فونت پیش‌فرض دستگاه فعال شد" else if (index == 0) "انتخاب خودکار فونت فعال شد" else "فونت ${fonts[index]} فعال شد")
        }.show()
    }

    private fun applyWebFont(web: WebView?) {
        // A manually selected font wins. If the user leaves the setting on the
        // device default, select the bundled local font from the page language
        // or the scripts actually present in its text.
        val selectedFile = prefs.getString("web_font", "") ?: ""
        if (selectedFile == "__device__") {
            web?.evaluateJavascript("document.getElementById('sbb-user-font')?.remove()", null)
            return
        }
        val js = """(function(){
            const selected = ${org.json.JSONObject.quote(selectedFile)};
            const lang = (document.documentElement.lang || navigator.language || '').toLowerCase();
            const sample = ((document.body && document.body.innerText) || '').slice(0, 16000);
            let file = selected;
            if (!file) {
                if (/^(fa|ar|ur)(-|$)/.test(lang) || /[\u0600-\u06ff\ufb50-\ufeff]/.test(sample)) file = 'Persian.ttf';
                else if (/^th(-|$)/.test(lang) || /[\u0e00-\u0e7f]/.test(sample)) file = 'Thai.ttf';
                else if (/^(hi|mr|ne)(-|$)/.test(lang) || /[\u0900-\u097f\ua8e0-\ua8ff]/.test(sample)) file = 'Hindi.ttf';
                else if (/^zh(-|$)/.test(lang) || /[\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff]/.test(sample)) file = 'Chinese.ttf';
                else if (/^ko(-|$)/.test(lang) || /[\uac00-\ud7af\u1100-\u11ff]/.test(sample)) file = 'Korean.ttf';
                else if (/^fr(-|$)/.test(lang)) file = 'French.ttf';
                else if (/^(en|en-|$)/.test(lang) || /[\u0000-\u024f]/.test(sample)) file = 'American.ttf';
            }
            const old = document.getElementById('sbb-user-font');
            if (!file) { if (old) old.remove(); return; }
            const allowed = ['Persian.ttf','Thai.ttf','Hindi.ttf','Chinese.ttf','French.ttf','American.ttf','Korean.ttf'];
            if (!allowed.includes(file)) return;
            let style = old;
            if (!style) { style = document.createElement('style'); style.id = 'sbb-user-font'; (document.head || document.documentElement).appendChild(style); }
            style.textContent = "@font-face{font-family:'SBBUserFont';src:url('https://sbb-assets.local/" + file + "') format('truetype');font-display:swap} body{font-family:'SBBUserFont',sans-serif !important}";
        })()""".trimIndent()
        web?.evaluateJavascript(js, null)
    }

    private fun setup() {
        val options = arrayOf("ذخیره صفحه فعلی در نشانک‌ها", "نمایش / مدیریت نشانک‌ها", "Export نشانک‌ها (JSON)",
            "انتخاب فونت صفحه‌ها", "بازنشانی اندازه متن", "تغییر حالت موبایل / دسکتاپ", "روشن / خاموش کردن Low Power", "تنظیمات Low Power", "صفحه اصلی ChatGPT", "اطلاعات SBB")
        AlertDialog.Builder(this).setTitle("Setup").setItems(options) { _, i ->
            when (i) {
                0 -> addFavorite()
                1 -> showFavorites()
                2 -> exportFavorites()
                3 -> chooseFont()
                4 -> current()?.evaluateJavascript("document.body.style.zoom='1'", null)
                5 -> {
                    val desktop = !prefs.getBoolean("desktop_mode", false)
                    prefs.edit().putBoolean("desktop_mode", desktop).apply()
                    tabs.forEach { tab ->
                        tab.web.settings.userAgentString = if (desktop) desktopUserAgent else mobileChromeUserAgent()
                        tab.web.reload()
                    }
                    toast(if (desktop) "حالت دسکتاپ فعال شد" else "حالت موبایل فعال شد")
                }
                6 -> toggleLowPower()
                7 -> lowPowerSetup()
                8 -> { address.setText("https://chatgpt.com/"); navigate() }
                9 -> AlertDialog.Builder(this).setMessage("SBB Android Browser").setPositiveButton("باشه", null).show()
            }
        }.setNegativeButton("بستن", null).show()
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==fileRequest){fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode,data));fileCallback=null}
        if(requestCode==saveAsRequest){
            val item = pendingSaveAs; pendingSaveAs = null
            if(resultCode==RESULT_OK && data?.data!=null && item!=null) saveAsToUri(item,data.data!!)
            else if(item!=null) toast("ذخیره لغو شد")
        }
        if(requestCode==pageSaveRequest){
            val item=pendingPageSave; pendingPageSave=null
            if(resultCode==RESULT_OK && data?.data!=null && item!=null) writePageToUri(item,data.data!!)
            else if(item!=null) toast("ذخیره صفحه لغو شد")
        }
        if (requestCode == smsConsentRequest) {
            if (resultCode == RESULT_OK) acceptSmsCode(data?.getStringExtra(SmsRetriever.EXTRA_SMS_MESSAGE))
            else { pendingOtpHost = null; toast("تأیید دریافت پیامک لغو شد") }
        }
        if(requestCode==blobSaveAsRequest){
            val file=pendingBlobFile; pendingBlobFile=null
            if(resultCode==RESULT_OK && data?.data!=null && file!=null) copyBlobToUri(file,data.data!!)
            else { file?.delete(); if(file!=null) toast("ذخیره دانلود لغو شد") }
        }
        if(requestCode==documentExportRequest) {
            val json = pendingExportJson
            pendingExportJson = null
            if(resultCode == RESULT_OK && data?.data != null && json != null) {
                try {
                    contentResolver.openOutputStream(data.data!!)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(json) }
                    toast("فایل نشانک‌ها ذخیره شد")
                } catch (e: Exception) { toast("ذخیره خروجی ناموفق بود: ${e.message}") }
            }
        }
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == webMediaPermissionRequest) {
            val request = pendingWebPermission
            pendingWebPermission = null
            if (request != null) {
                val allGranted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
                if (allGranted) request.grant(request.resources) else request.deny()
            }
        }
    }

    override fun onPause() {
        appInBackground = true
        tabs.forEach { it.web.onPause() }
        super.onPause()
    }
    override fun onResume() {
        super.onResume()
        appInBackground = false
        tabs.forEachIndexed { index, tab ->
            if (index == active) tab.web.onResume()
            else if (lowPowerEnabled() && prefs.getBoolean("low_power_pause_tabs", true)) tab.web.onPause()
        }
    }
    override fun onBackPressed(){val w=current();if(w?.canGoBack()==true)w.goBack()else if(tabs.size>1)closeTab()else super.onBackPressed()}
    override fun onDestroy(){
        downloadHandler.removeCallbacksAndMessages(null)
        newsHandler.removeCallbacksAndMessages(null)
        newsExecutor.shutdownNow()
        if (smsReceiverRegistered) try { unregisterReceiver(smsConsentReceiver) } catch (_: Exception) {}
        tabs.forEach{it.web.destroy()}
        downloadExecutor.shutdown()
        super.onDestroy()
    }
    private fun button(label:String,size:Float,bg:Int,action:()->Unit)=Button(this).apply{text=label;textSize=size;isAllCaps=false;setTextColor(Color.rgb(20,52,76));setPadding(dp(1),0,dp(1),0);minWidth=0;minimumWidth=0;minHeight=0;minimumHeight=0;setBackgroundColor(bg);setOnClickListener{action()}}
    private fun weight(w:Float,h:Int)=LinearLayout.LayoutParams(0,dp(h),w)
    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
    private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_SHORT).show()
}
