package org.example.config

import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

private const val DEFAULT_OPENAI_MODEL = "gpt-4o"
private const val DEFAULT_OPENAI_BASE_URL = "https://api.openai.com/v1"

data class OpenAiConfig(
    val apiKey: String,
    val baseUrl: String,
    val model: String,
)

fun loadOpenAiConfig(
    options: Map<String, String>,
    projectDir: Path = Path.of("."),
): OpenAiConfig {
    val properties = loadLocalProperties(projectDir.resolve("local.properties"))
    return OpenAiConfig(
        apiKey = options["--openai-api-key"]
            ?.takeIf(String::isNotBlank)
            ?: System.getenv("OPENAI_API_KEY")
                ?.takeIf(String::isNotBlank)
            ?: properties.findFirstNonBlank("openai.api.key", "openai.apiKey")
            ?: error(
                "OpenAI API key is missing. Set --openai-api-key, OPENAI_API_KEY or openai.api.key in local.properties.",
            ),
        baseUrl = options["--openai-base-url"]
            ?.takeIf(String::isNotBlank)
            ?: System.getenv("OPENAI_BASE_URL")
                ?.takeIf(String::isNotBlank)
            ?: properties.findFirstNonBlank("openai.baseUrl")
            ?: DEFAULT_OPENAI_BASE_URL,
        model = options["--openai-model"]
            ?.takeIf(String::isNotBlank)
            ?: System.getenv("OPENAI_MODEL")
                ?.takeIf(String::isNotBlank)
            ?: properties.findFirstNonBlank("openai.model")
            ?: DEFAULT_OPENAI_MODEL,
    )
}

private fun loadLocalProperties(path: Path): Properties {
    val properties = Properties()
    if (!Files.exists(path)) {
        return properties
    }
    path.toFile().inputStream().use(properties::load)
    return properties
}

private fun Properties.findFirstNonBlank(vararg keys: String): String? =
    keys.asSequence()
        .mapNotNull(::getProperty)
        .map(String::trim)
        .firstOrNull(String::isNotBlank)
