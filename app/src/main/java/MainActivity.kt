package com.sbb.browser

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.webkit.*
import android.widget.Button
import android.widget.LinearLayout

class MainActivity : Activity() {
    private lateinit var browser: WebView
    private var fileCallback: ValueCallback<Array<android.net.Uri>>? = null
    private val fileRequest = 701

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        browser = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = WebViewClient()
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView?,
                    callback: ValueCallback<Array<android.net.Uri>>?,
                    params: FileChooserParams?
                ): Boolean {
                    fileCallback?.onReceiveValue(null)
                    fileCallback = callback
                    return try {
                        startActivityForResult(params?.createIntent(), fileRequest)
                        true
                    } catch (_: Exception) {
                        fileCallback = null
                        false
                    }
                }
            }
            loadUrl("https://chatgpt.com/")
        }

        val send = Button(this).apply {
            text = "Send"
            isAllCaps = false
            setOnClickListener { clickPageSend() }
        }
        val file = Button(this).apply {
            text = "File"
            isAllCaps = false
            setOnClickListener { clickPageFile() }
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(send, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(file, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(browser, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(controls, LinearLayout.LayoutParams(-1, dp(52)))
        })
    }

    private fun clickPageSend() {
        browser.evaluateJavascript("""
            (function() {
              const candidates = [...document.querySelectorAll('button')];
              const b = candidates.find(x => !x.disabled &&
                (/send/i.test(x.getAttribute('aria-label') || '') ||
                 /send/i.test(x.getAttribute('data-testid') || '')));
              if (b) b.click();
            })();
        """.trimIndent(), null)
    }

    private fun clickPageFile() {
        browser.evaluateJavascript("""
            (function() {
              const b = [...document.querySelectorAll('button')].find(x => {
                const s = ((x.getAttribute('aria-label') || '') + ' ' +
                           (x.getAttribute('data-testid') || '')).toLowerCase();
                return s.includes('attach') || s.includes('upload') || s.includes('file');
              });
              if (b) b.click();
            })();
        """.trimIndent(), null)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == fileRequest) {
            fileCallback?.onReceiveValue(
                WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            )
            fileCallback = null
        }
    }

    override fun onBackPressed() {
        if (::browser.isInitialized && browser.canGoBack()) browser.goBack()
        else super.onBackPressed()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
