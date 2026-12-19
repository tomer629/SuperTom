package com.tomer629.supertom.data.local

import android.content.Context
import androidx.room3.*
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.tomer629.supertom.model.Mode
import kotlinx.coroutines.flow.Flow

@Database(entities = [
    SeasonProfileEntity::class, AppSettingsEntity::class, ExerciseEntity::class,
    WorkoutTemplateEntity::class, WorkoutTemplateExerciseEntity::class, SetPreference::class,
    WorkoutSessionEntity::class, PlannedSet::class, WorkoutSetEntity::class,
    DailyGarminSnapshotEntity::class, DeskBreakLogEntity::class
], version = 6, exportSchema = true)
abstract class SuperDatabase : RoomDatabase() {
    abstract fun training(): TrainingDao
    abstract fun days(): DayDao
    abstract fun archive(): ArchiveDao

    companion object {
        fun open(context: Context) = Room.databaseBuilder<SuperDatabase>(
            context.applicationContext, "supertom.db"
        ).setDriver(AndroidSQLiteDriver()).addMigrations(splitBands, dailyUse, liveSensor, deskLibrary, cardioPeaks).build()
    }
}

@Dao
interface TrainingDao {
    @Query("SELECT * FROM settings WHERE id=1") suspend fun settings(): AppSettingsEntity?
    @Query("SELECT * FROM settings WHERE id=1") fun watchSettings(): Flow<AppSettingsEntity?>
    @Query("""UPDATE settings SET highestObservedHr=:bpm WHERE id=1 AND :bpm BETWEEN 40 AND 220
        AND (highestObservedHr IS NULL OR highestObservedHr < :bpm)""")
    suspend fun observeHr(bpm: Int)

    @Query("UPDATE settings SET sensorAddress=:address, sensorName=:name WHERE id=1")
    suspend fun pair(address: String?, name: String?)

    @Query("""DELETE FROM work_sets WHERE id=:setId AND sessionId=:sessionId AND
        EXISTS (SELECT 1 FROM sessions WHERE id=:sessionId AND endTimeEpochMs IS NULL)""")
    suspend fun undo(sessionId: Long, setId: Long): Int

    @Upsert suspend fun save(settings: AppSettingsEntity)
    @Query("SELECT * FROM seasons WHERE id=:id") suspend fun season(id: Long): SeasonProfileEntity
    @Upsert suspend fun save(profile: SeasonProfileEntity): Long
    @Query("SELECT * FROM templates WHERE seasonProfileId=:season ORDER BY slot")
    suspend fun templates(season: Long): List<WorkoutTemplateEntity>
    @Insert suspend fun add(template: WorkoutTemplateEntity): Long
    @Query("SELECT * FROM slots WHERE templateId=:template ORDER BY position")
    suspend fun slots(template: Long): List<WorkoutTemplateExerciseEntity>
    @Upsert suspend fun save(slot: WorkoutTemplateExerciseEntity)
    @Upsert suspend fun save(pref: SetPreference)
    @Query("SELECT * FROM preferences WHERE exerciseId=:exercise")
    suspend fun preferences(exercise: Long): List<SetPreference>
    @Query("SELECT * FROM exercises WHERE id=:id") suspend fun exercise(id: Long): ExerciseEntity
    @Query("SELECT * FROM exercises ORDER BY name") suspend fun allExercises(): List<ExerciseEntity>
    @Query("SELECT * FROM exercises WHERE name=:name COLLATE NOCASE")
    suspend fun find(name: String): ExerciseEntity?
    @Query("SELECT * FROM exercises WHERE needsReview=1") suspend fun unreviewed(): List<ExerciseEntity>
    @Upsert suspend fun save(exercise: ExerciseEntity): Long
    @Insert suspend fun add(session: WorkoutSessionEntity): Long
    @Update suspend fun update(session: WorkoutSessionEntity)
    @Query("SELECT * FROM sessions WHERE endTimeEpochMs IS NULL ORDER BY startTimeEpochMs DESC LIMIT 1")
    suspend fun active(): WorkoutSessionEntity?
    @Query("DELETE FROM sessions WHERE id=:id") suspend fun delete(id: Long)
    @Query("DELETE FROM targets WHERE sessionId=:id AND position=:position")
    suspend fun clearTargets(id: Long, position: Int)
    @Query("SELECT * FROM exercises WHERE swapGroupId=:groupId")
    suspend fun alternatives(groupId: Long): List<ExerciseEntity>
    @Query("SELECT * FROM sessions WHERE endTimeEpochMs IS NOT NULL ORDER BY startTimeEpochMs DESC")
    suspend fun completed(): List<WorkoutSessionEntity>
    @Query("""SELECT sessionId, COUNT(*) AS setCount,
        TOTAL(weightLbs * reps) AS volume FROM work_sets
        WHERE isCompleted = 1 GROUP BY sessionId""")
    suspend fun historyTotals(): List<HistoryTotals>
    @Query("""SELECT w.*,s.startTimeEpochMs AS started FROM work_sets w JOIN sessions s ON s.id=w.sessionId
        WHERE w.exerciseId=:id AND s.isHistoricalImport=1 AND w.setType!='WARMUP'
        ORDER BY s.startTimeEpochMs DESC""")
    suspend fun imported(id: Long): List<HistoryRow>
    @Query("SELECT * FROM sessions WHERE id=:id") suspend fun session(id: Long): WorkoutSessionEntity
    @Query("SELECT * FROM sessions WHERE title=:title AND startTimeEpochMs=:start")
    suspend fun existing(title: String, start: Long): WorkoutSessionEntity?
    @Query("""SELECT DISTINCT e.muscleGroup FROM exercises e JOIN work_sets w ON w.exerciseId=e.id
        JOIN sessions s ON w.sessionId=s.id WHERE s.isHistoricalImport=0 AND s.endTimeEpochMs>=:since
        AND w.isCompleted=1 AND w.setType!='WARMUP'""")
    suspend fun recentMuscles(since: Long): List<String>
    @Query("UPDATE targets SET skipped=1 WHERE sessionId=:id AND position=:position")
    suspend fun skipMove(id: Long, position: Int)
    @Insert suspend fun add(target: PlannedSet)
    @Query("SELECT * FROM targets WHERE sessionId=:id ORDER BY position, setIndex")
    suspend fun targets(id: Long): List<PlannedSet>
    @Upsert suspend fun save(set: WorkoutSetEntity): Long
    @Query("SELECT * FROM work_sets WHERE sessionId=:id ORDER BY id")
    suspend fun sets(id: Long): List<WorkoutSetEntity>

