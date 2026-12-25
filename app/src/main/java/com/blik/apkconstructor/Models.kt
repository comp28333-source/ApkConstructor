package com.blik.apkconstructor

import kotlinx.serialization.Serializable

@Serializable
data class VisualBlock(
    val id: String,
    val type: String,
    val title: String,
    val body: String = "",
    val action: String = "",
    val colorHex: String = "#38BDF8"
)

@Serializable
data class ProjectConfig(
    val id: Long = 0L,
    val projectName: String = "MyHtmlApp",
    val appTitle: String = "MyHtmlApp",
    val packageName: String = "com.blik.myhtmlapp",
    val repoName: String = "MyHtmlApp",
    val ghUser: String = "comp28333-source",
    val ghEmail: String = "comp28333-source@users.noreply.github.com",
    val versionCode: Int = 1,
    val versionName: String = "1.0.0",
    val bgColorHex: String = "#181C23",
    val immersiveMode: Boolean = true,
    val enableJsBridge: Boolean = true,
    val enableBiometric: Boolean = false,
    val htmlContent: String = StarterTemplates.DEFAULT_HTML,
    val iconBase64: String? = null,
    val editorMode: String = "html",
    val visualBlocksJson: String = StarterTemplates.DEFAULT_BLOCKS_JSON,
    val assetsZipPath: String? = null,
    val orientationMode: String = "auto",
    val keepScreenOn: Boolean = false,
    val autoIncrementVersion: Boolean = true,
    val permCamera: Boolean = false,
    val permLocation: Boolean = false,
    val permAudio: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

data class HtmlBlockSnippet(val title: String, val html: String)

data class TokenCheckInfo(
    val login: String,
    val scopes: String,
    val hasRepoScope: Boolean,
    val hasWorkflowScope: Boolean,
    val isFineGrained: Boolean
)

@Serializable
data class WorkflowRunInfo(
    val id: Long,
    val name: String = "Build APK",
    val status: String = "",
    val conclusion: String? = null,
    val htmlUrl: String = "",
    val createdAt: String = ""
)

object StarterTemplates {
    const val DEFAULT_BLOCKS_JSON = """[{"id":"b1","type":"header","title":"Моё приложение","body":"Собрано из готовых блоков","action":"","colorHex":"#38BDF8"},{"id":"b2","type":"counter","title":"Счётчик в SQLite","body":"demo_cnt","action":"","colorHex":"#38BDF8"},{"id":"b3","type":"button","title":"Вибрация и Тост","body":"Привет из блока!","action":"vibrate_toast","colorHex":"#34D399"}]"""

    val DEFAULT_HTML = """<!DOCTYPE html>
<html lang="ru">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
  <title>Моё приложение</title>
  <style>
    * { box-sizing: border-box; margin: 0; padding: 0; }
    html, body { width: 100%; height: 100%; background: #181C23; color: #EEF2F7; font-family: system-ui, sans-serif; }
    .wrap { min-height: 100%; padding: 20px; display: flex; flex-direction: column; gap: 14px; }
    .card { background: #222834; border: 1px solid #30394A; border-radius: 14px; padding: 16px; }
    h1 { font-size: 22px; color: #38BDF8; margin-bottom: 6px; }
    p { font-size: 14px; color: #94A3B8; line-height: 1.45; }
    button { width: 100%; padding: 13px 16px; border: none; border-radius: 12px; font-size: 15px; font-weight: 600; background: #38BDF8; color: #0B1120; }
    button.sec { background: #334155; color: #EEF2F7; margin-top: 8px; }
    pre { margin-top: 10px; padding: 10px; border-radius: 10px; background: #0F172A; color: #A7F3D0; font-size: 12px; white-space: pre-wrap; }
  </style>
</head>
<body>
  <div class="wrap">
    <div class="card">
      <h1>HTML -> Kotlin APK</h1>
      <p>SQLite SharedState, httpFetch без CORS, выбор файлов, вибрация и шаринг.</p>
    </div>
    <div class="card">
      <button onclick="incCounter()">Счётчик в SQLite: <span id="cnt">0</span></button>
      <button class="sec" onclick="exportBackup()">Скачать JSON-бэкап</button>
      <pre id="out">Готово.</pre>
    </div>
  </div>
  <script>
    function getState() {
      if (window.SharedState) return window.SharedState.get('demo_state') || { count: 0 };
      return JSON.parse(localStorage.getItem('demo_state') || '{"count":0}');
    }
    function saveState(st) {
      if (window.SharedState) window.SharedState.set('demo_state', st);
      else localStorage.setItem('demo_state', JSON.stringify(st));
    }
    function render() { document.getElementById('cnt').textContent = getState().count; }
    function incCounter() {
      var st = getState(); st.count = (st.count || 0) + 1;
      saveState(st); render();
      if (window.AndroidBridge) window.AndroidBridge.vibrate(40);
      document.getElementById('out').textContent = 'SQLite: ' + JSON.stringify(st);
    }
    function exportBackup() {
      var blob = new Blob([JSON.stringify(getState(), null, 2)], { type: 'application/json' });
      var url = URL.createObjectURL(blob);
      var a = document.createElement('a'); a.href = url; a.download = 'backup.json';
      document.body.appendChild(a); a.click(); a.remove();
      setTimeout(function() { URL.revokeObjectURL(url); }, 1000);
    }
    render();
  </script>
</body>
</html>"""

    val BLOCKS = listOf(
        HtmlBlockSnippet("+ Карточка", """<div style="background:#222834;border:1px solid #30394A;border-radius:14px;padding:16px;margin:12px 0;"><h2 style="color:#38BDF8;font-size:18px;margin-bottom:6px;">Заголовок</h2><p style="color:#CBD5E1;font-size:14px;">Текст блока</p></div>"""),
        HtmlBlockSnippet("+ Кнопка", """<button onclick="if(window.AndroidBridge){window.AndroidBridge.vibrate(40);window.AndroidBridge.showToast('Нажато!');}" style="width:100%;padding:14px;border:none;border-radius:12px;background:#38BDF8;color:#0F172A;font-weight:700;font-size:15px;margin:8px 0;">Действие</button>"""),
        HtmlBlockSnippet("+ Файл/Фото", """<input type="file" onchange="if(this.files[0]&&window.AndroidBridge)window.AndroidBridge.showToast('Файл: '+this.files[0].name)" style="color:#EEF2F7;margin:8px 0;" />"""),
        HtmlBlockSnippet("+ SharedState", """<script>
function saveData(k, obj) { if (window.SharedState) window.SharedState.set(k, obj); }
function loadData(k) { return window.SharedState ? window.SharedState.get(k) : null; }
</script>"""),
        HtmlBlockSnippet("+ httpFetch", """<script>
function nativeGet(url) { return window.AndroidBridge ? JSON.parse(window.AndroidBridge.httpFetch(url, 'GET', '{}', null)) : null; }
</script>""")
    )
}
