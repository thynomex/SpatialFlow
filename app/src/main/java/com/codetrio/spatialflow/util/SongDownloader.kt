package com.codetrio.spatialflow.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.ContentUris
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log

import androidx.core.app.NotificationCompat
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.ReturnCode
import com.bumptech.glide.Glide
import com.codetrio.spatialflow.R
import com.codetrio.spatialflow.data.innertube.YouTubeMusic
import com.codetrio.spatialflow.model.SongItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

object SongDownloader {
    private const val TAG = "SongDownloader"
    private const val CHANNEL_ID = "spatialflow_downloads"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadSlots = Semaphore(1)
    private const val DOWNLOAD_PREFS = "downloaded_songs"

    private val _downloadProgress = MutableStateFlow<Map<String, Int>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, Int>> = _downloadProgress.asStateFlow()

    fun cleanTitle(title: String): String {
        var clean = title
        val regexes = listOf(
            "(?i)\\[official music video\\]",
            "(?i)\\(official music video\\)",
            "(?i)\\[official video\\]",
            "(?i)\\(official video\\)",
            "(?i)\\[lyrics\\]",
            "(?i)\\(lyrics\\)",
            "(?i)\\[lyric video\\]",
            "(?i)\\(lyric video\\)",
            "(?i)\\[official audio\\]",
            "(?i)\\(official audio\\)",
            "(?i)official music video",
            "(?i)official video",
            "(?i)lyric video",
            "(?i)\\[video\\]",
            "(?i)\\(video\\)",
            "(?i)\\[official release\\]",
            "(?i)\\(official release\\)"
        )
        for (regex in regexes) {
            clean = clean.replace(Regex(regex), "")
        }
        // Remove trailing dashes, slashes, and spaces
        return clean.trim().replace(Regex("\\s+"), " ").removeSuffix("-").removeSuffix("/").trim()
    }

    fun cleanArtist(artist: String): String {
        return artist.replace(Regex("(?i)\\s*-\\s*Topic"), "").trim().replace(Regex("\\s+"), " ")
    }

    fun cleanAlbum(title: String): String {
        var clean = cleanTitle(title)
        val albumRegexes = listOf(
            "(?i)\\s*\\((slowed|reverb|speed up|sped up|remix|slowed\\s*\\+\\s*reverb|slowed\\s*and\\s*reverb)\\)",
            "(?i)\\s*\\[(slowed|reverb|speed up|sped up|remix|slowed\\s*\\+\\s*reverb|slowed\\s*and\\s*reverb)\\]"
        )
        for (regex in albumRegexes) {
            clean = clean.replace(Regex(regex), "")
        }
        return clean.trim().replace(Regex("\\s+"), " ")
    }

