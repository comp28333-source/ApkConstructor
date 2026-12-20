package com.blik.apkconstructor

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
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
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }

    private fun applyImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }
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
    var ghToken by remember { mutableStateOf("") }
    var createRepoIfMissing by remember { mutableStateOf(true) }
    var isPushing by remember { mutableStateOf(false) }
    var pushLogs by remember { mutableStateOf(listOf<String>()) }
    var actionsUrl by remember { mutableStateOf<String?>(null) }
    var workflowRuns by remember { mutableStateOf<List<WorkflowRunInfo>>(emptyList()) }

    val htmlPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            }
            if (text != null) {
                current = current.copy(htmlContent = text); previewReload++
                Toast.makeText(context, "HTML загружен (${text.length} симв.)", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val iconPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val b64 = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
            }
            if (b64 != null) {
                current = current.copy(iconBase64 = b64)
                Toast.makeText(context, "Иконка выбрана", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val zipExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val files = ProjectGenerator.generate(current)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        ZipOutputStream(out).use { zos ->
                            for ((path, bytes) in files) { zos.putNextEntry(ZipEntry(path)); zos.write(bytes); zos.closeEntry() }
                        }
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

    Box(modifier = Modifier.fillMaxSize().background(BgDark).imePadding()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().background(CardDark).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Конструктор APK Kotlin", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("${ProjectGenerator.sanitizeProjectName(current.projectName)}.apk • ${ProjectGenerator.sanitizePackageName(current.packageName)}", color = AccentBlue, fontSize = 11.sp)
                }
                IconButton(onClick = { persistCurrent(); Toast.makeText(context, "Сохранено", Toast.LENGTH_SHORT).show() }) {
                    Icon(Icons.Default.Save, contentDescription = "Сохранить", tint = AccentBlue)
                }
                IconButton(onClick = { previewReload++; showPreview = true }) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Предпросмотр", tint = Color(0xFF34D399))
                }
            }
            HorizontalDivider(color = BorderDark)
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (selectedTab) {
                    0 -> HtmlEditorTab(
                        html = current.htmlContent,
                        onHtmlChange = { current = current.copy(htmlContent = it) },
                        onImportHtml = { htmlPicker.launch(arrayOf("text/html", "text/plain", "*/*")) },
                        onResetTemplate = { current = current.copy(htmlContent = StarterTemplates.DEFAULT_HTML) },
                        onOpenPreview = { previewReload++; showPreview = true }
                    )
                    1 -> ProjectSettingsTab(
                        config = current, savedProjects = savedProjects,
                        onConfigChange = { current = it },
                        onSelectProject = { current = it },
                        onNewProject = { current = ProjectConfig() },
                        onDeleteProject = { id ->
                            db.deleteProject(id); savedProjects = db.getAllProjects()
                            if (current.id == id) current = savedProjects.firstOrNull() ?: ProjectConfig()
                        },
                        onPickIcon = { iconPicker.launch(arrayOf("image/png", "image/*")) },
                        onClearIcon = { current = current.copy(iconBase64 = null) }
                    )
                    else -> GitHubBuildTab(
                        config = current, ghToken = ghToken, createRepoIfMissing = createRepoIfMissing,
                        isPushing = isPushing, logs = pushLogs, actionsUrl = actionsUrl, workflowRuns = workflowRuns,
                        onConfigChange = { current = it }, onTokenChange = { ghToken = it },
                        onCreateRepoToggle = { createRepoIfMissing = it },
                        onBuildAndPush = {
                            val saved = persistCurrent(); isPushing = true
                            pushLogs = listOf("Генерация Kotlin + Compose проекта...")
                            scope.launch {
                                val files = withContext(Dispatchers.Default) { ProjectGenerator.generate(saved) }
                                pushLogs = pushLogs + "Сгенерировано файлов: ${files.size}"
                                val res = GitHubApiClient.pushProject(
                                    owner = saved.ghUser, repo = saved.repoName, token = ghToken,
                                    createIfMissing = createRepoIfMissing,
                                    commitMessage = "Build ${saved.projectName} v${saved.versionName}",
                                    files = files, onProgress = { msg -> pushLogs = pushLogs + msg }
                                )
                                isPushing = false
                                res.onSuccess { url -> actionsUrl = url; Toast.makeText(context, "Отправлено!", Toast.LENGTH_LONG).show() }
                                    .onFailure { err -> pushLogs = pushLogs + "ОШИБКА: ${err.message}" }
                            }
                        },
                        onRefreshRuns = {
                            if (ghToken.isBlank()) Toast.makeText(context, "Введите PAT токен", Toast.LENGTH_SHORT).show()
                            else scope.launch {
                                GitHubApiClient.fetchWorkflowRuns(current.ghUser, current.repoName, ghToken)
                                    .onSuccess { workflowRuns = it }
                                    .onFailure { Toast.makeText(context, "Ошибка: ${it.message}", Toast.LENGTH_SHORT).show() }
                            }
                        },
                        onExportZip = { zipExporter.launch("${ProjectGenerator.sanitizeProjectName(current.projectName)}_project.zip") },
                        onOpenUrl = { url -> try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {} }
                    )
                }
            }
            HorizontalDivider(color = BorderDark)
            NavigationBar(containerColor = CardDark) {
                NavigationBarItem(selected = selectedTab == 0, onClick = { selectedTab = 0 }, icon = { Icon(Icons.Default.Code, null) }, label = { Text("HTML") })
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
                    Text("Предпросмотр HTML", color = TextMain, fontWeight = FontWeight.Bold)
                    Row {
                        IconButton(onClick = { previewReload++ }) { Icon(Icons.Default.Refresh, null, tint = AccentBlue) }
                        IconButton(onClick = { showPreview = false }) { Icon(Icons.Default.Close, null, tint = TextMain) }
                    }
                }
                PreviewWebView(current.htmlContent, parseHexColorOrDefault(current.bgColorHex), previewReload, Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun HtmlEditorTab(
    html: String, onHtmlChange: (String) -> Unit,
    onImportHtml: () -> Unit, onResetTemplate: () -> Unit, onOpenPreview: () -> Unit
) {
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    onClick = { onHtmlChange(insertBlockIntoHtml(html, block.html)); Toast.makeText(context, "Добавлен: ${block.title}", Toast.LENGTH_SHORT).show() },
                    label = { Text(block.title, fontSize = 12.sp) }
                )
            }
        }
        OutlinedTextField(
            value = html, onValueChange = onHtmlChange, label = { Text("HTML-код (index.html)") },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = TextMain)
        )
    }
}

