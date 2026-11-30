package com.example.screenrecorder

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import java.util.UUID

class RecordingService : Service() {
    private val thread = HandlerThread("Screen recording")
    private val main = Handler(Looper.getMainLooper())
    private lateinit var worker: Handler
    private var accepted = false
    private var destroyed = false

    // Recording resources and finalization are confined to the worker.
    private var finalized = false
    private var output: Uri? = null
    private var fd: ParcelFileDescriptor? = null
    private var recorder: MediaRecorder? = null
    private var surface: Surface? = null
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var recordingStartedAt: Long? = null
    private var initialRotation = Surface.ROTATION_0
    private var watchingDisplay = false
    private val displayManager get() = getSystemService(DisplayManager::class.java)

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() = finishRecording()
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = requestStop()
    }

    private val rotationListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            val rotation = displayManager.getDisplay(displayId)?.rotation ?: return
            if ((rotation - initialRotation) % 2 != 0) finishRecording()
        }
    }

    override fun onCreate() {
        super.onCreate()
        thread.start()
        worker = Handler(thread.looper)
        // SCREEN_OFF is a protected system broadcast.
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            if (accepted) requestStop() else stopSelf(startId)
            return START_NOT_STICKY
        }
        if (accepted) return START_NOT_STICKY
        if (intent?.action != ACTION_START || RecordingSession.state.value != RecordingState.Starting) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val mic = intent.getBooleanExtra(EXTRA_MIC, false)
        val resolution = if (intent.getBooleanExtra(EXTRA_FULL_HD, false)) Resolution.FULL_HD else Resolution.HD
        val consent = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_CONSENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<Intent>(EXTRA_CONSENT)
        }
        try {
            requireNotNull(consent)
            var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (mic && Build.VERSION.SDK_INT >= 30) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForeground(NOTIFICATION_ID, notification(), types)
            accepted = true
            worker.post { beginRecording(consent, mic, resolution) }
        } catch (error: Exception) {
            Log.w(TAG, "Foreground service could not start", error)
            stopSelf(startId)
            RecordingSession.finish("Couldn’t start recording. Return to the app and grant screen capture again.")
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun beginRecording(consent: Intent, mic: Boolean, resolution: Resolution) {
        try {
            if (RecordingSession.state.value != RecordingState.Starting) {
                finishRecording()
                return
            }
            val display = checkNotNull(displayManager.getDisplay(Display.DEFAULT_DISPLAY))
            val metrics = android.util.DisplayMetrics().also(display::getRealMetrics)
            val bounds = if (Build.VERSION.SDK_INT >= 30) {
                getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
            } else null
            val size = chooseCaptureSize(bounds?.width() ?: metrics.widthPixels,
                bounds?.height() ?: metrics.heightPixels, resolution)
                ?: throw RecordingFailure("This device has no supported H.264 recording size at 30 FPS.")
            initialRotation = display.rotation

            val maxBytes = freeStorage(Environment.getExternalStorageDirectory().path) - STORAGE_RESERVE
            if (maxBytes < 16L * 1024 * 1024) throw RecordingFailure("Free up storage before recording.")

            val uri = checkNotNull(contentResolver.insert(recordingCollection, ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "Screen_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, RECORDING_PATH)
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }))
            output = uri
            val descriptor = checkNotNull(contentResolver.openFileDescriptor(uri, "w"))
            fd = descriptor
            val encoder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
            recorder = encoder
            if (mic) encoder.setAudioSource(MediaRecorder.AudioSource.MIC)
            encoder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            encoder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            encoder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            encoder.setVideoSize(size.width, size.height)
            encoder.setVideoFrameRate(30)
            encoder.setVideoEncodingBitRate(resolution.bitrate)
            if (mic) {
                encoder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                encoder.setAudioChannels(1)
                encoder.setAudioSamplingRate(44_100)
                encoder.setAudioEncodingBitRate(96_000)
            }
            encoder.setMaxFileSize(maxBytes)
            encoder.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_APPROACHING ||
                    what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) {
                    finishRecording("Recording ended at the storage limit.")
                }
            }
            encoder.setOnErrorListener { _, what, extra ->
                Log.w(TAG, "MediaRecorder error $what/$extra")
                finishRecording("The encoder encountered an error.")
            }
            encoder.setOutputFile(descriptor.fileDescriptor)
            encoder.prepare()
            val input = encoder.surface
            surface = input

            val capture = checkNotNull(getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(Activity.RESULT_OK, consent))
            projection = capture
            capture.registerCallback(projectionCallback, worker)
            virtualDisplay = checkNotNull(capture.createVirtualDisplay("Screen Recorder", size.width, size.height,
                (metrics.densityDpi.toDouble() * size.width / (bounds?.width() ?: metrics.widthPixels)).toInt().coerceAtLeast(1),
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, input, null, worker))

            if (RecordingSession.state.value != RecordingState.Starting) {
                finishRecording()
                return
            }
            encoder.start()
            val startedAt = SystemClock.elapsedRealtime()
            recordingStartedAt = startedAt
            if (Build.VERSION.SDK_INT < 32) {
                displayManager.registerDisplayListener(rotationListener, worker)
                watchingDisplay = true
                rotationListener.onDisplayChanged(Display.DEFAULT_DISPLAY)
            }
            RecordingSession.started(RecordingState.Recording(startedAt, size.width, size.height))
            main.post {
                if (!destroyed && RecordingSession.state.value is RecordingState.Recording) {
                    val manager = getSystemService(NotificationManager::class.java)
                    if (Build.VERSION.SDK_INT < 33 ||
                        checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        manager.notify(NOTIFICATION_ID, notification(startedAt))
                    }
                }
            }
        } catch (error: Exception) {
            Log.w(TAG, "Recording initialization failed", error)
            finishRecording(when (error) {
                is RecordingFailure -> error.message
                is SecurityException -> "Screen capture or microphone access was revoked. Grant access and try again."
                else -> "Couldn’t initialize the recorder or open its output. Try 720p and check available storage."
            })
        }
    }

    private fun requestStop() {
        RecordingSession.stopping()
        worker.post { finishRecording() }
    }

    private fun finishRecording(reason: String? = null) {
        if (finalized) return
        finalized = true
        RecordingSession.stopping()
        var message = reason
        var valid = false
        if (recordingStartedAt != null) {
            valid = runCatching { checkNotNull(recorder).stop() }.onFailure {
                Log.w(TAG, "MediaRecorder could not finalize the MP4", it)
                message = if (SystemClock.elapsedRealtime() - checkNotNull(recordingStartedAt) < 1_000) {
                    "Recording was too short to save. Try recording for at least a second."
                } else "Couldn’t finalize the video."
            }.isSuccess
        }
        if (watchingDisplay) runCatching { displayManager.unregisterDisplayListener(rotationListener) }
        runCatching { virtualDisplay?.release() }
        runCatching { recorder?.release() }
        runCatching { surface?.release() }
        runCatching { projection?.unregisterCallback(projectionCallback) }
        runCatching { projection?.stop() }
        runCatching { fd?.close() }.onFailure {
            valid = false
            message = "Couldn’t close the recording file."
        }
        output?.let { uri ->
            if (valid) {
                valid = runCatching {
                    contentResolver.update(uri, ContentValues().apply {
                        put(MediaStore.Video.Media.IS_PENDING, 0)
                    }, null, null) == 1
                }.getOrDefault(false)
                if (!valid) message = "Couldn’t save the recording to your library."
            }
            if (!valid) runCatching { contentResolver.delete(uri, null, null) }.onFailure {
                Log.w(TAG, "Could not remove pending video", it)
            }
        }
        main.post {
            if (!destroyed) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            RecordingSession.finish(message)
        }
    }

    private fun notification(startedAt: Long? = null): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Screen recording", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 0,
            Intent(this, RecordingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_recording)
            .setContentTitle(if (startedAt == null) "Starting screen recording" else "Screen recording")
            .setContentText("Tap Stop to finish and save.")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(startedAt != null)
            .setWhen(startedAt?.let { System.currentTimeMillis() - (SystemClock.elapsedRealtime() - it) } ?: 0)
            .setUsesChronometer(startedAt != null)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    override fun onDestroy() {
        destroyed = true
        unregisterReceiver(screenOff)
        if (accepted) worker.post { finishRecording() }
        thread.quitSafely()
        super.onDestroy()
    }

    private class RecordingFailure(message: String) : Exception(message)

    companion object {
        internal const val ACTION_START = "com.example.screenrecorder.START"
        internal const val ACTION_STOP = "com.example.screenrecorder.STOP"
        internal const val EXTRA_MIC = "microphone"
        internal const val EXTRA_FULL_HD = "fullHd"
        internal const val EXTRA_CONSENT = "consent"
        private const val TAG = "RecordingService"
        private const val CHANNEL = "recording"
        private const val NOTIFICATION_ID = 101
    }
}
