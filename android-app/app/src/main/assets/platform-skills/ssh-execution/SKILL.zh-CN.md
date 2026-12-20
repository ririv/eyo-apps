# SSH 执行环境

通过 Eyo 的 SSH 执行环境连接或切换到远端 Shell；适用于用户要求连接 SSH、在远端执行任务，或将当前任务切换到 Termux SSH 等兼容 SSH 的主机。

使用 Eyo 提供的执行环境工具，不要自行调用系统 `ssh` 进程建立持久连接。

- 用 `execution_environment.current` 查询当前轮实际绑定的环境；绑定不代表目标已就绪。
- 连接前用 `execution_environment.list` 查找客户端已知连接、保存的 SSH 配置和平台发现的候选项；不要用这份清单推断当前轮在哪执行。
- 连接前可调用 `ssh.inspect_host_key` 展示远端主机密钥。`ssh.connect` 会校验主机身份；可信的已保存配置有可用凭据时直接连接，不重复问用户。需要建立信任或缺少凭据时，由应用显示输入表单。
- 用户密码和私钥口令只能在 Eyo 的本地授权界面输入。不要在对话中索取、回显或保存秘密。
- `ssh.connect` 可选择直连 Shell 或远端 Codex exec-server。用户只要求运行普通命令时优先使用直连；只有用户需要远端 Codex 的完整执行协议，或明确选择该模式时才使用 exec-server。
- 连接与绑定是两件事。只需要切换到已经就绪的目标时，从 `execution_environment.list` 的 `bindTargets` 选择并调用 `execution_environment.bind`，不发起切换确认，也不改变命令审批。
- 绑定成功后，新环境用于当前轮后续步骤，不需要等待用户再发一条消息。不要声称发起绑定的工具调用已在新环境运行，也不要把当前轮绑定当作之后各轮的配置。
- 用户要求回到设备本机时，调用 `execution_environment.bind`，传入 `environmentId: "local"`。

如果用户要求在本机 Termux 中开启 SSH 服务，可以把它作为普通远端 SSH 主机处理；Termux 的安装、`sshd` 启动和账号配置仍属于用户明确授权后的独立操作，不能为了建立连接而静默修改。

普通 SSH 连接和命令执行不要主动提示或安装 `waypipe`、X11、XQuartz 等图形依赖。只有用户明确要求把远端图形程序显示到 Eyo 副屏，或明确询问远端图形能力时，才探测远端操作系统、Wayland/X11 会话和相关工具；缺少依赖时先说明可选方案，获得用户授权后再安装或配置。不能因为建立 SSH 连接、执行普通命令或运行无界面任务而改变远端环境。
