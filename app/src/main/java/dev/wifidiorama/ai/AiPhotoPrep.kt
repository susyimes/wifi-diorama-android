package dev.wifidiorama.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** EXIF-normalized JPEG encoder (<= 2048 px, Q=93, <= 5 MB) with immediate temp file cleanup. */
data class PreparedPhoto(val jpegBytes: ByteArray, val thumbnail: Bitmap)

object AiPhotoPrep {
    private const val MAX_EDGE = 2048
    private const val JPEG_QUALITY = 93
    private const val MAX_BYTES = 5_000_000
    private const val THUMB_EDGE = 240

    fun createCameraFile(context: Context): Pair<File, Uri> {
        val dir = File(context.cacheDir, "ai_capture").apply { mkdirs() }
        val file = File(dir, "plan_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return file to uri
    }

    fun prepareFromFile(file: File): PreparedPhoto {
        try {
            require(file.exists() && file.length() > 0L) { "照片文件为空" }
            val orientation = readExif(file.inputStream())
            val raw = decodeBounded(
                openBounds = { file.inputStream() },
                openBitmap = { file.inputStream() }
            )
            return encodeNormalized(raw, orientation)
        } finally {
            runCatching { file.delete() }
        }
    }

    fun prepareFromUri(context: Context, uri: Uri): PreparedPhoto {
        val resolver = context.contentResolver
        val orientation = resolver.openInputStream(uri)?.use { readExif(it) }
            ?: ExifInterface.ORIENTATION_NORMAL
        val raw = decodeBounded(
            openBounds = { resolver.openInputStream(uri) ?: error("无法读取图片") },
            openBitmap = { resolver.openInputStream(uri) ?: error("无法读取图片") }
        )
        return encodeNormalized(raw, orientation)
    }

    private fun readExif(stream: InputStream): Int = try {
        stream.use {
            ExifInterface(it).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }
    } catch (_: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }

    private fun decodeBounded(
        openBounds: () -> InputStream,
        openBitmap: () -> InputStream
    ): Bitmap {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openBounds().use { BitmapFactory.decodeStream(it, null, opts) }
        val w = opts.outWidth
        val h = opts.outHeight
        require(w > 0 && h > 0) { "无法解码图片" }
        var sample = 1
        while (max(w / sample, h / sample) > MAX_EDGE * 2) sample *= 2
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return openBitmap().use { BitmapFactory.decodeStream(it, null, decodeOpts) }
            ?: error("无法解码图片")
    }

    private fun encodeNormalized(decoded: Bitmap, orientation: Int): PreparedPhoto {
        val oriented = applyExif(decoded, orientation)
        if (oriented !== decoded) decoded.recycle()

        val scaled = scaleToMaxEdge(oriented, MAX_EDGE)
        if (scaled !== oriented) oriented.recycle()

        val out = ByteArrayOutputStream()
        var quality = JPEG_QUALITY
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        while (out.size() > MAX_BYTES && quality > 65) {
            out.reset()
            quality -= 8
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        }
        val bytes = out.toByteArray()
        require(bytes.size in 1..MAX_BYTES) { "照片超过 5 MB 限制" }

        val thumb = scaleToMaxEdge(scaled, THUMB_EDGE)
        if (thumb !== scaled) scaled.recycle()
        return PreparedPhoto(bytes, thumb)
    }

    private fun scaleToMaxEdge(src: Bitmap, maxEdge: Int): Bitmap {
        val longest = max(src.width, src.height)
        if (longest <= maxEdge) return src
        val ratio = maxEdge.toFloat() / longest
        val nw = max(1, (src.width * ratio).roundToInt())
        val nh = max(1, (src.height * ratio).roundToInt())
        return Bitmap.createScaledBitmap(src, nw, nh, true)
    }

    private fun applyExif(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
}
