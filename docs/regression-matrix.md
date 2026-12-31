# Weft TV 回归用例库

> 用途：每一轮改动后，按「影响面矩阵」选必跑用例回归，并在文末「执行记录」登记。
> 修复任何用户可见 bug 前，先在本库补一条能复现的用例（能自动化就补 JVM 单测，不能就写清按键序列），再改代码、同路径回归。
>
> 边界：本文件只维护**操作步骤、预期行为、影响面选择**。各源真实分页参数 / 能力位 / 风控实测结论以
> [`pagination-matrix.md`](pagination-matrix.md) 与 [`provider-contract.md`](provider-contract.md) 为准，这里不复制、不写死。
> 产品红线与 12 项一致性维度以 [`../AGENTS.md`](../AGENTS.md) 第 3.3 节、[`product-principles.md`](product-principles.md) 为准，本库是其可执行展开。

---

## 0. 使用规则

1. **先选子集再动手验收**：按第 4 节「改动影响面 → 必跑子集」确定范围；改了公共内核（焦点 / 状态 / 分页 / 播放 / 弹幕 / 错误态）默认跑全量冒烟，不允许只验被改的那个源。
2. **每个源都要过主链路**：首页分区 → 搜索 → 详情 → 播放 → 返回恢复，逐源在第 3.7 节矩阵登记；源不支持的能力标 `➖`（不渲染入口、不放假数据），不能留空或假装通过。
3. **自动化与真机分工**：纯逻辑 / 状态机 / 解析 / 分页 / 焦点判定走 JVM 单测；遥控器焦点、弹层闭环、真机性能、TV 大屏 overscan 只能真机 / 电视验收，不得用单测或手机结果顶替 TV 专项。
4. **焦点以截图青框为准**：Compose 根节点的 `uiautomator` 焦点上报可能误报，判断焦点位置看截图；遥控器单步间隔 ≥600ms，避免连按丢键。
5. **验收取证**：截图存 `C:\weft-test\shots\`（命名 `r<版本>-<用例编号>-<序号>.png`），关键日志 `adb logcat -d -s AndroidRuntime:E Weft:V`；每条结论可复现（设备、版本号、命令 / 按键、通过 / 失败 / 未验、截图）。
6. **失败即停**：真机不通过不得提交「待修」版本；无法验收先 `adb devices -l` 记录实际环境，禁止用「应该没问题」收尾。

---

## 1. 通用前置

- 设备：手机真机（如 MI 8 SE，横屏 2244×1080，Android 10）做功能与焦点冒烟；电视大屏（1920×1080 / 85 寸、真实遥控器、overscan、低端盒性能）做 TV 专项，二者分别记录。
- 安装后核对版本：`adb shell dumpsys package dev.waylon.weft.tv | grep -E "versionCode|versionName"`，必须等于本次产物（debug 包名是 `dev.waylon.weft.tv.debug`）。
- 中文输入：该机 `adb shell input text` 对中文 IME 无效，搜索中文用已登录 / 已剪贴板粘贴或真机手动输入；**搜索 loading / 防抖用例可先用英文 / 数字词在慢源上验证时序**。
- 夜间调试保持静音；只清理本项目自己的 Gradle 进程与缓存，不动其他会话。
- 按键：`KEYCODE_DPAD_UP/DOWN/LEFT/RIGHT`、`KEYCODE_DPAD_CENTER`(OK)、`KEYCODE_BACK`、`KEYCODE_MENU`。

---

## 2. 全局公共用例（COMMON，每次出包必跑）

| 编号 | 操作 | 预期 | 类型 |
|---|---|---|---|
| COMMON-01 | 冷启动 / 杀进程重启 / 切后台 30s 回前台 | 不白屏黑屏；有确定焦点（首页首行或上次位置）；不崩溃、不重复弹层；状态正确恢复 | 真机 |
| COMMON-02 | 连续进出 5 分钟（首页↔详情↔播放↔我的） | 无 ANR / 崩溃，内存不持续上涨，`AndroidRuntime:E` 无新异常 | 真机 |
| COMMON-03 | 任意页面按 BACK 逐级返回 | 面板开着先关面板；其余按导航栈返回；播放页 BACK 直接退出播放（当前刻意决策：不先收控制条）；返回后焦点回到来源位置 | 真机 |
| COMMON-04 | 任意加载中页面 | 每次网络请求都有 `loading → 内容 / 空态 / 错误` 之一；无空白无反馈、无「点了没反应」 | 真机 |
| COMMON-05 | 断网 / 弱网（飞行模式或限速）后操作 | 公共错误态 + 重试；已有内容的页面保留旧墙与焦点，错误不占满屏、不出现两个重试 | 真机 |
| COMMON-06 | 详情 / 播放 / 搜索 / 列表间快速切换（慢源） | 过期请求的成功 / 失败 / 取消写回被代际丢弃，不覆盖新上下文，不出现旧源重试按钮残留 | 单测 + 真机 |
| COMMON-07 | 遥控器全路径：方向键 / OK / BACK / MENU | 所有功能遥控器可达，无零焦点、无焦点落到不可见元素、无焦点框消失 | 真机 |
| COMMON-08 | 触摸路径（手机）：点 / 双击 / 横拖 / 竖划 / 长按 | 与遥控器行为一致；直播下双击快进 / 横拖 / 长按倍速不生效且无无效 HUD 残留 | 真机 |

---

## 3. 模块用例

### 3.1 首页 / 分区 / 源切换（HOME）

| 编号 | 操作 | 预期 | 类型 |
|---|---|---|---|
| HOME-01 | 进首页，默认源为当前全局源；顶部源标识与分区行正确 | 源名取自 `Provider.displayName`，不硬编码别名；分区来自上游真实分区（非搜索伪装） | 真机 |
| HOME-02 | 左右移动分区行、源行；焦点到屏外项 | 自动 `bringIntoView`，焦点框可见，不跳排、不回弹 | 真机 |
| HOME-03 | 选中一个分区，向下进内容墙；连续滚动到底 | 按 `pagination-matrix` 真分页加载；有真实 `nextPage` 才翻页；整页重复 / 零新增 / 上游终止即停并显示「已经到底了」；不本地切片假分页 | 真机 + 单测 |
| HOME-04 | 固定榜单 / 一次性清单分区 | 第一页给全，滚动不触发假分页、不显示假「加载更多」 | 真机 |
| HOME-05 | 切分区 / 切源 | 内容区居中加载（无旧墙时）；清掉上一上下文错误与在途响应；滚动位置与焦点按设计重置 | 真机 |
| HOME-06 | 分区行「更多」面板 | 分组 + 当前选中勾 + 可直接开关；BACK / 点外部关闭回触发项；焦点闭环 | 真机 |
| HOME-07 | 源行切换（含「更多源」面板，348 起） | 固定顺序；源多到放不下时行尾「更多」，面板与分区「更多」交互一致；开关即时生效并记忆；不做拖拽排序 | 真机 |
| HOME-08 | 源开关关闭后回到首页 / 搜索 | 该源入口与作用域消失；已在该源的页面按返回正确处理；开关幂等、重启保留 | 真机 + 单测 |
| HOME-09 | 首页内容墙卡片：OK 进详情，BACK 返回 | 恢复原分区 / 原卡片位置与焦点（见 FOCUS-01） | 真机 |

### 3.2 焦点与遥控器边缘用例（FOCUS，今天的重点；改焦点链必跑全组）

> 根因背景：全局 `FocusMemory` 曾被详情 / 播放页带 `focusKey` 的元素污染，返回首页后恢复点已卸载却仍被分区行 `ChipRow` 当作可恢复点并消费 DOWN，形成「按 DOWN 无反应、再按一次 BACK 才好」的吞键黑洞。下列用例专门防回归。

| 编号 | 按键序列 / 场景 | 预期 | 类型 |
|---|---|---|---|
| FOCUS-01 | 首页选分区 → 点卡片进详情 → 进播放 → BACK 回详情 → BACK 回首页，立刻按 DOWN | 焦点在原分区内容墙的卡片上（不是停在分区 chip）；DOWN 正常下移，不被吞；再按 BACK 行为符合 COMMON-03 | 真机（P0 复现路径） |
| FOCUS-02 | 首页聚焦分区 chip，连续按 DOWN（分别在：首卡已挂载 / 列表已滚动到深处 / 恢复点已随切源或返回卸载） | 恢复点仍挂载时精确回原卡；已卸载时**不消费 DOWN**，交声明式焦点：首卡挂载落首卡，深处由框架几何导航落视口内最近卡；任何情况不得「按了没反应」。恢复重试耗尽（目标被回收 / 异步 requestFocus 假成功）后必须 `clearSpot()` 清空记忆点，下一次 DOWN 不再重复 `requestRestore` 吞键（只 `cancelRestore` 会留下 spot 导致反复吞键） | 单测 `RestoreTargetGateTest`、`FocusRestoreSpotClearTest` + 真机 |
| FOCUS-03 | 详情页滚动后点相关推荐进下一个详情，连续多次 BACK | 逐层返回，焦点回到每个详情的来源卡片；无错位、无残留弹层 | 真机 |
| FOCUS-04 | 播放页按 DOWN 出控制条 | 焦点落播放 / 暂停；左右在按钮间移动；UP 按「高能行 → 画面层」逐层返回；控制条隐藏后左右=快退 / 快进、上下=换视频 | 真机 + 单测 `PlayerKeyRouterTest` |
| FOCUS-05 | 暂停（控制条可见）时按 DOWN | 进入底部按钮行（不是切下一个视频）；只有控制条隐藏时 DOWN 才换台 / 下一个 | 真机 |
| FOCUS-06 | 打开清晰度 / 倍速 / 字幕 / 更多 / 弹幕样式面板 | 打开落当前选中项；上下移动边界正确；OK 选择并关闭；BACK 关面板回触发按钮，焦点不丢、不落到面板外 | 真机 |
| FOCUS-07 | 搜索页：输入框 ↓ 到结果 / 排序；结果区 ↑ 回输入；空态 / 错误态主动作按钮 ↑ 可达 | 焦点链闭环，无死区；慢源 loading 期间焦点不被异步结果抢走（除非有明确提交动作） | 真机 + 单测 |
| FOCUS-08 | 多 P / 长列表滚到末尾，焦点停在最后一张卡继续 DOWN | 触发触底加载；新卡到达后焦点落到新内容或 footer，不回弹、不丢焦；重复内容判底后不再请求 | 真机 |
| FOCUS-09 | 横向分区行 / 源行 / 高能行滚动到屏外 | 焦点项自动可见；左右到首尾不越界、不跳排 | 真机 |
| FOCUS-10 | 面板 / 弹层打开时按 BACK、按 OK、按方向键 | BACK 只关最上层；OK 不穿透到下层；方向键不把焦点移到遮罩后的页面 | 真机 |
| FOCUS-11 | 播放中切换上一个 / 下一个视频（UP / DOWN 或连播） | 新播放页控制条与焦点状态正确；快进 / 底部操作在切换后仍有效（历史 P0：切换后快进失效、底部按钮不可达） | 真机 |
| FOCUS-12 | 85 寸电视 / 低端盒 / 大字体 / overscan | 焦点框不被屏幕边缘裁切，按钮与卡片在安全区内，动效不卡顿，遥控器手感无明显延迟 | TV 真机（手机不可替代） |
| FOCUS-13 | 首页内容墙连续 DOWN 深滚到第 3~4 行并贴底，再连续按 DOWN（历史故障：相邻两卡间反复横跳 / 振荡、焦点行贴底不滚动） | 焦点稳定逐行下移，焦点行由统一 `WallFocusScope` pivot 保持在视口约 30%、下方始终露出下一排；不在相邻两卡间来回跳，不出现选中半张卡；逐段截图留证（修复提交 `4bbc4fe`：首页此前是唯一漏接 `WallFocusScope` 的内容墙；深滚时分区行 DOWN 也不得指向已回收的 index=0 首卡） | 真机（MI 8 SE）+ 截图 |
| FOCUS-14 | 播放中按 OK 暂停的瞬间，立即按 RIGHT / DOWN（历史 P0：暂停后无选中描边，RIGHT 变成快进、要额外按 DOWN 才够得到按钮） | 暂停即进入底部控制按钮行且当前按钮有可见选中框；此时 RIGHT/LEFT 在按钮间移动（清晰度 / 倍速等），不触发 seek；DOWN 在按钮行 / 高能行 / 画面层间按层级移动；暂停态在画面层按 OK 恢复后焦点回画面层，RIGHT 恢复快退 / 快进；控制条完全隐藏时 UP/DOWN 仍是换台 / 换视频（该语义不得误删） | 真机 + 单测 `PlayerKeyRouterTest` |

### 3.3 搜索（SEARCH）

| 编号 | 操作 | 预期 | 类型 |
|---|---|---|---|
| SEARCH-01 | 输入一个词后停在防抖窗口（约 450ms）内 | 不发请求；**不显示上一次的「没有找到」空态**；无旧结果时是居中加载，有旧结果时顶部 3dp 细进度条且旧墙保留 | 单测 `SearchViewModelTest`（pending / keep）+ 真机 |
| SEARCH-02 | 慢源（PeerTube 等）首屏：输入后等待 1~2s 以上 | 全程有明确 loading（首屏居中 / 有旧墙顶部条）；不得先闪「无内容」再出结果；成功后替换为结果 | 真机（慢源专项） |
| SEARCH-03 | 真实无结果（上游 `result=[]`） | 显示空态与最近搜索 / 大家都在搜；与「请求失败」视觉和文案明确区分 | 单测 + 真机 |
| SEARCH-04 | 上游结构异常 / 软风控（code=0 但缺 result，或 -412 / v_voucher） | 按可重试限流处理：自动退避重试有限次；最终失败走错误态 + 重试，**不得误判成「没有结果」**；`result=[]` 仍判真空、不重试 | 单测 `BiliSearchRetryTest` + 真机 |
| SEARCH-05 | 排序 / 筛选：综合、最多播放、最多弹幕、最新等 | 只显示当前源真实支持的项（能力声明）；切换走后台刷新、保留旧墙与焦点；失败保留旧墙、高亮回退上次成功项并给轻提示；参数真实下发 | 单测 + 真机 |
| SEARCH-06 | 搜索分页：触底加载、重复页、翻页失败 | 追加去重；重复 id / 无 nextPage 判底；翻页失败墙尾可重试且不丢已加载内容；换词 / 切源后旧分页晚到不并入 | 单测 + 真机 |
| SEARCH-07 | 搜索作用域 | 单源搜索、独立分页，不做跨源融合；作用域跟随当前全局源；搜索页不做源融合结果 | 真机 |
| SEARCH-08 | 搜索框清空 / 点最近搜索 / 大家都在搜 | 清空回发现态（最近 + 热搜）；点词立即搜索；最近搜索只收成功且非空的词 | 单测 + 真机 |
| SEARCH-09 | 中文拼音输入与选字（手机 IME） | 选字停顿期间不把拼音字母当最终词渲染成空态；最终词正确触发搜索。**已知后置**：当前未用 `TextFieldValue.composition` 屏蔽拼音 composing 中间态，pending 态已避免闪空结果，选字后会以最终词重搜 | 手机真机 |
| SEARCH-10 | AI 检索（配置可用时） | AI 只改写检索词，不成为第二数据源；解析失败 / 不可用时回退原句并明确降级；只发一次请求 | 单测 `SearchViewModelTest` |

> 已知服务端行为（非缺陷，勿重复调查）：B 站「最多播放 / 最多弹幕」等排序对长尾词只返回 1~2 条是服务端召回差异，综合排序结果更多；产品口径为保持现状，不混排、不改写、不加误导提示。实测见 `pagination-matrix.md`。

### 3.4 详情 / 相关推荐（DETAIL）

| 编号 | 操作 | 预期 | 类型 |
|---|---|---|---|
| DETAIL-01 | 打开任意源视频详情 | 封面 / 标题 / 指标 / 动作按钮 / 相关推荐一屏布局一致；无空白骨架、无死按钮 | 真机 |
| DETAIL-02 | 相关推荐：有真分页的源触底 | 按上游分页滚动加载，footer 与焦点正常；无真分页的源单批展示后诚实到底或整块隐藏，**不得用关键词搜索伪装官方推荐** | 真机 + 分页矩阵核对 |
| DETAIL-03 | 相关推荐为空 / 加载失败 | 空则整块隐藏不留空白；失败不阻塞详情主体；可重试 | 真机 |
| DETAIL-04 | 收藏 / 点赞（B站登录后） | 收藏全源本地立即生效；B站登录后云端默认收藏夹双写，云端失败不回滚本地并提示；点赞仅 B站登录后出现，未登录 / 其他源隐藏，不做本地假赞 | 真机（登录态） |
| DETAIL-05 | 评论 | 只读浏览（热门 / 最新排序），无发评框、无评论点赞写入；视频详情页点赞 / 收藏按钮保留，不因评论只读被裁 | 真机 |
| DETAIL-06 | 作者 / 合集入口（后置功能，未上线） | 上线前不出现入口；上线后按可选 `AuthorProvider` / `CollectionProvider` 能力渲染，复用公共网格 + 四态 + 分页，不用搜索冒充投稿 | 待定 |

### 3.5 播放 / 控制 / 缓冲（PLAYER）

| 编号 | 操作 | 预期 | 类型 |
|---|---|---|---|
| PLAYER-01 | 起播（点播 / 慢源） | 解析中「正在解析播放地址…」；首帧前居中「正在缓冲…」；8s 无首帧文案变「网络较慢，正在努力加载…」，20s 变「加载时间较长，可按返回退出后重试」；首帧后缩为左下带文字胶囊，不是无文案小点 | 真机（慢源专项）+ 单测 `BufferingHintTest` |
| PLAYER-02 | 播放中卡顿 / 缓冲 | 首帧后显示「缓冲中…」胶囊；位置连续 12s 无进展由看门狗走「同候选自愈 → 切候选 → 错误页」，不无限转圈 | 单测 `StallWatchdogTest` + 真机 |
| PLAYER-03 | 播放失败（断网 / 坏地址 / 全部候选失败） | 公共错误页 + 重试；重试走当前候选 / 会话恢复链；不黑屏 | 真机 |
| PLAYER-04 | 进度条：点播拖动 / 点击 / 遥控左右 | 可 seek，拖动有时间气泡，松手落地；遥控 +10s 且 HUD 显示；seek 未落地有补发，不出现「HUD 变了画面不动」 | 真机 |
| PLAYER-05 | 倍速：点播各档 + 记忆 | 面板档位真实生效并记忆；新播放器 / 换集沿用；长按画面临时 2x、松手恢复 | 真机 |
| PLAYER-06 | 清晰度 | 多档（真实轨道或多候选）可切；单档时不提供无意义切换（注：当前版本单档仍显示当前清晰度标签，后续按真实视频轨数门控，避免误隐藏 HLS 多码率） | 真机 |
| PLAYER-07 | 弹幕：B站视频 / 无弹幕源 / 开关与样式 | B站视频有弹幕且开关 / 字号 / 透明度 / 区域生效；无能力源无弹幕入口、不请求；关闭时仍可算高能时刻 | 真机 + 单测 |
| PLAYER-08 | 字幕：内嵌轨 / 自绘字幕 / 无字幕 | 有字幕才在「更多」出现入口；切换生效；无字幕不放假入口 | 真机 |
| PLAYER-09 | 高能时刻（有弹幕密度时） | 控制条上方时间点可 UP 聚焦、左右选、OK 跳转；跳转后进度与弹幕对齐；无高能时不显示该行且不占焦点层 | 真机 |
| PLAYER-10 | 连播 / 选集 / 队列 | 仅在有真实队列（多 P / 选集 / 相关推荐 / 直播频道表）时连播或上下切换；无队列单集播完进结束态（重播 / 返回），不黑屏、不放假「下一个」 | 真机 |
| PLAYER-11 | 退出播放 | 进度落盘（直播除外）；返回详情 / 首页后继续观看与历史正确；控制条 / 面板不残留 | 真机 + 单测 `PlayerViewModelTest` |
| PLAYER-12 | 播放中切上 / 下一个 | 新实例起播；切换后快进、底部按钮、弹幕、进度均可用（历史 P0，见 FOCUS-11） | 真机 |

### 3.6 直播（LIVE）

| 编号 | 操作 | 预期 | 类型 |
|---|---|---|---|
| LIVE-01 | 进入 B站 / M3U 直播 | 顶栏「直播」标识；进度细线与可拖动进度条隐藏（无 DVR）；不写观看历史、不触发播完、不连播 | 真机 + 单测 `PlayerViewModelTest` |
| LIVE-02 | 直播控制条 | **不显示倍速槽**，速率强制 1x；长按 2x、双击 / 横拖快进、遥控左右快进均不生效，遥控左右给「直播中，暂不支持快进或拖动进度」提示；播放 / 暂停、清晰度（多档时）、退出可用 | 真机 + 单测 `PlayerOsdTest` |
| LIVE-03 | 直播弹幕 | B站直播间 `live:<roomId>` 内容级不支持弹幕：无弹幕开关、不发弹幕请求、无高能行；其他源直播按其能力声明 | 单测 `BiliSearchRetryTest`（`supports`）+ 真机 |
| LIVE-04 | M3U / 播单频道表 | 上下键在频道队列换台，分组 / 频道焦点闭环；换台重建后队列与下标正确 | 真机 + 单测 |
| LIVE-05 | 主播下播 / 直播结束 | 结束遮罩文案为「直播已结束」，动作是「重新连接」（重新 resolve 直播地址，不复用旧 url）；返回正常 | 真机 |

### 3.7 源 × 场景覆盖矩阵（每轮逐格登记；`✅通过 / ➖不支持 / ❌失败 / ⏳未验`）

> 行按当前已接入源填写（源清单与默认开关以「源管理」和 `ProviderHub` 为准；新增源必须加行）。
> 列：首页分区 / 搜索 / 排序筛选 / 详情 / 相关推荐分页 / 播放起播 / 弹幕 / 直播 / 分页加载 / 错误态。
> 分页与能力是否真实支持以 `pagination-matrix.md` 为准；`➖` 必须是「能力未声明 / 上游不支持且无假入口」，不是漏测。

| 源 | 首页分区 | 搜索 | 排序/筛选 | 详情 | 相关推荐(真分页?) | 播放 | 弹幕 | 直播 | 分页 | 错误态 |
|---|---|---|---|---|---|---|---|---|---|---|
| B站 |  |  |  |  |  |  |  |  |  |  |
| A站 |  |  |  |  |  |  |  |  |  |  |
| PeerTube |  |  |  |  |  |  |  |  |  |  |
| Internet Archive |  |  |  |  |  |  |  |  |  |  |
| 我的播单(M3U) |  |  |  |  |  |  |  |  |  |  |
| 订阅源 |  |  |  |  |  |  |  |  |  |  |

### 3.8 我的 / 收藏 / 历史 / 下载（LIB）

| 编号 | 操作 | 预期 | 类型 |
|---|---|---|---|
| LIB-01 | 收藏 / 取消 / 批量清空 | 全源本地统一层，几百字节 / 条；仅手动单删与批量清空，不自动删除；重启保留 | 真机 + 单测 |
| LIB-02 | 观看历史 | 流水上限 300 条自动裁剪；续播位置正确；直播不写历史；「继续观看」固定在「我的」页，不回首页 | 单测 + 真机 |
| LIB-03 | 离线下载 | 仅手动清理（磁盘大头）；下载 / 暂停 / 失败状态清晰；离线播放走本地文件；不做备份恢复 | 真机 |
| LIB-04 | 我的页焦点与返回 | 收藏 / 历史 / 继续观看 / 下载 / 设置 / 源管理入口可达；BACK 回首页且位置保留 | 真机 |

### 3.9 设置 / 源管理（SOURCE）

| 编号 | 操作 | 预期 | 类型 |
|---|---|---|---|
| SOURCE-01 | 源开关、默认值与迁移 | 默认值只影响新装；不覆盖用户显式开关；迁移幂等；开关即时影响首页 / 搜索 / 播放能力 | 单测 + 真机 |
| SOURCE-02 | 播放设置（默认清晰度、弹幕开关 / 样式、自动连播） | 真实生效并持久化；损坏 / 越界值回退默认 | 单测 |
| SOURCE-03 | 「设置」一级入口 | 独立于「我的」，电视遥控器少绕一层；不合并 | 真机 |
| SOURCE-04 | 设置页开关 / 状态控件一致性 | 开关形态与源管理页统一（TV 焦点可见、触控可用）；右侧「开 / 关 / 记录中 / 已开启」等状态文字必须与真实状态一致，不得出现无焦点态的纯文字退化；逐行真机截图核对（用户反馈过「开关图标变成文字」，需用 git 历史确认是否回归） | 真机 + UI 截图 |

### 3.10 订阅 JSON / TVBox 站点（SUBSCRIPTION）

> 对应 `provider/subscription` 与 ADR-0007：零内置地址、一个订阅 = 首页一个类别、默认关、添加成功自动启用；不做跨站聚合搜索排序、不做签名逆向 / DRM。

| 编号 | 操作 | 预期 | 类型 |
|---|---|---|---|
| SUB-01 | 解析单层 `sites[]`（CMS JSON） | 识别 `{key,name,api,type?}`；`api` 含 `api.php` / `provide/vod` 时按 CMS 处理；`disabled`、非 http(s)、缺 name 的站点跳过且不崩 | 单测 `CmsApiTest`（固定样例） |
| SUB-02 | 解析多仓顶层 `urls[]` | 兼容字符串数组与 `{url,name}` 对象；`urls[]` 与 `sites[]` 并存时都处理；每个 url 作为一个订阅仓再拉取其 `sites` | 单测 |
| SUB-03 | 按 `type` 分流 | `type=0` CMS JSON、`type=1` CMS XML 正常解析；`type=3` JS 爬虫、`type=4` Python 爬虫（可能带 `jar/ext`）**不下载、不执行**，诚实计入「已跳过的不支持类型」并在订阅详情 / 源管理说明，不伪装可用 | 单测（跳过计数与原因） |
| SUB-04 | 多仓 `site.key` 碰撞与重复添加 | 不同仓的同名 key 用「仓前缀 + 稳定 hash」生成全局 `sourceKey`，不互相覆盖；同一仓重复添加幂等，不产生重复源 / 重复类别 | 单测 |
| SUB-05 | 生命周期与错误态 | 无内置地址；添加合法订阅后自动启用、首页出现该订阅类别；非法 URL / 非 JSON / 空 sites / 全部禁用走明确错误态（可重试 / 可删除），不崩、不污染首页；删除订阅后其类别与缓存移除 | 单测 + 真机 |
| SUB-06 | 跨站分页与搜索诚实 | 无可靠跨站游标前，聚合列表首版单批返回、`nextPage=null`（诚实到底），不得每站传同一 page、凑满即停地重复 / 偏置翻页；搜索跨全部可用 CMS 站，结果带源标识、可进详情与播放 | 单测（去重 / 不伪造 nextPage） |
| SUB-07 | 公共内核一致性 | 订阅源走标准 `Provider` 接口与公共加载 / 错误 / 空 / 分页 / 焦点 / 播放内核；公共 UI、VM、焦点、播放不得按 `providerId="subscription"` 写分支，差异只走能力声明与标准契约 | `ArchitectureBoundaryTest` + 代码评审 |
| SUB-08 | 真实订阅端到端（需用户提供可用订阅 URL） | 添加 → 首页类别 → 列表 / 分页 → 搜索 → 详情 → 播放（含用户自填 `http://` 明文地址，依赖 `networkSecurityConfig` 白名单策略，见架构审核文档 §1） | 真机；未提供 URL 前以固定样例 JVM 单测为准，真机标 ⏳，不得宣称已验 |

