package com.example.screenrecorder

import android.os.StatFs
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class Resolution(val shortEdge: Int, val bitrate: Int) {
    HD(720, 6_000_000), FULL_HD(1080, 12_000_000)
}

sealed interface RecordingState {
    data object Idle : RecordingState
    data object Starting : RecordingState
    data class Recording(val startedAt: Long, val width: Int, val height: Int) : RecordingState {
        fun elapsed() = SystemClock.elapsedRealtime() - startedAt
    }
    data object Stopping : RecordingState
    data class Error(val message: String) : RecordingState
}

internal object RecordingSession {
    private val mutableState = MutableStateFlow<RecordingState>(RecordingState.Idle)
    val state = mutableState.asStateFlow()

    fun reserve(): Boolean {
        val current = state.value
        return (current is RecordingState.Idle || current is RecordingState.Error) &&
            mutableState.compareAndSet(current, RecordingState.Starting)
    }

    fun started(recording: RecordingState.Recording) {
        mutableState.compareAndSet(RecordingState.Starting, recording)
    }

    fun stopping() {
        val current = state.value
        if (current is RecordingState.Recording || current is RecordingState.Starting) {
            mutableState.compareAndSet(current, RecordingState.Stopping)
        }
    }

    fun finish(message: String? = null) {
        mutableState.value = message?.let { RecordingState.Error(it) } ?: RecordingState.Idle
    }
}

internal const val STORAGE_RESERVE = 64L * 1024 * 1024
internal fun freeStorage(path: String) = StatFs(path).availableBytes
