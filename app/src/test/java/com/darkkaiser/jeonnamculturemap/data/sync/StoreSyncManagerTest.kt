package com.darkkaiser.jeonnamculturemap.data.sync

import com.darkkaiser.jeonnamculturemap.data.local.entity.StoreEntity
import com.darkkaiser.jeonnamculturemap.domain.model.PolicyInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

class StoreSyncManagerTest {
    private class FakeWriter : LocalStoreWriter {
        var items: List<StoreEntity> = emptyList()
        override suspend fun countAll(): Int = items.size
        override suspend fun replaceAllStores(stores: List<StoreEntity>) {
            items = stores
        }
    }

    private class FakeMetaStore : SyncMetadataStore {
        private val meta = MutableStateFlow(SyncMetadata())
        private val policy = MutableStateFlow(PolicyInfo())
        override val metadataFlow: Flow<SyncMetadata> = meta
        override val policyInfoFlow: Flow<PolicyInfo> = policy
        override suspend fun readMetadata(): SyncMetadata = meta.value
        override suspend fun updateMetadata(metadata: SyncMetadata) { meta.value = metadata }
        override suspend fun updatePolicyInfo(policyInfo: PolicyInfo) { policy.value = policyInfo }
        fun currentPolicy(): PolicyInfo = policy.value
    }

    private fun gzipBytes(text: String): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return bos.toByteArray()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun `원격 manifest와 stores_json_gz를 SHA256 검증 후 저장하고 원격 policyInfo와 ETag 304를 반영한다`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val storesJson = """
                [
                  {
                    "id": "s001",
                    "name": "순천 CGV",
                    "category": "CULTURE_ARTS",
                    "rawCategory": "영화관",
                    "sigungu": "순천시",
                    "address": "전라남도 순천시 장명로 30",
                    "phone": "1544-1122",
                    "cardTypes": ["GWANGJU_BANK", "NH_CARD"],
                    "latitude": 34.9506,
                    "longitude": 127.4872
                  }
                ]
            """.trimIndent()
            val gz = gzipBytes(storesJson)
            val hash = sha256(gz)

            val manifestJson = """
                {
                  "schemaVersion": 1,
                  "version": "20261226-180000-1",
                  "totalCount": 1,
                  "geocodedCount": 1,
                  "ungeocodedCount": 0,
                  "dataFile": "stores.json.gz",
                  "sha256": "$hash",
                  "policyInfo": {
                    "programYear": 2026,
                    "annualAmountText": "연간 25만 원",
                    "deadlineDate": "2026-12-31",
                    "noticeBanner": "하반기 신청 접수 중"
                  }
                }
            """.trimIndent()

