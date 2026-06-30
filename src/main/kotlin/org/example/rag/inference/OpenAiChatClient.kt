package org.example.rag.inference

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.time.Duration

class OpenAiChatClient(
    private val apiKey: String,
    private val baseUrl: String = "https://api.openai.com/v1",
    private val model: String = "gpt-4o",
) : ChatClient {
    private val httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build()
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    override val supportsToolCalling: Boolean = true

    override fun chat(systemPrompt: String?, userPrompt: String): ChatCompletion {
        val messages = buildList {
            if (!systemPrompt.isNullOrBlank()) {
                add(ChatMessage(role = "system", content = systemPrompt))
            }
            add(ChatMessage(role = "user", content = userPrompt))
        }
        val turn = complete(messages = messages, tools = emptyList(), toolChoice = ChatToolChoice.NONE)
        return ChatCompletion(model = turn.model, content = turn.text)
    }

    override fun complete(
        messages: List<ChatMessage>,
        tools: List<ChatToolDefinition>,
        toolChoice: ChatToolChoice,
    ): ChatTurn {
        val request = HttpRequest.newBuilder()
            .uri(URI.create("${baseUrl.removeSuffix("/")}/chat/completions"))
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .timeout(Duration.ofMinutes(5))
            .POST(HttpRequest.BodyPublishers.ofString(buildRequestPayload(messages, tools, toolChoice).toString()))
            .build()

        val response = httpClient.sendToOpenAi(
            baseUrl = baseUrl,
            request = request,
            operation = "sending chat completion request to model `$model`",
        )
        check(response.statusCode() in 200..299) {
            "OpenAI chat completion failed at ${baseUrl.removeSuffix("/")}/chat/completions for model `$model` " +
                "with ${response.statusCode()}: ${response.body()}"
        }

        val payload = json.parseToJsonElement(response.body()).jsonObject
        val message = payload["choices"]?.jsonArray
            ?.firstOrNull()
            ?.jsonObject
            ?.get("message")
            ?.jsonObject
            ?: error("OpenAI response does not contain choices[0].message: ${response.body()}")
        val responseModel = payload["model"]?.jsonPrimitive?.content ?: model
        val assistantMessage = message.toConversationMessage()
        return ChatTurn(
            model = responseModel,
            assistantMessage = assistantMessage,
            text = message.extractTextContent(),
            toolCalls = assistantMessage.toolCalls,
        )
    }

    private fun buildRequestPayload(
        messages: List<ChatMessage>,
        tools: List<ChatToolDefinition>,
        toolChoice: ChatToolChoice,
    ): JsonObject = buildJsonObject {
        put("model", JsonPrimitive(model))
        put(
            "messages",
            buildJsonArray {
                messages.forEach { add(it.toJson()) }
            },
        )
        if (tools.isNotEmpty()) {
            put("parallel_tool_calls", JsonPrimitive(false))
            put("tool_choice", JsonPrimitive(toolChoice.apiValue))
            put(
                "tools",
                buildJsonArray {
                    tools.forEach { add(it.toJson()) }
                },
            )
        }
    }

    private fun ChatMessage.toJson(): JsonObject = buildJsonObject {
        put("role", JsonPrimitive(role))
        when {
            content == null -> put("content", JsonNull)
            else -> put("content", JsonPrimitive(content))
        }
        toolCallId?.let { put("tool_call_id", JsonPrimitive(it)) }
        if (toolCalls.isNotEmpty()) {
            put(
                "tool_calls",
                buildJsonArray {
                    toolCalls.forEach { add(it.toJson()) }
                },
            )
        }
    }

    private fun ChatToolDefinition.toJson(): JsonObject = buildJsonObject {
        put("type", JsonPrimitive("function"))
        put(
            "function",
            buildJsonObject {
                put("name", JsonPrimitive(name))
                description?.takeIf { it.isNotBlank() }?.let { put("description", JsonPrimitive(it)) }
                put("parameters", parameters)
            },
        )
    }

    private fun ChatToolCall.toJson(): JsonObject = buildJsonObject {
        put("id", JsonPrimitive(id))
        put("type", JsonPrimitive("function"))
        put(
            "function",
            buildJsonObject {
                put("name", JsonPrimitive(name))
                put("arguments", JsonPrimitive(arguments))
            },
        )
    }

    private fun JsonObject.toConversationMessage(): ChatMessage =
        ChatMessage(
            role = "assistant",
            content = this["content"]?.let(::contentToText),
            toolCalls = extractToolCalls(),
        )

    private fun JsonObject.extractToolCalls(): List<ChatToolCall> =
        this["tool_calls"]?.jsonArray
            ?.map { item ->
                val toolCall = item.jsonObject
                val function = toolCall["function"]?.jsonObject
                    ?: error("tool_call.function is missing in OpenAI response")
                ChatToolCall(
                    id = toolCall["id"]?.jsonPrimitive?.content
                        ?: error("tool_call.id is missing in OpenAI response"),
                    name = function["name"]?.jsonPrimitive?.content
                        ?: error("tool_call.function.name is missing in OpenAI response"),
                    arguments = function["arguments"]?.jsonPrimitive?.content.orEmpty(),
                )
            }
            .orEmpty()

    private fun JsonObject.extractTextContent(): String =
        this["content"]?.let(::contentToText).orEmpty()

    private fun contentToText(content: kotlinx.serialization.json.JsonElement): String =
        when (content) {
            JsonNull -> ""
            is JsonPrimitive -> content.content
            is JsonArray -> content.mapNotNull(::extractTextPart).joinToString("\n").trim()
            else -> content.toString()
        }

    private fun extractTextPart(element: kotlinx.serialization.json.JsonElement): String? {
        val jsonObject = element as? JsonObject ?: return null
        val type = jsonObject["type"]?.jsonPrimitive?.contentOrNull
        return when (type) {
            "text" -> jsonObject["text"]?.jsonPrimitive?.contentOrNull
            "output_text" -> jsonObject["text"]?.jsonPrimitive?.contentOrNull
            else -> null
        }
    }

    private val ChatToolChoice.apiValue: String
        get() = when (this) {
            ChatToolChoice.NONE -> "none"
            ChatToolChoice.AUTO -> "auto"
            ChatToolChoice.REQUIRED -> "required"
        }
}
