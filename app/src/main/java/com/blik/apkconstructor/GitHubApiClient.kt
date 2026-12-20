package com.blik.apkconstructor

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object GitHubApiClient {

    private data class HttpResp(val code: Int, val body: String)

    private fun request(url: String, method: String, token: String, jsonBody: String? = null): HttpResp {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20000
            readTimeout = 30000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "ApkConstructor-Android")
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        return HttpResp(code, text)
    }

    private fun ensureRepoAndMainHead(
        owner: String,
        repo: String,
        token: String,
        createIfMissing: Boolean,
        gitignoreBytes: ByteArray,
        onProgress: (String) -> Unit
    ): String {
        onProgress("Проверка репозитория $owner/$repo...")
        val repoCheck = request("https://api.github.com/repos/$owner/$repo", "GET", token)
        if (repoCheck.code == 404) {
            if (!createIfMissing) throw IllegalStateException("Репозиторий $owner/$repo не найден")
            onProgress("Создание репозитория $repo...")
            val body = JSONObject().put("name", repo).put("private", false).put("auto_init", false).toString()
            val created = request("https://api.github.com/user/repos", "POST", token, body)
            if (created.code !in 200..299) {
                throw IllegalStateException("Ошибка создания репо (${created.code}): ${created.body}")
            }
        } else if (repoCheck.code !in 200..299) {
            throw IllegalStateException("Ошибка доступа (${repoCheck.code}): ${repoCheck.body}")
        }

        onProgress("Проверка ветки main...")
        val refResp = request("https://api.github.com/repos/$owner/$repo/git/ref/heads/main", "GET", token)
        if (refResp.code == 200) {
            return JSONObject(refResp.body).getJSONObject("object").getString("sha")
        }
        if (refResp.code != 404 && refResp.code != 409) {
            throw IllegalStateException("Ошибка ветки main (${refResp.code}): ${refResp.body}")
        }

        onProgress("Инициализация пустого репозитория (main)...")
        val initPayload = JSONObject()
            .put("message", "Initialize repository")
            .put("content", Base64.encodeToString(gitignoreBytes, Base64.NO_WRAP))
            .toString()
        val putInit = request("https://api.github.com/repos/$owner/$repo/contents/.gitignore", "PUT", token, initPayload)
        if (putInit.code !in 200..299) {
            throw IllegalStateException("Ошибка инициализации (${putInit.code}): ${putInit.body}")
        }
        val initSha = JSONObject(putInit.body).getJSONObject("commit").getString("sha")
        val checkMain = request("https://api.github.com/repos/$owner/$repo/git/ref/heads/main", "GET", token)
        if (checkMain.code != 200) {
            val refBody = JSONObject().put("ref", "refs/heads/main").put("sha", initSha).toString()
            request("https://api.github.com/repos/$owner/$repo/git/refs", "POST", token, refBody)
        }
        return initSha
    }

    suspend fun pushProject(
        owner: String,
        repo: String,
        token: String,
        createIfMissing: Boolean,
        commitMessage: String,
        files: Map<String, ByteArray>,
        onProgress: (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val cleanOwner = owner.trim()
            val cleanRepo = repo.trim()
            val cleanToken = token.trim()
            if (cleanOwner.isEmpty() || cleanRepo.isEmpty() || cleanToken.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Заполните GitHub User, Repo и Token"))
            }

            val gitignoreBytes = files[".gitignore"] ?: ".gradle/\nbuild/\napp/build/\n".toByteArray()
            val headSha = ensureRepoAndMainHead(cleanOwner, cleanRepo, cleanToken, createIfMissing, gitignoreBytes, onProgress)

            val treeArray = JSONArray()
            val total = files.size
            var idx = 0
            for ((path, bytes) in files) {
                idx++
                onProgress("Загрузка ($idx/$total): $path")
                val blobPayload = JSONObject()
                    .put("content", Base64.encodeToString(bytes, Base64.NO_WRAP))
                    .put("encoding", "base64")
                    .toString()
                val blobResp = request("https://api.github.com/repos/$cleanOwner/$cleanRepo/git/blobs", "POST", cleanToken, blobPayload)
                if (blobResp.code !in 200..299) {
                    return@withContext Result.failure(IllegalStateException("Ошибка blob $path (${blobResp.code}): ${blobResp.body}"))
                }
                val blobSha = JSONObject(blobResp.body).getString("sha")
                treeArray.put(JSONObject().put("path", path).put("mode", "100644").put("type", "blob").put("sha", blobSha))
            }

            onProgress("Создание дерева файлов...")
            val treeResp = request("https://api.github.com/repos/$cleanOwner/$cleanRepo/git/trees", "POST", cleanToken, JSONObject().put("tree", treeArray).toString())
            if (treeResp.code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("Ошибка tree (${treeResp.code}): ${treeResp.body}"))
            }
            val treeSha = JSONObject(treeResp.body).getString("sha")

            onProgress("Создание коммита...")
            val commitPayload = JSONObject()
                .put("message", commitMessage)
                .put("tree", treeSha)
                .put("parents", JSONArray().put(headSha))
                .toString()
            val commitResp = request("https://api.github.com/repos/$cleanOwner/$cleanRepo/git/commits", "POST", cleanToken, commitPayload)
            if (commitResp.code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("Ошибка commit (${commitResp.code}): ${commitResp.body}"))
            }
            val newCommitSha = JSONObject(commitResp.body).getString("sha")

            onProgress("Обновление ветки main...")
            val patchBody = JSONObject().put("sha", newCommitSha).put("force", true).toString()
            val patchResp = request("https://api.github.com/repos/$cleanOwner/$cleanRepo/git/refs/heads/main", "PATCH", cleanToken, patchBody)
            if (patchResp.code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("Ошибка обновления main (${patchResp.code}): ${patchResp.body}"))
            }

            onProgress("Готово! Запущена сборка в GitHub Actions.")
            Result.success("https://github.com/$cleanOwner/$cleanRepo/actions")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchWorkflowRuns(owner: String, repo: String, token: String): Result<List<WorkflowRunInfo>> = withContext(Dispatchers.IO) {
        try {
            val resp = request("https://api.github.com/repos/${owner.trim()}/${repo.trim()}/actions/runs?per_page=5", "GET", token.trim())
            if (resp.code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("Ошибка Actions (${resp.code}): ${resp.body}"))
            }
            val arr = JSONObject(resp.body).optJSONArray("workflow_runs") ?: JSONArray()
            val list = mutableListOf<WorkflowRunInfo>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(WorkflowRunInfo(
                    id = o.getLong("id"),
                    name = o.optString("name", "Build APK"),
                    status = o.optString("status", ""),
                    conclusion = if (o.isNull("conclusion")) null else o.optString("conclusion"),
                    htmlUrl = o.optString("html_url", ""),
                    createdAt = o.optString("created_at", "")
                ))
            }
            Result.success(list)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
