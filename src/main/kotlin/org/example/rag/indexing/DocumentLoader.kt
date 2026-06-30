package org.example.rag.indexing

import org.example.rag.chunking.TextTokenizer
import org.example.rag.model.ContentType
import org.example.rag.model.SourceDocument
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.streams.asSequence

class DocumentLoader(
    private val sourceRoot: Path,
) {
    fun load(): List<SourceDocument> =
        Files.walk(sourceRoot).use { paths ->
            paths.asSequence()
                .filter { Files.isRegularFile(it) }
                .filter { it.extension.lowercase() in supportedExtensions }
                .filter { shouldInclude(it) }
                .mapNotNull { path -> loadDocument(path) }
                .sortedBy { it.filePath }
                .toList()
        }

    private fun loadDocument(path: Path): SourceDocument? {
        val relativePath = sourceRoot.relativize(path).invariantSeparatorsPathString
        val text = when (path.extension.lowercase()) {
            "md" -> path.readText()
            "kt", "kts" -> path.readText()
            "pdf" -> readPdf(path)
            else -> return null
        }.trim()

        if (text.isBlank()) return null

        val contentType = when (path.extension.lowercase()) {
            "md" -> ContentType.MARKDOWN
            "kt" -> ContentType.KOTLIN
            "kts" -> ContentType.KOTLIN_SCRIPT
            "pdf" -> ContentType.PDF
            else -> return null
        }

        val tokenCount = TextTokenizer.tokenCount(text)
        if (tokenCount < minimumTokens(contentType)) return null

        return SourceDocument(
            source = sourceRoot.fileName?.toString() ?: sourceRoot.toString(),
            filePath = relativePath,
            title = extractTitle(path.name, text, contentType),
            contentType = contentType,
            text = text,
        )
    }

    private fun extractTitle(fileName: String, text: String, contentType: ContentType): String {
        if (contentType == ContentType.MARKDOWN) {
            text.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith("#") }
                ?.removePrefix("#")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?.let { return it }
        }
        return fileName
    }

    private fun readPdf(path: Path): String {
        val process = ProcessBuilder("pdftotext", "-layout", path.toString(), "-")
            .redirectErrorStream(true)
            .start()
        val output = ByteArrayOutputStream()
        process.inputStream.copyTo(output)
        val exitCode = process.waitFor()
        check(exitCode == 0) {
            "pdftotext failed for $path: ${output.toString(StandardCharsets.UTF_8)}"
        }
        return output.toString(StandardCharsets.UTF_8)
    }

    private companion object {
        val supportedExtensions = setOf("md", "kt", "kts", "pdf")

        val excludedPathFragments = listOf(
            "/src/test/",
            "/src/androidTest/",
            "/src/testDemo/",
            "/benchmark",
            "/benchmarks/",
            "/.github/",
            "/.idea/",
            "/kokoro/",
            "/spotless/",
            "/tools/",
        )
    }

    private fun shouldInclude(path: Path): Boolean {
        val relative = sourceRoot.relativize(path).invariantSeparatorsPathString
        if (excludedPathFragments.any { fragment -> relative.contains(fragment) }) {
            return false
        }
        if (relative.endsWith(".pdf")) return true
        if (relative.endsWith(".md")) return true
        if (relative.endsWith(".kt") || relative.endsWith(".kts")) {
            return relative.contains("/src/main/") || relative.endsWith("build.gradle.kts")
        }
        return false
    }

    private fun minimumTokens(contentType: ContentType): Int = when (contentType) {
        ContentType.MARKDOWN -> 500
        ContentType.PDF -> 500
        ContentType.KOTLIN, ContentType.KOTLIN_SCRIPT -> 500
    }
}
