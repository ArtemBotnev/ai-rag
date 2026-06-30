package org.example.rag.eval

import java.nio.file.Path
import kotlin.io.path.readText

data class ControlQuestion(
    val id: String,
    val question: String,
    val expectation: String,
    val expectedSources: List<String>,
    val expectationChecks: List<List<String>>,
)

object ControlQuestions {
    val defaultPath: Path = Path.of("CONTROL_QUESTIONS.md")

    fun load(path: Path = defaultPath): List<ControlQuestion> {
        val sections = path.readText()
            .split(Regex("(?m)^##\\s+"))
            .drop(1)
            .map(String::trim)
            .filter(String::isNotBlank)

        require(sections.isNotEmpty()) { "No control questions found in ${path.toAbsolutePath()}" }

        return sections.map { section -> parseSection(section, path) }
    }

    private fun parseSection(section: String, path: Path): ControlQuestion {
        val lines = section.lines().map(String::trim)
        val id = lines.firstOrNull().orEmpty()
        var question: String? = null
        var expectation: String? = null
        val sources = mutableListOf<String>()
        val checks = mutableListOf<List<String>>()
        var currentBlock: String? = null

        for (line in lines.drop(1)) {
            if (line.isBlank()) continue
            when {
                line.startsWith("Question:") -> {
                    question = line.substringAfter(':').trim()
                    currentBlock = null
                }
                line.startsWith("Expectation:") -> {
                    expectation = line.substringAfter(':').trim()
                    currentBlock = null
                }
                line == "Sources:" -> currentBlock = "sources"
                line == "Checks:" -> currentBlock = "checks"
                line.startsWith("- ") && currentBlock == "sources" -> {
                    sources += line.removePrefix("- ").trim()
                }
                line.startsWith("- ") && currentBlock == "checks" -> {
                    checks += line.removePrefix("- ")
                        .split('|')
                        .map(String::trim)
                        .filter(String::isNotBlank)
                }
                else -> error("Unsupported control question format in ${path.toAbsolutePath()} for section $id: $line")
            }
        }

        require(id.isNotBlank()) { "Control question id is missing in ${path.toAbsolutePath()}" }
        require(!question.isNullOrBlank()) { "Question is missing for $id in ${path.toAbsolutePath()}" }
        require(!expectation.isNullOrBlank()) { "Expectation is missing for $id in ${path.toAbsolutePath()}" }
        require(checks.isNotEmpty()) { "Checks are missing for $id in ${path.toAbsolutePath()}" }

        val parsedQuestion = question.orEmpty()
        val parsedExpectation = expectation.orEmpty()

        return ControlQuestion(
            id = id,
            question = parsedQuestion,
            expectation = parsedExpectation,
            expectedSources = sources,
            expectationChecks = checks,
        )
    }
}
