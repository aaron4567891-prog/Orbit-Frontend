package au.retrocove.frontend

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.DocumentsContract
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * The welcome and setup a new player sees once, before their library: where their data lives, the look, their games,
 * artwork from another frontend, artwork downloads and the home screen. Steps that are optional can be skipped,
 * it carries on where it was left if Retro Cove closes part way, and Settings → System runs it again.
 * A is choose, B goes back a step; touch works too.
 */
/**
 * [intro], when above 0, has a fresh start's opening play inside the welcome itself: the TV switches on in the middle of
 * the screen over that many milliseconds, then rises into place. One window does all of it, so nothing changes hands.
 */
internal class WelcomeSetup(private val activity: MainActivity, private val host: Host, private val intro: Long = 0L) {
    /** What setup needs from the library screen. */
    interface Host {
        fun pickGamesFolder(result: (Uri?) -> Unit)
        /** Android's folder picker, opened on [initial]; the result is its reply, or null when cancelled. */
        fun pickFolder(initial: Uri?, result: (Intent?) -> Unit)
        fun scanner(): RomLibraryScan
        fun addGamesFolder(uri: Uri)
        /** Stops reading games from [tree]: as a games folder, and as any system's folder in it. Files are kept. */
        fun removeGamesFolder(tree: Uri)
        /** Every folder games are read from: the games folders, and folders chosen for one system. */
        fun gamesFolders(): List<Uri>
        /** Games found so far and the systems they are in. */
        fun gamesFound(): Pair<Int, Int>
        fun themeChosen()
        /** The user data folder changed (a folder chosen, or an earlier install's folder taken over). */
        fun dataFolderChanged()
        fun importArtwork()
        /** Setup is over, [completed] or closed part way; the games scan may still be running. */
        fun finished(completed: Boolean = true)
    }

    private enum class Step { WELCOME, DATA, LOOK, GAMES, IMPORT, ARTWORK, HOME, DONE }

    companion object {
        private const val PREFS = "startup"
        private const val DONE_KEY = "setupDone"
        private const val STEP_KEY = "setupStep"
        /** Whether this install still needs setup: it runs once per install, whatever folder the data is in. */
        fun needed(context: Context) = !context.getSharedPreferences(PREFS, 0).getBoolean(DONE_KEY, false)
        private val FOCUS = Color.rgb(255, 106, 136)
        private val INK = Color.WHITE
        private val MUTED = Color.rgb(184, 178, 208)
        private val GOOD = Color.rgb(64, 214, 224)
        private const val SCREENSCRAPER_SIGN_UP = "https://www.screenscraper.fr/membreinscription.php"
    }

    private val prefs = activity.getSharedPreferences(PREFS, 0)
    private val density = activity.resources.displayMetrics.density
    private val worker = Executors.newSingleThreadExecutor()
    /**
     * Setup was finished before and is run again from Settings. Nothing is reset: each page shows what is set now and
     * changes only what the player picks. It starts from the welcome, and B there closes it.
     */
    private val again = !needed(activity)
    private var step = if (again) Step.WELCOME
        else runCatching { Step.valueOf(prefs.getString(STEP_KEY, null) ?: "") }.getOrDefault(Step.WELCOME)
    private val dialog = Dialog(activity, android.R.style.Theme_Material_NoActionBar_Fullscreen)
    private val page = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(activity).apply {
        isFillViewport = true; isVerticalScrollBarEnabled = false; defaultFocusHighlightEnabled = false
    }
    private val stepLabel = text("", 13f, MUTED)
    private val hints = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
    /** A line that changes as work goes on: copying data, scanning games. */
    private var status: TextView? = null
    private var busy = false
    private var notice: String? = null
    private var artworkImported = false
    /** Where the opening logo is, while the welcome is still to take over from it. */
    private var arrival: android.graphics.Rect? = null
    /** The welcome is still to open with the TV switching on (see [intro]). */
    private var switchingOn = false
    /**
     * The library's data is read. When the welcome plays the opening it shows before then, and nothing past the
     * welcome itself can be used until [libraryLoaded].
     */
    private var loaded = intro == 0L
    /** Games folders were added or opened again on the Games step; they are scanned when the player moves on. */
    private var foldersChanged = false
    /** The games folder asked about on the Games step: A on it again removes it. */
    private var removing: Uri? = null
    /** Games folders were added or opened again while a scan was already running, so another one follows it. */
    private var rescan = false
    /** The scan's progress bar and line on the page showing, if it shows them. */
    private var scanBar: ProgressLine? = null
    private var scanText: TextView? = null
    private val scanListener: () -> Unit = { scanUpdated() }
    /** The importer opens once the scan started from the Import step finishes. */
    private var importAfterScan = false
    private var themes: ThemeGalleryPanel? = null
    val isShowing get() = dialog.isShowing

