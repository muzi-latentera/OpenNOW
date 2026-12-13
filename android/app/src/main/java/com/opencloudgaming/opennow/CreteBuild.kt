package com.opencloudgaming.opennow

import android.content.Context

/**
 * CreteOS build (`-PcreteBuild`, package `.crete`): OpenNOW runs as CreteOS's GeForce NOW engine on a
 * controller-only console (often a phone with no usable screen, seen through glasses). CreteOS launches go
 * straight to the queue and the stream, without the store, adverts, tutorials or extra prompts, which a
 * player holding only a controller cannot sensibly answer (13 Dec, Galaxy S25). Kept to this file and small
 * guarded checks so upstream merges stay easy.
 */
internal object CreteBuild {
    @Volatile var active: Boolean = false
        private set

    fun init(context: Context) {
        active = context.packageName.endsWith(".crete")
    }
}
