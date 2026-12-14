package com.arcu.attnd.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.arcu.attnd.domain.ImageCachePlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Tiny image loader: memory → disk → network. An in-memory LruCache (1/8 of the heap) holds
 * decoded bitmaps; [ImageDiskCache] (API-007, attached by AppGraph) holds the original files in
 * `filesDir/images/` so the event's images work offline; BitmapFactory decodes downsampled to
 * [maxDimension]. Concurrent requests for the same URL share one download. Images are public
 * (Cloudinary/Google), so no auth header. The data layer's side of `ui/components/RemoteImage.kt` (the UI
 * never opens a connection); every image request goes through [ImageDiskCache].
 */
object ImageLoader {

    /** Set once at startup; without it (e.g. previews) images come from the network only. */
    @Volatile
    var diskCache: ImageDiskCache? = null

    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount / 1024
    }
    /** Downloads run here, not in the caller's scope, so one cancelled caller doesn't cancel the others. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlightLock = Mutex()
    private val inFlight = HashMap<String, Deferred<Bitmap?>>()

    fun cached(url: String, maxDimension: Int): Bitmap? = cache.get(key(url, maxDimension))

    suspend fun load(url: String, maxDimension: Int = 1024): Bitmap? {
        val key = key(url, maxDimension)
        cache.get(key)?.let { return it }
        val deferred = inFlightLock.withLock {
            inFlight.getOrPut(key) {
                scope.async {
                    try {
                        fetch(url, maxDimension)?.also { cache.put(key, it) }
                    } finally {
                        inFlightLock.withLock { inFlight.remove(key) }
                    }
                }
            }
        }
        return deferred.await()
    }

    private fun key(url: String, maxDimension: Int) = "$maxDimension|$url"

    private suspend fun fetch(url: String, maxDimension: Int): Bitmap? = withContext(Dispatchers.IO) {
        // API-031: live Google place photos stay in memory only (Google's terms: never stored).
        val disk = diskCache?.takeUnless { ImageCachePlan.isLivePlacePhoto(url) } ?: return@withContext download(url, maxDimension)
        disk.file(url)?.let { file ->
            decodeFile(file, maxDimension)?.let { return@withContext it }
            disk.evict(url) // unreadable: fetch it again
        }
        when (val result = disk.fetch(url)) {
            is ImageFetch.Stored -> decodeFile(result.file, maxDimension) ?: run {
                disk.evict(url)
                null
            }
            ImageFetch.TooLarge -> download(url, maxDimension) // shown, but never stored
            ImageFetch.Failed -> null
        }
    }

    /** Into memory only (no disk cache, a live Google place photo, a file too large to store). */
    private suspend fun download(url: String, maxDimension: Int): Bitmap? =
        ImageDiskCache.downloadBytes(url)?.let { decode(it, maxDimension) }

    private fun decode(bytes: ByteArray, maxDimension: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val options = sampledOptions(bounds, maxDimension) ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun decodeFile(file: File, maxDimension: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val options = sampledOptions(bounds, maxDimension) ?: return null
        return BitmapFactory.decodeFile(file.path, options)
    }

    /** Power-of-two downsampling so neither side is needlessly above [maxDimension]; null when undecodable. */
    private fun sampledOptions(bounds: BitmapFactory.Options, maxDimension: Int): BitmapFactory.Options? {
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxDimension || bounds.outHeight / (sample * 2) >= maxDimension) {
            sample *= 2
        }
        return BitmapFactory.Options().apply { inSampleSize = sample }
    }
}
