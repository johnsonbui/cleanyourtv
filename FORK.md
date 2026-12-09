# This fork: a remote you can redraw, Recents and a quick panel you can reorder

A fork of [Gathin23/cleanyourtv](https://github.com/Gathin23/cleanyourtv) built on and for a Hisense 65U7SG
(`ro.vt.product.model` 65U75SUA, device `wutaishan`, Google TV / Android 14, build `UKN6.251123.001.049`). The
debloat lists, tools and docs are the original's; only `launcher/` differs, plus this page. How the TV itself was
set up is in [`examples/hisense-u7-wutaishan`](examples/hisense-u7-wutaishan/README.md), which is in the original
too.

Everything here is off until a theme's `config.json` turns it on, and nothing here uses the network: the
manifest asks for no permission the original does not. The one manifest change besides the new screen is that the
quick panel can be opened by another app signed with the same key (a signature permission).

![The Remote buttons screen on a Hisense 65U7SG](docs/fork/remote-buttons.jpg)

## Remote buttons, on the TV

`"remote_buttons_screen": true` adds a **Remote buttons** row to the quick panel. It opens a drawing of the
remote.

- **OK on a button** picks what a press and a hold do: any installed app, a TV input, the quick panel, or one of
  the `app_keys` action words. Changes work at once, with ADB closed.
- **A button whose key is not known** shows "Not learned". Choose it, press the real button once, and it is
  learned. **Teach a button** does the same for a button the drawing does not have.
- **Any button can be moved**, so the drawing can be made to match the remote in your hand.
- Choices are kept in the launcher's own files on top of the theme's `app_keys`, so a theme push does not erase
  them.
- The D-pad, OK, Back, Home, volume, Power and Mic stay locked, so the remote can always get out.

It needs the launcher's two key helpers, as `app_keys` does in the original.

### Your own remote from a photo

This is a 90% answer, not a finished one. The drawing is two small pieces of text in
[`RemoteButtonsActivity.java`](launcher/app/src/main/java/com/gathin/tvhome/RemoteButtonsActivity.java):

- a table of buttons, one line each: an id, what is printed on the button, its name, its key code if known, whether
  it is locked, its shape (normal, tall, or the D-pad ring) and whether it is light or dark;
- a layout line, top to bottom: rows split by `;`, buttons in a row by `,`, and `+` for two buttons stacked in one
  place, at most four across. The U7SG's is
  `power,input;netflix,youtube,prime;disney,kid,star;profile,mic,settings;dpad;back,home,livetv;vol,freetv,chup+chdown;menu,num,mute`.

Take a photo of your remote, give it to the coding agent you already use with this repo, and ask it to rewrite
that table and that line to match, leaving every key code empty. Build and install as usual. On the TV, each
button then says "Not learned"; press each one once and it is yours. The photo gives the agent the look and the
order; the TV supplies the key codes, which no photo can.

What is missing for the last 10%: the table lives in code, so a new remote means a rebuild. It should be a theme
key.

## More action words for `app_keys`

`play_pause`, `play`, `pause`, `stop`, `next`, `previous`, `fast_forward` and `rewind` go to whatever is playing;
`volume_up` and `volume_down` move the volume one step, with the TV's volume bar. `recent_menu` opens the menu
below.

## Recents

`"recent_items": 2` shows the last apps and inputs as pills left of Inputs on Home, and `recent_menu` (a button, or
a Recents row in the quick panel) draws the same list over whatever is on screen. A console on HDMI 3 is one press
away from YouTube. The key helper notes what comes to the front; nothing is polled.

## The quick panel

- **Get more apps** opens the Play Store, and **Hide apps** lists every app Home can show as Shown or Hidden.
- **Rows can be reordered on the TV**: hold OK on a row, move it with Up and Down, OK to drop it. Rows moved below
  **More** fold away under it.
- The panel, the Inputs menu and the Recents menu share one dark card. No blur.

## Video wallpapers

`.mp4` and `.webm` clips in the theme's `wallpapers/` folder play muted behind Home through the TV's hardware
decoder, and the player is released the moment Home is hidden. Bring your own clips from any source you have the
right to use; details are in [`themes/README.md`](themes/README.md). Launcher settings gains rows for the
wallpaper and for a few theme keys.

The original says no video backgrounds, which is one reason this is a fork.

## Tried and switched off

A volume number in a corner (`volume_badge`) for a soundbar on ARC, where Google TV's own bar shows no number. It
trailed the press too far to be useful. The switch is still in the build, off.

## Build

As the original: `TV_HOST=<ip> launcher/build-and-install.sh`, or `tools/docker-build.sh launcher`. Build it from
source rather than taking an APK from anyone.
