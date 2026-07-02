package org.example.rag

import org.example.rag.agent.AnswerStatus
import org.example.rag.agent.GroundedConversationRunner
import org.example.rag.agent.RagAgent
import org.example.rag.chunking.TextTokenizer
import org.example.rag.eval.ControlQuestion
import org.example.rag.eval.ControlQuestions
import org.example.rag.eval.RagQualityEvaluator
import org.example.rag.inference.ChatClient
import org.example.rag.inference.ChatCompletion
import org.example.rag.inference.EmbeddingClient
import org.example.rag.model.Chunk
import org.example.rag.model.ChunkingStrategy
import org.example.rag.model.ContentType
import org.example.rag.retrieval.RagRetriever
import org.example.rag.retrieval.RetrievalConfig
import org.example.rag.retrieval.RetrievalMode
import org.example.rag.storage.SqliteIndexStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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
        assertEquals("test-source", hits.first().source)
    }

    @Test
    fun `improved retrieval reranks and filters noisy candidates`() {
        val sqlitePath = Files.createTempFile("rag-retriever-improved", ".sqlite")
        SqliteIndexStore(sqlitePath).use { store ->
            store.replaceStrategy(
                ChunkingStrategy.PARAGRAPH_AWARE,
                listOf(
                    testChunk(
                        chunkId = "paragraph-aware-00001",
                        filePath = "docs/ArchitectureLearningJourney.md",
                        section = "Architecture overview",
                        text = "The architecture has a data layer, domain layer and UI layer with unidirectional data flow.",
                        embedding = listOf(1.0, 0.0),
                    ),
                    testChunk(
                        chunkId = "paragraph-aware-00002",
                        filePath = "AGENT.md",
                        section = "Now in Android Project",
                        text = "Now in Android is a native Android app written in Kotlin.",
                        embedding = listOf(0.7, 0.3),
                    ),
                ),
            )
        }

        val retriever = RagRetriever(
            sqlitePath = sqlitePath,
            strategy = ChunkingStrategy.PARAGRAPH_AWARE,
            embeddingClient = FakeEmbeddingClient(
                mapOf(
                    "What architecture layers does Now in Android use?" to listOf(1.0, 0.0),
                    "architecture layers data domain ui flow" to listOf(1.0, 0.0),
                ),
            ),
        )

        val result = retriever.search(
            question = "What architecture layers does Now in Android use?",
            rewrittenQuery = "architecture layers data domain ui flow",
            config = RetrievalConfig(
                mode = RetrievalMode.IMPROVED,
                topKBefore = 2,
                topKAfter = 2,
                relevanceThreshold = 0.55,
                enableQueryRewrite = true,
            ),
        )

        assertEquals("architecture layers data domain ui flow", result.rewrittenQuery)
        assertEquals(2, result.candidateChunks.size)
        assertEquals(1, result.retrievedChunks.size)
        assertEquals("docs/ArchitectureLearningJourney.md", result.retrievedChunks.single().filePath)
        assertEquals(listOf("AGENT.md"), result.discardedChunks.map { it.filePath })
        assertTrue(result.retrievedChunks.single().matchedTerms.isNotEmpty())
    }

    @Test
    fun `improved rag answer includes sources and quotes`() {
        val sqlitePath = Files.createTempFile("rag-agent-grounded", ".sqlite")
        SqliteIndexStore(sqlitePath).use { store ->
            store.replaceStrategy(
                ChunkingStrategy.PARAGRAPH_AWARE,
                listOf(
                    testChunk(
                        chunkId = "paragraph-aware-00001",
                        filePath = "docs/ArchitectureLearningJourney.md",
                        section = "Architecture overview",
                        text = "The architecture has three layers: data layer, domain layer and UI layer. It uses reactive unidirectional data flow.",
                        embedding = listOf(1.0, 0.0),
                    ),
                    testChunk(
                        chunkId = "paragraph-aware-00002",
                        filePath = "README.md",
                        section = "Testing",
                        text = "Screenshot tests use Roborazzi with known correct images.",
                        embedding = listOf(0.0, 1.0),
                    )
                ),
            )
        }

        val chatClient = FakeChatClient()
        val agent = RagAgent(
            chatClient = chatClient,
            retriever = RagRetriever(
                sqlitePath = sqlitePath,
                strategy = ChunkingStrategy.PARAGRAPH_AWARE,
                embeddingClient = FakeEmbeddingClient(
                    mapOf(
                        "What architecture layers does Now in Android use?" to listOf(1.0, 0.0),
                        "architecture layers data domain ui flow" to listOf(1.0, 0.0),
                    ),
                ),
            ),
        )

        val answer = agent.answerWithRag(
            question = "What architecture layers does Now in Android use?",
            retrievalConfig = RetrievalConfig(
                mode = RetrievalMode.IMPROVED,
                topKBefore = 2,
                topKAfter = 1,
                relevanceThreshold = 0.40,
                enableQueryRewrite = true,
            ),
        )

        assertEquals(AnswerStatus.ANSWERED, answer.status)
        assertEquals(1, answer.sources.size)
        assertEquals(1, answer.quotes.size)
        assertEquals("docs/ArchitectureLearningJourney.md", answer.sources.single().filePath)
        assertTrue(answer.retrievedChunks.single().text.contains(answer.quotes.single().text))
        assertEquals(2, chatClient.chatCalls)
    }

    @Test
    fun `improved rag returns needs clarification when context is weak`() {
        val sqlitePath = Files.createTempFile("rag-agent-clarify", ".sqlite")
        SqliteIndexStore(sqlitePath).use { store ->
            store.replaceStrategy(
                ChunkingStrategy.PARAGRAPH_AWARE,
                listOf(
                    testChunk(
                        chunkId = "paragraph-aware-00001",
                        filePath = "docs/ArchitectureLearningJourney.md",
                        section = "Architecture overview",
                        text = "The architecture has three layers: data layer, domain layer and UI layer.",
                        embedding = listOf(0.0, 1.0),
                    )
                ),
            )
        }

        val chatClient = FakeChatClient()
        val agent = RagAgent(
            chatClient = chatClient,
            retriever = RagRetriever(
                sqlitePath = sqlitePath,
                strategy = ChunkingStrategy.PARAGRAPH_AWARE,
                embeddingClient = FakeEmbeddingClient(
                    mapOf(
                        "What architecture layers does Now in Android use?" to listOf(1.0, 0.0),
                        "architecture layers data domain ui flow" to listOf(1.0, 0.0),
                    ),
                ),
            ),
        )

        val answer = agent.answerWithRag(
            question = "What architecture layers does Now in Android use?",
            retrievalConfig = RetrievalConfig(
                mode = RetrievalMode.IMPROVED,
                topKBefore = 1,
                topKAfter = 1,
                relevanceThreshold = 0.90,
                enableQueryRewrite = true,
            ),
        )

        assertEquals(AnswerStatus.NEEDS_CLARIFICATION, answer.status)
        assertTrue(answer.answer.contains("Не знаю"))
        assertTrue(answer.sources.isEmpty())
        assertTrue(answer.quotes.isEmpty())
        assertEquals(1, chatClient.chatCalls)
    }

    @Test
    fun `conversation runner appends clarification and resolves answer`() {
        val sqlitePath = Files.createTempFile("rag-conversation", ".sqlite")
        SqliteIndexStore(sqlitePath).use { store ->
            store.replaceStrategy(
                ChunkingStrategy.PARAGRAPH_AWARE,
                listOf(
                    testChunk(
                        chunkId = "paragraph-aware-00001",
                        filePath = "docs/ArchitectureLearningJourney.md",
                        section = "Architecture overview",
                        text = "The architecture has three layers: data layer, domain layer and UI layer. It uses reactive unidirectional data flow.",
                        embedding = listOf(1.0, 0.0),
                    )
                ),
            )
        }

        val originalQuestion = "What is described there?"
        val clarification = "Now in Android architecture layers"
        val combinedQuestion = """
            $originalQuestion

            Clarification 1:
            $clarification
        """.trimIndent()

        val agent = RagAgent(
            chatClient = FakeChatClient(),
            retriever = RagRetriever(
                sqlitePath = sqlitePath,
                strategy = ChunkingStrategy.PARAGRAPH_AWARE,
                embeddingClient = FakeEmbeddingClient(
                    mapOf(
                        originalQuestion to listOf(0.0, 1.0),
                        combinedQuestion to listOf(1.0, 0.0),
                    ),
                ),
            ),
        )

        val conversation = GroundedConversationRunner { prompt ->
            agent.answerWithRag(
                question = prompt,
                retrievalConfig = RetrievalConfig(
                    mode = RetrievalMode.IMPROVED,
                    topKBefore = 1,
                    topKAfter = 1,
                    relevanceThreshold = 0.55,
                    enableQueryRewrite = false,
                ),
            )
        }.run(originalQuestion) { _, _ ->
            clarification
        }

        assertEquals(2, conversation.attempts.size)
        assertEquals(1, conversation.clarificationTurns.size)
        assertEquals(AnswerStatus.ANSWERED, conversation.finalAnswer.status)
        assertTrue(conversation.finalQuestion.contains("Clarification 1:"))
        assertTrue(conversation.finalAnswer.sources.isNotEmpty())
    }

    @Test
    fun `quality evaluator reports source and quote coverage for improved rag`() {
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
                    mapOf(
                        "What architecture layers does Now in Android use?" to listOf(1.0, 0.0),
                        "architecture layers data domain ui flow" to listOf(1.0, 0.0),
                    ),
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
            improvedConfig = RetrievalConfig(
                mode = RetrievalMode.IMPROVED,
                topKBefore = 2,
                topKAfter = 1,
                relevanceThreshold = 0.40,
                enableQueryRewrite = true,
            ),
        ).evaluate(listOf(question))

        val result = report.questions.single().improvedRag
        assertEquals("ANSWERED", result.status)
        assertTrue(result.hasSources)
        assertTrue(result.hasQuotes)
        assertTrue(result.answerMatchesQuotes)
        assertTrue(result.quotesAreExtractive)
        assertEquals(1.0, result.sourceCoverage)
        assertTrue(result.groundedCoverage > 0.0)
        assertEquals(1, report.summary.answersWithSources)
        assertEquals(1, report.summary.answersWithQuotes)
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
        var chatCalls: Int = 0
            private set

        override fun chat(systemPrompt: String?, userPrompt: String): ChatCompletion {
            chatCalls += 1
            return if (systemPrompt?.contains("rewrite software questions", ignoreCase = true) == true) {
                ChatCompletion(
                    model = "fake-rewrite-model",
                    content = "architecture layers data domain ui flow",
                )
            } else if (userPrompt.contains("Retrieved context:")) {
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
}