private fun insertBlockIntoHtml(html: String, blockHtml: String): String {
    val bodyClose = html.lastIndexOf("</body>", ignoreCase = true)
    return if (bodyClose >= 0) html.substring(0, bodyClose) + "\n" + blockHtml + "\n" + html.substring(bodyClose)
    else html + "\n" + blockHtml
}

@Composable
private fun ProjectSettingsTab(
    config: ProjectConfig, savedProjects: List<ProjectConfig>,
    onConfigChange: (ProjectConfig) -> Unit, onSelectProject: (ProjectConfig) -> Unit,
    onNewProject: () -> Unit, onDeleteProject: (Long) -> Unit,
    onPickIcon: () -> Unit, onClearIcon: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Проекты (${savedProjects.size})", color = TextMain, fontWeight = FontWeight.Bold)
            TextButton(onClick = onNewProject) { Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Новый") }
        }
        if (savedProjects.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in savedProjects) {
                    val active = p.id == config.id
                    Row(
                        modifier = Modifier.clip(RoundedCornerShape(10.dp))
                            .background(if (active) Color(0xFF1E3A5F) else CardDark)
                            .border(1.dp, if (active) AccentBlue else BorderDark, RoundedCornerShape(10.dp))
                            .clickable { onSelectProject(p) }.padding(horizontal = 10.dp, vertical = 6.dp),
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
            onValueChange = { v ->
                val clean = ProjectGenerator.sanitizeProjectName(v)
                onConfigChange(config.copy(projectName = v, repoName = clean, packageName = "com.blik." + clean.lowercase().replace("-", "_")))
            },
            label = { Text("Имя проекта / APK") }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(value = config.appTitle, onValueChange = { onConfigChange(config.copy(appTitle = it)) }, label = { Text("Название на экране") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = config.packageName, onValueChange = { onConfigChange(config.copy(packageName = it)) }, label = { Text("Package ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = config.versionName, onValueChange = { onConfigChange(config.copy(versionName = it)) }, label = { Text("Версия") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(value = config.versionCode.toString(), onValueChange = { v -> onConfigChange(config.copy(versionCode = v.filter { it.isDigit() }.toIntOrNull() ?: 1)) }, label = { Text("Code") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(value = config.bgColorHex, onValueChange = { onConfigChange(config.copy(bgColorHex = it)) }, label = { Text("Цвет фона (#181C23)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardDark).border(1.dp, BorderDark, RoundedCornerShape(12.dp)).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val bmp = remember(config.iconBase64) {
                config.iconBase64?.let { try { val b = Base64.decode(it, Base64.DEFAULT); BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() } catch (_: Exception) { null } }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (bmp != null) Image(bmp, null, Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)))
                else Box(Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)).background(BgDark), contentAlignment = Alignment.Center) { Icon(Icons.Default.Image, null, tint = AccentBlue) }
                Spacer(Modifier.width(10.dp))
                Column { Text("Иконка APK", color = TextMain, fontWeight = FontWeight.Medium); Text(if (bmp != null) "Свой PNG" else "Стандартная", color = TextMuted, fontSize = 12.sp) }
            }
            Row { TextButton(onClick = onPickIcon) { Text("Выбрать") }; if (bmp != null) TextButton(onClick = onClearIcon) { Text("Сброс") } }
        }
        SettingSwitchRow("Иммерсивный экран", "Скрыть системные бары + imePadding", config.immersiveMode) { onConfigChange(config.copy(immersiveMode = it)) }
        SettingSwitchRow("JS-мост (SharedState + httpFetch)", "SQLite-хранилище, обход CORS, blob:", config.enableJsBridge) { onConfigChange(config.copy(enableJsBridge = it)) }
        SettingSwitchRow("Вход по биометрии", "BiometricPrompt при старте", config.enableBiometric) { onConfigChange(config.copy(enableBiometric = it)) }
    }
}

