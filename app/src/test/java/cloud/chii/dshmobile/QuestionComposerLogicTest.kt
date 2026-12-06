package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.QuestionAnswer
import cloud.chii.dshmobile.domain.QuestionOptionView
import cloud.chii.dshmobile.domain.QuestionView
import cloud.chii.dshmobile.domain.buildAnswersJson
import cloud.chii.dshmobile.store.PlanReviewLabels
import cloud.chii.dshmobile.store.QuestionDraftStore
import cloud.chii.dshmobile.store.allQuestionsCompleted
import cloud.chii.dshmobile.store.answerBatchOf
import cloud.chii.dshmobile.store.planReviewLabelsOf
import cloud.chii.dshmobile.store.planTitleOf
import cloud.chii.dshmobile.store.questionTimedWait
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 3.7「QuestionComposer 接管」纯逻辑单测：草稿口径（原生 draft-store 同构）、
 * 整批提交 wire 组包（严格 {answers:[{id,selected,custom?}]}，PROTOCOL.md）、
 * 计划评审标签解析（3.4 并入 3.7；intent.approve 按名应答）。
 */
class QuestionComposerLogicTest {

    private fun q(id: String, multi: Boolean = false, options: List<String> = listOf("A", "B")) = QuestionView(
        id = id,
        question = "Q$id",
        detail = null,
        header = null,
        options = options.map { QuestionOptionView(it, null) },
        multiSelect = multi,
        planReview = false,
    )

    // ---- 草稿口径（QuestionDraftStore）----

    @Test
    fun draftStore_putGetClearPrune() {
        QuestionDraftStore.put("e1", QuestionDraftStore.Draft(customs = mapOf("q1" to "草稿"), index = 1))
        assertEquals("草稿", QuestionDraftStore.draft("e1")?.customs?.get("q1"))
        assertEquals(1, QuestionDraftStore.draft("e1")?.index)
        // prune：只保留 live keys（对齐原生 draft-store.prune）
        QuestionDraftStore.prune(setOf("e1", "e2"))
        assertTrue(QuestionDraftStore.draft("e1") != null)
        QuestionDraftStore.clear("e1")
        assertNull(QuestionDraftStore.draft("e1"))
    }

    // ---- completed / 整批提交闸 ----

    @Test
    fun completion_answeredOrSkipped() {
        val qs = listOf(q("q1"), q("q2"))
        val empty = QuestionDraftStore.Draft()
        assertFalse(allQuestionsCompleted(qs, empty))
        val allSkipped = empty.copy(skipped = setOf("q1", "q2"))
        assertTrue(allQuestionsCompleted(qs, allSkipped))
        val answeredFirst = empty.copy(selected = mapOf("q1" to setOf("A")))
        assertFalse(allQuestionsCompleted(qs, answeredFirst))
    }

    // ---- wire 组包：{answers:[{id,selected,custom?}]}，跳过 = {id, selected:[]} ----

    @Test
    fun answerBatch_skippedAndCustomShapes() {
        val qs = listOf(q("q1"), q("q2", multi = true), q("q3"))
        val draft = QuestionDraftStore.Draft(
            selected = mapOf("q1" to setOf("A"), "q2" to setOf("A", "B")),
            customs = mapOf("q1" to "补充说明", "q3" to "  "),
            skipped = setOf("q3"),
        )
        val batch: List<QuestionAnswer> = answerBatchOf(qs, draft)
        assertEquals(listOf("q1", "q2", "q3"), batch.map { it.id })
        assertEquals(listOf("A"), batch[0].selected)
        assertEquals("补充说明", batch[0].custom)
        assertEquals(listOf("A", "B"), batch[1].selected)
        assertNull(batch[1].custom)
        // 跳过：空 selected、无 custom（原生 submitDrafts 口径）
        assertTrue(batch[2].selected.isEmpty())
        assertNull(batch[2].custom)
        // 最终 wire JSON 顶层形状断言（严格 answers 数组）
        val json = buildAnswersJson(batch)
        assertTrue(json.containsKey("answers"))
        val a0 = json["answers"]!!.toString()
        assertTrue(a0.contains("\"selected\":[\"A\"]"))
        assertTrue(a0.contains("\"custom\":\"补充说明\""))
    }

    // ---- 计划评审标签（3.4 并入 3.7；原生 planReviewOf 窄化口径）----

    private fun planReviewPayload(approve: String, decline: String?) = buildJsonObject {
        putJsonArray("questions") {
            add(buildJsonObject {
                put("id", "plan-review")
                put("question", "是否按此计划执行？")
                put("detail", "# 我的计划\n\n第一步…")
                putJsonArray("options") {
                    add(buildJsonObject { put("label", approve); put("description", "执行计划") })
                    decline?.let { d -> add(buildJsonObject { put("label", d) }) }
                }
                putJsonObject("intent") {
                    put("kind", "plan-review")
                    put("approve", approve)
                }
            })
        }
    }

    @Test
    fun planReviewLabels_parseApproveAndDecline() {
        val labels = planReviewLabelsOf(planReviewPayload("Approve", "Keep planning"))!!
        assertEquals("Approve", labels.approve)
        assertEquals("Keep planning", labels.decline)
        // 单选项（无 decline）
        val single = planReviewLabelsOf(planReviewPayload("Approve", null))!!
        assertEquals("Approve", single.approve)
        assertNull(single.decline)
    }

    @Test
    fun planReviewLabels_nonReviewPayloadsReturnNull() {
        assertNull(planReviewLabelsOf(null))
        assertNull(planReviewLabelsOf(buildJsonObject { }))
        // 多问题批次不走评审卡（原生 questions.length !== 1 同口径）
        val two = buildJsonObject {
            putJsonArray("questions") {
                add(buildJsonObject { put("id", "a"); putJsonArray("options") { } })
                add(buildJsonObject { put("id", "b"); putJsonArray("options") { } })
            }
        }
        assertNull(planReviewLabelsOf(two))
        // 普通 intent（无 kind=plan-review）不走评审卡
        val generic = buildJsonObject {
            putJsonArray("questions") {
                add(buildJsonObject {
                    put("id", "a")
                    putJsonArray("options") { }
                    putJsonObject("intent") { put("kind", "approval") }
                })
            }
        }
        assertNull(planReviewLabelsOf(generic))
    }

    // ---- 限时等待（wait.timed；$events waterfall request.wait 照实）----

    @Test
    fun timedWait_flagParsing() {
        assertTrue(
            questionTimedWait(
                buildJsonObject { putJsonObject("wait") { put("timed", true) } },
            ),
        )
        assertFalse(
            questionTimedWait(
                buildJsonObject { putJsonObject("wait") { put("timed", false) } },
            ),
        )
        assertFalse(questionTimedWait(buildJsonObject { }))
        // 字符串 "true" 非布尔 → 不视为限时（wire 严谨）
        assertFalse(
            questionTimedWait(
                buildJsonObject { putJsonObject("wait") { put("timed", JsonPrimitive("true")) } },
            ),
        )
    }

    // ---- 计划标题（首个 # 标题，原生 firstHeading 口径）----

    @Test
    fun planTitle_firstHeading() {
        assertEquals("我的计划", planTitleOf("# 我的计划\n\n正文"))
        assertEquals("h2 标题", planTitleOf("## h2 标题"))
        assertNull(planTitleOf("没有标题的正文"))
    }
}
