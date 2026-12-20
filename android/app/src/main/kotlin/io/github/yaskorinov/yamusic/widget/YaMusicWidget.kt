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
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Request

class YaMusicWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        update(
            context,
            currentTrack,
            currentPlaying,
            currentPositionMs,
            currentDurationMs,
            currentShuffle,
            currentRepeat,
            appWidgetIds,
        )
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle,
    ) {
        update(
            context,
            currentTrack,
            currentPlaying,
            currentPositionMs,
            currentDurationMs,
            currentShuffle,
            currentRepeat,
            intArrayOf(appWidgetId),
        )
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "io.github.yaskorinov.yamusic.WIDGET_PLAY_PAUSE"
        const val ACTION_NEXT = "io.github.yaskorinov.yamusic.WIDGET_NEXT"
        const val ACTION_PREV = "io.github.yaskorinov.yamusic.WIDGET_PREV"
        const val ACTION_SHUFFLE = "io.github.yaskorinov.yamusic.WIDGET_SHUFFLE"
        const val ACTION_REPEAT = "io.github.yaskorinov.yamusic.WIDGET_REPEAT"

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile private var currentTrack: Track? = null
        @Volatile private var currentPlaying: Boolean = false
        @Volatile private var currentPositionMs: Long = 0
        @Volatile private var currentDurationMs: Long = 0
        @Volatile private var currentShuffle: Boolean = false
        @Volatile private var currentRepeat: Int = Player.REPEAT_MODE_OFF
        @Volatile private var cachedCoverId: String = ""
        @Volatile private var cachedBitmap: Bitmap? = null
        @Volatile private var loadingCoverId: String = ""

        fun update(
            context: Context,
            track: Track?,
            playing: Boolean,
            positionMs: Long = 0,
            durationMs: Long = track?.durationMs ?: 0,
            shuffle: Boolean = false,
            repeat: Int = Player.REPEAT_MODE_OFF,
            widgetIds: IntArray? = null,
        ) {
            currentTrack = track
            currentPlaying = playing
            currentPositionMs = positionMs.coerceAtLeast(0)
            currentDurationMs = durationMs.takeIf { it > 0 } ?: track?.durationMs ?: 0
            currentShuffle = shuffle
            currentRepeat = repeat

            val manager = AppWidgetManager.getInstance(context)
            val ids = widgetIds ?: manager.getAppWidgetIds(ComponentName(context, YaMusicWidget::class.java))
            if (ids.isEmpty()) return

            val coverBitmap = if (track != null && cachedCoverId == track.id) cachedBitmap else null
            pushViews(context, manager, ids, track, coverBitmap)

            if (track != null && cachedCoverId != track.id && loadingCoverId != track.id && track.coverUri.isNotEmpty()) {
                val url = track.cover(200)
                if (url.isNotEmpty()) {
                    loadingCoverId = track.id
                    scope.launch {
                        val bmp = loadRoundedCover(context, url)
                        if (bmp != null) {
                            cachedCoverId = track.id
                            cachedBitmap = bmp
                            if (currentTrack?.id == track.id) {
                                val currentIds = manager.getAppWidgetIds(ComponentName(context, YaMusicWidget::class.java))
                                pushViews(context, manager, currentIds, currentTrack, bmp)
                            }
                        }
                        if (loadingCoverId == track.id) loadingCoverId = ""
                    }
                }
            }
        }

        private fun pushViews(
            context: Context,
            manager: AppWidgetManager,
            ids: IntArray,
            track: Track?,
            cover: Bitmap?,
        ) {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val openPending = PendingIntent.getActivity(
                context, 0, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

            ids.forEach { id ->
                val layout = layoutFor(manager, id)
                val views = RemoteViews(context.packageName, layout)
                views.setTextViewText(R.id.widget_title, track?.title?.ifEmpty { "YaMusic" } ?: "YaMusic")
                views.setTextViewText(R.id.widget_artist, track?.artists?.ifEmpty { "Нажмите, чтобы открыть" } ?: "Нажмите, чтобы открыть")
                views.setImageViewResource(
                    R.id.widget_play_pause,
                    if (currentPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
                )
                views.setContentDescription(
                    R.id.widget_play_pause,
                    if (currentPlaying) "Пауза" else "Воспроизвести",
                )

                if (cover != null) {
                    views.setViewPadding(R.id.widget_cover, 0, 0, 0, 0)
                    views.setImageViewBitmap(R.id.widget_cover, cover)
                } else {
                    val pad = (10 * context.resources.displayMetrics.density).toInt()
                    views.setViewPadding(R.id.widget_cover, pad, pad, pad, pad)
                    views.setImageViewResource(R.id.widget_cover, R.drawable.ic_widget_note)
                }

                views.setOnClickPendingIntent(R.id.widget_root, openPending)
                views.setOnClickPendingIntent(R.id.widget_cover, openPending)
                views.setOnClickPendingIntent(R.id.widget_play_pause, servicePending(context, ACTION_PLAY_PAUSE, id * 10 + 1))
                views.setOnClickPendingIntent(R.id.widget_next, servicePending(context, ACTION_NEXT, id * 10 + 2))
                views.setOnClickPendingIntent(R.id.widget_prev, servicePending(context, ACTION_PREV, id * 10 + 3))

                if (layout != R.layout.widget_yamusic) {
                    val duration = currentDurationMs.coerceAtLeast(0)
                    val position = if (duration > 0) currentPositionMs.coerceIn(0, duration) else 0
                    views.setTextViewText(R.id.widget_position, formatTime(position))
                    views.setTextViewText(R.id.widget_duration, formatTime(duration))
                    views.setProgressBar(
                        R.id.widget_progress,
                        1000,
                        if (duration > 0) (position * 1000 / duration).toInt().coerceIn(0, 1000) else 0,
                        false,
                    )
                    if (layout == R.layout.widget_yamusic_tall) {
                        views.setImageViewResource(
                            R.id.widget_shuffle,
                            if (currentShuffle) R.drawable.ic_widget_shuffle_on else R.drawable.ic_widget_shuffle,
                        )
                        views.setImageViewResource(
                            R.id.widget_repeat,
                            when (currentRepeat) {
                                Player.REPEAT_MODE_ONE -> R.drawable.ic_widget_repeat_one
                                Player.REPEAT_MODE_ALL -> R.drawable.ic_widget_repeat_on
                                else -> R.drawable.ic_widget_repeat
                            },
                        )
                        views.setOnClickPendingIntent(R.id.widget_shuffle, servicePending(context, ACTION_SHUFFLE, id * 10 + 4))
                        views.setOnClickPendingIntent(R.id.widget_repeat, servicePending(context, ACTION_REPEAT, id * 10 + 5))
                    }
                }

                manager.updateAppWidget(id, views)
            }
        }

        private fun layoutFor(manager: AppWidgetManager, id: Int): Int {
            val options = manager.getAppWidgetOptions(id)
            val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
            val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
            return when {
                height >= 150 -> R.layout.widget_yamusic_tall
                width >= 360 && height >= 92 -> R.layout.widget_yamusic_wide
                else -> R.layout.widget_yamusic
            }
        }

        private fun formatTime(milliseconds: Long): String {
            val total = (milliseconds / 1000).coerceAtLeast(0)
            val seconds = total % 60
            val minutes = total / 60
            return if (minutes >= 60) {
                "%d:%02d:%02d".format(minutes / 60, minutes % 60, seconds)
            } else {
                "%d:%02d".format(minutes, seconds)
            }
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