    init {
        val root = FrameLayout(activity).apply {
            addView(CoveSkyView(activity, moveFor = intro), FrameLayout.LayoutParams(-1, -1))
        }
        val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val top = LinearLayout(activity).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            addView(stepLabel)
        }
        column.addView(top, LinearLayout.LayoutParams(-1, -2))
        scroll.addView(FrameLayout(activity).apply {
            addView(page, FrameLayout.LayoutParams(pageWidth(), -2, Gravity.CENTER_HORIZONTAL))
        }, FrameLayout.LayoutParams(-1, -2))
        column.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })
        column.addView(hints, LinearLayout.LayoutParams(-1, dp(36)))
        root.addView(column, FrameLayout.LayoutParams(-1, -1).apply {
            setMargins(dp(28), dp(18), dp(28), dp(12))
        })
        dialog.setContentView(root)
        dialog.setCancelable(false)
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.setOnKeyListener { _, keyCode, event -> StickPress.ignored(event) || key(keyCode, event) }
        dialog.setOnDismissListener {
            worker.shutdownNow()
            // The library may have put its own listener on the scan by now; only setup's own is taken off.
            if (loaded && host.scanner().onUpdate === scanListener) host.scanner().onUpdate = null
        }
    }

    /**
     * Shows setup. [arrivingFrom] is where the opening logo is on screen: the welcome then opens with no page change,
     * its logo in that same place, and the logo rises into its spot as the title writes itself in.
     */
    fun show(arrivingFrom: android.graphics.Rect? = null) {
        if (loaded) host.scanner().onUpdate = scanListener
        arrival = arrivingFrom?.takeIf { step == Step.WELCOME }
        switchingOn = intro > 0L && step == Step.WELCOME
        if (arrival != null || switchingOn) dialog.window?.setWindowAnimations(0)
        dialog.show()
        FrontendNavigationBar.apply(activity, dialog.window)
        render()
    }

    fun dismiss() { if (dialog.isShowing) dialog.dismiss() }

    /** The library's data is read now, so setup can go on past the welcome (see [loaded]). */
    fun libraryLoaded() {
        if (loaded) return
        loaded = true
        if (dialog.isShowing) host.scanner().onUpdate = scanListener
    }

    /** Back from Android's settings or a picker: what it changed (home app set, shortcuts allowed) shows at once. */
    fun resumed() {
        // The welcome shows nothing Android's settings or a picker can change, and redrawing it would cut its arrival
        // short (Retro Cove resumes a moment after it opens, as focus settles between the screens).
        if (dialog.isShowing && !busy && step != Step.WELCOME) render(keepFocus = true)
    }

    fun artworkImported(imported: Boolean) {
        if (imported) artworkImported = true
        resumed()
    }

    // Controls

    /**
     * Buttons pressed down while setup shows. The press that opened setup (A on "Run setup again") is let go here, and
     * must not also press the welcome's button.
     */
    private val pressed = mutableSetOf<Int>()

    private fun key(keyCode: Int, event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) pressed.add(keyCode)
        val up = event.action == KeyEvent.ACTION_UP && !event.isCanceled && pressed.remove(keyCode)
        when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> {
                if (up) {
                    val focused = dialog.currentFocus
                    if (focused is EditText) {
                        focused.requestFocus()
                        activity.getSystemService(InputMethodManager::class.java)?.showSoftInput(focused, 0)
                    } else focused?.performClick()
                }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> {
                if (up) back()
                return true
            }
            KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT,
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2,
            KeyEvent.KEYCODE_MENU -> return true
        }
        return false
    }

    private fun back() {
        if (busy) return
        val previous = Step.values().getOrNull(step.ordinal - 1)
            ?: return if (again) close() else Unit
        go(previous)
    }

    /** Closes setup run again from Settings, leaving everything as it is now. */
    private fun close() {
        prefs.edit().remove(STEP_KEY).apply()
        host.finished(completed = false)
        dialog.dismiss()
    }

    private fun next() {
        if (busy || !loaded) return
        // Every games folder is chosen by now: the scan runs while the rest of setup goes on.
        if (step == Step.GAMES && (foldersChanged || host.gamesFound().first == 0 && readyFolders().isNotEmpty())) {
            foldersChanged = false; scanGames()
        }
        val following = Step.values().getOrNull(step.ordinal + 1) ?: return finish()
        go(following)
    }

    private fun go(to: Step) {
        step = to; notice = null; removing = null
        prefs.edit().putString(STEP_KEY, to.name).apply()
        render()
        scroll.scrollTo(0, 0)
    }

    private fun finish() {
        prefs.edit().putBoolean(DONE_KEY, true).remove(STEP_KEY).apply()
        // Setup offered the home screen itself, so the one-time question at startup is not asked as well.
        runCatching { UserDataStore.put(activity, "settings", "homeRoleAsked", 1) }
        // The screen under setup is ready before setup goes, so nothing shows in between.
        host.finished()
        dialog.dismiss()
    }

    // Pages

    private fun render(keepFocus: Boolean = false) {
        val focusedTag = if (keepFocus) dialog.currentFocus?.tag else null
        page.removeAllViews(); status = null; scanBar = null; scanText = null
        val numbered = Step.values().filter { it != Step.WELCOME && it != Step.DONE }
        stepLabel.text = numbered.indexOf(step).takeIf { it >= 0 }?.let { "Step ${it + 1} of ${numbered.size}" } ?: ""
        when (step) {
            Step.WELCOME -> welcome()
            Step.DATA -> data()
            Step.LOOK -> look()
            Step.GAMES -> games()
            Step.IMPORT -> import()
            Step.ARTWORK -> artwork()
            Step.HOME -> home()
            Step.DONE -> done()
        }
        notice?.let { page.addView(text(it, 15f, FOCUS).apply { setPadding(0, dp(14), 0, 0) }) }
        setHints(when {
            step != Step.WELCOME -> listOf("A" to "Choose", "B" to "Back")
            again -> listOf("A" to "Start", "B" to "Close")
            else -> listOf("A" to "Start")
        })
        // The welcome sits in the middle of the screen; other pages read from the top.
        (page.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
            val gravity = if (step == Step.WELCOME) Gravity.CENTER else Gravity.CENTER_HORIZONTAL
            if (params.gravity != gravity) { params.gravity = gravity; page.layoutParams = params }
        }
        // Focused now, before the page is drawn, so no frame shows the choice unhighlighted. From touch, so A works at
        // once even if the screen was last touched.
        val target = focusedTag?.let { tag -> page.findViewWithTag<View>(tag) }?.takeIf { it.isShown && it.isEnabled }
            ?: firstChoice(page)
        // Android can only move focus once the window has it, a frame later: the choice is drawn highlighted now.
        target?.let { it.onFocusChangeListener?.onFocusChange(it, true) }
        if (target?.requestFocusFromTouch() != true) page.post { (target ?: firstChoice(page))?.requestFocusFromTouch() }
    }

    private fun welcome() {
        val centre = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        // The logo sits in a frame that does the moving, so the logo's own switch-on can fade and grow it as well.
        val logo = CoveLogoView(activity)
        val mark = FrameLayout(activity).apply { addView(logo, FrameLayout.LayoutParams(-1, -1)) }
        centre.addView(mark, LinearLayout.LayoutParams(dp(104), dp(104)))
        val title = CoveTitleView(activity, "Retro Cove", 40f)
        centre.addView(title, LinearLayout.LayoutParams(-2, -2))
        val tagline = text("All your games, old and new, in one cosy place.", 18f, MUTED).apply {
            gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(20))
        }
        centre.addView(tagline)
        val start = button("start", "Get started", primary = true) { next() }
        centre.addView(start, LinearLayout.LayoutParams(dp(260), dp(54)))
        page.addView(centre, LinearLayout.LayoutParams(-1, -2))
        val rest = listOf(tagline, start, hints)
        if (switchingOn) { switchingOn = false; arrive(null, mark, title, rest, switchOn = logo); return }
        val from = arrival ?: return
        arrival = null
        arrive(from, mark, title, rest)
    }

    /**
     * The welcome taking over from the opening logo in one motion: the logo starts exactly where the opening one is
     * and rises into place, the title writes itself in under it, then the tagline, the button and the button hint
     * rise in one after another. With no [from], the logo starts in the middle of the screen as the opening logo
     * would be, and [switchOn] switches on there first.
     */
    private fun arrive(from: android.graphics.Rect?, logo: View, title: CoveTitleView, rest: List<View>, switchOn: CoveLogoView? = null) {
        rest.forEach { it.alpha = 0f }
        title.visibility = View.INVISIBLE
        page.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (logo.width == 0) return true
                page.viewTreeObserver.removeOnPreDrawListener(this)
                val at = IntArray(2); logo.getLocationOnScreen(at)
                val start = from ?: page.rootView.let { root ->
                    val corner = IntArray(2); root.getLocationOnScreen(corner)
                    val cx = corner[0] + root.width / 2; val cy = corner[1] + root.height / 2; val half = dp(140) / 2
                    android.graphics.Rect(cx - half, cy - half, cx + half, cy + half)
                }
                logo.translationX = start.exactCenterX() - (at[0] + logo.width / 2f)
                logo.translationY = start.exactCenterY() - (at[1] + logo.height / 2f)
                logo.scaleX = start.width().toFloat() / logo.width; logo.scaleY = logo.scaleX
                val move = {
                    title.visibility = View.VISIBLE
                    title.write(duration = 1500L, delay = 380L)
                    val ease = android.view.animation.PathInterpolator(0.33f, 0f, 0.15f, 1f)
                    logo.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f)
                        .setStartDelay(120L).setDuration(950L).setInterpolator(ease).start()
                    rest.forEachIndexed { index, view ->
                        view.translationY = dp(14).toFloat()
                        view.animate().alpha(1f).translationY(0f).setStartDelay(1150L + index * 170L)
                            .setDuration(480L).setInterpolator(ease).start()
                    }
                }
                // The rise follows straight on from the switch-on, timed from it rather than from the clock, so a slow
                // first frame cannot overlap the two.
                if (switchOn != null) switchOn.powerOn(intro, layer = false) { if (dialog.isShowing) move() } else move()
                return true
            }
        })
    }

    private fun data() {
        heading("Where should your data live?",
            "Retro Cove keeps your settings, themes and artwork together in one folder.")
        val location = UserDataStore.location(activity)
        val internal = location == "Internal app storage"
        choice("data/app", "Inside Retro Cove", "The simplest choice. It is removed if you uninstall Retro Cove.",
            if (internal) "✓ In use" else null) {
            if (!internal) notice = "Your data is already in a folder you chose. Choose a folder again to move it."
            render(keepFocus = true)
        }
        choice("data/folder", "A folder you choose",
            "Anywhere on this device or an SD card. Your artwork and settings stay safe if you reinstall. Create or choose an empty folder.",
            if (!internal) "✓ ${folderName(location)}" else null) {
            host.pickFolder(storageFolder("RetroCove")) { result -> result?.let(::useChosenFolder) }
        }
        choice("data/existing", "Use my existing folder",
            "From an earlier install of Retro Cove or Orbit. Your settings, themes, artwork and game lists come back.") {
            host.pickFolder(storageFolder("Orbit")) { result -> result?.let { adoptFolder(it) } }
        }
        statusLine("Now: ${if (internal) "inside Retro Cove" else folderName(location)}")
        stepButtons()
    }

    private fun look() {
        heading("Pick a look", "Each look lays out your library its own way. You can change it any time in Settings.")
        val gallery = themes ?: ThemeGalleryPanel(activity) {}.also { themes = it }
        val twoScreens = DualScreenManager(activity).displays().any { it.displayId != android.view.Display.DEFAULT_DISPLAY }
        val preferred = listOf("ember", "slate", "midnight", OrbitThemes.SPLIT_THEME)
        val looks = OrbitThemes.list()
            .filter { it.id != OrbitThemes.SPLIT_THEME || twoScreens }
            .sortedBy { preferred.indexOf(it.id).let { at -> if (at < 0) preferred.size else at } }
        val current = OrbitThemes.current().id
        val columns = if (pageWidthDp() >= 760) 3 else 2
        looks.chunked(columns).forEach { row ->
            val line = LinearLayout(activity)
            row.forEach { theme ->
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(10), dp(10), dp(12))
                    addView(gallery.picture(theme), LinearLayout.LayoutParams(-1, -2))
                    addView(text(theme.name, 18f).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(8), 0, 0) })
                    addView(text(theme.description, 13f, MUTED).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END })
                    if (theme.id == current) addView(text("✓ In use", 14f, GOOD).apply { setPadding(0, dp(4), 0, 0) })
                }
                focusable(card, "look/${theme.id}") { chooseLook(theme) }
                line.addView(card, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) })
            }
            repeat(columns - row.size) { line.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f)) }
            page.addView(line, LinearLayout.LayoutParams(-1, -2))
        }
        stepButtons()
    }

    private fun games() {
        heading("Add your games",
            "Choose the folder that holds your games. Retro Cove finds the system folders inside it, such as psx, snes or gba, " +
                "and adds every game in them when setup finishes.")
        val missing = foldersNeedingAccess()
        if (missing.isNotEmpty()) {
            page.addView(text("Your earlier install used these folders. Choose each one again so Retro Cove can open your games.", 15f, MUTED).apply {
                setPadding(0, dp(4), 0, dp(4))
            })
            missing.forEach { tree ->
                choice("games/access/$tree", folderName(DocumentsContract.getTreeDocumentId(tree)), "Press A, then choose this same folder.", "Needs access") {
                    host.pickFolder(DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))) { result ->
                        result?.let { regrant(it, tree) }
                    }
                }
            }
        }
        val folders = readyFolders()
        // A system's own folder inside a games folder already listed (as Orbit's library may have kept for one system)
        // is read with that folder, so only the outer one shows.
        folders.filter { tree -> folders.none { it != tree && covers(it, tree) } }.forEach { tree ->
            val name = folderName(DocumentsContract.getTreeDocumentId(tree))
            if (removing == tree) choice("games/folder/$tree", name,
                "Press A again to remove it. The games stay on your device; Retro Cove just stops reading this folder.", "Remove?") {
                removing = null
                runCatching { host.removeGamesFolder(tree) }
                    .onSuccess { foldersChanged = true; notice = "Removed $name." }
                    .onFailure { notice = it.message ?: "That folder could not be removed." }
                render()
            } else choice("games/folder/$tree", name, "Press A to remove this folder.", "✓ Ready") {
                removing = tree; render(keepFocus = true)
            }
        }
        choice("games/add", if (folders.isEmpty() && missing.isEmpty()) "Choose your games folder" else "Add another games folder",
            "Pick the folder with your system folders in it. You can add more than one.") {
            host.pickGamesFolder { uri ->
                if (uri != null) runCatching { host.addGamesFolder(uri) }
                    .onSuccess { foldersChanged = true; render(keepFocus = true) }
                    .onFailure { notice = it.message ?: "That folder could not be added."; render(keepFocus = true) }
            }
        }
        when {
            folders.isEmpty() -> Unit
            foldersChanged -> statusLine("Add every folder you keep games in. Retro Cove starts finding your games when you continue.")
            else -> scanProgress()
        }
        stepButtons(skip = true)
    }

    private fun import() {
        heading("Bring your artwork",
            "Used another frontend before? Copy its box art, logos, screenshots and videos into Retro Cove. It reads ES-DE, NeoStation, " +
                "LaunchBox, Pegasus, RetroArch, Batocera, RetroPie and Skraper artwork, or any folder sorted by system and artwork type.")
        val scanner = host.scanner()
        val (found, _) = host.gamesFound()
        when {
            found > 0 && !scanner.busy -> choice("import/start", "Import artwork from another frontend",
                "Choose the frontend and its media folder, preview what matches, then copy it. Your original files are kept.",
                if (artworkImported) "✓ Imported" else null) { host.importArtwork() }
            readyFolders().isEmpty() -> {
                info("Add your games first", "Artwork is matched to your games.")
                choice("import/games", "Go back to Add your games", "Choose a games folder, then come back here.") { go(Step.GAMES) }
            }
            else -> {
                // Artwork is matched to games, so the importer waits for the scan to finish.
                choice("import/start", "Import artwork from another frontend",
                    if (scanner.busy) "Retro Cove is still finding your games. The importer opens as soon as that's done."
                    else "Retro Cove looks through your games folders first, then opens the importer.",
                    if (importAfterScan) "Waiting…" else null) {
                    importAfterScan = true
                    if (!scanner.busy) scanner.start()
                    render(keepFocus = true)
                }
                scanProgress()
            }
        }
        stepButtons(skip = true)
    }

    /** Scans the games folders while setup goes on; folders added during a scan are read by another one after it. */
    private fun scanGames() {
        val scanner = host.scanner()
        if (scanner.busy) rescan = true else scanner.start()
    }

    /** A progress bar and a line saying how the scan is going: shown while it runs, then what it found. */
    private fun scanProgress() {
        val bar = ProgressLine(activity, GOOD)
        page.addView(bar, LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(16) })
        scanBar = bar
        scanText = statusLine("")
        showScan()
    }

    private fun showScan() {
        val scanner = host.scanner()
        scanBar?.apply {
            visibility = if (scanner.busy) View.VISIBLE else View.GONE
            isIndeterminate = scanner.total == 0
            max = scanner.total.coerceAtLeast(1); progress = scanner.done
        }
        val (count, systemCount) = host.gamesFound()
        scanText?.text = when {
            scanner.busy -> "Finding games… $count so far. You can carry on while this finishes."
            count == 0 -> "No games found yet."
            else -> "Found $count ${if (count == 1) "game" else "games"} across $systemCount ${if (systemCount == 1) "system" else "systems"}."
        }
    }

    private fun scanUpdated() {
        if (!dialog.isShowing) return
        val scanner = host.scanner()
        if (scanner.busy) { showScan(); return }
        if (rescan) { rescan = false; scanner.start(); return }
        val found = host.gamesFound().first
        if (importAfterScan) {
            importAfterScan = false
            if (found == 0 && step == Step.IMPORT) notice = "No games were found in your games folders."
            if (found > 0) host.importArtwork()
        }
        if (!busy && step in setOf(Step.GAMES, Step.IMPORT, Step.DONE)) render(keepFocus = true)
    }

    private fun artwork() {
        heading("Download artwork",
            "Retro Cove downloads box art, logos, screenshots and videos for your games from ScreenScraper. A free ScreenScraper " +
                "account makes downloads faster and allows more each day.")
        val saved = activity.getSharedPreferences("scraper_credentials", 0)
        val user = saved.getString("ScreenScraper.username", "").orEmpty()
        val username = field("artwork/user", "ScreenScraper username", user, secret = false)
        val password = field("artwork/password", "Password", saved.getString("ScreenScraper.password", "").orEmpty(), secret = true)
        page.addView(username, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(8) })
        page.addView(password, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(8) })
        choice("artwork/save", "Save account", "Retro Cove uses it whenever it downloads artwork.",
            if (user.isNotBlank()) "✓ Saved" else null) {
            val name = username.text.toString().trim(); val secret = password.text.toString()
            if (name.isBlank() || secret.isBlank()) { notice = "Enter your ScreenScraper username and password."; render(keepFocus = true); return@choice }
            saved.edit().putString("ScreenScraper.username", name).putString("ScreenScraper.password", secret).apply()
            notice = null; render(keepFocus = true)
        }
        choice("artwork/signup", "Create a free account", "Opens ScreenScraper's sign-up page in your browser.") {
            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SCREENSCRAPER_SIGN_UP))) }
                .onFailure { notice = "No browser is installed to open ScreenScraper."; render(keepFocus = true) }
        }
        page.addView(text("Start downloading any time from Settings → Scraping.", 14f, MUTED).apply { setPadding(0, dp(10), 0, 0) })
        stepButtons(skip = true)
    }

    /** The two things only Android can allow: Retro Cove as the home screen, and the controller shortcuts. */
    private fun home() {
        heading("Play like a console",
            "Two things Android asks you to allow. Change either any time in Android's settings.")
        val isHome = HomeRole.isDefault(activity)
        choice("home/set", "Use Retro Cove as my home screen",
            if (isHome) "Home opens Retro Cove." else "Pressing Home takes you straight to your games. Android asks you to confirm.",
            if (isHome) "✓ Set" else "Not set") {
            if (!HomeRole.isDefault(activity)) HomeRole.request(activity)
        }
        val shortcuts = SelectShortcuts.serviceOn(activity)
        choice("home/shortcuts", "Allow controller shortcuts",
            if (shortcuts) "Select + Y comes back to Retro Cove from a game, and Select + X brings up the keyboard." else
                "Select + Y comes back to Retro Cove from a game, and Select + X brings up the keyboard. In Android's list, " +
                    "choose Retro Cove controller shortcuts (it may be under Downloaded apps), switch it on, then press Back.",
            if (shortcuts) "✓ Allowed" else "Not allowed") {
            runCatching { UserDataStore.put(activity, "settings", SelectShortcuts.KEY, 1) }
            if (!SelectShortcuts.serviceOn(activity)) runCatching {
                activity.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        stepButtons(skip = true)
    }

    private fun done() {
        val centre = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        centre.addView(CoveLogoView(activity), LinearLayout.LayoutParams(dp(110), dp(110)))
        centre.addView(text("You're all set", 34f).apply { typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER })
        page.addView(centre, LinearLayout.LayoutParams(-1, -2))
        val (count, systemCount) = host.gamesFound()
        val location = UserDataStore.location(activity)
        val folders = readyFolders().size
        info("Games", when {
            host.scanner().busy -> "Still finding games: $count so far. They're all there when you start playing."
            count > 0 -> "$count ${if (count == 1) "game" else "games"} in $systemCount ${if (systemCount == 1) "system" else "systems"}"
            folders > 0 -> "None found in your games folders"
            else -> "None yet: add a games folder in Settings → Library"
        })
        info("Look", OrbitThemes.current().name)
        info("Data", if (location == "Internal app storage") "Inside Retro Cove" else folderName(location))
        // The shortcuts are on from the start, but Android has the player allow them in its own settings first.
        info("Controller shortcuts", if (SelectShortcuts.serviceOn(activity)) "On" else "Allow them in Settings → Controller")
        info("Home screen", if (HomeRole.isDefault(activity)) "Retro Cove" else "Not set")
        page.addView(button("finish", "Start playing", primary = true) { finish() },
            LinearLayout.LayoutParams(dp(260), dp(54)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(20) })
        page.addView(text("Change any of this in Settings, where you can also run setup again from System.", 14f, MUTED).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0)
        })
    }

    // Work

    private fun chooseLook(theme: OrbitThemes.Theme) {
        if (busy) return
        busy = true
        worker.execute {
            val result = runCatching { OrbitThemes.apply(activity, theme) }
            activity.runOnUiThread {
                busy = false
                if (!dialog.isShowing) return@runOnUiThread
                result.onSuccess { host.themeChosen() }.onFailure { notice = it.message ?: "That look could not be applied." }
                render(keepFocus = true)
            }
        }
    }

    /** A folder chosen for the data: taken over when it already has data in it, otherwise this install's data moves there. */
    private fun useChosenFolder(result: Intent) {
        val uri = result.data ?: return
        if (!persist(result, uri)) return
        if (UserDataStore.holdsUserData(activity, uri)) { adoptFolder(result); return }
        work("Moving your data…") {
            UserDataStore.migrate(activity, uri)
        }
    }

    private fun adoptFolder(result: Intent) {
        val uri = result.data ?: return
        if (!persist(result, uri)) return
        if (!UserDataStore.holdsUserData(activity, uri)) {
            notice = "That folder has no Retro Cove data in it. Choose the folder your earlier install used, such as Orbit."
            render(keepFocus = true); return
        }
        work("Opening your existing data…") {
            UserDataStore.adopt(activity, uri)
            runCatching { OrbitThemes.refresh(activity) }
        }
    }

    private fun work(message: String, task: () -> Unit) {
        busy = true; notice = null
        status?.text = message
        worker.execute {
            val result = runCatching(task)
            activity.runOnUiThread {
                busy = false
                if (!dialog.isShowing) return@runOnUiThread
                result.onSuccess { host.dataFolderChanged() }.onFailure { notice = it.message ?: "The folder could not be used." }
                render(keepFocus = true)
            }
        }
    }

    private fun persist(result: Intent, uri: Uri): Boolean = runCatching {
        val modes = result.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        require(modes and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0) { "Retro Cove needs to save in that folder. Choose another one." }
        activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }.onFailure { notice = it.message ?: "That folder could not be used."; render(keepFocus = true) }.isSuccess

    /** Folder access granted again for a games folder an earlier install used; another folder chosen is added instead. */
    private fun regrant(result: Intent, wanted: Uri) {
        val uri = result.data ?: return
        runCatching { RomAccessManager.persistFolderAccess(activity, result, uri) }
            .onFailure { notice = it.message ?: "That folder could not be opened."; render(keepFocus = true); return }
        if (treeOf(uri) != wanted && !covers(uri, wanted)) {
            notice = "That was a different folder, so it was added as a new games folder."
            runCatching { host.addGamesFolder(uri) }
        }
        foldersChanged = true
        render(keepFocus = true)
    }

    /** Games folders this install can open. */
    private fun readyFolders(): List<Uri> {
        val missing = foldersNeedingAccess()
        return host.gamesFolders().map(::treeOf).distinct().filter { it !in missing }
    }

    /** Games folders this install cannot open: an earlier install's, kept in the data folder Retro Cove took over. */
    private fun foldersNeedingAccess(): List<Uri> {
        val granted = activity.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri }
        return host.gamesFolders().map(::treeOf).distinct().filter { tree -> granted.none { it == tree || covers(it, tree) } }
    }

    private fun treeOf(uri: Uri): Uri = runCatching {
        DocumentsContract.buildTreeDocumentUri(uri.authority, DocumentsContract.getTreeDocumentId(uri))
    }.getOrDefault(uri)

    /** Whether access to [parent] also reaches [child]: the same storage, and the child folder inside it. */
    private fun covers(parent: Uri, child: Uri): Boolean = runCatching {
        parent.authority == child.authority && MediaImportPlan.documentPathsOverlap(
            DocumentsContract.getTreeDocumentId(parent), DocumentsContract.getTreeDocumentId(child)) &&
            DocumentsContract.getTreeDocumentId(child).startsWith(DocumentsContract.getTreeDocumentId(parent).trimEnd('/'))
    }.getOrDefault(false)

    /** The picker opens on this folder of the device's own storage, when there is one. */
    private fun storageFolder(name: String): Uri =
        DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$name")

    private fun folderName(location: String): String {
        val id = runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(location)) }.getOrDefault(location)
        val volume = id.substringBefore(':', "")
        val path = id.substringAfter(':', id)
        val where = if (volume == "primary" || volume.isEmpty()) "Device" else "SD card"
        return if (path.isEmpty()) where else "$where › ${path.replace("/", " › ")}"
    }

    // Views

    private fun pageWidthDp(): Int = (activity.resources.configuration.screenWidthDp - 56).coerceIn(280, 900)
    private fun pageWidth(): Int = dp(pageWidthDp())
    private fun dp(value: Int) = (value * density).toInt()

    private fun text(value: String, size: Float, color: Int = INK) = TextView(activity).apply {
        text = value; textSize = size; setTextColor(color); setLineSpacing(0f, 1.15f)
    }

    private fun heading(title: String, body: String) {
        page.addView(text(title, 30f).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(10), 0, dp(6)) })
        page.addView(text(body, 16f, MUTED).apply { setPadding(0, 0, 0, dp(14)) })
    }

    private fun statusLine(value: String) = text(value, 15f, GOOD).apply { setPadding(0, dp(12), 0, 0) }
        .also { status = it; page.addView(it) }

    private fun info(title: String, value: String) {
        val row = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(10))
            addView(text(title, 16f, MUTED), LinearLayout.LayoutParams(0, -2, 1f))
            addView(text(value, 16f).apply { gravity = Gravity.END })
        }
        page.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    private fun cardBackground(focused: Boolean, primary: Boolean = false) = GradientDrawable().apply {
        cornerRadius = dp(14).toFloat()
        if (primary && focused) {
            orientation = GradientDrawable.Orientation.LEFT_RIGHT
            colors = intArrayOf(CoveLogoView.SUN_TOP, CoveLogoView.SUN_BOTTOM)
        } else setColor(Color.argb(if (focused) 46 else if (primary) 34 else 22, 255, 255, 255))
        setStroke(dp(if (focused) 2 else 1), if (focused) FOCUS else Color.argb(40, 255, 255, 255))
    }

    private fun focusable(view: View, tag: String, primary: Boolean = false, action: () -> Unit) {
        view.tag = tag
        view.isFocusable = true; view.isFocusableInTouchMode = false; view.isClickable = true
        view.defaultFocusHighlightEnabled = false
        view.background = cardBackground(false, primary)
        view.setOnFocusChangeListener { v, focused ->
            v.background = cardBackground(focused, primary)
            if (primary) (v as? TextView)?.setTextColor(if (focused) Color.rgb(36, 16, 48) else INK)
            if (focused) v.post { v.requestRectangleOnScreen(android.graphics.Rect(0, -dp(24), v.width, v.height + dp(24)), false) }
        }
        view.setOnClickListener { if (!busy) action() }
    }

    private fun button(tag: String, label: String, primary: Boolean = false, action: () -> Unit) = text(label, 18f).apply {
        typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        focusable(this, tag, primary, action)
    }

    /** A choice: its name, what it does, and on the right what it is now. */
    private fun choice(tag: String, title: String, about: String, state: String? = null, action: () -> Unit) {
        val row = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(18), dp(14), dp(18), dp(14))
            val words = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(title, 18f).apply { typeface = Typeface.DEFAULT_BOLD })
                addView(text(about, 14f, MUTED).apply { setPadding(0, dp(3), 0, 0) })
            }
            addView(words, LinearLayout.LayoutParams(0, -2, 1f))
            if (state != null) addView(text(state, 15f, if (state.startsWith("✓")) GOOD else MUTED).apply {
                setPadding(dp(14), 0, 0, 0); maxLines = 2
            })
        }
        focusable(row, tag, action = action)
        page.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun field(tag: String, hint: String, value: String, secret: Boolean) = EditText(activity).apply {
        this.tag = tag; setText(value); this.hint = hint; setHintTextColor(MUTED); setTextColor(INK); textSize = 17f
        isSingleLine = true; keepKeyboardInline()
        inputType = InputType.TYPE_CLASS_TEXT or if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_NORMAL
        setPadding(dp(18), 0, dp(18), 0)
        defaultFocusHighlightEnabled = false
        background = cardBackground(false)
        setOnFocusChangeListener { v, focused -> v.background = cardBackground(focused) }
    }

    /**
     * The buttons that end a step: Skip moves on without doing it, Continue moves on. Both always work: a step can
     * already be done from before (artwork in a data folder taken over, say), so Continue is never held back.
     */
    private fun stepButtons(skip: Boolean = false) {
        val row = LinearLayout(activity).apply { gravity = Gravity.END }
        if (skip) row.addView(button("skip", "Skip") { next() }, LinearLayout.LayoutParams(dp(160), dp(52)).apply { rightMargin = dp(12) })
        row.addView(button("continue", "Continue", primary = true) { next() }, LinearLayout.LayoutParams(dp(220), dp(52)))
        page.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22); bottomMargin = dp(8) })
    }

    private fun firstChoice(group: ViewGroup): View? {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child.isFocusable && child.isShown && child.isEnabled && child !is EditText) return child
            if (child is ViewGroup) firstChoice(child)?.let { return it }
        }
        return null
    }

    private fun setHints(list: List<Pair<String, String>>) {
        hints.removeAllViews()
        hints.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        list.forEach { (button, label) ->
            hints.addView(text(button, 13f, Color.rgb(36, 16, 48)).apply {
                typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(225, 255, 255, 255)) }
            }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { leftMargin = dp(18) })
            hints.addView(text(label, 14f, MUTED).apply { setPadding(dp(7), 0, 0, 0) })
        }
    }
}
