package org.example.rag.inference

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.time.Duration

class OllamaChatClient(
    private val baseUrl: String = "http://127.0.0.1:11434",
    private val configuredModel: String? = System.getenv("OLLAMA_LLM_MODEL"),
    private val requestTimeoutMinutes: Long = 15,
) : ChatClient {
    private val httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    val model: String by lazy {
        configuredModel?.takeIf { it.isNotBlank() } ?: discoverModel()
    }

    override fun chat(systemPrompt: String?, userPrompt: String): ChatCompletion {
        val messages = buildList {
            if (!systemPrompt.isNullOrBlank()) {
                add(ChatMessage(role = "system", content = systemPrompt))
            }
            add(ChatMessage(role = "user", content = userPrompt))
        }
        val body = json.encodeToString(
            ChatRequest(
                model = model,
                messages = messages,
                stream = false,
            )
        )
        val request = HttpRequest.newBuilder()
            .uri(URI.create("$baseUrl/api/chat"))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofMinutes(requestTimeoutMinutes.coerceAtLeast(1)))
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val response = httpClient.sendToOllama(
            baseUrl = baseUrl,
            request = request,
            operation = "sending chat completion request to model `$model`",
        )
        check(response.statusCode() in 200..299) {
            "Ollama chat failed at $baseUrl/api/chat for model `$model` " +
                "with ${response.statusCode()}: ${response.body()}"
        }

        val payload = json.parseToJsonElement(response.body()).jsonObject
        val responseModel = payload["model"]?.jsonPrimitive?.content ?: model
        val content = payload["message"]?.jsonObject?.get("content")?.jsonPrimitive?.content
            ?: error("Ollama response does not contain message content: ${response.body()}")
        return ChatCompletion(
            model = responseModel,
            content = content.trim(),
        )
    }

    private fun discoverModel(): String {
        val request = HttpRequest.newBuilder()
            .uri(URI.create("$baseUrl/api/tags"))
            .timeout(Duration.ofSeconds(30))
            .GET()
            .build()
        val response = httpClient.sendToOllama(
            baseUrl = baseUrl,
            request = request,
            operation = "discovering available Ollama models",
        )
        check(response.statusCode() in 200..299) {
            "Ollama model discovery failed at $baseUrl/api/tags " +
                "with ${response.statusCode()}: ${response.body()}"
        }
        val payload = json.parseToJsonElement(response.body()).jsonObject
        val models = payload["models"]?.jsonArray.orEmpty()
        return models
            .mapNotNull { model ->
                model.jsonObject["name"]?.jsonPrimitive?.content
            }
            .firstOrNull { name -> !name.contains("embed", ignoreCase = true) }
            ?: error(
                "No chat-capable Ollama model found. Pull a text model or set OLLAMA_LLM_MODEL."
            )
    }

    @Serializable
    private data class ChatRequest(
        val model: String,
        val messages: List<ChatMessage>,
        val stream: Boolean,
    )

    @Serializable
    private data class ChatMessage(
        val role: String,
        val content: String,
    )
}
