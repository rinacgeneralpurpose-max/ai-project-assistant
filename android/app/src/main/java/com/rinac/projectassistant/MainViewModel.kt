package com.rinac.projectassistant

import android.app.Application
import android.net.Uri
import com.rinac.projectassistant.data.LocalBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rinac.projectassistant.core.NaturalUpdateParser
import com.rinac.projectassistant.data.ProjectRepository
import com.rinac.projectassistant.data.ProjectRow
import com.rinac.projectassistant.data.TaskRow
import com.rinac.projectassistant.data.UpdateRow
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = ProjectRepository(application)
    val projects = repository.projects.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val allTasks = repository.allTasks.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val pendingTasks = repository.pendingTasks.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val updates = repository.updates.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _status = MutableStateFlow("Offline mode · Data stays on this phone")
    val status: StateFlow<String> = _status.asStateFlow()
    init {
        // Fresh management pilots receive a clearly labeled synthetic portfolio.
        viewModelScope.launch {
            try {
                val prefs = application.getSharedPreferences("rassist-evaluation", 0)
                if (!prefs.getBoolean("synthetic-data-initialized", false)) {
                    if (repository.projects.first().isEmpty()) {
                        repository.seedEvaluationData()
                    }
                    prefs.edit().putBoolean("synthetic-data-initialized", true).apply()
                }
            } catch (error: Exception) {
                _status.value = "Demo loading failed: " + (error.message ?: "Unknown")
            }
        }
        // Backfill stage templates once per (projectId, stage) instead of on every emission.
        viewModelScope.launch {
            val initialized = mutableMapOf<String, String>()
            repository.projects.collect { list ->
                list.forEach { project ->
                    if (initialized[project.id] != project.stage) {
                        repository.ensureProjectTemplate(project.id)
                        initialized[project.id] = project.stage
                    }
                }
            }
        }
    }

    fun exportExcel(uri: Uri) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val context: Application = getApplication()
                    val stream = context.contentResolver.openOutputStream(uri)
                        ?: error("Unable to open selected file location")
                    stream.use {
                        com.rinac.projectassistant.data.ProjectExcelExporter.export(
                            it, projects.value, allTasks.value, updates.value
                        )
                    }
                }
                _status.value = "Excel saved: Projects, Tasks, History and Extracted Fields."
            } catch (error: Exception) {
                _status.value = "Excel export failed: " + (error.message ?: "Storage error")
            }
        }
    }

    fun exportBackup(uri: Uri) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    LocalBackup.export(getApplication(), uri)
                }
                _status.value = "Local JSON backup exported. Store it securely."
            } catch (error: Exception) {
                _status.value = "Backup export failed: " + (error.message ?: "unknown error")
            }
        }
    }

    fun restoreBackup(uri: Uri) {
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    LocalBackup.import(getApplication(), uri)
                }
                _status.value = "Restored ${result.projects} projects, ${result.tasks} tasks and ${result.updates} updates; existing records preserved."
            } catch (error: Exception) {
                _status.value = "Backup restore failed: " + (error.message ?: "invalid file")
            }
        }
    }

    fun loadEvaluationData() {
        viewModelScope.launch {
            try {
                val count = repository.seedEvaluationData()
                _status.value = if (count > 0) "$count synthetic demo projects added locally" else
                    "Sample projects are already present; nothing overwritten."
            } catch (error: Exception) {
                _status.value = "Demo data could not be created: " + (error.message ?: "unknown")
            }
        }
    }

    fun addProject(displayName: String) {
        viewModelScope.launch {
            try {
                repository.createProject(displayName)
                _status.value = "Project saved locally"
            } catch (error: Exception) {
                _status.value = error.message ?: "Unable to save project"
            }
        }
    }

    fun addTask(projectId: String, title: String, stage: String = "") {
        viewModelScope.launch {
            try {
                repository.addTask(projectId, title, stage)
                _status.value = "Task saved locally"
            } catch (error: Exception) {
                _status.value = error.message ?: "Unable to save task"
            }
        }
    }

    fun completeTask(id: String) {
        viewModelScope.launch {
            try {
                _status.value = repository.markTaskDone(id, true)
            } catch (error: Exception) {
                _status.value = error.message ?: "Unable to complete task"
            }
        }
    }

    fun completeStage(projectId: String) {
        viewModelScope.launch {
            try {
                _status.value = repository.markStageDone(projectId)
            } catch (error: Exception) {
                _status.value = error.message ?: "Unable to complete stage"
            }
        }
    }

    fun saveUpdate(text: String, projectId: String?,
                   newProjectName: String? = null, completedTaskId: String? = null,
                   rawSpeech: String = "") {
        viewModelScope.launch {
            try {
                val parsed = NaturalUpdateParser.parse(text, projects.value.map {
                    com.rinac.projectassistant.core.KnownProject(it.id, it.client, it.name)
                })
                val resolvedId = projectId ?: repository.createProject(
                    requireNotNull(newProjectName) { "Project name is required" }
                )
                repository.saveUpdate(parsed, resolvedId, false, completedTaskId, rawSpeech)
                _status.value = "Saved on phone only"
            } catch (error: Exception) {
                _status.value = error.message ?: "Unable to save update"
            }
        }
    }
}
