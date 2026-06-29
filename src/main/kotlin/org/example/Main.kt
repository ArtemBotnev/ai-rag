package org.example

import org.example.rag.IndexingPipeline
import java.nio.file.Path
import kotlin.io.path.createDirectories

fun main(args: Array<String>) {
    val sourceRoot = Path.of(args.getOrElse(0) { "source/nowinandroid-main" })
    val outputDir = Path.of(args.getOrElse(1) { "artifacts" })
    outputDir.createDirectories()

    val pipeline = IndexingPipeline(
        sourceRoot = sourceRoot,
        sqlitePath = outputDir.resolve("rag-index.sqlite"),
        reportJsonPath = outputDir.resolve("chunking-comparison.json"),
        reportMarkdownPath = outputDir.resolve("chunking-comparison.md"),
    )

    val report = pipeline.run()

    println("Indexed source: ${sourceRoot.toAbsolutePath()}")
    println("SQLite index: ${outputDir.resolve("rag-index.sqlite").toAbsolutePath()}")
    println("Comparison report: ${outputDir.resolve("chunking-comparison.md").toAbsolutePath()}")
    report.strategySummaries.forEach { summary ->
        println(
            "${summary.strategy}: chunks=${summary.chunkCount}, avgTokens=${"%.1f".format(summary.averageTokens)}," +
                " medianTokens=${summary.medianTokens}, files=${summary.documentCount}," +
                " <500=${summary.chunksUnder500Tokens}, 500..1000=${summary.chunksBetween500And1000Tokens}," +
                " >1000=${summary.chunksOver1000Tokens}"
        )
    }
    println("Total pipeline time: ${report.timings.totalMs} ms")
}
