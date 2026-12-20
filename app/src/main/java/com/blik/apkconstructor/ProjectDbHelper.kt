package com.blik.apkconstructor

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class ProjectDbHelper(context: Context) : SQLiteOpenHelper(
    context.applicationContext, "apk_constructor.db", null, 1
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
                html_content TEXT NOT NULL, icon_base64 TEXT, updated_at INTEGER NOT NULL
            )
        """.trimIndent())
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun getAllProjects(): List<ProjectConfig> {
        val list = mutableListOf<ProjectConfig>()
        readableDatabase.rawQuery("SELECT * FROM projects ORDER BY updated_at DESC", null).use { c ->
            while (c.moveToNext()) {
                list.add(ProjectConfig(
                    id = c.getLong(c.getColumnIndexOrThrow("id")),
                    projectName = c.getString(c.getColumnIndexOrThrow("project_name")),
                    appTitle = c.getString(c.getColumnIndexOrThrow("app_title")),
                    packageName = c.getString(c.getColumnIndexOrThrow("package_name")),
                    repoName = c.getString(c.getColumnIndexOrThrow("repo_name")),
                    ghUser = c.getString(c.getColumnIndexOrThrow("gh_user")),
                    ghEmail = c.getString(c.getColumnIndexOrThrow("gh_email")),
                    versionCode = c.getInt(c.getColumnIndexOrThrow("version_code")),
                    versionName = c.getString(c.getColumnIndexOrThrow("version_name")),
                    bgColorHex = c.getString(c.getColumnIndexOrThrow("bg_color_hex")),
                    immersiveMode = c.getInt(c.getColumnIndexOrThrow("immersive_mode")) == 1,
                    enableJsBridge = c.getInt(c.getColumnIndexOrThrow("enable_js_bridge")) == 1,
                    enableBiometric = c.getInt(c.getColumnIndexOrThrow("enable_biometric")) == 1,
                    htmlContent = c.getString(c.getColumnIndexOrThrow("html_content")),
                    iconBase64 = c.getString(c.getColumnIndexOrThrow("icon_base64")),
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
