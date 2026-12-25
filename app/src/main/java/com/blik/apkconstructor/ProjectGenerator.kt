package com.blik.apkconstructor

import android.util.Base64
import java.io.File
import java.util.zip.ZipInputStream

object ProjectGenerator {

    fun sanitizeProjectName(raw: String): String {
        val cleaned = raw.trim().replace(Regex("[^A-Za-z0-9_-]"), "")
        return cleaned.ifEmpty { "MyHtmlApp" }
    }

    fun sanitizePackageName(raw: String): String {
        val parts = raw.trim().lowercase().split('.')
            .map { seg -> seg.replace(Regex("[^a-z0-9_]"), "") }
            .filter { it.isNotEmpty() }
            .map { seg -> if (seg[0].isDigit()) "a$seg" else seg }
        return when {
            parts.size >= 2 -> parts.joinToString(".")
            parts.size == 1 -> "com.blik.${parts[0]}"
            else -> "com.blik.myhtmlapp"
        }
    }

    fun sanitizeHexColor(raw: String): String {
        val s = raw.trim().uppercase()
        return if (Regex("^#[0-9A-F]{6}$").matches(s)) s else "#181C23"
    }

    fun resolveHtml(config: ProjectConfig): String = when (config.editorMode) {
        "blocks" -> VisualBlockComposer.compileToHtml(
            config.appTitle.ifBlank { config.projectName },
            config.bgColorHex,
            VisualBlockComposer.parseBlocks(config.visualBlocksJson)
        )
        else -> config.htmlContent
    }

    fun injectBridgeIntoHtml(html: String): String = insertStringSafely(html, buildBridgeShimScript())

