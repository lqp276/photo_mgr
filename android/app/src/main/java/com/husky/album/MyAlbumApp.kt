package com.husky.album

import android.app.Application
import coil.ImageLoader
import com.husky.album.data.Net
import com.husky.album.download.DownloadStore
import com.husky.album.upload.UploadStore

/**
 * App-wide Coil ImageLoader. Built on [Net.http] so thumbnail requests carry
 * the same session cookies as the API client (otherwise they would 401).
 */
object Images {
    lateinit var loader: ImageLoader
        private set

    fun init(application: Application) {
        loader = ImageLoader.Builder(application)
            .okHttpClient { Net.http }
            .crossfade(true)
            // Cap the bitmap cache: on memory-starved devices an unbounded
            // thumbnail cache adds pressure exactly when the system is already
            // thrashing (the black-screen incidents happened at ~96MB free).
            .memoryCache {
                coil.memory.MemoryCache.Builder(application)
                    .maxSizePercent(0.06)
                    .build()
            }
            .build()
    }
}

class MyAlbumApp : Application() {

    override fun onCreate() {
        super.onCreate()
        Net.init(this)
        DownloadStore.init(this)
        UploadStore.init(this)
        Images.init(this)
        Diag.installMainThreadWatchdog()
    }
}