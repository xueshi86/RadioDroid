<a name="top"></a>

<div align="center">
  <img src="app/src/main/res/drawable-xxxhdpi/ic_launcher.png" width="112" alt="RadioDroid">
  <h1>RadioDroid</h1>
  <p><b>50,000+ radio stations, in your pocket — browse offline, listen online.</b></p>
  <p>A fast, ad-free, open-source radio app for Android with a built-in offline station database.</p>

  <p>
    <a href="https://github.com/xueshi86/RadioDroid/releases/latest"><img src="https://img.shields.io/github/v/release/xueshi86/RadioDroid?style=flat-square&color=2ea3a3&label=release" alt="Release"></a>
    <a href="https://github.com/xueshi86/RadioDroid/releases"><img src="https://img.shields.io/github/downloads/xueshi86/RadioDroid/total?style=flat-square&color=2ea3a3" alt="Downloads"></a>
    <a href="https://github.com/xueshi86/RadioDroid/stargazers"><img src="https://img.shields.io/github/stars/xueshi86/RadioDroid?style=flat-square&color=2ea3a3" alt="Stars"></a>
    <a href="LICENCE"><img src="https://img.shields.io/github/license/xueshi86/RadioDroid?style=flat-square&color=2ea3a3" alt="License"></a>
    <img src="https://img.shields.io/badge/Android-6.0%2B-3ddc84?style=flat-square&logo=android&logoColor=white" alt="Android 6.0+">
    <img src="https://img.shields.io/badge/UI_languages-8-2ea3a3?style=flat-square" alt="8 UI languages">
  </p>

  <p>
    <a href="#screenshots">Screenshots</a> ·
    <a href="#highlights">Highlights</a> ·
    <a href="#features">Features</a> ·
    <a href="#download">Download</a> ·
    <a href="#faq">FAQ</a> ·
    <a href="#zh">中文</a> ·
    <a href="CHANGELOG.md">Changelog</a>
  </p>
</div>

<a name="screenshots"></a>

## 📸 Screenshots

<table align="center">
  <tr>
    <td align="center"><img src="docs/screenshots/player.png" width="220" alt="Full-screen player"><br><sub>Immersive player</sub></td>
    <td align="center"><img src="docs/screenshots/favorites.png" width="220" alt="Favorites in list view"><br><sub>Favorites, list view</sub></td>
    <td align="center"><img src="docs/screenshots/search.png" width="220" alt="Multi-criteria search"><br><sub>Search by country, language, tag &amp; keyword</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/stations.png" width="220" alt="Top-clicked stations"><br><sub>Top-clicked stations</sub></td>
    <td align="center"><img src="docs/screenshots/switch_station.png" width="220" alt="Switch station sheet"><br><sub>Switch stations without leaving the player</sub></td>
    <td align="center"><img src="docs/screenshots/themes.png" width="220" alt="Color schemes"><br><sub>8 color schemes</sub></td>
  </tr>
</table>

