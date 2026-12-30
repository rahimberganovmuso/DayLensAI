package com.daylens.ai.data.drive

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.daylens.ai.data.local.SettingsRepository
import com.daylens.ai.security.KeystoreSecretStore
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Interactive authorization result returned when starting a Google Drive connect flow.
 */
sealed interface DriveAuthOutcome {
    data class Authorized(val accessToken: String, val accountEmail: String) : DriveAuthOutcome
    data class NeedsResolution(val pendingIntent: PendingIntent) : DriveAuthOutcome
    data class Error(val message: String) : DriveAuthOutcome
}

/**
 * Manages Google Play Services Identity OAuth authorization with least-privilege `drive.file` scope.
 * No OAuth client secrets are stored in code; access tokens are cached only in AndroidKeyStore-backed
 * [KeystoreSecretStore].
 */
class GoogleDriveAuthManager(
    private val context: Context,
    private val secretStore: KeystoreSecretStore,
    private val settingsRepository: SettingsRepository
) {

    private val authorizationClient = Identity.getAuthorizationClient(context.applicationContext)
    private val json = Json { ignoreUnknownKeys = true }
    private val accountInfoClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private fun buildAuthorizationRequest(): AuthorizationRequest {
        return AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DRIVE_FILE_SCOPE)))
            .build()
    }

    /**
     * Initiates authorization via Google Play Services Identity.
     * If user consent is required, returns [DriveAuthOutcome.NeedsResolution] with a [PendingIntent]
     * to be launched with `ActivityResultContracts.StartIntentSenderForResult`.
     */
    suspend fun beginAuthorization(): DriveAuthOutcome {
        return try {
            val result = authorizationClient.authorize(buildAuthorizationRequest()).await()
            if (result.hasResolution()) {
                val pendingIntent = result.pendingIntent
                if (pendingIntent != null) {
                    DriveAuthOutcome.NeedsResolution(pendingIntent)
                } else {
                    DriveAuthOutcome.Error("Google Identity requested resolution without a PendingIntent.")
                }
            } else {
                val accessToken = result.accessToken?.takeIf { it.isNotBlank() }
                    ?: return DriveAuthOutcome.Error("Google Identity returned an empty access token.")
                val email = persistAuthorizedSession(accessToken)
                DriveAuthOutcome.Authorized(accessToken = accessToken, accountEmail = email)
            }
        } catch (e: Exception) {
            DriveAuthOutcome.Error(e.message ?: "Google Drive authorization failed.")
        }
    }

    /**
     * Extracts the OAuth access token from the Intent returned by `StartIntentSenderForResult`,
     * caches it encrypted for 50 minutes, and marks the Drive account connected in settings.
     */
    suspend fun handleAuthorizationIntent(data: Intent?): Result<String> {
        return runCatching {
            if (data == null) {
                throw IllegalArgumentException("Google Drive authorization was canceled.")
            }
            val result = authorizationClient.getAuthorizationResultFromIntent(data)
            val accessToken = result.accessToken?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("No OAuth access token returned by Google Identity.")
            persistAuthorizedSession(accessToken)
        }
    }

    /**
     * Returns a valid cached access token, or attempts a silent background authorization
     * when Google Play Services does not require interactive resolution.
     */
    suspend fun getFreshAccessToken(): Result<String> {
        secretStore.getValidDriveAccessToken()?.let { cached ->
            return Result.success(cached)
        }
        return runCatching {
            val result = authorizationClient.authorize(buildAuthorizationRequest()).await()
            if (result.hasResolution()) {
                throw IllegalStateException("Google Drive authorization required. Please reconnect in Settings.")
            }
            val accessToken = result.accessToken?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Silent Google Drive authorization returned no access token.")
            secretStore.setDriveAccessToken(
                token = accessToken,
                expiryEpochMs = System.currentTimeMillis() + TOKEN_CACHE_TTL_MS
            )
            accessToken
        }
    }

    /**
     * Clears the locally cached encrypted Drive access token and marks Drive disconnected.
     */
    suspend fun disconnect() {
        secretStore.clearDriveToken()
        settingsRepository.updateDriveAccount(email = "", autoSync = false)
    }

    private suspend fun persistAuthorizedSession(accessToken: String): String {
        secretStore.setDriveAccessToken(
            token = accessToken,
            expiryEpochMs = System.currentTimeMillis() + TOKEN_CACHE_TTL_MS
        )
        val current = settingsRepository.current()
        val fetchedEmail = fetchDriveAccountEmail(accessToken)
        val accountLabel = fetchedEmail
            ?: current.driveConnectedEmail.takeIf { it.isNotBlank() }
            ?: FALLBACK_ACCOUNT_LABEL
        val autoSync = if (current.driveConnectedEmail.isBlank()) true else current.driveAutoSyncEnabled
        settingsRepository.updateDriveAccount(email = accountLabel, autoSync = autoSync)
        return accountLabel
    }

    private suspend fun fetchDriveAccountEmail(accessToken: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(DRIVE_ABOUT_ENDPOINT)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            accountInfoClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                val bodyText = response.body.string()
                val root = json.parseToJsonElement(bodyText).jsonObject
                root["user"]?.jsonObject?.get("emailAddress")?.jsonPrimitive?.content
                    ?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    companion object {
        const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
        private const val TOKEN_CACHE_TTL_MS = 50 * 60_000L
        private const val DRIVE_ABOUT_ENDPOINT =
            "https://www.googleapis.com/drive/v3/about?fields=user(emailAddress,displayName)"
        private const val FALLBACK_ACCOUNT_LABEL = "Connected (drive.file)"
    }
}
