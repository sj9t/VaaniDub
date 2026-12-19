package com.vaanidub.app

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.vaanidub.app.data.local.DubbingDatabase
import com.vaanidub.app.data.local.DubbingRepository
import com.vaanidub.app.domain.model.BackgroundPreservationMode
import com.vaanidub.app.domain.model.DialogueSegment
import com.vaanidub.app.domain.model.DubbingProject
import com.vaanidub.app.domain.model.PipelineStage
import com.vaanidub.app.domain.model.SpeakerVoiceMapping
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DubbingDatabaseRobolectricTest {

    private lateinit var db: DubbingDatabase
    private lateinit var repo: DubbingRepository

    @Before
    fun setup() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            DubbingDatabase::class.java
        ).allowMainThreadQueries().build()
        repo = DubbingRepository(db)
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun `persists project segments speaker mappings and cascades delete`() = runTest {
        val project = DubbingProject(
            id = "proj-1",
            title = "Sample Lecture",
            sourceUri = "content://media/1",
            sourcePath = "/tmp/sample.mp4",
            sourceExtension = "mp4",
            isAudioOnly = false,
            durationMs = 12_000L,
            width = 1920,
            height = 1080,
            fps = 30.0,
            videoCodec = "h264",
            detectedSourceLanguage = "en",
            autoDetectLanguage = true,
            enableDiarization = true,
            bgPreservationMode = BackgroundPreservationMode.ADAPTIVE_DUCKING,
            voiceVolume = 1.0f,
            backgroundVolume = 0.35f,
            baseSpeed = 1.0f,
            autoMatchDuration = true,
            stage = PipelineStage.IDLE,
            stageProgress = 0f,
            overallProgress = 0f,
            statusMessage = "Ready",
            outputMediaPath = null,
            outputSrtHindiPath = null,
            outputSrtBilingualPath = null,
            errorMessage = null,
            createdAtMs = 100L,
            updatedAtMs = 100L
        )
        repo.saveProject(project)
        repo.replaceSegments(
            "proj-1",
            listOf(
                DialogueSegment(
                    projectId = "proj-1",
                    segmentIndex = 0,
                    startMs = 200L,
                    endMs = 2500L,
                    speakerId = 0,
                    englishText = "Welcome to VaaniDub.",
                    hindiText = "वाणीडब में आपका स्वागत है।",
                    assignedVoiceId = "piper-hi-rohan-int8",
                    isTranslated = true
                )
            )
        )
        repo.saveSpeakerMappings(
            listOf(SpeakerVoiceMapping("proj-1", 0, "Speaker 1", "piper-hi-rohan-int8"))
        )

        val loaded = repo.getProject("proj-1")
        assertNotNull(loaded)
        assertEquals(1, repo.getSegments("proj-1").size)
        assertEquals(1, repo.getSpeakerMappings("proj-1").size)

        repo.updateProgress("proj-1", PipelineStage.TRANSLATING, 0.5f, 0.6f, "Translating")
        assertEquals(PipelineStage.TRANSLATING, repo.getProject("proj-1")?.stage)

        repo.deleteProject("proj-1")
        assertNull(repo.getProject("proj-1"))
        assertTrue(repo.getSegments("proj-1").isEmpty())
    }
}
