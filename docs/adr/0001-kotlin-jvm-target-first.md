# ADR-0001：core/provider 先用 Kotlin/JVM target，KMP 结构预留

- 状态：已采纳（2026-12-15）
- 背景：目标是 TV 优先，手机端后续共享业务层。若一开始就引入 `androidTarget()`，
  会把 AGP 与 KMP 的版本耦合提前引入，收益（iOS）在当下为零。
- 决定：`core/*`、`provider/*` 使用 `kotlin("multiplatform")` 且只声明 `jvm()` 目标；
  源码布局按 `commonMain` 组织，不出现 `java.*` 平台 API（时间用注入的 `() -> Long`，文件用 Okio）。
- 后果：接 iOS 时把 `jvm()` 变为 `jvm() + iosArm64() + iosSimulatorArm64()`，业务源码不需要改；
  代价是当前无法编译 iOS，且必须靠约定保证 commonMain 纯净（已在 MR 检查项里约定）。
