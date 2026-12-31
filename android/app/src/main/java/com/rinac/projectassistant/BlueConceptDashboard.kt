package com.rinac.projectassistant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Factory
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardVoice
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rinac.projectassistant.core.LocalGuidance
import com.rinac.projectassistant.core.SalesWorkflow
import com.rinac.projectassistant.core.WhisperModelTier
import com.rinac.projectassistant.data.ProjectRow
import com.rinac.projectassistant.data.TaskRow
import com.rinac.projectassistant.data.UpdateRow
import com.rinac.projectassistant.voice.VoiceEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Approved Rinac blue sample: #007EC5. Other colors are supporting accents. */
internal val BrandBlue = Color(0xFF007EC5)
internal val DeepBlue = Color(0xFF063D93)
internal val NavyBlue = Color(0xFF082B65)
internal val ElectricCyan = Color(0xFF05D8FA)
internal val ElectricLime = Color(0xFFB9FF1D)
internal val ElectricYellow = Color(0xFFFFEA17)
internal val PageBlue = Color(0xFFF2F8FF)
private val Muted = Color(0xFF53647A)
private val SoftLine = Color(0xFFD2E6F8)

private val bottomTabs = listOf("Home", "Projects", "Tasks", "Reports", "More")
private val stages = listOf(SalesWorkflow.LEAD, SalesWorkflow.OPPORTUNITY, SalesWorkflow.PROJECT)