---

## 4. 改动影响面 → 必跑子集矩阵

| 改动位置 / 类型 | 至少必跑用例 | 必跑自动化（定向） |
|---|---|---|
| `ui/tv-components` 焦点原语、`Focus.kt`、`FocusableSurface`、`HomeChrome` 分区行 / 源行、`WeftRoot` 返回恢复 | FOCUS-01~14、HOME-02/06/09、SEARCH-07、PLAYER-04/05/06 | `RestoreTargetGateTest`、`FocusRestoreSpotClearTest`、`ChipDownTargetTest`、`PlayerKeyRouterTest`、`ArchitectureBoundaryTest`，全量 app 单测 |
| 搜索 `SearchViewModel` / `SearchScreen` / 搜索相关公共态 | SEARCH-01~10、COMMON-04/05/06、HOME 冒烟 | `SearchViewModelTest`、`BiliSearchRetryTest`（动 BiliApi 时） |
| 公共状态组件 `StateHost`/`States`/`PagedFooter`/`BufferingIndicator`/`RefreshProgressBar` | 所有列表页冒烟：HOME、SEARCH、DETAIL、LIB、SOURCE；COMMON-04/05 | app 全量单测 + 真机逐页看四态 |
| 播放 `PlayerController`/`PlayerScreen`/`PlayerOsd`/`PlayerGestures`/`PlayerViewModel`/`PlayerEngine`/`BufferingHint` | PLAYER-01~12、LIVE-01~05、FOCUS-04/05/06/11、COMMON-08 | `PlayerOsdTest`、`PlayerViewModelTest`、`BufferingHintTest`、`PlayerKeyRouterTest`、`StallWatchdogTest` |
| 弹幕能力 `DanmakuProvider` / `ProviderHub` / 各源实现 | PLAYER-07、LIVE-03、对应源全链路 | 各 `provider/*:jvmTest` |
| 任一 `provider/*`：解析 / 分页 / 排序 / 搜索 / 详情 / 推荐 / 播放地址 | 该源 HOME/SEARCH/DETAIL/PLAYER 全链路 + 3.7 矩阵该行；分页事实回写 `pagination-matrix.md` | 该模块 `:provider:<name>:jvmTest` |
| 订阅 JSON / TVBox `provider/subscription`：多仓 urls、type 分流、sourceKey、聚合分页、搜索 | SUB-01~08、HOME 订阅类别冒烟、SEARCH 跨站、PLAYER 起播 | `:provider:subscription:jvmTest`（固定样例）+ app 全量单测 |
| 收藏 / 历史 / 下载 / 设置 / 存储迁移 | LIB-01~04、SOURCE-01/02 | `core:store` 迁移与并发测试、app 单测 |
| 导航 / DI / 源注册 / 源切换器 | COMMON-01/03/07、HOME-07/08、SOURCE-01、全部源入口冒烟 | `ArchitectureBoundaryTest`、app 全量单测 |
| 视觉令牌 / 全局主题 / 布局尺度 | 全部页面电视 + 手机截图对比；FOCUS-12 | lint + 真机，UI 大改须先有用户确认的方案 / 效果图 |

