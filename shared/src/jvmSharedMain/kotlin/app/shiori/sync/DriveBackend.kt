package app.shiori.sync

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Googleドライブの、Shioriだけが読み書きできる隠れた場所（appDataFolder）を使う */
class DriveBackend(private val tokens: AccessTokens, client: OkHttpClient = OkHttpClient()) : SyncBackend {
    private val client = client.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    override fun files(account: String): RemoteFiles = DriveFiles(account)

    override suspend fun accountOf(token: String): String = withContext(Dispatchers.IO) {
        val url = API.toHttpUrl().newBuilder().addPathSegment("about").addQueryParameter("fields", "user(emailAddress)").build()
        val body = try {
            execute(Request.Builder().url(url).header("Authorization", "Bearer $token").build())
        } catch (_: Unauthorized) {
            throw SyncException(SyncProblem.SignInExpired)
        }
        Json.parseToJsonElement(body.decodeToString()).jsonObject["user"]!!.jsonObject["emailAddress"]!!.jsonPrimitive.content
    }

    /** @throws SyncException 失敗したとき。401は呼んだ側で鍵を取り直す */
    private fun execute(request: Request): ByteArray = try {
        client.newCall(request).execute().use { response ->
            when {
                response.isSuccessful -> response.body.bytes()
                response.code == 401 -> throw Unauthorized()
                // 消そうとしたファイルが、ほかの端末ですでに消えていた
                response.code == 404 && request.method == "DELETE" -> ByteArray(0)
                response.code == 403 && "insufficient" in response.peekBody(2048).string().lowercase() ->
                    throw SyncException(SyncProblem.SignInExpired, "ドライブを使う許可がありません")
                else -> throw SyncException(SyncProblem.Other, "Googleドライブ: ${response.code} ${response.peekBody(400).string()}")
            }
        }
    } catch (e: IOException) {
        throw SyncException(SyncProblem.Offline, cause = e)
    }

    private class Unauthorized : Exception()

    private inner class DriveFiles(private val account: String) : RemoteFiles {
        /** 鍵の期限が切れていたら、1度だけ新しい鍵で試し直す */
        private suspend fun call(build: Request.Builder.() -> Unit): ByteArray = withContext(Dispatchers.IO) {
            repeat(2) { attempt ->
                val token = tokens.token(account)
                try {
                    return@withContext execute(Request.Builder().header("Authorization", "Bearer $token").apply(build).build())
                } catch (_: Unauthorized) {
                    tokens.forget(token)
                    if (attempt == 1) throw SyncException(SyncProblem.SignInExpired)
                }
            }
            error("ここには来ない")
        }

        override suspend fun list(): List<RemoteFile> {
            val files = mutableListOf<RemoteFile>()
            var page: String? = null
            do {
                val url = files().addQueryParameter("spaces", "appDataFolder")
                    .addQueryParameter("fields", "nextPageToken,files($FIELDS)")
                    .addQueryParameter("pageSize", "1000")
                    .apply { page?.let { addQueryParameter("pageToken", it) } }
                    .build()
                val json = Json.parseToJsonElement(call { url(url) }.decodeToString()).jsonObject
                json["files"]?.jsonArray?.mapTo(files) { it.jsonObject.toRemoteFile() }
                page = json["nextPageToken"]?.jsonPrimitive?.content
            } while (page != null)
            return files
        }

        override suspend fun read(id: String): ByteArray =
            call { url(files().addPathSegment(id).addQueryParameter("alt", "media").build()) }

        override suspend fun create(name: String, data: ByteArray, properties: Map<String, String>): RemoteFile {
            val meta = buildJsonObject {
                put("name", name)
                putJsonArray("parents") { add(kotlinx.serialization.json.JsonPrimitive("appDataFolder")) }
                putProperties(properties)
            }
            return upload("POST", uploads(), meta, data)
        }

        override suspend fun update(id: String, data: ByteArray, properties: Map<String, String>): RemoteFile =
            upload("PATCH", uploads().addPathSegment(id), buildJsonObject { putProperties(properties) }, data)

        override suspend fun delete(id: String) {
            call { url(files().addPathSegment(id).build()).delete() }
        }

        private suspend fun upload(method: String, url: HttpUrl.Builder, meta: JsonObject, data: ByteArray): RemoteFile {
            val body = MultipartBody.Builder().setType("multipart/related".toMediaType())
                .addPart(meta.toString().toRequestBody("application/json; charset=UTF-8".toMediaType()))
                .addPart(data.toRequestBody("application/octet-stream".toMediaType()))
                .build()
            val target = url.addQueryParameter("uploadType", "multipart").addQueryParameter("fields", FIELDS).build()
            return Json.parseToJsonElement(call { url(target).method(method, body) }.decodeToString()).jsonObject.toRemoteFile()
        }
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putProperties(properties: Map<String, String>) {
        if (properties.isNotEmpty()) putJsonObject("appProperties") { properties.forEach { (k, v) -> put(k, v) } }
    }

    private fun JsonObject.toRemoteFile() = RemoteFile(
        id = getValue("id").jsonPrimitive.content,
        name = getValue("name").jsonPrimitive.content,
        version = getValue("version").jsonPrimitive.content,
        properties = this["appProperties"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content }.orEmpty(),
    )

    private fun files() = API.toHttpUrl().newBuilder().addPathSegment("files")
    private fun uploads() = "https://www.googleapis.com/upload/drive/v3/files".toHttpUrl().newBuilder()

    private companion object {
        const val API = "https://www.googleapis.com/drive/v3"
        const val FIELDS = "id,name,version,appProperties"
    }
}
