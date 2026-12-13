package com.opencloudgaming.opennow

import android.app.Application
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.util.Log
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.memoryCacheMaxSizePercentWhileInBackground
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import okio.Path.Companion.toOkioPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Everything OpenNOW's Application used to own, usable from any Application. CreteOS embeds this client as
 * its GeForce NOW engine (its own `:gfn` process inside the CreteOS app), where the Application is CreteOS's.
 * [OpenNowApplication] delegates here, so the standalone app is unchanged.
 */
class OpenNowRuntime private constructor(internal val app: Application) {
    private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val startupDataReady = CompletableDeferred<Unit>()
    private val diagnosticsReady = CompletableDeferred<Unit>()
    @Volatile private var artworkImageLoader: ImageLoader? = null
    internal val httpClient by lazy(::defaultHttpClient)
    internal val serverInfoRepository by lazy { GfnServerInfoRepository(httpClient) }
    internal val authStore by lazy { AuthStore(app) }
    internal val authRepository by lazy { GfnAuthRepository(app, authStore, httpClient) }
    internal val localTvConnector by lazy { LocalTvConnector() }
    internal val diagnosticHistoryStore by lazy { DiagnosticHistoryStore(app.filesDir) }
    internal val streamDiagnosticCheckpointStore by lazy {
        StreamDiagnosticCheckpointStore(app.filesDir.resolve("diagnostic-history"))
    }
    internal val javaCrashDiagnostics by lazy { JavaCrashDiagnostics(app.filesDir.resolve("diagnostic-history")) }

    @Volatile private var started = false

    private fun start() {
        if (started) return
        started = true
        CreteBuild.init(app)
        // Not OpenNOW's own Application (embedded in CreteOS): give Coil the tuned loader anyway.
        if (app !is SingletonImageLoader.Factory) SingletonImageLoader.setSafe { newImageLoader(it) }
        javaCrashDiagnostics.loadPrevious()
        val androidCrashHandler = Thread.getDefaultUncaughtExceptionHandler()
            ?: Thread.UncaughtExceptionHandler { _, _ ->
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        Thread.setDefaultUncaughtExceptionHandler(
            javaCrashDiagnostics.handler(androidCrashHandler, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
        )
        startupScope.launch {
            try {
                runCatching { diagnosticHistoryStore.beginAppRun() }
                    .onFailure { error ->
                        Log.w(OPENNOW_DEBUG_LOG_TAG, "Could not rotate diagnostic history", error)
                    }
                runCatching { streamDiagnosticCheckpointStore.beginAppRun() }
                    .onFailure { error ->
                        Log.w(OPENNOW_DEBUG_LOG_TAG, "Could not rotate stream checkpoint", error)
                    }
            } finally {
                diagnosticsReady.complete(Unit)
            }
        }

        startupScope.launch {
            runCatching {
                SettingsStore(app).settings.value.also {
                    // Warm secure auth and run its one-time migration on the same background path.
                    authStore.state.value
                }
            }
            startupDataReady.complete(Unit)
            if (isTelevisionDevice()) {
                delay(TV_BACKGROUND_SERVICE_START_DELAY_MS)
            }
            withContext(Dispatchers.Main) {
                initializeBackgroundServices()
            }
        }
    }

    /**
     * Coil's default loader builds its own OkHttp client, which means a second connection pool,
     * dispatcher and thread pool alongside the one the API already uses — and no shared TLS session
     * reuse with the CDN. Handing it [httpClient] collapses that back to one, and the caches below
     * are sized deliberately rather than left to a fraction of whatever the device reports.
     */
    fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { httpClient }))
            }
            .memoryCache {
                // Poster art is re-shown constantly while scrolling a grid; this is the cache that
                // keeps a fling from re-decoding every bitmap it passes.
                MemoryCache.Builder()
                    .maxSizePercent(context, IMAGE_MEMORY_CACHE_FRACTION)
                    .build()
            }
            // TV processes can stay cached after the UI closes. Release decoded artwork as soon
            // as the UI is hidden so the system has more room to keep the process alive.
            .memoryCacheMaxSizePercentWhileInBackground(if (isTelevisionDevice()) 0.0 else 1.0)
            .diskCache {
                DiskCache.Builder()
                    .directory(app.cacheDir.resolve(IMAGE_DISK_CACHE_DIR).toOkioPath())
                    .maxSizeBytes(IMAGE_DISK_CACHE_BYTES)
                    .build()
            }
            // Keep visible artwork requestable during a fling, but bound the work behind it. The
            // old UI-side pause replaced every newly composed card with shimmer until scrolling
            // stopped. A small fetch pool and an even smaller decode pool protect low-end devices
            // without unmounting cached images as they move in and out of the Lazy grid window.
            // Mapping and cache-key creation precede fetching. Keep that work off the UI thread
            // too; fetcher/decoder dispatchers alone do not move Coil's interceptor chain.
            .interceptorCoroutineContext(Dispatchers.IO.limitedParallelism(IMAGE_FETCH_PARALLELISM))
            .fetcherCoroutineContext(Dispatchers.IO.limitedParallelism(IMAGE_FETCH_PARALLELISM))
            .decoderCoroutineContext(Dispatchers.IO.limitedParallelism(IMAGE_DECODE_PARALLELISM))
            // Artwork that is already in memory should appear instantly; a fade on every cell makes
            // a fast grid look slower than it is.
            .crossfade(false)
            .build()
            .also { artworkImageLoader = it }

    internal fun releaseCachedArtworkForStream() {
        artworkImageLoader?.memoryCache?.clear()
    }

    internal suspend fun awaitDiagnosticsReady() = diagnosticsReady.await()

    internal suspend fun awaitStartupData() {
        startupDataReady.await()
    }

    fun terminate() {
        localTvConnector.close()
    }

    private fun initializeBackgroundServices() {
        // Embedded in CreteOS the worker would run in CreteOS's main process beside this `:gfn` process and
        // write the same auth store; sessions are refreshed when the engine opens instead.
        if (CreteBuild.embedded) return
        AndroidAuthRefreshScheduler.schedule(app)
    }

    private fun isTelevisionDevice(): Boolean =
        app.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            app.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION

    companion object {
        @Volatile private var instance: OpenNowRuntime? = null

        /** The process's runtime, started on first use. */
        fun get(context: android.content.Context): OpenNowRuntime = instance ?: synchronized(this) {
            instance ?: OpenNowRuntime(context.applicationContext as Application).also {
                instance = it
                it.start()
            }
        }

        private const val TV_BACKGROUND_SERVICE_START_DELAY_MS = 2_500L
        private const val IMAGE_MEMORY_CACHE_FRACTION = 0.25
        private const val IMAGE_DISK_CACHE_DIR = "image_cache"
        private const val IMAGE_DISK_CACHE_BYTES = 256L * 1024 * 1024
        private const val IMAGE_FETCH_PARALLELISM = 4
        private const val IMAGE_DECODE_PARALLELISM = 2
    }
}
