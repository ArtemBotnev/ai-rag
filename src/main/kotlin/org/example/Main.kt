package org.example

import org.example.rag.agent.AnswerMode
import org.example.rag.agent.AgentAnswer
import org.example.rag.agent.AnswerStatus
import org.example.rag.agent.GroundedConversationRunner
import org.example.rag.agent.RagAgent
import org.example.rag.eval.ControlQuestions
import org.example.rag.eval.RagEvaluationReporter
import org.example.rag.eval.RagQualityEvaluator
import org.example.rag.indexing.IndexingPipeline
import org.example.rag.inference.OllamaChatClient
import org.example.rag.inference.OllamaEmbeddingClient
import org.example.rag.model.ChunkingStrategy
import org.example.rag.retrieval.RagRetriever
import org.example.rag.retrieval.RetrievalConfig
import org.example.rag.retrieval.RetrievalMode
import java.io.BufferedReader
import java.nio.file.Path
import kotlin.io.path.createDirectories

fun main(args: Array<String>) {
    when (val command = parseCommand(args)) {
        Command.Help -> printUsage()
        is Command.Index -> runIndex(command)
        is Command.Ask -> runAsk(command)
        is Command.Compare -> runCompare(command)
        is Command.Evaluate -> runEvaluate(command)
    }
}

private sealed interface Command {
    data class Index(
        val sourceRoot: Path,
        val outputDir: Path,
    ) : Command

    data class Ask(
        val question: String,
        val useRag: Boolean,
        val runtime: RagRuntime,
    ) : Command

    data class Compare(
        val question: String,
        val runtime: RagRuntime,
    ) : Command

    data class Evaluate(
        val outputDir: Path,
        val runtime: RagRuntime,
        val questionsPath: Path,
    ) : Command

    data object Help : Command
}

private data class RagRuntime(
    val sqlitePath: Path,
    val baseUrl: String,
    val chatModel: String?,
    val chatTimeoutMinutes: Long,
    val retrievalStrategy: ChunkingStrategy,
    val retrievalMode: RetrievalMode,
    val topKBefore: Int,
    val topKAfter: Int,
    val relevanceThreshold: Double,
    val queryRewrite: Boolean,
)

private data class ParsedArgs(
    val options: Map<String, String>,
    val flags: Set<String>,
    val positionals: List<String>,
)

private fun runIndex(command: Command.Index) {
    command.outputDir.createDirectories()

    val pipeline = IndexingPipeline(
        sourceRoot = command.sourceRoot,
        sqlitePath = command.outputDir.resolve("rag-index.sqlite"),
        reportJsonPath = command.outputDir.resolve("chunking-comparison.json"),
        reportMarkdownPath = command.outputDir.resolve("chunking-comparison.md"),
    )

    val report = pipeline.run()

    println("Indexed source: ${command.sourceRoot.toAbsolutePath()}")
    println("SQLite index: ${command.outputDir.resolve("rag-index.sqlite").toAbsolutePath()}")
    println("Comparison report: ${command.outputDir.resolve("chunking-comparison.md").toAbsolutePath()}")
    report.strategySummaries.forEach { summary ->
        println(
            "${summary.strategy}: chunks=${summary.chunkCount}, avgTokens=${"%.1f".format(summary.averageTokens)}," +
                " medianTokens=${summary.medianTokens}, files=${summary.documentCount}," +
                " <500=${summary.chunksUnder500Tokens}, 500..1000=${summary.chunksBetween500And1000Tokens}," +
                " >1000=${summary.chunksOver1000Tokens}"
        )
    }
    println("Total pipeline time: ${report.timings.totalMs} ms")
}

private fun runAsk(command: Command.Ask) {
    val agent = buildAgent(command.runtime, requireRetriever = command.useRag)
    if (command.useRag) {
        val input = System.`in`.bufferedReader()
        val promptsShown = mutableListOf<Unit>()
        val conversation = GroundedConversationRunner { prompt ->
            agent.answerWithRag(prompt, retrievalConfig = command.runtime.activeRetrievalConfig())
        }.run(command.question) { answer, attempt ->
            promptsShown += Unit
            printAnswer(answer)
            requestClarification(
                input = input,
                prompt = answer.clarificationPrompt,
                label = "Clarification",
                attempt = attempt,
            )
        }
        if (conversation.finalAnswer.status == AnswerStatus.ANSWERED || promptsShown.isEmpty()) {
            printAnswer(conversation.finalAnswer)
        }
    } else {
        printAnswer(agent.answerWithoutRag(command.question))
    }
}

