# PanelBox

Turn an old Android phone into a desk panel for your PC: live CPU, GPU, RAM, network and disk,
media controls and volume, a touch shortcut deck, and AI activity (Claude Code, Codex CLI, Gemini CLI,
Copilot CLI, Aider, Cursor, Ollama, LM Studio) plus one-tap launchers for Claude, ChatGPT, Gemini,
Copilot, Grok, Perplexity, DeepSeek, Mistral, Qwen, Meta AI, Kimi and Poe.
Native Java, no Gradle, no cloud, no account.

Two parts: the **Android app** (this repo, built by `build.sh`) and the **PC agent** (`agent/panelbox_agent.py`).

## 1. PC agent (Windows, Linux, macOS)

    pip install psutil
    python agent/panelbox_agent.py          # Wi-Fi
    python agent/panelbox_agent.py --usb    # USB (needs adb; binds to 127.0.0.1)

It prints an address, port and token. Optional: `pip install pyautogui` for "keys" shortcuts,
`playerctl` on Linux for now-playing, NVIDIA drivers for GPU stats.

Shortcuts live in `~/.panelbox/config.json`. Types: `cmd` (shell command), `url`, `keys` (hotkey).
Values can be per OS: `{"Windows": "...", "Linux": "...", "Darwin": "..."}`.
The phone can only trigger shortcut IDs from this file.

## 2. Android app

Open PanelBox, tap the gear, enter address, port and token. Landscape, screen stays on.
For USB: enable USB debugging, run the agent with `--usb`, and use address `127.0.0.1`.

## Build without Gradle

    bash build.sh            # needs JDK 17 + Android SDK build-tools and a platform

On GitHub, Actions runs it on every push and uploads `PanelBox.apk`; pushing a tag like `v1.0.0`
also creates a release. For updates that install over the old version, add secrets
`KEYSTORE_B64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`; otherwise each build gets a throwaway debug key.

## Notes

- Traffic is plain HTTP with a token. Use trusted networks, or `--usb`.
- AI activity is best-effort: process names plus the tools' local session folders. Claude Code token counts
  are approximate. Subscription usage percentages for cloud chat apps are not available to local tools.
- Edit the platform list in `MainActivity.java` (`PLATFORMS`).
