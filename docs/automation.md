# RadioDroid External Automation Guide

Applies to: v1.17 and later (the external automation entry point was added in v1.17)  
Tested on: Xiaomi phone (no lock screen), tested on 2026-12-17

## 1. What the entry point can do

v1.17 added a transparent exported Activity as an external automation entry point. Other apps (MacroDroid, Tasker, Home Assistant, etc.) or ADB can send it an Intent to:

* Play a specific station from Favorites or History
* Pause playback
* Stop playback

There is no need to open the app's main UI first: when the app is not running, the command itself can cold-start the app and begin playback (with the screen on — see the state table in Section 4).

## 2. Intent specification

| Item | Value |
| --- | --- |
| Package name | `com.xueshi86.radiodroid3` |
| Class name (must be fully qualified; `.PlayStationActivity` is not valid) | `net.programmierecke.radiodroid2.PlayStationActivity` |
| Full component | `com.xueshi86.radiodroid3/net.programmierecke.radiodroid2.PlayStationActivity` |
| Play a specific station action | `com.xueshi86.radiodroid3.action.PLAY_STATION` |
| Pause action | `com.xueshi86.radiodroid3.action.PAUSE` |
| Stop action | `com.xueshi86.radiodroid3.action.STOP` |
| Required extra for playback | `station_uuid` (string, the station UUID; `station_id` and `STATION_UUID` are also accepted) |
| Intent target type | Activity (not a broadcast receiver; broadcasts will not work) |

## 3. Prerequisites

1. **The station must already be in Favorites or History on this device.** The entry point only looks up stations in Favorites/History; it will not play an arbitrary station from the full station database. If the station cannot be found, the command is ignored and the log reports `station not found in favourites/history`.
2. **UUIDs are device-independent.** Station UUIDs come from the Radio Browser station database, so the same station has the same UUID on every device. An automation with a hard-coded UUID keeps working after switching phones, as long as the station is in Favorites/History on the new phone. How to find a UUID: search for the station on radio-browser.info and check its details, or export Favorites and read the `stationuuid` field in the exported file.
3. **The UUID must be copied correctly.** A single wrong character means the station cannot be found, with no UI feedback — it simply does nothing. Copy and paste long strings instead of typing them by hand (keyboard autocorrect can also corrupt package names and UUIDs).

## 4. Does playback start in each device state? (test results)

| State | Result |
| --- | --- |
| Screen on, app not running | ✅ Cold-starts and plays directly; no need to launch the app first |
| Screen on, app running / playing | ✅ Switches to the specified station; if it is already the current station, playback is not restarted or interrupted |
| Screen off, app not running (cold start) | ❌ The command is delivered, but the system blocks starting the playback service in the background (log: `Background start not allowed`), so playback does not start. The automation must turn the screen on before sending the command |
| Screen off, playback service alive, pause / stop | ✅ Works, with the screen staying off |
| Screen off, paused, playback service alive, play | ✅ Resumes playback. Screen-off only blocks cold-starting the service; once it is running, commands are delivered normally |
| Lock screen (PIN / fingerprint) | Not guaranteed to start playback per the official documentation; not tested. On devices without a lock screen, only screen on/off matters — follow the rows above |
| App force-stopped | ❌ External Intents cannot wake it; open the app manually once to restore it. Swiping the app from recents or the system reclaiming the process is not a force-stop and does not affect it |

Recommended automation flow: **turn the screen on → wait 1 second → send the play Intent**. Launching the app's main UI before sending the Intent also works, but is not required; if a different station was playing last, it may briefly resume that station before switching.

## 5. ADB usage

