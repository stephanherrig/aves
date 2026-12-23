package deckers.thibault.aves.channel.calls.window

import android.content.ContextWrapper
import android.provider.Settings
import android.util.Log
import deckers.thibault.aves.channel.calls.Coresult
import deckers.thibault.aves.utils.LogUtils
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import android.content.pm.ActivityInfo
import android.hardware.DataSpace
import android.os.Build
import android.view.SurfaceControl
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.FrameLayout

abstract class WindowHandler(private val contextWrapper: ContextWrapper) : MethodChannel.MethodCallHandler {
    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "isActivity" -> Coresult.safe(call, result, ::isActivity)
            "keepScreenOn" -> Coresult.safe(call, result, ::keepScreenOn)
            "secureScreen" -> Coresult.safe(call, result, ::secureScreen)
            "isCrossWindowBlurEnabled" -> Coresult.safe(call, result, ::isCrossWindowBlurEnabled)
            "isInMultiWindowMode" -> Coresult.safe(call, result, ::isInMultiWindowMode)
            "isInPictureInPictureMode" -> Coresult.safe(call, result, ::isInPictureInPictureMode)
            "isRotationLocked" -> Coresult.safe(call, result, ::isRotationLocked)
            "getOrientation" -> Coresult.safe(call, result, ::getOrientation)
            "requestOrientation" -> Coresult.safe(call, result, ::requestOrientation)
            "isCutoutAware" -> Coresult.safe(call, result, ::isCutoutAware)
            "getCutoutInsets" -> Coresult.safe(call, result, ::getCutoutInsets)

