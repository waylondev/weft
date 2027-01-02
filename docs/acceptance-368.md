# Weft 368 / 0.64.51 TVBox 无后缀地址运行时嗅探自愈 · 真机验收报告

> 验收时间：2027-01-02（凌晨）
> 设备：MI 8 SE（sirius，Android 10 / API 29，横屏逻辑 2244×1080，density 440），adb 序列号 `3453c485`
> 包：`versionCode=368` / `versionName=0.64.51`，完整 R8 release，签名证书 SHA-256 `6ad192df4ac074c93f52c0fbe22376eca2a85bc07e0a447d87633da062e63f48`（与 347–367 一致，可 `-r` 保数据覆盖安装）
> 最终 APK：3,103,555 B，SHA-256 `95c6995902fb906e11149c38411d253db597b6cd8a5038980e470d57906ba39a`
> 关联：`regression-matrix.md` §7.13、`pagination-matrix.md` §0.1 / §2.8、`CHANGELOG.md` 368 条目

---

## 0. 最终结论（先看这里）

- 🟢 **TVBox 多站聚合成功路径首次在真机跑通（全部使用真实在线地址，无 mock 充当验收）**：真实双标准苹果 CMS（`type=0`、`searchable=1`）配置，手机端完成「添加 → 首页分类 → 串行聚合 24 条单批到底 → 多站来源详情 → 真实播放 → 跨站搜索合并 → 详情 / 选集 / 相关推荐」全链路。
- 🟢 **修复并真机验证「无 `.json` 后缀 TVBox 订阅被误判为单站 CMS」的 P2 缺陷**：添加时仍按既有决策只做后缀预判（不发探测请求，避免慢地址卡十秒）；首次列表 / 搜索复用**当次业务响应**做结构嗅探，识别为订阅配置后自动升级为多站聚合，并把持久化类型从 `CMS` 校正为 `TVBOX`（重启后源管理标签由「CMS」变「JSON」为直接证据）。**零额外探测请求**。
- 🟢 **「我的」管理一致性回归通过**：收藏（含 367 方案 A 边界文案）、缓存（2 条 / 242MB、卡片观看进度条、管理态单删）、观看记录（41 条、管理态单删）三类管理体验一致；未执行任何「清空」二次确认，未删除用户缓存 / 收藏 / 历史。
- 🟢 全量 **634 个 JVM / 单元测试、92 个 suite，0 failures / 0 errors / 0 skipped**；release R8 构建成功。
- ⚪ **仍未验（不得记为通过）**：85 寸大屏 / 物理遥控器焦点闭环 / overscan / 低端盒（手机 + adb 不能替代，最高优先级缺口）；聚合搜索「40 条上限」的真机精确条数（代码 `take(40)` + 单测锁定，真机仅验证合并与到底）；聚合卡片是否显示来源角标（当前仅详情页有「来源 · 站点」，卡片 `badge` 字段已赋值但 UI 未明显渲染，属可选一致性项，本轮未改）；纯爬虫 / XML 配置的「空源引导」分支仅 JVM 单测覆盖（未在真机构造该无后缀配置）；中文拼音 IME（按用户要求跳过）；各「清空」批量二次确认真删（保护用户数据）。

---

## 1. 背景：为什么会有这个修复

用户要求 TVBox 必须「配置个真实地址就测」，不能用 mock 代替真机。实测用户提供的公开订阅 `https://fastly.jsdelivr.net/gh/SakuraByteCore/subHub@main/tvbox.json`：

- 云主机：HTTP 200，约 106KB，211 个站点；其中 `type=3` Jar/JS/Python 爬虫 179 个（Weft 不下载、不执行）、`type=1` XML 30 个（当前仅支持 JSON，诚实跳过）、`type=0` 仅 2 个且 `api` 为 `/at/xml/`（suonizy.com、suoniapi.com），云主机复测均 503。
- 手机（MI 8 SE，家庭 WiFi）：能 ping 通 fastly 节点（约 100ms、0% 丢包），但 HTTPS 拉取超时；UI 正确显示订阅专用引导 + 重试（截图 `tv3`，367 包）。

结论：**该公开订阅在当前网络下既拉不到、即便拉到也没有可播 JSON 源，不能记为「聚合成功」**。为拿到真实聚合成功路径，在云主机用 `ac=videolist&pg=1&limit=24` 实测一批采集站，选定两个真实可用的标准苹果 CMS 构造**仅用于验收、不内置不分发**的双源配置：

