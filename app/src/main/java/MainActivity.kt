package com.sbb.browser

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.print.PrintAttributes
import android.print.PrintManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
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

class MainActivity : Activity() {
    private data class Tab(val web: WebView, var title: String = "تب جدید")
    private val tabs = mutableListOf<Tab>()
    private var active = 0
    private lateinit var address: EditText
    private lateinit var host: FrameLayout
    private lateinit var progress: ProgressBar
    private lateinit var tabTitle: TextView
    private lateinit var downloadsButton: Button
    private val downloadHandler = Handler(Looper.getMainLooper())
    private val activeDownloadIds = linkedSetOf<Long>()
    private var activeBlobDownloads = 0
    private var activeSaveAsDownloads = 0
    private var downloadCompletionUntil = 0L
    private var downloadIndicatorFrame = false
    private var downloadPollRunning = false
    private var fileCallback: ValueCallback<Array<Uri>>? = null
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
        downloadsButton = button("Downloads", 12f, Color.rgb(255,224,75)) { downloads() }
        top.addView(downloadsButton, weight(.82f,48))
        top.addView(button("Save\nPage", 13f, Color.rgb(255,183,115)) { savePage() }, weight(.72f,48))
        top.addView(View(this).apply { setBackgroundColor(Color.rgb(190,125,75)) }, LinearLayout.LayoutParams(dp(1), dp(32)))
        top.addView(button("Setup", 17f, Color.rgb(255,183,115)) { setup() }, weight(.72f,48))
        root.addView(top, LinearLayout.LayoutParams(-1, dp(50)))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Color.rgb(255,225,194)) }
        row.addView(button("Tabs",20f,Color.rgb(255,132,0)) { showTabs() }, weight(.72f,52))
        tabTitle = TextView(this).apply { text = "نوار تب ها"; textSize = 25f; gravity = Gravity.CENTER; maxLines = 1; setTextColor(Color.rgb(28,76,105)); setBackgroundColor(Color.rgb(255,238,218)) }
        row.addView(tabTitle, LinearLayout.LayoutParams(0,dp(52),3f))
        row.addView(button("BACK",17f,Color.rgb(255,132,0)) { back() }, weight(.60f,52))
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
            "Up" to { scroll(true) }, "Down" to { scroll(false) }, "Favorites" to { saved("favorites","Favorites") },
            "History" to { saved("history","History") }, "Text\nSize" to { textSize() }, "Full\nScreen" to { fullscreen() },
            "Copy" to { copy() }, "Past" to { paste() }, "Files" to { pageFile() }
        )
        // Keep the screenshot's exact bottom-toolbar order: the page attachment action
        // is labeled Files near the right edge; Send is the large, final button.
        items.forEachIndexed { i, item ->
            bottom.addView(
                button(item.first, if(i==2||i==3) 10f else 14f, if(i%2==0) Color.rgb(255,247,208) else Color.rgb(255,239,180), item.second),
                LinearLayout.LayoutParams(0, dp(86), if (i == 8) 1.25f else 0.85f)
            )
        }
        bottom.addView(View(this).apply { setBackgroundColor(Color.rgb(190,160,105)) }, LinearLayout.LayoutParams(dp(1), dp(62)))
        bottom.addView(
            button("Send",24f,Color.rgb(255,247,208)) { pageSend() },
            LinearLayout.LayoutParams(0,dp(86),1.70f)
        )
        root.addView(bottom, LinearLayout.LayoutParams(-1,dp(88)))
        root.addView(TextView(this).apply { text="نوار اخبار"; textSize=14f; gravity=Gravity.CENTER; setTextColor(Color.rgb(28,76,105)); setBackgroundColor(Color.rgb(205,225,243)) }, LinearLayout.LayoutParams(-1,dp(28)))
        setContentView(root)
        newTab("https://chatgpt.com/")
    }

    private fun newTab(url: String) {
        val web = WebView(this)
        web.settings.javaScriptEnabled = true; web.settings.domStorageEnabled = true
        web.settings.loadsImagesAutomatically = true; web.settings.builtInZoomControls = true; web.settings.displayZoomControls = false
        web.settings.userAgentString = if (prefs.getBoolean("desktop_mode", false)) desktopUserAgent else WebSettings.getDefaultUserAgent(this)
        web.addJavascriptInterface(BlobDownloadBridge(), "SBBDownloadBridge")
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(v: WebView?, u: String?, icon: android.graphics.Bitmap?) { if (isActive(web)) { progress.progress=0; progress.visibility=View.VISIBLE; u?.let { address.setText(it) } } }
            override fun onPageFinished(v: WebView?, u: String?) {
                installBlobDownloadSupport(web)
                if (isActive(web)) { progress.progress=100; progress.postDelayed({ if(progress.progress==100) progress.visibility=View.GONE },250); u?.let { address.setText(it); prefs.edit().putString("last",it).apply(); recordHistory(it) }; updateTitle() }
            }
            override fun shouldOverrideUrlLoading(v: WebView?, r: WebResourceRequest?): Boolean {
                val uri=r?.url ?: return false
                if(uri.scheme=="http"||uri.scheme=="https") return false
                return try { startActivity(Intent(Intent.ACTION_VIEW,uri)); true } catch (_:Exception) { true }
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(v: WebView?, p: Int) { if(isActive(web)) { progress.progress=p; progress.visibility=if(p in 1..99) View.VISIBLE else if(p==100) View.GONE else progress.visibility } }
            override fun onReceivedTitle(v: WebView?, title: String?) { tabs.firstOrNull{it.web===web}?.title=title ?: "تب جدید"; if(isActive(web)) updateTitle() }
            override fun onShowFileChooser(v: WebView?, cb: ValueCallback<Array<Uri>>?, params: FileChooserParams?): Boolean {
                fileCallback?.onReceiveValue(null); fileCallback=cb
                return try { startActivityForResult(params?.createIntent(),fileRequest); true } catch (_:Exception) { fileCallback=null; false }
            }
        }
        web.setDownloadListener { u, agent, disposition, mime, _ ->
            if (u.startsWith("blob:") || u.startsWith("data:")) {
                web.evaluateJavascript("window.SBBDownloadFromUrl && window.SBBDownloadFromUrl(${org.json.JSONObject.quote(u)}, ${org.json.JSONObject.quote(URLUtil.guessFileName(u, disposition, mime))}, ${org.json.JSONObject.quote(mime ?: "application/octet-stream")})", null)
            } else showDownloadDialog(u, agent, disposition, mime, web)
        }
        tabs.add(Tab(web)); active=tabs.lastIndex; host.addView(web,FrameLayout.LayoutParams(-1,-1)); address.setText(url); web.loadUrl(url); updateTitle()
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
    private fun current()=tabs.getOrNull(active)?.web
    private fun updateTitle(){ tabs.getOrNull(active)?.let { tabTitle.text=it.title.take(32); address.setText(it.web.url ?: address.text) } }
    private fun navigate(){ var u=address.text.toString().trim(); if(u.isEmpty())return; if(!u.contains("://")) u=if(u.contains(".")&&!u.contains(" "))"https://$u" else "https://www.google.com/search?q="+Uri.encode(u); current()?.loadUrl(u); address.clearFocus() }
    private fun back(){ current()?.let{if(it.canGoBack())it.goBack()} }
    private fun forward(){ current()?.let{if(it.canGoForward())it.goForward()} }
    private fun scroll(up:Boolean){ current()?.evaluateJavascript(if(up)"window.scrollBy(0,-Math.max(300,innerHeight*.8))" else "window.scrollBy(0,Math.max(300,innerHeight*.8))",null) }
    private fun pageSend(){ current()?.evaluateJavascript("""(()=>{let b=[...document.querySelectorAll('button')].find(x=>!x.disabled&&(/send/i.test(x.getAttribute('aria-label')||'')||/send/i.test(x.getAttribute('data-testid')||'')));if(b)b.click()})()""",null) }
    private fun pageFile(){ current()?.evaluateJavascript("""(()=>{let b=[...document.querySelectorAll('button')].find(x=>{let s=((x.getAttribute('aria-label')||'')+' '+(x.getAttribute('data-testid')||'')).toLowerCase();return s.includes('attach')||s.includes('upload')||s.includes('file')});if(b)b.click()})()""",null) }
    private fun showDownloadDialog(url: String, userAgent: String?, disposition: String?, mimeType: String?, web: WebView) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            toast("این نوع پیوند دانلود مستقیم پشتیبانی نمی‌شود")
            return
        }
        val mime = mimeType?.takeIf { it.isNotBlank() && it != "application/octet-stream" } ?: "application/octet-stream"
        val guessed = URLUtil.guessFileName(url, disposition, mime).ifBlank { "download" }
        val nameInput = EditText(this).apply {
            setSingleLine(true)
            setText(guessed)
            setSelection(text.length)
            hint = "نام فایل همراه پسوند"
        }
        val details = TextView(this).apply {
            text = "نام و پسوند تشخیص‌داده‌شده:\n$guessed\n\nپیوند دانلود:\n$url\n\nنوع محتوا: $mime"
            textSize = 12f
            setTextColor(Color.DKGRAY)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(details)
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
                val item = PendingDownload(url, chosen, mime, userAgent ?: web.settings.userAgentString,
                    CookieManager.getInstance().getCookie(url), web.url)
                startDownloadManager(item)
                dialog.dismiss()
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val chosen = cleanDownloadName(nameInput.text.toString())
                if (chosen.isBlank()) { nameInput.error = "نام فایل را وارد کن"; return@setOnClickListener }
                pendingSaveAs = PendingDownload(url, chosen, mime, userAgent ?: web.settings.userAgentString,
                    CookieManager.getInstance().getCookie(url), web.url)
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

    private fun showTabs(){ val names=(tabs.mapIndexed{i,t->"${i+1}. ${t.title}"}+"+ تب جدید").toTypedArray(); AlertDialog.Builder(this).setTitle("Tabs").setItems(names){_,i->if(i==tabs.size)newTab("https://chatgpt.com/")else{active=i;tabs.forEachIndexed{n,t->t.web.visibility=if(n==i)View.VISIBLE else View.GONE};progress.visibility=View.GONE;updateTitle()}}.setNeutralButton("بستن تب فعال"){_,_->closeTab()}.setNegativeButton("بستن",null).show() }
    private fun closeTab(){ if(tabs.size<=1){current()?.loadUrl("https://chatgpt.com/");return}; val old=tabs.removeAt(active);host.removeView(old.web);old.web.destroy();active=(active-1).coerceAtLeast(0);tabs.forEachIndexed{i,t->t.web.visibility=if(i==active)View.VISIBLE else View.GONE};updateTitle() }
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
    private fun recordHistory(url:String){ val old=prefs.getString("history","")!!.split("\n").filter{it.isNotBlank()}; prefs.edit().putString("history",(listOf(url)+old).distinct().take(150).joinToString("\n")).apply() }
    private fun saved(key:String,title:String){ val values=prefs.getString(key,"")!!.split("\n").filter{it.isNotBlank()};AlertDialog.Builder(this).setTitle(title).setItems(values.toTypedArray()){_,i->address.setText(values[i]);navigate()}.setPositiveButton("افزودن صفحه فعلی"){_,_->val u=current()?.url?:return@setPositiveButton; prefs.edit().putString(key,(listOf(u)+values).distinct().take(100).joinToString("\n")).apply();toast("ذخیره شد")}.setNegativeButton("بستن",null).show() }
    private fun setup(){ AlertDialog.Builder(this).setTitle("Setup").setItems(arrayOf("افزودن صفحه فعلی به Favorites","بازنشانی اندازه متن","تغییر حالت موبایل / دسکتاپ","صفحه اصلی ChatGPT","اطلاعات SBB")){_,i->when(i){0->{val u=current()?.url?:return@setItems;val old=prefs.getString("favorites","")!!.split("\n").filter{it.isNotBlank()};prefs.edit().putString("favorites",(listOf(u)+old).distinct().joinToString("\n")).apply();toast("به Favorites افزوده شد")};1->current()?.evaluateJavascript("document.body.style.zoom='1'",null);2->{
            val desktop = !prefs.getBoolean("desktop_mode", false)
            prefs.edit().putBoolean("desktop_mode", desktop).apply()
            tabs.forEach { tab -> tab.web.settings.userAgentString = if (desktop) desktopUserAgent else WebSettings.getDefaultUserAgent(this); tab.web.reload() }
            toast(if (desktop) "حالت دسکتاپ فعال شد" else "حالت موبایل فعال شد")
        };3->{address.setText("https://chatgpt.com/");navigate()};4->AlertDialog.Builder(this).setMessage("SBB Android Browser").setPositiveButton("باشه",null).show()}}.setNegativeButton("بستن",null).show() }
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
        if(requestCode==blobSaveAsRequest){
            val file=pendingBlobFile; pendingBlobFile=null
            if(resultCode==RESULT_OK && data?.data!=null && file!=null) copyBlobToUri(file,data.data!!)
            else { file?.delete(); if(file!=null) toast("ذخیره دانلود لغو شد") }
        }
    }
    override fun onBackPressed(){val w=current();if(w?.canGoBack()==true)w.goBack()else if(tabs.size>1)closeTab()else super.onBackPressed()}
    override fun onDestroy(){downloadHandler.removeCallbacksAndMessages(null);tabs.forEach{it.web.destroy()};downloadExecutor.shutdown();super.onDestroy()}
    private fun button(label:String,size:Float,bg:Int,action:()->Unit)=Button(this).apply{text=label;textSize=size;isAllCaps=false;setTextColor(Color.rgb(20,52,76));setPadding(dp(1),0,dp(1),0);minWidth=0;minimumWidth=0;minHeight=0;minimumHeight=0;setBackgroundColor(bg);setOnClickListener{action()}}
    private fun weight(w:Float,h:Int)=LinearLayout.LayoutParams(0,dp(h),w)
    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
    private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_SHORT).show()
}
