# v0.2.143 — why Firefox killed the desktop, the green-then-black start, and a capture map that never opened

Field report (6 Dec 2026): opening Firefox still crashes the desktop after the
v0.2.142 hardening; the first desktop open shows the desktop in green shades,
then black, then the real desktop.

## 1. Firefox: the killer was Android, not memory

v0.2.142 blamed the low-memory killer. That cannot produce the symptom: `lmkd`
kills **registered app processes** (and their whole cgroup), never one child
process while the app keeps running. What does kill single children is the
**phantom process killer** Android 12 (API 31) added:

* more than **32** child processes **across all apps combined** → Android
  SIGKILLs the excess;
* the foreground app is **not** exempt;
* within one app, the **oldest** children die first
  (`PhantomProcessList.trimPhantomProcessesIfNecessary`, documented by
  agnostic-apollo in *Phantom, Cached And Empty Processes*).

Under proot every Linux process is such a child. A Terminal tab (host shell,
proot, guest `script`, bash), the desktop's proot tracer, Xvfb, EmuX's guest
helper loops and a full Xfce session (session manager, xfwm4, panel + plugin
wrappers, xfdesktop, xfsettingsd, xfconfd, dbus, Thunar daemon, notifyd, power
manager, polkit agent, at-spi bus...) already sit around the limit. Firefox adds
8–12 processes (parent, several content processes, per-site Fission processes,
a pre-launched spare, privileged-about, socket, fork server, RDD, utility, crash
reporter). Android then kills the **oldest**: the Terminal session and the
desktop's proot tracer + Xvfb. Every time.

### What changed

| | |
|---|---|
| `core/PhantomProcs.kt` | Detects the limit (Android 12L+: `settings_enable_monitor_phantom_procs`; Android 12 cannot be read by an app), counts EmuX's Linux processes, knows the fix per Android version, applies it with root. |
| Settings → **Android child-process limit** | Live status; one-time fix: *Developer options → Disable child process restrictions* (Android 14+) or the adb command (copied with one tap); **Apply with root** when `su` exists. Both settings tiers. |
| `DesktopService` | Logs the status at every desktop start; when a desktop dies after frames with the limit on, a toast + history line name the cause and the fix. |
| `emux-firefox-light` | Firefox cut to ~3 processes: `dom.ipc.processCount` 1, Fission off, no pre-launched process, privileged pages share the content process, no socket process, no fork server; content sandbox level 0; software WebRender. Written as **install-wide default prefs** (`<firefox>/defaults/pref/emux-proot.js`) so the *first* launch — before any profile exists for `user.js` — is already light, and as `user.js` for existing profiles (v0.2.142 files are upgraded). |
| `emux-x11` | The Firefox sandbox switches (`MOZ_DISABLE_{CONTENT,GMP,RDD,SOCKET_PROCESS,UTILITY}_SANDBOX`, `MOZ_CRASHREPORTER_DISABLE`) are exported **session-wide** and in `/etc/profile.d/emux-display.sh`. Before, only `emux-browser` set one of them, so Xfce's own *Web Browser* button (`exo-open` → plain `firefox`) and `xdg-open` launched a sandboxed Firefox proot cannot host. |
| `emux-x11` | Full sessions get useless autostarts disabled (power manager, screen lockers, network/bluetooth/printer applets, at-spi bus, update notifiers, the snap agent, indexers, polkit agents) — XDG `Hidden=true` overrides marked `X-EmuX-Pruned`; a user's own file is never touched. Opt out/undo: `touch ~/.config/emux/keep-session-autostart`. |
| `DesktopService` | **Every** respawned X session gets a death watcher. Only the first session ever had one, so after one Firefox kill + respawn, the next kill respawned nothing and the desktop stayed dead. A death after `stop()` is no longer reported as a crash (it used to end in ERROR and dump a postmortem into the Terminal on every *Restart desktop*). |

The real fix is still the one-time setting: an app cannot lift Android's limit
itself.

## 2. Green, then black, then the desktop

The mailbox reader paints a session's first frames from Xvfb's `-fbdir` file,
before native capture connects. It chose the bitmap format from `pxB`, the
**native** pipeline's bytes per pixel — still the default 2 on the first desktop
open of a process. So a 24-bit desktop was drawn into an `RGB_565` bitmap: dark
greys quantise unevenly (6 bits of green against 5 of red/blue), the green cast.
When native connected at depth 24, `ensureBitmap(…, true)` replaced the bitmap
with a brand-new, blank `ARGB_8888` one — the black screen — and the first
sweep repainted it band by band over the proot socket.

Now the source's own depth picks the format, 32-bpp LSB dumps take the same
band-differ path (and mirror layout) native uses, a same-size true-color bitmap
is never downgraded to 565, and native's first sweep diffs clean against what is
already on screen. A new session also starts from a blank bitmap instead of the
previous session's photograph (black first frames diff clean against the zeroed
mirror and were never uploaded).

## 3. The -fbdir zero-copy map never opened

v0.2.106 maps Xvfb's framebuffer file so damage bands are a memcpy instead of a
GetImage round trip through proot. `openFbMap` failed on every device:

1. the header parse validated the pixel extent against the 64 KB slice it was
   given, not the file — a screen file is megabytes;
2. it required `hd.le`, the **header** byte order. Xvfb writes a big-endian
   header on little-endian hosts (`vfbWriteXWDFileHeader` swaps it); the pixels'
   order is the separate `byte_order` field (LSBFirst = 0).

Measured against real Xvfb files (640×360×24, 641×360×16, 1080×2400×24): the old
check fails all three, the new one maps all three. The same `hd.le` mistake had
disabled the mailbox reader's fast path (every mailbox frame was copied and
fully decoded at ~7 Hz). GetImage and the mapped bytes agree byte for byte,
pad byte included, so the healer's cross-check stays meaningful.

## 4. Smaller fixes

* `stop()` hands its sessions to the teardown coroutine as locals and cancels
  the capture loops, so a stop-then-start restart cannot have its new session
  stopped by the old teardown.
* Desktop coroutines get a `CoroutineExceptionHandler`: an unexpected throw is
  logged instead of killing the whole app (terminal sessions included).
* `X11Client` reports a connection closed under a reader/writer as an
  `IOException`, not a `KotlinNullPointerException` that escaped every catch.
* `diffUpload` resolves frame, mirror and scratch buffer under the frame lock
  (the mailbox reader and native loop paint concurrently at startup).
* XWD decode: correct channel offsets for 24-bpp and MSB-first 32-bpp dumps
  (24-bpp used to index byte −1).
* The synthetic cursor reuses its two `Paint`s instead of allocating them on
  every frame.

`ENV_VERSION` 111 → 112 re-seeds `emux-x11`.
