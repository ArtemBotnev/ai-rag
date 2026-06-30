package org.example.rag.indexing

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.example.rag.model.ComparisonReport
import java.nio.file.Path
import kotlin.io.path.writeText

class ComparisonReporter(
    private val jsonPath: Path,
    private val markdownPath: Path,
) {
    private val json = Json { prettyPrint = true }

    fun write(report: ComparisonReport) {
        jsonPath.writeText(json.encodeToString(report))
        markdownPath.writeText(toMarkdown(report))
    }

    private fun toMarkdown(report: ComparisonReport): String = buildString {
        appendLine("# Chunking Comparison")
        appendLine()
        appendLine("- Source root: `${report.sourceRoot}`")
        appendLine("- SQLite index: `${report.sqlitePath}`")
        appendLine()
        appendLine("## Strategy Summary")
        appendLine()
        appendLine("| Strategy | Documents | Files | Chunks | Avg tokens | Median tokens | Min | Max | <500 | 500-1000 | >1000 | Avg chars | Chunks/file |")
        appendLine("| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |")
        report.strategySummaries.forEach { summary ->
            appendLine(
                "| ${summary.strategy} | ${summary.documentCount} | ${summary.uniqueFiles} | ${summary.chunkCount} | " +
                    "${"%.1f".format(summary.averageTokens)} | ${summary.medianTokens} | ${summary.minTokens} | " +
                    "${summary.maxTokens} | ${summary.chunksUnder500Tokens} | ${summary.chunksBetween500And1000Tokens} | " +
                    "${summary.chunksOver1000Tokens} | ${"%.1f".format(summary.averageChars)} | " +
                    "${"%.2f".format(summary.averageChunksPerFile)} |"
            )
        }
        appendLine()
        appendLine("## Timings")
        appendLine()
        appendLine("| Stage | Duration ms |")
        appendLine("| --- | ---: |")
        appendLine("| Document loading | ${report.timings.documentLoadingMs} |")
        appendLine("| Fixed chunking | ${report.timings.fixedChunkingMs} |")
        appendLine("| Fixed embeddings | ${report.timings.fixedEmbeddingMs} |")
        appendLine("| Structure chunking | ${report.timings.structureChunkingMs} |")
        appendLine("| Structure embeddings | ${report.timings.structureEmbeddingMs} |")
        appendLine("| Paragraph chunking | ${report.timings.paragraphChunkingMs} |")
        appendLine("| Paragraph embeddings | ${report.timings.paragraphEmbeddingMs} |")
        appendLine("| SQLite write | ${report.timings.sqliteWriteMs} |")
        appendLine("| Query embeddings | ${report.timings.queryEmbeddingMs} |")
        appendLine("| Report write | ${report.timings.reportWriteMs} |")
        appendLine("| Total | ${report.timings.totalMs} |")
        appendLine()
        appendLine("## Retrieval Samples")
        appendLine()
        report.queryComparisons.forEach { comparison ->
            appendLine("### ${comparison.query}")
            appendLine()
            comparison.strategyHits.forEach { strategyHits ->
                appendLine("**${strategyHits.strategy.lowercase().replace('_', '-')}**")
                appendLine()
                strategyHits.hits.forEach { hit ->
                    appendLine("- `${hit.filePath}` / `${hit.section}` / score=${"%.4f".format(hit.score)}")
                    appendLine("  - ${hit.preview}")
                }
                appendLine()
            }
        }
    }
}
