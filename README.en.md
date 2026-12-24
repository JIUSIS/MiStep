<p align="center"><a href="README.md">简体中文</a> · <strong>English</strong></p>

<p align="center">
  <img src="docs/assets/mistep-banner.png" width="100%" alt="Mi Step: foreground multitasking for MIUI 14 and HyperOS 1–4">
</p>

<h1 align="center">Mi Step · A step forward for Xiaomi</h1>

<p align="center">
  <strong>Built for MIUI 14 &amp; HyperOS 1 / 2 / 3 / 4</strong><br>
  One main area, multiple live tasks, cross-app drag and drop, and Big Bang text/image extraction — keep everything you are doing in view.
</p>

<p align="center">
  <kbd>1.1.0</kbd> &nbsp; <kbd>MIUI 14 / HyperOS 1–4</kbd> &nbsp; <kbd>Android 13+</kbd> &nbsp; <kbd>ARM64</kbd> &nbsp; <kbd>Root + LSPosed</kbd> &nbsp; <kbd>Source available · Noncommercial</kbd>
</p>

<p align="center">
  <a href="https://github.com/JIUSIS/MiStep/releases/tag/v1.1.0"><strong>Download 1.1.0</strong></a> ·
  <a href="#features">Features</a> ·
  <a href="#installation-and-first-steps">Installation</a> ·
  <a href="#a-note-from-a-wish-making-engineer">Why I made it</a>
</p>

---

**Version 1.1.0 is now available.** It lowers the minimum requirement to **Android 13 / API 33** with MIUI 14 and HyperOS 1 support, adds **cross-app drag-and-drop, Big Bang extraction, a customizable share rail and local content shelf**, introduces a **launcher icon, app shortcuts and Quick Settings tile**, upgrades the control center to a **10-tile Liquid Glass layout**, adds **quick-rail side launch with center-zoom animations and animated left/right main-side switching**, and keeps offscreen infinite side tasks alive in the foreground. See the [release notes](docs/发行说明-1.1.0.md) (Chinese).

The release candidate (`beta59`, identical production code) was validated end-to-end on Xiaomi 17 Pro Max (HyperOS 4 / Android 17) and Redmi Note 11T Pro (MIUI 14 / Android 13). See the [validation notes](docs/验证说明-1.1.0.md).

## Multitasking that feels natural again

Keep notes beside your research. Reply to a message while watching a video. Drag text or images straight into another app. Move between several tasks while working on the same thing. I wanted a workspace where I could see these tasks, switch between them, and pass content across them easily.

**Mi Step takes inspiration from Smartisan's One Step and brings that approach to foreground multitasking on Xiaomi MIUI 14 and HyperOS 1–4.** Your current desktop or app stays in the main area, with live side tasks alongside it. Frequent apps, Liquid Glass controls, music, clipboard and drag-and-drop tools sit above.

<p align="center">
  <img src="docs/assets/workspace-layout.en.svg" width="900" alt="Layout diagram: controls, music and frequent apps above one main area and side tasks. Tap an empty slot to collect the current app, tap a side task to swap, or swipe it outward to return it to the background.">
  <br><sub>Layout and gesture diagram. Side tasks can sit on either the left or right and switch smoothly via the top bar.</sub>
</p>

## Features

### 01 · One main area, multiple live side tasks

The main area keeps your current desktop or app usable while side slots keep other real apps in view (three fixed slots in portrait, or unlimited scrollable slots when **Infinite side tasks** is enabled).

- **Tap ＋ in an empty slot** to collect the current main app.
- **Offscreen foreground keep-alive (new in 1.1.0):** when scrolling through 4+ tasks in infinite mode, offscreen side tasks remain live (`visible=true`) instead of being frozen or showing blank cells when scrolled back.
- Every task uses real Android task surfaces throughout collection, swapping and animations — never static screenshots.

### 02 · Tap to swap; interact in the main area

Tap any side task to bring it into the main area while the previous main app moves to the side.

- **Main area:** full touch, scrolling, typing and IME focus.
- **Side tasks:** tap to swap or swipe outward to return to the background.
- **Smooth side-switch animation:** tap the top-bar layout button to smoothly switch the main area between left and right.
- **Clean desktop return:** opening a retained task from the home screen restores it smoothly and aborts orphaned launcher remote transitions so bottom navigation gestures stay responsive.

### 03 · Swipe outward and task retention

Swipe a side task toward its nearest screen edge (or upward in tablet landscape infinite mode) to send it back to the system background without force-closing it. Exiting the workspace retains collected side tasks and scroll position for quick resumption on next entry; optionally enable **Keep Mi Step on lock screen** in settings.

