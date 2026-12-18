package com.tomer629.supertom.ui

import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.tomer629.supertom.*
import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.data.repository.*
import com.tomer629.supertom.model.*
import com.tomer629.supertom.scoring.*
import java.time.*
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*

import com.tomer629.supertom.heartrate.*
import com.tomer629.supertom.voice.*

private data class VoiceUndo(val text: String, val id: Long, val before: ShotClockEngine, val position: Int)

@Composable
fun Workout(screen: Screen, today: Today, session: WorkoutSessionEntity) {
    val home = screen.home
    val live = screen.app.workout
    val clock = live.clock
    val paused = session.pausedAt != null
    val threshold = live.threshold
    val simulate = live.simulate
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var undo by remember { mutableStateOf<VoiceUndo?>(null) }
    LaunchedEffect(undo) { if (undo != null) { delay(5000); undo = null } }
    val list = rememberLazyListState()
    var expanded by rememberSaveable { mutableIntStateOf(0) }
    var edit by remember { mutableStateOf<ExercisePlan?>(null) }
    val elapsed = (session.pausedAt ?: now) - session.startTimeEpochMs - (session.pauseTotal ?: 0)
    val sprint = session.sprint == true && elapsed < 300000
    var sprintNotice by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (isActive) { now = System.currentTimeMillis(); delay(1000) }
    }
    LaunchedEffect(paused) { live.pause(paused, live.pacingPaused) }
    LaunchedEffect(sprint) {
        if (!sprint && session.sprint == true && !sprintNotice) {
            sprintNotice = true
            screen.note = "Five minutes complete" to "Keep lifting or tap Finish to score the session."
        }
    }
    fun update(next: WorkoutSessionEntity) = screen.runTask { home.train.update(next) }
    fun togglePause() {
        val active = screen.active ?: return
        val pausedNow = active.pausedAt != null
        val time = System.currentTimeMillis()
        live.pause(!pausedNow, live.pacingPaused)
        update(if (active.pausedAt == null) active.copy(pausedAt = time)
            else active.copy(pausedAt = null, pauseTotal = (active.pauseTotal ?: 0) + time - active.pausedAt))
    }
    fun clockOptions() = screen.options(
        (if (live.pacingPaused) "Resume pacing clock" else "Pause pacing clock") to { live.pause(paused, !live.pacingPaused) },
        "Reconnect BLE sensor" to { live.restart(true) },
        "Recovery -5 bpm" to { live.threshold = (threshold - 5).coerceAtLeast(40) },
        "Recovery +5 bpm" to { live.threshold = (threshold + 5).coerceAtMost(220) },
        "Adjust recovery threshold" to { screen.modal = "threshold" },
        (if (simulate) "Disable mock HR" else "Enable mock HR") to {
            live.simulate = !simulate
            live.prefs.edit().putBoolean("mock", live.simulate).apply()
            live.restart()
        }
    )
    fun log(plan: ExercisePlan, entry: WorkoutSetEntity, text: String? = null) {
        if (live.sessionPaused || screen.busy) return
        live.tick()
        val before = live.clock
        val working = entry.effort().working
        screen.runTask {
            val id = home.training.log(entry.copy(restOverrunSeconds = if (working) before.overrun else 0,
                supersetId = plan.group))
            if (working) live.clock = before.complete()
            undo = text?.let { VoiceUndo(it, id, before, plan.position) }
            if (text != null) {
                val weight = entry.weightLbs?.let { "${it.fmt()} for " }.orEmpty()
                live.speaker?.say("Logged $weight${entry.reps}." + if (working) " Recovering." else "")
            }
            expanded = if (plan.sets.size + 1 == plan.targets.size) 0 else plan.position
        }
    }
    val weights = remember { mutableStateMapOf<Pair<Long,Int>, String>() }
    fun command(text: String) {
        if (screen.busy || screen.menu.isNotEmpty() || screen.modal != null || edit != null) return
        val cmd = VoiceCommandParser.parse(text) ?: return
        // A stopped activity may not recompose between hands-free commands.
        val active = screen.active ?: return
        if (active.pausedAt != null && cmd != VoiceCommand.Control.RESUME) return
        val ordered = screen.plans.sortedBy { it.complete }
        val remaining = ordered.filterNot { it.complete }
        val current = remaining.find { it.position == expanded } ?: remaining.firstOrNull()
        when (cmd) {
            VoiceCommand.Control.PAUSE -> togglePause()
            VoiceCommand.Control.RESUME -> if (active.pausedAt != null) togglePause()
            VoiceCommand.Control.FINISH -> screen.modal = "finish"
            VoiceCommand.Control.FINISHER -> update(active.copy(finisherCompleted = true))
            VoiceCommand.Control.SKIP, VoiceCommand.Control.NEXT -> {
                val plan = current ?: return
                val next = remaining.getOrNull(remaining.indexOf(plan) + 1) ?: remaining.firstOrNull { it != plan }
                if (cmd == VoiceCommand.Control.SKIP) {
                    if (plan.sets.isNotEmpty()) { live.speaker?.say("Use next exercise instead."); return }
                    screen.runTask { home.change(session.id, plan.position, skip = true) }
                }
                expanded = next?.position ?: 0
                if (next != null) {
                    screen.scope.launch { list.animateScrollToItem(ordered.indexOf(next)) }
                    live.speaker?.say(next.exercise.name)
                }
            }
            is VoiceCommand.Log -> {
                val plan = current ?: return
                val target = plan.targets.first { t -> plan.sets.none { it.setIndex == t.setIndex } }
                val weight = weights[target.exerciseId to target.setIndex]
                log(plan, WorkoutSetEntity(sessionId = session.id, exerciseId = target.exerciseId,
                    setIndex = target.setIndex, reps = cmd.reps, rpe = cmd.rpe,
                    weightLbs = cmd.pounds ?: if (weight == null) target.plannedLbs else weight.toDoubleOrNull(),
                    setType = if (cmd.drop) SetType.DROPSET else SetType.NORMAL), text)
            }
        }
    }
    SideEffect { live.transcript = ::command }
    DisposableEffect(live) { onDispose { live.transcript = {} } }
    val timeColor = when { clock.phase == Phase.OVERRUN -> Red; clock.warning -> Amber; else -> Mint }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label(today.settings.displayName, Cyan)
                Title(session.title, size = 17)
            }
            Title(if (sprint) "5 MIN   ${duration(300000-elapsed)}" else duration(elapsed), size = 20)
        }
        Panel(Modifier.combinedClickable(onClick = { clockOptions() }, onLongClick = { clockOptions() }), timeColor) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val mode = when {
                        simulate -> "MOCK"
                        live.stale -> "STALE"
                        live.bpm == null -> "OFFLINE"
                        else -> "BLE"
                    }
                    Label("${live.bpm ?: "--"} BPM / $mode", Red)
                    Label("Recovery <= $threshold bpm")
                }
                TextButton({ togglePause() }, enabled = !screen.busy) { Text(if (paused) "Resume" else "Pause") }
                Button({ screen.modal = "finish" }, enabled = !screen.busy) { Text("Finish") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(live.label, timeColor, Modifier.weight(1f))
                if (clock.phase in listOf(Phase.SHOT_CLOCK, Phase.OVERRUN, Phase.IDLE, Phase.RECOVERING))
                    TextButton({ live.tick(); live.clock = live.clock.startSet() }, enabled = !screen.busy) { Text("Start set") }
            }
            LinearProgressIndicator({ when (clock.phase) {
                Phase.OVERRUN -> 1f
                Phase.SHOT_CLOCK -> clock.seconds/30f
                else -> 0f
            } }, Modifier.fillMaxWidth(), color = timeColor, trackColor = Track)
        }
        WorkoutAccess(screen, session, today.recovery, today.settings)
        LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(screen.plans.sortedBy { it.complete }, key = { it.position }) { plan ->
                val link = plan.group != null
                val open = expanded == plan.position
                val exercise = plan.exercise
                fun options() {
                    val choices = mutableListOf<Pair<String, () -> Unit>>()
                    if (plan.sets.isEmpty()) {
                        choices.add("Swap exercise" to {
                            screen.runTask(false) {
                                val swaps = exercise.swapGroupId?.let { home.train.alternatives(it) }
                                    .orEmpty().filter { it.id != exercise.id }
                                if (swaps.isEmpty()) screen.toast("No matching swap available")
                                else screen.menu = swaps.map { other ->
                                    other.name to { screen.runTask { home.change(session.id, plan.position, swap = other.id) } }
                                }
                            }
                        })
                        choices.add("Adjust sets / pin Smart Reps" to { edit = plan })
                        choices.add((if (plan.skipped) "Restore exercise" else "Mark skipped") to {
                            screen.runTask { home.change(session.id, plan.position, skip = !plan.skipped) }
                        })
                    }
                    choices.add("View Hevy PR history" to {
                        screen.runTask(false) {
                            val rows = home.train.imported(exercise.id)
                            var weight = -1.0
                            var reps = 0
                            val records = rows.asReversed().mapNotNull { row ->
                                val w = row.set.weightLbs ?: 0.0
                                val r = row.set.reps ?: 0
                                if (w <= weight && r <= reps) null else {
                                    weight = maxOf(weight, w)
                                    reps = maxOf(reps, r)
                                    "${instantDate(row.started)}   •   ${w.fmt()} lb × $r"
                                }
                            }
                            screen.note = "Hevy records" to records.asReversed().joinToString("\n").ifEmpty { "No imported sets" }
                        }
                    })
                    screen.menu = choices
                }
                Panel(Modifier.combinedClickable(
                    onClick = { expanded = if (open) 0 else plan.position }, onLongClick = { options() }),
                    when { link -> Cyan; open -> Mint; else -> Track }) {
                    if (link) Label("┃  SUPERSET   •   ${plan.group}", Cyan)
                    if (plan.position == 1 && !plan.complete) Label("SUGGESTED FIRST", Mint)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Title(exercise.name, Modifier.weight(1f), 16)
                        Label(when {
                            plan.skipped -> "SKIPPED"
                            plan.complete -> "✓ DONE"
                            else -> "${plan.sets.size}/${plan.targets.size} SETS"
                        }, if (plan.complete) Mint else Muted)
                    }
                    if (open && !plan.skipped) {
                        Label(exercise.weightLabel() + (exercise.tempoNote?.let { "  •  $it" } ?: ""), Cyan)
                        plan.targets.forEach { target ->
                            val logged = plan.sets.find { it.setIndex == target.setIndex }
                            key(target.exerciseId, target.setIndex, target.reps) {
                                SetEditor(target, logged, !screen.busy && !paused, {
                                    weights[target.exerciseId to target.setIndex] = it
                                }) { entry -> log(plan, entry) }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(10.dp)) }
        }
        undo?.let { item ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.text, Modifier.weight(1f), maxLines = 2)
                TextButton({
                    screen.runTask {
                        check(home.train.undo(session.id, item.id) == 1)
                        live.clock = item.before.copy(paused = paused || live.pacingPaused)
                        expanded = item.position
                        undo = null
                    }
                }, enabled = !screen.busy) { Text("Undo") }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton({
                if (live.voice) { live.voice = false; live.restart() } else screen.modal = "voice"
            }) { Text(if (live.voice) "Mic on" else "Mic") }
            Text("Finisher Completed", Modifier.weight(1f))
            Switch(session.finisherCompleted, { update(session.copy(finisherCompleted = it)) })
        }
    }
    edit?.let { plan -> PlanDialog(home, plan) { count, pins ->
        edit = null
        if (count != null) screen.runTask {
            home.change(session.id, plan.position, count.takeIf { it != plan.targets.size }, pins = pins)
        }
    } }
    when (screen.modal) {
        "threshold" -> DialogCard("Recovery threshold", { screen.modal = null }) {
            var value by remember { mutableStateOf(threshold.toString()) }
            Entry("BPM", value, { value = it })
            Button({ live.threshold = value.toInt(); screen.modal = null }, enabled = value.toIntOrNull() in 40..220) { Text("Apply") }
        }
        "exit", "finish" -> DialogCard("Finish workout?", { screen.modal = null }) {
            val remaining = screen.plans.count { !it.complete || it.skipped }
            Text("$remaining incomplete or skipped exercises. The score uses the entire plan.")
            Button({
                screen.modal = null
                screen.runTask(false) {
                    home.finish(session.id, System.currentTimeMillis(), live.peakFor(session.id))
                    live.end()
                    val finished = home.train.session(session.id)
                    screen.reload()
                    screen.openBox(finished, expanded = true)
                }
            }) { Text("Finish and score") }
            if (screen.plans.all { it.sets.isEmpty() }) TextButton({
                screen.modal = null
                screen.runTask { home.remove(session); live.end() }
            }) { Text("Discard empty workout") }
        }
    }
}

