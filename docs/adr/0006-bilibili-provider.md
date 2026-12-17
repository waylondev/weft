# ADR-0006：把哔哩哔哩作为第一个真实平台 Provider

- 状态：已采纳（0.4.0 / 0.4.1）
- 关联：ADR-0005（不做内置盗版播单）

## 背景

weft 需要至少一个「真实平台」来验证 Provider 契约不是只对演示数据成立。
哔哩哔哩在国内可直连、有公开网页接口、视频以 progressive MP4 提供，最适合做第一个样本。

## 决定

1. **只使用公开网页接口**：`x/web-interface/popular`、`x/web-interface/ranking/v2`、`x/player/pagelist`、`x/player/playurl`、`x/web-interface/wbi/search/type`。
   - 不解析 HTML 页面，不逆向 App 签名，不使用任何需要账号的能力。
2. **不使用 `x/web-interface/view`**：它对未登录、非常规 UA 的请求大量返回 HTTP 412（HTML 错误页）。
   详情元信息改为「列表页缓存 + `pagelist`」，宁可少字段也不做必然失败的请求。
3. **WBI 签名为搜索所必需**：`nav` 取 `wbi_img` 拼 64 位 rawKey，`MIXIN_TAB` 打乱后取 32 位作为 mixinKey，
   参数按字典序编码后 `MD5(query + mixinKey)` 追加 `w_rid` / `wts`。mixinKey 缓存 6 小时。
4. **免登录只有 720P/360P**：`playurl` 在未登录下 `accept_quality` 实测 `[64, 16]`。
   这是平台限制；界面里如实显示 720p，不假装能出 1080P。
5. **多段 durl 顺序播放**：`PlaybackCandidate.segments` 承载分片列表，播放页用 `setMediaItems(...)` 串成队列。
6. **默认打包并启用**（覆盖 ADR-0005 中「B 站源默认不打包」的旧结论）：它现在是产品的主内容源。

## 后果

- 需要长期跟进的脆弱点：WBI mixinKey 表、风控（412）、清晰度档位随时可能变。所有失败都映射成
  `RegionBlocked / NotFound / RateLimited / AuthRequired`，界面给可读的错误而不是空白。
- `PROVIDER` 契约没有因为 B 站而变形：新增源依旧只是「新模块 + DI 注册一行」。
- 弹幕、番剧、直播、登录态升级（1080P+）都在本 ADR 之外，未实现，也不在 0.4.x 承诺内。
