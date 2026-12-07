@file:Suppress("DEPRECATION")

package com.codetrio.spatialflow.service

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.audiofx.BassBoost
import android.media.audiofx.EnvironmentalReverb
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.core.graphics.scale
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.codetrio.spatialflow.R
import com.codetrio.spatialflow.data.innertube.ResolvedStream
import com.codetrio.spatialflow.data.innertube.YouTubeMusic
import com.codetrio.spatialflow.service.dsp.DspConfig
import com.codetrio.spatialflow.service.dsp.DspPreferences
import com.codetrio.spatialflow.service.dsp.FloatDspChainProcessor
import com.codetrio.spatialflow.ui.widget.SpatialFlowWidgetProvider
import com.codetrio.spatialflow.util.PlaybackStateManager
import com.codetrio.spatialflow.util.LocalArtwork
import com.codetrio.spatialflow.util.WidgetProgressGate
import com.codetrio.spatialflow.util.currentLyricIndex
import com.codetrio.spatialflow.util.AudioFileManager
import com.codetrio.spatialflow.util.FFmpegCommandBuilder
import com.codetrio.spatialflow.util.SongDownloader
import com.codetrio.spatialflow.viewmodel.PlayerSharedViewModel
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import android.media.AudioAttributes as LegacyAudioAttributes

@OptIn(UnstableApi::class)
@AndroidEntryPoint
class AudioPlaybackService : MediaSessionService() {

    companion object {
        private const val TAG = "AudioPlaybackService"
        
        const val ACTION_PLAY = "com.codetrio.spatialflow.ACTION_PLAY"
        const val ACTION_PAUSE = "com.codetrio.spatialflow.ACTION_PAUSE"
        const val ACTION_PREVIOUS = "com.codetrio.spatialflow.ACTION_PREVIOUS"
        const val ACTION_NEXT = "com.codetrio.spatialflow.ACTION_NEXT"
        const val ACTION_TOGGLE_LOOP = "com.codetrio.spatialflow.ACTION_TOGGLE_LOOP"
        const val ACTION_CYCLE_PLAYBACK_MODE = "com.codetrio.spatialflow.ACTION_CYCLE_PLAYBACK_MODE"
        const val ACTION_TOGGLE_FAV = "com.codetrio.spatialflow.ACTION_TOGGLE_FAV"

        private const val PREFS_NAME = "AppSettings"
        private const val KEY_CROSSFADE_DURATION = "crossfade_duration"
        private const val KEY_AUDIO_FOCUS = "audio_focus"

        val CMD_TOGGLE_LOOP = SessionCommand(ACTION_TOGGLE_LOOP, Bundle.EMPTY)
        val CMD_CYCLE_PLAYBACK_MODE = SessionCommand(ACTION_CYCLE_PLAYBACK_MODE, Bundle.EMPTY)
        val CMD_TOGGLE_FAV = SessionCommand(ACTION_TOGGLE_FAV, Bundle.EMPTY)

        private var cache: SimpleCache? = null

        @Synchronized
        fun getCache(context: Context): SimpleCache {
            if (cache == null) {
                val cacheDir = File(context.cacheDir, "media_cache")
                val evictor = LeastRecentlyUsedCacheEvictor(200 * 1024 * 1024) // 200MB
                val databaseProvider = StandaloneDatabaseProvider(context)
                cache = SimpleCache(cacheDir, evictor, databaseProvider)
            }
            return cache!!
        }
    }

    private val binder: IBinder = LocalBinder()
    private val serviceScope = MainScope()
    internal lateinit var player: ExoPlayer
    private var mediaSession: MediaSession? = null
    private var viewModel: PlayerSharedViewModel? = null
    private lateinit var handler: Handler
    private lateinit var progressUpdateRunnable: Runnable
    private val effectsExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val effectsLock = Any()
    @Volatile private var serviceDestroyed = false

    private var currentSourceUri: Uri? = null
    private var currentSourceCacheKey: String? = null
    private var originalSourceUri: Uri? = null
    private var isProcessing = false
    private var processingGeneration = 0L
    private var processingSessionId: Long? = null
    private var currentSongName = "SpatialFlow"
    private var currentAlbumArt: Bitmap? = null
    private var is8DEnabled = false
    private var hasProcessed8D = false
    private var currentlyLoadedPath: String? = null
    private var pendingSeekPos: Long = -1
    private var positionRevision = 0L
    private val playbackRequest = PlaybackRequestState()
    private var resolveJob: Job? = null
    private var recoveryJob: Job? = null
    private var positionSyncJob: Job? = null
    private var nextPreparationJob: Job? = null
    private var nextPreparationRetryJob: Job? = null
    private var nextPreparationFailures = 0
    private var relatedSongsJob: Job? = null
    private var normalizationJob: Job? = null
    private var artworkJob: Job? = null
    private var metadataEncodingJob: Job? = null
    private var metadataRevision = 0L
    private var currentArtworkData: ByteArray? = null
    private data class EncodedArtwork(val bitmap: Bitmap, val bytes: ByteArray)
    private val encodedArtwork = object : android.util.LruCache<String, EncodedArtwork>(8) {}
    private val widgetProgressGate = WidgetProgressGate()
    private var lastPositionSaveMs = 0L
    private var lastPersistedSongId: String? = null
    private var lastPersistedPosition = Long.MIN_VALUE
    private var processingJob: Job? = null
    private val processingOutputLock = Any()
    private var telemetryGeneration = -1L
    private val viewModelJobs = mutableListOf<Job>()
    private var preparationGeneration = 0L
    private var preparedNextSongId: Long? = null
    private var preparedForSongId: Long? = null
    private var recoveryNeeded = false
    private var stablePlaybackSinceMs = 0L

    private lateinit var telemetryManager: com.codetrio.spatialflow.data.innertube.YouTubeTelemetryManager

    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var isPausedByFocusLoss = false
    private var audioFocusEnabled = true

    private var bassBoostEffect: BassBoost? = null
    private var equalizerEffect: Equalizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var reverbEffect: EnvironmentalReverb? = null
    private var lastEffectsSessionId = -1
    @Volatile private var effectsRevision = 0L
    private var mainProcessor = createBalanceProcessor()
    private var nextProcessor: StereoBalanceProcessor? = null
    private var mainDspProcessor = FloatDspChainProcessor()
    private var nextDspProcessor: FloatDspChainProcessor? = null
    private var dspConfig = DspConfig()

    private var crossfadeDurationMs = 0
    private var isCrossfading = false
    private var crossfadeNextSongStarted = false
    private var nextPlayer: ExoPlayer? = null
    
    private var currentBaseVolume = 1.0f
    private var normalizationGeneration = 0L

    private var headsetResumeReceiver: HeadsetResumeReceiver? = null
    private val playbackQol by lazy { PlaybackQolPreferences(this) }

    private fun registerHeadsetResume() {
        val receiver = HeadsetResumeReceiver(
            enabled = { playbackQol.resumeOnConnect },
            loadedAndPaused = { player.currentMediaItem != null && !player.playWhenReady },
            resume = { play() }
        )
        val filter = android.content.IntentFilter(Intent.ACTION_HEADSET_PLUG).apply {
            addAction(android.bluetooth.BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
        }
        try {
            androidx.core.content.ContextCompat.registerReceiver(this, receiver, filter,
                androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
            headsetResumeReceiver = receiver
        } catch (_: SecurityException) { }
    }

    private fun updateSkipSilence() {
        handler.post {
            if (!serviceDestroyed) {
                player.skipSilenceEnabled = playbackQol.skipSilenceEnabled
                nextPlayer?.skipSilenceEnabled = playbackQol.skipSilenceEnabled
            }
        }
    }

    private var prefListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    private var crossfadeAnimator: android.animation.ValueAnimator? = null

    private val nextPlayerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (isCrossfading && playbackState != Player.STATE_READY) cancelCrossfade()
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.w(TAG, "Prepared next track failed; retaining current audio", error)
            cancelCrossfade()
            val failedPlayer = nextPlayer
            handler.post {
                if (nextPlayer === failedPlayer) {
                    nextPlayer?.removeListener(this)
                    nextPlayer?.release()
                    nextPlayer = null
                    nextDspProcessor = null
                    nextProcessor = null
                    preparedNextSongId = null
                    scheduleNextPreparationRetry(playbackRequest.generation, preparationGeneration,
                        viewModel?.currentSong?.value?.id)
                }
            }
        }
    }

