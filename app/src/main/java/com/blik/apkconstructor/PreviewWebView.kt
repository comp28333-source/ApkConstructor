package com.blik.apkconstructor

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.*
import android.net.Uri
import android.os.*
import android.view.ViewGroup
import android.webkit.*
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

private class PreviewJsBridge(
    private val context: Context,
    private val onConsoleLog: (String) -> Unit
) {
    private val mem = ConcurrentHashMap<String, String>()
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface fun getItem(key: String): String = mem[key] ?: "null"
    @JavascriptInterface fun setItem(key: String, jsonValue: String) { mem[key] = jsonValue }
    @JavascriptInterface fun removeItem(key: String) { mem.remove(key) }
    @JavascriptInterface fun getAllJson(): String {
        val sb = StringBuilder("{")
        var first = true
        for ((k, v) in mem) {
            if (!first) sb.append(','); first = false
            sb.append(JSONObject.quote(k)).append(':').append(v)
        }
        return sb.append('}').toString()
    }
    @JavascriptInterface fun httpFetch(url: String, method: String, headersJson: String, body: String?): String {
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method.ifEmpty { "GET" }; connectTimeout = 15000; readTimeout = 20000; doInput = true
                if (headersJson.isNotBlank()) {
                    val h = JSONObject(headersJson); val keys = h.keys()
                    while (keys.hasNext()) { val k = keys.next(); setRequestProperty(k, h.optString(k)) }
                }
                if (body != null && (requestMethod == "POST" || requestMethod == "PUT" || requestMethod == "PATCH")) {
                    doOutput = true; outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
            }
            val code = conn.responseCode
            val s = if (code in 200..299) conn.inputStream else conn.errorStream
            val txt = s?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            JSONObject().put("ok", code in 200..299).put("status", code).put("statusText", conn.responseMessage ?: "").put("body", txt).toString()
        } catch (e: Exception) {
            JSONObject().put("ok", false).put("status", 0).put("statusText", e.message ?: "Error").put("body", "").toString()
        }
    }
    @JavascriptInterface fun saveBase64File(fileName: String, mimeType: String, base64Data: String): Boolean {
        onConsoleLog("[BRIDGE] Сохранение файла в предпросмотре: $fileName ($mimeType)")
        showToast("Предпросмотр: файл $fileName готов")
        return true
    }
    @JavascriptInterface fun vibrate(ms: Long) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createOneShot(ms.coerceIn(10L, 2000L), VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                v.vibrate(VibrationEffect.createOneShot(ms.coerceIn(10L, 2000L), VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } catch (_: Exception) {}
    }
    @JavascriptInterface fun copyText(text: String) {
        mainHandler.post {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("text", text))
            Toast.makeText(context, "Скопировано", Toast.LENGTH_SHORT).show()
        }
    }
    @JavascriptInterface fun shareText(title: String, text: String) {
        mainHandler.post {
            val i = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_SUBJECT, title); putExtra(Intent.EXTRA_TEXT, text) }
            try { context.startActivity(Intent.createChooser(i, title.ifBlank { "Поделиться" })) } catch (_: Exception) {}
        }
    }
    @JavascriptInterface fun openExternal(url: String) {
        mainHandler.post {
            try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {}
        }
    }
    @JavascriptInterface fun showToast(message: String) {
        mainHandler.post { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PreviewWebView(
    htmlContent: String,
    bgColor: Color,
    enableJsBridge: Boolean,
    reloadVersion: Int,
    onConsoleLog: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val fileChooser = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        pendingFileCallback?.onReceiveValue(uris.toTypedArray())
        pendingFileCallback = null
    }

    key(reloadVersion) {
        var webViewRef by remember { mutableStateOf<WebView?>(null) }
        DisposableEffect(Unit) {
            onDispose {
                pendingFileCallback?.onReceiveValue(null); pendingFileCallback = null
                val wv = webViewRef ?: return@onDispose
                webViewRef = null
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.postDelayed({
                    try { wv.stopLoading(); wv.loadUrl("about:blank"); wv.destroy() } catch (_: Exception) {}
                }, 160L)
            }
        }
        val renderedHtml = remember(htmlContent, enableJsBridge) {
            if (enableJsBridge) ProjectGenerator.injectBridgeIntoHtml(htmlContent) else htmlContent
        }
        AndroidView(
            modifier = modifier,
            factory = { ctx ->
                val bridge = PreviewJsBridge(ctx, onConsoleLog)
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    setBackgroundColor(bgColor.toArgb())
                    settings.apply {
                        javaScriptEnabled = true; loadWithOverviewMode = false; useWideViewPort = true
                        domStorageEnabled = true; databaseEnabled = true; allowFileAccess = true
                        mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW; setSupportMultipleWindows(true)
                    }
                    if (enableJsBridge) addJavascriptInterface(bridge, "AndroidBridge")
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
                        override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                            if (cm != null) onConsoleLog("[${cm.messageLevel()}] L${cm.lineNumber()}: ${cm.message()}")
                            return true
                        }
                        override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                            AlertDialog.Builder(context).setMessage(message ?: "").setPositiveButton("OK") { _, _ -> result?.confirm() }
                                .setOnCancelListener { result?.cancel() }.show()
                            return true
                        }
                        override fun onShowFileChooser(wv: WebView?, cb: ValueCallback<Array<Uri>>?, params: FileChooserParams?): Boolean {
                            pendingFileCallback?.onReceiveValue(null)
                            pendingFileCallback = cb
                            val types = params?.acceptTypes?.filter { it.isNotBlank() }?.toTypedArray()
                            fileChooser.launch(if (types != null && types.isNotEmpty()) types else arrayOf("*/*"))
                            return true
                        }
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
                    loadDataWithBaseURL("https://localhost/", renderedHtml, "text/html", "UTF-8", null)
                    webViewRef = this
                }
            },
            update = { wv -> wv.setBackgroundColor(bgColor.toArgb()) }
        )
    }
}
