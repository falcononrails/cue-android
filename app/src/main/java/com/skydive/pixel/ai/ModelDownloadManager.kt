package com.skydive.pixel.ai

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class DownloadProgress(
    val modelId: String,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val extracting: Boolean = false,
    val error: String? = null,
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

class ModelDownloadManager(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val _activeDownloads = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val activeDownloads: StateFlow<Map<String, DownloadProgress>> = _activeDownloads.asStateFlow()

    private val runningJobs = ConcurrentHashMap<String, Job>()
    private val activeCalls = ConcurrentHashMap<String, Call>()
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()

    fun isDownloading(modelId: String): Boolean = runningJobs[modelId]?.isActive == true

    fun registerJob(modelId: String, job: Job) {
        runningJobs[modelId] = job
    }

    fun cancel(modelId: String) {
        cancelledIds.add(modelId)
        activeCalls.remove(modelId)?.cancel()
        runningJobs.remove(modelId)?.cancel()
        _activeDownloads.update { it - modelId }
        val spec = ModelCatalog.find(modelId) ?: return
        val partFile = File(ModelCatalog.modelsDir(context), "${spec.filename}.part")
        if (partFile.exists()) partFile.delete()
    }

    fun delete(spec: ModelSpec): Boolean {
        cancel(spec.id)
        val target = ModelCatalog.targetPath(context, spec)
        val ok = if (target.isDirectory) target.deleteRecursively() else target.delete()
        val archive = File(ModelCatalog.modelsDir(context), spec.filename)
        if (archive.exists()) archive.delete()
        return ok
    }

    suspend fun download(spec: ModelSpec): Result<File> = withContext(Dispatchers.IO) {
        val baseDir = ModelCatalog.modelsDir(context)
        val archiveFile = File(baseDir, spec.filename)
        val partFile = File(baseDir, "${spec.filename}.part")

        cancelledIds.remove(spec.id)
        _activeDownloads.update {
            it + (spec.id to DownloadProgress(spec.id, 0L, spec.sizeMb * 1024L * 1024L))
        }

        var activeCall: Call? = null
        try {
            val request = Request.Builder()
                .url(spec.downloadUrl)
                .header("User-Agent", "SkydivePixel/1.0")
                .build()

            val call = client.newCall(request)
            activeCall = call
            activeCalls[spec.id] = call
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code} downloading ${spec.filename}")
                }
                val body = response.body ?: throw IllegalStateException("Empty response body")
                val total = body.contentLength().takeIf { it > 0L } ?: (spec.sizeMb * 1024L * 1024L)
                var downloaded = 0L
                var lastEmit = 0L

                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= 180L || downloaded >= total) {
                                lastEmit = now
                                _activeDownloads.update {
                                    it + (spec.id to DownloadProgress(spec.id, downloaded, total))
                                }
                            }
                        }
                    }
                }
            }
            activeCalls.remove(spec.id)

            if (archiveFile.exists()) archiveFile.delete()
            if (!partFile.renameTo(archiveFile)) {
                partFile.copyTo(archiveFile, overwrite = true)
                partFile.delete()
            }

            val finalTarget = if (spec.kind == ModelKind.STT_SHERPA_ARCHIVE) {
                _activeDownloads.update {
                    it + (spec.id to DownloadProgress(spec.id, extracting = true))
                }
                extractTarBz2(archiveFile, baseDir)
                archiveFile.delete()
                ModelCatalog.targetPath(context, spec)
            } else {
                archiveFile
            }

            _activeDownloads.update { it - spec.id }
            cancelledIds.remove(spec.id)
            activeCalls.remove(spec.id)
            runningJobs.remove(spec.id)
            Result.success(finalTarget)
        } catch (ce: CancellationException) {
            if (partFile.exists()) partFile.delete()
            _activeDownloads.update { it - spec.id }
            cancelledIds.remove(spec.id)
            activeCalls.remove(spec.id)
            runningJobs.remove(spec.id)
            throw ce
        } catch (e: Exception) {
            if (partFile.exists()) partFile.delete()
            val wasCancelled = cancelledIds.remove(spec.id) ||
                !currentCoroutineContext().isActive ||
                activeCall?.isCanceled() == true
            activeCalls.remove(spec.id)
            runningJobs.remove(spec.id)
            if (wasCancelled) {
                _activeDownloads.update { it - spec.id }
                return@withContext Result.failure(CancellationException("Cancelled"))
            }
            val friendlyError = when (e) {
                is UnknownHostException -> "No internet connection"
                is SocketTimeoutException -> "Connection timed out"
                else -> "Download failed"
            }
            _activeDownloads.update {
                it + (spec.id to DownloadProgress(spec.id, error = friendlyError))
            }
            Result.failure(e)
        }
    }

    private suspend fun extractTarBz2(archive: File, destDir: File) {
        val canonicalDest = destDir.canonicalPath + File.separator
        BufferedInputStream(FileInputStream(archive)).use { fin ->
            BZip2CompressorInputStream(fin).use { bzIn ->
                TarArchiveInputStream(bzIn).use { tarIn ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val entry = tarIn.nextEntry ?: break
                        val outFile = File(destDir, entry.name)
                        // Guard against zip-slip path traversal
                        if (!outFile.canonicalPath.startsWith(canonicalDest)) {
                            throw SecurityException("Blocked unsafe archive entry: ${entry.name}")
                        }
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { out ->
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val count = tarIn.read(buffer)
                                    if (count <= 0) break
                                    out.write(buffer, 0, count)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