private fun runCompare(command: Command.Compare) {
    val agent = buildAgent(command.runtime, requireRetriever = true)
    val withoutRag = agent.answerWithoutRag(command.question)
    val baselineRag = agent.answerWithRag(command.question, retrievalConfig = command.runtime.baselineRetrievalConfig())

    println("=== WITHOUT RAG ===")
    printAnswer(withoutRag)
    println()
    println("=== RAG BASELINE ===")
    printAnswer(baselineRag)
    println()
    println("=== RAG IMPROVED ===")
    val input = System.`in`.bufferedReader()
    val promptsShown = mutableListOf<Unit>()
    val conversation = GroundedConversationRunner { prompt ->
        agent.answerWithRag(prompt, retrievalConfig = command.runtime.improvedRetrievalConfig())
    }.run(command.question) { answer, attempt ->
        promptsShown += Unit
        printAnswer(answer)
        requestClarification(
            input = input,
            prompt = answer.clarificationPrompt,
            label = "Clarification",
            attempt = attempt,
        )
    }
    if (conversation.finalAnswer.status == AnswerStatus.ANSWERED || promptsShown.isEmpty()) {
        printAnswer(conversation.finalAnswer)
    }
}

private fun runEvaluate(command: Command.Evaluate) {
    command.outputDir.createDirectories()
    val agent = buildAgent(command.runtime, requireRetriever = true)
    val questions = ControlQuestions.load(command.questionsPath)
    val input = System.`in`.bufferedReader()
    val report = RagQualityEvaluator(
        agent = agent,
        sqlitePath = command.runtime.sqlitePath,
        retrievalStrategy = command.runtime.retrievalStrategy,
        improvedConfig = command.runtime.improvedRetrievalConfig(),
    ).evaluate(
        questions = questions,
        clarificationProvider = { question, answer, attempt ->
            println("Question ${question.id} needs clarification.")
            printAnswer(answer)
            requestClarification(
                input = input,
                prompt = answer.clarificationPrompt,
                label = "${question.id} clarification",
                attempt = attempt,
            )
        },
        conversationObserver = { question, conversation ->
            if (conversation.finalAnswer.status == AnswerStatus.ANSWERED) {
                println("Final answer for ${question.id}:")
                printAnswer(conversation.finalAnswer)
            }
        },
    )

    val jsonPath = command.outputDir.resolve("rag-quality-comparison.json")
    val markdownPath = command.outputDir.resolve("rag-quality-comparison.md")
    RagEvaluationReporter(jsonPath, markdownPath).write(report)

    println("Evaluation report (md): ${markdownPath.toAbsolutePath()}")
    println("Evaluation report (json): ${jsonPath.toAbsolutePath()}")
    println("Answered: ${report.summary.answeredCount}/${report.summary.questionCount}")
    println("Needed clarification: ${report.summary.questionsNeedingClarification}")
    println("Answers with sources: ${report.summary.answersWithSources}")
    println("Answers with quotes: ${report.summary.answersWithQuotes}")
    println("Answers supported by quotes: ${report.summary.answersMatchingQuotes}")
}

private fun buildAgent(runtime: RagRuntime, requireRetriever: Boolean): RagAgent {
    val chatClient = OllamaChatClient(
        baseUrl = runtime.baseUrl,
        configuredModel = runtime.chatModel,
        requestTimeoutMinutes = runtime.chatTimeoutMinutes,
    )
    val retriever = if (requireRetriever) {
        RagRetriever(
            sqlitePath = runtime.sqlitePath,
            strategy = runtime.retrievalStrategy,
            embeddingClient = OllamaEmbeddingClient(baseUrl = runtime.baseUrl),
        )
    } else {
        null
    }
    return RagAgent(chatClient = chatClient, retriever = retriever)
}

