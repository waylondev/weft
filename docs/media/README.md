# 演示视频（主页嵌入）

`weft-demo.mp4` 是主页 <https://waylondev.github.io/weft/> 首屏嵌入的那条演示视频。
`docs/index.html` 里只有一处引用，路径固定：

```html
<video id="demoVideo" src="media/weft-demo.mp4" poster="img/home.webp" ...>
```

## 更新流程

1. 用新的录屏覆盖同名文件 `docs/media/weft-demo.mp4`（不要改文件名，也不要新增 `weft-demo-v2.mp4` 之类）。
2. HTML 不用动，`docs/index.html` 无需任何修改。
3. 想换封面就替换 `docs/img/home.webp`（视频海报用的是这一张）；不换也能正常播放。

## 投放建议

- 分辨率 1920×1080（16:9），h264 + aac，`-movflags +faststart` 便于边下边播。
- 时长 30–60 秒最合适；首屏自动播放是静音循环，所以画面本身要能看懂，不依赖旁白。
- 体积尽量压在 8MB 以内（当前 35 秒 / 5.4MB，CRF 22）。
- 现在这条是按真实界面截图 + 缓慢推镜 + 字幕条做的真机素材剪辑，随版本升级可以重录重剪。

## 重新生成（可选）

若想把整段重做，用 ffmpeg 把 `docs/img/*.webp` 的真实截图按顺序做推镜、交叉溶解、底部字幕条，
再合上一条安静的氛围背景音即可；不要用 AI 生成的假界面截图充当产品画面。
