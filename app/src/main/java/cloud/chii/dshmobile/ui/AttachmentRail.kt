package cloud.chii.dshmobile.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.PendingImage
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import cloud.chii.dshmobile.ui.icons.DshIcons
import androidx.compose.ui.res.painterResource

/**
 * 附件 rail（S3.6 §14.4 手机简化版）：待发送图片缩略图（60dp）+ 移除角标，
 * 横排在 composer 上方。
 * 审查条目3：base64 解码是 CPU/内存密集操作，原 remember{} 在主线程组合期解码会造成
 * 选图后掉帧甚至 ANR——改为 LaunchedEffect(img) + withContext(Dispatchers.IO) 解码进 state，
 * 解码完成前显示占位块。
 */
@Composable
fun AttachmentRail(
    images: List<PendingImage>,
    onRemove: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (images.isEmpty()) return
    val c = DshTheme.colors
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        images.forEachIndexed { i, img ->
            // 审查条目3：解码移出主线程——LaunchedEffect(img) 里切 IO 线程解码，state 驱动显示
            var bitmap by remember(img.dataBase64) { mutableStateOf<Bitmap?>(null) }
            LaunchedEffect(img.dataBase64) {
                bitmap = withContext(Dispatchers.IO) { decodeThumbnail(img.dataBase64) }
            }
            Box(contentAlignment = Alignment.TopEnd) {
                Surface(
                    shape = RoundedCornerShape(DshRadius.sm),
                    border = androidx.compose.foundation.BorderStroke(0.5.dp, c.border),
                ) {
                    if (bitmap != null) {
                        androidx.compose.foundation.Image(
                            bitmap = bitmap!!.asImageBitmap(),
                            contentDescription = "待发送图片 ${i + 1}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(60.dp),
                        )
                    } else {
                        // 解码中/解码失败：占位块（不阻塞发送，服务端会校验）
                        Box(
                            Modifier.size(60.dp).background(c.codeBlockBg),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("图片", style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
                        }
                    }
                }
                // 移除角标（§14.4 UI：移除）
                Box(
                    Modifier
                        .padding(2.dp)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(c.labelPrimary.copy(alpha = 0.7f))
                        .clickable { onRemove(i) }
                        .semantics { contentDescription = "移除图片 ${i + 1}" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(DshIcons.Close),
                        contentDescription = null,
                        tint = c.bgBase,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
    }
}

/** base64 → 60dp 级别的小图（按 240px 上限解码省内存；失败返回 null）。 */
private fun decodeThumbnail(dataBase64: String): Bitmap? = runCatching {
    val raw = Base64.decode(dataBase64, Base64.DEFAULT)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 240 || bounds.outHeight / (sample * 2) >= 240) sample *= 2
    BitmapFactory.decodeByteArray(
        raw, 0, raw.size,
        BitmapFactory.Options().apply { inSampleSize = sample },
    )
}.getOrNull()