| 测试站点 | 真实接口 | 上游行为（云主机 curl 实测） |
|---|---|---|
| 聚合测试-360zy | `https://360zy.com/api.php/provide/vod/` | 服务端强制 `limit=20`，`pagecount=3920`，`total=78385` |
| 聚合测试-巨量 | `https://api.juliang.live/api/provide/vod/` | 原生 `limit=24`，`pagecount=15211` |

配置内容（357B）：`{"sites":[{key:t360zy,name:聚合测试-360zy,type:0,api:<360zy>,searchable:1},{key:juliang,name:聚合测试-巨量,type:0,api:<巨量>,searchable:1}]}`，经临时短链分发（短链 path 无 `.json` 后缀，正是缺陷触发条件）。

> 该地址与站点仅为本次真机验收临时使用，**不写入代码、不内置、不随 Release 分发**；验收后已从手机删除该订阅。

---

## 2. 缺陷与修复设计

### 2.1 缺陷

`SourcesViewModel.addSubscription()` 添加时**只按 URL 后缀预判类型**：`substringBefore('?').endsWith(".json")` 记为 `TVBOX`，否则记为 `CMS`。这是有意决策——添加时不发探测请求（慢地址探测要等十秒，用户会以为按钮坏了）。

但无 `.json` 后缀的短链 / 网盘地址（如 `https://aka.doubaocdn.com/s/xxxx`）实际可能是 TVBox 配置。旧逻辑把它当单站 CMS：

- 列表请求 `...?ac=videolist&pg=1&limit=24` 返回的是配置 JSON（无 `list[]`），被当成「空列表 / 已到底」；
- 搜索同样 0 条；
- 即使从缓存进入详情，站点 `key` 与单站 `config.id` 对不上，详情 / 播放 / 相关推荐命中失败。

### 2.2 修复（复用业务响应，零额外请求）

坚持「添加时不探测」，改为在**本来就要发的列表 / 搜索请求响应**里做结构嗅探：

1. `CmsApi.VodPage` 新增 `configBody: String?`；`parseList` 解析前用 `isSubscriptionConfig(root)` 判定（含 `sites[]` 或 `urls[]` 数组，且**无** `list[]` 数组——标准苹果 CMS 列表必有 `list`，不会误判），命中则返回空 items + 原始配置文本。
2. `SubscriptionProvider` 新增内部信号 `UpgradeToTvBox(body)`：
   - `list()` 的 CMS 分支 `listCms` 收到 `configBody` 即抛信号；捕获后用该 body `expandTvBox()` 展开多站、`correctKind()` 落盘，本次直接 `listAggregated()` 出聚合结果，**不重复请求根配置**。
   - `search()` 抽出 `searchSources()`，同样捕获信号后展开并对真实子站重搜（子站搜索带 `wd=`）。
3. `sourcesOf()` 把 `expanded` 内存缓存检查**提前到 kind 判断之前**：升级后 list / search / detail / resolve / related 任意入口都先命中同一份展开结果，保证详情里的站点 `key` 与列表一致。
4. `correctKind()` 通过构造回调 `onKindCorrected` 通知上层：`AppModule` 调 `WeftStore.updateSubscriptionKind(id, "TVBOX"|"CMS")` 只改类型，不动 URL / 名称 / 启用状态；落盘失败 best-effort 不阻断本次展示（下次进入再次嗅探），`CancellationException` 照常传播不被吞。
5. **空源引导一致性（review 增补）**：升级后若配置里没有任何可播放站点（`sites` 全是爬虫 / XML / 停用，或空 `sites`），抛 `ProviderError.Unsupported(emptyMessage)`，与正常 TVBox 分支的「已跳过：N 个 JS/Python 爬虫站点 / XML 站点…」引导完全一致，而不是让聚合器报技术化的「all 0 sources unreachable」。

### 2.3 架构合规

- 差异只走「能力 / 结构判定 + 标准契约」，没有按 `providerId` 写分支；新源仍只需实现 `VideoProvider`，公共层不感知具体站点。
- 嗅探是订阅模块内部的格式自愈，不改变分页契约：聚合仍诚实单批 24、`nextPage=null`；搜索仍统一单批 40、不分页。
- 测试用 `HttpTransport` 假实现隔离网络边界（断言真实解析 / 聚合 / 去重 / 分页 / 回调 / 请求 URL），**不替代真机**；真机成功路径全部使用真实在线地址（见 §3）。

---

## 3. 真机验收记录（MI 8 SE，完整 R8 覆盖安装）

