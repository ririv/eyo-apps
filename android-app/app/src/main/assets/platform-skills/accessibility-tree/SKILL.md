---
name: accessibility-tree
description: Read or operate Linux GUI controls through the AT-SPI accessibility API when the application exposes a tree, text, menus, or actions. Do not use it to manage the app's Wayland windows, focus, or touch input.
metadata:
  origin: platform
---

# Linux Accessibility Trees

Use the accessibility tree to inspect application semantics and operate controls. Prefer AT-SPI when supported by the target application and current GUI session.

## Scope

- To work with the app's Wayland secondary display, prepare the session with `wayland_display.open` and then use `exec_command` to start and inspect the target app.
- Do not guess or hard-code `DISPLAY`, `WAYLAND_DISPLAY`, socket paths, or window coordinates. The execution environment provides these settings. Report the missing prerequisite if there is no GUI session.
- Use `wayland_display.windows` and `wayland_display.focus` for X11 windows, and `wayland_display.touch` for coordinate input on the secondary display. Use AT-SPI only for semantic controls the application exposes.

## Check the environment

Verify that the current environment can import `pyatspi` and that D-Bus and AT-SPI services are available. For example, run this with `exec_command`:

```sh
python3 -c 'import pyatspi; print("pyatspi-ok")'
```

If the command is missing or the import fails, report the missing dependency and current execution environment. Do not install system packages without authorization. Prefer `rg` for search, or `grep` if it is unavailable.

## Launch and locate the application

Preserve the target process and its standard error when launching it. Set bridge variables only when known to be required by the toolkit. Qt apps often need `QT_LINUX_ACCESSIBILITY_ALWAYS_ON=1`; set `GTK_MODULES` for GTK only when the corresponding bridge is installed. Do not hard-code app-specific paths or flags.

Get the desktop from `pyatspi.Registry.getDesktop(0)`. Find the application by name, process, or visibility, then walk nodes for roles, names, descriptions, states, and child counts. Limit traversal depth and output size. Mark individual unreadable nodes and continue.

Print the complete, parseable tree to `exec_command` standard output as JSON or indented text. Do not return only a success message or put the tree in custom response fields. The dynamic tool protocol retains `success` and `contentItems`, not custom AT-SPI fields such as `applications` or `source`.

## Read and interact

- Prefer `Text` for reading and `EditableText` for editing.
- Check the `Action` interface first for menus, buttons, and other actions. Confirm the node is visible, enabled, and not blocked by a modal.
- Read the tree again after opening or closing a modal; do not reuse stale nodes.
- A D-Bus call can time out after the action took effect. Re-read state before retrying to avoid duplicate clicks or submissions.
- Do not claim success if the tree cannot confirm that the control exists and can be operated.

## Avoid

- Do not replace the accessibility tree with screenshots or coordinate clicks. Use screenshots only for visual checks the user requests.
- Not every application exposes an AT-SPI tree. Do not guess controls when there is no exposed interface.
- Do not generalize package paths, control names, or launch commands from Termux, FeatherPad, or another test app.
- Do not use this skill for window management or input injection.
