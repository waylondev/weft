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
- 体积尽量压在 8MB 以内（当前 44 秒 / 5.1MB，CRF 22）。
- 现在这条是真实设备运行录制 + 字幕条剪的，随版本升级可以重录重剪。

## README 里的动图

`docs/img/demo-preview.gif` 是仓库 README 顶部那张预览（从本视频 4.6s 起截 8 秒，720px / 10fps / 96 色，约 2.2MB）。
换视频后顺手重生成：

```bash
ffmpeg -ss 4.6 -t 8 -i docs/media/weft-demo.mp4 -vf "fps=10,scale=720:-1:flags=lanczos,palettegen=max_colors=96:stats_mode=diff" -y /tmp/pal.png
ffmpeg -ss 4.6 -t 8 -i docs/media/weft-demo.mp4 -i /tmp/pal.png \
  -lavfi "fps=10,scale=720:-1:flags=lanczos [x]; [x][1:v] paletteuse=dither=bayer:bayer_scale=5" docs/img/demo-preview.gif
```

## 重新生成（可选）

重新录一条时，先在电视或模拟器上 `adb shell screenrecord --bit-rate 8M --time-limit 60 /sdcard/demo.mp4`，
拉回本地后再叠字幕条、压到 8MB 以内；不要用 AI 生成的假界面充当产品画面。