> 截图目录：Windows `C:\weft-test\shots368\`（`v1–v25` 来自首个 368 构建 `9a650788`；`f1–f8` 来自最终构建 `95c69959`，二者仅差 §2.2 第 5 点的空源错误分支，主成功路径代码一致）。

### 3.1 无后缀地址的误判 → 自动升级（核心）

1. 源管理添加 `https://aka.doubaocdn.com/s/iB2WjmAGAV`（**无 `.json` 后缀**），提示「已添加『aka.doubaocdn.com/s』，去首页看看」；列表标签为 **CMS**（添加时后缀预判，符合设计）。`v6` / `v7` / `f3`。
2. 回首页「订阅源」点该分类：先显示通用加载「正在加载这个分区…」（`v9a`），随后自动展开双站聚合，首屏与既有聚合结果一致（`v9` / `f4`）。
3. 滚动到底：**第 21–24 条为巨量的 4 个内容**（借命灯 / 小表弟之无限纵横图 / 美妖姐姐麾下全是呆瓜 / 明朝败家子动态漫，与云主机 curl 巨量首页前 4 条一致），底部「已经到底了」——证明先取 360zy 20 条、再补巨量前 4 条凑满 `PAGE_SIZE=24` 即停，**单批不分页**（`v10`）。最终包 `f5` 同样到底，末屏含巨量内容。
4. 点巨量《借命灯》进详情：标签「**来源 · 聚合测试-巨量**」、共 46 集、简介 / 选集完整（`v11`）；最终包点末屏巨量《顶级气运，悄悄修炼千年动态漫》：来源同为「聚合测试-巨量」、共 298 集（`f6`）。
5. 点播放真实出画（古巷红灯笼正片画面，全屏横屏），播放 / 解析 `resolve` 链路正常（`v12`）；返回详情按钮变「继续播放」，续播记忆正常（367 已验，本轮回归）。

### 3.2 跨站搜索合并

- 订阅源搜索页 placeholder 为「在订阅源搜索，例如 三体」，无站点分段（符合「只读当前源」决策）。
- 中文无法用 `adb input text` 输入，点最近搜索词「AI」复搜：结果为两站合并的短剧列表，封面懒加载后正常、标题 / 集数完整（`v15`）；滚到底「已经到底了」，末行含 360zy 的《饭局风云 AI》（72 集，`v16`）。
- 云主机补证召回规模：360zy `wd=AI` `total=5425`、本页 20 条；巨量 `total=1000`、本页 20 条；代码 `take(MAX_SEARCH_ITEMS=40)`，与「两站各 20、上限 40」吻合。**真机未精确数清最终条数**，40 上限由单测锁定（见 §5）。

### 3.3 类型校正持久化（重启）

- 升级成功后进入「源管理」，该无后缀条目标签已由 **CMS 变为 JSON**（`v19`），直接证明 `onKindCorrected → WeftStore.updateSubscriptionKind` 落盘。
- `am force-stop` 杀进程重启，再点该分类仍正常聚合（`v17` / `v18`）。

### 3.4 临时数据清理

- 验收后在「源管理」删除临时 `aka.doubaocdn.com/s` 订阅，订阅恢复为用户原有 3 条：M3U「中国频道」、CMS `360zy.com/api.php`、JSON `fastly.jsdelivr.net/.../tvbox.json`（`v20` / `f8`）。
- 未删除 360zy、fastly、M3U 中国频道；未动 B站登录态、云端收藏、本地缓存与历史。

### 3.5 「我的」管理一致性回归（368 改动了 `WeftStore` 与 DI 装配）

- 「我的」页：B站账号「干饭人王老五」登录态保留；收藏 · 0，方案 A 边界说明正确显示「删除B站收藏会同步取消其云端收藏夹；『清空收藏』仅清本机，不影响云端。」（`v21`）。
- 缓存 · 2 / 242MB：两张缓存卡底部均有青色观看进度条（《呆傻派对 35.0》《建造时间从 1 天到 5 万天…》），右上为时长 / 剩余时间；点「管理」进入管理态，每卡左上角红色「删除」（单独删除），顶部「完成」，提示「按确认键删除；下载中删除会停止并清理」（`v22` / `v23`）。
- 观看记录 · 41：卡片带「剩余 m:ss」；点「管理」进入同样的每卡红色「删除」+「完成」+「按确认键删除」（`v24` / `v25`）。
- 缓存 / 观看记录 / 收藏三类管理态交互与视觉一致；**未点击任何删除或「清空」二次确认**（保护用户 242MB 缓存与历史数据）。

---

## 4. 自动化测试与构建