            server.enqueue(MockResponse().setResponseCode(200).addHeader("ETag", "\"etag-v1\"").setBody(manifestJson))
            server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(gz)))
            server.enqueue(MockResponse().setResponseCode(304).addHeader("ETag", "\"etag-v1\""))

            val writer = FakeWriter()
            val metaStore = FakeMetaStore()
            val manager = StoreSyncManager(
                localWriter = writer,
                metadataStore = metaStore,
                seedProvider = object : SeedJsonProvider {
                    override suspend fun readSeedJson(): String = "[]"
                },
                okHttpClient = OkHttpClient(),
                json = Json { ignoreUnknownKeys = true },
                manifestUrl = server.url("/manifest.json").toString(),
            )

            val res1 = manager.syncFromRemote(force = false)
            assertTrue(res1 is SyncResult.Updated)
            assertEquals(1, writer.items.size)
            assertTrue(writer.items.first().supportGwangju)
            assertTrue(writer.items.first().supportNh)
            assertEquals("하반기 신청 접수 중", metaStore.currentPolicy().noticeBanner)

            // 두 번째 호출은 If-None-Match로 304 UpToDate 처리
            val res2 = manager.syncFromRemote(force = false)
            assertTrue(res2 is SyncResult.UpToDate)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `번들 다운로드가 외부 출처로 리다이렉트되면 동기화를 거부한다`() = runTest {
        val originServer = MockWebServer()
        val externalServer = MockWebServer()
        originServer.start()
        externalServer.start()
        try {
            val gz = gzipBytes("""[{"id":"s1","name":"테스트","sigungu":"순천시","address":"주소"}]""")
            val hash = sha256(gz)
            val manifestJson = """
                {
                  "schemaVersion": 1,
                  "version": "20261227-1",
                  "totalCount": 1,
                  "dataFile": "stores.json.gz",
                  "sha256": "$hash"
                }
            """.trimIndent()

            originServer.enqueue(MockResponse().setResponseCode(200).setBody(manifestJson))
            originServer.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .addHeader("Location", externalServer.url("/stores.json.gz").toString()),
            )
            externalServer.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(gz)))

            val writer = FakeWriter()
            val manager = StoreSyncManager(
                localWriter = writer,
                metadataStore = FakeMetaStore(),
                seedProvider = object : SeedJsonProvider {
                    override suspend fun readSeedJson(): String = "[]"
                },
                okHttpClient = OkHttpClient(),
                json = Json { ignoreUnknownKeys = true },
                manifestUrl = originServer.url("/manifest.json").toString(),
            )

            val res = manager.syncFromRemote(force = true)
            assertTrue(res is SyncResult.Failed)
            assertTrue((res as SyncResult.Failed).message.contains("리다이렉트"))
            assertEquals(0, writer.items.size)
        } finally {
            originServer.shutdown()
            externalServer.shutdown()
        }
    }

    @Test
    fun `대용량 번들 다운로드 시 진행률 콜백을 스로틀링한다`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val repeatedName = "전남청년문화복지카드사용처".repeat(20)
            val storesJson = buildString {
                append('[')
                repeat(400) { idx ->
                    if (idx > 0) append(',')
                    append("""{"id":"s$idx","name":"$repeatedName-$idx","sigungu":"순천시","address":"전라남도 순천시 중앙로 $idx"}""")
                }
                append(']')
            }
            val gz = gzipBytes(storesJson)
            // 압축 후에도 다수 청크가 되도록 검증용 raw padding 포함
            val hash = sha256(gz)
            val manifestJson = """
                {
                  "schemaVersion": 1,
                  "version": "20261227-2",
                  "totalCount": 400,
                  "dataFile": "stores.json.gz",
                  "sha256": "$hash"
                }
            """.trimIndent()

            server.enqueue(MockResponse().setResponseCode(200).setBody(manifestJson))
            server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(gz)))

            val downloadCallbacks = mutableListOf<SyncProgress>()
            val manager = StoreSyncManager(
                localWriter = FakeWriter(),
                metadataStore = FakeMetaStore(),
                seedProvider = object : SeedJsonProvider {
                    override suspend fun readSeedJson(): String = "[]"
                },
                okHttpClient = OkHttpClient(),
                json = Json { ignoreUnknownKeys = true },
                manifestUrl = server.url("/manifest.json").toString(),
                clock = { 1000L },
            )

            val res = manager.syncFromRemote(force = true) { p ->
                if (p.stage == SyncStage.DOWNLOADING) downloadCallbacks += p
            }
            assertTrue(res is SyncResult.Updated)
            // 초기 1회 + 청크 스로틀링(64KB 단위) + 종료 보정으로 과도한 호출 방지
            assertTrue(downloadCallbacks.size <= 10)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `매니페스트 조회가 외부 출처로 리다이렉트되면 동기화를 거부한다`() = runTest {
        val originServer = MockWebServer()
        val externalServer = MockWebServer()
        originServer.start()
        externalServer.start()
        try {
            originServer.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .addHeader("Location", externalServer.url("/manifest.json").toString()),
            )
            externalServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"schemaVersion":1,"version":"v-evil","policyInfo":{"noticeBanner":"위조 공지"}}"""),
            )

            val metaStore = FakeMetaStore()
            val manager = StoreSyncManager(
                localWriter = FakeWriter(),
                metadataStore = metaStore,
                seedProvider = object : SeedJsonProvider {
                    override suspend fun readSeedJson(): String = "[]"
                },
                okHttpClient = OkHttpClient(),
                json = Json { ignoreUnknownKeys = true },
                manifestUrl = originServer.url("/manifest.json").toString(),
            )

            val res = manager.syncFromRemote(force = true)
            assertTrue(res is SyncResult.Failed)
            assertTrue((res as SyncResult.Failed).message.contains("리다이렉트"))
            assertEquals("", metaStore.currentPolicy().noticeBanner)
        } finally {
            originServer.shutdown()
            externalServer.shutdown()
        }
    }

    @Test
    fun `매니페스트 응답 크기가 상한을 초과하면 동기화를 거부한다`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val oversizedManifest = """{"schemaVersion":1,"version":"v1","noticeBanner":"${"A".repeat(2048)}"}"""
            server.enqueue(MockResponse().setResponseCode(200).setBody(oversizedManifest))

            val manager = StoreSyncManager(
                localWriter = FakeWriter(),
                metadataStore = FakeMetaStore(),
                seedProvider = object : SeedJsonProvider {
                    override suspend fun readSeedJson(): String = "[]"
                },
                okHttpClient = OkHttpClient(),
                json = Json { ignoreUnknownKeys = true },
                manifestUrl = server.url("/manifest.json").toString(),
                maxManifestBytes = 512L,
            )

            val res = manager.syncFromRemote(force = true)
            assertTrue(res is SyncResult.Failed)
            assertTrue((res as SyncResult.Failed).message.contains("크기 상한"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `GZIP 압축 해제 크기가 상한을 초과하면 동기화를 거부한다`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val largeStoresJson = buildString {
                append('[')
                repeat(50) { idx ->
                    if (idx > 0) append(',')
                    append("""{"id":"s$idx","name":"${"가".repeat(40)}-$idx","sigungu":"순천시","address":"전라남도 순천시"}""")
                }
                append(']')
            }
            val gz = gzipBytes(largeStoresJson)
            val hash = sha256(gz)
            val manifestJson = """
                {
                  "schemaVersion": 1,
                  "version": "20261227-3",
                  "totalCount": 50,
                  "dataFile": "stores.json.gz",
                  "sha256": "$hash"
                }
            """.trimIndent()

            server.enqueue(MockResponse().setResponseCode(200).setBody(manifestJson))
            server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(gz)))

            val writer = FakeWriter()
            val manager = StoreSyncManager(
                localWriter = writer,
                metadataStore = FakeMetaStore(),
                seedProvider = object : SeedJsonProvider {
                    override suspend fun readSeedJson(): String = "[]"
                },
                okHttpClient = OkHttpClient(),
                json = Json { ignoreUnknownKeys = true },
                manifestUrl = server.url("/manifest.json").toString(),
                maxUncompressedBytes = 1024L,
            )

            val res = manager.syncFromRemote(force = true)
            assertTrue(res is SyncResult.Failed)
            assertTrue((res as SyncResult.Failed).message.contains("압축 해제"))
            assertEquals(0, writer.items.size)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `지원하지 않는 schemaVersion 응답이면 기존 policyInfo를 덮어쓰지 않고 동기화를 실패 처리한다`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val manifestJson = """
                {
                  "schemaVersion": 2,
                  "version": "20270101-1",
                  "policyInfo": {
                    "programYear": 2027,
                    "noticeBanner": "미지원 스키마 공지"
                  }
                }
            """.trimIndent()
            server.enqueue(MockResponse().setResponseCode(200).setBody(manifestJson))

            val metaStore = FakeMetaStore().apply {
                updatePolicyInfo(PolicyInfo(programYear = 2026, noticeBanner = "기존 공지"))
            }
            val manager = StoreSyncManager(
                localWriter = FakeWriter(),
                metadataStore = metaStore,
                seedProvider = object : SeedJsonProvider {
                    override suspend fun readSeedJson(): String = "[]"
                },
                okHttpClient = OkHttpClient(),
                json = Json { ignoreUnknownKeys = true },
                manifestUrl = server.url("/manifest.json").toString(),
            )

            val res = manager.syncFromRemote(force = true)
            assertTrue(res is SyncResult.Failed)
            assertTrue((res as SyncResult.Failed).message.contains("스키마 버전"))
            assertEquals(2026, metaStore.currentPolicy().programYear)
            assertEquals("기존 공지", metaStore.currentPolicy().noticeBanner)
        } finally {
            server.shutdown()
        }
    }
}
