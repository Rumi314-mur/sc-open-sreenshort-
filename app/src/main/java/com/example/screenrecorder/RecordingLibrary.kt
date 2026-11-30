package com.example.screenrecorder

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore

internal val recordingCollection: Uri = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
internal val RECORDING_PATH = "${Environment.DIRECTORY_MOVIES}/Screen Recorder/"

data class SavedRecording(
    val uri: Uri,
    val name: String,
    val duration: Long,
    val bytes: Long,
    val createdAt: Long
)

internal class RecordingLibrary(private val resolver: ContentResolver, private val packageName: String) {
    fun list(newestFirst: Boolean): List<SavedRecording> {
        val columns = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_ADDED
        )
        val direction = if (newestFirst) "DESC" else "ASC"
        val cursor = checkNotNull(resolver.query(
            recordingCollection,
            columns,
            "${MediaStore.Video.Media.RELATIVE_PATH} = ? AND ${MediaStore.Video.Media.OWNER_PACKAGE_NAME} = ? AND ${MediaStore.Video.Media.IS_PENDING} = 0",
            arrayOf(RECORDING_PATH, packageName),
            "${MediaStore.Video.Media.DATE_ADDED} $direction, ${MediaStore.Video.Media._ID} $direction"
        ))
        return cursor.use {
            buildList {
                while (it.moveToNext()) {
                    add(SavedRecording(
                        ContentUris.withAppendedId(recordingCollection, it.getLong(0)),
                        it.getString(1), it.getLong(2), it.getLong(3), it.getLong(4) * 1_000
                    ))
                }
            }
        }
    }

    fun rename(recording: SavedRecording, name: String) {
        val trimmed = name.trim().let { if (it.endsWith(".mp4", true)) it.dropLast(4).trimEnd() else it }
        require(trimmed.isNotBlank() && !trimmed.startsWith('.') && trimmed.length <= 60 &&
            trimmed.none { it == '/' || it == '\\' || it.isISOControl() }) {
            "Use 1–60 characters with no leading dot, slashes or control characters."
        }
        check(resolver.update(recording.uri, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$trimmed.mp4")
        }, null, null) == 1)
    }

    fun delete(recording: SavedRecording) {
        check(resolver.delete(recording.uri, null, null) == 1)
    }
}
