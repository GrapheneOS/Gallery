package com.dot.gallery.core.metadata

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.dot.gallery.core.util.MAX_ENCODED_MEDIA_BYTES
import com.dot.gallery.core.util.SizeLimitedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

private const val PREVIEW_PIXELS = 1024

private class PicturePreview(
    val width: Int,
    val height: Int,
    val bitmap: Bitmap,
)

/**
 * Writes [input] to [output] without metadata, after checking that the picture is the same.
 *
 * @throws UnsupportedMediaFormatException when the format cannot be cleaned
 * @throws IOException when the file is damaged, too large, or its cleaned copy fails the check
 */
internal fun removeMetadataVerified(
    input: InputStream,
    output: OutputStream,
    mode: MetadataRemovalMode,
) {
    try {
        val source = SizeLimitedInputStream(
            inputStream = input,
            maximumBytes = MAX_ENCODED_MEDIA_BYTES,
        ).readBytes()
        val cleaned = removeMetadata(source = source, mode = mode)
        if (!isSamePicture(first = source, second = cleaned)) {
            throw IOException("The picture has changed")
        }
        if (!removeMetadata(source = cleaned, mode = mode).contentEquals(cleaned)) {
            throw IOException("Some metadata was left")
        }
        output.write(cleaned)
    } catch (error: OutOfMemoryError) {
        throw IOException("Not enough memory for this file", error)
    }
}

private fun isSamePicture(first: ByteArray, second: ByteArray): Boolean {
    val firstPreview = decodePreview(encoded = first)
    val secondPreview = decodePreview(encoded = second)
    if (firstPreview == null || secondPreview == null) {
        return false
    }

    val hasSameSize = firstPreview.width == secondPreview.width &&
            firstPreview.height == secondPreview.height
    val hasSameColours = firstPreview.bitmap.colorSpace == secondPreview.bitmap.colorSpace &&
            firstPreview.bitmap.hasGainmap() == secondPreview.bitmap.hasGainmap()
    return hasSameSize &&
            hasSameColours &&
            firstPreview.bitmap.sameAs(secondPreview.bitmap)
}

private fun decodePreview(encoded: ByteArray): PicturePreview? {
    val options = BitmapFactory.Options()
    options.inJustDecodeBounds = true
    BitmapFactory.decodeByteArray(encoded, 0, encoded.size, options)
    val width = options.outWidth
    val height = options.outHeight

    options.inJustDecodeBounds = false
    options.inSampleSize = maxOf(width, height) / PREVIEW_PIXELS
    return BitmapFactory.decodeByteArray(encoded, 0, encoded.size, options)?.let { bitmap ->
        PicturePreview(width = width, height = height, bitmap = bitmap)
    }
}
