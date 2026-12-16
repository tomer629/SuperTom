package com.tomer629.supertom

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.data.repository.*
import com.tomer629.supertom.sensor.MockHrSource
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    private val database by lazy { SuperDatabase.open(applicationContext) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = Color(0xFF0C1116), surface = Color(0xFF121A21), primary = Color(0xFF76EDBE)
            )) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Verification(remember { TrainingRepository(database) })
                }
            }
        }
    }
    override fun onDestroy() {
        database.close()
        super.onDestroy()
    }
}

@Composable
private fun Verification(repo: TrainingRepository) {
    val settings by repo.settings.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    val mock = remember { MockHrSource(scope) }
    val bpm by mock.heartRateBpm.collectAsState()
    var templates by remember { mutableStateOf(emptyList<WorkoutTemplateEntity>()) }
    var selected by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    var plans by remember { mutableStateOf(emptyList<Preview>()) }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(repo) {
        repo.initialize()
        templates = repo.templates()
        mock.connect()
    }
    LaunchedEffect(templates, selected) {
        templates.getOrNull(selected)?.let { plans = repo.preview(it.id, System.currentTimeMillis()) }
    }
    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(settings?.displayName ?: "SUPERTOM", style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Black)
        Text("MILESTONE 1    /    OFFLINE CHECK", style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary)
        if (plans.isEmpty()) {
            Text("Loading local workout plans…")
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            templates.forEachIndexed { i, template ->
                FilterChip(selected == i, {
                    if (i != selected) { position = 0; selected = i; plans = emptyList() }
                }, label = { Text("Workout ${template.slot}") }, enabled = !saving)
            }
        }
        val item = plans[position]
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("SMART REPS    /    ${position + 1} OF ${plans.size}",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(item.exercise.name, style = MaterialTheme.typography.titleLarge)
                Text(item.exercise.weightLabel())
                Text("Adjust a set to pin its target. Auto follows your recent workouts.",
                    style = MaterialTheme.typography.bodyMedium)
                item.reps.forEachIndexed { index, reps ->
                    val rule = item.rules[index]
                    fun update(value: Int?) {
                        saving = true
                        scope.launch {
                            try {
                                repo.customize(SetPreference(item.exercise.id, index, value,
                                    rule.plannedLbs, rule.min, rule.max, rule.targetRpe))
                                plans = repo.preview(item.slot.templateId, System.currentTimeMillis())
                            } finally { saving = false }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Set ${index + 1}", Modifier.weight(1f))
                        TextButton({ update(reps - 1) }, enabled = !saving && reps > 1) { Text("−") }
                        Text(reps.toString(), style = MaterialTheme.typography.titleLarge)
                        TextButton({ update(reps + 1) }, enabled = !saving) { Text("+") }
                        TextButton({ update(null) }, enabled = !saving && rule.override != null) {
                            Text(if (rule.override == null) "Auto" else "Reset")
                        }
                    }
                }
                Button({ position = (position + 1) % plans.size }, Modifier.fillMaxWidth(), enabled = !saving) {
                    Text("Next exercise")
                }
            }
        }
        Text("Room connected   •   Mock HR  ${bpm ?: "…"} bpm",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
}
