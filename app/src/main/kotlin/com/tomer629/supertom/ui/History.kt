package com.tomer629.supertom.ui

import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.tomer629.supertom.*
import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.data.repository.*
import com.tomer629.supertom.model.*
import com.tomer629.supertom.scoring.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val shortDate = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)
private val fullDate = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy  •  h:mm a", Locale.US)

private fun WorkoutSessionEntity.timestamp(format: DateTimeFormatter) =
    Instant.ofEpochMilli(startTimeEpochMs).atZone(ZoneId.systemDefault()).format(format)


@Composable
fun History(screen: Screen, today: Today) {
    var totals by remember { mutableStateOf(emptyMap<Long, HistoryTotals>()) }
    var dates by remember { mutableStateOf(emptyList<String>()) }
    var sessions by remember { mutableStateOf(emptyMap<String, List<WorkoutSessionEntity>>()) }
    var scores by remember { mutableStateOf(emptyMap<String, DailyGarminSnapshotEntity>()) }
    var remove by remember { mutableStateOf<WorkoutSessionEntity?>(null) }
    LaunchedEffect(screen.version) {
        totals = screen.home.train.historyTotals().associateBy { it.sessionId }
        sessions = screen.home.train.completed().groupBy { instantDate(it.startTimeEpochMs).toString() }
        scores = screen.home.days.all().associateBy { it.dateIso }
        dates = (sessions.keys + scores.keys).sortedDescending()
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
        item { Title("${today.settings.displayName}   /   History") }
        dates.forEach { date ->
            item {
                val daily = scores[date]
                Label(date + (daily?.let { "     DAY SCORE  ${it.dayScore.fmt()}   •   ${it.steps} steps" } ?: ""), Cyan)
                if (sessions[date].isNullOrEmpty()) Label("No workouts logged")
            }
            items(sessions[date].orEmpty(), key = { it.id }) { session ->
                Panel(Modifier.combinedClickable(onClick = { screen.openBox(session, expanded = false) }, onLongClick = {
                    screen.options("View Box Score" to { screen.openBox(session, expanded = false) },
                        "Export JSON" to { screen.save(session.id) },
                        "Export CSV" to { screen.save(session.id, true) },
                        "Delete session" to { remove = session })
                }), dense = true) {
                    HistoryCard(session, totals[session.id])
                }
            }
        }
    }
    remove?.let { DeleteSession(screen, it) { remove = null } }
}

