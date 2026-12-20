---
name: godot
description: Create, edit, or preview Godot 4 projects on the device in a local session. Use workspace file tools for edits and godot.preview to run and verify the project.
metadata:
  origin: platform
---

# Godot Projects

## Create or edit a project

- Work in the current workspace. A new project needs at least `project.godot`, a main `.tscn` scene, and any required `.gd` scripts. Set `run/main_scene` in the project's `[application]` section to an existing `res://` scene.
- Use workspace file tools to edit scenes and scripts. Follow the structure and settings of existing projects.
- The runtime-only source preview reads existing files. For PNG or JPEG files that have not been imported, use `Image.load_from_file()` and `ImageTexture.create_from_image()` at runtime.

## Preview on device

- After saving, call `godot.preview` with a workspace-relative project directory or `.pck` file. Use `{"path":"."}` if the project is in the workspace root. The app packages the source directory at preview time, so you can edit and preview again.
- The preview opens on the Android secondary display in the current session. It requires the user to authorize and connect phone control. Use `android_display.screenshot` to inspect the preview visually when needed.
- Read the launch status and logs. Fix errors at the reported files and lines, save, and preview again. Entering the main loop confirms startup; visuals and interaction require a separate check.
- To verify normal `print()` logs, set `run/flush_stdout_on_print=true` under `[application]`.
- Preview requires local execution. If the tool is unavailable or startup fails, report the actual result and cause.

## Export a project

- Use `godot.export` with a project `path`, a new workspace-relative `output` path, and an explicit `format`. This does not run the editor's asset import.
- `apk`: standalone signed APK. Also provide `package_id` and `label`. Keep the same package ID for updates to the same game.
- `web`: deployable ZIP containing the official single-threaded Web template, the WASM engine, and the project pack. Prefer a `*-web.zip` output. Deploy the entire extracted directory rather than opening `index.html` alone. The project must use the Compatibility renderer, and a `.pck` input must be runnable on the Web.
- `pck`: resource pack for a Godot runtime, without the engine. Use a `.pck` extension.
- `source`: editable project source ZIP. Prefer `*-source.zip`. Does not include the engine, Godot caches, or previous exports.
