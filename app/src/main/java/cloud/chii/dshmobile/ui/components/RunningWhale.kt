package cloud.chii.dshmobile.ui.components

import android.graphics.drawable.AnimationDrawable
import android.widget.ImageView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.size
import cloud.chii.dshmobile.R

/**
 * 原生 running-whale 动画鲸鱼（对标 RunningWhaleTail.tsx）。
 *
 * 素材来源：app/src/main/res/drawable/running_whale.xml（animation-list，60 帧逐帧 20ms），
 * 帧文件 drawable-nodpi/whale_f00.png..whale_f59.png（28×28 灰度+alpha），
 * 取自原生 running-whale@2x.png APNG，可被 setColorFilter 染色（原生 tint currentColor）。
 *
 * 14px 对标依据：RunningWhaleTail.tsx 显示 14px（css: calc(14px + font-delta)），
 * 安卓端内容尺寸统一 14dp；不再使用 Canvas 自绘鲸尾（旧 WhaleTailIcon 已删除）。
 *
 * 实现注意：setColorFilter 必须在 update 里每次设置（帧切换后滤镜不丢）；
 * AnimationDrawable 在 setImageResource 后 start，onRelease 时 stop 防泄漏。
 * 项目无 appcompat 依赖，使用 platform android.widget.ImageView。
 */
@Composable
fun RunningWhale(color: Color, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            ImageView(ctx)
        },
        update = { iv ->
            iv.setImageResource(R.drawable.running_whale)
            iv.setColorFilter(android.graphics.PorterDuffColorFilter(color.toArgb(), android.graphics.PorterDuff.Mode.SRC_IN))
            (iv.drawable as? AnimationDrawable)?.let { ad ->
                if (!ad.isRunning) ad.start()
            }
        },
        onRelease = { iv ->
            (iv.drawable as? AnimationDrawable)?.stop()
        },
        modifier = modifier.size(14.dp),
    )
}
