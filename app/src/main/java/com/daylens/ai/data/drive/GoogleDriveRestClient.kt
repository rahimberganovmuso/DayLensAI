package com.daylens.ai.data.drive

import com.daylens.ai.data.local.DriveFolderCacheEntity
import com.daylens.ai.data.local.SyncQueueDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException

/**
 * Lightweight Google Drive REST API v3 client using OkHttp.
 * Supports cached folder hierarchy creation and deduplicated in-place media PATCH updates.
 */
class GoogleDriveRestClient(
    private val httpClient: OkHttpClient,
    private val syncQueueDao: SyncQueueDao
) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * Resolves or creates every folder segment in [folderPath] and caches each prefix in Room.
     * Cached folder IDs are verified and invalidated automatically on HTTP 404 or trashed status.
     */
    suspend fun ensureFolderHierarchy(
        accessToken: String,
        folderPath: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val segments = DrivePathBuilder.splitFolderSegments(folderPath)
            if (segments.isEmpty()) return@runCatching ROOT_PARENT_ID

            var parentId = ROOT_PARENT_ID
            val prefixParts = mutableListOf<String>()

            for (segment in segments) {
                prefixParts.add(segment)
                val prefixPath = prefixParts.joinToString("/")

                val cached = syncQueueDao.getCachedFolder(prefixPath)
                if (cached != null && cached.driveFolderId.isNotBlank()) {
                    val stillValid = verifyFolderExists(accessToken, cached.driveFolderId)
                    if (stillValid) {
                        parentId = cached.driveFolderId
                        continue
                    }
                }

                val existingFolderId = findFolderInParent(accessToken, segment, parentId)
                val resolvedFolderId = existingFolderId ?: createFolder(accessToken, segment, parentId)

                syncQueueDao.cacheFolder(
                    DriveFolderCacheEntity(
                        folderPath = prefixPath,
                        driveFolderId = resolvedFolderId,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
                parentId = resolvedFolderId
            }

            parentId
        }
    }

    /**
     * Uploads [localFile] into [folderId] as [remoteFileName] without creating duplicate files.
     * - If [existingFileId] is provided (and still exists), updates it via media PATCH.
     * - Otherwise searches [folderId] for an exact non-trashed file name match and patches it.
     * - Falls back to multipart POST creation when no existing file is found.
     */
    suspend fun upsertFile(
        accessToken: String,
        localFile: File,
        mimeType: String,
        folderId: String,
        remoteFileName: String,
        existingFileId: String?
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (!localFile.exists() || !localFile.isFile) {
                throw IOException("Local file does not exist: ${localFile.absolutePath}")
            }

            if (!existingFileId.isNullOrBlank()) {
                try {
                    return@runCatching patchFileMedia(accessToken, existingFileId, localFile, mimeType)
                } catch (e: DriveHttpException) {
                    if (e.statusCode != HTTP_NOT_FOUND) throw e
                }
            }

            val existingByNameId = findFileInFolder(accessToken, remoteFileName, folderId)
            if (!existingByNameId.isNullOrBlank()) {
                try {
                    return@runCatching patchFileMedia(accessToken, existingByNameId, localFile, mimeType)
                } catch (e: DriveHttpException) {
                    if (e.statusCode != HTTP_NOT_FOUND) throw e
                }
            }

            createFileMultipart(accessToken, localFile, mimeType, folderId, remoteFileName)
        }
    }

    private fun verifyFolderExists(accessToken: String, folderId: String): Boolean {
        val url = FILES_API_URL.toHttpUrl().newBuilder()
            .addPathSegment(folderId)
            .addQueryParameter("fields", "id,mimeType,trashed")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (response.code == HTTP_NOT_FOUND) return false
            val body = response.body.string()
            if (!response.isSuccessful) {
                throw DriveHttpException(response.code, "Drive folder check failed (${response.code}): ${body.take(200)}")
            }
            val dto = json.decodeFromString<DriveFileDto>(body)
            return dto.id.isNotBlank() && !dto.trashed && dto.mimeType == FOLDER_MIME_TYPE
        }
    }

    private fun findFolderInParent(accessToken: String, folderName: String, parentId: String): String? {
        val query = "mimeType='$FOLDER_MIME_TYPE' and " +
            "name='${escapeQueryLiteral(folderName)}' and " +
            "'${escapeQueryLiteral(parentId)}' in parents and trashed=false"
        val url = FILES_API_URL.toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("fields", "files(id,name,mimeType,trashed)")
            .addQueryParameter("spaces", "drive")
            .addQueryParameter("pageSize", "10")
            .build()

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                throw DriveHttpException(response.code, "Drive folder lookup failed (${response.code}): ${body.take(200)}")
            }
            val list = json.decodeFromString<DriveFileListDto>(body)
            return list.files.firstOrNull { !it.trashed && it.name == folderName && it.id.isNotBlank() }?.id
        }
    }

    private fun createFolder(accessToken: String, folderName: String, parentId: String): String {
        val url = FILES_API_URL.toHttpUrl().newBuilder()
            .addQueryParameter("fields", "id")
            .build()
        val payload = json.encodeToString(
            CreateFolderRequest(
                name = folderName,
                mimeType = FOLDER_MIME_TYPE,
                parents = listOf(parentId)
            )
        )
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                throw DriveHttpException(response.code, "Drive folder creation failed (${response.code}): ${body.take(200)}")
            }
            val created = json.decodeFromString<DriveFileDto>(body)
            if (created.id.isBlank()) {
                throw IOException("Drive API did not return an ID for created folder '$folderName'.")
            }
            return created.id
        }
    }

    private fun findFileInFolder(accessToken: String, fileName: String, folderId: String): String? {
        val query = "name='${escapeQueryLiteral(fileName)}' and " +
            "'${escapeQueryLiteral(folderId)}' in parents and trashed=false"
        val url = FILES_API_URL.toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("fields", "files(id,name,mimeType,trashed)")
            .addQueryParameter("spaces", "drive")
            .addQueryParameter("pageSize", "10")
            .build()

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                throw DriveHttpException(response.code, "Drive file search failed (${response.code}): ${body.take(200)}")
            }
            val list = json.decodeFromString<DriveFileListDto>(body)
            return list.files.firstOrNull { !it.trashed && it.name == fileName && it.id.isNotBlank() }?.id
        }
    }

    private fun patchFileMedia(
        accessToken: String,
        fileId: String,
        localFile: File,
        mimeType: String
    ): String {
        val url = UPLOAD_API_URL.toHttpUrl().newBuilder()
            .addPathSegment(fileId)
            .addQueryParameter("uploadType", "media")
            .addQueryParameter("fields", "id")
            .build()
        val mediaType = mimeType.toMediaTypeOrNull() ?: OCTET_STREAM_MEDIA_TYPE
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .patch(localFile.asRequestBody(mediaType))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                throw DriveHttpException(response.code, "Drive media PATCH failed (${response.code}): ${body.take(200)}")
            }
            val dto = runCatching { json.decodeFromString<DriveFileDto>(body) }.getOrNull()
            return dto?.id?.takeIf { it.isNotBlank() } ?: fileId
        }
    }

    private fun createFileMultipart(
        accessToken: String,
        localFile: File,
        mimeType: String,
        folderId: String,
        remoteFileName: String
    ): String {
        val url = UPLOAD_API_URL.toHttpUrl().newBuilder()
            .addQueryParameter("uploadType", "multipart")
            .addQueryParameter("fields", "id")
            .build()

        val metadataJson = json.encodeToString(
            CreateFileMetadata(
                name = remoteFileName,
                parents = listOf(folderId)
            )
        )
        val fileMediaType = mimeType.toMediaTypeOrNull() ?: OCTET_STREAM_MEDIA_TYPE
        val multipartBody = MultipartBody.Builder()
            .setType(MULTIPART_RELATED_TYPE)
            .addPart(metadataJson.toRequestBody(JSON_MEDIA_TYPE))
            .addPart(localFile.asRequestBody(fileMediaType))
            .build()

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .post(multipartBody)
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                throw DriveHttpException(response.code, "Drive multipart upload failed (${response.code}): ${body.take(200)}")
            }
            val dto = json.decodeFromString<DriveFileDto>(body)
            if (dto.id.isBlank()) {
                throw IOException("Drive API did not return an ID for uploaded file '$remoteFileName'.")
            }
            return dto.id
        }
    }

    private fun escapeQueryLiteral(value: String): String =
        value.replace("\\", "\\\\").replace("'", "\\'")

    @Serializable
    private data class DriveFileDto(
        val id: String = "",
        val name: String = "",
        val mimeType: String = "",
        val trashed: Boolean = false
    )

    @Serializable
    private data class DriveFileListDto(
        val files: List<DriveFileDto> = emptyList()
    )

    @Serializable
    private data class CreateFolderRequest(
        val name: String,
        val mimeType: String = FOLDER_MIME_TYPE,
        val parents: List<String> = emptyList()
    )

    @Serializable
    private data class CreateFileMetadata(
        val name: String,
        val parents: List<String> = emptyList()
    )

    private class DriveHttpException(val statusCode: Int, message: String) : IOException(message)

    companion object {
        private const val FILES_API_URL = "https://www.googleapis.com/drive/v3/files"
        private const val UPLOAD_API_URL = "https://www.googleapis.com/upload/drive/v3/files"
        private const val FOLDER_MIME_TYPE = "application/vnd.google-apps.folder"
        private const val ROOT_PARENT_ID = "root"
        private const val HTTP_NOT_FOUND = 404

        private val JSON_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()
        private val OCTET_STREAM_MEDIA_TYPE = "application/octet-stream".toMediaType()
        private val MULTIPART_RELATED_TYPE = "multipart/related".toMediaType()
    }
}
