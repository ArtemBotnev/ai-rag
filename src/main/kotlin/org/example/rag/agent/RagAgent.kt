package org.example.rag.agent

import org.example.rag.inference.ChatClient
import org.example.rag.retrieval.RagRetriever
import org.example.rag.retrieval.RetrievedChunk

enum class AnswerMode {
    WITH_RAG,
    WITHOUT_RAG,
}

data class AgentAnswer(
    val mode: AnswerMode,
    val question: String,
    val answer: String,
    val model: String,
    val retrievedChunks: List<RetrievedChunk> = emptyList(),
)

class RagAgent(
    private val chatClient: ChatClient,
    private val retriever: RagRetriever? = null,
) {
    fun answerWithoutRag(question: String): AgentAnswer {
        val completion = chatClient.chat(
            systemPrompt = NO_RAG_SYSTEM_PROMPT,
            userPrompt = question.trim(),
        )
        return AgentAnswer(
            mode = AnswerMode.WITHOUT_RAG,
            question = question,
            answer = completion.content,
            model = completion.model,
        )
    }

    fun answerWithRag(question: String, topK: Int = 4): AgentAnswer {
        val activeRetriever = requireNotNull(retriever) {
            "RAG mode requires a retriever"
        }
        val retrievedChunks = activeRetriever.search(question, limit = topK)
        val completion = chatClient.chat(
            systemPrompt = WITH_RAG_SYSTEM_PROMPT,
            userPrompt = buildRagPrompt(question, retrievedChunks),
        )
        return AgentAnswer(
            mode = AnswerMode.WITH_RAG,
            question = question,
            answer = completion.content,
            model = completion.model,
            retrievedChunks = retrievedChunks,
        )
    }

    internal fun buildRagPrompt(question: String, retrievedChunks: List<RetrievedChunk>): String = buildString {
        appendLine("Question:")
        appendLine(question.trim())
        appendLine()
        appendLine("Retrieved context:")
        appendLine()
        if (retrievedChunks.isEmpty()) {
            appendLine("No context was retrieved.")
        } else {
            retrievedChunks.forEachIndexed { index, chunk ->
                appendLine("[${index + 1}] file=${chunk.filePath}")
                appendLine("section=${chunk.section}")
                appendLine("score=${"%.4f".format(chunk.score)}")
                appendLine("content:")
                appendLine(chunk.text.trim())
                appendLine()
            }
        }
        appendLine("Answer:")
        appendLine("Use the retrieved context for repository-specific facts. If the context is insufficient, say so.")
    }

    private companion object {
        val NO_RAG_SYSTEM_PROMPT = """
            You answer questions clearly and concisely.
            If you are unsure, say what is uncertain instead of inventing details.
        """.trimIndent()

        val WITH_RAG_SYSTEM_PROMPT = """
            You answer questions about the indexed repository.
            Use only the retrieved context for repository-specific claims.
            If the context does not support part of the answer, state that directly.
            Mention the source file paths you relied on in the answer when helpful.
        """.trimIndent()
    }
}
