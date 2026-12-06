package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.domain.QuestionAnswer
import cloud.chii.dshmobile.domain.QuestionView
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 任务 3.7「QuestionComposer 接管」：追问草稿的会话内 draft-store（内存版）。
 *
 * 原生参照（dsh-client-ui-user-questions/src/client/draft-store.ts）照实登记简化：
 *  - 原生是持久化 store（defineStore persist 'dsh.user-questions.drafts.v1'，重启 Client
 *    不丢草稿）；安卓简化为**进程内内存单例**（不做跨进程持久化）——待交互队列
 *    （InteractionStore.pending）本就是全局层，切会话/切屏不丢卡片，草稿按 eventId 挂
 *    同一生命周期即可覆盖「会话内切换不丢」的需求。
 *  - 原生 draft 形状：每题 {selected[], custom, skipped}（显式跳过也是草稿的一部分），
 *    外加当前题索引；本类同构。
 *  - 原生还有 prune（按 live keys 清陈稿）/clear（提交后清）；照实保留。
 */
object QuestionDraftStore {

    /** 一组待提交草稿：逐题选中项 / 自由文本 / 显式跳过 + 当前题索引。 */
    data class Draft(
        val selected: Map<String, Set<String>> = emptyMap(),
        val customs: Map<String, String> = emptyMap(),
        val skipped: Set<String> = emptySet(),
        val index: Int = 0,
    )

    private val drafts = MutableStateFlow<Map<String, Draft>>(emptyMap())

    /** 读取（不存在返回 null，由 UI 以空草稿起步）。 */
    fun draft(eventId: String): Draft? = drafts.value[eventId]

    /** 写回（逐题作答即时保存；切会话/切屏回来不丢）。 */
    fun put(eventId: String, draft: Draft) {
        drafts.value = drafts.value + (eventId to draft)
    }

    /** 提交/取消成功后清除（原生 draft-store.clear 同语义）。 */
    fun clear(eventId: String) {
        drafts.value = drafts.value - eventId
    }

    /** 只保留仍在待交互层的 eventId 的草稿（原生 draft-store.prune 同语义）。 */
    fun prune(keep: Set<String>) {
        drafts.value = drafts.value.filterKeys { it in keep }
    }
}

/**
 * 单题「已答」判定（原生 QuestionComposer.tsx answered 口径）：
 * 有选中项或填了非空自定义文本。
 */
internal fun questionAnswered(draft: QuestionDraftStore.Draft, q: QuestionView): Boolean =
    !draft.selected[q.id].isNullOrEmpty() || !draft.customs[q.id].isNullOrBlank()

/** 单题「已完成」判定（原生 completed 口径）：已答或显式跳过。 */
internal fun questionCompleted(draft: QuestionDraftStore.Draft, q: QuestionView): Boolean =
    questionAnswered(draft, q) || q.id in draft.skipped

/** 全部题完成（原生整批提交闸：每题都 answered||skipped 才可提交）。 */
internal fun allQuestionsCompleted(questions: List<QuestionView>, draft: QuestionDraftStore.Draft): Boolean =
    questions.all { questionCompleted(draft, it) }

/**
 * 草稿 → 应答批（wire 组包纯函数；原生 submitDrafts 组包口径，严格
 * {answers:[{id,selected,custom?}]}，PROTOCOL.md 已核实）：
 *  - 跳过题：{id, selected:[]}（原生同款：空 selected 即「跳过」，不带 custom）；
 *  - 已答题：selected = 选中 label + 非空 custom 不进 selected，custom 仅非空携带。
 */
internal fun answerBatchOf(questions: List<QuestionView>, draft: QuestionDraftStore.Draft): List<QuestionAnswer> =
    questions.map { q ->
        if (q.id in draft.skipped) {
            QuestionAnswer(id = q.id, selected = emptyList(), custom = null)
        } else {
            QuestionAnswer(
                id = q.id,
                selected = (draft.selected[q.id] ?: emptySet()).toList(),
                custom = draft.customs[q.id]?.takeIf { it.isNotBlank() },
            )
        }
    }

