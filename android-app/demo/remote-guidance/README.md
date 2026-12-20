# Remote Compose 画布试验

独立调试应用「画布试验」，用于验证 Android 原生绘制和触摸透传。它不接入 Agent、不读取会话，也不接收外部绘制文档。

## 真机体验

- 运行 `./gradlew :demo:remote-guidance:assembleDebug`，安装生成的 `remote-guidance-debug.apk`。首次点击「显示标注」按提示为「画布试验」开启悬浮窗权限，返回后再点一次。
- 点「移动标注」，蓝色描边和箭头在 A、B 间切换，上方文字不动。直接点被标注的按钮，检查点击计数是否增加。
- 「跨应用试一下」打开 Android 系统设置并短暂保留标注；返回或 20 秒后自动清除。卸载「画布试验」不影响主应用。

## 实现边界

用 Remote Compose JSON 生成文档，由原生 `RemoteComposePlayer` 绘制；浮层复用现有的触摸透传窗口。移动标注只更新文档导出的 `markerX`，不重新解析或重建文档。

试验固定使用 `1.0.0-alpha26`。该版的字符串路径解析不支持 `Q`，因此箭头使用 Remote Compose 的结构化 `quadTo`。外部更新坐标时显式请求播放器在下一帧重绘。这两点不应当作正式接入时稳定的 API 约定。
