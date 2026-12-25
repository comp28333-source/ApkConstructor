package com.blik.apkconstructor

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class ProjectDbHelper(context: Context) : SQLiteOpenHelper(
    context.applicationContext, "apk_constructor.db", null, 2
) {
    init { setWriteAheadLoggingEnabled(true) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS projects (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                project_name TEXT NOT NULL, app_title TEXT NOT NULL,
                package_name TEXT NOT NULL, repo_name TEXT NOT NULL,
                gh_user TEXT NOT NULL, gh_email TEXT NOT NULL,
                version_code INTEGER NOT NULL, version_name TEXT NOT NULL,
                bg_color_hex TEXT NOT NULL, immersive_mode INTEGER NOT NULL,
                enable_js_bridge INTEGER NOT NULL, enable_biometric INTEGER NOT NULL,
                html_content TEXT NOT NULL, icon_base64 TEXT,
                editor_mode TEXT NOT NULL DEFAULT 'html',
                visual_blocks_json TEXT NOT NULL DEFAULT '[]',
                assets_zip_path TEXT,
                orientation_mode TEXT NOT NULL DEFAULT 'auto',
                keep_screen_on INTEGER NOT NULL DEFAULT 0,
                auto_inc_version INTEGER NOT NULL DEFAULT 1,
                perm_camera INTEGER NOT NULL DEFAULT 0,
                perm_location INTEGER NOT NULL DEFAULT 0,
                perm_audio INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL
            )
        """.trimIndent())
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            val alters = listOf(
                "ALTER TABLE projects ADD COLUMN editor_mode TEXT NOT NULL DEFAULT 'html'",
                "ALTER TABLE projects ADD COLUMN visual_blocks_json TEXT NOT NULL DEFAULT '[]'",
                "ALTER TABLE projects ADD COLUMN assets_zip_path TEXT",
                "ALTER TABLE projects ADD COLUMN orientation_mode TEXT NOT NULL DEFAULT 'auto'",
                "ALTER TABLE projects ADD COLUMN keep_screen_on INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE projects ADD COLUMN auto_inc_version INTEGER NOT NULL DEFAULT 1",
                "ALTER TABLE projects ADD COLUMN perm_camera INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE projects ADD COLUMN perm_location INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE projects ADD COLUMN perm_audio INTEGER NOT NULL DEFAULT 0"
            )
            for (sql in alters) { try { db.execSQL(sql) } catch (_: Exception) {} }
        }
    }

    private fun Cursor.str(col: String, def: String = ""): String {
        val i = getColumnIndex(col); return if (i >= 0 && !isNull(i)) getString(i) else def
    }
    private fun Cursor.bool(col: String, def: Boolean = false): Boolean {
        val i = getColumnIndex(col); return if (i >= 0 && !isNull(i)) getInt(i) == 1 else def
    }

    fun getAllProjects(): List<ProjectConfig> {
        val list = mutableListOf<ProjectConfig>()
        readableDatabase.rawQuery("SELECT * FROM projects ORDER BY updated_at DESC", null).use { c ->
            while (c.moveToNext()) {
                list.add(ProjectConfig(
                    id = c.getLong(c.getColumnIndexOrThrow("id")),
                    projectName = c.str("project_name", "MyHtmlApp"),
                    appTitle = c.str("app_title", "MyHtmlApp"),
                    packageName = c.str("package_name", "com.blik.myhtmlapp"),
                    repoName = c.str("repo_name", "MyHtmlApp"),
                    ghUser = c.str("gh_user", "comp28333-source"),
                    ghEmail = c.str("gh_email", "comp28333-source@users.noreply.github.com"),
                    versionCode = c.getInt(c.getColumnIndexOrThrow("version_code")),
                    versionName = c.str("version_name", "1.0.0"),
                    bgColorHex = c.str("bg_color_hex", "#181C23"),
                    immersiveMode = c.bool("immersive_mode", true),
                    enableJsBridge = c.bool("enable_js_bridge", true),
                    enableBiometric = c.bool("enable_biometric", false),
                    htmlContent = c.str("html_content", StarterTemplates.DEFAULT_HTML),
                    iconBase64 = c.getColumnIndex("icon_base64").let { if (it >= 0 && !c.isNull(it)) c.getString(it) else null },
                    editorMode = c.str("editor_mode", "html"),
                    visualBlocksJson = c.str("visual_blocks_json", StarterTemplates.DEFAULT_BLOCKS_JSON),
                    assetsZipPath = c.getColumnIndex("assets_zip_path").let { if (it >= 0 && !c.isNull(it)) c.getString(it) else null },
                    orientationMode = c.str("orientation_mode", "auto"),
                    keepScreenOn = c.bool("keep_screen_on", false),
                    autoIncrementVersion = c.bool("auto_inc_version", true),
                    permCamera = c.bool("perm_camera", false),
                    permLocation = c.bool("perm_location", false),
                    permAudio = c.bool("perm_audio", false),
                    updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"))
                ))
            }
        }
        return list
    }

    fun saveProject(p: ProjectConfig): Long {
        val cv = ContentValues().apply {
            put("project_name", p.projectName); put("app_title", p.appTitle)
            put("package_name", p.packageName); put("repo_name", p.repoName)
            put("gh_user", p.ghUser); put("gh_email", p.ghEmail)
            put("version_code", p.versionCode); put("version_name", p.versionName)
            put("bg_color_hex", p.bgColorHex)
            put("immersive_mode", if (p.immersiveMode) 1 else 0)
            put("enable_js_bridge", if (p.enableJsBridge) 1 else 0)
            put("enable_biometric", if (p.enableBiometric) 1 else 0)
            put("html_content", p.htmlContent); put("icon_base64", p.iconBase64)
            put("editor_mode", p.editorMode); put("visual_blocks_json", p.visualBlocksJson)
            put("assets_zip_path", p.assetsZipPath); put("orientation_mode", p.orientationMode)
            put("keep_screen_on", if (p.keepScreenOn) 1 else 0)
            put("auto_inc_version", if (p.autoIncrementVersion) 1 else 0)
            put("perm_camera", if (p.permCamera) 1 else 0)
            put("perm_location", if (p.permLocation) 1 else 0)
            put("perm_audio", if (p.permAudio) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        return if (p.id > 0L) {
            writableDatabase.update("projects", cv, "id = ?", arrayOf(p.id.toString()))
            p.id
        } else writableDatabase.insert("projects", null, cv)
    }

    fun deleteProject(id: Long) {
        if (id > 0L) writableDatabase.delete("projects", "id = ?", arrayOf(id.toString()))
    }
}
