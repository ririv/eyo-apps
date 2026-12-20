# Linux 可访问性树

使用当前执行环境中的 AT-SPI 可访问性接口读取和操作 Linux 图形应用；适用于应用暴露了可访问性树、文本、菜单或动作接口的场景。不要把它用于 Eyo 自己的 Wayland 窗口、焦点或触摸控制。

这个 Skill 通过通用的 `exec_command` 使用当前选定执行环境里的 AT-SPI。它不是 Eyo 的私有显示工具，也不直接操作 Android 屏幕。

## 使用边界

- 需要操作 Eyo 的 Wayland 副屏时，先使用 `wayland_display.open` 准备图形会话；随后由 `exec_command` 启动和检查目标应用。
- 不要自行猜测或硬编码 `DISPLAY`、`WAYLAND_DISPLAY`、socket 路径或窗口坐标。图形环境由执行环境提供；如果没有图形会话，先报告前置条件缺失。
- `wayland_display.windows`、`wayland_display.focus` 用于 X11 窗口，`wayland_display.touch` 用于副屏的坐标输入；AT-SPI 只负责应用实际暴露的语义控件。

## 先检查环境

使用 `exec_command` 检查当前环境是否能导入 `pyatspi`，并确认 D-Bus/AT-SPI 服务可用。例如：

```sh
python3 -c 'import pyatspi; print("pyatspi-ok")'
```

如果命令不存在或导入失败，说明缺少运行时依赖。不要未经用户授权安装系统包；先说明缺少的依赖和当前执行环境。命令搜索优先使用 `rg`，不可用时使用 `grep`。

## 启动和发现应用

启动目标应用时保留它的进程和标准错误输出，并只补充该工具包已经确认需要的无障碍桥接变量。Qt 应用通常需要 `QT_LINUX_ACCESSIBILITY_ALWAYS_ON=1`；GTK 应用只有在环境已安装对应桥接模块时才设置 `GTK_MODULES`。不要为某个应用写死路径或启动参数。

用 `pyatspi.Registry.getDesktop(0)` 获取桌面，按应用名称、进程或可见状态定位目标应用，然后递归读取节点的 role、name、description、state 和 child count。限制递归深度和输出大小，遇到单个节点读取失败时记录该节点不可读并继续读取其它节点。

`exec_command` 的标准输出才是模型能稳定看到的结果。不要只输出“读取成功”，也不要把树放在自定义响应字段里；应将完整、可解析的树（通常是 JSON 或分层文本）直接打印到标准输出。动态工具响应协议只保留 `success` 和 `contentItems`，不会替 AT-SPI 保留额外的 `applications` 或 `source` 字段。

## 读取和操作

- 文本读取优先使用 `Text`；编辑优先使用 `EditableText`。
- 菜单、按钮和其它操作优先检查 `Action` 接口，并确认节点可见、启用且未被模态窗口遮挡。
- 模态窗口打开或关闭后重新读取树，不要复用旧节点引用。
- D-Bus 调用可能在动作已经生效后返回超时；先重新读取界面状态再决定是否重试，避免重复点击或重复提交。
- 不能从树中确认控件存在、可见和可操作时，不要伪造成功结果。

## 不要这样做

- 不要用截图或坐标点击替代可访问性树；截图只用于用户明确要求的视觉核对。
- 不要把 AT-SPI 树当作所有应用都必须提供的能力，也不要为没有暴露接口的应用猜测控件。
- 不要把 Termux、FeatherPad 或其它单个测试应用的包路径、控件名称和启动命令写成通用规则。
- 不要把这个 Skill 当作 Eyo 的窗口管理或输入注入接口。
