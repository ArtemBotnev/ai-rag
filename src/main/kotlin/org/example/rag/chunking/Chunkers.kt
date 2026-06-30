package org.example.rag.chunking

import org.example.rag.model.Chunk
import org.example.rag.model.ChunkingStrategy
import org.example.rag.model.ContentType
import org.example.rag.model.SourceDocument
import org.example.rag.model.TokenSlice

private data class SectionUnit(
    val section: String,
    val text: String,
    val startOffset: Int,
    val endOffset: Int,
    val tokenCount: Int,
)

data class ChunkingConfig(
    val minTokens: Int = 500,
    val targetTokens: Int = 800,
    val maxTokens: Int = 1000,
    val overlapTokens: Int = 80,
)

interface Chunker {
    val strategy: ChunkingStrategy
    fun chunk(document: SourceDocument): List<Chunk>
}

class FixedSizeChunker(
    private val config: ChunkingConfig,
) : Chunker {
    override val strategy: ChunkingStrategy = ChunkingStrategy.FIXED_SIZE

    override fun chunk(document: SourceDocument): List<Chunk> {
        val tokens = TextTokenizer.tokenize(document.text)
        if (tokens.isEmpty()) return emptyList()

        val chunks = mutableListOf<Chunk>()
        val step = (config.targetTokens - config.overlapTokens).coerceAtLeast(1)
        var start = 0
        var chunkIndex = 0

        while (start < tokens.size) {
            var end = (start + config.targetTokens).coerceAtMost(tokens.size)
            val remaining = tokens.size - end
            if (remaining in 1 until config.minTokens && end < tokens.size) {
                end = tokens.size
            }
            if (end - start > config.maxTokens) {
                end = start + config.maxTokens
            }

            val slice = TextTokenizer.sliceByTokenRange(document.text, start, end)
            chunks += buildChunk(document, chunkIndex++, "full-document", slice)

            if (end == tokens.size) {
                break
            }
            start += step
        }
        return mergeTrailingSmallChunk(chunks, config.minTokens)
    }
}

class StructureAwareChunker(
    private val config: ChunkingConfig,
) : Chunker {
    override val strategy: ChunkingStrategy = ChunkingStrategy.STRUCTURE_AWARE

    override fun chunk(document: SourceDocument): List<Chunk> {
        val units = extractUnits(document)
        if (units.isEmpty()) return emptyList()
        return packUnitsIntoChunks(strategy, document, units, config)
    }

    private fun extractUnits(document: SourceDocument): List<SectionUnit> = when (document.contentType) {
        ContentType.MARKDOWN -> markdownUnits(document)
        ContentType.KOTLIN, ContentType.KOTLIN_SCRIPT -> codeUnits(document)
        ContentType.PDF -> paragraphUnits(document)
    }

    private fun markdownUnits(document: SourceDocument): List<SectionUnit> {
        val lines = document.text.lines()
        val sections = mutableListOf<Pair<String, StringBuilder>>()
        var currentTitle = document.title
        var current = StringBuilder()

        fun flush() {
            val text = current.toString().trim()
            if (text.isNotBlank()) {
                val sectionText = buildString {
                    append("# ")
                    append(currentTitle)
                    appendLine()
                    appendLine()
                    append(text)
                }.trim()
                sections += currentTitle to StringBuilder(sectionText)
            }
            current = StringBuilder()
        }

        lines.forEach { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("#")) {
                flush()
                currentTitle = trimmed.trimStart('#').trim().ifBlank { document.title }
                return@forEach
            }
            current.appendLine(line)
        }
        flush()

        return sections.mapNotNull { (section, textBuilder) ->
            findUnit(document.text, section, textBuilder.toString())
        }
    }

    private fun codeUnits(document: SourceDocument): List<SectionUnit> {
        val pattern = Regex(
            "(?m)^\\s*(?:(?:public|internal|private|protected|abstract|final|open|sealed|data|enum|value|inline|suspend|operator|infix|tailrec|override|lateinit|const|annotation|actual|expect|external|inner)\\s+)*(class|object|interface|fun)\\s+([A-Za-z0-9_]+)"
        )
        val matches = pattern.findAll(document.text).toList()
        if (matches.isEmpty()) {
            return paragraphUnits(document)
        }

        return matches.mapIndexedNotNull { index, match ->
            val start = match.range.first
            val end = matches.getOrNull(index + 1)?.range?.first ?: document.text.length
            val sectionName = match.groupValues.getOrElse(2) { document.title }.ifBlank { document.title }
            val text = document.text.substring(start, end).trim()
            if (text.isBlank()) {
                null
            } else {
                SectionUnit(
                    section = sectionName,
                    text = text,
                    startOffset = start,
                    endOffset = end,
                    tokenCount = TextTokenizer.tokenCount(text),
                )
            }
        }
    }

}

