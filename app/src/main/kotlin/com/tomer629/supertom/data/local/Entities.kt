package com.tomer629.supertom.data.local

import androidx.room3.*
import com.tomer629.supertom.model.*

@Entity(tableName = "seasons")
data class SeasonProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String,
    val weeklyLiftingFloor: Int, val weeklyLiftingBonus: Int, val dailyDeskBreakTarget: Int,
    val dailyStepFloor: Int, val equipmentTagsJson: String, val nextRotationSlot: String = "A"
)

@Entity(tableName = "settings", foreignKeys = [
    ForeignKey(SeasonProfileEntity::class, ["id"], ["activeSeasonProfileId"])
], indices = [Index("activeSeasonProfileId")])
data class AppSettingsEntity(
    @PrimaryKey val id: Int = 1, val displayName: String = "SUPERTOM",
    val activeSeasonProfileId: Long, val userAge: Int? = null, val maxHrOverride: Int? = null,
    val highestObservedHr: Int? = null, val workdayStartHour: Int = 8, val workdayEndHour: Int = 17,
    val rampInTwoSetMode: Boolean = false,
    val sensorAddress: String? = null, val sensorName: String? = null
) {
    init { require(id == 1) }
}

@Entity(tableName = "exercises", indices = [Index("name", unique = true)])
data class ExerciseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val muscleGroup: String,
    val equipmentType: String, val scoringMode: Mode, val tempoNote: String? = null,
    val swapGroupId: Long? = null, val needsReview: Boolean = false
)

@Entity(tableName = "templates", foreignKeys = [
    ForeignKey(SeasonProfileEntity::class, ["id"], ["seasonProfileId"])
], indices = [Index("seasonProfileId", "slot", unique = true)])
data class WorkoutTemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val seasonProfileId: Long,
    val slot: String, val name: String
)

@Entity(tableName = "slots", primaryKeys = ["templateId", "position"], foreignKeys = [
    ForeignKey(WorkoutTemplateEntity::class, ["id"], ["templateId"]),
    ForeignKey(ExerciseEntity::class, ["id"], ["exerciseId"])
], indices = [Index("exerciseId")])
data class WorkoutTemplateExerciseEntity(
    val templateId: Long, val position: Int, val exerciseId: Long, val minReps: Int,
    val maxReps: Int, val setCount: Int = 3, val style: String = "standard", val targetRpe: Double = 8.0,
    val supersetGroupId: String? = null
)

@Entity(tableName = "preferences", primaryKeys = ["exerciseId", "setIndex"], foreignKeys = [
    ForeignKey(ExerciseEntity::class, ["id"], ["exerciseId"])
])
data class SetPreference(
    val exerciseId: Long, val setIndex: Int, val reps: Int? = null, val plannedLbs: Double? = null,
    val minReps: Int? = null, val maxReps: Int? = null, val targetRpe: Double? = null
)

@Entity(tableName = "sessions", indices = [
    Index("title", "startTimeEpochMs", unique = true), Index("templateId"), Index("seasonProfileId")
], foreignKeys = [
    ForeignKey(WorkoutTemplateEntity::class, ["id"], ["templateId"]),
    ForeignKey(SeasonProfileEntity::class, ["id"], ["seasonProfileId"])
])
data class WorkoutSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val templateId: Long? = null,
    val seasonProfileId: Long? = null, val title: String, val startTimeEpochMs: Long,
    val endTimeEpochMs: Long? = null, val isHistoricalImport: Boolean = false,
    val readinessTierAtStart: Tier? = null, val finisherCompleted: Boolean = false,
    val sessionRpe: Double? = null, val workoutRating: Double? = null,
    val compA: Double? = null, val compB: Double? = null, val compC: Double? = null,
    val compD: Double? = null, val pacingPenaltyTotal: Double = 0.0, val description: String? = null,
    val prCount: Int? = null, val dayDelta: Double? = null, val sprint: Boolean? = null,
    val pausedAt: Long? = null, val pauseTotal: Long? = null, val execution: Double? = null,
    val outputRatio: Double? = null, val deskMinutes: Int? = null, val peakHr: Int? = null
)

@Entity(tableName = "targets", primaryKeys = ["sessionId", "position", "setIndex"], foreignKeys = [
    ForeignKey(WorkoutSessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(ExerciseEntity::class, ["id"], ["exerciseId"])
], indices = [Index("exerciseId")])
data class PlannedSet(
    val sessionId: Long, val position: Int, val exerciseId: Long, val setIndex: Int,
    val reps: Int, val plannedLbs: Double?, val mode: Mode, val skipped: Boolean? = null
)

@Entity(tableName = "work_sets", indices = [Index("sessionId"), Index("exerciseId")], foreignKeys = [
    ForeignKey(WorkoutSessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(ExerciseEntity::class, ["id"], ["exerciseId"])
])
data class WorkoutSetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val sessionId: Long, val exerciseId: Long,
    val setIndex: Int, val setType: SetType = SetType.NORMAL, val weightLbs: Double? = null,
    val reps: Int? = null, val distanceMiles: Double? = null, val durationSeconds: Int? = null,
    val rpe: Double? = null, val isCompleted: Boolean = true, val restOverrunSeconds: Int = 0,
    val notes: String? = null, val supersetId: String? = null
) {
    fun effort() = Effort(setIndex, reps, weightLbs, rpe, setType, isCompleted, restOverrunSeconds)
}

@Entity(tableName = "daily")
data class DailyGarminSnapshotEntity(
    @PrimaryKey val dateIso: String, val readinessTier: Tier, val readinessScoreNormalized: Double,
    val hrvMs: Int? = null, val restingHr: Int? = null, val sleepSeconds: Int? = null,
    val bodyBattery: Int? = null, val steps: Int, val intensityMinutes: Int, val isRestDay: Boolean,
    val restDayTargetMet: Boolean, val dayScore: Double? = null, val compA: Double? = null,
    val compB: Double? = null, val compC: Double? = null, val compD: Double? = null,
    val stress: Int? = null, val lastSyncMs: Long? = null, val lastMovementMs: Long? = null
)

enum class BreakStatus { COMPLETED, SNOOZED, SKIPPED }

@Entity(tableName = "breaks", indices = [Index("dateIso"), Index("sessionId", unique = true)], foreignKeys = [
    ForeignKey(WorkoutSessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)
])
data class DeskBreakLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val dateIso: String,
    val timestampEpochMs: Long, val activityName: String, val verifiedByGarmin: Boolean,
    val status: BreakStatus, val sessionId: Long? = null, val peakHr: Int? = null
)

fun WorkoutSessionEntity.deskRemaining(now: Long): Long {
    val elapsed = (pausedAt ?: now) - startTimeEpochMs - (pauseTotal ?: 0)
    return (requireNotNull(deskMinutes) * 60000L - elapsed.coerceAtLeast(0)).coerceAtLeast(0)
}
