# COVERAGE — 单文件 600 行红线白名单（任务 1.5 登记）

行数门禁：单文件 ≤600 行。以下超标文件已登记拆分排期，未到排期阶段前豁免。

| 文件 | 行数 | 拆分排期 |
| --- | --- | --- |
| `app/src/main/java/cloud/chii/dshmobile/ui/ChatScreen.kt` | 1171 | 阶段 3 composer 栈重构时 |
| `app/src/main/java/cloud/chii/dshmobile/ui/SettingsScreen.kt` | 708 | 阶段 4.3 动态命令目录时 |

| 审批「始终允许」（always allow） | 不做 | 原生交互通道无此 outcome（dsh-user-approval/src/types.ts:34 联合类型；ApprovalPanel.tsx:16-17 只接 allowed-once/rejected；未知值被服务端 fail-closed 成 unavailable）；待原生暴露真实 policy 通道后补（阶段 3.6 复查项） |
