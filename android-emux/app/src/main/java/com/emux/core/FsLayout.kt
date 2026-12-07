package com.emux.core

import android.content.Context
import java.io.File

/**
 * Canonical filesystem layout, Termux-style: everything lives under the app's
 * private data dir (no permissions needed) and is bind-exposed to $HOME/shared.
 *
 * /data/data/com.emux/
 *   files/usr        -> bootstrap binary root (read-only-ish, patched shebangs)
 *   files/distros/<id> -> installed Linux distribution trees (chroot/proot
 *                         targets; v0.1.47 multi-distro: alpine/debian/ubuntu
 *                         can COEXIST; the ACTIVE one is the Settings choice)
 *   files/linuxroot  -> LEGACY single-distro tree (v0.1.46 and older); migrated
 *                         to files/distros/alpine on first access
 *   files/home       -> $HOME for sessions
 *   cache/tmp        -> $TMPDIR (cleared by OS on demand = friendly to storage)
 */
object FsLayout {
    // vc225 (ENV_VERSION 101 -> 102): DISTRO-LAUNCHER re-seed - emux-x11 overrides distro
    // Mozilla browser .desktop files (their Exec lacks MOZ_DISABLE_CONTENT_SANDBOX=1, so
    // "Firefox Web Browser" crashes under proot while the emux-browser wrapper entry works)
    // with same-ID local copies exec'ing the wrapper, and sets the xdg default browser
    // (text/html, x-scheme-handler/http, https) to it so HTML files open the working one.
    // vc238 (ENV_VERSION 106 -> 107): EXPLICIT-PICK + XTERM-SHELL re-seed -
    // start_wm no longer silently swaps an explicit Settings Desktop pick for
    // openbox (it errors and stamps missing:<wm> for the pane), and the
    // WM-less fallback xterm prefers /bin/bash (dash printed the profile PS1
    // escape sequences literally - field screenshots 19 Nov 2026).
    // vc239 (ENV_VERSION 107 -> 108): XFCE-DEDUP re-seed - the governor WM
    // watchdog now checks the real session process (wm_running: startxfce4
    // -> xfce4-session) instead of the wrapper name, so it stops relaunching
    // a full xfce session every 5 s tick, and kill_dup_xfce_sessions() in
    // start_furniture / the governor tick reaps the duplicate trees the
    // pre-fix governor left (keeps the oldest live session); the visibility
    // has-scan counts a live full session as a visible desktop.
    // vc240 (ENV_VERSION 108 -> 109): WINSIZE re-seed - emux-winsize sets a
    // sane guest PATH first (the inherited host-style sessionEnv PATH left
    // tty/awk/stty unresolvable, so the watcher exited silently on every
    // session start and the PTY stayed 0 0) and retries TTY resolution
    // instead of exiting; emux-init.sh resolves the pts by absolute path
    // and applies /tmp/emuxsize at shell start, so a shell with a
    // missing/dead watcher still gets real geometry from the first prompt.
    // vc241 (ENV_VERSION 109 -> 110): RESPAWN-DEDUP re-seed - the
    // DesktopService respawn rotates EMUX_DESKTOP_ID before the sweep so
    // killDesktopGuests() reaps the old xfce tree; kill_dup keeps the
    // session on the LIVE display and kills a lone dead-display one;
    // the start_wm guard is wm_running-only (no marker requirement);
    // the governor guards past 20 min; apply_scale merges dark xterm
    // colours (per-server marker) and the forced-terminal sites skip
    // full sessions and use a geometry that clears the top panel.
    // vc242 (ENV_VERSION 110 -> 111): FIREFOX-HARDENING re-seed -
    // emux-x11 seeds ~/.local/bin/emux-firefox-light, which writes a
    // low-memory user.js (2 content processes, no crash session
    // restore, tab unload on low memory) into every Firefox profile
    // at seed time and at browser launch, so opening Firefox no longer
    // spikes memory hard enough for the Android low-memory killer to
    // take out Xvfb; kill_dup_xfce_sessions() also reaps orphaned
    // xfconfd/dbus-daemon processes whose display has no live session.
    // vc243 (ENV_VERSION 111 -> 112): FIREFOX-PROCESS-DIET re-seed -
    // emux-x11 exports the Firefox sandbox switches session-wide (every
    // launch path, not only emux-browser), emux-firefox-light writes
    // install-wide default prefs (first run included) plus user.js that
    // cut Firefox to ~3 processes, and full sessions get their useless
    // autostarts disabled - all to stay under Android 12+'s 32-process
    // phantom-process limit, which is what killed the desktop.
    const val ENV_VERSION = 112  // v0.2.143: FIREFOX-PROCESS-DIET re-seed (see above)  // v0.2.142: FIREFOX-HARDENING re-seed - emux-x11 seeds ~/.local/bin/emux-firefox-light, which writes a low-memory user.js (dom.ipc.processCount=2, dom.ipc.processCount.webIsolated=1, browser.sessionstore.resume_from_crash=false, browser.tabs.unloadOnLowMemory=true) into every Firefox profile at seed time and at browser launch, so opening Firefox no longer spikes memory hard enough for the Android low-memory killer to take out Xvfb; kill_dup_xfce_sessions() reaps orphaned xfconfd/dbus-daemon processes whose display has no live session (a stale settings daemon / session bus no longer survives a respawn and fights the new session over xfconf)  // v0.2.141: RESPAWN-DEDUP re-seed - the DesktopService respawn rotates EMUX_DESKTOP_ID before the killDesktopGuests() sweep so pass 1 reaps the old xfce tree (reusing the same id left a second session beside the dead one after a Firefox crash); kill_dup_xfce_sessions() keeps the session on the LIVE display (from /proc/PID/environ) and kills a lone dead-display one, the start_wm guard is wm_running-only, the governor guards past 20 min, and apply_scale merges dark xterm colours with a per-server marker while the forced-terminal sites skip full sessions and use a geometry that clears the top panel  // v0.2.140: WINSIZE re-seed - emux-winsize sets a sane guest PATH first (the inherited host-style sessionEnv PATH left tty/awk/stty unresolvable, so the watcher exited silently on every session start and the PTY stayed 0x0) and retries TTY resolution instead of exiting; emux-init.sh resolves the pts by absolute path and applies /tmp/emuxsize at shell start, so a shell with a missing/dead watcher still gets real geometry  // v0.2.139: XFCE-DEDUP re-seed - governor watchdog + start_wm guard check the real session process (wm_running maps startxfce4 -> xfce4-session) instead of the wrapper name, kill_dup_xfce_sessions() keeps the oldest live xfce4-session and reaps the duplicate trees + their orphaned panel/desktop/settings daemons, and the visibility has-scan counts a live full session as a visible desktop; DesktopService killDesktopGuests() gains the xfce names so the app close can reap them  // v0.2.137: XTERM-CLIPBOARD re-seed - plain Ctrl+C copies (CLIPBOARD selection -> Android clipboard), Ctrl+V pastes, right-click opens the xterm VT Options menu instead of pasting at once; trade-off: Ctrl+C with no selection no longer sends SIGINT (use Ctrl+D or `q`)  // v0.2.136: OPENBOX-FONT re-seed - rc.xml fonts back to a FIXED 10pt (the "10 x EMUX_SCALE" titlebar/root-menu text rendered huge at 96 DPI on the raw Retina screen; field screenshot: pcmanfm titlebar + desktop right-click menu)  // v0.2.135: FILE-DROP re-seed - FsLayout.shared() (files/shared) is exported as EMUX_SHARED and bind-mounted at /root/shared in every proot session (emux-init.sh + emux-x11 host-mode re-exec); the new ShareReceiverActivity accepts ACTION_SEND / ACTION_SEND_MULTIPLE / ACTION_VIEW from the Android share sheet and writes into files/shared/inbox, so anything shared from another Android app appears at ~/shared inside the Linux env  // v0.2.134: RETINA re-seed - rail panel_size length/thickness fix, key-triggered root menu (pcmanfm forwards halved coords at GDK_SCALE=2), Openbox + tint2 fonts x EMUX_SCALE  // v0.2.122: OBCONF re-seed - the WM is openbox, so the titlebar button layout and window behaviour are configured with obconf, not the MATE capplets (their Appearance edits marco, which never runs - field: changing the window buttons did nothing and window settings would not open). obconf installs with the other extras and a Window Manager entry is pinned in the Settings submenu and the openbox right-click menu; the MATE Appearance entry is relabelled Appearance (themes)  // v0.2.120: BROWSER-WRAPPER re-seed - emux-x11 seeds ~/.local/bin/emux-browser, a wrapper that resolves the best browser at CLICK time (/opt/firefox tarball first, then firefox-esr/chromium), and every seeded launcher (dock icon, desktop icon, right-click menu) execs the wrapper instead of a binary baked in at the last desktop restart  // v0.2.118: FIREFOX-UPGRADE re-seed - emux-x11 detects the official Mozilla ARM64 tarball at /opt/firefox FIRST in the browser scan, re-seeds the openbox right-click menu when the browser binary changes (was left pointing at an apt-removed firefox-esr), and ships the emux-firefox-upgrade helper  // v0.2.117: SETTINGS-MENU + CLIPBOARD-RESYNC re-seed - emux-x11 pins a Settings submenu (prepend.csv) at the top of the jgmenu start menu so the MATE settings are always visible, and the clipboard bridge gains foreground resync pulls  // v0.2.116: CENTRED-DOCK-RESTORE re-seed - the v0.2.115 full-width mate-panel bar is retired ("mate center bar" meant the CENTRED EmuX dock, not MATE's panel); the v0.2.114 centred auto-hiding dock is the taskbar again, plus a Settings launcher (mate-control-center) on the dock beside the jgmenu start menu - the "settings menu from mate" the user missed; mate-panel layout seeding removed  // v0.2.115: MATE-PANEL-TASKBAR re-seed - the real mate-panel returns as the MATE taskbar (full-width always-visible bottom bar: menu bar, show-desktop, window list, notification area, clock; emux.layout adopted once via marker, auto-hide off - field: the old hide/show was "floppy"); start_panels launches + verifies it and falls back to the seeded tint2 taskbar when mate-panel or its window-list applets are missing or it dies twice in a session; the tint2 taskbar config is now the full-width always-visible bar (autohide off, strut follow_size: the bar spans the whole edge so maximized windows end at its top - no wallpaper band)  // v0.2.114: SLIM-LEFT-RAIL re-seed - emux-x11 seeds a THIRD tint2 panel (emux-rail.tint2rc: 40px vertical, left edge, clock + one switcher section per desktop, autohide with a 2px reveal strip, no strut) launched beside the auto-hiding dock; the tint2 stamp v114 reclaims a tint2rc replaced by user themes (backed up as .emux-bak/.pre-rice) so the taskbar + start menu return  // v0.2.113: DOCK + CLIPBOARD re-seed - single centred tint2 dock with tray+clock (autohide=1, show 0 s), one-session tint2 fallback + automatic keep-marker undo, emux-clipd retired (app owns X selections), xterm selectToClipboard off  // v0.2.112: PERF re-seed - running0/running_any via one ps+awk (was ~6 traced execs per process per call), seed only on installed-set change, builtin pidfile checks, daily/nice background apt, census opt-in, Xvfb -nocursor, lighter clipd  // v0.2.111: CLIPBOARD + XTERM + DOCK-TIMING re-seed - emux-clipd bridge (xclip) started with every desktop, xterm Xft font/select-to-clipboard/Ctrl+Shift+C/V/right-click paste via xrdb, tint2 intellihide 1.5 s hide / 0.3 s show / 2xS px reveal strip  // v0.2.110: DYNAMIC-DOCK re-seed - the centred dock and the tray pill are flush with the bottom edge and intellihide (tint2 autohide=2): the dock's 4 px float margin and its strut reserved a wallpaper band at the bottom of every maximized window (field: "the taskbar leaves this bar of the background"); the strut is gone so windows run to the true screen edge, the bars slide away when a window overlaps them and pop back when the pointer touches the bottom edge  // v0.2.109: taskbar re-seed - floating tray pill instead of the full-width bar, opaque dock with a bottom strut  // v0.2.108: CENTRED-TASKBAR + HIDPI re-seed - tint2 dock (start/pinned/windows, centred) + tray bar, jgmenu start menu, MATE without mate-panel, EMUX_SCALE (Xft.dpi/GDK_SCALE/window-scaling-factor), pidfile-tracked panels  // v0.2.107: MATE-UNDER-PROOT re-seed - idempotent start_wm (no second mate-session tree), MATE with openbox as WM, caja out of the required components (crash loop on /proc/self/mountinfo), msd draws the background  // v0.2.106: MATE-ON-XVFB re-seed - emux-x11 starts full sessions with NO_AT_BRIDGE=1 + XDG_RUNTIME_DIR (GTK apps stalled ~25 s each on the missing at-spi bus) and tunes MATE (marco compositor, screensaver/lock off)  // v0.2.105: LINK2SYMLINK re-seed - emux-init.sh and emux-x11 launch proot with --link2symlink so dpkg can install packages that ship hardlinks (perl-base, which aborted the MATE install)  // v0.2.104: TERMINAL-DISPLAY-HINT re-seed - emux-x11 publishes the display the desktop actually serves (post-rotation, unix-socket-or-TCP form) to /etc/profile.d/emux-display.sh so Terminal-tab login shells export the LIVE DISPLAY; the app-side DISPLAY=:0 default was unreachable on a rotated tcp-only display (field vc203: every X diagnostic from the Terminal tab died with Can't-open-display-(null))  // v0.2.103: LADDER-DEMOTION + SESSION-DEATH-LOG re-seed - the button ladder's stage 2+ no longer swaps the window manager (it killed a HEALTHY openbox over the known probe false-DEAD artifact and left a WM-less, 40 MB/s repaint-flooded desktop), and a session WM that dies at launch now has its stderr preserved in /tmp/wm_session.log before the openbox fallback truncates wm.log  // v0.2.102: X11-SESSION + LIGHT-DESKTOP re-seed - emux-x11 exports XDG_SESSION_TYPE=x11 before launching an installed session (GNOME/mutter default to Wayland and died instantly on the Xvfb - the vc201 field fallback) and its session pattern lists grow mate-session/startlxqt/lxsession so MATE, LXQt and LXDE are detected, launched and furniture-skipped too; the scroll fix itself is host-side (DesktopView routing mask)  // v0.2.101: INSTALLED-DESKTOP re-seed - emux-x11 launches an installed full session (gnome-session / startxfce4) with its own dbus session (no systemd under proot), skips the seeded tint2/pcmanfm furniture when a session owns the desktop, falls back to openbox if the session dies within 1 s, and the button ladder never replaces a running session; DesktopService picks gnome-session > startxfce4 > openbox by what exists in the active rootfs  // v0.2.94: browser-icon re-seed - emux-x11's seeded browser launcher (desktop icon + tint2 taskbar + openbox menu) scanned only firefox/chromium/etc: an ESR-only rootfs (Debian ships firefox-esr natively; Ubuntu noble gets it from the Mozilla Team PPA) seeded NO browser icon at all, and on Ubuntu the plain `firefox` deb is a snap-transition stub that can never start inside proot, so the icon silently did nothing. firefox-esr is now scanned FIRST, the launcher is named after the browser that actually runs (Firefox ESR + its real icon), and every seeded launch path runs via env MOZ_DISABLE_CONTENT_SANDBOX=1 - proot cannot host Firefox's seccomp/user-namespace sandbox, so without it Firefox dies right after launch  // v0.2.90: stray-Xvfb + stale-input-server fix re-seed - emux-x11 retire_own_xvfb keep-checks (fresh unix socket / tcp answers) preserved every FAILED ladder attempt that still listened, leaking live Xvfbs that the next session input control plane then connected to (green badge, proof ok, taps injected into a bare-root zombie while the real desktop streamed from another display); a ladder-abandoned attempt is now killed unconditionally, and the app guards the input plane by server identity (setup-reply resource-id-base) against the capture plane at reconnect and every 5s  // v0.2.89: WM-less-desktop self-heal - the governor checked only furniture binaries (tint2/pcmanfm/xdotool/picom) and tried apt once, so a fresh Ubuntu rootfs whose first big install died partway ran with NO window manager: windows had no min/max/close/resize decorations, tint2 listed no tasks and no terminal launcher (no EWMH _NET_CLIENT_LIST without a WM); the governor now also checks/installs openbox/xterm/x11-apps (3 apt attempts) and relaunches the WM whenever none runs; the desktop helper key bar/keys toggle and the terminal extra-keys row are removed (host-side, ENV-independent)  // v0.2.88: furniture-detection re-seed - emux-x11's running()/watchdog has= scans matched SUBSTRINGS of whole cmdlines: the launcher's own argv (emux-x11 openbox ...) proved openbox always-running (visibility-client relaunch dead code since v0.2.45) and the governor/REST apt-get install ... tint2 pcmanfm ... argv made start_furniture skip furniture in the exact first-boot window (v0.2.87 field: desktop up, NO taskbar); furniture/watchdog checks are now argv[0]/argv[1]-exact (running0), and tint2's launch is verified with a strike counter (2 strikes = fall back to the distro default tint2rc via the keep-tint2rc opt-out)  // v0.2.85: mouse/trackpad re-seed - emux-x11 gains the per-file rice opt-out markers (~/.config/emux/keep-tint2rc | keep-autostart | keep-pcmanfm stop the version-stamped regeneration of exactly those user configs; launchers/Welcome/theme/rc.xml still seed)  // v0.2.84: FBDIR re-seed - emux-x11 now launches Xvfb with `-fbdir /tmp/emux_fbdir` (detected, omitted when unsupported), so the server itself keeps its framebuffer in an XWD-format mmap file the app reads straight off the shared rootfs: the fallback capture path loses its per-frame xwd|xwdtopnm|pnmtoplainpnm text chain, its socket push and its file copy in one move  // v0.2.78: THE CLICK-SWALLOW FIX re-seed - emux-x11 now writes a VERSION-STAMPED openbox rc.xml on every launch (it used to be "only if absent", so a stale file survived every app update and kept binding Frame/Client/Desktop, the three contexts Openbox turns into XGrabButton), audits whichever rc.xml Openbox actually reads, retires its own unverified Xvfb instead of leaving strays on :0, and runs the button-delivery escalation ladder (rc.xml rewrite -> reconfigure -> WM switch)  // v0.2.75: emux-fbmail filesystem-mailbox capture helper re-seed  // v0.2.67: emux-capture no longer falls back to :0 (split-brain stream), publishes /tmp/emux_cap_display; control plane recycles on dead socket / plane split (keepalive QueryPointer); agent pidfile + governor relaunch  // v0.2.66: Alpine apk add aborted on nonexistent 'wmctrl' (no desktop furniture at all on the default distro), +xdotool on Alpine/Arch/Fedora, libfm single_click seed  // v0.2.61: `emux-x11 doctor` read-only field report + verify_desktop now samples the actual root pixels (a running pcmanfm can still paint black)  // v0.2.60: THE DESKTOP WAS STILL BLACK - pcmanfm rice never written on a fresh install (no mkdir), wallpaper_mode=6 unparseable, per-screen desktop-items-0.conf overriding it with #000000; autostart chains a user's own file  // v0.2.59: Openbox --startup autostart, painted root, FIFO agent T/N text protocol, opt-in picom re-seed  // v0.2.56: apt-lists update in governor/REST re-seed  // v0.2.55: agent display-follow re-seed  // v0.2.54: plasma-ish rice + xdotool governor re-seed  // v0.2.53: FIFO input agent re-seed  // v0.2.52: live display following re-seed  // v0.2.51: rice + XTEST fix re-seed  // v0.2.50: lock cleanup + governor re-seed  // v0.2.46: REST logging re-seed  // v0.2.45: full visual desktop (seeded tint2 panel, Openbox menu, desktop icons, furniture on all distros) re-seed  // v0.2.43: unconditional visibility launch re-seed  // v0.2.39: furniture bring-up re-seed  // v0.2.38: immediate WM + visibility watchdog re-seed  // v0.2.37: desktop furniture + autostart re-seed  // v0.2.36: SIGHUP-proof launches re-seed  // v0.2.35: immediate visibility client re-seed  // v0.2.34: half-configured gate + visibility chain re-seed  // v0.2.32: session-scoped WM/xterm markers re-seed  // v0.2.29: verify_x freshness/quiet + unix-first re-seed  // v0.2.28: stale-X0 freshness gate + connect probe re-seed  // v0.2.25: damage-driven capture pacing re-seed  // v0.2.23: fixed aarch64 emux-rgb565 (_start argv bug) re-seed  // v0.2.20: watcher rotation-follow + complete self-heal re-seed  // v0.2.18: verify_x instrumentation + self-heal re-seed  // v0.2.16: verify_x handshake gating re-seed  // v0.2.15: perl encoder fallback + verbose conv probe re-seed  // v0.2.14: per-connection header + xterm re-seed  // v0.2.13: adopt-don't-fight ladder re-seed  // v0.2.12: conv selftest + loud stages re-seed  // v0.2.11: killer-subshell bounds instead of timeout(1) re-seed  // v0.2.10: MIT-SHM off + stage-wise grab re-seed  // v0.2.9: ladder death-check + capture timeout/per-frame push re-seed  // v0.2.8: age-filtered kill_stale_x re-seed  // v0.2.6: socket-occupation rotation + display marker re-seed  // v0.2.5: display rotation + capture session-display preflight re-seed  // v0.2.4: Xvfb unix-socket ladder + capture DISPLAY preflight re-seed  // v0.1.63: selfcheck + LD_PRELOAD belt  // v0.1.62: split cascade + xvfb watchdog re-seed  // v0.1.61: settle-pass helpers + control-plane retry re-seed  // v0.1.60: capture-chain + package-name fixes re-seed  // v0.1.59: longer guest waits re-seed  // v0.1.58: apt-collision-proof cascade re-seed  // v0.1.57: capture-toolchain cascade + repair-aware emux-capture re-seed  // v0.1.55: probe tr fix + gap-healing re-seed  // v0.1.54: terminal scrollback + desktop lifecycle fixes re-seed helpers  // v0.1.53: emux-apt-repair helper + link()->linkat() preload shim re-seed  // v0.1.47: multi-distro layout (files/distros/<id>, marker carries distro id) — bump re-seeds helpers; existing rootfs is MIGRATED, never re-downloaded  // v0.1.39: winsize watcher + Xvfb shm fallback re-seed  // v0.1.37: guest-PTY emux-init re-seed  // v0.1.36: emux-init PROOT_LOADER re-seed  // v0.1.34: emux-init.sh proot TMPDIR bind re-seed  // v0.1.28: fixed hasCompleteRootfs (was always false → re-download loop), proot native-bridge seeding, apk-installed shell/desktop components; re-seed is now CHEAP (marker re-stamp, no re-download)

