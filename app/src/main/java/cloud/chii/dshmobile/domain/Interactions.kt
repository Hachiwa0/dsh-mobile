package cloud.chii.dshmobile.domain

import androidx.compose.runtime.Immutable
import cloud.chii.dshmobile.data.bool
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * 审批/追问载荷解析（S3.5，修改计划-v2 §14.1/§14.2；线格式已按
 * dsh-user-approval / dsh-user-questions 的类型定义核对）：
 *  - approval/request: request = {toolName, callId?, reason?, displayReason?:{en,…}}
 *  - user-questions/request: request = {questions:[{id,question,detail?,header?,options?,multiSelect?,intent?}]}
 * 解析必须容错：JsonNull/缺字段一律安全降级（§4.5 obj()/str() 约定）。
 */

/** 审批卡展示模型（§14.1：状态点+「等待审批」· 工具名 · reason/displayReason）。 */
@Immutable
data class ApprovalView(
    val toolName: String,
    val callId: String?,
    val reasonText: String?,
)

/** 解析 approval/request 载荷；reason 缺失时回退 displayReason.en（本地化展示字段）。 */
fun parseApprovalView(payload: JsonObject?): ApprovalView? {
    if (payload == null) return null
    val toolName = payload.str("toolName") ?: return null
    val display = payload["displayReason"].obj()?.str("en")
    return ApprovalView(
        toolName = toolName,
        callId = payload.str("callId"),
        reasonText = payload.str("reason") ?: display,
    )
}

/** 单个选项（§14.2：label + 可选 description）。 */
@Immutable
data class QuestionOptionView(
    val label: String,
    val description: String?,
)

/** 单个问题（§14.2：单选/多选、custom 自由输入、intent 仅改变呈现不改变协议）。 */
@Immutable
data class QuestionView(
    val id: String,
    val question: String,
    val detail: String?,
    val header: String?,
    val options: List<QuestionOptionView>,
    val multiSelect: Boolean,
    /** intent.kind == "plan-review"（§14.2：计划审批面板；手机端也走通用卡）。 */
    val planReview: Boolean,
)

/** 问题组展示模型。 */
@Immutable
data class QuestionsView(
    val questions: List<QuestionView>,
)

/** 解析 user-questions/request 载荷；无有效问题时返回 null（不渲染卡片）。 */
fun parseQuestionsView(payload: JsonObject?): QuestionsView? {
    if (payload == null) return null
    val arr = (payload["questions"] as? kotlinx.serialization.json.JsonArray)
        ?: return null
    val questions = arr.filterIsInstance<JsonObject>().mapNotNull { q ->
        val id = q.str("id") ?: return@mapNotNull null
        val options = (q["options"] as? kotlinx.serialization.json.JsonArray).orEmpty()
            .filterIsInstance<JsonObject>()
            .mapNotNull { o -> o.str("label")?.let { QuestionOptionView(it, o.str("description")) } }
        QuestionView(
            id = id,
            question = q.str("question") ?: id,
            detail = q.str("detail"),
            header = q.str("header"),
            options = options,
            multiSelect = q.bool("multiSelect") == true,
            planReview = q["intent"].obj()?.str("kind") == "plan-review",
        )
    }
    if (questions.isEmpty()) return null
    return QuestionsView(questions)
}

/** 一条已作答的问题（QuestionCard 收集后经 [buildAnswersJson] 组包）。 */
data class QuestionAnswer(
    val id: String,
    val selected: List<String>,
    val custom: String? = null,
)

/**
 * 组装追问应答 JSON（PLAN-05 / Web dsh-client-ui-user-questions 同构）：
 * {"answers":[{"id":"q1","selected":["选项A"],"custom":"补充说明"}]}
 */
fun buildAnswersJson(answers: List<QuestionAnswer>): JsonObject = buildJsonObject {
    putJsonArray("answers") {
        for (a in answers) {
            add(buildJsonObject {
                put("id", a.id)
                put("selected", buildJsonArray { a.selected.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
                if (!a.custom.isNullOrBlank()) put("custom", a.custom)
            })
        }
    }
}
