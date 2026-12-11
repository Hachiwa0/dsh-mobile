package cloud.chii.dshmobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshTheme
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DrawerState

/**
 * U10 自适应布局宿主：手机（Compact/Medium）单栏 + Modal 半屏抽屉 = 现状行为；
 * 平板 / 折叠屏展开态（Expanded，判定见 design/WindowSizeClass.kt，本文件零 dp 阈值）
 * 改为两栏：左 = 常驻会话栏（复用 SessionDrawer 内容 composable，与 Modal 抽屉同一份），
 * 右 = 会话主体（消息流 + composer）。
 *
 * 【右侧最大宽】720dp 收敛后水平居中，不无限拉宽：
 *  - 720dp ≈ 5×360dp 手机屏，两倍以上的阅读宽会让对话行（markdown 段落/代码块/表格）
 *    行长失控（可读性经验上限 ~75 字符/行），与原生 web 端内容列（max-width 收敛）口径一致；
 *  - 收敛仅作用于**内容列**，右侧背景（bgBase）仍铺满剩余宽度，不会出现居中"卡片漂移"感。
 *
 * 【状态保留策略】本宿主的两个布局分支（Row vs ModalNavigationDrawer）在切换时是不同的
 * 组合槽位，分支子树内的 `remember` 会随槽位销毁重建。因此约定：**所有需要跨形态保留的
 * 状态一律提升到 ChatScreen 主体（本宿主的调用方、布局分界之外）**——
 *  - 滚动位置：`rememberLazyListState()` 在 ChatScreen 主体创建后作为参数传入（内部本就
 *    带 Saver，进程重建也可恢复）；
 *  - 输入草稿：ChatScreen 主体 `rememberSaveable(sessionId)`（提升 + Saver 双保险）；
 *  - 首屏锚定标记：提升为 `rememberSaveable` 后传入 MessageList。
 * 本文件内的分支子树只允许放可重建的投影状态（SessionDrawer 的列表数据来自 VM 状态流，
 * 重建即恢复，无损失）。
 *
 * 【常驻栏宽度】360dp：Material 3 standard side drawer 的规范宽度上限（约 360dp），足够
 * 会话行 52dp 密度 + 15sp 标题完整展开，又不挤压右侧 720dp 内容列（≥840dp 窗口下右侧
 * 至少剩 ~480dp）。
 */
private val TwoPaneContentMaxWidth = 720.dp
private val PermanentDrawerWidth = 360.dp

/**
 * 两栏/单栏统一宿主。
 *  - [twoPane]：来自 design.isTwoPaneWidth(rememberWindowWidthSizeClass())，本文件不做判定；
 *  - [drawerState]：仅单栏分支消费（Modal 抽屉开合）；两栏分支不用它，传入是为了让
 *    ChatScreen 的 BackHandler / 打开回调逻辑对两种形态保持同一份代码；
 *  - [drawerContent]：常驻栏 / Modal 抽屉共用的内容 composable（= SessionDrawer）；
 *  - [content]：会话主体（Scaffold 及其内容）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TwoPaneChatLayout(
    twoPane: Boolean,
    drawerState: DrawerState,
    drawerContent: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    if (twoPane) {
        val c = DshTheme.colors
        Row(Modifier.fillMaxSize()) {
            // 左：常驻会话栏（原来只在 Modal 抽屉里的 SessionDrawer，同一 composable 两处共用）
            Box(
                Modifier
                    .width(PermanentDrawerWidth)
                    .fillMaxHeight()
                    .background(c.bgLayer),
            ) {
                drawerContent()
            }
            // 侧栏与主区 1 条 0.5dp 描边分隔（U1 定案：白底层次靠描边，不靠灰底）
            VerticalDivider(thickness = 0.5.dp, color = c.border)
            // 右：会话主体，内容列 720dp 居中收敛（见上方注释），背景铺满剩余宽度
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(Modifier.widthIn(max = TwoPaneContentMaxWidth)) {
                    content()
                }
            }
        }
    } else {
        // 手机路径：与 U10 之前完全一致——Modal 半屏抽屉（85% 屏宽），单栏内容
        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = {
                // C4 半屏抽屉：恒定屏宽 85%（用户反馈 12-06：侧边栏加宽到 85%；
                // 原 BoxWithConstraints(maxWidth*0.85f) 改为 fillMaxWidth(0.85f)，行为等价）
                ModalDrawerSheet(
                    modifier = Modifier.fillMaxWidth(0.85f),
                    drawerContainerColor = DshTheme.colors.bgLayer,
                ) {
                    drawerContent()
                }
            },
        ) {
            content()
        }
    }
}
