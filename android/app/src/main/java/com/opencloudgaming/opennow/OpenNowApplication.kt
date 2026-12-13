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

class OpenNowApplication : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        OpenNowRuntime.get(this)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        OpenNowRuntime.get(this).newImageLoader(context)

    override fun onTerminate() {
        OpenNowRuntime.get(this).terminate()
        super.onTerminate()
    }
}
