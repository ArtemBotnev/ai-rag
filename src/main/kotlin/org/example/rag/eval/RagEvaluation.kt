package org.example.rag.eval

import kotlinx.serialization.Serializable
import org.example.rag.agent.AgentAnswer
import org.example.rag.agent.AnswerConversation
import org.example.rag.agent.AnswerStatus
import org.example.rag.agent.GroundedConversationRunner
import org.example.rag.agent.RagAgent
import org.example.rag.model.ChunkingStrategy
import org.example.rag.retrieval.RetrievalConfig
import org.example.rag.retrieval.RetrievedChunk
import java.nio.file.Path
import java.time.Instant

@Serializable
data class RetrievedEvidence(
    val chunkId: String,
    val source: String,
    val filePath: String,
    val section: String,
    val score: Double,
    val similarityScore: Double,
    val preview: String,
    val matchedTerms: List<String> = emptyList(),
    val sourceQueries: List<String> = emptyList(),
)

@Serializable
data class RetrievalDiagnostics(
    val mode: String,
    val originalQuery: String,
    val rewrittenQuery: String? = null,
    val topKBefore: Int,
    val topKAfter: Int,
    val relevanceThreshold: Double? = null,
    val candidateEvidence: List<RetrievedEvidence> = emptyList(),
    val discardedEvidence: List<RetrievedEvidence> = emptyList(),
)

@Serializable
data class SourceAttribution(
    val source: String,
    val filePath: String,
    val section: String,
    val chunkId: String,
)

@Serializable
data class QuoteAttribution(
    val source: String,
    val filePath: String,
    val section: String,
    val chunkId: String,
    val text: String,
)

@Serializable
data class ClarificationRecord(
    val prompt: String,
    val userResponse: String,
    val effectiveQuestion: String,
)

@Serializable
data class EvaluatedAnswer(
    val model: String,
    val status: String,
    val answer: String,
    val responseTimeMs: Long,
    val clarificationCount: Int,
    val clarifications: List<ClarificationRecord> = emptyList(),
    val hasSources: Boolean,
    val hasQuotes: Boolean,
    val answerMatchesQuotes: Boolean,
    val quotesAreExtractive: Boolean,
    val expectationCoverage: Double,
    val quoteCoverage: Double,
    val groundedCoverage: Double,
    val matchedChecks: Int,
    val quoteMatchedChecks: Int,
    val groundedMatchedChecks: Int,
    val totalChecks: Int,
    val sources: List<SourceAttribution> = emptyList(),
    val quotes: List<QuoteAttribution> = emptyList(),
    val retrievedEvidence: List<RetrievedEvidence> = emptyList(),
    val sourceCoverage: Double? = null,
    val retrieval: RetrievalDiagnostics? = null,
)

@Serializable
data class ControlQuestionResult(
    val id: String,
    val question: String,
    val expectation: String,
    val expectedSources: List<String>,
    val improvedRag: EvaluatedAnswer,
)

@Serializable
data class EvaluationSummary(
    val questionCount: Int,
    val answeredCount: Int,
    val unresolvedCount: Int,
    val questionsNeedingClarification: Int,
    val totalClarificationTurns: Int,
    val answersWithSources: Int,
    val answersWithQuotes: Int,
    val answersMatchingQuotes: Int,
    val extractiveQuotesCount: Int,
    val averageExpectationCoverage: Double,
    val averageQuoteCoverage: Double,
    val averageGroundedCoverage: Double,
    val averageSourceCoverage: Double,
    val averageResponseTimeMs: Double,
)

@Serializable
data class RagEvaluationReport(
    val createdAt: String,
    val sqlitePath: String,
    val retrievalStrategy: String,
    val improvedTopKBefore: Int,
    val improvedTopKAfter: Int,
    val improvedRelevanceThreshold: Double,
    val queryRewriteEnabled: Boolean,
    val questions: List<ControlQuestionResult>,
    val summary: EvaluationSummary,
)

