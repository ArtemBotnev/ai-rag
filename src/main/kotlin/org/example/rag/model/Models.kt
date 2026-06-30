package org.example.rag.model

import kotlinx.serialization.Serializable

enum class ContentType {
    MARKDOWN,
    KOTLIN,
    KOTLIN_SCRIPT,
    PDF,
}

enum class ChunkingStrategy {
    FIXED_SIZE,
    STRUCTURE_AWARE,
    PARAGRAPH_AWARE,
}

data class SourceDocument(
    val source: String,
    val filePath: String,
    val title: String,
    val contentType: ContentType,
    val text: String,
)

data class TokenSlice(
    val text: String,
    val startOffset: Int,
    val endOffset: Int,
    val tokenCount: Int,
)

data class Chunk(
    val strategy: ChunkingStrategy,
    val chunkId: String,
    val source: String,
    val title: String,
    val filePath: String,
    val section: String,
    val contentType: ContentType,
    val startOffset: Int,
    val endOffset: Int,
    val tokenCount: Int,
    val charCount: Int,
    val text: String,
    val embedding: List<Double> = emptyList(),
)

@Serializable
data class StrategySummary(
    val strategy: String,
    val documentCount: Int,
    val chunkCount: Int,
    val averageTokens: Double,
    val medianTokens: Int,
    val minTokens: Int,
    val maxTokens: Int,
    val averageChars: Double,
    val chunksUnder500Tokens: Int,
    val chunksBetween500And1000Tokens: Int,
    val chunksOver1000Tokens: Int,
    val uniqueFiles: Int,
    val averageChunksPerFile: Double,
)

@Serializable
data class TimingSummary(
    val documentLoadingMs: Long,
    val fixedChunkingMs: Long,
    val fixedEmbeddingMs: Long,
    val structureChunkingMs: Long,
    val structureEmbeddingMs: Long,
    val paragraphChunkingMs: Long,
    val paragraphEmbeddingMs: Long,
    val sqliteWriteMs: Long,
    val queryEmbeddingMs: Long,
    val reportWriteMs: Long,
    val totalMs: Long,
)

@Serializable
data class QueryHit(
    val chunkId: String,
    val filePath: String,
    val section: String,
    val score: Double,
    val preview: String,
)

@Serializable
data class StrategyHits(
    val strategy: String,
    val hits: List<QueryHit>,
)

@Serializable
data class QueryComparison(
    val query: String,
    val strategyHits: List<StrategyHits>,
)

@Serializable
data class ComparisonReport(
    val sourceRoot: String,
    val sqlitePath: String,
    val strategySummaries: List<StrategySummary>,
    val queryComparisons: List<QueryComparison>,
    val timings: TimingSummary,
)
