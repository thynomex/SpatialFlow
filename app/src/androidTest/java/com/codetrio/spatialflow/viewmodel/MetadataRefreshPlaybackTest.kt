package com.codetrio.spatialflow.viewmodel

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import android.os.SystemClock
import androidx.lifecycle.ViewModelStore
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codetrio.spatialflow.data.db.MusicDatabase
import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.service.AudioPlaybackService
import com.codetrio.spatialflow.service.PlaybackRequestState
import com.codetrio.spatialflow.util.LocalArtwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/** Same-ID tag edits must publish replacement metadata while the current audio keeps playing. */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class MetadataRefreshPlaybackTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test
    fun editingThePlayingSongPublishesMetadataWithoutRestartingOrSeeking() {
        val settings = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        val settingsBefore = settings.all.toMap()
        val playback = context.getSharedPreferences("playback_state", Context.MODE_PRIVATE)
        val playbackBefore = playback.all.toMap()
        val models = ViewModelStore()
        val collectors = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val audio = File.createTempFile("metadata-refresh-", ".wav", context.cacheDir)
        var service: AudioPlaybackService? = null
        var viewModel: PlayerSharedViewModel? = null
        var bound = false
        val connected = CountDownLatch(1)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                service = (binder as AudioPlaybackService.LocalBinder).getService()
                connected.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        try {
            audio.writeBytes(wav())
            settings.edit().putBoolean("audio_focus", false).putFloat("crossfade_duration", 0f)
                .putBoolean("volume_normalization_enabled", false).commit()
            main { bound = context.bindService(Intent(context, AudioPlaybackService::class.java),
                connection, Context.BIND_AUTO_CREATE) }
            assertTrue(bound)
            assertTrue(connected.await(10L, TimeUnit.SECONDS))
            val activeService = checkNotNull(service)
            val selected = SongItem(8_811L, "Before title", "Before artist", 0L,
                audio.absolutePath, 20_000L, 0L, audio.absolutePath).apply {
                contentUri = Uri.fromFile(audio)
                artworkVersion = 17L
            }
            val untouched = SongItem(8_812L, "Unchanged", "Other artist", 0L,
                audio.absolutePath, 20_000L, 0L, audio.absolutePath).apply { contentUri = Uri.fromFile(audio) }
            val selections = mutableListOf<SongItem?>()
            val snapshots = mutableListOf<MetadataSnapshot<SongItem?>>()
            val queues = mutableListOf<List<SongItem>>()
            var seeks = 0
            var bufferingEvents = 0
            val listener = object : Player.Listener {
                override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo, reason: Int) {
                    if (reason == Player.DISCONTINUITY_REASON_SEEK) seeks++
                }
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_BUFFERING) bufferingEvents++
                }
            }
            val vm = main {
                activeService.stop()
                activeService.getPlayerInstance().clearMediaItems()
                PlayerSharedViewModel(context.applicationContext as Application,
                    MusicDatabase.getDatabase(context).playlistDao()).also { created ->
                    viewModel = created
                    models.put("metadata-refresh", created)
                    // Isolate this regression from restore, history and engagement/network work.
                    created.setCurrentSong(null)
                    created.bgScope.coroutineContext[Job]!!.children.toList().forEach { it.cancel() }
                    collectors.launch(start = CoroutineStart.UNDISPATCHED) { created.currentSong.collect { selections.add(it) } }
                    collectors.launch(start = CoroutineStart.UNDISPATCHED) { created.currentSongSnapshot.collect { snapshots.add(it) } }
                    collectors.launch(start = CoroutineStart.UNDISPATCHED) { created.songList.collect { queues.add(it) } }
                    created.setLocalSongs(listOf(selected, untouched))
                    created.setSongList(listOf(selected, untouched))
                    created.audioService = activeService
                    created.playSongAtIndex(0)
                }
            }
            await("Local audio must actually be playing") { activeService.getPlayerInstance().isPlaying }
            main { activeService.seekTo(1_500) }
            await("The player must settle beyond the initial seek") {
                activeService.getPlayerInstance().isPlaying && activeService.getPlayerInstance().currentPosition >= 1_550L
            }
            var positionBefore = 0L
            var generationBefore = 0L
            var lastModelKey = ""
            var selectedEventsBefore = 0
            main {
                val player = activeService.getPlayerInstance()
                player.addListener(listener)
                positionBefore = player.currentPosition
                generationBefore = playbackRequest(activeService).generation
                lastModelKey = selected.getArtworkCacheKey()
                selectedEventsBefore = selections.size
                LocalArtwork.invalidate(selected)
                vm.refreshEditedSong(selected, "Edited title", "Edited artist")
                val updated = checkNotNull(vm.currentSong.value)
                assertNotSame(selected, updated)
                assertEquals(selected, updated) // Song equality remains ID-only.
                assertEquals("Edited title", updated.title)
                assertEquals("Edited artist", updated.artist)
                assertEquals(selected.contentUri, updated.contentUri)
                assertEquals(selected.artworkVersion, updated.artworkVersion)
                assertNotEquals(lastModelKey, updated.getArtworkCacheKey())
                assertEquals(listOf(selected.id, untouched.id), vm.songList.value.map { it.id })
                assertEquals("Edited title", vm.songList.value[0].title)
                assertEquals("Edited artist", vm.songList.value[0].artist)
                assertSame(untouched, vm.songList.value[1])
                assertEquals("Edited title", vm.librarySourceSnapshot.value.songs[0].title)
                assertSame(updated, vm.currentSongSnapshot.value.value)
                assertSame(vm.songList.value, vm.songListSnapshot.value.value)
                assertEquals(0, vm.currentSongIndex.value)
                assertEquals(generationBefore, playbackRequest(activeService).generation)
                assertEquals(Uri.fromFile(audio), player.currentMediaItem?.localConfiguration?.uri)
                assertTrue(player.isPlaying)
                assertTrue(player.currentPosition >= positionBefore)
            }
            await("Both current-song collectors and the queue collector must receive the edit") {
                selections.lastOrNull()?.title == "Edited title" &&
                    snapshots.lastOrNull()?.value?.artist == "Edited artist" &&
                    queues.lastOrNull()?.firstOrNull()?.title == "Edited title"
            }
            await("Playback position must keep advancing after the edit") {
                activeService.getPlayerInstance().currentPosition > positionBefore + 150L
            }
            main {
                val player = activeService.getPlayerInstance()
                assertFalse(selections.drop(selectedEventsBefore).any { it == null })
                assertSame(vm.currentSong.value, selections.last())
                assertSame(vm.currentSong.value, snapshots.last().value)
                assertSame(vm.songList.value, queues.last())
                assertEquals("Edited title", player.currentMediaItem?.mediaMetadata?.title?.toString())
                assertEquals("Edited artist", player.currentMediaItem?.mediaMetadata?.artist?.toString())
                assertTrue(player.isPlaying)
                assertTrue(player.playWhenReady)
                assertEquals(generationBefore, playbackRequest(activeService).generation)
                assertEquals("Metadata edits must not issue another seek", 0, seeks)
                assertEquals("Metadata edits must not rebuffer the current media", 0, bufferingEvents)
                player.removeListener(listener)
            }
        } finally {
            main { collectors.cancel(); service?.dismissService(); viewModel?.cleanupBgScope(); models.clear() }
            if (bound) main { context.unbindService(connection) }
            context.stopService(Intent(context, AudioPlaybackService::class.java))
            service?.let { active -> await("Service cleanup must finish") {
                (AudioPlaybackService::class.java.getDeclaredField("effectsExecutor").apply { isAccessible = true }
                    .get(active) as ExecutorService).isShutdown
            } }
            audio.delete()
            restorePreferences(settings, settingsBefore)
            restorePreferences(playback, playbackBefore)
        }
    }

    private fun playbackRequest(service: AudioPlaybackService) =
        AudioPlaybackService::class.java.getDeclaredField("playbackRequest").apply { isAccessible = true }
            .get(service) as PlaybackRequestState

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 8_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (main(condition)) return
            SystemClock.sleep(20L)
        }
        assertTrue(message, main(condition))
    }

    private fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return checkNotNull(result).getOrThrow()
    }

    private fun restorePreferences(preferences: android.content.SharedPreferences, saved: Map<String, *>) {
        val edit = preferences.edit().clear()
        saved.forEach { (key, value) -> when (value) {
            is String -> edit.putString(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Boolean -> edit.putBoolean(key, value)
            is Float -> edit.putFloat(key, value)
            is Set<*> -> {
                @Suppress("UNCHECKED_CAST")
                edit.putStringSet(key, value as Set<String>)
            }
        } }
        edit.commit()
    }

    private fun wav(): ByteArray {
        val samples = 16_000 * 20
        return ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + samples * 2); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(16_000); putInt(32_000)
            putShort(2); putShort(16); put("data".toByteArray()); putInt(samples * 2)
        }.array()
    }
}