- 新增 `SubscriptionProviderTest` 5 例（fake 仅隔离 HTTP 边界）：
  1. CMS 类型的无后缀地址返回 TVBox 配置 → 升级多站聚合、回调校正为 `TVBOX_JSON`、根配置仅请求 1 次（不重复拉根）、两个真实子站各请求一次；
  2. 搜索遇到订阅配置响应 → 升级并对子站带 `wd=` 重搜；
  3. 普通 CMS 响应保持单站真分页（`nextPage=2`）、不触发校正、只请求该地址；
  4. `TVBOX_JSON` 类型直接拉根配置，根请求不带 `ac=videolist`（裸 GET）；
  5. 升级后配置无可播放站点（空 `sites`）→ 抛 `ProviderError.Unsupported` 引导、类型仍校正、不产生子站请求（review 增补的空源分支）。
- `CmsApiTest` +2：`isSubscriptionConfig` 命中 / 不命中（含标准 CMS 列表、错误响应）。
- 全量 `./gradlew test`（JDK 21）：**92 suites / 634 tests / 0 failures / 0 errors / 0 skipped**（较 367 的 627 净增 7：SubscriptionProviderTest 5 + CmsApiTest 2）。
- `:app:android-tv:assembleRelease` BUILD SUCCESSFUL；`apksigner verify` 通过，证书 SHA-256 与 347–367 一致。

---

## 5. 未验项与边界（不得记为通过）

1. **TV 真机缺口（最高优先级，手机不能替代）**：85 寸大屏、物理遥控器焦点导航 / 弹层闭环、overscan、低端盒性能与内存。
2. **聚合搜索 40 上限精确条数**：真机仅验证合并结果与「已到底」；两源各 20、`take(40)` 由云主机 curl 与 JVM 单测佐证，未在手机上逐条数到 40。
3. **聚合卡片来源角标**：当前来源只在详情页以「来源 · 站点」展示；列表卡片 `badge = source.name.take(6)` 已赋值但 UI 未明显渲染。是否在卡片角标显示来源属可选一致性增强，本轮按「不堆功能」未改，留待产品确认。
4. **空源引导真机**：纯爬虫 / XML 型无后缀订阅的「不支持」引导仅 JVM 单测覆盖；真机用的是双可播 JSON 源。
5. **fastly 公开订阅**：手机端网络超时、云主机虽 200 但无可播 JSON 源（179 爬虫 / 30 XML / 2 个 type=0 为 503），未记为聚合成功；该地址也不内置。
6. 中文拼音 IME 搜索按用户要求跳过（`adb input text` 不支持中文）。
7. 各「清空」批量操作二次确认后的真删除未在真机执行（保护用户数据；360 起同一 `ArmableButton` 武装两步链路与单测覆盖）。
8. 366 遗留 ⚪ 项状态不变：PeerTube 滚动 / 搜索、A站其余频道深翻、Internet Archive 在线、本地行为数据导出 SAF、多 P 选集面板等。

---

## 6. 数据说明

- 验收前：本地收藏 0、云端默认收藏夹 5 个用户旧收藏；缓存 2 条 / 242MB；观看历史 37 条；订阅 3 条（M3U 中国频道、360zy、fastly）；B站保持登录。
- 验收后：临时双源订阅已删除，订阅恢复为上述 3 条；收藏 / 云端 / 缓存未删改；观看历史因真机播放《借命灯》《顶级气运》等新增 4 条（37→41），属正常播放流水（300 条硬上限自动裁剪）。
- 临时测试配置（`/tmp/weft-tvbox-agg-test.json`、Windows `C:\weft-test\tvbox-agg.json`、临时短链）仅验收使用，不入库、不随包分发。

## 7. 截图索引（Windows 本地，未入库）

- 368 主流程（首个构建）：`C:\weft-test\shots368\v6_input_nosuffix.png`、`v7_added_cms.png`、`v9a_loading.png`、`v9_agg_upgrade.png`、`v10_agg_bottom.png`、`v11_detail_juliang.png`、`v12_play.png`、`v15_search_results.png`、`v16_search_bottom.png`、`v18_after_restart.png`、`v19_manage.png`（CMS→JSON）、`v20_cleaned.png`、`v21_mine.png`、`v22_mine2.png`、`v23_cache_manage.png`、`v25_history_manage.png`。
- 最终构建冒烟：`f1_launch.png`、`f3_added.png`（CMS）、`f4_agg_final.png`、`f5_agg_bottom.png`、`f6_last_detail.png`（来源·巨量）、`f8_cleaned.png`。
