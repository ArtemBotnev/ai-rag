package org.example.rag.agent

import org.example.rag.inference.ChatClient

class QueryRewriter(
    private val chatClient: ChatClient,
) {
    fun rewrite(question: String): String? {
        val sanitizedQuestion = question.trim()
        if (sanitizedQuestion.isBlank()) return null

        val completion = chatClient.chat(
            systemPrompt = SYSTEM_PROMPT,
            userPrompt = buildPrompt(sanitizedQuestion),
        )

        val rewrittenQuery = completion.content
            .lineSequence()
            .map { line ->
                line.trim()
                    .removePrefix("Query:")
                    .removePrefix("query:")
                    .trim()
                    .trim('"', '\'', '`')
            }
            .firstOrNull { it.isNotBlank() }
            .orEmpty()

        return rewrittenQuery.takeIf {
            it.isNotBlank() && !it.equals(sanitizedQuestion, ignoreCase = true)
        }
    }

    private fun buildPrompt(question: String): String = buildString {
        appendLine("Rewrite the user question into a concise retrieval query for repository search.")
        appendLine("Keep class names, file names, module names, APIs and domain terms.")
        appendLine("Prefer precise technical keywords and short noun phrases over full sentences.")
        appendLine("If the repository content is likely English, the rewrite may use English technical terms.")
        appendLine("Return only the rewritten query, with no explanation.")
        appendLine()
        appendLine("Question:")
        appendLine(question)
    }

    private companion object {
        val SYSTEM_PROMPT = """
            You rewrite software questions into compact repository-search queries.
            Return one line only. Do not explain the rewrite.
        """.trimIndent()
    }
}
