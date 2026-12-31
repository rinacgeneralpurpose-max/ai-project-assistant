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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.rinac.projectassistant.core.EnglishTranscriptConverter
import com.rinac.projectassistant.core.VoiceTranscriptHelpers
import com.rinac.projectassistant.core.WhisperModelTier
import com.rinac.projectassistant.voice.OfflineWhisperModelManager
import com.rinac.projectassistant.voice.VoiceEngine
import com.rinac.projectassistant.voice.VoiceEnginePrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ProjectAssistantApp() }
    }
}

internal val RinacGreen = Color(0xFF007EC5)

@Composable
private fun ProjectAssistantApp(vm: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val activity = context as Activity
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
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
    var recognitionLanguage by rememberSaveable { mutableStateOf("hi-IN") }
    var preselectedProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var interruptedDraft by rememberSaveable { mutableStateOf("") }
    var interruptedDraftProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var voiceEngine by remember { mutableStateOf(VoiceEnginePrefs.engine(context)) }
    var whisperTier by remember { mutableStateOf(VoiceEnginePrefs.whisperTier(context)) }
    val modelManager = remember(context) { OfflineWhisperModelManager(context) }
    var whisperModelReady by remember { mutableStateOf(modelManager.isReady(whisperTier)) }
    var whisperDownloading by remember { mutableStateOf(false) }
    var whisperDownloadProgress by remember { mutableFloatStateOf(0f) }
    var whisperDownloadMessage by remember { mutableStateOf("") }
    var remindersEnabled by remember { mutableStateOf(LocalMorningReminders.enabled(context)) }
    var reminderTimeDisplay by remember { mutableStateOf(LocalMorningReminders.formattedTime(context)) }
    var confirmSampleData by remember { mutableStateOf(false) }
    var privacyInfoOpen by remember { mutableStateOf(false) }
    val onDeviceSpeechAvailable = remember(activity) {
        ExtendedVoiceCapture.isOnDeviceAvailable(activity)
    }

    val androidRecorder = remember(activity) { ExtendedVoiceCapture(activity) }
    val whisperRecorder = remember(context) { OfflineWhisperCapture(context) }
    val usingWhisper = voiceEngine == VoiceEngine.WHISPER && whisperModelReady
    val activeRecorder: VoiceCaptureController = if (usingWhisper) whisperRecorder else androidRecorder

    // Preload Offline Whisper + Silero VAD in the background so recording starts instantly.
    LaunchedEffect(voiceEngine, whisperTier, whisperModelReady, recognitionLanguage) {
        if (voiceEngine == VoiceEngine.WHISPER && whisperModelReady) {
            whisperRecorder.prewarm(whisperTier, recognitionLanguage)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(androidRecorder, whisperRecorder, lifecycleOwner) {
        LocalMorningReminders.ensureScheduled(context)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && showRecorder) {
                val partial = activeRecorder.currentTranscript()
                if (partial.isNotBlank()) {
                    interruptedDraft = partial
                    interruptedDraftProjectId = preselectedProjectId
                    feedback = "Voice capture paused; partial transcript saved as a recoverable draft."
                } else {
                    feedback = "Voice capture stopped when the app left the foreground."
                }
                androidRecorder.cancel()
                whisperRecorder.cancel()
                showRecorder = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            androidRecorder.destroy()
            whisperRecorder.destroy()
        }
    }

    androidRecorder.onComplete = { raw ->
        showRecorder = false
        rawSpeech = raw
        translating = true
        feedback = ""
        val knownNames = projects.flatMap { listOf(it.client, it.name) }
        EnglishTranscriptConverter.convert(raw) { translated, error ->
            translating = false
            val baseText = translated ?: raw
            englishText = VoiceTranscriptHelpers.correctDomainTerms(baseText, knownNames)
            translationWarning = if (translated == null)
                "English translation unavailable. Original speech is shown; verify before saving. " +
                    (error ?: "") else ""
            showReview = true
        }
    }
    androidRecorder.onFailure = { reason ->
        showRecorder = false
        translating = false
        feedback = reason
    }

    whisperRecorder.onComplete = { english ->
        showRecorder = false
        translating = false
        rawSpeech = english
        englishText = english
        translationWarning = ""
        feedback = "Transcribed 100% offline with ${whisperTier.displayName}."
        showReview = true
    }
    whisperRecorder.onFailure = { reason ->
        showRecorder = false
        translating = false
        feedback = reason
    }

    fun beginRecording(targetProjectId: String? = preselectedProjectId) {
        if (showRecorder || translating) return
        preselectedProjectId = targetProjectId
        rawSpeech = ""
        englishText = ""
        translationWarning = ""
        feedback = ""
        val knownNames = projects.flatMap { listOf(it.client, it.name) }
        if (voiceEngine == VoiceEngine.WHISPER) {
            if (!modelManager.isReady(whisperTier)) {
                whisperModelReady = false
                feedback = "${whisperTier.displayName} is not downloaded yet. Open More → Voice preferences to download it (or switch to Android Speech)."
                return
            }
            if (whisperRecorder.begin(whisperTier, recognitionLanguage, knownNames)) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                showRecorder = true
            }
        } else {
            val vocabulary = VoiceTranscriptHelpers.cleanBiasingVocabulary(knownNames)
            if (androidRecorder.begin(recognitionLanguage, vocabulary)) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                showRecorder = true
            }
        }
    }

    val microphonePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) beginRecording(preselectedProjectId)
        else feedback = "Microphone permission denied. Use Type update instead."
    }
    fun requestRecording(targetProjectId: String? = null) {
        preselectedProjectId = targetProjectId
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED) beginRecording(targetProjectId)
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
            feedback = "Daily reminders enabled at " + LocalMorningReminders.formattedTime(context) + " (approximate)."
        }
    }

    val excelExport = rememberLauncherForActivityResult(
        CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        if (uri != null) vm.exportExcel(uri)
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

    MaterialTheme(colorScheme = lightColorScheme(
        primary = BrandBlue,
        onPrimary = Color.White,
        secondary = ElectricCyan,
        tertiary = ElectricLime,
        background = PageBlue,
        onBackground = NavyBlue,
        surface = Color.White,
        onSurface = NavyBlue,
        surfaceVariant = Color(0xFFE2F1FF),
        onSurfaceVariant = NavyBlue
    )) {
        BlueConceptDashboard(
            projects = projects,
            tasks = allTasks,
            updates = updates,
            translating = translating,
            reminderTime = reminderTimeDisplay,
            reminderEnabled = remindersEnabled,
            speechLanguage = recognitionLanguage,
            voiceEngine = voiceEngine,
            whisperTier = whisperTier,
            whisperModelReady = whisperModelReady,
            whisperDownloading = whisperDownloading,
            whisperDownloadProgress = whisperDownloadProgress,
            whisperDownloadMessage = whisperDownloadMessage,
            onDeviceSpeechAvailable = onDeviceSpeechAvailable,
            status = databaseStatus,
            feedback = feedback,
            onRecord = { requestRecording(null) },
            onRecordForProject = { projectId -> requestRecording(projectId) },
            draftAvailable = interruptedDraft.isNotBlank(),
            onResumeDraft = {
                rawSpeech = interruptedDraft
                englishText = interruptedDraft
                preselectedProjectId = interruptedDraftProjectId
                translationWarning = "Resumed from an interrupted recording. Please review before saving."
                interruptedDraft = ""
                interruptedDraftProjectId = null
                showReview = true
            },
            onDismissDraft = {
                interruptedDraft = ""
                interruptedDraftProjectId = null
                feedback = "Interrupted voice draft discarded."
            },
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
            onVoiceEngine = { selected ->
                voiceEngine = selected
                VoiceEnginePrefs.setEngine(context, selected)
                whisperModelReady = modelManager.isReady(whisperTier)
                feedback = if (selected == VoiceEngine.WHISPER && !whisperModelReady) {
                    "Download ${whisperTier.displayName} below to enable 100% offline dictation."
                } else {
                    "Voice engine switched to ${selected.label}."
                }
            },
            onWhisperTier = { tier ->
                whisperTier = tier
                VoiceEnginePrefs.setWhisperTier(context, tier)
                whisperModelReady = modelManager.isReady(tier)
                whisperDownloadMessage = ""
                feedback = "${tier.displayName} selected (${if (whisperModelReady) "ready offline" else "not downloaded yet"})."
            },
            onDownloadWhisper = {
                if (!whisperDownloading) {
                    whisperDownloading = true
                    whisperDownloadProgress = 0f
                    whisperDownloadMessage = "Starting download…"
                    val targetTier = whisperTier
                    scope.launch {
                        try {
                            modelManager.downloadTier(targetTier) { fraction, message ->
                                whisperDownloadProgress = fraction
                                whisperDownloadMessage = message
                            }
                            whisperModelReady = modelManager.isReady(whisperTier)
                            feedback = "${targetTier.displayName} is ready for 100% offline dictation."
                        } catch (_: CancellationException) {
                            whisperDownloadMessage = "Download cancelled."
                        } catch (error: Exception) {
                            whisperDownloadMessage = "Download failed: ${error.message ?: "check connection"}"
                            feedback = whisperDownloadMessage
                        } finally {
                            whisperDownloading = false
                        }
                    }
                }
            },
            onCancelWhisperDownload = {
                modelManager.cancelDownload()
            },
            onDeleteWhisper = {
                modelManager.deleteTier(whisperTier)
                whisperModelReady = modelManager.isReady(whisperTier)
                whisperDownloadMessage = "${whisperTier.displayName} removed from this device."
                feedback = whisperDownloadMessage
            },
            onPrepareOfflineModel = {
                feedback = "Preparing offline Hindi → English translation model…"
                EnglishTranscriptConverter.prewarmHindiModel { _, message ->
                    feedback = message
                }
            },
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
                    "With Offline Whisper (sherpa-onnx) selected, audio stays strictly in memory and is transcribed 100% on-device with zero network use after the one-time model download. " +
                    "With Android Speech selected, Google/Android may process spoken audio online and translation packs may download. " +
                    "The app has no account sign-in or project-data sync. Excel and JSON backups are unencrypted files controlled by the person who exports them. " +
                    "Uninstalling this preview can delete its local database.") },
                confirmButton = { TextButton(onClick = { privacyInfoOpen = false }) {
                    Text("Close")
                } })
        }

        if (showRecorder) {
            VoiceCapturePanel(
                recorder = activeRecorder,
                onStop = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    activeRecorder.finish()
                },
                onCancel = { activeRecorder.cancel(); showRecorder = false },
                isOfflineWhisper = usingWhisper
            )
        }
        if (showReview) {
            ProjectUpdateReview(
                english = englishText,
                onEnglishChange = { englishText = it },
                rawSpeech = rawSpeech,
                translationWarning = translationWarning,
                projects = projects,
                tasks = allTasks,
                preselectedProjectId = preselectedProjectId,
                onCancel = { showReview = false },
                onRetake = {
                    showReview = false
                    requestRecording(preselectedProjectId)
                },
                onSave = { projectId, newName ->
                    vm.saveUpdate(englishText, projectId, newName, rawSpeech = rawSpeech)
                    showReview = false
                    preselectedProjectId = null
                    feedback = "Update submitted to local storage."
                }
            )
        }
    }
}
