package org.example.rag.retrieval

enum class RetrievalMode {
    BASELINE,
    IMPROVED,
}

data class RetrievalConfig(
    val mode: RetrievalMode = RetrievalMode.BASELINE,
    val topKBefore: Int = 8,
    val topKAfter: Int = 4,
    val relevanceThreshold: Double = 0.45,
    val enableQueryRewrite: Boolean = true,
)

data class RetrievedChunk(
    val chunkId: String,
    val source: String,
    val filePath: String,
    val section: String,
    val title: String,
    val score: Double,
    val similarityScore: Double,
    val text: String,
    val preview: String,
    val tokenCount: Int,
    val matchedTerms: List<String> = emptyList(),
    val sourceQueries: List<String> = emptyList(),
)

data class RetrievalResult(
    val mode: RetrievalMode,
    val question: String,
    val rewrittenQuery: String? = null,
    val topKBefore: Int,
    val topKAfter: Int,
    val relevanceThreshold: Double? = null,
    val candidateChunks: List<RetrievedChunk>,
    val retrievedChunks: List<RetrievedChunk>,
    val discardedChunks: List<RetrievedChunk>,
)
