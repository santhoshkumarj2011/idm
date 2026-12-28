package com.idmlite.wrapper

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.os.Message
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var urlBar: EditText
    private lateinit var progressBar: ProgressBar

    private val queueUrl = "http://127.0.0.1:8080"
    private val idmAddEndpoint = "http://127.0.0.1:8080/api/add"

    private val snifferJs = """
        (function() {
          if (window.__idmSnifferInstalled) return;
          window.__idmSnifferInstalled = true;
          const seen = new Set();
          const mediaRe = /\.(mkv|mp4|webm|m3u8|mpd|zip|rar|7z|apk)(\?|#|$)/i;

          function report(rawUrl, fallbackName) {
            if (!rawUrl || typeof rawUrl !== 'string') return;
            let absUrl = rawUrl;
            try { absUrl = new URL(rawUrl, location.href).href; } catch (e) {}
            if (!/^https?:\/\//i.test(absUrl)) return;
            if (!mediaRe.test(absUrl) || seen.has(absUrl)) return;
            seen.add(absUrl);
            const name = fallbackName || decodeURIComponent(absUrl.split('/').pop().split('?')[0] || 'download.bin');
            if (window.IdmBridge && window.IdmBridge.sendToIdm) {
              window.IdmBridge.sendToIdm(absUrl, name);
            }
          }

          const origFetch = window.fetch;
          if (origFetch) {
            window.fetch = function(...args) {
              const reqUrl = typeof args[0] === 'string' ? args[0] : (args[0] && args[0].url);
              report(reqUrl);
              return origFetch.apply(this, args).then(res => {
                report(res.url);
                return res;
              });
            };
          }

          const origOpen = XMLHttpRequest.prototype.open;
          XMLHttpRequest.prototype.open = function(method, url) {
            this.addEventListener('load', function() {
              report(this.responseURL || url);
            });
            return origOpen.apply(this, arguments);
          };

          function scanDom() {
            document.querySelectorAll('a[href], video[src], source[src], [data-src]').forEach(el => {
              const candidate = el.href || el.currentSrc || el.src || el.getAttribute('data-src');
              report(candidate, el.getAttribute('download') || '');
            });
          }

          document.addEventListener('click', function(e) {
            const el = e.target && e.target.closest ? e.target.closest('a,button,[data-url],[data-href]') : null;
            if (!el) return;
            const candidate = el.href || el.getAttribute('data-url') || el.getAttribute('data-href');
            if (candidate && mediaRe.test(candidate)) {
              e.preventDefault();
              e.stopPropagation();
              report(candidate, el.getAttribute('download') || '');
            }
          }, true);

          const startObserver = () => {
            scanDom();
            if (!document.body) return;
            new MutationObserver(scanDom).observe(document.body, { childList: true, subtree: true });
          };
          if (document.readyState === 'loading') {
            document.addEventListener('DOMContentLoaded', startObserver);
          } else {
            startObserver();
          }
        })();
    """.trimIndent()

    inner class IdmBridge {
        @JavascriptInterface
        fun sendToIdm(url: String, filename: String) {
            runOnUiThread {
                if (!isHttpOrHttps(url) || isAdOrSpam(url)) return@runOnUiThread
                val cookie = CookieManager.getInstance().getCookie(url) ?: ""
                val cleanName = filename.ifBlank {
                    URLUtil.guessFileName(url, null, null)
                }
                Toast.makeText(
                    this@MainActivity,
                    "Sniffed: $cleanName",
                    Toast.LENGTH_SHORT
                ).show()
                postToIdmWeb(
                    url = url,
                    filename = cleanName,
                    cookie = cookie,
                    userAgent = webView.settings.userAgentString
                )
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1E293B"))
            setPadding(12, 10, 12, 10)
        }

        val backBtn = Button(this).apply {
            text = "Back"
            textSize = 12f
            setOnClickListener {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    loadPage(queueUrl)
                }
            }
        }

        urlBar = EditText(this).apply {
            hint = "Enter URL or search..."
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setSingleLine()
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#94A3B8"))
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(20, 14, 20, 14)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = 8
                marginEnd = 8
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                    loadPage(text.toString())
                    true
                } else {
                    false
                }
            }
        }

        val goBtn = Button(this).apply {
            text = "Go"
            textSize = 12f
            setOnClickListener { loadPage(urlBar.text.toString()) }
        }

        val queueBtn = Button(this).apply {
            text = "Queue"
            textSize = 12f
            setOnClickListener { loadPage(queueUrl) }
        }

        bar.addView(backBtn)
        bar.addView(urlBar)
        bar.addView(goBtn)
        bar.addView(queueBtn)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                8
            )
        }

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        root.addView(bar)
        root.addView(progressBar)
        root.addView(webView)
        setContentView(root)

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            cacheMode = WebSettings.LOAD_DEFAULT
            allowContentAccess = true
            allowFileAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
        }

        webView.addJavascriptInterface(IdmBridge(), "IdmBridge")

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressBar.progress = newProgress
                progressBar.visibility = if (newProgress in 1..99) {
                    View.VISIBLE
                } else {
                    View.GONE
                }
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                return false
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val target = request.url.toString()
                if (!isHttpOrHttps(target)) return true
                if (isAdOrSpam(target)) return true
                if (request.isForMainFrame) {
                    urlBar.setText(target)
                }
                return false
            }

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                if (isHttpOrHttps(url) && !isAdOrSpam(url)) {
                    urlBar.setText(url)
                    view.evaluateJavascript(snifferJs, null)
                }
            }
        }

        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (!isHttpOrHttps(url)) return@setDownloadListener
            val cookie = cookieManager.getCookie(url) ?: ""
            val guessedName = URLUtil.guessFileName(url, contentDisposition, mimeType)

            Toast.makeText(this, "Sending to IDM-Lite: $guessedName", Toast.LENGTH_SHORT).show()
            postToIdmWeb(
                url = url,
                filename = guessedName,
                cookie = cookie,
                userAgent = userAgent ?: webView.settings.userAgentString
            )
        }

        loadPage(queueUrl)
    }

    private fun isHttpOrHttps(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true)
    }

    private fun isAdOrSpam(url: String): Boolean {
        val lower = url.lowercase()
        val blocklist = listOf(
            "adex.com",
            "cleaner-update",
            "sgs.",
            "popcash",
            "popads"
        )
        return blocklist.any { lower.contains(it) }
    }

    private fun loadPage(raw: String) {
        val input = raw.trim()
        if (input.isEmpty()) return

        val target = when {
            input.startsWith("http://") || input.startsWith("https://") -> input
            input.startsWith("127.0.0.1") || input.startsWith("localhost") -> "http://$input"
            input.contains(".") && !input.contains(" ") -> "https://$input"
            else -> "https://duckduckgo.com/?q=" + URLEncoder.encode(input, "UTF-8")
        }

        urlBar.setText(target)
        webView.loadUrl(target)
    }

    private fun postToIdmWeb(
        url: String,
        filename: String,
        cookie: String,
        userAgent: String
    ) {
        thread {
            try {
                val payload = JSONObject().apply {
                    put("url", url)
                    put("filename", filename)
                    put("num_parts", 8)
                    put("cookie", cookie)
                    put("user_agent", userAgent)
                }

                val conn = (URL(idmAddEndpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }

                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payload.toString())
                    writer.flush()
                }

                val code = conn.responseCode
                conn.disconnect()

                runOnUiThread {
                    val msg = if (code in 200..299) {
                        "Queued in IDM-Lite"
                    } else {
                        "IDM-Lite rejected ($code)"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Queue error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    @Deprecated("Use OnBackPressedDispatcher in new apps")
    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }
}
