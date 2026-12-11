package com.lumen.audio.viewmodel

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.os.SystemClock
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.lumen.audio.R
import com.lumen.audio.data.db.HistoryEventEntity
import com.lumen.audio.data.db.PlaylistDao
import com.lumen.audio.data.db.PlaylistEntity
import com.lumen.audio.data.innertube.AccountManager
import com.lumen.audio.data.innertube.InnerTubeClient
import com.lumen.audio.data.innertube.YouTubeMusic
import com.lumen.audio.data.innertube.path
import com.lumen.audio.data.innertube.toPlayableSong
import com.lumen.audio.model.SongItem
import com.lumen.audio.model.toPlaylistSongEntity
import com.lumen.audio.service.AudioPlaybackService
import com.lumen.audio.util.FavoritesManager
import com.lumen.audio.util.PlaybackStateManager
import com.lumen.audio.util.PlayerHapticManager
import com.lumen.audio.util.SongDownloader
import com.lumen.audio.util.LocalArtwork
import com.lumen.audio.util.LocalArtworkSource
import com.lumen.audio.viewmodel.lyrics.PlayerLyricsStateController
import com.google.gson.JsonElement
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale
import java.util.Random
import javax.inject.Inject
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

internal data class PlaybackRestoreSnapshot(
    val song: SongItem, val queue: List<SongItem>, val index: Int, val positionMs: Long
)

/**
 * Premium Kotlin-first ViewModel for Lumen.
 * Migrated from legacy Java/LiveData architecture to StateFlow + Coroutines.
 * Optimized for Material 3 Expressive and Media3 integration.
 */
