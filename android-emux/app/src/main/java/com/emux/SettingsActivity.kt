package com.emux

import android.content.Context
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceFragmentCompat
import kotlinx.coroutines.launch

/**
 * v0.1.6 CRASH FIX #3 (the one Robolectric could never see):
 * AppCompatActivity.onApplyThemeResource() reads `themeResId` from the
 * activity's OWN <activity> manifest entry. Our manifest declared no theme for
 * SettingsActivity, so themeResId == 0 → AppCompat threw
 * IllegalArgumentException("You need to use a Theme.AppCompat theme (or
 * descendant) with this activity.") inside setContentView()/fragment inflation.
 * That exception escaped AFTER our onCreate try/catch had finished (it fires
 * during the FIRST actual theme resolution, not during setTheme()), so every
 * guard we added in 0.1.4/0.1.5 was useless on real devices — opening Settings
 * still force-closed. JVM tests pass because Robolectric's resource layer
 * tolerates themeResId==0; phones do not. Fix: apply the AppCompat-based prefs
 * theme at attachBaseContext time, when AppCompat's delegate records it.
 */
// v0.2.80: turn the pipe the device ACTUALLY measured (persisted by the capture
// loop every 25 refreshes) into a per-option fps prediction, so "which quality
// should I pick?" stops being a guess. rate = KB/s / bytes-per-frame, and bytes
// per frame = long * short * 2 at depth 16 with the pane's own aspect.
private fun qualityPrediction(ctx: android.content.Context): String {
    val sp = androidx.preference.PreferenceManager.getDefaultSharedPreferences(ctx)
    val kb = sp.getString("capture_kbps", null)?.toLongOrNull() ?: return ""
    val geom = sp.getString("capture_geom", null) ?: return ""
    val parts = geom.split("x")
    val w = parts.getOrNull(0)?.toIntOrNull() ?: return ""
    val h = parts.getOrNull(1)?.toIntOrNull() ?: return ""
    if (kb <= 0 || w <= 0 || h <= 0) return ""
    val a = w.toFloat() / h.toFloat()
    val sb = StringBuilder("\nYour pipe measured $kb KB/s: ")
    for (L in listOf(1280, 960, 720, 540)) {
        val short = ((if (a >= 1f) L / a else L * a).toInt() / 2 * 2).coerceAtLeast(2)
        sb.append("${L}px≈%.1ffps ".format(kb * 1024f / (L * short * 2f)))
    }
    return sb.toString()
}

/**
 * v0.2.127 TERMINAL COLORS: a scheme preset plus per-color hex overrides for
 * the Terminal tab (VtTerminalView). Shared by BOTH settings tiers - called
 * from Prefs (appended to the inflated XML screen) and CodePrefs
 * (programmatic screen) - so the rows exist whichever tier the device runs.
 * Every change applies LIVE: VtTerminalView.applyTheme re-points the
 * interned styles of attached views; no session or desktop restart needed.
 */
private fun addTerminalColorPrefs(screen: androidx.preference.PreferenceScreen, ctx: android.content.Context) {
    val app = ctx.applicationContext
    val apply: () -> Unit = {
        // posted: preference change listeners run BEFORE the new value is
        // persisted, so the reload must happen after it lands.
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            com.emux.terminal.VtTerminalView.applyTheme(app)
        }
    }
    val cat = androidx.preference.PreferenceCategory(ctx).apply {
        key = "term_colors_cat"; title = "Terminal colors"
        isIconSpaceReserved = false
    }
    screen.addPreference(cat)
    cat.addPreference(androidx.preference.ListPreference(ctx).apply {
        key = "term_theme"; title = "Color scheme"
        entries = arrayOf("EmuX Dark (default)", "Dracula", "Solarized Dark",
            "Solarized Light", "Nord", "Gruvbox Dark", "Termux")
        entryValues = arrayOf("default", "dracula", "solarized_dark",
            "solarized_light", "nord", "gruvbox_dark", "termux")
        setDefaultValue("default")
        summaryProvider = androidx.preference.ListPreference.SimpleSummaryProvider.getInstance()
        setOnPreferenceChangeListener { _, _ -> apply(); true }
    })
    cat.addPreference(androidx.preference.Preference(ctx).apply {
        key = "term_colors_help"; title = "Per-color overrides (hex #RRGGBB)"
        summary = "Tap a color to open the color wheel (drag to pick, or type\n" +
            "hex inside it). Leave empty to use the scheme color. Overrides\n" +
            "apply to the Terminal tab immediately - no restart needed."
        isEnabled = false
    })
    val names = arrayOf("Black", "Red", "Green", "Yellow", "Blue", "Magenta", "Cyan", "White")
    val fields = mutableListOf(
        "term_color_fg" to "Foreground",
        "term_color_bg" to "Background",
        "term_color_cursor" to "Cursor",
    )
    for (i in 0..15) fields.add("term_color_$i" to
        "ANSI " + (if (i < 8) names[i] else "Bright " + names[i - 8]))
    // v0.2.129 COLOR WHEEL: each color row now opens a wheel picker (hue
    // disc + brightness slider + hex field + "Scheme default") instead of
    // the hex-only text dialog. Plain Preference rows with explicit click
    // listeners: attachFrameworkDialogDispatch only intercepts List/EditText
    // preferences, so these are never touched by it.
    for ((key, label) in fields) {
        cat.addPreference(androidx.preference.Preference(ctx).apply {
            this.key = key; title = label
            isIconSpaceReserved = false
            val cur = androidx.preference.PreferenceManager
                .getDefaultSharedPreferences(app).getString(key, "")?.trim() ?: ""
            summary = if (cur.isEmpty()) "Scheme default" else cur
            setOnPreferenceClickListener { pref ->
                showColorWheelDialog(ctx, pref, label, apply)
                true
            }
        })
    }
}

