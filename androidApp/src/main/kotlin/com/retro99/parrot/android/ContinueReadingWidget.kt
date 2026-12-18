package com.retro99.parrot.android

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.github.michaelbull.result.get
import com.retro99.base.deeplink.DeepLinkUriBuilder
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ThemeMode
import com.retro99.base.ui.compose.colors
import com.retro99.base.ui.compose.resolveEmberMode
import com.retro99.base.ui.platform.isEinkDisplay
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.usecase.ObserveCurrentlyReadingUseCase
import com.retro99.statistics.domain.usecase.GetReadingStreakUseCase
import com.retro99.translations.StringRes
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import resources.translations.continue_reading_title

/**
 * "Continue reading" home-screen widget: the book being read, its cover, progress and the
 * reading streak. A tap opens the book through the app's reader deep link.
 *
 * It refreshes when the continue-reading book or its whole-percent progress changes (the reader
 * saves the position as pages turn), when the app goes to the background and on the system's
 * 30-minute update period.
 */
class ContinueReadingWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        refresh(context)
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "parrot-continue-reading-widget"

        /** Redraws every placed widget; does nothing when none is placed. */
        fun refresh(context: Context) {
            if (widgetIds(context).isEmpty()) return
            // A worker, not the receiver: reading the cover can take longer than a broadcast may.
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<ContinueReadingWidgetWorker>().build(),
            )
        }

        /** Redraws whenever the continue-reading book or its shown percent changes, while the process lives. */
        fun followCurrentlyReading(context: Context, observeCurrentlyReading: ObserveCurrentlyReadingUseCase) {
            val appContext = context.applicationContext
            MainScope().launch {
                // drop(1): the saved target at start is what the widget already shows.
                observeCurrentlyReading()
                    .distinctUntilChangedBy { it?.let { book -> book.bookUuid to percentOf(book) } }
                    .drop(1)
                    .collect { refresh(appContext) }
            }
        }

        /** The reader's and the home card's own percent (floored), so all three agree. */
        internal fun percentOf(book: CurrentlyReadingDomainModel): Int = book.shownPercent

        internal fun widgetIds(context: Context): IntArray = AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, ContinueReadingWidget::class.java))
    }
}

/** Builds the widget's views from the reader's currently-reading book and the statistics streak. */
class ContinueReadingWidgetWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {

    private val observeCurrentlyReading: ObserveCurrentlyReadingUseCase by inject()
    private val getReadingStreak: GetReadingStreakUseCase by inject()
    private val preferences: Preferences by inject()

    override suspend fun doWork(): Result {
        val context = applicationContext
        val ids = ContinueReadingWidget.widgetIds(context)
        if (ids.isEmpty()) return Result.success()
        // The observed book carries the newest saved position; the stored target keeps its first-minute progress.
        val book = observeCurrentlyReading().first()
        val streak = getReadingStreak().get()?.currentStreak ?: 0
        val views = buildViews(context, book, streak)
        AppWidgetManager.getInstance(context).updateAppWidget(ids, views)
        return Result.success()
    }

    private suspend fun buildViews(context: Context, book: CurrentlyReadingDomainModel?, streak: Int): RemoteViews {
        val isSystemDark = context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        // The same choice App() makes, so the widget matches the app's Night, Day or E-ink look.
        val mode = resolveEmberMode(
            themeMode = ThemeMode.fromKey(preferences.getStringOrNull(PreferencesKey.ThemeMode)),
            isSystemDark = isSystemDark,
            isEinkDevice = isEinkDisplay(),
        )
        val colors = mode.colors()
        val views = RemoteViews(context.packageName, R.layout.widget_continue_reading)
        views.setInt(R.id.widget_background, "setColorFilter", colors.bg.toArgb())
        views.setViewVisibility(R.id.widget_border, if (mode == EmberMode.Eink) View.VISIBLE else View.GONE)
        views.setTextColor(R.id.widget_label, colors.ink2.toArgb())
        views.setTextColor(R.id.widget_title, colors.ink.toArgb())
        views.setTextColor(R.id.widget_detail, colors.ink2.toArgb())
        views.setTextViewText(R.id.widget_label, getString(StringRes.continue_reading_title))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setColorStateList(R.id.widget_progress, "setProgressTintList", ColorStateList.valueOf(colors.accent.toArgb()))
            views.setColorStateList(R.id.widget_progress, "setProgressBackgroundTintList", ColorStateList.valueOf(colors.track.toArgb()))
        }

        val streakText = if (streak > 0) {
            context.resources.getQuantityString(R.plurals.widget_continue_reading_streak, streak, streak)
        } else {
            null
        }
        if (book == null) {
            views.setTextViewText(R.id.widget_title, context.getString(R.string.widget_continue_reading_empty))
            views.setViewVisibility(R.id.widget_progress, View.GONE)
            views.setViewVisibility(R.id.widget_detail, if (streakText == null) View.GONE else View.VISIBLE)
            views.setTextViewText(R.id.widget_detail, streakText)
            views.setImageViewResource(R.id.widget_cover, R.mipmap.ic_launcher)
            views.setOnClickPendingIntent(R.id.widget_root, openIntent(context, Intent(context, MainActivity::class.java)))
            return views
        }

        val percent = ContinueReadingWidget.percentOf(book)
        views.setTextViewText(R.id.widget_title, book.bookTitle)
        views.setViewVisibility(R.id.widget_progress, View.VISIBLE)
        views.setProgressBar(R.id.widget_progress, 100, percent, false)
        views.setViewVisibility(R.id.widget_detail, View.VISIBLE)
        views.setTextViewText(
            R.id.widget_detail,
            listOfNotNull(context.getString(R.string.widget_continue_reading_percent, percent), streakText).joinToString(" · "),
        )
        val cover = loadCover(context, book.coverUrl)
        if (cover != null) {
            views.setImageViewBitmap(R.id.widget_cover, cover)
        } else {
            views.setImageViewResource(R.id.widget_cover, R.mipmap.ic_launcher)
        }
        val readerUri = DeepLinkUriBuilder.buildReaderUri(book.serverId, book.bookUuid, book.bookType.value)
        val open = Intent(Intent.ACTION_VIEW, Uri.parse(readerUri), context, MainActivity::class.java)
        views.setOnClickPendingIntent(R.id.widget_root, openIntent(context, open))
        return views
    }

    private suspend fun loadCover(context: Context, coverUrl: String?): android.graphics.Bitmap? {
        if (coverUrl == null) return null
        return try {
            val request = ImageRequest.Builder(context)
                .data(coverUrl)
                // RemoteViews carries the bitmap across processes: keep it small and in software.
                .size(COVER_WIDTH_PX, COVER_HEIGHT_PX)
                .allowHardware(false)
                .build()
            (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun openIntent(context: Context, intent: Intent): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private companion object {
        const val COVER_WIDTH_PX = 168
        const val COVER_HEIGHT_PX = 252
    }
}
