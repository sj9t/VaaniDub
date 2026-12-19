package com.vaanidub.app

import androidx.test.core.app.ApplicationProvider
import com.vaanidub.app.data.models.ModelDownloadManager
import com.vaanidub.app.data.models.ModelStorageManager
import com.vaanidub.app.domain.model.AiModelSpec
import com.vaanidub.app.domain.model.ArchiveType
import com.vaanidub.app.domain.model.ModelCategory
import com.vaanidub.app.domain.model.ModelFileSpec
import com.vaanidub.app.domain.model.ModelInstallState
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ModelDownloadManagerTest {

    private lateinit var server: MockWebServer
    private lateinit var storage: ModelStorageManager
    private lateinit var downloader: ModelDownloadManager

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
        storage = ModelStorageManager(ApplicationProvider.getApplicationContext())
        downloader = ModelDownloadManager(storage)
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    @Test
    fun `multi-file download succeeds and passes storage verification`() = runTest {
        val payloadA = ByteArray(2048) { (it % 127).toByte() }
        val payloadB = """{"vocab": 1}""".toByteArray()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/a.onnx" -> MockResponse().setResponseCode(200).setBody(Buffer().write(payloadA))
                    "/b.json" -> MockResponse().setResponseCode(200).setBody(Buffer().write(payloadB))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val spec = AiModelSpec(
            id = "test-multi-ok",
            name = "Test Multi",
            category = ModelCategory.TRANSLATION,
            description = "Test",
            totalSizeMb = 1,
            ramRequiredMb = 64,
            qualityLabel = "Test",
            languageLabel = "EN->HI",
            licenseName = "Apache-2.0",
            attribution = "Test",
            archiveType = ArchiveType.RAW_FILE,
            files = listOf(
                ModelFileSpec("a.onnx", server.url("/a.onnx").toString(), payloadA.size.toLong()),
                ModelFileSpec("b.json", server.url("/b.json").toString(), payloadB.size.toLong())
            ),
            primaryRelativePath = "a.onnx"
        )

        val res = downloader.downloadModel(spec)
        assertTrue(res.isSuccess)
        assertTrue(storage.isInstalled(spec))
        assertEquals(payloadA.size.toLong(), File(storage.modelDir(spec.id), "a.onnx").length())
    }

    @Test
    fun `empty response fails cleanly without marking model installed`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse().setResponseCode(200).setBody(ByteArray(0).let { Buffer().write(it) })
            }
        }

        val spec = AiModelSpec(
            id = "test-empty-fail",
            name = "Test Empty",
            category = ModelCategory.TRANSLATION,
            description = "Test",
            totalSizeMb = 1,
            ramRequiredMb = 64,
            qualityLabel = "Test",
            languageLabel = "EN->HI",
            licenseName = "Apache-2.0",
            attribution = "Test",
            archiveType = ArchiveType.RAW_FILE,
            files = listOf(
                ModelFileSpec("empty.onnx", server.url("/empty.onnx").toString(), 50_000L)
            ),
            primaryRelativePath = "empty.onnx"
        )

        val res = downloader.downloadModel(spec)
        assertTrue(res.isFailure)
        assertFalse(storage.isInstalled(spec))
        assertFalse(File(storage.modelDir(spec.id), "empty.onnx").exists())
        val errState = downloader.activeDownloads.value[spec.id]
        assertNotNull(errState?.error)
    }

    @Test
    fun `http 416 resets stale part file and recovers cleanly`() = runTest {
        val payload = ByteArray(15_000) { 42 }
        val specId = "test-416-recover"
        val dir = storage.modelDir(specId)
        File(dir, "model.onnx.part").writeBytes(ByteArray(20_000) { 1 })

        var calls = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                calls++
                return if (request.getHeader("Range") != null) {
                    MockResponse().setResponseCode(416)
                } else {
                    MockResponse().setResponseCode(200).setBody(Buffer().write(payload))
                }
            }
        }

        val spec = AiModelSpec(
            id = specId,
            name = "Test 416",
            category = ModelCategory.TRANSLATION,
            description = "Test",
            totalSizeMb = 1,
            ramRequiredMb = 64,
            qualityLabel = "Test",
            languageLabel = "EN->HI",
            licenseName = "Apache-2.0",
            attribution = "Test",
            archiveType = ArchiveType.RAW_FILE,
            files = listOf(
                ModelFileSpec("model.onnx", server.url("/model.onnx").toString(), payload.size.toLong())
            ),
            primaryRelativePath = "model.onnx"
        )

        val res = downloader.downloadModel(spec)
        assertTrue(res.isSuccess)
        assertTrue(calls >= 2)
        assertTrue(storage.isInstalled(spec))
        assertEquals(payload.size.toLong(), File(dir, "model.onnx").length())
    }

    @Test
    fun `corrupt json config marks model uninstalled`() = runTest {
        val spec = AiModelSpec(
            id = "test-corrupt-json",
            name = "Test Corrupt JSON",
            category = ModelCategory.TRANSLATION,
            description = "Test",
            totalSizeMb = 1,
            ramRequiredMb = 64,
            qualityLabel = "Test",
            languageLabel = "EN->HI",
            licenseName = "Apache-2.0",
            attribution = "Test",
            archiveType = ArchiveType.RAW_FILE,
            files = listOf(
                ModelFileSpec("config.json", server.url("/config.json").toString(), 1_389L)
            ),
            primaryRelativePath = "config.json"
        )

        val validJson = """{"model_type": "marian", "vocab_size": 61950}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse().setResponseCode(200).setBody(validJson)
            }
        }

        val dir = storage.modelDir(spec.id)
        File(dir, "config.json").writeText("<html>502 Bad Gateway</html>")
        assertFalse(storage.isInstalled(spec))

        // Download must replace the corrupt HTML file instead of skipping it
        val repairRes = downloader.downloadModel(spec)
        assertTrue(repairRes.isSuccess)
        assertTrue(storage.isInstalled(spec))
    }

    @Test
    fun `missing tokens txt in piper voice reports corrupted state`() {
        val voiceSpec = AiModelSpec(
            id = "test-piper-corrupt",
            name = "Test Piper Voice",
            category = ModelCategory.TTS,
            description = "Test",
            totalSizeMb = 21,
            ramRequiredMb = 140,
            qualityLabel = "INT8",
            languageLabel = "Hindi",
            licenseName = "MIT",
            attribution = "Piper",
            archiveType = ArchiveType.TAR_BZ2,
            files = listOf(ModelFileSpec("voice.tar.bz2", "https://example.com/v.tar.bz2", 200_000L)),
            primaryRelativePath = "voice/hi_IN-rohan-medium.onnx"
        )
        val dir = File(storage.modelDir(voiceSpec.id), "voice").apply { mkdirs() }
        File(dir, "hi_IN-rohan-medium.onnx").writeBytes(ByteArray(150_000) { 1 })

        val status = storage.getStatus(voiceSpec)
        assertEquals(ModelInstallState.CORRUPTED, status.installState)
        assertFalse(status.isInstalled)

        File(dir, "tokens.txt").writeText("a 1\nb 2\nc 3\nd 4\ne 5\nf 6\ng 7\n")
        val readyStatus = storage.getStatus(voiceSpec)
        assertEquals(ModelInstallState.READY, readyStatus.installState)
        assertTrue(readyStatus.isInstalled)
    }
}
