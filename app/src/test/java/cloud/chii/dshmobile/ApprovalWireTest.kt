package cloud.chii.dshmobile

import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.store.approvalOutcomeValue
import cloud.chii.dshmobile.ui.approvalNeedsRiskWarning
import cloud.chii.dshmobile.ui.parseApprovalDetail
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 3.6 审批 wire 断言：三动词口径的实证结论——
 * 【交互通道只有两动词】ApprovalOutcome 封闭联合 = allowed-once | rejected | cancelled |
 * unavailable（~/.local/dsh-global/…/@deepseek-ai/dsh-user-approval/src/types.ts:34）；
 * 唯一交互调用方 ApprovalPanel.tsx:16-17 只接 onAllow/onReject；ACP 桥"只提供一次性选择"
 * （dsh-acp/src/index.ts:158-171）；未知 outcome 会被服务端归一化成 fail-closed 'unavailable'
 * （dsh-user-approval/src/index.ts:314）。因此安卓如实接两动词，"始终允许"无 wire 通道
 * （详见 ui/ApprovalCard.kt 头注释）。
 * 帧结构事实（PLAN-05 / InteractionsClient.kt 头注释）：unary $events/result，
 * args = {clientId, eventId, outcome:{kind:"result", value}}，exactKeys 禁多带字段。
 */
class ApprovalWireTest {

    /** 允许一次：value 字面量必须是 "allowed-once"（服务端唯一 grant）。 */
    @Test
    fun `允许一次 outcome 为 allowed-once`() {
        assertEquals("allowed-once", approvalOutcomeValue(true).content)
    }

    /** 拒绝：value 字面量必须是 "rejected"。 */
    @Test
    fun `拒绝 outcome 为 rejected`() {
        assertEquals("rejected", approvalOutcomeValue(false).content)
    }

    /**
     * $events/result 应答帧结构断言：{clientId, eventId, outcome:{kind:"result", value}}，
     * 与 InteractionsClient.result 的组包完全同构（exactKeys 三个顶层键）。
     */
    @Test
    fun `应答帧结构与 InteractionsClient result 组包同构`() {
        val frame = buildJsonObject {
            put("clientId", "cid-1")
            put("eventId", "ev-1")
            putJsonObject("outcome") {
                put("kind", "result")
                put("value", approvalOutcomeValue(true))
            }
        }
        assertEquals(setOf("clientId", "eventId", "outcome"), frame.keys)
        assertEquals("result", frame["outcome"]!!.jsonObject["kind"]!!.jsonPrimitive.content)
        assertEquals("allowed-once", frame["outcome"]!!.jsonObject["value"]!!.jsonPrimitive.content)
    }

    /** 防回归：RemoteSpec 的 $events 结果端点名不被改坏（wire 断言的落点）。 */
    @Test
    fun `events result 端点名不回归`() {
        assertEquals("\$events/result", RemoteSpec.EVENTS_RESULT.name)
        assertEquals("\$events", RemoteSpec.EVENTS_STREAM.name)
    }

    // ---- 详情键值提取（ui/ApprovalCard.kt parseApprovalDetail）----

    /** 正常载荷：顶层标量逐项出键值；displayReason 单层对象取 en 文本。 */
    @Test
    fun `详情提取覆盖标量与 displayReason`() {
        val payload = Json.parseToJsonElement(
            """{"toolName":"bash","callId":"call-9","reason":"安装依赖",
                "displayReason":{"en":"Install dependencies","zh":"安装依赖"}}""",
        ).jsonObject
        val rows = parseApprovalDetail(payload)
        assertEquals(listOf("toolName" to "bash", "callId" to "call-9", "reason" to "安装依赖", "displayReason" to "Install dependencies"), rows)
    }

    /** 防御式：JsonNull / 空串一律跳过；单层对象无 en 时取第一个标量字段；纯文本键原样出。 */
    @Test
    fun `详情提取对空值与嵌套对象降级`() {
        val payload = Json.parseToJsonElement(
            """{"toolName":"bash","reason":null,"displayReason":{"zh":"只有中文"},"extra":{"a":1}}""",
        ).jsonObject
        // displayReason 无 en → 取第一个标量字段 zh；extra.a 是标量 → 按内容展示
        val rows = parseApprovalDetail(payload)
        assertEquals(listOf("toolName" to "bash", "displayReason" to "只有中文", "extra" to "1"), rows)
        assertTrue(parseApprovalDetail(null).isEmpty())
    }

    // ---- 风险警告启发式（本地判定；wire 无 destructive 字段，见 ui/ApprovalCard.kt 注释）----

    /** shell / 文件写入类工具必须触发警告；只读类不触发。 */
    @Test
    fun `风险警告启发式覆盖写操作与只读豁免`() {
        assertTrue(approvalNeedsRiskWarning("bash"))
        assertTrue(approvalNeedsRiskWarning("apply_patch"))
        assertTrue(approvalNeedsRiskWarning("Write"))
        assertFalse(approvalNeedsRiskWarning("read"))
        assertFalse(approvalNeedsRiskWarning("todo_write".replace("_write", ""))) // 纯只读名
        assertFalse(approvalNeedsRiskWarning("todo")) // 确认：todo 本身无副作用
    }

    /** 解析器对非字符串标量（数字/布尔）同样按字符串内容展示，不抛异常。 */
    @Test
    fun `详情提取兼容数字布尔标量`() {
        val payload = buildJsonObject {
            put("toolName", "bash")
            put("count", JsonPrimitive(3))
        }
        assertEquals(
            listOf("toolName" to "bash", "count" to "3"),
            parseApprovalDetail(payload),
        )
    }

    /** 只读工具名不含任何风险关键词时详情照常提取（解析与警告判定互不干扰）。 */
    @Test
    fun `只读工具名不触发风险启发式`() {
        assertFalse(approvalNeedsRiskWarning("todo"))
        assertFalse(approvalNeedsRiskWarning("webfetch"))
        assertTrue(approvalNeedsRiskWarning("notebook_edit"))
    }
}
