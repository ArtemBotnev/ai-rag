package org.example.rag

import org.example.rag.chunking.ChunkingConfig
import org.example.rag.chunking.FixedSizeChunker
import org.example.rag.chunking.ParagraphAwareChunker
import org.example.rag.model.ContentType
import org.example.rag.model.SourceDocument
import org.example.rag.retrieval.VectorMath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChunkingAndVectorTest {
    @Test
    fun `normalization maps vector into zero one range`() {
        val normalized = VectorMath.minMaxNormalize(listOf(-2.0, 0.0, 2.0))
        assertEquals(listOf(0.0, 0.5, 1.0), normalized)
    }

    @Test
    fun `fixed chunker respects overlap-oriented multi chunk split`() {
        val document = SourceDocument(
            source = "test",
            filePath = "doc.md",
            title = "Doc",
            contentType = ContentType.MARKDOWN,
            text = (1..2200).joinToString(" ") { "token$it" },
        )
        val chunks = FixedSizeChunker(
            ChunkingConfig(minTokens = 500, targetTokens = 800, maxTokens = 1000, overlapTokens = 80)
        ).chunk(document)

        assertTrue(chunks.size >= 3)
        assertTrue(chunks.first().tokenCount in 500..1000)
        assertTrue(chunks.last().tokenCount >= 500)
    }

    @Test
    fun `paragraph aware chunker combines adjacent paragraphs`() {
        val paragraph = (1..180).joinToString(" ") { "word$it" }
        val document = SourceDocument(
            source = "test",
            filePath = "doc.md",
            title = "Doc",
            contentType = ContentType.MARKDOWN,
            text = listOf(paragraph, paragraph, paragraph, paragraph).joinToString("\n\n"),
        )

        val chunks = ParagraphAwareChunker(
            ChunkingConfig(minTokens = 500, targetTokens = 800, maxTokens = 1000, overlapTokens = 80)
        ).chunk(document)

        assertTrue(chunks.isNotEmpty())
        assertTrue(chunks.first().tokenCount >= 500)
    }
}
