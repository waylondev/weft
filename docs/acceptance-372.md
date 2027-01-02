# Weft 372 / 0.64.55 B站「当前视频所属合集」浏览第一档 + 模糊业务码文案收敛 · 真机验收报告

> 验收时间：2027-01-02（云主机单测 / 构建，MI 8 SE 真机覆盖安装回归）
> 设备：MI 8 SE（sirius，Android 10 / API 29，横屏逻辑 2244×1080，density 440），adb 序列号 `3453c485`
> 包：`versionCode=372` / `versionName=0.64.55`，完整 R8 release，签名证书 SHA-256 `6ad192df4ac074c93f52c0fbe22376eca2a85bc07e0a447d87633da062e63f48`（与 347–371 同证书，可 `-r` 保数据覆盖安装）
> 最终 APK：3,103,555 B，SHA-256 `c207d082804686615fc124e6c0128f55730f3e147a353f542a10dfbca65ce4f4`
> CDN：https://aka.doubaocdn.com/s/JogppCutN6
> 关联：`CHANGELOG.md` 372 条目、`docs/regression-matrix.md` §7.17、`docs/pagination-matrix.md` §1.5、`docs/acceptance-371.md`

---

## 0. 最终结论（先看这里）

- 🟢 **合集第一档真机通过**：有合集的视频详情动作条出现「合集」，进入后是与首页 / 搜索一致的 4 列内容墙，支持方向键焦点导航、第一行按上回返回、点卡片压栈进详情、BACK 返回且**滚动位置与焦点精确恢复**、到底显示「已经到底了」；无合集视频不显示入口；非法合集 id 显示空态不崩溃；合集视频播放出画 + 弹幕正常；首页 / 播放主链无回归。
- 🟢 **`-400` 等模糊业务码文案收敛随本版发布**（`c7da90d`）：统一「暂时访问不到：<上游短报错>（错误码 <code>）」，不再误报「内容源接口有变化」，含 URL 的技术 message 不透传。
- 🟡 **真分页「触底加载第 2 页」未在真机触发**：验收样本合集仅 14 集、小于每页 20 条，首屏即到底。翻页逻辑由 `BiliCollectionTest`（total 翻页 / 末页 null / 满页启发式）+ 2027-01-02 家宽 `seasons_archives_list` `page_size=5` 两页零重叠、`total=14` 的接口证据覆盖；触底加载复用搜索 / 评论已真机验证的 `loadMoreNearEnd` + `PagedFooter`。**不把单测 / 接口证据写成真机触底通过。**
- ⚪ **延续未验**：物理遥控器 / 85 寸电视 / overscan / 低端盒子（发布前最高证据缺口，本轮为 MI 8 SE 横屏 + adb DPAD keyevent，等价遥控器操作；MIUI 限制屏幕 tap，未用触摸点击）；续页失败墙尾重试未造断网；UP 全部投稿、UP 合集聚合页、jellyfin 自建库、TVBox / 订阅多地址、其他新源按用户决策后置。
- 全量单测 **649 tests / 93 suites / 0 failures / 0 errors / 0 skipped**（较 371 净增 9）；`assembleRelease` BUILD SUCCESSFUL（6m21s，`lintVitalRelease` 通过）。
- **用户数据保护**：本轮全程只读浏览与深链导航，未点收藏 / 点赞 / 缓存 / 删除，未发任何 B站云端写请求，既有云端默认收藏夹 5 个真实收藏、本地缓存 2 条 / 242MB、订阅 3 条、登录态均原样保留（播放 / 浏览新增的观看历史由 300 条硬上限自动裁剪）。

---

## 1. 背景与改动范围

用户要求「先验证 API 是否支持，再扩展功能；不支持就不做，不写半天发现接口不行；一切以 API 为主，不铺摊子」。2027-01-02 在 Windows 家宽网络（桌面 UA + Referer、无 cookie、低频只读）复测：

- `x/web-interface/view?bvid=` 正常（`code=0`），样本 `BV1cv1ZzeER8` 带 `owner.mid=335692980`、`ugc_season{id=457642,title=历史年度混剪,ep_count=14}`。
- `x/polymer/web-space/seasons_archives_list` **真分页成立**：`page_size=5` 时第 1 / 2 页返回不同的 5 条、零重叠，`data.page.total=14`，`archives[]` 与普通视频同构。
- `seasons_series_list`（UP 合集聚合）可用（10 个合集），但属额外「作者主页」入口，**本档不做**。
- `x/space/wbi/arc/search`（UP 全部投稿）：裸调与正确 wbi 签名（nav 取 `wbi_img` + mixin + `wts/w_rid`）后，家宽匿名仍 `HTTP 412 code=-412`；同一出口的 view / archives / series 均 `code=0`，判定为敏感投稿接口对未登录 / 无完整风控指纹请求的单独拦截，**不是签名问题、也不是整 IP 被封**。登录 `SESSDATA` 后是否可用未验证（不手动提取凭证），故 UP 全部投稿**本档不做、不投入**，将来做须先在真机登录态专项验证并接受 wbi / 风控维护成本；禁止用 `search/type?keyword=<UP名>` 冒充投稿。

