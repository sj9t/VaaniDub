package com.vaanidub.app.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.vaanidub.app.domain.model.BackgroundPreservationMode
import com.vaanidub.app.domain.model.BatchDubJob
import com.vaanidub.app.domain.model.DialogueSegment
import com.vaanidub.app.domain.model.DubbingProject
import com.vaanidub.app.domain.model.PipelineStage
import com.vaanidub.app.domain.model.SpeakerVoiceMapping
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val title: String,
    val sourceUri: String,
    val sourcePath: String,
    val sourceExtension: String,
    val isAudioOnly: Boolean,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fps: Double,
    val videoCodec: String,
    val detectedSourceLanguage: String,
    val autoDetectLanguage: Boolean,
    val enableDiarization: Boolean,
    val bgPreservationMode: String,
    val voiceVolume: Float,
    val backgroundVolume: Float,
    val baseSpeed: Float,
    val autoMatchDuration: Boolean,
    val stage: String,
    val stageProgress: Float,
    val overallProgress: Float,
    val statusMessage: String,
    val outputMediaPath: String?,
    val outputSrtHindiPath: String?,
    val outputSrtBilingualPath: String?,
    val errorMessage: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(
    tableName = "segments",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId"), Index("segmentIndex")]
)
data class SegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: String,
    val segmentIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val speakerId: Int,
    val englishText: String,
    val hindiText: String,
    val assignedVoiceId: String,
    val ttsAudioPath: String?,
    val ttsDurationMs: Long,
    val appliedSpeed: Float,
    val isTranslated: Boolean,
    val isSynthesized: Boolean
)

@Entity(
    tableName = "speaker_voices",
    primaryKeys = ["projectId", "speakerId"],
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class SpeakerVoiceEntity(
    val projectId: String,
    val speakerId: Int,
    val speakerLabel: String,
    val voiceModelId: String
)

@Entity(tableName = "batch_queue")
data class BatchJobEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val title: String,
    val status: String,
    val progress: Float,
    val queueOrder: Int
)

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAtMs DESC")
    fun observeProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :id")
    fun observeProject(id: String): Flow<ProjectEntity?>

    @Query("SELECT * FROM projects WHERE id = :id")
    suspend fun getProject(id: String): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProject(entity: ProjectEntity)

    @Query("UPDATE projects SET stage = :stage, stageProgress = :stageProg, overallProgress = :overallProg, statusMessage = :msg, errorMessage = :err, updatedAtMs = :updatedAt WHERE id = :id")
    suspend fun updateProgress(
        id: String,
        stage: String,
        stageProg: Float,
        overallProg: Float,
        msg: String,
        err: String?,
        updatedAt: Long
    )

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun deleteProject(id: String)

    @Query("SELECT * FROM projects")
    suspend fun getAllProjects(): List<ProjectEntity>
}

@Dao
interface SegmentDao {
    @Query("SELECT * FROM segments WHERE projectId = :projectId ORDER BY segmentIndex ASC")
    fun observeSegments(projectId: String): Flow<List<SegmentEntity>>

    @Query("SELECT * FROM segments WHERE projectId = :projectId ORDER BY segmentIndex ASC")
    suspend fun getSegments(projectId: String): List<SegmentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<SegmentEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: SegmentEntity): Long

    @Query("DELETE FROM segments WHERE projectId = :projectId")
    suspend fun deleteForProject(projectId: String)
}

@Dao
interface SpeakerVoiceDao {
    @Query("SELECT * FROM speaker_voices WHERE projectId = :projectId ORDER BY speakerId ASC")
    fun observeForProject(projectId: String): Flow<List<SpeakerVoiceEntity>>

    @Query("SELECT * FROM speaker_voices WHERE projectId = :projectId ORDER BY speakerId ASC")
    suspend fun getForProject(projectId: String): List<SpeakerVoiceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<SpeakerVoiceEntity>)

    @Query("DELETE FROM speaker_voices WHERE projectId = :projectId")
    suspend fun deleteForProject(projectId: String)
}

@Dao
interface BatchQueueDao {
    @Query("SELECT * FROM batch_queue ORDER BY queueOrder ASC")
    fun observeQueue(): Flow<List<BatchJobEntity>>

    @Query("SELECT * FROM batch_queue ORDER BY queueOrder ASC")
    suspend fun getQueue(): List<BatchJobEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(job: BatchJobEntity)

    @Query("DELETE FROM batch_queue WHERE id = :id")
    suspend fun deleteJob(id: String)

    @Query("DELETE FROM batch_queue")
    suspend fun clearAll()
}

