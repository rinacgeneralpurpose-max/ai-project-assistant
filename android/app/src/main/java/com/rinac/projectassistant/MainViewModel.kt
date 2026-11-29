package com.rinac.projectassistant

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rinac.projectassistant.core.NaturalUpdateParser
import com.rinac.projectassistant.data.ProjectRepository
import com.rinac.projectassistant.data.ProjectRow
import com.rinac.projectassistant.data.TaskRow
import com.rinac.projectassistant.data.UpdateRow
import com.rinac.projectassistant.sync.MobileApi
import com.rinac.projectassistant.sync.SyncCoordinator
import com.rinac.projectassistant.sync.SyncSession
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = ProjectRepository(application)
    val projects = repository.projects.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val pendingTasks = repository.pendingTasks.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val updates = repository.updates.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val waitingCount = repository.waiting.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    private val _status = MutableStateFlow("Saved on this device · Sign in to sync")
    val status: StateFlow<String> = _status.asStateFlow()
    private val _authenticated = MutableStateFlow(false)
    val authenticated: StateFlow<Boolean> = _authenticated.asStateFlow()

    suspend fun connect(idToken: String) {
        try {
            require(MobileApi().verifyRequester(idToken)) {
                "Account is not authorized as an activity requester"
            }
            SyncSession.signIn(idToken)
            _authenticated.value = true
            _status.value = "Signed in · Sync scheduled"
            SyncCoordinator.request(getApplication())
        } catch (error: Exception) {
            SyncSession.clear()
            _authenticated.value = false
            _status.value = error.message ?: "Sign-in unavailable"
        }
    }

    fun signOut() {
        SyncSession.clear()
        _authenticated.value = false
        _status.value = "Signed out · Local drafts remain on this device"
    }

    fun requestSync() {
        if (!_authenticated.value) {
            _status.value = "Sign in before cloud synchronization"
            return
        }
        SyncCoordinator.request(getApplication())
        _status.value = "Sync requested · Pending updates stay on phone until accepted"
    }

    fun addProject(id: String, client: String, name: String) {
        viewModelScope.launch {
            try {
                repository.addLocalProject(id, client, name)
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
            repository.markTaskDone(id, true)
            _status.value = "Task completed locally; server not modified"
        }
    }

    fun saveUpdate(text: String, projectId: String, queue: Boolean,
                   completedTaskId: String? = null) {
        viewModelScope.launch {
            try {
                val parsed = NaturalUpdateParser.parse(text, projects.value.map {
                    com.rinac.projectassistant.core.KnownProject(it.id, it.client, it.name)
                })
                require(!queue || parsed.warnings.none { it.contains("date", true) }) {
                    "Date is ambiguous. Edit the note before queuing for review."
                }
                repository.saveUpdate(parsed, projectId, queue, completedTaskId)
                _status.value = if (queue) "Saved on phone · Awaiting authenticated sync" else
                    "Saved on phone only"
            } catch (error: Exception) {
                _status.value = error.message ?: "Unable to save update"
            }
        }
    }
}
