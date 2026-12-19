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

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import com.tomer629.supertom.sync.*
import com.tomer629.supertom.update.*

val Mint = Color(0xff5fe69a)
val Cyan = Color(0xff58d9ec)
val Amber = Color(0xffffc264)
val Red = Color(0xffff817c)
val Muted = Color(0xffacc0cc)
val Base = Color(0xff0b121a)
val Tile = Color(0xff182431)
val Track = Color(0xff2c3a49)
val Shape = RoundedCornerShape(16.dp)
fun Double?.fmt(places: Int = 1) = this?.let { "%.${places}f".format(java.util.Locale.US, it) } ?: "—"
fun stamp(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MMM d, yyyy  HH:mm"))
fun duration(ms: Long) = "%02d:%02d".format(ms.coerceAtLeast(0)/60000, ms.coerceAtLeast(0)/1000%60)

class Screen(val app: SuperApp, val scope: CoroutineScope) {
    val home = app.home
    var today by mutableStateOf<Today?>(null)
    var tab by mutableIntStateOf(0)
    var active by mutableStateOf<WorkoutSessionEntity?>(null)
    var plans by mutableStateOf(emptyList<ExercisePlan>())
    var box by mutableStateOf<WorkoutSessionEntity?>(null)
    var expandBreakdown = false
        private set

    fun openBox(session: WorkoutSessionEntity, expanded: Boolean) {
        expandBreakdown = expanded
        box = session
    }

    var menu by mutableStateOf<List<Pair<String, () -> Unit>>>(emptyList())
    var note by mutableStateOf<Pair<String, String>?>(null)
    var modal by mutableStateOf<String?>(null)
    var release by mutableStateOf<Release?>(null)
    var syncing by mutableStateOf(false)
    var syncResult by mutableStateOf<String?>(null)
    var configured by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var version by mutableIntStateOf(0)
    var export: Pair<Long?, Boolean>? = null
    lateinit var saveFile: (String) -> Unit
    fun toast(text: String) = Toast.makeText(app, text, Toast.LENGTH_SHORT).show()
    fun options(vararg items: Pair<String, () -> Unit>) { menu = items.toList() }
    suspend fun reload() {
        val data = home.today()
        val session = home.train.active()
        val items = session?.let { home.plans(it) }.orEmpty()
        configured = withContext(Dispatchers.IO) { runCatching { app.garmin.configured() }.getOrDefault(false) }
        today = data
        active = session
        plans = items
        version++
    }
    fun runTask(reload: Boolean = true, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
                if (reload) reload()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                toast(when (e) {
                    is UpdateError -> e.reason
                    is GarminError -> e.reason
                    else -> "Action failed. Check your input and try again."
                })
            } finally { busy = false }
        }
    }
    fun sync(key: String? = null) {
        if (syncing) return
        if (!configured && key.isNullOrBlank()) {
            modal = "garmin"
            return
        }
        syncing = true
        syncResult = null
        scope.launch {
            try {
                if (!key.isNullOrBlank()) app.garmin.configure(key)
                app.garmin.sync(home, true)
                app.status.edit().putBoolean("offline", false).apply()
                syncResult = "Garmin synced"
                toast("Garmin synced")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                app.status.edit().putBoolean("offline", true).apply()
                val message = (e as? GarminError)?.reason ?: "Sync unavailable. Offline entries are still available."
                syncResult = message
                toast(message)
            } finally { syncing = false; app.changed() }
        }
    }
    fun checkUpdates(manual: Boolean) = scope.launch {
        try {
            release = latest()
            if (manual) {
                if (release != null) modal = "update" else toast("Already up to date")
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            release = null
            if (manual) toast((e as? UpdateError)?.reason ?: "Could not check for updates")
        }
    }
    fun save(id: Long? = null, csv: Boolean = false) {
        export = id to csv
        saveFile("SuperTom-${id ?: "backup"}-${System.currentTimeMillis()}." + if (csv) "csv" else "json")
    }
    fun logBreak(status: BreakStatus) = runTask {
        val delta = home.recordBreak(status, System.currentTimeMillis())
        if (status == BreakStatus.SNOOZED) scheduleSnooze(app)
        dismiss(app)
        toast(when (status) {
            BreakStatus.COMPLETED -> "+${delta.fmt()} pts"
            BreakStatus.SKIPPED -> "Break skipped"
            BreakStatus.SNOOZED -> "Snoozed for 30 minutes"
        })
    }
    fun start(sprint: Boolean = false, templateId: Long? = null) = runTask {
        val data = requireNotNull(today)
        val chosen = templateId ?: data.template.id
        val id = home.training.start(chosen, System.currentTimeMillis(), data.day.readinessTier)
        if (sprint) home.train.update(home.train.session(id).copy(sprint = true))
    }
    fun logQuickSet(exerciseId: Long, reps: Int, weightLbs: Double?, rpe: Double?, onSaved: () -> Unit = {}) = runTask {
        val delta = home.logQuickSet(exerciseId, reps, weightLbs, rpe, System.currentTimeMillis())
        toast("Quick set saved  +${delta.fmt()} pts")
        onSaved()
    }
}

