package io.github.rudolfhk.audiosaver.core.update

import io.github.rudolfhk.audiosaver.core.download.cancelOnCancellation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Why an update couldn't be downloaded, in words for the update card. */
class UpdateDownloadException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Downloads a release's APK and keeps it only when it is complete and matches its SHA-256. A file
 * that was already downloaded and checked is used again (after Android's permission screen the
 * app may have been restarted). Android itself then checks the signature when installing.
 */
class ApkDownloader(private val client: OkHttpClient, private val requireHttps: Boolean = true) {

    suspend fun download(apk: ApkAsset, target: File, onProgress: (done: Long, total: Long?) -> Unit = { _, _ -> }): File =
        withContext(Dispatchers.IO) {
            if (requireHttps && !apk.url.startsWith("https://")) throw UpdateDownloadException("The update link isn't https, so it wasn't used.")
            val expected = expectedSha256(apk)
            if (target.isFile && sha256Of(target) == expected) return@withContext target
            target.parentFile?.mkdirs()
            val part = File(target.path + ".part")
            try {
                fetch(apk, part, expected, onProgress)
                target.delete()
                if (!part.renameTo(target)) throw UpdateDownloadException("Couldn't keep the downloaded update.")
                target
            } catch (e: Throwable) {
                part.delete()
                // Cancelling closes the connection, which the blocking read reports as an IOException.
                if (!currentCoroutineContext().isActive) throw e as? CancellationException ?: CancellationException("Cancelled").apply { initCause(e) }
                throw when (e) {
                    is CancellationException, is UpdateDownloadException -> e
                    is IOException -> UpdateDownloadException("Couldn't download the update: ${e.message ?: e::class.java.simpleName}", e)
                    else -> e
                }
            }
        }

    private suspend fun fetch(apk: ApkAsset, part: File, expected: String, onProgress: (Long, Long?) -> Unit) {
        val call = client.newCall(get(apk.url))
        cancelOnCancellation(call) {
            call.execute().use { response ->
                if (!response.isSuccessful) throw UpdateDownloadException("GitHub answered HTTP ${response.code} for the update.")
                val total = apk.sizeBytes.takeIf { it > 0 } ?: response.body.contentLength().takeIf { it > 0 }
                if ((total ?: 0) > MAX_BYTES) throw UpdateDownloadException("The update is unexpectedly large (${total!! / 1_000_000} MB), so it wasn't downloaded.")
                val digest = MessageDigest.getInstance("SHA-256")
                var done = 0L
                response.body.byteStream().use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            done += n
                            if (done > MAX_BYTES) throw UpdateDownloadException("The update is unexpectedly large, so the download was stopped.")
                            onProgress(done, total)
                        }
                    }
                }
                if (apk.sizeBytes > 0 && done != apk.sizeBytes) {
                    throw UpdateDownloadException("The download is incomplete ($done of ${apk.sizeBytes} bytes). Try again.")
                }
                if (digest.digest().toHex() != expected) {
                    throw UpdateDownloadException("The download doesn't match its checksum, so it wasn't kept. Try again later.")
                }
            }
        }
    }

    /** GitHub's digest of the upload, else the "<apk>.sha256" file next to it. Without either: no download. */
    private fun expectedSha256(apk: ApkAsset): String {
        apk.sha256?.let { return it }
        val url = apk.checksumUrl
            ?: throw UpdateDownloadException("This release has no checksum, so the download couldn't be checked. Use the release page instead.")
        if (requireHttps && !url.startsWith("https://")) throw UpdateDownloadException("The checksum link isn't https, so it wasn't used.")
        val text = try {
            client.newCall(get(url)).execute().use { response ->
                if (!response.isSuccessful) throw UpdateDownloadException("GitHub answered HTTP ${response.code} for the checksum.")
                // A line like "<hex>  MediaKeep-1.2.0.apk": the first 4 KB are plenty.
                val source = response.body.source()
                source.request(4096)
                source.buffer.readUtf8(minOf(source.buffer.size, 4096))
            }
        } catch (e: UpdateDownloadException) {
            throw e
        } catch (e: IOException) {
            throw UpdateDownloadException("Couldn't load the checksum: ${e.message ?: e::class.java.simpleName}", e)
        }
        return SHA256_TEXT.find(text)?.value?.lowercase()
            ?: throw UpdateDownloadException("The checksum file has no SHA-256 in it.")
    }

    private fun get(url: String) = Request.Builder().url(url).header("User-Agent", "MediaKeep-updater").build()

    companion object {
        /** Release APKs are about 6 MB. Anything far bigger is not what we published. */
        const val MAX_BYTES = 200L * 1024 * 1024
        private val SHA256_TEXT = Regex("\\b[0-9a-fA-F]{64}\\b")

        /** Where the APK of [release] is kept until it is installed. */
        fun fileFor(dir: File, release: Release): File = File(dir, "MediaKeep-${release.tag.removePrefix("v")}.apk")

        /** Deletes downloads of versions that aren't newer than [installedVersion] (installed or outdated), and leftovers. */
        fun cleanUp(dir: File, installedVersion: String) {
            dir.listFiles()?.forEach { file ->
                val version = file.name.removePrefix("MediaKeep-").removeSuffix(".apk")
                if (!file.name.endsWith(".apk") || !Versions.isNewer(version, installedVersion)) file.delete()
            }
        }

        fun sha256Of(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().toHex()
        }

        private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
    }
}
