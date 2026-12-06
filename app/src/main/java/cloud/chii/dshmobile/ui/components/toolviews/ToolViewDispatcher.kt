package cloud.chii.dshmobile.ui.components.toolviews

import androidx.compose.runtime.Composable
import cloud.chii.dshmobile.model.ChatItem

/**
 * 任务 2.1：工具名 → 专用视图分派表（与原生同一张表集中单文件）。
 *
 * 原生参照：@deepseek-ai/dsh-client-ui-tool/src/client/tool/toolviews/ 各视图向
 * `tool.call.toolview` slot 注册的 key（bash-sample.tsx:176 注册 bash；
 * read-row.tsx:31 注册 read；file-mutation-row.tsx:77-79 注册 apply_patch/edit/write）。
 * 原生 11 类视图里，本阶段只落 3 类（2.2 bash / 2.3 read / 2.4 文件变更）；
 * search / web / todo / office / details 等留给阶段 2.5-2.9，未命中一律
 * 走 [ToolView.Generic]（= GenericToolCard 兜底，即通用文本卡）。
 *
 * 命名说明：原生的 key 就是工具名本身（`bash`、`read`、`write`…），没有别名机制，
 * 所以这张表是一对一的 `工具名 → 视图` 字典；新增工具视图 = 这里加一行。
 */
enum class ToolView {
    /** 终端视图（任务 2.2）：等宽输出 + 退出码胶囊 + 命令行截断。 */
    Bash,

    /** 读取视图（任务 2.3）：路径 + 行数/字节摘要 + 行内容展示。 */
    Read,

    /** 文件变更视图（任务 2.4）：路径 + 字节 + diff 增删统计 + 着色 diff。 */
    FileMutation,
}

/** 分派表：与原生注册 key 同一清单，集中在此单文件（勿散落到调用点）。 */
private val dispatchTable: Map<String, ToolView> = mapOf(
    // bash-sample.tsx：终端视图（原生 terminal-card-model 同一模型还兼容 pwsh /
    // terminal_send，手机端先只落 bash 主名，其余名字留给 Generic 兜底）
    "bash" to ToolView.Bash,
    // read-row.tsx：读取视图
    "read" to ToolView.Read,
    // file-mutation-row.tsx：文件变更视图
    "write" to ToolView.FileMutation,
    "edit" to ToolView.FileMutation,
    "apply_patch" to ToolView.FileMutation,
)

/**
 * 工具名 → 专用视图；未注册返回 null（调用方渲染 GenericToolCard 兜底）。
 * 纯查表、无副作用，可直接被普通 JUnit 断言路由（见 ToolViewDispatcherTest）。
 */
fun toolView(name: String): ToolView? = dispatchTable[name]

/**
 * 未注册工具名的兜底卡（任务 2.10 的本阶段最小形态）：即现 ToolResultRow 展开区
 * （arguments / output / meta / errorMessage 四小节）的包装——视觉零回归，
 * 后续 2.10 把它升级成原生的 GenericToolCard 形态时只改这一个文件。
 */
@Composable
fun GenericToolCard(item: ChatItem.ToolResult) {
    cloud.chii.dshmobile.ui.components.ToolResultGenericBody(item)
}
