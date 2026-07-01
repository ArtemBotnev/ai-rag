package org.example.rag.eval

import kotlinx.serialization.Serializable
import org.example.rag.agent.AgentAnswer
import org.example.rag.agent.RagAgent
import org.example.rag.model.ChunkingStrategy
import org.example.rag.retrieval.RetrievalConfig
import org.example.rag.retrieval.RetrievedChunk
import java.nio.file.Path
import java.time.Instant

@Serializable
data class RetrievedEvidence(
    val chunkId: String,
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
data class EvaluatedAnswer(
    val model: String,
    val answer: String,
    val responseTimeMs: Long,
    val expectationCoverage: Double,
    val matchedChecks: Int,
    val totalChecks: Int,
    val retrievedSources: List<String> = emptyList(),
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
    val withoutRag: EvaluatedAnswer,
    val baselineRag: EvaluatedAnswer,
    val improvedRag: EvaluatedAnswer,
    val verdict: String,
)

@Serializable
data class EvaluationSummary(
    val questionCount: Int,
    val averageWithoutRagCoverage: Double,
    val averageBaselineRagCoverage: Double,
    val averageImprovedRagCoverage: Double,
    val averageBaselineRagSourceCoverage: Double,
    val averageImprovedRagSourceCoverage: Double,
    val averageWithoutRagResponseTimeMs: Double,
    val averageBaselineRagResponseTimeMs: Double,
    val averageImprovedRagResponseTimeMs: Double,
    val baselineRagWins: Int,
    val improvedRagWins: Int,
    val withoutRagWins: Int,
    val ties: Int,
)

@Serializable
data class RagEvaluationReport(
    val createdAt: String,
    val sqlitePath: String,
    val retrievalStrategy: String,
    val baselineTopK: Int,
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
    private val baselineConfig: RetrievalConfig,
    private val improvedConfig: RetrievalConfig,
) {
    fun evaluate(questions: List<ControlQuestion> = ControlQuestions.load()): RagEvaluationReport {
        val results = questions.map { question ->
            println("Evaluating ${question.id}: ${question.question}")
            val withoutRagTimed = measureAnswer { agent.answerWithoutRag(question.question) }
            val baselineRagTimed = measureAnswer {
                agent.answerWithRag(question.question, retrievalConfig = baselineConfig)
            }
            val improvedRagTimed = measureAnswer {
                agent.answerWithRag(question.question, retrievalConfig = improvedConfig)
            }

            val withoutRag = evaluateAnswer(question, withoutRagTimed.answer, withoutRagTimed.responseTimeMs)
            val baselineRag = evaluateAnswer(question, baselineRagTimed.answer, baselineRagTimed.responseTimeMs)
            val improvedRag = evaluateAnswer(question, improvedRagTimed.answer, improvedRagTimed.responseTimeMs)

            val result = ControlQuestionResult(
                id = question.id,
                question = question.question,
                expectation = question.expectation,
                expectedSources = question.expectedSources,
                withoutRag = withoutRag,
                baselineRag = baselineRag,
                improvedRag = improvedRag,
                verdict = compare(withoutRag, baselineRag, improvedRag),
            )
            printIntermediateResult(result)
            result
        }

        val baselineRagWins = results.count { it.verdict == "BASELINE_RAG" }
        val improvedRagWins = results.count { it.verdict == "IMPROVED_RAG" }
        val withoutRagWins = results.count { it.verdict == "WITHOUT_RAG" }
        val ties = results.count { it.verdict == "TIE" }

        return RagEvaluationReport(
            createdAt = Instant.now().toString(),
            sqlitePath = sqlitePath.toAbsolutePath().toString(),
            retrievalStrategy = retrievalStrategy.name,
            baselineTopK = baselineConfig.topKAfter,
            improvedTopKBefore = improvedConfig.topKBefore,
            improvedTopKAfter = improvedConfig.topKAfter,
            improvedRelevanceThreshold = improvedConfig.relevanceThreshold,
            queryRewriteEnabled = improvedConfig.enableQueryRewrite,
            questions = results,
            summary = EvaluationSummary(
                questionCount = results.size,
                averageWithoutRagCoverage = results.map { it.withoutRag.expectationCoverage }.averageOrZero(),
                averageBaselineRagCoverage = results.map { it.baselineRag.expectationCoverage }.averageOrZero(),
                averageImprovedRagCoverage = results.map { it.improvedRag.expectationCoverage }.averageOrZero(),
                averageBaselineRagSourceCoverage = results.map { it.baselineRag.sourceCoverage ?: 0.0 }.averageOrZero(),
                averageImprovedRagSourceCoverage = results.map { it.improvedRag.sourceCoverage ?: 0.0 }.averageOrZero(),
                averageWithoutRagResponseTimeMs = results.map { it.withoutRag.responseTimeMs.toDouble() }.averageOrZero(),
                averageBaselineRagResponseTimeMs = results.map { it.baselineRag.responseTimeMs.toDouble() }.averageOrZero(),
                averageImprovedRagResponseTimeMs = results.map { it.improvedRag.responseTimeMs.toDouble() }.averageOrZero(),
                baselineRagWins = baselineRagWins,
                improvedRagWins = improvedRagWins,
                withoutRagWins = withoutRagWins,
                ties = ties,
            ),
        )
    }

    private fun evaluateAnswer(question: ControlQuestion, answer: AgentAnswer, responseTimeMs: Long): EvaluatedAnswer {
        val normalizedAnswer = answer.answer.lowercase()
        val matchedChecks = question.expectationChecks.count { alternatives ->
            alternatives.any { keyword -> normalizedAnswer.contains(keyword.lowercase()) }
        }
        val retrievedSources = answer.retrievedChunks.map { it.filePath }.distinct()
        val expectedSourceSet = question.expectedSources.toSet()
        val matchedSources = retrievedSources.count { it in expectedSourceSet }
        val sourceCoverage = if (question.expectedSources.isEmpty()) {
            null
        } else {
            matchedSources.toDouble() / question.expectedSources.size
        }

        return EvaluatedAnswer(
            model = answer.model,
            answer = answer.answer,
            responseTimeMs = responseTimeMs,
            expectationCoverage = if (question.expectationChecks.isEmpty()) {
                1.0
            } else {
                matchedChecks.toDouble() / question.expectationChecks.size
            },
            matchedChecks = matchedChecks,
            totalChecks = question.expectationChecks.size,
            retrievedSources = retrievedSources,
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

    private fun compare(
        withoutRag: EvaluatedAnswer,
        baselineRag: EvaluatedAnswer,
        improvedRag: EvaluatedAnswer,
    ): String {
        val contenders = listOf(
            "WITHOUT_RAG" to withoutRag,
            "BASELINE_RAG" to baselineRag,
            "IMPROVED_RAG" to improvedRag,
        )
        val winner = contenders.maxWithOrNull(
            compareBy<Pair<String, EvaluatedAnswer>>(
                { it.second.expectationCoverage },
                { it.second.sourceCoverage ?: 0.0 },
                { it.second.retrievedEvidence.size },
            )
        ) ?: return "TIE"

        val winnerScore = scoreTuple(winner.second)
        val winnerCount = contenders.count { scoreTuple(it.second) == winnerScore }
        return if (winnerCount == 1) winner.first else "TIE"
    }

    private fun scoreTuple(answer: EvaluatedAnswer): Triple<Double, Double, Int> =
        Triple(
            answer.expectationCoverage,
            answer.sourceCoverage ?: 0.0,
            answer.retrievedEvidence.size,
        )

    private fun measureAnswer(block: () -> AgentAnswer): TimedAnswer {
        val startedAt = System.nanoTime()
        val answer = block()
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
        return TimedAnswer(answer = answer, responseTimeMs = elapsedMs)
    }

    private fun printIntermediateResult(result: ControlQuestionResult) {
        println(
            "  without RAG: ${result.withoutRag.responseTimeMs.formatDuration()}, " +
                "coverage=${"%.2f".format(result.withoutRag.expectationCoverage)} " +
                "(${result.withoutRag.matchedChecks}/${result.withoutRag.totalChecks})"
        )
        println(
            "  baseline RAG: ${result.baselineRag.responseTimeMs.formatDuration()}, " +
                "coverage=${"%.2f".format(result.baselineRag.expectationCoverage)} " +
                "(${result.baselineRag.matchedChecks}/${result.baselineRag.totalChecks}), " +
                "sourceCoverage=${"%.2f".format(result.baselineRag.sourceCoverage ?: 0.0)}"
        )
        println(
            "  improved RAG: ${result.improvedRag.responseTimeMs.formatDuration()}, " +
                "coverage=${"%.2f".format(result.improvedRag.expectationCoverage)} " +
                "(${result.improvedRag.matchedChecks}/${result.improvedRag.totalChecks}), " +
                "sourceCoverage=${"%.2f".format(result.improvedRag.sourceCoverage ?: 0.0)}"
        )
        println("  verdict: ${result.verdict}")
    }

    private fun RetrievedChunk.toEvidence(): RetrievedEvidence =
        RetrievedEvidence(
            chunkId = chunkId,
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

    private data class TimedAnswer(
        val answer: AgentAnswer,
        val responseTimeMs: Long,
    )
}
