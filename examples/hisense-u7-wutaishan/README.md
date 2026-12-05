# Hisense U7 (55U7SG, wutaishan)

Google TV on Android 14, US. The list is in `debloat.txt`. This page covers connecting, the remote and the launcher settings.

## Connecting

USB debugging doesn't open port 5555 on this set. Use Wireless debugging: pair once with the code from
Pair device with pairing code, then connect to the port on the main Wireless debugging screen (`tools/native-adb.md`).
It turns itself off on every reboot or Wi-Fi drop and comes back on a new port.

## Remote (SmartRC, Bluetooth)

- Input sends `KEY_F14`. Hisense's own switcher (`com.vt.tv.input`) handles it, no helper needed. `config.json` sets
  `handle_view_inputs` to `false` so the TV doesn't ask which app to open.
- Gear sends scancode 598 (`0x256`) and no keycode. To use it, put 598 in `settings_key_scancodes` in
  `launcher/app/src/main/res/values/config.xml` and install with `HOME_KEY_SERVICE=1`. A theme can't set scancodes.
- Volume stops repeating while a key helper filters keys, same as hengshan. I kept the ramp, so `config.json` sets
  `key_filter` to `false`. The gear does nothing. The Settings button on Home opens the same panel.
- Mic is hold-to-talk, same as stock.

## Launcher settings

`config.json` hides the tiles the top bar already covers (Live TV, TV Settings) and two Hisense apps (MyMusic and the
USB media center). It also points the Inputs menu at the Live TV app. Push it with
`TV_HOST=<tv ip> tools/theme.sh examples/hisense-u7-wutaishan`.

Google's screensaver (`dreamx`) keeps working with launcherx disabled.

## Second unit: Hisense 65U88QG

A Hisense 65U88QG (`SmartTV 4K FFM`, `wutaishan`, Google TV 14, build `UKN6.251123.001.049`) got this list
unchanged over ADB on 2026-11-21: four batches with a screenshot between them, then three reboots. The disabled
list was identical after each reboot. It is a one-session report, not lived with for several days yet. Already
disabled at the factory on this unit: `com.google.android.partnersetup`, `com.google.android.feedback`,
`com.google.android.syncadapters.calendar` and `net.vidaatv.hisense.android.tv`.

Checked by the owner afterwards: Home after reboots, Live TV and HDMI 1 and 2 from the Inputs menu, Chromecast from
a phone, AirPlay, Gemini, YouTube and Netflix. At power-on the set opens `FallbackHome` and then the launcher.

What differed from the U7:

- **AirPlay kept working.** With `setupwraith` disabled, the set still advertised `_airplay._tcp` on the LAN and the
  owner played to it from an Apple device. On the U7 it stopped advertising. Same build, so the difference is not
  explained here; a third unit would tell which is usual.
- **Port 5555 was open** at the start (`service.adb.tcp.port` 5555, not persistent). After a reboot it was closed and
  the rest of the session ran over Wireless debugging. It came back on a new connect port once while the toggle
  stayed on, so re-read `adb mdns services` when a connection goes offline.
- **`setupwraith` owned the saved Wi-Fi network** here too. Re-selecting it in Settings was not enough (`cname` still
  `setupwraith`); it had to be forgotten and joined again with the password, after which
  `cname=android.uid.system:1000` and disabling the wizard left Wi-Fi up.

### Remote buttons

Read from `WindowManager: interceptKeyTq` lines in `logcat` while the owner pressed each button. "Dead" is with
`launcherx` disabled and no key helper:

| Button | keycode | scancode | Without a helper |
|---|---|---|---|
| Netflix | 265 | 470 | works (`NETFLIX_KEY_START`) |
| YouTube | 190 | 469 | dead |
| Prime Video | 1503 | 468 | dead |
| Disney+ | 1562 | 418 | dead |
| Tubi | 1561 | 419 | dead |
| Gear | 83 | 598 | dead |
| Profile | 288 | 600 | dead |
| Live TV | 172 | 362 | dead |
| Input | 1594 | 184 | works (`com.vt.tv.input`) |
| Custom app button | 1554 | 420 | works (Hisense's handler opens the assigned app) |

The firmware sends the dead ones to `launcherx` or `com.vt.tv.smartsense`. To bring them back, put one `app_keys`
entry per button in `launcher/app/src/main/res/values/config.xml` and install with `INPUT_KEY_SERVICE=1` (Android
drops the helper on every reinstall, so pass it each time). The owner's mapping:

```xml
<string-array name="app_keys" translatable="false">
    <item>190:com.google.android.youtube.tv</item>              <!-- YouTube -->
    <item>1503:com.amazon.amazonvideo.livingroom</item>         <!-- Prime Video -->
    <item>1562:com.disney.disneyplus</item>                     <!-- Disney+ -->
    <item>1561:com.google.android.youtube.tvmusic</item>        <!-- Tubi button, repurposed -->
    <item>83:settings</item>                                    <!-- gear -->
    <item>288:screensaver</item>                                <!-- profile, repurposed -->
    <item>scan:362:input:com.vt.source.external/.hdmi.HdmiTvInputService/HW2</item> <!-- Live TV -> HDMI 1 -->
</string-array>
```

Netflix, Input and the custom app button need no entry. Injected keys never reach the helper, so test with the real
remote.

Volume: with the helper bound, held volume moved one step per press (the trade in the
[key-repeat note](../../docs/devices/tcl-55p71b-g09-key-repeat.md)). `consume_volume_keys` did not help.
`volume_pauses_filter` did in part: tap once, then hold within 4 s and it ramps; a cold hold is one step. The owner
kept that. No soundbar was connected, so CEC volume is untested.

Not tested: a several-day run, CEC and an eARC soundbar, HDMI 3, AV.

## Third unit: Hisense 65U7SG (65U75SUA)

A Hisense 65U7SG (`ro.vt.product.model` 65U75SUA, `SmartTV 4K FFM`, `wutaishan`, Google TV 14, build
`UKN6.251123.001.049`, US) was debloated on 2026-10-28, a day before this list landed, with a list started from
hengshan's. The owner has used it daily since, through standby overnight, restarts from Settings and an unplug on
2026-11-26. Nothing was disabled at the factory on this unit.

What differed from the U7 and the 65U88QG:

- **AirPlay kept working**, as on the 65U88QG. The owner played to it from an iPhone after `setupwraith` was
  disabled, and after the unplug four weeks later the set still advertised `_airplay._tcp` (`manufacturer=HVCL`).
  Two of three units kept it.
- **Google TV's home stayed enabled.** `launcherx` stays behind the launcher with a theme that sets `"key_filter":
  false` and `"stock_home_redirect": "com.google.android.apps.tv.launcherx"`, installed with `HOME_KEY_SERVICE=1`.
  The gear opens Google TV's quick settings panel and held volume ramps. `cmd package set-home-activity` printed
  `Success` but Home stayed on launcherx, so the order that worked was: install with launcherx disabled (the default),
  push the theme, then `pm enable --user 0 com.google.android.apps.tv.launcherx`.
- **That costs a step after a real restart.** Hisense's HiPerf (`VtInterceptApp` in `services.jar`) refuses to start
  third-party processes for services and broadcasts while launcherx is in front:

  ```
  HiPerf  : [VtInterceptApp] intercept 3rd app.processName: com.gathin.tvhome(service) before boot_completed, topPkgName: com.google.android.apps.tv.launcherx
  ```

  After a restart or a power cut the Home helper sits under "Binding services" in `dumpsys accessibility` and Home
  stays on Google TV. HiPerf's allow-list (`settings put global allowed_self_launch_3rd_packages`) did not help, and
  on Android 14 the shell cannot disable launcherx's `HomeActivity` on its own. Opening the launcher once from Google
  TV's app row works, because HiPerf does not block activities, and Home then redirects until the next restart. The
  power button is standby here (uptime keeps counting), and standby never undid it, 12 hours overnight included. If
  the set restarts often, disable launcherx as this list does.
- **More is off than on the U7**, with no problems in four weeks: `com.vt.factory`, `tv.mopa.ginga` and `tv.mopa.tias`
  (all three under "Leave enabled" in `debloat.txt`), `com.vt.tv.calmanconnector`, `com.vt.tv.mediacenter`,
  `com.vt.tv.singlelisten`, Miracast (`com.vt.tv.mobiledeviceconnectiontips`), `com.android.printspooler`,
  `com.android.providers.calendar` and `com.android.providers.contacts`. `com.vt.tv.ai_sense` and
  `com.vt.udpserver` stayed on.
- **The owner also turned off** YouTube Music, Play Games, Instagram, the official YouTube app and Chromecast built-in
  (`com.google.android.apps.mediashell`). With mediashell off, a phone's Cast button no longer finds the TV. AirPlay
  and YouTube clients linked with a TV code still work.

As on the 65U88QG, the saved Wi-Fi network had to be forgotten and joined again before `setupwraith` could go.
Switch Wireless and USB debugging off when you are done.

Not tested: CEC, a soundbar, USB storage.

## Fourth unit: Hisense U7SG, and the route that is recommended for this board

A fourth U7SG (`wutaishan`, Google TV 14, US) went through this page on 2026-12-05 in the order below. Each step is
the one to suggest to the next owner of this set, and the remote-button section explains why the log-reading add-on
was tried and then dropped.

1. **Start with `debloat-keep-airplay.txt`.** 24 packages in four batches, Google TV's home kept, Hisense tab gone by
   clearing launcherx's data. Over Wireless debugging with a pairing code; 5555 was closed. Leave
   `com.vt.tv.smartsense*` and the `aiot` packages alone (a Recovery loop on this family), and keep
   `com.google.android.apps.mediashell` (Cast) and `com.vt.udpserver`.
2. **Then the launcher as Home** with `setupwraith` and launcherx disabled. Forget and rejoin the Wi-Fi network first,
   as on the other units. Native AirPlay survived here too: three of four U7-family units now. If it does not on
   yours, the AirPlay Server app is the fallback. The launcher builds in Docker (`tools/docker-build.sh`) on a
   computer with no JDK.
3. **The remote's app buttons go dead** with launcherx disabled (table above). Two ways back, and only one works
   reliably on this board:
   - **Log-reading add-on** ([Abner97/remote-buttons](https://github.com/Abner97/remote-buttons)), patched for this
     set's `interceptKeyTi ... action=0` lines. It filters no keys, so held volume ramps. On Android 14 every start
     of its log reader needs a one-time "Allow access to all device logs". A hidden Hisense system service (most
     likely `vendor.vt.ham`) force-stops the add-on, and the Live TV player with it, 1 to 2 minutes after an HDMI
     input opens, which cancels that Allow. It runs with system rights; no allow-list, appop, standby bucket or
     deviceidle whitelist kept the add-on alive, and there is no way to stop it without root. Every HDMI session
     ends with dead buttons until the owner allows the log again.
   - **The launcher's key helpers** (`app_keys` in the theme, installed with `HOME_KEY_SERVICE=1` and
     `INPUT_KEY_SERVICE=1`, so `enabled_accessibility_services` is
     `com.gathin.tvhome/.HomeKeyService:com.gathin.tvhome/.InputKeyService`). On this unit `HomeKeyService` alone
     never turned on Android's key filter (`dumpsys input` kept `InputFilterEnabled: false`); adding
     `InputKeyService` did. The killer leaves the launcher alone and there are no prompts. The cost is the
     known one: held volume steps once per press (`volume_pauses_filter` gets a ramp back after a tap).

   **Choose the key helper.** That was the owner's decision on this unit: held volume steps instead of ramping, in
   exchange for every button working with no Allow prompts after HDMI use or a restart. Retire the add-on when you
   switch (its accessibility service off, the app disabled with `pm disable-user`, the `log.tag.WindowManager` change
   and its battery exemption undone). Its `keys.txt` can stay, in case you go back. Don't run
   both: they would both answer the same press.
4. **This unit's buttons** differ a little from the 65U88QG: the Live TV button logged keycode 297 here, and the
   mapping was 297 to HDMI 3 (`input:com.vt.source.external/.hdmi.HdmiTvInputService/HW4`, a PS5), 172 to the Live
   TV app, 190 to YouTube, 1503, 1562 and 1593 to Crunchyroll, Hulu and Max, the gear (83) to the launcher's quick
   settings panel, and Apps (284) to Home. The gear (83, `KEYCODE_NOTIFICATION`) works on Home only: inside an app
   `PhoneWindowManager` takes it before the accessibility filter sees it, with any helper. The theme's `config.json` keys:

   ```json
   "key_filter": true,
   "settings_key_panel": true,
   "settings_key_keycodes": [83],
   "app_keys": [
     "297:input:com.vt.source.external/.hdmi.HdmiTvInputService/HW4",
     "172:com.vt.tv.tvcenter",
     "190:com.google.android.youtube.tv",
     "1503:com.crunchyroll.crunchyroid",
     "1562:com.hulu.livingroomplus",
     "1593:com.wbd.stream",
     "83:com.gathin.tvhome/.QuickSettingsActivity",
     "284:home"
   ]
   ```

   Read your own keycodes with `logcat -s WindowManager:D` while pressing each button; injected keys don't count.

Also learned on this unit:

- **No PS button from the TV remote.** Sony's remote sends it over Bluetooth, and the only CEC Root Menu the TV
  sends comes from Home, which Android keeps. Use the controller, the PS App, Sony's Media Remote or a universal
  remote that pairs with the console.
- **No root.** There is no public method for this board, and the risks (a brick, Widevine dropping to L3, AirPlay
  and Cast breaking) outweigh what it would fix.
- **A theme push resets settings changed on the TV.** Put them in the theme's `config.json`.
- **Don't turn Bluetooth off**: the remote is Bluetooth, and a toggle app cannot switch it back on under Android 14.
- **With a soundbar on ARC** (absolute volume), Google TV's volume bar shows no number.
- **A "frozen" remote was its Bluetooth link dropping.** Reseating the batteries brought it back.