class ParagraphAwareChunker(
    private val config: ChunkingConfig,
) : Chunker {
    override val strategy: ChunkingStrategy = ChunkingStrategy.PARAGRAPH_AWARE

    override fun chunk(document: SourceDocument): List<Chunk> {
        val units = paragraphUnits(document, includeTitleInFirstParagraph = true)
        if (units.isEmpty()) return emptyList()
        return packUnitsIntoChunks(strategy, document, units, config)
    }
}

private fun paragraphUnits(
    document: SourceDocument,
    includeTitleInFirstParagraph: Boolean = false,
): List<SectionUnit> {
    val rawParagraphs = document.text.split(Regex("\\n\\s*\\n"))
        .map { it.trim() }
        .filter { it.isNotBlank() }

    val paragraphs = if (includeTitleInFirstParagraph && rawParagraphs.isNotEmpty()) {
        listOf("# ${document.title}\n\n${rawParagraphs.first()}") + rawParagraphs.drop(1)
    } else {
        rawParagraphs
    }

    return paragraphs.mapIndexedNotNull { index, paragraph ->
        findUnit(document.text, "paragraph-${index + 1}", paragraph)
            ?: if (includeTitleInFirstParagraph && index == 0) {
                SectionUnit(
                    section = document.title,
                    text = paragraph,
                    startOffset = 0,
                    endOffset = rawParagraphs.firstOrNull()?.length ?: paragraph.length,
                    tokenCount = TextTokenizer.tokenCount(paragraph),
                )
            } else {
                null
            }
    }
}

private fun findUnit(fullText: String, section: String, chunkText: String): SectionUnit? {
    val start = fullText.indexOf(chunkText)
    if (start < 0) return null
    return SectionUnit(
        section = section,
        text = chunkText,
        startOffset = start,
        endOffset = start + chunkText.length,
        tokenCount = TextTokenizer.tokenCount(chunkText),
    )
}

private fun packUnitsIntoChunks(
    strategy: ChunkingStrategy,
    document: SourceDocument,
    units: List<SectionUnit>,
    config: ChunkingConfig,
): List<Chunk> {
    val chunks = mutableListOf<Chunk>()
    val buffer = mutableListOf<SectionUnit>()
    var bufferTokens = 0
    var chunkIndex = 0

    fun flush() {
        if (buffer.isEmpty()) return
        val first = buffer.first()
        val last = buffer.last()
        val joined = buffer.joinToString(separator = "\n\n") { it.text.trim() }.trim()
        val overlapPrefix = chunks.lastOrNull()?.let { prev ->
            TextTokenizer.lastTokens(prev.text, config.overlapTokens)?.text
        }
        val chunkText = buildString {
            if (!overlapPrefix.isNullOrBlank()) {
                append(overlapPrefix.trim())
                append("\n\n")
            }
            append(joined)
        }.trim()
        chunks += Chunk(
            strategy = strategy,
            chunkId = "${strategy.name.lowercase()}-${chunkIndex.toString().padStart(5, '0')}",
            source = document.source,
            title = document.title,
            filePath = document.filePath,
            section = first.section,
            contentType = document.contentType,
            startOffset = first.startOffset,
            endOffset = last.endOffset,
            tokenCount = TextTokenizer.tokenCount(chunkText),
            charCount = chunkText.length,
            text = chunkText,
        )
        chunkIndex += 1
        buffer.clear()
        bufferTokens = 0
    }

    units.forEach { unit ->
        if (unit.tokenCount > config.maxTokens) {
            flush()
            splitOversizedUnit(strategy, document, unit, chunkIndex, config).forEach {
                chunks += it
                chunkIndex += 1
            }
            return@forEach
        }

        val wouldExceedMax = bufferTokens + unit.tokenCount > config.maxTokens
        if (wouldExceedMax && bufferTokens >= config.minTokens) {
            flush()
        }

        buffer += unit
        bufferTokens += unit.tokenCount

        if (bufferTokens >= config.targetTokens) {
            flush()
        }
    }

    if (buffer.isNotEmpty()) {
        flush()
    }

    return rebalanceSmallChunks(
        chunks = mergeTrailingSmallChunk(chunks, config.minTokens),
        minTokens = config.minTokens,
        maxMergeTokens = config.maxTokens + config.overlapTokens,
    )
}

