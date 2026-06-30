package org.example.rag.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.example.rag.inference.ChatClient
import org.example.rag.inference.ChatMessage
import org.example.rag.inference.ChatToolChoice
import org.example.rag.inference.ChatToolDefinition
import org.example.rag.inference.ChatToolCall
import org.example.rag.retrieval.RagRetriever
import org.example.rag.retrieval.RetrievedChunk

enum class AnswerMode {
    WITH_RAG,
    WITHOUT_RAG,
}

data class AgentAnswer(
    val mode: AnswerMode,
    val question: String,
    val answer: String,
    val model: String,
    val retrievedChunks: List<RetrievedChunk> = emptyList(),
)

class RagAgent(
    private val chatClient: ChatClient,
    private val retriever: RagRetriever? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun answerWithoutRag(question: String): AgentAnswer {
        val completion = chatClient.chat(
            systemPrompt = NO_RAG_SYSTEM_PROMPT,
            userPrompt = question.trim(),
        )
        return AgentAnswer(
            mode = AnswerMode.WITHOUT_RAG,
            question = question,
            answer = completion.content,
            model = completion.model,
        )
    }

    fun answerWithRag(question: String, topK: Int = 4): AgentAnswer {
        val activeRetriever = requireNotNull(retriever) {
            "RAG mode requires a retriever"
        }
        if (chatClient.supportsToolCalling) {
            return answerWithRagViaTools(question = question, topK = topK, retriever = activeRetriever)
        }
        val retrievedChunks = activeRetriever.search(question, limit = topK)
        val completion = chatClient.chat(
            systemPrompt = WITH_RAG_SYSTEM_PROMPT,
            userPrompt = buildRagPrompt(question, retrievedChunks),
        )
        return AgentAnswer(
            mode = AnswerMode.WITH_RAG,
            question = question,
            answer = completion.content,
            model = completion.model,
            retrievedChunks = retrievedChunks,
        )
    }

    private fun answerWithRagViaTools(question: String, topK: Int, retriever: RagRetriever): AgentAnswer {
        val retrievedChunks = linkedMapOf<String, RetrievedChunk>()
        val conversation = mutableListOf(
            ChatMessage(role = "system", content = TOOL_RAG_SYSTEM_PROMPT),
            ChatMessage(role = "user", content = question.trim()),
        )
        val tool = repositorySearchTool()
        var toolChoice = ChatToolChoice.REQUIRED

        repeat(MAX_TOOL_ITERATIONS) {
            val turn = chatClient.complete(
                messages = conversation,
                tools = listOf(tool),
                toolChoice = toolChoice,
            )
            conversation += turn.assistantMessage
            if (turn.toolCalls.isEmpty()) {
                return AgentAnswer(
                    mode = AnswerMode.WITH_RAG,
                    question = question,
                    answer = turn.text.ifBlank {
                        "The model returned no text answer after retrieval."
                    },
                    model = turn.model,
                    retrievedChunks = retrievedChunks.values.toList(),
                )
            }

            turn.toolCalls.forEach { toolCall ->
                val toolResult = executeSearchToolCall(toolCall, retriever, topK)
                toolResult.chunks.forEach { chunk -> retrievedChunks.putIfAbsent(chunk.chunkId, chunk) }
                conversation += ChatMessage(
                    role = "tool",
                    toolCallId = toolCall.id,
                    content = toolResult.payload,
                )
            }
            toolChoice = ChatToolChoice.AUTO
        }

        error("The model did not finish the RAG answer after $MAX_TOOL_ITERATIONS tool iterations.")
    }

    private fun repositorySearchTool(): ChatToolDefinition =
        ChatToolDefinition(
            name = "search_repository",
            description = "Searches the indexed repository and returns the most relevant chunks for the question.",
            parameters = buildJsonObject {
                put("type", JsonPrimitive("object"))
                put(
                    "properties",
                    buildJsonObject {
                        put(
                            "query",
                            buildJsonObject {
                                put("type", JsonPrimitive("string"))
                                put("description", JsonPrimitive("Natural-language repository question to search for."))
                            },
                        )
                    },
                )
                put(
                    "required",
                    buildJsonArray {
                        add(JsonPrimitive("query"))
                    },
                )
                put("additionalProperties", JsonPrimitive(false))
            },
        )

    private fun executeSearchToolCall(
        toolCall: ChatToolCall,
        retriever: RagRetriever,
        topK: Int,
    ): ToolExecutionResult {
        require(toolCall.name == "search_repository") {
            "Unsupported tool call `${toolCall.name}` in RAG mode"
        }
        val query = parseSearchQuery(toolCall.arguments)
        val hits = retriever.search(query, limit = topK)
        val payload = buildJsonObject {
            put("query", JsonPrimitive(query))
            put(
                "hits",
                buildJsonArray {
                    hits.forEach { chunk ->
                        add(
                            buildJsonObject {
                                put("chunkId", JsonPrimitive(chunk.chunkId))
                                put("filePath", JsonPrimitive(chunk.filePath))
                                put("section", JsonPrimitive(chunk.section))
                                put("title", JsonPrimitive(chunk.title))
                                put("score", JsonPrimitive(chunk.score))
                                put("preview", JsonPrimitive(chunk.preview))
                                put("content", JsonPrimitive(chunk.text))
                            },
                        )
                    }
                },
            )
        }.toString()
        return ToolExecutionResult(payload = payload, chunks = hits)
    }

    private fun parseSearchQuery(rawArguments: String): String {
        val parsed = json.parseToJsonElement(rawArguments.ifBlank { "{}" }).jsonObject
        return parsed["query"]?.jsonPrimitive?.content?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: error("search_repository tool requires a non-blank `query` argument")
    }

    internal fun buildRagPrompt(question: String, retrievedChunks: List<RetrievedChunk>): String = buildString {
        appendLine("Question:")
        appendLine(question.trim())
        appendLine()
        appendLine("Retrieved context:")
        appendLine()
        if (retrievedChunks.isEmpty()) {
            appendLine("No context was retrieved.")
        } else {
            retrievedChunks.forEachIndexed { index, chunk ->
                appendLine("[${index + 1}] file=${chunk.filePath}")
                appendLine("section=${chunk.section}")
                appendLine("score=${"%.4f".format(chunk.score)}")
                appendLine("content:")
                appendLine(chunk.text.trim())
                appendLine()
            }
        }
        appendLine("Answer:")
        appendLine("Use the retrieved context for repository-specific facts. If the context is insufficient, say so.")
    }

    private companion object {
        val NO_RAG_SYSTEM_PROMPT = """
            You answer questions clearly and concisely.
            If you are unsure, say what is uncertain instead of inventing details.
        """.trimIndent()

        val WITH_RAG_SYSTEM_PROMPT = """
            You answer questions about the indexed repository.
            Use only the retrieved context for repository-specific claims.
            If the context does not support part of the answer, state that directly.
            Mention the source file paths you relied on in the answer when helpful.
        """.trimIndent()

        val TOOL_RAG_SYSTEM_PROMPT = """
            You answer questions about the indexed repository.
            Before answering, call the `search_repository` tool to retrieve repository context.
            Use only the tool output for repository-specific claims.
            If the retrieved context does not support part of the answer, say so directly.
            Mention the source file paths you relied on when they are relevant.
        """.trimIndent()

        const val MAX_TOOL_ITERATIONS = 6
    }

    private data class ToolExecutionResult(
        val payload: String,
        val chunks: List<RetrievedChunk>,
    )
}
