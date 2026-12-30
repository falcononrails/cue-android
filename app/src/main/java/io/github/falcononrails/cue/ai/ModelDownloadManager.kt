package io.github.falcononrails.cue.ai

import android.content.Context
import io.github.falcononrails.cue.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
import java.security.MessageDigest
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

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(false)
            .build()
    }

    private val _activeDownloads = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val activeDownloads: StateFlow<Map<String, DownloadProgress>> = _activeDownloads.asStateFlow()

    private val runningJobs = ConcurrentHashMap<String, Job>()
    private val activeCalls = ConcurrentHashMap<String, Call>()

    fun start(scope: CoroutineScope, spec: ModelSpec, onInstalled: () -> Unit) {
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            if (download(spec)) onInstalled()
        }
        if (runningJobs.putIfAbsent(spec.id, job) != null) {
            job.cancel()
            return
        }
        job.invokeOnCompletion { runningJobs.remove(spec.id, job) }
        job.start()
    }

    fun cancel(modelId: String) {
        runningJobs[modelId]?.cancel()
        activeCalls[modelId]?.cancel()
        _activeDownloads.update { it - modelId }
    }

    suspend fun delete(spec: ModelSpec): Boolean {
        cancel(spec.id)
        runningJobs[spec.id]?.join()
        val target = ModelCatalog.targetPath(context, spec)
        val ok = if (target.isDirectory) target.deleteRecursively() else target.delete()
        val archive = File(ModelCatalog.modelsDir(context), spec.filename)
        if (archive.exists()) archive.delete()
        return ok
    }

    private suspend fun download(spec: ModelSpec): Boolean {
        val baseDir = ModelCatalog.modelsDir(context)
        val target = ModelCatalog.targetPath(context, spec)
        val partFile = File(baseDir, "${spec.filename}.part")
        val staging = File(baseDir, "${spec.filename}.extracting")
        val digest = MessageDigest.getInstance("SHA-256")
        _activeDownloads.update { it + (spec.id to DownloadProgress(spec.id, 0L, spec.sizeBytes)) }
        try {
            val request = Request.Builder()
                .url(spec.downloadUrl)
                .header("User-Agent", "Cue/${BuildConfig.VERSION_NAME}")
                .build()

            val call = client.newCall(request)
            activeCalls[spec.id] = call
            currentCoroutineContext().ensureActive()
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code} downloading ${spec.filename}")
                }
                val body = response.body ?: throw IllegalStateException("Empty response body")
                val total = spec.sizeBytes
                var downloaded = 0L
                var lastEmit = 0L

                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            downloaded += read
                            check(downloaded <= total) { "Unexpected model size" }
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                            val now = System.nanoTime() / 1_000_000L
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
            currentCoroutineContext().ensureActive()
            check(partFile.length() == spec.sizeBytes &&
                digest.digest().joinToString("") { "%02x".format(it) } == spec.sha256
            ) { "Model verification failed" }

            val prepared = if (spec.kind == ModelKind.STT_SHERPA_ARCHIVE) {
                _activeDownloads.update { it + (spec.id to DownloadProgress(spec.id, extracting = true)) }
                staging.deleteRecursively()
                check(staging.mkdirs())
                extractTarBz2(partFile, staging)
                File(staging, spec.extractedDirName)
            } else partFile
            check(ModelCatalog.isComplete(prepared, spec))
            currentCoroutineContext().ensureActive()
            // Never make a partial download or a half-extracted model visible to a reader.
            if (!ModelCatalog.isComplete(target, spec)) {
                if (target.isDirectory) check(target.deleteRecursively())
                check(prepared.renameTo(target)) { "Could not install model" }
            }
            _activeDownloads.update { it - spec.id }
            return true
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            val friendlyError = when (e) {
                is UnknownHostException -> "No internet connection"
                is SocketTimeoutException -> "Connection timed out"
                else -> "Download failed"
            }
            _activeDownloads.update {
                it + (spec.id to DownloadProgress(spec.id, error = friendlyError))
            }
            return false
        } finally {
            activeCalls.remove(spec.id)
            partFile.delete()
            if (staging.exists()) staging.deleteRecursively()
            if (!currentCoroutineContext().isActive) _activeDownloads.update { it - spec.id }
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
                        check(!entry.isLink && !entry.isSymbolicLink && (entry.isFile || entry.isDirectory))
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