class SettingsActivity : AppCompatActivity() {

    companion object {
        /**
         * v0.1.5: an explicit container id - android.R.id.content can collide
         * with restored fragments. v0.2.86: promoted to a constant so the
         * fragments themselves can re-target it when a tier fails at BIND
         * time (see [degradeFromBind]).
         */
        const val CONTAINER_ID = 0x5E000001

        /**
         * v0.2.86 SETTINGS-CRASH FIX (field: "when I enter settings it
         * crashes"). The v0.2.82 post-mortem proved the failure mode the
         * activity-level try/catch CANNOT cover: on this androidx version
         * PreferenceFragmentCompat.onCreatePreferences runs during
         * dispatchActivityCreated from onStart - AFTER onCreate's guarded
         * commitNow returned - so any Throwable thrown while the preferences
         * bind escapes every tier switch and kills the process. Worse, that
         * death left a fresh crash report, and MainActivity's degraded
         * startup branch then died in onResume (fixed there with the
         * ::b.isInitialized guard) - one settings crash became a permanent
         * launch loop. Tier failures at bind time are now caught INSIDE the
         * fragments and degrade by posting to the decor view (outside the
         * fragment dispatch, where transactions are legal again):
         * XML tier -> CodePrefs -> plain-widget last resort. Opening
         * Settings can now never crash, which is what the tiers always
         * claimed.
         */
        internal fun degradeFromBind(from: PreferenceFragmentCompat, cause: Throwable) {
            com.emux.EmuXLog.e("settings tier failed at bind time", cause)
            runCatching {
                val act = from.activity as? SettingsActivity ?: return@runCatching
                act.window.decorView.post {
                    if (act.isFinishing || act.isDestroyed) return@post
                    if (from is Prefs) {
                        // XML tier died on the device: swap in the programmatic
                        // screen. If the swap itself fails, fall to last resort.
                        runCatching {
                            act.supportFragmentManager.beginTransaction()
                                .replace(CONTAINER_ID, CodePrefs())
                                .commitNow()
                        }.onFailure { act.renderLastResort(cause) }
                    } else {
                        act.renderLastResort(cause)
                    }
                }
            }
        }

        /**
         * v0.2.87 SETTINGS-SELECTOR FIX (field HUAWEI MRDI-W09, API 31, v0.2.86:
         * "in settings I can't change settings - only the on/off toggles work;
         * the others (distro, window manager, ...) only make the click animation
         * but nothing displays in order to select a different option").
         *
         * The split tells us exactly where it broke. Toggles are
         * TwoStatePreference, whose checked state flips inside
         * performClick() itself - no dialog involved, and they kept working.
         * The selectors are DialogPreference (ListPreference /
         * EditTextPreference), whose ENTIRE path is androidx's default dialog
         * chain: onDisplayPreferenceDialog -> PreferenceDialogFragmentCompat (a
         * DialogFragment transaction with a target-fragment link) ->
         * appcompat AlertDialog themed from the host. On this field ROM that
         * chain silently opens nothing: the row's ripple plays (the tap is
         * delivered, performClick ran) but no selection UI ever renders. Note
         * the theme it resolves against - EmuX.Prefs is Material3 while its
         * preferenceTheme is the Material2 PreferenceThemeOverlay, the exact
         * mix this file has documented as ROM-fragile since v0.1.5.
         *
         * The fix applies the tier philosophy to dialogs: intercept the
         * dispatch and show a FRAMEWORK AlertDialog (android.app, device-default
         * alert theme - the dialog style the ROM itself renders for its own
         * apps). Zero AppCompat/Material attribute resolution, no
         * DialogFragment, no transaction, no target-fragment chain - nothing
         * left for a ROM to silently swallow. Writes go through the same
         * preference object (value/text + callChangeListener), so persistence,
         * SimpleSummaryProvider updates and every reader ("distro", "wm",
         * "capture_quality", ...) are byte-identical to the androidx dialog.
         * runCatching keeps the settings contract: a selector that cannot
         * open can never kill the app - it says so instead.
         *
         * Returns true when the preference was handled (including the
         * "nothing to select" and "activity gone" degenerate cases, which must
         * NOT fall through to the androidx chain); false only for dialog
         * preference types this helper does not know, so the caller can hand
         * them to the androidx default inside its own guard.
         */
        /**
         * v0.2.88 SETTINGS ROUND 2 (field: v0.2.87 selectors STILL ripple-only
         * on HUAWEI MRDI-W09). The v0.2.87 fix intercepted
         * onDisplayPreferenceDialog - but that callback only fires from
         * androidx's onPreferenceTreeClick -> dispatch chain, and on this ROM
         * that chain evidently never reaches it: the ripple plays (the row's
         * performClick runs - the toggles prove it, TwoStatePreference flips
         * inside performClick) yet neither androidx's DialogFragment nor the
         * v0.2.87 framework AlertDialog appeared. So the dialog path is now
         * attached DIRECTLY: an explicit OnPreferenceClickListener on every
         * ListPreference / EditTextPreference, calling the same framework
         * AlertDialog helper. With a click listener set, performClick calls
         * ONLY the listener (the androidx dialog dispatch is skipped by
         * design), so the selector no longer depends on any fragment
         * callback surviving the ROM. Called from both tiers inside their
         * existing bind guards; failures degrade exactly like v0.2.86/87.
         */
        internal fun attachFrameworkDialogDispatch(from: PreferenceFragmentCompat) {
            runCatching {
                val screen = from.preferenceScreen ?: return
                val stack = ArrayDeque<androidx.preference.Preference>()
                stack.addLast(screen as androidx.preference.Preference)
                while (stack.isNotEmpty()) {
                    val p = stack.removeLast()
                    if (p is androidx.preference.PreferenceGroup) {
                        for (i in 0 until p.preferenceCount) stack.addLast(p.getPreference(i))
                    }
                    if (p is androidx.preference.ListPreference ||
                        p is androidx.preference.EditTextPreference) {
                        p.setOnPreferenceClickListener { pref ->
                            showPreferenceDialog(from, pref as androidx.preference.DialogPreference)
                        }
                    }
                }
            }
        }

        internal fun showPreferenceDialog(
            from: PreferenceFragmentCompat,
            preference: androidx.preference.DialogPreference
        ): Boolean {
            val isList = preference is androidx.preference.ListPreference
            val isText = preference is androidx.preference.EditTextPreference
            if (!isList && !isText) return false
            // v0.2.88: field evidence - a log line that proves whether the
            // framework dialog path ran at all on the next report.
            com.emux.EmuXLog.i("selector: framework dialog path key=" + preference.key)
            val act = from.activity ?: return true   // detach race: swallow, never crash
            runCatching {
                val builder = android.app.AlertDialog.Builder(
                    act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                if (isList) {
                    val lp = preference as androidx.preference.ListPreference
                    val entries = lp.entries
                    val values = lp.entryValues
                    if (entries.isNullOrEmpty() || values.isNullOrEmpty()) {
                        // A dead tap is still feedback: say there is nothing to
                        // pick instead of pretending the tap worked.
                        android.widget.Toast.makeText(act,
                            lp.title ?: "Nothing to select",
                            android.widget.Toast.LENGTH_SHORT).show()
                        return true   // "handled": must NOT fall through to the androidx chain
                    }
                    val checked = values.indexOfFirst { it.toString() == lp.value }
                    builder
                        .setTitle(lp.title ?: lp.dialogTitle)
                        .setSingleChoiceItems(entries, checked) { d, which ->
                            val v = values[which].toString()
                            if (lp.callChangeListener(v)) lp.value = v
                            d.dismiss()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                } else {
                    val ep = preference as androidx.preference.EditTextPreference
                    val input = android.widget.EditText(act).apply {
                        setText(ep.text)
                        setSelection(text?.length ?: 0)
                        hint = ep.title
                    }
                    builder
                        .setTitle(ep.dialogTitle ?: ep.title)
                        .setView(input)
                        .setPositiveButton(android.R.string.ok) { d, _ ->
                            val v = input.text.toString()
                            if (ep.callChangeListener(v)) ep.text = v
                            d.dismiss()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            }.onFailure { t ->
                com.emux.EmuXLog.e("preference dialog failed", t)
                android.widget.Toast.makeText(act.applicationContext,
                    "Could not open the selection dialog",
                    android.widget.Toast.LENGTH_LONG).show()
            }
            return true
        }
    }

    override fun attachBaseContext(newBase: Context) {
        try {
            super.attachBaseContext(newBase)
            setTheme(R.style.EmuX_Prefs)   // AppCompat delegates resolve theme lazily → OK here
        } catch (t: Throwable) {
            com.emux.EmuXLog.e("attachBaseContext theme failed", t)
        }
    }

    // Theme hardening: PreferenceFragmentCompat requires the host theme to define
    // preferenceTheme, applied BEFORE fragment inflation. setTheme() at the very top
    // of onCreate (before super) is the reliable place; attachBaseContext() ordering
    // vs AppCompat's own theme resolution was the suspected crash source in v0.1.1.
    override fun onCreate(savedInstanceState: Bundle?) {
        // v0.1.5 CRASH FIX — two verified defects in the previous code:
        //
        // (1) The commit()/catch ordering was wrong. FragmentTransaction.commit()
        //     is ASYNCHRONOUS: it only schedules the transaction on the main
        //     looper, so it never throws here and the try/catch below could not
        //     protect anything. The actual inflation of preferences.xml happens
        //     later on the looper — where no handler existed — so ANY resource /
        //     theme problem propagated straight out and killed the process the
        //     instant Settings opened ("app keeps stopping"). Now we execute the
        //     transaction synchronously inside the try block, so failures land
        //     in the readable fallback screen instead of crashing.
        //
        // (2) Material3 + preferenceTheme@PreferenceThemeOverlay (a Material2
        //     overlay) is a known attribute-resolution crash combo on some
        //     devices. We now host the prefs in a plain layout container with an
        //     explicit id (android.R.id.content can also collide with restored
        //     fragments), and fall back to a programmatic PreferenceScreen built
        //     entirely in code if XML inflation fails for any reason.
        setTheme(R.style.EmuX_Prefs)
        super.onCreate(savedInstanceState)
        val containerId = CONTAINER_ID
        setContentView(android.widget.FrameLayout(this).apply {
            id = containerId
            setBackgroundColor(0xFF101216.toInt())
        })
        var err: Throwable? = null
        if (savedInstanceState == null) {
            try {
                supportFragmentManager.beginTransaction()
                    .replace(containerId, Prefs())
                    .commitNow()          // synchronous → exception lands in our catch
            } catch (t: Throwable) {
                err = t
                com.emux.EmuXLog.e("Prefs XML inflation failed", t)
            }
        }
        if (err != null || savedInstanceState != null && findFragment(containerId) == null) {
            try {
                supportFragmentManager.beginTransaction()
                    .replace(containerId, CodePrefs())
                    .commitNow()
            } catch (t2: Throwable) {
                err = t2
                com.emux.EmuXLog.e("CodePrefs also failed", t2)
            }
        }
        // Absolute last resort: PreferenceFragmentCompat itself needs a valid
        // preferenceTheme; if even that resolution fails on some ROM, render the
        // settings with plain widgets — opening Settings can NEVER crash now.
        // v0.2.86: extracted into renderLastResort() so a tier that fails at
        // BIND time (outside this method - see degradeFromBind) can fall to the
        // exact same screen instead of killing the process.
        if (err != null && findFragment(containerId) == null) {
            renderLastResort(err)
        }
    }

    /** v0.2.86: the plain-widget settings screen. Never throws, never needs a
     *  preferenceTheme, reads every value straight from the default prefs. */
    internal fun renderLastResort(err: Throwable?) {
        runCatching {
            setContentView(android.widget.ScrollView(this).apply {
                addView(android.widget.LinearLayout(this@SettingsActivity).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    setPadding(48, 48, 48, 48)
                    fun row(label: String, value: String) {
                        addView(android.widget.TextView(this@SettingsActivity).apply {
                            text = "$label\n$value"
                            setTextColor(0xFFE8E8E8.toInt()); textSize = 16f
                            setPadding(0, 24, 0, 24)
                        })
                    }
                    val sp = androidx.preference.PreferenceManager
                        .getDefaultSharedPreferences(this@SettingsActivity)
                    row("Linux distribution", sp.getString("distro", "alpine") ?: "alpine")
                    row("Desktop", sp.getString("desktop_session", "auto") ?: "auto")
                    row("Root acceleration", if (sp.getBoolean("root_accel", true)) "ON" else "OFF")
                    row("Desktop colors", (sp.getString("color_depth", "24") ?: "24") + "-bit")
                    row("Desktop capture quality",
                        (sp.getString("capture_quality", "1280") ?: "1280") + " px long side" +
                            qualityPrediction(this@SettingsActivity))
                    row("Keep-awake burst", if (sp.getBoolean("keepawake_burst", true)) "ON" else "OFF")
                    row("Mouse / trackpad scroll speed",
                        (sp.getString("mouse_scroll_scale", "3") ?: "3") + " lines per notch")
                    row("Natural scrolling (mouse)",
                        if (sp.getBoolean("mouse_natural_scroll", true)) "ON" else "OFF")
                    row("Mirror", sp.getString("mirror", com.emux.core.BootstrapManager.MIRROR) ?: "")
                    addView(android.widget.TextView(this@SettingsActivity).apply {
                        text = "\n(fallback view — detail error: ${err?.javaClass?.name}: ${err?.message})"
                        setTextColor(0xFF8A93A0.toInt()); setTextIsSelectable(true)
                    })
                    // v0.2.86: a bind-time degradation lands here with the
                    // fragment container still attached to the old content;
                    // setContentView replaced it, so offer the one action that
                    // always helps - retry the normal tiers once.
                    addView(android.widget.Button(this@SettingsActivity).apply {
                        text = "Retry settings"
                        setOnClickListener { recreate() }
                    })
                })
            })
        }
    }

    private fun findFragment(id: Int) = supportFragmentManager.findFragmentById(id)

    class Prefs : PreferenceFragmentCompat() {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            // v0.2.86: this body can run during the activity's onStart dispatch
            // (outside every guard onCreate owns - see degradeFromBind), so it
            // must not be able to throw. Failure degrades to CodePrefs.
            try {
            setPreferencesFromResource(R.xml.preferences, rootKey)
            // v0.1.53: manual dpkg/apt repair (same pass as app-start hygiene).
            findPreference<androidx.preference.Preference>("repair_apt")
                ?.setOnPreferenceClickListener {
                    val app = requireContext().applicationContext
                    android.widget.Toast.makeText(app, R.string.repair_started, android.widget.Toast.LENGTH_LONG).show()
                    com.emux.core.BootstrapManager(app).startupRepairAsync(force = true)
                    true
                }
            // v0.2.132: full rootfs reset - the only alternative used to be
            // uninstalling the whole app. Confirmation dialog inside.
            findPreference<androidx.preference.Preference>("reset_rootfs")
                ?.setOnPreferenceClickListener {
                    activity?.let { resetRootfs(it) }
                    true
                }
            // v0.2.79: capture quality only takes effect when Xvfb starts, so
            // give the user the restart instead of making them hunt for one.
            // The flag is consumed by MainActivity.onResume - Settings must not
            // tear down a session it does not own.
            // v0.2.80: the XML tier's SimpleSummaryProvider only echoes the chosen
            // entry; append what each option would do on THIS device's pipe.
            findPreference<androidx.preference.ListPreference>("capture_quality")
                ?.let { it.summary = (it.summary?.toString() ?: "") + qualityPrediction(requireContext()) }
            findPreference<androidx.preference.Preference>("restart_desktop")
                ?.setOnPreferenceClickListener {
                    com.emux.x11.DesktopService.restartDesktopRequested = true
                    android.widget.Toast.makeText(requireContext().applicationContext,
                        "Restarting the desktop… (open windows will close)", android.widget.Toast.LENGTH_LONG).show()
                    activity?.onBackPressedDispatcher?.onBackPressed()
                    true
                }
            // v0.2.143: Android child-process limit - live status + fix.
            findPreference<androidx.preference.Preference>("phantom_limit")?.apply {
                summary = runCatching {
                    com.emux.core.PhantomProcs.statusLine(requireContext().applicationContext) +
                        " - tap for the fix"
                }.getOrDefault(summary?.toString() ?: "")
                setOnPreferenceClickListener {
                    activity?.let { showPhantomLimitDialog(it) }
                    true
                }
            }
            // v0.2.138 SETTINGS-WM FIX: validate Desktop picks against the
            // ACTIVE rootfs. The guest launcher no longer silently substitutes
            // openbox (see assets/bin/emux-x11 start_wm), so rejecting a pick
            // that is not installed here is the honest surface - with the
            // exact install command in the toast.
            findPreference<androidx.preference.ListPreference>("desktop_session")
                ?.setOnPreferenceChangeListener { _, newValue ->
                    wmChoiceValid(this, newValue)
                }
            // v0.2.88 SETTINGS ROUND 2: explicit selector dispatch - see
            // attachFrameworkDialogDispatch.
            // v0.2.127: terminal colors - same rows as CodePrefs, appended
            // to the inflated XML screen.
            preferenceScreen?.let { addTerminalColorPrefs(it, requireContext()) }
            attachFrameworkDialogDispatch(this)
            } catch (t: Throwable) {
                SettingsActivity.degradeFromBind(this, t)
            }
        }

        // v0.2.87: every selector (distro, wm, capture quality, scroll speed,
        // keyboard layout, mirror) opens through the framework-dialog path (see
        // SettingsActivity.showPreferenceDialog) - never the DialogFragment +
        // appcompat-AlertDialog chain the field ROM silently drops. Unknown
        // dialog types still go to the androidx default, guarded so a
        // selector can never kill the app.
        override fun onDisplayPreferenceDialog(preference: androidx.preference.Preference) {
            if (preference is androidx.preference.DialogPreference &&
                SettingsActivity.showPreferenceDialog(this, preference)) return
            val app = requireContext().applicationContext
            runCatching { super.onDisplayPreferenceDialog(preference) }
                .onFailure {
                    com.emux.EmuXLog.e("androidx dialog fallback failed", it)
                    android.widget.Toast.makeText(app,
                        "Could not open this setting", android.widget.Toast.LENGTH_LONG).show()
                }
        }
    }

    /** Same settings, built programmatically — cannot fail on resources. */
    class CodePrefs : PreferenceFragmentCompat() {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            val ctx = requireContext()
            // v0.2.86: bind-time guard, same reasoning as Prefs - and this tier
            // is the one the field HUAWEI actually runs (the XML tier throws
            // there first), so a landmine in here is the "entering settings
            // crashes" report. Degrades to the plain-widget last resort.
            try {
            val screen = androidx.preference.PreferenceManager(ctx)
                .createPreferenceScreen(ctx)
            // v0.1.47: distro selector (mirrors res/xml/preferences.xml)
            screen.addPreference(androidx.preference.ListPreference(ctx).apply {
                key = "distro"; title = "Linux distribution"
                summary = "Distro to install/run; they coexist on disk and the selected one is active"
                entries = arrayOf(
                    "Alpine 3.20 — tiny & fast (~4 MB, apk)",
                    "Debian 12 bookworm — full-fledged (~40 MB, apt)",
                    "Ubuntu 24.04 LTS — most software (~61 MB, apt)",
                    "Arch Linux ARM — rolling release (~138 MB, pacman)",
                    "Fedora 40 — bleeding-edge (~30 MB, dnf)")
                entryValues = arrayOf("alpine", "debian", "ubuntu", "arch", "fedora")
                setDefaultValue("alpine")
            })
            screen.addPreference(androidx.preference.ListPreference(ctx).apply {
                key = "desktop_session"; title = "Desktop"
                entries = arrayOf("Automatic (installed desktop)", "MATE", "Xfce", "LXQt", "Openbox (lightweight)")
                entryValues = arrayOf("auto", "mate-session", "startxfce4", "startlxqt", "openbox")
                setDefaultValue("auto")
                summaryProvider = androidx.preference.ListPreference.SimpleSummaryProvider.getInstance()
            })
            screen.addPreference(androidx.preference.SwitchPreferenceCompat(ctx).apply {
                key = "root_accel"; title = "Root acceleration (chroot)"
                summary = "Use su/Magisk for real chroot when available"
                setDefaultValue(true)
            })
            // v0.1.83: TERMINAL-ONLY physical keyboard layout. ROM shortcuts
            // that switch an external keyboard's layout never reach this app
            // on several devices (Huawei-class), so the terminal gets its own
            // positional ES/EN symbol table + dead-key composition. The
            // Desktop tab is deliberately untouched (real-laptop feel).
            screen.addPreference(androidx.preference.ListPreference(ctx).apply {
                key = "term_keylayout"; title = "Terminal physical keyboard layout"
                summary = "Terminal tab only. Auto = use what Android reports; " +
                    "Spanish (ISO) maps the symbol keys positionally (ñ ´ ¨ ¡ ¿ º ç ...) " +
                    "and composes dead-key accents; English = US as reported."
                entries = arrayOf("Auto (Android layout)", "Spanish (ISO)", "English (US)")
                entryValues = arrayOf("auto", "es", "en")
                setDefaultValue("auto")
                summaryProvider = androidx.preference.ListPreference.SimpleSummaryProvider.getInstance()
            })
            // v0.2.79: capture quality + the restart that applies it. Mirrors
            // res/xml/preferences.xml, which is the tier that normally runs.
            screen.addPreference(androidx.preference.ListPreference(ctx).apply {
                // v0.2.109: THIS is the tier the field Huawei runs - v0.2.108
                // only updated the XML tier, so "Retina" never appeared there.
                key = "capture_quality"; title = "Desktop resolution"
                summary = "Retina renders at the real resolution of your screen with everything " +
                    "scaled 2x - crisp text at the usual size. Applies when the desktop next " +
                    "starts (Restart desktop now)."
                entries = arrayOf(
                    "Retina — device resolution, UI 2× (sharpest; same size as 1280)",
                    "Native — device resolution, UI 1× (most workspace, small text)",
                    "Full HD — 1920 px",
                    "Sharp — 1280 px (previous default)",
                    "Balanced — 960 px",
                    "Fast — 720 px",
                    "Smooth — 540 px (the desktop gets small)")
                entryValues = arrayOf("native2x", "native", "1920", "1280", "960", "720", "540")
                setDefaultValue(com.emux.x11.DesktopService.DEFAULT_CAPTURE_LONG_SIDE.toString())
                summaryProvider = androidx.preference.ListPreference.SimpleSummaryProvider.getInstance()
            })
            screen.addPreference(androidx.preference.SwitchPreferenceCompat(ctx).apply {
                key = "desktop_hud"; title = "Show desktop diagnostics"
                summary = "The frame-rate / input status lines at the top left of the desktop. " +
                    "Off keeps the desktop clean; they still appear by themselves if the picture stops updating."
                setDefaultValue(false)
            })
            screen.addPreference(androidx.preference.SwitchPreferenceCompat(ctx).apply {
                key = "clipboard_sync"; title = "Share clipboard with the desktop"
                summary = "Copy on the tablet, paste in Linux apps - and the other way round."
                setDefaultValue(true)
            })
            screen.addPreference(androidx.preference.ListPreference(ctx).apply {
                key = "color_depth"; title = "Desktop colors"
                entries = arrayOf("True color — 24-bit (smooth gradients, sharpest)",
                    "High color — 16-bit (half the bytes per frame, faster)")
                entryValues = arrayOf("24", "16")
                setDefaultValue("24")
                summaryProvider = androidx.preference.ListPreference.SimpleSummaryProvider.getInstance()
            })
            screen.addPreference(androidx.preference.Preference(ctx).apply {
                key = "restart_desktop"; title = "Restart desktop now"
                summary = "Applies the capture quality immediately. Restarting ends the X " +
                    "session, so open windows are lost - the Linux terminal is not affected."
                setOnPreferenceClickListener {
                    com.emux.x11.DesktopService.restartDesktopRequested = true
                    android.widget.Toast.makeText(ctx.applicationContext,
                        "Restarting the desktop… (open windows will close)",
                        android.widget.Toast.LENGTH_LONG).show()
                    activity?.onBackPressedDispatcher?.onBackPressed()
                    true
                }
            })
            // v0.2.143: mirrors the XML tier's phantom_limit row.
            screen.addPreference(androidx.preference.Preference(ctx).apply {
                key = "phantom_limit"; title = "Android child-process limit"
                summary = runCatching {
                    com.emux.core.PhantomProcs.statusLine(ctx.applicationContext) + " - tap for the fix"
                }.getOrDefault("Android 12+ can kill the desktop when too many Linux programs run. Tap for the fix.")
                setOnPreferenceClickListener {
                    activity?.let { showPhantomLimitDialog(it) }
                    true
                }
            })
            screen.addPreference(androidx.preference.SwitchPreferenceCompat(ctx).apply {
                key = "keepawake_burst"; title = "Keep-awake during activity"
                summary = "Hold wake lock briefly after typing; auto-expire when idle"
                setDefaultValue(true)
            })
            // v0.2.85: external mouse / trackpad (mirrors res/xml/preferences.xml).
            screen.addPreference(androidx.preference.ListPreference(ctx).apply {
                key = "mouse_scroll_scale"; title = "Mouse / trackpad scroll speed"
                summary = "How far one wheel notch or two-finger flick scrolls. " +
                    "Trackpad deltas are fractional, so the pane accumulates the " +
                    "remainder and emits whole scroll steps."
                entries = arrayOf(
                    "Precise — 1 line per notch",
                    "Normal — 3 lines (default)",
                    "Fast — 5 lines",
                    "Very fast — 9 lines")
                entryValues = arrayOf("1", "3", "5", "9")
                setDefaultValue("3")
                summaryProvider = androidx.preference.ListPreference.SimpleSummaryProvider.getInstance()
            })
            screen.addPreference(androidx.preference.SwitchPreferenceCompat(ctx).apply {
                key = "trackpad_swipe_scroll"; title = "Trackpad: two-finger swipe scrolls"
                summary = "For keyboard-cover trackpads (Android 13 and older) that report a " +
                    "two-finger swipe as one moving contact. Turn off only if moving ONE finger " +
                    "on your trackpad scrolls instead of moving the pointer."
                setDefaultValue(true)
            })
            screen.addPreference(androidx.preference.SwitchPreferenceCompat(ctx).apply {
                key = "mouse_natural_scroll"; title = "Natural scrolling (mouse / trackpad)"
                summary = "On (default): content follows the fingers / wheel, like a " +
                    "touchscreen. Off: classic wheel direction. Applies to the mouse, the " +
                    "trackpad and the on-screen two-finger gesture alike."
                setDefaultValue(true)
            })
            // v0.1.53: manual dpkg/apt repair (programmatic screen mirror).
            screen.addPreference(androidx.preference.Preference(ctx).apply {
                key = "repair_apt"; title = "Repair package manager (dpkg/apt)"
                summary = "Fixes interrupted-dpkg / status-old backup errors inside the active distro; runs in the background"
                setOnPreferenceClickListener {
                    val app = ctx.applicationContext
                    android.widget.Toast.makeText(app, "Repair started in the background — retry your apt command in the terminal", android.widget.Toast.LENGTH_LONG).show()
                    com.emux.core.BootstrapManager(app).startupRepairAsync(force = true)
                    true
                }
            })
            // v0.2.132: full rootfs reset - the only alternative used to be
            // uninstalling the whole app. Confirmation dialog inside.
            screen.addPreference(androidx.preference.Preference(ctx).apply {
                key = "reset_rootfs"; title = "Reset Linux rootfs"
                summary = "Deletes every installed Linux system (packages and system changes included; your home folder is kept) and lets you Install a fresh copy. All sessions and the desktop stop."
                setOnPreferenceClickListener {
                    activity?.let { resetRootfs(it) }
                    true
                }
            })
            screen.addPreference(androidx.preference.EditTextPreference(ctx).apply {
                key = "mirror"; title = "Mirror / custom rootfs URL"
                setDefaultValue(com.emux.core.BootstrapManager.MIRROR)
                // dialogTitle must be set explicitly: EditTextPreference's default
                // title resolution walks the preference *parent* chain, and a
                // programmatically created root PreferenceScreen has no context
                // theme attached — leaving it null used to crash the dialog open.
                dialogTitle = "Mirror / custom rootfs URL"
                // v0.2.82 CRASH FIX (field HUAWEI MRDI-W09, API 31): this read
                // `preferenceManager.sharedPreferences`, and PreferenceFragment-
                // Compat's manager is NULL while onCreatePreferences runs on this
                // androidx version - the NPE report names getSharedPreferences()
                // on a null PreferenceManager. CodePrefs is the FALLBACK tier:
                // it only runs when the XML tier already failed on the device,
                // so a landmine here turns "settings look plain" into "app keeps
                // stopping", and it did. The static default-prefs call has no
                // such receiver and returns the same file.
                text = androidx.preference.PreferenceManager
                    .getDefaultSharedPreferences(ctx)
                    .getString("mirror", com.emux.core.BootstrapManager.MIRROR)
                    ?: com.emux.core.BootstrapManager.MIRROR
            })
            // v0.2.127: terminal colors (scheme + per-color hex overrides)
            addTerminalColorPrefs(screen, ctx)
            preferenceScreen = screen
            // v0.2.138 SETTINGS-WM FIX: same validation as the XML tier - a
            // Desktop pick whose binary is missing from the active distro is
            // rejected here instead of silently swapping to openbox later.
            // MUST run after preferenceScreen is set: findPreference walks
            // the assigned screen, not the local `screen` variable.
            findPreference<androidx.preference.ListPreference>("desktop_session")
                ?.setOnPreferenceChangeListener { _, newValue ->
                    wmChoiceValid(this, newValue)
                }
            // v0.2.88 SETTINGS ROUND 2: same explicit-listener dispatch as the
            // XML tier - this is the tier the field ROM runs, and the v0.2.87
            // onDisplayPreferenceDialog override alone left its selectors
            // ripple-only there.
            attachFrameworkDialogDispatch(this)
            } catch (t: Throwable) {
                // bindPreferences() tolerates a null preference screen, so no
                // cleanup is needed here - just never let the throw escape the
                // fragment dispatch (that is the process death the v0.2.82
                // report described).
                SettingsActivity.degradeFromBind(this, t)
            }
        }

        // v0.2.87: same override as Prefs - this is the tier the field device
        // actually runs, and its selectors are the exact rows the field report
        // names ("changing distros, window manager, etc. - click animation but
        // nothing displays"). Framework dialog, guarded androidx fallback.
        override fun onDisplayPreferenceDialog(preference: androidx.preference.Preference) {
            if (preference is androidx.preference.DialogPreference &&
                SettingsActivity.showPreferenceDialog(this, preference)) return
            val app = requireContext().applicationContext
            runCatching { super.onDisplayPreferenceDialog(preference) }
                .onFailure {
                    com.emux.EmuXLog.e("androidx dialog fallback failed", it)
                    android.widget.Toast.makeText(app,
                        "Could not open this setting", android.widget.Toast.LENGTH_LONG).show()
                }
        }
    }
}

/**
 * v0.2.132 RESET ROOTFS: deletes every installed Linux system (files/distros
 * trees + the .env_version stamp + the legacy tree) and returns to the main
 * screen, whose startup check then shows the Install pane - so a fresh
 * distro is one tap away WITHOUT uninstalling the whole app. files/home is
 * OUTSIDE the deleted trees, so the user's terminal home folder survives.
 * All sessions (terminal AND desktop) are stopped first: their proot guest
 * processes die with the session (destroyTree), and the wipe runs on a
 * worker thread after a short grace period - never on the main looper.
 */
internal fun resetRootfs(activity: android.app.Activity) {
    // framework dialog on an Activity context - the dialog path the field
    // ROM reliably renders (see attachFrameworkDialogDispatch)
    var actCtx: android.content.Context = activity
    while (actCtx !is android.app.Activity && actCtx is android.content.ContextWrapper)
        actCtx = actCtx.baseContext
    val app = activity.applicationContext
    runCatching {
        val dlg = android.app.AlertDialog.Builder(actCtx,
            android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Reset Linux rootfs?")
            .setMessage("Every installed Linux system is deleted and downloaded again.\n\n" +
                "DELETED: the system itself - installed packages, apt/apk state, " +
                "everything you changed outside your home.\n" +
                "KEPT: your home folder - files you saved in the terminal survive.\n\n" +
                "All sessions and the desktop stop now. Afterwards, tap Install on " +
                "the main screen to download a fresh copy.")
            .setPositiveButton("Reset", null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dlg.show()
        dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            dlg.dismiss()
            runCatching {
                // 1) stop every session - terminal AND desktop children die
                //    with their session (destroyTree takes the proot guests).
                for (s in com.emux.terminal.TerminalService.sessions().value.toList()) {
                    runCatching {
                        activity.startService(android.content.Intent(activity,
                            com.emux.terminal.TerminalService::class.java)
                            .setAction(com.emux.terminal.TerminalService.ACTION_STOP_SESSION)
                            .putExtra(com.emux.terminal.TerminalService.EXTRA_SESSION_ID, s.id))
                    }
                }
                // 2) wipe on a worker thread (thousands of files - never the
                //    main looper), after a short grace period so the child
                //    processes are gone.
                Thread(Runnable {
                    runCatching {
                        Thread.sleep(2_500L)
                        val distros = com.emux.core.FsLayout.distrosDir(app)
                        if (distros.isDirectory) distros.deleteRecursively()
                        com.emux.core.FsLayout.prefixFile(app).delete()
                        val legacy = java.io.File(com.emux.core.FsLayout.root(app), "linuxroot")
                        if (legacy.isDirectory) legacy.deleteRecursively()
                        com.emux.EmuXLog.i("rootfs reset: distro trees + stamp deleted (home kept)")
                    }.onFailure { t ->
                        com.emux.EmuXLog.e("rootfs reset delete failed", t)
                    }
                    activity.runOnUiThread {
                        // 3) back to the main screen: its startup check now
                        //    sees no rootfs and shows the Install pane - the
                        //    full existing install machinery (WorkManager +
                        //    in-process fallback + progress UI) takes over.
                        runCatching {
                            activity.startActivity(android.content.Intent(activity,
                                com.emux.MainActivity::class.java)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                            activity.finish()
                        }
                        android.widget.Toast.makeText(app,
                            "Linux system deleted - tap Install for a fresh copy",
                            android.widget.Toast.LENGTH_LONG).show()
                    }
                }, "emux-rootfs-reset").start()
            }.onFailure { t ->
                com.emux.EmuXLog.e("rootfs reset failed", t)
                android.widget.Toast.makeText(app,
                    "Reset failed: " + t.javaClass.simpleName,
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }.onFailure { t ->
        com.emux.EmuXLog.e("rootfs reset dialog failed", t)
        android.widget.Toast.makeText(app,
            "Could not open the reset dialog", android.widget.Toast.LENGTH_LONG).show()
    }
}


/**
 * v0.2.143: Android 12+ child-process limit (see core/PhantomProcs) - live
 * status, the one-time fix for this Android version, and a root shortcut.
 * Framework dialog on an Activity context, like resetRootfs.
 */
internal fun showPhantomLimitDialog(activity: android.app.Activity) {
    val app = activity.applicationContext
    runCatching {
        val pp = com.emux.core.PhantomProcs
        val hasSu = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/debug/bin/su")
            .any { java.io.File(it).canExecute() }
        val b = android.app.AlertDialog.Builder(activity,
            android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Android child-process limit")
            .setMessage(pp.statusLine(app) + "\n\n" + pp.advice())
            .setPositiveButton("Copy adb command") { _, _ ->
                runCatching {
                    val cm = app.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("adb", pp.adbCommands()))
                    android.widget.Toast.makeText(app, "adb command copied",
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Close", null)
        if (hasSu) {
            b.setNeutralButton("Apply with root") { _, _ ->
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    val ok = runCatching {
                        val rm = com.emux.core.RootManager(app)
                        rm.detect()
                        pp.disableWithRoot(rm)
                    }.getOrDefault(false)
                    activity.runOnUiThread {
                        android.widget.Toast.makeText(app,
                            if (ok) "Child-process limit lifted - restart the desktop"
                            else "Root did not apply it - use the adb command instead",
                            android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
        } else if (android.os.Build.VERSION.SDK_INT >= 34) {
            b.setNeutralButton("Developer options") { _, _ ->
                runCatching {
                    activity.startActivity(android.content.Intent(
                        android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                }.onFailure {
                    android.widget.Toast.makeText(app,
                        "Turn on Developer options first (tap Build number 7 times)",
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
        b.show()
    }.onFailure { t ->
        com.emux.EmuXLog.e("child-process limit dialog failed", t)
        android.widget.Toast.makeText(app, "Could not open this setting",
            android.widget.Toast.LENGTH_LONG).show()
    }
}

/**
 * v0.2.138 SETTINGS-WM FIX: an explicit Desktop pick that is not installed in
 * the ACTIVE distro used to reach emux-x11 and silently fall back to openbox,
 * so switching to Xfce "did nothing" while Openbox kept starting. Auto is
 * always accepted (DesktopService.defaultWmCommand() only names binaries it
 * probed). The pick's name matches emux-x11's $1 (mate-session, startxfce4,
 * startlxqt, lxsession...), so a plain usr/bin check mirrors the launcher.
 */
private fun wmChoiceValid(
    fragment: androidx.preference.PreferenceFragmentCompat,
    newValue: Any?,
): Boolean {
    val v = newValue as? String ?: return false
    if (v == "auto") return true
    val ctx = fragment.requireContext().applicationContext
    val ok = runCatching {
        java.io.File(com.emux.core.FsLayout.linuxRoot(ctx), "usr/bin/$v").isFile ||
        java.io.File(com.emux.core.FsLayout.linuxRoot(ctx), "bin/$v").isFile
    }.getOrDefault(false)
    if (!ok) {
        android.widget.Toast.makeText(
            ctx,
            "$v is not installed in the Linux system yet. Install it in the terminal first " +
                "(Debian/Ubuntu: apt install xfce4 | Alpine: apk add xfce4), " +
                "then use 'Restart desktop now'.",
            android.widget.Toast.LENGTH_LONG
        ).show()
    }
    return ok
}