private fun printAnswer(answer: AgentAnswer) {
    println("Mode: ${answer.mode}")
    println("Status: ${answer.status}")
    println("Question: ${answer.question}")
    println("Model: ${answer.model}")
    if (answer.mode == AnswerMode.WITH_RAG) {
        answer.retrieval?.let { retrieval ->
            println("Retrieval mode: ${retrieval.mode}")
            if (!retrieval.rewrittenQuery.isNullOrBlank()) {
                println("Rewritten query: ${retrieval.rewrittenQuery}")
            }
            println("Top-K before: ${retrieval.topKBefore}")
            println("Top-K after: ${retrieval.topKAfter}")
            retrieval.relevanceThreshold?.let { threshold ->
                println("Relevance threshold: ${"%.2f".format(threshold)}")
            }
        }
        println("Retrieved chunks:")
        answer.retrievedChunks.forEachIndexed { index, chunk ->
            println(
                "${index + 1}. ${chunk.source} / ${chunk.filePath} / ${chunk.section} / chunkId=${chunk.chunkId} / " +
                    "score=${"%.4f".format(chunk.score)} / similarity=${"%.4f".format(chunk.similarityScore)}"
            )
        }
    }
    println()
    println(answer.answer)
    if (answer.sources.isNotEmpty()) {
        println()
        println("Sources:")
        answer.sources.forEachIndexed { index, source ->
            println(
                "${index + 1}. source=${source.source} / file=${source.filePath} / " +
                    "section=${source.section} / chunkId=${source.chunkId}"
            )
        }
    }
    if (answer.quotes.isNotEmpty()) {
        println()
        println("Quotes:")
        answer.quotes.forEachIndexed { index, quote ->
            println(
                "${index + 1}. source=${quote.source} / file=${quote.filePath} / " +
                    "section=${quote.section} / chunkId=${quote.chunkId}"
            )
            println(quote.text)
        }
    }
}

private fun parseCommand(args: Array<String>): Command {
    if (args.isEmpty()) {
        return Command.Index(
            sourceRoot = Path.of("source/nowinandroid-main"),
            outputDir = Path.of("artifacts"),
        )
    }

    return when (args.first()) {
        "help", "--help", "-h" -> Command.Help
        "index" -> parseIndex(args.drop(1))
        "ask" -> parseAsk(args.drop(1))
        "compare" -> parseCompare(args.drop(1))
        "evaluate" -> parseEvaluate(args.drop(1))
        else -> parseIndex(args.toList())
    }
}

private fun parseIndex(args: List<String>): Command.Index {
    val parsed = parseArgs(args)
    val sourceRoot = parsed.options["--source-root"]
        ?.let(Path::of)
        ?: parsed.positionals.getOrNull(0)?.let(Path::of)
        ?: Path.of("source/nowinandroid-main")
    val outputDir = parsed.options["--output-dir"]
        ?.let(Path::of)
        ?: parsed.positionals.getOrNull(1)?.let(Path::of)
        ?: Path.of("artifacts")
    return Command.Index(sourceRoot = sourceRoot, outputDir = outputDir)
}

private fun parseAsk(args: List<String>): Command.Ask {
    val parsed = parseArgs(args)
    val question = parsed.options["--question"] ?: parsed.positionals.joinToString(" ")
    require(question.isNotBlank()) { "Ask mode requires a question" }
    return Command.Ask(
        question = question,
        useRag = "--no-rag" !in parsed.flags,
        runtime = parseRuntime(parsed),
    )
}

private fun parseCompare(args: List<String>): Command.Compare {
    val parsed = parseArgs(args)
    val question = parsed.options["--question"] ?: parsed.positionals.joinToString(" ")
    require(question.isNotBlank()) { "Compare mode requires a question" }
    return Command.Compare(
        question = question,
        runtime = parseRuntime(parsed),
    )
}

private fun parseEvaluate(args: List<String>): Command.Evaluate {
    val parsed = parseArgs(args)
    val outputDir = parsed.options["--output-dir"]?.let(Path::of) ?: Path.of("artifacts")
    return Command.Evaluate(
        outputDir = outputDir,
        runtime = parseRuntime(parsed, outputDir = outputDir),
        questionsPath = parsed.options["--control-questions"]?.let(Path::of) ?: ControlQuestions.defaultPath,
    )
}

