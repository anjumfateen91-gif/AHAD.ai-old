package com.example.data

import android.app.ActivityManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.speech.SpeechRecognizer
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max

data class LoadedDocument(
    val name: String,
    val mimeType: String,
    val bytes: ByteArray? = null,
    val textContent: String? = null,
)

class MediaHelper(private val context: Context) {

    private val imageDir: File
        get() = File(context.filesDir, "generated_images").apply { if (!exists()) mkdirs() }

    fun getDeviceProfile(): DeviceProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        val totalGb = info.totalMem / (1024.0 * 1024.0 * 1024.0)
        val availGb = info.availMem / (1024.0 * 1024.0 * 1024.0)
        val lowRam = (am?.isLowRamDevice == true) || totalGb <= 4.3
        return DeviceProfile(
            totalRamGb = totalGb,
            availableRamGb = availGb,
            lowRamDevice = lowRam,
            androidVersionLabel = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            speechAvailable = SpeechRecognizer.isRecognitionAvailable(context),
        )
    }

    fun isOnline(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun queryDisplayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx) ?: "attachment"
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "attachment"
    }

    fun querySizeBytes(uri: Uri): Long {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !cursor.isNull(idx)) return cursor.getLong(idx)
            }
        }
        return 0L
    }

    fun queryMimeType(uri: Uri): String =
        context.contentResolver.getType(uri) ?: "application/octet-stream"

    /**
     * Low-RAM safe bitmap decoder capped at maxDim (default 1024px) to protect 4GB devices and slow uploads.
     */
    fun decodeScaledBitmap(uri: Uri, maxDim: Int = 1024): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sampleSize = 1
            val longest = max(bounds.outWidth, bounds.outHeight)
            while (longest / sampleSize > maxDim * 2) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return null

            val curLongest = max(decoded.width, decoded.height)
            if (curLongest <= maxDim) {
                decoded
            } else {
                val ratio = maxDim.toFloat() / curLongest.toFloat()
                val targetW = (decoded.width * ratio).toInt().coerceAtLeast(1)
                val targetH = (decoded.height * ratio).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
                if (scaled !== decoded) decoded.recycle()
                scaled
            }
        } catch (_: Exception) {
            null
        }
    }

    fun saveBitmapLocally(bitmap: Bitmap, prefix: String = "ahad"): String? {
        return try {
            val file = File(imageDir, "${prefix}_${UUID.randomUUID().toString().take(8)}.jpg")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 86, out)
            }
            file.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    fun loadDocument(uri: Uri, name: String, mimeType: String): LoadedDocument? {
        return try {
            val maxInlineBytes = 12 * 1024 * 1024L // 12 MB safe margin below 20 MB API limit
            if (mimeType == "application/pdf") {
                val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                    stream.readBytes()
                } ?: return null
                if (bytes.size > maxInlineBytes) return null
                LoadedDocument(name = name, mimeType = mimeType, bytes = bytes)
            } else {
                val text = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                    val buf = CharArray(50_000)
                    val read = reader.read(buf)
                    if (read > 0) String(buf, 0, read) else ""
                } ?: return null
                LoadedDocument(name = name, mimeType = mimeType, textContent = text)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun saveImageToGallery(localPath: String): Boolean {
        val sourceFile = File(localPath)
        if (!sourceFile.exists()) return false
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "AHAD_AI_${System.currentTimeMillis()}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/AHAD AI")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val targetUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            resolver.openOutputStream(targetUri)?.use { out ->
                sourceFile.inputStream().use { input -> input.copyTo(out) }
            } ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(targetUri, values, null, null)
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
