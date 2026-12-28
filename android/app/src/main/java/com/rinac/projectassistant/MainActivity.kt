package com.rinac.projectassistant

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.rinac.projectassistant.core.EnglishTranscriptConverter
import com.rinac.projectassistant.core.SalesWorkflow
import com.rinac.projectassistant.data.ProjectExcelExporter

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ProjectAssistantApp() }
    }
}

internal val RinacGreen = Color(0xFF007EC5)
internal val AccentLime = Color(0xFFB9FF1D)
internal val DeepTeal = Color(0xFF063D93)
internal val BrightCyan = Color(0xFF05D8FA)
private val SoftBackground = Color(0xFFF2F8FF)

@Composable
private fun ProjectAssistantApp(vm: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val activity = context as Activity
    val projects by vm.projects.collectAsState()
    val allTasks by vm.allTasks.collectAsState()
    val updates by vm.updates.collectAsState()
    val databaseStatus by vm.status.collectAsState()

    var showRecorder by remember { mutableStateOf(false) }
    var showReview by remember { mutableStateOf(false) }
    var rawSpeech by rememberSaveable { mutableStateOf("") }
    var englishText by rememberSaveable { mutableStateOf("") }
    var translationWarning by rememberSaveable { mutableStateOf("") }
    var translating by remember { mutableStateOf(false) }
    var feedback by rememberSaveable { mutableStateOf("") }
    var search by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("All") }
    var recognitionLanguage by rememberSaveable { mutableStateOf("hi-IN") }
    var remindersEnabled by remember { mutableStateOf(LocalMorningReminders.enabled(context)) }
    var pilotToolsOpen by rememberSaveable { mutableStateOf(false) }
    var reminderTimeDisplay by remember { mutableStateOf(LocalMorningReminders.formattedTime(context)) }
    var confirmSampleData by remember { mutableStateOf(false) }
    var privacyInfoOpen by remember { mutableStateOf(false) }

    val recorder = remember(activity) { ExtendedVoiceCapture(activity) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(recorder, lifecycleOwner) {
        LocalMorningReminders.ensureScheduled(context)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && showRecorder) {
                recorder.cancel()
                showRecorder = false
                feedback = "Voice capture stopped when the app left the foreground."
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            recorder.destroy()
        }
    }

    recorder.onComplete = { raw ->
        showRecorder = false
        rawSpeech = raw
        translating = true
        feedback = ""
        EnglishTranscriptConverter.convert(raw) { translated, error ->
            translating = false
            englishText = translated ?: raw
            translationWarning = if (translated == null)
                "English translation unavailable. Original speech is shown; verify before saving. " +
                    (error ?: "") else ""
            showReview = true
        }
    }
    recorder.onFailure = { reason ->
        showRecorder = false
        translating = false
        feedback = reason
    }

    fun beginRecording() {
        if (showRecorder || translating) return
        rawSpeech = ""
        englishText = ""
        translationWarning = ""
        feedback = ""
        val vocabulary = listOf("ORIS", "JTS", "PSS", "BOQ", "purchase order",
            "site visit", "quotation", "advance payment") +
            projects.flatMap { listOf(it.client, it.name) }
        if (recorder.begin(recognitionLanguage, vocabulary)) showRecorder = true
    }

    val microphonePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) beginRecording()
        else feedback = "Microphone permission denied. Use Type update instead."
    }
    fun requestRecording() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED) beginRecording()
        else microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            LocalMorningReminders.setEnabled(context, true)
            remindersEnabled = true
            feedback = "Daily reminders enabled at " + LocalMorningReminders.formattedTime(context) + " (approximate)."
        } else {
            remindersEnabled = false
            feedback = "Notification permission denied. Morning reminders stay off."
        }
    }
    fun toggleReminders() {
        if (remindersEnabled) {
            LocalMorningReminders.setEnabled(context, false)
            remindersEnabled = false
            feedback = "Morning reminders disabled."
        } else if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            LocalMorningReminders.setEnabled(context, true)
            remindersEnabled = true
            feedback = "Morning reminders enabled for around 10 AM IST."
        }
    }

    val excelExport = rememberLauncherForActivityResult(
        CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        if (uri != null) {
            try {
                val stream = context.contentResolver.openOutputStream(uri)
                    ?: error("Unable to open selected file location")
                stream.use {
                    ProjectExcelExporter.export(it, projects, allTasks, updates)
                }
                feedback = "Excel saved: Projects, Tasks, History and Extracted Fields."
            } catch (error: Exception) {
                feedback = "Excel export failed: " + (error.message ?: "Storage error")
            }
        }
    }

    val backupExport = rememberLauncherForActivityResult(
        CreateDocument("application/json")
    ) { uri ->
        if (uri != null) vm.exportBackup(uri)
    }
    val backupImport = rememberLauncherForActivityResult(
        OpenDocument()
    ) { uri ->
        if (uri != null) vm.restoreBackup(uri)
    }

    val totalPending = allTasks.count { it.status == "pending" || it.status == "queued" }
    val dueNow = allTasks.count { it.status == "pending" }
    val activeProjects = projects.count { it.stage !in listOf(
        SalesWorkflow.GENERAL, SalesWorkflow.LOST, SalesWorkflow.HANDOVER) }
    val closedProjects = projects.size - activeProjects
    val shown = projects.filter { project ->
        val isClosed = project.stage in listOf(SalesWorkflow.GENERAL,
            SalesWorkflow.LOST, SalesWorkflow.HANDOVER)
        val inFilter = filter == "All" ||
            (filter == "Active" && !isClosed) || (filter == "Closed" && isClosed)
        val inSearch = search.isBlank() ||
            listOf(project.client, project.name, project.stage)
                .any { it.contains(search.trim(), ignoreCase = true) }
        inFilter && inSearch
    }.sortedWith(compareByDescending<com.rinac.projectassistant.data.ProjectRow> { project ->
        allTasks.count { it.projectId == project.id && it.status in setOf("pending", "queued") }
    }.thenBy { it.client.lowercase() })

    MaterialTheme(colorScheme = lightColorScheme(
        primary = BrandBlue,
        onPrimary = Color.White,
        secondary = ElectricCyan,
        tertiary = ElectricLime,
        background = PageBlue,
        surface = Color.White,
        onSurface = NavyBlue
    )) {
        BlueConceptDashboard(
            projects = projects,
            tasks = allTasks,
            updates = updates,
            translating = translating,
            reminderTime = reminderTimeDisplay,
            reminderEnabled = remindersEnabled,
            speechLanguage = recognitionLanguage,
            status = databaseStatus,
            feedback = feedback,
            onRecord = { requestRecording() },
            onLoadDemos = { confirmSampleData = true },
            onReminderTime = {
                val (hour, minute) = LocalMorningReminders.configuredTime(context)
                android.app.TimePickerDialog(context, { _, pickedHour, pickedMinute ->
                    LocalMorningReminders.setTime(context, pickedHour, pickedMinute)
                    reminderTimeDisplay = LocalMorningReminders.formattedTime(context)
                    feedback = "Reminder time set to " + reminderTimeDisplay
                }, hour, minute, false).show()
            },
            onReminderToggle = { toggleReminders() },
            onExcelExport = {
                excelExport.launch("R-assist-Project-Report.xlsx")
            },
            onTypeUpdate = {
                rawSpeech = ""
                englishText = ""
                translationWarning = ""
                showReview = true
            },
            onBackup = {
                backupExport.launch("R-assist-Local-Backup.json")
            },
            onRestore = {
                backupImport.launch(arrayOf("application/json", "text/plain"))
            },
            onPrivacy = { privacyInfoOpen = true },
            onSpeechLanguage = { recognitionLanguage = it },
            onCompleteTask = vm::completeTask,
            onCompleteStage = vm::completeStage
        )

        if (confirmSampleData) {
            AlertDialog(
                onDismissRequest = { confirmSampleData = false },
                title = { Text("Load sample sales projects?") },
                text = { Text("Creates four clearly labeled synthetic DEMO projects. " +
                    "Existing projects and history will not be overwritten. " +
                    "The examples cover Lead, Opportunity, Project and Closed Lost.") },
                confirmButton = { Button(onClick = {
                    vm.loadEvaluationData()
                    confirmSampleData = false
                }) { Text("Load sample data") } },
                dismissButton = { TextButton(onClick = {
                    confirmSampleData = false
                }) { Text("Cancel") } }
            )
        }
        if (privacyInfoOpen) {
            AlertDialog(onDismissRequest = { privacyInfoOpen = false },
                title = { Text("Privacy and pilot limits") },
                text = { Text("Projects, tasks and notes are stored only in the device database. " +
                    "Google/Android speech recognition may process spoken audio online, " +
                    "and translation packs may download. The app has no account sign-in " +
                    "or project-data sync. Excel and JSON backups are unencrypted " +
                    "files controlled by the person who exports them. " +
                    "Uninstalling this preview can delete its local database.") },
                confirmButton = { TextButton(onClick = { privacyInfoOpen = false }) {
                    Text("Close")
                } })
        }

        if (showRecorder) {
            VoiceCapturePanel(recorder,
                onStop = { recorder.finish() },
                onCancel = { recorder.cancel(); showRecorder = false })
        }
        if (showReview) {
            ProjectUpdateReview(
                english = englishText,
                onEnglishChange = { englishText = it },
                rawSpeech = rawSpeech,
                translationWarning = translationWarning,
                projects = projects,
                tasks = allTasks,
                onCancel = { showReview = false },
                onRetake = {
                    showReview = false
                    requestRecording()
                },
                onSave = { projectId, newName ->
                    vm.saveUpdate(englishText, projectId, newName, rawSpeech = rawSpeech)
                    showReview = false
                    feedback = "Update submitted to local storage."
                }
            )
        }
    }
}
