package org.example.rag

import org.example.rag.agent.RagAgent
import org.example.rag.chunking.TextTokenizer
import org.example.rag.eval.ControlQuestion
import org.example.rag.eval.ControlQuestions
import org.example.rag.eval.RagQualityEvaluator
import org.example.rag.inference.ChatClient
import org.example.rag.inference.ChatCompletion
import org.example.rag.inference.ChatMessage
import org.example.rag.inference.ChatToolCall
import org.example.rag.inference.ChatToolChoice
import org.example.rag.inference.ChatToolDefinition
import org.example.rag.inference.ChatTurn
import org.example.rag.inference.EmbeddingClient
import org.example.rag.model.Chunk
import org.example.rag.model.ChunkingStrategy
import org.example.rag.model.ContentType
import org.example.rag.retrieval.RagRetriever
import org.example.rag.storage.SqliteIndexStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RagWorkflowTest {
    @Test
    fun `control questions can be loaded from markdown`() {
        val markdownPath = Files.createTempFile("control-questions", ".md")
        markdownPath.toFile().writeText(
            """# Control Questions

## Q1
Question: What is the question?

Expectation: Mention alpha and beta.

Sources:
- docs/example.md

Checks:
- alpha
- beta | gamma
""".trimIndent()
        )

        val questions = ControlQuestions.load(markdownPath)

        assertEquals(1, questions.size)
        assertEquals("Q1", questions.single().id)
        assertEquals(listOf("docs/example.md"), questions.single().expectedSources)
        assertEquals(listOf(listOf("alpha"), listOf("beta", "gamma")), questions.single().expectationChecks)
    }

    @Test
    fun `sqlite store loads chunks back for a strategy`() {
        val sqlitePath = Files.createTempFile("rag-store", ".sqlite")
        val chunk = testChunk(
            chunkId = "paragraph-aware-00001",
            filePath = "docs/ArchitectureLearningJourney.md",
            section = "Architecture overview",
            text = "Data layer, domain layer and UI layer.",
            embedding = listOf(1.0, 0.0, 0.5),
        )

        SqliteIndexStore(sqlitePath).use { store ->
            store.replaceStrategy(ChunkingStrategy.PARAGRAPH_AWARE, listOf(chunk))
        }

        val loaded = SqliteIndexStore(sqlitePath).use { store ->
            store.loadByStrategy(ChunkingStrategy.PARAGRAPH_AWARE)
        }

        assertEquals(1, loaded.size)
        assertEquals(chunk.filePath, loaded.single().filePath)
        assertEquals(chunk.section, loaded.single().section)
        assertEquals(chunk.embedding.size, loaded.single().embedding.size)
        assertTrue(loaded.single().embedding.first() > 0.9)
    }

    @Test
    fun `retriever ranks the most similar chunk first`() {
        val sqlitePath = Files.createTempFile("rag-retriever", ".sqlite")
        SqliteIndexStore(sqlitePath).use { store ->
            store.replaceStrategy(
                ChunkingStrategy.PARAGRAPH_AWARE,
                listOf(
                    testChunk(
                        chunkId = "paragraph-aware-00001",
                        filePath = "docs/ArchitectureLearningJourney.md",
                        section = "Architecture overview",
                        text = "Data layer domain layer UI layer.",
                        embedding = listOf(1.0, 0.0),
                    ),
                    testChunk(
                        chunkId = "paragraph-aware-00002",
                        filePath = "README.md",
                        section = "Testing",
                        text = "Screenshot tests use Roborazzi.",
                        embedding = listOf(0.0, 1.0),
                    ),
                ),
            )
        }

        val retriever = RagRetriever(
            sqlitePath = sqlitePath,
            strategy = ChunkingStrategy.PARAGRAPH_AWARE,
            embeddingClient = FakeEmbeddingClient(
                mapOf("architecture question" to listOf(1.0, 0.0))
            ),
        )

        val hits = retriever.search("architecture question", limit = 2)

        assertEquals(2, hits.size)
        assertEquals("docs/ArchitectureLearningJourney.md", hits.first().filePath)
        assertTrue(hits.first().score > hits.last().score)
    }

    @Test
    fun `quality evaluator prefers with rag when grounded answer covers expectations`() {
        val sqlitePath = Files.createTempFile("rag-eval", ".sqlite")
        SqliteIndexStore(sqlitePath).use { store ->
            store.replaceStrategy(
                ChunkingStrategy.PARAGRAPH_AWARE,
                listOf(
                    testChunk(
                        chunkId = "paragraph-aware-00001",
                        filePath = "docs/ArchitectureLearningJourney.md",
                        section = "Architecture overview",
                        text = "The architecture has three layers: data layer, domain layer and UI layer. It uses reactive unidirectional data flow where data flows up and events flow down.",
                        embedding = listOf(1.0, 0.0),
                    )
                ),
            )
        }

        val agent = RagAgent(
            chatClient = FakeChatClient(),
            retriever = RagRetriever(
                sqlitePath = sqlitePath,
                strategy = ChunkingStrategy.PARAGRAPH_AWARE,
                embeddingClient = FakeEmbeddingClient(
                    mapOf("What architecture layers does Now in Android use?" to listOf(1.0, 0.0))
                ),
            ),
        )

        val question = ControlQuestion(
            id = "Q-test",
            question = "What architecture layers does Now in Android use?",
            expectation = "Mention the data, domain and UI layers and the reactive flow model.",
            expectedSources = listOf("docs/ArchitectureLearningJourney.md"),
            expectationChecks = listOf(
                listOf("data layer"),
                listOf("domain layer"),
                listOf("ui layer"),
                listOf("reactive", "unidirectional"),
            ),
        )

        val report = RagQualityEvaluator(
            agent = agent,
            sqlitePath = sqlitePath,
            retrievalStrategy = ChunkingStrategy.PARAGRAPH_AWARE,
            topK = 1,
        ).evaluate(listOf(question))

        assertEquals(1, report.summary.withRagWins)
        assertEquals(0, report.summary.withoutRagWins)
        assertTrue(report.questions.single().withRag.expectationCoverage > report.questions.single().withoutRag.expectationCoverage)
        assertEquals(listOf("docs/ArchitectureLearningJourney.md"), report.questions.single().withRag.retrievedSources)
    }

    @Test
    fun `tool calling rag agent retrieves context through repository search tool`() {
        val sqlitePath = Files.createTempFile("rag-tool-agent", ".sqlite")
        SqliteIndexStore(sqlitePath).use { store ->
            store.replaceStrategy(
                ChunkingStrategy.PARAGRAPH_AWARE,
                listOf(
                    testChunk(
                        chunkId = "paragraph-aware-00001",
                        filePath = "docs/ArchitectureLearningJourney.md",
                        section = "Architecture overview",
                        text = "Now in Android uses a data layer, domain layer and UI layer.",
                        embedding = listOf(1.0, 0.0),
                    ),
                ),
            )
        }

        val agent = RagAgent(
            chatClient = FakeToolCallingChatClient(),
            retriever = RagRetriever(
                sqlitePath = sqlitePath,
                strategy = ChunkingStrategy.PARAGRAPH_AWARE,
                embeddingClient = FakeEmbeddingClient(
                    mapOf("What architecture layers does Now in Android use?" to listOf(1.0, 0.0)),
                ),
            ),
        )

        val answer = agent.answerWithRag("What architecture layers does Now in Android use?", topK = 1)

        assertEquals("fake-openai-model", answer.model)
        assertEquals(1, answer.retrievedChunks.size)
        assertEquals("docs/ArchitectureLearningJourney.md", answer.retrievedChunks.single().filePath)
        assertTrue(answer.answer.contains("data layer"))
        assertTrue(answer.answer.contains("domain layer"))
        assertTrue(answer.answer.contains("UI layer"))
    }

    private fun testChunk(
        chunkId: String,
        filePath: String,
        section: String,
        text: String,
        embedding: List<Double>,
    ): Chunk = Chunk(
        strategy = ChunkingStrategy.PARAGRAPH_AWARE,
        chunkId = chunkId,
        source = "test-source",
        title = "Test title",
        filePath = filePath,
        section = section,
        contentType = ContentType.MARKDOWN,
        startOffset = 0,
        endOffset = text.length,
        tokenCount = TextTokenizer.tokenCount(text),
        charCount = text.length,
        text = text,
        embedding = embedding,
    )

    private class FakeEmbeddingClient(
        private val responses: Map<String, List<Double>>,
    ) : EmbeddingClient {
        override fun embedAll(inputs: List<String>, batchSize: Int): List<List<Double>> =
            inputs.map { input -> responses.getValue(input) }
    }

    private class FakeChatClient : ChatClient {
        override fun chat(systemPrompt: String?, userPrompt: String): ChatCompletion {
            return if (userPrompt.contains("Retrieved context:")) {
                ChatCompletion(
                    model = "fake-rag-model",
                    content = "Now in Android uses a data layer, domain layer and UI layer with reactive unidirectional data flow.",
                )
            } else {
                ChatCompletion(
                    model = "fake-base-model",
                    content = "It uses several layers in its architecture.",
                )
            }
        }
    }

    private class FakeToolCallingChatClient : ChatClient {
        override val supportsToolCalling: Boolean = true

        override fun chat(systemPrompt: String?, userPrompt: String): ChatCompletion =
            ChatCompletion(model = "fake-openai-model", content = "fallback")

        override fun complete(
            messages: List<ChatMessage>,
            tools: List<ChatToolDefinition>,
            toolChoice: ChatToolChoice,
        ): ChatTurn {
            val toolMessageSeen = messages.any { it.role == "tool" }
            return if (!toolMessageSeen) {
                val toolCall = ChatToolCall(
                    id = "call-1",
                    name = "search_repository",
                    arguments = """{"query":"What architecture layers does Now in Android use?"}""",
                )
                ChatTurn(
                    model = "fake-openai-model",
                    assistantMessage = ChatMessage(
                        role = "assistant",
                        content = "",
                        toolCalls = listOf(toolCall),
                    ),
                    text = "",
                    toolCalls = listOf(toolCall),
                )
            } else {
                ChatTurn(
                    model = "fake-openai-model",
                    assistantMessage = ChatMessage(
                        role = "assistant",
                        content = "Now in Android uses a data layer, domain layer and UI layer.",
                    ),
                    text = "Now in Android uses a data layer, domain layer and UI layer.",
                    toolCalls = emptyList(),
                )
            }
        }
    }
}
