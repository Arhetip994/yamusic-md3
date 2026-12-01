package io.github.yaskorinov.yamusic.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.widget.RemoteViews
import io.github.yaskorinov.yamusic.App
import io.github.yaskorinov.yamusic.MainActivity
import io.github.yaskorinov.yamusic.R
import io.github.yaskorinov.yamusic.api.Track
import io.github.yaskorinov.yamusic.playback.PlaybackService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Request

class YaMusicWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        update(context, currentTrack, currentPlaying)
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "io.github.yaskorinov.yamusic.WIDGET_PLAY_PAUSE"
        const val ACTION_NEXT = "io.github.yaskorinov.yamusic.WIDGET_NEXT"
        const val ACTION_PREV = "io.github.yaskorinov.yamusic.WIDGET_PREV"

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile private var currentTrack: Track? = null
        @Volatile private var currentPlaying: Boolean = false
        @Volatile private var cachedCoverId: String = ""
        @Volatile private var cachedBitmap: Bitmap? = null

        fun update(context: Context, track: Track?, playing: Boolean) {
            currentTrack = track
            currentPlaying = playing

            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, YaMusicWidget::class.java))
            if (ids.isEmpty()) return

            val coverBitmap = if (track != null && cachedCoverId == track.id) cachedBitmap else null
            pushViews(context, manager, ids, track, playing, coverBitmap)

            if (track != null && cachedCoverId != track.id && track.coverUri.isNotEmpty()) {
                val url = track.cover(200)
                if (url.isNotEmpty()) {
                    scope.launch {
                        val bmp = loadRoundedCover(context, url)
                        if (bmp != null) {
                            cachedCoverId = track.id
                            cachedBitmap = bmp
                            if (currentTrack?.id == track.id) {
                                pushViews(context, manager, ids, currentTrack, currentPlaying, bmp)
                            }
                        }
                    }
                }
            }
        }

        private fun pushViews(
            context: Context,
            manager: AppWidgetManager,
            ids: IntArray,
            track: Track?,
            playing: Boolean,
            cover: Bitmap?,
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_yamusic)
            views.setTextViewText(R.id.widget_title, track?.title?.ifEmpty { "YaMusic" } ?: "YaMusic")
            views.setTextViewText(R.id.widget_artist, track?.artists?.ifEmpty { "Нажмите, чтобы открыть" } ?: "Нажмите, чтобы открыть")
            views.setImageViewResource(
                R.id.widget_play_pause,
                if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
            )

            if (cover != null) {
                views.setViewPadding(R.id.widget_cover, 0, 0, 0, 0)
                views.setImageViewBitmap(R.id.widget_cover, cover)
            } else {
                val pad = (10 * context.resources.displayMetrics.density).toInt()
                views.setViewPadding(R.id.widget_cover, pad, pad, pad, pad)
                views.setImageViewResource(R.id.widget_cover, R.drawable.ic_widget_note)
            }

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val openPending = PendingIntent.getActivity(
                context, 0, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.widget_root, openPending)
            views.setOnClickPendingIntent(R.id.widget_cover, openPending)

            views.setOnClickPendingIntent(R.id.widget_play_pause, servicePending(context, ACTION_PLAY_PAUSE, 1))
            views.setOnClickPendingIntent(R.id.widget_next, servicePending(context, ACTION_NEXT, 2))
            views.setOnClickPendingIntent(R.id.widget_prev, servicePending(context, ACTION_PREV, 3))

            manager.updateAppWidget(ids, views)
        }

        private fun servicePending(context: Context, action: String, code: Int): PendingIntent {
            val intent = Intent(context, PlaybackService::class.java).setAction(action)
            return PendingIntent.getForegroundService(
                context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

        private fun loadRoundedCover(context: Context, url: String): Bitmap? = runCatching {
            val app = context.applicationContext as? App ?: return null
            val bytes = app.http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body.bytes()
            }
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val side = 160
            val scaled = Bitmap.createScaledBitmap(raw, side, side, true)
            val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val rect = Rect(0, 0, side, side)
            val radius = 36f
            canvas.drawRoundRect(RectF(rect), radius, radius, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(scaled, rect, rect, paint)
            out
        }.getOrNull()
    }
}
