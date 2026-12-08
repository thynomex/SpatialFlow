package com.codetrio.spatialflow

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.codetrio.spatialflow.util.AppIconManager
import com.codetrio.spatialflow.util.IncomingMusicLink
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
                assertEquals(MainActivity::class.java.name, link.resolveActivity(context.packageManager)?.className)
            }
        } finally {
            AppIconManager.setAppIcon(context, original)
        }
    }

    @Test fun shareAndViewIntentsRouteByHostAndKeepLocalAudioSeparate() {
        val id = "abc_DEF-123"
        fun view(url: String) = IncomingMusicLink.from(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        assertEquals(IncomingMusicLink.Video(id), view("https://youtu.be/$id"))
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
