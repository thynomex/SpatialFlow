package com.codetrio.spatialflow.viewmodel

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codetrio.spatialflow.data.innertube.AccountManager
import com.codetrio.spatialflow.data.innertube.InnerTubeClient
import com.codetrio.spatialflow.data.innertube.OnlineSong
import com.codetrio.spatialflow.data.innertube.SearchItem
import com.codetrio.spatialflow.data.innertube.SearchResult
import com.codetrio.spatialflow.ui.SettingsViewModel
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

/** Exercises every logout entry point against the real app cache and Explore memory state. */
@RunWith(AndroidJUnit4::class)
class SearchLogoutTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test fun startupRecoversAnInterruptedPersistedLogoutBeforeServingOldFiles(): Unit = runBlocking {
        val savedCookie = AccountManager.getAuthCookie(context)
        val savedRuntimeCookie = InnerTubeClient.cookie
        val savedVisitor = InnerTubeClient.visitorData
        val prefs = context.getSharedPreferences("AppSettings", android.content.Context.MODE_PRIVATE)
        val directory = File(context.cacheDir, FileSearchResultStore.DIRECTORY_NAME)
        try {
            main { AccountManager.logout(context) }.await()
            val old = FileSearchResultStore(directory)
            val key = SearchCacheKey.forSession("interrupted logout", null, null, "en-US")
            val expected = StoredSearchResult(SearchResult(listOf(
                SearchItem.Song(OnlineSong("old-guest", "Old cached song", "Artist"))
            )), System.currentTimeMillis())
            old.write(key, expected)
            assertNotNull(old.read(key))
            // Reproduce the persisted state at a process stop between cookie removal and deletion.
            assertTrue(prefs.edit().remove("yt_cookies").putBoolean("search_cache_purge_pending", true)
                .putLong("search_cache_purge_revision", prefs.getLong("search_cache_purge_revision", 0L) + 1L).commit())
            val recovery = main { AccountManager.configure(context) }
            assertNotNull(recovery)
            val fresh = FileSearchResultStore(directory)
            assertNull("Startup must fence pre-logout files immediately", fresh.read(key))
            recovery!!.await()
            assertFalse(directory.exists())
            assertFalse(prefs.getBoolean("search_cache_purge_pending", false))
            old.write(key, expected)
            assertFalse("The pre-recovery store must stay invalid", directory.exists())
            fresh.write(key, expected)
            assertEquals(expected, fresh.read(key))
        } finally {
            main { AccountManager.logout(context) }.await()
            if (savedCookie != null) main { AccountManager.saveLoginState(context, savedCookie) }
            InnerTubeClient.cookie = savedRuntimeCookie
            InnerTubeClient.visitorData = savedVisitor
        }
    }

    @Test fun allLogoutPathsDeleteDiskAndMemoryAndRejectLateOldSessionWrites(): Unit = runBlocking {
        val savedCookie = AccountManager.getAuthCookie(context)
        val savedRuntimeCookie = InnerTubeClient.cookie
        val savedVisitor = InnerTubeClient.visitorData
        val viewModels = ViewModelStore()
        try {
            main { AccountManager.logout(context) }.await()
            val application = context.applicationContext as Application
            val explore = main { ExploreViewModel(application).also { viewModels.put("explore", it) } }
            // Construct AccountViewModel as a guest so this test starts no account HTTP calls.
            val account = main { AccountViewModel(application).also { viewModels.put("account", it) } }
            val settings = main { SettingsViewModel(application).also { viewModels.put("settings", it) } }
            val routes = listOf<Pair<String, () -> Deferred<Unit>?>>(
                "AccountManager" to { AccountManager.logout(context) },
                "Settings" to { settings.setYtCookies(null); null },
                "AccountViewModel" to { account.logout(); null }
            )
            for ((route, logout) in routes) {
                val cookie = "logout-regression-$route"
                main { AccountManager.saveLoginState(context, cookie) }
                instrumentation.waitForIdleSync()
                val directory = File(context.cacheDir, FileSearchResultStore.DIRECTORY_NAME)
                val oldStore = FileSearchResultStore(directory)
                val key = SearchCacheKey.forSession("logout cache probe", null, cookie, Locale.getDefault().toLanguageTag())
                val expected = StoredSearchResult(SearchResult(listOf(
                    SearchItem.Song(OnlineSong("logout-song", "Cached song", "Cached artist"))
                )), System.currentTimeMillis())
                oldStore.write(key, expected)
                assertTrue("$route setup must write a real JSON cache file",
                    directory.listFiles()?.any { it.extension == "json" } == true)
                val oldController = main { controller(explore) }
                main { oldController.search("logout cache probe") }
                withTimeout(5_000L) {
                    while (!main { explore.uiState.value.searchResults == expected.result.items && !explore.uiState.value.isSearching }) delay(10L)
                }
                main { suggestions(oldController)["probe"] = listOf("saved suggestion") to System.currentTimeMillis() }
                main { logout() }?.await()
                withTimeout(5_000L) {
                    while (directory.exists() || main { explore.uiState.value.searchResults.isNotEmpty() }) delay(10L)
                }
                main {
                    assertNull("$route must clear authentication", AccountManager.getAuthCookie(context))
                    assertTrue(explore.uiState.value.searchResults.isEmpty())
                    assertTrue(explore.uiState.value.suggestions.isEmpty())
                    assertTrue("$route must clear the old result memory map", resultMemory(oldController).isEmpty())
                    assertTrue("$route must clear the old suggestion memory map", suggestions(oldController).isEmpty())
                    assertNotSame("The current controller must bind to the fresh directory epoch", oldController, controller(explore))
                }
                oldStore.write(key, expected)
                assertFalse("$route must reject late writes from the logged-out store", directory.exists())
                val freshStore = FileSearchResultStore(directory)
                val guest = key.copy(accountHash = SearchCacheKey.forSession(key.query, key.filter, null, key.locale).accountHash)
                assertNull(freshStore.read(key))
                assertNull(freshStore.read(guest))
            }
        } finally {
            main { viewModels.clear() }
            main { AccountManager.logout(context) }.await()
            if (savedCookie != null) main { AccountManager.saveLoginState(context, savedCookie) }
            InnerTubeClient.cookie = savedRuntimeCookie
            InnerTubeClient.visitorData = savedVisitor
        }
    }

    private fun controller(viewModel: ExploreViewModel) = ExploreViewModel::class.java
        .getDeclaredField("searchController").apply { isAccessible = true }.get(viewModel) as SearchController

    private fun resultMemory(controller: SearchController) = SearchController::class.java
        .getDeclaredField("cache").apply { isAccessible = true }.get(controller) as Map<*, *>

    @Suppress("UNCHECKED_CAST")
    private fun suggestions(controller: SearchController) = SearchController::class.java
        .getDeclaredField("suggestionCache").apply { isAccessible = true }.get(controller) as MutableMap<String, Pair<List<String>, Long>>

    private fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }
}
