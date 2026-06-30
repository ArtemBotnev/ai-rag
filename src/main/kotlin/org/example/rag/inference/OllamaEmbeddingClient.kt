package org.example.rag.inference

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.time.Duration

class OllamaEmbeddingClient(
    private val baseUrl: String = "http://127.0.0.1:11434",
    private val model: String = "nomic-embed-text:latest",
) : EmbeddingClient {
    private val httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    override fun embedAll(inputs: List<String>, batchSize: Int): List<List<Double>> {
        if (inputs.isEmpty()) return emptyList()
        return inputs.chunked(batchSize).flatMap { batch -> embedBatch(batch) }
    }

    private fun embedBatch(inputs: List<String>): List<List<Double>> {
        val body = json.encodeToString(
            EmbedRequest(
                model = model,
                input = inputs,
                truncate = true,
            )
        )
        val request = HttpRequest.newBuilder()
            .uri(URI.create("$baseUrl/api/embed"))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofMinutes(2))
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val response = httpClient.sendToOllama(
            baseUrl = baseUrl,
            request = request,
            operation = "requesting embeddings from model `$model`",
        )
        check(response.statusCode() in 200..299) {
            "Ollama embed failed at $baseUrl/api/embed for model `$model` " +
                "with ${response.statusCode()}: ${response.body()}"
        }
        val payload = json.parseToJsonElement(response.body()).jsonObject
        val embeddings = payload["embeddings"]?.jsonArray
            ?: payload["embedding"]?.let { JsonArray(listOf(it)) }
            ?: error("Ollama response does not contain embeddings: ${response.body()}")
        return embeddings.map { embedding ->
            embedding.jsonArray.map { (it as JsonPrimitive).double }
        }
    }

    @Serializable
    private data class EmbedRequest(
        val model: String,
        val input: List<String>,
        val truncate: Boolean,
    )
}
