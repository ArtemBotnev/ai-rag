package org.example.rag.eval

import kotlinx.serialization.Serializable
import org.example.rag.agent.AgentAnswer
import org.example.rag.agent.RagAgent
import org.example.rag.model.ChunkingStrategy
import java.nio.file.Path
import java.time.Instant

@Serializable
data class RetrievedEvidence(
    val chunkId: String,
    val filePath: String,
    val section: String,
    val score: Double,
    val preview: String,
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
)

@Serializable
data class ControlQuestionResult(
    val id: String,
    val question: String,
    val expectation: String,
    val expectedSources: List<String>,
    val withoutRag: EvaluatedAnswer,
    val withRag: EvaluatedAnswer,
    val verdict: String,
)

@Serializable
data class EvaluationSummary(
    val questionCount: Int,
    val averageWithoutRagCoverage: Double,
    val averageWithRagCoverage: Double,
    val averageWithRagSourceCoverage: Double,
    val averageWithoutRagResponseTimeMs: Double,
    val averageWithRagResponseTimeMs: Double,
    val withRagWins: Int,
    val withoutRagWins: Int,
    val ties: Int,
)

@Serializable
data class RagEvaluationReport(
    val createdAt: String,
    val sqlitePath: String,
    val retrievalStrategy: String,
    val topK: Int,
    val questions: List<ControlQuestionResult>,
    val summary: EvaluationSummary,
)

class RagQualityEvaluator(
    private val agent: RagAgent,
    private val sqlitePath: Path,
    private val retrievalStrategy: ChunkingStrategy,
    private val topK: Int = 4,
) {
    fun evaluate(questions: List<ControlQuestion> = ControlQuestions.load()): RagEvaluationReport {
        val results = questions.map { question ->
            println("Evaluating ${question.id}: ${question.question}")
            val withoutRagTimed = measureAnswer { agent.answerWithoutRag(question.question) }
            val withRagTimed = measureAnswer { agent.answerWithRag(question.question, topK = topK) }
            val withoutRag = evaluateAnswer(question, withoutRagTimed.answer, withoutRagTimed.responseTimeMs)
            val withRag = evaluateAnswer(question, withRagTimed.answer, withRagTimed.responseTimeMs)
            val result = ControlQuestionResult(
                id = question.id,
                question = question.question,
                expectation = question.expectation,
                expectedSources = question.expectedSources,
                withoutRag = withoutRag,
                withRag = withRag,
                verdict = compare(withoutRag, withRag),
            )
            printIntermediateResult(result)
            result
        }

        val withRagWins = results.count { it.verdict == "WITH_RAG" }
        val withoutRagWins = results.count { it.verdict == "WITHOUT_RAG" }
        val ties = results.count { it.verdict == "TIE" }

        return RagEvaluationReport(
            createdAt = Instant.now().toString(),
            sqlitePath = sqlitePath.toAbsolutePath().toString(),
            retrievalStrategy = retrievalStrategy.name,
            topK = topK,
            questions = results,
            summary = EvaluationSummary(
                questionCount = results.size,
                averageWithoutRagCoverage = results.map { it.withoutRag.expectationCoverage }.averageOrZero(),
                averageWithRagCoverage = results.map { it.withRag.expectationCoverage }.averageOrZero(),
                averageWithRagSourceCoverage = results.map { it.withRag.sourceCoverage ?: 0.0 }.averageOrZero(),
                averageWithoutRagResponseTimeMs = results.map { it.withoutRag.responseTimeMs.toDouble() }.averageOrZero(),
                averageWithRagResponseTimeMs = results.map { it.withRag.responseTimeMs.toDouble() }.averageOrZero(),
                withRagWins = withRagWins,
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
            retrievedEvidence = answer.retrievedChunks.map { chunk ->
                RetrievedEvidence(
                    chunkId = chunk.chunkId,
                    filePath = chunk.filePath,
                    section = chunk.section,
                    score = chunk.score,
                    preview = chunk.preview,
                )
            },
            sourceCoverage = sourceCoverage,
        )
    }

    private fun compare(withoutRag: EvaluatedAnswer, withRag: EvaluatedAnswer): String =
        when {
            withRag.expectationCoverage > withoutRag.expectationCoverage -> "WITH_RAG"
            withRag.expectationCoverage < withoutRag.expectationCoverage -> "WITHOUT_RAG"
            (withRag.sourceCoverage ?: 0.0) > 0.0 -> "WITH_RAG"
            else -> "TIE"
        }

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
            "  with RAG: ${result.withRag.responseTimeMs.formatDuration()}, " +
                "coverage=${"%.2f".format(result.withRag.expectationCoverage)} " +
                "(${result.withRag.matchedChecks}/${result.withRag.totalChecks}), " +
                "sourceCoverage=${"%.2f".format(result.withRag.sourceCoverage ?: 0.0)}"
        )
        println("  verdict: ${result.verdict}")
    }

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