@HiltViewModel
class PlayerSharedViewModel @Inject constructor(
    private val application: Application,
    private val playlistDao: PlaylistDao
) : AndroidViewModel(application) {
    
    // Retain the public alias used by callers; lifecycle clearing now cancels every child.
    val bgScope get() = viewModelScope
    private var playbackRestoreGeneration = 0L
    private var playbackRestoreJob: Job? = null
    private var pendingPlaybackStart = false
    private var relatedQueueJob: Job? = null

    fun cleanupBgScope() {
        bgScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    // Local custom playlists backing flow (OuterTune style)
    val localPlaylistsFlow = playlistDao.getAllPlaylists().stateIn(
        bgScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    // ========== PERSONAL LISTENING ANALYTICS & RECAP MODELS ==========

    data class TopSongStat(
        val songId: String,
        val title: String,
        val artist: String,
        val thumbnailUrl: String?,
        val count: Int
    )

    data class TopArtistStat(
        val artist: String,
        val count: Int,
        val thumbnailUrl: String?
    )

    data class ListeningRecap(
        val totalPlayCount: Int,
        val totalMinutes: Long,
        val topSongs: List<TopSongStat>,
        val topArtists: List<TopArtistStat>,
        val peakMood: String,
        val peakMoodDescription: String
    )

    // Room returns only bounded aggregate rows; collection and recap assembly run off Main.
    val listeningRecapFlow = combine(
        playlistDao.getHistoryTotals(), playlistDao.getTopHistorySongs(),
        playlistDao.getTopHistoryArtists(), playlistDao.getPeakListeningHour()
    ) { totals, songs, artists, peakHour ->
        if (totals.playCount == 0) return@combine null
        val (peakMood, description) = when (peakHour ?: 12) {
            in 5..11 -> "Morning Spark" to "You find your energy in morning melodies."
            in 12..16 -> "Afternoon Groove" to "Midday rhythms keep you focused and moving."
            in 17..21 -> "Evening Harmony" to "Winding down with perfect sunset soundtracks."
            else -> "Midnight Mystique" to "Late night is when your true music flow awakens."
        }
        ListeningRecap(
            totals.playCount, totals.durationMs / 60_000L,
            songs.map { TopSongStat(it.songId, it.title, it.artist, it.thumbnailUrl, it.count) },
            artists.map { TopArtistStat(it.artist, it.count, it.thumbnailUrl) },
            peakMood, description
        )
    }.flowOn(Dispatchers.Default).stateIn(bgScope, SharingStarted.WhileSubscribed(5000), null)

    val artistProfileMap = mutableStateMapOf<String, String>()

    fun resolveArtistProfileImage(artistName: String) {
        if (artistProfileMap.containsKey(artistName)) return
        bgScope.launch(Dispatchers.IO) {
            try {
                com.lumen.audio.data.innertube.ArtistPortraits.resolve(appContext, artistName)?.let { url ->
                    withContext(Dispatchers.Main) { artistProfileMap[artistName] = url }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.e("PlayerSharedViewModel", "Failed to fetch artist profile image for $artistName: ${e.message}")
            }
        }
    }

    private var trackHistoryJob: Job? = null
    private var historySongId: Long? = null
    private val historyPlaying = MutableStateFlow(false)

    /** UI play intent remains visible through buffering; history counts only audible playback. */
    fun setPlaybackActive(active: Boolean) { historyPlaying.value = active }

    private fun trackHistoryForSong(song: SongItem?) {
        // Metadata refreshes publish a new object for the same selection. Keep its listening row.
        if (song?.id == historySongId && trackHistoryJob?.isActive == true) return
        historySongId = song?.id
        val previous = trackHistoryJob
        previous?.cancel()
        trackHistoryJob = bgScope.launch(Dispatchers.IO) {
            // Finish the previous row before inserting another listening session.
            previous?.join()
            if (song == null) {
                com.lumen.audio.data.lastfm.LastFmRepository.getInstance(application).engine.onTrackStopped()
                return@launch
            }
            val prefs = appContext.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
            val lastFmEngine = com.lumen.audio.data.lastfm.LastFmRepository.getInstance(application).engine
            val lastFmTrackKey = song.videoId ?: song.id.toString()
            var lastFmStarted = false
            var lastFmReportedMs = 0L
            val accumulator = ListeningHistoryAccumulator()
            val startedAt = System.currentTimeMillis()
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            var insertedId: Long? = null

            fun reportLastFmDelta(nowMs: Long) {
                val totalPlayed = accumulator.totalElapsedMs(nowMs)
                val delta = (totalPlayed - lastFmReportedMs).coerceAtLeast(0L)
                if (delta > 0L) {
                    lastFmReportedMs = totalPlayed
                    lastFmEngine.onPlaybackTick(lastFmTrackKey, delta, song.duration)
                }
            }

            suspend fun flush(force: Boolean) {
                if (prefs.getBoolean("pause_history", false)) return
                val duration = accumulator.pendingDuration(SystemClock.elapsedRealtime(), force) ?: return
                // An insert may commit before cancellation is delivered. Keep its returned ID.
                withContext(NonCancellable) {
                    val id = insertedId
                    if (id == null) {
                        insertedId = playlistDao.insertHistoryEvent(HistoryEventEntity(
                            songId = song.videoId ?: song.id.toString(), title = song.title, artist = song.artist,
                            duration = duration, thumbnailUrl = song.thumbnailUrl ?: song.path,
                            timestamp = startedAt, hourOfDay = hour, isExplicit = song.isExplicit
                        ))
                    } else {
                        playlistDao.updateHistoryDuration(id, duration)
                    }
                    accumulator.markPersisted(duration)
                }
            }

            try {
                historyPlaying.collectLatest { playing ->
                    val now = SystemClock.elapsedRealtime()
                    accumulator.setPlaying(playing, now)
                    if (!playing) {
                        if (lastFmStarted) reportLastFmDelta(now)
                        flush(force = true)
                    } else {
                        if (!lastFmStarted) {
                            lastFmStarted = true
                            lastFmEngine.onTrackStarted(
                                trackKey = lastFmTrackKey,
                                title = song.title,
                                artist = song.artist,
                                album = "",
                                durationMs = song.duration
                            )
                        }
                        var tickCount = 0
                        while (true) {
                            delay(10_000L)
                            tickCount++
                            reportLastFmDelta(SystemClock.elapsedRealtime())
                            if (tickCount % 3 == 0) {
                                flush(force = false)
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e(TAG, "Unable to record listening history", error)
            } finally {
                val endNow = SystemClock.elapsedRealtime()
                accumulator.setPlaying(false, endNow)
                if (lastFmStarted) {
                    reportLastFmDelta(endNow)
                }
                // The final small DB write must survive song change or ViewModel cancellation.
                withContext(NonCancellable + Dispatchers.IO) {
                    try { flush(force = true) } catch (error: Exception) {
                        Log.e(TAG, "Unable to flush listening history", error)
                    }
                }
            }
        }
    }

    fun createLocalPlaylist(title: String) {
        bgScope.launch(Dispatchers.IO) {
            playlistDao.insertPlaylist(PlaylistEntity(title = title))
        }
    }

    fun deleteLocalPlaylist(playlistId: Long) {
        bgScope.launch(Dispatchers.IO) {
            val playlist = playlistDao.getPlaylistById(playlistId)
            if (playlist != null) {
                playlistDao.deletePlaylist(playlist)
                playlistDao.deleteAllSongsInPlaylist(playlistId)
            }
        }
    }

    fun addSongToLocalPlaylist(playlistId: Long, song: SongItem) {
        bgScope.launch(Dispatchers.IO) {
            val count = playlistDao.getSongCountForPlaylistSync(playlistId)
            val entity = song.toPlaylistSongEntity(playlistId, count)
            playlistDao.insertPlaylistSong(entity)
        }
    }

    fun removeSongFromLocalPlaylist(playlistId: Long, songId: String) {
        bgScope.launch(Dispatchers.IO) {
            playlistDao.deletePlaylistSong(playlistId, songId)
        }
    }

    fun getSongsForLocalPlaylist(playlistId: Long) = playlistDao.getSongsForPlaylist(playlistId)

    private val appContext: Context get() = application.applicationContext

    companion object {
        private const val TAG = "PlayerSharedViewModel"
        
        const val REPEAT_OFF = 0
        const val REPEAT_ALL = 1
        const val REPEAT_ONE = 2
    }

    private val shuffleRandom = Random()
    private var favoritesManager: FavoritesManager? = null
    @SuppressLint("StaticFieldLeak")
    var onRequestAudioServiceBind: (() -> Unit)? = null

    var audioService: AudioPlaybackService? = null
        set(value) {
            val queuedIndex = _currentSongIndex.value
            val queuedPosition = _currentPosition.value.toLong()
            val queuedBeforeBind = _songList.value.takeIf {
                value != null && pendingPlaybackStart && queuedIndex in it.indices
            }
            field = value
            _audioServiceState.value = value
            value?.setViewModel(this)
            
            if (value != null) {
                val activeMediaItem = value.player.currentMediaItem
                if (activeMediaItem != null) {
                    invalidatePlaybackRestore()
                    val activeSongId = activeMediaItem.mediaId.toLongOrNull()
                    if (activeSongId != null) {
                        val queueIndex = _songList.value.indexOfQueueEntry(activeSongId,
                            activeMediaItem.localConfiguration?.tag as? Int ?: _currentSongIndex.value)
                        val matchedSong = _songList.value.getOrNull(queueIndex) ?: findSongById(activeSongId)
                        if (matchedSong != null && _currentSong.value != matchedSong) {
                            Log.d(TAG, "Service is already playing song: ${matchedSong.title}. Restoring view model state.")
                            _currentSongIndex.value = queueIndex
                            _currentSong.value = matchedSong
                            _songUri.value = matchedSong.preparePlaybackUri()
                            _isPlaybackReady.value = true
                        }
                    }
                    if (queuedBeforeBind != null) {
                        pendingPlaybackStart = false
                        if (queuedBeforeBind[queuedIndex].id != activeSongId ||
                            queuedIndex != _currentSongIndex.value || value.pendingQueueIndex != null) {
                            playQueue(queuedBeforeBind, queuedIndex)
                        } else {
                            setSongList(queuedBeforeBind)
                            value.play()
                        }
                    }
                } else {
                    if (queuedBeforeBind != null) {
                        pendingPlaybackStart = true
                        if (_songList.value !== queuedBeforeBind || _currentSongIndex.value != queuedIndex) {
                            setSongList(queuedBeforeBind)
                            publishQueueSelection(queuedIndex, queuedPosition, ready = false)
                        }
                    }
                    prepareRestoredSelection(value)
                }
            }
        }

    fun restoreStateFrom(oldVm: PlayerSharedViewModel) {
        // A rotation can bind the replacement while the old VM is still waiting for storage.
        // Its empty state must not cancel the replacement's own restore or erase its result.
        if (oldVm._currentSong.value == null && oldVm.playbackRestoreJob?.isActive == true) return
        invalidatePlaybackRestore()
        pendingPlaybackStart = oldVm.pendingPlaybackStart
        Log.d(TAG, "Restoring UI state from old ViewModel instance to prevent memory leak and state wipe.")
        _songList.value = oldVm._songList.value
        setLocalSongs(oldVm.librarySourceSnapshot.value.songs)
        _currentSongIndex.value = oldVm._currentSongIndex.value
        _currentSong.value = oldVm._currentSong.value
        _songUri.value = oldVm._songUri.value
        _isPlaying.value = oldVm._isPlaying.value
        _currentPosition.value = oldVm._currentPosition.value
        _duration.value = oldVm._duration.value
        _isShuffleEnabled.value = oldVm._isShuffleEnabled.value
        _repeatMode.value = oldVm._repeatMode.value
        _isPlayerExpanded.value = oldVm._isPlayerExpanded.value
        _sleepTimerEndTime.value = oldVm._sleepTimerEndTime.value
        _sleepTimerMode.value = oldVm._sleepTimerMode.value
        lyricsController.setLyricsModeEnabled(oldVm.lyricsController.isLyricsModeEnabled.value)
        
        // Preserve any active sleep timer jobs
        this.sleepTimerJob = oldVm.sleepTimerJob
        
        // Ensure UI stays in sync with ExoPlayer if active
        _isPlaybackReady.value = oldVm._isPlaybackReady.value
    }
    var hapticManager: PlayerHapticManager? = null

    // ========== STATEFLOW DEFINITIONS ==========

    private val _songUri = MutableStateFlow<Uri?>(null)
    val songUri: StateFlow<Uri?> = _songUri.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _currentPosition = MutableStateFlow(0)
    val currentPosition: StateFlow<Int> = _currentPosition.asStateFlow()

    private val _duration = MutableStateFlow(0)
    val duration: StateFlow<Int> = _duration.asStateFlow()

    private val _isProcessing = MutableStateFlow(false)
    val isProcessing: StateFlow<Boolean> = _isProcessing.asStateFlow()

    private val _processingProgress = MutableStateFlow(0)
    val processingProgress: StateFlow<Int> = _processingProgress.asStateFlow()

    // Song Library Management
    private val _songList = MetadataState<List<SongItem>>(emptyList())
    val songList: StateFlow<List<SongItem>> = _songList.asStateFlow()
    internal val songListSnapshot = _songList.snapshots

    private val _isQueueExpanded = MutableStateFlow(false)
    val isQueueExpanded: StateFlow<Boolean> = _isQueueExpanded.asStateFlow()
    fun setQueueExpanded(expanded: Boolean) {
        _isQueueExpanded.value = expanded
    }

    private val _localSongs = MutableStateFlow<List<SongItem>>(emptyList())
    val localSongs: StateFlow<List<SongItem>> = _localSongs.asStateFlow()
    private val _librarySourceSnapshot = MutableStateFlow(LibrarySourceSnapshot(emptyList()))
    internal val librarySourceSnapshot: StateFlow<LibrarySourceSnapshot> = _librarySourceSnapshot.asStateFlow()

    // Dynamic blend color extracted from album art — drives the activity-level mini player background
    private val _miniPlayerBlendColor = MutableStateFlow(0)
    val miniPlayerBlendColor: StateFlow<Int> = _miniPlayerBlendColor.asStateFlow()

    private val _bottomNavTranslationY = MutableStateFlow(0f)
    val bottomNavTranslationY: StateFlow<Float> = _bottomNavTranslationY.asStateFlow()
    fun setBottomNavTranslationY(translation: Float) {
        _bottomNavTranslationY.value = translation
    }

    private val _bottomNavHeight = MutableStateFlow(0f)
    val bottomNavHeight: StateFlow<Float> = _bottomNavHeight.asStateFlow()
    fun setBottomNavHeight(height: Float) {
        _bottomNavHeight.value = height
    }

    private val _playerBackgroundColor = MutableStateFlow(0xFF0F0F0F.toInt())
    val playerBackgroundColor: StateFlow<Int> = _playerBackgroundColor.asStateFlow()

    private val _dynamicThemeSeed = MutableStateFlow<Int?>(null)
    val dynamicThemeSeed: StateFlow<Int?> = _dynamicThemeSeed.asStateFlow()

    private val _currentSongIndex = MutableStateFlow(-1)
    val currentSongIndex: StateFlow<Int> = _currentSongIndex.asStateFlow()

    private val _currentSong = MetadataState<SongItem?>(null)
    val currentSong: StateFlow<SongItem?> = _currentSong.asStateFlow()
    internal val currentSongSnapshot = _currentSong.snapshots

    private val _currentSongArtwork = MutableStateFlow<ByteArray?>(null)

    private val _shouldPromptEffects = MutableStateFlow(false)

    private val _effectsRefreshTrigger = MutableStateFlow(false)


    // Lyrics State (Delegated to Controller)
    val lyricsController = PlayerLyricsStateController(TAG)

    // Effects settings
    private val _is8DEnabled = MutableStateFlow(false)
    val is8DEnabled: StateFlow<Boolean> = _is8DEnabled.asStateFlow()

    private val _isBassEnabled = MutableStateFlow(false)
    val isBassEnabled: StateFlow<Boolean> = _isBassEnabled.asStateFlow()

    private val _isReverbEnabled = MutableStateFlow(false)
    val isReverbEnabled: StateFlow<Boolean> = _isReverbEnabled.asStateFlow()

    private val _reverbPreset = MutableStateFlow<Short>(0)
    val reverbPreset: StateFlow<Short> = _reverbPreset.asStateFlow()

    private val _speed8D = MutableStateFlow(0.2f)
    val speed8D: StateFlow<Float> = _speed8D.asStateFlow()

    private val _bassBoost = MutableStateFlow(0)
    val bassBoost: StateFlow<Int> = _bassBoost.asStateFlow()

    // 5-Band Equalizer
    private val _isEqualizerEnabled = MutableStateFlow(false)
    val isEqualizerEnabled: StateFlow<Boolean> = _isEqualizerEnabled.asStateFlow()

    private val _eqBand1 = MutableStateFlow(0) // 60Hz
    private val _eqBand2 = MutableStateFlow(0) // 230Hz
    private val _eqBand3 = MutableStateFlow(0) // 910Hz
    private val _eqBand4 = MutableStateFlow(0) // 3600Hz
    private val _eqBand5 = MutableStateFlow(0) // 14000Hz

    val eqBand1: StateFlow<Int> = _eqBand1.asStateFlow()
    val eqBand2: StateFlow<Int> = _eqBand2.asStateFlow()
    val eqBand3: StateFlow<Int> = _eqBand3.asStateFlow()
    val eqBand4: StateFlow<Int> = _eqBand4.asStateFlow()
    val eqBand5: StateFlow<Int> = _eqBand5.asStateFlow()

    // Loudness Enhancer
    private val _isLoudnessEnabled = MutableStateFlow(false)
    val isLoudnessEnabled: StateFlow<Boolean> = _isLoudnessEnabled.asStateFlow()

    private val _loudnessGain = MutableStateFlow(0) // 0-12 dB
    val loudnessGain: StateFlow<Int> = _loudnessGain.asStateFlow()

    // Balance (L/R)
    private val _balance = MutableStateFlow(0f) // -50.0 to +50.0
    val balance: StateFlow<Float> = _balance.asStateFlow()

    // Playback Speed
    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _isPitchMatched = MutableStateFlow(true)
    val isPitchMatched: StateFlow<Boolean> = _isPitchMatched.asStateFlow()

    // Shuffle & Repeat
    private val _isShuffleEnabled = MutableStateFlow(false)
    val isShuffleEnabled: StateFlow<Boolean> = _isShuffleEnabled.asStateFlow()

    private val _repeatMode = MutableStateFlow(REPEAT_OFF)
    val repeatMode: StateFlow<Int> = _repeatMode.asStateFlow()

    private val _favoriteSongIds = MutableStateFlow<Set<Long>>(emptySet())
    val favoriteSongIds: StateFlow<Set<Long>> = _favoriteSongIds.asStateFlow()

    // Favorites
    private val _isCurrentSongFavorite = MutableStateFlow(false)
    val isCurrentSongFavorite: StateFlow<Boolean> = _isCurrentSongFavorite.asStateFlow()

    private val _isCurrentSongDisliked = MutableStateFlow(false)
    val isCurrentSongDisliked: StateFlow<Boolean> = _isCurrentSongDisliked.asStateFlow()

    // Haptics
    private val _isHapticsEnabled = MutableStateFlow(appContext.getSharedPreferences("AppSettings", Context.MODE_PRIVATE).getBoolean("haptics_enabled", false))
    val isHapticsEnabled: StateFlow<Boolean> = _isHapticsEnabled.asStateFlow()

    // Service Reference
    private val _audioServiceState = MutableStateFlow<AudioPlaybackService?>(null)
    val audioServiceState: StateFlow<AudioPlaybackService?> = _audioServiceState.asStateFlow()

    private val _likesCount = MutableStateFlow("Like")
    val likesCount: StateFlow<String> = _likesCount.asStateFlow()
    val likesCountFlow get() = likesCount

    private val _showSignInDialog = MutableStateFlow(false)
    val showSignInDialog: StateFlow<Boolean> = _showSignInDialog.asStateFlow()

    private val _isPlayerExpanded = MutableStateFlow(false)
    val isPlayerExpanded: StateFlow<Boolean> = _isPlayerExpanded.asStateFlow()

    fun setPlayerExpanded(expanded: Boolean) {
        _isPlayerExpanded.value = expanded
    }

    private val _playerExpansionFraction = MutableStateFlow(0f)
    val playerExpansionFraction: StateFlow<Float> = _playerExpansionFraction.asStateFlow()

    fun setPlayerExpansionFraction(fraction: Float) {
        _playerExpansionFraction.value = fraction
    }

    private val _isPlaybackReady = MutableStateFlow(false)
    val isPlaybackReady: StateFlow<Boolean> = _isPlaybackReady.asStateFlow()

    fun setPlaybackReady(ready: Boolean) {
        _isPlaybackReady.value = ready
    }

    fun dismissSignInDialog() {
        _showSignInDialog.value = false
    }

    // ========== SLEEP TIMER SYSTEM ==========
    enum class SleepTimerMode {
        OFF,
        END_OF_SONG,
        END_OF_QUEUE,
        CUSTOM
    }

    private val _sleepTimerMode = MutableStateFlow(SleepTimerMode.OFF)
    val sleepTimerMode: StateFlow<SleepTimerMode> = _sleepTimerMode.asStateFlow()

    private val _sleepTimerEndTime = MutableStateFlow(0L)
    val sleepTimerEndTime: StateFlow<Long> = _sleepTimerEndTime.asStateFlow()

    private var sleepTimerJob: Job? = null

    fun setSleepTimerMode(mode: SleepTimerMode) {
        _sleepTimerMode.value = mode
        if (mode != SleepTimerMode.CUSTOM) {
            sleepTimerJob?.cancel()
            sleepTimerJob = null
            _sleepTimerEndTime.value = 0L
        }
    }

    fun startCustomSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        _sleepTimerMode.value = SleepTimerMode.CUSTOM
        val endTime = System.currentTimeMillis() + (minutes * 60 * 1000L)
        _sleepTimerEndTime.value = endTime

        sleepTimerJob = bgScope.launch(Dispatchers.Main) {
            while (System.currentTimeMillis() < endTime) {
                delay(1000.milliseconds)
            }
            if (_sleepTimerMode.value == SleepTimerMode.CUSTOM) {
                pauseAudio()
                setSleepTimerMode(SleepTimerMode.OFF)
            }
        }
    }

    fun cancelSleepTimer() {
        setSleepTimerMode(SleepTimerMode.OFF)
    }

    // Dynamic likes count tracking
    private var baseLikesCountInt = 0

    private fun parseLikesCount(likesStr: String): Int {
        var str = likesStr.uppercase().trim().replace(",", "").replace(".", "")
        // Bail early on known non-numeric YouTube strings
        if (str.isBlank() || str == "LIKE" || str == "LIKED" ||
            str.contains("NO LIKE") || str.contains("HIDDEN") ||
            !str.any(Char::isDigit)) return 0

        var multiplier = 1
        when {
            str.endsWith("B") -> { multiplier = 1_000_000_000; str = str.removeSuffix("B") }
            str.endsWith("M") -> { multiplier = 1_000_000;     str = str.removeSuffix("M") }
            str.endsWith("K") -> { multiplier = 1_000;         str = str.removeSuffix("K") }
        }
        return ((str.toDoubleOrNull() ?: return 0) * multiplier).toInt()
    }

    private fun formatLikesCount(count: Int): String {
        if (count <= 0) return "Like"
        if (count < 10_000) { // Under 10,000 likes, show the exact count with commas for interactive increment visibility (e.g. 1,234 -> 1,235)
            return String.format(Locale.US, "%,d", count)
        }
        if (count < 1_000_000) {
            val k = count / 1_000.0
            return String.format(Locale.US, "%.1fK", k).replace(".0K", "K")
        }
        val m = count / 1_000_000.0
        return String.format(Locale.US, "%.1fM", m).replace(".0M", "M")
    }

    private fun updateLikesCountDisplay(userLiked: Boolean) {
        if (baseLikesCountInt <= 0) {
            _likesCount.value = if (userLiked) "1" else "Like"
            return
        }
        val targetCount = if (userLiked) baseLikesCountInt + 1 else baseLikesCountInt
        _likesCount.value = formatLikesCount(targetCount)
    }

    private var engagementJob: Job? = null

    private fun fetchEngagementAndHistoryForSong(song: SongItem) {
        engagementJob?.cancel()
        baseLikesCountInt = 0
        _likesCount.value = "Like"
        if (song.videoId.isNullOrEmpty()) {
            return
        }
        val settings = appContext.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        if (settings.getBoolean("data_saver", false) || settings.getString("audio_quality", "High") == "Data Saver") return

        engagementJob = bgScope.launch(Dispatchers.IO) {
            try {
                // Audio resolution and its first buffer take priority over optional likes requests.
                isPlaybackReady.first { it }
                delay(3_000)
                if (currentSong.value?.id != song.id || !isPlaybackReady.value) return@launch
                // Initialize default state
                withContext(Dispatchers.Main) {
                    _likesCount.value = "Like"
                }
                baseLikesCountInt = 0

                // Fetch player info for likes count
                val playerResult = YouTubeMusic.player(song.videoId).getOrNull()

                // Fallback Chain for Real Likes Count
                var likesCountStr = playerResult?.likesCount
                var remoteLikeStatus: Boolean?

                // Always try nextYoutubeWeb endpoint (highly reliable for authenticated like status and guest likes)
                try {
                    val nextYoutubeWebJson = InnerTubeClient.nextYoutubeWeb(song.videoId)
                    remoteLikeStatus = parseLikeStatusFromNextResponse(nextYoutubeWebJson)
                    if (likesCountStr.isNullOrBlank()) {
                        likesCountStr = parseLikesFromNextResponse(nextYoutubeWebJson)
                        if (!likesCountStr.isNullOrBlank()) {
                            Log.d("LikesFix", "Count resolved from nextYoutubeWeb: $likesCountStr")
                        }
                    }
                    if (remoteLikeStatus != null) {
                        Log.d("LikesFix", "Remote like status resolved: $remoteLikeStatus")
                        withContext(Dispatchers.Main) {
                            favoritesManager?.setFavorite(song.id, remoteLikeStatus)
                            _isCurrentSongFavorite.value = remoteLikeStatus
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("LikesFix", "nextYoutubeWeb failed: ${e.message}")
                }

                // Fallback 2: Try nextAndroid endpoint (extremely reliable for mobile engagement/exact likes)
                if (likesCountStr.isNullOrBlank()) {
                    try {
                        val nextAndroidJson = InnerTubeClient.nextAndroid(song.videoId)
                        likesCountStr = parseLikesFromNextResponse(nextAndroidJson)
                        if (!likesCountStr.isNullOrBlank()) {
                            Log.d("LikesFix", "Count resolved from nextAndroid: $likesCountStr")
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("LikesFix", "nextAndroid failed: ${e.message}")
                    }
                }

                // Fallback 3: Try next web remix endpoint
                if (likesCountStr.isNullOrBlank()) {
                    try {
                        val nextJson = InnerTubeClient.next(song.videoId)
                        likesCountStr = parseLikesFromNextResponse(nextJson)
                        if (!likesCountStr.isNullOrBlank()) {
                            Log.d("LikesFix", "Count resolved from next(WEB_REMIX): $likesCountStr")
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("LikesFix", "next(WEB_REMIX) failed: ${e.message}")
                    }
                }

                if (likesCountStr.isNullOrBlank()) {
                    Log.e("LikesFix", "All tiers failed — no likes count found for videoId=${song.videoId}")
                }

                likesCountStr?.let { count ->
                    baseLikesCountInt = parseLikesCount(count)
                    // Post to Main thread safely to update display Flow
                    withContext(Dispatchers.Main) {
                        updateLikesCountDisplay(_isCurrentSongFavorite.value)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to report playback start or fetch engagement: ${e.message}")
            }
        }
    }

    private fun parseLikeStatusFromNextResponse(json: JsonElement): Boolean? {
        if (json.isJsonObject) {
            val obj = json.asJsonObject
            
            // ── CHECK 0b (NEW): segmentedLikeDislikeButtonViewModel ─────────────
            // Newer ViewComponent-based layout (YouTube 2025+)
            if (obj.has("segmentedLikeDislikeButtonViewModel")) {
                val vm = obj.getAsJsonObject("segmentedLikeDislikeButtonViewModel")
                val lbvm = vm.get("likeButtonViewModel")
                if (lbvm != null && lbvm.isJsonObject) {
                    val lbvmObj = lbvm.asJsonObject
                    // Check for nested toggleButtonViewModel configurations
                    lbvmObj.path("toggleButtonViewModel.toggleButtonViewModel.isToggled")?.asBoolean?.let { return it }
                    lbvmObj.path("toggleButtonViewModel.isToggled")?.asBoolean?.let { return it }
                }
            }

            if (obj.has("likeButtonViewModel")) {
                val lbvmObj = obj.getAsJsonObject("likeButtonViewModel")
                lbvmObj.path("toggleButtonViewModel.toggleButtonViewModel.isToggled")?.asBoolean?.let { return it }
                lbvmObj.path("toggleButtonViewModel.isToggled")?.asBoolean?.let { return it }
            }

            // Check for segmentedLikeDislikeButtonRenderer
            if (obj.has("segmentedLikeDislikeButtonRenderer")) {
                val seg = obj.getAsJsonObject("segmentedLikeDislikeButtonRenderer")
                val likeButtonEl = seg.get("likeButton")
                if (likeButtonEl != null && likeButtonEl.isJsonObject) {
                    val inner = likeButtonEl.asJsonObject
                    if (inner.has("toggleButtonRenderer")) {
                        val tbr = inner.getAsJsonObject("toggleButtonRenderer")
                        return tbr.get("isToggled")?.asBoolean ?: false
                    }
                    if (inner.has("likeButtonRenderer")) {
                        val lbr = inner.getAsJsonObject("likeButtonRenderer")
                        val status = lbr.get("likeStatus")?.asString
                        if (status != null) {
                            return status == "LIKE"
                        }
                    }
                }
            }
            
            // Check for toggleButtonRenderer representing LIKE icon
            if (obj.has("toggleButtonRenderer")) {
                val toggleRenderer = obj.getAsJsonObject("toggleButtonRenderer")
                val iconType = toggleRenderer.path("defaultIcon.iconType")?.asString 
                    ?: toggleRenderer.path("defaultIcon.icon.iconType")?.asString
                val isLikeButton = iconType == "LIKE" || iconType?.contains("THUMB", ignoreCase = true) == true || iconType?.contains("FAVORITE", ignoreCase = true) == true
                
                if (isLikeButton) {
                    return toggleRenderer.get("isToggled")?.asBoolean ?: false
                }
            }

            if (obj.has("likeButtonRenderer")) {
                val lbr = obj.getAsJsonObject("likeButtonRenderer")
                val status = lbr.get("likeStatus")?.asString
                if (status != null) {
                    return status == "LIKE"
                }
            }
            
            for (entry in obj.entrySet()) {
                val result = parseLikeStatusFromNextResponse(entry.value)
                if (result != null) return result
            }
        } else if (json.isJsonArray) {
            val arr = json.asJsonArray
            for (element in arr) {
                val result = parseLikeStatusFromNextResponse(element)
                if (result != null) return result
            }
        }
        return null
    }

    private fun parseLikesFromNextResponse(json: JsonElement): String? {
        if (json.isJsonObject) {
            val obj = json.asJsonObject

            // ── CHECK 0 (NEW): segmentedLikeDislikeButtonRenderer ──────────────
            // Current YouTube /next response format (2024-2025)
            if (obj.has("segmentedLikeDislikeButtonRenderer")) {
                val seg = obj.getAsJsonObject("segmentedLikeDislikeButtonRenderer")
                // Path: likeButton -> likeButtonRenderer -> likeCount / likesCount
                val likeButtonEl = seg.get("likeButton")
                if (likeButtonEl != null && likeButtonEl.isJsonObject) {
                    val inner = likeButtonEl.asJsonObject
                    if (inner.has("likeButtonRenderer")) {
                        val lbr = inner.getAsJsonObject("likeButtonRenderer")
                        val el = lbr.get("likeCount") ?: lbr.get("likesCount")
                        if (el != null && el.isJsonPrimitive) {
                            val s = el.asString
                            if (s.isNotBlank()) return s
                        }
                    }
                }
            }

            // ── CHECK 0b (NEW): segmentedLikeDislikeButtonViewModel ─────────────
            // Newer ViewComponent-based layout (YouTube 2025+)
            if (obj.has("segmentedLikeDislikeButtonViewModel")) {
                val vm = obj.getAsJsonObject("segmentedLikeDislikeButtonViewModel")
                // likeButtonViewModel -> likeCountEntity -> likeCountIfLiked / likeCountIfIndifferent
                val lbvm = vm.get("likeButtonViewModel")
                if (lbvm != null && lbvm.isJsonObject) {
                    val lbvmObj = lbvm.asJsonObject
                    // toggledText holds the "liked" count string
                    lbvmObj.path("toggleButtonViewModel.toggledText.styleText.style1.text.content")
                        ?.asString?.let { if (it.isNotBlank() && it.any(Char::isDigit)) return it }
                    // defaultText holds the unliked count string
                    lbvmObj.path("toggleButtonViewModel.defaultText.styleText.style1.text.content")
                        ?.asString?.let { if (it.isNotBlank() && it.any(Char::isDigit)) return it }
                }
            }
            
            // Check for factoidRenderer representing likes (Highly reliable standard YouTube engagement panel)
            if (obj.has("factoidRenderer")) {
                val factoid = obj.getAsJsonObject("factoidRenderer")
                val label = factoid.path("label.runs.0.text")?.asString 
                    ?: factoid.path("label.simpleText")?.asString
                val isLikesFactoid = label?.contains("like", ignoreCase = true) == true
                if (isLikesFactoid) {
                    factoid.path("value.simpleText")?.asString?.let { if (it.isNotBlank()) return it }
                    factoid.path("value.runs.0.text")?.asString?.let { if (it.isNotBlank()) return it }
                }
            }

            // Check for likeButtonRenderer
            if (obj.has("likeButtonRenderer")) {
                val likeRenderer = obj.getAsJsonObject("likeButtonRenderer")
                
                val likesCountEl = likeRenderer.get("likesCount") ?: likeRenderer.get("likeCount")
                if (likesCountEl != null) {
                    if (likesCountEl.isJsonPrimitive) {
                        val str = likesCountEl.asString
                        if (str.isNotBlank()) return str
                    } else if (likesCountEl.isJsonObject) {
                        val countObj = likesCountEl.asJsonObject
                        countObj.get("simpleText")?.asString?.let { if (it.isNotBlank()) return it }
                        countObj.getAsJsonArray("runs")?.firstOrNull()?.asJsonObject?.get("text")?.asString?.let {
                            if (it.isNotBlank()) return it
                        }
                    }
                }
                
                val likesText = likeRenderer.getAsJsonObject("likesCountText") ?: likeRenderer.getAsJsonObject("likeCountText")
                if (likesText != null) {
                    likesText.get("simpleText")?.asString?.let { if (it.isNotBlank()) return it }
                    likesText.getAsJsonArray("runs")?.firstOrNull()?.asJsonObject?.get("text")?.asString?.let {
                        if (it.isNotBlank()) return it
                    }
                }
            }
            
            // Check for toggleButtonRenderer representing LIKE icon
            if (obj.has("toggleButtonRenderer")) {
                val toggleRenderer = obj.getAsJsonObject("toggleButtonRenderer")
                val iconType = toggleRenderer.path("defaultIcon.iconType")?.asString 
                    ?: toggleRenderer.path("defaultIcon.icon.iconType")?.asString
                val isLikeButton = iconType == "LIKE" || iconType?.contains("THUMB", ignoreCase = true) == true || iconType?.contains("FAVORITE", ignoreCase = true) == true
                
                if (isLikeButton) {
                    toggleRenderer.path("defaultText.simpleText")?.asString?.let { if (it.isNotBlank()) return it }
                    toggleRenderer.path("defaultText.runs.0.text")?.asString?.let { if (it.isNotBlank()) return it }
                    toggleRenderer.path("toggledText.simpleText")?.asString?.let { if (it.isNotBlank()) return it }
                    toggleRenderer.path("toggledText.runs.0.text")?.asString?.let { if (it.isNotBlank()) return it }
                }
            }
            
            // Recurse down object entries
            for (entry in obj.entrySet()) {
                val result = parseLikesFromNextResponse(entry.value)
                if (result != null) return result
            }
        } else if (json.isJsonArray) {
            val arr = json.asJsonArray
            for (element in arr) {
                val result = parseLikesFromNextResponse(element)
                if (result != null) return result
            }
        }
        return null
    }

    private val _isCurrentSongDownloaded = MutableStateFlow(false)
    val isCurrentSongDownloaded: StateFlow<Boolean> = _isCurrentSongDownloaded.asStateFlow()

    private val _currentSongDownloadProgress = MutableStateFlow<Int?>(null)
    val currentSongDownloadProgress: StateFlow<Int?> = _currentSongDownloadProgress.asStateFlow()

    // ========== INITIALIZATION ==========

    init {
        initFavorites(appContext)
        loadLastPlaybackState()
        bgScope.launch(Dispatchers.Main) {
            currentSong.collectLatest { song ->
                engagementJob?.cancel()
                _likesCount.value = "Like"
                _isCurrentSongDisliked.value = false
                _currentSongArtwork.value = null
                trackHistoryForSong(song)
                if (song != null) {
                    fetchEngagementAndHistoryForSong(song)
                    // Load embedded artwork bytes for legacy notification/artwork references
                    val embedded = (song.getArtworkModel() as? LocalArtworkSource)?.let {
                        LocalArtwork.embeddedPicture(appContext, it)
                    }
                    _currentSongArtwork.value = embedded
                    
                    val colors = extractColorsFromArtwork(song, embedded)
                    _miniPlayerBlendColor.value = colors.first
                    _playerBackgroundColor.value = colors.second
                    _dynamicThemeSeed.value = colors.third.takeIf { it != 0 }

                } else {
                    _currentSongArtwork.value = null
                    _miniPlayerBlendColor.value = 0
                    _playerBackgroundColor.value = 0xFF0F0F0F.toInt()
                    _dynamicThemeSeed.value = null
                }
            }
        }

        observeDownloadProgress()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun observeDownloadProgress() {
        bgScope.launch(Dispatchers.IO) {
            currentSong.map { it?.videoId to it }.distinctUntilChanged { old, new ->
                old.first == new.first && old.second?.id == new.second?.id
            }.flatMapLatest { (_, song) ->
                val videoId = song?.videoId
                when {
                    song == null -> flowOf(false to null)
                    videoId.isNullOrEmpty() -> flowOf(true to null)
                    else -> SongDownloader.downloadProgress.map { it[videoId] }
                        .distinctUntilChanged().map { progress ->
                            if (progress != null) false to progress
                            else SongDownloader.isSongDownloaded(appContext, song) to null
                        }
                }
            }.collect { (downloaded, progress) ->
                _isCurrentSongDownloaded.value = downloaded
                _currentSongDownloadProgress.value = progress
            }
        }
    }

    private suspend fun extractColorsFromArtwork(song: SongItem, embeddedArtwork: ByteArray?): Triple<Int, Int, Int> {
        val artworkSource = embeddedArtwork ?: song.getArtworkModel()
        
        val request = ImageRequest.Builder(appContext)
            .data(artworkSource)
            .allowHardware(false) // Hardware Bitmaps are not allowed for Palette extraction!
            .size(256)
            .build()
            
        return withContext(Dispatchers.IO) {
            var bitmap: Bitmap? = null
            try {
                val result = appContext.imageLoader.execute(request)
                if (result is SuccessResult) {
                    bitmap = (result.drawable as? BitmapDrawable)?.bitmap
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Coil failed to load album art for palette: ${e.message}")
            }

            if (bitmap != null) {
                try {
                    val palette = Palette.from(bitmap)
                        .maximumColorCount(24) // More swatches for richer seed selection
                        .generate()
                    
                    // 1. Extract palette swatches and pick the most chromatic + relevant accent
                    val allSwatches = palette.swatches
                    val totalPopulation = allSwatches.sumOf { it.population }.coerceAtLeast(1)
                    val candidateSwatches = listOfNotNull(
                        palette.vibrantSwatch,
                        palette.darkVibrantSwatch,
                        palette.lightVibrantSwatch,
                        palette.mutedSwatch,
                        palette.darkMutedSwatch,
                        palette.lightMutedSwatch,
                        palette.dominantSwatch
                    )
                    val bestAccentSwatch = candidateSwatches.maxByOrNull { swatch ->
                        val sat = swatch.hsl[1]
                        val pop = swatch.population.toFloat() / totalPopulation.toFloat()
                        sat * (0.25f + pop)
                    }
                    val accentColor = bestAccentSwatch?.rgb
                        ?: palette.getVibrantColor(palette.getDominantColor(0xFF8338EC.toInt()))

                    // 2. Extract the dominant color as background seed
                    val baseBgColor = palette.getDominantColor(0xFF0F0F0F.toInt())
                    
                    // 3. Pick the best seed for theme generation (prefer vibrant, fall back to accent)
                    val themeSeed = (palette.vibrantSwatch?.rgb
                        ?: palette.lightVibrantSwatch?.rgb
                        ?: palette.darkVibrantSwatch?.rgb
                        ?: bestAccentSwatch?.rgb
                        ?: palette.dominantSwatch?.rgb
                        ?: accentColor)
                    
                    // Convert both to HSL for precise visual enhancements
                    val accentHsl = FloatArray(3)
                    val bgHsl = FloatArray(3)
                    ColorUtils.colorToHSL(accentColor, accentHsl)
                    ColorUtils.colorToHSL(baseBgColor, bgHsl)
                    
                    // Detect monochrome only when palette is truly near-grayscale.
                    val maxChannelDelta = maxOf(
                        abs(Color.red(baseBgColor) - Color.green(baseBgColor)),
                        abs(Color.green(baseBgColor) - Color.blue(baseBgColor)),
                        abs(Color.blue(baseBgColor) - Color.red(baseBgColor))
                    ) / 255f
                    val colorfulPopulation = allSwatches
                        .filter { it.hsl[1] >= 0.16f }
                        .sumOf { it.population }
                    val colorfulRatio = colorfulPopulation.toFloat() / totalPopulation.toFloat()
                    val isMonochromatic = (
                        colorfulRatio < 0.08f &&
                            bgHsl[1] < 0.14f &&
                            accentHsl[1] < 0.18f &&
                            maxChannelDelta < 0.09f
                        ) || (bgHsl[1] < 0.06f && accentHsl[1] < 0.08f)
                    
                    val finalAccent = if (isMonochromatic) {
                        // For grayscale/monochromatic art, apply a matching pure white accent color (saturation = 0)
                        accentHsl[0] = 0f
                        accentHsl[1] = 0f
                        accentHsl[2] = 1f
                        ColorUtils.HSLToColor(accentHsl)
                    } else {
                        // For colorful art, boost the saturation and lightness of the extracted accent color so it pops
                        if (accentHsl[2] < 0.60f) {
                            accentHsl[2] = 0.65f // Elevate brightness for crisp contrast
                        }
                        if (accentHsl[1] < 0.30f) {
                            accentHsl[1] = 0.60f // Inject beautiful saturation to keep it vibrant
                        }
                        ColorUtils.HSLToColor(accentHsl)
                    }
                    
                    val finalBg = if (isMonochromatic) {
                        // For grayscale/monochromatic art, apply a pure neutral gray/charcoal background seed (saturation = 0)
                        bgHsl[0] = 0f
                        bgHsl[1] = 0f
                        bgHsl[2] = 0.30f
                        ColorUtils.HSLToColor(bgHsl)
                    } else {
                        // For colorful art, avoid muddy hue from near-gray dominant colors:
                        // if dominant saturation is low, borrow hue from accent and keep saturation tasteful.
                        if (bgHsl[1] < 0.16f) {
                            bgHsl[0] = accentHsl[0]
                            bgHsl[1] = (accentHsl[1] * 0.36f).coerceIn(0.18f, 0.40f)
                        } else {
                            bgHsl[1] = bgHsl[1].coerceIn(0.18f, 0.60f)
                        }
                        bgHsl[2] = bgHsl[2].coerceIn(0.22f, 0.48f)
                        ColorUtils.HSLToColor(bgHsl)
                    }

                    // Boost theme seed saturation for richer M3 palette generation
                    val seedHsl = FloatArray(3)
                    ColorUtils.colorToHSL(themeSeed, seedHsl)
                    if (!isMonochromatic && seedHsl[1] < 0.35f) {
                        seedHsl[1] = 0.50f
                    }
                    if (!isMonochromatic && seedHsl[2] < 0.30f) {
                        seedHsl[2] = 0.45f
                    }
                    val finalSeed = if (isMonochromatic) {
                        0xFF6750A4.toInt() // Fallback to M3 purple for grayscale art
                    } else {
                        ColorUtils.HSLToColor(seedHsl)
                    }
                    
                    return@withContext Triple(finalAccent, finalBg, finalSeed)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to generate Palette from bitmap: ${e.message}")
                }
            }

            // Sleek fallback colors (vibrant neon violet and elegant deep charcoal; 0 seed signals fallback to system palette)
            Triple(0xFF8338EC.toInt(), 0xFF0A0B0E.toInt(), 0)
        }
    }

    fun initFavorites(context: Context) {
        if (favoritesManager == null) {
            favoritesManager = FavoritesManager(context)
            refreshFavorites()
        }
    }

    fun refreshFavorites() {
        val ids = favoritesManager?.favoriteIds?.mapNotNull { it.toLongOrNull() }?.toSet() ?: emptySet()
        _favoriteSongIds.value = ids
        _currentSong.value?.let { song ->
            val isFav = ids.contains(song.id)
            _isCurrentSongFavorite.value = isFav
            updateLikesCountDisplay(isFav)
        }
    }

    /**
     * Prime the player with its last persisted memory.
     */
    fun loadLastPlaybackState() {
        restorePlaybackState {
            val song = PlaybackStateManager.getLastSong(appContext) ?: return@restorePlaybackState null
            PlaybackRestoreSnapshot(song, PlaybackStateManager.getLastQueue(appContext),
                PlaybackStateManager.getLastIndex(appContext), PlaybackStateManager.getLastPosition(appContext))
        }
    }

    /** The delayed disk snapshot belongs only to the selection present when restoration began. */
    internal fun restorePlaybackState(read: suspend () -> PlaybackRestoreSnapshot?): Job {
        invalidatePlaybackRestore()
        val request = playbackRestoreGeneration
        return bgScope.launch(Dispatchers.IO) {
            val saved = read() ?: return@launch
            withContext(Dispatchers.Main) {
                if (request != playbackRestoreGeneration || _currentSong.value != null ||
                    audioService?.player?.currentMediaItem != null) return@withContext
                val lastSong = saved.song
                val queue = saved.queue.takeIf { songs -> songs.any { it.id == lastSong.id } } ?: listOf(lastSong)
                val index = queue.indexOfQueueEntry(lastSong.id, saved.index)
                _songList.value = queue.toMutableList().apply { this[index] = lastSong }
                _currentSongIndex.value = index
                _currentSong.value = lastSong
                _duration.value = lastSong.duration.toInt()
                _currentPosition.value = saved.positionMs.coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                _songUri.value = lastSong.preparePlaybackUri()
                // Binding can finish before storage. Both completion orders must prepare once.
                audioService?.let(::prepareRestoredSelection)
            }
        }.also { playbackRestoreJob = it }
    }

    private fun invalidatePlaybackRestore() {
        playbackRestoreGeneration += 1L
        playbackRestoreJob?.cancel()
        playbackRestoreJob = null
    }

    private fun prepareRestoredSelection(service: AudioPlaybackService) {
        if (service.player.currentMediaItem != null) return
        val song = _currentSong.value ?: return
        val uri = _songUri.value ?: return
        if (service.getCurrentSourceUri() == uri) return
        Log.d(TAG, "Preparing retained selection: ${song.title} at pos ${_currentPosition.value}")
        if (pendingPlaybackStart) service.loadAndPlay(uri, _currentPosition.value.toLong())
        else service.loadAudio(uri, _currentPosition.value.toLong())
        pendingPlaybackStart = false
    }

    fun savePlaybackState() {
        val song = _currentSong.value ?: return
        val queue = _songList.value
        val idx = _currentSongIndex.value
        val pos = _currentPosition.value

        PlaybackStateManager.saveState(
            appContext,
            song,
            pos.toLong(),
            queue,
            idx
        )
    }

    // ========== SERVICE & MANAGERS ==========


    val isProcessingFlow get() = isProcessing
    val processingProgressFlow get() = processingProgress
    val isEqualizerEnabledFlow get() = isEqualizerEnabled
    val isBassEnabledFlow get() = isBassEnabled
    val isReverbEnabledFlow get() = isReverbEnabled
    val isLoudnessEnabledFlow get() = isLoudnessEnabled
    val is8DEnabledFlow get() = is8DEnabled
    val bassBoostFlow get() = bassBoost
    val reverbPresetFlow get() = reverbPreset
    val loudnessGainFlow get() = loudnessGain
    val balanceFlow get() = balance
    val playbackSpeedFlow get() = playbackSpeed
    val isPitchMatchedFlow get() = isPitchMatched
    val eqBand1Flow get() = eqBand1
    val eqBand2Flow get() = eqBand2
    val eqBand3Flow get() = eqBand3
    val eqBand4Flow get() = eqBand4
    val eqBand5Flow get() = eqBand5
    val songListFlow get() = songList
    val currentSongIndexFlow get() = currentSongIndex
    val isCurrentSongFavoriteFlow get() = isCurrentSongFavorite
    
    // Lyrics delegated flows
    val syncedLyrics get() = lyricsController.syncedLyrics
    val plainLyrics get() = lyricsController.plainLyrics
    val isLyricsLoading get() = lyricsController.isLoading
    val lyricsError get() = lyricsController.error
    val isLyricsModeEnabled get() = lyricsController.isLyricsModeEnabled
    val providerResults get() = lyricsController.providerResults
    val selectedProvider get() = lyricsController.selectedProvider

    // ========== PLAYBACK CONTROLS ==========

    fun playAudio() {
        if (audioService == null && _currentSong.value != null) {
            pendingPlaybackStart = true
            onRequestAudioServiceBind?.invoke()
        }
        audioService?.play()
        PlayerHapticManager.triggerInteractionHaptic(appContext, "haptic_play_pause")
    }
    fun pauseAudio() {
        pendingPlaybackStart = false
        audioService?.pause()
        PlayerHapticManager.triggerInteractionHaptic(appContext, "haptic_play_pause")
    }
    fun seekTo(position: Int) {
        relatedQueueJob?.cancel()
        audioService?.seekTo(position)
    }
    fun toggleFavorite(songId: Long) = toggleFavorite()

    fun toggleFavorite() {
        val song = _currentSong.value ?: return
        val manager = favoritesManager ?: return

        // Guard guest likes: Prompts premium Sign In Dialog
        if (!AccountManager.isLoggedIn(appContext)) {
            _showSignInDialog.value = true
            return
        }

        val newState = !manager.isFavorite(song.id)
        manager.setFavorite(song.id, newState)
        _isCurrentSongFavorite.value = newState
        updateLikesCountDisplay(newState)
        PlayerHapticManager.triggerInteractionHaptic(appContext, "haptic_favorite")

        // If we liked it, we cannot have it disliked
        if (newState) {
            _isCurrentSongDisliked.value = false
        }

        audioService?.updateWidgetState(_isPlaying.value)
        com.lumen.audio.data.lastfm.LastFmRepository.getInstance(application)
            .engine.onTrackLovedChanged(song.title, song.artist, newState)

        if (newState && !song.videoId.isNullOrEmpty() &&
            com.lumen.audio.service.PlaybackQolPreferences(appContext).autoDownloadFavorites
        ) {
            com.lumen.audio.util.SongDownloader.downloadSong(appContext, song)
        }

        // Sync like status to YouTube Music in the background
        if (!song.videoId.isNullOrEmpty()) {
            bgScope.launch(Dispatchers.IO) {
                try {
                    val status = if (newState) {
                        YouTubeMusic.LikeStatus.LIKE
                    } else {
                        YouTubeMusic.LikeStatus.INDIFFERENT
                    }
                    val result = YouTubeMusic.updateLikeStatus(song.videoId!!, status)
                    Log.d(TAG, "Synced like status to YouTube Music for ${song.title}: success=${result.getOrDefault(false)}")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to sync like to YouTube Music: ${e.message}")
                }
            }
        }
    }

    fun toggleDislike() {
        val song = _currentSong.value ?: return
        
        // Guard guest dislikes: Prompts premium Sign In Dialog
        if (!AccountManager.isLoggedIn(appContext)) {
            _showSignInDialog.value = true
            return
        }

        val newState = !_isCurrentSongDisliked.value
        _isCurrentSongDisliked.value = newState

        // If we are now disliking, we cannot have it liked
        if (newState && _isCurrentSongFavorite.value) {
            val manager = favoritesManager
            if (manager != null) {
                manager.setFavorite(song.id, false)
                _isCurrentSongFavorite.value = false
                updateLikesCountDisplay(false)
            }
        }

        audioService?.updateWidgetState(_isPlaying.value)

        // Sync dislike status to YouTube Music in the background
        if (!song.videoId.isNullOrEmpty()) {
            bgScope.launch(Dispatchers.IO) {
                try {
                    val status = if (newState) {
                        YouTubeMusic.LikeStatus.DISLIKE
                    } else {
                        YouTubeMusic.LikeStatus.INDIFFERENT
                    }
                    val result = YouTubeMusic.updateLikeStatus(song.videoId!!, status)
                    Log.d(TAG, "Synced dislike status to YouTube Music for ${song.title}: success=${result.getOrDefault(false)}")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to sync dislike to YouTube Music: ${e.message}")
                }
            }
        }
    }

    fun toggleLoopMode() {
        val nextMode = when (_repeatMode.value) {
            REPEAT_OFF -> REPEAT_ALL
            REPEAT_ALL -> REPEAT_ONE
            else -> REPEAT_OFF
        }
        _repeatMode.value = nextMode
    }

    fun setRepeatMode(mode: Int) {
        val normalizedMode = when (mode) {
            REPEAT_OFF, REPEAT_ALL, REPEAT_ONE -> mode
            else -> REPEAT_OFF
        }
        if (_repeatMode.value != normalizedMode) {
            _repeatMode.value = normalizedMode
        }
    }

    fun updateSongIndexOnly(index: Int) {
        invalidatePlaybackRestore()
        _currentSongIndex.value = index
        if (index in _songList.value.indices) {
            val song = _songList.value[index]
            if (_currentSong.value?.id != song.id) {
                lyricsController.clearForSongChange(song)
            }
            _currentSong.value = song
            _songUri.value = song.preparePlaybackUri()
            _currentPosition.value = audioService?.player?.currentPosition?.toInt()?.coerceAtLeast(0) ?: 0
            savePlaybackState()
        }
    }
    fun postIsProcessing(processing: Boolean) {
        _isProcessing.value = processing
    }

    fun triggerEffectsRefresh() {
        _effectsRefreshTrigger.value = !_effectsRefreshTrigger.value
    }
    
    fun retryLyrics() = lyricsController.retryLyrics(appContext, _currentSong.value)

    fun fetchLyrics() = lyricsController.fetchLyrics(appContext, _currentSong.value)

    fun fetchLyricsForCurrentSong() = fetchLyrics()

    fun setLyricsModeEnabled(enabled: Boolean) {
        lyricsController.setLyricsModeEnabled(enabled)
    }

    fun selectLyricsProvider(providerName: String) {
        lyricsController.selectProvider(providerName)
    }


    fun setIsPlaying(playing: Boolean) {
        if (!playing) relatedQueueJob?.cancel()
        _isPlaying.value = playing
    }

    fun postIsPlaying(playing: Boolean) {
        _isPlaying.value = playing
    }

    fun setCurrentPosition(position: Int) {
        _currentPosition.value = position
    }

    fun setDuration(dur: Int) {
        _duration.value = dur
    }

    // ========== AUDIO EFFECTS ==========

    fun set8DEnabled(enabled: Boolean) {
        if (enabled && _isReverbEnabled.value) {
            setReverbEnabled(false)
        }
        _is8DEnabled.value = enabled
        audioService?.set8DEnabled(enabled)
    }

    fun setBassEnabled(enabled: Boolean) {
        _isBassEnabled.value = enabled
        audioService?.setBassEnabled(enabled)
    }

    fun setBassBoost(boost: Int) {
        _bassBoost.value = boost
        if (audioService != null) {
            if (_isEqualizerEnabled.value && boost > 0) {
                if (_eqBand1.value > 500) setEqBand1(500)
            }
            audioService?.setBassBoost(boost)
        }
    }

    fun setReverbEnabled(enabled: Boolean) {
        if (enabled && _is8DEnabled.value) {
            set8DEnabled(false)
        }
        _isReverbEnabled.value = enabled
        audioService?.setReverbEnabled(enabled)
    }

    fun setReverbPreset(preset: Int) {
        val shortPreset = preset.toShort()
        _reverbPreset.value = shortPreset
        audioService?.setReverbPreset(shortPreset)
    }

    fun setEqualizerEnabled(enabled: Boolean) {
        _isEqualizerEnabled.value = enabled
        if (audioService != null) {
            audioService?.setEqualizerEnabled(enabled)
            if (enabled && _isLoudnessEnabled.value) {
                if (_loudnessGain.value > 800) setLoudnessGain(600)
            }
        }
    }

    fun setEqBand1(gainDb: Int) { _eqBand1.value = gainDb; audioService?.setEqBandGain(0, gainDb) }
    fun setEqBand2(gainDb: Int) { _eqBand2.value = gainDb; audioService?.setEqBandGain(1, gainDb) }
    fun setEqBand3(gainDb: Int) { _eqBand3.value = gainDb; audioService?.setEqBandGain(2, gainDb) }
    fun setEqBand4(gainDb: Int) { _eqBand4.value = gainDb; audioService?.setEqBandGain(3, gainDb) }
    fun setEqBand5(gainDb: Int) { _eqBand5.value = gainDb; audioService?.setEqBandGain(4, gainDb) }

    fun setLoudnessEnabled(enabled: Boolean) {
        _isLoudnessEnabled.value = enabled
        audioService?.setLoudnessEnabled(enabled)
    }

    fun setLoudnessGain(gain: Int) {
        _loudnessGain.value = gain
        audioService?.setLoudnessGain(gain)
    }

    fun setBalance(balanceValue: Float) {
        _balance.value = balanceValue
        audioService?.setBalance(balanceValue)
    }

    fun setPlaybackSpeed(speed: Float) {
        _playbackSpeed.value = speed
        audioService?.setPlaybackSpeed(speed, _isPitchMatched.value)
    }

    fun setPitchMatched(enabled: Boolean) {
        _isPitchMatched.value = enabled
        audioService?.setPlaybackSpeed(_playbackSpeed.value, enabled)
    }

    // ========== LIBRARY MANAGEMENT ==========

    fun playQueue(songs: List<SongItem>, startIndex: Int) {
        if (startIndex !in songs.indices) return
        val activeIndex = songs.indexOfQueueEntry(_currentSong.value?.id, _currentSongIndex.value)
        setSongList(songs)
        _currentSongIndex.value = activeIndex
        playSongAtIndex(startIndex)
    }

    fun setSongList(songs: List<SongItem>) {
        invalidatePlaybackRestore()
        _songList.value = songs
        if (songs.isEmpty()) {
            _currentSongIndex.value = -1
        }
        Log.d(TAG, "Song list updated: ${songs.size} songs")
    }

    fun setLocalSongs(songs: List<SongItem>) {
        _localSongs.value = songs
        _librarySourceSnapshot.value = LibrarySourceSnapshot(songs)
    }

    /** Refresh the existing track's cover and metadata without restarting playback. */
    fun refreshEditedSong(original: SongItem, title: String, artist: String) {
        fun edited(song: SongItem): SongItem = SongItem(
            song.id, title, artist, song.albumId, song.path, song.duration, song.dateAdded, song.data
        ).also {
            it.contentUri = song.contentUri
            it.thumbnailUrl = song.thumbnailUrl
            it.videoId = song.videoId
            it.artistId = song.artistId
            it.lufs = song.lufs
            it.artworkVersion = song.artworkVersion
        }
        fun matches(song: SongItem) = song.id == original.id && song.contentUri == original.contentUri
        setLocalSongs(_librarySourceSnapshot.value.songs.map { if (matches(it)) edited(it) else it })
        setSongList(_songList.value.map { if (matches(it)) edited(it) else it })
        _currentSong.value?.takeIf(::matches)?.let { current ->
            val updated = edited(current)
            setCurrentSong(updated)
            audioService?.setSongMetadataForSong(updated)
        }
        com.lumen.audio.ui.widget.LumenWidgetProvider.updateAllWidgets(
            appContext, _currentSong.value, _isPlaying.value, _currentPosition.value, _duration.value, null
        )
    }

    fun setCurrentSong(song: SongItem?) {
        invalidatePlaybackRestore()
        if (_currentSong.value?.id != song?.id) {
            lyricsController.clearForSongChange(song)
        }
        _currentSong.value = song
    }

    fun playSongAtIndex(index: Int) {
        if (index !in _songList.value.indices) {
            Log.w(TAG, "Invalid song index: $index")
            return
        }
        relatedQueueJob?.cancel()
        if (audioService?.requestQueueTransition(index) == true) {
            invalidatePlaybackRestore()
            return
        }
        playSongAtIndexDirect(index)
    }

    fun playSongAtIndexDirect(index: Int) {
        val song = publishQueueSelection(index, positionMs = 0L, ready = false) ?: return
        val service = audioService
        pendingPlaybackStart = service == null
        if (service == null) {
            onRequestAudioServiceBind?.invoke()
        } else {
            service.loadAndPlay(song.contentUri)
            service.setSongMetadataForSong(song)
        }
    }

    fun commitQueueTransition(index: Int, positionMs: Long) {
        pendingPlaybackStart = false
        publishQueueSelection(index, positionMs, ready = true)
    }

    private fun publishQueueSelection(index: Int, positionMs: Long, ready: Boolean): SongItem? {
        val song = _songList.value.getOrNull(index) ?: return null
        invalidatePlaybackRestore()

        _currentSongIndex.value = index
        lyricsController.clearForSongChange(song)
        _currentSong.value = song
        _songUri.value = song.preparePlaybackUri()
        _currentPosition.value = positionMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        val playingDuration = if (ready) audioService?.player?.duration?.takeIf { it > 0L } else null
        _duration.value = (playingDuration ?: song.duration).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        _isPlaybackReady.value = ready

        if (hasActiveEffects()) {
            _shouldPromptEffects.value = true
        }

        _isCurrentSongFavorite.value = favoritesManager?.isFavorite(song.id) ?: false
        baseLikesCountInt = 0
        _likesCount.value = "Like"
        if (audioService != null) updateRecentArtists(song.artist)
        savePlaybackState()
        return song
    }

    private fun SongItem.preparePlaybackUri(): Uri {
        if (!videoId.isNullOrEmpty()) contentUri = "innertube://$videoId".toUri()
        return contentUri
    }

    private fun updateRecentArtists(artist: String?) {
        if (artist.isNullOrBlank() || artist.equals("<unknown>", ignoreCase = true)) return
        
        bgScope.launch(Dispatchers.IO) {
            val prefs = appContext.getSharedPreferences("explore_prefs", Context.MODE_PRIVATE)
            val history = prefs.getString("recent_artists_list", "") ?: ""
            val currentList = history.split("|").filter { it.isNotBlank() }.toMutableList()
            
            currentList.remove(artist.trim())
            currentList.add(0, artist.trim())
            val trimmed = currentList.take(3)
            
            prefs.edit {
                putString("recent_artists_list", trimmed.joinToString("|"))
                    .putString("last_played_artist", artist)
            }
        }
    }

    fun findSongById(songId: Long): SongItem? {
        val song = _songList.value.firstOrNull { it.id == songId }
            ?: _librarySourceSnapshot.value.songs.firstOrNull { it.id == songId }
        if (song != null) return song

        val service = audioService ?: return null
        val item = service.player.currentMediaItem ?: return null
        val currentId = item.mediaId.toLongOrNull()
        if (currentId == songId) {
            val title = item.mediaMetadata.title?.toString() ?: "Unknown"
            val artist = item.mediaMetadata.artist?.toString() ?: "Unknown"
            val videoId = item.mediaId
            val artworkUri = item.mediaMetadata.artworkUri?.toString()
            return SongItem.createOnlineSong(
                videoId = videoId,
                title = title,
                artist = artist,
                streamUrl = item.localConfiguration?.uri?.toString(),
                durationMs = service.player.duration,
                thumbnailUrl = artworkUri
            )
        }
        return null
    }

    fun dismissPlayer() {
        invalidatePlaybackRestore()
        relatedQueueJob?.cancel()
        pendingPlaybackStart = false
        _currentSong.value = null
        audioService?.dismissService()
    }

    fun playSong(song: SongItem?) {
        if (song == null) return
        val index = findSongIndexById(song.id)
        if (index != -1) {
            playSongAtIndex(index)
        } else {
            addToQueue(song)
            val newIndex = findSongIndexById(song.id)
            if (newIndex != -1) playSongAtIndex(newIndex)
        }
    }

    fun findSongIndexById(songId: Long): Int = _songList.value.indexOfFirst { it.id == songId }

    fun playNextSong(force: Boolean = false) {
        val songs = _songList.value
        val pendingIndex = audioService?.pendingQueueIndex
        val fromIndex = pendingIndex ?: _currentSongIndex.value
        if (!force) {
            if (_sleepTimerMode.value == SleepTimerMode.END_OF_SONG) {
                pauseAudio()
                setSleepTimerMode(SleepTimerMode.OFF)
                return
            }
            if (_sleepTimerMode.value == SleepTimerMode.END_OF_QUEUE && fromIndex == songs.lastIndex) {
                pauseAudio()
                setSleepTimerMode(SleepTimerMode.OFF)
                return
            }
        }
        val nextIndex = nextQueueIndex(
            songs.size, _currentSongIndex.value, _repeatMode.value, _isShuffleEnabled.value, shuffleRandom,
            pendingIndex, audioService?.preparedNextQueueIndex
        )
        if (nextIndex >= 0) {
            playSongAtIndex(nextIndex)
        } else {
            val videoId = songs.getOrNull(fromIndex)?.videoId
            if (!videoId.isNullOrBlank()) requestRelatedNext(fromIndex, videoId)
            else if (pendingIndex == null) audioService?.pause()
        }
    }

    private fun requestRelatedNext(index: Int, videoId: String) {
        if (relatedQueueJob?.isActive == true) return
        relatedQueueJob = bgScope.launch {
            val related = YouTubeMusic.relatedSongs(videoId).getOrElse { return@launch }
            val queue = _songList.value
            val cursor = audioService?.pendingQueueIndex ?: _currentSongIndex.value
            if (cursor != index || queue.getOrNull(index)?.videoId != videoId) return@launch
            val queuedNext = nextQueueIndex(queue.size, cursor, _repeatMode.value, _isShuffleEnabled.value, shuffleRandom)
            val nextIndex = if (queuedNext >= 0) queuedNext else {
                val existingIds = queue.mapTo(mutableSetOf()) { it.id }
                val additions = related.map { it.toPlayableSong() }.filter { existingIds.add(it.id) }
                if (additions.isEmpty()) return@launch
                setSongList(queue + additions)
                queue.size
            }
            relatedQueueJob = null
            playSongAtIndex(nextIndex)
        }
    }

    fun playPreviousSong() {
        val size = _songList.value.size
        if (size == 0) return
        relatedQueueJob?.cancel()
        val index = previousQueueIndex(
            size, _currentSongIndex.value, audioService?.pendingQueueIndex, _currentPosition.value,
            _repeatMode.value, _isShuffleEnabled.value, shuffleRandom
        )
        if (index == null) audioService?.seekTo(0) else playSongAtIndex(index)
    }

    fun getNextSongIndex(): Int = nextQueueIndex(
        _songList.value.size, _currentSongIndex.value, _repeatMode.value, _isShuffleEnabled.value, shuffleRandom
    )

    /**
     * Keep touch handling cheap. The playback service owns stream preparation
     * after selection, so scrolling through songs does not start extra requests.
     */
    @Suppress("UNUSED_PARAMETER")
    fun specPrefetch(song: SongItem) {
    }

    // ========== QUEUE MANAGEMENT ==========

    fun reorderQueue(fromIndex: Int, toIndex: Int) {
        val songs = _songList.value
        if (fromIndex !in songs.indices || toIndex !in songs.indices) return
        invalidatePlaybackRestore()
        PlayerHapticManager.triggerInteractionHaptic(appContext, "haptic_queue")

        val newList = ArrayList(songs)
        val moved = newList.removeAt(fromIndex)
        newList.add(toIndex, moved)

        when (val currentIdx = _currentSongIndex.value) {
            fromIndex -> {
                _currentSongIndex.value = toIndex
            }
            in (fromIndex + 1)..toIndex -> {
                _currentSongIndex.value = currentIdx - 1
            }
            in toIndex..<fromIndex -> {
                _currentSongIndex.value = currentIdx + 1
            }
        }
        _songList.value = newList
        audioService?.refreshNativeQueue()
    }

    fun addToQueue(song: SongItem) {
        val newList = ArrayList(_songList.value)
        if (newList.none { it.id == song.id }) {
            invalidatePlaybackRestore()
            newList.add(song)
            _songList.value = newList
            audioService?.refreshNativeQueue()
        }
    }

    fun enqueueTracks(songs: List<SongItem>, playNext: Boolean) {
        if (songs.isEmpty()) return
        invalidatePlaybackRestore()
        val queue = ArrayList(_songList.value)
        val position = if (playNext) (_currentSongIndex.value + 1).coerceIn(0, queue.size) else queue.size
        queue.addAll(position, songs)
        _songList.value = queue
        audioService?.refreshNativeQueue()
    }

    fun addToQueueNext(song: SongItem) {
        invalidatePlaybackRestore()
        val newList = ArrayList(_songList.value)
        newList.removeAll { it.id == song.id }

        val currentIdx = _currentSongIndex.value
        val insertIndex = (if (currentIdx < 0) -1 else currentIdx) + 1
        newList.add(insertIndex.coerceAtMost(newList.size), song)

        _songList.value = newList
        _currentSongIndex.value = findSongIndexById(_currentSong.value?.id ?: -1)
        audioService?.refreshNativeQueue()
    }

    fun removeFromQueue(index: Int) {
        val songs = _songList.value
        if (index !in songs.indices) return
        invalidatePlaybackRestore()
        PlayerHapticManager.triggerInteractionHaptic(appContext, "haptic_queue")
        val currentIdx = _currentSongIndex.value
        val newList = ArrayList(songs)
        newList.removeAt(index)
        _songList.value = newList
        when {
            newList.isEmpty() -> {
                _currentSongIndex.value = -1
                pauseAudio()
            }
            index < currentIdx -> {
                _currentSongIndex.value = (currentIdx - 1).coerceAtLeast(0)
            }
            index == currentIdx -> {
                val nextIdx = index.coerceAtMost(newList.lastIndex)
                _currentSongIndex.value = nextIdx
                playSongAtIndex(nextIdx)
            }
        }
        audioService?.refreshNativeQueue()
    }

    fun clearQueue(keepCurrent: Boolean = true) {
        val songs = _songList.value
        if (songs.isEmpty()) return
        invalidatePlaybackRestore()
        PlayerHapticManager.triggerInteractionHaptic(appContext, "haptic_queue")
        if (keepCurrent) {
            val active = _currentSong.value ?: songs.getOrNull(_currentSongIndex.value)
            if (active != null) {
                _songList.value = listOf(active)
                _currentSongIndex.value = 0
                audioService?.refreshNativeQueue()
                return
            }
        }
        _songList.value = emptyList()
        _currentSongIndex.value = -1
        pauseAudio()
        audioService?.refreshNativeQueue()
    }

    // ========== UTILS ==========

    fun hasActiveEffects(): Boolean {
        return _is8DEnabled.value || _isBassEnabled.value || _isEqualizerEnabled.value || 
               _isLoudnessEnabled.value || _isReverbEnabled.value
    }

    fun setIsProcessing(processing: Boolean) { _isProcessing.value = processing }
    fun setProcessingProgress(progress: Int) { _processingProgress.value = progress }
    fun setHapticsEnabled(enabled: Boolean) {
        _isHapticsEnabled.value = enabled
        appContext.getSharedPreferences("AppSettings", Context.MODE_PRIVATE).edit {
            putBoolean("haptics_enabled", enabled)
        }
        hapticManager?.setHapticsEnabled(enabled)
    }
    fun setShuffleEnabled(enabled: Boolean) {
        if (_isShuffleEnabled.value != enabled) {
            _isShuffleEnabled.value = enabled
            audioService?.setShuffleModeEnabled(enabled)
        }
    }
    fun toggleShuffle() {
        setShuffleEnabled(!_isShuffleEnabled.value)
    }


    override fun onCleared() {
        historyPlaying.value = false
        cleanupBgScope()
        hapticManager?.release()
        hapticManager = null
        super.onCleared()
        audioService = null
        _audioServiceState.value = null
    }
}
