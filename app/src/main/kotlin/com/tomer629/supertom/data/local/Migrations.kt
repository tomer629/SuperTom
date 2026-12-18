package com.tomer629.supertom.data.local

import androidx.room3.migration.Migration
import androidx.sqlite.execSQL

fun ExerciseEntity.weightLabel() = when (equipmentType) {
    "fixed_dumbbells", "dumbbells" -> "lb per dumbbell"
    "bands" -> "Band resistance (lb)"
    else -> "Weight (lb)"
}

val dailyUse = Migration(2, 3) { db ->
    for (field in listOf("prCount INTEGER", "dayDelta REAL", "sprint INTEGER", "pausedAt INTEGER",
        "pauseTotal INTEGER", "execution REAL", "outputRatio REAL")) {
        db.execSQL("ALTER TABLE sessions ADD COLUMN $field")
    }
    db.execSQL("ALTER TABLE targets ADD COLUMN skipped INTEGER")
    for (field in listOf("stress", "lastSyncMs", "lastMovementMs")) {
        db.execSQL("ALTER TABLE daily ADD COLUMN $field INTEGER")
    }
}

// Leave the old compound exercise intact for completed and in-progress sessions.
val splitBands = Migration(1, 2) { db ->
    db.execSQL("ALTER TABLE slots ADD COLUMN supersetGroupId TEXT")
    val plans = """SELECT s.templateId FROM slots s JOIN exercises e ON e.id=s.exerciseId
        JOIN templates t ON t.id=s.templateId JOIN seasons p ON t.seasonProfileId=p.id
        WHERE t.slot='B' AND p.name='Winter Indoor' AND s.position=4
        AND e.name='Face Pull + Banded Lateral Raise'"""
    for (name in listOf("Face Pull", "Banded Lateral Raise")) {
        db.execSQL("""INSERT OR IGNORE INTO exercises(name,muscleGroup,equipmentType,scoringMode,needsReview)
            VALUES('$name','Shoulders','bands','TOTAL_EFFECTIVE_VOLUME',0)""")
        db.execSQL("""UPDATE exercises SET equipmentType='bands', scoringMode='TOTAL_EFFECTIVE_VOLUME',
            muscleGroup='Shoulders', needsReview=0 WHERE name='$name' AND needsReview=1""")
    }
    db.execSQL("UPDATE slots SET position=6 WHERE position=5 AND templateId IN ($plans)")
    db.execSQL("""INSERT INTO slots(templateId,position,exerciseId,minReps,maxReps,setCount,style,targetRpe,supersetGroupId)
        SELECT templateId,5,(SELECT id FROM exercises WHERE name='Banded Lateral Raise'),minReps,maxReps,
        setCount,'superset',targetRpe,'B_SUP_1' FROM slots WHERE position=4 AND templateId IN ($plans)""")
    db.execSQL("""UPDATE slots SET exerciseId=(SELECT id FROM exercises WHERE name='Face Pull'),
        supersetGroupId='B_SUP_1' WHERE position=4 AND templateId IN ($plans)""")
}

val liveSensor = Migration(3, 4) { db ->
    db.execSQL("ALTER TABLE settings ADD COLUMN sensorAddress TEXT")
    db.execSQL("ALTER TABLE settings ADD COLUMN sensorName TEXT")
}

val cardioPeaks = Migration(5, 6) { db ->
    db.execSQL("ALTER TABLE sessions ADD COLUMN peakHr INTEGER")
    db.execSQL("ALTER TABLE breaks ADD COLUMN peakHr INTEGER")
}

val deskLibrary = Migration(4, 5) { db ->
    db.execSQL("ALTER TABLE sessions ADD COLUMN deskMinutes INTEGER")
    db.execSQL("ALTER TABLE breaks ADD COLUMN sessionId INTEGER REFERENCES sessions(id) ON DELETE CASCADE")
    db.execSQL("CREATE UNIQUE INDEX index_breaks_sessionId ON breaks(sessionId)")
}