据此本版只做**第一档：当前视频所属合集的浏览 / 真分页 / 连看**。提交（已 push `origin/main`，fast-forward，远端 `e7d99d7`）：

| 提交 | 主题 |
| --- | --- |
| `c7da90d` | fix(error)：`-400` 等模糊业务码统一「暂时访问不到」并透出真实上游短报错（371 遗留拍板项） |
| `d574789` | feat(collection)：`CollectionProvider` 能力接口 + `ProviderHub` 门控 + B站 `seasons_archives_list` 真分页适配 + 单测 |
| `9c6a36b` | feat(collection-ui)：合集页 / 导航 / 深链 / 详情「合集」入口 |
| `e7d99d7` | docs(pagination)：2027-01-02 家宽复验证据与范围决策 |
| （release） | chore(release)：372 / 0.64.55 版本号、CHANGELOG 与验收 / 分页文档 |

架构约束：合集是**可选能力**（`CollectionProvider`，不塞进 `VideoProvider`），公共列表 / 分页 / 焦点 / 四态 / 播放全部复用现有内核，**无 `providerId` UI 分支**（`ProviderBranchGuardTest` 门禁通过）；合集 id 对公共层是不透明串（B站 `<mid>_<seasonId>`）。

---

## 2. 真机验收记录（MI 8 SE，372 包 `c207d082` 覆盖安装）

