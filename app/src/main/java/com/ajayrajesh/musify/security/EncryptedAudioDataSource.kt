package com.ajayrajesh.musify.security

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import javax.crypto.Cipher

/**
 * Seekable Media3 DataSource that decrypts AES-256-CTR .msfy audio files on the fly
 * with zero temporary plaintext files written to disk.
 */
@UnstableApi
class EncryptedAudioDataSource(
    private val context: Context
) : BaseDataSource(/* isNetwork = */ false) {

    private var currentUri: Uri? = null
    private var raf: RandomAccessFile? = null
    private var cipher: Cipher? = null
    private var bytesRemaining: Long = 0L
    private var opened: Boolean = false

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        currentUri = uri
        transferInitializing(dataSpec)

        val filePath = uri.path ?: throw IOException("Missing encrypted vault file path")
        val file = File(filePath)
        if (!file.exists() || file.length() <= MusifyVaultCrypto.AUDIO_HEADER_SIZE) {
            throw IOException("Encrypted audio file missing or corrupted: $filePath")
        }

        val handle = RandomAccessFile(file, "r")
        try {
            val magic = ByteArray(4)
            handle.readFully(magic)
            if (!magic.contentEquals(MusifyVaultCrypto.AUDIO_MAGIC)) {
                throw IOException("Invalid MSFY audio vault header")
            }

            val iv = ByteArray(16)
            handle.readFully(iv)

            // Skip 32-byte HMAC tag
            handle.skipBytes(32)

            val payloadSize = (file.length() - MusifyVaultCrypto.AUDIO_HEADER_SIZE).coerceAtLeast(0L)
            val startPos = dataSpec.position.coerceIn(0L, payloadSize)
            handle.seek(MusifyVaultCrypto.AUDIO_HEADER_SIZE + startPos)

            cipher = MusifyVaultCrypto.createSeekableAudioCipher(context, iv, startPos)
            raf = handle

            val available = payloadSize - startPos
            bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                minOf(dataSpec.length, available)
            } else {
                available
            }
            opened = true
            transferStarted(dataSpec)
            return bytesRemaining
        } catch (e: Exception) {
            runCatching { handle.close() }
            throw if (e is IOException) e else IOException(e)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        val handle = raf ?: return C.RESULT_END_OF_INPUT
        val activeCipher = cipher ?: return C.RESULT_END_OF_INPUT

        val toRead = minOf(length.toLong(), bytesRemaining).toInt()
        val encBuf = ByteArray(toRead)
        val readCount = handle.read(encBuf, 0, toRead)
        if (readCount == -1) return C.RESULT_END_OF_INPUT

        val decrypted = activeCipher.update(encBuf, 0, readCount) ?: ByteArray(0)
        val copyLen = minOf(decrypted.size, length)
        System.arraycopy(decrypted, 0, buffer, offset, copyLen)

        bytesRemaining -= copyLen
        bytesTransferred(copyLen)
        return copyLen
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        currentUri = null
        cipher = null
        runCatching { raf?.close() }
        raf = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }
}

/**
 * Routing DataSource.Factory that sends msfy:// URIs through [EncryptedAudioDataSource]
 * and all other URIs (https://, content://, file://) through ExoPlayer's [DefaultDataSource].
 */
@UnstableApi
class MusifyRoutingDataSourceFactory(
    private val context: Context
) : DataSource.Factory {

    // Same browser-style User-Agent the extractor used to fetch the stream URLs, plus sane timeouts and
    // redirect handling, so googlevideo.com serves the stream instead of rejecting a generic player UA.
    private val httpFactory = DefaultHttpDataSource.Factory()
        .setUserAgent(STREAM_USER_AGENT)
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(15_000)
        .setReadTimeoutMs(20_000)

    private val defaultFactory = DefaultDataSource.Factory(context, httpFactory)

    override fun createDataSource(): DataSource {
        return RoutingDataSource(
            encryptedSource = EncryptedAudioDataSource(context.applicationContext),
            defaultSource = defaultFactory.createDataSource()
        )
    }

    private class RoutingDataSource(
        private val encryptedSource: EncryptedAudioDataSource,
        private val defaultSource: DataSource
    ) : DataSource {

        private var active: DataSource? = null

        override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
            encryptedSource.addTransferListener(transferListener)
            defaultSource.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val useEncrypted = dataSpec.uri.scheme.equals(SCHEME_MSFY, ignoreCase = true)
            val chosen = if (useEncrypted) encryptedSource else defaultSource
            active = chosen
            return chosen.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            return active?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
        }

        override fun getUri(): Uri? = active?.uri

        override fun close() {
            active?.close()
            active = null
        }
    }

    companion object {
        const val SCHEME_MSFY = "msfy"

        private const val STREAM_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"

        fun toVaultUri(filePath: String): String =
            Uri.Builder().scheme(SCHEME_MSFY).path(filePath).build().toString()
    }
}