    @Query("""SELECT w.*, s.startTimeEpochMs AS started FROM work_sets w
        JOIN sessions s ON s.id=w.sessionId
        WHERE w.exerciseId=:exercise AND s.startTimeEpochMs < :before
        AND s.endTimeEpochMs IS NOT NULL AND (:imports OR s.isHistoricalImport=0)
        ORDER BY s.startTimeEpochMs DESC, w.setIndex""")
    suspend fun history(exercise: Long, before: Long, imports: Boolean): List<HistoryRow>

    @Query("""SELECT w.*, s.startTimeEpochMs AS started FROM work_sets w
        JOIN sessions s ON s.id=w.sessionId
        WHERE w.exerciseId=:exercise AND w.isCompleted=1 AND w.setType!='WARMUP'
        AND w.reps IS NOT NULL AND w.reps > 0
        AND w.sessionId IN (
            SELECT DISTINCT s2.id FROM sessions s2
            JOIN work_sets w2 ON w2.sessionId=s2.id
            WHERE w2.exerciseId=:exercise AND w2.isCompleted=1 AND w2.setType!='WARMUP'
            AND w2.reps IS NOT NULL AND w2.reps > 0
            AND s2.isHistoricalImport=0 AND s2.endTimeEpochMs IS NOT NULL
            AND ((s2.deskMinutes IS NULL AND s2.startTimeEpochMs < :before)
              OR (s2.deskMinutes IS NOT NULL AND s2.endTimeEpochMs < :before))
            ORDER BY CASE WHEN s2.deskMinutes IS NULL THEN s2.startTimeEpochMs ELSE s2.endTimeEpochMs END DESC
            LIMIT 4
        )
        ORDER BY CASE WHEN s.deskMinutes IS NULL THEN s.startTimeEpochMs ELSE s.endTimeEpochMs END DESC, w.setIndex""")
    suspend fun recentBaselineSets(exercise: Long, before: Long): List<HistoryRow>

    @Query("""SELECT w.exerciseId, e.name AS exerciseName, e.scoringMode AS mode,
        w.weightLbs, w.reps, w.rpe FROM work_sets w
        JOIN sessions s ON s.id=w.sessionId
        JOIN exercises e ON e.id=w.exerciseId
        WHERE s.isHistoricalImport=0 AND s.endTimeEpochMs IS NOT NULL
        AND w.isCompleted=1 AND w.setType!='WARMUP' AND w.reps IS NOT NULL AND w.reps > 0
        AND ((s.deskMinutes IS NULL AND s.startTimeEpochMs>=:start AND s.startTimeEpochMs<:end)
          OR (s.deskMinutes IS NOT NULL AND s.endTimeEpochMs>=:start AND s.endTimeEpochMs<:end))""")
    suspend fun dayWorkingSets(start: Long, end: Long): List<LoggedEffortRow>

