package com.tomer629.supertom.data.repository

import com.google.gson.GsonBuilder
import com.tomer629.supertom.data.local.*
import java.io.Writer
import kotlinx.coroutines.*

class Archive(private val db: SuperDatabase) {
    private val json = GsonBuilder().serializeNulls().create()

    suspend fun export(out: Writer, sessionId: Long? = null, csv: Boolean = false) = withContext(Dispatchers.IO) {
        val dao = db.archive()
        val train = db.training()
        // Snapshot all Room tables together. Credentials live exclusively in Android Keystore-backed storage.
        val payload = db.write {
            if (sessionId == null) linkedMapOf(
                "schemaVersion" to 3, "settings" to train.settings(), "seasons" to dao.seasons(),
                "exercises" to dao.exercises(), "templates" to dao.templates(), "slots" to dao.slots(),
                "preferences" to dao.preferences(), "sessions" to dao.sessions(), "targets" to dao.targets(),
                "work_sets" to dao.sets(), "daily" to db.days().all(), "breaks" to dao.breaks()
            ) else {
                val sets = train.sets(sessionId)
                val targets = train.targets(sessionId)
                val ids = (sets.map { it.exerciseId } + targets.map { it.exerciseId }).distinct()
                val exercises = ids.associateWith { train.exercise(it).name }
                val session = train.session(sessionId)
                if (csv) {
                    out.write("title,start_epoch_ms,exercise,set_index,set_type,weight_lbs,reps,rpe,distance_miles,duration_seconds,rating\r\n")
                    for (s in sets) {
                        val fields = listOf(session.title, session.startTimeEpochMs, exercises[s.exerciseId],
                            s.setIndex, s.setType, s.weightLbs, s.reps, s.rpe, s.distanceMiles, s.durationSeconds, session.workoutRating)
                        out.write(fields.joinToString(",") { quoted(it) } + "\r\n")
                    }
                    null
                } else mapOf("session" to session, "targets" to targets, "exercises" to exercises, "sets" to sets)
            }
        }
        if (payload != null) json.toJson(payload, out)
        out.flush()
    }

    private fun quoted(value: Any?): String {
        var text = value?.toString().orEmpty()
        if (value is String && text.trimStart().firstOrNull() in listOf('=', '+', '-', '@')) text = "'$text"
        return "\"" + text.replace("\"", "\"\"") + "\""
    }
}