    fun root(ctx: Context): File = rootOrFallback(ctx)
    fun usr(ctx: Context): File = File(root(ctx), "usr")

    /**
     * v0.1.47 MULTI-DISTRO: installed distros live in files/distros/<id>/.
     * The legacy single tree files/linuxroot is moved to files/distros/alpine
     * ONCE (cheap same-filesystem rename; guarded, idempotent, process-wide)
     * so a v0.1.46 install is preserved across the upgrade WITHOUT any
     * re-download. If the rename ever fails (in-use fd weirdness on an OEM
     * ROM), linuxRoot() below falls back to the legacy path while the active
     * distro is alpine — the tree is never orphaned.
     */
    fun distrosDir(ctx: Context): File = File(root(ctx), "distros").apply { runCatching { mkdirs() } }

    /** The distro id the user selected in Settings (default: alpine). */
    fun activeDistroId(ctx: Context): String =
        runCatching { DistroCatalog.requested(ctx).id }.getOrDefault(DistroCatalog.DEFAULT_ID)

    @Volatile private var legacyMigrated = false
    private fun migrateLegacyRootfs(ctx: Context) {
        if (legacyMigrated) return
        synchronized(this) {
            if (legacyMigrated) return
            runCatching {
                val legacy = File(root(ctx), "linuxroot")
                val alpine = File(distrosDir(ctx), "alpine")
                if (legacy.isDirectory && !alpine.exists()) {
                    alpine.parentFile?.mkdirs()
                    val ok = legacy.renameTo(alpine)
                    com.emux.EmuXLog.i(
                        if (ok) "migrated legacy linuxroot -> distros/alpine"
                        else "legacy linuxroot rename FAILED (falling back in-place)")
                }
            }
            legacyMigrated = true
        }
    }