    private val mainPlayerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            viewModel?.postIsPlaying(playbackRequest.playWhenReady)
            viewModel?.setPlaybackActive(isPlaying)
            telemetryManager.onPlaybackStateChanged(isPlaying)
            if (isPlaying) {
                stablePlaybackSinceMs = SystemClock.elapsedRealtime()
                updateProgressTracking()
            } else {
                stablePlaybackSinceMs = 0L
                updateProgressTracking()
                persistPosition()
            }
            updateWidgetState(playbackRequest.playWhenReady)
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            viewModel?.let { vm ->
                if (vm.isShuffleEnabled.value != shuffleModeEnabled) {
                    vm.setShuffleEnabled(shuffleModeEnabled)
                }
            }
        }

        @RequiresApi(Build.VERSION_CODES.O)
        override fun onPlaybackStateChanged(state: Int) {
            viewModel?.postIsPlaying(playbackRequest.playWhenReady)
            viewModel?.setPlaybackReady(state == Player.STATE_READY)
            viewModel?.setPlaybackActive(player.isPlaying)
            updateProgressTracking()

            if (state == Player.STATE_READY) {
                viewModel?.setPlaybackReady(true)
                if (pendingSeekPos >= 0) {
                    player.seekTo(pendingSeekPos)
                    pendingSeekPos = -1
                }
                initializeAudioEffectsSafe()
                notifyTelemetryWhenReady()
            }
            
            if (state == Player.STATE_ENDED) {
                handlePlaybackCompleted()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "ExoPlayer error: ${error.message}", error)
            pendingSeekPos = player.currentPosition.coerceAtLeast(0L)
            scheduleRecovery(isRecoverablePlaybackError(error))
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                Log.d(TAG, "Auto-transition detected natively")
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                Log.d(TAG, "⚡ NATIVE GAPLESS TRANSITION COMPLETED! Resynchronizing UI.")
                
                // Sleep Timer Interception flags
                var interceptForSleepTimer = false
                viewModel?.let { vm ->
                    if (vm.sleepTimerMode.value == PlayerSharedViewModel.SleepTimerMode.END_OF_SONG) {
                        interceptForSleepTimer = true
                    }
                    if (vm.sleepTimerMode.value == PlayerSharedViewModel.SleepTimerMode.END_OF_QUEUE) {
                        if (vm.currentSongIndex.value == vm.songList.value.size - 1) {
                            interceptForSleepTimer = true
                        }
                    }
                }

                // Maintain a 2-item sliding window queue: 
                // Safely excise the deprecated previous item to purge expired URL reference and free heap memory.
                if (player.mediaItemCount > 1) {
                    player.removeMediaItem(0)
                }

                // Use mediaId-based resync for accuracy in Shuffle Mode
                val transitionedMediaId = mediaItem?.mediaId
                viewModel?.let { vm ->
                    val songs = vm.songList.value
                    
                    // Find exact match by mediaId (stable song identifier)
                    val matchedIdx = if (!transitionedMediaId.isNullOrEmpty()) {
                        songs.indexOfFirst { it.id.toString() == transitionedMediaId }
                    } else {
                        -1
                    }
                    
                    val nextIdx = if (matchedIdx >= 0) matchedIdx else vm.getNextSongIndex()
                    if (nextIdx >= 0) {
                        adoptCurrentMediaItem()
                        vm.updateSongIndexOnly(nextIdx)
                        
                        songs.getOrNull(nextIdx)?.let { song ->
                            originalSourceUri = song.videoId?.let { "innertube://$it".toUri() } ?: song.contentUri
                            currentSongName = song.title
                            setSongMetadataForSong(song)
                            notifyTelemetryWhenReady()
                        }
                        
                        if (interceptForSleepTimer) {
                            pause()
                            vm.setSleepTimerMode(PlayerSharedViewModel.SleepTimerMode.OFF)
                        }

                        updateBaseVolume()
                        preloadNextSongIntoQueue()
                    }
                }
            }
        }
    }

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                player.volume = currentBaseVolume
                if (isPausedByFocusLoss) {
                    play()
                    isPausedByFocusLoss = false
                }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                pause()
                isPausedByFocusLoss = false
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (playbackRequest.playWhenReady) {
                    pause()
                    isPausedByFocusLoss = true
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (player.isPlaying) player.volume = currentBaseVolume * 0.3f
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        // No-op for behavior in older Media3 or if unresolved
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        handler = Handler(Looper.getMainLooper())

        telemetryManager = com.codetrio.spatialflow.data.innertube.YouTubeTelemetryManager(
            httpClient = com.codetrio.spatialflow.data.innertube.InnerTubeClient.httpClient,
            clientProvider = { com.codetrio.spatialflow.data.innertube.InnerTubeClient }
        )
        
        dspConfig = DspPreferences.load(getSharedPreferences(PREFS_NAME, MODE_PRIVATE))
        mainDspProcessor.setConfig(dspConfig)
        initializePlayer()
        registerHeadsetResume()
        setupMediaSession()
        loadAudioPreferences()
        setupPreferenceListener()
        setupProgressTracking()
        cleanCache()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.action?.let { action ->
            when (action) {
                ACTION_PLAY -> play()
                ACTION_PAUSE -> pause()
                ACTION_PREVIOUS -> playPrevious()
                ACTION_NEXT -> playNext()
                ACTION_TOGGLE_LOOP -> {
                    viewModel?.toggleLoopMode()
                    updateWidgetState(player.isPlaying)
                }
                ACTION_CYCLE_PLAYBACK_MODE -> {
                    cycleNotificationPlaybackMode()
                }
                ACTION_TOGGLE_FAV -> {
                    viewModel?.toggleFavorite()
                }
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onBind(intent: Intent?): IBinder? {
        return if (intent?.action == SERVICE_INTERFACE) super.onBind(intent) else binder
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (mediaSession?.player?.playWhenReady == false) stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    fun dismissService() {
        stop()
        player.clearMediaItems()
        abandonAudioFocus()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        headsetResumeReceiver?.let { receiver ->
            try { unregisterReceiver(receiver) } catch (_: IllegalArgumentException) { } catch (_: SecurityException) { }
        }
        headsetResumeReceiver = null
        persistPosition()
        viewModel?.setPlaybackActive(false)
        telemetryManager.destroy()
        serviceDestroyed = true
        handler.removeCallbacksAndMessages(null)
        effectsExecutor.shutdownNow()
        super.onDestroy()
        prefListener?.let {
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(it)
        }
        handler.removeCallbacks(progressUpdateRunnable)
        cancelSelectionWork()
        cancelCrossfade()
        synchronized(effectsLock) { releaseAudioEffects() }
        releaseHapticManager()
        abandonAudioFocus()
        
        viewModelJobs.forEach { it.cancel() }
        viewModelJobs.clear()
        viewModel = null
        player.removeListener(mainPlayerListener)
        serviceScope.cancel()
        player.release()
        nextPlayer?.release()
        mediaSession?.release()
    }

    private fun initializePlayer() {
        player = buildExoPlayer(mainProcessor, mainDspProcessor)
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        
        player.setAudioAttributes(attrs, false) 
        player.setWakeMode(C.WAKE_MODE_NETWORK) 
        player.skipSilenceEnabled = playbackQol.skipSilenceEnabled
        player.addListener(mainPlayerListener)
    }

    private fun buildExoPlayer(processor: StereoBalanceProcessor, dspProcessor: FloatDspChainProcessor): ExoPlayer {
        val renderersFactory = object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            override fun buildAudioRenderers(
                context: Context, extensionRendererMode: Int, mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
                enableDecoderFallback: Boolean, audioSink: androidx.media3.exoplayer.audio.AudioSink, eventHandler: Handler,
                eventListener: androidx.media3.exoplayer.audio.AudioRendererEventListener, out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>
            ) {
                val customAudioSink = androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(false)
                    .setAudioProcessors(arrayOf(dspProcessor, processor)).build()
                dspProcessor.reconfiguration.bind(customAudioSink)
                super.buildAudioRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, customAudioSink, eventHandler, eventListener, out)
            }
        }
        
        val httpDataSourceFactory = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(
            com.codetrio.spatialflow.data.innertube.SharedHttpClients.streaming
        )
            .setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0") // CRITICAL: Prevent ExoPlayer 403 blocks
            
        val upstreamFactory = androidx.media3.datasource.DefaultDataSource.Factory(this, httpDataSourceFactory)
        
        // Stream URLs are resolved before media enters the player.
        val cacheDataSourceFactory = androidx.media3.datasource.cache.CacheDataSource.Factory()
            .setCache(getCache(this))
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(androidx.media3.datasource.cache.CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            
        val mediaSourceFactory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(this)
            .setDataSourceFactory(cacheDataSourceFactory)
            .setLoadErrorHandlingPolicy(object : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy() {
                override fun getRetryDelayMsFor(
                    loadErrorInfo: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
                ): Long {
                    val response = loadErrorInfo.exception as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
                    // A rejected signed URL needs resolution again, not repeated reads of the same URL.
                    when (response?.responseCode) {
                        401, 403, 410 -> return C.TIME_UNSET
                    }
                    return super.getRetryDelayMsFor(loadErrorInfo)
                }
            })

        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                30_000,
                120_000,
                750,
                3_000
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        return ExoPlayer.Builder(this)
            .setRenderersFactory(renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .build().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
                setWakeMode(C.WAKE_MODE_NETWORK)
                skipSilenceEnabled = playbackQol.skipSilenceEnabled
            }
    }

    fun setViewModel(vm: PlayerSharedViewModel) {
        if (viewModel === vm) return
        viewModelJobs.forEach { it.cancel() }
        viewModelJobs.clear()
        val oldVm = this.viewModel
        if (oldVm != null && oldVm !== vm) {
            // Memory Leak Extermination: 
            // The old ViewModel instance became a zombie when the Activity was destroyed.
            // Before discarding it, copy its queue and playback state to the new UI ViewModel.
            vm.restoreStateFrom(oldVm)
            oldVm.cleanupBgScope()
            oldVm.hapticManager?.release()
            oldVm.hapticManager = null
        }
        this.viewModel = vm
        vm.setPlaybackActive(player.isPlaying)
        if (player.playbackState == Player.STATE_READY) initializeHapticManager()
        setBalance(vm.balance.value)
        refreshHapticsProcessing()
        if (player.playbackState == Player.STATE_READY) notifyTelemetryWhenReady()

        player.shuffleModeEnabled = vm.isShuffleEnabled.value
        
        // Dynamic observations to trigger custom layout updates whenever loop/fav changes
        viewModelJobs += serviceScope.launch {
            vm.repeatMode.collect {
                updateMediaSessionCustomLayout()
                refreshNativeQueue()
            }
        }
        viewModelJobs += serviceScope.launch {
            vm.isCurrentSongFavorite.collect {
                updateMediaSessionCustomLayout()
            }
        }
        viewModelJobs += serviceScope.launch {
            vm.isShuffleEnabled.collect { enabled ->
                if (player.shuffleModeEnabled != enabled) {
                    setShuffleModeEnabled(enabled)
                }
                updateMediaSessionCustomLayout()
            }
        }
        viewModelJobs += serviceScope.launch {
            vm.sleepTimerMode.collect { refreshNativeQueue() }
        }
        updateWidgetState(player.isPlaying)
    }

    @JvmOverloads
    fun loadAudio(uri: Uri, startPosition: Long = -1) {
        beginSelection(uri, startPosition, autoPlay = false)
    }

    @JvmOverloads
    fun loadAndPlay(uri: Uri, startPosition: Long = -1) {
        beginSelection(uri, startPosition, autoPlay = true)
    }

    private fun beginSelection(uri: Uri, startPosition: Long, autoPlay: Boolean) {
        playbackRequest.begin(autoPlay)
        positionRevision += 1
        cancelSelectionWork()
        invalidateNextPreparation()
        pendingSeekPos = startPosition
        recoveryNeeded = false
        originalSourceUri = uri
        currentSourceUri = null
        currentSourceCacheKey = null
        currentSongName = viewModel?.currentSong?.value?.title ?: currentSongName
        currentAlbumArt = null
        currentArtworkData = null
        widgetProgressGate.reset()
        lastPositionSaveMs = SystemClock.elapsedRealtime()
        // Stop the old audio immediately, so a slow selection cannot play under the new title.
        player.pause()
        player.stop()
        player.clearMediaItems()
        viewModel?.setPlaybackReady(false)
        viewModel?.setIsPlaying(autoPlay)
        resolveAndLoad(uri)
    }

    private fun cancelSelectionWork() {
        processingGeneration += 1
        cancelProcessingSession()
        isProcessing = false
        viewModel?.postIsProcessing(false)
        resolveJob?.cancel()
        recoveryJob?.cancel()
        positionSyncJob?.cancel()
        normalizationJob?.cancel()
        artworkJob?.cancel()
        metadataEncodingJob?.cancel()
        metadataRevision += 1
        relatedSongsJob?.cancel()
    }

    private fun resolveAndLoad(uri: Uri) {
        resolveJob?.cancel()
        val generation = playbackRequest.generation
        val positionVersion = positionRevision
        val selectedSong = viewModel?.currentSong?.value
        val allowPositionSync = pendingSeekPos < 0 && hasAuthenticatedSession()
        if (uri.scheme != "innertube") {
            loadAudioInternal(uri)
            return
        }
        val videoId = uri.host
        if (videoId.isNullOrBlank()) {
            scheduleRecovery(retryable = false)
            return
        }
        resolveJob = serviceScope.launch {
            try {
                val resolved = withContext(Dispatchers.IO) {
                    val downloaded = selectedSong?.takeIf { it.videoId == videoId }?.let { SongDownloader.getDownloadedUri(applicationContext, it) }
                        ?: SongDownloader.getDownloadedUri(applicationContext, videoId)
                    downloaded?.let { ResolvedStream(it.toString()) }
                        ?: YouTubeMusic.getResolvedStream(videoId).getOrNull()?.takeIf { it.url.isNotBlank() }
                }
                ensureActive()
                if (!playbackRequest.isCurrent(generation)) return@launch
                if (resolved == null) {
                    Log.w(TAG, "Unable to resolve selected track $videoId; retaining the selection")
                    scheduleRecovery(retryable = true)
                    return@launch
                }
                recoveryNeeded = false
                val resolvedUri = resolved.url.toUri()
                loadAudioInternal(resolvedUri, resolved.cacheKey)
                if (allowPositionSync && positionVersion == positionRevision && resolvedUri.scheme in listOf("http", "https")) {
                    syncPlaybackPosition(videoId, generation, positionVersion)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (playbackRequest.isCurrent(generation)) {
                    Log.w(TAG, "Unable to load selected stream", error)
                    scheduleRecovery(retryable = true)
                }
            }
        }
    }

    private fun hasAuthenticatedSession(): Boolean =
        !com.codetrio.spatialflow.data.innertube.InnerTubeClient.cookie.isNullOrBlank()

    private fun notifyTelemetryWhenReady() {
        if (player.playbackState != Player.STATE_READY || telemetryGeneration == playbackRequest.generation) return
        val song = viewModel?.currentSong?.value ?: return
        telemetryGeneration = playbackRequest.generation
        val videoId = song.videoId
        if (videoId.isNullOrBlank() || !hasAuthenticatedSession()) telemetryManager.stopTelemetry()
        else telemetryManager.onSongChanged(videoId, song.duration)
        telemetryManager.onPlaybackStateChanged(player.isPlaying)
    }

    private fun syncPlaybackPosition(videoId: String, generation: Long, positionVersion: Long) {
        if (!hasAuthenticatedSession()) return
        positionSyncJob?.cancel()
        positionSyncJob = serviceScope.launch {
            val position = kotlinx.coroutines.withTimeoutOrNull(2_000L) {
                withContext(Dispatchers.IO) { YouTubeMusic.getPlaybackPosition(videoId).getOrNull() }
            } ?: return@launch
            ensureActive()
            if (!playbackRequest.isCurrent(generation) || !playbackRequest.playWhenReady ||
                positionVersion != positionRevision) return@launch
            if (position > 2_000L) {
                player.seekTo(position)
            }
        }
    }

    private fun isRecoverablePlaybackError(error: PlaybackException): Boolean = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_TIMEOUT -> true
        else -> false
    }

    private fun scheduleRecovery(retryable: Boolean) {
        recoveryNeeded = true
        stablePlaybackSinceMs = 0L
        viewModel?.setPlaybackReady(false)
        invalidateNextPreparation()
        positionSyncJob?.cancel()
        recoveryJob?.cancel()
        val delayMs = playbackRequest.nextRecoveryDelayMs(retryable)
        if (delayMs == null) {
            playbackRequest.setPlaybackIntent(false)
            player.pause()
            viewModel?.setIsPlaying(false)
            updateWidgetState(false)
            return
        }
        val generation = playbackRequest.generation
        val uri = originalSourceUri ?: return
        recoveryJob = serviceScope.launch {
            delay(delayMs)
            if (!playbackRequest.isCurrent(generation) || !playbackRequest.playWhenReady) return@launch
            uri.takeIf { it.scheme == "innertube" }?.host?.let(YouTubeMusic::invalidateStream)
            resolveAndLoad(uri)
        }
    }

    private fun invalidateNextPreparation() {
        preparationGeneration += 1
        nextPreparationJob?.cancel()
        nextPreparationJob = null
        nextPreparationRetryJob?.cancel()
        nextPreparationRetryJob = null
        nextPreparationFailures = 0
        preparedNextSongId = null
        preparedForSongId = null
        cancelCrossfade()
        nextPlayer?.removeListener(nextPlayerListener)
        nextPlayer?.release()
        nextPlayer = null
        nextProcessor = null
        nextDspProcessor = null
        // The active item is not always index zero while a native transition is being dispatched.
        val activeIndex = player.currentMediaItemIndex
        if (activeIndex >= 0 && activeIndex + 1 < player.mediaItemCount) {
            player.removeMediaItems(activeIndex + 1, player.mediaItemCount)
        }
    }

    private fun preloadNextSongIntoQueue() {
        val vm = viewModel ?: return
        val currentSongId = vm.currentSong.value?.id ?: return
        if (preparedForSongId == currentSongId) return
        if (vm.sleepTimerMode.value == PlayerSharedViewModel.SleepTimerMode.END_OF_SONG ||
            (vm.sleepTimerMode.value == PlayerSharedViewModel.SleepTimerMode.END_OF_QUEUE &&
                vm.currentSongIndex.value == vm.songList.value.lastIndex)) return
        val songs = vm.songList.value
        val nextIndex = vm.getNextSongIndex()
        if (nextIndex !in songs.indices) {
            preparedForSongId = currentSongId
            vm.currentSong.value?.videoId?.let { fetchAndAppendRelatedSongsProactively(it) }
            return
        }
        val nextSong = songs[nextIndex]
        val selection = playbackRequest.generation
        val preparation = preparationGeneration
        preparedForSongId = currentSongId
        nextPreparationJob = serviceScope.launch {
            try {
                // Let foreground playback build a reserve before sharing a weak connection.
                while (!canPrepareNext()) {
                    delay(500L)
                    ensureActive()
                    if (!isCurrentPreparation(selection, preparation, currentSongId, nextSong.id)) return@launch
                }
                val nextSource = withContext(Dispatchers.IO) {
                    val videoId = nextSong.videoId
                    if (videoId.isNullOrEmpty()) nextSong.contentUri?.let { ResolvedStream(it.toString()) } else {
                        SongDownloader.getDownloadedUri(applicationContext, nextSong)
                            ?.let { ResolvedStream(it.toString()) }
                            ?: YouTubeMusic.getResolvedStream(videoId).getOrNull()?.takeIf { it.url.isNotBlank() }
                    }
                } ?: return@launch
                ensureActive()
                if (!isCurrentPreparation(selection, preparation, currentSongId, nextSong.id)) return@launch
                val nextUri = nextSource.url.toUri()
                if (nextUri.scheme == "innertube" || nextUri.toString().isBlank()) return@launch
                val nextItem = buildMediaItem(nextUri, nextSong.title, nextSong.artist, nextSong.id.toString(), nextSource.cacheKey)
                if (crossfadeDurationMs > 0) {
                    nextProcessor = createBalanceProcessor().apply {
                        setBalance((viewModel?.balance?.value ?: 0f) / 50f)
                        setHapticsEnabled(viewModel?.hapticManager?.isHapticsEnabled == true)
                    }
                    nextDspProcessor = FloatDspChainProcessor().apply { setConfig(dspConfig) }
                    nextPlayer = buildExoPlayer(nextProcessor!!, nextDspProcessor!!).also { incoming ->
                        incoming.playbackParameters = player.playbackParameters
                        incoming.addListener(nextPlayerListener)
                        incoming.volume = 0f
                        incoming.playWhenReady = false
                        incoming.setMediaItem(nextItem)
                        incoming.prepare()
                    }
                } else if (player.mediaItemCount == 1) {
                    player.addMediaItem(nextItem)
                } else {
                    return@launch
                }
                preparedNextSongId = nextSong.id
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Next track preparation failed; current track continues", error)
            } finally {
                if (preparedNextSongId == null &&
                    isCurrentPreparation(selection, preparation, currentSongId, nextSong.id)) {
                    scheduleNextPreparationRetry(selection, preparation, currentSongId)
                }
            }
        }
    }

    private fun scheduleNextPreparationRetry(selection: Long, preparation: Long, songId: Long?) {
        if (songId == null || !playbackRequest.isCurrent(selection) || preparation != preparationGeneration ||
            viewModel?.currentSong?.value?.id != songId || nextPreparationFailures >= 2 ||
            nextPreparationRetryJob?.isActive == true) return
        val delayMs = (++nextPreparationFailures) * 5_000L
        nextPreparationRetryJob = serviceScope.launch {
            delay(delayMs)
            if (playbackRequest.isCurrent(selection) && preparation == preparationGeneration &&
                viewModel?.currentSong?.value?.id == songId) {
                preparedForSongId = null
                preloadNextSongIntoQueue()
            }
        }
    }

    private fun isCurrentPreparation(selection: Long, preparation: Long, currentSongId: Long, nextSongId: Long): Boolean {
        val vm = viewModel ?: return false
        return PlaybackPolicy.isCurrentPreparation(
            selection, playbackRequest.generation, preparation, preparationGeneration,
            currentSongId, vm.currentSong.value?.id, vm.songList.value.any { it.id == nextSongId }
        )
    }

    private fun canPrepareNext(): Boolean = PlaybackPolicy.mayPrepareNext(
        remote = currentSourceUri?.scheme in listOf("http", "https"),
        ready = player.playbackState == Player.STATE_READY && !recoveryNeeded,
        playWhenReady = playbackRequest.playWhenReady,
        bufferedDurationMs = (player.bufferedPosition - player.currentPosition).coerceAtLeast(0L),
        remainingDurationMs = if (player.duration > 0) player.duration - player.currentPosition else 0L
    )

    fun refreshNativeQueue() {
        invalidateNextPreparation()
        preloadNextSongIntoQueue()
    }

    private fun fetchAndAppendRelatedSongsProactively(videoId: String) {
        if (relatedSongsJob?.isActive == true) return
        val generation = playbackRequest.generation
        relatedSongsJob = serviceScope.launch {
            while (!canPrepareNext()) {
                delay(500L)
                if (!playbackRequest.isCurrent(generation)) return@launch
            }
            val related = withContext(Dispatchers.IO) { YouTubeMusic.relatedSongs(videoId).getOrNull() }
                ?: return@launch
            ensureActive()
            if (!playbackRequest.isCurrent(generation) || viewModel?.currentSong?.value?.videoId != videoId) return@launch
            val vm = viewModel ?: return@launch
            val existingIds = vm.songList.value.map { it.id }.toSet()
            val newSongs = related.map { onlineSong ->
                com.codetrio.spatialflow.model.SongItem.createOnlineSong(
                    onlineSong.videoId, onlineSong.title, onlineSong.artist, "",
                    onlineSong.durationMs, onlineSong.thumbnailUrl, onlineSong.artistId
                )
            }.filter { it.id !in existingIds }
            if (newSongs.isNotEmpty()) {
                vm.setSongList(vm.songList.value + newSongs)
                preparedForSongId = null
                preloadNextSongIntoQueue()
            }
        }
    }

    fun play() {
        playbackRequest.setPlaybackIntent(true)
        viewModel?.setIsPlaying(true)
        if (resolveJob?.isActive == true || recoveryJob?.isActive == true) return
        if (recoveryNeeded || player.playerError != null) {
            playbackRequest.resetRecoveryBudget()
            originalSourceUri?.let { uri ->
                recoveryNeeded = false
                uri.takeIf { it.scheme == "innertube" }?.host?.let(YouTubeMusic::invalidateStream)
                resolveAndLoad(uri)
            }
            return
        }
        if (player.currentMediaItem == null) {
            val uri = viewModel?.songUri?.value ?: originalSourceUri
            if (uri != null) {
                val pos = pendingSeekPos.takeIf { it >= 0 } ?: viewModel?.currentPosition?.value?.toLong() ?: 0L
                loadAndPlay(uri, pos)
            }
            return
        }
        if (requestAudioFocus()) {
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
            if (isCrossfading) {
                nextPlayer?.play()
                crossfadeAnimator?.resume()
            }
            isPausedByFocusLoss = false
            preloadNextSongIntoQueue()
        } else {
            playbackRequest.setPlaybackIntent(false)
            viewModel?.setIsPlaying(false)
        }
    }

    fun pause() {
        playbackRequest.setPlaybackIntent(false)
        positionRevision += 1
        isPausedByFocusLoss = false
        recoveryJob?.cancel()
        positionSyncJob?.cancel()
        player.pause()
        if (isCrossfading) {
            nextPlayer?.pause()
            crossfadeAnimator?.pause()
        }
        viewModel?.setIsPlaying(false)
        updateWidgetState(false)
        persistPosition()
    }

    fun setShuffleModeEnabled(enabled: Boolean) {
        if (player.shuffleModeEnabled != enabled) {
            player.shuffleModeEnabled = enabled
            refreshNativeQueue()
        }
    }

    fun stop() {
        playbackRequest.begin(false)
        cancelSelectionWork()
        invalidateNextPreparation()
        player.pause()
        player.stop()
        persistPosition()
        viewModel?.setIsPlaying(false)
        viewModel?.setPlaybackReady(false)
        abandonAudioFocus()
    }

    fun seekTo(position: Int) {
        positionRevision += 1
        positionSyncJob?.cancel()
        if (isProcessing || resolveJob?.isActive == true || recoveryNeeded) pendingSeekPos = position.toLong()
        cancelCrossfade()
        player.seekTo(position.toLong())
    }

    fun playPrevious() = viewModel?.playPreviousSong()
    fun playNext() = viewModel?.playNextSong()

    private fun buildMediaItem(uri: Uri): MediaItem {
        val songId = viewModel?.currentSong?.value?.id?.toString() ?: ""
        val cacheKey = currentSourceCacheKey.takeIf { uri == currentSourceUri }
        return buildMediaItem(uri, currentSongName, viewModel?.currentSong?.value?.artist ?: "Unknown Artist", songId, cacheKey)
    }

    private fun buildMediaItem(uri: Uri, title: String, artist: String, songId: String = "", cacheKey: String? = null): MediaItem {
        val metadataBuilder = androidx.media3.common.MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
        
        if (songId == viewModel?.currentSong?.value?.id?.toString()) {
            currentArtworkData?.let { metadataBuilder.setArtworkData(it, androidx.media3.common.MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
        }

        return MediaItem.Builder()
            .setUri(uri)
            .setCustomCacheKey(cacheKey.takeIf { uri.scheme == "http" || uri.scheme == "https" })
            .setMediaId(songId) // Stable ID for shuffle-mode resync
            .setMediaMetadata(metadataBuilder.build())
            .build()
    }

    fun setSongMetadata(songName: String?, albumArt: Bitmap?) {
        currentSongName = songName ?: "SpatialFlow"
        val key = viewModel?.currentSong?.value?.getArtworkCacheKey()
            ?: "$currentSongName:${albumArt?.generationId}"
        metadataEncodingJob?.cancel()
        val revision = ++metadataRevision
        if (albumArt == null || albumArt.isRecycled || albumArt.width <= 0 || albumArt.height <= 0) {
            currentAlbumArt = null
            currentArtworkData = null
            publishSongMetadata()
            return
        }
        val generation = playbackRequest.generation
        metadataEncodingJob = serviceScope.launch {
            val artwork = encodedArtwork.get(key) ?: withContext(Dispatchers.Default) {
                val safeSource = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && albumArt.config == Bitmap.Config.HARDWARE) {
                    albumArt.copy(Bitmap.Config.ARGB_8888, false)
                } else albumArt
                if (safeSource == null || safeSource.isRecycled || safeSource.width <= 0 || safeSource.height <= 0) return@withContext null
                val size = min(safeSource.width, safeSource.height)
                val square = Bitmap.createBitmap(safeSource, (safeSource.width - size) / 2, (safeSource.height - size) / 2, size, size)
                val target = min(384, size)
                val bitmap = if (target < size) square.scale(target, target, true) else square
                val stream = java.io.ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, stream)
                EncodedArtwork(bitmap, stream.toByteArray())
            }?.also { encodedArtwork.put(key, it) } ?: return@launch
            ensureActive()
            if (revision != metadataRevision || !playbackRequest.isCurrent(generation)) return@launch
            currentAlbumArt = artwork.bitmap
            currentArtworkData = artwork.bytes
            publishSongMetadata()
        }
    }

    private fun publishSongMetadata() {
        val item = player.currentMediaItem ?: return
        val index = player.currentMediaItemIndex
        if (index !in 0 until player.mediaItemCount) return
        val metadata = item.mediaMetadata.buildUpon().setTitle(currentSongName)
            .setArtist(viewModel?.currentSong?.value?.artist ?: "Unknown Artist")
            .setArtworkUri(null)
            .setArtworkData(currentArtworkData, androidx.media3.common.MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
        player.replaceMediaItem(index, item.buildUpon().setMediaMetadata(metadata).build())
    }

    fun setSongMetadataForSong(song: com.codetrio.spatialflow.model.SongItem) {
        artworkJob?.cancel()
        val generation = playbackRequest.generation
        setSongMetadata(song.title, null)
        val key = song.getArtworkCacheKey()
        encodedArtwork.get(key)?.let {
            currentAlbumArt = it.bitmap; currentArtworkData = it.bytes
            publishSongMetadata()
            return
        }
        val model = song.getArtworkModel()
        artworkJob = serviceScope.launch {
            val art = LocalArtwork.loadBitmap(applicationContext, model, 256)
            ensureActive()
            if (playbackRequest.isCurrent(generation)) setSongMetadata(song.title, art)
        }
    }

    fun setSongMetadataByUrl(songName: String?, url: String?) {
        artworkJob?.cancel()
        setSongMetadata(songName, null)
        if (url.isNullOrEmpty()) return
        val generation = playbackRequest.generation
        artworkJob = serviceScope.launch {
            val art = LocalArtwork.loadBitmap(applicationContext, url, 256)
            ensureActive()
            if (playbackRequest.isCurrent(generation)) setSongMetadata(songName, art)
        }
    }

    fun set8DEnabled(enabled: Boolean) {
        this.is8DEnabled = enabled
        if (!enabled) cancelProcessingSession()
        viewModel?.let { vm ->
            applyEffects(enabled, vm.speed8D.value)
        }
    }

    fun setBassEnabled(enabled: Boolean) = submitEffects { it.copy(bassEnabled = enabled) }

    fun setBassBoost(boostDb: Int) { executeEffects { applyBassBoostNow(boostDb) } }

    private fun applyBassBoostNow(boostDb: Int) {
        try {
            equalizerEffect?.let { eq ->
                val minLevel = eq.bandLevelRange[0].toInt()
                val maxLevel = eq.bandLevelRange[1].toInt()
                eq.setBandLevel(0, (boostDb * 100).coerceIn(minLevel, maxLevel).toShort())
                if (eq.numberOfBands > 1) eq.setBandLevel(1, (boostDb * 45).coerceIn(minLevel, maxLevel).toShort())
            }
            bassBoostEffect?.setStrength(((boostDb.coerceAtLeast(0) / 15f).pow(1.3f) * 1000).roundToInt().coerceIn(0, 1000).toShort())
        } catch (error: Exception) { Log.w(TAG, "Bass update failed", error) }
    }

    fun setReverbEnabled(enabled: Boolean) = submitEffects { it.copy(reverbEnabled = enabled) }

    fun setReverbPreset(preset: Short) { executeEffects { applyReverbPresetNow(preset) } }

    private fun applyReverbPresetNow(preset: Short) {
        try {
            reverbEffect?.let { effect ->
                when (preset.toInt()) {
                    0 -> { // None
                        effect.decayTime = 100
                        effect.reverbLevel = -9000
                    }
                    1 -> { // Small Room
                        effect.roomLevel = -1500
                        effect.roomHFLevel = -100
                        effect.decayTime = 4000
                        effect.decayHFRatio = 1200
                        effect.reflectionsLevel = 0
                        effect.reflectionsDelay = 50
                        effect.reverbLevel = 500
                        effect.reverbDelay = 40
                        effect.diffusion = 1000
                        effect.density = 1000
                    }
                    2 -> { // Medium Room
                        effect.roomLevel = -1500
                        effect.roomHFLevel = 0
                        effect.decayTime = 6000
                        effect.decayHFRatio = 1400
                        effect.reflectionsLevel = 200
                        effect.reflectionsDelay = 80
                        effect.reverbLevel = 700
                        effect.reverbDelay = 60
                        effect.diffusion = 1000
                        effect.density = 1000
                    }
                    3 -> { // Large Room
                        effect.roomLevel = -1500
                        effect.roomHFLevel = 0
                        effect.decayTime = 8000
                        effect.decayHFRatio = 1600
                        effect.reflectionsLevel = 400
                        effect.reflectionsDelay = 120
                        effect.reverbLevel = 900
                        effect.reverbDelay = 80
                        effect.diffusion = 1000
                        effect.density = 1000
                    }
                    4 -> { // Medium Hall
                        effect.roomLevel = -1500
                        effect.roomHFLevel = 0
                        effect.decayTime = 12000
                        effect.decayHFRatio = 1800
                        effect.reflectionsLevel = 600
                        effect.reflectionsDelay = 160
                        effect.reverbLevel = 1100
                        effect.reverbDelay = 100
                        effect.diffusion = 1000
                        effect.density = 1000
                    }
                    5 -> { // Large Hall
                        effect.roomLevel = -1500
                        effect.roomHFLevel = 0
                        effect.decayTime = 16000
                        effect.decayHFRatio = 1900
                        effect.reflectionsLevel = 800
                        effect.reflectionsDelay = 220
                        effect.reverbLevel = 1300
                        effect.reverbDelay = 100
                        effect.diffusion = 1000
                        effect.density = 1000
                    }
                    6 -> { // Plate / Massive Echo
                        effect.roomLevel = -1500
                        effect.roomHFLevel = 0
                        effect.decayTime = 20000
                        effect.decayHFRatio = 2000
                        effect.reflectionsLevel = 1000
                        effect.reflectionsDelay = 300
                        effect.reverbLevel = 1600
                        effect.reverbDelay = 100
                        effect.diffusion = 1000
                        effect.density = 1000
                    }
                    else -> {}
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Reverb preset update failed: ${e.message}")
        }
    }

    fun setEqualizerEnabled(enabled: Boolean) = submitEffects { it.copy(eqEnabled = enabled) }

    fun setEqBandGain(bandIndex: Int, gainDb: Int) {
        val bassEnabled = viewModel?.isBassEnabled?.value == true
        executeEffects { applyEqBandNow(bandIndex, gainDb, bassEnabled) }
    }

    private fun applyEqBandNow(index: Int, gainDb: Int, bassEnabled: Boolean) {
        if (index < 2 && bassEnabled) return
        try { equalizerEffect?.let { eq ->
            if (index in 0 until eq.numberOfBands) {
                eq.setBandLevel(index.toShort(), (gainDb * 100).coerceIn(eq.bandLevelRange[0].toInt(), eq.bandLevelRange[1].toInt()).toShort())
            }
        } } catch (error: Exception) { Log.w(TAG, "Equalizer update failed", error) }
    }

    fun setLoudnessEnabled(enabled: Boolean) = submitEffects { it.copy(loudnessEnabled = enabled) }

    fun setLoudnessGain(gainDb: Int) {
        executeEffects { try { loudnessEnhancer?.setTargetGain(gainDb * 1000) } catch (_: Exception) {} }
    }

    fun setBalance(balanceValue: Float) {
        updateProcessor(mainProcessor, player) { it.setBalance(balanceValue / 50f) }
        nextProcessor?.let { processor -> nextPlayer?.let { incoming ->
            updateProcessor(processor, incoming) { it.setBalance(balanceValue / 50f) }
        } }
    }

    fun setDspConfig(config: DspConfig) {
        if (serviceDestroyed) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { setDspConfig(config) }
            return
        }
        val safe = config.sanitized()
        if (safe == dspConfig) return
        dspConfig = safe
        updateDspProcessor(mainDspProcessor, player, safe)
        nextDspProcessor?.let { processor -> nextPlayer?.let { incoming ->
            updateDspProcessor(processor, incoming, safe)
        } }
    }

    private fun updateDspProcessor(processor: FloatDspChainProcessor, target: ExoPlayer, config: DspConfig) {
        val wasActive = processor.processingRequested
        processor.setConfig(config)
        if (wasActive != processor.processingRequested && target.currentMediaItem != null) {
            processor.reconfiguration.request(target)
        }
    }

    private fun updateProcessor(processor: StereoBalanceProcessor, target: ExoPlayer, update: (StereoBalanceProcessor) -> Unit) {
        val wasActive = processor.processingRequested
        update(processor)
        if (wasActive != processor.processingRequested && target.currentMediaItem != null) {
            // A seek flushes the sink and rebuilds the active processor list, preserving play intent.
            target.seekTo(target.currentPosition)
        }
    }

    private fun initializeHapticManager() {
        viewModel?.let { vm ->
            if (vm.hapticManager == null) vm.hapticManager = com.codetrio.spatialflow.util.PlayerHapticManager(applicationContext)
        }
    }

    private fun refreshHapticsProcessing() {
        val enabled = viewModel?.hapticManager?.isHapticsEnabled == true
        updateProcessor(mainProcessor, player) { it.setHapticsEnabled(enabled) }
        nextProcessor?.let { processor -> nextPlayer?.let { incoming ->
            updateProcessor(processor, incoming) { it.setHapticsEnabled(enabled) }
        } }
    }

    fun setPlaybackSpeed(speed: Float, matchPitch: Boolean) {
        player.playbackParameters = PlaybackParameters(speed, if (matchPitch) 1.0f else speed)
    }

    fun isPlaying(): Boolean = player.isPlaying
    fun getCurrentSourceUri(): Uri? = originalSourceUri ?: currentSourceUri

    fun applyEffects(enable8D: Boolean, speed8D: Float) {
        val uri = currentSourceUri ?: return
        val generation = playbackRequest.generation
        val processing = ++processingGeneration
        cancelProcessingSession()
        isProcessing = false
        viewModel?.postIsProcessing(false)
        is8DEnabled = enable8D
        if (!enable8D) {
            hasProcessed8D = false
            loadOriginalAudio()
            return
        }
        isProcessing = true
        viewModel?.setIsProcessing(true)
        val stableSource = currentSourceCacheKey ?: originalSourceUri?.toString() ?: uri.toString()
        processingJob = serviceScope.launch {
            var input: String? = null
            var working: File? = null
            var started = false
            try {
                val (output, cached) = withContext(Dispatchers.IO) {
                    val remote = uri.scheme in listOf("http", "https", "innertube")
                    val identity = if (remote) stableSource else AudioFileManager.getSourceIdentity(applicationContext, uri)
                    val output = File(cacheDir, "8d-${AudioFileManager.stableDigest("$identity:$speed8D:v2")}.m4a")
                    val cached = output.isFile && output.length() > 0L
                    if (!cached) {
                        input = if (remote) uri.toString() else AudioFileManager.getRealPathFromURI(applicationContext, uri)
                        working = File.createTempFile("8d-work-", ".m4a", cacheDir)
                        com.codetrio.spatialflow.util.FfmpegRuntime.prepare()
                    }
                    output to cached
                }
                ensureActive()
                if (!playbackRequest.isCurrent(generation) || processing != processingGeneration) return@launch
                if (cached) {
                    on8DProcessingSuccess(output.absolutePath, playbackRequest.playWhenReady)
                    finishProcessing(true)
                    return@launch
                }
                val source = input ?: run { finishProcessing(false); return@launch }
                val stagingOutput = working ?: return@launch
                val command = FFmpegCommandBuilder.build8D(source, stagingOutput.absolutePath, speed8D)
                // The callback owns staged input cleanup after FFmpeg has closed its file descriptors.
                processingSessionId = FFmpegKit.executeAsync(command, { session ->
                    val success = synchronized(processingOutputLock) {
                        if (ReturnCode.isSuccess(session.returnCode) && stagingOutput.length() > 0) {
                            if (output.isFile && output.length() > 0) { stagingOutput.delete(); true }
                            else stagingOutput.renameTo(output)
                        } else false
                    }
                    AudioFileManager.releaseStagedInput(applicationContext, source)
                    stagingOutput.delete()
                    handler.post {
                        if (serviceDestroyed || !playbackRequest.isCurrent(generation) || processing != processingGeneration) return@post
                        processingSessionId = null
                        if (success && is8DEnabled && uri == currentSourceUri) {
                            on8DProcessingSuccess(output.absolutePath, playbackRequest.playWhenReady)
                            finishProcessing(true)
                        } else finishProcessing(false)
                    }
                }, {}, { stats ->
                    stats?.let { value -> handler.post {
                        if (serviceDestroyed || !playbackRequest.isCurrent(generation) || processing != processingGeneration) return@post
                        val duration = player.duration
                        if (duration > 0) viewModel?.setProcessingProgress(min(99.0, value.time * 100.0 / duration).toInt())
                    } }
                }).sessionId
                started = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "8D processing failed", error)
                if (playbackRequest.isCurrent(generation) && processing == processingGeneration) finishProcessing(false)
            } finally {
                if (!started) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                    AudioFileManager.releaseStagedInput(applicationContext, input)
                    working?.delete()
                }
            }
        }
    }

    private fun cancelProcessingSession() {
        processingJob?.cancel()
        processingJob = null
        processingSessionId?.let { FFmpegKit.cancel(it) }
        processingSessionId = null
    }

    private fun on8DProcessingSuccess(path: String, autoPlay: Boolean = false) {
        hasProcessed8D = true
        
        if (currentlyLoadedPath != path) {
            val pbSpeed = viewModel?.playbackSpeed?.value ?: 1.0f
            loadProcessedAudio(path, pbSpeed, autoPlay)
        }
    }

    private fun loadProcessedAudio(path: String, speed: Float, autoPlay: Boolean) {
        val currentPos = player.currentPosition
        currentlyLoadedPath = path
        player.setMediaItem(buildMediaItem(Uri.fromFile(File(path))))
        player.seekTo(currentPos)
        player.prepare()
        setPlaybackSpeed(speed, viewModel?.isPitchMatched?.value ?: true)
        if (autoPlay) play()
        refreshNativeQueue()
    }

    private fun loadOriginalAudio() {
        val uri = currentSourceUri ?: return
        val currentPos = player.currentPosition
        currentlyLoadedPath = uri.path.takeIf { uri.scheme == "file" }
        player.setMediaItem(buildMediaItem(uri))
        player.seekTo(currentPos)
        player.prepare()
        if (playbackRequest.playWhenReady) play() else player.pause()
        refreshNativeQueue()
    }

    private fun loadAudioInternal(uri: Uri, cacheKey: String? = null) {
        if (is8DEnabled) cancelProcessingSession()
        currentSourceUri = uri
        currentSourceCacheKey = cacheKey
        hasProcessed8D = false
        recoveryNeeded = false
        try {
            currentlyLoadedPath = uri.path.takeIf { uri.scheme == "file" }
            player.playWhenReady = false
            player.setMediaItem(buildMediaItem(uri))
            if (pendingSeekPos >= 0) {
                player.seekTo(pendingSeekPos)
                pendingSeekPos = -1
            }
            updateBaseVolume()
            player.prepare()
            if (playbackRequest.playWhenReady) {
                if (requestAudioFocus()) {
                    player.play()
                    isPausedByFocusLoss = false
                } else {
                    playbackRequest.setPlaybackIntent(false)
                    viewModel?.setIsPlaying(false)
                }
            }
            preloadNextSongIntoQueue()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e(TAG, "Failed to load audio", error)
            scheduleRecovery(retryable = uri.scheme in listOf("http", "https"))
        }
    }

    /** Fence both submission and execution because callbacks can outlive service teardown. */
    private fun executeEffects(action: () -> Unit) {
        if (serviceDestroyed) return
        try {
            effectsExecutor.execute {
                synchronized(effectsLock) {
                    if (!serviceDestroyed) action()
                }
            }
        } catch (rejected: RejectedExecutionException) {
            if (!serviceDestroyed && !effectsExecutor.isShutdown) throw rejected
        }
    }

    private fun postEffectsCallback(delayMillis: Long = 0L, action: () -> Unit) {
        if (serviceDestroyed) return
        handler.postDelayed({ if (!serviceDestroyed) action() }, delayMillis)
    }

    private fun initializeAudioEffectsSafe() {
        if (serviceDestroyed) return
        initializeHapticManager()
        refreshHapticsProcessing()
        applyEffectsFromViewModelAsync()
    }

    private data class EffectsSettings(
        val eqEnabled: Boolean, val bassEnabled: Boolean, val loudnessEnabled: Boolean, val reverbEnabled: Boolean,
        val bands: List<Int>, val bass: Int, val loudness: Int, val reverb: Short
    )

    private fun effectsSettings(): EffectsSettings? = viewModel?.let { vm ->
        EffectsSettings(vm.isEqualizerEnabled.value, vm.isBassEnabled.value, vm.isLoudnessEnabled.value, vm.isReverbEnabled.value,
            listOf(vm.eqBand1.value, vm.eqBand2.value, vm.eqBand3.value, vm.eqBand4.value, vm.eqBand5.value),
            vm.bassBoost.value, vm.loudnessGain.value, vm.reverbPreset.value)
    }

    fun applyEffectsFromViewModelAsync() = submitEffects { it }

    private fun submitEffects(update: (EffectsSettings) -> EffectsSettings) {
        if (serviceDestroyed) return
        val settings = effectsSettings()?.let(update) ?: return
        val sessionId = player.audioSessionId
        val revision = ++effectsRevision
        executeEffects {
            if (revision != effectsRevision) return@executeEffects
            if (sessionId != C.AUDIO_SESSION_ID_UNSET) {
                if (sessionId != lastEffectsSessionId) { releaseAudioEffects(); lastEffectsSessionId = sessionId }
                fun <T> create(factory: () -> T): T? = try { factory() } catch (error: Exception) {
                    Log.w(TAG, "Native effect unavailable", error); null
                }
                if (settings.eqEnabled || settings.bassEnabled) {
                    if (equalizerEffect == null) equalizerEffect = create { Equalizer(0, sessionId) }
                    try { equalizerEffect?.enabled = true } catch (_: Exception) {}
                } else { runCatching { equalizerEffect?.release() }; equalizerEffect = null }
                if (settings.bassEnabled) {
                    if (bassBoostEffect == null) bassBoostEffect = create { BassBoost(0, sessionId) }
                    try { bassBoostEffect?.enabled = true } catch (_: Exception) {}
                } else { runCatching { bassBoostEffect?.release() }; bassBoostEffect = null }
                settings.bands.forEachIndexed { index, gain -> applyEqBandNow(index, if (settings.eqEnabled) gain else 0, settings.bassEnabled) }
                if (settings.bassEnabled) applyBassBoostNow(settings.bass)
                if (settings.loudnessEnabled || settings.eqEnabled) {
                    if (loudnessEnhancer == null) loudnessEnhancer = create { LoudnessEnhancer(sessionId) }
                    try {
                        loudnessEnhancer?.setTargetGain(if (settings.loudnessEnabled) settings.loudness * 1000 else 600)
                        loudnessEnhancer?.enabled = true
                    } catch (_: Exception) {}
                } else { runCatching { loudnessEnhancer?.release() }; loudnessEnhancer = null }
                if (settings.reverbEnabled) {
                    if (reverbEffect == null) reverbEffect = create { EnvironmentalReverb(0, sessionId) }
                    try { reverbEffect?.enabled = true } catch (_: Exception) {}
                    applyReverbPresetNow(settings.reverb)
                } else { runCatching { reverbEffect?.release() }; reverbEffect = null }
            }
            val reverbId = reverbEffect?.id ?: 0
            postEffectsCallback {
                if (revision != effectsRevision) return@postEffectsCallback
                player.setAuxEffectInfo(androidx.media3.common.AuxEffectInfo(reverbId, if (reverbId == 0) 0f else 1f))
                viewModel?.let { vm ->
                    setBalance(vm.balance.value)
                    setPlaybackSpeed(vm.playbackSpeed.value, vm.isPitchMatched.value)
                }
            }
        }
    }

    private fun releaseAudioEffects() {
        runCatching { equalizerEffect?.release() }; equalizerEffect = null
        runCatching { bassBoostEffect?.release() }; bassBoostEffect = null
        runCatching { loudnessEnhancer?.release() }; loudnessEnhancer = null
        runCatching { reverbEffect?.release() }; reverbEffect = null
        lastEffectsSessionId = -1
    }

    private fun releaseHapticManager() {
        viewModel?.let { vm ->
            vm.hapticManager?.release()
            vm.hapticManager = null
        }
    }

    private fun setupProgressTracking() {
        progressUpdateRunnable = object : Runnable {
            override fun run() {
                if (serviceDestroyed || !player.isPlaying || player.playbackState != Player.STATE_READY) return
                val pos = player.currentPosition
                val dur = player.duration
                val now = SystemClock.elapsedRealtime()
                viewModel?.setCurrentPosition(pos.toInt())
                if (dur > 0) viewModel?.setDuration(dur.toInt())
                telemetryManager.updateProgress(pos, dur)
                if (now - lastPositionSaveMs >= 20_000L) persistPosition()
                if (widgetProgressGate.shouldCheck(SpatialFlowWidgetProvider.hasWidgets(this@AudioPlaybackService), now)) {
                    updateWidgetProgress(pos, dur)
                }
                if (crossfadeDurationMs > 0 && dur > 0 && dur - pos <= crossfadeDurationMs && !isCrossfading) startCrossfadeOut()
                if (stablePlaybackSinceMs > 0 && now - stablePlaybackSinceMs >= 30_000L) playbackRequest.resetRecoveryBudget()
                handler.postDelayed(this, 250L)
            }
        }
        updateProgressTracking()
    }

    private fun updateProgressTracking() {
        if (!::progressUpdateRunnable.isInitialized) return
        handler.removeCallbacks(progressUpdateRunnable)
        if (!serviceDestroyed && player.isPlaying && player.playbackState == Player.STATE_READY) handler.post(progressUpdateRunnable)
    }

    private fun persistPosition() {
        if (!::player.isInitialized) return
        val item = player.currentMediaItem ?: return
        val selectedId = viewModel?.currentSong?.value?.id?.toString()
        if (selectedId != null && item.mediaId != selectedId) return
        val position = pendingSeekPos.takeIf { it >= 0 } ?: player.currentPosition
        if (item.mediaId != lastPersistedSongId || position != lastPersistedPosition) {
            PlaybackStateManager.savePosition(applicationContext, position)
            lastPersistedSongId = item.mediaId
            lastPersistedPosition = position
        }
        lastPositionSaveMs = SystemClock.elapsedRealtime()
    }

    private fun updateWidgetProgress(pos: Long, dur: Long) {
        if (!SpatialFlowWidgetProvider.hasWidgets(this)) return
        val lyrics = viewModel?.syncedLyrics?.value
        val index = currentLyricIndex(lyrics?.size ?: 0, pos) { lyrics!![it].startTimeMs }
        if (!widgetProgressGate.contentChanged(pos, dur, index)) return
        val text = lyrics?.getOrNull(index)?.content ?: "..."
        SpatialFlowWidgetProvider.updateAllWidgetsPartial(this, pos.toInt(), dur.toInt(), text)
    }

    fun updateWidgetState(isPlaying: Boolean) {
        viewModel?.let { vm ->
            val pos = player.currentPosition.toInt()
            val dur = player.duration.toInt()
            SpatialFlowWidgetProvider.rememberPlaybackState(vm.currentSong.value, isPlaying, pos, dur)
            if (!SpatialFlowWidgetProvider.hasWidgets(this)) return
            val lyrics = vm.syncedLyrics.value
            val index = currentLyricIndex(lyrics?.size ?: 0, pos.toLong()) { lyrics!![it].startTimeMs }
            widgetProgressGate.contentChanged(pos.toLong(), dur.toLong(), index)
            SpatialFlowWidgetProvider.updateAllWidgets(this, vm.currentSong.value, isPlaying, pos, dur, lyrics?.getOrNull(index)?.content ?: "...")
        }
    }

    private fun finishProcessing(success: Boolean) {
        isProcessing = false
        viewModel?.postIsProcessing(false)
        viewModel?.setProcessingProgress(if (success) 100 else 0)
        updateWidgetState(player.isPlaying)
    }

    private fun setupMediaSession() {
        createNotificationChannel()
        val intent = Intent(this, com.codetrio.spatialflow.MainActivity::class.java)
        val pendingIntent = android.app.PendingIntent.getActivity(
            this, 0, intent,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )

        // Force standard commands to be available so buttons show in System UI
        val forwardingPlayer = sessionPlayer(player)
        val session = MediaSession.Builder(this, forwardingPlayer)
            .setId(TAG)
            .setCallback(mediaSessionCallback)
            .setSessionActivity(pendingIntent)
            .build()
            
        mediaSession = session
        addSession(session)

        setMediaNotificationProvider(CustomMediaNotificationProvider(this))
        updateMediaSessionCustomLayout()
    }

    private fun sessionPlayer(delegate: ExoPlayer): Player = object : ForwardingPlayer(delegate) {
        override fun getPlayWhenReady(): Boolean = playbackRequest.playWhenReady
        override fun play() { this@AudioPlaybackService.play() }
        override fun pause() { this@AudioPlaybackService.pause() }
        override fun stop() { this@AudioPlaybackService.stop() }
        override fun setPlayWhenReady(playWhenReady: Boolean) {
            if (playWhenReady) this@AudioPlaybackService.play() else this@AudioPlaybackService.pause()
        }

        override fun getAvailableCommands(): Player.Commands {
            return super.getAvailableCommands().buildUpon()
                .add(COMMAND_SEEK_TO_NEXT)
                .add(COMMAND_SEEK_TO_PREVIOUS)
                .add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .add(COMMAND_SET_SHUFFLE_MODE)
                .build()
        }

        override fun isCommandAvailable(command: Int): Boolean {
            return when (command) {
                COMMAND_SEEK_TO_NEXT,
                COMMAND_SEEK_TO_PREVIOUS,
                COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                COMMAND_SET_SHUFFLE_MODE -> true
                else -> super.isCommandAvailable(command)
            }
        }

        override fun setShuffleModeEnabled(shuffleModeEnabled: Boolean) {
            this@AudioPlaybackService.setShuffleModeEnabled(shuffleModeEnabled)
            viewModel?.let { vm ->
                if (vm.isShuffleEnabled.value != shuffleModeEnabled) {
                    vm.setShuffleEnabled(shuffleModeEnabled)
                }
            }
        }

        override fun seekToNext() { playNext() }
        override fun seekToPrevious() { playPrevious() }
        override fun seekToNextMediaItem() { playNext() }
        override fun seekToPreviousMediaItem() { playPrevious() }
    }

    private enum class NotificationPlaybackMode {
        SHUFFLE,
        LOOP_ONE,
        LOOP_ALL
    }

    private fun currentNotificationPlaybackMode(vm: PlayerSharedViewModel?): NotificationPlaybackMode {
        val repeatMode = vm?.repeatMode?.value ?: PlayerSharedViewModel.REPEAT_OFF
        val shuffleEnabled = vm?.isShuffleEnabled?.value == true
        return when {
            shuffleEnabled -> NotificationPlaybackMode.SHUFFLE
            repeatMode == PlayerSharedViewModel.REPEAT_ONE -> NotificationPlaybackMode.LOOP_ONE
            repeatMode == PlayerSharedViewModel.REPEAT_ALL -> NotificationPlaybackMode.LOOP_ALL
            else -> NotificationPlaybackMode.SHUFFLE
        }
    }

    private fun notificationPlaybackModeIcon(mode: NotificationPlaybackMode): Int {
        return when (mode) {
            NotificationPlaybackMode.SHUFFLE -> R.drawable.ic_shuffle_noti
            NotificationPlaybackMode.LOOP_ONE -> R.drawable.ic_repeat_one_noti
            NotificationPlaybackMode.LOOP_ALL -> R.drawable.ic_repeat_noti
        }
    }

    private fun cycleNotificationPlaybackMode() {
        val vm = viewModel ?: return
        val repeatMode = vm.repeatMode.value
        val shuffleEnabled = vm.isShuffleEnabled.value
        when {
            !shuffleEnabled && repeatMode == PlayerSharedViewModel.REPEAT_OFF -> {
                vm.setRepeatMode(PlayerSharedViewModel.REPEAT_OFF)
                vm.setShuffleEnabled(true)
            }
            shuffleEnabled -> {
                vm.setShuffleEnabled(false)
                vm.setRepeatMode(PlayerSharedViewModel.REPEAT_ONE)
            }
            repeatMode == PlayerSharedViewModel.REPEAT_ONE -> {
                vm.setShuffleEnabled(false)
                vm.setRepeatMode(PlayerSharedViewModel.REPEAT_ALL)
            }
            else -> {
                vm.setShuffleEnabled(false)
                vm.setRepeatMode(PlayerSharedViewModel.REPEAT_OFF)
            }
        }
        updateMediaSessionCustomLayout()
        updateWidgetState(player.isPlaying)
    }

    fun updateMediaSessionCustomLayout() {
        val session = mediaSession ?: return
        val vm = viewModel

        val mode = currentNotificationPlaybackMode(vm)
        val modeButton = CommandButton.Builder()
            .setDisplayName("Playback Mode")
            .setSessionCommand(CMD_CYCLE_PLAYBACK_MODE)
            .setIconResId(notificationPlaybackModeIcon(mode))
            .setEnabled(true)
            .build()
            
        val favIcon = if (vm?.isCurrentSongFavorite?.value == true) R.drawable.ic_favorite else R.drawable.ic_favorite_border
        val favButton = CommandButton.Builder()
            .setDisplayName("Favorite")
            .setSessionCommand(CMD_TOGGLE_FAV)
            .setIconResId(favIcon)
            .setEnabled(true)
            .build()
            
        session.setCustomLayout(listOf(modeButton, favButton))
    }

    private val mediaSessionCallback = object : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                .add(Player.COMMAND_PLAY_PAUSE)
                .add(Player.COMMAND_SEEK_TO_NEXT)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .build()

            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(CMD_TOGGLE_LOOP)
                .add(CMD_CYCLE_PLAYBACK_MODE)
                .add(CMD_TOGGLE_FAV)
                .build()

            return MediaSession.ConnectionResult.accept(sessionCommands, playerCommands)
        }

        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                ACTION_TOGGLE_LOOP -> {
                    viewModel?.toggleLoopMode()
                    updateWidgetState(player.isPlaying)
                }
                ACTION_CYCLE_PLAYBACK_MODE -> {
                    cycleNotificationPlaybackMode()
                }
                ACTION_TOGGLE_FAV -> viewModel?.toggleFavorite()
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private fun getActionIntent(action: String, requestCode: Int): android.app.PendingIntent {
        val intent = Intent(this, AudioPlaybackService::class.java).apply { this.action = action }
        return android.app.PendingIntent.getService(
            this, requestCode, intent, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = android.app.NotificationChannel(
                "audio_playback_channel", "Audio Playback", android.app.NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Shows currently playing audio"
                setShowBadge(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                enableVibration(false)
                setSound(null, null)
            }
            val manager = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
            manager.createNotificationChannel(channel)
        }
    }




    private fun requestAudioFocus(): Boolean {
        if (!audioFocusEnabled) return true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val playbackAttrs = LegacyAudioAttributes.Builder()
                .setUsage(LegacyAudioAttributes.USAGE_MEDIA)
                .setContentType(LegacyAudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(playbackAttrs)
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(audioFocusChangeListener)
                .build()
            audioManager?.requestAudioFocus(audioFocusRequest!!) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            audioManager?.requestAudioFocus(audioFocusChangeListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager?.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager?.abandonAudioFocus(audioFocusChangeListener)
        }
    }

    private fun cancelCrossfade() {
        val animator = crossfadeAnimator
        crossfadeAnimator = null
        // ValueAnimator.cancel also invokes onAnimationEnd. Remove it before cancelling.
        animator?.removeAllListeners()
        animator?.cancel()
        isCrossfading = false
        crossfadeNextSongStarted = false
        player.volume = currentBaseVolume
        nextPlayer?.let { incoming ->
            incoming.pause()
            incoming.volume = 0f
            if (incoming.currentPosition > 0) incoming.seekTo(0L)
        }
    }

    private fun isIncomingReady(incoming: ExoPlayer): Boolean = PlaybackPolicy.canCrossfade(
        incomingReady = incoming.playbackState == Player.STATE_READY && incoming.playerError == null,
        bufferedDurationMs = (incoming.bufferedPosition - incoming.currentPosition).coerceAtLeast(0L),
        fadeDurationMs = crossfadeDurationMs.toLong(),
        remainingIncomingMs = if (incoming.duration > 0) incoming.duration - incoming.currentPosition else 0L
    )

    private fun startCrossfadeOut() {
        val incoming = nextPlayer ?: return
        if (isCrossfading || !playbackRequest.playWhenReady || !isIncomingReady(incoming)) return
        if (preparedNextSongId?.toString() != incoming.currentMediaItem?.mediaId) return
        val generation = playbackRequest.generation
        isCrossfading = true
        crossfadeNextSongStarted = true
        incoming.volume = 0f
        incoming.play()
        crossfadeAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = minOf(crossfadeDurationMs.toLong(), (player.duration - player.currentPosition).coerceAtLeast(1L))
            addUpdateListener { animator ->
                if (!playbackRequest.isCurrent(generation) || nextPlayer !== incoming ||
                    incoming.playbackState != Player.STATE_READY || incoming.playerError != null) {
                    cancelCrossfade()
                    return@addUpdateListener
                }
                val fraction = animator.animatedValue as Float
                player.volume = currentBaseVolume * (1f - fraction)
                incoming.volume = currentBaseVolume * fraction
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (playbackRequest.isCurrent(generation) && nextPlayer === incoming && isCrossfading) {
                        completeCrossfadeHandoff()
                    }
                }
            })
        }
        crossfadeAnimator?.start()
    }

    private fun completeCrossfadeHandoff() {
        val newPlayer = nextPlayer ?: return
        if (newPlayer.playbackState != Player.STATE_READY || newPlayer.playerError != null) {
            cancelCrossfade()
            return
        }
        val newProcessor = nextProcessor ?: return
        val newDspProcessor = nextDspProcessor ?: return
        val transitionedSongId = newPlayer.currentMediaItem?.mediaId
        crossfadeAnimator?.removeAllListeners()
        crossfadeAnimator?.cancel()
        crossfadeAnimator = null
        val oldPlayer = player
        oldPlayer.removeListener(mainPlayerListener)
        newPlayer.removeListener(nextPlayerListener)
        player = newPlayer
        mainProcessor = newProcessor
        mainDspProcessor = newDspProcessor
        nextPlayer = null
        nextProcessor = null
        nextDspProcessor = null
        isCrossfading = false
        crossfadeNextSongStarted = false
        adoptCurrentMediaItem()
        player.addListener(mainPlayerListener)
        mediaSession?.player = sessionPlayer(player)
        oldPlayer.stop()
        oldPlayer.release()
        initializeAudioEffectsSafe()
        viewModel?.let { vm ->
            val nextIndex = vm.songList.value.indexOfFirst { it.id.toString() == transitionedSongId }
            if (nextIndex >= 0) {
                vm.updateSongIndexOnly(nextIndex)
                vm.songList.value[nextIndex].let { song ->
                    originalSourceUri = song.videoId?.let { "innertube://$it".toUri() } ?: song.contentUri
                    currentSongName = song.title
                    setSongMetadataForSong(song)
                    notifyTelemetryWhenReady()
                }
            }
            vm.setPlaybackReady(true)
            vm.setIsPlaying(playbackRequest.playWhenReady)
        }
        updateBaseVolume()
        player.volume = currentBaseVolume
        viewModel?.setPlaybackActive(player.isPlaying)
        updateProgressTracking()
        preloadNextSongIntoQueue()
    }

    private fun adoptCurrentMediaItem() {
        playbackRequest.begin(player.playWhenReady)
        cancelSelectionWork()
        preparationGeneration += 1
        nextPreparationJob?.cancel()
        nextPreparationJob = null
        nextPreparationRetryJob?.cancel()
        nextPreparationRetryJob = null
        nextPreparationFailures = 0
        preparedNextSongId = null
        preparedForSongId = null
        pendingSeekPos = -1L
        recoveryNeeded = false
        currentSourceUri = player.currentMediaItem?.localConfiguration?.uri
        currentSourceCacheKey = player.currentMediaItem?.localConfiguration?.customCacheKey
        currentAlbumArt = null
        currentArtworkData = null
        widgetProgressGate.reset()
        lastPositionSaveMs = SystemClock.elapsedRealtime()
    }

    private fun handlePlaybackCompleted() {
        if (isCrossfading && crossfadeNextSongStarted) {
            val incoming = nextPlayer
            if (incoming?.playbackState == Player.STATE_READY && incoming.playerError == null) {
                completeCrossfadeHandoff()
                return
            }
            cancelCrossfade()
        }
        val generation = playbackRequest.generation
        viewModel?.let { vm ->
            vm.setCurrentPosition(0)
            handler.post {
                if (playbackRequest.isCurrent(generation) && playbackRequest.playWhenReady &&
                    player.playbackState == Player.STATE_ENDED) vm.playNextSong()
            }
        }
    }

    private fun cleanCache() {
        serviceScope.launch(Dispatchers.IO) {
            val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            cacheDir.listFiles()?.filter {
                it.isFile && (it.name.startsWith("8d") || it.name.startsWith("temp_")) && it.lastModified() < cutoff
            }?.forEach { it.delete() }
            File(cacheDir, "8d_input").listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
        }
    }

    private fun loadAudioPreferences() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        crossfadeDurationMs = (prefs.getFloat(KEY_CROSSFADE_DURATION, 0f) * 1000).toInt()
        audioFocusEnabled = prefs.getBoolean(KEY_AUDIO_FOCUS, true)
    }

    private fun setupPreferenceListener() {
        prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == "skip_silence_enabled") updateSkipSilence()
            if (DspPreferences.isDspKey(key)) {
                setDspConfig(DspPreferences.load(getSharedPreferences(PREFS_NAME, MODE_PRIVATE)))
            }
            if (KEY_CROSSFADE_DURATION == key || KEY_AUDIO_FOCUS == key) {
                loadAudioPreferences()
                if (KEY_CROSSFADE_DURATION == key) refreshNativeQueue()
            }
            if (key == "haptics_enabled") {
                viewModel?.hapticManager?.loadSettingsFromPrefs()
                refreshHapticsProcessing()
            }
            if (com.codetrio.spatialflow.ui.SettingsViewModel.KEY_VOLUME_NORMALIZATION_ENABLED == key || 
                com.codetrio.spatialflow.ui.SettingsViewModel.KEY_TARGET_LUFS == key) {
                updateBaseVolume()
            }
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).registerOnSharedPreferenceChangeListener(prefListener)
    }

    fun getPlayerInstance(): ExoPlayer = player

    inner class LocalBinder : Binder() {
        fun getService(): AudioPlaybackService = this@AudioPlaybackService
    }

    private fun createBalanceProcessor() = StereoBalanceProcessor { subBass, bass, mid, high ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            viewModel?.hapticManager?.processPcmHaptics(subBass, bass, mid, high)
        }
    }

    @OptIn(UnstableApi::class)
    private inner class CustomMediaNotificationProvider(context: Context) : 
        DefaultMediaNotificationProvider(context) {
        
        override fun addNotificationActions(
            mediaSession: MediaSession,
            mediaButtons: com.google.common.collect.ImmutableList<CommandButton>,
            notificationBuilder: androidx.core.app.NotificationCompat.Builder,
            actionFactory: androidx.media3.session.MediaNotification.ActionFactory
        ): IntArray {
            val isPlaying = playbackRequest.playWhenReady
            Log.d(TAG, "Notification update: isPlaying=$isPlaying, song=$currentSongName")
            
            // Explicitly set channel and properties to match Java example exactly
            notificationBuilder.setSmallIcon(R.drawable.ic_music_note)
            notificationBuilder.setContentTitle(currentSongName)
            notificationBuilder.setContentText(if (is8DEnabled) "🎧 8D Audio" else "Normal Playback")
            notificationBuilder.setSubText("SpatialFlow")
            notificationBuilder.setChannelId("audio_playback_channel")
            notificationBuilder.setOngoing(isPlaying)
            notificationBuilder.setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            notificationBuilder.setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PUBLIC)
            notificationBuilder.setOnlyAlertOnce(true)
            notificationBuilder.setShowWhen(false)
            notificationBuilder.setCategory(androidx.core.app.NotificationCompat.CATEGORY_TRANSPORT)
            
            currentAlbumArt?.let {
                notificationBuilder.setLargeIcon(it)
            }

            // Order: Mode | Prev | Play | Next | Fav
            notificationBuilder.clearActions()
            
            // 0: Playback mode cycle: Shuffle -> Loop One -> Loop
            val mode = currentNotificationPlaybackMode(viewModel)
            notificationBuilder.addAction(
                notificationPlaybackModeIcon(mode),
                "Mode",
                getActionIntent(ACTION_CYCLE_PLAYBACK_MODE, 10)
            )
            
            // 1: Previous
            notificationBuilder.addAction(android.R.drawable.ic_media_previous, "Previous", getActionIntent(ACTION_PREVIOUS, 11))
            
            // 2: Play/Pause
            notificationBuilder.addAction(
                if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, 
                if (isPlaying) "Pause" else "Play", 
                if (isPlaying) getActionIntent(ACTION_PAUSE, 12) else getActionIntent(ACTION_PLAY, 13)
            )
            
            // 3: Next
            notificationBuilder.addAction(android.R.drawable.ic_media_next, "Next", getActionIntent(ACTION_NEXT, 14))
            
            // 4: Favorite
            val favIcon = if (viewModel?.isCurrentSongFavorite?.value == true) R.drawable.ic_favorite else R.drawable.ic_favorite_border
            notificationBuilder.addAction(favIcon, "Favorite", getActionIntent(ACTION_TOGGLE_FAV, 15))
            
            // Compact view indices (Prev, Play, Next)
            val style = androidx.media3.session.MediaStyleNotificationHelper.MediaStyle(mediaSession)
                .setShowActionsInCompactView(1, 2, 3)
            notificationBuilder.setStyle(style)

            return intArrayOf(1, 2, 3)
        }
    }

    private fun updateBaseVolume() {
        normalizationJob?.cancel()
        val normalization = ++normalizationGeneration
        val prefs = getSharedPreferences(com.codetrio.spatialflow.ui.SettingsViewModel.PREFS_NAME, MODE_PRIVATE)
        val enabledKey = com.codetrio.spatialflow.ui.SettingsViewModel.KEY_VOLUME_NORMALIZATION_ENABLED
        val targetKey = com.codetrio.spatialflow.ui.SettingsViewModel.KEY_TARGET_LUFS
        currentBaseVolume = 1.0f
        applyCurrentBaseVolume()
        if (!prefs.getBoolean(enabledKey, false)) return
        val targetLufs = prefs.getFloat(targetKey, -14f)
        val song = viewModel?.currentSong?.value ?: return
        val generation = playbackRequest.generation
        song.lufs?.let {
            applyLufsGain(it, targetLufs)
            return
        }
        normalizationJob = serviceScope.launch {
            try {
                val measured = if (!song.videoId.isNullOrEmpty()) {
                    // Loudness metadata must not compete with initial audio buffering.
                    while (!canPrepareNext()) delay(500L)
                    val loudnessDb = kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                        withContext(Dispatchers.IO) { YouTubeMusic.getLoudnessDb(song.videoId!!).getOrNull() }
                    }
                    loudnessDb?.let { -14f + it }
                } else if (!song.path.isNullOrEmpty() && !song.path!!.startsWith("http")) {
                    withContext(Dispatchers.IO) {
                        com.codetrio.spatialflow.player.LoudnessAnalyzer.analyzeLufsFast(song.path)
                    }
                } else null
                ensureActive()
                if (normalization != normalizationGeneration || !playbackRequest.isCurrent(generation) ||
                    viewModel?.currentSong?.value?.id != song.id || !prefs.getBoolean(enabledKey, false) ||
                    prefs.getFloat(targetKey, -14f) != targetLufs) return@launch
                if (measured != null) song.lufs = measured
                applyLufsGain(measured ?: -10f, targetLufs)
                if (measured != null && song.videoId.isNullOrEmpty()) {
                    withContext(Dispatchers.IO) {
                        com.codetrio.spatialflow.data.db.MusicDatabase.getDatabase(applicationContext)
                            .playlistDao().updateSongLufs(song.id.toString(), measured)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Volume analysis unavailable", error)
            }
        }
    }

    private fun applyLufsGain(lufs: Float, targetLufs: Float) {
        val gain = com.codetrio.spatialflow.player.VolumeNormalizer.calculateGain(lufs, targetLufs)
        val linearVolume = com.codetrio.spatialflow.player.VolumeNormalizer.dbToLinear(gain)
        
        // ExoPlayer's volume property is a multiplier from 0.0 to 1.0. It cannot amplify > 100%.
        // If linearVolume > 1.0, it means the target LUFS is louder than the song's intrinsic loudness.
        currentBaseVolume = linearVolume.coerceIn(0.0f, 1.0f)
        
        if (linearVolume > 1.0f) {
            Log.w(TAG, "Volume Normalization: Requested gain ($gain dB) requires volume > 100% ($linearVolume). Clamped to 1.0. Target LUFS ($targetLufs) may be set too high.")
        } else {
            Log.d(TAG, "Applied Volume Normalization: lufs=$lufs, target=$targetLufs, gain=$gain, baseVol=$currentBaseVolume")
        }
        
        applyCurrentBaseVolume()
    }

    private fun applyCurrentBaseVolume() {
        if (!isCrossfading) {
            player.volume = currentBaseVolume
        }
    }
}