    fun generate(config: ProjectConfig): Map<String, ByteArray> {
        val files = linkedMapOf<String, ByteArray>()
        val projectName = sanitizeProjectName(config.projectName)
        val appTitle = config.appTitle.trim().ifEmpty { projectName }
        val pkg = sanitizePackageName(config.packageName)
        val pkgPath = pkg.replace('.', '/')
        val bgHex = sanitizeHexColor(config.bgColorHex)
        val bgLongHex = "0xFF" + bgHex.substring(1)
        val vCode = config.versionCode.coerceAtLeast(1)
        val vName = config.versionName.trim().ifEmpty { "1.0.0" }

        fun putText(path: String, content: String) { files[path] = content.toByteArray(Charsets.UTF_8) }

        putText(".gitignore", ".gradle/\nbuild/\napp/build/\nlocal.properties\n*.iml\n.idea/\n.DS_Store\n")
        putText("gradle.properties", "org.gradle.jvmargs=-Xmx3072m -Dfile.encoding=UTF-8\nandroid.useAndroidX=true\nkotlin.code.style=official\nandroid.nonTransitiveRClass=true\n")

        putText("settings.gradle.kts", """
            pluginManagement {
                repositories {
                    google()
                    maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
                    maven { url = uri("https://repo1.maven.org/maven2/") }
                    mavenCentral()
                    gradlePluginPortal()
                }
            }
            dependencyResolutionManagement {
                repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
                repositories {
                    google()
                    maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
                    maven { url = uri("https://repo1.maven.org/maven2/") }
                    mavenCentral()
                }
            }
            rootProject.name = "$projectName"
            include(":app")
        """.trimIndent() + "\n")

        putText("build.gradle.kts", """
            plugins {
                id("com.android.application") version "8.7.3" apply false
                id("org.jetbrains.kotlin.android") version "2.0.21" apply false
                id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
                id("org.jetbrains.kotlin.plugin.serialization") version "2.0.21" apply false
            }
        """.trimIndent() + "\n")

        putText(".github/workflows/build.yml", """
            name: Build $projectName APK
            on:
              push:
                branches: [ main, master ]
              workflow_dispatch:
            permissions:
              contents: write
            jobs:
              build:
                runs-on: ubuntu-latest
                steps:
                  - uses: actions/checkout@v4
                  - uses: actions/setup-java@v4
                    with:
                      distribution: 'temurin'
                      java-version: '17'
                  - name: Ensure persistent debug keystore
                    run: |
                      mkdir -p ~/.android
                      if [ -f app/debug.keystore ]; then
                        cp app/debug.keystore ~/.android/debug.keystore
                      else
                        keytool -genkeypair -v -keystore app/debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
                        cp app/debug.keystore ~/.android/debug.keystore
                        git config user.name "github-actions[bot]"
                        git config user.email "github-actions[bot]@users.noreply.github.com"
                        git add app/debug.keystore
                        git commit -m "Add persistent debug keystore [skip ci]"
                        git push
                      fi
                  - uses: gradle/actions/setup-gradle@v4
                    with:
                      gradle-version: '8.9'
                  - name: Build Debug APK
                    run: gradle assembleDebug --no-daemon --console=plain
                  - uses: actions/upload-artifact@v4
                    with:
                      name: $projectName-debug-apk
                      path: app/build/outputs/apk/debug/*.apk
        """.trimIndent() + "\n")

        putText("app/build.gradle.kts", """
            plugins {
                id("com.android.application")
                id("org.jetbrains.kotlin.android")
                id("org.jetbrains.kotlin.plugin.compose")
                id("org.jetbrains.kotlin.plugin.serialization")
            }
            android {
                namespace = "$pkg"
                compileSdk = 35
                defaultConfig {
                    applicationId = "$pkg"
                    minSdk = 26
                    targetSdk = 35
                    versionCode = $vCode
                    versionName = "$vName"
                    base.archivesName.set("$projectName")
                }
                buildTypes {
                    release { isMinifyEnabled = true; isShrinkResources = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro") }
                    debug { isMinifyEnabled = false }
                }
                compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
                kotlinOptions { jvmTarget = "17" }
                buildFeatures { compose = true }
            }
            dependencies {
                implementation("androidx.core:core-ktx:1.15.0")
                implementation("androidx.appcompat:appcompat:1.7.0")
                implementation("androidx.activity:activity-compose:1.9.3")
                implementation("androidx.fragment:fragment-ktx:1.8.5")
                implementation("androidx.biometric:biometric:1.1.0")
                implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
                implementation(platform("androidx.compose:compose-bom:2024.10.01"))
                implementation("androidx.compose.ui:ui"); implementation("androidx.compose.ui:ui-graphics")
                implementation("androidx.compose.foundation:foundation"); implementation("androidx.compose.material3:material3")
                implementation("androidx.compose.material:material-icons-extended")
            }
        """.trimIndent() + "\n")

        putText("app/proguard-rules.pro", "-keepattributes *Annotation*\n-keepclassmembers class * {\n    @android.webkit.JavascriptInterface <methods>;\n}\n-keepclassmembers class kotlinx.serialization.** { *; }\n")

        val extraPerms = buildString {
            if (config.permCamera) append("    <uses-permission android:name=\"android.permission.CAMERA\" />\n")
            if (config.permAudio) append("    <uses-permission android:name=\"android.permission.RECORD_AUDIO\" />\n")
            if (config.permLocation) {
                append("    <uses-permission android:name=\"android.permission.ACCESS_FINE_LOCATION\" />\n")
                append("    <uses-permission android:name=\"android.permission.ACCESS_COARSE_LOCATION\" />\n")
            }
        }
        val orientAttr = when (config.orientationMode) {
            "portrait" -> "portrait"; "landscape" -> "landscape"; else -> "unspecified"
        }

        putText("app/src/main/AndroidManifest.xml", """
            <?xml version="1.0" encoding="utf-8"?>
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <uses-permission android:name="android.permission.INTERNET" />
                <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
                <uses-permission android:name="android.permission.USE_BIOMETRIC" />
                <uses-permission android:name="android.permission.VIBRATE" />
                <uses-permission android:name="android.permission.WRITE_EXTERNAL_STORAGE" android:maxSdkVersion="28" />
            $extraPerms    <application
                    android:allowBackup="true" android:hardwareAccelerated="true"
                    android:icon="@mipmap/ic_launcher" android:roundIcon="@mipmap/ic_launcher"
                    android:label="@string/app_name" android:theme="@style/Theme.App"
                    android:usesCleartextTraffic="true">
                    <activity android:name=".MainActivity"
                        android:screenOrientation="$orientAttr"
                        android:configChanges="orientation|screenSize|screenLayout|keyboardHidden"
                        android:exported="true" android:windowSoftInputMode="adjustResize">
                        <intent-filter>
                            <action android:name="android.intent.action.MAIN" />
                            <category android:name="android.intent.category.LAUNCHER" />
                        </intent-filter>
                    </activity>
                </application>
            </manifest>
        """.trimIndent() + "\n")

        putText("app/src/main/res/values/strings.xml", "<resources>\n    <string name=\"app_name\">${escapeXml(appTitle)}</string>\n</resources>\n")
        putText("app/src/main/res/values/themes.xml", "<resources>\n    <style name=\"Theme.App\" parent=\"Theme.AppCompat.NoActionBar\">\n        <item name=\"android:windowBackground\">$bgHex</item>\n        <item name=\"android:statusBarColor\">@android:color/transparent</item>\n        <item name=\"android:navigationBarColor\">@android:color/transparent</item>\n    </style>\n</resources>\n")

        val customIcon = config.iconBase64?.let { try { Base64.decode(it, Base64.DEFAULT) } catch (_: Exception) { null } }
        if (customIcon != null && customIcon.isNotEmpty()) {
            files["app/src/main/res/mipmap-xxxhdpi/ic_launcher.png"] = customIcon
        } else {
            putText("app/src/main/res/drawable/ic_fg.xml", "<vector xmlns:android=\"http://schemas.android.com/apk/res/android\" android:width=\"108dp\" android:height=\"108dp\" android:viewportWidth=\"24\" android:viewportHeight=\"24\"><path android:fillColor=\"#38BDF8\" android:pathData=\"M12,2L2,7l10,5 10,-5 -10,-5zM2,17l10,5 10,-5M2,12l10,5 10,-5\"/></vector>\n")
            putText("app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml", "<adaptive-icon xmlns:android=\"http://schemas.android.com/apk/res/android\"><background android:drawable=\"@android:color/background_dark\"/><foreground android:drawable=\"@drawable/ic_fg\"/></adaptive-icon>\n")
        }

        val zipFile = config.assetsZipPath?.let { File(it) }?.takeIf { it.exists() }
        if (config.editorMode == "zip" && zipFile != null) {
            putZipAssets(files, zipFile, config.enableJsBridge)
        } else {
            val baseHtml = resolveHtml(config)
            val finalHtml = if (config.enableJsBridge) injectBridgeIntoHtml(baseHtml) else baseHtml
            putText("app/src/main/assets/index.html", finalHtml)
        }

        putText("app/src/main/java/$pkgPath/StateDbHelper.kt", generateStateDbHelper(pkg))
        putText("app/src/main/java/$pkgPath/WebBridge.kt", generateWebBridge(pkg))
        putText("app/src/main/java/$pkgPath/HtmlScreen.kt", generateHtmlScreen(pkg, bgLongHex, config.enableJsBridge))
        putText("app/src/main/java/$pkgPath/MainActivity.kt", generateMainActivity(pkg, bgLongHex, config.immersiveMode, config.enableBiometric, config.keepScreenOn))
        return files
    }