    /**
     * The ACTIVE distro's rootfs (proot/chroot target). Every session,
     * desktop and bootstrap call site resolves through here, so switching the
     * Settings distro switches the whole environment. The returned directory
     * may not exist yet (fresh install of a newly selected distro) —
     * BootstrapManager creates it; emux-init.sh falls back to ANY installed
     * distro so the terminal never dies on a pending switch.
     */
    fun linuxRoot(ctx: Context): File {
        migrateLegacyRootfs(ctx)
        val d = File(distrosDir(ctx), activeDistroId(ctx))
        if (!d.isDirectory && activeDistroId(ctx) == "alpine") {
            val legacy = File(root(ctx), "linuxroot")
            if (legacy.isDirectory) return legacy   // rename failed earlier — keep working
        }
        return d
    }

    fun home(ctx: Context): File = File(root(ctx), "home").apply { mkdirs() }

    /**
     * v0.2.135 ANDROID->LINUX FILE DROP: the host-side drop box. The Android
     * share sheet (ShareReceiverActivity) writes every shared file here, and
     * emux-init.sh / emux-x11 bind-mount this directory into every proot
     * session at /root/shared - so a file shared from any Android app appears
     * at ~/shared inside the Linux environment. App-private storage: no
     * storage permission needed to write here, and the guest sees it through
     * proot's bind without any chown dance.
     */
    fun shared(ctx: Context): File = File(root(ctx), "shared").apply { mkdirs() }


