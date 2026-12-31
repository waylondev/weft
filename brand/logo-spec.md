# weft Logo 品牌与落地规范

> 状态：**3 个概念方向已完成资产化，等待用户拍板；本轮未接入 `/home/user/weft-repo`，未修改仓库、未执行 git/gradle。**
> 适用产品：weft，电视优先、手机可安装的 Android 多源视频聚合应用；包名 `dev.waylon.weft.tv`。

---

## 1. 选型建议

| 方向 | 名称 | 核心语义 | 优点 | 主要风险 | 建议 |
| --- | --- | --- | --- | --- | --- |
| A | 织格播放 / Woven Play | 经纬织带 + 内容框 + 播放三角 | `weft` 词义最直接；块面粗、识别稳定；应用图标完成度高 | 16px 下织带交叉细节会合并 | **当前推荐** |
| B | 焦点播放框 / Focus Frame | 电视焦点四角 + 内容卡 + 播放键 | 最贴近 TV 遥控器焦点语言，远距离识别强 | 内层卡片/网格在小尺寸偏复杂 | TV 场景备选，可作为焦点空态/启动页辅助图形 |
| C | 四源织汇 / Source Weave | 四张源卡片经纱线汇入播放钮 | 多源聚合语义最完整 | 节点多，16px 与浅色底风险较高 | 适合作为“多源/源管理”功能插画，不建议作为唯一小图标 |

**推荐 A 的理由**：在电视 10 英尺观看距离、启动器小图标、favicon 三个尺度上最均衡；“经纬织格”能解释 weft，中央播放三角保证视频产品属性，深色底板可同时适配深底与浅底。B 的焦点框语义强，但内层细节更多，更适合作为 TV 界面中的辅助符号。

---

## 2. 品牌基础

### 2.1 字标

- 英文名称：`weft`
- 大小写：全小写。
- 风格：几何无衬线、圆头笔画、等线视觉重量；所有交付字标均为自绘 SVG 路径，不依赖系统字体。
- 字标最小宽度：**96px**；低于该尺寸只使用图形标。
- 横版组合最小宽度：**160px**；更小场景只使用图形标。

### 2.2 色彩

| Token | HEX | 用途 |
| --- | ---: | --- |
| `weft-mint` | `#5BE0BE` | 唯一主强调色：焦点、播放、关键图形 |
| `weft-mint-deep` | `#2FB99C` | 同色系深阶：织带、连接线、浅底/小尺寸对比增强 |
| `weft-mint-dark` | `#143C36` | 深青描边、卡片层次、低对比网格 |
| `weft-void` | `#07080A` | Android 自适应图标背景、主深色背景 |
| `weft-bg` | `#0B0F10` | 内容墙/预览深色背景 |
| `weft-card` | `#121A1C` | 卡片与图形底板 |
| `weft-text` | `#E7F1EF` | 深底主文字 |
| `weft-muted` | `#8FA5A1` | 深底次要文字 |
| `weft-light-bg` | `#F2F6F5` | 浅底预览背景 |
| `weft-light-text` | `#0B0F10` | 浅底文字/单色字标 |

对比度参考（按 WCAG 相对亮度计算）：

- `#5BE0BE` on `#07080A`：约 **12.26:1**。
- `#2FB99C` on `#07080A`：约 **8.15:1**。
- `#FFFFFF` on `#07080A`：约 **20.04:1**。
- `#0B0F10` on `#F2F6F5`：约 **17.68:1**。
- `#2FB99C` on `#FFFFFF`：约 **2.46:1**，因此**禁止把亮薄荷青直接放在白底上**；浅底必须使用深色底板、`#143C36` 深青描边或深色单色版。

不使用多色极光渐变、彩虹渐变、毛玻璃、拟态浮雕、外发光、长投影或额外装饰。

---

## 3. 网格、安全区与留白

### 3.1 标准图形网格

- 主 SVG 画布：`128 × 128`，`viewBox="0 0 128 128"`。
- 独立图形建议安全区：`x=16..112 / y=16..112`，即四周至少保留 **16 单位（12.5%）**。
- 图形内部视觉重心以画布中心 `(64,64)` 为基准；播放三角可按光学中心微调，不得拉伸。

### 3.2 Android Adaptive Icon

