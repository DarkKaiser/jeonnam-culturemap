package com.darkkaiser.jeonnamculturemap.data.sync

import android.content.Context
import com.darkkaiser.jeonnamculturemap.data.local.dao.StoreDao
import com.darkkaiser.jeonnamculturemap.data.local.entity.StoreEntity
import com.darkkaiser.jeonnamculturemap.domain.model.PolicyInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import kotlin.coroutines.coroutineContext

interface LocalStoreWriter {
    suspend fun countAll(): Int
    suspend fun replaceAllStores(stores: List<StoreEntity>)
}

class RoomLocalStoreWriter @Inject constructor(
    private val storeDao: StoreDao,
) : LocalStoreWriter {
    override suspend fun countAll(): Int = storeDao.countAll()
    override suspend fun replaceAllStores(stores: List<StoreEntity>) =
        storeDao.replaceAllStores(stores)
}

interface SeedJsonProvider {
    suspend fun readSeedJson(): String
}

class AssetSeedJsonProvider @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : SeedJsonProvider {
    override suspend fun readSeedJson(): String = withContext(Dispatchers.IO) {
        context.assets.open("seed_stores.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
    }
}

class StoreSyncManager(
    private val localWriter: LocalStoreWriter,
    private val metadataStore: SyncMetadataStore,
    private val seedProvider: SeedJsonProvider,
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    private val manifestUrl: String,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxBundleBytes: Long = DEFAULT_MAX_BUNDLE_BYTES,
    private val maxManifestBytes: Long = DEFAULT_MAX_MANIFEST_BYTES,
    private val maxUncompressedBytes: Long = DEFAULT_MAX_UNCOMPRESSED_BYTES,
    private val tempDir: File? = null,
) {
    private val syncMutex = Mutex()

    val syncMetadata: Flow<SyncMetadata>
        get() = metadataStore.metadataFlow

    val policyInfo: Flow<PolicyInfo>
        get() = metadataStore.policyInfoFlow

    suspend fun ensureSeedLoaded(
        onProgress: (SyncProgress) -> Unit = {},
    ): SyncResult = syncMutex.withLock {
        withContext(ioDispatcher) {
            onProgress(SyncProgress(SyncStage.PREPARING, 0.05f, "로컬 데이터를 확인하는 중..."))
            if (localWriter.countAll() > 0) {
                return@withContext SyncResult.UpToDate(metadataStore.readMetadata().version)
            }
            return@withContext try {
                onProgress(SyncProgress(SyncStage.SEEDING, 0.12f, "기본 사용처 데이터를 불러오는 중..."))
                val rawJson = seedProvider.readSeedJson()
                val dtos = json.decodeFromString<List<StoreJsonDto>>(rawJson)
                val entities = dtos.map { it.toEntity() }
                localWriter.replaceAllStores(entities)
                val geocodedCount = entities.count { it.latitude != null && it.longitude != null }
                metadataStore.updateMetadata(
                    SyncMetadata(
                        version = SEED_VERSION,
                        lastSyncedAtMillis = clock(),
                        dataSource = "SEED",
                        totalCount = entities.size,
                        geocodedCount = geocodedCount,
                    ),
                )
                SyncResult.SeedLoaded(entities.size)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SyncResult.Failed("초기 시드 데이터 로드 실패: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    suspend fun syncFromRemote(
        force: Boolean = false,
        onProgress: (SyncProgress) -> Unit = {},
    ): SyncResult = syncMutex.withLock {
        withContext(ioDispatcher) {
            val trimmedUrl = manifestUrl.trim()
            if (trimmedUrl.isEmpty()) {
                onProgress(SyncProgress(SyncStage.COMPLETED, 1f, "내장 데이터로 시작합니다"))
                return@withContext SyncResult.SkippedNotConfigured
            }
            val manifestHttpUrl = trimmedUrl.toHttpUrlOrNull()
                ?: return@withContext SyncResult.Failed("유효하지 않은 동기화 URL 형식입니다.")

            val tempFiles = mutableListOf<File>()
            return@withContext try {
                val currentMeta = metadataStore.readMetadata()
                val hasLocalData = localWriter.countAll() > 0
                onProgress(SyncProgress(SyncStage.CHECKING_MANIFEST, 0.22f, "서버에서 최신 사용처 확인 중..."))

                val initialFetch = fetchManifest(
                    manifestHttpUrl = manifestHttpUrl,
                    ifNoneMatch = if (!force && hasLocalData) currentMeta.manifestEtag else "",
                )
                when (initialFetch) {
                    is ManifestFetchResult.NotModified -> {
                        metadataStore.updateMetadata(
                            currentMeta.copy(
                                lastSyncedAtMillis = clock(),
                                manifestEtag = initialFetch.etag.ifBlank { currentMeta.manifestEtag },
                            ),
                        )
                        onProgress(SyncProgress(SyncStage.COMPLETED, 1f, "최신 사용처 데이터가 준비되었습니다"))
                        return@withContext SyncResult.UpToDate(currentMeta.version)
                    }
                    is ManifestFetchResult.Failure -> return@withContext SyncResult.Failed(initialFetch.message)
                    is ManifestFetchResult.Success -> Unit
                }

                val manifest = initialFetch.manifest
                val responseEtag = initialFetch.etag
                manifest.policyInfo?.let { metadataStore.updatePolicyInfo(it) }

                if (manifest.schemaVersion !in 1..SUPPORTED_SCHEMA_VERSION) {
                    return@withContext SyncResult.Failed("지원하지 않는 스키마 버전(v${manifest.schemaVersion})입니다.")
                }
                if (!force && currentMeta.version == manifest.version && hasLocalData) {
                    metadataStore.updateMetadata(
                        currentMeta.copy(
                            lastSyncedAtMillis = clock(),
                            manifestEtag = responseEtag.ifBlank { currentMeta.manifestEtag },
                        ),
                    )
                    onProgress(SyncProgress(SyncStage.COMPLETED, 1f, "최신 사용처 데이터가 준비되었습니다"))
                    return@withContext SyncResult.UpToDate(manifest.version)
                }

                val expectedSha = manifest.sha256.trim()
                if (expectedSha.isEmpty()) {
                    return@withContext SyncResult.Failed("메타데이터에 무결성 해시(SHA-256)가 누락되었습니다.")
                }

                onProgress(SyncProgress(SyncStage.DOWNLOADING, 0.30f, "사용처 데이터를 다운로드하는 중..."))
                val bundle = downloadBundleToFile(manifestHttpUrl, manifest.dataFile) { readBytes, totalBytes ->
                    val ratio = if (totalBytes > 0) (readBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0.5f
                    onProgress(
                        SyncProgress(
                            stage = SyncStage.DOWNLOADING,
                            progress = 0.25f + ratio * 0.60f,
                            message = if (totalBytes > 0) "다운로드 중... (${(ratio * 100).toInt()}%)" else "다운로드 중...",
                            isIndeterminate = totalBytes <= 0,
                        ),
                    )
                }.getOrElse { return@withContext SyncResult.Failed(it.message ?: "데이터 번들 다운로드 실패") }
                tempFiles += bundle.file

                onProgress(SyncProgress(SyncStage.VERIFYING, 0.88f, "데이터 무결성 검증 중..."))
                if (!bundle.sha256.equals(expectedSha, ignoreCase = true)) {
                    return@withContext SyncResult.Failed("데이터 무결성(SHA-256) 검증에 실패했습니다.")
                }

                val dtos = FileInputStream(bundle.file).use { fis ->
                    GZIPInputStream(fis).use { gz ->
                        BoundedInputStream(gz, maxUncompressedBytes).use { bounded ->
                            json.decodeFromStream<List<StoreJsonDto>>(bounded)
                        }
                    }
                }
                if (dtos.isEmpty()) {
                    return@withContext SyncResult.Failed("수신된 사용처 데이터가 비어 있어 기존 데이터를 유지합니다.")
                }

                onProgress(SyncProgress(SyncStage.SAVING, 0.94f, "사용처 ${dtos.size}곳 저장 중..."))
                val entities = dtos.map { it.toEntity() }
                localWriter.replaceAllStores(entities)
                val geocodedCount = entities.count { it.latitude != null && it.longitude != null }

                metadataStore.updateMetadata(
                    SyncMetadata(
                        version = manifest.version,
                        lastSyncedAtMillis = clock(),
                        dataSource = "REMOTE",
                        totalCount = entities.size,
                        geocodedCount = geocodedCount,
                        manifestEtag = responseEtag,
                    ),
                )
                onProgress(SyncProgress(SyncStage.COMPLETED, 1f, "최신 사용처 ${entities.size}곳 동기화 완료"))
                SyncResult.Updated(
                    version = manifest.version,
                    totalCount = entities.size,
                    geocodedCount = geocodedCount,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                SyncResult.Failed("동기화 오류: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                tempFiles.forEach { runCatching { it.delete() } }
            }
        }
    }

    private sealed interface ManifestFetchResult {
        data class Success(val manifest: RemoteManifestDto, val etag: String) : ManifestFetchResult
        data class NotModified(val etag: String) : ManifestFetchResult
        data class Failure(val message: String) : ManifestFetchResult
    }

    private suspend fun <T> Call.executeCancellable(block: (Response) -> T): T {
        val handle = coroutineContext.job.invokeOnCompletion { cause ->
            if (cause is CancellationException) cancel()
        }
        return try {
            execute().use(block)
        } finally {
            handle.dispose()
        }
    }

    private suspend fun fetchManifest(
        manifestHttpUrl: HttpUrl,
        ifNoneMatch: String,
    ): ManifestFetchResult {
        val reqBuilder = Request.Builder()
            .url(manifestHttpUrl)
            .header("Cache-Control", "no-cache")
        if (ifNoneMatch.isNotBlank()) {
            reqBuilder.header("If-None-Match", ifNoneMatch)
        }
        return okHttpClient.newCall(reqBuilder.build()).executeCancellable { resp ->
            val finalUrl = resp.request.url
            if (!isSameOrigin(manifestHttpUrl, finalUrl)) {
                return@executeCancellable ManifestFetchResult.Failure(
                    "허용되지 않은 메타데이터 리다이렉트 출처입니다: ${finalUrl.host}",
                )
            }
            val etag = resp.header("ETag")?.trim().orEmpty()
            if (resp.code == 304) return@executeCancellable ManifestFetchResult.NotModified(etag)
            if (!resp.isSuccessful) {
                return@executeCancellable ManifestFetchResult.Failure("메타데이터 조회 실패 (HTTP ${resp.code})")
            }
            val responseBody = resp.body
                ?: return@executeCancellable ManifestFetchResult.Failure("메타데이터 응답이 비어 있습니다.")
            if (responseBody.contentLength() > maxManifestBytes) {
                return@executeCancellable ManifestFetchResult.Failure("메타데이터 크기 상한 초과")
            }
            val body = readLimitedUtf8(responseBody.byteStream(), maxManifestBytes)
                ?: return@executeCancellable ManifestFetchResult.Failure("메타데이터 크기 상한 초과")
            ManifestFetchResult.Success(json.decodeFromString<RemoteManifestDto>(body), etag)
        }
    }

    private fun readLimitedUtf8(input: InputStream, maxBytes: Long): String? {
        val output = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0L
        input.use { stream ->
            while (true) {
                val read = stream.read(buf)
                if (read == -1) break
                total += read
                if (total > maxBytes) return null
                output.write(buf, 0, read)
            }
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private class BoundedInputStream(
        input: InputStream,
        private val maxBytes: Long,
    ) : FilterInputStream(input) {
        private var readBytes: Long = 0L

        override fun read(): Int {
            val value = super.read()
            if (value != -1) {
                readBytes += 1
                checkLimit()
            }
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val count = super.read(b, off, len)
            if (count > 0) {
                readBytes += count
                checkLimit()
            }
            return count
        }

        private fun checkLimit() {
            if (readBytes > maxBytes) {
                throw IllegalStateException("압축 해제 데이터 크기 상한 초과")
            }
        }
    }

    private data class DownloadedBundle(val file: File, val sha256: String)

    private fun isSameOrigin(expected: HttpUrl, actual: HttpUrl): Boolean =
        actual.scheme == expected.scheme &&
            actual.host == expected.host &&
            actual.port == expected.port

    private suspend fun downloadBundleToFile(
        manifestHttpUrl: HttpUrl,
        dataFile: String,
        onDownloadProgress: (Long, Long) -> Unit,
    ): Result<DownloadedBundle> {
        val dataHttpUrl = manifestHttpUrl.resolve(dataFile)
            ?: return Result.failure(IllegalArgumentException("데이터 파일 경로 해석 실패: $dataFile"))
        if (!isSameOrigin(manifestHttpUrl, dataHttpUrl)) {
            return Result.failure(IllegalArgumentException("허용되지 않은 출처입니다: ${dataHttpUrl.host}"))
        }
        val req = Request.Builder()
            .url(dataHttpUrl)
            .header("Cache-Control", "no-cache")
            .header("Accept-Encoding", "identity")
            .build()
        return okHttpClient.newCall(req).executeCancellable { resp ->
            val finalUrl = resp.request.url
            if (!isSameOrigin(manifestHttpUrl, finalUrl)) {
                return@executeCancellable Result.failure(
                    IllegalArgumentException("허용되지 않은 리다이렉트 출처입니다: ${finalUrl.host}"),
                )
            }
            if (!resp.isSuccessful) {
                return@executeCancellable Result.failure(IllegalStateException("번들 다운로드 실패 (HTTP ${resp.code})"))
            }
            val body = resp.body ?: return@executeCancellable Result.failure(IllegalStateException("번들이 비어 있습니다."))
            val declaredLength = body.contentLength()
            if (declaredLength > maxBundleBytes) {
                return@executeCancellable Result.failure(IllegalStateException("번들 크기 상한 초과"))
            }
            val bundleFile = File.createTempFile("culture_bundle_", ".json.gz", tempDir)
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(8192)
            var totalRead = 0L
            var lastReportedBytes = 0L
            var lastReportedAtMs = 0L
            try {
                FileOutputStream(bundleFile).use { out ->
                    body.byteStream().use { input ->
                        while (true) {
                            val read = input.read(buf)
                            if (read == -1) break
                            totalRead += read
                            if (totalRead > maxBundleBytes) {
                                runCatching { bundleFile.delete() }
                                return@executeCancellable Result.failure(IllegalStateException("번들 크기 상한 초과"))
                            }
                            out.write(buf, 0, read)
                            digest.update(buf, 0, read)
                            val nowMs = clock()
                            val bytesDelta = totalRead - lastReportedBytes
                            val timeDelta = nowMs - lastReportedAtMs
                            if (lastReportedAtMs == 0L || bytesDelta >= PROGRESS_MIN_BYTES_STEP || timeDelta >= PROGRESS_MIN_INTERVAL_MS) {
                                onDownloadProgress(totalRead, declaredLength)
                                lastReportedBytes = totalRead
                                lastReportedAtMs = nowMs
                            }
                        }
                    }
                }
                if (totalRead > lastReportedBytes) {
                    onDownloadProgress(totalRead, declaredLength)
                }
            } catch (e: Exception) {
                runCatching { bundleFile.delete() }
                throw e
            }
            val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
            Result.success(DownloadedBundle(bundleFile, shaHex))
        }
    }

    companion object {
        const val SEED_VERSION = "seed-v1"
        const val SUPPORTED_SCHEMA_VERSION = 1
        const val DEFAULT_MAX_BUNDLE_BYTES = 20L * 1024L * 1024L
        const val DEFAULT_MAX_MANIFEST_BYTES = 1L * 1024L * 1024L
        const val DEFAULT_MAX_UNCOMPRESSED_BYTES = 100L * 1024L * 1024L
        private const val PROGRESS_MIN_BYTES_STEP = 64L * 1024L
        private const val PROGRESS_MIN_INTERVAL_MS = 50L
    }
}
