package cloud.chii.dshmobile.design

import androidx.compose.ui.unit.dp

/**
 * 布局常量（对标原生 CSS 变量与组件几何）。
 *
 * 存在的理由：这些值此前散落在各组件里（转录行 12dp、深潜行 0、部分 16dp），
 * 导致同一屏里出现三种左内边距。集中到这里后，任何"贴边/不对齐"都能在一个地方修。
 */
object DshLayout {

    /**
     * 转录区左右内边距。
     *
     * 原生 = `16px` 基础 + `--dsh-composer-side-clearance`；后者桌面 `16px`、窄屏 `8px`，
     * 手机取窄屏值 → `8 + 16 = 24px`。
     * 出处：`dsh-client-ui-chat/src/client/chat/ChatView.module.css:32`
     * `padding: 16px calc(var(--dsh-composer-side-clearance) + 16px);`
     */
    val CONTENT_HORIZONTAL = 24.dp

    /**
     * 进程行前置图标的居中盒边长。
     *
     * 原生 `.leading` = 16×16，内部 glyph 14×14 居中；因此图标视觉左边缘比盒左边缘内缩 1px。
     * 出处：`dsh-client-ui-chat/src/client/chat/ChatGroupSeat.module.css:33-41`
     */
    val LEADING_BOX = 16.dp

    /**
     * 进程行「图标 → 文字」间距。
     *
     * 原生 `.title { gap: 6px }`。
     * 出处：`dsh-client-ui-chat/src/client/chat/ChatGroupSeat.module.css:6`
     */
    val LEADING_GAP = 6.dp
}
