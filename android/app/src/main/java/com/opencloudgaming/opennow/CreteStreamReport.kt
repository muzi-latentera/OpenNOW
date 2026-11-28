package com.opencloudgaming.opennow

import android.content.Context
import android.content.Intent

/**
 * CreteOS build only (package ending ".crete"): at the end of a stream, hand CreteOS the average displayed
 * frame rate it shows as Windows' "Last measured GeForce NOW stream". Only CreteOS can receive it (a
 * signature permission it defines); nothing leaves the device.
 */
internal class CreteStreamReport {
    private var total = 0L
    private var samples = 0

    @Synchronized fun sample(fps: Int?) {
        if (fps == null || fps !in 1..1000) return
        total += fps; samples += 1
    }

    @Synchronized fun reset() {
        total = 0
        samples = 0
    }

    @Synchronized fun send(context: Context, token: String) {
        val count = samples
        val average = if (count > 0) total.toFloat() / count else 0f
        reset()
        if (!context.packageName.endsWith(".crete") || count < 3 || average <= 0f) return
        val intent = Intent(ACTION).setPackage(CRETEOS)
            .putExtra("sessionToken", token)
            .putExtra("endedAt", System.currentTimeMillis() / 1000L)
            .putExtra("displayedFps", average)
        runCatching { context.sendBroadcast(intent, PERMISSION) }
    }

    companion object {
        const val ACTION = "io.latent.creteos.action.GFN_STREAM_STATS"
        const val PERMISSION = "io.latent.creteos.permission.STREAM_STATS"
        private const val CRETEOS = "io.latent.creteos"
    }
}
