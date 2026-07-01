package org.example.rag.agent

import org.example.rag.inference.ChatClient
import org.example.rag.retrieval.RetrievalConfig
import org.example.rag.retrieval.RetrievalMode
import org.example.rag.retrieval.RetrievalResult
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
    val retrieval: RetrievalResult? = null,
)

class RagAgent(
    private val chatClient: ChatClient,
    private val retriever: RagRetriever? = null,
) {
    private val queryRewriter = QueryRewriter(chatClient)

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
        return answerWithRag(
            question = question,
            retrievalConfig = RetrievalConfig(
                mode = RetrievalMode.BASELINE,
                topKBefore = topK,
                topKAfter = topK,
                enableQueryRewrite = false,
            ),
        )
    }

    fun answerWithRag(question: String, retrievalConfig: RetrievalConfig): AgentAnswer {
        val activeRetriever = requireNotNull(retriever) {
            "RAG mode requires a retriever"
        }
        val rewrittenQuery = if (retrievalConfig.mode == RetrievalMode.IMPROVED && retrievalConfig.enableQueryRewrite) {
            queryRewriter.rewrite(question)
        } else {
            null
        }
        val retrieval = activeRetriever.search(
            question = question,
            config = retrievalConfig,
            rewrittenQuery = rewrittenQuery,
        )
        val completion = chatClient.chat(
            systemPrompt = WITH_RAG_SYSTEM_PROMPT,
            userPrompt = buildRagPrompt(
                question = question,
                retrievedChunks = retrieval.retrievedChunks,
                rewrittenQuery = retrieval.rewrittenQuery,
            ),
        )
        return AgentAnswer(
            mode = AnswerMode.WITH_RAG,
            question = question,
            answer = completion.content,
            model = completion.model,
            retrievedChunks = retrieval.retrievedChunks,
            retrieval = retrieval,
        )
    }

    internal fun buildRagPrompt(
        question: String,
        retrievedChunks: List<RetrievedChunk>,
        rewrittenQuery: String? = null,
    ): String = buildString {
        appendLine("Question:")
        appendLine(question.trim())
        if (!rewrittenQuery.isNullOrBlank()) {
            appendLine()
            appendLine("Retrieval rewrite:")
            appendLine(rewrittenQuery)
        }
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
                appendLine("similarity=${"%.4f".format(chunk.similarityScore)}")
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