    private fun putZipAssets(files: MutableMap<String, ByteArray>, zipFile: File, enableJsBridge: Boolean) {
        val rawMap = linkedMapOf<String, ByteArray>()
        ZipInputStream(zipFile.inputStream()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val clean = entry.name.replace('\\', '/').trimStart('/')
                if (!entry.isDirectory && clean.isNotEmpty() && !clean.contains("..")) {
                    rawMap[clean] = zis.readBytes()
                }
                entry = zis.nextEntry
            }
        }
        val hasRootIndex = rawMap.keys.any { it.equals("index.html", ignoreCase = true) }
        val firstSegments = rawMap.keys.mapNotNull { k -> val i = k.indexOf('/'); if (i > 0) k.substring(0, i + 1) else null }.toSet()
        val stripPrefix = if (!hasRootIndex && firstSegments.size == 1 && rawMap.keys.all { it.startsWith(firstSegments.first()) }) firstSegments.first() else ""

        for ((path, bytes) in rawMap) {
            val rel = if (stripPrefix.isNotEmpty()) path.removePrefix(stripPrefix) else path
            if (rel.equals("index.html", ignoreCase = true) && enableJsBridge) {
                val html = String(bytes, Charsets.UTF_8)
                files["app/src/main/assets/index.html"] = injectBridgeIntoHtml(html).toByteArray(Charsets.UTF_8)
            } else {
                files["app/src/main/assets/$rel"] = bytes
            }
        }
        if (!files.containsKey("app/src/main/assets/index.html")) {
            files["app/src/main/assets/index.html"] = "<html><body style='background:#181C23;color:#EEF2F7;padding:20px;'>index.html не найден в ZIP</body></html>".toByteArray(Charsets.UTF_8)
        }
    }

    private fun insertStringSafely(html: String, insertion: String): String {
        val headIdx = html.indexOf("<head", ignoreCase = true)
        if (headIdx >= 0) {
            val closeBracket = html.indexOf('>', headIdx)
            if (closeBracket >= 0) return html.substring(0, closeBracket + 1) + "\n" + insertion + "\n" + html.substring(closeBracket + 1)
        }
        val bodyIdx = html.indexOf("<body", ignoreCase = true)
        if (bodyIdx >= 0) {
            val closeBracket = html.indexOf('>', bodyIdx)
            if (closeBracket >= 0) return html.substring(0, closeBracket + 1) + "\n" + insertion + "\n" + html.substring(closeBracket + 1)
        }
        return insertion + "\n" + html
    }

    private fun escapeXml(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) when (ch) {
            '&' -> sb.append("&amp;"); '<' -> sb.append("&lt;"); '>' -> sb.append("&gt;")
            '"' -> sb.append("&quot;"); '\'' -> sb.append("&apos;"); else -> sb.append(ch)
        }
        return sb.toString()
    }

    private fun buildBridgeShimScript(): String = """
        <script>
        (function() {
          if (window.__apkBridgeReady) return;
          window.__apkBridgeReady = true;
          var stateApi = {
            get: function(key) {
              if (!window.AndroidBridge) return null;
              var raw = window.AndroidBridge.getItem(String(key));
              if (!raw || raw === 'null') return null;
              try { return JSON.parse(raw); } catch (e) { return null; }
            },
            set: function(key, val) {
              if (!window.AndroidBridge) return;
              window.AndroidBridge.setItem(String(key), (val === undefined) ? 'null' : JSON.stringify(val));
            },
            remove: function(key) { if (window.AndroidBridge) window.AndroidBridge.removeItem(String(key)); },
            all: function() {
              if (!window.AndroidBridge) return {};
              try { return JSON.parse(window.AndroidBridge.getAllJson()); } catch (e) { return {}; }
            }
          };
          window.SharedState = stateApi;
          window.BlockState = stateApi;
          var origRevoke = URL.revokeObjectURL;
          URL.revokeObjectURL = function(url) { setTimeout(function() { try { origRevoke.call(URL, url); } catch (e) {} }, 2500); };
          document.addEventListener('click', function(ev) {
            var el = ev.target;
            while (el && el.tagName !== 'A') el = el.parentElement;
            if (!el) return;
            var href = el.getAttribute('href') || '';
            if (href.indexOf('blob:') !== 0 && href.indexOf('data:') !== 0) return;
            ev.preventDefault();
            var fileName = el.getAttribute('download') || ('download_' + Date.now() + '.bin');
            if (href.indexOf('data:') === 0) {
              var comma = href.indexOf(',');
              if (comma > 0 && window.AndroidBridge) {
                var mime = href.substring(5, comma).split(';')[0] || 'application/octet-stream';
                window.AndroidBridge.saveBase64File(fileName, mime, href.substring(comma + 1));
              }
            } else {
              fetch(href).then(function(r) { return r.blob(); }).then(function(blob) {
                var reader = new FileReader();
                reader.onloadend = function() {
                  var res = reader.result || '';
                  var idx = res.indexOf(',');
                  if (idx > 0 && window.AndroidBridge) {
                    window.AndroidBridge.saveBase64File(fileName, blob.type || 'application/octet-stream', res.substring(idx + 1));
                  }
                };
                reader.readAsDataURL(blob);
              }).catch(function() {});
            }
          }, true);
        })();
        </script>
    """.trimIndent()

    private fun generateStateDbHelper(pkg: String): String = """
        package $pkg
        import android.content.*; import android.database.sqlite.*
        class StateDbHelper(context: Context) : SQLiteOpenHelper(context.applicationContext, "app_state.db", null, 1) {
            init { setWriteAheadLoggingEnabled(true) }
            override fun onCreate(db: SQLiteDatabase) { db.execSQL("CREATE TABLE IF NOT EXISTS kv_state (k TEXT PRIMARY KEY, v TEXT NOT NULL)") }
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
            fun getItem(key: String): String {
                readableDatabase.rawQuery("SELECT v FROM kv_state WHERE k = ?", arrayOf(key)).use { c -> if (c.moveToFirst()) return c.getString(0) }
                return "null"
            }
            fun setItem(key: String, rawJson: String) {
                val cv = ContentValues().apply { put("k", key); put("v", rawJson) }
                writableDatabase.insertWithOnConflict("kv_state", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            fun removeItem(key: String) { writableDatabase.delete("kv_state", "k = ?", arrayOf(key)) }
            fun getAllRawMap(): Map<String, String> {
                val map = linkedMapOf<String, String>()
                readableDatabase.rawQuery("SELECT k, v FROM kv_state", null).use { c -> while (c.moveToNext()) map[c.getString(0)] = c.getString(1) }
                return map
            }
        }
    """.trimIndent() + "\n"

    private fun generateWebBridge(pkg: String): String = """
        package $pkg
        import android.content.*; import android.net.Uri; import android.os.*; import android.provider.MediaStore
        import android.util.Base64; import android.webkit.JavascriptInterface; import android.widget.Toast
        import org.json.JSONObject; import java.io.*; import java.net.*
        class WebBridge(private val context: Context) {
            private val db = StateDbHelper(context)
            private val mainHandler = Handler(Looper.getMainLooper())
            @JavascriptInterface fun getItem(key: String): String = db.getItem(key)
            @JavascriptInterface fun setItem(key: String, jsonValue: String) = db.setItem(key, jsonValue)
            @JavascriptInterface fun removeItem(key: String) = db.removeItem(key)
            @JavascriptInterface fun getAllJson(): String {
                val sb = StringBuilder("{"); var first = true
                for ((k, v) in db.getAllRawMap()) { if (!first) sb.append(','); first = false; sb.append(JSONObject.quote(k)).append(':').append(v) }
                return sb.append('}').toString()
            }
            @JavascriptInterface fun httpFetch(url: String, method: String, headersJson: String, body: String?): String {
                return try {
                    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                        requestMethod = method.ifEmpty { "GET" }; connectTimeout = 15000; readTimeout = 20000; doInput = true
                        if (headersJson.isNotBlank()) { val h = JSONObject(headersJson); val keys = h.keys(); while (keys.hasNext()) { val k = keys.next(); setRequestProperty(k, h.optString(k)) } }
                        if (body != null && (requestMethod == "POST" || requestMethod == "PUT" || requestMethod == "PATCH")) { doOutput = true; outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) } }
                    }
                    val code = conn.responseCode; val s = if (code in 200..299) conn.inputStream else conn.errorStream
                    val txt = s?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                    JSONObject().put("ok", code in 200..299).put("status", code).put("statusText", conn.responseMessage ?: "").put("body", txt).toString()
                } catch (e: Exception) { JSONObject().put("ok", false).put("status", 0).put("statusText", e.message ?: "Error").put("body", "").toString() }
            }
            @JavascriptInterface fun saveBase64File(fileName: String, mimeType: String, base64Data: String): Boolean {
                return try {
                    val clean = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "file.bin" }
                    val bytes = Base64.decode(base64Data, Base64.DEFAULT); val mime = mimeType.ifBlank { "application/octet-stream" }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val cv = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, clean); put(MediaStore.Downloads.MIME_TYPE, mime); put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS) }
                        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return false
                        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    } else {
                        @Suppress("DEPRECATION") val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                        if (!dir.exists()) dir.mkdirs(); FileOutputStream(File(dir, clean)).use { it.write(bytes) }
                    }
                    showToast("Сохранено: " + clean); true
                } catch (e: Exception) { showToast("Ошибка: " + (e.message ?: "err")); false }
            }
            @JavascriptInterface fun vibrate(ms: Long) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator.vibrate(VibrationEffect.createOneShot(ms.coerceIn(10L, 2000L), VibrationEffect.DEFAULT_AMPLITUDE))
                    } else {
                        @Suppress("DEPRECATION") (context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator).vibrate(VibrationEffect.createOneShot(ms.coerceIn(10L, 2000L), VibrationEffect.DEFAULT_AMPLITUDE))
                    }
                } catch (_: Exception) {}
            }
            @JavascriptInterface fun copyText(text: String) {
                mainHandler.post { (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("text", text)); Toast.makeText(context, "Скопировано", Toast.LENGTH_SHORT).show() }
            }
            @JavascriptInterface fun shareText(title: String, text: String) {
                mainHandler.post { try { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_SUBJECT, title); putExtra(Intent.EXTRA_TEXT, text) }, title.ifBlank { "Поделиться" })) } catch (_: Exception) {} }
            }
            @JavascriptInterface fun openExternal(url: String) { mainHandler.post { try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {} } }
            @JavascriptInterface fun showToast(message: String) { mainHandler.post { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() } }
        }
    """.trimIndent() + "\n"

    private fun generateHtmlScreen(pkg: String, bgLongHex: String, enableJsBridge: Boolean): String = """
        package $pkg
        import android.Manifest
        import android.annotation.SuppressLint
        import android.app.AlertDialog
        import android.content.Intent
        import android.net.Uri
        import android.os.Message
        import android.view.ViewGroup
        import android.webkit.*
        import androidx.activity.compose.BackHandler
        import androidx.activity.compose.rememberLauncherForActivityResult
        import androidx.activity.result.contract.ActivityResultContracts
        import androidx.compose.foundation.layout.fillMaxSize
        import androidx.compose.runtime.*
        import androidx.compose.ui.Modifier
        import androidx.compose.ui.graphics.Color
        import androidx.compose.ui.graphics.toArgb
        import androidx.compose.ui.viewinterop.AndroidView

        @SuppressLint("SetJavaScriptEnabled")
        @Composable
        fun HtmlScreen() {
            var reloadVersion by remember { mutableIntStateOf(0) }
            var webViewRef by remember { mutableStateOf<WebView?>(null) }
            var pendingFileCb by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
            var pendingPermReq by remember { mutableStateOf<PermissionRequest?>(null) }

            val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
                pendingFileCb?.onReceiveValue(uris.toTypedArray()); pendingFileCb = null
            }
            val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
                val r = pendingPermReq; pendingPermReq = null
                if (r != null) { if (grants.values.all { it }) r.grant(r.resources) else r.deny() }
            }

            BackHandler(enabled = webViewRef?.canGoBack() == true) { webViewRef?.goBack() }

            key(reloadVersion) {
                DisposableEffect(Unit) {
                    onDispose {
                        pendingFileCb?.onReceiveValue(null); pendingFileCb = null
                        val wv = webViewRef ?: return@onDispose
                        webViewRef = null
                        (wv.parent as? ViewGroup)?.removeView(wv)
                        wv.postDelayed({ try { wv.stopLoading(); wv.loadUrl("about:blank"); wv.destroy() } catch (_: Exception) {} }, 160L)
                    }
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        val bridge = WebBridge(ctx)
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            setBackgroundColor(Color($bgLongHex).toArgb())
                            settings.apply {
                                javaScriptEnabled = true; loadWithOverviewMode = false; useWideViewPort = true
                                domStorageEnabled = true; databaseEnabled = true; allowFileAccess = true
                                mediaPlaybackRequiresUserGesture = false
                                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW; setSupportMultipleWindows(true)
                            }
                            if ($enableJsBridge) addJavascriptInterface(bridge, "AndroidBridge")
                            setDownloadListener(DownloadListener { url, _, _, mimeType, _ ->
                                if (url.startsWith("data:")) {
                                    val comma = url.indexOf(',')
                                    if (comma > 0) bridge.saveBase64File("download.bin", mimeType ?: "application/octet-stream", url.substring(comma + 1))
                                } else if (url.startsWith("http://") || url.startsWith("https://")) {
                                    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {}
                                }
                            })
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val u = request?.url?.toString() ?: return false
                                    if (u.startsWith("http://") || u.startsWith("https://") || u.startsWith("file://") ||
                                        u.startsWith("about:") || u.startsWith("data:") || u.startsWith("blob:")
                                    ) return false
                                    return try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))); true } catch (_: Exception) { true }
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                                    AlertDialog.Builder(ctx).setMessage(message ?: "").setPositiveButton("OK") { _, _ -> result?.confirm() }
                                        .setOnCancelListener { result?.cancel() }.show(); return true
                                }
                                override fun onShowFileChooser(wv: WebView?, cb: ValueCallback<Array<Uri>>?, params: FileChooserParams?): Boolean {
                                    pendingFileCb?.onReceiveValue(null); pendingFileCb = cb
                                    val types = params?.acceptTypes?.filter { it.isNotBlank() }?.toTypedArray()
                                    filePicker.launch(if (types != null && types.isNotEmpty()) types else arrayOf("*/*")); return true
                                }
                                override fun onPermissionRequest(request: PermissionRequest?) {
                                    if (request == null) return
                                    val perms = mutableListOf<String>()
                                    for (res in request.resources) {
                                        if (res == PermissionRequest.RESOURCE_VIDEO_CAPTURE) perms.add(Manifest.permission.CAMERA)
                                        if (res == PermissionRequest.RESOURCE_AUDIO_CAPTURE) perms.add(Manifest.permission.RECORD_AUDIO)
                                    }
                                    if (perms.isEmpty()) request.grant(request.resources)
                                    else { pendingPermReq = request; permLauncher.launch(perms.toTypedArray()) }
                                }
                                override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
                                    callback?.invoke(origin, true, false)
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
                            loadUrl("file:///android_asset/index.html")
                            webViewRef = this
                        }
                    }
                )
            }
        }
    """.trimIndent() + "\n"

    private fun generateMainActivity(pkg: String, bgLongHex: String, immersive: Boolean, biometric: Boolean, keepScreenOn: Boolean): String {
        val immCall = if (immersive) "applyImmersive()" else ""
        val screenFlag = if (keepScreenOn) "window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)" else ""
        val bioBlock = if (biometric) """
            var unlocked by remember { mutableStateOf(false) }
            if (!unlocked) {
                Box(modifier = Modifier.fillMaxSize().background(Color($bgLongHex)).imePadding(), contentAlignment = Alignment.Center) {
                    Button(onClick = { authenticateUser { unlocked = true } }) { Text("Разблокировать") }
                }
                LaunchedEffect(Unit) { authenticateUser { unlocked = true } }
            } else {
                Box(modifier = Modifier.fillMaxSize().background(Color($bgLongHex)).imePadding()) { HtmlScreen() }
            }
        """.trimIndent() else """
            Box(modifier = Modifier.fillMaxSize().background(Color($bgLongHex)).imePadding()) { HtmlScreen() }
        """.trimIndent()

        val bioFun = if (biometric) """
            private fun authenticateUser(onSuccess: () -> Unit) {
                val bm = BiometricManager.from(this)
                if (bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) != BiometricManager.BIOMETRIC_SUCCESS) { onSuccess(); return }
                val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { onSuccess() }
                })
                prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Вход в приложение").setNegativeButtonText("Отмена")
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK).build())
            }
        """.trimIndent() else ""

        return """
            package $pkg
            import android.os.Bundle; import android.view.WindowManager
            import androidx.activity.compose.setContent
            import androidx.biometric.BiometricManager; import androidx.biometric.BiometricPrompt
            import androidx.compose.foundation.background; import androidx.compose.foundation.layout.*
            import androidx.compose.material3.*; import androidx.compose.runtime.*; import androidx.compose.ui.*
            import androidx.compose.ui.graphics.Color; import androidx.core.content.ContextCompat
            import androidx.core.view.*; import androidx.fragment.app.FragmentActivity
            class MainActivity : FragmentActivity() {
                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    $screenFlag
                    $immCall
                    setContent { $bioBlock }
                }
                override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) { $immCall } }
                private fun applyImmersive() {
                    WindowCompat.setDecorFitsSystemWindows(window, false)
                    val c = WindowInsetsControllerCompat(window, window.decorView)
                    c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    c.hide(WindowInsetsCompat.Type.systemBars())
                }
                $bioFun
            }
        """.trimIndent() + "\n"
    }
}
