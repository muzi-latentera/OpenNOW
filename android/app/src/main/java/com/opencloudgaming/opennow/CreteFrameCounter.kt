package com.opencloudgaming.opennow

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private const val LEVEL = "level"
private fun counterPrefs(context: Context) = context.getSharedPreferences("crete_frame_counter", Context.MODE_PRIVATE)

internal object CreteFrameCounter {
    private val current = MutableStateFlow(0)
    private var initialized = false

    fun levels(context: Context): StateFlow<Int> {
        if (!initialized && context.packageName.endsWith(".crete")) {
            current.value = counterPrefs(context).getInt(LEVEL, 0)
            initialized = true
        }
        return current
    }

    fun set(context: Context, level: Int) {
        counterPrefs(context).edit().putInt(LEVEL, level).apply()
        initialized = true
        current.value = level
    }
}

/** Only the CreteOS build enables this signature-protected receiver. */
class CreteFrameCounterReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "io.latent.creteos.action.FRAME_COUNTER" || !isOrderedBroadcast) return
        val requested = intent.getIntExtra(LEVEL, -1)
        if (requested in 0..1) CreteFrameCounter.set(context, requested)
        resultCode = CreteFrameCounter.levels(context).value
    }
}