> 拿不准影响面时，按「公共内核改动」处理：跑全量 app 单测 + `allTests` + 真机主链路（首页 / 搜索 / 详情 / 播放 / 我的）。

---

## 5. 自动化测试地图（命令以 `.github/workflows/ci.yml` 为准）

```bash
# 仓库根；JDK21 / Android SDK 环境见 AGENTS.md 第 3.1
./gradlew allTests                                   # KMP core/provider/ai 的 JVM 测试
./gradlew :app:android-tv:testDebugUnitTest          # app 单测（含焦点 / 状态机 / 架构边界）
./gradlew :app:android-tv:lintDebug                  # lint error 必须为 0
./gradlew :app:android-tv:assembleDebug              # 编译
./gradlew :app:android-tv:assembleRelease            # 完整 R8 发布包（fastRelease 仅功能验证）

# 定向（KMP provider 是 jvm target，任务名是 jvmTest，不是 testDebugUnitTest）
./gradlew :app:android-tv:testDebugUnitTest \
  --tests "dev.waylon.weft.tv.ui.SearchViewModelTest" \
  --tests "dev.waylon.weft.tv.player.*"
./gradlew :provider:bilibili:jvmTest --tests "*BiliSearchRetryTest*"
```

关键测试类（新增行为时同步补）：