// ---- 计划评审（任务 3.4 第 3 点并入 3.7 说明的落地处）----
// 原生实证：计划评审实为 questions 通道的一种——宿主 exit_plan_mode 经 dsh-plan-mode
// 发 user-questions/request，单问题携带 intent:{kind:'plan-review', approve:'Approve',
// callId?}，plan 全文在 question.detail（dsh-plan-mode/src/index.ts:323-329）；
// 原生 PlanReviewPanel 的三个动作全部走 questions 应答/拒绝通道：
//  - 接受 = answer({answers:[{id, selected:[approve 选项 label 原文]}]})（label 按名不按序）；
//  - 拒绝 = 选中 decline 选项 label（无 decline 选项时原生没有该动词）；
//  - 忽略/继续讨论 = pending.dismiss()（桌面端 hide 后可从工具行重开；安卓无重开入口，
//    为防 Host waterfall 悬挂改走 cancel/reject wire，语义等价「不批准、回到对话继续」）。

/** 计划评审的三个动词标签（intent.approve / 另一选项 label；非评审载荷返回 null）。 */
internal class PlanReviewLabels(val approve: String, val decline: String?)

/**
 * 从 user-questions/request 载荷解析计划评审标签（wire 解析按约束放本文件，
 * 不动 domain/Interactions.kt；单问题 + intent.kind=plan-review 才是评审，
 * 与原生 planReviewOf 的窄化口径一致）。
 */
internal fun planReviewLabelsOf(payload: kotlinx.serialization.json.JsonObject?): PlanReviewLabels? {
    if (payload == null) return null
    val arr = (payload["questions"] as? kotlinx.serialization.json.JsonArray) ?: return null
    if (arr.size != 1) return null
    val q = (arr.firstOrNull() as? kotlinx.serialization.json.JsonObject) ?: return null
    val intent = q["intent"] as? kotlinx.serialization.json.JsonObject ?: return null
    if (intent.str("kind") != "plan-review") return null
    val approve = intent.str("approve") ?: return null
    val options = (q["options"] as? kotlinx.serialization.json.JsonArray).orEmpty()
        .filterIsInstance<kotlinx.serialization.json.JsonObject>()
        .mapNotNull { it.str("label") }
    // decline = 与 approve 不同的那个选项（原生：至多一个替代选项才窄化为评审卡）
    val decline = options.firstOrNull { it != approve }
    return PlanReviewLabels(approve, decline)
}

/** 载荷是否带限时等待（wait.timed=true；原生 $events waterfall 帧 request.wait 照实）。 */
internal fun questionTimedWait(payload: kotlinx.serialization.json.JsonObject?): Boolean {
    val wait = payload?.get("wait") as? kotlinx.serialization.json.JsonObject ?: return false
    val t = wait["timed"] as? kotlinx.serialization.json.JsonPrimitive ?: return false
    return !t.isString && t.content == "true"
}

/**
 * A6 去重口：评审载荷里的计划调用 id（intent.callId；原生 PlanReviewOpen 以 callId
 * 定位已提交计划）。非评审载荷 / 缺 callId（临时文档评审）返回 null。
 */
internal fun planReviewCallIdOf(payload: kotlinx.serialization.json.JsonObject?): String? {
    val q = (payload?.get("questions") as? kotlinx.serialization.json.JsonArray)
        ?.firstOrNull() as? kotlinx.serialization.json.JsonObject ?: return null
    val intent = q["intent"] as? kotlinx.serialization.json.JsonObject ?: return null
    if (intent.str("kind") != "plan-review") return null
    return intent.str("callId")
}

/** 计划全文（评审卡正文 = question.detail 的 markdown；取首个 # 标题做卡题）。
 *  MULTILINE：`$` 锚到行尾（标题独占一行；原生 firstHeading 逐行扫描同语义）。 */
internal fun planTitleOf(planMarkdown: String): String? =
    Regex("^#{1,6}\\s+(.+?)\\s*$", setOf(RegexOption.MULTILINE)).find(planMarkdown.trim())?.groupValues?.get(1)

private fun kotlinx.serialization.json.JsonObject.str(key: String): String? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content

private fun kotlinx.serialization.json.JsonElement?.obj(): kotlinx.serialization.json.JsonObject? =
    this as? kotlinx.serialization.json.JsonObject
