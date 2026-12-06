package cloud.chii.dshmobile.ui.components.toolviews

import androidx.compose.runtime.Composable
import cloud.chii.dshmobile.model.ChatItem

/**
 * 任务 2.1 + 2.5-2.9：工具名 → 专用视图分派表（与原生同一张表集中单文件）。
 *
 * 原生参照：@deepseek-ai/dsh-client-ui-tool/src/client/tool/toolviews/ 各视图向
 * `tool.call.toolview` slot 注册的 key（bash-sample.tsx:176 注册 bash；
 * read-row.tsx:31 注册 read；file-mutation-row.tsx:77-79 注册 apply_patch/edit/write；
 * search-row.tsx 注册 grep/glob；web-row.tsx 注册 web_search/web_fetch；
 * todo-row.tsx 注册 todo_write；ask-question-row.tsx 注册 ask_user_question；
 * details-row.tsx 兜底其余控制/实体类工具，覆盖约 40 个名字）。
 *
 * 命名说明：原生的 key 就是工具名本身（`bash`、`read`、`write`…），专名注册之外
 * details-row 还有按工具名前缀 / 关键词的路由形态；这里落成「先查精确表，
 * 再按前缀归 Details」两步（见 [toolView]），与前缀表对应的原生形态是
 * subagent / job / schedule / team / goal / workflow / office / terminal 系列。
 */
enum class ToolView {
    /** 终端视图（任务 2.2）：等宽输出 + 退出码胶囊 + 命令行截断。 */
    Bash,

    /** 读取视图（任务 2.3）：路径 + 行数/字节摘要 + 行内容展示。 */
    Read,

    /** 文件变更视图（任务 2.4）：路径 + 字节 + diff 增删统计 + 着色 diff。 */
    FileMutation,

    /** 检索视图（任务 2.5）：pattern 行 + 按文件分组命中 + 「共 N 处命中」胶囊。 */
    Search,

    /** 网页视图（任务 2.6）：可点链接 + 标题/摘要；search 形态另有查询词与条数。 */
    Web,

    /** 清单视图（任务 2.7）：todo_write 工具行内三态清单 + 计数（与 1.3 TodoCard 同视觉）。 */
    Todo,

    /** 提问视图（任务 2.8）：问题 + 选项列表；已回答时显示所选答案。 */
    Question,

    /** 详情视图（任务 2.9）：label+值键值表，覆盖 subagent/job/schedule 等剩余约 40 名。 */
    Details,

    /**
     * 交付视图（任务 4.7）：present 工具的交付卡——文件路径 + 描述清单，点行复制路径。
     * 原生 present 由 dsh-client-ui-deliverables 的 PresentedFileCard 在回合尾呈现（无
     * 专属 toolview 注册，details 兜底显示 "Presented <path>" 文本行）；手机端按原生
     * dsh-tool-present/src/types.ts 的 PresentedFile {path, description?} 模型防
     * 御式实现（golden 无实抓 present 调用样本，已核实：两个 golden 文件只在
     * request/header 工具表出现 "present"，无 tool/call 实例）。
     */
    Deliverable,
}

/** 分派表（专名精确匹配）：与原生注册 key 同一清单，集中在此单文件（勿散落到调用点）。 */
private val dispatchTable: Map<String, ToolView> = mapOf(
    // bash-sample.tsx：终端视图（原生 terminal-card-model 同一模型还兼容 pwsh /
    // terminal_send，手机端先只落 bash 主名，其余名字留给 Details / Generic 兜底）
    "bash" to ToolView.Bash,
    // read-row.tsx：读取视图
    "read" to ToolView.Read,
    // file-mutation-row.tsx：文件变更视图
    "write" to ToolView.FileMutation,
    "edit" to ToolView.FileMutation,
    "apply_patch" to ToolView.FileMutation,
    // search-row.tsx：检索视图（grep 分组命中 / glob 路径列表；ls 的纯文本输出
    // 走 output 兜底解析，同视图展示——任务 2.5 的「grep/glob/ls 类」口径）
    "grep" to ToolView.Search,
    "glob" to ToolView.Search,
    "ls" to ToolView.Search,
    // web-row.tsx：网页视图
    "web_search" to ToolView.Web,
    "web_fetch" to ToolView.Web,
    // todo-row.tsx：工具行内清单视图（与 1.3 会话流 TodoCard 并存，不互替）
    "todo_write" to ToolView.Todo,
    // ask-question-row.tsx：提问视图
    "ask_user_question" to ToolView.Question,
    // 任务 4.7：交付视图（present 工具；数据模型 = dsh-tool-present PresentedFile，见枚举注释）
    "present" to ToolView.Deliverable,
    // details-row.tsx 专名覆盖（前缀表管不到的散名，原生 control-details-model.ts
    // 的 switch 清单）：subagent 系 / agent 交互 / goal / lsp / teammate
    "subagent" to ToolView.Details,
    "subagent_fork" to ToolView.Details,
    "list_agents" to ToolView.Details,
    "list_subagent_models" to ToolView.Details,
    "wait_agent" to ToolView.Details,
    "send_message" to ToolView.Details,
    "interrupt_agent" to ToolView.Details,
    "spawn_teammate" to ToolView.Details,
    "lsp" to ToolView.Details,
    "create_goal" to ToolView.Details,
    "get_goal" to ToolView.Details,
    "update_goal" to ToolView.Details,
)

/**
 * details 前缀路由表（任务 2.9）：工具名以这些前缀开头即归 Details 视图。
 * 对应原生 details-row 对 schedule_ / job_ / terminal_ / team_ / workflow /
 * office 系列的批量覆盖（单文件集中维护，勿散落）。
 */
private val detailsPrefixes: List<String> = listOf(
    "subagent_", "job_", "schedule_", "team_", "goal_", "workflow", "office", "terminal_",
)

/**
 * 工具名 → 专用视图；两步路由：先专名精确匹配，再按 [detailsPrefixes] 前缀归
 * Details。都未命中返回 null（调用方渲染 GenericToolCard 兜底）。
 * 纯查表、无副作用，可直接被普通 JUnit 断言路由（见 ToolViewDispatcherTest）。
 */
fun toolView(name: String): ToolView? {
    dispatchTable[name]?.let { return it }
    if (detailsPrefixes.any { name.startsWith(it) }) return ToolView.Details
    return null
}

/**
 * 未注册工具名的兜底卡（任务 2.10 的本阶段最小形态）：即现 ToolResultRow 展开区
 * （arguments / output / meta / errorMessage 四小节）的包装——视觉零回归，
 * 后续 2.10 把它升级成原生的 GenericToolCard 形态时只改这一个文件。
 */
@Composable
fun GenericToolCard(item: ChatItem.ToolResult) {
    cloud.chii.dshmobile.ui.components.ToolResultGenericBody(item)
}
