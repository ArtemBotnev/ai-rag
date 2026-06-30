package org.example.rag.chunking

import org.example.rag.model.TokenSlice

private val tokenRegex = Regex("\\w+|[^\\w\\s]", setOf(RegexOption.MULTILINE))

data class Token(val text: String, val start: Int, val endExclusive: Int)

object TextTokenizer {
    fun tokenize(text: String): List<Token> =
        tokenRegex.findAll(text).map { match ->
            Token(
                text = match.value,
                start = match.range.first,
                endExclusive = match.range.last + 1,
            )
        }.toList()

    fun tokenCount(text: String): Int = tokenize(text).size

    fun sliceByTokenRange(text: String, startTokenIndex: Int, endTokenExclusive: Int): TokenSlice {
        val tokens = tokenize(text)
        require(tokens.isNotEmpty()) { "Cannot slice empty text" }
        val safeStart = startTokenIndex.coerceIn(0, tokens.lastIndex)
        val safeEndExclusive = endTokenExclusive.coerceIn(safeStart + 1, tokens.size)
        val startOffset = tokens[safeStart].start
        val endOffset = tokens[safeEndExclusive - 1].endExclusive
        return TokenSlice(
            text = text.substring(startOffset, endOffset).trim(),
            startOffset = startOffset,
            endOffset = endOffset,
            tokenCount = safeEndExclusive - safeStart,
        )
    }

    fun lastTokens(text: String, count: Int): TokenSlice? {
        val tokens = tokenize(text)
        if (tokens.isEmpty()) return null
        val start = (tokens.size - count).coerceAtLeast(0)
        return sliceByTokenRange(text, start, tokens.size)
    }
}
