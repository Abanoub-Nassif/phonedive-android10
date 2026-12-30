package app.phonedive

import androidx.annotation.RequiresApi
import java.io.File
import java.util.Locale
import android.Manifest
import android.app.Activity
import androidx.core.content.FileProvider
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.progressindicator.LinearProgressIndicator
import android.app.AlertDialog
import android.app.StatusBarManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.service.quicksettings.TileService
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.view.HapticFeedbackConstants
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Sunlit Sky & Origami Control Hub combining Mobile Dive's airy gradients and glass craft
 * with PhoneDive's own App Icon sky-blue, sunlit gold, and coral-amber styling.
 */
class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var memory: Memory
    private lateinit var chatGptAuth: ChatGptAuth
    private lateinit var skydiveAuth: SkydiveAuth
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var skyDrawable: DiveSkyDrawable
    private lateinit var heroCloud: DiveCloudView
    private lateinit var heroHeadline: TextView
    private lateinit var statusDot: View
    private lateinit var statusBadge: TextView
    private lateinit var settingsToggleBtn: ImageView
    private lateinit var settingsDoneBtn: TextView
    private lateinit var cockpitPage: LinearLayout
    private lateinit var settingsPage: LinearLayout
    private lateinit var heroChips: LinearLayout
    private lateinit var statusPill: LinearLayout
    private lateinit var dock: LinearLayout
    private lateinit var suggestionRow: LinearLayout
    private lateinit var privacyLine: TextView
    private var practiceStarted = false
    private lateinit var setupBanner: LinearLayout
    private lateinit var updateBox: LinearLayout
    private var updateStatus: TextView? = null
    private lateinit var cockpitMain: LinearLayout
    private var showKeyEntry = false
    private var pendingRequest: String? = null
    private var showMoreAi = false
    private var checkingKey = false
    private lateinit var faultCardBox: LinearLayout
    private lateinit var pageScroll: ScrollView
    /** Android 13 and later. Older versions call [onBackPressed]. */
    @get:RequiresApi(33)
    private val settingsBackCallback by lazy { OnBackInvokedCallback { setSettingsVisible(false) } }
    private var backCallbackRegistered = false
    private lateinit var shortcutTipBox: LinearLayout
    private lateinit var startButton: Button
    private lateinit var permList: LinearLayout
    private lateinit var optionalPermList: LinearLayout
    private lateinit var appLangBar: LinearLayout
    private lateinit var appLangHint: TextView
    private lateinit var providerChips: LinearLayout
    private lateinit var providerConfig: LinearLayout
    private lateinit var micBar: LinearLayout
    private lateinit var micHint: TextView
    private lateinit var busyBar: LinearLayout
    private lateinit var busyHint: TextView
    private lateinit var langBar: LinearLayout
    private lateinit var langHint: TextView
    private lateinit var pauseBar: LinearLayout
    private lateinit var pauseHint: TextView
    private lateinit var ttsBar: LinearLayout
    private lateinit var ttsExtra: LinearLayout
    private lateinit var macrosContainer: LinearLayout
    private lateinit var notesContainer: LinearLayout
    private lateinit var advancedBody: LinearLayout
    private lateinit var advancedToggle: TextView
    private var showingSettings = false
    private var pendingStartAfterMicGrant = false
    private var openSheet: com.google.android.material.bottomsheet.BottomSheetDialog? = null
    /** Every dialog currently on screen, so a rotation does not leave one behind on a dead activity. */
    private val liveDialogs = ArrayList<android.app.Dialog>()

    /** Shows a builder's dialog and keeps it until it is dismissed, so a rotation can close it. */
    private fun android.app.AlertDialog.Builder.showTracked(): android.app.AlertDialog {
        val d = create()
        liveDialogs += d
        d.setOnDismissListener { liveDialogs -= d }
        d.show()
        return d
    }
    private var micBlocked = false
    private val refreshTick = android.os.Handler(android.os.Looper.getMainLooper())
    private val refreshBurst = Runnable { runOnUiThread { refresh() } }
    /** The key the OpenRouter credit was asked for, so a pasted key warms up but a render does not. */
    private var creditWarmKey: String? = null

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()

    // PhoneDive AppIcon-derived sunlit Sky & Origami Palette
    private val bgPage = DivePalette.SKY_SHEET
    private val bgCard = DivePalette.CARD_FILL
    private val bgField = DivePalette.FIELD_FILL
    private val strokeSubtle = DivePalette.HAIRLINE
    private val textPrimary = DivePalette.INK
    private val textMuted = DivePalette.DETAIL
    private val textHint = DivePalette.MUTED
    private val accentBlue = DivePalette.SKY_BLUE
    private val accentGreen = DivePalette.SEA
    private val accentRed = DivePalette.CORAL_DEEP
    // The app's own dialog theme, not the platform's: a platform dialog in a navy app reads as a
    // window from another program.
    private val dialogTheme = R.style.Theme_PhoneDive_Dialog

    override fun attachBaseContext(newBase: Context) {
        val lang = Prefs(newBase).appLanguage
        super.attachBaseContext(Strings.localizedContext(newBase, lang))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SHOWING_SETTINGS, showingSettings)
        outState.putString(STATE_PENDING_REQUEST, pendingRequest)
        outState.putBoolean(STATE_PENDING_MIC_START, pendingStartAfterMicGrant)
        outState.putBoolean(STATE_PROJECTION_ASKED, projectionAskedThisSession)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingRequest = savedInstanceState?.getString(STATE_PENDING_REQUEST)
        pendingStartAfterMicGrant = savedInstanceState?.getBoolean(STATE_PENDING_MIC_START) == true
        projectionAskedThisSession = savedInstanceState?.getBoolean(STATE_PROJECTION_ASKED) == true
        applyLightEdgeToEdge(this)
        prefs = Prefs(this)
        memory = Memory(this)
        // A build that is already running, or one from an older version, never stays on the disk.
        // It is a file walk, so it runs off the UI thread.
        scope.launch { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { tidyUpdateFolder() } }
        chatGptAuth = ChatGptAuth(prefs)
        skydiveAuth = SkydiveAuth(prefs)
        showingSettings = savedInstanceState?.getBoolean(STATE_SHOWING_SETTINGS, false) ?: false

        val isRtl = Strings.isRtl(prefs.appLanguage)
        window.decorView.layoutDirection = if (isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        skyDrawable = DiveSkyDrawable(calm = showingSettings)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = if (isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            clipChildren = false
            clipToPadding = false
            // The window insets are added on top of these (see the inset listener below), so these are
            // the resting gaps, not the final ones.
            setPadding(dp(20f), dp(12f), dp(20f), dp(16f))
        }

        // ---- Top Airy Header ----
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val brandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        brandRow.addView(DiveGliderView(this), LinearLayout.LayoutParams(dp(30f), dp(30f)).apply { marginEnd = dp(8f) })
        brandRow.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            // The header row shares 360dp with a 30dp mark and the status pill; at 22sp the name had
            // no room and pushed the row wider than the screen.
            textSize = 20f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            letterSpacing = 0f
            setTextColor(textPrimary)
            setTypeface(typeface, Typeface.BOLD)
        })
        header.addView(brandRow)

        statusPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(11f), dp(6f), dp(13f), dp(6f))
            background = diveCardDrawable(d, 999f)
            applySkyElevation(3f)
        }
        statusDot = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accentGreen) }
        }
        statusBadge = TextView(this).apply {
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(textPrimary)
            setPaddingRelative(dp(7f), 0, 0, 0)
        }
        statusPill.addView(statusDot, LinearLayout.LayoutParams(dp(8f), dp(8f)))
        statusPill.addView(statusBadge)
        header.addView(statusPill, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8f) })

        settingsDoneBtn = TextView(this).apply {
            text = getString(R.string.action_done)
            textSize = 14f
            gravity = Gravity.CENTER
            minHeight = dp(44f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(accentBlue)
            setPadding(dp(18f), 0, dp(18f), 0)
            background = diveCardDrawable(d, 999f)
            applySkyElevation(3f)
            setOnClickListener { setSettingsVisible(false) }
        }
        header.addView(settingsDoneBtn)
        settingsToggleBtn = iconView(R.drawable.ic_settings, textPrimary).apply {
            contentDescription = getString(R.string.action_settings)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            setPadding(dp(11f), dp(11f), dp(11f), dp(11f))
            background = diveCardDrawable(d, 999f)
            applySkyElevation(3f)
            // The status pill already carries an end margin, but the gear needs its own: the two were
            // touching on a 720px-wide screen in both languages.
            layoutParams = LinearLayout.LayoutParams(dp(44f), dp(44f)).apply { marginStart = dp(8f) }
            setOnClickListener { setSettingsVisible(true) }
        }
        header.addView(settingsToggleBtn)
        root.addView(header, lp(bottom = 14))

        // ==================== PAGE 1: CLEAN 1-SCREEN SUNLIT COCKPIT ====================
        cockpitPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        // Compact Setup Card (ONLY shown while required permissions or keep-alive need attention)
        setupBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        cockpitPage.addView(setupBanner, lp(bottom = 14))
        updateBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; clipChildren = false; clipToPadding = false }
        cockpitPage.addView(updateBox, 0, lp())
        // The main controls show only after the required setup steps.
        cockpitMain = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        // Airy Hero Stage (floating DiveCloud + Origami Glider + crisp headline + capsule CTA)
        val heroStage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(4f), 0, dp(4f))
        }
        heroCloud = DiveCloudView(this)
        heroStage.addView(heroCloud, LinearLayout.LayoutParams(dp(184f), dp(184f)).apply { bottomMargin = dp(6f) })

        heroHeadline = TextView(this).apply {
            text = getString(R.string.hero_headline_ready)
            textSize = 28f
            letterSpacing = 0f
            gravity = Gravity.CENTER
            setTextColor(textPrimary)
            setTypeface(typeface, Typeface.BOLD)
        }
        heroStage.addView(heroHeadline, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16f) })

        // What the next session uses. Each chip changes its own setting.
        heroChips = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        heroStage.addView(heroChips, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(22f) })

        startButton = pillButton(getString(R.string.btn_start_diving), accentBlue, large = true) { handleStartOrStopTap() }
        heroStage.addView(startButton, LinearLayout.LayoutParams(-1, -2))
        cockpitMain.addView(heroStage, lp(bottom = 14))

        // Actionable Coded Session Fault Card (PD-60..PD-65)
        faultCardBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        cockpitMain.addView(faultCardBox, lp(bottom = 14))

        // Slim one-time tip: adds the Quick Settings tile
        shortcutTipBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
        cockpitMain.addView(shortcutTipBox, lp())

        // Dock at the bottom of the screen: suggestions and the command field
        dock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = root.layoutDirection
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(4f), 0, 0)
        }
        suggestionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            // Symmetric padding: the first and last chip are never clipped at either edge.
            setPaddingRelative(dp(20f), 0, dp(20f), 0)
        }
        // One swipeable row of chips sized to their text: no wrapping, no clipping, one fixed height.
        // It sits with the hero, not in the dock: at the bottom it left about 150dp of empty sky between
        // the start button and the row that belongs to it.
        cockpitMain.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            addView(suggestionRow)
        }, LinearLayout.LayoutParams(-1, dp(52f)).apply { bottomMargin = dp(8f) })
        val runWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(20f), dp(6f), dp(6f), dp(6f))
            background = diveCardDrawable(d, 999f, DivePalette.HAIRLINE, bgField)
            applySkyElevation(6f)
        }
        val quickInput = EditText(this).apply {
            hint = getString(R.string.hint_quick_command)
            setHintTextColor(textHint)
            setTextColor(textPrimary)
            textSize = 14.5f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            background = null
            setPaddingRelative(0, dp(9f), dp(8f), dp(9f))
        }
        val runBtn = iconView(R.drawable.ic_send, Color.WHITE).apply {
            contentDescription = getString(R.string.btn_run)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            setPadding(dp(11f), dp(11f), dp(11f), dp(11f))
            background = diveGradientPill(d, DivePalette.SKY_START, DivePalette.SKY_DEEP, 999f)
            // Dimmed is not disabled: the button took the tap and did nothing with it.
            alpha = 0.4f
            isEnabled = false
            setOnClickListener {
                val t = quickInput.text.toString().trim()
                if (t.isEmpty()) return@setOnClickListener
                val svc = AgentService.instance ?: run {
                    Toast.makeText(this@MainActivity, getString(R.string.toast_enable_controls_first), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                quickInput.setText("")
                submitRequest(svc, t)
            }
        }
        quickInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val empty = s.isNullOrBlank()
                runBtn.alpha = if (empty) 0.4f else 1f
                runBtn.isEnabled = !empty
            }
        })
        quickInput.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_GO || id == EditorInfo.IME_ACTION_DONE) { runBtn.performClick(); true } else false
        }
        runWrap.addView(quickInput, LinearLayout.LayoutParams(0, -2, 1f))
        runWrap.addView(runBtn, LinearLayout.LayoutParams(dp(44f), dp(44f)))
        dock.addView(runWrap, LinearLayout.LayoutParams(-1, -2).apply { marginStart = dp(16f); marginEnd = dp(16f) })
        privacyLine = TextView(this).apply {
            textSize = 12.5f
            setTextColor(0xFF9BB0CC.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
        }
        dock.addView(privacyLine)

        cockpitPage.addView(cockpitMain)
        // The hero sits in the middle of the free space on a tall screen.
        root.addView(cockpitPage, LinearLayout.LayoutParams(-1, 0, 1f))

        // ==================== PAGE 2: SETTINGS (ALL CONFIG, KEYS, VOICE, PERMISSIONS) ====================
        settingsPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            clipChildren = false
            clipToPadding = false
            // Room under the last row, so nothing is clipped by the bottom edge or the dock.
            setPadding(0, 0, 0, dp(72f))
        }
        // ---- Section 0: App Language ----
        settingsPage.addView(sectionLabel(getString(R.string.section_app_language)), lp(bottom = 8))
        val appLangCard = card()
        appLangCard.addView(rowLabel(getString(R.string.label_app_language)), lp(bottom = 6))
        appLangBar = segmentedContainer()
        appLangCard.addView(appLangBar, lp(bottom = 6))
        appLangHint = mutedText("")
        appLangCard.addView(appLangHint)
        settingsPage.addView(appLangCard, lp(bottom = 18))

        // ---- Section 1: Model ----
        settingsPage.addView(sectionLabel(getString(R.string.section_model)), lp(bottom = 8))
        val modelCard = card()
        providerChips = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        providerConfig = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10f), 0, 0)
        }
        modelCard.addView(providerChips)
        modelCard.addView(providerConfig)
        settingsPage.addView(modelCard, lp(bottom = 18))

        // ---- Section 2: Voice & Input ----
        settingsPage.addView(sectionLabel(getString(R.string.section_voice)), lp(bottom = 8))
        val voiceCard = card()
        voiceCard.addView(rowLabel(getString(R.string.label_listening)), lp(bottom = 6))
        micBar = segmentedContainer()
        voiceCard.addView(micBar, lp(bottom = 6))
        micHint = mutedText("")
        voiceCard.addView(micHint, lp(bottom = 14))
        voiceCard.addView(rowLabel(getString(R.string.busy_label)), lp(bottom = 6))
        busyBar = segmentedContainer()
        voiceCard.addView(busyBar, lp(bottom = 6))
        busyHint = mutedText("")
        voiceCard.addView(busyHint, lp(bottom = 14))

        voiceCard.addView(rowLabel(getString(R.string.label_voice_language)), lp(bottom = 6))
        langBar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        voiceCard.addView(langBar, lp(bottom = 6))
        langHint = mutedText("")
        voiceCard.addView(langHint, lp(bottom = 14))

        voiceCard.addView(rowLabel(getString(R.string.label_pause_sentence)), lp(bottom = 6))
        pauseBar = segmentedContainer()
        voiceCard.addView(pauseBar, lp(bottom = 6))
        pauseHint = mutedText("")
        voiceCard.addView(pauseHint, lp(bottom = 14))

        voiceCard.addView(rowLabel(getString(R.string.label_spoken_replies)), lp(bottom = 6))
        ttsBar = segmentedContainer()
        voiceCard.addView(ttsBar, lp(bottom = 6))
        ttsExtra = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        voiceCard.addView(ttsExtra, lp(bottom = 8))

        voiceCard.addView(divider(), lp(top = 4, bottom = 6))
        voiceCard.addView(switchRow(getString(R.string.switch_volume_ptt), prefs.volumePtt) {
            prefs.volumePtt = it
            AgentService.instance?.applyKeyFiltering()
        })
        voiceCard.addView(switchRow(getString(R.string.switch_quiet_after_actions), prefs.quietAfterActions) { prefs.quietAfterActions = it })
        voiceCard.addView(mutedText(getString(R.string.hint_quiet_after_actions)), lp(bottom = 8))
        if (Build.VERSION.SDK_INT >= 33) {
            voiceCard.addView(switchRow(getString(R.string.switch_native_aec), prefs.nativeAecEnabled) {
                prefs.nativeAecEnabled = it
                AgentService.instance?.applySettings()
            })
            voiceCard.addView(mutedText(getString(R.string.hint_native_aec)), lp(bottom = 8))
        }
        voiceCard.addView(switchRow(getString(R.string.switch_quiet_auto_end), prefs.quietAutoEnd) { prefs.quietAutoEnd = it })
        voiceCard.addView(mutedText(getString(R.string.hint_quiet_auto_end)), lp(bottom = 8))
        voiceCard.addView(switchRow(getString(R.string.switch_yolo_mode), prefs.yoloMode) {
            prefs.yoloMode = it
            AgentService.instance?.applySettings()
            refresh()
        })
        voiceCard.addView(mutedText(getString(R.string.hint_yolo_mode)), lp(bottom = 6))
        settingsPage.addView(voiceCard, lp(bottom = 18))

        // ---- Section 2b: Privacy (private apps, log, bridge token) ----
        settingsPage.addView(sectionLabel(getString(R.string.section_privacy)), lp(bottom = 8))
        val privacyCard = card()
        privacyCard.addView(rowLabel(getString(R.string.label_private_apps)), lp(bottom = 6))
        privateAppsLabel = mutedText("")
        privacyCard.addView(privateAppsLabel, lp(bottom = 6))
        privacyCard.addView(setupLink(getString(R.string.btn_pick_private_apps)) { pickPrivateApps() }, lp(bottom = 4))
        // The default list cannot know which bank or wallet is installed: the phone answers that.
        privacyCard.addView(setupLink(getString(R.string.btn_add_bank_apps)) { addBankApps() }, lp(bottom = 4))
        privacyCard.addView(mutedText(getString(R.string.hint_private_apps)), lp(bottom = 10))
        privacyCard.addView(setupLink(getString(R.string.btn_clear_log)) {
            L.clear()
            Toast.makeText(this, getString(R.string.toast_log_cleared), Toast.LENGTH_SHORT).show()
        }, lp(bottom = 4))
        privacyCard.addView(setupLink(getString(R.string.label_bridge_token)) { copyBridgeToken() }, lp(bottom = 2))
        privacyCard.addView(mutedText(getString(R.string.hint_bridge_token)))
        settingsPage.addView(privacyCard, lp(bottom = 18))
        updatePrivateAppsLabel()
        addRulesSection()

        // ---- Section 3: Access (Required + Keep Alive) ----
        settingsPage.addView(sectionLabel(getString(R.string.section_required_access)), lp(bottom = 8))
        val accessCard = card()
        permList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        accessCard.addView(permList)
        settingsPage.addView(accessCard, lp(bottom = 14))

        settingsPage.addView(sectionLabel(getString(R.string.section_optional_shortcuts)), lp(bottom = 8))
        val optAccessCard = card()
        optionalPermList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        optAccessCard.addView(optionalPermList)
        settingsPage.addView(optAccessCard, lp(bottom = 18))

        // ---- Section 4: Routines & More ----
        advancedToggle = TextView(this).apply {
            text = getString(R.string.advanced_toggle_closed)
            textSize = 13.5f
            setTextColor(textMuted)
            setPadding(dp(4f), dp(6f), dp(4f), dp(10f))
        }
        settingsPage.addView(advancedToggle)

        advancedBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        advancedToggle.setOnClickListener {
            val show = advancedBody.visibility != View.VISIBLE
            advancedBody.visibility = if (show) View.VISIBLE else View.GONE
            advancedToggle.text = getString(if (show) R.string.advanced_toggle_open else R.string.advanced_toggle_closed)
        }

        // Capabilities card inside collapsible section
        val capCard = card()
        capCard.addView(switchRow(getString(R.string.cap_teleport), prefs.teleportEnabled) { prefs.teleportEnabled = it })
        capCard.addView(switchRow(getString(R.string.cap_som), prefs.setOfMarks) { prefs.setOfMarks = it })
        capCard.addView(switchRow(getString(R.string.cap_macro), prefs.macroReplayEnabled) { prefs.macroReplayEnabled = it })
        capCard.addView(switchRow(getString(R.string.cap_brain), prefs.phoneBrainEnabled) { prefs.phoneBrainEnabled = it })
        capCard.addView(switchRow(getString(R.string.cap_fast_capture), prefs.fastScreenCapture) { prefs.fastScreenCapture = it })
        capCard.addView(mutedText(if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
            getString(R.string.hint_fast_capture_old_android) else getString(R.string.hint_fast_capture)), lp(bottom = 8))
        projectionStatusText = mutedText("")
        capCard.addView(projectionStatusText, lp(bottom = 6))
        capCard.addView(setupLink(getString(R.string.action_share_screen)) { requestProjectionNow() }, lp(bottom = 8))
        updateProjectionStatus()
        capCard.addView(setupLink(getString(R.string.test_repeat)) {
            setSettingsVisible(false, sync = false)
            repeatTap = true
            refresh()
            setupBanner.post { setupBanner.requestRectangleOnScreen(android.graphics.Rect(0, 0, setupBanner.width, setupBanner.height)) }
        }, lp(bottom = 2))
        capCard.addView(setupLink(getString(R.string.speedcheck_open)) {
            startActivity(Intent(this, SpeedCheckActivity::class.java))
        }, lp(bottom = 2))
        capCard.addView(setupLink(getString(R.string.tap_test_open)) {
            startActivity(Intent(this, TapTestActivity::class.java))
        }, lp(bottom = 2))
        capCard.addView(setupLink(getString(R.string.setup_help)) { showHelpDialog() }, lp(bottom = 8))
        val langField = cleanInput(getString(R.string.hint_speech_languages), prefs.languages)
        langField.setOnFocusChangeListener { _, has ->
            if (!has) prefs.languages = langField.text.toString().replace(" ", "").ifEmpty { "en-US,ar-JO" }
        }
        capCard.addView(langField, lp(top = 8))
        advancedBody.addView(capCard, lp(bottom = 14))

        // Teach-by-Showing card
        val routineCard = card()
        routineCard.addView(rowLabel(getString(R.string.label_routines)), lp(bottom = 8))
        val recRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val macroName = cleanInput(getString(R.string.hint_name), "")
        val recBtn = TextView(this).apply {
            text = getString(R.string.btn_record); textSize = 13f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = rounded(accentRed, 12f)
            setOnClickListener {
                val svc = AgentService.instance ?: run {
                    Toast.makeText(this@MainActivity, getString(R.string.toast_enable_controls_first), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val name = macroName.text.toString().trim().ifEmpty { getString(R.string.routine_default_name, memory.allMacros().size + 1) }
                macroName.setText("")
                svc.startRecordingMacro(name)
                moveTaskToBack(true)
            }
        }
        recRow.addView(macroName, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8f) })
        recRow.addView(recBtn)
        routineCard.addView(recRow, lp(bottom = 8))
        macrosContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        routineCard.addView(macrosContainer)
        advancedBody.addView(routineCard, lp(bottom = 14))

        // Per-App Notes card
        val noteCard = card()
        noteCard.addView(rowLabel(getString(R.string.label_app_notes)), lp(bottom = 8))
        val noteApp = cleanInput(getString(R.string.hint_app_or_global), "global")
        val noteText = cleanInput(getString(R.string.hint_note), "")
        noteCard.addView(noteApp, lp(bottom = 6))
        val saveNoteRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val saveNoteBtn = TextView(this).apply {
            text = getString(R.string.btn_add); textSize = 13f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = rounded(accentBlue, 12f)
            setOnClickListener {
                memory.setAppNote(noteApp.text.toString(), noteText.text.toString())
                noteText.setText("")
                renderMemory()
            }
        }
        saveNoteRow.addView(noteText, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8f) })
        saveNoteRow.addView(saveNoteBtn)
        noteCard.addView(saveNoteRow, lp(bottom = 8))
        notesContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        noteCard.addView(notesContainer)
        advancedBody.addView(noteCard)

        settingsPage.addView(advancedBody)
        settingsPage.addView(pillButton(getString(R.string.update_check_btn), accentBlue) { checkForUpdate(asked = true) }, lp(top = 14))
        updateStatus = mutedText(getString(R.string.update_version_fmt, BuildConfig.VERSION_NAME))
        settingsPage.addView(updateStatus, lp(top = 6))
        root.addView(settingsPage)

        pageScroll = ScrollView(this).apply {
            // The page scrolls; a system scrollbar drawn over the sky is noise nobody asked for.
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            clipChildren = false
            clipToPadding = false
            addView(root)
        }
        val frame = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = skyDrawable
            addView(pageScroll, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(dock, LinearLayout.LayoutParams(-1, -2))
        }
        // WindowInsetsCompat answers the same question on every version, so the hand-written
        // pre-API-30 branch is gone.
        // The page padding is set once here, not on every inset change.
        root.setPadding(dp(20f), dp(12f), dp(20f), dp(16f))
        frame.setOnApplyWindowInsetsListener { v, insets ->
            val compat = androidx.core.view.WindowInsetsCompat.toWindowInsetsCompat(insets, v)
            val bars = compat.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout()
            )
            // On API 29 adjustResize already shrinks the window for the keyboard, so adding the ime
            // inset there would push the dock up twice. Only R+ reports an inset it does not apply.
            val keyboard = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                compat.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom
            } else 0
            v.setPadding(0, bars.top, 0, maxOf(bars.bottom, keyboard))
            insets
        }
        setContentView(frame)
        setSettingsVisible(showingSettings, sync = false)
        CrashLog.showIfAny(this)
    }

    private fun setSettingsVisible(show: Boolean, sync: Boolean = true) {
        showingSettings = show
        skyDrawable.setCalmMode(show)
        cockpitPage.visibility = if (show) View.GONE else View.VISIBLE
        settingsPage.visibility = if (show) View.VISIBLE else View.GONE
        settingsToggleBtn.visibility = if (show) View.GONE else View.VISIBLE
        settingsDoneBtn.visibility = if (show) View.VISIBLE else View.GONE
        if (Build.VERSION.SDK_INT < 33) {
            // onBackPressed closes the settings.
        } else if (show && !backCallbackRegistered) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                settingsBackCallback,
            )
            backCallbackRegistered = true
        } else if (!show && backCallbackRegistered) {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(settingsBackCallback)
            backCallbackRegistered = false
        }
        if (sync) {
            refresh()
            pageScroll.post { pageScroll.scrollTo(0, 0) }
        }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (showingSettings) {
            setSettingsVisible(false)
        } else {
            super.onBackPressed()
        }
    }

    /** True when the PROJECT_MEDIA app-op is allowed (adb appops), so the system grants silently. */
    private fun projectionAppOpAllowed(): Boolean = runCatching {
        val ops = getSystemService(android.app.AppOpsManager::class.java) ?: return false
        ops.unsafeCheckOpNoThrow("android:project_media", android.os.Process.myUid(), packageName) ==
            android.app.AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    private fun updateProjectionStatus() {
        if (!::projectionStatusText.isInitialized) return
        val active = AgentService.instance?.projectionStream?.isActive == true
        projectionStatusText.text = when {
            active -> getString(R.string.share_state_active)
            projectionAppOpAllowed() -> getString(R.string.share_state_appops)
            prefs.projectionLastError.isNotEmpty() -> getString(R.string.share_state_last_fmt, prefs.projectionLastError)
            else -> getString(R.string.share_state_off)
        }
    }

    /** Settings button: ask for screen sharing at any time, even while a session is running. */
    private fun requestProjectionNow() {
        val mgr = getSystemService(android.media.projection.MediaProjectionManager::class.java)
        if (mgr == null) {
            prefs.projectionLastError = getString(R.string.projection_unavailable)
            updateProjectionStatus()
            return
        }
        prefs.projectionLastError = ""
        // Sharing the screen from settings asks for the screen only: no session, no microphone.
        if (!shareRequest.begin(prefs.provider, false, null)) {
            prefs.projectionLastError = getString(R.string.projection_already_open)
            updateProjectionStatus()
            return
        }
        val launched = runCatching { startActivityForResult(wholeScreenRequest(mgr), REQ_MEDIA_PROJECTION) }.isSuccess
        if (!launched) {
            shareRequest.finish(prefs.provider, false, false)
            prefs.projectionLastError = getString(R.string.projection_dialog_failed)
            updateProjectionStatus()
            Toast.makeText(this, R.string.share_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun handleStartOrStopTap() {
        val svc = AgentService.instance ?: run {
            openAccessibilitySettings()
            return
        }
        if (svc.sessionOn) {
            pendingRequest = null
            svc.endSession("hub")
            refresh()
            return
        }
        if (!prefs.hasActiveCredentials) {
            refresh()
            return
        }
        val wantVoice = prefs.micMode != "type"
        val hasMic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (wantVoice && !hasMic) {
            pendingStartAfterMicGrant = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC_AND_START)
            return
        }
        launchSessionWithOptionalProjection(svc, wantVoice)
    }

    private fun submitRequest(svc: AgentService, text: String) {
        if (!svc.sessionOn) {
            pendingRequest = text
            launchSessionWithOptionalProjection(svc, false)
        } else {
            moveTaskToBack(true)
            svc.agent.handle(text)
        }
    }

    private fun deliverPending(svc: AgentService) {
        val text = pendingRequest ?: return
        // Cleared only when it is really delivered: without a session the request stays for the next one.
        if (svc.sessionOn) {
            pendingRequest = null
            svc.agent.handle(text)
        }
    }

    /** Asks for the whole screen only. With one shared app, PhoneDive would see nothing in other apps. */
    private fun wholeScreenRequest(mgr: android.media.projection.MediaProjectionManager): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mgr.createScreenCaptureIntent(
                android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay(),
            )
        } else {
            mgr.createScreenCaptureIntent()
        }

    private fun launchSessionWithOptionalProjection(svc: AgentService, wantVoice: Boolean) {
        // A new session starts a new conversation with the system: Android 10 asks again, like any
        // screen recorder. Declining only means "no pictures for this session", nothing else.
        if (!svc.sessionOn) projectionAskedThisSession = false
        val needsImages = Build.VERSION.SDK_INT < Build.VERSION_CODES.R && !projectionAskedThisSession
        val wantProjection = ((prefs.provider == "skydive" && prefs.skydiveSignedIn) || prefs.fastScreenCapture || needsImages) &&
            !svc.projectionStream.isActive && svc.pendingProjectionIntent == null
        if (wantProjection) {
            if (needsImages) projectionAskedThisSession = true
            val mgr = getSystemService(android.media.projection.MediaProjectionManager::class.java)
            // The request is not dropped here: the session has not started yet, and the permission
            // answer may still arrive. deliverPending() clears it once it is handed to the agent.
            val request = pendingRequest
            if (!shareRequest.begin(prefs.provider, wantVoice, request)) return
            if (mgr == null || runCatching {
                    startActivityForResult(wholeScreenRequest(mgr), REQ_MEDIA_PROJECTION)
                }.isFailure) {
                shareRequest.finish(prefs.provider, false, false)
                pendingRequest = null
                Toast.makeText(this, R.string.share_failed, Toast.LENGTH_LONG).show()
            }
            return
        }
        svc.startSession(listenNow = wantVoice)
        moveTaskToBack(true)
        deliverPending(svc)
        refresh()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_MEDIA_PROJECTION) {
            val granted = resultCode == RESULT_OK && data != null
            val request = shareRequest.finish(prefs.provider, granted, data != null)
            val svc = AgentService.instance
            prefs.projectionLastError = when {
                granted -> ""
                data == null && resultCode == RESULT_OK -> getString(R.string.projection_granted_no_data)
                else -> getString(R.string.projection_declined)
            }
            if (!granted || data == null) {
                android.util.Log.w("PhoneDive", "screen sharing not granted (result=$resultCode, data=${data != null})")
                Toast.makeText(this, R.string.share_cancelled, Toast.LENGTH_LONG).show()
                // Refusing the share finishes the request: it never runs in a later session. The words
                // are handed back to him in the command bar instead of being thrown away.
                val kept = pendingRequest
                pendingRequest = null
                if (!kept.isNullOrBlank()) AgentService.instance?.overlay?.showCommandBarWith(kept)
                updateProjectionStatus()
                return
            }
            if (svc == null) {
                prefs.projectionLastError = getString(R.string.projection_no_service)
                pendingRequest = null
                updateProjectionStatus()
                return
            }
            if (svc.sessionOn || request == null) {
                // Asked from Settings (or a re-grant while running): attach the stream to the live session.
                svc.attachProjection(data)
                // The session is live now, so anything waiting is handed over here.
                deliverPending(svc)
                updateProjectionStatus()
                refresh()
                return
            }
            request.text?.let { pendingRequest = it }
            svc.startSession(listenNow = request.voice && prefs.micMode != "type", projectionIntent = data)
            moveTaskToBack(true)
            deliverPending(svc)
            refresh()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC_AND_START && pendingStartAfterMicGrant) {
            pendingStartAfterMicGrant = false
            val granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (!granted) { refresh(); return }
            AgentService.instance?.let { svc ->
                launchSessionWithOptionalProjection(svc, prefs.micMode != "type")
            }
        }
        if (requestCode == REQ_SETUP_MIC &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED &&
            !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        ) {
            // Android does not show the dialog again after a permanent refusal.
            micBlocked = true
        }
        refresh()
    }

    /** Opens the Accessibility settings. The service brings PhoneDive back when the user turns it on. */
    private fun openAccessibilitySettings() {
        prefs.accessSetupAt = System.currentTimeMillis()
        // These extras make the Settings app scroll to the PhoneDive entry and highlight it.
        val entry = "$packageName/${AgentService::class.java.name}"
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            putExtra(":settings:fragment_args_key", entry)
            putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", entry) })
        })
    }

    private fun openAppInfo() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun isBatteryUnrestricted(): Boolean {
        val pm = getSystemService(PowerManager::class.java) ?: return true
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun requestUnrestrictedBattery() {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        try {
            startActivity(direct)
        } catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) {}
        }
    }

    override fun onResume() {
        super.onResume()
        // A burst of state changes used to rebuild ten sections per change; one rebuild 50ms after
        // the last of them is enough.
        AgentService.onStateChanged = {
            refreshTick.removeCallbacks(refreshBurst)
            refreshTick.postDelayed(refreshBurst, 300)
        }
        // The memory file is read and parsed off the UI thread, and the section is drawn once it is
        // in: drawing first showed the previous contents.
        scope.launch {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { memory.load() }
            renderMemory()
        }
        continueRestriction()
        refresh()
        checkForUpdate()
    }

    override fun onPause() {
        // The screen is not visible: a queued rebuild would run against a paused activity, and the
        // service's callback has nothing to update.
        refreshTick.removeCallbacks(refreshBurst)
        AgentService.onStateChanged = null
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { openSheet?.dismiss() }
        openSheet = null
        liveDialogs.toList().forEach { runCatching { it.dismiss() } }
        liveDialogs.clear()
        refreshTick.removeCallbacks(refreshBurst)
        UpdateDownloader.clearListeners()
        if (Build.VERSION.SDK_INT >= 33 && backCallbackRegistered) {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(settingsBackCallback)
            backCallbackRegistered = false
        }
        scope.cancel()
        super.onDestroy()
    }

    private fun refresh() {
        // The service is looked up once and setup is worked out once: both used to be repeated per call.
        val svc = AgentService.instance
        val access = svc != null
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val on = svc?.sessionOn == true
        val needsSetup = setupRequired(access, mic)

        (statusDot.background as GradientDrawable).setColor(when {
            on -> accentGreen
            !needsSetup -> accentBlue
            else -> accentRed
        })
        statusBadge.text = getString(when {
            on -> R.string.status_active
            !needsSetup -> R.string.status_ready
            else -> R.string.status_setup
        })
        // "Ready" is already the headline, so the pill shows only the other states - and the settings
        // page has its own title, where a second status next to it only crowds the row.
        statusPill.visibility = if (!showingSettings && (on || needsSetup)) View.VISIBLE else View.GONE

        heroCloud.live = on
        heroCloud.alert = AgentService.lastFault != null
        heroHeadline.text = getString(when {
            !access -> R.string.btn_enable_controls
            on -> R.string.hero_headline_active
            else -> R.string.hero_headline_ready
        })
        renderHeroChips()

        startButton.text = getString(when {
            !access -> R.string.btn_enable_controls
            on -> R.string.btn_stop_session
            else -> R.string.btn_start_diving
        })
        startButton.background = when {
            !access -> diveGradientPill(d, 0xFF47607F.toInt(), 0xFF2E425B.toInt())
            on -> diveGradientPill(d, DivePalette.DANGER_START, DivePalette.DANGER_END)
            else -> diveGradientPill(d, DivePalette.SKY_START, DivePalette.SKY_DEEP)
        }
        startButton.applySkyElevation(6f, when {
            !access -> 0x260C1E38
            on -> 0x48D93F41
            else -> 0x52218DFA
        })

        renderSetupBanner(access, mic)
        val homeReady = on || !setupRequired(access, mic)
        cockpitMain.visibility = if (homeReady) View.VISIBLE else View.GONE
        dock.visibility = if (homeReady && !showingSettings) View.VISIBLE else View.GONE
        renderFaultCard()
        renderShortcutTip(access, mic)
        renderSuggestions()
        privacyLine.text = getString(R.string.privacy_short_fmt, Assistants.provider(prefs.provider).title)
        // The settings page is a different screen: rebuilding its sections while it is hidden was most
        // of what refresh() cost on every resume. They are built when it is shown, and while it is open.
        if (showingSettings) {
            renderAppLanguageControls()
            renderProviders()
            renderVoiceControls()
            renderPermissions()
            renderMemory()
        }
    }

    private fun renderAppLanguageControls() {
        appLangBar.removeAllViews()
        listOf(
            Strings.LANG_EN to getString(R.string.lang_english),
            Strings.LANG_AR to getString(R.string.lang_arabic),
        ).forEach { (code, label) ->
            appLangBar.addView(segmentBtn(label, prefs.appLanguage == code) {
                if (prefs.appLanguage == code) return@segmentBtn
                prefs.appLanguage = code
                PhoneDiveWidget.updateAll(this)
                TileService.requestListeningState(this, ComponentName(this, StartTile::class.java))
                AgentService.instance?.applySettings()
                recreate()
            })
        }
        appLangHint.text = getString(
            if (prefs.appLanguage == Strings.LANG_AR) R.string.hint_app_language_ar else R.string.hint_app_language_en
        )
    }

    private enum class SetupStep(val titleRes: Int) {
        TEST(R.string.test_title),
        MIC(R.string.setup_step_mic),
        AI(R.string.setup_step_ai),
        BLOCK(R.string.setup_step_block),
        ACCESS(R.string.setup_step_access),
    }

    /** The user asked for the tap test in the settings. It is not a required step. */
    private var repeatTap = false

    /** The required steps in order. Type Only mode needs no microphone. */
    private fun setupSteps(access: Boolean, mic: Boolean): List<Pair<SetupStep, Boolean>> = buildList {
        if (RestrictedSettings.mayBlock(this@MainActivity)) add(SetupStep.BLOCK to (access || prefs.restrictedStage >= 2))
        add(SetupStep.ACCESS to access)
        if (repeatTap) add(SetupStep.TEST to false)
        add(SetupStep.AI to prefs.hasActiveCredentials)
        if (prefs.micMode != "type") add(SetupStep.MIC to mic)
    }

    private fun setupRequired(access: Boolean, mic: Boolean) = setupSteps(access, mic).any { !it.second }

    /** The setup shows one step at a time. The battery step is optional and comes last. */
    private fun renderSetupBanner(access: Boolean, mic: Boolean) {
        setupBanner.removeAllViews()
        val steps = setupSteps(access, mic)
        val current = steps.indexOfFirst { !it.second }
        if (current < 0) {
            if (!prefs.finishedPractice) { setupBanner.visibility = View.GONE; return }
            if (isBatteryUnrestricted() || prefs.dismissedBatteryTip) {
                setupBanner.visibility = View.GONE
            } else {
                setupBanner.visibility = View.VISIBLE
                setupBanner.addView(batteryTipCard())
            }
            return
        }
        if (mic) micBlocked = false
        setupBanner.visibility = View.VISIBLE
        val box = card()
        val setupHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        setupHead.addView(DiveCloudView(this).apply { animate = false }, LinearLayout.LayoutParams(dp(64f), dp(64f)).apply { marginEnd = dp(12f) })
        val setupTitles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        setupTitles.addView(TextView(this).apply {
            text = getString(R.string.setup_title); textSize = 19f; setTextColor(textPrimary); setTypeface(typeface, Typeface.BOLD)
        })
        setupTitles.addView(TextView(this).apply {
            text = getString(R.string.setup_step_of, current + 1, steps.size); textSize = 12.5f; setTextColor(textMuted)
            setTypeface(typeface, Typeface.BOLD)
        }, lp(top = 2))
        setupHead.addView(setupTitles)
        box.addView(setupHead, lp(bottom = 12))
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        steps.forEachIndexed { i, (_, done) ->
            bar.addView(View(this).apply {
                background = when {
                    done -> rounded(accentGreen, 999f)
                    i == current -> diveGradientPill(d, DivePalette.SKY_START, DivePalette.SKY_DEEP)
                    else -> rounded(strokeSubtle, 999f)
                }
            }, LinearLayout.LayoutParams(0, dp(5f), 1f).apply { if (i < steps.size - 1) marginEnd = dp(6f) })
        }
        box.addView(bar, lp(bottom = 12))
        steps.forEachIndexed { i, (step, done) ->
            if (i == current) {
                box.addView(currentStepView(step), lp(bottom = 8))
            } else {
                box.addView(TextView(this).apply {
                    text = (if (done) "✓  " else "○  ") + getString(step.titleRes)
                    textSize = 14f
                    setTextColor(if (done) accentGreen else textMuted)
                    setPadding(dp(2f), dp(6f), dp(2f), dp(6f))
                }, lp(bottom = 4))
            }
        }
        setupBanner.addView(box)
    }

    private fun currentStepView(step: SetupStep) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(15f), dp(14f), dp(15f), dp(14f))
        background = diveFieldDrawable(d, 18f, 0x45218DFA)
        addView(TextView(this@MainActivity).apply {
            text = getString(step.titleRes); textSize = 16f; setTextColor(textPrimary); setTypeface(typeface, Typeface.BOLD)
        }, lp(bottom = 4))
        when (step) {
            SetupStep.TEST -> {
                addView(setupDetail(getString(R.string.test_note)), lp(bottom = 10))
                val target = Button(this@MainActivity).apply {
                    text = getString(R.string.test_target); isAllCaps = false; textSize = 14.5f
                    setTextColor(accentBlue); setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
                    background = diveQuietPill(d, 16f)
                    setPadding(dp(16f), dp(13f), dp(16f), dp(13f))
                }
                var touchedAt: Long? = null
                target.setOnClickListener { touchedAt = android.os.SystemClock.uptimeMillis() }
                addView(target)
                val run = pillButton(getString(R.string.test_title), accentBlue) {}
                run.setOnClickListener {
                    val svc = AgentService.instance ?: return@setOnClickListener
                    val rect = android.graphics.Rect()
                    if (!hasWindowFocus() || !target.getGlobalVisibleRect(rect) ||
                        rect.height() != target.height || rect.width() != target.width) {
                        Toast.makeText(this@MainActivity, R.string.test_visible, Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    val origin = IntArray(2).also { target.getLocationOnScreen(it) }
                    val x = origin[0] + target.width / 2f
                    val y = origin[1] + target.height / 2f
                    run.isEnabled = false
                    touchedAt = null
                    val began = android.os.SystemClock.uptimeMillis()
                    scope.launch {
                        val sent = kotlinx.coroutines.withTimeoutOrNull(2500L) {
                            svc.executor.testTap(x, y)
                        } == true
                        kotlinx.coroutines.delay(200)
                        val stable = target.isAttachedToWindow && hasWindowFocus() &&
                            origin.contentEquals(IntArray(2).also { target.getLocationOnScreen(it) })
                        val elapsed = (touchedAt ?: android.os.SystemClock.uptimeMillis()) - began
                        val ok = sent && touchedAt != null && elapsed in 0..2500 && stable && svc === AgentService.instance
                        L.i("PhoneDive", "PD_METRIC test_tap_ms=$elapsed ok=${if (ok) 1 else 0}")
                        Toast.makeText(this@MainActivity, if (ok) R.string.test_passed else R.string.test_uncertain, Toast.LENGTH_LONG).show()
                        run.isEnabled = true
                        if (ok) {
                            prefs.verifiedTapMs = elapsed
                            prefs.tapChecked = true
                            repeatTap = false
                            refresh()
                        }
                    }
                }
                addView(run, lp(top = 8))
                addView(setupLink(getString(R.string.btn_not_now)) { repeatTap = false; refresh() })
            }
            SetupStep.MIC -> {
                addView(setupDetail(getString(if (micBlocked) R.string.setup_mic_blocked_desc else R.string.setup_mic_desc)), lp(bottom = 10))
                addView(pillButton(getString(if (micBlocked) R.string.btn_open_app_settings else R.string.btn_allow_mic), accentBlue) {
                    if (micBlocked) openAppInfo()
                    else requestPermissions(
                        arrayOf(Manifest.permission.RECORD_AUDIO), REQ_SETUP_MIC
                    )
                })
                addView(setupLink(getString(R.string.link_type_instead)) { prefs.micMode = "type"; refresh() }, lp(top = 6))
            }
            SetupStep.AI -> {
                addView(setupDetail(getString(R.string.setup_ai_desc)), lp(bottom = 10))
                addView(aiChoice("skydive", "ChatGPT", getString(R.string.setup_ai_chatgpt_about)) {
                    signInForSetup(R.string.skydive_opening, "skydive") { skydiveAuth.signIn(this@MainActivity) }
                }, lp(bottom = 8))
                addView(aiChoice("gemini_live", "Google Gemini", getString(R.string.setup_ai_gemini_about), getString(R.string.setup_ai_free)) {
                    showKeyEntry = !showKeyEntry
                    refresh()
                }, lp(bottom = 8))
                if (showKeyEntry) {
                    addView(setupLink(getString(R.string.link_get_free_gemini_key)) {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
                    })
                    val keyField = cleanInput(getString(R.string.hint_paste_gemini_key), "", secret = true)
                    addView(keySaveRow(keyField, getString(R.string.btn_save)) { btn, spinner ->
                        keyField.text.toString().trim().takeIf { it.isNotEmpty() }?.let { saveSetupKey(it, btn, spinner) }
                    }, lp(top = 4, bottom = 8))
                }
                if (showMoreAi) {
                    addView(aiChoice("chatgpt", getString(R.string.setup_ai_single), getString(R.string.setup_ai_single_about)) {
                        signInForSetup(R.string.toast_opening_chatgpt, "chatgpt") { chatGptAuth.signIn(this@MainActivity) }
                    })
                } else {
                    addView(setupLink(getString(R.string.setup_ai_more)) { showMoreAi = true; refresh() })
                }
            }
            SetupStep.BLOCK -> addBlockStep()
            SetupStep.ACCESS -> {
                addView(setupDetail(getString(R.string.setup_access_desc) + samsungHint()), lp(bottom = 10))
                addView(pillButton(getString(R.string.btn_open_accessibility), accentBlue) { openAccessibilitySettings() }, lp(bottom = 12))
                addGuidePicture(if (usesVivoPictures()) R.drawable.guide_vivo_switch else R.drawable.guide_switch, R.string.setup_access_desc)
                addView(setupDetail(getString(R.string.setup_picture_note)).apply { textSize = 11.5f })
                if (RestrictedSettings.mayBlock(this@MainActivity)) {
                    addView(setupLink(getString(R.string.setup_block_again)) { prefs.restrictedStage = 0; refresh() }, lp(top = 6))
                }
            }
        }
    }

    /** A wrong key would show only later, as a failed first session. */
    private fun saveSetupKey(key: String, btn: TextView, spinner: ProgressBar) {
        if (checkingKey) return
        checkingKey = true
        // A check against the network takes a moment, and the button used to swallow every press in
        // silence until it came back: it says what it is doing and cannot be pressed again.
        val idle = btn.text
        btn.isEnabled = false
        btn.text = getString(R.string.setup_key_checking)
        spinner.visibility = View.VISIBLE
        fun done() {
            btn.isEnabled = true
            btn.text = idle
            spinner.visibility = View.INVISIBLE
        }
        scope.launch {
            // finally, not a line after the call: if the check throws, the button must still come back
            // and the spinner must stop, or the screen stays dead until it is reopened.
            try {
                val refused = Http.geminiRefuses(key)
                if (refused) {
                    Toast.makeText(this@MainActivity, R.string.setup_key_refused, Toast.LENGTH_LONG).show()
                    return@launch
                }
                prefs.geminiKey = key
                if (!prefs.hasActiveCredentials) prefs.provider = "gemini_live"
                refresh()
            } finally {
                checkingKey = false
                done()
            }
        }
    }

    private fun signInForSetup(openingRes: Int, provider: String, signIn: suspend () -> Unit) {
        scope.launch {
            Toast.makeText(this@MainActivity, getString(openingRes), Toast.LENGTH_SHORT).show()
            try {
                signIn()
                prefs.provider = provider
                refresh()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, e.message ?: getString(R.string.err_generic), Toast.LENGTH_LONG).show()
            }
        }
    }

    /** One AI to pick. The whole row is the button. */
    private fun aiChoice(provider: String, name: String, about: String, badge: String? = null, onClick: () -> Unit) =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(13f), dp(14f), dp(13f))
            background = rounded(DivePalette.CARD_FILL, 16f, strokeSubtle)
            addDiveRipple(16f)
            addView(iconView(Assistants.provider(provider).icon, accentBlue), LinearLayout.LayoutParams(dp(24f), dp(24f)).apply { marginEnd = dp(12f) })
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(TextView(this@MainActivity).apply {
                        text = name; textSize = 15f; setTextColor(textPrimary); setTypeface(typeface, Typeface.BOLD)
                    })
                    if (badge != null) addView(TextView(this@MainActivity).apply {
                        text = badge; textSize = 11f; setTextColor(accentGreen); setTypeface(typeface, Typeface.BOLD)
                        setPadding(dp(8f), dp(2f), dp(8f), dp(2f))
                        background = rounded((accentGreen and 0xFFFFFF) or 0x24000000, 999f)
                    }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8f) })
                })
                addView(TextView(this@MainActivity).apply { text = about; textSize = 12.5f; setTextColor(textMuted) }, lp(top = 2))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun samsungHint() =
        if (AccessGuide.current().isSamsung) "\n\n" + getString(R.string.setup_samsung_hint) else ""

    /**
     * Android restricts the Accessibility switch of an app from a website. App info shows the menu that removes the
     * restriction only after the user has tapped the restricted switch once, so the tap comes first. When the user
     * comes back from that tap, [continueRestriction] opens App info.
     */
    private fun LinearLayout.addBlockStep() {
        addView(setupDetail(getString(R.string.setup_block_desc)), lp(bottom = 10))
        addView(TextView(this@MainActivity).apply {
            text = getString(R.string.setup_block_steps, RestrictedSettings.menuLabel(this@MainActivity))
            textSize = 14.5f; setLineSpacing(dp(4f).toFloat(), 1f); setTextColor(textPrimary)
        }, lp(bottom = 12))
        addView(pillButton(getString(R.string.setup_step_block), accentBlue) {
            prefs.restrictedStage = 1
            Toast.makeText(this@MainActivity, R.string.setup_block_toast_tap, Toast.LENGTH_LONG).show()
            openAccessibilitySettings()
        }, lp(bottom = 12))
        val vivo = usesVivoPictures()
        addGuidePicture(if (vivo) R.drawable.guide_vivo_tap else R.drawable.guide_block_tap, R.string.setup_block_toast_tap)
        addGuidePicture(if (vivo) R.drawable.guide_vivo_allow else R.drawable.guide_block_allow, R.string.setup_step_block)
        addView(setupDetail(getString(R.string.setup_picture_note)).apply { textSize = 11.5f })
        addView(setupLink(getString(R.string.setup_block_skip_tap)) { openRestrictionMenu() }, lp(top = 6))
    }

    private fun continueRestriction() {
        if (prefs.restrictedStage == 1 && AgentService.instance == null) openRestrictionMenu()
    }

    private fun openRestrictionMenu() {
        prefs.restrictedStage = 2
        Toast.makeText(this, getString(R.string.setup_block_toast_menu, RestrictedSettings.menuLabel(this)), Toast.LENGTH_LONG).show()
        openAppInfo()
    }

    /** The vivo pictures are in English. */
    private fun usesVivoPictures() =
        android.os.Build.MANUFACTURER.equals("vivo", ignoreCase = true) && prefs.appLanguage == Strings.LANG_EN

    /** A marked screenshot of the Settings screen that the user sees next. */
    private fun LinearLayout.addGuidePicture(picture: Int, description: Int) {
        // The screenshot is wider than the card on a 720px screen: FIT_CENTER scales the whole picture
        // down to fit, where the old bounds kept its width and cut the right edge (Allow / Deny).
        addView(ImageView(this@MainActivity).apply {
            setImageResource(picture)
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
            contentDescription = getString(description)
            background = rounded(Color.WHITE, 14f)
            foreground = rounded(Color.TRANSPARENT, 14f, strokeSubtle)
            clipToOutline = true
        }, lp(bottom = 14))
    }

    /** Called once the UI exists: forgets a build that is already installed and old downloads. */
    private fun tidyUpdateFolder() {
        runCatching { UpdateDownloader.cleanup(this) }
    }

    /** Asks GitHub for the newest version at most twice a day, or at once when the user asks. */
    private fun checkForUpdate(asked: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!asked && now - prefs.updateCheckedAt < Updates.CHECK_EVERY_MS) return
        if (asked) updateStatus?.text = getString(R.string.update_checking)
        scope.launch {
            val info = Updates.latest()
            // The check happened whether or not GitHub answered: a failure must not be retried on
            // every resume.
            prefs.updateCheckedAt = now
            if (info != null) prefs.latestVersion = info.version
            when {
                info == null -> if (asked) {
                    updateStatus?.text = getString(R.string.update_no_answer)
                    Toast.makeText(this@MainActivity, getString(R.string.update_no_answer), Toast.LENGTH_LONG).show()
                }
                Updates.isNewer(info.version, BuildConfig.VERSION_NAME) -> {
                    updateStatus?.text = getString(R.string.update_found_fmt, info.version)
                    showUpdateSheet(info)
                }
                else -> if (asked) {
                    updateStatus?.text = getString(R.string.update_none)
                    Toast.makeText(this@MainActivity, getString(R.string.update_none), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /**
     * The update sheet: rises from the bottom, drag handle, version and size, a real progress bar,
     * then «تثبيت الآن» which stays until he taps it. An already-downloaded build opens straight
     * to that state, and nothing is offered before its signature matches the release certificate.
     */
    private fun showUpdateSheet(info: UpdateInfo) {
        val sheet = BottomSheetDialog(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = diveCardDrawable(d, 24f)
            setPadding(dp(20f), dp(6f), dp(20f), dp(22f))
        }
        val handle = View(this).apply { setBackgroundColor(strokeSubtle) }
        root.addView(handle, LinearLayout.LayoutParams(dp(40f), dp(4f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(8f)
        })
        val title = TextView(this).apply {
            text = getString(R.string.update_sheet_title, info.version)
            textSize = 17f
            setTextColor(textPrimary)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(14f), 0, dp(4f))
        }
        root.addView(title)
        val size = if (info.sizeBytes > 0) {
            getString(R.string.update_size_fmt, "%.1f".format(Locale.US, info.sizeBytes / (1024.0 * 1024.0)))
        } else ""
        root.addView(setupDetail(listOf(getString(R.string.update_desc), size).filter { it.isNotBlank() }.joinToString("\n")), lp(bottom = 14))

        val bar = LinearProgressIndicator(this).apply {
            max = 100
            setProgressCompat(0, false)
            visibility = View.GONE
            trackCornerRadius = dp(4f)
        }
        root.addView(bar, LinearLayout.LayoutParams(-1, dp(6f)).apply { bottomMargin = dp(12f) })
        val status = setupDetail("")
        root.addView(status, lp(bottom = 12))
        val action = pillButton(getString(R.string.update_download), accentBlue) {}
        root.addView(action, lp(bottom = 6))
        val later = setupLink(getString(R.string.btn_not_now)) { sheet.dismiss() }
        root.addView(later)

        sheet.setContentView(root)
        sheet.behavior.isDraggable = true
        sheet.behavior.skipCollapsed = true
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        (sheet.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet))?.setBackgroundColor(Color.TRANSPARENT)
        sheet.show()
        openSheet = sheet

        fun readyChecked(file: File, fileCode: Long, nowCode: Long) {
            if (fileCode > 0 && nowCode > 0 && fileCode <= nowCode) {
                runCatching { file.delete() }
                Prefs(this).clearUpdate(info.version)
                status.text = getString(R.string.update_none)
                bar.visibility = View.GONE
                // Nothing to download: leaving a live «تحميل» button here sent the same file round again.
                action.visibility = View.GONE
                return
            }
            bar.visibility = View.VISIBLE
            bar.setProgressCompat(100, false)
            status.text = getString(R.string.update_ready_fmt, info.version)
            action.text = getString(R.string.update_install)
            action.isEnabled = true
            action.setOnClickListener { installApk(file) }
            later.visibility = View.VISIBLE
        }

        fun ready(file: File) {
            // Both codes come off the archive and the package manager, so neither is read on the UI thread.
            scope.launch {
                val (fileCode, nowCode) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    Updates.archiveVersionCode(this@MainActivity, file) to
                        Updates.installedVersionCode(this@MainActivity)
                }
                runOnUiThread { readyChecked(file, fileCode, nowCode) }
            }
        }
        // The disk decides first: a build already downloaded for this version opens straight to
        // «تثبيت الآن», and a half-downloaded one shows its progress instead of starting over.
        val existing = Updates.file(this, info.version)
        if (existing.exists() && existing.length() > 0 &&
            (info.sizeBytes <= 0 || existing.length() == info.sizeBytes)
        ) {
            // Parsing the archive (version code, then signature) is not UI-thread work, so the sheet
            // opens now and switches to «تثبيت الآن» once the check comes back.
            action.isEnabled = false
            scope.launch {
                val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    Updates.signatureOk(this@MainActivity, existing)
                }
                if (ok) runOnUiThread { ready(existing) } else runOnUiThread { action.isEnabled = true }
            }
        }
        // The download lives outside this sheet (UpdateDownloader), the way his other apps run it:
        // leaving the screen does not stop it, and opening the sheet again attaches to the same job.
        val listener: (UpdateDownloader.State) -> Unit = { st ->
            runOnUiThread {
                when (st.phase) {
                    UpdateDownloader.Phase.DOWNLOADING -> {
                        bar.visibility = View.VISIBLE
                        bar.setProgressCompat(st.pct, false)
                        status.text = getString(R.string.update_progress_fmt, st.pct)
                        action.isEnabled = false
                    }
                    UpdateDownloader.Phase.VERIFYING -> {
                        bar.visibility = View.VISIBLE
                        bar.setProgressCompat(100, false)
                        // The download is over; saying it is starting described the wrong step.
                        status.text = getString(R.string.update_verifying)
                    }
                    UpdateDownloader.Phase.READY -> st.file?.let { f ->
                        scope.launch {
                            val sig = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                Updates.checkSignature(this@MainActivity, f)
                            }
                            runOnUiThread {
                                when (sig) {
                                    Updates.Sig.WRONG_KEY -> {
                                        bar.visibility = View.GONE
                                        status.text = getString(R.string.update_bad_signature)
                                        action.isEnabled = true
                                        action.text = getString(R.string.update_retry)
                                    }
                                    Updates.Sig.NOT_READABLE, Updates.Sig.WRONG_PACKAGE -> {
                                        bar.visibility = View.GONE
                                        status.text = getString(R.string.update_unreadable)
                                        action.isEnabled = true
                                        action.text = getString(R.string.update_retry)
                                    }
                                    Updates.Sig.OK -> ready(f)
                                }
                            }
                        }
                    }
                    UpdateDownloader.Phase.PAUSED -> {
                        bar.visibility = View.VISIBLE
                        bar.setProgressCompat(st.pct, false)
                        status.text = getString(R.string.update_progress_fmt, st.pct)
                        action.isEnabled = true
                        action.text = getString(R.string.update_resume_btn)
                    }
                    UpdateDownloader.Phase.FAILED -> {
                        bar.visibility = View.GONE
                        status.text = st.error ?: getString(R.string.update_failed)
                        action.isEnabled = true
                        action.text = getString(R.string.update_retry)
                    }
                    UpdateDownloader.Phase.IDLE -> {}
                }
            }
        }
        UpdateDownloader.listen(listener)
        sheet.setOnDismissListener { UpdateDownloader.unlisten(listener) }
        action.text = getString(R.string.update_download)
        action.setOnClickListener {
            action.isEnabled = false
            bar.visibility = View.VISIBLE
            status.text = getString(R.string.update_starting)
            UpdateDownloader.start(this@MainActivity, info)
        }
        val live = UpdateDownloader.stateOf(this@MainActivity, info.version, info.sizeBytes)
        if (live.phase != UpdateDownloader.Phase.IDLE) {
            listener(live)
            if (live.phase == UpdateDownloader.Phase.PAUSED) {
                action.text = getString(R.string.update_resume_btn)
                action.isEnabled = true
            }
        }
    }

    /** Hands the downloaded APK to the system installer, after the unknown-sources gate. */
    private fun installApk(file: File) {
        if (!packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, getString(R.string.update_allow_install), Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        // A session hands the file to the system installer alone. Only when the phone has no
        // PackageInstaller session support does the intent path run, and then it is pinned to the
        // installer package so no other app can receive the APK.
        scope.launch {
            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                Install.system(this@MainActivity, file)
            }
            if (ok) return@launch
            val pkg = Install.installerPackage(this@MainActivity) ?: run {
                Toast.makeText(this@MainActivity, getString(R.string.update_failed), Toast.LENGTH_LONG).show()
                return@launch
            }
            val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                setPackage(pkg)
            }
            runCatching { startActivity(intent) }.onFailure {
                Toast.makeText(this@MainActivity, getString(R.string.update_failed), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun batteryTipCard() = card().apply {
        addView(TextView(this@MainActivity).apply {
            text = getString(R.string.battery_tip_title); textSize = 15f
            setTextColor(textPrimary); setTypeface(typeface, Typeface.BOLD)
        }, lp(bottom = 4))
        addView(setupDetail(getString(R.string.battery_tip_desc)), lp(bottom = 10))
        addView(pillButton(getString(R.string.btn_allow), accentBlue) { requestUnrestrictedBattery() })
        addView(setupLink(getString(R.string.btn_not_now)) { prefs.dismissedBatteryTip = true; refresh() }, lp(top = 6))
    }

    private fun setupDetail(s: String) = TextView(this).apply {
        text = s; textSize = 13.5f; setTextColor(textMuted); setLineSpacing(dp(2f).toFloat(), 1f)
    }

    private fun setupLink(s: String, onClick: () -> Unit) = TextView(this).apply {
        text = s; textSize = 13.5f; gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD); setTextColor(accentBlue)
        setPadding(dp(8f), dp(9f), dp(8f), dp(9f))
        setOnClickListener { onClick() }
    }

    // ---- Rules & memory: readable, editable, and on disk ----

    private fun addRulesSection() {
        settingsPage.addView(sectionLabel(getString(R.string.section_rules_memory)), lp(bottom = 8))

        val rulesCard = card()
        rulesCard.addView(rowLabel(getString(R.string.rules_label)), lp(bottom = 4))
        rulesCard.addView(mutedText(getString(R.string.rules_hint)), lp(bottom = 10))
        rulesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rulesCard.addView(rulesBox, lp(bottom = 6))
        rulesCard.addView(setupLink(getString(R.string.rules_add)) { editRule(null) }, lp(bottom = 2))
        settingsPage.addView(rulesCard, lp(bottom = 18))

        val memoryCard = card()
        memoryCard.addView(rowLabel(getString(R.string.memory_label)), lp(bottom = 4))
        memoryCard.addView(mutedText(getString(R.string.memory_hint)), lp(bottom = 10))
        memoryBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        memoryCard.addView(memoryBox, lp(bottom = 6))
        memoryCard.addView(setupLink(getString(R.string.memory_clear)) {
            Journal.clear()
            renderRulesAndMemory()
        }, lp(bottom = 4))
        val paths = getString(R.string.rules_files) + ":\n" +
            (AgentService.instance?.rules?.path() ?: "") + "\n" + Journal.path()
        memoryCard.addView(mutedText(paths))
        settingsPage.addView(memoryCard, lp(bottom = 18))

        renderRulesAndMemory()
    }

    private fun renderRulesAndMemory() {
        rulesBox.removeAllViews()
        val store = AgentService.instance?.rules
        val rules = store?.all().orEmpty()
        if (rules.isEmpty()) {
            rulesBox.addView(mutedText(getString(R.string.rules_empty)), lp(bottom = 6))
        } else {
            for (r in rules) {
                rulesBox.addView(lineRow(
                    r.text,
                    edit = { editRule(r) },
                    delete = {
                        store?.delete(r.id)
                        renderRulesAndMemory()
                    },
                ), lp(bottom = 4))
            }
        }

        memoryBox.removeAllViews()
        val entries = Journal.entries()
        if (entries.isEmpty()) {
            memoryBox.addView(mutedText(getString(R.string.memory_empty)))
        } else {
            val shown = entries.takeLast(12)
            val offset = entries.size - shown.size
            for ((i, line) in shown.withIndex()) {
                memoryBox.addView(lineRow(
                    line,
                    edit = null,
                    delete = {
                        Journal.removeLine(line)
                        renderRulesAndMemory()
                    },
                ), lp(bottom = 4))
            }
        }
    }

    /** One readable line with an optional edit link and a delete link. */
    private fun lineRow(text: String, edit: (() -> Unit)?, delete: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val label = TextView(this@MainActivity).apply {
                this.text = text
                textSize = 13f
                setTextColor(textPrimary)
                setPaddingRelative(0, dp(4f), dp(8f), dp(4f))
            }
            addView(label, LinearLayout.LayoutParams(0, -2, 1f))
            if (edit != null) addView(miniLink(getString(R.string.rules_edit), edit))
            addView(miniLink(getString(R.string.rules_delete), delete))
        }

    private fun miniLink(s: String, onClick: () -> Unit) = TextView(this).apply {
        text = s
        textSize = 12f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(accentBlue)
        setPadding(dp(6f), dp(4f), dp(6f), dp(4f))
        setOnClickListener { onClick() }
    }

    private fun editRule(rule: Rule?) {
        val input = EditText(this).apply {
            setText(rule?.text ?: "")
            hint = getString(R.string.rules_add_title)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.rules_add_title)
            .setView(input)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val text = input.text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    val store = AgentService.instance?.rules
                    val saved = if (rule == null) store?.add(text) else store?.update(rule.id, text)
                    if (store == null || saved == null) {
                        Toast.makeText(this, getString(R.string.rule_not_saved), Toast.LENGTH_LONG).show()
                    }
                    renderRulesAndMemory()
                }
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .showTracked()
    }

    private fun renderShortcutTip(access: Boolean, mic: Boolean) {
        shortcutTipBox.removeAllViews()
        val batteryCardShows = !isBatteryUnrestricted() && !prefs.dismissedBatteryTip
        if (!access || !mic || !prefs.hasActiveCredentials || prefs.dismissedShortcutTip || batteryCardShows) {
            shortcutTipBox.visibility = View.GONE
            return
        }
        shortcutTipBox.visibility = View.VISIBLE
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        row.addView(TextView(this).apply {
            text = getString(R.string.tile_tip)
            textSize = 13.5f
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(44f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(accentBlue)
            setPadding(dp(8f), 0, dp(4f), 0)
            setOnClickListener { addQuickSettingsTile() }
        })
        row.addView(iconView(R.drawable.ic_close, textHint).apply {
            contentDescription = getString(R.string.btn_not_now)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            setOnClickListener { prefs.dismissedShortcutTip = true; refresh() }
        }, LinearLayout.LayoutParams(dp(44f), dp(44f)))
        shortcutTipBox.addView(row, lp(top = 6))
    }

    /** Android asks the user, then adds the tile. The tip goes away when the tile is there. */
    private fun addQuickSettingsTile() {
        if (Build.VERSION.SDK_INT < 33) {
            Toast.makeText(this, R.string.shortcut_tip_desc, Toast.LENGTH_LONG).show()
            return
        }
        val bar = getSystemService(StatusBarManager::class.java) ?: return
        bar.requestAddTileService(
            ComponentName(this, StartTile::class.java),
            getString(R.string.app_name),
            Icon.createWithResource(this, R.drawable.ic_mic),
            mainExecutor,
        ) { result ->
            if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                prefs.dismissedShortcutTip = true
                refresh()
            } else if (result >= StatusBarManager.TILE_ADD_REQUEST_ERROR_MISMATCHED_PACKAGE) {
                Toast.makeText(this, R.string.shortcut_tip_desc, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showHelpDialog() {
        AlertDialog.Builder(this, dialogTheme).setTitle(R.string.setup_help).setMessage(R.string.setup_help_body)
            .setPositiveButton(R.string.btn_open_app_settings) { _, _ -> openAppInfo() }
            .setNeutralButton(R.string.help_preview) { _, _ ->
                val report = "PhoneDive " + BuildConfig.VERSION_NAME + " · Android API " + android.os.Build.VERSION.SDK_INT +
                    "\nControls: " + (AgentService.instance != null) +
                    "\nMicrophone permission: " + (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) +
                    "\nType only: " + (prefs.micMode == "type") + "\nTap verified: " + prefs.tapChecked +
                    (AgentService.lastFault?.let { "\nLast code: ${it.label}" } ?: "") +
                    if (prefs.verifiedTapMs >= 0) "\nPD_METRIC test_tap_ms=" + prefs.verifiedTapMs + " ok=1" else ""
                AlertDialog.Builder(this, dialogTheme).setTitle(R.string.help_preview).setMessage(report)
                    .setPositiveButton(R.string.help_copy) { _, _ ->
                        getSystemService(android.content.ClipboardManager::class.java)
                            .setPrimaryClip(android.content.ClipData.newPlainText("PhoneDive", report))
                    }.setNegativeButton(android.R.string.cancel, null).showTracked()
            }
            .setNegativeButton(android.R.string.cancel, null).showTracked()
    }

    /** One row of requests to tap. The practice task comes first until the user tried it. */
    private fun renderSuggestions() {
        suggestionRow.removeAllViews()
        if (!prefs.finishedPractice) {
            val label = getString(if (practiceStarted) R.string.practice_next else R.string.practice_first)
            suggestionRow.addView(suggestion(label, R.drawable.ic_calculate) {
                if (practiceStarted) prefs.finishedPractice = true else practiceStarted = true
            })
        }
        suggestionRow.addView(suggestion(getString(R.string.starter_battery), R.drawable.ic_battery))
        suggestionRow.addView(suggestion(getString(R.string.starter_open_youtube), R.drawable.ic_play))
        suggestionRow.addView(suggestion(getString(R.string.starter_open_whatsapp), R.drawable.ic_chat))
        suggestionRow.addView(suggestion(getString(R.string.starter_open_settings), R.drawable.ic_settings))
    }

    private fun suggestion(prompt: String, icon: Int, onSent: () -> Unit = {}) = chip(prompt, icon, menu = false, wide = true) {
        AgentService.instance?.let { svc ->
            onSent()
            submitRequest(svc, prompt)
            renderSuggestions()
        } ?: openAccessibilitySettings()
    }.apply { layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8f) } }

    // ---- Home chips: the current choice is also the control for it ----

    private fun chip(
        label: String,
        icon: Int,
        menu: Boolean = true,
        primary: Boolean = false,
        wide: Boolean = false,
        onClick: (View) -> Unit,
    ) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(if (primary) 46f else 42f)
        setPaddingRelative(dp(if (primary) 16f else 13f), 0, dp(if (menu) 9f else 15f), 0)
        background = diveCardDrawable(d, 999f, if (primary) DivePalette.SKY_BLUE else DivePalette.HAIRLINE, bgCard)
        applySkyElevation(if (primary) 5f else 2f, 0x260C1E38)
        val iconSize = dp(if (primary) 20f else 17f)
        addView(iconView(icon, if (primary) accentBlue else textMuted), LinearLayout.LayoutParams(iconSize, iconSize).apply { marginEnd = dp(8f) })
        contentDescription = label
        addView(TextView(this@MainActivity).apply {
            text = label
            textSize = if (primary) 15.5f else 13.5f
            maxLines = 1
            maxWidth = if (wide) Int.MAX_VALUE else dp(if (primary) 220f else if (menu) 104f else 190f)
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(textPrimary)
            setTypeface(typeface, Typeface.BOLD)
        })
        if (menu) addView(iconView(R.drawable.ic_expand, textMuted), LinearLayout.LayoutParams(dp(18f), dp(18f)).apply { marginStart = dp(2f) })
        addDiveRipple(if (primary) 23f else 21f)
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onClick(this)
        }
    }

    private fun renderHeroChips() {
        heroChips.removeAllViews()
        val assistant = Assistants.provider(prefs.provider)
        heroChips.addView(chip(Assistants.currentName(prefs), assistant.icon, primary = true) { showModelSheet() },
            LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(10f) })

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            clipChildren = false
            clipToPadding = false
        }
        val modes = listOf(
            Triple("live", R.string.mic_live_full, R.string.mic_live_about) to R.drawable.ic_mic,
            Triple("smart", R.string.mic_smart_name, R.string.mic_smart_about) to R.drawable.ic_tap,
            Triple("wake", R.string.mic_wake, R.string.mic_wake_about) to R.drawable.ic_wake,
            Triple("type", R.string.mic_type_full, R.string.mic_type_about) to R.drawable.ic_keyboard,
        )
        val (mode, modeIcon) = modes.firstOrNull { it.first.first == prefs.micMode } ?: modes.first()
        row.addView(chip(getString(mode.second), modeIcon) { anchor ->
            showChoices(anchor, modes.map { (m, icon) ->
                Choice(getString(m.second), getString(m.third), icon, m.first == prefs.micMode) {
                    prefs.micMode = m.first
                    AgentService.instance?.applySettings()
                    refresh()
                }
            })
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8f) })

        val autoLabel = getString(R.string.lang_auto)
        row.addView(chip(VoiceLanguages.displayName(prefs.languageMode, autoLabel), R.drawable.ic_language, wide = true) { anchor ->
            val current = prefs.languageMode
            showChoices(anchor, VoiceLanguages.presets.map { opt ->
                Choice(if (opt.code == VoiceLanguages.AUTO_CODE) autoLabel else opt.nativeName, selected = opt.code == current) {
                    prefs.languageMode = opt.code
                    AgentService.instance?.applySettings()
                    refresh()
                }
            } + Choice(getString(R.string.option_other_language), selected = VoiceLanguages.presets.none { it.code == current }) { askCustomVoiceLanguage() })
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8f) })

        val yolo = prefs.yoloMode
        row.addView(chip(getString(if (yolo) R.string.badge_yolo else R.string.confirm_ask), if (yolo) R.drawable.ic_bolt else R.drawable.ic_shield) { anchor ->
            fun set(on: Boolean) {
                prefs.yoloMode = on
                AgentService.instance?.applySettings()
                refresh()
            }
            showChoices(anchor, listOf(
                Choice(getString(R.string.confirm_ask), getString(R.string.confirm_ask_about), R.drawable.ic_shield, !yolo) { set(false) },
                Choice(getString(R.string.badge_yolo), getString(R.string.confirm_yolo_about), R.drawable.ic_bolt, yolo) { set(true) },
            ))
        })
        // Three chips at their own width came to about 346dp on a 320dp row: the row scrolls, the way
        // the suggestion row above it does, instead of squeezing one of them into an ellipsis.
        heroChips.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = false
            clipToPadding = false
            addView(row)
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun showModelSheet() {
        ModelSheet(
            this, prefs, scope, chatGptAuth, skydiveAuth,
            onChanged = { refresh() },
            onAllOpenRouterModels = { showOpenRouterModelPicker(isBackup = false) },
            onMoreSettings = { setSettingsVisible(true) },
        ).also { sheet ->
            liveDialogs += sheet.dialog
            sheet.dialog.setOnDismissListener { liveDialogs -= sheet.dialog }
        }.show()
    }

    private fun renderFaultCard() {
        faultCardBox.removeAllViews()
        val fault = AgentService.lastFault
        if (fault == null) {
            faultCardBox.visibility = View.GONE
            return
        }
        faultCardBox.visibility = View.VISIBLE
        val cardBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            background = diveCardDrawable(d, 22f, 0x66D93F41, 0xF21F1B2E.toInt())
            applySkyElevation(4f, 0x33D93F41)
        }
        val titleRes = when (fault.code) {
            60 -> R.string.fault_pd60_title
            61 -> R.string.fault_pd61_title
            62 -> R.string.fault_pd62_title
            63 -> R.string.fault_pd63_title
            65 -> R.string.fault_pd65_title
            else -> R.string.fault_pd64_title
        }
        val stepsRes = when (fault.code) {
            60 -> R.string.fault_pd60_steps
            61 -> R.string.fault_pd61_steps
            62 -> R.string.fault_pd62_steps
            63 -> R.string.fault_pd63_steps
            65 -> R.string.fault_pd65_steps
            else -> R.string.fault_pd64_steps
        }
        val headerRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        headerRow.addView(TextView(this).apply {
            text = getString(titleRes, fault.provider)
            textSize = 13.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        headerRow.addView(TextView(this).apply {
            text = "✕"
            textSize = 13f
            setTextColor(textMuted)
            setPadding(dp(8f), dp(2f), dp(2f), dp(2f))
            setOnClickListener { AgentService.clearFault(); refresh() }
        })
        cardBox.addView(headerRow, lp(bottom = 4))
        cardBox.addView(TextView(this).apply {
            text = fault.detail
            textSize = 12f
            setTextColor(textPrimary)
        }, lp(bottom = 4))
        cardBox.addView(mutedText(getString(stepsRes)), lp(bottom = 10))
        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val (actionText, actionClick) = when (fault.fix) {
            SessionFault.Fix.SWITCH_ASSISTANT -> getString(R.string.fault_action_switch_assistant) to {
                AgentService.clearFault()
                refresh()
                showModelSheet()
            }
            SessionFault.Fix.TYPE_ONLY -> getString(R.string.link_type_instead) to {
                prefs.micMode = "type"
                AgentService.clearFault()
                AgentService.instance?.applySettings()
                refresh()
            }
            SessionFault.Fix.CHECK_CONTROLS -> getString(R.string.btn_enable_controls) to {
                AgentService.clearFault()
                openAccessibilitySettings()
            }
            SessionFault.Fix.RETRY -> getString(R.string.fault_action_try_again) to {
                AgentService.clearFault()
                handleStartOrStopTap()
            }
        }
        btnRow.addView(TextView(this).apply {
            text = actionText
            textSize = 12.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
            background = diveGradientPill(d, DivePalette.SKY_START, DivePalette.SKY_DEEP)
            setOnClickListener { actionClick() }
        })
        cardBox.addView(btnRow)
        faultCardBox.addView(cardBox)
    }

    // ---- Contextual Provider Selector (Shows ONLY selected provider's settings!) ----

    private fun renderProviders() {
        providerChips.removeAllViews()
        val items = listOf(
            Triple("skydive", "Skydive", getString(if (prefs.skydiveSignedIn) R.string.provider_tag_connected else R.string.provider_tag_skydive_webrtc)),
            Triple("gemini_live", "Gemini Live", getString(R.string.provider_tag_free_voice_vision)),
            Triple("openai_realtime", "OpenAI Realtime", getString(if (prefs.openaiKey != null) R.string.provider_tag_voice_vision else R.string.provider_tag_api_key)),
            Triple("openrouter", "OpenRouter", getString(if (prefs.openrouterKey != null) R.string.provider_tag_ready else R.string.provider_tag_100_models)),
            Triple("chatgpt", "ChatGPT", getString(if (prefs.chatGptSignedIn) R.string.provider_tag_connected else R.string.provider_tag_your_plan)),
            Triple("deepseek", "DeepSeek Flash", getString(if (prefs.deepseekKey != null) R.string.provider_tag_ready else R.string.provider_tag_api_key)),
            Triple("gemini_flash", "Gemini 3.8 Flash", getString(R.string.provider_tag_free_api)),
            Triple("claude", "Claude", getString(R.string.provider_tag_local_bridge)),
        )
        for ((id, title, tag) in items) {
            val active = prefs.provider == id
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
                addDiveRipple(14f)
                background = rounded(
                    if (active) 0x1D218DFA else Color.TRANSPARENT,
                    14f,
                    if (active) 0x66218DFA else 0
                )
                setOnClickListener {
                    prefs.provider = id
                    if ((id == "skydive" || id == "gemini_live" || id == "openai_realtime") && prefs.micMode == "smart") {
                        prefs.micMode = "live"
                    }
                    AgentService.instance?.applySettings()
                    refresh()
                }
            }
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    // 0x330C1E38 is the sky seen through the dot: on the card it read as nothing at all.
                    setColor(if (active) accentBlue else 0x66FFFFFF)
                }
            }
            row.addView(dot, LinearLayout.LayoutParams(dp(9f), dp(9f)).apply { marginEnd = dp(10f) })
            row.addView(TextView(this).apply {
                text = title
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START // a Latin name in an Arabic row
                textSize = 14.5f
                setTextColor(textPrimary)
                setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            row.addView(TextView(this).apply {
                text = tag
                textSize = 12f
                setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (active) accentBlue else textMuted)
            })
            providerChips.addView(row, lp(bottom = 4))
        }

        // Contextual config panel for ONLY the chosen provider.
        providerConfig.removeAllViews()
        providerConfig.addView(divider(), lp(bottom = 10))
        when (prefs.provider) {
            "skydive" -> {
                val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                val signBtn = pillButton(
                    getString(if (prefs.skydiveSignedIn) R.string.skydive_reconnect else R.string.skydive_sign_in),
                    accentGreen,
                ) {
                    scope.launch {
                        Toast.makeText(this@MainActivity, getString(R.string.skydive_opening), Toast.LENGTH_SHORT).show()
                        try {
                            skydiveAuth.signIn(this@MainActivity)
                            Toast.makeText(this@MainActivity, getString(R.string.skydive_signed_in), Toast.LENGTH_SHORT).show()
                            AgentService.instance?.applySettings()
                            refresh()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Toast.makeText(this@MainActivity, e.message ?: getString(R.string.err_generic), Toast.LENGTH_LONG).show()
                        }
                    }
                }
                btnRow.addView(signBtn, LinearLayout.LayoutParams(0, -2, 1f))
                if (prefs.skydiveSignedIn) {
                    btnRow.addView(pillButton(getString(R.string.btn_sign_out), accentRed) {
                        skydiveAuth.signOut()
                        AgentService.instance?.applySettings()
                        refresh()
                    }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8f) })
                }
                providerConfig.addView(btnRow, lp(bottom = 8))
                providerConfig.addView(mutedText(getString(R.string.skydive_note)))
            }
            "openai_realtime" -> {
                val models = listOf("gpt-realtime-2.1", "gpt-realtime-2.1-mini", "gpt-realtime-2")
                val bar = segmentedContainer()
                (models + prefs.openaiRealtimeModel).distinct().forEach { m ->
                    bar.addView(segmentBtn(m.removePrefix("gpt-"), prefs.openaiRealtimeModel == m) {
                        prefs.openaiRealtimeModel = m
                        AgentService.instance?.applySettings()
                        refresh()
                    })
                }
                providerConfig.addView(bar, lp(bottom = 6))
                providerConfig.addView(mutedText(getString(R.string.openai_rt_desc)), lp(bottom = 10))
                val key = cleanInput(getString(if (prefs.openaiKey != null) R.string.hint_key_saved_update else R.string.hint_openai_key), "", secret = true)
                providerConfig.addView(keySaveRow(key, getString(R.string.btn_save)) { _, _ ->
                    key.text.toString().trim().takeIf { it.isNotEmpty() }?.let {
                        prefs.openaiKey = it; key.setText(""); key.hint = getString(R.string.hint_key_saved)
                        AgentService.instance?.applySettings()
                        Toast.makeText(this, getString(R.string.toast_openai_key_saved), Toast.LENGTH_SHORT).show()
                        renderProviders()
                    }
                })
            }
            "openrouter" -> {
                val savedKey = prefs.openrouterKey
                val hint = if (!savedKey.isNullOrBlank()) {
                    getString(R.string.hint_key_saved_last4_fmt, savedKey.takeLast(4))
                } else {
                    getString(R.string.hint_openrouter_key)
                }
                val keyField = cleanInput(hint, "", secret = true)
                providerConfig.addView(keySaveRow(keyField, getString(R.string.btn_save)) { _, _ ->
                    keyField.text.toString().trim().takeIf { it.isNotEmpty() }?.let {
                        prefs.openrouterKey = it
                        keyField.setText("")
                        AgentService.instance?.applySettings()
                        Toast.makeText(this, getString(R.string.toast_openrouter_key_saved), Toast.LENGTH_SHORT).show()
                        renderProviders()
                    }
                }, lp(bottom = 6))
                val keyActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                keyActions.addView(TextView(this).apply {
                    text = getString(R.string.link_get_openrouter_key)
                    textSize = 12.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(accentBlue)
                    setPadding(0, dp(4f), dp(12f), dp(6f))
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://openrouter.ai/keys"))) }
                })
                if (!savedKey.isNullOrBlank()) {
                    keyActions.addView(TextView(this).apply {
                        text = getString(R.string.btn_remove)
                        textSize = 12.5f
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(accentRed)
                        setPadding(dp(8f), dp(4f), 0, dp(6f))
                        setOnClickListener {
                            prefs.openrouterKey = null
                            Toast.makeText(this@MainActivity, getString(R.string.toast_key_removed), Toast.LENGTH_SHORT).show()
                            renderProviders()
                        }
                    })
                }
                providerConfig.addView(keyActions, lp(bottom = 6))
                addOpenRouterModelPickers()
                addThinkingPicker()
            }
            "chatgpt" -> {
                val btn = pillButton(
                    getString(if (prefs.chatGptSignedIn) R.string.btn_sign_out else R.string.btn_signin_chatgpt),
                    if (prefs.chatGptSignedIn) 0xFF334155.toInt() else 0xFF10A37F.toInt()
                ) {
                    if (prefs.chatGptSignedIn) {
                        scope.launch { chatGptAuth.signOut(); refresh() }
                    } else {
                        scope.launch {
                            Toast.makeText(this@MainActivity, getString(R.string.toast_opening_chatgpt), Toast.LENGTH_SHORT).show()
                            try {
                                chatGptAuth.signIn(this@MainActivity)
                                refresh()
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Toast.makeText(this@MainActivity, e.message ?: getString(R.string.err_generic), Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
                providerConfig.addView(btn, lp(bottom = 8))
                addChatGptModelPickers()
                addThinkingPicker()
                providerConfig.addView(mutedText(getString(R.string.skydive_desktop)).apply {
                    setOnClickListener {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://help.openai.com/en/articles/20001745-using-skydive-on-mac-and-windows")))
                    }
                })
            }
            "gemini_live", "gemini_flash" -> {
                if (prefs.provider == "gemini_live") {
                    val models = listOf("gemini-live-1", "gemini-4-live")
                    val bar = segmentedContainer()
                    (models + prefs.geminiLiveModel).distinct().forEach { m ->
                        bar.addView(segmentBtn(m, prefs.geminiLiveModel == m) {
                            prefs.geminiLiveModel = m
                            AgentService.instance?.applySettings()
                            refresh()
                        })
                    }
                    providerConfig.addView(bar, lp(bottom = 6))
                    providerConfig.addView(mutedText(getString(R.string.live_reasoning)))
                    val reasoning = segmentedContainer()
                    listOf("MINIMAL" to R.string.live_minimal, "LOW" to R.string.live_low, "MEDIUM" to R.string.live_medium).forEach { (level, label) ->
                        reasoning.addView(segmentBtn(getString(label), prefs.geminiLiveReasoning == level) {
                            prefs.geminiLiveReasoning = level
                            AgentService.instance?.applySettings()
                            renderProviders()
                        })
                    }
                    providerConfig.addView(reasoning, lp(bottom = 6))
                    providerConfig.addView(mutedText(getString(when (prefs.geminiLiveModel) {
                        "gemini-live-1" -> R.string.gemini_live_model_1_desc
                        "gemini-4-live" -> R.string.gemini_live_model_4_desc
                        else -> R.string.gemini_live_model_custom_desc
                    })), lp(bottom = 10))
                }
                val key = cleanInput(getString(if (prefs.geminiKey != null) R.string.hint_key_saved_update else R.string.hint_gemini_key), "", secret = true)
                providerConfig.addView(keySaveRow(key, getString(R.string.btn_save)) { _, _ ->
                    key.text.toString().trim().takeIf { it.isNotEmpty() }?.let {
                        prefs.geminiKey = it; key.setText(""); key.hint = getString(R.string.hint_key_saved)
                        // A key with no provider yet switches to the one it belongs to, and the live
                        // service is told, so the new key is used without a restart.
                        if (!prefs.hasActiveCredentials) prefs.provider = "gemini_live"
                        AgentService.instance?.applySettings()
                        Toast.makeText(this, getString(R.string.toast_gemini_key_saved), Toast.LENGTH_SHORT).show()
                    }
                })
                if (prefs.provider == "gemini_flash") addThinkingPicker()
            }
            "deepseek" -> {
                val key = cleanInput(getString(if (prefs.deepseekKey != null) R.string.hint_key_saved_update else R.string.hint_deepseek_key), "", secret = true)
                providerConfig.addView(keySaveRow(key, getString(R.string.btn_save)) { _, _ ->
                    key.text.toString().trim().takeIf { it.isNotEmpty() }?.let {
                        prefs.deepseekKey = it; key.setText(""); key.hint = getString(R.string.hint_key_saved)
                        if (!prefs.hasActiveCredentials) prefs.provider = "deepseek"
                        AgentService.instance?.applySettings()
                        Toast.makeText(this, getString(R.string.toast_deepseek_key_saved), Toast.LENGTH_SHORT).show()
                    }
                })
                addThinkingPicker()
            }
            "claude" -> {
                val m = cleanInput(getString(R.string.hint_claude_model), prefs.claudeModel)
                val e = cleanInput(getString(R.string.hint_claude_effort), prefs.claudeEffort)
                val u = cleanInput(getString(R.string.hint_bridge_url), prefs.bridgeUrl)
                providerConfig.addView(m, lp(bottom = 6))
                providerConfig.addView(e, lp(bottom = 6))
                providerConfig.addView(keySaveRow(u, getString(R.string.btn_save)) { _, _ ->
                    prefs.claudeModel = m.text.toString().trim().ifEmpty { "sonnet" }
                    prefs.claudeEffort = e.text.toString().trim().ifEmpty { "low" }
                    prefs.bridgeUrl = u.text.toString().trim().ifEmpty { "http://127.0.0.1:8765" }
                    Toast.makeText(this, getString(R.string.toast_saved), Toast.LENGTH_SHORT).show()
                })
            }
        }
        // Global Automatic Backup Failover selector (for all turn-based providers)
        if (prefs.provider != "skydive" && prefs.provider != "gemini_live" && prefs.provider != "openai_realtime") {
            addBackupProviderPicker()
        }
    }

    // ---- Segmented Voice & TTS Controls ----

    private fun renderVoiceControls() {
        micBar.removeAllViews()
        listOf(
            "smart" to getString(R.string.mic_smart),
            "wake" to getString(R.string.mic_wake),
            "live" to getString(R.string.mic_live),
            "type" to getString(R.string.mic_type),
        ).forEach { (id, label) ->
            micBar.addView(segmentBtn(label, prefs.micMode == id) {
                prefs.micMode = id
                AgentService.instance?.applySettings()
                refresh()
            })
        }
        micHint.text = getString(when (prefs.micMode) {
            "wake" -> R.string.mic_hint_wake
            "live" -> R.string.mic_hint_live
            "type" -> R.string.mic_hint_type
            else -> R.string.mic_hint_smart
        })

        busyBar.removeAllViews()
        listOf("steer" to getString(R.string.busy_steer), "queue" to getString(R.string.busy_queue)).forEach { (id, label) ->
            busyBar.addView(segmentBtn(label, prefs.whileBusy == id) {
                prefs.whileBusy = id
                renderVoiceControls()
            })
        }
        busyHint.text = getString(if (prefs.whileBusy == "queue") R.string.busy_queue_hint else R.string.busy_steer_hint)

        langBar.removeAllViews()
        val autoLabel = getString(R.string.lang_auto)
        val currentLangCode = prefs.languageMode
        val currentLangDisplay = VoiceLanguages.displayName(currentLangCode, autoLabel)
        langBar.addView(pickerField(currentLangDisplay) {
            val presets = VoiceLanguages.presets
            val labels = presets.map { opt ->
                when {
                    opt.code == VoiceLanguages.AUTO_CODE -> autoLabel
                    opt.nativeName.equals(opt.englishName, ignoreCase = true) -> opt.nativeName
                    else -> "${opt.nativeName} (${opt.englishName})"
                }
            } + getString(R.string.option_other_language)
            val checked = presets.indexOfFirst { it.code == currentLangCode }
            AlertDialog.Builder(this, dialogTheme)
                .setTitle(getString(R.string.dialog_voice_language_title))
                .setSingleChoiceItems(labels.toTypedArray(), checked) { d, which ->
                    d.dismiss()
                    if (which < presets.size) {
                        prefs.languageMode = presets[which].code
                        AgentService.instance?.applySettings()
                        refresh()
                    } else {
                        askCustomVoiceLanguage()
                    }
                }
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .showTracked()
        })
        langHint.text = if (currentLangCode == VoiceLanguages.AUTO_CODE) {
            getString(R.string.lang_hint_auto)
        } else {
            getString(R.string.lang_hint_locked_fmt, currentLangDisplay)
        }

        pauseBar.removeAllViews()
        val pauses = listOf(800, 1200, 1800, 2500)
        (pauses + prefs.pauseMs).distinct().sorted().forEach { ms ->
            pauseBar.addView(segmentBtn(getString(R.string.pause_seconds_fmt, ms / 1000f), prefs.pauseMs == ms) {
                prefs.pauseMs = ms
                renderVoiceControls()
            })
        }
        pauseHint.text = getString(when {
            prefs.geminiKey.isNullOrBlank() -> R.string.pause_hint_no_key
            AgentService.instance?.voice?.engineName == "android" -> R.string.pause_hint_android_fallback
            else -> R.string.pause_hint_gemini
        })

        ttsBar.removeAllViews()
        listOf(
            "off" to getString(R.string.tts_off),
            "gemini_tts" to getString(R.string.tts_gemini),
            "system" to getString(R.string.tts_system),
        ).forEach { (id, label) ->
            ttsBar.addView(segmentBtn(label, prefs.ttsMode == id) {
                prefs.ttsMode = id
                renderVoiceControls()
            })
        }
        ttsExtra.removeAllViews()
        if (prefs.ttsMode == "system") {
            ttsExtra.addView(TextView(this).apply {
                text = getString(R.string.link_offline_voice)
                textSize = 12.5f
                setTextColor(accentBlue)
                setPaddingRelative(dp(2f), dp(4f), 0, dp(4f))
                setOnClickListener {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://k2-fsa.github.io/sherpa/onnx/tts/apk-engine.html")))
                }
            })
        }
    }

    // ---- Compact Permission Rows ----

    private fun renderPermissions() {
        permList.removeAllViews()
        optionalPermList.removeAllViews()
        val access = AgentService.instance != null
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val battery = isBatteryUnrestricted()
        val assist = getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
        val notif = PhoneBrain.isEnabled(this)

        permList.addView(accessRow(getString(R.string.perm_accessibility), access) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        permList.addView(divider())
        permList.addView(accessRow(getString(R.string.perm_microphone), mic) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_SETUP_MIC)
        })
        permList.addView(divider())
        permList.addView(accessRow(getString(R.string.perm_battery), battery) {
            requestUnrestrictedBattery()
        })

        optionalPermList.addView(accessRow(getString(R.string.allow_screens), prefs.screenshotConsent) {
            if (prefs.screenshotConsent) {
                prefs.screenshotConsent = false
                AgentService.instance?.takeIf { it.sessionOn && prefs.provider == "skydive" }?.endSession("permission revoked")
                refresh()
            } else {
                AlertDialog.Builder(this, dialogTheme).setTitle(R.string.allow_screens).setMessage(R.string.allow_screens_hint)
                    .setPositiveButton(R.string.btn_allow) { _, _ -> prefs.screenshotConsent = true; refresh() }
                    .setNegativeButton(android.R.string.cancel, null).showTracked()
            }
        })
        optionalPermList.addView(divider())
        optionalPermList.addView(accessRow(getString(R.string.perm_assistant), assist) {
            val rm = getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT), REQ_ASSISTANT_ROLE)
            } else startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        })
        optionalPermList.addView(divider())
        optionalPermList.addView(accessRow(getString(R.string.perm_notifications), notif) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
    }

    private fun renderMemory() {
        macrosContainer.removeAllViews()
        val macros = memory.allMacros()
        if (macros.isEmpty()) macrosContainer.addView(mutedText(getString(R.string.empty_routines)))
        else macros.take(8).forEach { m ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4f), 0, dp(4f)) }
            r.addView(TextView(this).apply {
                text = "${m.name} (${m.steps.size})"; textSize = 13f; setTextColor(textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            r.addView(TextView(this).apply {
                text = "✕"; textSize = 13f; setTextColor(accentRed); setPaddingRelative(dp(8f), dp(2f), dp(4f), dp(2f))
                setOnClickListener { memory.deleteMacro(m.name); renderMemory() }
            })
            macrosContainer.addView(r)
        }

        notesContainer.removeAllViews()
        val notes = memory.allAppNotes()
        if (notes.isEmpty()) notesContainer.addView(mutedText(getString(R.string.empty_notes)))
        else notes.forEach { (k, v) ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4f), 0, dp(4f)) }
            r.addView(TextView(this).apply {
                text = "$k: $v"; textSize = 13f; setTextColor(textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            r.addView(TextView(this).apply {
                text = "✕"; textSize = 13f; setTextColor(accentRed); setPaddingRelative(dp(8f), dp(2f), dp(4f), dp(2f))
                setOnClickListener { memory.setAppNote(k, ""); renderMemory() }
            })
            notesContainer.addView(r)
        }
    }

    // ---- Sunlit Frosted UI Building Blocks ----

    private fun rounded(color: Int, radiusDp: Float, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radiusDp).toFloat()
        if (stroke != 0) setStroke(dp(1f), stroke)
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
        background = diveCardDrawable(d, 24f)
        addDiveRipple(24f)
        applySkyElevation(4f)
    }

    private fun sectionLabel(s: String) = TextView(this).apply {
        text = s; textSize = 13f; letterSpacing = 0f; setTextColor(DivePalette.SECTION_LABEL)
        setTypeface(typeface, Typeface.BOLD); setPaddingRelative(dp(6f), 0, 0, 0)
    }

    /** Adaptive reasoning selector for turn-based models. */
    private fun addThinkingPicker() {
        providerConfig.addView(rowLabel(getString(R.string.label_thinking)), lp(top = 10, bottom = 6))
        val bar = segmentedContainer()
        val options = listOf(
            "auto" to getString(R.string.thinking_auto),
            "off" to getString(R.string.thinking_off),
            "low" to getString(R.string.thinking_low),
        )
        for ((value, label) in options) {
            bar.addView(segmentBtn(label, prefs.thinkingMode == value) {
                prefs.thinkingMode = value
                renderProviders()
            })
        }
        providerConfig.addView(bar, lp(bottom = 4))
        providerConfig.addView(mutedText(getString(when (prefs.thinkingMode) {
            "off" -> R.string.thinking_hint_off
            "low" -> R.string.thinking_hint_low
            else -> R.string.thinking_hint_auto
        })), lp(bottom = 6))
    }

    private fun addOpenRouterModelPickers() {
        val models = prefs.openrouterModels
        val mainId = prefs.openrouterModel
        val matchedPreset = OpenRouterPreset.matching(mainId)
        val presetHeader = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        presetHeader.addView(rowLabel(getString(R.string.openrouter_preset_label)), LinearLayout.LayoutParams(0, -2, 1f))
        if (matchedPreset == null) {
            presetHeader.addView(TextView(this).apply {
                text = getString(R.string.openrouter_preset_custom)
                textSize = 11.5f
                setTextColor(accentBlue)
            })
        }
        providerConfig.addView(presetHeader, lp(top = 4, bottom = 6))
        val presetBar = segmentedContainer()
        listOf(
            OpenRouterPreset.FASTEST to R.string.openrouter_preset_fastest,
            OpenRouterPreset.BALANCED to R.string.openrouter_preset_balanced,
            OpenRouterPreset.CAREFUL to R.string.openrouter_preset_careful,
        ).forEach { (preset, labelRes) ->
            presetBar.addView(segmentBtn(getString(labelRes), matchedPreset == preset) {
                prefs.openrouterModel = preset.modelId
                if (prefs.openrouterBackupModel.isBlank()) prefs.openrouterBackupModel = preset.backupModelId
                AgentService.instance?.applySettings()
                refresh()
            })
        }
        providerConfig.addView(presetBar, lp(bottom = 10))
        if (OpenRouterStats.requests > 0) {
            val avg = OpenRouterStats.avgStepSeconds?.let { String.format(Locale.US, "%.1fs", it) } ?: "–"
            providerConfig.addView(mutedText(getString(R.string.openrouter_session_tally, OpenRouterStats.requests, avg, OpenRouterStats.totalUsd)), lp(bottom = 4))
        }
        OpenRouterStats.remainingCreditUsd?.let { credit ->
            providerConfig.addView(TextView(this).apply {
                text = getString(R.string.openrouter_credit_remaining, credit)
                textSize = 11.5f
                setTextColor(accentGreen)
            }, lp(bottom = 8))
        }
        // One network call per session: renderProviders runs on every resume and every state change,
        // and the credit is not known until the call comes back.
        val warmKey = prefs.openrouterKey
        if (!warmKey.isNullOrBlank() && OpenRouterStats.remainingCreditUsd == null && creditWarmKey != warmKey) {
            creditWarmKey = warmKey
            val k = warmKey
            scope.launch {
                OpenRouterPlanner(k, mainId).warm("")
                if (OpenRouterStats.remainingCreditUsd != null && prefs.provider == "openrouter") renderProviders()
            }
        }

        val mainInfo = models.firstOrNull { it.id == mainId }
        val mainDisplay = buildString {
            append(mainInfo?.name ?: mainId)
            val price = mainInfo?.pricingLabel
            if (!price.isNullOrBlank()) append("  ·  ").append(price)
        }

        providerConfig.addView(rowLabel(getString(R.string.label_main_model)), lp(top = 4, bottom = 6))
        providerConfig.addView(pickerField(mainDisplay) {
            showOpenRouterModelPicker(isBackup = false)
        }, lp(bottom = 8))

        val backupId = prefs.openrouterBackupModel
        val backupInfo = models.firstOrNull { it.id == backupId }
        val backupDisplay = if (backupId.isBlank()) {
            getString(R.string.option_none)
        } else {
            buildString {
                append(backupInfo?.name ?: backupId)
                val price = backupInfo?.pricingLabel
                if (!price.isNullOrBlank()) append("  ·  ").append(price)
            }
        }
        providerConfig.addView(rowLabel(getString(R.string.label_backup_model)), lp(bottom = 6))
        providerConfig.addView(pickerField(backupDisplay) {
            showOpenRouterModelPicker(isBackup = true)
        }, lp(bottom = 6))

        providerConfig.addView(TextView(this).apply {
            text = getString(R.string.btn_refresh_list)
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(accentBlue)
            setPadding(0, dp(6f), 0, dp(6f))
            setOnClickListener {
                text = getString(R.string.btn_refreshing)
                isEnabled = false
                scope.launch {
                    try {
                        val fetched = OpenRouterCatalog.fetchModels(prefs.openrouterKey)
                        prefs.openrouterModelsJson = OpenRouterModelInfo.listToJson(fetched)
                        Toast.makeText(this@MainActivity, getString(R.string.toast_models_count, fetched.size), Toast.LENGTH_SHORT).show()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Toast.makeText(this@MainActivity, e.message ?: getString(R.string.err_generic), Toast.LENGTH_LONG).show()
                    }
                    renderProviders()
                }
            }
        }, lp(bottom = 4))
    }

    /** Searchable dark OpenRouter model picker with Vision filter, pricing tags, and Custom ID option. */
    private fun showOpenRouterModelPicker(isBackup: Boolean) {
        val allModels = prefs.openrouterModels
        val selectedId = if (isBackup) prefs.openrouterBackupModel else prefs.openrouterModel
        var visionOnly = true
        var query = ""

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(8f))
            setBackgroundColor(bgPage)
        }
        val searchField = cleanInput(getString(R.string.hint_search_models), "")
        container.addView(searchField, lp(bottom = 8))

        val filterBar = segmentedContainer()
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(340f))
            addView(listContainer)
        }

        lateinit var dialog: AlertDialog

        fun renderFilterAndList() {
            filterBar.removeAllViews()
            filterBar.addView(segmentBtn(getString(R.string.filter_vision_only), visionOnly) {
                visionOnly = true
                renderFilterAndList()
            })
            filterBar.addView(segmentBtn(getString(R.string.filter_all_models), !visionOnly) {
                visionOnly = false
                renderFilterAndList()
            })

            listContainer.removeAllViews()
            if (isBackup && query.isBlank()) {
                val noneActive = selectedId.isBlank()
                listContainer.addView(openRouterRow(
                    title = getString(R.string.option_none),
                    subtitle = "",
                    badge = "",
                    active = noneActive
                ) {
                    prefs.openrouterBackupModel = ""
                    AgentService.instance?.applySettings()
                    dialog.dismiss()
                    renderProviders()
                }, lp(bottom = 4))
            }

            val q = query.trim().lowercase(Locale.US)
            val filtered = allModels.filter { m ->
                (!visionOnly || m.supportsVision) &&
                    (q.isEmpty() || m.id.lowercase(Locale.US).contains(q) || m.name.lowercase(Locale.US).contains(q))
            }.take(80)

            if (filtered.isEmpty()) {
                listContainer.addView(mutedText(getString(R.string.empty_model_search)), lp(top = 12, bottom = 12))
            } else {
                for (m in filtered) {
                    val active = m.id == selectedId
                    val badge = buildString {
                        if (m.supportsVision) append(getString(R.string.badge_vision))
                        if (m.pricingLabel.isNotBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append(m.pricingLabel)
                        }
                    }
                    listContainer.addView(openRouterRow(m.name, m.id, badge, active) {
                        if (isBackup) prefs.openrouterBackupModel = m.id else prefs.openrouterModel = m.id
                        AgentService.instance?.applySettings()
                        dialog.dismiss()
                        refresh()
                    }, lp(bottom = 4))
                }
            }
        }

        container.addView(filterBar, lp(bottom = 10))
        container.addView(scroll, lp(bottom = 8))

        val customBtn = TextView(this).apply {
            text = getString(R.string.option_other_model)
            textSize = 13.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(accentBlue)
            gravity = Gravity.CENTER
            setPadding(dp(8f), dp(10f), dp(8f), dp(6f))
            setOnClickListener {
                dialog.dismiss()
                askCustomOpenRouterModel(isBackup)
            }
        }
        container.addView(customBtn)

        // Every keystroke used to rebuild the whole list; one rebuild 250ms after the last key is enough.
        val searchTick = android.os.Handler(android.os.Looper.getMainLooper())
        val applySearch = Runnable { renderFilterAndList() }
        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                query = s?.toString().orEmpty()
                searchTick.removeCallbacks(applySearch)
                searchTick.postDelayed(applySearch, 250)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        dialog = AlertDialog.Builder(this, dialogTheme)
            .setTitle(getString(if (isBackup) R.string.label_backup_model else R.string.dialog_openrouter_model_title))
            .setView(container)
            .setNegativeButton(getString(R.string.btn_cancel), null)
            .create()
        dialog.setOnDismissListener { searchTick.removeCallbacks(applySearch) }
        renderFilterAndList()
        dialog.show()
    }

    private fun openRouterRow(title: String, subtitle: String, badge: String, active: Boolean, onClick: () -> Unit) =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = rounded(
                if (active) 0x1D218DFA else bgField,
                12f,
                if (active) accentBlue else strokeSubtle
            )
            setOnClickListener { onClick() }
            val topRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            topRow.addView(TextView(this@MainActivity).apply {
                text = (if (active) "✓ " else "") + title
                textSize = 13.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (active) accentBlue else textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6f) }
            })
            if (badge.isNotBlank()) {
                topRow.addView(TextView(this@MainActivity).apply {
                    text = badge
                    textSize = 11f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(if (active) accentBlue else accentGreen)
                })
            }
            addView(topRow)
            if (subtitle.isNotBlank()) {
                addView(TextView(this@MainActivity).apply {
                    text = subtitle
                    textSize = 11.5f
                    setTextColor(textMuted)
                    setPadding(0, dp(2f), 0, 0)
                })
            }
        }

    private fun askCustomOpenRouterModel(isBackup: Boolean) {
        val current = if (isBackup) prefs.openrouterBackupModel else prefs.openrouterModel
        val field = cleanInput("provider/model-id", current)
        AlertDialog.Builder(this, dialogTheme)
            .setTitle(getString(R.string.dialog_other_model_title))
            .setView(field)
            .setPositiveButton(getString(R.string.btn_use)) { _, _ ->
                val id = field.text.toString().trim()
                if (id.isNotEmpty() || isBackup) {
                    if (isBackup) prefs.openrouterBackupModel = id else prefs.openrouterModel = id
                    AgentService.instance?.applySettings()
                    refresh()
                }
            }
            .setNegativeButton(getString(R.string.btn_cancel), null)
            .showTracked()
    }

    private fun backupOptions() = listOf(
            "auto" to getString(R.string.backup_auto),
            "off" to getString(R.string.backup_off),
            "openrouter" to "OpenRouter",
            "gemini_flash" to "Gemini Flash",
            "deepseek" to "DeepSeek",
            "chatgpt" to "ChatGPT",
            "claude" to "Claude",
        )

    private fun addBackupProviderPicker() {
        val options = backupOptions()
        val currentLabel = options.firstOrNull { it.first == prefs.backupProvider }?.second ?: prefs.backupProvider
        providerConfig.addView(divider(), lp(top = 8, bottom = 10))
        providerConfig.addView(rowLabel(getString(R.string.label_backup_provider)), lp(bottom = 6))
        providerConfig.addView(pickerField(currentLabel) {
            val labels = options.map { it.second }.toTypedArray()
            val idx = options.indexOfFirst { it.first == prefs.backupProvider }
            AlertDialog.Builder(this, dialogTheme)
                .setTitle(getString(R.string.dialog_backup_provider_title))
                .setSingleChoiceItems(labels, idx) { d, which ->
                    d.dismiss()
                    prefs.backupProvider = options[which].first
                    AgentService.instance?.applySettings()
                    refresh()
                }
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .showTracked()
        }, lp(bottom = 4))
        providerConfig.addView(mutedText(getString(R.string.hint_backup_provider)), lp(bottom = 4))
    }

    private fun addChatGptModelPickers() {
        val models = prefs.chatGptModels
        val model = prefs.chatGptModel
        val info = models.firstOrNull { it.id == model }
        val efforts = info?.efforts?.ifEmpty { null } ?: ChatGptModelInfo.STANDARD_EFFORTS
        val effort = prefs.chatGptEffectiveEffort(model)

        providerConfig.addView(rowLabel(getString(R.string.label_model)), lp(top = 4, bottom = 6))
        providerConfig.addView(pickerField(info?.name ?: model) {
            val names = models.map { it.name } + getString(R.string.option_other_model)
            AlertDialog.Builder(this, dialogTheme)
                .setTitle(getString(R.string.dialog_chatgpt_model_title))
                .setSingleChoiceItems(names.toTypedArray(), models.indexOfFirst { it.id == model }) { d, which ->
                    d.dismiss()
                    if (which < models.size) {
                        prefs.chatGptModel = models[which].id
                        AgentService.instance?.applySettings()
                        refresh()
                    } else askCustomChatGptModel()
                }
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .showTracked()
        }, lp(bottom = 4))
        val hint = when {
            models.isEmpty() && prefs.chatGptSignedIn -> getString(R.string.hint_no_model_list_refresh)
            models.isEmpty() -> getString(R.string.hint_signin_model_list)
            info == null -> getString(R.string.hint_model_not_in_list)
            else -> info.description
        }
        if (hint.isNotBlank()) providerConfig.addView(mutedText(hint), lp(bottom = 10))

        providerConfig.addView(rowLabel(getString(R.string.label_reasoning)), lp(bottom = 6))
        providerConfig.addView(pickerField(effortLabel(effort)) {
            AlertDialog.Builder(this, dialogTheme)
                .setTitle(getString(R.string.dialog_reasoning_title))
                .setSingleChoiceItems(efforts.map { effortLabel(it) }.toTypedArray(), efforts.indexOf(effort)) { d, which ->
                    d.dismiss()
                    prefs.setChatGptEffort(model, efforts[which])
                    AgentService.instance?.applySettings()
                    renderProviders()
                }
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .showTracked()
        }, lp(bottom = 4))
        providerConfig.addView(mutedText(getString(R.string.hint_reasoning_slower)), lp(bottom = 8))

        if (prefs.chatGptSignedIn) {
            providerConfig.addView(TextView(this).apply {
                text = getString(R.string.btn_refresh_list); textSize = 13f; setTypeface(typeface, Typeface.BOLD)
                setTextColor(accentBlue); setPadding(0, dp(6f), 0, dp(6f))
                setOnClickListener {
                    text = getString(R.string.btn_refreshing); isEnabled = false
                    scope.launch {
                        try {
                            val models = chatGptAuth.refreshModels()
                            Toast.makeText(this@MainActivity, getString(R.string.toast_models_count, models.size), Toast.LENGTH_SHORT).show()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Toast.makeText(this@MainActivity, e.message ?: getString(R.string.err_generic), Toast.LENGTH_LONG).show()
                        }
                        renderProviders()
                    }
                }
            }, lp(bottom = 4))
        }
    }

    private fun askCustomVoiceLanguage() {
        val initial = if (prefs.languageMode == VoiceLanguages.AUTO_CODE) "" else prefs.languageMode
        val field = cleanInput(getString(R.string.hint_custom_language_code), initial)
        AlertDialog.Builder(this, dialogTheme)
            .setTitle(getString(R.string.dialog_other_language_title))
            .setView(field)
            .setPositiveButton(getString(R.string.btn_use)) { _, _ ->
                val raw = field.text.toString().trim()
                if (raw.isNotEmpty()) {
                    prefs.languageMode = VoiceLanguages.normalize(raw)
                    AgentService.instance?.applySettings()
                    refresh()
                }
            }
            .setNegativeButton(getString(R.string.btn_cancel), null)
            .showTracked()
    }

    private fun askCustomChatGptModel() {
        val field = cleanInput(getString(R.string.hint_custom_model_id), prefs.chatGptModel)
        AlertDialog.Builder(this, dialogTheme)
            .setTitle(getString(R.string.dialog_other_model_title))
            .setView(field)
            .setPositiveButton(getString(R.string.btn_use)) { _, _ ->
                val id = field.text.toString().trim()
                if (id.isNotEmpty()) {
                    prefs.chatGptModel = id
                    AgentService.instance?.applySettings()
                    refresh()
                }
            }
            .setNegativeButton(getString(R.string.btn_cancel), null)
            .showTracked()
    }

    private fun effortLabel(e: String) = when (e.lowercase(Locale.US)) {
        "xhigh" -> getString(R.string.effort_xhigh)
        "high" -> getString(R.string.effort_high)
        "medium" -> getString(R.string.effort_medium)
        "low" -> getString(R.string.effort_low)
        "minimal" -> getString(R.string.effort_minimal)
        "none" -> getString(R.string.effort_none)
        else -> e.replaceFirstChar { it.uppercase() }
    }

    private fun pickerField(value: String, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(13f), dp(11f), dp(13f), dp(11f))
        background = diveFieldDrawable(d, 14f)
        setOnClickListener { onClick() }
        addView(TextView(this@MainActivity).apply {
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            text = value; textSize = 14f; setTextColor(textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        addView(TextView(this@MainActivity).apply { text = "▾"; textSize = 14f; setTextColor(textMuted) })
    }

    private fun rowLabel(s: String) = TextView(this).apply {
        text = s; textSize = 13f; setTextColor(textMuted); setTypeface(typeface, Typeface.BOLD)
    }

    private fun mutedText(s: String) = TextView(this).apply {
        text = s; textSize = 12f; setTextColor(textHint)
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(strokeSubtle)
        layoutParams = LinearLayout.LayoutParams(-1, dp(1f))
    }

    private fun segmentedContainer() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
        background = rounded(0x14FFFFFF, 16f, strokeSubtle)
    }

    private fun segmentBtn(label: String, active: Boolean, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 13f; gravity = Gravity.CENTER
        minimumHeight = dp(44f)
        setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
        setTextColor(if (active) DivePalette.ON_ACCENT else textPrimary)
        setPadding(0, dp(9f), 0, dp(9f))
        background = if (active) diveGradientPill(d, DivePalette.SKY_START, DivePalette.SKY_DEEP, 11f) else null
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        setOnClickListener { onClick() }
    }

    private fun accessRow(title: String, enabled: Boolean, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        // 14sp of text and 11dp of padding came to about 40dp: a row you tap is a 48dp target.
        minimumHeight = dp(48f)
        setPadding(dp(2f), dp(11f), dp(2f), dp(11f))
        addDiveRipple(12f)
        setOnClickListener { onClick() }
        addView(TextView(this@MainActivity).apply {
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            text = title
            textSize = 14f
            setTextColor(textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        addView(TextView(this@MainActivity).apply {
            text = getString(if (enabled) R.string.status_on else R.string.btn_enable)
            textSize = 12.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (enabled) accentGreen else accentBlue)
        })
    }

    private fun switchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2f), dp(6f), dp(2f), dp(6f))
        addView(TextView(this@MainActivity).apply {
            text = title; textSize = 14f; setTextColor(textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        addView(Switch(this@MainActivity).apply {
            isChecked = checked
            val on = android.content.res.ColorStateList.valueOf(DivePalette.SEA)
            val off = android.content.res.ColorStateList.valueOf(0xFF3A4A63.toInt())
            thumbTintList = if (checked) on else off
            trackTintList = if (checked) on else off
            setOnCheckedChangeListener { _, v ->
                thumbTintList = if (v) on else off
                trackTintList = if (v) on else off
                onChange(v)
            }
        })
    }

    private fun cleanInput(hint: String, value: String, secret: Boolean = false) = EditText(this).apply {
        this.hint = hint; setText(value); isSingleLine = true
        setHintTextColor(textHint); setTextColor(textPrimary); textSize = 14f
        setPadding(dp(13f), dp(10f), dp(13f), dp(10f))
        background = diveFieldDrawable(d, 14f)
        if (secret) maskSecret()
    }

    private fun keySaveRow(field: EditText, btnLabel: String, onSave: (TextView, ProgressBar) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(field, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8f) })
        // INVISIBLE, not GONE: the space stays reserved, so the button does not jump when it appears.
        val spinner = ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleSmall).apply {
            visibility = View.INVISIBLE
            indeterminateTintList = android.content.res.ColorStateList.valueOf(accentBlue)
        }
        addView(spinner, LinearLayout.LayoutParams(dp(18f), dp(18f)).apply { marginEnd = dp(8f) })
        addView(TextView(this@MainActivity).apply {
            text = btnLabel; textSize = 13f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
            setPadding(dp(15f), dp(10f), dp(15f), dp(10f))
            background = diveGradientPill(d, DivePalette.SKY_START, DivePalette.SKY_DEEP, 14f)
            setOnClickListener { onSave(this, spinner) }
        })
    }

    private fun pillButton(label: String, color: Int, large: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = if (large) 16.5f else 15f
        setTextColor(if (color == accentRed) Color.WHITE else DivePalette.ON_ACCENT)
        setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
        minHeight = dp(if (large) 58f else 50f)
        background = when (color) {
            accentBlue -> diveGradientPill(d, DivePalette.SKY_START, DivePalette.SKY_DEEP)
            accentRed -> diveGradientPill(d, DivePalette.DANGER_START, DivePalette.DANGER_END)
            accentGreen -> diveGradientPill(d, DivePalette.SEA_LIGHT, DivePalette.SEA)
            else -> rounded(color, 999f)
        }
        applySkyElevation(if (large) 5f else 3f, if (color == accentRed) 0x45D93F41 else 0x45218DFA)
        setPadding(dp(20f), dp(if (large) 15f else 12f), dp(20f), dp(if (large) 15f else 12f))
        setOnClickListener { onClick() }
    }

    private fun lp(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top.toFloat()); bottomMargin = dp(bottom.toFloat()) }

    private val shareRequest = ShareRequest()
    private var projectionAskedThisSession = false
    private lateinit var projectionStatusText: TextView
    private lateinit var privateAppsLabel: TextView
    private lateinit var rulesBox: LinearLayout
    private lateinit var memoryBox: LinearLayout

    /**
     * Adds every installed app whose own name says bank or wallet to the private list, so a bank app
     * is covered before it is ever opened instead of after the user remembers to add it by hand.
     */
    private fun addBankApps() {
        scope.launch {
            val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { scanBankApps() }
            if (found.isEmpty()) {
                Toast.makeText(this@MainActivity, getString(R.string.bank_apps_none), Toast.LENGTH_LONG).show()
                return@launch
            }
            // He chooses which of them are private: nothing is added blind.
            val checked = BooleanArray(found.size) { true }
            AlertDialog.Builder(this@MainActivity, dialogTheme)
                .setTitle(getString(R.string.btn_add_bank_apps))
                .setMultiChoiceItems(found.map { it.second }.toTypedArray(), checked) { _, which, isChecked ->
                    checked[which] = isChecked
                }
                .setPositiveButton(getString(R.string.btn_add)) { _, _ ->
                    val picked = found.filterIndexed { i, _ -> checked[i] }.map { it.first.lowercase() }
                    if (picked.isEmpty()) return@setPositiveButton
                    val merged = (prefs.privateAppSet + picked).toSortedSet()
                    prefs.privateApps = merged.joinToString(",")
                    updatePrivateAppsLabel()
                    Toast.makeText(this@MainActivity, getString(R.string.bank_apps_added, picked.size), Toast.LENGTH_LONG).show()
                }
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .showTracked()
        }
    }

    /**
     * Installed apps whose name is a bank or a wallet, found by a whole word in the label or a package
     * segment, so a game with "bank" inside a longer word is not swept in. Launcher apps only: that is
     * what the user can open, and it is the query that keeps working under package visibility.
     */
    private fun scanBankApps(): List<Pair<String, String>> {
        val words = listOf(
            "بنك", "مصرف", "محفظة", "كاش", "bank", "wallet", "cash", "instapay", "fawry", "meeza",
            "telda", "paymob", "masary", "dopay", "cib", "nbe", "qnb", "banque", "misr", "alexbank",
            "adcb", "hsbc", "emirates nbd", "agricole", "aaib", "suez",
        )
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val launchers = packageManager.queryIntentActivities(intent, 0)
        return launchers.mapNotNull { ri ->
            val pkg = ri.activityInfo.packageName
            if (pkg == packageName) return@mapNotNull null
            val label = runCatching { ri.loadLabel(packageManager).toString() }.getOrDefault(pkg)
            val segments = pkg.lowercase().split('.', '_', '-')
            val labelWords = label.lowercase().split(' ', '-', '_')
            val hit = words.any { w ->
                val wl = w.lowercase()
                // A short word (cib, nbe, qnb) only matches whole, so "BMW" or "Amanda" is not a bank.
                val whole = wl.length < 4
                fun m(part: String) = if (whole) part == wl else (part == wl || part.startsWith(wl))
                labelWords.any { m(it) } || segments.any { m(it) }
            }
            if (hit) pkg to label else null
        }.distinctBy { it.first }.sortedBy { it.second }
    }

    private fun updatePrivateAppsLabel() {
        val list = prefs.privateAppSet
        // Real names: the package ids mean nothing to the user.
        privateAppsLabel.text = if (list.isEmpty()) getString(R.string.private_apps_none)
        else list.map { pkg ->
            runCatching {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg)
        }.sorted().joinToString("، ")
    }

    /** The editable private-app list: screen reading, pictures and the model all stop for these apps. */
    private fun pickPrivateApps() {
        val pm = packageManager
        // ~400 ms of PackageManager work: never on the main thread.
        scope.launch {
            val apps = withContext(Dispatchers.IO) {
                runCatching {
                    pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                        .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                        .distinctBy { it.first }
                        .sortedBy { it.second.lowercase() }
                }.getOrDefault(emptyList())
            }
            if (apps.isNotEmpty()) showPrivateAppsDialog(apps)
        }
    }

    private fun showPrivateAppsDialog(apps: List<Pair<String, String>>) {
        val current = prefs.privateAppSet
        val labels = apps.map { "${it.second}  (${it.first})" }.toTypedArray()
        val checked = apps.map { it.first.lowercase() in current }.toBooleanArray()
        AlertDialog.Builder(this, dialogTheme)
            .setTitle(R.string.label_private_apps)
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val picked = apps.filterIndexed { i, _ -> checked[i] }.map { it.first }
                // Unchecking removes protection, and a package that is not in this list keeps its state.
                val shown = apps.map { it.first.lowercase() }.toSet()
                prefs.setPrivateApps(picked + current.filter { it !in shown })
                updatePrivateAppsLabel()
                AgentService.instance?.screen?.invalidateCache()
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .showTracked()
    }

    private fun copyBridgeToken() {
        val token = prefs.bridgeToken
        if (Build.VERSION.SDK_INT < 30) {
            // Android 10 refuses background clipboard writes, so the token is shown to be typed by hand.
            AlertDialog.Builder(this, dialogTheme)
                .setTitle(R.string.label_bridge_token)
                .setMessage(token)
                .setPositiveButton(android.R.string.ok, null)
                .showTracked()
            return
        }
        val cm = getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("PhoneDive", token))
        Toast.makeText(this, getString(R.string.toast_token_copied), Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val REQ_MIC_AND_START = 101
        const val REQ_SETUP_MIC = 102
        const val REQ_MEDIA_PROJECTION = 103
        const val REQ_ASSISTANT_ROLE = 104
        const val STATE_SHOWING_SETTINGS = "showing_settings"
        const val STATE_PENDING_REQUEST = "pending_request"
        const val STATE_PENDING_MIC_START = "pending_mic_start"
        const val STATE_PROJECTION_ASKED = "projection_asked"
    }
}
