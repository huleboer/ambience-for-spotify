package io.github.huleboer.hearth

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.os.Build
import android.view.Display

/** What the device can take, for the settings that are left on Auto. [screenLines] is the height of its sharpest picture. */
data class Device(val memoryMb: Long, val lowRam: Boolean, val screenLines: Int) {
    val weak get() = lowRam || memoryMb < 1_600

    /** Each time the video had to be stopped ([strain]) it goes one step down. */
    fun quality(phone: Boolean, strain: Int): Quality {
        val start = when {
            weak -> Quality.MEDIUM
            // 4K needs more than the 2 GB that many TV boxes have, and is of no use on a smaller screen.
            phone || memoryMb < 2_600 || screenLines <= 1080 -> Quality.HD
            else -> Quality.BEST
        }
        return Quality.entries[(start.ordinal + strain).coerceAtMost(Quality.LOW.ordinal)]
    }

    companion object {
        /** Whether a chip decodes AV1. Without one the processor has to, which takes most of it. */
        val decodesAv1 by lazy {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { codec ->
                !codec.isEncoder && codec.supportedTypes.any { it.equals("video/av01", ignoreCase = true) } &&
                    if (Build.VERSION.SDK_INT >= 29) codec.isHardwareAccelerated else !codec.name.startsWith("OMX.google.") && !codec.name.startsWith("c2.android.")
            }
        }

        fun of(context: Context): Device {
            val activities = context.getSystemService(ActivityManager::class.java)
            val memory = ActivityManager.MemoryInfo().also(activities::getMemoryInfo)
            val modes = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.supportedModes.orEmpty()
            return Device(memory.totalMem / 1_048_576, activities.isLowRamDevice, modes.maxOfOrNull { minOf(it.physicalWidth, it.physicalHeight) } ?: 1080)
        }
    }
}
