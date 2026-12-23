package deckers.thibault.aves.view

import android.content.Context
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Log
import android.view.View
import android.widget.ImageView
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformView
import io.flutter.plugin.platform.PlatformViewFactory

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
    private val imageView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    init {
        if (!uriString.isNullOrEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val uri = Uri.parse(uriString)
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                val bitmap = ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                    // Hardware-Allocation ist zwingend für native Gainmap-Wiedergabe auf Android 14+
                    decoder.allocator = ImageDecoder.ALLOCATOR_HARDWARE
                }
                imageView.setImageBitmap(bitmap)
            } catch (e: Throwable) {
                Log.w("HdrImagePlatformView", "Failed to decode HDR bitmap for $uriString: ${e.message}")
            }
        }
    }

    override fun getView(): View = imageView

    override fun dispose() {
        imageView.setImageDrawable(null)
    }
}
