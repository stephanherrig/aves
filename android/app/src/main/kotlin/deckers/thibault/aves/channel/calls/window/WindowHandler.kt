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
    private var hdrDecoder: android.media.MediaCodec? = null
    private var customHdrHeadroom: Float = 4.0f

    private fun startHdr10CodecTrigger(surface: android.view.Surface) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        Thread {
            var encoder: android.media.MediaCodec? = null
            try {
                val width = 64
                val height = 64
                val mime = android.media.MediaFormat.MIMETYPE_VIDEO_HEVC

                val encFormat = android.media.MediaFormat.createVideoFormat(mime, width, height).apply {
                    setInteger(
                        android.media.MediaFormat.KEY_COLOR_FORMAT,
                        android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                    )
                    setInteger(
                        android.media.MediaFormat.KEY_PROFILE,
                        android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
                    )
                    setInteger(android.media.MediaFormat.KEY_BIT_RATE, 250_000)
                    setInteger(android.media.MediaFormat.KEY_FRAME_RATE, 1)
                    setInteger(android.media.MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    setInteger(android.media.MediaFormat.KEY_COLOR_STANDARD, android.media.MediaFormat.COLOR_STANDARD_BT2020)
                    setInteger(android.media.MediaFormat.KEY_COLOR_TRANSFER, android.media.MediaFormat.COLOR_TRANSFER_ST2084)
                    setInteger(android.media.MediaFormat.KEY_COLOR_RANGE, android.media.MediaFormat.COLOR_RANGE_LIMITED)
                }

                encoder = android.media.MediaCodec.createEncoderByType(mime)
                encoder.configure(encFormat, null, null, android.media.MediaCodec.CONFIGURE_FLAG_ENCODE)
                val inputSurface = encoder.createInputSurface()
                encoder.start()

                // 1 Frame über OpenGL/Canvas in das Encoder-Surface zeichnen (helles Weiß)
                val canvas = inputSurface.lockHardwareCanvas()
                canvas.drawColor(android.graphics.Color.WHITE)
                inputSurface.unlockCanvasAndPost(canvas)
                encoder.signalEndOfInputStream()

                val decFormat = android.media.MediaFormat.createVideoFormat(mime, width, height).apply {
                    setInteger(android.media.MediaFormat.KEY_COLOR_STANDARD, android.media.MediaFormat.COLOR_STANDARD_BT2020)
                    setInteger(android.media.MediaFormat.KEY_COLOR_TRANSFER, android.media.MediaFormat.COLOR_TRANSFER_ST2084)
                    setInteger(android.media.MediaFormat.KEY_COLOR_RANGE, android.media.MediaFormat.COLOR_RANGE_LIMITED)
                }

                val decoder = android.media.MediaCodec.createDecoderByType(mime)
                decoder.configure(decFormat, surface, null, 0)
                decoder.start()
                hdrDecoder = decoder

                val encInfo = android.media.MediaCodec.BufferInfo()
                val decInfo = android.media.MediaCodec.BufferInfo()
                var encDone = false
                var frameRendered = false
                val deadline = System.currentTimeMillis() + 2000L

                while (!frameRendered && System.currentTimeMillis() < deadline) {
                    if (!encDone) {
                        val outIdx = encoder.dequeueOutputBuffer(encInfo, 10_000L)
                        if (outIdx >= 0) {
                            val encodedBuf = encoder.getOutputBuffer(outIdx)
                            val inIdx = decoder.dequeueInputBuffer(10_000L)
                            if (inIdx >= 0 && encodedBuf != null) {
                                val decInBuf = decoder.getInputBuffer(inIdx)
                                decInBuf?.clear()
                                decInBuf?.put(encodedBuf)
                                decoder.queueInputBuffer(
                                    inIdx,
                                    0,
                                    encInfo.size,
                                    encInfo.presentationTimeUs,
                                    encInfo.flags
                                )
                            }
                            encoder.releaseOutputBuffer(outIdx, false)
                            if ((encInfo.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                encDone = true
                            }
                        }
                    }

                    val decOutIdx = decoder.dequeueOutputBuffer(decInfo, 10_000L)
                    if (decOutIdx >= 0) {
                        // render = true -> schiebt den 10-Bit PQ-Buffer auf das SurfaceView!
                        decoder.releaseOutputBuffer(decOutIdx, true)
                        if (decInfo.size > 0) {
                            frameRendered = true
                        }
                    }
                }
                inputSurface.release()
            } catch (e: Throwable) {
                Log.w(LOG_TAG, "HDR10 codec trigger failed: ${e.message}")
            } finally {
                try {
                    encoder?.stop()
                    encoder?.release()
                } catch (_: Throwable) {}
            }
        }.start()
    }

    private fun stopHdr10CodecTrigger() {
        try {
            hdrDecoder?.stop()
            hdrDecoder?.release()
        } catch (_: Throwable) {}
        hdrDecoder = null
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
            if (hdrTriggerView != null) return

            val sv = android.view.SurfaceView(act).apply {
                layoutParams = android.widget.FrameLayout.LayoutParams(16, 16)
                setZOrderMediaOverlay(true)
                holder.addCallback(object : android.view.SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: android.view.SurfaceHolder) {
                        startHdr10CodecTrigger(holder.surface)
                    }

                    override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, width: Int, height: Int) {}

                    override fun surfaceDestroyed(holder: android.view.SurfaceHolder) {
                        stopHdr10CodecTrigger()
                    }
                })
            }
            rootView.addView(sv)
            hdrTriggerView = sv
        } else {
            stopHdr10CodecTrigger()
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

        if (display.isHdrSdrRatioAvailable) return false

        @Suppress("DEPRECATION")
        val caps = display.hdrCapabilities ?: return false
        @Suppress("DEPRECATION")
        return caps.supportedHdrTypes.isNotEmpty()
    }
}
