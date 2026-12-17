package com.so.svg599.musique

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * Limite les requêtes HTTP d'un flux progressif à 4 Mio. Media3 émet un Range
 * HTTP standard à chaque réouverture (position absolue), ce qui évite les très
 * longues requêtes monolithiques et fonctionne avec les URL signées YouTube.
 */
@androidx.media3.common.util.UnstableApi
internal class ChunkedRangeDataSource(
    private val upstream: DataSource,
) : DataSource {
    private var original: DataSpec? = null
    private var absolutePosition = 0L
    private var bytesRemaining = C.LENGTH_UNSET.toLong()
    private var chunkRemaining = 0L
    private var currentChunkLength = 0L
    private var opened = false
    private var ended = false

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        original = dataSpec
        absolutePosition = dataSpec.position
        bytesRemaining = dataSpec.length
        ended = false
        return openNextChunk()
    }

    @Throws(IOException::class)
    private fun openNextChunk(): Long {
        val spec = original ?: throw IOException("DataSpec absent")
        val remaining = bytesRemaining
        if (remaining == 0L) { ended = true; return 0L }
        val requested = if (remaining == C.LENGTH_UNSET.toLong()) CHUNK_BYTES else minOf(CHUNK_BYTES, remaining)
        val chunkSpec = spec.buildUpon().setPosition(absolutePosition).setLength(requested).build()
        val resolvedLength = upstream.open(chunkSpec)
        opened = true
        currentChunkLength = if (resolvedLength != C.LENGTH_UNSET.toLong()) resolvedLength else requested
        chunkRemaining = currentChunkLength
        return spec.length
    }

    @Throws(IOException::class)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (ended) return C.RESULT_END_OF_INPUT
        if (!opened) return C.RESULT_END_OF_INPUT
        if (chunkRemaining == 0L) {
            if (currentChunkLength < CHUNK_BYTES || (bytesRemaining != C.LENGTH_UNSET.toLong() && bytesRemaining == 0L)) {
                ended = true
                return C.RESULT_END_OF_INPUT
            }
            upstream.close()
            opened = false
            if (bytesRemaining == 0L) { ended = true; return C.RESULT_END_OF_INPUT }
            openNextChunk()
        }
        val allowed = minOf(length.toLong(), chunkRemaining).toInt()
        val read = upstream.read(buffer, offset, allowed)
        if (read == C.RESULT_END_OF_INPUT) {
            // EOF avant la taille de chunk signale la fin réelle du flux.
            ended = true
            return C.RESULT_END_OF_INPUT
        }
        chunkRemaining -= read
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= read
        absolutePosition += read
        // Lors du renouvellement, absolutePosition a déjà avancé via read().
        return read
    }

    override fun getUri(): Uri? = upstream.uri
    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders
    @Throws(IOException::class)
    override fun close() {
        original = null
        ended = true
        if (opened) upstream.close()
        opened = false
    }

    private companion object { const val CHUNK_BYTES = 4L * 1024 * 1024 }
}
