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
        appendLine("- Baseline top-K: `${report.baselineTopK}`")
        appendLine("- Improved top-K before filter: `${report.improvedTopKBefore}`")
        appendLine("- Improved top-K after filter: `${report.improvedTopKAfter}`")
        appendLine("- Improved relevance threshold: `${"%.2f".format(report.improvedRelevanceThreshold)}`")
        appendLine("- Query rewrite enabled: `${report.queryRewriteEnabled}`")
        appendLine()
        appendLine("## Summary")
        appendLine()
        appendLine("| Metric | Value |")
        appendLine("| --- | ---: |")
        appendLine("| Questions | ${report.summary.questionCount} |")
        appendLine("| Avg without RAG coverage | ${"%.2f".format(report.summary.averageWithoutRagCoverage)} |")
        appendLine("| Avg baseline RAG coverage | ${"%.2f".format(report.summary.averageBaselineRagCoverage)} |")
        appendLine("| Avg improved RAG coverage | ${"%.2f".format(report.summary.averageImprovedRagCoverage)} |")
        appendLine("| Avg baseline RAG source coverage | ${"%.2f".format(report.summary.averageBaselineRagSourceCoverage)} |")
        appendLine("| Avg improved RAG source coverage | ${"%.2f".format(report.summary.averageImprovedRagSourceCoverage)} |")
        appendLine("| Avg without RAG time | ${report.summary.averageWithoutRagResponseTimeMs.formatDuration()} |")
        appendLine("| Avg baseline RAG time | ${report.summary.averageBaselineRagResponseTimeMs.formatDuration()} |")
        appendLine("| Avg improved RAG time | ${report.summary.averageImprovedRagResponseTimeMs.formatDuration()} |")
        appendLine("| Baseline RAG wins | ${report.summary.baselineRagWins} |")
        appendLine("| Improved RAG wins | ${report.summary.improvedRagWins} |")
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
            appendLine("- Baseline RAG time: ${question.baselineRag.responseTimeMs.formatDuration()}")
            appendLine("- Baseline RAG coverage: ${"%.2f".format(question.baselineRag.expectationCoverage)} (${question.baselineRag.matchedChecks}/${question.baselineRag.totalChecks})")
            appendLine("- Baseline RAG source coverage: ${"%.2f".format(question.baselineRag.sourceCoverage ?: 0.0)}")
            appendLine("- Improved RAG time: ${question.improvedRag.responseTimeMs.formatDuration()}")
            appendLine("- Improved RAG coverage: ${"%.2f".format(question.improvedRag.expectationCoverage)} (${question.improvedRag.matchedChecks}/${question.improvedRag.totalChecks})")
            appendLine("- Improved RAG source coverage: ${"%.2f".format(question.improvedRag.sourceCoverage ?: 0.0)}")
            appendLine()
            appendLine("**Answer without RAG**")
            appendLine()
            appendLine(question.withoutRag.answer.trim())
            appendLine()
            appendLine("**Answer with baseline RAG**")
            appendLine()
            appendLine(question.baselineRag.answer.trim())
            appendLine()
            appendLine("**Answer with improved RAG**")
            appendLine()
            appendLine(question.improvedRag.answer.trim())
            appendLine()
            appendRetrievalSection("Baseline retrieval", question.baselineRag.retrieval)
            appendRetrievalSection("Improved retrieval", question.improvedRag.retrieval)
        }
    }

    private fun StringBuilder.appendRetrievalSection(
        title: String,
        retrieval: RetrievalDiagnostics?,
    ) {
        if (retrieval == null) return

        appendLine("**$title**")
        appendLine()
        appendLine("- Mode: `${retrieval.mode}`")
        appendLine("- Original query: `${retrieval.originalQuery}`")
        retrieval.rewrittenQuery?.let { appendLine("- Rewritten query: `${it}`") }
        appendLine("- Top-K before: `${retrieval.topKBefore}`")
        appendLine("- Top-K after: `${retrieval.topKAfter}`")
        retrieval.relevanceThreshold?.let {
            appendLine("- Relevance threshold: `${"%.2f".format(it)}`")
        }
        appendLine()

        if (retrieval.candidateEvidence.isNotEmpty()) {
            appendLine("Candidates before filter:")
            retrieval.candidateEvidence.forEach { evidence ->
                appendLine(candidateLine(evidence))
            }
            appendLine()
        }

        if (retrieval.discardedEvidence.isNotEmpty()) {
            appendLine("Discarded by filter:")
            retrieval.discardedEvidence.forEach { evidence ->
                appendLine(candidateLine(evidence))
            }
            appendLine()
        }
    }

    private fun candidateLine(evidence: RetrievedEvidence): String {
        val matchedTerms = if (evidence.matchedTerms.isEmpty()) {
            "matchedTerms=-"
        } else {
            "matchedTerms=${evidence.matchedTerms.joinToString("/")}"
        }
        val sourceQueries = if (evidence.sourceQueries.isEmpty()) {
            "sourceQueries=-"
        } else {
            "sourceQueries=${evidence.sourceQueries.joinToString("/")}"
        }
        return "- `${evidence.filePath}` / `${evidence.section}` / " +
            "score=${"%.4f".format(evidence.score)} / similarity=${"%.4f".format(evidence.similarityScore)} / " +
            "$matchedTerms / $sourceQueries" +
            "\n  - ${evidence.preview}"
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
