package com.idmlite.wrapper

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private val idmAddEndpoint = "http://127.0.0.1:8080/api/add"

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        webView = WebView(this)
        setContentView(webView)

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                view.loadUrl(request.url.toString())
                return true
            }
        }

        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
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

        webView.loadUrl("http://127.0.0.1:8080")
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
