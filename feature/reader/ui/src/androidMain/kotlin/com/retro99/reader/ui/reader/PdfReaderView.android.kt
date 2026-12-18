package com.retro99.reader.ui.reader

import com.retro99.base.ui.replay.noSessionReplay
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalDensity
import com.github.barteksc.pdfviewer.PDFView
import com.retro99.reader.domain.pen.PenStrokeRepository
import com.retro99.reader.ui.pen.LocalPenMode
import com.retro99.reader.ui.pen.PdfPenController
import com.retro99.reader.ui.pen.PenInputView
import org.koin.compose.koinInject
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentContainerView
import androidx.fragment.app.commit
import androidx.fragment.app.commitNow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.repeatOnLifecycle
import com.retro99.reader.ui.model.PdfPosition
import com.retro99.reader.ui.navigator.AndroidBookController
import com.retro99.reader.ui.navigator.pdfLocator
import com.retro99.reader.ui.navigator.pdfPageCount
import com.retro99.reader.ui.publication.PublicationState
import org.readium.adapter.pdfium.navigator.PdfiumEngineProvider
import org.readium.adapter.pdfium.navigator.PdfiumPreferences
import org.readium.r2.navigator.pdf.PdfNavigatorFactory
import org.readium.r2.navigator.pdf.PdfNavigatorFragment
import org.readium.r2.navigator.preferences.Fit
import org.readium.r2.shared.ExperimentalReadiumApi

/**
 * A PDF in Readium's PDF navigator with PDFium (plan P1). The design's default view: pages
 * scrolled top to bottom, fit to the width, 8dp apart. Pinch and double-tap zoom are PDFium's own.
 */
@OptIn(ExperimentalReadiumApi::class)
@Composable
internal fun PdfReaderView(
    bookUuid: String,
    activity: FragmentActivity,
    publicationState: PublicationState,
    controller: AndroidBookController?,
    modifier: Modifier,
) {
    // The EPUB tag prefix, so MainActivity's restored-fragment cleanup removes this one too.
    val tag = remember(bookUuid) { "epub_navigator_pdf_$bookUuid" }
    val publication = publicationState.publication?.publication ?: return
    // Ink on the pages: the controller draws in the PDF view's own pass and catches the pen's touches.
    val penMode = LocalPenMode.current
    val repository = koinInject<PenStrokeRepository>()
    val density = LocalDensity.current.density
    val pen = remember(bookUuid, penMode) { penMode?.let { PdfPenController(bookUuid, repository, it, density) } }
    DisposableEffect(pen) {
        penMode?.available = true
        onDispose {
            penMode?.available = false
            penMode?.active = false
            pen?.close()
        }
    }
    val penLifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(pen, penLifecycle) {
        if (pen != null) {
            pen.load()
            penLifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { pen.observeStore() }
        }
    }
    // Whatever was drawn is stored before the app can be killed in the background.
    DisposableEffect(pen, penLifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) pen?.flush()
        }
        penLifecycle.addObserver(observer)
        onDispose {
            penLifecycle.removeObserver(observer)
            pen?.flush()
        }
    }
    val factory = remember(publication, pen) {
        val listener = pen?.let { controller ->
            object : PdfiumEngineProvider.Listener {
                override fun onConfigurePdfView(configurator: PDFView.Configurator) {
                    configurator.onDrawAll(controller.drawListener)
                }
            }
        }
        PdfNavigatorFactory(publication, PdfiumEngineProvider(listener = listener))
    }
    val containerId = remember { View.generateViewId() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateAsState()

    DisposableEffect(bookUuid, lifecycleOwner) {
        onDispose {
            controller?.close()
            activity.supportFragmentManager.findFragmentByTag(tag)?.let { fragment ->
                activity.supportFragmentManager.commit(allowStateLoss = true) { remove(fragment) }
            }
        }
    }

    AndroidView(
        // Session replay is a screenshot, and PostHog reads the Compose mask: the PDF page is the book's text.
        modifier = modifier.noSessionReplay().fillMaxSize(),
        factory = { context ->
            FrameLayout(context).apply {
                this.tag = SESSION_REPLAY_NO_CAPTURE_TAG
                addView(FragmentContainerView(context).apply { id = containerId }, matchParent())
                // Above the document, so the pen sees a touch first; it lets the rest fall through.
                pen?.let { addView(PenInputView(context, it), matchParent()) }
            }
        },
        update = { root ->
            val container = root.findViewById<FragmentContainerView>(containerId)
            val fragmentManager = activity.supportFragmentManager
            if (!lifecycleState.isAtLeast(Lifecycle.State.CREATED) ||
                fragmentManager.isStateSaved || activity.isFinishing || activity.isDestroyed
            ) {
                return@AndroidView
            }
            if (fragmentManager.findFragmentByTag(tag) == null) {
                val position = publicationState.position
                val page = PdfPosition.page(position?.position, position?.totalProgression, publication.pdfPageCount())
                fragmentManager.fragmentFactory = factory.createFragmentFactory(
                    initialLocator = publication.pdfLocator(page),
                    initialPreferences = PdfiumPreferences(fit = Fit.WIDTH, scroll = true, pageSpacing = 8.0),
                )
                fragmentManager.commitNow(allowStateLoss = true) {
                    add(container.id, PdfNavigatorFragment::class.java, null, tag)
                }
            }
            (fragmentManager.findFragmentByTag(tag) as? PdfNavigatorFragment<*, *>)?.let { navigator ->
                controller?.initPdf(navigator, publication)
                pen?.pdfView = container.findPdfView()
            }
        },
    )
}

private fun matchParent() = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

private fun View.findPdfView(): PDFView? = when (this) {
    is PDFView -> this
    is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findPdfView() }
    else -> null
}