    /**
     * v0.1.27 PERSISTENCE FIX #1: Context.getFilesDir() is @Nullable — it returns
     * null while the device sits in direct-boot state (before the user's first
     * unlock after a reboot). The old bare `File(ctx.filesDir, ...)` then threw a
     * KotlinNullPointerException inside isBootstrapped()'s try/catch, which was
     * swallowed and returned FALSE. Every code path that treats false as "not
     * installed" (EmuXApplication.scheduleAuto, MainActivity's bootstrap UI,
     * BootstrapManager's alreadyDone short-circuit) consequently re-ran the ENTIRE
     * download+extract on some launch — exactly the reported "either doesn't work
     * or re-installs every time I close and reopen the app". Mirror safeTmp()'s
     * proven pattern: never nullable, with an internal-storage fallback.
     */
    private fun rootOrFallback(ctx: Context): File = try {
        ctx.filesDir ?: File(ctx.applicationInfo.dataDir, "files")
    } catch (_: Throwable) {
        File("/data/data/${ctx.packageName}/files")
    }.apply { runCatching { mkdirs() } }
    /**
     * v0.1.9 CRASH FIX: Context.getCacheDir() is @Nullable (returns null while
     * the device is direct-boot-locked before first user unlock, and some OEM
     * ROMs return null under storage pressure). `File(null, "tmp")` then threw
     * KotlinNullPointerException — inside BootstrapWorker's withContext(IO)
     * CHILD scope, which CoroutineWorker does NOT catch → UncaughtExceptionHandler
     * → process death exactly when Install was tapped. Never nullable now.
     */
    fun safeTmp(ctx: Context): File = try {
        val c = ctx.cacheDir
        if (c != null) File(c, "tmp") else File(root(ctx), "tmp")
    } catch (_: Throwable) { File(root(ctx), "tmp") }.apply { runCatching { mkdirs() } }

