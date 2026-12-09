package com.codetrio.spatialflow.service

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.codetrio.spatialflow.data.deezer.DeezerStreamUri

internal fun Uri?.isRemotePlaybackUri(): Boolean =
    this != null && (scheme == "http" || scheme == "https" || DeezerStreamUri.isStreamUri(this))

internal class PlaybackDataSource(
    private val cached: DataSource,
    private val deezer: DataSource
) : DataSource {
    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        cached.addTransferListener(transferListener)
        deezer.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        check(active == null)
        val source = if (DeezerStreamUri.isStreamUri(dataSpec.uri)) deezer else cached
        active = source
        return source.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        active?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders.orEmpty()

    override fun close() {
        val source = active
        active = null
        source?.close()
    }
}