class RagQualityEvaluator(
    private val agent: RagAgent,
    private val sqlitePath: Path,
    private val retrievalStrategy: ChunkingStrategy,
    private val improvedConfig: RetrievalConfig,
) {
    fun evaluate(
        questions: List<ControlQuestion> = ControlQuestions.load(),
        clarificationProvider: (ControlQuestion, AgentAnswer, Int) -> String? = { _, _, _ -> null },
        conversationObserver: (ControlQuestion, AnswerConversation) -> Unit = { _, _ -> },
    ): RagEvaluationReport {
        val results = questions.mapIndexed { index, question ->
            if (index > 0) {
                println()
            }
            println("Evaluating ${question.id}: ${question.question}")
            val conversation = GroundedConversationRunner { prompt ->
                agent.answerWithRag(prompt, retrievalConfig = improvedConfig)
            }.run(question.question) { answer, attempt ->
                clarificationProvider(question, answer, attempt)
            }
            conversationObserver(question, conversation)

            val improvedRag = evaluateAnswer(question, conversation)
            val result = ControlQuestionResult(
                id = question.id,
                question = question.question,
                expectation = question.expectation,
                expectedSources = question.expectedSources,
                improvedRag = improvedRag,
            )
            printIntermediateResult(result)
            result
        }

        return RagEvaluationReport(
            createdAt = Instant.now().toString(),
            sqlitePath = sqlitePath.toAbsolutePath().toString(),
            retrievalStrategy = retrievalStrategy.name,
            improvedTopKBefore = improvedConfig.topKBefore,
            improvedTopKAfter = improvedConfig.topKAfter,
            improvedRelevanceThreshold = improvedConfig.relevanceThreshold,
            queryRewriteEnabled = improvedConfig.enableQueryRewrite,
            questions = results,
            summary = EvaluationSummary(
                questionCount = results.size,
                answeredCount = results.count { it.improvedRag.status == AnswerStatus.ANSWERED.name },
                unresolvedCount = results.count { it.improvedRag.status == AnswerStatus.NEEDS_CLARIFICATION.name },
                questionsNeedingClarification = results.count { it.improvedRag.clarificationCount > 0 },
                totalClarificationTurns = results.sumOf { it.improvedRag.clarificationCount },
                answersWithSources = results.count { it.improvedRag.hasSources },
                answersWithQuotes = results.count { it.improvedRag.hasQuotes },
                answersMatchingQuotes = results.count { it.improvedRag.answerMatchesQuotes },
                extractiveQuotesCount = results.count { it.improvedRag.quotesAreExtractive },
                averageExpectationCoverage = results.map { it.improvedRag.expectationCoverage }.averageOrZero(),
                averageQuoteCoverage = results.map { it.improvedRag.quoteCoverage }.averageOrZero(),
                averageGroundedCoverage = results.map { it.improvedRag.groundedCoverage }.averageOrZero(),
                averageSourceCoverage = results.map { it.improvedRag.sourceCoverage ?: 0.0 }.averageOrZero(),
                averageResponseTimeMs = results.map { it.improvedRag.responseTimeMs.toDouble() }.averageOrZero(),
            ),
        )
    }

    private fun evaluateAnswer(question: ControlQuestion, conversation: AnswerConversation): EvaluatedAnswer {
        val answer = conversation.finalAnswer
        val matchedAnswerChecks = matchedCheckIndexes(question, answer.answer)
        val matchedQuoteChecks = matchedCheckIndexes(
            question = question,
            text = answer.quotes.joinToString("\n") { it.text },
        )
        val groundedChecks = matchedAnswerChecks intersect matchedQuoteChecks
        val expectedSourceSet = question.expectedSources.toSet()
        val matchedSources = answer.sources
            .map { it.filePath }
            .distinct()
            .count { it in expectedSourceSet }
        val sourceCoverage = if (question.expectedSources.isEmpty()) {
            null
        } else {
            matchedSources.toDouble() / question.expectedSources.size
        }
        val quotesAreExtractive = quotesAreExtractive(answer)
        val answerMatchesQuotes = if (answer.status == AnswerStatus.NEEDS_CLARIFICATION) {
            true
        } else {
            matchedAnswerChecks.all { it in matchedQuoteChecks }
        }

        return EvaluatedAnswer(
            model = answer.model,
            status = answer.status.name,
            answer = answer.answer,
            responseTimeMs = conversation.responseTimeMs,
            clarificationCount = conversation.clarificationTurns.size,
            clarifications = conversation.clarificationTurns.map { turn ->
                ClarificationRecord(
                    prompt = turn.prompt,
                    userResponse = turn.userResponse,
                    effectiveQuestion = turn.effectiveQuestion,
                )
            },
            hasSources = answer.sources.isNotEmpty(),
            hasQuotes = answer.quotes.isNotEmpty(),
            answerMatchesQuotes = answerMatchesQuotes,
            quotesAreExtractive = quotesAreExtractive,
            expectationCoverage = coverage(matchedAnswerChecks.size, question.expectationChecks.size),
            quoteCoverage = coverage(matchedQuoteChecks.size, question.expectationChecks.size),
            groundedCoverage = coverage(groundedChecks.size, question.expectationChecks.size),
            matchedChecks = matchedAnswerChecks.size,
            quoteMatchedChecks = matchedQuoteChecks.size,
            groundedMatchedChecks = groundedChecks.size,
            totalChecks = question.expectationChecks.size,
            sources = answer.sources.map { source ->
                SourceAttribution(
                    source = source.source,
                    filePath = source.filePath,
                    section = source.section,
                    chunkId = source.chunkId,
                )
            },
            quotes = answer.quotes.map { quote ->
                QuoteAttribution(
                    source = quote.source,
                    filePath = quote.filePath,
                    section = quote.section,
                    chunkId = quote.chunkId,
                    text = quote.text,
                )
            },
            retrievedEvidence = answer.retrievedChunks.map { it.toEvidence() },
            sourceCoverage = sourceCoverage,
            retrieval = answer.retrieval?.let { retrieval ->
                RetrievalDiagnostics(
                    mode = retrieval.mode.name,
                    originalQuery = retrieval.question,
                    rewrittenQuery = retrieval.rewrittenQuery,
                    topKBefore = retrieval.topKBefore,
                    topKAfter = retrieval.topKAfter,
                    relevanceThreshold = retrieval.relevanceThreshold,
                    candidateEvidence = retrieval.candidateChunks.map { it.toEvidence() },
                    discardedEvidence = retrieval.discardedChunks.map { it.toEvidence() },
                )
            },
        )
    }

    private fun matchedCheckIndexes(question: ControlQuestion, text: String): Set<Int> {
        val normalizedText = text.lowercase()
        return question.expectationChecks.mapIndexedNotNull { index, alternatives ->
            if (alternatives.any { keyword -> normalizedText.contains(keyword.lowercase()) }) index else null
        }.toSet()
    }

    private fun quotesAreExtractive(answer: AgentAnswer): Boolean {
        if (answer.quotes.isEmpty()) return false
        val chunksById = answer.retrievedChunks.associateBy { it.chunkId }
        return answer.quotes.all { quote ->
            chunksById[quote.chunkId]?.text?.contains(quote.text) == true
        }
    }

    private fun coverage(matchedChecks: Int, totalChecks: Int): Double =
        if (totalChecks == 0) 1.0 else matchedChecks.toDouble() / totalChecks

    private fun printIntermediateResult(result: ControlQuestionResult) {
        println(
            "  improved RAG: ${result.improvedRag.responseTimeMs.formatDuration()}, " +
                "status=${result.improvedRag.status}, " +
                "clarifications=${result.improvedRag.clarificationCount}, " +
                "answerCoverage=${"%.2f".format(result.improvedRag.expectationCoverage)}, " +
                "quoteCoverage=${"%.2f".format(result.improvedRag.quoteCoverage)}, " +
                "groundedCoverage=${"%.2f".format(result.improvedRag.groundedCoverage)}, " +
                "sources=${result.improvedRag.hasSources}, " +
                "quotes=${result.improvedRag.hasQuotes}"
        )
    }

    private fun RetrievedChunk.toEvidence(): RetrievedEvidence =
        RetrievedEvidence(
            chunkId = chunkId,
            source = source,
            filePath = filePath,
            section = section,
            score = score,
            similarityScore = similarityScore,
            preview = preview,
            matchedTerms = matchedTerms,
            sourceQueries = sourceQueries,
        )

    private fun List<Double>.averageOrZero(): Double = if (isEmpty()) 0.0 else average()

    private fun Long.formatDuration(): String {
        val safe = coerceAtLeast(0)
        val minutes = safe / 60_000
        val seconds = (safe % 60_000) / 1_000
        val millis = safe % 1_000
        return "${minutes}m ${seconds.toString().padStart(2, '0')}s ${millis.toString().padStart(3, '0')}ms"
    }
}