    fun tmp(ctx: Context): File = safeTmp(ctx)

    /** v0.1.66: set by BootstrapManager when the selfcheck proves the seccomp
     *  avoider is the link(2) breaker on this device. */
    fun prootNoSeccompFlag(ctx: Context): File = File(root(ctx), ".proot-no-seccomp")
    fun prefixFile(ctx: Context): File = File(root(ctx), ".env_version")

    /**
     * v0.1.8 CRASH FIX (verified against shipped dex): this used to be a bare
     * `readText()` — if `.env_version` was ever written empty/corrupted (killed
     * mid-write during a previous bootstrap crash, storage pressure, OEM backup
     * restore), readText threw and the exception escaped MainActivity's
     * `b.root.post { … }` block. Code posted via View.post runs OUTSIDE any
     * try/catch on the main looper → uncaught → "EmuX keeps stopping" on every
     * launch of the affected install. Now it can never throw.
     */
    /**
     * v0.1.47 MULTI-DISTRO marker format: "<ENV_VERSION>:<distroId>" (e.g.
     * "21:alpine"). A bare "<ENV_VERSION>" (v0.1.46 and older) counts as
     * alpine — the only distro those builds could install — but since
     * ENV_VERSION bumped, such markers are stale anyway and land in the cheap
     * re-stamp path (no re-download; see BootstrapManager).
     */
    fun installedDistroId(ctx: Context): String? = try {
        val t = prefixFile(ctx).readText().trim()
        when {
            t.contains(':') -> {
                val parts = t.split(':', limit = 2)
                if (parts[0] == ENV_VERSION.toString() && parts[1].isNotBlank()) parts[1] else null
            }
            t == ENV_VERSION.toString() -> DistroCatalog.DEFAULT_ID
            else -> null
        }
    } catch (_: Throwable) { null }

