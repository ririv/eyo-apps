# 远端图形环境准备

在用户明确要求把远端 Linux 图形程序显示到 Eyo 副屏时，探测远端图形协议并准备可选依赖；普通 SSH 任务不要使用，也不要自动安装图形软件。

这个 Skill 只负责远端环境的探测、解释和用户授权后的依赖准备。它不提供本地图形转发接收端，也不替代 Eyo 的副屏窗口和 Wayland 管理能力。

## 触发条件

只有以下情况才使用本 Skill：

- 用户明确要求把远端 GUI 程序显示到 Eyo 副屏；
- 用户明确询问远端是否支持图形转发；
- 用户明确授权准备远端图形转发依赖。

普通 SSH 连接、命令执行、文件操作和无界面任务不要调用本 Skill，也不要主动提示 `waypipe`、X11、XQuartz 或图形包。

## 远端探测

通过当前 SSH 执行环境使用 `exec_command` 探测，不增加新的 Eyo 内置工具。至少检查：

```sh
uname -s
printf 'session=%s\n' "${XDG_SESSION_TYPE-}"
printf 'wayland=%s\n' "${WAYLAND_DISPLAY-}"
printf 'display=%s\n' "${DISPLAY-}"
command -v waypipe || true
command -v xauth || true
```

根据实际输出判断：

- Linux + Wayland：优先评估 Wayland 转发；
- Linux + X11：评估 X11 forwarding；
- Linux 无图形会话：只能执行命令，不能声称可以显示 GUI；
- macOS 原生 Cocoa：不能把原生窗口当成可通用转发的 X11/Wayland 窗口；只有检测到 XQuartz/X11 应用时才继续评估；
- 不要因为变量存在就断言转发已可用，还要检查 socket、权限和对应服务。

命令搜索优先使用 `rg`，不可用时使用 `grep`。探测结果必须引用实际命令输出，不得猜测远端系统或桌面协议。

## 可选依赖准备

缺少依赖时先向用户说明：

- 需要安装什么；
- 安装到远端哪一台机器；
- 该依赖只用于图形转发，不影响普通 SSH；
- 当前 Eyo 版本是否已经具备对应的本地接收能力。

只有用户明确授权后，才使用远端已有的包管理器安装，例如 `apt`、`dnf`、`pacman` 或 Homebrew。不要下载未知脚本，不要把远端 `.so`、Mesa、Vulkan 驱动或其它可执行文件复制进 Eyo APK。

Wayland 路线通常需要远端安装 `waypipe`；X11 路线通常需要目标 X11 应用、`xauth`，以及远端 SSH 服务允许 X11 forwarding。不要把这些依赖写成所有系统都必须安装的清单。

## 能力边界

- 远端探测和依赖安装通过 `exec_command` 完成；
- 本地副屏、Wayland socket、Xwayland、窗口生命周期和最终渲染由 Eyo 应用负责；
- 在本地接收端和 SSH 图形转发会话尚未建立前，不要向用户或模型声称“远端窗口已经显示”；
- 不要用截图证明转发链路已经建立，除非用户明确要求视觉核对；应先验证协议连接、窗口事件和进程状态。
