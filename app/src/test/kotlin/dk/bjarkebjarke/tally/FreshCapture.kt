package dk.bjarkebjarke.tally

import android.graphics.Bitmap
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.media.ImageReader
import android.view.View
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.test.platform.graphics.HardwareRendererCompat
import kotlin.math.roundToInt

/**
 * Issue 448: captures the node as its view tree draws it now, in a renderer of its own.
 *
 * `captureToImage` cannot promise that under Robolectric (NATIVE graphics, SDK 37). From SDK 37 Robolectric always runs
 * real draw traversals, so PixelCopy copies the window's last drawn frame, and Compose skips its forced redraw under
 * Robolectric. HWUI can drop the window frame that first draws new content as "already drawn": Robolectric 4.18.1
 * converts frame vsyncs to host time, a frame can then land 2 ms or more before the previous one, and its same-vsync
 * guard (an absolute 2 ms window) does not force that frame. The window then keeps its earlier frame, and the capture
 * shows only the window background. A new [HardwareRenderer] has drawn no frame, so it has none to call this one a
 * repeat of; the sync result is checked anyway, so a dropped frame fails loudly instead of reading as a blank capture.
 * Limits: no light source is set, so elevation shadows are not drawn as on a device, and only the node's own window is
 * drawn (no popups or dialogs).
 */
fun SemanticsNodeInteraction.captureFreshFrame(): Bitmap {
    val node = fetchSemanticsNode("captureFreshFrame: no node to capture")
    val frame = (checkNotNull(node.root) as ViewRootForTest).view.rootView.drawFreshFrame()
    val bounds = node.boundsInWindow
    // R1-01 on PR 500: round each edge, then clamp to the frame, so the crop never reaches past it.
    val left = bounds.left.roundToInt().coerceIn(0, frame.width - 1)
    val top = bounds.top.roundToInt().coerceIn(0, frame.height - 1)
    val right = bounds.right.roundToInt().coerceIn(left + 1, frame.width)
    val bottom = bounds.bottom.roundToInt().coerceIn(top + 1, frame.height)
    val crop = Bitmap.createBitmap(frame, left, top, right - left, bottom - top)
    if (crop !== frame) frame.recycle()
    return crop
}

/** Records this view's tree into a new render node and draws it with a new renderer into an [ImageReader]. */
private fun View.drawFreshFrame(): Bitmap {
    val content = RenderNode("captureFreshFrame")
    content.setPosition(0, 0, width, height)
    val canvas = content.beginRecording(width, height)
    try {
        draw(canvas)
    } finally {
        content.endRecording()
    }
    // HWUI drawing may be off (OverhangMarkTest turns it off); captureToImage turns it on to copy, and so does this.
    val drawing = HardwareRendererCompat.isDrawingEnabled()
    HardwareRendererCompat.setDrawingEnabled(true)
    try {
        return ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 1).use { it.drawFrame(content) }
    } finally {
        HardwareRendererCompat.setDrawingEnabled(drawing)
        content.discardDisplayList()
    }
}

private fun ImageReader.drawFrame(content: RenderNode): Bitmap {
    val renderer = HardwareRenderer()
    try {
        renderer.setSurface(surface)
        renderer.setContentRoot(content)
        val sync = renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        check(sync == HardwareRenderer.SYNC_OK) { "captureFreshFrame: HWUI did not draw (sync $sync)" }
        return acquireNextImage().use { image ->
            val plane = image.planes.single()
            check(plane.rowStride == width * plane.pixelStride) { "captureFreshFrame: padded rows" }
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(plane.buffer) }
        }
    } finally {
        renderer.destroy()
    }
}
