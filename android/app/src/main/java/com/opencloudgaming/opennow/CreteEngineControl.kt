package com.opencloudgaming.opennow

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState

/**
 * CreteOS's game menu reads and changes the running stream's settings through this, so they live in CreteOS's own
 * menu instead of OpenNOW's panel (owner, 13 Dec: "most if not all of those in the creteos quick menu"). The stream
 * screen registers a [Controller] while it is up; [CreteEngineControlService] answers CreteOS in the engine's process.
 *
 * Protocol (Messenger, same app only: the service is not exported):
 *  - [MSG_READ]: reply carries [KEY_ITEMS], the settings as they are now, and [KEY_ACTIVE].
 *  - [MSG_PERFORM] with [KEY_ITEM] and [KEY_DIRECTION] (-1, 0 or 1): change one, then reply as for a read.
 */
internal object CreteEngineControl {
    const val MSG_READ = 1
    const val MSG_PERFORM = 2
    const val KEY_ITEMS = "items"
    const val KEY_ACTIVE = "active"
    const val KEY_ITEM = "item"
    const val KEY_DIRECTION = "direction"

    /** TOGGLE: A switches it, left/right too. STEP: left/right change the value, A steps up. ACTION: A does it. */
    enum class Kind { TOGGLE, STEP, ACTION }

    /**
     * One setting as CreteOS shows it. [icon] is a name from a small fixed set CreteOS maps to its own icons.
     * [closesMenu]: CreteOS closes its menu first (keys and overlays that act on the game itself).
     */
    data class Item(
        val key: String,
        val label: String,
        val kind: Kind,
        val value: String? = null,
        val detail: String? = null,
        val on: Boolean = false,
        val icon: String = "settings",
        val closesMenu: Boolean = false,
    ) {
        fun toBundle(): Bundle = Bundle().apply {
            putString("key", key)
            putString("label", label)
            putString("kind", kind.name)
            putString("value", value)
            putString("detail", detail)
            putBoolean("on", on)
            putString("icon", icon)
            putBoolean("closesMenu", closesMenu)
        }
    }

    interface Controller {
        fun items(): List<Item>
        fun perform(key: String, direction: Int)
    }

    @Volatile var controller: Controller? = null

    /**
     * Ask CreteOS (this app's main process) to open its game menu over the stream. If CreteOS cannot open it (no
     * accessibility service, no launch it can show a menu for), [fallback] runs: this screen's own panel or exit
     * dialog, so the player is never left without a way out (13 Dec review).
     */
    fun requestCreteMenu(context: android.content.Context, fallback: () -> Unit) {
        val sent = runCatching {
            context.sendOrderedBroadcast(Intent("io.latent.creteos.action.OPEN_GAME_MENU").setPackage(context.packageName),
                "io.latent.creteos.permission.STREAM_STATS",
                object : android.content.BroadcastReceiver() {
                    override fun onReceive(c: android.content.Context, i: Intent) {
                        if (resultCode != android.app.Activity.RESULT_OK) fallback()
                    }
                }, Handler(Looper.getMainLooper()), android.app.Activity.RESULT_CANCELED, null, null)
        }.isSuccess
        if (!sent) fallback()
    }

    /** Show a notice as CreteOS's banner on the glasses; [fallback] shows this screen's own when CreteOS does not. */
    fun postCreteNotice(context: android.content.Context, title: String, detail: String?, fallback: () -> Unit) {
        val sent = runCatching {
            context.sendOrderedBroadcast(Intent("io.latent.creteos.action.STREAM_NOTICE").setPackage(context.packageName)
                .putExtra("title", title).putExtra("detail", detail).putExtra("warning", true),
                "io.latent.creteos.permission.STREAM_STATS",
                object : android.content.BroadcastReceiver() {
                    override fun onReceive(c: android.content.Context, i: Intent) {
                        if (resultCode != android.app.Activity.RESULT_OK) fallback()
                    }
                }, Handler(Looper.getMainLooper()), android.app.Activity.RESULT_CANCELED, null, null)
        }.isSuccess
        if (!sent) fallback()
    }

    fun state(): Bundle = Bundle().apply {
        val current = controller
        putBoolean(KEY_ACTIVE, current != null)
        putParcelableArrayList(KEY_ITEMS, ArrayList(runCatching { current?.items() }.getOrNull().orEmpty().map { it.toBundle() }))
    }
}

/** Answers CreteOS's game menu (see [CreteEngineControl]); runs in the engine's `:gfn` process. */
class CreteEngineControlService : Service() {
    private val handler = Handler(Looper.getMainLooper()) { message ->
        val reply = message.replyTo
        if (message.what == CreteEngineControl.MSG_PERFORM) {
            val key = message.data?.getString(CreteEngineControl.KEY_ITEM)
            val direction = message.data?.getInt(CreteEngineControl.KEY_DIRECTION) ?: 0
            // Keys and the keyboard: CreteOS closes its menu first and asks for a short wait, so they reach the
            // stream rather than CreteOS's menu window.
            val delayMs = (message.data?.getLong(KEY_DELAY_MS) ?: 0L).coerceIn(0L, 2_000L)
            if (key != null) Handler(Looper.getMainLooper()).postDelayed({
                val controller = CreteEngineControl.controller
                android.util.Log.i(TAG, "CreteOS changes $key ($direction)${if (controller == null) ": no stream screen" else ""}")
                runCatching { controller?.perform(key, direction) }
                    .onFailure { android.util.Log.w(TAG, "Could not change $key", it) }
            }, delayMs)
        }
        if (reply != null) {
            // Let the stream screen recompose with the change before reading it back.
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching { reply.send(Message.obtain(null, message.what).apply { data = CreteEngineControl.state() }) }
            }, if (message.what == CreteEngineControl.MSG_PERFORM) 120L else 0L)
        }
        true
    }
    private val messenger = Messenger(handler)

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    private companion object {
        const val TAG = "CreteEngineControl"
        const val KEY_DELAY_MS = "delayMs"
    }
}

/** Registers the stream screen's settings with [CreteEngineControl] while it is shown (CreteOS builds only). */
@Composable
internal fun CreteEngineControlBinding(
    items: () -> List<CreteEngineControl.Item>,
    perform: (String, Int) -> Unit,
) {
    if (!CreteBuild.active) return
    val currentItems by rememberUpdatedState(items)
    val currentPerform by rememberUpdatedState(perform)
    DisposableEffect(Unit) {
        val controller = object : CreteEngineControl.Controller {
            override fun items() = currentItems()
            override fun perform(key: String, direction: Int) = currentPerform(key, direction)
        }
        CreteEngineControl.controller = controller
        onDispose { if (CreteEngineControl.controller === controller) CreteEngineControl.controller = null }
    }
}

/** Steps [value] by [step] in [range] for a left/right press; A (0) steps up and wraps to the start. */
internal fun creteStep(value: Int, direction: Int, step: Int, range: IntRange): Int = when {
    direction == 0 -> if (value + step > range.last) range.first else value + step
    else -> (value + direction * step).coerceIn(range)
}