@Composable
private fun SetEditor(t: PlannedSet, done: WorkoutSetEntity?, enabled: Boolean, weightChanged: (String) -> Unit, complete: (WorkoutSetEntity) -> Unit) {
    if (done != null) {
        Label("✓  Set ${t.setIndex+1}    ${done.weightLbs.fmt()} lb × ${done.reps}   •   RPE ${done.rpe.fmt()}   ${if (done.setType == SetType.DROPSET) "Drop" else ""}", Mint)
        return
    }
    var lbs by rememberSaveable { mutableStateOf(t.plannedLbs?.toString().orEmpty()) }
    var reps by rememberSaveable { mutableStateOf(t.reps.toString()) }
    var rpe by rememberSaveable { mutableStateOf("") }
    var drop by rememberSaveable { mutableStateOf(false) }
    val valid = reps.toIntOrNull() in 1..999 && (lbs.isEmpty() || lbs.toDoubleOrNull() != null) &&
        (rpe.isEmpty() || (rpe.toDoubleOrNull() ?: 0.0) in 1.0..10.0)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Label("${t.setIndex+1}")
        Entry("lb", lbs, { lbs = it; weightChanged(it) }, Modifier.weight(1f), true)
        Entry("Reps", reps, { reps = it }, Modifier.weight(1f))
        Entry("RPE", rpe, { rpe = it }, Modifier.weight(.95f), true)
        FilterChip(drop, { drop = !drop }, { Text("Drop", fontSize = 11.sp) })
        FilledIconButton({
            complete(WorkoutSetEntity(sessionId = t.sessionId, exerciseId = t.exerciseId,
                setIndex = t.setIndex, weightLbs = lbs.toDoubleOrNull(), reps = reps.toInt(),
                rpe = rpe.toDoubleOrNull(), setType = if (drop) SetType.DROPSET else SetType.NORMAL))
        }, enabled = enabled && valid) { Text("✓") }
    }
}

