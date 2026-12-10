package com.rohitvarma.ringwise.mobile.tasks

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class GoogleTasksRestGateway : GoogleTasksGateway {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun findManagedTasks(
        accessToken: String,
        taskListId: String,
        alarmId: String,
    ): List<GoogleTaskRemote> = withContext(Dispatchers.IO) {
        val marker = GoogleTasksTaskFormatter.marker(alarmId)
        val matches = mutableListOf<GoogleTaskRemote>()
        var pageToken: String? = null
        do {
            val query = buildString {
                append("?showCompleted=true&showDeleted=false&showHidden=true&maxResults=100")
                if (pageToken != null) append("&pageToken=${encode(pageToken)}")
            }
            val result = request(
                method = "GET",
                path = "/lists/${encode(taskListId)}/tasks$query",
                accessToken = accessToken,
            ).body
            val root = json.parseToJsonElement(result).jsonObject
            val tasks = (root["items"] as? JsonArray).orEmpty()
            tasks.forEach { element ->
                val task = element.jsonObject
                val notes = task.stringOrNull("notes")
                if (notes?.contains(marker) == true) {
                    matches += GoogleTaskRemote(
                        id = task.requiredString("id"),
                        notes = notes,
                    )
                }
            }
            pageToken = root.stringOrNull("nextPageToken")
        } while (pageToken != null)
        matches
    }

    override suspend fun insert(
        accessToken: String,
        taskListId: String,
        draft: GoogleTaskDraft,
    ): GoogleTaskRemote = withContext(Dispatchers.IO) {
        request(
            method = "POST",
            path = "/lists/${encode(taskListId)}/tasks",
            accessToken = accessToken,
            body = draft.toJson(),
        ).toRemote()
    }

    override suspend fun update(
        accessToken: String,
        taskListId: String,
        taskId: String,
        draft: GoogleTaskDraft,
    ): GoogleTaskRemote = withContext(Dispatchers.IO) {
        request(
            method = "PUT",
            path = "/lists/${encode(taskListId)}/tasks/${encode(taskId)}",
            accessToken = accessToken,
            body = draft.toJson(),
        ).toRemote()
    }

    override suspend fun delete(
        accessToken: String,
        taskListId: String,
        taskId: String,
    ) = withContext(Dispatchers.IO) {
        try {
            request(
                method = "DELETE",
                path = "/lists/${encode(taskListId)}/tasks/${encode(taskId)}",
                accessToken = accessToken,
            )
        } catch (error: GoogleTasksApiException) {
            if (error.statusCode != HttpURLConnection.HTTP_NOT_FOUND) throw error
        }
        Unit
    }

    private fun request(
        method: String,
        path: String,
        accessToken: String,
        body: JsonObject? = null,
    ): HttpResult {
        require(accessToken.isNotBlank())
        val connection = (URL(BASE_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MILLIS
            readTimeout = READ_TIMEOUT_MILLIS
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) {
                connection.outputStream.bufferedWriter(StandardCharsets.UTF_8).use { writer ->
                    writer.write(json.encodeToString(JsonObject.serializer(), body))
                }
            }
            val status = connection.responseCode
            val responseBody = (if (status in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            })?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                throw GoogleTasksApiException(
                    statusCode = status,
                    message = "Google Tasks request failed ($status): ${responseBody.apiErrorMessage()}",
                )
            }
            return HttpResult(status, responseBody)
        } catch (error: GoogleTasksApiException) {
            throw error
        } catch (error: IOException) {
            throw IOException("Could not reach Google Tasks", error)
        } finally {
            connection.disconnect()
        }
    }

    private fun HttpResult.toRemote(): GoogleTaskRemote {
        val task = json.parseToJsonElement(body).jsonObject
        return GoogleTaskRemote(
            id = task.requiredString("id"),
            notes = task.stringOrNull("notes"),
        )
    }

    private fun GoogleTaskDraft.toJson(): JsonObject = buildJsonObject {
        put("title", title)
        put("notes", notes)
        put("due", dueDate.toRfc3339AllDay())
        put("status", "needsAction")
    }

    private fun LocalDate.toRfc3339AllDay(): String = "$this" + "T00:00:00.000Z"

    private fun String.apiErrorMessage(): String {
        if (isBlank()) return "No error details"
        return runCatching {
            val root = json.parseToJsonElement(this).jsonObject
            root["error"]?.jsonObject?.stringOrNull("message")
        }.getOrNull()?.take(300) ?: take(300)
    }

    private fun JsonObject.requiredString(name: String): String =
        requireNotNull(stringOrNull(name)) { "Google Tasks response is missing $name" }

    private fun JsonObject.stringOrNull(name: String): String? =
        this[name]
            ?.takeUnless { it is JsonNull }
            ?.jsonPrimitive
            ?.content
            ?.takeIf(String::isNotBlank)

    private data class HttpResult(val status: Int, val body: String)

    companion object {
        private const val BASE_URL = "https://tasks.googleapis.com/tasks/v1"
        private const val CONNECT_TIMEOUT_MILLIS = 15_000
        private const val READ_TIMEOUT_MILLIS = 20_000

        private fun encode(value: String): String = URLEncoder.encode(
            value,
            StandardCharsets.UTF_8.name(),
        ).replace("+", "%20")
    }
}
