// 视频表面：ExoPlayer 直接挂在一块 TextureView 上，画面比例由我们自己算矩阵。
//
// 为什么不用 media3 的 PlayerView + resizeMode：它把「比例」交给内层的 SurfaceView
// 尺寸，而解码器出画对 SurfaceView 只有「等比适应」一条路（SurfaceView 上的视频
// 不能被拉伸）。结果就是「拉伸」「裁切」跟「适应」长得一模一样——真机上三档切换
// 肉眼看不出差别，功能等于没做。TextureView 支持对纹理做变换矩阵，三档都能落实。
package dev.waylon.weft.tv.player

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer

/**
 * @param player 为 null 时是纯黑底——解析地址的那几秒不该露出上一个视频的最后一帧。
 * @param aspectIndex 0 适应 / 1 拉伸 / 2 裁切，见 [ASPECT_LABELS]。
 * @param videoAspect 片源宽高比（宽/高）；未知时传 0，此时不做变换。
 */
@Composable
internal fun PlayerSurface(
    player: ExoPlayer?,
    aspectIndex: Int,
    videoAspect: Float,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        factory = { ctx -> VideoTextureView(ctx) },
        onRelease = { view -> player?.clearVideoTextureView(view) },
        update = { view ->
            // 换集/重试会换一个 ExoPlayer 实例，挂在旧实例上的表面要重挂。
            if (view.owner !== player) {
                player?.setVideoTextureView(view)
                view.owner = player
            }
            view.applyAspect(aspectIndex, videoAspect)
        },
        modifier = modifier,
    )
}

/** 只在「档位 / 片源比例 / 自身尺寸」真的变了时才落诊断，避免每帧刷屏。 */
private class VideoTextureView(context: Context) : TextureView(context) {
    var owner: ExoPlayer? = null
    private var lastKey: String? = null

    init {
        // 不能给 TextureView 设背景：它自己就是画面层，setBackground 会抛
        // UnsupportedOperationException（真机上直接闪退）。黑底由外层 Box 提供。
        isOpaque = true
        isFocusable = false
        isFocusableInTouchMode = false
        // TextureView 是真实 View：任何一层可点击都会把落到画面上的 DOWN 抢在
        // Compose 手势层之前。这里显式关掉，触摸仍然由上层手势 Box 处理。
        isClickable = false
        isLongClickable = false
        surfaceTextureListener = object : SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                dev.waylon.weft.tv.diag.Diag.log("player", "texture 就绪 ${w}x$h")
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture) = true
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
        }
    }

    /** 把「档位 + 片源比例」落成一次纹理变换：三档都只改这一个矩阵。 */
    fun applyAspect(aspectIndex: Int, videoAspect: Float) {
        val key = "$aspectIndex|$videoAspect|$width|$height"
        val fit = videoFit(width, height, videoAspect, aspectIndex)
        setTransform(
            Matrix().apply {
                setScale(fit.scaleX, fit.scaleY)
                postTranslate(fit.dx, fit.dy)
            },
        )
        if (key == lastKey) return
        lastKey = key
        dev.waylon.weft.tv.diag.Diag.log(
            "aspect",
            "mode=$aspectIndex view=${width}x$height va=${"%.3f".format(videoAspect)} " +
                "scale=${"%.3f".format(fit.scaleX)}x${"%.3f".format(fit.scaleY)} " +
                "off=${fit.dx.toInt()},${fit.dy.toInt()}",
        )
    }
}
