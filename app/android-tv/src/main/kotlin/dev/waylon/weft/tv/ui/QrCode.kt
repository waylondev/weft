package dev.waylon.weft.tv.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/**
 * 把登录 URL 画成二维码位图。
 *
 * 用 zxing 的纯 Java 编码器（不引 Android 相机/ZXing Android Embedded），
 * 深色码点画在纯白底上，保证电视大屏与手机摄像头都能准确识别。
 */
internal object QrCode {

    private val cache = HashMap<String, ImageBitmap>()

    fun render(content: String, sizePx: Int): ImageBitmap {
        val key = "$sizePx|$content"
        cache[key]?.let { return it }
        val matrix = QRCodeWriter().encode(
            content,
            BarcodeFormat.QR_CODE,
            sizePx,
            sizePx,
            mapOf(
                EncodeHintType.MARGIN to 1,
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M,
            ),
        )
        val pixels = IntArray(sizePx * sizePx)
        val ink = 0xFF07100E.toInt()
        val paper = 0xFFFFFFFF.toInt()
        for (y in 0 until sizePx) {
            val rowOffset = y * sizePx
            for (x in 0 until sizePx) {
                pixels[rowOffset + x] = if (matrix.get(x, y)) ink else paper
            }
        }
        val bitmap = Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.ARGB_8888).asImageBitmap()
        if (cache.size > 6) cache.clear()
        cache[key] = bitmap
        return bitmap
    }
}
