package com.blik.apkconstructor

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

object GitHubApiClient {
    private data class HttpResp(val code: Int, val body: String, val scopes: String? = null)
    private fun cleanToken(raw: String): String = raw.filter { !it.isWhitespace() }

    private fun request(url: String, method: String, token: String, jsonBody: String? = null): HttpResp {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method; connectTimeout = 20000; readTimeout = 30000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "ApkConstructor-Android")
            if (jsonBody != null) {
                doOutput = true; setRequestProperty("Content-Type", "application/json; charset=utf-8")
                outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            }
        }
        val code = conn.responseCode
        val scopes = conn.getHeaderField("X-OAuth-Scopes")
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        return HttpResp(code, stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "", scopes)
    }

    suspend fun verifyToken(rawToken: String): Result<TokenCheckInfo> = withContext(Dispatchers.IO) {
        try {
            val tok = cleanToken(rawToken)
            if (tok.isEmpty()) return@withContext Result.failure(IllegalArgumentException("Токен пустой"))
            val resp = request("https://api.github.com/user", "GET", tok)
            if (resp.code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP ${resp.code}: ${resp.body}"))
            val login = JSONObject(resp.body).optString("login", "unknown")
            val rawScopes = resp.scopes ?: return@withContext Result.success(TokenCheckInfo(login, "Fine-grained PAT", true, true, true))
            val list = rawScopes.split(',').map { it.trim().lowercase() }
            Result.success(TokenCheckInfo(login, rawScopes.ifBlank { "(нет прав!)" }, list.contains("repo"), list.contains("workflow"), false))
        } catch (e: Exception) { Result.failure(e) }
    }

    private fun ensureRepoAndMainHead(owner: String, repo: String, token: String, createIfMissing: Boolean, gitignoreBytes: ByteArray, onProgress: (String) -> Unit): String {
        onProgress("Проверка репозитория $owner/$repo...")
        val repoCheck = request("https://api.github.com/repos/$owner/$repo", "GET", token)
        if (repoCheck.code == 404) {
            if (!createIfMissing) throw IllegalStateException("Репозиторий $owner/$repo не найден")
            onProgress("Создание репозитория $repo...")
            val created = request("https://api.github.com/user/repos", "POST", token, JSONObject().put("name", repo).put("private", false).put("auto_init", false).toString())
            if (created.code !in 200..299) throw IllegalStateException("Ошибка создания (${created.code}): ${created.body}")
        } else if (repoCheck.code !in 200..299) throw IllegalStateException("Ошибка доступа (${repoCheck.code}): ${repoCheck.body}")

        onProgress("Проверка ветки main...")
        val refResp = request("https://api.github.com/repos/$owner/$repo/git/ref/heads/main", "GET", token)
        if (refResp.code == 200) return JSONObject(refResp.body).getJSONObject("object").getString("sha")
        if (refResp.code != 404 && refResp.code != 409) throw IllegalStateException("Ошибка ветки main (${refResp.code}): ${refResp.body}")

        onProgress("Инициализация ветки main...")
        val putInit = request("https://api.github.com/repos/$owner/$repo/contents/.gitignore", "PUT", token,
            JSONObject().put("message", "Initialize repository").put("content", Base64.encodeToString(gitignoreBytes, Base64.NO_WRAP)).toString())
        if (putInit.code !in 200..299) throw IllegalStateException("Ошибка инициализации (${putInit.code}): ${putInit.body}")
        val initSha = JSONObject(putInit.body).getJSONObject("commit").getString("sha")
        if (request("https://api.github.com/repos/$owner/$repo/git/ref/heads/main", "GET", token).code != 200) {
            request("https://api.github.com/repos/$owner/$repo/git/refs", "POST", token, JSONObject().put("ref", "refs/heads/main").put("sha", initSha).toString())
        }
        return initSha
    }

    suspend fun pushProject(
        owner: String, repo: String, token: String, createIfMissing: Boolean,
        commitMessage: String, files: Map<String, ByteArray>, onProgress: (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val cleanOwner = owner.trim(); val cleanRepo = repo.trim(); val cleanToken = cleanToken(token)
            if (cleanOwner.isEmpty() || cleanRepo.isEmpty() || cleanToken.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Заполните GitHub User, Repo и Token"))
            }
            val headSha = ensureRepoAndMainHead(cleanOwner, cleanRepo, cleanToken, createIfMissing, files[".gitignore"] ?: ".gradle/\nbuild/\n".toByteArray(), onProgress)
            val treeArray = JSONArray()
            val ksResp = request("https://api.github.com/repos/$cleanOwner/$cleanRepo/contents/app/debug.keystore?ref=main", "GET", cleanToken)
            if (ksResp.code == 200) {
                val ksSha = JSONObject(ksResp.body).optString("sha", "")
                if (ksSha.isNotEmpty()) {
                    onProgress("Сохранение постоянного ключа подписи...")
                    treeArray.put(JSONObject().put("path", "app/debug.keystore").put("mode", "100644").put("type", "blob").put("sha", ksSha))
                }
            }
            var idx = 0
            for ((path, bytes) in files) {
                idx++; onProgress("Загрузка ($idx/${files.size}): $path")
                val blobResp = request("https://api.github.com/repos/$cleanOwner/$cleanRepo/git/blobs", "POST", cleanToken,
                    JSONObject().put("content", Base64.encodeToString(bytes, Base64.NO_WRAP)).put("encoding", "base64").toString())
                if (blobResp.code !in 200..299) return@withContext Result.failure(IllegalStateException("Ошибка $path (${blobResp.code}): ${blobResp.body}"))
                treeArray.put(JSONObject().put("path", path).put("mode", "100644").put("type", "blob").put("sha", JSONObject(blobResp.body).getString("sha")))
            }
            onProgress("Создание коммита...")
            val treeResp = request("https://api.github.com/repos/$cleanOwner/$cleanRepo/git/trees", "POST", cleanToken, JSONObject().put("tree", treeArray).toString())
            if (treeResp.code !in 200..299) return@withContext Result.failure(IllegalStateException("Ошибка tree (${treeResp.code})"))
            val commitResp = request("https://api.github.com/repos/$cleanOwner/$cleanRepo/git/commits", "POST", cleanToken,
                JSONObject().put("message", commitMessage).put("tree", JSONObject(treeResp.body).getString("sha")).put("parents", JSONArray().put(headSha)).toString())
            if (commitResp.code !in 200..299) return@withContext Result.failure(IllegalStateException("Ошибка commit (${commitResp.code})"))
            val patchResp = request("https://api.github.com/repos/$cleanOwner/$cleanRepo/git/refs/heads/main", "PATCH", cleanToken,
                JSONObject().put("sha", JSONObject(commitResp.body).getString("sha")).put("force", true).toString())
            if (patchResp.code !in 200..299) return@withContext Result.failure(IllegalStateException("Ошибка main (${patchResp.code})"))
            onProgress("Готово! Сборка запущена в Actions.")
            Result.success("https://github.com/$cleanOwner/$cleanRepo/actions")
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun fetchWorkflowRuns(owner: String, repo: String, token: String): Result<List<WorkflowRunInfo>> = withContext(Dispatchers.IO) {
        try {
            val resp = request("https://api.github.com/repos/${owner.trim()}/${repo.trim()}/actions/runs?per_page=5", "GET", cleanToken(token))
            if (resp.code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP ${resp.code}: ${resp.body}"))
            val arr = JSONObject(resp.body).optJSONArray("workflow_runs") ?: JSONArray()
            val list = mutableListOf<WorkflowRunInfo>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(WorkflowRunInfo(o.getLong("id"), o.optString("name", "Build APK"), o.optString("status", ""),
                    if (o.isNull("conclusion")) null else o.optString("conclusion"), o.optString("html_url", ""), o.optString("created_at", "")))
            }
            Result.success(list)
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun fetchFailureLogSnippet(owner: String, repo: String, runId: Long, token: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val tok = cleanToken(token)
            val jobsResp = request("https://api.github.com/repos/${owner.trim()}/${repo.trim()}/actions/runs/$runId/jobs", "GET", tok)
            if (jobsResp.code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP ${jobsResp.code}"))
            val jobs = JSONObject(jobsResp.body).optJSONArray("jobs") ?: JSONArray()
            var jobId: Long? = null
            for (i in 0 until jobs.length()) { val j = jobs.getJSONObject(i); if (j.optString("conclusion") == "failure") { jobId = j.getLong("id"); break } }
            if (jobId == null && jobs.length() > 0) jobId = jobs.getJSONObject(0).getLong("id")
            if (jobId == null) return@withContext Result.success("Нет логов.")
            val conn = (URL("https://api.github.com/repos/${owner.trim()}/${repo.trim()}/actions/jobs/$jobId/logs").openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false; setRequestProperty("Authorization", "Bearer $tok"); setRequestProperty("User-Agent", "ApkConstructor-Android")
            }
            val stream = if (conn.responseCode in 300..399) (URL(conn.getHeaderField("Location")).openConnection() as HttpURLConnection).inputStream else conn.inputStream
            val lines = stream.bufferedReader(Charsets.UTF_8).use { it.readLines() }
            val errs = lines.filter { it.contains("e: ") || it.contains("FAILURE:") || it.contains("Exception") || it.contains("error:") }
            Result.success((if (errs.isNotEmpty()) errs.takeLast(18) else lines.takeLast(22)).joinToString("\n"))
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun downloadAndExtractApk(context: Context, owner: String, repo: String, runId: Long, token: String, onProgress: (String) -> Unit): Result<File> = withContext(Dispatchers.IO) {
        try {
            val tok = cleanToken(token)
            onProgress("Поиск APK-артефакта...")
            val artResp = request("https://api.github.com/repos/${owner.trim()}/${repo.trim()}/actions/runs/$runId/artifacts", "GET", tok)
            if (artResp.code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP ${artResp.code}"))
            val arr = JSONObject(artResp.body).optJSONArray("artifacts") ?: JSONArray()
            if (arr.length() == 0) return@withContext Result.failure(IllegalStateException("Артефакты не найдены"))
            val dlUrl = arr.getJSONObject(0).getString("archive_download_url")
            onProgress("Скачивание APK...")
            val conn = (URL(dlUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false; setRequestProperty("Authorization", "Bearer $tok"); setRequestProperty("User-Agent", "ApkConstructor-Android")
            }
            val zipStream = if (conn.responseCode in 300..399) (URL(conn.getHeaderField("Location")).openConnection() as HttpURLConnection).inputStream
            else if (conn.responseCode in 200..299) conn.inputStream else return@withContext Result.failure(IllegalStateException("HTTP ${conn.responseCode}"))
            val outDir = File(context.cacheDir, "apks").apply { mkdirs() }
            var extracted: File? = null
            ZipInputStream(zipStream).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)) {
                        val f = File(outDir, File(entry.name).name)
                        FileOutputStream(f).use { fos -> zis.copyTo(fos) }
                        saveApkToDownloads(context, f.name, f); extracted = f; break
                    }
                    entry = zis.nextEntry
                }
            }
            val res = extracted ?: return@withContext Result.failure(IllegalStateException("APK не найден в архиве"))
            onProgress("Сохранено в Download: ${res.name}")
            Result.success(res)
        } catch (e: Exception) { Result.failure(e) }
    }

    private fun saveApkToDownloads(context: Context, fileName: String, source: File) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val cv = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return
                context.contentResolver.openOutputStream(uri)?.use { out -> source.inputStream().use { it.copyTo(out) } }
            } else {
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!dir.exists()) dir.mkdirs()
                source.copyTo(File(dir, fileName), overwrite = true)
            }
        } catch (_: Exception) {}
    }
}
