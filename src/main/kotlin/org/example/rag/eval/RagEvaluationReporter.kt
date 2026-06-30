package org.example.rag.eval

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.Path
import kotlin.io.path.writeText

class RagEvaluationReporter(
    private val jsonPath: Path,
    private val markdownPath: Path,
) {
    private val json = Json { prettyPrint = true }

    fun write(report: RagEvaluationReport) {
        jsonPath.writeText(json.encodeToString(report))
        markdownPath.writeText(toMarkdown(report))
    }

    private fun toMarkdown(report: RagEvaluationReport): String = buildString {
        appendLine("# RAG Quality Comparison")
        appendLine()
        appendLine("- Created at: `${report.createdAt}`")
        appendLine("- SQLite index: `${report.sqlitePath}`")
        appendLine("- Retrieval strategy: `${report.retrievalStrategy}`")
        appendLine("- Top K: `${report.topK}`")
        appendLine()
        appendLine("## Summary")
        appendLine()
        appendLine("| Metric | Value |")
        appendLine("| --- | ---: |")
        appendLine("| Questions | ${report.summary.questionCount} |")
        appendLine("| Avg without RAG coverage | ${"%.2f".format(report.summary.averageWithoutRagCoverage)} |")
        appendLine("| Avg with RAG coverage | ${"%.2f".format(report.summary.averageWithRagCoverage)} |")
        appendLine("| Avg with RAG source coverage | ${"%.2f".format(report.summary.averageWithRagSourceCoverage)} |")
        appendLine("| Avg without RAG time | ${report.summary.averageWithoutRagResponseTimeMs.formatDuration()} |")
        appendLine("| Avg with RAG time | ${report.summary.averageWithRagResponseTimeMs.formatDuration()} |")
        appendLine("| With RAG wins | ${report.summary.withRagWins} |")
        appendLine("| Without RAG wins | ${report.summary.withoutRagWins} |")
        appendLine("| Ties | ${report.summary.ties} |")
        appendLine()
        appendLine("## Questions")
        appendLine()
        report.questions.forEach { question ->
            appendLine("### ${question.id}: ${question.question}")
            appendLine()
            appendLine("- Expectation: ${question.expectation}")
            appendLine("- Expected sources: ${question.expectedSources.joinToString()}")
            appendLine("- Verdict: `${question.verdict}`")
            appendLine("- Without RAG time: ${question.withoutRag.responseTimeMs.formatDuration()}")
            appendLine("- Without RAG coverage: ${"%.2f".format(question.withoutRag.expectationCoverage)} (${question.withoutRag.matchedChecks}/${question.withoutRag.totalChecks})")
            appendLine("- With RAG time: ${question.withRag.responseTimeMs.formatDuration()}")
            appendLine("- With RAG coverage: ${"%.2f".format(question.withRag.expectationCoverage)} (${question.withRag.matchedChecks}/${question.withRag.totalChecks})")
            appendLine("- With RAG source coverage: ${"%.2f".format(question.withRag.sourceCoverage ?: 0.0)}")
            appendLine()
            appendLine("**Answer without RAG**")
            appendLine()
            appendLine(question.withoutRag.answer.trim())
            appendLine()
            appendLine("**Answer with RAG**")
            appendLine()
            appendLine(question.withRag.answer.trim())
            appendLine()
            if (question.withRag.retrievedEvidence.isNotEmpty()) {
                appendLine("**Retrieved evidence**")
                appendLine()
                question.withRag.retrievedEvidence.forEach { evidence ->
                    appendLine("- `${evidence.filePath}` / `${evidence.section}` / score=${"%.4f".format(evidence.score)}")
                    appendLine("  - ${evidence.preview}")
                }
                appendLine()
            }
        }
    }

    private fun Double.formatDuration(): String =
        toLong().formatDuration()

    private fun Long.formatDuration(): String {
        val safe = coerceAtLeast(0)
        val minutes = safe / 60_000
        val seconds = (safe % 60_000) / 1_000
        val millis = safe % 1_000
        return "${minutes}m ${seconds.toString().padStart(2, '0')}s ${millis.toString().padStart(3, '0')}ms"
    }
}