@Composable
private fun HistoryCard(session: WorkoutSessionEntity, totals: HistoryTotals?) {
    val count = totals?.setCount ?: 0
    val summary = listOfNotNull(session.timestamp(shortDate), session.activeDuration(),
        if (count == 1) "1 set" else "$count sets", totals?.volume?.volumeLabel()).joinToString(" • ")
    Column(Modifier.padding(horizontal = 7.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(session.title, Modifier.weight(1f), color = Color.White, fontWeight = FontWeight.Bold,
                fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            when {
                session.deskMinutes != null -> Label("Desk break", Cyan)
                session.isQuickSet() -> Label("Quick set", Cyan)
                session.isHistoricalImport -> Label("Hevy", Muted,
                    Modifier.background(Track, Shape).padding(horizontal = 7.dp, vertical = 2.dp))
                else -> Text(session.workoutRating.fmt(), color = Mint, fontWeight = FontWeight.Bold)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(summary, Modifier.weight(1f, fill = false), color = Muted, fontSize = 11.sp,
                lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if ((session.prCount ?: 0) > 0) Label(" • ★ ${session.prCount} PR", Mint)
        }
    }
}

@Composable
private fun DeleteSession(screen: Screen, session: WorkoutSessionEntity, dismiss: () -> Unit) {
    DialogCard("Delete ${session.title}?", dismiss) {
        Text("This removes the session and its sets permanently.")
        Button({
            screen.runTask {
                screen.home.remove(session)
                screen.box = null
                dismiss()
            }
        }) { Text("Delete permanently") }
    }
}

@Composable
fun BoxScore(screen: Screen, data: Today, session: WorkoutSessionEntity) {
    var expanded by rememberSaveable(session.id) { mutableStateOf(screen.expandBreakdown) }
    var deleting by remember { mutableStateOf(false) }
    val score = session.workoutRating
    val level = when {
        session.deskMinutes != null -> "Desk break"
        session.isQuickSet() -> "Quick set"
        score == null -> "Hevy import • unrated"
        score >= PERFECT - .00001 -> "Perfect Game"
        score >= 100 -> "Solid Overload"
        session.readinessTierAtStart == Tier.RED -> "Red-Day Recovery"
        score >= 90 -> "Maintenance"
        else -> "Building consistency"
    }
    val delta = session.dayDelta?.let { (if (it >= 0) "+" else "") + it.fmt() + " pts" } ?: "—"
    val parts = listOf(session.compA, session.compB, session.compC, session.compD)
    val names = listOf("Execution", "Output vs Baseline", "Breakthroughs", "Pacing & Focus")
    val colors = listOf(Mint, Cyan, Amber, Mint)
    var sets by remember(session.id) { mutableStateOf(emptyList<WorkoutSetEntity>()) }
    var exercises by remember(session.id) { mutableStateOf(emptyMap<Long, ExerciseEntity>()) }
    var skips by remember { mutableStateOf<Int?>(null) }
    var overruns by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(session.id) {
        val logged = screen.home.train.sets(session.id)
        val completed = logged.filter { it.isCompleted }
        exercises = completed.map { it.exerciseId }.distinct().associateWith { screen.home.train.exercise(it) }
        sets = completed
        overruns = logged.count { it.restOverrunSeconds >= 30 }
        skips = screen.home.plans(session).count { it.sets.isEmpty() }
    }
    val summaries = listOf(
        "${session.execution?.times(100).fmt()}% of planned reps, capped per lift",
        "${session.outputRatio?.minus(1)?.times(100).fmt()}% vs rolling baseline",
        "${session.prCount ?: "—"} PRs" + if (session.finisherCompleted) " + finisher" else "",
        "${overruns ?: "…"} clock overruns  •  ${skips ?: "…"} skipped")
    val name = data.settings.displayName
    val context = LocalContext.current
    val share = {
        val message = buildString {
            appendLine("$name  •  ${session.title}  •  ${instantDate(session.startTimeEpochMs)}")
            appendLine(level)
            if (score != null) {
                appendLine("${score.fmt()} / 158.3    Day Score $delta")
                names.forEachIndexed { i, title -> appendLine("$title   ${parts[i].fmt(3)} / 2.375") }
            }
            session.sessionRpe?.let { appendLine("Session RPE ${it.fmt()}/10") }
        }
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, message)
        }, "Share Box Score"))
    }
    if (deleting) DeleteSession(screen, session) { deleting = false }
    Column {
        Row(Modifier.fillMaxWidth().background(Tile), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ screen.box = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Title("Workout Detail", Modifier.weight(1f))
            IconButton({
                screen.options("Share Box Score" to share,
                    "Export JSON" to { screen.save(session.id) },
                    "Export CSV" to { screen.save(session.id, true) },
                    "Delete session" to { deleting = true })
            }) { Icon(Icons.Default.MoreVert, "More options") }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column {
                Title(session.title)
                Label(session.timestamp(fullDate))
            }
            Stats(session, sets)
            if (score != null || session.deskMinutes != null || session.isQuickSet()) {
                Panel(accent = Mint, dense = true) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        if (score != null) {
                            Text(buildAnnotatedString {
                                withStyle(SpanStyle(Mint, 15.sp, FontWeight.Bold)) { append(score.fmt()) }
                                append(" / 158.3")
                            }, color = Muted, fontSize = 11.sp)
                        }
                        Text(level, Modifier.weight(1f, fill = false).padding(horizontal = 4.dp),
                            fontSize = 11.sp, lineHeight = 13.sp)
                        Label(delta, Cyan)
                        if (score != null) {
                            Row(Modifier.clickable { expanded = !expanded }.padding(4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Label("Breakdown")
                                Text(if (expanded) " ▴" else " ▾", color = Muted, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
            if (score != null && expanded) {
                parts.forEachIndexed { i, value ->
                    Row {
                        Title("[${'A'+i}] ${names[i]}", Modifier.weight(1f), 15)
                        Label("${value.fmt(3)} / 2.375", colors[i])
                    }
                    LinearProgressIndicator({ ((value ?: 0.0)/CAP).toFloat() }, Modifier.fillMaxWidth().height(7.dp),
                        color = colors[i], trackColor = Track)
                    Label(summaries[i])
                }
                Label("Pacing penalty   −${session.pacingPenaltyTotal.fmt(2)}   •   ${overruns ?: "…"} late   •   ${skips ?: "…"} skipped", Amber)
            }
            val split = remember(sets, exercises) {
                muscleSplit(sets.map { exercises.getValue(it.exerciseId).muscleGroup })
            }
            if (split.isNotEmpty()) MuscleSplit(split)
            Title("Workout", size = 17)
            sets.groupBy { it.exerciseId }.forEach { (id, rows) ->
                ExerciseTable(exercises.getValue(id).name, rows)
            }
            Label("SESSION RPE   ${session.sessionRpe?.toInt() ?: "—"} / 10")
            repeat(2) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (i in 1..5) {
                        val effort = row*5 + i
                        FilterChip(session.sessionRpe == effort.toDouble(), {
                            screen.runTask {
                                val updated = session.copy(sessionRpe = effort.toDouble())
                                screen.home.train.update(updated)
                                screen.box = updated
                            }
                        }, { Text(effort.toString()) }, Modifier.weight(1f))
                    }
                }
            }
            Button({ screen.tab = 0; screen.box = null }, Modifier.fillMaxWidth()) { Text("Done - Return to Today") }
            OutlinedButton(share, Modifier.fillMaxWidth()) { Text("Share Box Score") }
        }
    }
}

@Composable
private fun Stats(session: WorkoutSessionEntity, sets: List<WorkoutSetEntity>) {
    val records = session.prCount ?: 0
    val values = listOf("Time" to (session.activeDuration() ?: "—"),
        "Volume" to (sets.volumeLbs().volumeLabel() ?: "—"),
        "Sets" to sets.size.toString(), "Records" to records.toString())
    Panel(dense = true) {
        Row(Modifier.padding(vertical = 3.dp)) {
            values.forEach { (label, value) ->
                Column(Modifier.weight(if (label == "Volume") 1.4f else 1f),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Label(label)
                    Text(buildAnnotatedString {
                        if (label == "Records" && records > 0) withStyle(SpanStyle(Amber)) { append("★ ") }
                        append(value)
                    }, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
        }
    }
}

@Composable
private fun MuscleSplit(split: List<MuscleShare>) {
    var all by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Title("Muscle Split", size = 17)
        for (muscle in if (all) split else split.take(3)) {
            Label(muscle.name)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(6.dp).clip(Shape).background(Track)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(muscle.fraction.toFloat()).background(Cyan, Shape))
                }
                Label("${(muscle.fraction * 100).roundToInt()}%", modifier = Modifier.padding(start = 12.dp))
            }
        }
        if (split.size > 3) Label(if (all) "Show less" else "Show ${split.size - 3} more", Cyan,
            Modifier.clickable { all = !all }.padding(vertical = 5.dp))
    }
}

@Composable
private fun ExerciseTable(name: String, rows: List<WorkoutSetEntity>) {
    val weighted = rows.any { it.weightLbs != null }
    val effort = rows.any { it.rpe != null }
    Column {
        Text(name, color = Cyan, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Row(Modifier.fillMaxWidth().background(Tile).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("SET", Modifier.width(48.dp), color = Muted, fontSize = 10.sp)
            Text(if (weighted) "WEIGHT × REPS" else "REPS", Modifier.weight(1f), color = Muted, fontSize = 10.sp)
            if (effort) Text("RPE", color = Muted, fontSize = 10.sp)
        }
        rows.forEachIndexed { index, set ->
            Row(Modifier.fillMaxWidth().background(if (index % 2 == 0) Base else Tile)
                .heightIn(min = 30.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text((index + 1).toString(), Modifier.width(48.dp), color = Muted, fontSize = 14.sp)
                Text(set.setLabel(), Modifier.weight(1f), fontSize = 14.sp)
                if (effort) Text(set.rpe?.cleanNumber() ?: "—", fontSize = 14.sp)
            }
        }
    }
}
