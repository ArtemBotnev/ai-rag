package org.example.rag.inference

import kotlinx.serialization.json.JsonObject

data class ChatCompletion(
    val model: String,
    val content: String,
)

data class ChatToolDefinition(
    val name: String,
    val description: String? = null,
    val parameters: JsonObject,
)

data class ChatToolCall(
    val id: String,
    val name: String,
    val arguments: String,
)

data class ChatMessage(
    val role: String,
    val content: String? = null,
    val toolCallId: String? = null,
    val toolCalls: List<ChatToolCall> = emptyList(),
)

data class ChatTurn(
    val model: String,
    val assistantMessage: ChatMessage,
    val text: String,
    val toolCalls: List<ChatToolCall>,
)

enum class ChatToolChoice {
    NONE,
    AUTO,
    REQUIRED,
}

interface EmbeddingClient {
    fun embedAll(inputs: List<String>, batchSize: Int = 16): List<List<Double>>
}

interface ChatClient {
    val supportsToolCalling: Boolean
        get() = false

    fun chat(systemPrompt: String? = null, userPrompt: String): ChatCompletion

    fun complete(
        messages: List<ChatMessage>,
        tools: List<ChatToolDefinition> = emptyList(),
        toolChoice: ChatToolChoice = ChatToolChoice.AUTO,
    ): ChatTurn = error("${this::class.simpleName} does not support tool calling")
}
