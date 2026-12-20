# Godot 项目

在 Eyo 本机会话中新建、修改或真机预览 Godot 4 项目时使用。用工作区文件工具编辑项目，用 godot.preview 运行并核对启动结果。

## 新建或修改项目

- 在当前工作目录下创建或修改项目文件。新项目至少包含 `project.godot`、主场景 `.tscn` 和需要的 `.gd` 脚本。为 `project.godot` 的 `[application]` 设置 `run/main_scene`，指向实际存在的 `res://` 场景。
- 使用现有文件工具修改场景和脚本。用户提供已有项目时，沿用项目的结构和设置。
- 仅运行版的源码预览读取现有文件。需要在预览里使用未经导入的 PNG 或 JPEG 时，可以用 `Image.load_from_file()` 和 `ImageTexture.create_from_image()` 在运行时加载。

## 真机预览

- 文件保存后，调用 `godot.preview`，将 `path` 指定为当前工作目录下的项目目录或 `.pck` 文件。项目在工作目录根部时传 `{"path":"."}`。源码目录由 Eyo 在预览时封装，可以反复预览修改。
- 预览在当前会话的 Android 副屏中显示，需要用户已授权并连接手机操控后端。需要查看预览画面时，使用 `android_display.screenshot`。
- 读取工具返回的启动状态和日志。按日志中的文件和行号修复项目问题，保存后重新预览。引擎进入主循环表示启动成功，交互或画面需要另行观察。
- 需要在日志里验证普通 `print()` 输出时，可在项目的 `[application]` 中设置 `run/flush_stdout_on_print=true`。
- 预览工具要求本机执行环境。如果工具不可用或启动失败，说明实际结果和原因。

## 导出项目

- 使用 `godot.export`，传入项目 `path`、工作目录下的新 `output` 和明确的 `format`。不会启动编辑器导入素材。
- `apk`：独立签名 APK，额外传入 `package_id` 和 `label`。发布同一个游戏的更新时沿用包名。
- `web`：可部署的网页版 ZIP，内含官方单线程 Web 模板、WASM 引擎和项目包。输出建议为 `*-web.zip`；解压后完整部署而不是单独打开 `index.html`。项目须使用 Compatibility 渲染器，若输入 `.pck` 则须为可在 Web 运行的包。
- `pck`：只导出可由 Godot 运行时加载的资源包，不含引擎。输出使用 `.pck`。
- `source`：可继续编辑的项目源码 ZIP。输出建议为 `*-source.zip`，不含引擎、Godot 缓存或已有的导出包。
