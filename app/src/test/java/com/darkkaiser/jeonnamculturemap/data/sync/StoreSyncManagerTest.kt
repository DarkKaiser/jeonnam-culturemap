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
}