- Android 自适应图标基准：**108dp × 108dp**。
- 系统安全区：中心 **72dp × 72dp**（占 66.7%）；关键图形不得超出。
- 本套交付的前景图形进一步控制在约 **78/128 = 60.9%** 的视觉宽度内，为不同启动器遮罩和视觉重量留余量。
- 背景层为满幅 `#07080A`，不使用渐变。
- 前景层为透明 PNG/SVG；单色层用于 Android 13+ 主题图标，由系统着色。
- 参考预览：`preview/<slug>-adaptive.png`、`preview/<slug>-safe-zone.png`。

### 3.3 最小尺寸

| 场景 | 建议尺寸 |
| --- | --- |
| 图形标独立使用 | ≥32px；绝对下限 24px |
| favicon / 通知小图标 | 16px 仅使用应用图标或简化剪影，不使用完整字标 |
| 横版 lockup | 宽度 ≥160px |
| 字标 | 宽度 ≥96px |
| 电视设置/关于页 | 图形高度 ≥96px，推荐 128px 以上 |
| TV Banner | 320×180px，已按 Android TV 横幅比例导出 |

---

## 4. 版本与使用方式

### 4.1 深底

- 内容墙、播放器、电视启动器：使用彩色主标 `mark-color.svg` 或 `lockup.svg`。
- 字标/组合标颜色设为 `#FFFFFF`、`#E7F1EF` 或 `#D7E2E0`。

### 4.2 浅底

- 优先使用自带深色底板的彩色应用图标版本。
- 若使用透明图形，必须改用深色单色版 `mark-mono.svg` + 深色字标，或使用 `#143C36` 深青版本；不要直接把 `#5BE0BE` 放在白底。

### 4.3 单色

- 使用 `mark-mono.svg`、`wordmark.svg`、`lockup.svg`。
- 所有颜色通过 CSS `color` 或设计软件统一替换；不要单独修改透明度层级。
- 深底使用浅色 `currentColor`，浅底使用深色 `currentColor`。

### 4.4 禁止用法

- 禁止拉伸、压扁、旋转、倾斜或改变图形比例。
- 禁止更换为品牌色板之外的颜色，禁止给图形添加渐变、投影、发光、浮雕、毛玻璃。
- 禁止改变播放三角方向、织带/焦点角/源节点的相对结构和线宽比例。
- 禁止在复杂照片、视频画面或低对比背景上直接放置无底板透明标。
- 禁止在 16px 等极小尺寸中同时放置图形和 wordmark。
- 禁止加入 B站、A站、YouTube、Netflix 等第三方平台 logo、名称图形或近似元素。
- 禁止把 AI 位图描边后当作矢量源；本项目最终主体均为手写几何 SVG。

---

## 5. 文件清单与复现

### 5.1 顶层目录

```text
logo-design/
├── logo-spec.md                 # 本规范
├── README.md                   # 快速导航与待拍板项
├── asset-index.json            # 机器可读资产索引
├── FILE_MANIFEST.md            # 全部文件清单、大小
├── comparison.png              # 三方向对比图
├── directions/                 # 三个方向的原始 SVG、说明、geometry.json
├── assets/<slug>/              # 每个方向的完整落地资产
│   ├── svg/                    # 主标、单色、字标、组合、自适应分层、favicon.svg
│   ├── masters/                # 1024px 高清渲染母版
│   ├── android/                # mipmap 密度、自适应 XML、TV banner
│   ├── web/                    # favicon、PNG/ICO、PWA、OG、GitHub 头像
│   └── preview/                # 深浅底、小尺寸、UI mock、自适应遮罩、安全区
├── preview/                    # 便于直接查看的汇总预览
└── scripts/
    ├── render-svg.js           # Sharp SVG 渲染器
    └── build_assets.py         # 全套资产生成脚本
```

完整逐文件清单见 **`FILE_MANIFEST.md`**；每个方向另有 `asset-manifest.json`，包含 SHA256、字节数和图片尺寸。

### 5.2 重新生成

依赖：Python 3.12+、Pillow、Node.js、Sharp。

```bash
cd /home/user/Doubao/chats/38461501763066370/logo-design
python3 scripts/build_assets.py
```

单文件 SVG 渲染：

```bash
node scripts/render-svg.js \
  directions/a-woven-play/mark-color.svg \
  /tmp/mark.png 1024 1024
```

`currentColor` 替换示例：

```bash
node scripts/render-svg.js \
  directions/a-woven-play/wordmark.svg \
  /tmp/wordmark-white.png 960 288 "#FFFFFF"
```

---

## 6. 后续接入目标路径（只读核对，本轮未修改）

仓库当前结构已核对：

