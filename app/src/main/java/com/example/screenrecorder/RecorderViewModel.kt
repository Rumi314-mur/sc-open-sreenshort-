package com.example.screenrecorder

import android.app.Application
import android.database.ContentObserver
import android.os.Environment
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class RecorderOptions(val microphone: Boolean = false, val resolution: Resolution = Resolution.HD)

class RecorderViewModel(application: Application) : AndroidViewModel(application) {
    private val library = RecordingLibrary(application.contentResolver, application.packageName)
    val recording = RecordingSession.state
    private val mutableOptions = MutableStateFlow(RecorderOptions())
    val options = mutableOptions.asStateFlow()
    private val mutableAwaitingConsent = MutableStateFlow(false)
    val awaitingConsent = mutableAwaitingConsent.asStateFlow()
    private val mutableLibrary = MutableStateFlow<List<SavedRecording>>(emptyList())
    val recordings = mutableLibrary.asStateFlow()
    private val mutableNewestFirst = MutableStateFlow(true)
    val newestFirst = mutableNewestFirst.asStateFlow()
    private val mutableFreeBytes = MutableStateFlow<Long?>(null)
    val freeBytes = mutableFreeBytes.asStateFlow()
    private val mutableNotice = MutableStateFlow<String?>(null)
    val notice = mutableNotice.asStateFlow()
    private var refreshJob: Job? = null

    private val libraryObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh()
    }

    init {
        application.contentResolver.registerContentObserver(recordingCollection, true, libraryObserver)
        viewModelScope.launch { recording.collect { refresh() } }
    }

    fun setMicrophone(enabled: Boolean) {
        mutableOptions.value = options.value.copy(microphone = enabled)
    }

    fun setResolution(resolution: Resolution) {
        mutableOptions.value = options.value.copy(resolution = resolution)
    }

    fun consentPending(pending: Boolean) {
        mutableAwaitingConsent.value = pending
    }

    fun sort() {
        mutableNewestFirst.value = !newestFirst.value
        refresh()
    }

    fun showNotice(message: String?) {
        mutableNotice.value = message
    }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val newest = newestFirst.value
            try {
                val (videos, space) = withContext(Dispatchers.IO) {
                    library.list(newest) to runCatching {
                        freeStorage(Environment.getExternalStorageDirectory().path)
                    }.getOrNull()
                }
                mutableLibrary.value = videos
                mutableFreeBytes.value = space
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                showNotice("Couldn’t refresh the recording library.")
            }
        }
    }

    fun rename(recording: SavedRecording, name: String) = changeLibrary("rename") { library.rename(recording, name) }
    fun delete(recording: SavedRecording) = changeLibrary("delete") { library.delete(recording) }

    private fun changeLibrary(action: String, change: () -> Unit) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { change() }
                refresh()
            } catch (error: CancellationException) {
                throw error
            } catch (error: IllegalArgumentException) {
                showNotice(error.message ?: "Couldn’t $action the recording.")
            } catch (_: Exception) {
                showNotice("Couldn’t $action the recording. It may have moved or been deleted.")
            }
        }
    }

    override fun onCleared() {
        getApplication<Application>().contentResolver.unregisterContentObserver(libraryObserver)
        super.onCleared()
    }
}