    /**
     * v0.1.47: "bootstrapped" now means the ACTIVE distro (Settings choice) is
     * installed AND stamped. A pending distro switch (user picked Ubuntu while
     * Alpine is installed) correctly reads as NOT bootstrapped, which shows the
     * Install pane — but EmuXApplication only auto-schedules on a truly empty
     * environment, so a switch is never downloaded without an explicit tap.
     */
    fun isBootstrapped(ctx: Context): Boolean = try {
        installedDistroId(ctx) == activeDistroId(ctx) &&
            File(linuxRoot(ctx), "etc").isDirectory
    } catch (_: Throwable) { false }

    /** Ids of distros whose trees are complete on disk (marker-independent). */
    fun installedDistroIds(ctx: Context): List<String> = try {
        val dirs = distrosDir(ctx).listFiles()?.toList().orEmpty()
        val ids = dirs.filter { it.isDirectory }
            .mapNotNull { d ->
                // The DIRECTORY NAME decides the spec (Debian and Ubuntu trees
                // pass each other's shape probe — bash+dpkg+debian_version —
                // so sniffing alone would mislabel ubuntu/ as debian).
                val named = DistroCatalog.ALL.firstOrNull { it.id == d.name }
                if (named != null) {
                    if (hasCompleteRootfsAt(d, named)) named.id else null
                } else {
                    DistroCatalog.ALL.firstOrNull { s -> hasCompleteRootfsAt(d, s) }?.id
                }
            }
            .toMutableList()
        val legacy = File(root(ctx), "linuxroot")
        if (legacy.isDirectory && !ids.contains("alpine") &&
            hasCompleteRootfsAt(legacy, DistroCatalog.ALPINE)) {
            ids += "alpine"
        }
        ids
    } catch (_: Throwable) { emptyList() }

    /** True when ANY distro tree is complete (used to gate auto-scheduling). */
    fun anyDistroInstalled(ctx: Context): Boolean = installedDistroIds(ctx).isNotEmpty()

    /**
     * v0.1.27 PERSISTENCE FIX #2 — rootfs present but marker lost ≠ not installed.
     *
     * Verified against the Android 12+ spec (developer.android.com/guide/topics/
     * data/autobackup): with allowBackup="true" and no custom backup rules, Auto
     * Backup includes /data/data/<pkg>/shared_prefs and the DATABASES/scankd-style
     * key-value set, but NOT arbitrary filesDir content, on every app uninstall
     * ("Close and reopen the app" on OEM ROMs that auto-reinstall-on-restore, or
     * after a Play Store "re-download", restores shared_prefs while files/linuxroot
     * was wiped → stale state; conversely, a restore onto a device where the rootfs
     * DID survive but .env_version did not made isBootstrapped() false → full
     * re-download on every launch — the reported "re-installs every time").
     *
     * A complete Alpine tree (bin/sh + etc/alpine-release + apk tools) cannot
     * appear by accident: if it is there, the install IS done. We re-stamp the
     * marker instead of re-downloading ~3 MB + extracting thousands of files.
     */
    /**
     * v0.1.28 PERSISTENCE FIX (THE re-download-loop bug, verified against the
     * real alpine-minirootfs-3.20.3 tarball):
     *
     * The v0.1.27 version of this probe could NEVER return true on a complete
     * rootfs, which made every "re-stamp instead of re-download" path dead
     * code and turned every ENV_VERSION bump (i.e. every app update) into a
     * full wipe + re-download — the reported "installs every time" symptom.
     * Two factual errors, both verified by listing the actual tarball:
     *
     *  1. `bin/sh` is a symlink to the ABSOLUTE path /bin/busybox. On the
     *     Android host that target does not exist (/bin → /system/bin, no
     *     busybox), so File.exists() — which FOLLOWS symlinks — was always
     *     false even on a perfectly extracted tree. Probe the real file
     *     instead: bin/busybox is a regular ~900 KB file in every minirootfs.
     *     lstat-style (never follow the distro's absolute symlinks).
     *  2. The musl loader lives under lib/ (ld-musl-ARCH.so.1), not bin/.
     *     The old binDirHasMuslLoader(File(r, "bin")) scanned the wrong
     *     directory — always false.
     */
    fun hasCompleteRootfs(ctx: Context): Boolean =
        hasCompleteRootfsAt(linuxRoot(ctx), DistroCatalog.byId(activeDistroId(ctx)))