    fun downloadSong(context: Context, song: SongItem) {
        val videoId = song.videoId
        if (videoId.isNullOrEmpty()) {
            com.codetrio.spatialflow.ui.SnackbarController.showMessage("Local songs are already offline")
            return
        }

        synchronized(_downloadProgress) {
            if (_downloadProgress.value.containsKey(videoId)) return
            _downloadProgress.update { it + (videoId to 0) }
        }
        val appContext = context.applicationContext
        val notificationId = videoId.hashCode().and(Int.MAX_VALUE).coerceAtLeast(1)
        val cleanTitleStr = cleanTitle(song.title)
        val cleanArtistStr = cleanArtist(song.artist)

        com.codetrio.spatialflow.ui.SnackbarController.showMessage("Extracting and starting download: $cleanTitleStr")

        scope.launch {
            var outputFile: File? = null
            var publicationFile: File? = null
            var connection: HttpURLConnection? = null
            var published = false
            try {
                downloadSlots.withPermit {
                    if (getDownloadedUri(appContext, song) != null) {
                        com.codetrio.spatialflow.ui.SnackbarController.showMessage("Already downloaded: $cleanTitleStr")
                        return@withPermit
                    }
                    // Initialize/Update download notification
                    updateNotification(appContext, cleanTitleStr, 0, notificationId)

                    val stream = YouTubeMusic.getDownloadStream(videoId).getOrThrow()

                    val extension = DownloadTransfer.extensionFor(stream.mimeType)
                    val fileName = "$cleanTitleStr - $cleanArtistStr [$videoId].$extension"
                    val targetFile = AudioFileManager.createOutputFile(appContext, fileName)
                    outputFile = targetFile

                    val transfer = URL(stream.url).openConnection() as HttpURLConnection
                    connection = transfer
                    transfer.connectTimeout = 15_000
                    transfer.readTimeout = 20_000
                    transfer.setRequestProperty("User-Agent", "Mozilla/5.0")
                    transfer.connect()

                    val responseCode = transfer.responseCode
                    if (responseCode != HttpURLConnection.HTTP_OK) {
                        if (responseCode == 401 || responseCode == 403 || responseCode == 410) {
                            YouTubeMusic.invalidateStream(videoId)
                        }
                        throw IOException("Download server error: HTTP $responseCode")
                    }

                    val transferContext = currentCoroutineContext()
                    val transferStarted = System.nanoTime()
                    var lastProgressUpdate = 0L
                    transfer.inputStream.use { input ->
                        FileOutputStream(targetFile).use { output ->
                            DownloadTransfer.copy(input, output, transfer.contentLengthLong, {
                                transferContext.ensureActive()
                                if (System.nanoTime() - transferStarted > TimeUnit.MINUTES.toNanos(15)) {
                                    throw IOException("Download timed out. Try again on a stronger connection.")
                                }
                            }) { progress ->
                                val now = System.nanoTime()
                                if (now - lastProgressUpdate >= TimeUnit.MILLISECONDS.toNanos(400)) {
                                    lastProgressUpdate = now
                                    _downloadProgress.update { it + (videoId to progress) }
                                    updateNotification(appContext, cleanTitleStr, progress, notificationId)
                                }
                            }
                        }
                    }
                    transfer.disconnect()
                    connection = null

                    val publicationExtension = DownloadTransfer.publicationExtensionFor(stream.mimeType)
                    val audioFile = if (publicationExtension != extension) {
                        AudioFileManager.createOutputFile(
                            appContext, "$cleanTitleStr - $cleanArtistStr [$videoId].$publicationExtension"
                        ).also { converted ->
                            publicationFile = converted
                            remuxToAudio(targetFile, converted, stream.mimeType)
                        }
                    } else targetFile.also { publicationFile = it }

                    // Load, auto-crop 1:1, and compress thumbnail
                    var artworkBytes: ByteArray? = null
                    val thumbnailUrl = song.thumbnailUrl
                    if (!thumbnailUrl.isNullOrEmpty()) {
                        try {
                            val future = Glide.with(appContext)
                                .asBitmap()
                                .load(thumbnailUrl)
                                .submit(512, 512)
                            try {
                                val originalBitmap = future.get(5, TimeUnit.SECONDS)
                                if (originalBitmap != null) {
                                    val size = originalBitmap.width.coerceAtMost(originalBitmap.height)
                                    val x = (originalBitmap.width - size) / 2
                                    val y = (originalBitmap.height - size) / 2
                                    val croppedBitmap = Bitmap.createBitmap(originalBitmap, x, y, size, size)

                                    val stream = ByteArrayOutputStream()
                                    croppedBitmap.compress(Bitmap.CompressFormat.JPEG, 95, stream) // 95% Highest Quality JPEG
                                    artworkBytes = stream.toByteArray()
                                }
                            } finally {
                                Glide.with(appContext).clear(future)
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to fetch and crop thumbnail", e)
                        }
                    }

                    // Tag containers supported by jaudiotagger; unsupported containers still keep valid audio.
                    try {
                        val cleanAlbumStr = cleanAlbum(song.title)
                        LocalAudioTagWriter.write(audioFile, cleanTitleStr, cleanArtistStr, cleanAlbumStr, artworkBytes, "image/jpeg")
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to write tags to file", e)
                    }

                    currentCoroutineContext().ensureActive()
                    val localUri = AudioFileManager.publishFile(appContext, audioFile)
                    appContext.getSharedPreferences(DOWNLOAD_PREFS, Context.MODE_PRIVATE)
                        .edit().putString(videoId, localUri.toString()).apply()
                    published = true

                    // Show completion status
                    showFinishedNotification(appContext, cleanTitleStr, cleanArtistStr, notificationId)

                    withContext(Dispatchers.Main) {
                        com.codetrio.spatialflow.ui.SnackbarController.showMessage(
                            "Downloaded: $cleanTitleStr",
                            iconResId = R.drawable.ic_downloaded
                        )
                    }
                }

            } catch (e: CancellationException) {
                cancelNotification(appContext, notificationId)
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Download failed for ${song.title}", e)
                cancelNotification(appContext, notificationId)
                withContext(Dispatchers.Main) {
                    com.codetrio.spatialflow.ui.SnackbarController.showMessage("Download failed: ${e.message}")
                }
            } finally {
                connection?.disconnect()
                if (!published || Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) publicationFile?.delete()
                if (outputFile != publicationFile) outputFile?.delete()
                _downloadProgress.update { it - videoId }
            }
        }
    }

    private fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows progress of active song downloads"
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(context: Context, title: String, progress: Int, notificationId: Int) {
        createNotificationChannel(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(com.codetrio.spatialflow.R.drawable.ic_music_note)
            .setContentTitle("Downloading Track")
            .setContentText("$title ($progress%)")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress, false)

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(notificationId, builder.build())
    }

    private fun showFinishedNotification(context: Context, title: String, artist: String, notificationId: Int) {
        createNotificationChannel(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(com.codetrio.spatialflow.R.drawable.ic_music_note)
            .setContentTitle("Download Complete")
            .setContentText("$title — $artist")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(notificationId, builder.build())
    }

    private fun cancelNotification(context: Context, notificationId: Int) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(notificationId)
    }

    fun isSongDownloaded(context: Context, song: SongItem): Boolean {
        if (song.videoId.isNullOrEmpty()) return true
        return getDownloadedUri(context, song) != null
    }

    /** Only this remux session is cancelled. Playback can run a separate FFmpeg session. */
    internal suspend fun remuxWebmToOgg(source: File, output: File) = remuxToAudio(source, output, "audio/webm")

    internal suspend fun remuxToAudio(source: File, output: File, mimeType: String) {
        require(source != output) { "Remux requires a separate output file" }
        // A cancelled native callback may finish after a retry starts. Give each session its own file.
        val remuxFile = File.createTempFile("download-remux-", ".${DownloadTransfer.publicationExtensionFor(mimeType)}", output.parentFile)
        try {
            val completed = withTimeoutOrNull(60_000L) {
                suspendCancellableCoroutine<Unit> { continuation ->
                    val running = AtomicReference<FFmpegSession?>()
                    continuation.invokeOnCancellation {
                        running.get()?.let { FFmpegKit.cancel(it.sessionId) }
                    }
                    FfmpegRuntime.prepare()
                    val session = FFmpegKit.executeWithArgumentsAsync(
                        DownloadTransfer.audioRemuxArguments(source.absolutePath, remuxFile.absolutePath, mimeType)
                    ) { result ->
                        if (!continuation.isActive) {
                            remuxFile.delete()
                        } else if (ReturnCode.isSuccess(result.returnCode) && remuxFile.isFile && remuxFile.length() > 0) {
                            continuation.resumeWith(Result.success(Unit))
                        } else {
                            continuation.resumeWith(Result.failure(IOException("Could not prepare downloaded audio")))
                        }
                    }
                    running.set(session)
                    if (!continuation.isActive) FFmpegKit.cancel(session.sessionId)
                }
                true
            }
            if (completed == null) throw IOException("Download preparation timed out. Try again.")
            currentCoroutineContext().ensureActive()
            if (output.exists() && !output.delete()) throw IOException("Could not replace prepared audio")
            if (!remuxFile.renameTo(output)) throw IOException("Could not save prepared audio")
        } catch (error: Throwable) {
            output.delete()
            throw error
        } finally {
            remuxFile.delete()
        }
    }

    /** Call on an I/O dispatcher. The saved URI survives queue recreation and process restarts. */
    fun getDownloadedUri(context: Context, videoId: String): Uri? {
        val prefs = context.getSharedPreferences(DOWNLOAD_PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(videoId, null) ?: return null
        val uri = Uri.parse(saved)
        try {
            if (uri.scheme == "file") {
                val file = uri.path?.let(::File)
                if (file?.isFile == true && file.length() > 0) return uri
            } else if (uri.scheme == "content") {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
                    if (descriptor.statSize != 0L) return uri
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Downloaded copy unavailable for $videoId: ${e.message}")
        }
        prefs.edit().remove(videoId).apply()
        return null
    }

    /** Also migrates downloads created before video IDs were recorded. */
    fun getDownloadedUri(context: Context, song: SongItem): Uri? {
        val videoId = song.videoId?.takeIf { it.isNotBlank() } ?: return null
        getDownloadedUri(context, videoId)?.let { return it }
        val baseName = "${cleanTitle(song.title)} - ${cleanArtist(song.artist)}"
        val extensions = listOf("m4a", "webm", "ogg", "opus", "aac", "mp3")
        val names = extensions.map { "$baseName [$videoId].$it" } + "$baseName.mp3"
        val cleanNames = names.map { it.replace(Regex("[^a-zA-Z0-9._\\s()\\[\\]-]"), "_") }
        fun remember(uri: Uri): Uri {
            context.getSharedPreferences(DOWNLOAD_PREFS, Context.MODE_PRIVATE)
                .edit().putString(videoId, uri.toString()).apply()
            return uri
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val downloadsDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "SpatialFlow")
            cleanNames.forEach { name ->
                val file = File(downloadsDir, name)
                if (file.isFile && file.length() > 0) return remember(Uri.fromFile(file))
            }
        }
        val selection = buildString {
            append("${MediaStore.Audio.Media.DISPLAY_NAME} IN (${cleanNames.joinToString { "?" }})")
            append(" AND ${MediaStore.Audio.Media.SIZE} > 0")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                append(" AND ${MediaStore.Audio.Media.RELATIVE_PATH} = ? AND ${MediaStore.Audio.Media.IS_PENDING} = 0")
            }
        }
        val arguments = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            cleanNames + "${Environment.DIRECTORY_MUSIC}/SpatialFlow/"
        } else cleanNames
        try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media._ID),
                selection,
                arguments.toTypedArray(),
                "${MediaStore.Audio.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    return remember(ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cursor.getLong(0)))
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Could not find downloaded copy for $videoId: ${e.message}")
        }
        return null
    }
}