@Composable
private fun SettingSwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardDark).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = TextMuted, fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun GitHubBuildTab(
    config: ProjectConfig, ghToken: String, createRepoIfMissing: Boolean, isPushing: Boolean,
    logs: List<String>, actionsUrl: String?, workflowRuns: List<WorkflowRunInfo>,
    onConfigChange: (ProjectConfig) -> Unit, onTokenChange: (String) -> Unit,
    onCreateRepoToggle: (Boolean) -> Unit, onBuildAndPush: () -> Unit,
    onRefreshRuns: () -> Unit, onExportZip: () -> Unit, onOpenUrl: (String) -> Unit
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
        SettingSwitchRow("Создать репозиторий автоматически", "Если его ещё нет на GitHub", createRepoIfMissing, onCreateRepoToggle)
        Button(
            onClick = onBuildAndPush, enabled = !isPushing, modifier = Modifier.fillMaxWidth().height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color(0xFF0B1120))
        ) {
            if (isPushing) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color(0xFF0B1120)); Spacer(Modifier.width(8.dp)); Text("Отправка...", fontWeight = FontWeight.Bold) }
            else { Icon(Icons.Default.CloudUpload, null); Spacer(Modifier.width(8.dp)); Text("Преобразовать и на GitHub", fontWeight = FontWeight.Bold) }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onRefreshRuns, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Статус", fontSize = 13.sp) }
            OutlinedButton(onClick = onExportZip, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Archive, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("ZIP", fontSize = 13.sp) }
        }
        if (actionsUrl != null) {
            Button(onClick = { onOpenUrl(actionsUrl) }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669), contentColor = Color.White)) {
                Icon(Icons.Default.CheckCircle, null); Spacer(Modifier.width(8.dp)); Text("Открыть Actions (скачать APK)")
            }
        }
        for (run in workflowRuns) {
            val st = if (run.status != "completed") run.status else if (run.conclusion == "success") "Готово (APK)" else (run.conclusion ?: run.status)
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(CardDark).border(1.dp, BorderDark, RoundedCornerShape(10.dp))
                    .clickable { if (run.htmlUrl.isNotEmpty()) onOpenUrl(run.htmlUrl) }.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) { Text(run.name, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold); Text(st, color = AccentBlue, fontSize = 12.sp) }
                Text("Открыть", color = AccentBlue, fontSize = 12.sp)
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