private fun splitOversizedUnit(
    strategy: ChunkingStrategy,
    document: SourceDocument,
    unit: SectionUnit,
    startIndex: Int,
    config: ChunkingConfig,
): List<Chunk> {
    val tokens = TextTokenizer.tokenize(unit.text)
    if (tokens.isEmpty()) return emptyList()
    val result = mutableListOf<Chunk>()
    val step = (config.targetTokens - config.overlapTokens).coerceAtLeast(1)
    var start = 0
    var chunkIndex = startIndex
    while (start < tokens.size) {
        var end = (start + config.targetTokens).coerceAtMost(tokens.size)
        val remaining = tokens.size - end
        if (remaining in 1 until config.minTokens && end < tokens.size) {
            end = tokens.size
        }
        if (end - start > config.maxTokens) {
            end = start + config.maxTokens
        }
        val slice = TextTokenizer.sliceByTokenRange(unit.text, start, end)
        result += Chunk(
            strategy = strategy,
            chunkId = "${strategy.name.lowercase()}-${chunkIndex.toString().padStart(5, '0')}",
            source = document.source,
            title = document.title,
            filePath = document.filePath,
            section = unit.section,
            contentType = document.contentType,
            startOffset = unit.startOffset + slice.startOffset,
            endOffset = unit.startOffset + slice.endOffset,
            tokenCount = slice.tokenCount,
            charCount = slice.text.length,
            text = slice.text,
        )
        chunkIndex += 1
        if (end == tokens.size) break
        start += step
    }
    return result
}

private fun buildChunk(
    document: SourceDocument,
    chunkIndex: Int,
    section: String,
    slice: TokenSlice,
): Chunk =
    Chunk(
        strategy = ChunkingStrategy.FIXED_SIZE,
        chunkId = "${ChunkingStrategy.FIXED_SIZE.name.lowercase()}-${chunkIndex.toString().padStart(5, '0')}",
        source = document.source,
        title = document.title,
        filePath = document.filePath,
        section = section,
        contentType = document.contentType,
        startOffset = slice.startOffset,
        endOffset = slice.endOffset,
        tokenCount = slice.tokenCount,
        charCount = slice.text.length,
        text = slice.text,
    )

private fun mergeTrailingSmallChunk(chunks: List<Chunk>, minTokens: Int): List<Chunk> {
    if (chunks.size < 2) return chunks
    val last = chunks.last()
    if (last.tokenCount >= minTokens) return chunks
    val previous = chunks[chunks.lastIndex - 1]
    val mergedText = previous.text.trim() + "\n\n" + last.text.trim()
    val merged = previous.copy(
        endOffset = last.endOffset,
        tokenCount = TextTokenizer.tokenCount(mergedText),
        charCount = mergedText.length,
        text = mergedText,
        section = if (previous.section == last.section) previous.section else "${previous.section} + ${last.section}",
    )
    return chunks.dropLast(2) + merged
}

private fun rebalanceSmallChunks(
    chunks: List<Chunk>,
    minTokens: Int,
    maxMergeTokens: Int,
): List<Chunk> {
    if (chunks.size < 2) return chunks
    val balanced = chunks.toMutableList()
    var index = 0
    while (index < balanced.size) {
        val current = balanced[index]
        if (current.tokenCount >= minTokens) {
            index += 1
            continue
        }

        val next = balanced.getOrNull(index + 1)
        if (next != null &&
            next.filePath == current.filePath &&
            current.tokenCount + next.tokenCount <= maxMergeTokens
        ) {
            balanced[index] = mergeChunks(current, next)
            balanced.removeAt(index + 1)
            continue
        }

        val previous = balanced.getOrNull(index - 1)
        if (previous != null &&
            previous.filePath == current.filePath &&
            previous.tokenCount + current.tokenCount <= maxMergeTokens
        ) {
            balanced[index - 1] = mergeChunks(previous, current)
            balanced.removeAt(index)
            index = (index - 1).coerceAtLeast(0)
            continue
        }

        index += 1
    }
    return balanced
}

private fun mergeChunks(left: Chunk, right: Chunk): Chunk {
    val mergedText = left.text.trim() + "\n\n" + right.text.trim()
    return left.copy(
        endOffset = right.endOffset,
        tokenCount = TextTokenizer.tokenCount(mergedText),
        charCount = mergedText.length,
        text = mergedText,
        section = if (left.section == right.section) left.section else "${left.section} + ${right.section}",
    )
}