### 04 · Frequent app rail with optional side-slot launch

The top rail pins your custom apps first (long-press any icon to search and pin), followed by recent 7-day usage with inertial horizontal scrolling.

Enable **Open quick-rail apps in side slot first** in settings to open apps in the main area when the desktop is shown, or launch them directly into an empty side slot with a **center-zoom animation** when an app is already open in the main area (auto-scrolling to a new slot in infinite mode, or falling back to the main area when fixed 3 slots are full).

### 05 · 10-tile Liquid Glass control center

Swipe the top panel horizontally to switch between controls and music. Version 1.1.0 upgrades the control center to **10 customizable tiles** — adding **Do Not Disturb** and **Rotation Lock** plus support for system Quick Settings tiles — with **Liquid Glass** rendering and wallpaper-adaptive ink (dark ink on bright slider fills for readability in light and dark modes).

### 06 · Native media controls, unified Android 13 card & synchronized lyrics

The music page integrates HyperOS native media controls and adds a matching **unified dark-glass media card on Android 13 / MIUI 14** (blurred cover art, media actions, seek bar and output picker). Synchronized lyrics read session-supplied lyrics first and optionally query NetEase Cloud Music, KuGou, Soda Music or LRCLIB without adding media players to the LSPosed scope.

### 07 · Text clipboard history

Stores up to **24 recent text entries** in memory only (no history file on disk), skips sensitive entries, pauses on lock screen and clears when switching users.

### 08 · Built-in toolbar tools

Exit, system settings, clipboard, screenshot, screen recording, flashlight and previous/next frequent-app arrows stay within reach on the top toolbar over a blurred wallpaper backdrop.

### 09 · Multiple entry points & tablet support

- **Status-bar corner inward swipe** (or bottom-edge horizontal swipe when the system gesture bar is hidden).
- **Launcher icon & app shortcuts (new in 1.1.0):** configure tapping the launcher icon to toggle the workspace or open settings, or hide it completely; long-press for quick shortcuts.
- **Quick Settings tile (new in 1.1.0):** add the **Mi Step** tile to toggle the workspace with a tap or open settings with a long press.
- **Optional Settings homepage injection:** toggle the Mi Step entry inside System Settings freely.
- Two-finger vertical swipe on the top bar switches between controls and top floating tasks; tablets adapt across portrait and landscape.

### 10 · Cross-app drag-and-drop, Big Bang & content shelf (new in 1.1.0)

Enable **Cross-app drag** in settings (enabled by default):

- Drag text, images or files onto any side task to drop them, or hover for ~1 second to promote that side task into the main area.
- A customizable top **share rail** appears during drags with **OCR**, **Shelf**, **Search**, **Translate**, **Map**, **Edit image** and recent target apps (toggle and reorder in settings).
- The local **content shelf** stores dragged items on-device for repeated drops without uploading anything.
- Two-finger **Big Bang** extracts words or images via Xiaomi Content Catcher / Extension, with built-in image cropping.
- Optionally add apps such as WeChat or QQ to the LSPosed scope (and restart them) for single-finger long-press bubble/image dragging.

### 11 · Donor acknowledgments

Open **Settings → About Mi Step → Donor acknowledgments** to view the online supporter list.

## Installation and first steps

### Requirements

| Item | Requirement |
| --- | --- |
| System | **Android 13 / API 33** or later; adapts **MIUI 14 / HyperOS 1 / 2 / 3 / 4** (see 1.1.0 validation notes for tested devices) |
| Architecture | **ARM64** |
| Framework | Working **Root + LSPosed** |
| Validation devices | Xiaomi 17 Pro Max (HyperOS 4), Redmi Note 11T Pro (MIUI 14 / HyperOS 1–2), Xiaomi Pad 6S Pro (HyperOS 4) |

### Enable the module

The package name remains **`com.jiusis.mistep`** with the same signing certificate. Exit Mi Step before upgrading directly over 1.0.x or beta builds, then reboot normally.

