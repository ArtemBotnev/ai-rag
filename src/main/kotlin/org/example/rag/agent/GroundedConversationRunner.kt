package org.example.rag.agent

class GroundedConversationRunner(
    private val answerProvider: (String) -> AgentAnswer,
) {
    fun run(
        question: String,
        clarificationProvider: (AgentAnswer, Int) -> String? = { _, _ -> null },
    ): AnswerConversation {
        val originalQuestion = question.trim()
        require(originalQuestion.isNotBlank()) { "Question must not be blank" }

        val attempts = mutableListOf<AnswerAttempt>()
        val clarificationTurns = mutableListOf<ClarificationTurn>()
        val clarifications = mutableListOf<String>()
        var effectiveQuestion = originalQuestion

        while (true) {
            val startedAt = System.nanoTime()
            val answer = answerProvider(effectiveQuestion)
            val responseTimeMs = (System.nanoTime() - startedAt) / 1_000_000
            attempts += AnswerAttempt(
                question = effectiveQuestion,
                answer = answer,
                responseTimeMs = responseTimeMs,
            )

            if (answer.status != AnswerStatus.NEEDS_CLARIFICATION) {
                return AnswerConversation(
                    originalQuestion = originalQuestion,
                    finalQuestion = effectiveQuestion,
                    attempts = attempts,
                    clarificationTurns = clarificationTurns,
                )
            }

            val clarification = clarificationProvider(answer, attempts.size)?.trim().orEmpty()
            if (clarification.isBlank()) {
                return AnswerConversation(
                    originalQuestion = originalQuestion,
                    finalQuestion = effectiveQuestion,
                    attempts = attempts,
                    clarificationTurns = clarificationTurns,
                )
            }

            clarifications += clarification
            effectiveQuestion = buildClarifiedQuestion(originalQuestion, clarifications)
            clarificationTurns += ClarificationTurn(
                prompt = answer.clarificationPrompt ?: "",
                userResponse = clarification,
                effectiveQuestion = effectiveQuestion,
            )
        }
    }

    private fun buildClarifiedQuestion(question: String, clarifications: List<String>): String = buildString {
        appendLine(question.trim())
        clarifications.forEachIndexed { index, clarification ->
            appendLine()
            appendLine("Clarification ${index + 1}:")
            append(clarification.trim())
        }
    }.trim()
}

data class AnswerAttempt(
    val question: String,
    val answer: AgentAnswer,
    val responseTimeMs: Long,
)

data class ClarificationTurn(
    val prompt: String,
    val userResponse: String,
    val effectiveQuestion: String,
)

data class AnswerConversation(
    val originalQuestion: String,
    val finalQuestion: String,
    val attempts: List<AnswerAttempt>,
    val clarificationTurns: List<ClarificationTurn>,
) {
    val finalAnswer: AgentAnswer
        get() = attempts.last().answer

    val responseTimeMs: Long
        get() = attempts.sumOf { it.responseTimeMs }
}
