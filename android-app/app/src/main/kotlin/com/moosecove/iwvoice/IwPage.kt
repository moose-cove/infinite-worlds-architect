package com.moosecove.iwvoice

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject

/** The web page: loads Infinite Worlds (or the demo) and talks to assets/iw-bridge.js inside it. */
@SuppressLint("SetJavaScriptEnabled")
class IwPage(private val web: WebView, private val listener: Listener) {

    interface Listener {
        /** A turn has appeared and is complete; [text] is its story. */
        fun onTurn(text: String, options: List<String>)
        fun onPageStarted()
        fun onLoadFailed()
        fun onRendererGone()
    }

    /** [ok] is false when the page refused; [reason] is the bridge's code, or null if it is absent. */
    class Result(json: JSONObject?) {
        val ok = json?.optBoolean("ok") ?: false
        val reason = json?.optString("reason")
        val text = json?.optString("text").orEmpty()
    }

    private val bridge = web.context.assets.open("iw-bridge.js").bufferedReader().use { it.readText() }
    private val assets = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(web.context))
        .build()

    val showingDemo get() = web.url == DEMO_URL

    init {
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = false
        web.webViewClient = Client()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(web, "iwVoiceHost", ORIGINS) { _, message, _, mainFrame, _ ->
                if (mainFrame) message.data?.let(::onMessage)
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(web, bridge, ORIGINS)
        }
    }

    fun openSite() = web.loadUrl(SITE_URL)
    fun openDemo() = web.loadUrl(DEMO_URL)
    fun reload() = web.reload()

    fun insert(text: String, done: (Result) -> Unit) = call("insert(${JSONObject.quote(text)})", done)
    fun option(number: Int, done: (Result) -> Unit) = call("option($number)", done)
    fun scratch(done: (Result) -> Unit) = call("scratch()", done)
    fun clear(done: (Result) -> Unit) = call("clear()", done)
    fun submit(done: (Result) -> Unit) = call("submit()", done)

    /** The story and suggested actions on screen now. */
    fun read(done: (story: String, options: List<String>) -> Unit) = evaluate("state()") {
        done(it?.optString("story").orEmpty(), it?.optJSONArray("options").strings())
    }

    private fun call(js: String, done: (Result) -> Unit) = evaluate(js) { done(Result(it)) }

    private fun evaluate(js: String, done: (JSONObject?) -> Unit) {
        if (!isOurs(Uri.parse(web.url.orEmpty()))) return done(null)
        web.evaluateJavascript("window.iwVoice ? window.iwVoice.$js : null") { raw ->
            done(raw?.takeIf { it.startsWith("{") }?.let(::JSONObject))
        }
    }

    private fun onMessage(data: String) {
        val message = JSONObject(data)
        if (message.optString("type") != "turn") return
        listener.onTurn(message.optString("text"), message.optJSONArray("options").strings())
    }

    private fun JSONArray?.strings() = if (this == null) emptyList() else List(length()) { getString(it) }

    private inner class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            assets.shouldInterceptRequest(request.url)

        /** Links to other sites open in the browser, so the voice bridge only ever sees IW. */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame || isOurs(request.url)) return false
            if (request.url.scheme in setOf("https", "http", "mailto")) {
                try {
                    view.context.startActivity(Intent(Intent.ACTION_VIEW, request.url))
                } catch (_: ActivityNotFoundException) {
                    // Nothing on the phone can open it; staying put is the only option.
                }
            }
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) = listener.onPageStarted()

        override fun onPageFinished(view: WebView, url: String) {
            // For WebViews without document-start scripts; the bridge ignores a second injection.
            if (isOurs(Uri.parse(url))) view.evaluateJavascript(bridge, null)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) listener.onLoadFailed()
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            listener.onRendererGone()
            return true
        }
    }

    private companion object {
        const val SITE_URL = "https://infiniteworlds.app/"
        const val DEMO_URL = "https://${WebViewAssetLoader.DEFAULT_DOMAIN}/assets/demo/index.html"
        val HOSTS = setOf("infiniteworlds.app", "www.infiniteworlds.app", WebViewAssetLoader.DEFAULT_DOMAIN)
        val ORIGINS = HOSTS.map { "https://$it" }.toSet()

        fun isOurs(uri: Uri) = uri.scheme == "https" && uri.host in HOSTS
    }
}