    /**
     * v0.1.47: completeness probe for ANY distro tree (used both for the
     * active rootfs and for scanning the files/distros/ tree to find co-installed
     * distros). Alpine keeps the v0.1.28 probe (busybox/sh + alpine-release +
     * musl loader — all lstat-based, never follows absolute guest symlinks).
     * Debian/Ubuntu probe: a shell (bash/dash), dpkg tooling and the
     * debian_version stamp (Ubuntu rootfs images ship it too); all checks are
     * symlink-tolerant (merged-/usr images symlink bin -> usr/bin, and
     * File.isFile FOLLOWS those internal links, which is exactly right here —
     * unlike the Alpine absolute-symlink case the targets stay inside the tree).
     */
    fun hasCompleteRootfsAt(r: File, spec: DistroSpec): Boolean {
        return try {
        if (!File(r, "etc").isDirectory) return false
        when (spec.pkg) {
            PkgManager.APK -> {
                val bin = File(r, "bin")
                (isRegularNoFollow(File(bin, "busybox")) || isRegularNoFollow(File(bin, "sh"))) &&
                    File(r, "etc/alpine-release").isFile &&
                    libDirHasMuslLoader(File(r, "lib"))
            }
            PkgManager.APT -> {
                (File(r, "bin/bash").isFile || File(r, "usr/bin/bash").isFile ||
                    File(r, "bin/dash").isFile || File(r, "usr/bin/dash").isFile) &&
                    (File(r, "usr/bin/dpkg").isFile || File(r, "bin/dpkg").isFile) &&
                    File(r, "etc/debian_version").isFile
            }
            PkgManager.PACMAN -> {
                (File(r, "bin/bash").isFile || File(r, "usr/bin/bash").isFile) &&
                    File(r, "usr/bin/pacman").isFile &&
                    File(r, "etc/pacman.conf").isFile
            }
            PkgManager.DNF -> {
                (File(r, "bin/bash").isFile || File(r, "usr/bin/bash").isFile) &&
                    File(r, "usr/bin/dnf").isFile &&
                    File(r, "etc/fedora-release").isFile
            }
        }
        } catch (_: Throwable) { false }
    }

    /** lstat-style check: true for a regular file OR a symlink (dangling or not) — never follows. */
    private fun isRegularNoFollow(f: File): Boolean = try {
        val a = java.nio.file.Files.readAttributes(
            f.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java,
            java.nio.file.LinkOption.NOFOLLOW_LINKS)
        a.isRegularFile || a.isSymbolicLink
    } catch (_: Throwable) { false }

    private fun libDirHasMuslLoader(lib: File): Boolean = try {
        (lib.list()?.any { it.startsWith("ld-musl-") && it.endsWith(".so.1") }) == true
    } catch (_: Throwable) { false }

    /**
     * Canonical helper-bin directory (files/bin). v0.1.27: single source of truth
     * so every call site shares FsLayout.root()'s direct-boot fallback instead of
     * touching the @Nullable ctx.filesDir directly.
     */
    fun binDir(ctx: Context): File = File(root(ctx), "bin").apply { mkdirs() }

    /**
     * v0.1.28: directory holding the bundled bionic "native bridge" binaries —
     * Termux-built proot + libtalloc.so.2 + libandroid-shmem.so for the device
     * ABI (extracted from APK assets by bootstrap; see assets/proot/LICENSES.txt).
     * These use DT_RUNPATH (verified per-ABI), so pointing LD_LIBRARY_PATH at
     * this directory lets them load their libraries from app-private storage —
     * no Termux installation required. proot gives unrooted sessions a real
     * chroot-equivalent (absolute distro paths, PT_INTERP rewriting, working
     * xkbcomp for Xvfb), which is what makes the distro AND the X11 desktop
     * usable without root.
     */
    fun nativeBridgeDir(ctx: Context): File = File(root(ctx), "native-bridge").apply { mkdirs() }
    fun prootBin(ctx: Context): File = File(nativeBridgeDir(ctx), "proot")

    /** The ABI subdirectory of assets/proot/ matching this device. */
    fun nativeBridgeAssetAbi(): String = when {
        android.os.Build.SUPPORTED_ABIS.any { it == "arm64-v8a" } -> "arm64-v8a"
        android.os.Build.SUPPORTED_ABIS.any { it == "armeabi-v7a" } -> "armeabi-v7a"
        android.os.Build.SUPPORTED_ABIS.any { it == "x86_64" } -> "x86_64"
        android.os.Build.SUPPORTED_ABIS.any { it == "x86" } -> "x86"
        else -> "arm64-v8a"
    }

    /**
     * v0.1.28: shell components = the apk-installed PTY source (util-linux
     * script(1)) + bash. Without them the terminal has no PTY (raw pipes → no
     * echo → "keyboard dead"), so a rootfs missing them must NOT be stamped as
     * complete: the launch path then schedules a bootstrap pass which lands in
     * BootstrapManager's cheap re-seed branch (no re-download — the rootfs is
     * complete) and retries the apk install.
     */
    fun hasShellComponents(ctx: Context): Boolean = try {
        val r = linuxRoot(ctx)
        File(r, "usr/bin/script").isFile || File(r, "bin/script").isFile
    } catch (_: Throwable) { false }

    fun ensureMarkerForExistingRootfs(ctx: Context): Boolean {
        if (!hasCompleteRootfs(ctx)) return false
        if (!hasShellComponents(ctx)) return false
        // v0.1.47: stamp the ACTIVE distro — the marker may still name a
        // different one (that is exactly the switch-back case this re-stamps).
        markBootstrapped(ctx, activeDistroId(ctx))
        return isBootstrapped(ctx)
    }

