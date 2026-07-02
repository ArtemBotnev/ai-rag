package org.example.rag.agent

import org.example.rag.inference.ChatClient
import org.example.rag.retrieval.RetrievalConfig
import org.example.rag.retrieval.RetrievalMode
import org.example.rag.retrieval.RetrievalResult
import org.example.rag.retrieval.RagRetriever
import org.example.rag.retrieval.RetrievedChunk
import java.util.Locale

enum class AnswerMode {
    WITH_RAG,
    WITHOUT_RAG,
}

enum class AnswerStatus {
    ANSWERED,
    NEEDS_CLARIFICATION,
}

data class AnswerSource(
    val source: String,
    val filePath: String,
    val section: String,
    val chunkId: String,
)

data class AnswerQuote(
    val source: String,
    val filePath: String,
    val section: String,
    val chunkId: String,
    val text: String,
)

data class AgentAnswer(
    val mode: AnswerMode,
    val question: String,
    val answer: String,
    val model: String,
    val status: AnswerStatus = AnswerStatus.ANSWERED,
    val retrievedChunks: List<RetrievedChunk> = emptyList(),
    val retrieval: RetrievalResult? = null,
    val sources: List<AnswerSource> = emptyList(),
    val quotes: List<AnswerQuote> = emptyList(),
    val clarificationPrompt: String? = null,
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
        if (retrievalConfig.mode == RetrievalMode.IMPROVED && retrieval.retrievedChunks.isEmpty()) {
            return AgentAnswer(
                mode = AnswerMode.WITH_RAG,
                question = question,
                answer = CLARIFICATION_MESSAGE,
                model = NOT_INVOKED_MODEL,
                status = AnswerStatus.NEEDS_CLARIFICATION,
                retrievedChunks = emptyList(),
                retrieval = retrieval,
                sources = emptyList(),
                quotes = emptyList(),
                clarificationPrompt = CLARIFICATION_PROMPT,
            )
        }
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
            status = AnswerStatus.ANSWERED,
            retrievedChunks = retrieval.retrievedChunks,
            retrieval = retrieval,
            sources = retrieval.retrievedChunks.map { it.toAnswerSource() },
            quotes = retrieval.retrievedChunks.map { it.toAnswerQuote(question, completion.content) },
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
                appendLine("[${index + 1}] chunkId=${chunk.chunkId}")
                appendLine("source=${chunk.source}")
                appendLine("file=${chunk.filePath}")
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
            Do not invent sources or quotes. The application will attach them separately.
        """.trimIndent()

        const val NOT_INVOKED_MODEL = "not-invoked"
        const val CLARIFICATION_MESSAGE =
            "Не знаю. В найденном контексте недостаточно релевантной информации."
        const val CLARIFICATION_PROMPT =
            "Уточните вопрос: добавьте модуль, экран, класс, документ или ключевой термин."
        const val MAX_QUOTE_LENGTH = 280
        const val MIN_QUOTE_LENGTH = 120
        val TOKEN_REGEX = Regex("[\\p{L}\\p{Nd}]+")
        val SEGMENT_REGEX = Regex("[^.!?\\n]+[.!?]?")
        val STOP_WORDS = setOf(
            "a",
            "an",
            "and",
            "are",
            "as",
            "at",
            "be",
            "by",
            "for",
            "from",
            "how",
            "in",
            "is",
            "it",
            "of",
            "on",
            "or",
            "that",
            "the",
            "this",
            "to",
            "what",
            "which",
            "with",
            "как",
            "когда",
            "что",
            "это",
            "для",
            "или",
            "если",
            "при",
            "в",
            "на",
            "по",
            "из",
            "ли",
        )
    }

    private fun RetrievedChunk.toAnswerSource(): AnswerSource =
        AnswerSource(
            source = source,
            filePath = filePath,
            section = section,
            chunkId = chunkId,
        )

    private fun RetrievedChunk.toAnswerQuote(question: String, answer: String): AnswerQuote =
        AnswerQuote(
            source = source,
            filePath = filePath,
            section = section,
            chunkId = chunkId,
            text = extractQuoteText(question = question, answer = answer, chunk = this),
        )

    private fun extractQuoteText(question: String, answer: String, chunk: RetrievedChunk): String {
        val text = chunk.text.trim()
        if (text.length <= MAX_QUOTE_LENGTH) return text

        val terms = buildQuoteTerms(question, answer, chunk)
        val segments = SEGMENT_REGEX.findAll(text)
            .map { match -> TextSegment(match.range.first, match.range.last + 1) }
            .filter { segment -> text.substring(segment.start, segment.endExclusive).isNotBlank() }
            .toList()

        if (segments.isEmpty()) {
            return truncateQuote(text)
        }

        val scoredSegments = segments.mapIndexed { index, segment ->
            val segmentText = text.substring(segment.start, segment.endExclusive)
            val segmentTerms = tokenize(segmentText)
            val overlapCount = terms.count { it in segmentTerms }
            val matchedTermBoost = chunk.matchedTerms.count { it in segmentTerms }
            val score =
                overlapCount * 3 +
                    matchedTermBoost * 2 +
                    if (chunk.section.isNotBlank() && segmentText.contains(chunk.section, ignoreCase = true)) 1 else 0
            ScoredSegment(index = index, score = score, segment = segment)
        }

        val best = scoredSegments.maxWithOrNull(
            compareBy<ScoredSegment> { it.score }
                .thenByDescending { it.segment.length() }
        ) ?: return truncateQuote(text)

        var selected = best.segment
        val nextSegment = segments.getOrNull(best.index + 1)
        if (selected.length() < MIN_QUOTE_LENGTH && nextSegment != null) {
            selected = TextSegment(selected.start, nextSegment.endExclusive)
        }

        return truncateQuote(text.substring(selected.start, selected.endExclusive).trim())
    }

    private fun buildQuoteTerms(question: String, answer: String, chunk: RetrievedChunk): Set<String> =
        tokenize(
            buildString {
                append(question)
                append(' ')
                append(answer)
                append(' ')
                append(chunk.section)
                append(' ')
                append(chunk.title)
                if (chunk.matchedTerms.isNotEmpty()) {
                    append(' ')
                    append(chunk.matchedTerms.joinToString(" "))
                }
            }
        ).filterNot { it in STOP_WORDS }
            .ifEmpty { tokenize(question) }
            .toSet()

    private fun tokenize(value: String): Set<String> =
        TOKEN_REGEX.findAll(value.lowercase(Locale.getDefault()))
            .map { it.value }
            .filter { it.length >= 2 }
            .toSet()

    private fun truncateQuote(text: String): String {
        if (text.length <= MAX_QUOTE_LENGTH) return text
        val candidate = text.take(MAX_QUOTE_LENGTH)
        val lastWhitespace = candidate.lastIndexOf(' ')
        return if (lastWhitespace >= MIN_QUOTE_LENGTH / 2) {
            candidate.substring(0, lastWhitespace).trim()
        } else {
            candidate.trim()
        }
    }

    private data class TextSegment(
        val start: Int,
        val endExclusive: Int,
    ) {
        fun length(): Int = endExclusive - start
    }

    private data class ScoredSegment(
        val index: Int,
        val score: Int,
        val segment: TextSegment,
    )
}
