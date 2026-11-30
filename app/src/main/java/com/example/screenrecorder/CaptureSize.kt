package com.example.screenrecorder

import android.media.MediaCodecList
import android.media.MediaFormat
import kotlin.math.min

internal data class CaptureSize(val width: Int, val height: Int)

internal fun chooseCaptureSize(width: Int, height: Int, resolution: Resolution): CaptureSize? {
    val encoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        .filter { it.isEncoder && it.supportedTypes.any { type -> type.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) } }
        .sortedByDescending { it.isHardwareAccelerated }
        .mapNotNull { runCatching { it.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities }.getOrNull() }
    val shortEdge = min(width, height)
    val maximum = min(shortEdge, resolution.shortEdge)
    // Keep encoder alignment errors small while looking for the largest supported size.
    for (edge in maximum downTo min(maximum, 360) step 8) {
        val scale = edge.toDouble() / shortEdge
        for (caps in encoders) {
            val w = (width * scale).toInt() / caps.widthAlignment * caps.widthAlignment
            val h = (height * scale).toInt() / caps.heightAlignment * caps.heightAlignment
            if (w > 0 && h > 0 && runCatching { caps.areSizeAndRateSupported(w, h, 30.0) }.getOrDefault(false)) {
                return CaptureSize(w, h)
            }
        }
    }
    return null
}
