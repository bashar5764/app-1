package io.openmoney.app.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.math.BigInteger
import java.util.UUID

/**
 * Stores compressed receipt photos strictly inside app-private local storage (`filesDir/receipts`).
 * Zero network uploads, zero external storage permissions required.
 */
class ReceiptStorage(private val context: Context) {
    private val receiptsDir: File
        get() = File(context.filesDir, "receipts").apply { mkdirs() }

    fun saveReceiptFromUri(uri: Uri): String? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val boundsStream = context.contentResolver.openInputStream(uri) ?: return null
            boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val maxDimension = 1600
            val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decodeStream = context.contentResolver.openInputStream(uri) ?: return null
            val original = decodeStream.use { BitmapFactory.decodeStream(it, null, decodeOpts) } ?: return null

            var scaled: Bitmap? = null
            var file: File? = null
            try {
                scaled = scaleDownIfNeeded(original, maxDimension = maxDimension)
                val target = File(receiptsDir, "receipt_${UUID.randomUUID()}.jpg")
                file = target
                val ok = FileOutputStream(target).use { out ->
                    val compressed = scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
                    out.flush()
                    compressed
                }
                if (!ok) {
                    runCatching { target.delete() }
                    return null
                }
                return target.absolutePath
            } catch (e: Exception) {
                runCatching { file?.delete() }
                throw e
            } finally {
                if (scaled != null && scaled !== original) scaled.recycle()
                original.recycle()
            }
        }.getOrNull()
    }

    fun createTempCameraFile(): File = File(receiptsDir, "receipt_${UUID.randomUUID()}.jpg")

    fun isSafeReceiptPath(path: String?): Boolean = isSafeReceiptPath(receiptsDir, path)

    fun loadBitmap(path: String?, maxDimension: Int = 1024): Bitmap? {
        if (!isSafeReceiptPath(path)) return null
        val file = File(path!!)
        if (!file.exists() || !file.isFile) return null
        val safeMax = maxDimension.coerceAtLeast(1)
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, safeMax)
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        }.getOrNull()
    }

    fun deleteReceipt(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching {
            if (!isSafeReceiptPath(path)) return
            val file = File(path)
            if (file.exists() && file.isFile) {
                file.delete()
            }
        }
    }

    private fun computeInSampleSize(width: Int, height: Int, maxDimension: Int): Int {
        val safeMax = maxDimension.coerceAtLeast(1)
        var sampleSize = 1
        while (width / sampleSize > safeMax || height / sampleSize > safeMax) {
            sampleSize *= 2
        }
        return sampleSize
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val maxSide = maxOf(bitmap.width, bitmap.height)
        if (maxSide <= maxDimension) return bitmap
        val ratio = maxDimension.toFloat() / maxSide.toFloat()
        val w = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val h = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }

    companion object {
        const val DEFAULT_EXPORT_MAX_AGE_MILLIS = 24L * 60L * 60L * 1000L

        fun isSafeReceiptPath(receiptsDir: File, path: String?): Boolean {
            if (path.isNullOrBlank()) return false
            if (path.contains('\u0000')) return false
            if (path.endsWith('/') || path.endsWith('\\') || path.contains('\\')) return false
            if (path.split('/').any { it == ".." }) return false
            return runCatching {
                val file = File(path)
                if (file.exists() && file.isDirectory) return false
                file.canonicalFile.parentFile?.canonicalPath == receiptsDir.canonicalPath
            }.getOrDefault(false)
        }

        fun pruneOldExports(
            exportsDir: File,
            maxAgeMillis: Long = DEFAULT_EXPORT_MAX_AGE_MILLIS,
            nowMillis: Long = System.currentTimeMillis()
        ): Int {
            if (!exportsDir.exists() || !exportsDir.isDirectory) return 0
            val canonicalDir = runCatching { exportsDir.canonicalPath }.getOrNull() ?: return 0
            val cutoffBig = BigInteger.valueOf(nowMillis).subtract(BigInteger.valueOf(maxAgeMillis.coerceAtLeast(0L)))
            var deleted = 0
            exportsDir.listFiles()?.forEach { file ->
                if (!file.isFile) return@forEach
                val inDir = runCatching { file.canonicalFile.parentFile?.canonicalPath == canonicalDir }.getOrDefault(false)
                if (inDir && BigInteger.valueOf(file.lastModified()) < cutoffBig) {
                    if (runCatching { file.delete() }.getOrDefault(false)) deleted++
                }
            }
            return deleted
        }
    }
}
