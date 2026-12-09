package com.codetrio.spatialflow

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import com.codetrio.spatialflow.data.innertube.InnerTubeClient
import com.codetrio.spatialflow.data.innertube.SharedHttpClients
import com.codetrio.spatialflow.data.innertube.NewPipeStreamExtractor
import com.codetrio.spatialflow.data.lyrics.providers.UnifiedLyricsAccess
import com.codetrio.spatialflow.data.sourcepool.SourcePoolAccounts
import com.google.android.material.color.DynamicColors
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@HiltAndroidApp
class SpatialFlowApplication : Application(), ImageLoaderFactory {
    private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        lateinit var instance: SpatialFlowApplication
            private set
    }


    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .components {
                add(com.codetrio.spatialflow.util.LocalArtworkKeyer())
                add(com.codetrio.spatialflow.util.LocalArtworkFetcher.Factory())
            }
            .okHttpClient { SharedHttpClients.images }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25) // Dedicated high-speed memory cache (25% of available application heap)
                    .strongReferencesEnabled(true)
                    .weakReferencesEnabled(true)
                    .build()
            }
            .diskCache {
                val maxMb = getSharedPreferences("AppSettings", MODE_PRIVATE).getInt("image_cache_max_size", 128)
                DiskCache.Builder()
                    .directory(this.cacheDir.resolve("image_cache"))
                    .maxSizeBytes(if (maxMb > 0) maxMb.toLong() * 1024 * 1024 else Long.MAX_VALUE)
                    .build()
            }
            .crossfade(false)
            .allowHardware(true) // Offload rendering directly to GPU hardware buffers for zero UI thread lag
            .allowRgb565(false) // Disable 16-bit compression to ensure pure ARGB_8888 color resolution on premium displays
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .networkCachePolicy(CachePolicy.ENABLED)
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        com.codetrio.spatialflow.util.CrashHandler.init(this)
        com.codetrio.spatialflow.data.innertube.AccountManager.configure(this)
        
        // Bind preferences without initializing network clients or the extractor.
        InnerTubeClient.initialize(this)
        NewPipeStreamExtractor.configure(this)
        com.codetrio.spatialflow.util.SongDownloader.initialize(this)

        // Initialize global theme mode
        val prefs = getSharedPreferences("AppSettings", MODE_PRIVATE)
        val isDarkMode = prefs.getBoolean("dark_mode", true)
        AppCompatDelegate.setDefaultNightMode(
            if (isDarkMode) AppCompatDelegate.MODE_NIGHT_YES 
            else AppCompatDelegate.MODE_NIGHT_NO
        )

        // Apply dynamic colors to all activities
        DynamicColors.applyToActivitiesIfAvailable(this)

        // Load saved YouTube Music cookies for logged-in features
        val savedCookie = prefs.getString("yt_cookies", null)
        if (savedCookie != null) {
            InnerTubeClient.cookie = savedCookie
        }

        startupScope.launch { UnifiedLyricsAccess.migrate(this@SpatialFlowApplication) }
        if (!prefs.getBoolean("offline_only_mode", false)) {
            startupScope.launch { SourcePoolAccounts.refresh(this@SpatialFlowApplication) }
        }

        // Coil and FFmpeg initialize on the first image request or actual conversion.
        // Temporary-file cleanup is scheduled after the first activity frame.
    }
}