- 焦点恢复：`RestoreTargetGateTest`（恢复点挂载闸门）、`PlayerKeyRouterTest`（播放按键状态机）。
- 搜索：`SearchViewModelTest`（防抖 / pending / 代际取消 / 保留旧墙 / 分页 / 排序）、`BiliSearchRetryTest`（软风控退避、缺 result 与空数组区分）。
- 播放：`PlayerOsdTest`（槽位与能力门控）、`PlayerViewModelTest`（直播不写历史 / 换台队列 / seekable）、`BufferingHintTest`（缓冲文案分级）、`StallWatchdogTest`（卡顿判定）。
- 架构边界：`ArchitectureBoundaryTest`（依赖方向，违规即红）。

---

## 6. 真机冒烟脚本（取证用，不替代断言）

`scripts/tv-smoke.ps1` 负责：核对设备与版本、覆盖安装、冷启动、按固定序列遍历并逐屏截图、抓取崩溃日志。
焦点是否正确仍需人看截图（Compose 焦点上报可能误报）。用法：

```powershell
# Windows；adb 路径 / 设备号 / APK 可按环境覆盖
powershell -ExecutionPolicy Bypass -File .\scripts\tv-smoke.ps1 `
  -Apk C:\weft-test\weft-0.64.30-347.apk -Device 3453c485 -Shots C:\weft-test\shots