private fun parseRuntime(parsed: ParsedArgs, outputDir: Path = Path.of("artifacts")): RagRuntime {
    val effectiveOutputDir = parsed.options["--output-dir"]?.let(Path::of) ?: outputDir
    return RagRuntime(
        sqlitePath = parsed.options["--sqlite-path"]?.let(Path::of)
            ?: effectiveOutputDir.resolve("rag-index.sqlite"),
        baseUrl = parsed.options["--ollama-url"] ?: "http://127.0.0.1:11434",
        chatModel = parsed.options["--llm-model"],
        chatTimeoutMinutes = parsed.options["--chat-timeout-minutes"]?.toLong() ?: 15L,
        retrievalStrategy = parsed.options["--strategy"]
            ?.let { ChunkingStrategy.valueOf(it.uppercase()) }
            ?: ChunkingStrategy.PARAGRAPH_AWARE,
        retrievalMode = parsed.options["--retrieval-mode"]
            ?.let { RetrievalMode.valueOf(it.uppercase()) }
            ?: RetrievalMode.IMPROVED,
        topKBefore = parsed.options["--top-k-before"]?.toInt()
            ?: ((parsed.options["--top-k-after"] ?: parsed.options["--top-k"])?.toInt()?.coerceAtLeast(4)?.times(2))
            ?: 8,
        topKAfter = (parsed.options["--top-k-after"] ?: parsed.options["--top-k"])?.toInt() ?: 4,
        relevanceThreshold = parsed.options["--relevance-threshold"]?.toDouble() ?: 0.45,
        queryRewrite = parsed.options["--query-rewrite"]?.let(::parseBooleanFlag) ?: true,
    )
}

private fun RagRuntime.activeRetrievalConfig(): RetrievalConfig =
    when (retrievalMode) {
        RetrievalMode.BASELINE -> baselineRetrievalConfig()
        RetrievalMode.IMPROVED -> improvedRetrievalConfig()
    }

private fun RagRuntime.baselineRetrievalConfig(): RetrievalConfig =
    RetrievalConfig(
        mode = RetrievalMode.BASELINE,
        topKBefore = topKAfter,
        topKAfter = topKAfter,
        relevanceThreshold = 0.0,
        enableQueryRewrite = false,
    )

private fun RagRuntime.improvedRetrievalConfig(): RetrievalConfig =
    RetrievalConfig(
        mode = RetrievalMode.IMPROVED,
        topKBefore = topKBefore,
        topKAfter = topKAfter,
        relevanceThreshold = relevanceThreshold,
        enableQueryRewrite = queryRewrite,
    )

private fun parseArgs(args: List<String>): ParsedArgs {
    val options = linkedMapOf<String, String>()
    val flags = linkedSetOf<String>()
    val positionals = mutableListOf<String>()
    var index = 0
    while (index < args.size) {
        val token = args[index]
        when {
            token == "--rag" || token == "--no-rag" -> {
                flags += token
                index += 1
            }
            token.startsWith("--") -> {
                val value = args.getOrNull(index + 1)
                    ?: error("Missing value for option $token")
                require(!value.startsWith("--")) { "Missing value for option $token" }
                options[token] = value
                index += 2
            }
            else -> {
                positionals += token
                index += 1
            }
        }
    }
    return ParsedArgs(options = options, flags = flags, positionals = positionals)
}

private fun parseBooleanFlag(value: String): Boolean =
    when (value.lowercase()) {
        "1", "true", "yes", "on" -> true
        "0", "false", "no", "off" -> false
        else -> error("Unsupported boolean value `$value`. Use on/off, true/false, yes/no or 1/0.")
    }

private fun printUsage() {
    println("Usage:")
    println("  ./gradlew run")
    println("  ./gradlew run --args='index [sourceRoot] [outputDir]'")
    println("  ./gradlew run --args='ask --rag --question \"What architecture layers does Now in Android use?\"'")
    println("  ./gradlew run --args='ask --no-rag --question \"What architecture layers does Now in Android use?\"'")
    println("  ./gradlew run --args='compare --question \"How is data synchronization implemented in the project?\"'")
    println("  ./gradlew run --args='evaluate'")
    println()
    println("Shared RAG options:")
    println("  --output-dir <dir>")
    println("  --sqlite-path <path>")
    println("  --ollama-url <url>")
    println("  --llm-model <model>")
    println("  --chat-timeout-minutes <n>")
    println("  --strategy <FIXED_SIZE|STRUCTURE_AWARE|PARAGRAPH_AWARE>")
    println("  --retrieval-mode <BASELINE|IMPROVED>")
    println("  --top-k <n>")
    println("  --top-k-before <n>")
    println("  --top-k-after <n>")
    println("  --relevance-threshold <0..1>")
    println("  --query-rewrite <on|off>")
    println("  --control-questions <path>")
}

private fun requestClarification(
    input: BufferedReader,
    prompt: String?,
    label: String,
    attempt: Int,
): String? {
    val effectivePrompt = prompt?.trim().takeUnless { it.isNullOrBlank() }
        ?: "Уточните вопрос."
    println(effectivePrompt)
    print("$label #$attempt> ")
    System.out.flush()
    return input.readLine()
}