1. Download `MiStep-1.1.0.apk` from the [1.1.0 release](https://github.com/JIUSIS/MiStep/releases/tag/v1.1.0) and verify it against `SHA256SUMS.txt`.
2. Install it, enable **Mi Step** in LSPosed, and select the 5 recommended scopes below.
3. **Reboot normally** so the system processes load the module.
4. Launch Mi Step via the launcher icon, Quick Settings tile or top-corner inward swipe.

| Scope | Package | Purpose |
| --- | --- | --- |
| System framework | `android` | Tasks, main area scaling, input & cross-app drop bridge |
| System UI | `com.android.systemui` | Workspace, Liquid Glass controls, toolbar, media & share rail |
| Settings | `com.android.settings` | Optional Mi Step entry on the System Settings homepage |
| Content Catcher | `com.miui.contentcatcher` | Big Bang and cross-app content extraction |
| Content Extension | `com.miui.contentextension` | Companion text/image extraction for Big Bang |

Optional scopes: `com.xiaomi.type` (prevent automatic floating keyboard in landscape) and specific chat/social apps (such as WeChat/QQ) only if you want single-finger long-press dragging inside those apps. Media players need no scope. Settings also include one-tap recent diagnostic log export (requires root, saved locally).

## A note from a wish-making engineer

<p align="center">
  <img src="docs/assets/mistep-emblem.png" width="150" alt="Mi Step green metallic footprint emblem">
</p>

The reason I started Mi Step is simple: Xiaomi's floating windows never felt quite right to me, and I kept thinking about Smartisan's original One Step 3.0.

My background is in arts, sports and humanities. Before AI, writing code felt far out of reach. When I tried DS and MiMo in May, I realized AI could give me abilities and a kind of efficiency I had never had before. Later, with GPT as my teacher, I learned faster. I kept talking with it, learning and gradually putting my ideas into clearer words.

I still cannot write code fluently. But I have been learning to work like a product assistant: describe what I need, arrange tasks, watch the results and explain what is wrong. Somewhere along the way, I ended up making three or four little “toys.”

I only really decided to make Mi Step after trying the community projects **OneStep4** and **Van Step**. Thank you to their creators for sharing their work. Trying them also helped me understand what I wanted: the ease of using Smartisan's original One Step 3.0 as I remembered it.

So I tried programming through natural language to make a version closer to my own ideas. To my surprise, it worked, and the first version felt worth continuing. I named it **Mi Step**. The name might sound like Xiaomi's step counter, but I meant it as “a step forward for Xiaomi,” following the idea behind One Step.

As this “wish-making engineer,” I believe sharing knowledge helps ideas meet. Sharing what we have made, the mistakes we have made and what we have learned seems better than everyone taking the same wrong turns alone.

I also hope we can bring back some of the straightforward, friendly exchange I remember from the old Cool Market and MIUI forums. A little less hostility, a little more help. We can discuss a project, point out its problems and help each other take another step forward.

## Inspiration and thanks

| Project | Connection to Mi Step |
| --- | --- |
| [SmartisanTech / android](https://github.com/SmartisanTech/android) | Smartisan's official source entry; One Step's interaction model inspired this project |
| [SangLuoCN / OneStep4](https://github.com/SangLuoCN/OneStep4) | A community project I tried that encouraged me to make my own |
| [Van Step](https://github.com/Xposed-Modules-Repo/com.hyper.sidebar) | A community project I tried that encouraged me to make my own |

Mi Step is a personal project, not an official Xiaomi, Smartisan or community project release.

## Documentation, feedback and source

| Topic | Start here |
| --- | --- |
| Installation, gestures, upgrades and recovery | [Usage guide](docs/使用说明.md) |
| 1.1.0 release notes & validation scope | [Release notes](docs/发行说明-1.1.0.md) · [Validation notes](docs/验证说明-1.1.0.md) |
| 1.1.0 release checks | [Release checks](docs/安全检查-1.1.0.md) |
| Earlier releases | [1.0.4](docs/发行说明-1.0.4.md) · [1.0.3](docs/发行说明-1.0.3.md) · [1.0.1](docs/发行说明-1.0.1.md) · [1.0.0](docs/发行说明-1.0.0.md) |
| Building and running tests | [Build guide](docs/构建说明.md) |
| Lyrics, drag-and-drop, clipboard & data | [Data and security](docs/数据与安全说明.md) |
| Third-party components and licenses | [Third-party notices](THIRD_PARTY_NOTICES.md) |
| Noncommercial use and modified releases | [License guide](docs/许可说明.md) · [Full license](LICENSE) |
| Reporting issues and contributing | [Contributing](CONTRIBUTING.md) |

## License: help improve it; please do not repackage it for sale

**Noncommercial sharing is allowed. Commercialization is prohibited. Distributed derivatives must provide complete corresponding source under the same license.**

This is **source-available software** under `LicenseRef-MiStep-NC-SA-1.0`. The full conditions are in [LICENSE](LICENSE); **the Chinese license text controls**, and this English README is a reading aid, not a separate license grant.

---

<p align="center"><strong>Mi Step · A step forward for Xiaomi</strong><br><sub>Put an idea into words, make it something you can use, then take the next step together.</sub></p>
