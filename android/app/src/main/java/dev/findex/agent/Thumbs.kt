package dev.findex.agent

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Thumbnails of Results from any Device, fetched through the Server, at most four at a time, and
 * kept in memory (about 600). Tiles scrolled away cancel their request.
 */
object Thumbs {
    private const val SIZE = 256
    private const val RETRY_MS = 20_000L

    private val cache = LruCache<String, ImageBitmap>(600)

    /** Files known to have no thumbnail, so they aren't asked for again. */
    private val none = LruCache<String, Boolean>(4_000)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(4)

    private fun key(h: Hit) = h.id.joinToString("/")

    fun cached(h: Hit): ImageBitmap? = cache.get(key(h))

    /** Loads [h]'s thumbnail, retrying while its Device is asleep; null when it has none. */
    suspend fun load(base: String, token: String, h: Hit): ImageBitmap? {
        val k = key(h)
        cache.get(k)?.let { return it }
        if (none.get(k) != null || !h.isImage || h.id.size != 3) return null
        // A File on this device: decode it here, no round trip through the Server.
        val file = java.io.File(h.path)
        if (file.isFile && file.canRead()) {
            val bmp = withContext(io) { decodeLocal(file) }
            if (bmp != null) cache.put(k, bmp) else none.put(k, true)
            return bmp
        }
        repeat(3) {
            val t = try {
                withContext(io) { SearchApi.thumbnail(base, token, h, SIZE) }
            } catch (e: IOException) {
                Thumb.Later
            }
            when (t) {
                is Thumb.Image -> {
                    val bmp = withContext(Dispatchers.Default) {
                        BitmapFactory.decodeByteArray(t.bytes, 0, t.bytes.size)?.asImageBitmap()
                    }
                    if (bmp != null) cache.put(k, bmp) else none.put(k, true)
                    return bmp
                }
                Thumb.None -> { none.put(k, true); return null }
                Thumb.Later -> delay(RETRY_MS)
            }
        }
        return null
    }

    /** Decodes [file] scaled down to about [SIZE] px (never the full image into memory). */
    private fun decodeLocal(file: java.io.File): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= SIZE) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.path, opts)?.asImageBitmap()
    }
}

/** A Result's picture: its thumbnail when it has one, else an icon. */
@Composable
fun ResultPicture(base: String, token: String, h: Hit, size: Dp) {
    var img by remember(h.id) { mutableStateOf(Thumbs.cached(h)) }
    if (img == null && h.isImage) {
        LaunchedEffect(h.id) { img = Thumbs.load(base, token, h) }
    }
    Box(Modifier.size(size).alpha(if (h.online) 1f else 0.55f), contentAlignment = Alignment.Center) {
        val bmp = img
        if (bmp != null) {
            Image(bmp, contentDescription = h.name, contentScale = ContentScale.Crop, modifier = Modifier.size(size))
        } else {
            Text(
                if (h.folder) "📁" else if (h.isImage) "🖼" else "📄",
                fontSize = (size.value * 0.45f).sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
