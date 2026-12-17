package com.tomer629.supertom.update

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.Writer
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// Keep partial exports out of the timestamped backups, including on cancellation or a full disk.
internal suspend fun saveUpdateBackup(dir: File, export: suspend (Writer) -> Unit): File {
    val pending = File.createTempFile("update-", ".partial", dir)
    try {
        pending.outputStream().use { stream ->
            val writer = stream.bufferedWriter()
            export(writer)
            writer.flush()
            stream.fd.sync()
        }
        currentCoroutineContext().ensureActive()
        checkBackup(pending)
        val final = File(dir, "SuperTom-${System.currentTimeMillis()}.json")
        Files.move(pending.toPath(), final.toPath(), StandardCopyOption.ATOMIC_MOVE)
        return final
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        throw UpdateError("Backup failed. Check storage space. The update was stopped.")
    } finally {
        pending.delete()
    }
}

private fun checkBackup(file: File) {
    val required = mutableSetOf("schemaVersion", "settings", "seasons", "exercises", "templates",
        "slots", "preferences", "sessions", "targets", "work_sets", "daily", "breaks")
    JsonReader(file.bufferedReader()).use { reader ->
        reader.beginObject()
        while (reader.hasNext()) {
            val key = reader.nextName()
            if (key in required) {
                val expected = when (key) {
                    "schemaVersion" -> JsonToken.NUMBER
                    "settings" -> JsonToken.BEGIN_OBJECT
                    else -> JsonToken.BEGIN_ARRAY
                }
                check(reader.peek() == expected)
                required.remove(key)
            }
            reader.skipValue()
        }
        reader.endObject()
        check(required.isEmpty() && reader.peek() == JsonToken.END_DOCUMENT)
    }
}
