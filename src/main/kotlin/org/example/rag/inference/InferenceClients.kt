package org.example.rag.inference

data class ChatCompletion(
    val model: String,
    val content: String,
)

interface EmbeddingClient {
    fun embedAll(inputs: List<String>, batchSize: Int = 16): List<List<Double>>
}

interface ChatClient {
    fun chat(systemPrompt: String? = null, userPrompt: String): ChatCompletion
}
