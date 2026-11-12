package com.dong.homeworkbuddy.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import com.dong.homeworkbuddy.feature.check.PhotoImage
import java.io.File

// The same zoom as CheckFlowScreen and ParentModeScreen. Their copies are private, and the M3 task
// does not change those files, so the new screens use this shared one.

/** Pinch to zoom (1× to 5×), drag to move, double tap to zoom in or back out. */
@Composable
fun ZoomablePhoto(file: File, contentDescription: String, modifier: Modifier = Modifier) {
    var scale by remember(file) { mutableFloatStateOf(1f) }
    var offset by remember(file) { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }

    // Keep the photo inside the box: it can move at most half of the extra size from zooming.
    fun clamp(value: Offset, zoom: Float): Offset {
        val maxX = size.width * (zoom - 1f) / 2f
        val maxY = size.height * (zoom - 1f) / 2f
        return Offset(value.x.coerceIn(-maxX, maxX), value.y.coerceIn(-maxY, maxY))
    }
    val transformState = rememberTransformableState { centroid, zoomChange, panChange, _ ->
        val newScale = (scale * zoomChange).coerceIn(1f, 5f)
        // Zoom around the point between the fingers: that point stays under the fingers.
        val fromCenter = centroid - Offset(size.width / 2f, size.height / 2f)
        val zoomed = fromCenter - (fromCenter - offset) * (newScale / scale)
        offset = clamp(zoomed + panChange, newScale)
        scale = newScale
    }
    Box(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .clipToBounds()
            .onSizeChanged { size = it }
            .pointerInput(file) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                        }
                    },
                )
            }
            .transformable(transformState),
    ) {
        PhotoImage(
            file,
            maxEdgePx = 2400,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
        )
    }
}
