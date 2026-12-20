package app.shiori.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

internal actual object ImageReader {
    actual fun size(bytes: ByteArray): Pair<Int, Int>? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        return (options.outWidth to options.outHeight).takeIf { it.first > 0 && it.second > 0 }
    }

    actual fun pixels(bytes: ByteArray): IntArray? {
        val (w, h) = size(bytes) ?: return null
        val options = BitmapFactory.Options().apply { inSampleSize = (maxOf(w, h) / 64).coerceAtLeast(1) }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val small = Bitmap.createScaledBitmap(bitmap, 32, 32, true)
        return IntArray(32 * 32).also { small.getPixels(it, 0, 32, 0, 0, 32, 32) }
    }

    actual fun shrink(bytes: ByteArray, maxWidth: Int): ByteArray? {
        val (w, _) = size(bytes) ?: return null
        // 元の大きさのまま開くとメモリが足りなくなるので、先に粗く縮めて読む
        val options = BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit((w / maxWidth).coerceAtLeast(1)) }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val small = if (bitmap.width <= maxWidth) bitmap else {
            Bitmap.createScaledBitmap(bitmap, maxWidth, (bitmap.height.toLong() * maxWidth / bitmap.width).toInt().coerceAtLeast(1), true)
        }
        @Suppress("DEPRECATION") // 新しい指定はAndroid 11から
        return ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.WEBP, 82, it) }.toByteArray()
    }
}
