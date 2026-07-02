package org.example.rag.retrieval

import org.example.rag.inference.EmbeddingClient
import org.example.rag.inference.OllamaEmbeddingClient
import org.example.rag.model.Chunk
import org.example.rag.model.ChunkingStrategy
import org.example.rag.storage.SqliteIndexStore
import java.nio.file.Path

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

    fun search(
        question: String,
        config: RetrievalConfig = RetrievalConfig(),
        rewrittenQuery: String? = null,
    ): RetrievalResult {
        val sanitizedQuestion = question.trim()
        require(sanitizedQuestion.isNotBlank()) { "Question must not be blank" }

        val normalizedConfig = config.normalized()
        val activeQueries = buildList {
            add(sanitizedQuestion)
            val candidateRewrite = rewrittenQuery?.trim()
            if (
                normalizedConfig.mode == RetrievalMode.IMPROVED &&
                normalizedConfig.enableQueryRewrite &&
                !candidateRewrite.isNullOrBlank() &&
                !candidateRewrite.equals(sanitizedQuestion, ignoreCase = true)
            ) {
                add(candidateRewrite)
            }
        }

        val embeddings = embeddingClient.embedAll(activeQueries)
            .map(VectorMath::minMaxNormalize)

        return when (normalizedConfig.mode) {
            RetrievalMode.BASELINE -> {
                val hits = searchByEmbedding(embeddings.first(), normalizedConfig.topKAfter)
                    .map { hit ->
                        hit.toRetrievedChunk(score = hit.similarityScore)
                    }
                RetrievalResult(
                    mode = RetrievalMode.BASELINE,
                    question = sanitizedQuestion,
                    rewrittenQuery = null,
                    topKBefore = normalizedConfig.topKAfter,
                    topKAfter = normalizedConfig.topKAfter,
                    relevanceThreshold = null,
                    candidateChunks = hits,
                    retrievedChunks = hits,
                    discardedChunks = emptyList(),
                )
            }

            RetrievalMode.IMPROVED -> searchImproved(
                question = sanitizedQuestion,
                activeQueries = activeQueries,
                embeddings = embeddings,
                config = normalizedConfig,
            )
        }
    }

    fun search(question: String, limit: Int = 4): List<RetrievedChunk> =
        search(
            question = question,
            config = RetrievalConfig(
                mode = RetrievalMode.BASELINE,
                topKBefore = limit,
                topKAfter = limit,
                enableQueryRewrite = false,
            ),
        ).retrievedChunks

    private fun searchByEmbedding(queryEmbedding: List<Double>, limit: Int = 4): List<ScoredChunk> =
        chunks.asSequence()
            .map { chunk -> chunk to VectorMath.cosineSimilarity(queryEmbedding, chunk.embedding) }
            .sortedByDescending { it.second }
            .take(limit)
            .mapIndexed { index, (chunk, score) ->
                ScoredChunk(
                    chunk = chunk,
                    similarityScore = score,
                    rank = index,
                )
            }
            .toList()

    private fun searchImproved(
        question: String,
        activeQueries: List<String>,
        embeddings: List<List<Double>>,
        config: RetrievalConfig,
    ): RetrievalResult {
        val mergedCandidates = activeQueries.zip(embeddings)
            .flatMapIndexed { queryIndex, (_, embedding) ->
                searchByEmbedding(embedding, config.topKBefore)
                    .map { hit ->
                        RankedCandidate(
                            chunk = hit.chunk,
                            similarityScore = hit.similarityScore,
                            rank = hit.rank,
                            queryLabel = if (queryIndex == 0) "original" else "rewritten",
                        )
                    }
            }
            .groupBy { it.chunk.chunkId }
            .values
            .map { duplicates ->
                val representative = duplicates.maxByOrNull { it.similarityScore }
                    ?: error("Candidate group must not be empty")
                MergedCandidate(
                    chunk = representative.chunk,
                    similarityScore = representative.similarityScore,
                    bestRank = duplicates.minOf { it.rank },
                    sourceQueries = duplicates.map { it.queryLabel }.distinct(),
                )
            }

        val queryTerms = extractQueryTerms(activeQueries)
        val reranked = rerankCandidates(mergedCandidates, queryTerms)
        val candidateChunks = reranked.take(config.topKBefore)
        val retrievedChunks = candidateChunks
            .filter { it.score >= config.relevanceThreshold }
            .take(config.topKAfter)
        val discardedChunks = candidateChunks.filterNot { candidate ->
            retrievedChunks.any { it.chunkId == candidate.chunkId }
        }

        return RetrievalResult(
            mode = RetrievalMode.IMPROVED,
            question = question,
            rewrittenQuery = activeQueries.drop(1).firstOrNull(),
            topKBefore = config.topKBefore,
            topKAfter = config.topKAfter,
            relevanceThreshold = config.relevanceThreshold,
            candidateChunks = candidateChunks,
            retrievedChunks = retrievedChunks,
            discardedChunks = discardedChunks,
        )
    }

    private fun rerankCandidates(
        candidates: List<MergedCandidate>,
        queryTerms: Set<String>,
    ): List<RetrievedChunk> {
        if (candidates.isEmpty()) return emptyList()

        val minSimilarity = candidates.minOf { it.similarityScore }
        val maxSimilarity = candidates.maxOf { it.similarityScore }
        val maxRank = candidates.maxOf { it.bestRank }.coerceAtLeast(1)

        return candidates.map { candidate ->
            val pathTokens = tokenize(candidate.chunk.filePath)
            val titleTokens = tokenize(candidate.chunk.title)
            val sectionTokens = tokenize(candidate.chunk.section)
            val textTokens = tokenize(candidate.chunk.text)
            val matchedTerms = queryTerms.filter { term ->
                term in pathTokens || term in titleTokens || term in sectionTokens || term in textTokens
            }
            val pathOverlap = overlapRatio(queryTerms, pathTokens)
            val titleOverlap = overlapRatio(queryTerms, titleTokens)
            val sectionOverlap = overlapRatio(queryTerms, sectionTokens)
            val textOverlap = overlapRatio(queryTerms, textTokens)
            val normalizedSimilarity = normalize(candidate.similarityScore, minSimilarity, maxSimilarity)
            val rankSignal = 1.0 - (candidate.bestRank.toDouble() / maxRank.toDouble())
            var relevanceScore =
                normalizedSimilarity * 0.40 +
                    rankSignal * 0.15 +
                    pathOverlap * 0.20 +
                    titleOverlap * 0.10 +
                    sectionOverlap * 0.05 +
                    textOverlap * 0.10 +
                    maxOf(pathOverlap, titleOverlap, sectionOverlap, textOverlap) * 0.10

            if (matchedTerms.isEmpty()) {
                relevanceScore -= 0.15
            }
            if (pathOverlap > 0.0 || titleOverlap > 0.0 || sectionOverlap > 0.0) {
                relevanceScore += 0.05
            }

            candidate.toRetrievedChunk(
                score = relevanceScore.coerceIn(0.0, 1.0),
                matchedTerms = matchedTerms.sorted(),
            )
        }.sortedByDescending { it.score }
    }

    private fun extractQueryTerms(queries: List<String>): Set<String> {
        val normalizedTerms = queries
            .flatMap { tokenize(it).toList() }
            .filterNot { it in STOP_WORDS }
            .toSet()

        return if (normalizedTerms.isNotEmpty()) {
            normalizedTerms
        } else {
            queries.flatMap { tokenize(it, minLength = 1).toList() }.toSet()
        }
    }

    private fun tokenize(value: String, minLength: Int = 2): Set<String> {
        val prepared = value
            .replace(CAMEL_CASE_BOUNDARY, "$1 $2")
            .lowercase()
        return TOKEN_REGEX.findAll(prepared)
            .map { it.value }
            .filter { it.length >= minLength }
            .toSet()
    }

    private fun overlapRatio(queryTerms: Set<String>, candidateTerms: Set<String>): Double {
        if (queryTerms.isEmpty() || candidateTerms.isEmpty()) return 0.0
        return queryTerms.count { it in candidateTerms }.toDouble() / queryTerms.size
    }

    private fun normalize(value: Double, min: Double, max: Double): Double =
        if ((max - min) < 1e-9) 1.0 else (value - min) / (max - min)

    private fun RetrievalConfig.normalized(): RetrievalConfig {
        val normalizedTopKAfter = topKAfter.coerceAtLeast(1)
        val normalizedTopKBefore = topKBefore.coerceAtLeast(normalizedTopKAfter)
        return copy(
            topKBefore = normalizedTopKBefore,
            topKAfter = normalizedTopKAfter,
            relevanceThreshold = relevanceThreshold.coerceIn(0.0, 1.0),
        )
    }

    private fun ScoredChunk.toRetrievedChunk(
        score: Double,
        matchedTerms: List<String> = emptyList(),
        sourceQueries: List<String> = listOf("original"),
    ): RetrievedChunk = RetrievedChunk(
        chunkId = chunk.chunkId,
        source = chunk.source,
        filePath = chunk.filePath,
        section = chunk.section,
        title = chunk.title,
        score = score,
        similarityScore = similarityScore,
        text = chunk.text,
        preview = preview(chunk.text),
        tokenCount = chunk.tokenCount,
        matchedTerms = matchedTerms,
        sourceQueries = sourceQueries,
    )

    private fun MergedCandidate.toRetrievedChunk(
        score: Double,
        matchedTerms: List<String> = emptyList(),
    ): RetrievedChunk = RetrievedChunk(
        chunkId = chunk.chunkId,
        source = chunk.source,
        filePath = chunk.filePath,
        section = chunk.section,
        title = chunk.title,
        score = score,
        similarityScore = similarityScore,
        text = chunk.text,
        preview = preview(chunk.text),
        tokenCount = chunk.tokenCount,
        matchedTerms = matchedTerms,
        sourceQueries = sourceQueries,
    )

    private fun preview(text: String): String =
        text.lineSequence()
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .take(220)

    private data class ScoredChunk(
        val chunk: Chunk,
        val similarityScore: Double,
        val rank: Int,
    )

    private data class RankedCandidate(
        val chunk: Chunk,
        val similarityScore: Double,
        val rank: Int,
        val queryLabel: String,
    )

    private data class MergedCandidate(
        val chunk: Chunk,
        val similarityScore: Double,
        val bestRank: Int,
        val sourceQueries: List<String>,
    )

    private companion object {
        val TOKEN_REGEX = Regex("[\\p{L}\\p{Nd}]+")
        val CAMEL_CASE_BOUNDARY = Regex("([a-zа-я])([A-ZА-Я])")
        val STOP_WORDS = setOf(
            "a",
            "an",
            "and",
            "are",
            "as",
            "at",
            "be",
            "by",
            "does",
            "for",
            "from",
            "how",
            "in",
            "is",
            "it",
            "of",
            "on",
            "or",
            "that",
            "the",
            "this",
            "to",
            "use",
            "what",
            "when",
            "where",
            "why",
            "with",
            "как",
            "для",
            "это",
            "что",
            "чем",
        )
    }
}