```

脚本只做「遍历 + 截图 + 日志」，不做坐标点击，避免不同分辨率误触；完整按键序列与预期以本文件第 2、3 节为准。

**焦点 / 播放分层专项**用 `scripts/tv-focus-regression.ps1`（FOCUS-01/02/13/14、PLAYER-04/05/10/12、LIVE-04）：固定序列覆盖「首页顶部桥 → 深滚 12 次振荡取证 → 详情返回后 DOWN 不吞键 → OK 暂停即进按钮行 → 暂停态 RIGHT 移动按钮而非快进 → 控制条隐藏态 UP/DOWN 换台」，逐屏截图、拉取 `files/diag/` 诊断与崩溃日志，结尾打印人工判定清单。

```powershell
# 已安装包时直接跑；debug 包加 -Package dev.waylon.weft.tv.debug
powershell -ExecutionPolicy Bypass -File .\scripts\tv-focus-regression.ps1 -Device 3453c485
# 或先覆盖安装 release（MIUI 弹安装确认时需在手机手动点「继续安装」）
powershell -ExecutionPolicy Bypass -File .\scripts\tv-focus-regression.ps1 `
  -Apk C:\weft-test\weft-0.64.31-348.apk -Device 3453c485
```

> 脚本只发按键与截图，**不自动判定焦点**；青框是否正确、是否振荡 / 吞键 / 误 seek 必须人看截图，并把结果登记到第 7 节。换台段建议在多 P / 连播 / 直播频道上执行，单集无队列时隐藏态 UP/DOWN 无变化属预期。

