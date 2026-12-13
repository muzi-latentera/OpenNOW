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

    /** Built into the CreteOS app itself (the `:engine` module), running in its `:gfn` process. */
    @Volatile var embedded: Boolean = false
        private set

    fun init(context: Context) {
        embedded = runCatching {
            context.packageManager.getApplicationInfo(context.packageName, android.content.pm.PackageManager.GET_META_DATA)
                .metaData?.getBoolean(EMBEDDED_META_DATA, false) == true
        }.getOrDefault(false)
        active = embedded || context.packageName.endsWith(".crete")
    }

    const val EMBEDDED_META_DATA = "com.opencloudgaming.opennow.EMBEDDED"
}
