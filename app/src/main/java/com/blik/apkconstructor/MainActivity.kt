package com.blik.apkconstructor

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private val BgDark = Color(0xFF181C23)
private val CardDark = Color(0xFF222834)
private val BorderDark = Color(0xFF333D4F)
private val AccentBlue = Color(0xFF38BDF8)
private val TextMain = Color(0xFFEEF2F7)
private val TextMuted = Color(0xFF94A3B8)

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyImmersive()
        val db = ProjectDbHelper(applicationContext)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(primary = AccentBlue, background = BgDark, surface = CardDark, onBackground = TextMain, onSurface = TextMain)
            ) { ConstructorRoot(db) }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) applyImmersive() }

    private fun applyImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }
}

private fun installApkFile(context: Context, apkFile: File) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
        Toast.makeText(context, "Разрешите установку из этого источника", Toast.LENGTH_LONG).show()
        context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
        return
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
}

@Composable
fun ConstructorRoot(db: ProjectDbHelper) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var savedProjects by remember { mutableStateOf(db.getAllProjects()) }
    var current by remember { mutableStateOf(savedProjects.firstOrNull() ?: ProjectConfig()) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showPreview by remember { mutableStateOf(false) }
    var previewReload by remember { mutableIntStateOf(0) }
    var previewConsole by remember { mutableStateOf(listOf<String>()) }
    var showConsole by remember { mutableStateOf(false) }
    var ghToken by remember { mutableStateOf("") }
    var tokenInfo by remember { mutableStateOf<String?>(null) }
    var createRepoIfMissing by remember { mutableStateOf(true) }
    var isPushing by remember { mutableStateOf(false) }
    var isPolling by remember { mutableStateOf(false) }
    var isDownloadingApk by remember { mutableStateOf(false) }
    var pushLogs by remember { mutableStateOf(listOf<String>()) }
    var actionsUrl by remember { mutableStateOf<String?>(null) }
    var workflowRuns by remember { mutableStateOf<List<WorkflowRunInfo>>(emptyList()) }
    var failureSnippet by remember { mutableStateOf<String?>(null) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }

    val htmlPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } }
            if (text != null) {
                current = current.copy(editorMode = "html", htmlContent = text); previewReload++
                Toast.makeText(context, "HTML загружен (${text.length} симв.)", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val zipAssetPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val savedZip = withContext(Dispatchers.IO) {
                val dir = File(context.filesDir, "project_assets").apply { mkdirs() }
                val dest = File(dir, "assets_${System.currentTimeMillis()}.zip")
                context.contentResolver.openInputStream(uri)?.use { inp -> FileOutputStream(dest).use { inp.copyTo(it) } }
                if (dest.exists() && dest.length() > 0) dest.absolutePath else null
            }
            if (savedZip != null) {
                current = current.copy(editorMode = "zip", assetsZipPath = savedZip)
                Toast.makeText(context, "ZIP-сайт подключён", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val iconPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val b64 = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let { Base64.encodeToString(it, Base64.NO_WRAP) } }
            if (b64 != null) { current = current.copy(iconBase64 = b64); Toast.makeText(context, "Иконка выбрана", Toast.LENGTH_SHORT).show() }
        }
    }

    val zipExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val files = ProjectGenerator.generate(current)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        ZipOutputStream(out).use { zos -> for ((p, b) in files) { zos.putNextEntry(ZipEntry(p)); zos.write(b); zos.closeEntry() } }
                    }; true
                } catch (_: Exception) { false }
            }
            Toast.makeText(context, if (ok) "ZIP экспортирован" else "Ошибка ZIP", Toast.LENGTH_SHORT).show()
        }
    }

    fun persistCurrent(): ProjectConfig {
        val newId = db.saveProject(current)
        val updated = current.copy(id = newId)
        current = updated; savedProjects = db.getAllProjects()
        return updated
    }

    LaunchedEffect(isPolling) {
        while (isPolling) {
            delay(8000L)
            if (ghToken.isBlank()) { isPolling = false; break }
            GitHubApiClient.fetchWorkflowRuns(current.ghUser, current.repoName, ghToken).onSuccess { runs ->
                workflowRuns = runs
                val top = runs.firstOrNull()
                if (top != null && top.status == "completed") {
                    isPolling = false
                    if (top.conclusion == "failure") {
                        GitHubApiClient.fetchFailureLogSnippet(current.ghUser, current.repoName, top.id, ghToken)
                            .onSuccess { failureSnippet = it }
                    } else if (top.conclusion == "success") {
                        Toast.makeText(context, "APK успешно собран!", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(BgDark).imePadding()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().background(CardDark).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Конструктор APK Kotlin", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("${ProjectGenerator.sanitizeProjectName(current.projectName)}.apk • v${current.versionName} (${current.versionCode})", color = AccentBlue, fontSize = 11.sp)
                }
                IconButton(onClick = { persistCurrent(); Toast.makeText(context, "Сохранено", Toast.LENGTH_SHORT).show() }) {
                    Icon(Icons.Default.Save, null, tint = AccentBlue)
                }
                IconButton(onClick = { previewConsole = emptyList(); previewReload++; showPreview = true }) {
                    Icon(Icons.Default.PlayArrow, null, tint = Color(0xFF34D399))
                }
            }
            HorizontalDivider(color = BorderDark)
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (selectedTab) {
                    0 -> HtmlAndBlocksTab(
                        config = current,
                        onConfigChange = { current = it },
                        onImportHtml = { htmlPicker.launch(arrayOf("text/html", "text/plain", "*/*")) },
                        onImportZip = { zipAssetPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*")) },
                        onResetTemplate = { current = current.copy(editorMode = "html", htmlContent = StarterTemplates.DEFAULT_HTML) },
                        onOpenPreview = { previewConsole = emptyList(); previewReload++; showPreview = true }
                    )
                    1 -> ProjectSettingsTab(
                        config = current, savedProjects = savedProjects,
                        onConfigChange = { current = it }, onSelectProject = { current = it },
                        onNewProject = { current = ProjectConfig() },
                        onDeleteProject = { id ->
                            db.deleteProject(id); savedProjects = db.getAllProjects()
                            if (current.id == id) current = savedProjects.firstOrNull() ?: ProjectConfig()
                        },
                        onPickIcon = { iconPicker.launch(arrayOf("image/png", "image/*")) },
                        onClearIcon = { current = current.copy(iconBase64 = null) }
                    )
                    else -> GitHubBuildTab(
                        config = current, ghToken = ghToken, tokenInfo = tokenInfo,
                        createRepoIfMissing = createRepoIfMissing, isPushing = isPushing,
                        isPolling = isPolling, isDownloadingApk = isDownloadingApk,
                        logs = pushLogs, actionsUrl = actionsUrl, workflowRuns = workflowRuns,
                        failureSnippet = failureSnippet, downloadedApk = downloadedApk,
                        onConfigChange = { current = it },
                        onTokenChange = { ghToken = it; tokenInfo = null },
                        onVerifyToken = {
                            scope.launch {
                                GitHubApiClient.verifyToken(ghToken).onSuccess { info ->
                                    tokenInfo = "OK: @${info.login} | Права: ${info.scopes}" +
                                        if (!info.isFineGrained && (!info.hasRepoScope || !info.hasWorkflowScope)) " (НУЖНЫ repo + workflow!)" else ""
                                }.onFailure { err -> tokenInfo = "Ошибка: ${err.message}" }
                            }
                        },
                        onCreateRepoToggle = { createRepoIfMissing = it },
                        onBuildAndPush = {
                            val saved = persistCurrent()
                            isPushing = true; failureSnippet = null; downloadedApk = null
                            pushLogs = listOf("Генерация проекта (v${saved.versionName}, code=${saved.versionCode})...")
                            scope.launch {
                                val files = withContext(Dispatchers.Default) { ProjectGenerator.generate(saved) }
                                pushLogs = pushLogs + "Файлов: ${files.size}"
                                val res = GitHubApiClient.pushProject(
                                    owner = saved.ghUser, repo = saved.repoName, token = ghToken,
                                    createIfMissing = createRepoIfMissing,
                                    commitMessage = "Build ${saved.projectName} v${saved.versionName} (${saved.versionCode})",
                                    files = files, onProgress = { msg -> pushLogs = pushLogs + msg }
                                )
                                isPushing = false
                                res.onSuccess { url ->
                                    actionsUrl = url
                                    if (saved.autoIncrementVersion) {
                                        current = saved.copy(versionCode = saved.versionCode + 1)
                                        persistCurrent()
                                    }
                                    isPolling = true
                                    Toast.makeText(context, "Отправлено! Ждём сборку...", Toast.LENGTH_LONG).show()
                                }.onFailure { err -> pushLogs = pushLogs + "ОШИБКА: ${err.message}" }
                            }
                        },
                        onRefreshRuns = {
                            if (ghToken.isBlank()) Toast.makeText(context, "Введите PAT токен", Toast.LENGTH_SHORT).show()
                            else scope.launch {
                                GitHubApiClient.fetchWorkflowRuns(current.ghUser, current.repoName, ghToken).onSuccess { runs ->
                                    workflowRuns = runs
                                    val top = runs.firstOrNull()
                                    if (top?.conclusion == "failure") {
                                        GitHubApiClient.fetchFailureLogSnippet(current.ghUser, current.repoName, top.id, ghToken)
                                            .onSuccess { failureSnippet = it }
                                    }
                                }.onFailure { Toast.makeText(context, "Ошибка: ${it.message}", Toast.LENGTH_SHORT).show() }
                            }
                        },
                        onDownloadApk = { runId ->
                            isDownloadingApk = true
                            scope.launch {
                                val res = GitHubApiClient.downloadAndExtractApk(context, current.ghUser, current.repoName, runId, ghToken) { msg ->
                                    pushLogs = pushLogs + msg
                                }
                                isDownloadingApk = false
                                res.onSuccess { f ->
                                    downloadedApk = f
                                    Toast.makeText(context, "APK готов: ${f.name}", Toast.LENGTH_LONG).show()
                                }.onFailure { Toast.makeText(context, "Ошибка: ${it.message}", Toast.LENGTH_LONG).show() }
                            }
                        },
                        onInstallApk = { f -> installApkFile(context, f) },
                        onExportZip = { zipExporter.launch("${ProjectGenerator.sanitizeProjectName(current.projectName)}_project.zip") },
                        onOpenUrl = { url -> try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {} }
                    )
                }
            }
            HorizontalDivider(color = BorderDark)
            NavigationBar(containerColor = CardDark) {
                NavigationBarItem(selected = selectedTab == 0, onClick = { selectedTab = 0 }, icon = { Icon(Icons.Default.Code, null) }, label = { Text("HTML/Блоки") })
                NavigationBarItem(selected = selectedTab == 1, onClick = { selectedTab = 1 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Проект") })
                NavigationBarItem(selected = selectedTab == 2, onClick = { selectedTab = 2 }, icon = { Icon(Icons.Default.CloudUpload, null) }, label = { Text("GitHub") })
            }
        }
        if (showPreview) {
            Column(modifier = Modifier.fillMaxSize().background(BgDark)) {
                Row(
                    modifier = Modifier.fillMaxWidth().background(CardDark).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Предпросмотр + Консоль", color = TextMain, fontWeight = FontWeight.Bold)
                    Row {
                        TextButton(onClick = { showConsole = !showConsole }) {
                            Text("JS (${previewConsole.size})", color = if (showConsole) AccentBlue else TextMuted, fontSize = 12.sp)
                        }
                        IconButton(onClick = { previewReload++ }) { Icon(Icons.Default.Refresh, null, tint = AccentBlue) }
                        IconButton(onClick = { showPreview = false }) { Icon(Icons.Default.Close, null, tint = TextMain) }
                    }
                }
                PreviewWebView(
                    htmlContent = ProjectGenerator.resolveHtml(current),
                    bgColor = parseHexColorOrDefault(current.bgColorHex),
                    enableJsBridge = current.enableJsBridge,
                    reloadVersion = previewReload,
                    onConsoleLog = { line -> previewConsole = (previewConsole + line).takeLast(60) },
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
                if (showConsole) {
                    Column(modifier = Modifier.fillMaxWidth().height(150.dp).background(Color(0xFF0B1120)).padding(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("JS Консоль", color = AccentBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Text("Очистить", color = TextMuted, fontSize = 11.sp, modifier = Modifier.clickable { previewConsole = emptyList() })
                        }
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            for (c in previewConsole) Text(c, color = Color(0xFFA7F3D0), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HtmlAndBlocksTab(
    config: ProjectConfig, onConfigChange: (ProjectConfig) -> Unit,
    onImportHtml: () -> Unit, onImportZip: () -> Unit, onResetTemplate: () -> Unit, onOpenPreview: () -> Unit
) {
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("html" to "HTML-код", "blocks" to "Блоки", "zip" to "ZIP-сайт").forEach { (mode, label) ->
                val sel = config.editorMode == mode
                Box(
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                        .background(if (sel) AccentBlue else CardDark)
                        .clickable { onConfigChange(config.copy(editorMode = mode)) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, color = if (sel) Color(0xFF0B1120) else TextMain, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        when (config.editorMode) {
            "blocks" -> VisualBlocksEditor(config = config, onConfigChange = onConfigChange, onOpenPreview = onOpenPreview)
            "zip" -> Column(
                modifier = Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardDark).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Многофайловый сайт / HTML5-игра (ZIP)", color = TextMain, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("Загрузите .zip архив с index.html, css/, js/, картинками. Архив будет распакован в assets/ при сборке APK.", color = TextMuted, fontSize = 13.sp)
                Button(onClick = onImportZip, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Archive, null); Spacer(Modifier.width(8.dp)); Text("Выбрать .zip архив")
                }
                val zipName = config.assetsZipPath?.let { File(it).takeIf { f -> f.exists() }?.let { f -> "${f.name} (${f.length() / 1024} КБ)" } }
                Text("Текущий архив: ${zipName ?: "не выбран"}", color = if (zipName != null) Color(0xFF34D399) else TextMuted, fontSize = 13.sp)
            }
            else -> {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onImportHtml, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = CardDark, contentColor = AccentBlue)) {
                        Icon(Icons.Default.FolderOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Файл .html", fontSize = 13.sp)
                    }
                    Button(onClick = onResetTemplate, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = CardDark, contentColor = TextMain)) {
                        Icon(Icons.Default.Build, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Шаблон", fontSize = 13.sp)
                    }
                    Button(onClick = onOpenPreview, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669), contentColor = Color.White)) {
                        Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp))
                    }
                }
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (block in StarterTemplates.BLOCKS) {
                        AssistChip(
                            onClick = { onConfigChange(config.copy(htmlContent = insertBlockIntoHtml(config.htmlContent, block.html))); Toast.makeText(context, "Вставлен: ${block.title}", Toast.LENGTH_SHORT).show() },
                            label = { Text(block.title, fontSize = 12.sp) }
                        )
                    }
                }
                OutlinedTextField(
                    value = config.htmlContent, onValueChange = { onConfigChange(config.copy(htmlContent = it)) },
                    label = { Text("HTML-код (index.html)") }, modifier = Modifier.weight(1f).fillMaxWidth(),
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = TextMain)
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.VisualBlocksEditor(
    config: ProjectConfig, onConfigChange: (ProjectConfig) -> Unit, onOpenPreview: () -> Unit
) {
    val blocks = remember(config.visualBlocksJson) { VisualBlockComposer.parseBlocks(config.visualBlocksJson) }
    fun saveBlocks(list: List<VisualBlock>) = onConfigChange(config.copy(visualBlocksJson = VisualBlockComposer.encodeBlocks(list)))

    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("header" to "+ Шапка", "text" to "+ Текст", "button" to "+ Кнопка", "counter" to "+ Счётчик", "input" to "+ Поле", "fetch" to "+ HTTP", "file" to "+ Файл").forEach { (type, lbl) ->
            AssistChip(onClick = {
                val id = "b_${System.currentTimeMillis()}"
                val nb = VisualBlock(id, type, lbl.removePrefix("+ "), if (type == "fetch") "https://api.github.com/zen" else if (type == "counter") id else "Текст")
                saveBlocks(blocks + nb)
            }, label = { Text(lbl, fontSize = 12.sp) })
        }
    }
    Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEachIndexed { idx, b ->
            Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardDark).border(1.dp, BorderDark, RoundedCornerShape(12.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("#${idx + 1} • ${b.type.uppercase()}", color = AccentBlue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Row {
                        if (idx > 0) IconButton(onClick = { val m = blocks.toMutableList(); val t = m[idx]; m[idx] = m[idx - 1]; m[idx - 1] = t; saveBlocks(m) }, Modifier.size(28.dp)) { Icon(Icons.Default.ArrowUpward, null, Modifier.size(16.dp)) }
                        if (idx < blocks.lastIndex) IconButton(onClick = { val m = blocks.toMutableList(); val t = m[idx]; m[idx] = m[idx + 1]; m[idx + 1] = t; saveBlocks(m) }, Modifier.size(28.dp)) { Icon(Icons.Default.ArrowDownward, null, Modifier.size(16.dp)) }
                        IconButton(onClick = { saveBlocks(blocks.filterIndexed { i, _ -> i != idx }) }, Modifier.size(28.dp)) { Icon(Icons.Default.Delete, null, Modifier.size(16.dp), tint = TextMuted) }
                    }
                }
                OutlinedTextField(value = b.title, onValueChange = { v -> saveBlocks(blocks.mapIndexed { i, x -> if (i == idx) x.copy(title = v) else x }) }, label = { Text("Заголовок / Кнопка") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = b.body, onValueChange = { v -> saveBlocks(blocks.mapIndexed { i, x -> if (i == idx) x.copy(body = v) else x }) }, label = { Text(if (b.type == "fetch") "URL запроса" else "Текст / Ключ") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        }
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = {
            val html = VisualBlockComposer.compileToHtml(config.appTitle, config.bgColorHex, blocks)
            onConfigChange(config.copy(editorMode = "html", htmlContent = html))
        }, modifier = Modifier.weight(1f)) { Text("В HTML-код", fontSize = 13.sp) }
        Button(onClick = onOpenPreview, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669), contentColor = Color.White)) { Text("Предпросмотр", fontSize = 13.sp) }
    }
}

private fun insertBlockIntoHtml(html: String, blockHtml: String): String {
    val bodyClose = html.lastIndexOf("</body>", ignoreCase = true)
    return if (bodyClose >= 0) html.substring(0, bodyClose) + "\n" + blockHtml + "\n" + html.substring(bodyClose) else html + "\n" + blockHtml
}

@Composable
private fun ProjectSettingsTab(
    config: ProjectConfig, savedProjects: List<ProjectConfig>,
    onConfigChange: (ProjectConfig) -> Unit, onSelectProject: (ProjectConfig) -> Unit,
    onNewProject: () -> Unit, onDeleteProject: (Long) -> Unit, onPickIcon: () -> Unit, onClearIcon: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Проекты (${savedProjects.size})", color = TextMain, fontWeight = FontWeight.Bold)
            TextButton(onClick = onNewProject) { Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Новый") }
        }
        if (savedProjects.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in savedProjects) {
                    val active = p.id == config.id
                    Row(
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (active) Color(0xFF1E3A5F) else CardDark)
                            .border(1.dp, if (active) AccentBlue else BorderDark, RoundedCornerShape(10.dp)).clickable { onSelectProject(p) }.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(p.projectName, color = TextMain, fontSize = 13.sp); Spacer(Modifier.width(6.dp))
                        Icon(Icons.Default.Delete, null, tint = TextMuted, modifier = Modifier.size(16.dp).clickable { onDeleteProject(p.id) })
                    }
                }
            }
        }
        HorizontalDivider(color = BorderDark)
        OutlinedTextField(
            value = config.projectName,
            onValueChange = { v -> val c = ProjectGenerator.sanitizeProjectName(v); onConfigChange(config.copy(projectName = v, repoName = c, packageName = "com.blik." + c.lowercase().replace("-", "_"))) },
            label = { Text("Имя проекта / APK") }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(value = config.appTitle, onValueChange = { onConfigChange(config.copy(appTitle = it)) }, label = { Text("Название на экране") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = config.packageName, onValueChange = { onConfigChange(config.copy(packageName = it)) }, label = { Text("Package ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = config.versionName, onValueChange = { onConfigChange(config.copy(versionName = it)) }, label = { Text("Версия") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(value = config.versionCode.toString(), onValueChange = { v -> onConfigChange(config.copy(versionCode = v.filter { it.isDigit() }.toIntOrNull() ?: 1)) }, label = { Text("Code") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(value = config.bgColorHex, onValueChange = { onConfigChange(config.copy(bgColorHex = it)) }, label = { Text("Цвет фона (#181C23)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("auto" to "Авто", "portrait" to "Портрет", "landscape" to "Альбом").forEach { (m, l) ->
                val sel = config.orientationMode == m
                Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (sel) AccentBlue else CardDark).clickable { onConfigChange(config.copy(orientationMode = m)) }.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text(l, color = if (sel) Color(0xFF0B1120) else TextMain, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardDark).border(1.dp, BorderDark, RoundedCornerShape(12.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            val bmp = remember(config.iconBase64) { config.iconBase64?.let { try { val b = Base64.decode(it, Base64.DEFAULT); BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() } catch (_: Exception) { null } } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (bmp != null) Image(bmp, null, Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)))
                else Box(Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)).background(BgDark), contentAlignment = Alignment.Center) { Icon(Icons.Default.Image, null, tint = AccentBlue) }
                Spacer(Modifier.width(10.dp))
                Column { Text("Иконка APK", color = TextMain, fontWeight = FontWeight.Medium); Text(if (bmp != null) "Свой PNG" else "Стандартная", color = TextMuted, fontSize = 12.sp) }
            }
            Row { TextButton(onClick = onPickIcon) { Text("Выбрать") }; if (bmp != null) TextButton(onClick = onClearIcon) { Text("Сброс") } }
        }
        SettingSwitchRow("Иммерсивный экран", "Скрыть системные бары + imePadding", config.immersiveMode) { onConfigChange(config.copy(immersiveMode = it)) }
        SettingSwitchRow("JS-мост (SharedState + httpFetch + vibrate)", "SQLite, обход CORS, blob:, шаринг", config.enableJsBridge) { onConfigChange(config.copy(enableJsBridge = it)) }
        SettingSwitchRow("Вход по биометрии", "BiometricPrompt при старте", config.enableBiometric) { onConfigChange(config.copy(enableBiometric = it)) }
        SettingSwitchRow("Не гасить экран", "FLAG_KEEP_SCREEN_ON", config.keepScreenOn) { onConfigChange(config.copy(keepScreenOn = it)) }
        SettingSwitchRow("Авто +1 к versionCode", "Удобное обновление APK поверх старого", config.autoIncrementVersion) { onConfigChange(config.copy(autoIncrementVersion = it)) }
        SettingSwitchRow("Разрешение: Камера", "CAMERA в AndroidManifest", config.permCamera) { onConfigChange(config.copy(permCamera = it)) }
        SettingSwitchRow("Разрешение: Геолокация", "ACCESS_FINE_LOCATION", config.permLocation) { onConfigChange(config.copy(permLocation = it)) }
        SettingSwitchRow("Разрешение: Микрофон", "RECORD_AUDIO", config.permAudio) { onConfigChange(config.copy(permAudio = it)) }
    }
}

@Composable
private fun SettingSwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardDark).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = TextMuted, fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun GitHubBuildTab(
    config: ProjectConfig, ghToken: String, tokenInfo: String?, createRepoIfMissing: Boolean,
    isPushing: Boolean, isPolling: Boolean, isDownloadingApk: Boolean,
    logs: List<String>, actionsUrl: String?, workflowRuns: List<WorkflowRunInfo>,
    failureSnippet: String?, downloadedApk: File?,
    onConfigChange: (ProjectConfig) -> Unit, onTokenChange: (String) -> Unit, onVerifyToken: () -> Unit,
    onCreateRepoToggle: (Boolean) -> Unit, onBuildAndPush: () -> Unit, onRefreshRuns: () -> Unit,
    onDownloadApk: (Long) -> Unit, onInstallApk: (File) -> Unit, onExportZip: () -> Unit, onOpenUrl: (String) -> Unit
) {
    var showToken by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(value = config.ghUser, onValueChange = { onConfigChange(config.copy(ghUser = it)) }, label = { Text("GitHub Пользователь") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = config.repoName, onValueChange = { onConfigChange(config.copy(repoName = it)) }, label = { Text("Репозиторий (main)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            value = ghToken, onValueChange = onTokenChange, label = { Text("GitHub PAT токен") }, singleLine = true,
            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = { IconButton(onClick = { showToken = !showToken }) { Icon(if (showToken) Icons.Default.VisibilityOff else Icons.Default.Visibility, null) } },
            modifier = Modifier.fillMaxWidth()
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onVerifyToken, modifier = Modifier.weight(1f)) { Text("Проверить токен", fontSize = 13.sp) }
            OutlinedButton(onClick = onExportZip, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Archive, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("ZIP проекта", fontSize = 13.sp) }
        }
        if (tokenInfo != null) {
            Text(tokenInfo, color = if (tokenInfo.startsWith("OK")) Color(0xFF34D399) else Color(0xFFF87171), fontSize = 12.sp)
        }
        SettingSwitchRow("Создать репозиторий автоматически", "Если его ещё нет на GitHub", createRepoIfMissing, onCreateRepoToggle)
        Button(
            onClick = onBuildAndPush, enabled = !isPushing, modifier = Modifier.fillMaxWidth().height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color(0xFF0B1120))
        ) {
            if (isPushing) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color(0xFF0B1120)); Spacer(Modifier.width(8.dp)); Text("Отправка...", fontWeight = FontWeight.Bold) }
            else { Icon(Icons.Default.CloudUpload, null); Spacer(Modifier.width(8.dp)); Text("Преобразовать и на GitHub", fontWeight = FontWeight.Bold) }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onRefreshRuns, modifier = Modifier.weight(1f)) {
                if (isPolling) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(6.dp)); Text("Ждём сборку...", fontSize = 13.sp) }
                else { Icon(Icons.Default.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Статус сборки", fontSize = 13.sp) }
            }
            if (actionsUrl != null) {
                OutlinedButton(onClick = { onOpenUrl(actionsUrl) }, modifier = Modifier.weight(1f)) { Text("Браузер", fontSize = 13.sp) }
            }
        }
        if (downloadedApk != null) {
            Button(
                onClick = { onInstallApk(downloadedApk) },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669), contentColor = Color.White)
            ) {
                Icon(Icons.Default.CheckCircle, null); Spacer(Modifier.width(8.dp)); Text("Установить ${downloadedApk.name}", fontWeight = FontWeight.Bold)
            }
        }
        for (run in workflowRuns) {
            val isOk = run.status == "completed" && run.conclusion == "success"
            val st = if (run.status != "completed") run.status else if (isOk) "Готово (APK)" else (run.conclusion ?: run.status)
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(CardDark).border(1.dp, BorderDark, RoundedCornerShape(10.dp)).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f).clickable { if (run.htmlUrl.isNotEmpty()) onOpenUrl(run.htmlUrl) }) {
                    Text(run.name, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(st, color = if (isOk) Color(0xFF34D399) else AccentBlue, fontSize = 12.sp)
                }
                if (isOk) {
                    Button(onClick = { onDownloadApk(run.id) }, enabled = !isDownloadingApk) {
                        if (isDownloadingApk) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else { Icon(Icons.Default.Download, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("APK", fontSize = 12.sp) }
                    }
                } else {
                    TextButton(onClick = { if (run.htmlUrl.isNotEmpty()) onOpenUrl(run.htmlUrl) }) { Text("Лог", fontSize = 12.sp) }
                }
            }
        }
        if (failureSnippet != null) {
            Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF2A1215)).border(1.dp, Color(0xFF7F1D1D), RoundedCornerShape(10.dp)).padding(10.dp)) {
                Text("Ошибка сборки Kotlin:", color = Color(0xFFFCA5A5), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(failureSnippet, color = Color(0xFFFECACA), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
        if (logs.isNotEmpty()) {
            Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF0F172A)).border(1.dp, BorderDark, RoundedCornerShape(10.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                for (line in logs) Text(line, color = Color(0xFFA7F3D0), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
    }
}

private fun parseHexColorOrDefault(hex: String): Color = try {
    Color(android.graphics.Color.parseColor(ProjectGenerator.sanitizeHexColor(hex)))
} catch (_: Exception) { BgDark }
