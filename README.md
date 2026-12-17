# Weft

> loom 织经线，weft 织纬线。
> 把多个视频源织进同一块屏幕：**薄壳 + 可插拔 Provider**，业务逻辑全部在纯 Kotlin 层。

Android TV 优先的多源视频客户端。当前版本只做 TV（手机端复用同一批 core/provider 模块）。

## 现在能做什么

- **多源聚合首页**：并行请求所有已启用源，单源失败或超时不影响整页
- **跨源搜索**：一次输入，合并去重各源结果
- **详情页**：简介、年份、类型、多集/多频道列表
- **播放页**：Media3 + 候选地址降级（解码失败→换码率、网络抖动→重试、DRM→明确拒绝）、断点续播、倍速、清晰度切换、字幕轨挂载
- **我的**：收藏与观看记录（本地 JSON，不上云）
- **源管理**：源开关、M3U 播单导入

## 内置源

| 源 | 类型 | 默认 | 说明 |
|---|---|---|---|
| 哔哩哔哩 | 网络 | 开 | 热门 / 全站 / 动画 / 游戏 / 知识五个分区、跨源搜索、多 P、扫码登录解锁 1080P |
| Weft 演示源 | 内置 | 开 | 公开测试流，覆盖 HLS / DASH / fMP4，装完即可播 |
| Internet Archive | 网络 | 关 | 公共领域影片，免 key；需要能访问 archive.org |
| 我的播单 | M3U | 关 | 用户自贴 M3U 地址；**Weft 不内置任何播单，不对播单内容授权负责** |

## 快速开始

```bash
# 需要 JDK 21、Android SDK Platform 37
./gradlew :app:android-tv:assembleDebug
# 输出：app/android-tv/build/outputs/apk/debug/android-tv-debug.apk

# 装到电视/盒子
adb connect <电视IP>:5555
adb install -r app/android-tv/build/outputs/apk/release/android-tv-release.apk
```

release 使用仓库内 `keystore/weft-release.jks`（口令 `weftweft`，仅用于自用分发；正式上架请换自己的签名）。

## 模块

```
app/android-tv        TV 应用（Compose for TV 风格、Media3 播放）
ui/design-tokens      颜色/字号/间距/主题
ui/tv-components      焦点容器、卡片、行、状态页、导航栏
core/model            MediaId / MediaItem / PlaybackSpec / 错误类型
core/provider-api     VideoProvider 契约 + ProviderHub 聚合
core/network          Ktor 出网点（重试、超时、错误映射）
core/store            收藏/历史/设置（文件型 JSON）
core/playback-api     候选编排与失败恢复策略（纯函数）
provider/demo         内置演示源
provider/archive      Internet Archive
provider/playlist     M3U 播单
```

依赖铁律：
1. `core/*` 不允许出现 `android.*`
2. `provider/*` 不允许依赖 UI 与播放实现
3. `feature/ui` 层不直接访问网络与存储
4. 新增一个源 = 新增一个 provider 模块 + 在 `di/AppModule.kt` 注册一行

## 测试

```bash
./gradlew test                     # 全部 JVM 单测
./gradlew :app:android-tv:lintRelease
```

单测覆盖：聚合超时隔离、候选排序与降级分类、M3U 解析（引号内逗号/EXTGRP）、archive.org JSON 映射、存储往返。

## 文档

- `docs/provider-contract.md` — Provider 契约（接新源只看这份）
- `docs/adr/` — 关键取舍记录
