# ADR-0003：TV 焦点体系自建，tv-material 只作为依赖保留

- 状态：已采纳（2026-12-15）
- 背景：`androidx.tv:tv-material 1.1.0` 的 Surface/Card 自带焦点表现，但卡片与行需要统一的
  「放大 + 描边 + 光晕」三件套，并且要和程序化海报、进度条共存。
- 决定：`ui:tv-components` 提供 `FocusableSurface`，基于 `foundation` 的
  `onFocusChanged` + `graphicsLayer` + `animate*AsState` 自建，所有可点元素走同一个容器。
- 后果：焦点表现完全可控、跨页面一致；代价是 ripple/无障碍语义要自己补齐（已加 contentDescription 与 clickable 语义）。
