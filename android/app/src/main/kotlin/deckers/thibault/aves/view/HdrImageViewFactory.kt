package deckers.thibault.aves.view

import android.content.Context
import android.graphics.Bitmap
import android.graphics.HardwareRenderer
import android.graphics.ImageDecoder
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RenderNode
import android.hardware.DataSpace
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.view.SurfaceControl
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformView
import io.flutter.plugin.platform.PlatformViewFactory
import kotlin.math.max
import kotlin.math.min

class HdrImageViewFactory : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
    override fun create(context: Context, viewId: Int, args: Any?): PlatformView {
        val params = args as? Map<*, *>
        val uriString = params?.get("uri") as? String
        return HdrImagePlatformView(context, uriString)
    }

    companion object {
        const val VIEW_TYPE = "deckers.thibault/aves/hdr_image_view"
    }
}

private class HdrImagePlatformView(
    context: Context,
    uriString: String?,
) : PlatformView {
    private var decodedBitmap: Bitmap? = null
    private var hardwareRenderer: HardwareRenderer? = null
    private var renderNode: RenderNode? = null

    private val surfaceView = SurfaceView(context).apply {
        setZOrderMediaOverlay(true)
        holder.setFormat(PixelFormat.RGBA_F16)
        holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                renderHdrBitmap(holder)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                renderHdrBitmap(holder)
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                cleanupRenderer()
            }
        })
    }

    init {
        if (!uriString.isNullOrEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                var uri = Uri.parse(uriString)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.scheme == "content") {
                    try {
                        uri = MediaStore.setRequireOriginal(uri)
                    } catch (_: Throwable) {}
                }
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                decodedBitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_HARDWARE
                    val maxDim = max(info.size.width, info.size.height)
                    if (maxDim > 2560) {
                        val scale = 2560.0 / maxDim
                        decoder.setTargetSize(
                            (info.size.width * scale).toInt(),
                            (info.size.height * scale).toInt()
                        )
                    }
                }
            } catch (e: Throwable) {
                Log.w("HdrImagePlatformView", "Failed to decode HDR bitmap for $uriString: ${e.message}")
            }
        }
    }

    private fun renderHdrBitmap(holder: SurfaceHolder) {
        val bmp = decodedBitmap ?: return
        val surface = holder.surface
        if (!surface.isValid || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return

        val width = surfaceView.width
        val height = surfaceView.height
        if (width <= 0 || height <= 0) return

        try {
            SurfaceControl.Transaction()
                .setDataSpace(surfaceView.surfaceControl, DataSpace.DATASPACE_SCRGB_LINEAR)
                .setExtendedRangeBrightness(surfaceView.surfaceControl, 1.0f, 4.0f)
                .apply()

            cleanupRenderer()

            val node = RenderNode("HdrImageNode").apply {
                setPosition(0, 0, width, height)
            }
            val canvas = node.beginRecording(width, height)
            val scale = min(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
            val dstW = (bmp.width * scale).toInt()
            val dstH = (bmp.height * scale).toInt()
            val left = (width - dstW) / 2
            val top = (height - dstH) / 2
            canvas.drawBitmap(bmp, null, Rect(left, top, left + dstW, top + dstH), null)
            node.endRecording()

            val renderer = HardwareRenderer().apply {
                setSurface(surface)
                setContentRoot(node)
                setColorMode(android.content.pm.ActivityInfo.COLOR_MODE_HDR)
                createRenderRequest()
                    .setWaitForPresent(true)
                    .syncAndDraw()
            }

            renderNode = node
            hardwareRenderer = renderer
        } catch (e: Throwable) {
            Log.w("HdrImagePlatformView", "HardwareRenderer failed: ${e.message}")
        }
    }

    private fun cleanupRenderer() {
        try {
            hardwareRenderer?.destroy()
        } catch (_: Throwable) {}
        hardwareRenderer = null
        renderNode = null
    }

    override fun getView(): View = surfaceView

    override fun dispose() {
        cleanupRenderer()
        decodedBitmap?.recycle()
        decodedBitmap = null
    }
}
