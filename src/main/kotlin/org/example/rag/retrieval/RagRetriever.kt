package org.example.rag.retrieval

import org.example.rag.inference.EmbeddingClient
import org.example.rag.inference.OllamaEmbeddingClient
import org.example.rag.model.Chunk
import org.example.rag.model.ChunkingStrategy
import org.example.rag.storage.SqliteIndexStore
import java.nio.file.Path

data class RetrievedChunk(
    val chunkId: String,
    val filePath: String,
    val section: String,
    val title: String,
    val score: Double,
    val text: String,
    val preview: String,
    val tokenCount: Int,
)

class RagRetriever(
    sqlitePath: Path,
    val strategy: ChunkingStrategy = ChunkingStrategy.PARAGRAPH_AWARE,
    private val embeddingClient: EmbeddingClient = OllamaEmbeddingClient(),
) {
    private val chunks: List<Chunk> = SqliteIndexStore(sqlitePath).use { store ->
        store.loadByStrategy(strategy)
    }.also { loadedChunks ->
        require(loadedChunks.isNotEmpty()) {
            "No indexed chunks found for strategy ${strategy.name}. Run the index command first."
        }
    }

    fun search(question: String, limit: Int = 4): List<RetrievedChunk> {
        val queryEmbedding = embeddingClient.embedAll(listOf(question)).singleOrNull()
            ?: error("Embedding client returned no embedding for the question")
        return searchByEmbedding(VectorMath.minMaxNormalize(queryEmbedding), limit)
    }

    internal fun searchByEmbedding(queryEmbedding: List<Double>, limit: Int = 4): List<RetrievedChunk> =
        chunks.asSequence()
            .map { chunk -> chunk to VectorMath.cosineSimilarity(queryEmbedding, chunk.embedding) }
            .sortedByDescending { it.second }
            .take(limit)
            .map { (chunk, score) ->
                RetrievedChunk(
                    chunkId = chunk.chunkId,
                    filePath = chunk.filePath,
                    section = chunk.section,
                    title = chunk.title,
                    score = score,
                    text = chunk.text,
                    preview = chunk.text.lineSequence()
                        .joinToString(" ")
                        .replace(Regex("\\s+"), " ")
                        .take(220),
                    tokenCount = chunk.tokenCount,
                )
            }
            .toList()
}
