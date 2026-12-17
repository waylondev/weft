package dev.waylon.weft.tv.diag

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import android.view.WindowManager

/**
 * 启动时抓一次设备画像。电视上最需要知道的三件事：
 * 谁在跑（SoC / 内存）、屏幕能显示什么（分辨率、刷新率、HDR）、能硬解什么。
 */
object DeviceProbe {

    fun collect(context: Context) {
        runCatching { Diag.deviceLine = "${Build.MANUFACTURER} ${Build.MODEL}（${Build.DEVICE}）" }
            .onFailure { Diag.deviceLine = "设备信息读取失败" }

        runCatching {
            Diag.socLine = buildString {
                append("芯片       ")
                append(
                    if (Build.VERSION.SDK_INT >= 31 && Build.SOC_MODEL != Build.UNKNOWN) {
                        Build.SOC_MANUFACTURER + " " + Build.SOC_MODEL
                    } else {
                        Build.HARDWARE
                    },
                )
                append(" · ${Runtime.getRuntime().availableProcessors()} 核")
                append(" · ").append(Build.SUPPORTED_ABIS.joinToString("/"))
            }
        }

        runCatching {
            Diag.osLine = "系统       Android ${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）"
        }

        runCatching {
            val dm = context.resources.displayMetrics
            // Application 上下文不属于任何 Display，直接取会抛异常，必须走 WindowManager 的默认屏。
            @Suppress("DEPRECATION")
            val display: Display? = runCatching {
                (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay
            }.getOrNull()
            val rate = display?.refreshRate?.let { String.format(java.util.Locale.US, "%.0f", it) } ?: "?"
            val hdr = display?.hdrCapabilities?.supportedHdrTypes
                ?.joinToString("/") { hdrName(it) }
                ?.takeIf { it.isNotBlank() } ?: "SDR"
            Diag.screenLine = "屏幕       ${dm.widthPixels}×${dm.heightPixels} · ${dm.densityDpi}dpi · ${rate}Hz · $hdr"
        }

        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            val rt = Runtime.getRuntime()
            Diag.memoryLine = buildString {
                append("内存       总 ").append(gb(info.totalMem))
                append(" · 可用 ").append(gb(info.availMem))
                append(" · 堆上限 ").append(rt.maxMemory() / 1024 / 1024).append("MB")
                append(" · lowRam=").append(am.isLowRamDevice)
            }
        }

        runCatching { Diag.codecLines = probeCodecs() }
            .onFailure { Diag.codecLines = listOf("硬解能力   探测失败: ${it.message}") }

        Diag.log("boot", "设备画像采集完成 · ${Diag.deviceLine}")
    }

    private fun probeCodecs(): List<String> {
        val wanted = listOf(
            "video/avc" to "H.264",
            "video/hevc" to "HEVC",
            "video/av01" to "AV1",
            "video/vp9" to "VP9",
        )
        val all = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder && it.supportedTypes.isNotEmpty() }

        return wanted.map { (mime, label) ->
            val hits = all.filter { info -> info.supportedTypes.any { it.equals(mime, true) } }
            val best = hits.firstOrNull { it.isHardware() } ?: hits.firstOrNull()
            val maxSize = runCatching {
                val vc = best?.getCapabilitiesForType(mime)?.videoCapabilities
                vc?.supportedWidths?.upper?.let { "${it}p" }
            }.getOrNull()

            buildString {
                append(label.padEnd(6))
                append(if (best == null) "不支持" else if (best.isHardware()) "硬解 · " else "软解 · ")
                if (best != null) {
                    append(best.name)
                    maxSize?.let { append(" · ≤").append(it) }
                }
            }
        }
    }

    private fun MediaCodecInfo.isHardware(): Boolean =
        if (Build.VERSION.SDK_INT >= 29) isHardwareAccelerated
        else !name.startsWith("OMX.google.") && !name.startsWith("c2.android.")

    private fun hdrName(type: Int): String = when (type) {
        Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "DolbyVision"
        Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
        Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
        Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
        else -> "HDR$type"
    }

    private fun gb(bytes: Long): String = String.format(java.util.Locale.US, "%.1fG", bytes / 1024.0 / 1024.0 / 1024.0)
}
