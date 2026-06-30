package org.example.rag.indexing

import org.example.rag.chunking.Chunker
import org.example.rag.chunking.ChunkingConfig
import org.example.rag.chunking.FixedSizeChunker
import org.example.rag.chunking.ParagraphAwareChunker
import org.example.rag.chunking.StructureAwareChunker
import org.example.rag.inference.OllamaEmbeddingClient
import org.example.rag.model.Chunk
import org.example.rag.model.ChunkingStrategy
import org.example.rag.model.ComparisonReport
import org.example.rag.model.QueryComparison
import org.example.rag.model.QueryHit
import org.example.rag.model.SourceDocument
import org.example.rag.model.StrategyHits
import org.example.rag.model.StrategySummary
import org.example.rag.model.TimingSummary
import org.example.rag.retrieval.VectorMath
import org.example.rag.storage.SqliteIndexStore
import java.nio.file.Path

class IndexingPipeline(
    private val sourceRoot: Path,
    private val sqlitePath: Path,
    private val reportJsonPath: Path,
    private val reportMarkdownPath: Path,
    private val config: ChunkingConfig = ChunkingConfig(),
    private val embeddingClient: OllamaEmbeddingClient = OllamaEmbeddingClient(),
) {
    private val sampleQueries = listOf(
        "How does Now in Android describe its architecture layers?",
        "How are build variants and flavors used in the app?",
        "What does the project say about WorkManager sync?",
        "How are screenshot tests described in the documentation?",
    )

    fun run(): ComparisonReport {
        val startedAt = System.nanoTime()
        val loadStartedAt = System.nanoTime()
        val documents = DocumentLoader(sourceRoot).load()
        val documentLoadingMs = elapsedMs(loadStartedAt)
        require(documents.isNotEmpty()) { "No supported documents found under $sourceRoot" }
        println("Loaded ${documents.size} documents from ${sourceRoot.toAbsolutePath()} in ${documentLoadingMs} ms")

        val chunkers = listOf(
            FixedSizeChunker(config),
            StructureAwareChunker(config),
            ParagraphAwareChunker(config),
        )

        var fixedChunkingMs = 0L
        var fixedEmbeddingMs = 0L
        var structureChunkingMs = 0L
        var structureEmbeddingMs = 0L
        var paragraphChunkingMs = 0L
        var paragraphEmbeddingMs = 0L

        val allChunks = chunkers.associate { chunker ->
            val chunkingStartedAt = System.nanoTime()
            val chunks = chunker.chunkDocuments(documents)
            val chunkingMs = elapsedMs(chunkingStartedAt)
            println(
                "${chunker.strategy.name}: prepared ${chunks.size} chunks in ${chunkingMs} ms " +
                    chunkRangeSummary(chunks)
            )

            val embeddingStartedAt = System.nanoTime()
            val embeddings = embeddingClient.embedAll(chunks.map { it.text })
            val embeddingMs = elapsedMs(embeddingStartedAt)
            println("${chunker.strategy.name}: received ${embeddings.size} embeddings in ${embeddingMs} ms")

            when (chunker.strategy) {
                ChunkingStrategy.FIXED_SIZE -> {
                    fixedChunkingMs = chunkingMs
                    fixedEmbeddingMs = embeddingMs
                }
                ChunkingStrategy.STRUCTURE_AWARE -> {
                    structureChunkingMs = chunkingMs
                    structureEmbeddingMs = embeddingMs
                }
                ChunkingStrategy.PARAGRAPH_AWARE -> {
                    paragraphChunkingMs = chunkingMs
                    paragraphEmbeddingMs = embeddingMs
                }
            }

            val embeddedChunks = chunks.zip(embeddings).map { (chunk, embedding) ->
                chunk.copy(embedding = VectorMath.minMaxNormalize(embedding))
            }
            chunker.strategy to embeddedChunks
        }

        val sqliteWriteStartedAt = System.nanoTime()
        SqliteIndexStore(sqlitePath).use { store ->
            allChunks.forEach { (strategy, chunks) ->
                store.replaceStrategy(strategy, chunks)
                println("$strategy: persisted ${chunks.size} chunks into ${sqlitePath.toAbsolutePath()}")
            }
        }
        val sqliteWriteMs = elapsedMs(sqliteWriteStartedAt)

        val strategySummaries = allChunks.map { (strategy, chunks) ->
            summarize(strategy, documents, chunks)
        }

        val queryEmbeddingStartedAt = System.nanoTime()
        val queryComparisons = buildQueryComparisons(allChunks)
        val queryEmbeddingMs = elapsedMs(queryEmbeddingStartedAt)

        val reportWriteStartedAt = System.nanoTime()
        val provisionalTimings = TimingSummary(
            documentLoadingMs = documentLoadingMs,
            fixedChunkingMs = fixedChunkingMs,
            fixedEmbeddingMs = fixedEmbeddingMs,
            structureChunkingMs = structureChunkingMs,
            structureEmbeddingMs = structureEmbeddingMs,
            paragraphChunkingMs = paragraphChunkingMs,
            paragraphEmbeddingMs = paragraphEmbeddingMs,
            sqliteWriteMs = sqliteWriteMs,
            queryEmbeddingMs = queryEmbeddingMs,
            reportWriteMs = 0L,
            totalMs = 0L,
        )

        val provisionalReport = ComparisonReport(
            sourceRoot = sourceRoot.toAbsolutePath().toString(),
            sqlitePath = sqlitePath.toAbsolutePath().toString(),
            strategySummaries = strategySummaries,
            queryComparisons = queryComparisons,
            timings = provisionalTimings,
        )

        ComparisonReporter(reportJsonPath, reportMarkdownPath).write(provisionalReport)
        val reportWriteMs = elapsedMs(reportWriteStartedAt)
        val totalMs = elapsedMs(startedAt)

        val finalReport = provisionalReport.copy(
            timings = provisionalTimings.copy(
                reportWriteMs = reportWriteMs,
                totalMs = totalMs,
            )
        )
        ComparisonReporter(reportJsonPath, reportMarkdownPath).write(finalReport)
        println("Report written in ${reportWriteMs} ms")
        println("Total pipeline time: ${totalMs} ms")
        return finalReport
    }

    private fun Chunker.chunkDocuments(documents: List<SourceDocument>): List<Chunk> =
        documents.flatMap { document -> chunk(document) }

    private fun summarize(strategy: ChunkingStrategy, documents: List<SourceDocument>, chunks: List<Chunk>): StrategySummary {
        val tokenCounts = chunks.map { it.tokenCount }.sorted()
        val charCounts = chunks.map { it.charCount }
        val median = tokenCounts[tokenCounts.size / 2]
        val uniqueFiles = chunks.map { it.filePath }.toSet().size
        return StrategySummary(
            strategy = strategy.name,
            documentCount = documents.size,
            chunkCount = chunks.size,
            averageTokens = tokenCounts.average(),
            medianTokens = median,
            minTokens = tokenCounts.first(),
            maxTokens = tokenCounts.last(),
            averageChars = charCounts.average(),
            chunksUnder500Tokens = chunks.count { it.tokenCount < 500 },
            chunksBetween500And1000Tokens = chunks.count { it.tokenCount in 500..1000 },
            chunksOver1000Tokens = chunks.count { it.tokenCount > 1000 },
            uniqueFiles = uniqueFiles,
            averageChunksPerFile = chunks.size.toDouble() / uniqueFiles.coerceAtLeast(1),
        )
    }

    private fun buildQueryComparisons(allChunks: Map<ChunkingStrategy, List<Chunk>>): List<QueryComparison> {
        val queryEmbeddings = embeddingClient.embedAll(sampleQueries).map(VectorMath::minMaxNormalize)
        println("Computed ${queryEmbeddings.size} query embeddings for comparison")
        return sampleQueries.zip(queryEmbeddings).map { (query, embedding) ->
            QueryComparison(
                query = query,
                strategyHits = ChunkingStrategy.entries.map { strategy ->
                    StrategyHits(
                        strategy = strategy.name,
                        hits = topHits(allChunks.getValue(strategy), embedding),
                    )
                },
            )
        }
    }

    private fun topHits(chunks: List<Chunk>, queryEmbedding: List<Double>, limit: Int = 3): List<QueryHit> =
        chunks.asSequence()
            .map { chunk -> chunk to VectorMath.cosineSimilarity(queryEmbedding, chunk.embedding) }
            .sortedByDescending { it.second }
            .take(limit)
            .map { (chunk, score) ->
                QueryHit(
                    chunkId = chunk.chunkId,
                    filePath = chunk.filePath,
                    section = chunk.section,
                    score = score,
                    preview = chunk.text.lineSequence().joinToString(" ").replace(Regex("\\s+"), " ").take(180),
                )
            }
            .toList()

    private fun chunkRangeSummary(chunks: List<Chunk>): String =
        "[<500=${chunks.count { it.tokenCount < 500 }}, 500..1000=${chunks.count { it.tokenCount in 500..1000 }}, >1000=${chunks.count { it.tokenCount > 1000 }}]"

    private fun elapsedMs(startedAtNanos: Long): Long =
        (System.nanoTime() - startedAtNanos) / 1_000_000
}
