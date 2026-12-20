---
name: remote-graphics
description: Inspect remote Linux graphics protocols and prepare optional dependencies when the user asks to display a remote GUI on the app's secondary display. Do not use for ordinary SSH work or install graphics software automatically.
metadata:
  origin: platform
---

# Remote Graphics Setup

This skill covers remote inspection, explanation, and dependency preparation after authorization. It does not provide a local receiver or replace the app's secondary-display, window, or Wayland management.

## When to use

Use only when the user explicitly asks to display a remote GUI on the secondary display, asks whether remote graphics forwarding is supported, or authorizes preparing the remote forwarding dependencies.

Do not invoke this skill or proactively suggest `waypipe`, X11, XQuartz, or graphics packages for ordinary SSH, command execution, file operations, or headless work.

## Inspect the remote environment

Run `exec_command` in the current SSH execution environment; no additional app tool is required. Check at least:

```sh
uname -s
printf 'session=%s\n' "${XDG_SESSION_TYPE-}"
printf 'wayland=%s\n' "${WAYLAND_DISPLAY-}"
printf 'display=%s\n' "${DISPLAY-}"
command -v waypipe || true
command -v xauth || true
```

Interpret the results:

- Linux with Wayland: assess Wayland forwarding first.
- Linux with X11: assess X11 forwarding.
- Linux without a GUI session: commands can still run, but do not claim a GUI can be shown.
- Native macOS Cocoa windows are not generally forwardable as X11 or Wayland windows. Continue only if an XQuartz/X11 application is present.
- Environment variables are not proof that forwarding works. Check sockets, permissions, and the relevant service.

Prefer `rg` for search, or `grep` if it is unavailable. Cite actual output when reporting what the remote OS and desktop support.

## Prepare optional dependencies

If something is missing, explain what would be installed, on which remote host, what it is needed for, and whether the current app version provides the matching local receiver. These dependencies are only for graphics forwarding, not ordinary SSH.

Only after explicit authorization, use the remote host's existing package manager, such as `apt`, `dnf`, `pacman`, or Homebrew. Do not download unknown scripts or copy remote `.so` files, Mesa, Vulkan drivers, or other executables into the app APK.

Wayland forwarding usually needs `waypipe` on the remote host. X11 usually needs an X11 app, `xauth`, and X11 forwarding allowed by the remote SSH service. Do not treat either list as required on every system.

## Capability boundaries

- Use `exec_command` for remote inspection and dependency installation.
- The app owns the local secondary display, Wayland socket, Xwayland, window lifecycle, and rendering.
- Do not claim a remote window is visible until the local receiver and SSH graphics forwarding session are established.
- Verify the protocol connection, window events, and process state before claiming the chain is established. Use screenshots only if the user asks for a visual check.
