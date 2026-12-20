# Termux Provider

## 模块职责

本模块封装 Android 与独立安装的 Termux App 之间的集成：`RUN_COMMAND` 传输、命令增量输出、Termux 内的图形运行时探测，以及连接 Infinity 副屏的 Wayland/X11 会话。它不包含 Termux 本体，也不下载或安装 Termux 包。

## 对外边界

主 App 通过 `TermuxRuntime` 提供的探测、启动、轮询、释放和环境描述接入。模块使用自己的命令请求与结果类型，不依赖主 App 中生成的 UniFFI 类型；`android-agent-host` 内的 `TermuxExecutionProviderAccess` 负责将这些类型转换成宿主的平台命令回调。

启动连接只复用已有授权；缺少权限时不弹窗，也不发探测命令。安装检测依赖 [Android 包可见性声明](https://developer.android.com/training/package-visibility/declaring)，与 [Termux 命令权限](https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent) 分开。

本机独立会话或项目会话首次发送时，网页调用 `i-platform/termux/prepareSession`。未安装时跳过；已安装时只自动申请一次命令权限，拒绝后可在设置页主动授权。打开草稿、发送后续消息和新建 SSH 会话不触发该检查。

授权通过后，网页通过 `ext/executionEnvironment/prepare` 在后台准备同机辅助执行器，复用可用连接，不改变会话的主环境或工作目录。宿主启动每轮时只加入已就绪的执行器；若首轮开始时尚未连好，后续轮次才可使用。外部命令未开启时，探测超时不阻塞本机消息。

设置页与手机操控共用前台刷新时钟，定期读取安装和授权状态。已授权时进入页面、从后台返回、首次取得授权或打开 Termux 后自动检测连通性。检测会实际执行一次 `true`，普通刷新不反复发送命令。验证成功后由宿主准备执行器；失败时保留配置说明。离开页面停止刷新。

Termux 的包可见性声明、`RUN_COMMAND` 权限和命令结果 Receiver 由本模块的 Manifest 提供；完整版与 Play 版使用同一个 App 组合入口，将 Termux 和外部 Runtime Provider 纳入执行环境列表。

## 图形边界

Termux 图形会话通过 `agent-viewport` 取得副屏和窗口注册能力，通过 `display-pane` 提供的 Wayland socket 接口转发数据。图形客户端仍运行在 Termux 中；本模块不拥有 Infinity 合成器，也不改变非 Termux Provider 的图形路径。
