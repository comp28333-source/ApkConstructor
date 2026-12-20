package com.blik.apkconstructor

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Message
import android.view.ViewGroup
import android.webkit.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PreviewWebView(
    htmlContent: String,
    bgColor: Color,
    reloadVersion: Int,
    modifier: Modifier = Modifier
) {
    key(reloadVersion) {
        var webViewRef by remember { mutableStateOf<WebView?>(null) }
        DisposableEffect(Unit) {
            onDispose {
                val wv = webViewRef ?: return@onDispose
                webViewRef = null
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.postDelayed({
                    try { wv.stopLoading(); wv.loadUrl("about:blank"); wv.destroy() } catch (_: Exception) {}
                }, 160L)
            }
        }
        AndroidView(
            modifier = modifier,
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    setBackgroundColor(bgColor.toArgb())
                    settings.apply {
                        javaScriptEnabled = true; loadWithOverviewMode = false; useWideViewPort = true
                        domStorageEnabled = true; databaseEnabled = true
                        mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                        setSupportMultipleWindows(true)
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val url = request?.url?.toString() ?: return false
                            if (url.startsWith("http://") || url.startsWith("https://") ||
                                url.startsWith("about:") || url.startsWith("data:") || url.startsWith("blob:")
                            ) return false
                            return try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))); true } catch (_: Exception) { true }
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
                            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                            val tmp = WebView(ctx)
                            tmp.webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                                    val u = req?.url?.toString()
                                    if (u != null && (u.startsWith("http://") || u.startsWith("https://"))) {
                                        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } catch (_: Exception) {}
                                    }
                                    v?.destroy(); return true
                                }
                            }
                            transport.webView = tmp; resultMsg.sendToTarget(); return true
                        }
                    }
                    loadDataWithBaseURL("https://localhost/", htmlContent, "text/html", "UTF-8", null)
                    webViewRef = this
                }
            },
            update = { wv -> wv.setBackgroundColor(bgColor.toArgb()) }
        )
    }
}
