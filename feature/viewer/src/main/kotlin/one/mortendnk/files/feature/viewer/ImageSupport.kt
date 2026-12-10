/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.viewer

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.buffer
import okio.source
import one.mortendnk.files.core.filesystem.FileTypes

/** Coil support for [ViewerSource]: streams the image from wherever it lives. */
class ViewerSourceFetcher(private val data: ViewerSource, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        SourceFetchResult(
            source = ImageSource(data.open().source().buffer(), options.fileSystem),
            mimeType = FileTypes.fromName(data.name).mimeType,
            dataSource = if (data.localFile != null) DataSource.DISK else DataSource.NETWORK,
        )
    }

    class Factory : Fetcher.Factory<ViewerSource> {
        override fun create(data: ViewerSource, options: Options, imageLoader: ImageLoader): Fetcher = ViewerSourceFetcher(data, options)
    }
}

class ViewerSourceKeyer : Keyer<ViewerSource> {
    override fun key(data: ViewerSource, options: Options): String = when (data) {
        is ViewerSource.Fs -> "viewer:${data.path.serialize()}:${data.size}"
        is ViewerSource.Content -> "viewer:${data.uri}"
    }
}

/** Pinch to zoom, drag to pan when zoomed, double tap to toggle 2.5×. Reports zoom so a pager can stop swiping. */
@Composable
fun Modifier.zoomable(onZoomedChange: (Boolean) -> Unit = {}): Modifier {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val animated by animateFloatAsState(scale, label = "zoom")
    fun clamp(o: Offset, s: Float): Offset {
        val maxX = (size.width * (s - 1)) / 2
        val maxY = (size.height * (s - 1)) / 2
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }
    return this
        .onSizeChanged { size = it }
        .pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { tap ->
                if (scale > 1f) {
                    scale = 1f; offset = Offset.Zero
                } else {
                    scale = 2.5f
                    val center = Offset(size.width / 2f, size.height / 2f)
                    offset = clamp((center - tap) * 1.5f, 2.5f)
                }
                onZoomedChange(scale > 1f)
            })
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val event = awaitPointerEvent()
                    val zoom = event.calculateZoom()
                    val pan = event.calculatePan()
                    val multiTouch = event.changes.size > 1
                    if (multiTouch || scale > 1f) {
                        val newScale = (scale * zoom).coerceIn(1f, 8f)
                        offset = if (newScale == 1f) Offset.Zero else clamp(offset + pan, newScale)
                        if (newScale != scale) {
                            scale = newScale
                            onZoomedChange(scale > 1f)
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                } while (event.changes.any { it.pressed })
            }
        }
        .graphicsLayer {
            scaleX = animated
            scaleY = animated
            translationX = offset.x
            translationY = offset.y
        }
}