    /**
     * v0.1.47: [distroId] is stamped into the marker ("<ENV>:<id>") so a
     * pending Settings switch never reads as "installed". Null keeps the
     * currently recorded id (legacy call sites); a bare-number legacy marker
     * is upgraded to "…:alpine".
     */
    fun markBootstrapped(ctx: Context, distroId: String? = null) {
        // v0.1.15: atomic write (tmp + rename). A killed mid-write used to leave a
        // truncated/empty .env_version → isBootstrapped() false → full re-download
        // on every launch even though the rootfs was perfectly fine.
        runCatching {
            val id = distroId ?: installedDistroId(ctx) ?: DistroCatalog.DEFAULT_ID
            val p = prefixFile(ctx)
            val tmp = File(p.parentFile, ".env_version.tmp")
            tmp.writeText("$ENV_VERSION:$id")
            if (!tmp.renameTo(p)) {
                p.delete(); tmp.renameTo(p)
            }
        }
    }

    /**
     * v0.1.15: like [markBootstrapped] but verifies the marker actually reads back
     * before returning true — BootstrapManager refuses to report success when the
     * completion state cannot be persisted (otherwise the next launch silently
     * starts the whole download again and users see "installation never finishes").
     */
    fun markBootstrappedChecked(ctx: Context, distroId: String? = null): Boolean {
        markBootstrapped(ctx, distroId)
        return try {
            installedDistroId(ctx) == (distroId ?: installedDistroId(ctx)) &&
                File(linuxRoot(ctx), "etc").isDirectory
        } catch (_: Throwable) { false }
    }

    /** Build the environment map injected into every session (POSIX-ish, minimal). */
    fun sessionEnv(ctx: Context): Map<String, String> = mapOf(
        "HOME" to home(ctx).absolutePath,
        "PREFIX" to usr(ctx).absolutePath,
        "TMPDIR" to tmp(ctx).absolutePath,
        // v0.1.17 BUGFIX: EMUX_ROOTFS was never exported. emux-init.sh resolves
        // the distro as ROOT="${EMUX_ROOT:-$HOME/../linuxroot}" — with HOME set
        // to files/home that expands to the NON-EXISTENT files/linuxroot (the
        // real tree is files/linuxroot, one level shallower), so the rootfs
        // check failed and the launcher exec'd plain Android sh: no distro PATH,
        // no distro binaries → empty-looking terminal where nothing works.
        "EMUX_ROOTFS" to linuxRoot(ctx).absolutePath,
        "EMUX_ROOT" to linuxRoot(ctx).absolutePath,
        // v0.1.19 BUGFIX L: files/bin holds the emux-* helper scripts (installed
        // by BootstrapManager since this version) and is prepended to PATH below
        // so bare `emux-x11` / `emux-capture` resolve from any distro shell.
        "EMUX_BIN" to File(root(ctx), "bin").absolutePath,
        // v0.1.19 BUGFIX L: files/bin was NOT on PATH at all — bare `emux-x11` /
        // `emux-capture` lookups from any distro shell failed with "not found",
        // both desktop helper sessions died instantly (pane stayed black) while
        // the terminal tab looked healthy. Prepend it so helpers resolve first,
        // before any same-named file inside the rootfs.
        "PATH" to "${File(root(ctx), "bin")}:${linuxRoot(ctx)}/usr/local/bin:${linuxRoot(ctx)}/usr/bin:" +
            "${linuxRoot(ctx)}/bin:${linuxRoot(ctx)}/usr/local/sbin:" +
            "${linuxRoot(ctx)}/usr/sbin:${linuxRoot(ctx)}/sbin:" +
            "${usr(ctx)}/bin:${usr(ctx)}/sbin:/system/bin:/system/xbin",
        "LANG" to "en_US.UTF-8",
        "TERM" to "xterm-256color",
        // v0.1.28: SHELL is used HOST-side by util-linux script(1) to run its
        // -c payload — it MUST be a shell that exists on the Android host.
        // /bin/sh only exists on Android 10+ (symlink to /system/bin); on
        // Android 7–9 it is absent and script(1) died instantly. The distro
        // login shell re-exports SHELL=/bin/bash via etc/profile.d/emux.sh
        // once inside proot/chroot.
        "SHELL" to "/system/bin/sh",
        // v0.1.28: bundled proot + its bionic libs (see nativeBridgeDir).
        "EMUX_NATIVE_BRIDGE" to nativeBridgeDir(ctx).absolutePath,
        // v0.2.135 FILE DROP: the host drop box, bind-mounted at /root/shared
        // inside every proot session (see FsLayout.shared() and emux-init.sh).
        "EMUX_SHARED" to shared(ctx).absolutePath,
    ).let { env ->
        // v0.1.66: adaptive fallback - if the device selfcheck proved that
        // proot's seccomp avoider is what breaks link(2) (status-old EACCES
        // even with the shim loaded), the flag file makes EVERY proot run
        // (sessions included) use PROOT_NO_SECCOMP=1.
        if (prootNoSeccompFlag(ctx).isFile) env + ("PROOT_NO_SECCOMP" to "1") else env
    } + mapOf(
        // X11 FALLBACK ONLY (v0.2.104): the desktop display ROTATES on
        // stale-socket occupation (v0.2.5) and the field server is TCP-only,
        // where a bare ":0" cannot connect at all (emux-x11's own v0.2.13
        // note: this libX11 stack never falls back to TCP for ":N"). The
        // live display is published to guest login shells via
        // /etc/profile.d/emux-display.sh, which overrides this in every
        // Terminal-tab shell; ":0" remains only for pre-desktop sessions.
        "DISPLAY" to ":0",
        // tell programs we're an emoji-capable mobile terminal like Termux does
        "EMUX" to "1",
    )
}