Play a specific station (replace the UUID with the target station's):

```sh
adb shell am start \
  -n com.xueshi86.radiodroid3/net.programmierecke.radiodroid2.PlayStationActivity \
  -a com.xueshi86.radiodroid3.action.PLAY_STATION \
  --es station_uuid <station-uuid>
```

To pause / stop, replace the action with `...action.PAUSE` / `...action.STOP`; no extra is needed.

Turn the screen on: `adb shell input keyevent 224`

Next / previous station: these are not Intent actions but media key events, available during playback, switching stations in **Favorites order**:

```sh
adb shell input keyevent 87   # next
adb shell input keyevent 88   # previous
```

## 6. Automation app usage

Automation apps on the phone can all send Intents; the principle is the same, only the action names and form fields differ slightly. Common tools:

* **MacroDroid**: the action is called “Send Intent”, the most straightforward to configure, and is used in the example below (tested).
* **Tasker**: the action is under “System → Send Intent”; choose Activity as the target and fill in the remaining fields according to the specification in Section 2.
* **Automate** (LlamaLab): use an app-launch style block to fill in the Action, package name, class name and Extra; the fields are much the same.
* Other automation tools that can send custom Intents work the same way; tools that can only launch apps and cannot customize an Intent (such as most built-in vendor routines/scenes) cannot use this entry point.

Example with MacroDroid:

1. Permissions: MacroDroid needs the overlay permission (it detects this standard permission and guides you to system settings). On Xiaomi/Redmi (MIUI/HyperOS), also enable the “background pop-up” permission — a Xiaomi-specific permission that MacroDroid may not prompt for. The first background trigger may show a system dialog where you choose “Always allow”; if it fails silently, enable it manually in the app's permission settings. Other automation tools have the same requirements; see Section 9.
2. Example macro flow (scheduled playback): screen on → (connect speaker, adjust volume, etc. — existing actions) → wait 1–2 seconds → Send Intent.
3. Fill in the “Send Intent” action:
   * Target: Activity
   * Action: `com.xueshi86.radiodroid3.action.PLAY_STATION`
   * Package name: `com.xueshi86.radiodroid3`
   * Class name: `net.programmierecke.radiodroid2.PlayStationActivity`
   * Extra 1: key `station_uuid`, value = the station UUID, type = String
4. Pause/stop work the same way; change the Action to PAUSE/STOP and leave Extra empty.
5. Tested on 2026-12-17 on a Xiaomi phone with a dedicated test macro (empty trigger + Send Intent), initiated by MacroDroid itself: it successfully switched to the specified station. With both MacroDroid overlay and MIUI background pop-up permissions allowed, no extra confirmation was needed.
6. Note: this Intent entry point only has three actions — play a specific station, pause and stop. It has **no next/previous**. Station switching still uses the existing media session: in MacroDroid use the “Media Control” action, select “Control media session”, option “Next”/“Previous”, and select the RadioDroid app (MacroDroid needs notification access, and the app must be running with an active media session). In testing, next/previous switched stations in Favorites order correctly.

## 7. Home Assistant usage

Home Assistant cannot send Android Intents directly and needs to relay through ADB:

1. Install the Android Debug Bridge integration in Home Assistant and connect to the phone's ADB network port (enable network ADB on the phone, e.g. with a fixed port 5555).
2. Home Assistant is an independent client (even when running in a VM, it is another computer from the phone's perspective). On first connection the phone shows an ADB authorization dialog; tick “Always allow” and confirm once. Keeping the Home Assistant configuration directory preserves the key, so no re-authorization is needed.
3. Wrap actions in a Script and define triggers in an Automation (schedule, switch, sensor, etc.); dashboard buttons can also bind to the script. Example script:

```yaml
play_station:
  alias: Play specified station
  sequence:
    - service: androidtv.adb_command
      target:
        entity_id: media_player.phone   # change to the entity generated by the integration
      data:
        command: "input keyevent 224"
    - delay: "00:00:01"
    - service: androidtv.adb_command
      target:
        entity_id: media_player.phone
      data:
        command: >-
          am start -n com.xueshi86.radiodroid3/net.programmierecke.radiodroid2.PlayStationActivity
          -a com.xueshi86.radiodroid3.action.PLAY_STATION
          --es station_uuid <station-uuid>
```

For pause/stop, change the action; for next/previous send `input keyevent 87` / `88`. Create one script per station, or a reusable script that takes a UUID parameter.

Note: the Home Assistant mobile app's notification command can only send broadcast Intents and launch apps; this entry point is an Activity, not a broadcast receiver, so that route will not work.

Another relay option: Home Assistant sends a webhook to MacroDroid, and the macro sends the Intent. This suits setups where the logic is already centered in MacroDroid.

## 8. AI usage

Local and remote AI use the same underlying approach — sending the same Intent. The difference is covered in the next section: local AI runs as an on-device app and needs overlay/background pop-up permissions, plus the ability to send Intents itself (e.g. accessibility services or automation tools); remote AI needs a remote channel such as ADB.

Two typical usages:

1. **Direct commands**: tell the AI “play station X”, “pause”, “stop”; the AI maps the station name to a UUID (you need to know the UUIDs of favorite stations in advance, or be able to look up the Favorites data), then wakes the screen and sends PLAY_STATION / PAUSE / STOP. Good for ad-hoc listening and switching.
2. **Scheduled tasks**: ask the AI to create a scheduled automation that runs at a set time. For example, every day at a fixed time: wake screen, connect speaker, adjust volume, play the specified station, and stop after a while. Scheduled tasks can live on the phone (the AI creates a MacroDroid macro, then the phone runs it without needing the AI online) or remotely (Home Assistant automation, or a remote AI scheduled task sending commands via ADB; depends on the remote side and network being online). For long-term fixed routines, on-device macros are the most reliable; use Home Assistant when integration with other smart-home devices is needed.

## 9. Local vs. remote origins and phone permissions

Regardless of who initiates it, the same Intent ultimately reaches RadioDroid, and RadioDroid's own conditions do not change (the station must be in Favorites/History; playback needs the screen on). The differences are only where the command originates and what permissions the path needs.

### Local origin (command sent from the phone itself)

The initiator is an app installed on the phone: MacroDroid, Tasker, or a local AI app. App-to-app Intents **do not need ADB**, pairing, ports or authorization dialogs.

Phone permissions (required by the initiating app):

* **Overlay permission**: an Android standard permission; apps such as MacroDroid detect it and guide you to system settings to enable it.
* **Background pop-up** (a Xiaomi/Redmi MIUI and HyperOS private permission): the initiating app may not prompt for it. The first background trigger may show a system dialog where you choose “Always allow”; if it fails silently, enable it manually under “Settings → Apps → [initiating app] → Permissions”. Without it, the initiating app cannot launch RadioDroid's transparent Activity from the background or while the screen is off.
* Phones from other brands do not have “background pop-up”; normally only the overlay permission is needed, though some models have a similar “background launch UI” switch with the same principle.

### Remote origin (command sent from outside the phone)

The initiator is not on the phone: a computer, Home Assistant, a remote AI, etc. There is no initiator app on the phone, so a remote channel is required to deliver the command — most commonly **ADB** (or a controlled-device app installed on the phone):

* Enable network ADB on the phone. For long-term use, fix the port (e.g. 5555, requires root to change the property); wireless debugging pairing also works, but the connection port is random and changes after a phone restart or toggling wireless debugging, so the remote configuration must follow.
* Each remote client must authorize ADB on the phone the first time it connects (tick “Always allow”). If the client moves to another device/VM or changes keys, re-authorization is required; Home Assistant in a VM counts as another computer and does not inherit the host's authorization.
* Once the ADB channel works, the remote end still sends the `am start ...` command from Section 5. It can also send the wake command (`input keyevent 224`) before playback to avoid the screen-off cold-start block.
* A remote option without ADB: the remote end sends a webhook/notification to a MacroDroid macro on the phone, and the macro sends the Intent locally; in this case follow the local-origin permission requirements.

## 10. FAQ / troubleshooting

* **Command sent but nothing happens**: check three things first — is the screen on, is the station in Favorites/History, and was the UUID copied correctly. Check logs with `adb logcat | grep -i "External play"`: success logs `External play: playing <station name>`, and a missing station logs `station not found in favourites/history`.
* **Abbreviated class name**: `.PlayStationActivity` does not work; the fully qualified class name is required.
* **Broadcast**: does not work; the entry point is an Activity.
* **Screen-off scheduled playback**: turn the screen on first. Sending only a play command during screen-off cold start is blocked by Android's background launch restrictions, not by the app.
* **Security**: the Activity is exported, so any app can call it to play a favorite station, pause or stop. Its scope is limited to this and does not expose other data.
