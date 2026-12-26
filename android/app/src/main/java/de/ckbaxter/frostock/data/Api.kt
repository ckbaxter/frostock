package de.ckbaxter.frostock.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Fehler aus der API. [code] ist der Fehlercode des Servers, z. B. version_conflict. */
class ApiException(
    val status: Int,
    val code: String,
    message: String,
    val currentJson: String? = null,
) : Exception(message)

/**
 * Die Schnittstelle aus docs/api.md. In der Server-App spricht dahinter der Server ([ServerApi]), in „Frostock Solo“
 * das Handy selbst (LocalApi). Fehler kommen als [ApiException], damit die Oberfläche den Code auswerten kann
 * (z. B. version_conflict).
 */
interface Api {
    val json: Json

    /** Basis-URL inkl. /api/v1, z. B. https://frostock.example.de/api/v1 – oder null, wenn nicht eingerichtet. */
    fun baseUrl(): String?

    suspend fun get(path: String, query: List<Pair<String, String>> = emptyList()): String
    suspend fun post(path: String, body: JsonElement? = null, authorized: Boolean = true): String
    suspend fun patch(path: String, body: JsonElement): String
    suspend fun delete(path: String, query: List<Pair<String, String>> = emptyList()): String

    /**
     * Meldet das Gerät mit [token] am Server ab. Adresse und Token kommen vom Aufrufer, weil sie lokal dann schon
     * gelöscht sein können. True, wenn der Token danach sicher ungültig ist.
     */
    suspend fun revoke(base: String, token: String): Boolean

    /** Liest den Ereignisstrom, bis die Verbindung endet, und ruft bei jeder gemeldeten Änderung [onChanged] auf. */
    suspend fun listen(onChanged: suspend () -> Unit)
}

/** Dünner HTTP-Client um die Frostock-API. */
class ServerApi(
    private val prefs: Prefs,
    private val client: OkHttpClient,
    private val streamClient: OkHttpClient,
) : Api {
    override val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = false
    }

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    override fun baseUrl(): String? = prefs.serverUrl?.trimEnd('/')?.let { "$it/api/v1" }

    override suspend fun get(path: String, query: List<Pair<String, String>>): String =
        send("GET", path, query, null, authorized = true)

    override suspend fun post(path: String, body: JsonElement?, authorized: Boolean): String =
        send("POST", path, emptyList(), body, authorized)

    override suspend fun patch(path: String, body: JsonElement): String =
        send("PATCH", path, emptyList(), body, authorized = true)

    override suspend fun delete(path: String, query: List<Pair<String, String>>): String =
        send("DELETE", path, query, null, authorized = true)

    override suspend fun revoke(base: String, token: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url("$base/devices/me")
                .header("Authorization", "Bearer $token")
                .delete()
                .build()
            client.newCall(request).execute().use { it.isSuccessful || it.code == 401 }
        }.getOrDefault(false)
    }

    override suspend fun listen(onChanged: suspend () -> Unit) {
        val base = baseUrl() ?: return
        val token = prefs.token ?: return
        val request = Request.Builder()
            .url("$base/events")
            .header("Authorization", "Bearer $token")
            .header("Accept", "text/event-stream")
            .build()
        val call = streamClient.newCall(request)
        currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }

        call.execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("events ${response.code}")
            val source = response.body?.source() ?: throw IllegalStateException("kein Ereignisstrom")
            var event: String? = null
            while (currentCoroutineContext().isActive) {
                val line = source.readUtf8Line() ?: break
                when {
                    line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                    line.isEmpty() -> {
                        if (event == "changed") onChanged()
                        event = null
                    }
                    // Zeilen mit ":" sind Keepalive-Pings und werden ignoriert.
                }
            }
        }
    }

    private suspend fun send(
        method: String,
        path: String,
        query: List<Pair<String, String>>,
        body: JsonElement?,
        authorized: Boolean,
    ): String = withContext(Dispatchers.IO) {
        val base = baseUrl() ?: throw ApiException(0, "not_configured", "Server ist nicht eingerichtet.")
        val urlBuilder = (base + path).toHttpUrlOrNull()
            ?: throw ApiException(0, "bad_url", "Die Server-Adresse ist ungültig.")
        val url = urlBuilder.newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()

        val requestBody = body?.let { json.encodeToString(JsonElement.serializer(), it).toRequestBody(jsonType) }
            ?: if (method == "POST" || method == "PATCH") "{}".toRequestBody(jsonType) else null
        val builder = Request.Builder().url(url).method(method, requestBody)
        if (authorized) prefs.token?.let { builder.header("Authorization", "Bearer $it") }

        client.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val err = runCatching { json.decodeFromString(ErrorBody.serializer(), text) }.getOrNull()
                throw ApiException(
                    status = response.code,
                    code = err?.error?.ifBlank { null } ?: "http_${response.code}",
                    message = err?.message?.ifBlank { null } ?: "Fehler ${response.code} vom Server.",
                    currentJson = if (text.contains("\"current\"")) text else null,
                )
            }
            text
        }
    }
}
