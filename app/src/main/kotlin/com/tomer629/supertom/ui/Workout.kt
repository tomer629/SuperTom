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

import com.tomer629.supertom.sensor.MockHrSource

@Composable
fun Workout(screen: Screen, today: Today, session: WorkoutSessionEntity) {
    val home = screen.home
    val scope = rememberCoroutineScope()
    val mock = remember { MockHrSource(scope) }
    val bpm by mock.heartRateBpm.collectAsState()
    var simulate by rememberSaveable { mutableStateOf(true) }
    var threshold by rememberSaveable { mutableIntStateOf(today.recovery) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val paused = session.pausedAt != null
    var pacingPaused by rememberSaveable { mutableStateOf(false) }
    var shotMs by rememberSaveable { mutableLongStateOf(0L) }
    val shot = (shotMs / 1000L).toInt()
    var recovering by rememberSaveable { mutableStateOf(false) }
    var running by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableIntStateOf(0) }
    var edit by remember { mutableStateOf<ExercisePlan?>(null) }
    val elapsed = (session.pausedAt ?: now) - session.startTimeEpochMs - (session.pauseTotal ?: 0)
    val sprint = session.sprint == true && elapsed < 300000
    var sprintNotice by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(simulate) { if (simulate) mock.connect() else mock.disconnect() }
    LaunchedEffect(paused, pacingPaused) {
        var last = System.currentTimeMillis()
        while (isActive) {
            now = System.currentTimeMillis()
            if (!paused && !pacingPaused) {
                if (running) shotMs += (now - last).coerceAtLeast(0)
                if (recovering && (!simulate || (bpm ?: Int.MAX_VALUE) <= threshold)) {
                    recovering = false
                    running = true
                    screen.toast("Recovered • next set")
                }
            }
            last = now
            delay(1000)
        }
    }
    LaunchedEffect(sprint) {
        if (!sprint && session.sprint == true && !sprintNotice) {
            sprintNotice = true
            screen.note = "Five minutes complete" to "Keep lifting or tap Finish to score the session."
        }
    }
    fun update(next: WorkoutSessionEntity) = screen.runTask { home.train.update(next) }
    fun clockOptions() = screen.options(
        (if (pacingPaused) "Resume pacing clock" else "Pause pacing clock") to { pacingPaused = !pacingPaused },
        "Adjust recovery threshold" to { screen.modal = "threshold" },
        (if (simulate) "Disable mock HR" else "Enable mock HR") to { simulate = !simulate }
    )
    val timeColor = when { shot >= 30 -> Red; shot >= 25 -> Amber; else -> Mint }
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
                    Label("♥ ${bpm ?: "—"} BPM   •   MOCK", Red)
                    Label("Recovery ≤ $threshold bpm")
                }
                TextButton({
                    val t = System.currentTimeMillis()
                    update(if (session.pausedAt == null) session.copy(pausedAt = t)
                        else session.copy(pausedAt = null, pauseTotal = (session.pauseTotal ?: 0) + t - session.pausedAt))
                }) { Text(if (paused) "Resume" else "Pause") }
                Button({ screen.modal = "finish" }, enabled = !screen.busy) { Text("Finish") }
            }
            Label(when {
                paused || pacingPaused -> "CLOCK PAUSED   •   ${shot}s"
                recovering -> "RECOVERING   •   Waiting for HR cue"
                running -> "SHOT CLOCK   •   ${shot}s / 30s"
                else -> "SHOT CLOCK   •   30s after recovery"
            }, timeColor)
            LinearProgressIndicator({ (shot/30f).coerceIn(0f,1f) }, Modifier.fillMaxWidth(),
                color = timeColor, trackColor = Track)
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                SetEditor(target, logged, !screen.busy && !paused) { entry ->
                                    screen.runTask {
                                        home.training.log(entry.copy(restOverrunSeconds = shot, supersetId = plan.group))
                                        shotMs = 0L
                                        running = false
                                        recovering = true
                                        if (plan.sets.size + 1 == plan.targets.size) expanded = 0
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(10.dp)) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Finisher Completed")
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
            Button({ threshold = value.toInt(); screen.modal = null }, enabled = value.toIntOrNull() in 40..220) { Text("Apply") }
        }
        "exit", "finish" -> DialogCard("Finish workout?", { screen.modal = null }) {
            val remaining = screen.plans.count { !it.complete || it.skipped }
            Text("$remaining incomplete or skipped exercises. The score uses the entire plan.")
            Button({
                screen.modal = null
                screen.runTask(false) {
                    home.finish(session.id, System.currentTimeMillis())
                    val finished = home.train.session(session.id)
                    screen.reload()
                    screen.box = finished
                }
            }) { Text("Finish and score") }
            if (screen.plans.all { it.sets.isEmpty() }) TextButton({
                screen.modal = null
                screen.runTask { home.remove(session) }
            }) { Text("Discard empty workout") }
        }
    }
}

@Composable
private fun SetEditor(t: PlannedSet, done: WorkoutSetEntity?, enabled: Boolean, complete: (WorkoutSetEntity) -> Unit) {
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
        Entry("lb", lbs, { lbs = it }, Modifier.weight(1f), true)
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
