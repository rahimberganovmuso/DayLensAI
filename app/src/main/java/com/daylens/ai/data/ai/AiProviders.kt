package com.daylens.ai.data.ai

import com.daylens.ai.data.local.SettingsRepository
import com.daylens.ai.domain.model.AiProviderType
import com.daylens.ai.security.KeystoreSecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

interface AiProvider {
    val providerName: String
    fun isConfigured(): Boolean
    suspend fun complete(
        systemPrompt: String,
        userPrompt: String,
        expectJson: Boolean = false
    ): Result<String>
}

private fun extractApiErrorMessage(rawBody: String, httpCode: Int, providerLabel: String): String {
    val parsedMsg = runCatching {
        val obj = Json.parseToJsonElement(rawBody).jsonObject
        obj["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content
            ?: obj["message"]?.jsonPrimitive?.content
    }.getOrNull()

    return if (!parsedMsg.isNullOrBlank()) {
        "$providerLabel HTTP $httpCode: $parsedMsg"
    } else {
        "$providerLabel HTTP $httpCode: ${rawBody.take(180).ifBlank { "Request rejected" }}"
    }
}

class GeminiRestProvider(
    private val httpClient: OkHttpClient,
    private val modelProvider: suspend () -> String,
    private val apiKeyProvider: () -> String
) : AiProvider {

    override val providerName: String = "Gemini"

    override fun isConfigured(): Boolean = apiKeyProvider().isNotBlank()

    override suspend fun complete(
        systemPrompt: String,
        userPrompt: String,
        expectJson: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Gemini API key is not set in Settings"))
        }
        if (apiKey.startsWith("sk-", ignoreCase = true)) {
            return@withContext Result.failure(
                IllegalArgumentException("Key starts with 'sk-' (OpenAI/OpenRouter/DeepSeek key), but Google Gemini is selected. Switch provider to OpenAI-Compatible REST or enter a Gemini 'AIza...' key.")
            )
        }

        val primaryModel = modelProvider().trim().ifBlank { "gemini-2.5-flash" }
        val modelsToTry = listOf(primaryModel, "gemini-2.5-flash", "gemini-2.0-flash", "gemini-1.5-flash").distinct()

        var lastFailure: Throwable? = null
        for ((index, model) in modelsToTry.withIndex()) {
            val attempt = callGeminiModel(apiKey, model, systemPrompt, userPrompt, expectJson)
            if (attempt.isSuccess) return@withContext attempt
            val err = attempt.exceptionOrNull()
            lastFailure = err
            // Only try fallback model if primary model returned HTTP 404 (model name unavailable for key tier)
            val msg = err?.message.orEmpty()
            if (!(index == 0 && msg.contains("HTTP 404"))) {
                break
            }
        }
        Result.failure(lastFailure ?: IllegalStateException("Gemini request failed"))
    }

    private fun callGeminiModel(
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        expectJson: Boolean
    ): Result<String> = runCatching {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        val bodyJson = buildJsonObject {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", systemPrompt) })
                })
            })
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", userPrompt) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", if (expectJson) 0.2 else 0.5)
                if (expectJson) {
                    put("responseMimeType", "application/json")
                }
            })
        }.toString()

        val req = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Content-Type", "application/json")
            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val respText = resp.body.string()
            if (!resp.isSuccessful) {
                throw IllegalStateException(extractApiErrorMessage(respText, resp.code, "Gemini ($model)"))
            }
            val root = Json.parseToJsonElement(respText).jsonObject
            val candidates: JsonArray = root["candidates"]?.jsonArray
                ?: throw IllegalStateException("Gemini returned no candidates")
            val firstContent = candidates.firstOrNull()?.jsonObject?.get("content")?.jsonObject
            val parts = firstContent?.get("parts")?.jsonArray
            parts?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content
                ?: throw IllegalStateException("Gemini response had empty text")
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

