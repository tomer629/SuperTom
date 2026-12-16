package com.tomer629.supertom.data.local

import com.tomer629.supertom.model.Mode
import com.tomer629.supertom.model.Mode.*

/** Always called inside a write transaction. The settings row marks a completed seed. */
internal suspend fun TrainingDao.seed() {
    if (settings() != null) return
    val season = save(SeasonProfileEntity(
        name = "Winter Indoor", weeklyLiftingFloor = 3, weeklyLiftingBonus = 4,
        dailyDeskBreakTarget = 4, dailyStepFloor = 6000,
        equipmentTagsJson = """["fixed_dumbbells","bench","trx","bands","bodyweight"]"""
    ))
    val a = add(WorkoutTemplateEntity(seasonProfileId = season, slot = "A", name = "Push + Quads + Core"))
    val b = add(WorkoutTemplateEntity(seasonProfileId = season, slot = "B", name = "Pull + Posterior Chain + Delts"))
    suspend fun lift(template: Long, position: Int, name: String, group: String, equipment: String,
                     mode: Mode, range: IntRange, style: String = "standard",
                     swap: Long? = null, tempo: String? = null) {
        val id = save(ExerciseEntity(name = name, muscleGroup = group, equipmentType = equipment,
            scoringMode = mode, tempoNote = tempo, swapGroupId = swap))
        save(WorkoutTemplateExerciseEntity(template, position, id, range.first, range.last, style = style,
            supersetGroupId = if (style == "superset") "B_SUP_1" else null))
    }
    val db = "fixed_dumbbells"
    lift(a, 1, "Bench Press (Dumbbell)", "Chest", db, TOTAL_EFFECTIVE_VOLUME, 8..15, "dropset")
    lift(a, 2, "Bulgarian Split Squat", "Quads", db, E1RM, 6..10)
    lift(a, 3, "Arnold Press (Dumbbell)", "Shoulders", db, TOTAL_EFFECTIVE_VOLUME, 8..15, "dropset")
    lift(a, 4, "Triceps Extension (Suspension)", "Triceps", "trx", BODYWEIGHT_REPS, 8..15, swap = 1)
    lift(a, 5, "TRX Fallout", "Core", "trx", BODYWEIGHT_REPS, 6..12)
    lift(b, 1, "Pull Up", "Back", "bodyweight", BODYWEIGHT_REPS, 1..8, swap = 2)
    lift(b, 2, "Kickstand RDL (Dumbbell)", "Hamstrings", db, E1RM, 6..10)
    lift(b, 3, "Tripod Row", "Back", db, TOTAL_EFFECTIVE_VOLUME, 8..15, tempo = "2-3s eccentric, 1s pause")
    lift(b, 4, "Face Pull", "Shoulders", "bands", TOTAL_EFFECTIVE_VOLUME, 12..20, "superset")
    lift(b, 5, "Banded Lateral Raise", "Shoulders", "bands", TOTAL_EFFECTIVE_VOLUME, 12..20, "superset")
    lift(b, 6, "Cross Body Hammer Curl", "Biceps", db, TOTAL_EFFECTIVE_VOLUME, 8..15, "dropset", 3)
    save(ExerciseEntity(name = "Triceps Pushdown", muscleGroup = "Triceps", equipmentType = "bands",
        scoringMode = TOTAL_EFFECTIVE_VOLUME, swapGroupId = 1))
    save(ExerciseEntity(name = "Low Row (Suspension)", muscleGroup = "Back", equipmentType = "trx",
        scoringMode = BODYWEIGHT_REPS, swapGroupId = 2))
    save(ExerciseEntity(name = "Bicep Curl (Suspension)", muscleGroup = "Biceps", equipmentType = "trx",
        scoringMode = BODYWEIGHT_REPS, swapGroupId = 3))
    save(AppSettingsEntity(activeSeasonProfileId = season))
}
