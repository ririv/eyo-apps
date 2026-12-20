---
name: ssh-execution
description: Connect to a remote shell over SSH or switch the current turn to an SSH execution environment, including SSH-compatible hosts such as Termux. Use when the user requests SSH, remote command execution, or switching the session to a remote host.
metadata:
  origin: platform
---

# SSH Execution Environments

Use the app's execution environment tools rather than starting a persistent connection with a system `ssh` process.

- Use `execution_environment.current` to find the binding for the current turn. A binding does not mean the target is ready.
- Before connecting, use `execution_environment.list` to find known connections, saved SSH profiles, and platform-discovered candidates. Do not infer the current turn's environment from this list.
- If needed, use `ssh.inspect_host_key` to show the remote host key before connecting. `ssh.connect` verifies host identity. A trusted saved profile with usable credentials can connect without asking the user again. The app presents a form when trust or credentials are required.
- Passwords and private-key passphrases belong in the app's local authorization UI. Do not ask for, repeat, or store secrets in chat.
- `ssh.connect` can use a direct shell or the remote Codex exec-server. Prefer a direct shell for ordinary commands. Use the exec-server only when the user needs the full remote Codex execution protocol or explicitly selects it.
- Connecting and binding are separate. To switch to a ready target, choose it from `execution_environment.list`'s `bindTargets` and call `execution_environment.bind`. This does not prompt for switch confirmation or change command approvals.
- After binding, subsequent steps of the current turn use the new environment without waiting for another message. Do not claim the binding call itself ran there, or that the current binding applies to later turns.
- To return to the local device, call `execution_environment.bind` with `environmentId: "local"`.

An SSH server in local Termux can be treated as any other SSH host. Installing Termux, starting `sshd`, and configuring an account are separate actions requiring explicit user authorization; never make those changes silently to connect.

Do not suggest or install `waypipe`, X11, XQuartz, or other graphics dependencies for ordinary SSH commands. Probe the OS, Wayland/X11 session, and tools only if the user requests displaying a remote GUI on the app's secondary display or asks about remote graphics support. Explain any missing optional dependencies and get authorization before installation or configuration. Ordinary connections, commands, and headless tasks must not change the remote environment.
