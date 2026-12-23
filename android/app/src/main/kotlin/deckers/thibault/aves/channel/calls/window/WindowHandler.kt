package deckers.thibault.aves.channel.calls.window

import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.os.Build
import android.provider.Settings
import android.util.Log
import deckers.thibault.aves.channel.calls.Coresult
import deckers.thibault.aves.utils.LogUtils
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

abstract class WindowHandler(private val contextWrapper: ContextWrapper) : MethodChannel.MethodCallHandler {
    private var customHdrHeadroom: Float = 4.0f
    private var hdrActive: Boolean = false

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
                if (hasSuppressedHdrHardware() && hdrActive) {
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
                hdrActive = hdr
                if (!hdr) {
                    customHdrHeadroom = 1.0f
                } else if (headroom != null && headroom > 1.0f) {
                    customHdrHeadroom = headroom.coerceIn(1.0f, 8.0f)
                } else if (customHdrHeadroom <= 1.0f) {
                    customHdrHeadroom = 4.0f
                }
                if (hasSuppressedHdrHardware()) {
                    findActivity(contextWrapper)?.window?.let { win ->
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            win.colorMode = if (hdr) ActivityInfo.COLOR_MODE_HDR else ActivityInfo.COLOR_MODE_DEFAULT
                        }
                    }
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