- Android 模块：`/home/user/weft-repo/app/android-tv/`
- 清单：`app/android-tv/src/main/AndroidManifest.xml`
  - 已配置 `android:banner="@drawable/weft_banner"`。
  - 已配置 `android:icon="@mipmap/ic_launcher"`。
  - 当前未配置 `android:roundIcon`，如需要可在拍板后新增。
- 自适应图标：`app/android-tv/src/main/res/mipmap-anydpi/ic_launcher.xml`
  - 当前背景为 `@color/weft_void`，颜色值 `#07080A`，与本套资产一致。
  - 当前 monochrome 直接引用彩色前景；正式接入时建议替换为单独的 `ic_launcher_monochrome.png`。
- 密度目录：`app/android-tv/src/main/res/mipmap-mdpi/` 至 `mipmap-xxxhdpi/`
- TV Banner：`app/android-tv/src/main/res/drawable-nodpi/weft_banner.png`
- 网页：`/home/user/weft-repo/docs/index.html`
  - 当前 favicon 是内联 SVG data URI（约第 22 行）。
  - 当前 OG 图为 `https://waylondev.github.io/weft/img/social-preview.jpg`，尺寸声明 `1280×640`。
  - 当前 `theme-color` 为 `#06070a`，可在拍板后统一为 `#07080A`。
- 网页图片目录：`docs/img/`
- README：`README.md`、`README.en.md`
- 现有品牌资产：`brand/icon-512.png`、`brand/foreground-432.png`、`brand/banner-320x180.png`

### 6.1 Android 接入建议（待确认后执行）

将选定方向的 `assets/<slug>/android/` 下文件按同名覆盖到：

```text
app/android-tv/src/main/res/mipmap-mdpi/ic_launcher.png
app/android-tv/src/main/res/mipmap-hdpi/ic_launcher.png
app/android-tv/src/main/res/mipmap-xhdpi/ic_launcher.png
app/android-tv/src/main/res/mipmap-xxhdpi/ic_launcher.png
app/android-tv/src/main/res/mipmap-xxxhdpi/ic_launcher.png

app/android-tv/src/main/res/mipmap-mdpi/ic_launcher_foreground.png
app/android-tv/src/main/res/mipmap-hdpi/ic_launcher_foreground.png
app/android-tv/src/main/res/mipmap-xhdpi/ic_launcher_foreground.png
app/android-tv/src/main/res/mipmap-xxhdpi/ic_launcher_foreground.png
app/android-tv/src/main/res/mipmap-xxxhdpi/ic_launcher_foreground.png

app/android-tv/src/main/res/mipmap-mdpi/ic_launcher_monochrome.png
...
app/android-tv/src/main/res/mipmap-anydpi-v26/ic_launcher.xml
app/android-tv/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml
app/android-tv/src/main/res/drawable-nodpi/weft_banner.png
```

如启用圆形启动器，可在 `AndroidManifest.xml` 的 `<application>` 增加：

```xml
android:roundIcon="@mipmap/ic_launcher_round"
```

接入后必须在电视启动器、手机桌面、Android 13+ 主题图标、TV Banner、最近任务和设置页分别验收；本轮按隔离要求未运行 Gradle。

### 6.2 网页与 README 接入建议（待确认后执行）

- favicon：复制 `web/favicon.svg`、`favicon-16.png`、`favicon-32.png`、`favicon-48.png`、`favicon.ico` 到 `docs/img/` 或 `docs/`，替换 `docs/index.html` 内联 data URI。
- OG 图：使用 `web/og-image-1280x640.png` 替换或新增到 `docs/img/social-preview.jpg` 对应的发布流程；若直接替换 JPG，需要另行导出 JPG。
- PWA：如后续启用 manifest，使用 `web/site.webmanifest` 与 `android-chrome-192/512.png`。
- GitHub 头像：使用 `web/github-avatar-512.png`，建议上传前在 GitHub 圆形裁切下确认主体居中。
- README：在顶部标题旁使用横版 `lockup.svg` 或 `preview/<slug>-board.png`；README 与 `docs/index.html` 必须保持同一版品牌事实。

---

## 7. 待拍板项

1. 最终方向：**A 织格播放（推荐）** / B 焦点播放框 / C 四源织汇。
2. A 中央播放三角当前为中性白 `#FFFFFF`；是否保留白色，或改为薄荷青/深青负形。
3. 是否需要为 16px favicon 单独制作“去织纹简化版”。
4. 选定后是否授权接入仓库；本轮明确未接入代码。
5. 是否需要同步导出 JPG 版 OG 图、README 横版 banner 和 GitHub 仓库头像。
