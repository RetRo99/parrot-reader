package com.retro99.base.ui.compose

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.retro99.analytics.api.Analytics
import com.retro99.base.CoverOverrideUrl
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.analytics.api.DiagnosticContext
import org.jetbrains.compose.resources.DrawableResource
import org.koin.compose.koinInject

@Composable
fun CoilImage(
    data: Any?,
    cacheKey: String?,
    modifier: Modifier = Modifier,
    placeholder: DrawableResource? = null,
    onState: ((AsyncImagePainter.State) -> Unit)? = null,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Fit,
) {
    // Coil rejects a request with no data (NullRequestDataException); a missing cover is not a load.
    if (data == null && placeholder == null) {
        Spacer(modifier)
        return
    }
    val analytics = koinInject<Analytics>()
    val imageFailureReportGate = remember(data, cacheKey) { ImageFailureReportGate() }

    // An edited cover's address changes with every save; callers key covers by book.
    val key = if (CoverOverrideUrl.isOverride(data)) data as String else cacheKey
    val imageRequest = ImageRequest.Builder(LocalPlatformContext.current)
        .data(data ?: placeholder)
        .crossfade(true)
        .apply {
            if (key != null) {
                memoryCacheKey(key)
                diskCacheKey(key)
            }
        }
        .build()

    AsyncImage(
        // PostHog's image switch masks only nodes that carry a content description: every loaded image carries its own mask.
        modifier = modifier.noSessionReplay(),
        model = imageRequest,
        contentDescription = contentDescription,
        contentScale = contentScale,
        onState = { state ->
            onState?.invoke(state)
            if (state is AsyncImagePainter.State.Error) {
                val throwable = state.result.throwable
                if (imageFailureReportGate.shouldReport(throwable)) {
                    analytics.logException(
                        throwable = throwable,
                        context = DiagnosticContext(
                            screen = "shared_image",
                            action = "load_image",
                            operation = "image_load",
                            stage = "terminal",
                            outcome = "failed",
                            reasonCode = "image_processing_failed",
                        ),
                    )
                }
            }
        },
    )
}