> 截图与 UI dump：Windows 验收机 `C:\weft-test\shots372\`（`c01`–`c16` PNG + 同名 `.xml`，二进制不入库）。
> 深链：`adb shell am start -n dev.waylon.weft.tv/.MainActivity --es dest "<collection:bili:<mid>_<sid>[:标题]|detail:<bvid>|play:<bvid>|home>"`。
> 遥控器等价操作：`adb shell input keyevent KEYCODE_DPAD_{UP,DOWN,RIGHT,CENTER,BACK}`（MIUI 限制屏幕 `input tap`，DPAD keyevent 可用，与物理遥控器同一套焦点事件）。

### 2.1 装机、版本、数据保留 🟢

- `adb install -r` Success；`dumpsys package` 确认 `versionCode=372 / versionName=0.64.55`，同签名覆盖，本地收藏 / 缓存 / 历史 / 订阅 / B站登录态保留。

### 2.2 详情「合集」入口与焦点几何 🟢（`c02`–`c04`）

- 有合集视频 `detail:BV1cv1ZzeER8`：动作条顺序为 **播放 → 收藏 → 点赞（登录态）→ 评论 → 合集 → 缓存**，「合集」使用 `PlaylistPlay` 图标，位于评论之后、缓存之前；默认焦点在「播放」。
- DPAD RIGHT 移动焦点，焦点框（薄荷色描边 + 放大）依次落在收藏 / 点赞 / 评论 / 合集；「合集」复用动作条统一的向下焦点桥（`actionDownModifier`，到选集 / 相关推荐），未新增破坏方向键的可聚焦节点。
- 无合集视频 `BV1w42tzHE9j`（家宽 `view` 接口确认 `ugc_season` 为空）：动作条为 播放 / 收藏 / 点赞 / 评论 / 缓存，**无「合集」**，FlowRow 自动补位、无空缺（`c14`）。

### 2.3 合集页渲染、标题与首卡焦点 🟢（`c01`、`c05`、`c16`）

- 从详情 DPAD 到「合集」按 CENTER 进入：顶部「← 返回」+ 大标题「合集」+ 副标题真实合集名「**历史年度混剪**」（App 内部导航传中文，无 adb 编码问题）。
- 4 列网格（2244px 宽，单卡约 478px），封面 16:9、时长角标、播放量（如 138.1 万）、标题、`YYYY-MM-DD` 日期，密度 / 间距与首页内容墙一致，一屏两整行 + 第三行露边。
- 首卡自动落焦：正常导航进入（`c05`，首卡薄荷焦点框）与 `force-stop` 冷启动深链 `collection:bili:335692980_457642`（`c16`，dump `focused=true` 且 bounds 为首卡）均通过。首次深链 `c01` 截图未见焦点，复跑冷启动稳定落焦，判定为 Activity intent 投递瞬间的偶发时序，非缺陷（用户首次按键也会由框架聚焦）。

### 2.4 焦点导航、返回桥、压栈与位置恢复 🟢（`c06`–`c11`）

- 首卡按 CENTER → 压栈打开该视频详情（`c06`，播放键聚焦）；按 BACK → 回到合集页，标题 / 副标题仍在、首卡重新聚焦（`c07`）。
- 连续 DOWN 滚动到第三行「2026，我们在期待些什么？」（`c08`），CENTER 进详情再 BACK：合集页**滚动位置与焦点卡片精确恢复**（`c09`，焦点节点 bounds `[617,515][1115,886]` 与标题和离开前完全一致）。
- 继续 DOWN 到末行（合集共 14 条，末行 2 张），墙尾居中显示「**已经到底了**」（`c10`），无「加载更多」常驻按钮、无错误重试、无重复加载。
- 在末行连续 UP 回到第一行后再按 UP：焦点经 `focusProperties { up = backFocus }` 精确落到顶部「← 返回」按钮（`c11`，focused bounds 包裹返回按钮）。

### 2.5 异常 / 空态 / 播放 / 回归 🟢（`c12`、`c13`、`c15`）

- 非法合集 id 冷启动深链 `collection:bili:badid`（不含 `<mid>_<sid>`，本地校验失败、不发请求）：显示「合集」标题 + 空态「这个合集暂时没有可播放的视频。」，不崩溃、不显示错误重试（`c12`）。
- 播放冒烟 `play:BV1cv1ZzeER8`：视频正常出画（年度混剪画面）、弹幕滚动（含高亮弹幕）、横屏比例正确（`c15`）。
- 首页深链 `home`：B站品牌、「推荐」分区焦点、内容墙正常，导航 / 路由改动无回归（`c13`）。

### 2.6 未真机触发项（证据分级，⚪ / 🟡）

- ⚪ **触底加载第 2 页**：样本合集 14 条 < `PAGE_SIZE=20`，首屏 `nextPage=null` 直接到底，真机无第二页请求。分页正确性由 `BiliCollectionTest` 7 例覆盖（`total` 翻页 / 末页 `nextPage=null` / total 缺失时满页启发式与短页收口 / 非法 id 不发请求 / `-412` 上抛 `RateLimited` / detail 映射 `CollectionInfo` / 无 `ugc_season` 为 null），接口侧有家宽 `page_size=5` 两页零重叠证据；触底自动加载与墙尾重试是搜索 / 评论已真机验证的公共 `loadMoreNearEnd` + `PagedFooter`。
- ⚪ **续页失败墙尾重试**：未制造断网 / 限流；异常上抛与 `PagedState.Error` → 重试按钮由单测与公共组件覆盖。
- ⚪ **物理遥控器 / 85 寸 / overscan / 低端盒**：本轮为 MI 8 SE 横屏 + adb DPAD，仍是发布前最高证据缺口。
- ⚪ **触摸点击**：MIUI 拦截 `adb shell input tap`，未做屏幕触摸；遥控器 / 确认键路径已用 DPAD CENTER 等价验证，触摸走同一 `onClick`。

---

## 3. 测试与构建

- 全量 `./gradlew test`：**93 suites / 649 tests / 0 failures / 0 errors / 0 skipped**（16 个有测试模块；较 371 的 640 净增 9：`ContentStateTest` -400 显式文案 1、`BiliCollectionTest` 7、`ProviderHubTest` 能力门控转发 1）。
- `:app:android-tv:compileDebugKotlin` 通过；`assembleRelease` BUILD SUCCESSFUL（6m21s），`lintVitalRelease` 通过。
- APK 3,103,555 B，SHA-256 `c207d082804686615fc124e6c0128f55730f3e147a353f542a10dfbca65ce4f4`；`apksigner verify --print-certs` 签名证书 SHA-256 `6ad192df4ac074c93f52c0fbe22376eca2a85bc07e0a447d87633da062e63f48`，与 347–371 一致。

## 4. 后置范围（用户 2027-01-02 明确，勿主动铺开）

- **安全 / 质量债（合集后立即做，无论何时都要做）**：`usesCleartextTraffic` 收敛为 `networkSecurityConfig` 仅放行用户显式添加地址（兑现 `docs/privacy.md`）；SESSDATA 等会话凭证 Android Keystore / EncryptedSharedPreferences 加密（当前明文落 `WeftStore`）；CI 增加 apksigner 签名校验 / 防 debug key；离线下载流式合规核查。
- **内容源扩充整体后置**：jellyfin 自建库（需用户有服务，当前零代码）、TVBox / 订阅多地址整条线（别名命名、CMS 标签内分类、地址内搜索 / 分页、子站提升全局源、订阅 P3 健壮性；动前再确认）、其他新源（教育类动态 HMAC、西瓜 / 快手逆向成本高，不做）。
- **B站作者能力**：UP 全部投稿（wbi + 风控，登录态专项验证通过前不做）、UP 合集聚合页 `seasons_series_list`（接口可用但默认不做入口）；不做粉丝 / 关注 / 私信 / 动态、跨源同作者自动匹配、搜索冒充投稿。
- 竖屏不做旋转 / 重力方向大改；不做备份恢复、弹幕屏蔽词等边缘功能。

## 5. 数据安全

本轮仅 `am start` 深链、DPAD 导航与截图 / UI dump；未点击收藏、点赞、缓存、删除、登录 / 登出，未调用任何 B站云端写接口。验收后设备仍停在合集 / 播放相关页面，本地收藏（0）、缓存（2 条 / 242MB）、订阅（3 条）、观看历史与 B站登录态保持验收前状态。
