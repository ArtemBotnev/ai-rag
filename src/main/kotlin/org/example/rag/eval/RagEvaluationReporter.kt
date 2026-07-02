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
        appendLine("# Improved RAG Grounding Report")
        appendLine()
        appendLine("- Created at: `${report.createdAt}`")
        appendLine("- SQLite index: `${report.sqlitePath}`")
        appendLine("- Retrieval strategy: `${report.retrievalStrategy}`")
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
        appendLine("| Answered | ${report.summary.answeredCount} |")
        appendLine("| Unresolved | ${report.summary.unresolvedCount} |")
        appendLine("| Questions needing clarification | ${report.summary.questionsNeedingClarification} |")
        appendLine("| Total clarification turns | ${report.summary.totalClarificationTurns} |")
        appendLine("| Answers with sources | ${report.summary.answersWithSources} |")
        appendLine("| Answers with quotes | ${report.summary.answersWithQuotes} |")
        appendLine("| Answers supported by quotes | ${report.summary.answersMatchingQuotes} |")
        appendLine("| Extractive quotes | ${report.summary.extractiveQuotesCount} |")
        appendLine("| Avg answer coverage | ${"%.2f".format(report.summary.averageExpectationCoverage)} |")
        appendLine("| Avg quote coverage | ${"%.2f".format(report.summary.averageQuoteCoverage)} |")
        appendLine("| Avg grounded coverage | ${"%.2f".format(report.summary.averageGroundedCoverage)} |")
        appendLine("| Avg source coverage | ${"%.2f".format(report.summary.averageSourceCoverage)} |")
        appendLine("| Avg response time | ${report.summary.averageResponseTimeMs.formatDuration()} |")
        appendLine()
        appendLine("## Questions")
        appendLine()
        report.questions.forEach { question ->
            appendLine("### ${question.id}: ${question.question}")
            appendLine()
            appendLine("- Expectation: ${question.expectation}")
            appendLine("- Expected sources: ${question.expectedSources.joinToString()}")
            appendLine("- Status: `${question.improvedRag.status}`")
            appendLine("- Clarification turns: `${question.improvedRag.clarificationCount}`")
            appendLine("- Response time: ${question.improvedRag.responseTimeMs.formatDuration()}")
            appendLine("- Has sources: `${question.improvedRag.hasSources}`")
            appendLine("- Has quotes: `${question.improvedRag.hasQuotes}`")
            appendLine("- Answer supported by quotes: `${question.improvedRag.answerMatchesQuotes}`")
            appendLine("- Quotes are extractive: `${question.improvedRag.quotesAreExtractive}`")
            appendLine("- Answer coverage: ${"%.2f".format(question.improvedRag.expectationCoverage)} (${question.improvedRag.matchedChecks}/${question.improvedRag.totalChecks})")
            appendLine("- Quote coverage: ${"%.2f".format(question.improvedRag.quoteCoverage)} (${question.improvedRag.quoteMatchedChecks}/${question.improvedRag.totalChecks})")
            appendLine("- Grounded coverage: ${"%.2f".format(question.improvedRag.groundedCoverage)} (${question.improvedRag.groundedMatchedChecks}/${question.improvedRag.totalChecks})")
            appendLine("- Source coverage: ${"%.2f".format(question.improvedRag.sourceCoverage ?: 0.0)}")
            appendLine()
            appendLine("**Answer**")
            appendLine()
            appendLine(question.improvedRag.answer.trim())
            appendLine()

            if (question.improvedRag.clarifications.isNotEmpty()) {
                appendLine("**Clarifications**")
                appendLine()
                question.improvedRag.clarifications.forEachIndexed { index, clarification ->
                    appendLine("${index + 1}. Prompt: ${clarification.prompt}")
                    appendLine("   Response: ${clarification.userResponse}")
                    appendLine("   Effective question: `${clarification.effectiveQuestion}`")
                }
                appendLine()
            }

            if (question.improvedRag.sources.isNotEmpty()) {
                appendLine("**Sources**")
                appendLine()
                question.improvedRag.sources.forEach { source ->
                    appendLine(
                        "- `${source.source}` / `${source.filePath}` / `${source.section}` / `${source.chunkId}`"
                    )
                }
                appendLine()
            }

            if (question.improvedRag.quotes.isNotEmpty()) {
                appendLine("**Quotes**")
                appendLine()
                question.improvedRag.quotes.forEach { quote ->
                    appendLine(
                        "- `${quote.source}` / `${quote.filePath}` / `${quote.section}` / `${quote.chunkId}`"
                    )
                    appendLine("  > ${quote.text.trim()}")
                }
                appendLine()
            }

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
        return "- `${evidence.source}` / `${evidence.filePath}` / `${evidence.section}` / `${evidence.chunkId}` / " +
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
