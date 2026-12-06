package cloud.chii.dshmobile.ui.components.toolviews

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.model.ChatItem

/**
 * 任务 4.7「present 工具交付卡」（ToolView.Deliverable）。
 *
 * 数据来源（核实 2026-12-06，原生 @deepseek-ai/dsh-tool-present/src/index.ts:52-77）：
 *  - 工具名 `present`，入参 schema `files: [{path: string(必填), description?: string}]`；
 *  - output.render 产出 `Presented <path>` 每文件一行的纯文本；tool/result 的 message.content
 *    即该文本（安卓 reducer 已存进 ChatItem.ToolResult.output）。
 *  - golden 无实抓 present 调用（两份 golden 只在 request/header 工具表出现该名），
 *    故按上述原生模型防御式实现并登记（ToolViewDispatcher.Deliverable 枚举注释）。
 * 提取顺序：arguments.files（结构化，含 description）优先；缺失/畸形时回退 output 的
 * `Presented <path>` 行。点击行复制文件路径（原生口径：present 只声明路径，内容不复制——
 * 「The user opens the current files; their contents are not copied」）。
 */

/** 一条交付：路径 + 可选描述（ PresentedFile 的手机端投影）。 */
data class PresentedEntry(val path: String, val description: String? = null)

// 严格字符串读取（JsonNull / 数字不误判为文本，ToolViewData.strictString 同口径）。
private fun kotlinx.serialization.json.JsonElement?.presentedStr(): String? =
    (this as? kotlinx.serialization.json.JsonPrimitive)
        ?.takeIf { it !is kotlinx.serialization.json.JsonNull && it.isString }?.content

/**
 * 从 arguments / output 提取交付清单（纯函数，可 JVM 单测）。
 * @param argumentsJson tool/call 入参原样 JSON（`{"files":[{path,description?}]}`）。
 * @param output tool/result 文本（`Presented <path>` 每行一个；无结构化入参时的回退源）。
 */
fun presentedFiles(argumentsJson: String?, output: String?): List<PresentedEntry> {
    val entries = ArrayList<PresentedEntry>()
    val seen = HashSet<String>()
    // 1) 结构化来源：arguments.files 数组
    val args = parseArgsObject(argumentsJson)
    val files = args?.get("files") as? kotlinx.serialization.json.JsonArray
    if (files != null) {
        for (f in files) {
            val o = f as? kotlinx.serialization.json.JsonObject ?: continue
            val path = o["path"].presentedStr()?.takeIf { it.isNotBlank() } ?: continue
            if (seen.add(path)) entries.add(PresentedEntry(path, o["description"].presentedStr()))
        }
    }
    if (entries.isNotEmpty()) return entries
    // 2) 回退：output 的 `Presented <path>` 行（原生 output.render 的文本面）
    for (line in output.orEmpty().lines()) {
        val t = line.trim()
        if (!t.startsWith("Presented ")) continue
        val path = t.removePrefix("Presented ").trim()
        if (path.isNotEmpty() && seen.add(path)) entries.add(PresentedEntry(path))
    }
    return entries
}

/** 交付卡展开区：文件清单（点行复制路径）+ 已复制回显；无交付时回退通用卡。 */
@Composable
fun DeliverableToolViewBody(item: ChatItem.ToolResult) {
    val entries = presentedFiles(item.arguments, item.output)
    if (entries.isEmpty()) {
        GenericToolCard(item)
        return
    }
    val c = DshTheme.colors
    val clipboard = LocalClipboardManager.current
    var copied by remember(item.key) { mutableStateOf<String?>(null) }
    Column {
        Text(
            text = "交付文件（${entries.size}）",
            style = MaterialTheme.typography.labelSmall,
            color = c.labelTertiary,
        )
        Spacer(Modifier.width(4.dp))
        for (e in entries) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(DshRadius.sm))
                    .clickable {
                        clipboard.setText(AnnotatedString(e.path))
                        copied = e.path
                    }
                    .padding(vertical = 2.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = e.path.substringAfterLast('/'),
                        fontSize = 13.sp,
                        color = c.labelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = e.description ?: e.path,
                        fontSize = 11.sp,
                        color = c.labelTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        copied?.let {
            Text(
                text = "路径已复制",
                style = MaterialTheme.typography.labelSmall,
                color = c.labelTertiary,
            )
        }
    }
}