@Database(
    entities = [
        ProjectEntity::class,
        SegmentEntity::class,
        SpeakerVoiceEntity::class,
        BatchJobEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class DubbingDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao
    abstract fun segmentDao(): SegmentDao
    abstract fun speakerVoiceDao(): SpeakerVoiceDao
    abstract fun batchQueueDao(): BatchQueueDao

    companion object {
        @Volatile
        private var INSTANCE: DubbingDatabase? = null

        fun getInstance(context: Context): DubbingDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    DubbingDatabase::class.java,
                    "vaanidub.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}

fun ProjectEntity.toDomain(): DubbingProject = DubbingProject(
    id = id,
    title = title,
    sourceUri = sourceUri,
    sourcePath = sourcePath,
    sourceExtension = sourceExtension,
    isAudioOnly = isAudioOnly,
    durationMs = durationMs,
    width = width,
    height = height,
    fps = fps,
    videoCodec = videoCodec,
    detectedSourceLanguage = detectedSourceLanguage,
    autoDetectLanguage = autoDetectLanguage,
    enableDiarization = enableDiarization,
    bgPreservationMode = runCatching { BackgroundPreservationMode.valueOf(bgPreservationMode) }
        .getOrDefault(BackgroundPreservationMode.ADAPTIVE_DUCKING),
    voiceVolume = voiceVolume,
    backgroundVolume = backgroundVolume,
    baseSpeed = baseSpeed,
    autoMatchDuration = autoMatchDuration,
    stage = runCatching { PipelineStage.valueOf(stage) }.getOrDefault(PipelineStage.IDLE),
    stageProgress = stageProgress,
    overallProgress = overallProgress,
    statusMessage = statusMessage,
    outputMediaPath = outputMediaPath,
    outputSrtHindiPath = outputSrtHindiPath,
    outputSrtBilingualPath = outputSrtBilingualPath,
    errorMessage = errorMessage,
    createdAtMs = createdAtMs,
    updatedAtMs = updatedAtMs
)

fun DubbingProject.toEntity(): ProjectEntity = ProjectEntity(
    id = id,
    title = title,
    sourceUri = sourceUri,
    sourcePath = sourcePath,
    sourceExtension = sourceExtension,
    isAudioOnly = isAudioOnly,
    durationMs = durationMs,
    width = width,
    height = height,
    fps = fps,
    videoCodec = videoCodec,
    detectedSourceLanguage = detectedSourceLanguage,
    autoDetectLanguage = autoDetectLanguage,
    enableDiarization = enableDiarization,
    bgPreservationMode = bgPreservationMode.name,
    voiceVolume = voiceVolume,
    backgroundVolume = backgroundVolume,
    baseSpeed = baseSpeed,
    autoMatchDuration = autoMatchDuration,
    stage = stage.name,
    stageProgress = stageProgress,
    overallProgress = overallProgress,
    statusMessage = statusMessage,
    outputMediaPath = outputMediaPath,
    outputSrtHindiPath = outputSrtHindiPath,
    outputSrtBilingualPath = outputSrtBilingualPath,
    errorMessage = errorMessage,
    createdAtMs = createdAtMs,
    updatedAtMs = updatedAtMs
)

fun SegmentEntity.toDomain(): DialogueSegment = DialogueSegment(
    id = id,
    projectId = projectId,
    segmentIndex = segmentIndex,
    startMs = startMs,
    endMs = endMs,
    speakerId = speakerId,
    englishText = englishText,
    hindiText = hindiText,
    assignedVoiceId = assignedVoiceId,
    ttsAudioPath = ttsAudioPath,
    ttsDurationMs = ttsDurationMs,
    appliedSpeed = appliedSpeed,
    isTranslated = isTranslated,
    isSynthesized = isSynthesized
)

fun DialogueSegment.toEntity(): SegmentEntity = SegmentEntity(
    id = id,
    projectId = projectId,
    segmentIndex = segmentIndex,
    startMs = startMs,
    endMs = endMs,
    speakerId = speakerId,
    englishText = englishText,
    hindiText = hindiText,
    assignedVoiceId = assignedVoiceId,
    ttsAudioPath = ttsAudioPath,
    ttsDurationMs = ttsDurationMs,
    appliedSpeed = appliedSpeed,
    isTranslated = isTranslated,
    isSynthesized = isSynthesized
)

fun SpeakerVoiceEntity.toDomain(): SpeakerVoiceMapping =
    SpeakerVoiceMapping(projectId, speakerId, speakerLabel, voiceModelId)

fun SpeakerVoiceMapping.toEntity(): SpeakerVoiceEntity =
    SpeakerVoiceEntity(projectId, speakerId, speakerLabel, voiceModelId)

fun BatchJobEntity.toDomain(): BatchDubJob = BatchDubJob(
    id = id,
    projectId = projectId,
    title = title,
    status = runCatching { PipelineStage.valueOf(status) }.getOrDefault(PipelineStage.IDLE),
    progress = progress,
    queueOrder = queueOrder
)

fun BatchDubJob.toEntity(): BatchJobEntity = BatchJobEntity(
    id = id,
    projectId = projectId,
    title = title,
    status = status.name,
    progress = progress,
    queueOrder = queueOrder
)

class DubbingRepository(private val db: DubbingDatabase) {
    fun observeProjects(): Flow<List<DubbingProject>> =
        db.projectDao().observeProjects().map { list -> list.map { it.toDomain() } }

    fun observeProject(id: String): Flow<DubbingProject?> =
        db.projectDao().observeProject(id).map { it?.toDomain() }

    suspend fun getProject(id: String): DubbingProject? =
        db.projectDao().getProject(id)?.toDomain()

    suspend fun saveProject(project: DubbingProject) {
        db.projectDao().upsertProject(project.toEntity())
    }

    suspend fun updateProgress(
        projectId: String,
        stage: PipelineStage,
        stageProgress: Float,
        overallProgress: Float,
        message: String,
        error: String? = null
    ) {
        db.projectDao().updateProgress(
            id = projectId,
            stage = stage.name,
            stageProg = stageProgress,
            overallProg = overallProgress,
            msg = message,
            err = error,
            updatedAt = System.currentTimeMillis()
        )
    }

    suspend fun deleteProject(projectId: String) {
        db.projectDao().deleteProject(projectId)
    }

    suspend fun recoverInterruptedProjectsOnStartup() {
        val activeStages = setOf(
            PipelineStage.EXTRACTING_AUDIO.name,
            PipelineStage.VAD_SEGMENTATION.name,
            PipelineStage.SPEAKER_DIARIZATION.name,
            PipelineStage.TRANSCRIBING.name,
            PipelineStage.TRANSLATING.name,
            PipelineStage.SYNTHESIZING_TTS.name,
            PipelineStage.MIXING_AND_RENDERING.name
        )
        val now = System.currentTimeMillis()
        for (p in db.projectDao().getAllProjects()) {
            if (p.stage in activeStages) {
                db.projectDao().updateProgress(
                    id = p.id,
                    stage = PipelineStage.PAUSED.name,
                    stageProg = 0f,
                    overallProg = p.overallProgress,
                    msg = "Interrupted by app restart — tap Resume to continue",
                    err = null,
                    updatedAt = now
                )
            }
        }
    }

    fun observeSegments(projectId: String): Flow<List<DialogueSegment>> =
        db.segmentDao().observeSegments(projectId).map { list -> list.map { it.toDomain() } }

    suspend fun getSegments(projectId: String): List<DialogueSegment> =
        db.segmentDao().getSegments(projectId).map { it.toDomain() }

    suspend fun replaceSegments(projectId: String, segments: List<DialogueSegment>) {
        db.segmentDao().deleteForProject(projectId)
        db.segmentDao().upsertAll(segments.map { it.toEntity() })
    }

    suspend fun saveSegment(segment: DialogueSegment): Long =
        db.segmentDao().upsert(segment.toEntity())

    fun observeSpeakerMappings(projectId: String): Flow<List<SpeakerVoiceMapping>> =
        db.speakerVoiceDao().observeForProject(projectId).map { list -> list.map { it.toDomain() } }

    suspend fun getSpeakerMappings(projectId: String): List<SpeakerVoiceMapping> =
        db.speakerVoiceDao().getForProject(projectId).map { it.toDomain() }

    suspend fun saveSpeakerMappings(mappings: List<SpeakerVoiceMapping>) {
        db.speakerVoiceDao().upsertAll(mappings.map { it.toEntity() })
    }

    fun observeBatchQueue(): Flow<List<BatchDubJob>> =
        db.batchQueueDao().observeQueue().map { list -> list.map { it.toDomain() } }

    suspend fun getBatchQueue(): List<BatchDubJob> =
        db.batchQueueDao().getQueue().map { it.toDomain() }

    suspend fun upsertBatchJob(job: BatchDubJob) {
        db.batchQueueDao().upsert(job.toEntity())
    }

    suspend fun deleteBatchJob(id: String) {
        db.batchQueueDao().deleteJob(id)
    }

    suspend fun clearBatchQueue() {
        db.batchQueueDao().clearAll()
    }
}
