package com.example.screenrecorder

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle

class MainActivity : ComponentActivity() {
    private val model: RecorderViewModel by viewModels()
    private var notificationAsked = false
    private var grantedConsent: Intent? = null

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        requestMicrophoneOrCapture()
    }

    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) requestCapture() else {
            model.consentPending(false)
            model.setMicrophone(false)
            model.showNotice("Microphone permission was denied. Tap Start to record without audio.")
        }
    }

    private val capturePermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            grantedConsent = result.data
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) startGrantedCapture()
        } else {
            model.consentPending(false)
            model.showNotice("Screen capture was canceled. Tap Start to try again.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        notificationAsked = savedInstanceState?.getBoolean("notificationAsked") ?: false
        savedInstanceState?.let {
            model.setMicrophone(it.getBoolean("microphone"))
            model.setResolution(if (it.getBoolean("fullHd")) Resolution.FULL_HD else Resolution.HD)
            model.consentPending(it.getBoolean("awaitingConsent"))
        }
        enableEdgeToEdge()
        setContent {
            RecorderApp(model, onStart = ::startPermissionFlow, onStop = ::stopCapture, onShare = ::share)
        }
    }

    override fun onPostResume() {
        super.onPostResume()
        startGrantedCapture()
        model.refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("notificationAsked", notificationAsked)
        outState.putBoolean("microphone", model.options.value.microphone)
        outState.putBoolean("fullHd", model.options.value.resolution == Resolution.FULL_HD)
        outState.putBoolean("awaitingConsent", model.awaitingConsent.value && grantedConsent == null)
        super.onSaveInstanceState(outState)
    }

    private fun startPermissionFlow() {
        if (model.awaitingConsent.value) return
        val current = model.recording.value
        if (current != RecordingState.Idle && current !is RecordingState.Error) return
        model.showNotice(null)
        model.consentPending(true)
        if (Build.VERSION.SDK_INT >= 33 && !notificationAsked &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationAsked = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            requestMicrophoneOrCapture()
        }
    }

    private fun requestMicrophoneOrCapture() {
        if (model.options.value.microphone &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            requestCapture()
        }
    }

    private fun requestCapture() {
        try {
            val manager = getSystemService(MediaProjectionManager::class.java)
            val request = if (Build.VERSION.SDK_INT >= 34) {
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                manager.createScreenCaptureIntent()
            }
            capturePermission.launch(request)
        } catch (_: RuntimeException) {
            model.consentPending(false)
            model.showNotice("Couldn’t open Android’s screen capture dialog.")
        }
    }

    private fun startGrantedCapture() {
        val consent = grantedConsent ?: return
        grantedConsent = null
        model.consentPending(false)
        if (!RecordingSession.reserve()) return
        val options = model.options.value
        try {
            startForegroundService(Intent(this, RecordingService::class.java)
                .setAction(RecordingService.ACTION_START)
                .putExtra(RecordingService.EXTRA_CONSENT, consent)
                .putExtra(RecordingService.EXTRA_MIC, options.microphone)
                .putExtra(RecordingService.EXTRA_FULL_HD, options.resolution == Resolution.FULL_HD))
        } catch (_: RuntimeException) {
            RecordingSession.finish("Couldn’t start the recording service. Tap Start to grant capture again.")
        }
    }

    private fun stopCapture() {
        try {
            startService(Intent(this, RecordingService::class.java).setAction(RecordingService.ACTION_STOP))
        } catch (_: RuntimeException) {
            model.showNotice("Couldn’t send Stop. Use Android’s screen sharing controls to end recording.")
        }
    }

    private fun share(recording: SavedRecording) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, recording.uri)
            clipData = ClipData.newUri(contentResolver, recording.name, recording.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(send, "Share recording"))
        } catch (_: RuntimeException) {
            model.showNotice("Couldn’t open the share sheet.")
        }
    }
}
