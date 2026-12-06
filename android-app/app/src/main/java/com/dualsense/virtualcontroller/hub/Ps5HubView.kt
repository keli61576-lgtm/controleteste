package com.dualsense.virtualcontroller.hub

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.dualsense.virtualcontroller.bluetooth.ConnectionState
import org.json.JSONObject

class Ps5HubView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    interface Listener {
        fun onConnectPcClicked()
        fun onRefreshClicked()
        fun onSettingsClicked()
        fun onOpenDesktopStreamClicked()
        fun onOpenControllerOnlyClicked()
        fun onScanSteamClicked()
        fun onLaunchGame(gameId: String, gameName: String)
        fun onDeleteGame(gameId: String, gameName: String)
        fun onBrowsePc(path: String)
        fun onAddManualGame(name: String, exePath: String, category: String)
        fun onAddWatchFolder(folderPath: String)
        fun onRemoveWatchFolder(folderPath: String)
        fun onRescanFolders()
    }

    var listener: Listener? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val webView: WebView
    private var pageReady = false
    private val pendingScripts = ArrayDeque<String>()

    init {
        setBackgroundColor(Color.parseColor("#050a1c"))
        webView = createConfiguredWebView(context)
        addView(
            webView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
        webView.loadUrl("file:///android_asset/ps5_hub.html")
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(ctx: Context): WebView {
        return WebView(ctx).apply {
            setBackgroundColor(Color.parseColor("#050a1c"))
            overScrollMode = View.OVER_SCROLL_NEVER
            isHorizontalScrollBarEnabled = false
            isVerticalScrollBarEnabled = false
            isScrollbarFadingEnabled = false

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                useWideViewPort = true
                loadWithOverviewMode = true
                setSupportZoom(false)
                builtInZoomControls = false
                displayZoomControls = false
            }

            addJavascriptInterface(JsBridge(), "AndroidHub")

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    return request?.url?.scheme != "file"
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    pageReady = true
                    flushPendingScripts()
                }
            }
        }
    }

    fun setConnectionInfo(
        pcIp: String?,
        hubPort: Int,
        pcName: String?,
        connState: ConnectionState,
        statusText: String
    ) {
        val js = "window.Ps5Hub && window.Ps5Hub.setConnection(" +
            "${JSONObject.quote(pcIp ?: "")}, " +
            "$hubPort, " +
            "${JSONObject.quote(pcName ?: "")}, " +
            "${JSONObject.quote(connState.name)}, " +
            "${JSONObject.quote(statusText)});"
        runJs(js)
    }

    fun setLibraryJson(rawJson: String) {
        val js = "window.Ps5Hub && window.Ps5Hub.setLibrary(${JSONObject.quote(rawJson)});"
        runJs(js)
    }

    fun setBrowseResultJson(rawJson: String) {
        val js = "window.Ps5Hub && window.Ps5Hub.setBrowseResult(${JSONObject.quote(rawJson)});"
        runJs(js)
    }

    fun showLaunchingOverlay(gameName: String) {
        val js = "window.Ps5Hub && window.Ps5Hub.showLaunching(${JSONObject.quote(gameName)});"
        runJs(js)
    }

    fun hideLaunchingOverlay() {
        runJs("window.Ps5Hub && window.Ps5Hub.hideLaunching();")
    }

    fun showToast(message: String) {
        val js = "window.Ps5Hub && window.Ps5Hub.showToast(${JSONObject.quote(message)});"
        runJs(js)
    }

    fun destroyWebView() {
        mainHandler.removeCallbacksAndMessages(null)
        removeView(webView)
        webView.stopLoading()
        webView.removeJavascriptInterface("AndroidHub")
        webView.destroy()
    }

    private fun runJs(script: String) {
        mainHandler.post {
            if (!pageReady) {
                if (pendingScripts.size > 24) {
                    pendingScripts.removeFirst()
                }
                pendingScripts.addLast(script)
            } else {
                webView.evaluateJavascript(script, null)
            }
        }
    }

    private fun flushPendingScripts() {
        while (pendingScripts.isNotEmpty()) {
            val s = pendingScripts.removeFirst()
            webView.evaluateJavascript(s, null)
        }
    }

    private inner class JsBridge {
        @JavascriptInterface
        fun onConnectPcClicked() {
            mainHandler.post { listener?.onConnectPcClicked() }
        }

        @JavascriptInterface
        fun onRefreshClicked() {
            mainHandler.post { listener?.onRefreshClicked() }
        }

        @JavascriptInterface
        fun onSettingsClicked() {
            mainHandler.post { listener?.onSettingsClicked() }
        }

        @JavascriptInterface
        fun onOpenDesktopStreamClicked() {
            mainHandler.post { listener?.onOpenDesktopStreamClicked() }
        }

        @JavascriptInterface
        fun onOpenControllerOnlyClicked() {
            mainHandler.post { listener?.onOpenControllerOnlyClicked() }
        }

        @JavascriptInterface
        fun onScanSteamClicked() {
            mainHandler.post { listener?.onScanSteamClicked() }
        }

        @JavascriptInterface
        fun onLaunchGame(gameId: String, gameName: String) {
            mainHandler.post { listener?.onLaunchGame(gameId, gameName) }
        }

        @JavascriptInterface
        fun onDeleteGame(gameId: String, gameName: String) {
            mainHandler.post { listener?.onDeleteGame(gameId, gameName) }
        }

        @JavascriptInterface
        fun onBrowsePc(path: String) {
            mainHandler.post { listener?.onBrowsePc(path) }
        }

        @JavascriptInterface
        fun onAddManualGame(name: String, exePath: String, category: String) {
            mainHandler.post { listener?.onAddManualGame(name, exePath, category) }
        }

        @JavascriptInterface
        fun onAddWatchFolder(folderPath: String) {
            mainHandler.post { listener?.onAddWatchFolder(folderPath) }
        }

        @JavascriptInterface
        fun onRemoveWatchFolder(folderPath: String) {
            mainHandler.post { listener?.onRemoveWatchFolder(folderPath) }
        }

        @JavascriptInterface
        fun onRescanFolders() {
            mainHandler.post { listener?.onRescanFolders() }
        }
    }
}
