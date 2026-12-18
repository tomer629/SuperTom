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

@Composable
fun History(screen: Screen, today: Today) {
    var dates by remember { mutableStateOf(emptyList<String>()) }
    var sessions by remember { mutableStateOf(emptyMap<String, List<WorkoutSessionEntity>>()) }
    var scores by remember { mutableStateOf(emptyMap<String, DailyGarminSnapshotEntity>()) }
    var remove by remember { mutableStateOf<WorkoutSessionEntity?>(null) }
    LaunchedEffect(screen.version) {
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
                Panel(Modifier.combinedClickable(onClick = { screen.box = session }, onLongClick = {
                    screen.options("View Box Score" to { screen.box = session },
                        "Export JSON" to { screen.save(session.id) },
                        "Export CSV" to { screen.save(session.id, true) },
                        "Delete session" to { remove = session })
                })) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Title(session.title, Modifier.weight(1f), 16)
                        Title(when {
                            session.deskMinutes != null -> "Desk break"
                            session.isHistoricalImport -> "Hevy"
                            else -> session.workoutRating.fmt()
                        })
                    }
                    Label(stamp(session.startTimeEpochMs) +
                        if ((session.prCount ?: 0) > 0) "    ★ ${session.prCount} PR" else "", Mint)
                }
            }
        }
    }
    remove?.let { session ->
        DialogCard("Delete ${session.title}?", { remove = null }) {
            Text("This removes the session and its sets permanently.")
            Button({ screen.runTask { screen.home.remove(session) }; remove = null }) { Text("Delete permanently") }
        }
    }
}

@Composable
fun BoxScore(screen: Screen, data: Today, session: WorkoutSessionEntity) {
    val score = session.workoutRating
    val level = when {
        session.deskMinutes != null -> "Desk break"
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
    var details by remember { mutableStateOf(emptyList<String>()) }
    var skips by remember { mutableStateOf<Int?>(null) }
    var overruns by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(session.id) {
        val sets = screen.home.train.sets(session.id)
        overruns = sets.count { it.restOverrunSeconds >= 30 }
        skips = screen.home.plans(session).count { it.sets.isEmpty() }
        details = sets.groupBy { it.exerciseId }.map { (id, rows) ->
            screen.home.train.exercise(id).name + "   •   " + rows.joinToString("   ") {
                (it.weightLbs?.let { lbs -> "${lbs.fmt()} lb × " } ?: "") + (it.reps?.toString() ?: "—")
            }
        }
    }
    val summaries = listOf(
        "${session.execution?.times(100).fmt()}% of planned reps, capped per lift",
        "${session.outputRatio?.minus(1)?.times(100).fmt()}% vs rolling baseline",
        "${session.prCount ?: "—"} PRs" + if (session.finisherCompleted) " + finisher" else "",
        "${overruns ?: "…"} clock overruns  •  ${skips ?: "…"} skipped")
    val name = data.settings.displayName
    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Title("$name   /   Box Score")
        Panel(accent = Mint) {
            Label("${session.title}   •   ${stamp(session.startTimeEpochMs)}")
            if (score != null) Row(Modifier.align(Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                Text(score.fmt(), fontWeight = FontWeight.Black, fontSize = 54.sp, color = Mint)
                Text(" / 158.3", color = Muted)
            }
            Title(level, Modifier.align(Alignment.CenterHorizontally))
            if (score != null || session.deskMinutes != null) Label("Day Score   $delta", Cyan, Modifier.align(Alignment.CenterHorizontally))
        }
        if (score != null) {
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
        val context = androidx.compose.ui.platform.LocalContext.current
        OutlinedButton({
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
        }, Modifier.fillMaxWidth()) { Text("Share Box Score") }
        details.forEach { Label(it) }
    }
}