---

## 7. 执行记录

> 每轮出包 / 每次回归追加一行；手机与电视分开记录，未验项显式写「未在 TV 真机验证」。

| 日期 | 版本 code/name | 提交 | 设备 / 环境 | 自动化结果 | 真机结论（含未验项） | 遗留 / 后置 |
|---|---|---|---|---|---|---|
| 2026-12-31 | 347 / 0.64.30 | 待提交 | vm 单测 + MI 8 SE（待装包）+ 电视（用户验收） | 见提交说明 / 构建日志 | 待真机与电视验收 | 源切换器「更多源」面板（348）；作者 / 合集能力（后置）；中文拼音 composition；清晰度按真实视频轨门控；首帧前硬超时自动恢复（当前仅文案分级） |
| 2027-01-01 | 348 / 0.64.31（版本号在 release 提交统一升） | `8e1bc88`、`f722ed6`、`4bbc4fe`、`1c58156` | vm 定向单测 + MI 8 SE（安装被 MIUI `INSTALL_FAILED_USER_RESTRICTED` 拦截，待手机授权） | tv-components 焦点用例、app `ChipDownTarget/PlayerKeyRouter/FocusRecovery/FocusRestore/DiagRedact` 均 BUILD SUCCESSFUL；全量 `allTests`/`lint`/`assembleRelease` 见本轮构建日志 | 真机 FOCUS-01/02/13/14、PLAYER-04/05、SUB-08 **待装包复测**，未装包前不记通过；TV 真机未验；SUB-01~07 以 JVM 固定样例测试为准 | 订阅 JSON/TVBox 增强；设置页开关形态 UI 复核（SOURCE-04）；默认源口径待拍板；「一镜」UI 待真机截图方案 |
