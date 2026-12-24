package dev.localmind.data.model

import dev.localmind.inference.ModelManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onCompletion
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * The transfer half of [ModelStore], kept free of `android.*` so the whole
 * pipeline — request, redirects, resume, digest, GGUF gate, install — can be
 * driven by an integration test against a real local HTTP server.
 *
 * Order is the contract, and it is the fix for the original defect: consent is
 * settled **before** a byte is requested, and a file only becomes a model after
 * the digest and the GGUF header agree with the catalog.
 */
class ModelDownloader(
    private val modelsDir: File,
    /** Free bytes on the volume that holds [modelsDir]. Injected so tests can lie. */
    private val freeSpace: () -> Long,
    private val client: OkHttpClient = defaultClient(),
    /**
     * Where a download may go. Defaults to the real policy; the integration test
     * injects one that also trusts its own local server, so the production rule
     * stays strict instead of being relaxed for testability.
     */
    private val urlPolicy: (String) -> String? = SourceUrlPolicy::check,
    /**
     * Address validation. Defaults to the real resolver; tests point it at a
     * permissive stub because their server is on loopback, and the guard itself
     * is covered by DnsGuardTest.
     */
    private val dnsCheck: (String) -> DnsGuard.Verdict = DnsGuard::checkUrl,
) {

    /** In-flight calls, so [cancel] can interrupt a blocked socket read. */
    private val activeCalls = ConcurrentHashMap<String, Call>()

    /** Files the user asked to stop; the flow reads this to report [DownloadState.Cancelled]. */
    private val cancelRequests = ConcurrentHashMap.newKeySet<String>()

    /**
     * Stops a transfer for [fileName]. Cancelling the OkHttp call is what makes
     * "Stop" take effect while the socket is idle; cancelling only the coroutine
     * leaves the UI waiting up to the read timeout.
     */
    fun cancel(fileName: String) {
        cancelRequests.add(fileName)
        activeCalls[fileName]?.cancel()
    }

    fun download(entry: ModelEntry, allowUnverified: Boolean): Flow<DownloadState> = flow {
        cancelRequests.remove(entry.fileName)

        // 1. Consent first. Nothing is fetched until this is settled.
        if (entry.sha256 == null && !allowUnverified) {
            emit(
                DownloadState.Failed(
                    message = "No SHA-256 is pinned for ${entry.fileName}. The file can be " +
                        "validated as GGUF and hashed locally, but that is not proof it matches " +
                        "the upstream artifact.",
                    category = DownloadState.Category.CONSENT_REQUIRED,
                    consentRequired = true,
                ),
            )
            return@flow
        }

        // 2. Where it comes from has to be a place we are willing to trust.
        val dns = dnsCheck(entry.downloadUrl)
        if (dns is DnsGuard.Verdict.Blocked) {
            emit(
                DownloadState.Failed(
                    category = DownloadState.Category.NETWORK,
                    message = "Refusing ${entry.downloadUrl}: ${dns.reason}",
                ),
            )
            return@flow
        }
        val policy = urlPolicy(entry.downloadUrl)
        if (policy != null) {
            emit(
                DownloadState.Failed(
                    message = policy,
                    category = DownloadState.Category.NETWORK,
                ),
            )
            return@flow
        }

        val target = File(modelsDir, entry.fileName)
        val partial = File(modelsDir, "${entry.fileName}.part")
        val etagFile = File(modelsDir, "${entry.fileName}.etag")

        // A partial longer than the artifact is not a resume point, it is a
        // different file: a changed upstream or a stale .part from another model
        // with the same name. Start over rather than splice.
        if (partial.isFile && entry.sizeBytes > 0 && partial.length() > entry.sizeBytes) {
            partial.delete()
            etagFile.delete()
        }
        var existing = if (partial.isFile) partial.length() else 0L
        var resumed = existing > 0

        // 3. Room to work, counting what the partial already holds.
        //
        // B6: a direct URL is created with sizeBytes = 0, so this used to gate on
        // the 400 MB margin alone and would start a 1.27 GB transfer with 500 MB
        // free. When the catalog does not know the size, ask the host.
        val knownSize = if (entry.sizeBytes > 0) entry.sizeBytes else discoverSize(entry.downloadUrl)
        if (knownSize > MAX_DOWNLOAD_BYTES) {
            emit(
                DownloadState.Failed(
                    category = DownloadState.Category.STORAGE,
                    message = "That file is ${knownSize / 1024 / 1024} MB, over the " +
                        "${MAX_DOWNLOAD_BYTES / 1024 / 1024} MB limit for one model.",
                ),
            )
            return@flow
        }
        val expectedBytes = if (knownSize > 0) knownSize else UNKNOWN_SIZE_FLOOR_BYTES
        val needed = expectedBytes + MARGIN_BYTES - existing
        if (freeSpace() < needed) {
            emit(
                DownloadState.Failed(
                    message = "Not enough free space: ${expectedBytes / 1024 / 1024} MB file " +
                        "+ ${MARGIN_BYTES / 1024 / 1024} MB margin = " +
                        "${needed / 1024 / 1024} MB needed, " +
                        "${freeSpace() / 1024 / 1024} MB free.",
                    category = DownloadState.Category.STORAGE,
                ),
            )
            return@flow
        }

        emit(
            DownloadState.Progress(
                bytes = existing,
                total = if (knownSize > 0) knownSize else entry.sizeBytes,
                bytesPerSecond = 0,
                resumed = resumed,
            ),
        )

        val builder = Request.Builder()
            .url(entry.downloadUrl)
            // Some hosts answer 403 to a bare OkHttp user agent.
            .header("User-Agent", "LocalMind/1.0 (Android; on-device model download)")
            .header("Accept", "application/octet-stream, application/gguf, */*")
        if (existing > 0) {
            builder.header("Range", "bytes=$existing-")
            // If the file changed upstream, the server answers 200 with the new
            // body instead of a 206 for our offset; without If-Range we would
            // splice two different files together.
            etagFile.takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotBlank() }
                ?.let { builder.header("If-Range", it) }
        }

        val response = try {
            executeChecked(builder.build(), entry.fileName)
        } catch (e: IOException) {
            if (consumeCancel(entry.fileName)) {
                emit(DownloadState.Cancelled)
                return@flow
            }
            // The transfer never started: keep the partial for a resume.
            emit(
                DownloadState.Failed(
                    message = "Could not reach ${entry.downloadUrl} (${e.message ?: e::class.java.simpleName}). " +
                        "Check the connection, or use a different URL.",
                    category = DownloadState.Category.NETWORK,
                ),
            )
            return@flow
        }

        response.use { resp ->
            if (resp.code == 416) {
                partial.delete()
                etagFile.delete()
                emit(
                    DownloadState.Failed(
                        message = "The partial file does not match what the server has. It was " +
                            "removed; start the download again.",
                        httpStatus = 416,
                        category = DownloadState.Category.HTTP,
                    ),
                )
                return@flow
            }
            if (!resp.isSuccessful) {
                partial.delete()
                etagFile.delete()
                val hint = when (resp.code) {
                    401, 403 -> "The host refused access. A gated repository needs a token; use a direct link instead."
                    404 -> "The file is not at that URL. The repository or file name has changed."
                    429 -> "The host is rate limiting. Wait a minute and retry."
                    in 500..599 -> "The host failed. Retry in a moment."
                    else -> "Unexpected response."
                }
                emit(
                    DownloadState.Failed(
                        message = "HTTP ${resp.code} ${resp.message}. $hint",
                        httpStatus = resp.code,
                        category = DownloadState.Category.HTTP,
                    ),
                )
                return@flow
            }

            // An HTML error page with status 200 is a classic CDN behaviour.
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            if (contentType.startsWith("text/") || contentType.contains("html")) {
                partial.delete()
                emit(
                    DownloadState.Failed(
                        message = "The server returned $contentType instead of a model file. " +
                            "That URL is a web page, not a GGUF.",
                        httpStatus = resp.code,
                        category = DownloadState.Category.FORMAT,
                    ),
                )
                return@flow
            }

            if (resp.code != 206 && existing > 0) {
                // Server ignored the range (or If-Range failed): start clean.
                existing = 0L
                resumed = false
                partial.delete()
            }

            if (resp.code == 206) {
                val range = ContentRange.parse(resp.header("Content-Range"))
                if (range == null) {
                    partial.delete()
                    emit(
                        DownloadState.Failed(
                            message = "The server sent a partial response without a usable " +
                                "Content-Range, so the resume point cannot be verified. Start again.",
                            httpStatus = 206,
                            category = DownloadState.Category.HTTP,
                        ),
                    )
                    return@flow
                }
                if (range.start != existing) {
                    partial.delete()
                    emit(
                        DownloadState.Failed(
                            message = "Resume mismatch: asked for byte $existing, server sent " +
                                "${range.start}. The partial file was removed.",
                            httpStatus = 206,
                            category = DownloadState.Category.HTTP,
                        ),
                    )
                    return@flow
                }
            }

            val body = resp.body
            if (body == null) {
                emit(
                    DownloadState.Failed(
                        message = "The host returned no content.",
                        httpStatus = resp.code,
                        category = DownloadState.Category.FORMAT,
                    ),
                )
                return@flow
            }

            val declaredTotal = ContentRange.parse(resp.header("Content-Range"))?.total ?: -1
            val total = when {
                declaredTotal > 0 -> declaredTotal
                body.contentLength() > 0 -> body.contentLength() + existing
                else -> entry.sizeBytes
            }

            // A host that serves a different number of bytes than the catalog
            // pinned is serving a different artifact. Say so before spending
            // 1.3 GB of the user's data on it.
            if (entry.sizeBytes > 0 && total > 0 && total != entry.sizeBytes) {
                partial.delete()
                etagFile.delete()
                emit(
                    DownloadState.Failed(
                        message = "The host offers $total bytes, but ${entry.fileName} is " +
                            "${entry.sizeBytes} bytes in the catalog. The upstream file changed; " +
                            "nothing was written.",
                        httpStatus = resp.code,
                        category = DownloadState.Category.INTEGRITY,
                    ),
                )
                return@flow
            }

            // Keep the validator for the next resume, and drop a stale one so a
            // later If-Range cannot be answered against a file we never saw.
            val etag = resp.header("ETag")
            if (etag != null) {
                runCatching { etagFile.writeText(etag) }
            } else {
                etagFile.delete()
            }

            var written = existing
            var lastEmit = 0L
            val started = System.currentTimeMillis()

            try {
                RandomAccessFile(partial, "rw").use { out ->
                    out.seek(existing)
                    body.byteStream().use { input ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            // Cheap check between reads, so a coroutine cancel
                            // lands within one buffer even if the call survives.
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            written += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmit > 300) {
                                lastEmit = now
                                val elapsed = (now - started).coerceAtLeast(1)
                                emit(
                                    DownloadState.Progress(
                                        bytes = written,
                                        total = total,
                                        bytesPerSecond = (written - existing) * 1000 / elapsed,
                                        resumed = resumed,
                                    ),
                                )
                            }
                        }
                    }
                }
            } catch (e: IOException) {
                if (consumeCancel(entry.fileName)) {
                    // The partial is intact; a later attempt resumes from here.
                    emit(DownloadState.Cancelled)
                    return@flow
                }
                // Keep the partial: the next attempt resumes from here.
                emit(
                    DownloadState.Failed(
                        message = "The transfer stopped at $written bytes (${e.message ?: "connection lost"}). " +
                            "Retry to resume from there.",
                        category = DownloadState.Category.NETWORK,
                    ),
                )
                return@flow
            }

            if (written < 1024) {
                partial.delete()
                emit(
                    DownloadState.Failed(
                        message = "The host returned an empty file.",
                        category = DownloadState.Category.FORMAT,
                    ),
                )
                return@flow
            }
            if (total > 0 && written < total) {
                // Not fatal: the partial is intact and a retry resumes.
                emit(
                    DownloadState.Failed(
                        message = "Download stopped early ($written of $total bytes). " +
                            "Retry to resume; the partial file was kept.",
                        category = DownloadState.Category.NETWORK,
                    ),
                )
                return@flow
            }
        }

        // 4. Digest. A pinned value must match; its absence was already consented.
        emit(DownloadState.Verifying(partial.length()))
        val digest = ModelManifest.sha256(partial)
        if (entry.sha256 != null) {
            if (digest == null || !digest.equals(entry.sha256, ignoreCase = true)) {
                partial.delete()
                etagFile.delete()
                emit(
                    DownloadState.Failed(
                        message = "Checksum mismatch. Expected ${entry.sha256.take(16)}…, " +
                            "got ${digest?.take(16) ?: "nothing"}. The file was deleted.",
                        category = DownloadState.Category.INTEGRITY,
                    ),
                )
                return@flow
            }
        }

        // 5. GGUF header and architecture.
        emit(DownloadState.Validating(partial.length()))
        when (val read = ModelManifest.read(partial)) {
            is ModelManifest.Result.Invalid -> {
                partial.delete()
                etagFile.delete()
                emit(
                    DownloadState.Failed(
                        message = "Not a usable GGUF: ${read.reason}",
                        category = DownloadState.Category.FORMAT,
                    ),
                )
                return@flow
            }

            is ModelManifest.Result.Valid -> {
                if (entry.architecture != "unknown" &&
                    read.manifest.architecture != entry.architecture
                ) {
                    partial.delete()
                    etagFile.delete()
                    emit(
                        DownloadState.Failed(
                            message = "This file is a ${read.manifest.architecture} model, but " +
                                "${entry.fileName} is expected to be ${entry.architecture}. " +
                                "The engine was built for ${entry.architecture}.",
                            category = DownloadState.Category.ARCHITECTURE,
                        ),
                    )
                    return@flow
                }
                if (!read.manifest.hasChatTemplate) {
                    partial.delete()
                    etagFile.delete()
                    emit(
                        DownloadState.Failed(
                            message = "The GGUF has no chat template, so the app cannot format a " +
                                "conversation for it.",
                            category = DownloadState.Category.FORMAT,
                        ),
                    )
                    return@flow
                }
            }
        }

        // 6. Install atomically.
        emit(DownloadState.Installing)
        target.delete()
        if (!partial.renameTo(target)) {
            // Some filesystems refuse rename across the same directory only when
            // the target exists; fall back to a copy and verify by size.
            val copied = runCatching {
                partial.copyTo(target, overwrite = true)
                partial.delete()
                target.length() > 0
            }.getOrDefault(false)
            if (!copied) {
                partial.delete()
                emit(
                    DownloadState.Failed(
                        message = "The file downloaded but could not be moved into place. " +
                            "Storage may be full or read-only.",
                        category = DownloadState.Category.STORAGE,
                    ),
                )
                return@flow
            }
        }
        etagFile.delete()

        emit(DownloadState.Done(target, digest, entry.sha256 != null))
    }
        .flowOn(Dispatchers.IO)
        // B5: one registry entry per file, removed when the flow ends for any
        // reason — success, failure, or a cancelled collector.
        .onCompletion { activeCalls.remove(entry.fileName) }

    /**
     * Follows up to [SourceUrlPolicy.MAX_REDIRECTS] redirects, validating each
     * destination. A public host that bounces to a private address is refused
     * rather than followed.
     */
    /**
     * B6: asks the host how big the file is, and returns 0 when it will not say.
     *
     * A HEAD is enough for Hugging Face and for any sane CDN, and it costs one
     * round trip instead of discovering the size by filling the disk.
     */
    private fun discoverSize(url: String): Long = runCatching {
        val request = Request.Builder().url(url).head().build()
        val response = executeChecked(request, "size-probe")
        response.use { it.header("Content-Length")?.toLongOrNull() ?: 0L }
    }.getOrDefault(0L)

    private fun executeChecked(request: Request, fileName: String): okhttp3.Response {
        var current = request
        var hops = 0
        while (true) {
            val call = client.newCall(current)
            // Registered for the whole body read, not just the header exchange:
            // that is the window in which "Stop" has to work. Entries are one
            // per file name and are dropped when that file is downloaded again.
            activeCalls[fileName] = call
            val response = call.execute()
            if (!response.isRedirect) return response
            val location = response.header("Location")
            response.close()
            if (location.isNullOrBlank()) {
                throw IOException("The host sent a redirect without a destination")
            }
            if (++hops > SourceUrlPolicy.MAX_REDIRECTS) {
                throw IOException("More than ${SourceUrlPolicy.MAX_REDIRECTS} redirects; giving up")
            }
            val next = current.url.resolve(location)
                ?: throw IOException("The host sent an unusable redirect to $location")
            val reason = urlPolicy(next.toString())
            if (reason != null) throw IOException(reason)
            // B8: the hostname can look public and still resolve to loopback, a
            // private range or a metadata endpoint. Check the addresses that are
            // about to be contacted, not only the text of the URL.
            val verdict = dnsCheck(next.toString())
            if (verdict is DnsGuard.Verdict.Blocked) {
                throw IOException("Refusing the redirect to ${next.host}: ${verdict.reason}")
            }
            current = current.newBuilder().url(next).build()
        }
    }

    private fun consumeCancel(fileName: String): Boolean = cancelRequests.remove(fileName)

    companion object {

        /** Working margin on top of the file itself: the rename, plus app writes. */
        const val MARGIN_BYTES = 400L * 1024 * 1024

        fun requiredFreeBytes(entry: ModelEntry): Long = entry.sizeBytes + MARGIN_BYTES

        /** One model, 4 GiB. Above this the user is downloading something else. */
        const val MAX_DOWNLOAD_BYTES = 4L * 1024 * 1024 * 1024

        /** When the host will not say how big the file is, demand this much free. */
        const val UNKNOWN_SIZE_FLOOR_BYTES = 2L * 1024 * 1024 * 1024

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            // Redirects are followed by hand so every hop can be checked.
            .followRedirects(false)
            .build()
    }
}