@Composable
fun SuperTom(app: SuperApp) {
    val scope = rememberCoroutineScope()
    val screen = remember { Screen(app, scope) }
    val revision by app.revision.collectAsState()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val item = screen.export
        if (uri != null && item != null) screen.runTask(false) {
            withContext(Dispatchers.IO) {
                requireNotNull(app.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use {
                    Archive(app.home.db).export(it, item.first, item.second)
                }
            }
            screen.toast("Export saved")
        }
    }
    screen.saveFile = { save.launch(it) }
    LaunchedEffect(revision) {
        app.home.training.initialize()
        while (isActive) {
            if (!screen.busy) screen.reload()
            delay(60000)
        }
    }
    LaunchedEffect(Unit) { screen.checkUpdates(false) }
    var library by rememberSaveable { mutableStateOf(false) }
    var startWorkout by rememberSaveable { mutableStateOf(false) }
    val garminSetup = screen.modal == "garmin"
    BackHandler(library || startWorkout || garminSetup || screen.box != null || screen.tab != 0 || screen.active != null) {
        when {
            garminSetup -> screen.modal = null
            screen.box != null -> screen.box = null
            screen.active != null -> screen.modal = "exit"
            startWorkout -> startWorkout = false
            library -> library = false
            else -> screen.tab = 0
        }
    }
    MaterialTheme(colorScheme = darkColorScheme(primary = Mint, onPrimary = Base, background = Base,
        secondary = Cyan, surface = Tile, surfaceContainer = Tile, surfaceVariant = Track,
        onSurface = Color.White, onBackground = Color.White, onSurfaceVariant = Muted)) {
        val data = screen.today
        val session = screen.active
        val box = screen.box
        Scaffold(containerColor = Base, bottomBar = {
            if (!library && !startWorkout && !garminSetup && session == null && box == null) NavigationBar(containerColor = Tile) {
                listOf("Today", "History", "Settings").forEachIndexed { index, label ->
                    NavigationBarItem(screen.tab == index, { screen.tab = index },
                        icon = { BadgedBox(badge = { if (index == 2 && screen.release != null) Badge() }) {
                            Icon(listOf(Icons.Default.Home, Icons.Default.DateRange, Icons.Default.Settings)[index], null)
                        } }, label = { Text(label) }, colors = NavigationBarItemDefaults.colors(
                            indicatorColor = Mint.copy(.14f), selectedIconColor = Mint, selectedTextColor = Mint))
                }
            }
        }) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
                when {
                    data == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    garminSetup -> GarminSetup(screen)
                    box != null -> BoxScore(screen, data, box)
                    session != null -> key(session.id) {
                        if (session.deskMinutes != null) ActiveDeskBreak(screen, data, session)
                        else Workout(screen, data, session)
                    }
                    startWorkout -> StartWorkout(screen, data) { startWorkout = false }
                    library -> DeskBreakLibrary(screen, data) { library = false }
                    screen.tab == 0 -> TodayPage(screen, data, openWorkout = { startWorkout = true }, openBreaks = { library = true })
                    screen.tab == 1 -> History(screen, data)
                    else -> Settings(screen, data)
                }
                if (screen.busy && screen.modal != "update") LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        if (screen.menu.isNotEmpty()) DialogCard("Actions", { screen.menu = emptyList() }) {
            screen.menu.forEach { (title, action) ->
                TextButton({ screen.menu = emptyList(); action() }, Modifier.fillMaxWidth()) { Text(title) }
            }
        }
        screen.note?.let { (title, detail) ->
            DialogCard(title, { screen.note = null }) { Text(detail) }
        }
        if (screen.modal == "update") UpdateDialog(screen)
    }
}

@Composable
fun DialogCard(title: String, close: () -> Unit, block: @Composable ColumnScope.() -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), content = block) },
        confirmButton = { TextButton(close) { Text("Close") } })
}

@Composable
fun Panel(modifier: Modifier = Modifier, accent: Color = Track, dense: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().background(Tile, Shape).border(1.dp, accent, Shape)
        .padding(if (dense) 6.dp else 13.dp),
        verticalArrangement = Arrangement.spacedBy(if (dense) 2.dp else 8.dp), content = content)
}

@Composable
fun Title(text: String, modifier: Modifier = Modifier, size: Int = 20) =
    Text(text, modifier, fontSize = size.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
fun Label(text: String, color: Color = Muted, modifier: Modifier = Modifier) =
    Text(text, modifier, color = color, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 15.sp)

@Composable
fun Entry(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, decimal: Boolean = false) {
    OutlinedTextField(value, { input ->
        if (input.length <= 8 && (input.all(Char::isDigit) || (decimal && input.matches(Regex("[0-9]*[.]?[0-9]*"))))) onChange(input)
    }, modifier, label = { Text(label, fontSize = 12.sp, maxLines = 1) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number))
}
