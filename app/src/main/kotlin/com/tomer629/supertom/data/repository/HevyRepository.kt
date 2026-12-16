package com.tomer629.supertom.data.repository

import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.importer.hevy.*
import com.tomer629.supertom.model.Mode
import java.io.Reader
import java.time.ZoneId
import kotlinx.coroutines.*

class HevyRepository(private val db: SuperDatabase) {
    private val dao = db.training()

    suspend fun load(reader: Reader, zone: ZoneId = ZoneId.systemDefault()) = withContext(Dispatchers.IO) {
        db.write {
            val exercises = mutableMapOf<String, Long>()
            importHevy(reader, object : ImportSink {
                override suspend fun begin(key: SessionKey, description: String?): Long? {
                    if (dao.existing(key.title, key.startMs) != null) return null
                    return dao.add(WorkoutSessionEntity(title = key.title, startTimeEpochMs = key.startMs,
                        endTimeEpochMs = key.endMs, isHistoricalImport = true, description = description))
                }

                override suspend fun append(session: Long, set: HevySet) {
                    val exercise = exercises.getOrPut(set.name) {
                        dao.find(set.name)?.id ?: dao.save(ExerciseEntity(name = set.name,
                            muscleGroup = "Unknown", equipmentType = "Unknown", needsReview = true,
                            scoringMode = if (set.weight == null) Mode.BODYWEIGHT_REPS else Mode.E1RM))
                    }
                    dao.save(WorkoutSetEntity(sessionId = session, exerciseId = exercise, setIndex = set.index,
                        setType = set.type, weightLbs = set.weight, reps = set.reps, distanceMiles = set.miles,
                        durationSeconds = set.seconds, rpe = set.rpe, notes = set.notes, supersetId = set.superset))
                }
            }, zone)
        }
    }
}
