package com.codetrio.spatialflow.util

import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.Bitmap
import android.widget.RemoteViews
import com.codetrio.spatialflow.R
import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.ui.widget.SpatialFlowWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Full transport patches omit artwork actions when the cover is unchanged. */
object WidgetArtworkLoader {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private data class Cover(val key: String, val bitmap: Bitmap?, val aura: Bitmap?)
    private val covers = object : android.util.LruCache<String, Cover>(4) {}
    private val widgetKeys = mutableMapOf<Int, String>()
    private val jobs = mutableMapOf<Int, Job>()

    @JvmStatic
    fun update(context: Context, song: SongItem?, views: RemoteViews, id: Int, aura: Boolean): Boolean {
        val key = song?.getArtworkCacheKey() ?: "no-artwork"
        if (widgetKeys[id] == key) return false
        widgetKeys[id] = key
        jobs.remove(id)?.cancel()
        views.setImageViewResource(R.id.widget_album_art, R.drawable.default_album_art)
        if (aura) views.setImageViewResource(R.id.widget_aura, R.drawable.default_album_art)
        if (song == null) return true
        val app = context.applicationContext
        val model = song.getArtworkModel()
        jobs[id] = scope.launch {
            var rendered = false
            try {
                val cover = covers.get(key) ?: run {
                    val bitmap = LocalArtwork.loadBitmap(app, model, 256) ?: return@launch
                    val blurred = withContext(Dispatchers.Default) {
                        val small = Bitmap.createScaledBitmap(bitmap, 150, 150, true)
                        SpatialFlowWidgetProvider.blur(small)
                    }
                    Cover(key, bitmap, blurred).also { covers.put(key, it) }
                }
                ensureActive()
                if (widgetKeys[id] != key) return@launch
                val patch = RemoteViews(app.packageName, views.layoutId)
                cover.bitmap?.let { patch.setImageViewBitmap(R.id.widget_album_art, it) }
                if (aura) cover.aura?.let { patch.setImageViewBitmap(R.id.widget_aura, it) }
                AppWidgetManager.getInstance(app).partiallyUpdateAppWidget(id, patch)
                rendered = true
            } finally {
                if (jobs[id] === coroutineContext[Job]) {
                    if (!rendered && widgetKeys[id] == key) widgetKeys.remove(id)
                    jobs.remove(id)
                }
            }
        }
        return true
    }

    @JvmStatic
    fun forget(id: Int) { widgetKeys.remove(id); jobs.remove(id)?.cancel() }
}