            "supportsWideGamut" -> Coresult.safe(call, result, ::supportsWideGamut)
            "supportsHdr" -> {
                if (hasSuppressedHdrHardware()) {
                    result.success(true)
                } else {
                    Coresult.safe(call, result, ::supportsHdr)
                }
            }
            "isInWideColorGamutMode" -> Coresult.safe(call, result, ::isInWideColorGamutMode)
            "isInHdrMode" -> {
                if (hasSuppressedHdrHardware() && hdrTriggerView != null) {
                    result.success(true)
                } else {
                    Coresult.safe(call, result, ::isInHdrMode)
                }
            }
            "getDisplayHdrSdrRatio" -> {
                if (hasSuppressedHdrHardware()) {
                    result.success(customHdrHeadroom.toDouble())
                } else {
                    Coresult.safe(call, result, ::getDisplayHdrSdrRatio)
                }
            }
            "getDesiredHdrHeadroom" -> {
                if (hasSuppressedHdrHardware()) {
                    result.success(customHdrHeadroom.toDouble())
                } else {
                    Coresult.safe(call, result, ::getDesiredHdrHeadroom)
                }
            }
            "setColorMode" -> {
                val hdr = call.argument<Boolean>("hdr") == true
                val headroom = call.argument<Number>("desiredHdrHeadroom")?.toFloat()
                if (!hdr) {
                    customHdrHeadroom = 1.0f
                } else if (headroom != null) {
                    customHdrHeadroom = if (headroom <= 1.0f) 1.0f else headroom.coerceIn(1.0f, 8.0f)
                }
                if (hasSuppressedHdrHardware()) {
                    updateSamsungHdrWorkaround(hdr)
                    result.success(null)
                } else {
                    Coresult.safe(call, result, ::setColorMode)
                }
            }
            "startGlobalDrag" -> Coresult.safe(call, result, ::startGlobalDrag)
            else -> result.notImplemented()
        }
    }

    abstract fun isActivity(call: MethodCall, result: MethodChannel.Result)

    abstract fun keepScreenOn(call: MethodCall, result: MethodChannel.Result)

    abstract fun secureScreen(call: MethodCall, result: MethodChannel.Result)

    abstract fun isCrossWindowBlurEnabled(call: MethodCall, result: MethodChannel.Result)

    abstract fun isInMultiWindowMode(call: MethodCall, result: MethodChannel.Result)

    abstract fun isInPictureInPictureMode(call: MethodCall, result: MethodChannel.Result)

    private fun isRotationLocked(@Suppress("unused_parameter") call: MethodCall, result: MethodChannel.Result) {
        var locked = false
        try {
            locked = Settings.System.getInt(contextWrapper.contentResolver, Settings.System.ACCELEROMETER_ROTATION) == 0
        } catch (e: Exception) {
            Log.w(LOG_TAG, "failed to get settings with error=${e.message}", null)
        }
        result.success(locked)
    }

    abstract fun getOrientation(call: MethodCall, result: MethodChannel.Result)

    abstract fun requestOrientation(call: MethodCall, result: MethodChannel.Result)

    abstract fun isCutoutAware(call: MethodCall, result: MethodChannel.Result)

    abstract fun getCutoutInsets(call: MethodCall, result: MethodChannel.Result)

    abstract fun supportsWideGamut(call: MethodCall, result: MethodChannel.Result)

    abstract fun supportsHdr(call: MethodCall, result: MethodChannel.Result)

    abstract fun isInWideColorGamutMode(call: MethodCall, result: MethodChannel.Result)

    abstract fun isInHdrMode(call: MethodCall, result: MethodChannel.Result)

    abstract fun getDisplayHdrSdrRatio(call: MethodCall, result: MethodChannel.Result)

    abstract fun getDesiredHdrHeadroom(call: MethodCall, result: MethodChannel.Result)

    abstract fun setColorMode(call: MethodCall, result: MethodChannel.Result)

    abstract fun startGlobalDrag(call: MethodCall, result: MethodChannel.Result)

    companion object {
        private val LOG_TAG = LogUtils.createTag<WindowHandler>()
        const val CHANNEL = "deckers.thibault/aves/window"
    }

    private var hdrTriggerView: android.view.SurfaceView? = null
    private var hdrImageWriter: android.media.ImageWriter? = null
    private var customHdrHeadroom: Float = 4.0f

    private fun findFlutterSurfaceView(view: android.view.View): android.view.SurfaceView? {
        if (view is android.view.SurfaceView && view !== hdrTriggerView) {
            return view
        }
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findFlutterSurfaceView(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun applyHdrToFlutterSurface(rootView: android.view.ViewGroup, enableHdr: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val flutterSv = findFlutterSurfaceView(rootView) ?: return
        if (!flutterSv.holder.surface.isValid) return

        val sc = flutterSv.surfaceControl
        val tx = android.view.SurfaceControl.Transaction()
        if (enableHdr) {
            tx.setDataSpace(sc, android.hardware.DataSpace.DATASPACE_SCRGB_LINEAR)
                .setExtendedRangeBrightness(sc, customHdrHeadroom, customHdrHeadroom)
        } else {
            tx.setDataSpace(sc, android.hardware.DataSpace.DATASPACE_SRGB)
                .setExtendedRangeBrightness(sc, 1.0f, 1.0f)
        }
        tx.apply()
    }

    private fun updateSamsungHdrWorkaround(enableHdr: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val act = findActivity(contextWrapper) ?: return
        val rootView = act.window.decorView as? android.view.ViewGroup ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            act.window.colorMode = if (enableHdr) {
                ActivityInfo.COLOR_MODE_HDR
            } else {
                ActivityInfo.COLOR_MODE_DEFAULT
            }
        }

        if (enableHdr) {
            hdrTriggerView?.let { existingView ->
                if (existingView.holder.surface.isValid) {
                    android.view.SurfaceControl.Transaction()
                        .setDataSpace(existingView.surfaceControl, android.hardware.DataSpace.DATASPACE_BT2020_PQ)
                        .setExtendedRangeBrightness(existingView.surfaceControl, customHdrHeadroom, customHdrHeadroom)
                        .apply()
                }
                return
            }

            val sv = android.view.SurfaceView(act).apply {
                layoutParams = android.widget.FrameLayout.LayoutParams(16, 16)
                setZOrderMediaOverlay(true)
                holder.setFormat(android.graphics.PixelFormat.RGBA_1010102)
                holder.addCallback(object : android.view.SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: android.view.SurfaceHolder) {
                        val sc = surfaceControl
                        android.view.SurfaceControl.Transaction()
                            .setDataSpace(sc, android.hardware.DataSpace.DATASPACE_BT2020_PQ)
                            .setExtendedRangeBrightness(sc, customHdrHeadroom, customHdrHeadroom)
                            .apply()

                        try {
                            val writer = android.media.ImageWriter.Builder(holder.surface)
                                .setHardwareBufferFormat(android.hardware.HardwareBuffer.RGBA_1010102)
                                .setDataSpace(android.hardware.DataSpace.DATASPACE_BT2020_PQ)
                                .setMaxImages(2)
                                .build()
                            val img = writer.dequeueInputImage()
                            val plane = img.planes[0]
                            val buffer = plane.buffer
                            for (y in 0 until img.height) {
                                val rowOffset = y * plane.rowStride
                                for (x in 0 until img.width) {
                                    buffer.putInt(rowOffset + x * 4, -1)
                                }
                            }
                            writer.queueInputImage(img)
                            hdrImageWriter = writer
                        } catch (e: Throwable) {
                            Log.w(LOG_TAG, "failed to push HDR trigger frame: ${e.message}")
                        }
                    }

                    override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, width: Int, height: Int) {}

                    override fun surfaceDestroyed(holder: android.view.SurfaceHolder) {
                        hdrImageWriter?.close()
                        hdrImageWriter = null
                    }
                })
            }
            rootView.addView(sv)
            hdrTriggerView = sv
        } else {
            hdrImageWriter?.close()
            hdrImageWriter = null
            hdrTriggerView?.let {
                rootView.removeView(it)
                hdrTriggerView = null
            }
        }
    }

    private fun findActivity(ctx: android.content.Context?): android.app.Activity? {
        var current = ctx
        while (current is android.content.ContextWrapper) {
            if (current is android.app.Activity) return current
            current = current.baseContext
        }
        return current as? android.app.Activity
    }

    private fun hasSuppressedHdrHardware(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        val act = findActivity(contextWrapper) ?: return false
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            act.display
        } else {
            @Suppress("DEPRECATION")
            act.windowManager.defaultDisplay
        } ?: return false

        // Wenn Android die HDR/SDR-Ratio regulär unterstützt, brauchen wir keinen Workaround
        if (display.isHdrSdrRatioAvailable) return false

        @Suppress("DEPRECATION")
        val caps = display.hdrCapabilities ?: return false
        @Suppress("DEPRECATION")
        return caps.supportedHdrTypes.isNotEmpty()
    }

}
