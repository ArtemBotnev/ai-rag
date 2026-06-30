package org.example.rag.inference

import java.io.IOException
import java.net.ConnectException
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

internal fun HttpClient.sendToOllama(
    baseUrl: String,
    request: HttpRequest,
    operation: String,
): HttpResponse<String> =
    try {
        send(request, HttpResponse.BodyHandlers.ofString())
    } catch (exception: ConnectException) {
        throw IllegalStateException(
            "Cannot connect to Ollama at $baseUrl while $operation. " +
                "Start Ollama and make sure the server is reachable, for example with `ollama serve`.",
            exception,
        )
    } catch (exception: IOException) {
        throw IllegalStateException(
            "I/O error while $operation against Ollama at $baseUrl: ${exception.message}",
            exception,
        )
    } catch (exception: InterruptedException) {
        Thread.currentThread().interrupt()
        throw IllegalStateException(
            "Interrupted while $operation against Ollama at $baseUrl.",
            exception,
        )
    }