@Composable
private fun ProjectSettingsTab(
    config: ProjectConfig, savedProjects: List<ProjectConfig>,
    onConfigChange: (ProjectConfig) -> Unit, onSelectProject: (ProjectConfig) -> Unit,
    onNewProject: () -> Unit, onDeleteProject: (Long) -> Unit,
    onPickIcon: () -> Unit, onClearIcon: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Проекты (${savedProjects.size})", color = TextMain, fontWeight = FontWeight.Bold)
            TextButton(onClick = onNewProject) { Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Новый") }
        }
        if (savedProjects.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in savedProjects) {
                    val active = p.id == config.id
                    Row(
                        modifier = Modifier.clip(RoundedCornerShape(10.dp))
                            .background(if (active) Color(0xFF1E3A5F) else CardDark)
                            .border(1.dp, if (active) AccentBlue else BorderDark, RoundedCornerShape(10.dp))
                            .clickable { onSelectProject(p) }.padding(horizontal = 10.dp, vertical = 6.dp),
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
            onValueChange = { v ->
                val clean = ProjectGenerator.sanitizeProjectName(v)
                onConfigChange(config.copy(projectName = v, repoName = clean, packageName = "com.blik." + clean.lowercase().replace("-", "_")))
            },
            label = { Text("Имя проекта / APK") }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(value = config.appTitle, onValueChange = { onConfigChange(config.copy(appTitle = it)) }, label = { Text("Название на экране") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = config.packageName, onValueChange = { onConfigChange(config.copy(packageName = it)) }, label = { Text("Package ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = config.versionName, onValueChange = { onConfigChange(config.copy(versionName = it)) }, label = { Text("Версия") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(value = config.versionCode.toString(), onValueChange = { v -> onConfigChange(config.copy(versionCode = v.filter { it.isDigit() }.toIntOrNull() ?: 1)) }, label = { Text("Code") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(value = config.bgColorHex, onValueChange = { onConfigChange(config.copy(bgColorHex = it)) }, label = { Text("Цвет фона (#181C23)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardDark).border(1.dp, BorderDark, RoundedCornerShape(12.dp)).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val bmp = remember(config.iconBase64) {
                config.iconBase64?.let { try { val b = Base64.decode(it, Base64.DEFAULT); BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() } catch (_: Exception) { null } }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (bmp != null) Image(bmp, null, Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)))
                else Box(Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)).background(BgDark), contentAlignment = Alignment.Center) { Icon(Icons.Default.Image, null, tint = AccentBlue) }
                Spacer(Modifier.width(10.dp))
                Column { Text("Иконка APK", color = TextMain, fontWeight = FontWeight.Medium); Text(if (bmp != null) "Свой PNG" else "Стандартная", color = TextMuted, fontSize = 12.sp) }
            }
            Row { TextButton(onClick = onPickIcon) { Text("Выбрать") }; if (bmp != null) TextButton(onClick = onClearIcon) { Text("Сброс") } }
        }
        SettingSwitchRow("Иммерсивный экран", "Скрыть системные бары + imePadding", config.immersiveMode) { onConfigChange(config.copy(immersiveMode = it)) }
        SettingSwitchRow("JS-мост (SharedState + httpFetch)", "SQLite-хранилище, обход CORS, blob:", config.enableJsBridge) { onConfigChange(config.copy(enableJsBridge = it)) }
        SettingSwitchRow("Вход по биометрии", "BiometricPrompt при старте", config.enableBiometric) { onConfigChange(config.copy(enableBiometric = it)) }
    }
}

@Composable
private fun SettingSwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardDark).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = TextMuted, fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun GitHubBuildTab(
    config: ProjectConfig, ghToken: String, createRepoIfMissing: Boolean, isPushing: Boolean,
    logs: List<String>, actionsUrl: String?, workflowRuns: List<WorkflowRunInfo>,
    onConfigChange: (ProjectConfig) -> Unit, onTokenChange: (String) -> Unit,
    onCreateRepoToggle: (Boolean) -> Unit, onBuildAndPush: () -> Unit,
    onRefreshRuns: () -> Unit, onExportZip: () -> Unit, onOpenUrl: (String) -> Unit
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
        SettingSwitchRow("Создать репозиторий автоматически", "Если его ещё нет на GitHub", createRepoIfMissing, onCreateRepoToggle)
        Button(
            onClick = onBuildAndPush, enabled = !isPushing, modifier = Modifier.fillMaxWidth().height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color(0xFF0B1120))
        ) {
            if (isPushing) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color(0xFF0B1120)); Spacer(Modifier.width(8.dp)); Text("Отправка...", fontWeight = FontWeight.Bold) }
            else { Icon(Icons.Default.CloudUpload, null); Spacer(Modifier.width(8.dp)); Text("Преобразовать и на GitHub", fontWeight = FontWeight.Bold) }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onRefreshRuns, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Статус", fontSize = 13.sp) }
            OutlinedButton(onClick = onExportZip, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Archive, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("ZIP", fontSize = 13.sp) }
        }
        if (actionsUrl != null) {
            Button(onClick = { onOpenUrl(actionsUrl) }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669), contentColor = Color.White)) {
                Icon(Icons.Default.CheckCircle, null); Spacer(Modifier.width(8.dp)); Text("Открыть Actions (скачать APK)")
            }
        }
        for (run in workflowRuns) {
            val st = if (run.status != "completed") run.status else if (run.conclusion == "success") "Готово (APK)" else (run.conclusion ?: run.status)
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(CardDark).border(1.dp, BorderDark, RoundedCornerShape(10.dp))
                    .clickable { if (run.htmlUrl.isNotEmpty()) onOpenUrl(run.htmlUrl) }.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) { Text(run.name, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold); Text(st, color = AccentBlue, fontSize = 12.sp) }
                Text("Открыть", color = AccentBlue, fontSize = 12.sp)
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
