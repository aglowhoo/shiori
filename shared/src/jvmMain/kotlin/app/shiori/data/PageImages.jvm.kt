package app.shiori.data

import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

internal actual object ImageReader {
    actual fun size(bytes: ByteArray): Pair<Int, Int>? =
        ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { input ->
            val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
            try {
                reader.input = input
                reader.getWidth(0) to reader.getHeight(0)
            } catch (_: Exception) {
                null // 途中で切れている、壊れているなど
            } finally {
                reader.dispose()
            }
        }

    actual fun pixels(bytes: ByteArray): IntArray? {
        val image = runCatching { ImageIO.read(ByteArrayInputStream(bytes)) }.getOrNull() ?: return null
        val small = BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB)
        small.createGraphics().apply { drawImage(image, 0, 0, 32, 32, null) }.dispose()
        return small.getRGB(0, 0, 32, 32, null, 0, 32)
    }

    actual fun shrink(bytes: ByteArray, maxWidth: Int): ByteArray? {
        val image = runCatching { ImageIO.read(ByteArrayInputStream(bytes)) }.getOrNull() ?: return null
        val width = minOf(image.width, maxWidth)
        val height = (image.height.toLong() * width / image.width).toInt().coerceAtLeast(1)
        val small = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        small.createGraphics().apply { drawImage(image, 0, 0, width, height, Color.WHITE, null) }.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(small, "jpg", it) }.toByteArray()
    }
}
