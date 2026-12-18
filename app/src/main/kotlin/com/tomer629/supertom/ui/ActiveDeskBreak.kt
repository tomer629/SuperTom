package com.tomer629.supertom.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.data.repository.*
import com.tomer629.supertom.model.*
import com.tomer629.supertom.sync.dismiss
import kotlinx.coroutines.delay

@Composable
fun ActiveDeskBreak(screen: Screen, data: Today, session: WorkoutSessionEntity) {
    val live = screen.app.workout
    val paused = session.pausedAt != null
    val current = screen.plans.firstOrNull { !it.complete }
    val logged = screen.plans.count { it.sets.isNotEmpty() }
    val enabled = !screen.busy && !paused
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(session) {
        live.deskSession = session
        live.pause(paused, live.pacingPaused)
        while (true) {
            now = System.currentTimeMillis()
            delay(250)
        }
    }
    val remaining = session.deskRemaining(now)
    fun pause() = screen.runTask {
        val time = System.currentTimeMillis()
        screen.home.train.update(if (session.pausedAt == null) session.copy(pausedAt = time)
            else session.copy(pausedAt = null, pauseTotal = (session.pauseTotal ?: 0) + time - session.pausedAt))
    }
    fun finish() = screen.runTask {
        val delta = screen.home.finishDeskBreak(session.id, System.currentTimeMillis(), live.peakFor(session.id))
        live.end()
        dismiss(screen.app)
        screen.modal = null
        screen.toast("${session.title} saved   +${delta.fmt()} pts")
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label("DESK BREAK", Cyan)
                Title(session.title)
            }
            TextButton({ screen.modal = "exit" }) { Text("Exit") }
        }
        Panel(accent = if (paused) Amber else Mint) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(duration(remaining + 999), fontSize = 36.sp, fontWeight = FontWeight.Bold, color = Mint)
                Spacer(Modifier.weight(1f))
                Label(when {
                    live.simulate -> "SIM  ${live.bpm ?: "--"} bpm"
                    live.bpm != null -> "${live.bpm} bpm"
                    live.stale -> "HR stale"
                    else -> "HR offline"
                }, Cyan)
                TextButton({ pause() }, enabled = !screen.busy) { Text(if (paused) "Resume" else "Pause") }
            }
            LinearProgressIndicator({ 1f - remaining / (requireNotNull(session.deskMinutes) * 60000f) },
                Modifier.fillMaxWidth(), color = Mint, trackColor = Track)
            Label(when {
                paused -> "Paused"
                remaining == 0L -> "Time's up. Log your reps, then finish."
                else -> "$logged of ${screen.plans.size} exercises logged"
            })
        }
        if (current != null) key(current.position) {
            val target = current.targets.single()
            val exercise = current.exercise
            val move = DeskBreaks.moves[exercise.name]
            val weighted = target.mode != Mode.BODYWEIGHT_REPS
            var reps by rememberSaveable { mutableStateOf(target.reps.toString()) }
            var load by rememberSaveable { mutableStateOf(target.plannedLbs?.toString().orEmpty()) }
            val valid = reps.toIntOrNull() in 1..999 && (load.isBlank() || (load.toDoubleOrNull() ?: 0.0) > 0)
            Panel {
                Label("MOVE ${current.position} OF ${screen.plans.size}   /   ${exercise.muscleGroup}", Cyan)
                Text(exercise.name, fontWeight = FontWeight.Bold, fontSize = 21.sp)
                move?.let { Text(it.cue, color = Muted) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Entry("Reps", reps, { reps = it }, Modifier.weight(1f))
                    if (weighted) Entry(exercise.weightLabel(), load, { load = it }, Modifier.weight(1.5f), true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton({
                        screen.runTask { screen.home.advanceDeskBreak(session.id, current.position, null) }
                    }, enabled = enabled) { Text("Skip") }
                    Button({
                        screen.runTask {
                            screen.home.advanceDeskBreak(session.id, current.position, reps.toInt(), load.toDoubleOrNull())
                        }
                    }, Modifier.weight(1f), enabled = enabled && valid) { Text("Log reps") }
                }
            }
        }
        if (current == null && logged == 0) Text("No reps logged. Exit to choose another break.")
        if (logged > 0) {
            Button({ if (current == null) finish() else screen.modal = "exit" },
                Modifier.fillMaxWidth(), enabled = !screen.busy) { Text("Finish break") }
        }
        WorkoutAccess(screen, session, data.recovery, data.settings)
        screen.plans.filter { it.complete }.forEach { plan ->
            val set = plan.sets.firstOrNull()
            Label(plan.exercise.name + "   /   " + if (set == null) "Skipped"
                else (set.weightLbs?.let { "${it.fmt()} lb x " } ?: "") + "${set.reps} reps")
        }
    }
    if (screen.modal == "exit") DialogCard("End desk break?", { screen.modal = null }) {
        Text("Only logged sets are saved. Discarding removes this break and its sets.")
        if (logged > 0) Button({ finish() }, enabled = !screen.busy) { Text("Save and finish") }
        OutlinedButton({
            screen.runTask {
                screen.home.remove(session)
                live.end()
                screen.modal = null
            }
        }, enabled = !screen.busy) { Text("Discard break") }
    }
}
