
package com.sbb.browser

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.*
import android.widget.*

class MainActivity : Activity() {
    private data class Tab(val web: WebView, var title: String = "تب جدید")
    private val tabs = mutableListOf<Tab>()
    private var active = 0
    private lateinit var address: EditText
    private lateinit var host: FrameLayout
    private lateinit var progress: ProgressBar
    private lateinit var tabTitle: TextView
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private val fileRequest = 701
    private val prefs by lazy { getSharedPreferences("sbb", MODE_PRIVATE) }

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
        top.addView(button("Downloads", 12f, Color.rgb(255,224,75)) { downloads() }, weight(.82f,48))
        top.addView(button("Save\nPage", 13f, Color.rgb(255,183,115)) { savePage() }, weight(.72f,48))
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
                LinearLayout.LayoutParams(0, dp(48), if (i == 8) 1.25f else 0.85f)
            )
        }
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
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(v: WebView?, u: String?, icon: android.graphics.Bitmap?) { if (isActive(web)) { progress.progress=0; progress.visibility=View.VISIBLE; u?.let { address.setText(it) } } }
            override fun onPageFinished(v: WebView?, u: String?) { if (isActive(web)) { progress.progress=100; progress.postDelayed({ if(progress.progress==100) progress.visibility=View.GONE },250); u?.let { address.setText(it); prefs.edit().putString("last",it).apply(); recordHistory(it) }; updateTitle() } }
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
        web.setDownloadListener { u,agent,disposition,mime,_ -> try {
            val name=URLUtil.guessFileName(u,disposition,mime)
            val req=DownloadManager.Request(Uri.parse(u)).setMimeType(mime).addRequestHeader("User-Agent",agent).setTitle(name)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,name)
            (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(req); toast("دانلود آغاز شد")
        } catch (_:Exception) { toast("شروع دانلود ممکن نشد") } }
        tabs.add(Tab(web)); active=tabs.lastIndex; host.addView(web,FrameLayout.LayoutParams(-1,-1)); address.setText(url); web.loadUrl(url); updateTitle()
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
    private fun showTabs(){ val names=(tabs.mapIndexed{i,t->"${i+1}. ${t.title}"}+"+ تب جدید").toTypedArray(); AlertDialog.Builder(this).setTitle("Tabs").setItems(names){_,i->if(i==tabs.size)newTab("https://chatgpt.com/")else{active=i;tabs.forEachIndexed{n,t->t.web.visibility=if(n==i)View.VISIBLE else View.GONE};progress.visibility=View.GONE;updateTitle()}}.setNeutralButton("بستن تب فعال"){_,_->closeTab()}.setNegativeButton("بستن",null).show() }
    private fun closeTab(){ if(tabs.size<=1){current()?.loadUrl("https://chatgpt.com/");return}; val old=tabs.removeAt(active);host.removeView(old.web);old.web.destroy();active=(active-1).coerceAtLeast(0);tabs.forEachIndexed{i,t->t.web.visibility=if(i==active)View.VISIBLE else View.GONE};updateTitle() }
    private fun savePage(){ val w=current()?:return; val dir=getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?:filesDir; w.saveWebArchive(dir.absolutePath+"/SBB_"+System.currentTimeMillis()+".mhtml",false){p->runOnUiThread{toast(if(p!=null)"صفحه ذخیره شد" else "ذخیره صفحه ناموفق بود")}} }
    private fun downloads(){ try{startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))}catch(_:Exception){toast("مدیریت دانلود در دسترس نیست")} }
    private fun copy(){ val cm=getSystemService(CLIPBOARD_SERVICE) as ClipboardManager;cm.setPrimaryClip(ClipData.newPlainText("URL",current()?.url?:address.text.toString()));toast("نشانی کپی شد") }
    private fun paste(){ val cm=getSystemService(CLIPBOARD_SERVICE) as ClipboardManager;if(cm.hasPrimaryClip())address.setText(cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?:"") }
    private fun textSize(){ AlertDialog.Builder(this).setTitle("Text Size").setItems(arrayOf("کوچک‌تر","بزرگ‌تر","اندازه عادی")){_,i->val js=when(i){0->"document.body.style.zoom='0.9'";1->"document.body.style.zoom='1.1'";else->"document.body.style.zoom='1'"};current()?.evaluateJavascript(js,null)}.show() }
    private fun fullscreen(){ val f=WindowManager.LayoutParams.FLAG_FULLSCREEN;if(window.attributes.flags and f!=0){window.clearFlags(f);window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_VISIBLE}else{window.addFlags(f);window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY} }
    private fun recordHistory(url:String){ val old=prefs.getString("history","")!!.split("\n").filter{it.isNotBlank()}; prefs.edit().putString("history",(listOf(url)+old).distinct().take(150).joinToString("\n")).apply() }
    private fun saved(key:String,title:String){ val values=prefs.getString(key,"")!!.split("\n").filter{it.isNotBlank()};AlertDialog.Builder(this).setTitle(title).setItems(values.toTypedArray()){_,i->address.setText(values[i]);navigate()}.setPositiveButton("افزودن صفحه فعلی"){_,_->val u=current()?.url?:return@setPositiveButton; prefs.edit().putString(key,(listOf(u)+values).distinct().take(100).joinToString("\n")).apply();toast("ذخیره شد")}.setNegativeButton("بستن",null).show() }
    private fun setup(){ AlertDialog.Builder(this).setTitle("Setup").setItems(arrayOf("افزودن صفحه فعلی به Favorites","بازنشانی اندازه متن","صفحه اصلی ChatGPT","اطلاعات SBB")){_,i->when(i){0->{val u=current()?.url?:return@setItems;val old=prefs.getString("favorites","")!!.split("\n").filter{it.isNotBlank()};prefs.edit().putString("favorites",(listOf(u)+old).distinct().joinToString("\n")).apply();toast("به Favorites افزوده شد")};1->current()?.evaluateJavascript("document.body.style.zoom='1'",null);2->{address.setText("https://chatgpt.com/");navigate()};3->AlertDialog.Builder(this).setMessage("SBB Android Browser").setPositiveButton("باشه",null).show()}}.setNegativeButton("بستن",null).show() }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){super.onActivityResult(requestCode,resultCode,data);if(requestCode==fileRequest){fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode,data));fileCallback=null}}
    override fun onBackPressed(){val w=current();if(w?.canGoBack()==true)w.goBack()else if(tabs.size>1)closeTab()else super.onBackPressed()}
    override fun onDestroy(){tabs.forEach{it.web.destroy()};super.onDestroy()}
    private fun button(label:String,size:Float,bg:Int,action:()->Unit)=Button(this).apply{text=label;textSize=size;isAllCaps=false;setTextColor(Color.rgb(20,52,76));setPadding(dp(1),0,dp(1),0);minWidth=0;minimumWidth=0;minHeight=0;minimumHeight=0;setBackgroundColor(bg);setOnClickListener{action()}}
    private fun weight(w:Float,h:Int)=LinearLayout.LayoutParams(0,dp(h),w)
    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
    private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_SHORT).show()
}