@Composable
fun BlueConceptDashboard(
    projects: List<ProjectRow>,
    tasks: List<TaskRow>,
    updates: List<UpdateRow>,
    translating: Boolean,
    reminderTime: String,
    reminderEnabled: Boolean,
    speechLanguage: String,
    voiceEngine: VoiceEngine,
    whisperTier: WhisperModelTier,
    whisperModelReady: Boolean,
    whisperDownloading: Boolean,
    whisperDownloadProgress: Float,
    whisperDownloadMessage: String,
    onDeviceSpeechAvailable: Boolean,
    status: String,
    feedback: String,
    onRecord: () -> Unit,
    onRecordForProject: (String) -> Unit,
    draftAvailable: Boolean,
    onResumeDraft: () -> Unit,
    onDismissDraft: () -> Unit,
    onLoadDemos: () -> Unit,
    onReminderTime: () -> Unit,
    onReminderToggle: () -> Unit,
    onExcelExport: () -> Unit,
    onTypeUpdate: () -> Unit,
    onBackup: () -> Unit,
    onRestore: () -> Unit,
    onPrivacy: () -> Unit,
    onSpeechLanguage: (String) -> Unit,
    onVoiceEngine: (VoiceEngine) -> Unit,
    onWhisperTier: (WhisperModelTier) -> Unit,
    onDownloadWhisper: () -> Unit,
    onCancelWhisperDownload: () -> Unit,
    onDeleteWhisper: () -> Unit,
    onPrepareOfflineModel: () -> Unit,
    onCompleteTask: (String) -> Unit,
    onCompleteStage: (String) -> Unit
) {
    var selectedTab by rememberSaveable { mutableStateOf("Home") }
    var search by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("All") }
    var selectedTask by remember { mutableStateOf<TaskRow?>(null) }
    val closedStages = setOf(SalesWorkflow.GENERAL, SalesWorkflow.LOST, SalesWorkflow.HANDOVER)
    val pending = tasks.count { it.status in setOf("pending", "queued") }
    val activePending = tasks.count { it.status == "pending" }
    val complete = tasks.count { it.status in setOf("complete", "not_applicable") }
    val progress = if (tasks.isEmpty()) 0f else complete.toFloat() / tasks.size
    val activeProjects = projects.count { it.stage !in closedStages }
    val visibleProjects = projects.asSequence().filter { p ->
        val passesFilter = when (filter) {
            "Active" -> p.stage !in closedStages
            "Closed" -> p.stage in closedStages
            else -> true
        }
        passesFilter && (search.isBlank() || listOf(p.name, p.client, p.stage)
            .any { it.contains(search.trim(), ignoreCase = true) })
    }.sortedWith(compareByDescending<ProjectRow> { p ->
        tasks.count { it.projectId == p.id && it.status in setOf("pending", "queued") }
    }.thenBy { it.client.lowercase() }).toList()

        Scaffold(
            containerColor = PageBlue,
            bottomBar = {
                NavigationBar(containerColor = DeepBlue, tonalElevation = 0.dp) {
                    bottomTabs.forEachIndexed { index, tab ->
                        val icon = when (index) {
                            0 -> Icons.Default.Home
                            1 -> Icons.Default.Folder
                            2 -> Icons.Default.TaskAlt
                            3 -> Icons.Default.Assessment
                            else -> Icons.Default.MoreHoriz
                        }
                        NavigationBarItem(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab },
                            icon = { Icon(icon, contentDescription = tab) },
                            label = { Text(tab, maxLines = 1) },
                            alwaysShowLabel = true,
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = ElectricYellow,
                                selectedTextColor = ElectricYellow,
                                unselectedIconColor = Color.White,
                                unselectedTextColor = Color.White,
                                indicatorColor = Color(0xFF075DAE)
                            )
                        )
                    }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                BlueConceptHeader(
                    tab = selectedTab, translating = translating,
                    pending = activePending,
                    onRecord = onRecord,
                    onTasks = { selectedTab = "Tasks" },
                    onPrivacy = onPrivacy
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(
                        start = 13.dp, end = 13.dp, top = 13.dp, bottom = 18.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (selectedTab == "Home") {
                        item {
                            BlueQuickActions(
                                reminderTime = reminderTime,
                                onDemos = onLoadDemos,
                                onTime = onReminderTime,
                                onExport = onExcelExport
                            )
                        }
                        item {
                            BlueSummary(
                                total = projects.size, active = activeProjects,
                                pending = pending, progress = progress
                            )
                        }
                        item {
                            Row(Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("Projects & pending tasks",
                                    modifier = Modifier.weight(1f),
                                    color = NavyBlue,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleMedium)
                                TextButton(onClick = { selectedTab = "Projects" }) {
                                    Text("View all", color = BrandBlue)
                                }
                            }
                        }
                    }
                    if (selectedTab == "Projects") {
                        item {
                            OutlinedTextField(
                                value = search, onValueChange = { search = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("Search projects") },
                                leadingIcon = { Icon(Icons.Default.Search, null) },
                                shape = RoundedCornerShape(15.dp)
                            )
                        }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("All", "Active", "Closed").forEach { choice ->
                                    FilterChip(
                                        selected = filter == choice,
                                        onClick = { filter = choice },
                                        label = { Text(choice) }
                                    )
                                }
                            }
                        }
                    }
                    if (selectedTab == "Home" || selectedTab == "Projects") {
                        if (visibleProjects.isEmpty()) {
                            item {
                                Surface(color = Color.White, shadowElevation = 2.dp,
                                    shape = RoundedCornerShape(18.dp)) {
                                    Column(Modifier.fillMaxWidth().padding(21.dp),
                                        verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                        Icon(Icons.Default.Business, null, tint = BrandBlue)
                                        Text(if (projects.isEmpty()) "No projects on this phone"
                                            else "No matching projects",
                                            fontWeight = FontWeight.Bold)
                                        Text(if (projects.isEmpty())
                                            "Tap Add / Update Project and describe an enquiry. Or load four synthetic projects for testing."
                                            else "Change the search or filter to show more projects.",
                                            color = Muted)
                                        if (projects.isEmpty()) {
                                            Button(onClick = onLoadDemos) {
                                                Text("Load demo projects")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (draftAvailable) {
                            item {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color(0xFFFFF8E1),
                                    border = BorderStroke(1.dp, Color(0xFFFFD54F))
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "Interrupted voice draft saved",
                                                color = NavyBlue,
                                                fontWeight = FontWeight.Bold,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                            Text(
                                                "Tap Resume to review what was captured before switching apps.",
                                                color = Muted,
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                        TextButton(onClick = onDismissDraft) { Text("Discard") }
                                        Button(onClick = onResumeDraft) { Text("Resume") }
                                    }
                                }
                            }
                        }
                        items(visibleProjects, key = { it.id }) { project ->
                            BlueConceptProjectCard(
                                project = project,
                                tasks = tasks.filter { it.projectId == project.id },
                                updates = updates.filter { it.projectId == project.id },
                                onCompleteTask = onCompleteTask,
                                onCompleteStage = onCompleteStage,
                                onRecord = { onRecordForProject(project.id) }
                            )
                        }
                    }

                    if (selectedTab == "Tasks") {
                        item {
                            BlueSummary(total = projects.size, active = activeProjects,
                                pending = pending, progress = progress)
                        }
                        item {
                            Text("Next actions • by project",
                                fontWeight = FontWeight.Bold, color = NavyBlue,
                                style = MaterialTheme.typography.titleMedium)
                        }
                        val activeTasks = tasks.filter { it.status == "pending" }
                        if (activeTasks.isEmpty()) {
                            item {
                                ConceptInfoCard(
                                    "No next task due",
                                    "Create a lead or update an existing project. Each active stage has one current task."
                                )
                            }
                        }
                        items(activeTasks, key = { it.id }) { task ->
                            val client = projects.firstOrNull { it.id == task.projectId }
                            Surface(shape = RoundedCornerShape(15.dp),
                                color = Color.White,
                                shadowElevation = 3.dp) {
                                Column(Modifier.fillMaxWidth().padding(15.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    Text(client?.client ?: "Project", color = BrandBlue,
                                        fontWeight = FontWeight.Bold)
                                    Text(task.title, fontWeight = FontWeight.SemiBold)
                                    Text(task.stage + (task.dueDate?.let { " • Due " + it } ?: ""),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Muted)
                                    val isGated = SalesWorkflow.templates.any { t ->
                                        t.stage == task.stage && t.title == task.title &&
                                            com.rinac.projectassistant.core.SequentialTaskFlow
                                                .requiresExplicitConfirmation(t.stage, t.index)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            if (isGated) onRecordForProject(task.projectId)
                                            else selectedTask = task
                                        },
                                        border = BorderStroke(1.dp, BrandBlue)
                                    ) {
                                        Text(if (isGated) "Record verified update"
                                            else "Mark completed")
                                    }
                                }
                            }
                        }
                    }

                    if (selectedTab == "Reports") {
                        item {
                            BlueSummary(total = projects.size, active = activeProjects,
                                pending = pending, progress = progress)
                        }
                        item {
                            ConceptLargeAction(
                                icon = Icons.Default.Description,
                                title = "Export Excel project report",
                                detail = "Projects • Stages • Tasks • Activity history • Extracted fields",
                                onClick = onExcelExport
                            )
                        }
                        item {
                            ConceptLargeAction(Icons.Default.Backup,
                                "Save an offline backup",
                                "Export your local project database to a JSON file",
                                onBackup)
                        }
                        item {
                            ConceptLargeAction(Icons.Default.Restore,
                                "Restore local backup",
                                "Import saved records without overwriting existing entries",
                                onRestore)
                        }
                        item {
                            Text("Latest activity",
                                color = NavyBlue, fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleMedium)
                        }
                        if (updates.isEmpty()) {
                            item {
                                ConceptInfoCard("No recorded updates",
                                    "Use voice updates or load demo data to generate report history.")
                            }
                        }
                        items(updates.sortedByDescending { it.createdAt }.take(12),
                            key = { it.id }) { update ->
                            val name = projects.firstOrNull { it.id == update.projectId }?.client
                                ?: "Project"
                            ConceptInfoCard(name, update.transcript.take(190))
                        }
                    }

                    if (selectedTab == "More") {
                        item {
                            Text("Voice preferences",
                                fontWeight = FontWeight.Bold, color = NavyBlue,
                                style = MaterialTheme.typography.titleMedium)
                        }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = speechLanguage == "hi-IN",
                                    onClick = { onSpeechLanguage("hi-IN") },
                                    label = { Text("Hindi / Hinglish") }
                                )
                                FilterChip(
                                    selected = speechLanguage == "en-IN",
                                    onClick = { onSpeechLanguage("en-IN") },
                                    label = { Text("English") }
                                )
                            }
                        }
                        item {
                            Surface(shape = RoundedCornerShape(16.dp), color = Color.White,
                                shadowElevation = 2.dp,
                                border = BorderStroke(1.dp, SoftLine)) {
                                Column(Modifier.fillMaxWidth().padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("Speech-to-text engine",
                                        fontWeight = FontWeight.Bold, color = NavyBlue)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilterChip(
                                            selected = voiceEngine == VoiceEngine.ANDROID,
                                            onClick = { onVoiceEngine(VoiceEngine.ANDROID) },
                                            label = { Text("Android Speech") }
                                        )
                                        FilterChip(
                                            selected = voiceEngine == VoiceEngine.WHISPER,
                                            onClick = { onVoiceEngine(VoiceEngine.WHISPER) },
                                            label = { Text("Offline Whisper") }
                                        )
                                    }
                                    if (voiceEngine == VoiceEngine.WHISPER) {
                                        Text(
                                            "100% offline & private using sherpa-onnx + Silero VAD. " +
                                            "No silence restart gaps; translates Hindi/Hinglish directly to English.",
                                            color = Muted,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            WhisperModelTier.entries.forEach { tier ->
                                                FilterChip(
                                                    selected = whisperTier == tier,
                                                    onClick = { onWhisperTier(tier) },
                                                    enabled = !whisperDownloading,
                                                    label = {
                                                        Text(
                                                            "${tier.displayName.removePrefix("Whisper ")} (${tier.approxSizeLabel})",
                                                            maxLines = 1
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                        Text(
                                            whisperTier.summary,
                                            color = Muted,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        if (whisperDownloading) {
                                            LinearProgressIndicator(
                                                progress = { whisperDownloadProgress },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            Text(
                                                whisperDownloadMessage,
                                                color = BrandBlue,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                            OutlinedButton(
                                                onClick = onCancelWhisperDownload,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text("Cancel download")
                                            }
                                        } else {
                                            if (whisperDownloadMessage.isNotBlank()) {
                                                Text(
                                                    whisperDownloadMessage,
                                                    color = if (whisperDownloadMessage.contains("failed", ignoreCase = true))
                                                        Color(0xFFB52828) else Muted,
                                                    style = MaterialTheme.typography.bodySmall
                                                )
                                            }
                                            if (whisperModelReady) {
                                                Row(
                                                    Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        "Ready offline",
                                                        color = Color(0xFF157347),
                                                        fontWeight = FontWeight.SemiBold,
                                                        modifier = Modifier.weight(1f),
                                                        style = MaterialTheme.typography.bodySmall
                                                    )
                                                    OutlinedButton(onClick = onDeleteWhisper) {
                                                        Text("Delete model")
                                                    }
                                                }
                                            } else {
                                                Button(
                                                    onClick = onDownloadWhisper,
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Text("Download ${whisperTier.displayName} (${whisperTier.approxSizeLabel})")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (voiceEngine == VoiceEngine.ANDROID) {
                            item {
                                ConceptLargeAction(Icons.Default.KeyboardVoice,
                                    "Prepare offline Hindi → English model",
                                    "Download ML Kit translation model once on Wi-Fi so dictation doesn't stall",
                                    onPrepareOfflineModel)
                            }
                            item {
                                ConceptInfoCard(
                                    "On-device Android speech engine",
                                    if (onDeviceSpeechAvailable)
                                        "Supported on this device for lower-latency offline fallback."
                                    else
                                        "Not reported on this device; Android uses online/default speech services."
                                )
                            }
                        }
                        item {
                            ConceptLargeAction(Icons.Default.KeyboardVoice,
                                "Type an update",
                                "Manual fallback when speech recognition is unavailable",
                                onTypeUpdate)
                        }
                        item {
                            Surface(shape = RoundedCornerShape(16.dp), color = Color.White,
                                shadowElevation = 2.dp) {
                                Column(Modifier.fillMaxWidth().padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(11.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.Notifications, null, tint = BrandBlue)
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text("Daily task reminders",
                                                fontWeight = FontWeight.Bold)
                                            Text(reminderTime + " (approximate)",
                                                color = Muted,
                                                style = MaterialTheme.typography.bodySmall)
                                        }
                                        Switch(checked = reminderEnabled,
                                            onCheckedChange = { onReminderToggle() })
                                    }
                                    OutlinedButton(onClick = onReminderTime,
                                        modifier = Modifier.fillMaxWidth()) {
                                        Text("Change reminder time")
                                    }
                                }
                            }
                        }
                        item {
                            ConceptLargeAction(Icons.Default.PlayCircle,
                                "Load four sample projects",
                                "Four fictional companies with the 20-task sales workflow",
                                onLoadDemos)
                        }
                        item {
                            ConceptLargeAction(Icons.Default.Info,
                                "Local data and voice privacy",
                                "No account or project sync; speech provider may use internet",
                                onPrivacy)
                        }
                        item {
                            ConceptLargeAction(Icons.Default.Backup,
                                "Backup and restore",
                                "Manage your local data in the Reports section",
                                onClick = { selectedTab = "Reports" })
                        }
                    }

                    if (status.isNotBlank() || feedback.isNotBlank()) {
                        item {
                            Text(listOf(status, feedback).filter(String::isNotBlank)
                                .joinToString("\n"),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (feedback.contains("failed", ignoreCase = true))
                                    Color(0xFFB52828) else Muted,
                                modifier = Modifier.padding(horizontal = 6.dp))
                        }
                    }
                }
            }
        }
    if (selectedTask != null) {
        AlertDialog(
            onDismissRequest = { selectedTask = null },
            title = { Text("Complete this task?") },
            text = { Text("Preceding eligible steps will be completed automatically. Gated approvals must still be confirmed explicitly.") },
            confirmButton = { Button(onClick = {
                selectedTask?.let { onCompleteTask(it.id) }
                selectedTask = null
            }) { Text("Complete") } },
            dismissButton = { TextButton(onClick = { selectedTask = null }) {
                Text("Cancel")
            } }
        )
    }
}

@Composable
private fun BlueConceptHeader(
    tab: String,
    translating: Boolean,
    pending: Int,
    onRecord: () -> Unit,
    onTasks: () -> Unit,
    onPrivacy: () -> Unit
) {
    val isHome = tab == "Home"
    Column(
        Modifier.fillMaxWidth()
            .background(Brush.linearGradient(
                listOf(NavyBlue, DeepBlue, BrandBlue, ElectricCyan)
            ))
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = RoundedCornerShape(15.dp),
                color = Color.White.copy(alpha = .12f)) {
                Icon(painterResource(R.drawable.r_assist_icon_foreground),
                    contentDescription = "R-assist icon",
                    tint = Color.Unspecified, modifier = Modifier.size(54.dp))
            }
            Spacer(Modifier.width(10.dp))
            Text("R-assist", style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold, color = Color.White,
                modifier = Modifier.weight(1f))
            Surface(
                shape = RoundedCornerShape(50.dp),
                color = Color.White
            ) {
                Text("LOCAL DATA",
                    color = BrandBlue,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable(onClick = onPrivacy)
                        .padding(horizontal = 10.dp, vertical = 7.dp))
            }
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = onTasks) {
                BadgedBox(badge = { if (pending > 0) Badge(
                    containerColor = ElectricYellow) { Text(pending.toString()) }
                }) {
                    Icon(Icons.Default.Notifications, "Open pending tasks",
                        tint = Color.White, modifier = Modifier.size(23.dp))
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.width(5.dp).height(42.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(ElectricLime)
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text(if (isHome) "My Projects" else tab,
                    color = Color.White, fontWeight = FontWeight.ExtraBold,
                    style = MaterialTheme.typography.headlineMedium)
                Text(if (isHome) "Pending tasks and next actions"
                    else "Manage your sales workflow",
                    color = Color(0xFFE3F6FF),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        if (isHome) {
            Surface(
                onClick = onRecord,
                enabled = !translating,
                shape = RoundedCornerShape(20.dp),
                shadowElevation = 8.dp,
                color = Color.Transparent,
                border = BorderStroke(2.dp, Color.White)
            ) {
                Row(Modifier.fillMaxWidth().height(72.dp)) {
                    Box(
                        modifier = Modifier.width(85.dp).fillMaxHeight()
                            .background(Brush.horizontalGradient(
                                listOf(DeepBlue, BrandBlue, ElectricCyan)
                            )),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Mic, contentDescription = null,
                            tint = Color.White, modifier = Modifier.size(42.dp))
                    }
                    Box(
                        Modifier.weight(1f).fillMaxHeight()
                            .background(Brush.horizontalGradient(
                                listOf(ElectricLime, ElectricYellow)
                            )).padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (translating) "Preparing transcript..."
                                else "Add / Update Project",
                                fontWeight = FontWeight.ExtraBold,
                                style = MaterialTheme.typography.titleMedium,
                                color = NavyBlue,
                                modifier = Modifier.weight(1f))
                            Icon(Icons.Default.KeyboardArrowRight,
                                contentDescription = null, tint = NavyBlue)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BlueQuickActions(
    reminderTime: String,
    onDemos: () -> Unit,
    onTime: () -> Unit,
    onExport: () -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        QuickActionButton(Icons.Default.PlayCircle, "Load demos", "", onDemos,
            Modifier.weight(1f))
        QuickActionButton(Icons.Default.Event, "Reminder", reminderTime
            .replace(" IST", ""), onTime, Modifier.weight(1f))
        QuickActionButton(Icons.Default.Description, "Export", "Excel", onExport,
            Modifier.weight(1f))
    }
}

@Composable
private fun QuickActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    detail: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(onClick = onClick, modifier = modifier.height(73.dp),
        shape = RoundedCornerShape(14.dp), shadowElevation = 3.dp,
        color = Color.White, border = BorderStroke(1.dp, SoftLine)) {
        Column(Modifier.fillMaxSize().padding(7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Icon(icon, contentDescription = null,
                tint = BrandBlue, modifier = Modifier.size(22.dp))
            Text(title, maxLines = 1, color = NavyBlue, fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.labelMedium)
            if (detail.isNotBlank()) {
                Text(detail, color = DeepBlue, maxLines = 1,
                    style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun BlueSummary(total: Int, active: Int, pending: Int, progress: Float) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        shadowElevation = 4.dp,
        color = DeepBlue
    ) {
        Row(
            Modifier.fillMaxWidth().background(
                Brush.horizontalGradient(listOf(DeepBlue, BrandBlue, DeepBlue))
            ).padding(horizontal = 12.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1.25f)) {
                Icon(Icons.Default.Assessment, null,
                    tint = ElectricYellow, modifier = Modifier.size(27.dp))
                Text("Project\nSummary",
                    color = Color.White, fontWeight = FontWeight.ExtraBold,
                    style = MaterialTheme.typography.titleSmall)
            }
            SummaryValue(total.toString(), "Total", Modifier.weight(.7f))
            SummaryValue(pending.toString(), "Pending", Modifier.weight(.75f),
                numberColor = ElectricYellow)
            SummaryValue((progress * 100).toInt().toString() + "%", "Progress",
                Modifier.weight(.8f), numberColor = ElectricLime)
            Box(Modifier.size(57.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { progress }, modifier = Modifier.fillMaxSize(),
                    color = ElectricYellow, trackColor = ElectricCyan,
                    strokeWidth = 7.dp
                )
                Text((progress * 100).toInt().toString() + "%",
                    color = Color.White, fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun SummaryValue(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    numberColor: Color = Color.White
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = numberColor, fontWeight = FontWeight.ExtraBold,
            style = MaterialTheme.typography.titleLarge, maxLines = 1)
        Text(label, color = Color.White,
            style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

@Composable
private fun ConceptLargeAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    detail: String,
    onClick: () -> Unit
) {
    Surface(onClick = onClick, color = Color.White,
        shadowElevation = 2.dp, shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, SoftLine)) {
        Row(Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Surface(color = Color(0xFFE0F4FF), shape = RoundedCornerShape(12.dp)) {
                Icon(icon, null, tint = BrandBlue,
                    modifier = Modifier.padding(11.dp).size(25.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold, color = NavyBlue)
                Text(detail, color = Muted,
                    style = MaterialTheme.typography.bodySmall)
            }
            Icon(Icons.Default.KeyboardArrowRight, null, tint = BrandBlue)
        }
    }
}

@Composable
private fun ConceptInfoCard(title: String, detail: String) {
    Surface(color = Color.White, shadowElevation = 2.dp,
        shape = RoundedCornerShape(15.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, color = NavyBlue, fontWeight = FontWeight.SemiBold)
            Text(detail, color = Muted,
                style = MaterialTheme.typography.bodyMedium)
        }
    }
}
