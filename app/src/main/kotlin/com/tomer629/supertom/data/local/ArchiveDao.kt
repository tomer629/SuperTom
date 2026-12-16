package com.tomer629.supertom.data.local

import androidx.room3.Dao
import androidx.room3.Query

@Dao
interface ArchiveDao {
    @Query("SELECT * FROM seasons") suspend fun seasons(): List<SeasonProfileEntity>
    @Query("SELECT * FROM templates") suspend fun templates(): List<WorkoutTemplateEntity>
    @Query("SELECT * FROM slots") suspend fun slots(): List<WorkoutTemplateExerciseEntity>
    @Query("SELECT * FROM preferences") suspend fun preferences(): List<SetPreference>
    @Query("SELECT * FROM exercises") suspend fun exercises(): List<ExerciseEntity>
    @Query("SELECT * FROM sessions") suspend fun sessions(): List<WorkoutSessionEntity>
    @Query("SELECT * FROM targets") suspend fun targets(): List<PlannedSet>
    @Query("SELECT * FROM work_sets") suspend fun sets(): List<WorkoutSetEntity>
    @Query("SELECT * FROM breaks") suspend fun breaks(): List<DeskBreakLogEntity>
}