    @Query("""SELECT * FROM sessions WHERE isHistoricalImport=0 AND endTimeEpochMs IS NOT NULL
        AND ((deskMinutes IS NULL AND startTimeEpochMs>=:start AND startTimeEpochMs<:end)
          OR (deskMinutes IS NOT NULL AND endTimeEpochMs>=:start AND endTimeEpochMs<:end))
        ORDER BY startTimeEpochMs DESC""")
    suspend fun completedInRange(start: Long, end: Long): List<WorkoutSessionEntity>

    @Query("""SELECT COUNT(*) FROM work_sets w JOIN sessions s ON s.id=w.sessionId
        WHERE s.isHistoricalImport=0 AND s.endTimeEpochMs IS NOT NULL
        AND w.isCompleted=1 AND w.setType!='WARMUP'
        AND ((s.deskMinutes IS NULL AND s.startTimeEpochMs>=:start AND s.startTimeEpochMs<:end)
          OR (s.deskMinutes IS NOT NULL AND s.endTimeEpochMs>=:start AND s.endTimeEpochMs<:end))""")
    suspend fun workingSetCountInRange(start: Long, end: Long): Int
}

data class LoggedEffortRow(
    val exerciseId: Long,
    val exerciseName: String,
    val mode: Mode,
    val weightLbs: Double?,
    val reps: Int?,
    val rpe: Double?
)

data class HistoryTotals(val sessionId: Long, val setCount: Int, val volume: Double)

data class HistoryRow(@Embedded val set: WorkoutSetEntity, val started: Long)

@Dao
interface DayDao {
    @Upsert suspend fun save(snapshot: DailyGarminSnapshotEntity)
    @Query("SELECT * FROM daily WHERE dateIso=:date") suspend fun day(date: String): DailyGarminSnapshotEntity?
    @Upsert suspend fun save(log: DeskBreakLogEntity)
    @Query("SELECT * FROM breaks WHERE dateIso=:date ORDER BY timestampEpochMs DESC,id DESC LIMIT 1")
    suspend fun latest(date: String): DeskBreakLogEntity?
    @Query("SELECT * FROM daily ORDER BY dateIso DESC") suspend fun all(): List<DailyGarminSnapshotEntity>
    @Query("SELECT * FROM daily WHERE dateIso BETWEEN :fromDate AND :toDate ORDER BY dateIso ASC")
    suspend fun range(fromDate: String, toDate: String): List<DailyGarminSnapshotEntity>
    @Query("SELECT dateIso FROM daily WHERE dayScore >= 100.0 AND dateIso <= :upTo ORDER BY dateIso DESC")
    suspend fun winningDates(upTo: String): List<String>
    @Query("SELECT DISTINCT dateIso FROM breaks WHERE dateIso BETWEEN :fromDate AND :toDate AND status='COMPLETED'")
    suspend fun breakDates(fromDate: String, toDate: String): List<String>
    @Query("SELECT MAX(lastSyncMs) FROM daily") suspend fun lastSync(): Long?
    @Query("SELECT count(*) FROM breaks WHERE dateIso=:date AND status='COMPLETED'")
    suspend fun completed(date: String): Int
    @Query("SELECT count(*) FROM breaks WHERE dateIso=:date AND status='COMPLETED' AND sessionId IS NULL")
    suspend fun notificationBreaks(date: String): Int
    @Query("""SELECT max(workoutRating) FROM sessions WHERE startTimeEpochMs>=:start
        AND startTimeEpochMs<:end AND isHistoricalImport=0 AND endTimeEpochMs IS NOT NULL
        AND templateId IS NOT NULL AND deskMinutes IS NULL AND workoutRating IS NOT NULL""")
    suspend fun best(start: Long, end: Long): Double?
    // Desk sessions already have a completed break log. Keep equal peaks from distinct efforts.
    @Query("""SELECT peakHr FROM breaks WHERE dateIso=:date AND status='COMPLETED' AND peakHr IS NOT NULL
        UNION ALL SELECT peakHr FROM sessions WHERE startTimeEpochMs>=:start AND startTimeEpochMs<:end
        AND endTimeEpochMs IS NOT NULL AND isHistoricalImport=0 AND deskMinutes IS NULL AND peakHr IS NOT NULL""")
    suspend fun cardioPeaks(date: String, start: Long, end: Long): List<Int>
    @Query("SELECT avg(restingHr) FROM daily WHERE dateIso BETWEEN :fromDate AND :toDate")
    suspend fun resting(fromDate: String, toDate: String): Double?
}