class OpenAiCompatibleProvider(
    private val httpClient: OkHttpClient,
    private val baseUrlProvider: suspend () -> String,
    private val modelProvider: suspend () -> String,
    private val apiKeyProvider: () -> String
) : AiProvider {

    override val providerName: String = "OpenAI-Compatible"

    override fun isConfigured(): Boolean = apiKeyProvider().isNotBlank()

    override suspend fun complete(
        systemPrompt: String,
        userPrompt: String,
        expectJson: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        val baseUrl = baseUrlProvider().trim().trimEnd('/').ifBlank { "https://api.openai.com/v1" }
        val isLocalEndpoint = baseUrl.contains("localhost") ||
            baseUrl.contains("127.0.0.1") ||
            baseUrl.contains("10.0.2.2") ||
            baseUrl.contains("192.168.")
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isBlank() && !isLocalEndpoint) {
            return@withContext Result.failure(IllegalStateException("OpenAI-compatible API key is not set in Settings"))
        }
        if (apiKey.startsWith("AIza") && baseUrl.contains("api.openai.com")) {
            return@withContext Result.failure(
                IllegalArgumentException("Key starts with 'AIza...' (Google Gemini key), but OpenAI endpoint is selected. Switch provider to Google Gemini API.")
            )
        }

        val model = modelProvider().trim().ifBlank { "gpt-5.4-mini" }
        val url = if (baseUrl.endsWith("/chat/completions")) baseUrl else "$baseUrl/chat/completions"

        val bodyJson = buildJsonObject {
            put("model", model)
            // GPT-5 family models reject custom temperature values; rely on model default instead
            if (!model.startsWith("gpt-5", ignoreCase = true)) {
                put("temperature", if (expectJson) 0.2 else 0.5)
            }
            if (expectJson) {
                put("response_format", buildJsonObject {
                    put("type", "json_object")
                })
            }
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                })
                add(buildJsonObject {
                    put("role", "user")
                    put("content", userPrompt)
                })
            })
        }.toString()

        runCatching {
            val builder = Request.Builder()
                .url(url)
                .addHeader("Content-Type", "application/json")
                .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
            if (apiKey.isNotBlank()) {
                builder.addHeader("Authorization", "Bearer $apiKey")
            }

            httpClient.newCall(builder.build()).execute().use { resp ->
                val respText = resp.body.string()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(extractApiErrorMessage(respText, resp.code, "OpenAI ($model)"))
                }
                val root: JsonObject = Json.parseToJsonElement(respText).jsonObject
                val choices = root["choices"]?.jsonArray
                    ?: throw IllegalStateException("OpenAI response had no choices")
                val msg = choices.firstOrNull()?.jsonObject?.get("message")?.jsonObject
                (msg?.get("content") as? JsonPrimitive)?.content
                    ?: throw IllegalStateException("OpenAI response had empty content")
            }
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

data class ApiVerificationResult(
    val isValid: Boolean,
    val message: String,
    val latencyMs: Long = 0L
)

class AiProviderRouter(
    private val settingsRepository: SettingsRepository,
    secretStore: KeystoreSecretStore,
    httpClient: OkHttpClient
) {
    private val gemini = GeminiRestProvider(
        httpClient = httpClient,
        modelProvider = { settingsRepository.current().geminiModel },
        apiKeyProvider = { secretStore.getGeminiApiKey() }
    )

    private val openAi = OpenAiCompatibleProvider(
        httpClient = httpClient,
        baseUrlProvider = { settingsRepository.current().openAiBaseUrl },
        modelProvider = { settingsRepository.current().openAiModel },
        apiKeyProvider = { secretStore.getOpenAiApiKey() }
    )

    suspend fun activeProvider(): AiProvider {
        return when (settingsRepository.current().aiProviderType) {
            AiProviderType.GEMINI -> gemini
            AiProviderType.OPENAI_COMPATIBLE -> openAi
        }
    }

    /**
     * Performs a real live network check against the selected AI provider & stored API key.
     */
    suspend fun verifyActiveProviderConnection(): ApiVerificationResult {
        val settings = settingsRepository.current()
        val provider = activeProvider()
        val modelLabel = when (settings.aiProviderType) {
            AiProviderType.GEMINI -> settings.geminiModel
            AiProviderType.OPENAI_COMPATIBLE -> settings.openAiModel
        }
        val startMs = System.currentTimeMillis()
        val res = provider.complete(
            systemPrompt = "You are a connectivity check. Reply with the single word OK.",
            userPrompt = "Ping",
            expectJson = false
        )
        val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        return res.fold(
            onSuccess = {
                ApiVerificationResult(
                    isValid = true,
                    message = "Verified & active (${provider.providerName} · $modelLabel · ${elapsed}ms)",
                    latencyMs = elapsed
                )
            },
            onFailure = { err ->
                ApiVerificationResult(
                    isValid = false,
                    message = err.message ?: "Connection failed (${err.javaClass.simpleName})",
                    latencyMs = elapsed
                )
            }
        )
    }

    suspend fun <T> completeValidatedJson(
        systemPrompt: String,
        userPrompt: String,
        serializer: KSerializer<T>,
        validator: (T) -> Unit = {}
    ): Result<T> {
        val provider = activeProvider()
        val firstAttempt = provider.complete(systemPrompt, userPrompt, expectJson = true)
        if (firstAttempt.isFailure) {
            return Result.failure(firstAttempt.exceptionOrNull() ?: IllegalStateException("AI request failed"))
        }

        val rawFirst = firstAttempt.getOrThrow()
        val parsedFirst = AiJsonParser.decodeStrictOrError(rawFirst, serializer)
            .mapCatching {
                validator(it)
                it
            }
        if (parsedFirst.isSuccess) return parsedFirst

        val errorMsg = parsedFirst.exceptionOrNull()?.message ?: "Invalid JSON format"
        val repairPrompt = """
            Your previous output failed strict JSON validation ($errorMsg).
            Return ONLY a valid JSON object matching the requested schema, with no markdown prose.
            Original request:
            $userPrompt
            Invalid output to fix:
            ${rawFirst.take(1500)}
        """.trimIndent()

        val retryAttempt = provider.complete(systemPrompt, repairPrompt, expectJson = true)
        if (retryAttempt.isFailure) {
            return Result.failure(retryAttempt.exceptionOrNull() ?: IllegalStateException("AI retry failed"))
        }
        return AiJsonParser.decodeStrictOrError(retryAttempt.getOrThrow(), serializer)
            .mapCatching {
                validator(it)
                it
            }
    }
}