@Composable
private fun PlanDialog(home: Dashboard, plan: ExercisePlan, save: (Int?, List<Int?>?) -> Unit) {
    var count by remember { mutableIntStateOf(plan.targets.size) }
    val values = remember { mutableStateListOf<String>().apply { repeat(12) { add("") } } }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(plan.exercise.id) {
        for (pin in home.train.preferences(plan.exercise.id)) {
            if (pin.setIndex in values.indices) values[pin.setIndex] = pin.reps?.toString().orEmpty()
        }
        loaded = true
    }
    DialogCard("Adjust targets", { save(null, null) }) {
        if (!loaded) { CircularProgressIndicator(); return@DialogCard }
        Text("Edits apply now and to future plans. Blank reps use Auto.")
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ count-- }, enabled = count > 1) { Text("−") }
            Text("$count sets")
            TextButton({ count++ }, enabled = count < 12) { Text("+") }
        }
        repeat(count) { i ->
            Entry("Set ${i+1} • current ${plan.targets.getOrNull(i)?.reps ?: "Auto"}", values[i], { values[i] = it })
        }
        Button({ save(count, values.take(count).map { it.toIntOrNull() }) },
            enabled = values.take(count).all { it.isEmpty() || it.toIntOrNull() in 1..999 }) { Text("Save targets") }
    }
}