RadioDroid is an independent, actively maintained fork of [segler-alex/RadioDroid](https://github.com/segler-alex/RadioDroid). It keeps the familiar interface while replacing the network-dependent station browser with an on-device database, and adds lyrics, notes, listening statistics, backups and a long list of usability fixes.

---

<a name="highlights"></a>

## ✨ Highlights

- **Works offline.** Station data lives on your phone, so browsing, searching and filtering are instant — and stay usable when the network doesn't. Only the audio stream needs a connection.
- **50,000+ stations, 200+ countries and regions.** Powered by the community-built [radio-browser.info](https://www.radio-browser.info/) catalogue: music, news, talk, sports and more.
- **Know what you're hearing.** Live track title and artist, per-station track history, and built-in lyrics with automatic fallback between three sources.
- **A player that feels designed.** Full-screen artwork with a blurred backdrop, network quality indicator, sleep timer, equalizer, one-tap recording.
- **Make it yours.** 8 UI languages, light / dark / system theme, 8 color schemes (including pure black for OLED), list or grid, compact or detailed.
- **Nothing to sign up for.** No account, no ads, no analytics SDK. The optional community click report can be turned off in Settings.
- **Your data stays yours.** Back up favorites, history, listening stats, notes, settings and the station database locally or to your own WebDAV server.

### At a glance

| | |
| --- | --- |
| **Stations** | 50,000+ from radio-browser.info |
| **Browsing** | Fully offline after the first sync |
| **Player** | Background playback, notification / lock screen controls, Chromecast (Play build), DLNA, MPD |
| **Extras** | Lyrics, track history, recording, sleep timer, equalizer, alarms, station notes |
| **UI languages** | 中文 · English · Русский · Español · Deutsch · Français · Italiano · Ελληνικά |
| **Android** | 6.0+ (API 23), best experience on 9.0+ |
| **Price** | Free, open source (GPL-3.0) |

---

<a name="features"></a>

## 🚀 Features

### 🎧 Listening

**Everything you need on one screen.** Tap the mini player to open the immersive player: the station logo becomes a blurred full-screen backdrop, with bitrate, codec, country, language, buffer time, data used and your total listening time shown as tidy chips.

**Built for flipping through stations.** The control bar gives you recording, previous, play/pause, next and a station switcher in one row. Previous / next follow the order of the list you came from — favorites, history, search results, rankings or "recently changed".

**Know your connection.** A small colored dot next to the player shows how the stream is doing: green is healthy, yellow means bandwidth is tight, a stall just happened or a buffer is being built, red means the stream is interrupted. After an interruption it builds a small buffer before resuming to prevent further stutters, keeping the dot yellow and showing "Building a buffer to keep playback smooth" with x/target seconds in the explanation. Tap it to see the reason and jump back to the live edge.

**Sleep timer.** Choose 1–120 minutes (presets: 5 / 10 / 15 / 30 / 60 / 90). The timer chip counts down and stops playback when it reaches zero, and your last duration is remembered.

**Equalizer.** Built-in presets for **Voice**, **Music**, **Clarity**, **Night** and **Warm**, plus your device's own presets. Save a profile per station, or apply one profile to every favorite.

**One-tap recording.** Record the current stream without any storage permission. Recordings are listed in the player, can be exported to a folder of your choice or shared to another app, and never overwrite each other — a second recording in the same minute gets `_1`, `_2`… appended.

**Plays nicely with the system.** Background playback, notification and lock-screen controls, headset buttons, Bluetooth / car audio, volume ducking when another app takes audio focus, and external control through the standard media session (Tasker, voice assistants, `cmd media_session`). Automation tools such as MacroDroid can also play a specific favorite station, pause or stop through a dedicated Intent entry (see Compatibility).

**Streams and sound.** HLS and Shoutcast / ICY streams are supported. Volume is mapped on a dB-linear scale (0–100%), and buffering adapts to what you actually hear — nothing to configure: healthy stations keep a fast 1.5 s low-latency start, and after a real interruption a 3–8 s buffer target is built from the measured gap (at most 8 s behind live, single wait at most 10 s) with thresholds applied at runtime without rebuilding the player. If the station server delivers below about 75% of its nominal bitrate, it stays low-latency instead of waiting repeatedly and reports "The station server is sending data too slowly". Metered connections and low-memory devices still get bounded cushioning.

**Four pages, endless swipe.** Station info, station tracks, track history and recordings loop when you swipe left or right, and the segmented tab bar follows along.

### 🔎 Finding something to listen to

**Start local, go global.** The app opens on stations from your country and language, then falls back gracefully: country → language + country → language → all stations.

**Browse by what's hot.** Tabs for **Local stations**, **Most clicked**, **Most voted** and **Recently changed** — each with country flags and click-trend arrows so you can spot rising stations.

**Search as you type.** Results are ranked: prefix matches first, then word-boundary matches, then contains matches; ties are broken by popularity. Station notes are searchable too when notes are enabled.

**Advanced multi-criteria search.** Combine **country**, **language**, **tag** and **keyword**. Country options show how many stations each one has (e.g. "China (3,821)") and are localized; tags are split into single tags and sorted by popularity. Filters can be collapsed when you need more room, and reset with one tap.

**Sort anything.** Sort by name, clicks, votes or recently changed, and tap again to flip ascending / descending. Your choice is remembered. In favorites you can also long-press and drag to arrange stations by hand — the current order is frozen into a custom order. Search results offer the same options plus a default relevance order.

**Feeling lucky?** The shuffle button picks a random station and verifies that it actually plays before handing it to you.

**Back to the top.** A floating button appears as soon as the list leaves the top and scrolls smoothly back — on the station list and in advanced search results.

**Small conveniences.** Show or hide the Wi-Fi / mobile-data icon while playing, choose whether tapping a station logo starts playback or toggles favorite, and hide the click-trend arrows if you prefer a quieter list.

### 🎼 Track info & lyrics

**Live metadata.** The app reads track and artist information from the stream (including Ogg Vorbis / Opus streams that many apps can't decode) and de-duplicates repeated updates so notifications don't flicker.

**Two history views.** In the player, **Station tracks** shows what is playing now plus that station's past tracks; **Track history** collects everything you've heard across all stations, with timestamps.

**Lyrics without leaving the app.** Tap the lyrics button to open the built-in panel. Sources are tried in order — **LRCLIB** → **LrcAPI** → **NetEase Cloud Music** — until a match is found. Synced (LRC) lyrics are cleaned up for reading, instrumentals are labelled, and results are cached for 30 days.

**Optional auto-fetch.** Turn on *Auto-fetch lyrics* and lyrics are looked up only while the full-screen player is visible and playing. A dot on the lyrics button tells you when lyrics were found; stations with no lyrics are not requested again for 7 days.

**Lyrics your way.** Keep the built-in sources, hand lookups to an external lyrics app, or point LRCLIB / LrcAPI at your own instance. The NetEase fallback (enabled by default, useful for Chinese songs) can be switched off.

**Track details.** Tap the now-playing header to see cover art, title, artist and play time, with actions to view lyrics or copy the track info.

**Album art (optional).** Add your own Last.fm API key in Settings to show the current track's cover as the player artwork and blurred background, and in track history details.

### ⭐ Your library

- **Favorites** — add from the list or the player; switch between list and grid; swipe to remove with undo; long-press and drag to reorder; import / export M3U playlists (merge or overwrite on import; exported files carry station logo URLs).
- **History** — the last 100 distinct stations, with one-tap clear; play history travels with the settings backup and is merged on import.
- **Station notes** — attach a private note to any station ("evening jazz", "good signal"). Off by default; once enabled, cards show a note row and search matches notes (compact and grid views never show them). Notes are exported separately as JSON.
- **Listening statistics** — see how long you've listened to each station you have played, sorted from most to least, with a switch between the total including imported devices and this device only. Stats are kept per device, so importing a backup from another phone merges rather than overwrites.
- **Alarms** — wake up to a station at a chosen time, one-time by default or repeated daily, with a gentle volume ramp.
- **Station details** — website, share, alarm, equalizer and refresh actions, with readable text labels under each icon.

### 🎨 Personalization

- **Language** — follows the system or pick one of 8 languages manually.
- **Theme** — light, dark or follow system.
- **Color scheme** — Lake Teal, Classic Blue, Forest Green, Violet, Rose, Sunset Orange, Graphite, Pure Black. Each scheme is tuned separately for light and dark; Pure Black switches surfaces to true black for OLED screens.
- **Layout** — large cards with details or compact rows, list or grid for favorites, round or square station icons.
- **Station icons** — logos load progressively (main icon → site icon → HD icon) and missing ones become a generated tile with the station's keyword and a stable color. Turn icon downloads off or clear the icon cache to save space.
- **Navigation** — bottom navigation bar or side drawer; choose which toolbar buttons you want to see (search, sort, sleep timer, random play, toggle view, cast).
- **Details** — "now playing" outline around the station icon, animated cards, empty states, and controls sized for comfortable tapping.

### 💾 Database, backup & updates

**One download, then everything is local.** On first use, the app downloads the full catalogue (~50,000+ stations) and stores it on the device. The sync is multi-threaded, automatically picks the fastest server, remembers the last one that worked, falls back to mirrors if a request fails, can run in the background, resumes after interruptions, and checks battery level and free space before starting.

**Skip the wait.** Every release ships with a pre-built database file — import it from **Settings → Local Database Update → Import Main Database** and you can start listening immediately.

**Stay fresh without the wait.** *Incremental Update* fetches only stations that changed since your last sync (seconds instead of minutes). Enable *Auto incremental update* to do it silently on launch when the data is more than 24 hours old, optionally on Wi-Fi only.

**Back up what matters.** From **Settings → Backup and Restore** you can export and import:

| Item | Format | Notes |
| --- | --- | --- |
| Offline database | SQLite | Move to a new phone without downloading again |
| App settings | JSON | Includes play history, listening stats and alarms, but not favorites or passwords |
| Favorites | M3U | Choose merge or overwrite when importing |
| Station notes | JSON | Restore notes independently |

Importing app settings merges play history and listening stats with what is already on the phone instead of replacing them, then offers to restart the app so theme, language and layout apply immediately. Favorites stay separate in their own M3U group, and the WebDAV password is encrypted on this device, so re-enter it after moving to a new phone. Exported favorites, notes and settings use consistent names (`RadioDroid_<type>_<count>_<timestamp>`).

**WebDAV sync.** Configure your own WebDAV server once and back up favorites, the database, settings and notes individually or all at once. A status light shows whether the server is reachable; database restores are validated and can be rolled back if something is wrong.

**Update checks.** *Check for update* compares your version with GitHub Releases. Enable daily checks (optionally Wi-Fi only). The new APK is downloaded to `Download/RadioDroid`, and the app offers to open that folder so you can install it.

### 📡 Play on every speaker

- **Chromecast** — cast to Google Cast devices (Play build only).
- **DLNA / UPnP** — speakers on your Wi-Fi are discovered automatically. HTTPS, HLS and AAC stations are transcoded by the phone, so even simple DLNA speakers can play them; when the phone transcodes, the current artist and track stay in sync on the player, and the favorites list highlight follows the station playing on the speaker.
- **MPD** — send the stream to Music Player Daemon on a NAS, Raspberry Pi or home server; save several servers and switch between them.
- **External player** — hand a station over to another app.
- **Proxy** — HTTP and SOCKS5 proxies, with username / password authentication.

### 🌍 Compatibility

- **Android 6.0+** (API 23). Best experience on **Android 9.0+**; hardware decoding is used by default, and the experimental audio-offload option (Android 10+) reduces battery use further.
- **Two builds**: `play` (with Google Cast support) and `free` (no Google services — ideal for de-Googled phones, F-Droid or self-builds). Core features are identical.
- **No special permissions** for recording, and the app does not ask for the "install unknown apps" permission.
- **External automation** — MacroDroid and similar tools can play a station from favorites/history, pause or stop via an explicit Intent to `net.programmierecke.radiodroid2.PlayStationActivity` (actions `com.xueshi86.radiodroid3.action.PLAY_STATION` with `station_uuid`, `com.xueshi86.radiodroid3.action.PAUSE`, `com.xueshi86.radiodroid3.action.STOP`; `station_id` / `STATION_UUID` are also accepted for playback). The automation app needs overlay / background-pop-up permission (on MIUI / HyperOS confirm “Always allow” once when prompted). Android background-launch limits still apply: not reliable while the screen is off / locked or after force-stop.

    ```sh
    adb shell am start -n com.xueshi86.radiodroid3/net.programmierecke.radiodroid2.PlayStationActivity \
      -a com.xueshi86.radiodroid3.action.PLAY_STATION --es station_uuid <station-uuid>
    ```

    📖 **Full guide:** [External automation guide](docs/automation.md) — Intent specification, behavior by device state, MacroDroid / Tasker / Home Assistant / AI examples, permission requirements and troubleshooting.

---

<a name="download"></a>

## 📥 Download & Install

### 1. Get the APK

Download from the official **[GitHub Releases](https://github.com/xueshi86/RadioDroid/releases/latest)** page only. Each release page contains:

- **`play` APK** — for most phones, supports Chromecast.
- **`free` APK** — no Google services; choose this if you don't need casting or use a de-Googled ROM.
- **Pre-built station database** — optional, saves the first full sync.
- **SHA-256 checksums** for every file.

Verify a download before installing:

```bash
# Windows
certutil -hashfile RadioDroid-*.apk SHA256

# macOS / Linux
shasum -a 256 RadioDroid-*.apk
```

### 2. Install

Open the APK from your file manager and allow installation from your browser / file manager if prompted. If Google Play Protect shows a warning for a sideloaded app, tap **More details → Install anyway**; afterwards you can mark it as safe under Play Store → Play Protect. Do not disable Play Protect entirely.

### 3. First launch

1. Open **Settings → Local Database Update**.
2. Either **Import Main Database** with the file downloaded from Releases (fastest), or tap **Update local database** to download everything (roughly 50 MB; a few minutes on a good connection, longer on slow networks).
3. Optionally enable **Auto incremental update** so station data stays current.
4. Open **Settings → Appearance** to pick your language, theme and color scheme.

### Upgrading from an older version

The package id changed to `com.xueshi86.radiodroid3` in v1.16, so old and new versions can coexist during migration:

1. In the old version: **Settings → Backup and Restore → Export settings** and **Export Main Database** (plus favorites if you use the old M3U export).
2. Uninstall the old version.
3. Install v1.16 or newer and import the database, settings and favorites.

Uninstalling without a backup deletes favorites, history and notes — export first.

### Note: Android developer verification (from 2027)

From **January 2027**, Google's developer-verification program may block installs and updates of apps whose developers are not registered (this free project is not). Already-installed copies keep working.

Recommended one-time setup, before enforcement reaches your region:

1. Enable **Developer options** (tap **Build number** 7 times).
2. Turn on **Allow installation of unverified apps**, accept the disclaimer, reboot, and wait as prompted (about 24 hours).
3. Return to the toggle and choose **Allow permanently**.

Alternatives: install with `adb install -r <apk>` (helper scripts in [`tools/`](tools/)), use **Shizuku**, or use a ROM without Google services. In-app entry: **Settings → Other → Install policy info (from 2027)**.

---

<a name="faq"></a>

## ❓ FAQ

**Do I need an internet connection?**
Only to play audio and to sync the station database. Browsing, searching, favorites, history and notes all work offline.

**Why is the first sync so large?**
The app stores the entire catalogue (50,000+ stations, about 50 MB) so that every later search is instant and offline. Import the pre-built database from Releases to skip this step.

**How do I update station data?**
Use **Incremental Update** for a quick refresh (seconds), or enable **Auto incremental update** so the app syncs on launch when data is older than 24 hours.

**Which APK should I choose?**
Take `play` if you want Chromecast and have Google services; take `free` on de-Googled devices or if you prefer a build without Google libraries.

**Play Protect says the app may be harmful.**
That is the standard warning for sideloaded APKs. Tap **More details → Install anyway**, then mark the app as safe in Play Protect.

**Some stations show no track or artist.**
The station's stream doesn't broadcast metadata. The player and recording still work normally.

**Are recordings stored in my music folder?**
Recordings are kept inside the app. Long-press one in the recordings list to export it to a folder or share it.

**Is my listening data sent anywhere?**
There is no account and no analytics. A successful play reports one click to the community radio-browser database (to keep popularity rankings useful); you can disable this in **Settings → Interaction**.

**Will I lose my data when switching phones?**
Not if you export. Use **Export Main Database**, **Export settings**, **Export favorites** and **Export station notes**, or back everything up to WebDAV.

---

<a name="build"></a>

## 🛠️ Build from source

Requirements: JDK 17, Android SDK 36.

```bash
./gradlew assemblePlayDebug     # debug build with Google Cast
./gradlew assembleFreeDebug     # debug build without Google services
./gradlew assemblePlayRelease   # signed release APK
./gradlew assembleFreeRelease
./gradlew assembleRelease       # both release flavors
```

APKs are written to `app/build/outputs/apk/`.

## 🤝 Contributing

Bug reports and pull requests are welcome. When reporting a playback problem, please include the station name, Android version, phone model and (if possible) a logcat excerpt. UI strings are maintained in 8 languages under `app/src/main/res/values-*`; please keep all of them in sync when changing user-facing text.

## 🙏 Credits

- Station data: the [radio-browser.info](https://www.radio-browser.info/) community.
- Original project: [segler-alex/RadioDroid](https://github.com/segler-alex/RadioDroid).
- Playback: AndroidX Media3.
- Lyrics: [LRCLIB](https://lrclib.net/), [LrcAPI](https://github.com/HisAtri/LrcApi), NetEase Cloud Music (unofficial API).
- Album art: Last.fm (optional, with your own API key).
- Thanks to everyone who reports issues, translates strings and suggests features.

## 📄 License

GPL-3.0. See [LICENCE](LICENCE).

---

<a name="zh"></a>

# 中文

> 50,000+ 全球电台，装进口袋 —— 离线浏览，在线收听。
>
> 一款免费、无广告、开源的 Android 电台应用，内置离线电台数据库。

[界面截图](#screenshots) · [亮点功能](#zh-highlights) · [功能详解](#zh-features) · [下载安装](#zh-download) · [常见问题](#zh-faq) · [从源码构建](#zh-build) · [English](#top)

本项目 Fork 自 [segler-alex/RadioDroid](https://github.com/segler-alex/RadioDroid)，在原版界面的基础上把依赖网络的电台浏览改为本地数据库，并持续补充歌词、备注、收听统计、备份恢复等实用功能与大量问题修复。

<a name="zh-highlights"></a>

## ✨ 亮点功能

- **离线可用**：电台目录保存在手机本地，浏览、搜索、筛选都是本地操作，秒开秒响应；只有播放音频时需要网络。
- **5 万+ 电台、200+ 国家/地区**：数据来自 [radio-browser.info](https://www.radio-browser.info/) 社区，音乐、新闻、谈话、体育等一应俱全。
- **听得明白**：实时显示曲目与艺术家，按电台记录曲目历史，内置歌词并自动在三个来源之间降级查找。
- **播放器好看也好用**：全屏封面 + 模糊背景、网络质量指示灯、睡眠定时、均衡器、一键录音。
- **按你的喜好来**：8 种界面语言、亮色/暗色/跟随系统、8 套配色（含 OLED 纯黑）、列表或网格、标准或紧凑布局。
- **不用注册**：没有账号、没有广告、没有统计 SDK；可选的社区上报也可以在设置中关闭。
- **数据是你自己的**：收藏、历史、收听统计、备注、设置和电台数据库，都能备份到本机或你自己的 WebDAV 服务器。

### 一眼看懂

| | |
| --- | --- |
| **电台数量** | 50,000+（radio-browser.info） |
| **浏览方式** | 首次同步后完全离线 |
| **播放能力** | 后台播放、通知栏/锁屏控制、Chromecast（Play 版）、DLNA、MPD |
| **特色功能** | 歌词、曲目历史、录音、睡眠定时、均衡器、闹钟、电台备注 |
| **界面语言** | 中文 · English · Русский · Español · Deutsch · Français · Italiano · Ελληνικά |
| **系统要求** | Android 6.0+（API 23），Android 9.0+ 体验最佳 |
| **价格** | 免费、开源（GPL-3.0） |

---

<a name="zh-features"></a>

## 🚀 功能详解

### 🎧 收听体验

**一屏掌控。** 点击底部迷你播放条进入全屏播放器：电台图标会放大并虚化为整页背景，下面用胶囊标签显示码率、编码、国家、语言、缓冲时长、已用流量和本台累计收听时长。

**换台很顺手。** 控制条一排五键：录音 · 上一台 · 播放/暂停 · 下一台 · 换台。上一台/下一台严格按你进入播放器时的列表顺序切换（收藏、历史、搜索结果、排行榜、最近更新等）；「换台」可以直接在收藏和历史之间挑选。

**网络状况一眼可见。** 播放器顶栏的 WiFi/移动数据图标兼作网络状况图标：形状区分连接类型，颜色加实心格数表示质量——绿 3 格良好、黄 2 格一般（含正在连接）、红 1 格较差，未达标的格子显示为空心，缺几格一目了然。颜色按你实际听到的效果分档：一直稳定连着放就是绿灯（缓冲只有三四秒也一样），偶尔顿一下或刚中断过是黄灯，断音超过几秒、数据停滞或连不上才红灯；变差立刻反映，恢复稳定几秒内就回绿。出现中断后再次缓冲时会主动建立缓冲以减少后续卡顿，此时保持黄灯并在点开的说明里显示「正在建立缓冲以保持流畅」与秒数进度。点一下还能看到原因、重新连接追上直播；电台长时间无响应时会自动停止播放并提示，不会一直假播放卡住。图标会「呼吸」——正在拉数据、蓄缓冲或重试时缓慢明暗变化，绿灯与无网络时保持常亮，一眼就能看出它是在努力还是在安稳播放。不需要时可在「外观 → 界面」中关闭网络状况（图标只保留连接类型），或只关闭呼吸动画（开关改动立即生效）。

**睡眠定时。** 支持 1–120 分钟（5 / 10 / 15 / 30 / 60 / 90 分钟快捷档），开始后倒计时胶囊逐秒递减，到点自动停止播放，并记住上次使用的时长。

**均衡器。** 内置**人声、音乐、清晰收音、夜间收听、怀旧暖声**五套预设，也可使用系统自带预设；可以给单个电台单独配置，也可以一键把同一套配置应用到全部收藏电台。

**一键录音。** 无需存储权限即可录制当前电台；同一分钟内重复录音会自动追加 _1、_2 序号，不会覆盖旧录音；录音列表中可以长按导出到自选目录，或分享到其他应用。

**和系统配合得很好。** 后台播放、通知栏与锁屏控制、耳机按键、蓝牙/车机、音频焦点被抢占时自动轻微闪避，并支持标准媒体会话外部控制（Tasker、语音助手、`cmd media_session` 等）；MacroDroid 等自动化工具也可通过专属 Intent 入口指定播放收藏/历史中的电台、暂停或停止（见「兼容性」）。

**流格式与音质。** 支持 HLS 与 Shoutcast / ICY 流；音量按 dB 线性映射（0–100%）；播放缓冲会根据实际听感自动调整，无需手动设置：稳定电台保持低延迟快速起播，出现中断后按实测中断时长动态建立 3～8 秒缓冲目标以减少后续卡顿（有意落后直播不超过 8 秒，单次等待最多 10 秒），缓冲阈值运行期生效、无需重建播放器；源站到达速度不足名义码率 75% 时不会反复等待，而是保持低延迟断续播放并提示「电台服务器速度不足」。移动数据与低内存机型同样允许有限蓄缓冲；持续收不到数据（播放中约 30 秒、起播约 45 秒）会自动停止并提示电台暂时无法播放，按钮回到待播放态。

**四页无限循环。** 电台信息、本台曲目、曲目历史与录音列表左右滑动可循环切换，顶部分段高亮同步跟随。

### 🔎 发现电台

**先看身边，再看世界。** 默认优先展示系统国家/语言对应的电台，并按「国家 → 语言+国家 → 语言 → 全部」逐级回退，不会因为匹配不到就空白。

**按热度逛。** 顶部有**本地电台、访问排行、投票排行、最近更新**四个分类，每个电台都带国旗和点击趋势箭头，热门新台一眼可见。

**边输边搜。** 搜索按「前缀匹配 > 词边界匹配 > 包含匹配」加权排序，同权重再按热度排序；开启备注显示后，备注内容也会参与搜索。

**高级多条件搜索。** 可同时组合**国家、语言、标签、关键词**。国家选项会显示每个国家的电台数量（如「中国 (3821)」）并跟随界面语言本地化；标签拆成单个标签并按热度排序。筛选区可以收起，也能一键重置。

**想怎么排就怎么排。** 支持按名称、点击量、投票数、最近变更排序，再点一次切换升/降序，偏好会自动记住。收藏夹里还能长按拖拽手动排序，当前顺序会固化为「自定义顺序」；高级搜索结果同样可排序，另有「默认排序」（相关度），没有「自定义顺序」。

**随便听听。** 随机播放按钮会抽一个电台并先验证能否播放，找到可用电台后再开始播放。

**回到顶部。** 列表离开顶部后会出现悬浮按钮，点击平滑回到顶部（电台列表与高级搜索都支持）。

**一些顺手的小开关。** 播放时可显示 Wi-Fi / 移动数据图标；可以设置点击电台图标是开始播放还是收藏；不需要时也能隐藏点击趋势箭头。

### 🎼 曲目与歌词

**实时曲目信息。** 从音频流中解析曲目名和艺术家（包括不少应用无法识别的 Ogg Vorbis / Opus 流），相同曲目自动去重，通知栏不会反复闪烁。

**两种历史视角。** 播放器里的**本台曲目**显示当前播放内容和该台的历史；**曲目历史**汇总所有电台听过的曲目，并标注时间。

**不用跳出应用找歌词。** 点歌词按钮打开内置面板，来源按 **LRCLIB → LrcAPI → 网易云音乐** 依次尝试，命中即止；同步歌词（LRC）会自动去掉时间戳后展示，纯音乐有明确提示，结果本地缓存 30 天。

**可选自动查歌词。** 开启「自动查询歌词」后，只在全屏播放器可见且正在播放时查询；找到歌词时按钮上会出现小圆点，没有歌词的曲目 7 天内不会重复请求。

**歌词来源可换。** 可以继续使用内置来源，也可以交给外部歌词应用；LRCLIB、LrcAPI 支持自建实例地址，网易云来源（默认开启，对中文歌更友好）可在设置中关闭。

**曲目详情。** 点击顶部「正在播放」区域可查看封面、曲目名、艺术家与播放时间，并可查看歌词或复制曲目信息。

**封面（可选）。** 在设置中填入自己的 Last.fm API Key 后，当前曲目的封面会显示为播放器图标与背景，并出现在曲目历史详情中。

### ⭐ 我的电台库

- **收藏**：列表或播放器里都能收藏；支持列表/网格切换、滑动删除并可撤销、长按拖拽排序；M3U 导入/导出（导入时可选择合并或覆盖，导出的文件会附带电台图标地址）。
- **历史**：保留最近 100 个不同电台，可一键清空；播放历史会随应用设置备份导出，导入时合并去重。
- **电台备注**：给任意电台写一条私人备注（如「晚间爵士」「信号好」）。默认关闭；开启后列表卡片显示备注行并参与搜索（紧凑/网格模式始终不显示），备注单独导出为 JSON。
- **收听统计**：只列出听过的电台，按累计收听时长从多到少排序，可在「合计全部来源 / 仅本机」之间切换；统计数据按设备来源分桶，导入其他手机的备份时按来源合并，不会覆盖本机数据。
- **闹钟**：到点自动播放指定电台，默认只响一次，可在闹钟编辑页开启「重复」每天播放，并支持音量渐增。
- **电台详情**：展开后可访问网站、分享、加闹钟、设置均衡器、刷新，七个操作图标下方都有文字标签。

### 🎨 个性化

- **语言**：跟随系统，或手动选择 8 种语言之一。
- **主题**：亮色、暗色或跟随系统。
- **配色**：湖光青、经典蓝、森林绿、紫罗兰、玫瑰粉、日落橙、石墨灰、纯黑。每套配色分别为亮色和暗色调优；纯黑配色在暗色下会把界面切换为纯黑，适合 OLED 屏幕省电。
- **布局**：大图标卡片或紧凑小图标；收藏页可切换网格；电台图标可选圆形或方形。
- **电台图标**：图标按「服务器主图标 → 网站图标 → HD 图标」逐级回退，缺失时自动生成带关键词与稳定配色的占位图；可在设置中关闭图标下载或清空图标缓存以节省空间。
- **导航**：底部导航栏或侧边抽屉；搜索、排序、定时关闭、随机播放、切换视图、投屏等工具栏按钮可自行开关。
- **细节**：「正在播放」的电台图标带强调色高亮框，卡片有按压反馈，空态和加载态都有明确提示，按钮点击区域不小于 48dp。

### 💾 数据库、备份与更新

**一次下载，之后全部本地。** 首次使用时把完整电台目录（5 万+ 条，约 50MB）下载到手机：多线程并行、自动测速选择最快服务器并记住上次成功的服务器，失败时自动切换到镜像，支持后台执行和断点续传，更新前还会检查电量和剩余空间。

**不想等？直接用预置数据库。** 每个版本的 Release 都会附带一份数据库文件，在**设置 → 本地数据库更新 → 导入主数据库**中选择即可开箱即用。

**增量更新，几秒完成。** 「增量更新」只拉取上次同步后发生变化的电台；开启「自动增量更新」后，启动时若距上次更新超过 24 小时会静默同步，并可限制仅在 Wi-Fi 下进行。

**每一项都能单独备份。** 在**设置 → 备份和恢复**中可分别导出/导入：

| 项目 | 格式 | 说明 |
| --- | --- | --- |
| 离线数据库 | SQLite | 换机不用重新下载 |
| 应用设置 | JSON | 含播放历史、收听统计与闹钟，不含收藏和密码 |
| 收藏电台 | M3U | 导入时可选择合并或覆盖 |
| 电台备注 | JSON | 备注单独备份、单独恢复 |

导入应用设置时，播放历史与收听统计会与手机上的现有数据合并（不会覆盖或重复），导入后可直接重启应用让主题、语言和布局立即生效；收藏仍在独立的 M3U 分组中，WebDAV 密码使用设备绑定的密钥加密保存，换机后需要重新输入。收藏、备注与设置导出使用统一文件名 `RadioDroid_<类型>_<数量>_<时间>`。

**WebDAV 备份。** 配置自己的 WebDAV 服务器后，可单项或「全部」备份收藏、数据库、设置和备注；配置页有连通性状态灯，数据库恢复前会先校验，失败会自动回滚。

**检查更新。** 设置中的「检查更新」会与 GitHub Releases 对比版本，可开启每天自动检查（可仅 Wi-Fi）。新版本 APK 会下载到 `Download/RadioDroid`，应用会提示打开该目录完成安装。

### 📡 各种音箱都能放

- **Chromecast**：投屏到 Google Cast 设备（仅 Play 版）。
- **DLNA / UPnP**：自动发现同一 Wi-Fi 下的音箱；HTTPS、HLS 和 AAC 电台会先由手机转码，普通 DLNA 音箱也能播放；手机转码投放时会同步显示当前艺术家与曲目，收藏列表的「正在播放」高亮也会跟随音箱当前电台。
- **MPD**：把电台推送到 NAS、树莓派或家庭服务器上的 Music Player Daemon，可保存多台服务器随时切换。
- **外部播放器**：把电台交给其他应用播放。
- **代理**：支持 HTTP 和 SOCKS5 代理，可填写用户名/密码。

### 🌍 兼容性

- **Android 6.0+**（API 23），**Android 9.0+** 体验最佳；默认优先使用硬件解码（个别厂商解码器不吐声时自动切到软件解码继续播放，并把该编码记在本机，之后同类电台直接用软件解码起播，不再逐个电台试错），Android 10+ 还可开启实验性的省电播放进一步省电。
- **两个版本**：`play`（含 Google Cast 投屏）与 `free`（不含 Google 服务，适合去 Google 化系统、F-Droid 或自行构建），核心功能完全一致。
- **权限克制**：录音不需要存储权限，也不申请「安装未知应用」权限。
- **外部自动化控制**：MacroDroid 等自动化工具可通过显式 Intent 指定播放收藏/历史中的电台、暂停或停止，入口为 `net.programmierecke.radiodroid2.PlayStationActivity`（动作 `com.xueshi86.radiodroid3.action.PLAY_STATION` 携带 `station_uuid`，或 `com.xueshi86.radiodroid3.action.PAUSE`、`com.xueshi86.radiodroid3.action.STOP`；播放参数也兼容 `station_id`、`STATION_UUID`）。发起方需要悬浮窗/后台弹出界面权限，MIUI/HyperOS 首次触发时需在系统确认框选择「始终允许」。仍受系统后台限制：熄屏、锁屏或 force-stop 后不保证能起播。

    ```sh
    adb shell am start -n com.xueshi86.radiodroid3/net.programmierecke.radiodroid2.PlayStationActivity \
      -a com.xueshi86.radiodroid3.action.PLAY_STATION --es station_uuid <电台UUID>
    ```

    📖 **完整说明（英文）：** [External automation guide](docs/automation.md) — 包含 Intent 规格、各状态实测矩阵、MacroDroid / Tasker / Home Assistant / AI 调用示例、权限要求与常见问题。

---

<a name="zh-download"></a>

## 📥 下载与安装

### 1. 下载 APK

请只从官方 **[GitHub Releases](https://github.com/xueshi86/RadioDroid/releases/latest)** 下载。每个 Release 页面提供：

- **`play` APK**：适合大多数手机，支持 Chromecast 投屏。
- **`free` APK**：不含 Google 服务，适合去 Google 化系统或不需要投屏的用户。
- **预置电台数据库**：可选，省去首次全量同步。
- **所有文件的 SHA-256 校验值**。

下载后可自行校验：

```bash
# Windows
certutil -hashfile RadioDroid-*.apk SHA256

# macOS / Linux
shasum -a 256 RadioDroid-*.apk
```

### 2. 安装

在文件管理器中打开 APK，按提示允许来自浏览器/文件管理器的安装。如果 Google Play 保护机制提示「可能有害」，这是侧载 APK 的常见误报：点「更多详情 → 仍要安装」，安装后可在 Play 商店 → Play 保护机制中标记为安全。不需要关闭整个保护机制。

### 3. 首次使用

1. 打开**设置 → 本地数据库更新**。
2. 选择**导入主数据库**（使用 Release 中下载的数据库文件，最快），或点**更新本地数据库**全量下载（约 50MB，网络良好时几分钟，慢速网络会更久）。
3. 建议开启**自动增量更新**，让电台数据保持新鲜。
4. 打开**设置 → 外观**，选择语言、主题和配色。

### 从旧版本升级

v1.16 起安装包标识改为 `com.xueshi86.radiodroid3`，新旧版本可以短暂共存：

1. 在旧版中：**设置 → 备份和恢复 → 导出设置**、**导出主数据库**（如需要再导出收藏）。
2. 卸载旧版。
3. 安装 v1.16 或更新版本，导入主数据库、设置和收藏。

直接卸载且未备份会丢失收藏、历史和备注，请先导出。

### 说明：2027 年起 Android 开发者验证

自 **2027 年 1 月**起，Google 的开发者验证计划可能阻止安装/更新未注册开发者的应用（本项目为免费开源项目，未注册）。已安装的副本不受影响。

建议在限制到达你所在地区之前完成一次性设置：

1. 开启**开发者选项**（连续点击「版本号」7 次）。
2. 打开**「允许安装未验证的应用」**，接受提示后重启，并按提示等待约 24 小时。
3. 回到该开关，选择**「永久允许」**。

其他方式：使用 `adb install -r <apk>` 安装（[`tools/`](tools/) 中提供一键脚本）、使用 **Shizuku**，或使用不含 Google 服务的系统。应用内入口：**设置 → 其他 → 安装政策说明（2027 年起）**。

---

<a name="zh-faq"></a>

## ❓ 常见问题

**必须联网吗？**
只有播放音频和同步电台数据库需要网络；浏览、搜索、收藏、历史、备注全部离线可用。

**首次同步为什么这么久？**
应用会把完整目录（5 万+ 电台，约 50MB）存到本地，之后搜索才能秒开且离线可用。想跳过这一步，可直接导入 Release 中的预置数据库。

**怎么更新电台数据？**
用「增量更新」几秒即可完成；也可以开启「自动增量更新」，数据超过 24 小时未更新时在启动时自动同步。

**应该选哪个 APK？**
需要 Chromecast 投屏且手机有 Google 服务，选 `play`；去 Google 化系统或不想要 Google 库，选 `free`。

**Play 保护机制提示应用可能有害？**
这是侧载 APK 的标准提示。点「更多详情 → 仍要安装」，之后在 Play 保护机制中标记为安全即可。

**有些电台不显示曲目和艺术家？**
说明该电台的音频流本身没有携带元数据，播放和录音不受影响。

**录音保存在音乐文件夹里吗？**
录音保存在应用内部。在录音列表中长按即可导出到自选目录或分享给其他应用。

**我的收听数据会被上传吗？**
应用没有账号，也没有统计分析。播放成功时会向 radio-browser 社区上报一次点击，点击心形投票时上报一次投票，用于保持热度排行准确；两者共用**设置 → 交互**中的社区上报开关，随时可关闭。投票后 10 秒内可撤销，撤销不会发送任何数据。

**换手机会丢数据吗？**
只要提前导出就不会。使用**导出主数据库**、**导出设置**、**导出收藏**和**导出电台备注**，或直接备份到 WebDAV。

---

<a name="zh-build"></a>

## 🛠️ 从源码构建

环境要求：JDK 17、Android SDK 36。

```bash
./gradlew assemblePlayDebug     # 含 Google Cast 的调试版
./gradlew assembleFreeDebug     # 不含 Google 服务的调试版
./gradlew assemblePlayRelease   # 签名发布版
./gradlew assembleFreeRelease
./gradlew assembleRelease       # 一次构建两种发布版
```

APK 输出在 `app/build/outputs/apk/`。

## 🤝 参与贡献

欢迎提交 Issue 和 Pull Request。反馈播放问题时，请附上电台名称、Android 版本、手机型号，以及尽可能完整的 logcat。界面文字维护在 `app/src/main/res/values-*` 下的 8 种语言资源中，修改文案时请保持全部语言同步。

## 🙏 致谢

- 电台数据：[radio-browser.info](https://www.radio-browser.info/) 社区。
- 原项目：[segler-alex/RadioDroid](https://github.com/segler-alex/RadioDroid)。
- 播放内核：AndroidX Media3。
- 歌词来源：[LRCLIB](https://lrclib.net/)、[LrcAPI](https://github.com/HisAtri/LrcApi)、网易云音乐（非官方接口）。
- 封面来源：Last.fm（可选，需自备 API Key）。
- 感谢所有反馈问题、翻译界面和提出建议的用户。

## 📄 许可证

GPL-3.0，详见 [LICENCE](LICENCE)。

---

<div align="center">
  <sub>Built with ❤️ on top of <a href="https://github.com/segler-alex/RadioDroid">segler-alex/RadioDroid</a> · Station data by the <a href="https://www.radio-browser.info/">radio-browser.info</a> community</sub>
</div>
