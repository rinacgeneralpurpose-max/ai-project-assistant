package com.rinac.projectassistant.voice

import android.content.Context
import com.rinac.projectassistant.core.ModelAsset
import com.rinac.projectassistant.core.OfflineWhisperModels
import com.rinac.projectassistant.core.WhisperModelTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Downloads quantized Whisper ONNX files + Silero VAD into app-private filesDir.
 * Network is used ONLY when the user explicitly triggers download in More.
 * Transcription itself runs 100% offline with zero network calls.
 */
class OfflineWhisperModelManager(context: Context) {
    private val rootDir = File(context.applicationContext.filesDir, "whisper-models")
    private val cancelled = AtomicBoolean(false)

    data class ModelPaths(
        val encoder: String,
        val decoder: String,
        val tokens: String,
        val vad: String
    )

    fun tierDir(tier: WhisperModelTier): File = File(rootDir, tier.id)
    fun vadFile(): File = File(rootDir, OfflineWhisperModels.VAD_FILE_NAME)

    fun isVadReady(): Boolean {
        val file = vadFile()
        return file.isFile && file.length() > 100_000L
    }

    fun isReady(tier: WhisperModelTier): Boolean {
        val dir = tierDir(tier)
        return isVadReady() && tier.files.all { asset ->
            val file = File(dir, asset.fileName)
            file.isFile && file.length() >= (asset.expectedBytes * 0.9).toLong()
        }
    }

    fun modelPaths(tier: WhisperModelTier): ModelPaths? {
        if (!isReady(tier)) return null
        val dir = tierDir(tier)
        return ModelPaths(
            encoder = File(dir, tier.encoderFileName).absolutePath,
            decoder = File(dir, tier.decoderFileName).absolutePath,
            tokens = File(dir, tier.tokensFileName).absolutePath,
            vad = vadFile().absolutePath
        )
    }

    fun deleteTier(tier: WhisperModelTier) {
        tierDir(tier).deleteRecursively()
    }

    fun cancelDownload() {
        cancelled.set(true)
    }

    suspend fun downloadTier(
        tier: WhisperModelTier,
        onProgress: (fraction: Float, message: String) -> Unit
    ) = withContext(Dispatchers.IO) {
        cancelled.set(false)
        rootDir.mkdirs()
        val dir = tierDir(tier)
        dir.mkdirs()

        val allAssets = buildList {
            if (!isVadReady()) add(OfflineWhisperModels.vadAsset to vadFile())
            tier.files.forEach { asset ->
                val target = File(dir, asset.fileName)
                if (!target.isFile || target.length() < (asset.expectedBytes * 0.9).toLong()) {
                    add(asset to target)
                }
            }
        }
        if (allAssets.isEmpty()) {
            onProgress(1f, "${tier.displayName} is already ready offline.")
            return@withContext
        }

        val totalBytes = allAssets.sumOf { it.first.expectedBytes }.coerceAtLeast(1L)
        var completedBytes = 0L

        for ((asset, target) in allAssets) {
            if (cancelled.get()) throw CancellationException("Model download cancelled")
            downloadFile(asset, target) { bytesForFile ->
                val fraction = ((completedBytes + bytesForFile).toFloat() / totalBytes.toFloat())
                    .coerceIn(0f, 1f)
                val mbDone = (completedBytes + bytesForFile) / (1024 * 1024)
                val mbTotal = totalBytes / (1024 * 1024)
                onProgress(fraction, "Downloading ${asset.fileName} ($mbDone / $mbTotal MB)…")
            }
            completedBytes += asset.expectedBytes
        }
        if (!isReady(tier)) {
            error("Downloaded files look incomplete. Retry on a stable Wi-Fi connection.")
        }
        onProgress(1f, "${tier.displayName} ready for 100% offline dictation.")
    }

    private fun downloadFile(
        asset: ModelAsset,
        target: File,
        onBytes: (Long) -> Unit
    ) {
        val part = File(target.parentFile, target.name + ".part")
        var currentUrl = asset.url
        var redirects = 0
        var connection: HttpURLConnection? = null
        try {
            while (redirects < 6) {
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    instanceFollowRedirects = false
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")
                        ?: error("Invalid redirect while downloading ${asset.fileName}")
                    conn.disconnect()
                    currentUrl = URL(URL(currentUrl), location).toString()
                    redirects++
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    conn.disconnect()
                    error("HTTP $code downloading ${asset.fileName}")
                }
                connection = conn
                break
            }
            val active = connection ?: error("Too many redirects downloading ${asset.fileName}")
            active.inputStream.use { input ->
                FileOutputStream(part).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = 0L
                    var lastEmit = 0L
                    while (true) {
                        if (cancelled.get()) throw CancellationException("Model download cancelled")
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 200L) {
                            onBytes(downloaded)
                            lastEmit = now
                        }
                    }
                    onBytes(downloaded)
                }
            }
            if (part.length() < (asset.expectedBytes * 0.9).toLong()) {
                error("Download truncated for ${asset.fileName}")
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
        } catch (t: Throwable) {
            part.delete()
            throw t
        } finally {
            connection?.disconnect()
        }
    }
}
