package com.opencapture.openinstacine.monitor.drive

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject

class GoogleDriveException(message: String) : IOException(message)

data class GoogleDriveFolder(val id: String, val name: String)

data class GoogleDriveTokenResponse(
    val accessToken: String,
    val refreshToken: String?,
    val expiresInSeconds: Long,
)

/** Drive v3 and Google token calls. Response bodies never enter operator messages. */
class GoogleDriveHttp(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES)
        .writeTimeout(5, TimeUnit.MINUTES)
        .build(),
    private val filesUrl: String = GoogleDriveConfig.FILES_URL,
    private val uploadUrl: String = GoogleDriveConfig.UPLOAD_URL,
    private val tokenUrl: String = GoogleDriveConfig.TOKEN_URL,
) {
    fun exchangeCode(clientId: String, code: String, verifier: String, redirectUri: String): GoogleDriveTokenResponse =
        token(
            mapOf(
                "client_id" to clientId,
                "code" to code,
                "code_verifier" to verifier,
                "redirect_uri" to redirectUri,
                "grant_type" to "authorization_code",
            ),
        )

    fun refresh(clientId: String, refreshToken: String): GoogleDriveTokenResponse =
        token(
            mapOf(
                "client_id" to clientId,
                "refresh_token" to refreshToken,
                "grant_type" to "refresh_token",
            ),
        )

    fun accountEmail(accessToken: String): String? {
        val body = get("https://www.googleapis.com/oauth2/v2/userinfo", accessToken) ?: return null
        return JSONObject(body).optString("email").takeIf { it.isNotBlank() }
    }

    fun listFolders(accessToken: String): List<GoogleDriveFolder> {
        val query = "mimeType='${GoogleDriveConfig.FOLDER_MIME}' and trashed=false"
        val url = "$filesUrl?q=${java.net.URLEncoder.encode(query, "UTF-8")}" +
            "&fields=files(id,name)&pageSize=100&spaces=drive"
        val body = get(url, accessToken) ?: throw GoogleDriveException("Couldn't list Google Drive folders.")
        val files = JSONObject(body).optJSONArray("files") ?: JSONArray()
        return buildList {
            for (i in 0 until files.length()) {
                val item = files.getJSONObject(i)
                val id = item.optString("id")
                val name = item.optString("name")
                if (id.isNotBlank() && name.isNotBlank()) add(GoogleDriveFolder(id, name))
            }
        }
    }

    fun createFolder(accessToken: String, name: String, parentId: String? = null): GoogleDriveFolder {
        val payload = JSONObject().put("name", name).put("mimeType", GoogleDriveConfig.FOLDER_MIME)
        if (!parentId.isNullOrBlank()) payload.put("parents", JSONArray().put(parentId))
        val body = postJson("$filesUrl?fields=id,name", accessToken, payload.toString())
            ?: throw GoogleDriveException("Couldn't create the Google Drive folder.")
        val json = JSONObject(body)
        val id = json.optString("id")
        val created = json.optString("name").ifBlank { name }
        if (id.isBlank()) throw GoogleDriveException("Google Drive created a folder without an id.")
        return GoogleDriveFolder(id, created)
    }

    fun ensureDefaultFolder(accessToken: String): GoogleDriveFolder {
        listFolders(accessToken).firstOrNull { it.name == GoogleDriveConfig.DEFAULT_FOLDER }?.let { return it }
        return createFolder(accessToken, GoogleDriveConfig.DEFAULT_FOLDER)
    }

    fun upload(
        accessToken: String,
        folderId: String,
        file: File,
        displayName: String,
        mimeType: String,
        progress: (Double) -> Unit,
    ) {
        if (file.length() <= 0L) throw GoogleDriveException("The clip is empty.")
        val metadata = JSONObject().put("name", displayName).put("parents", JSONArray().put(folderId)).toString()
        val start = Request.Builder()
            .url("$uploadUrl?uploadType=resumable")
            .header("Authorization", "Bearer $accessToken")
            .header("X-Upload-Content-Type", mimeType)
            .header("X-Upload-Content-Length", file.length().toString())
            .post(metadata.toRequestBody(JSON))
            .build()
        val session = client.newCall(start).execute()
        val location = session.use {
            if (!it.isSuccessful) throw GoogleDriveException("Google Drive refused the upload.")
            it.header("Location")
        } ?: throw GoogleDriveException("Google Drive did not start the upload.")
        putFile(location, accessToken, file, mimeType, progress)
    }

    private fun putFile(
        location: String,
        accessToken: String,
        file: File,
        mimeType: String,
        progress: (Double) -> Unit,
    ) {
        val total = file.length()
        if (total <= 0L) throw GoogleDriveException("The clip is empty.")
        file.inputStream().use { input ->
            var sent = 0L
            val buffer = ByteArray(GoogleDriveConfig.CHUNK_BYTES)
            while (sent < total) {
                val read = input.read(buffer)
                if (read <= 0) break
                val start = sent
                val end = sent + read - 1
                val chunk = buffer.copyOf(read)
                val request = Request.Builder()
                    .url(location)
                    .header("Authorization", "Bearer $accessToken")
                    .header("Content-Range", "bytes $start-$end/$total")
                    .put(chunk.toRequestBody(mimeType.toMediaType()))
                    .build()
                client.newCall(request).execute().use { response ->
                    val finished = end + 1 >= total
                    if (finished) {
                        if (!response.isSuccessful) throw GoogleDriveException("Google Drive did not confirm the upload.")
                    } else if (response.code != 308 && !response.isSuccessful) {
                        throw GoogleDriveException("Google Drive interrupted the upload.")
                    }
                }
                sent += read
                progress((sent.toDouble() / total.toDouble()).coerceIn(0.0, 1.0))
            }
        }
        progress(1.0)
    }

    private fun token(fields: Map<String, String>): GoogleDriveTokenResponse {
        val form = fields.entries.joinToString("&") { (key, value) ->
            "${java.net.URLEncoder.encode(key, "UTF-8")}=${java.net.URLEncoder.encode(value, "UTF-8")}"
        }
        val request = Request.Builder()
            .url(tokenUrl)
            .post(form.toRequestBody(FORM))
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw GoogleDriveException("Google sign-in could not finish.")
            val json = JSONObject(body)
            val access = json.optString("access_token")
            if (access.isBlank()) throw GoogleDriveException("Google returned an invalid token response.")
            return GoogleDriveTokenResponse(
                accessToken = access,
                refreshToken = json.optString("refresh_token").takeIf { it.isNotBlank() },
                expiresInSeconds = json.optLong("expires_in", 3600L),
            )
        }
    }

    private fun get(url: String, accessToken: String): String? {
        val request = Request.Builder().url(url).header("Authorization", "Bearer $accessToken").get().build()
        client.newCall(request).execute().use { response ->
            if (response.code == 401) throw GoogleDriveException("Your Google Drive session expired. Sign in again.")
            if (!response.isSuccessful) return null
            return response.body?.string()
        }
    }

    private fun postJson(url: String, accessToken: String, json: String): String? {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .post(json.toRequestBody(JSON))
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code == 401) throw GoogleDriveException("Your Google Drive session expired. Sign in again.")
            if (!response.isSuccessful) return null
            return response.body?.string()
        }
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
        val FORM = "application/x-www-form-urlencoded".toMediaType()
    }
}

/** Progress-reporting body kept for tests that inspect chunking without a live Drive. */
internal class FileSliceBody(private val bytes: ByteArray, private val mime: String) : RequestBody() {
    override fun contentType() = mime.toMediaType()
    override fun contentLength() = bytes.size.toLong()
    override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
}
