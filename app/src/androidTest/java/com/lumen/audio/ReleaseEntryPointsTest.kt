package com.lumen.audio

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.lumen.audio.util.AppIconManager
import com.lumen.audio.util.IncomingMusicLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseEntryPointsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun changingIconsLeavesOneLauncherAndPreservesViewHandler() {
        val original = AppIconManager.getCurrentIconAlias(context)
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName)
        val link = Intent(Intent.ACTION_VIEW, Uri.parse("spatialflow://song/abcd")).setPackage(context.packageName)
        try {
            for (icon in AppIconManager.availableIcons) {
                AppIconManager.setAppIcon(context, icon.aliasName)
                val enabled = context.packageManager.queryIntentActivities(launcher, 0).map { it.activityInfo.name }
                assertEquals(listOf(icon.aliasName), enabled)
                assertEquals("com.codetrio.spatialflow.MainActivity", link.resolveActivity(context.packageManager)?.className)
            }
        } finally {
            AppIconManager.setAppIcon(context, original)
        }
    }

    @Test fun existingLauncherAndWidgetComponentsRemainResolvableAfterUpgrade() {
        val pm = context.packageManager
        val aliasNames = listOf("Default", "FilledDark", "FilledLight", "Nobg", "StrokedDark", "StrokedLight")
            .map { "com.codetrio.spatialflow.MainActivityAlias$it" }
        assertEquals(aliasNames, AppIconManager.availableIcons.map { it.aliasName })
        for (name in aliasNames) {
            val info = pm.getActivityInfo(ComponentName(context.packageName, name), PackageManager.MATCH_DISABLED_COMPONENTS)
            assertEquals(MainActivity::class.java.name, info.targetActivity)
            assertEquals("Lumen", info.loadLabel(pm).toString())
        }
        val providers = listOf(
            "Small" to com.lumen.audio.ui.widget.WidgetSmallProvider::class.java,
            "Medium" to com.lumen.audio.ui.widget.WidgetMediumProvider::class.java,
            "Large" to com.lumen.audio.ui.widget.WidgetLargeProvider::class.java
        )
        for ((size, implementation) in providers) {
            val name = "com.codetrio.spatialflow.ui.widget.Widget${size}Provider"
            val info = pm.getReceiverInfo(ComponentName(context.packageName, name), PackageManager.GET_META_DATA)
            assertTrue(implementation.isAssignableFrom(Class.forName(info.name)))
            assertTrue(info.metaData.getInt("android.appwidget.provider") != 0)
            assertTrue(info.loadLabel(pm).toString().startsWith("Lumen "))
        }
    }

    @Test fun externalActivityAliasesKeepPreferredHandlersAndAvoidDuplicateEntries() {
        val pm = context.packageManager
        fun assertHandler(intent: Intent, alias: String, target: Class<*>) {
            val component = ComponentName(context.packageName, alias)
            val info = pm.getActivityInfo(component, 0)
            assertEquals(target.name, info.targetActivity)
            assertTrue(info.enabled && info.exported)
            assertEquals("Lumen", info.loadLabel(pm).toString())
            val handlers = pm.queryIntentActivities(intent.setPackage(context.packageName),
                PackageManager.MATCH_DEFAULT_ONLY or PackageManager.GET_RESOLVED_FILTER)
            assertEquals(listOf(alias), handlers.map { it.activityInfo.name })
            assertTrue(handlers.single().filter.hasAction(intent.action))
            assertTrue(handlers.single().filter.hasCategory(Intent.CATEGORY_DEFAULT))
        }
        val mainAlias = "com.codetrio.spatialflow.MainActivity"
        for (url in listOf("lumen://song/abcd", "spatialflow://song/abcd", "https://youtu.be/abc_DEF-123",
            "https://open.spotify.com/playlist/0123456789ABCDEFGHIJKL")) {
            assertHandler(Intent(Intent.ACTION_VIEW, Uri.parse(url)), mainAlias, MainActivity::class.java)
        }
        assertHandler(Intent(Intent.ACTION_SEND).setType("text/plain"), mainAlias, MainActivity::class.java)

        val audioAlias = "com.codetrio.spatialflow.ui.ExternalPlayerActivity"
        assertHandler(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://media/external/audio/media/12"),
            "audio/mpeg"), audioAlias, com.lumen.audio.ui.ExternalPlayerActivity::class.java)
        assertHandler(Intent("android.intent.action.MUSIC_PLAYER"), audioAlias, com.lumen.audio.ui.ExternalPlayerActivity::class.java)
    }

    @Test fun shareAndViewIntentsRouteByHostAndKeepLocalAudioSeparate() {
        val id = "abc_DEF-123"
        fun view(url: String) = IncomingMusicLink.from(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        assertEquals(IncomingMusicLink.Video(id), view("https://youtu.be/$id"))
        assertEquals(IncomingMusicLink.Share("abcd"), view("lumen://song/abcd"))
        assertEquals(IncomingMusicLink.Share("abcd"), view("spatialflow://song/abcd"))
        assertNull(view("https://other.example/watch?v=$id"))
        assertNull(view("content://media/external/audio/media/12"))
        val playlist = "0123456789ABCDEFGHIJKL"
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,
            "My playlist https://open.spotify.com/playlist/$playlist?si=share")
        assertEquals(IncomingMusicLink.SpotifyPlaylist(playlist), IncomingMusicLink.from(send))
        assertEquals(IncomingMusicLink.SpotifyPlaylist(playlist), view("spotify:playlist:$playlist"))
        assertTrue(context.packageManager.getActivityInfo(ComponentName(context, MainActivity::class.java),
            PackageManager.GET_META_DATA).exported)
    }
}
