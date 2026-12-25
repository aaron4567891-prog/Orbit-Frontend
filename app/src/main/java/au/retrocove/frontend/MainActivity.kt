package au.retrocove.frontend

import android.net.Uri

import android.app.*
import android.content.*
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.*
import android.widget.*
import androidx.core.view.OneShotPreDrawListener
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors


open class MainActivity : Activity() {
    var showingCompanion=false
        private set
    private var companionPanel:CompanionPanel?=null
    private val systemsMusic by lazy { SystemsMusic(this) }
    private var musicVisible = false
    private var musicDuringStartup = false

    private fun updateSystemsMusic() {
        systemsMusic.setBrowsing(
            musicVisible && !showingCompanion && (musicDuringStartup || ready && activeTab == 0 && !library && !scanning) &&
                startMenu?.isShowing != true && musicSettingOn(),
            visible = musicVisible && !showingCompanion
        )
    }
    /**
     * The Background music setting. It lives in the data folder, which straight after a reboot can take half a
     * minute to become readable, so a copy is kept in Orbit's own storage and the built-in music starts at once.
     */
    private fun musicSettingOn(): Boolean {
        val saved = getSharedPreferences("startup", MODE_PRIVATE)
        if (!UserDataStore.settingsLoaded) return saved.getBoolean("systemsMusic", true)
        val on = UserDataStore.cachedInt("systemsMusic", 1) != 0
        if (saved.getBoolean("systemsMusic", true) != on) saved.edit().putBoolean("systemsMusic", on).apply()
        return on
    }
    private var gameMediaRoot:View?=null
    private var gameMediaSurface:GameMediaSurface?=null
    /** Ember's Home while it is on screen, which tells the second screen what is selected, as the systems and games do. */
    private val shownGlowHome get() =
        glowHome?.takeIf { ready && !showingCompanion && activeTab==0 && !library && !scanning && it.isShown }
    /** A settings window is open on either screen: the second screen stops the game's video and shows the settings card. */
    private val settingsOpen get() = startMenu?.isShowing == true || EmulatorSettings.menuVisible(this)
    fun companionSelection(): Pair<SystemSpec,Game>? =
        // Settings, the Theatre and PS Remote Play show no game, so no game's video plays behind them. Nor does one
        // before startup is done: while the logo shows, setup is open, or the first scan runs behind the logo.
        if(settingsOpen || openShelf!=null) null
        else if(!ready || welcomeSetup?.isShowing==true || waitingForSetupScan || opening!=null) null
        else if(shownGlowHome!=null) shownGlowHome?.focusedGame
        else if(ready && !showingCompanion && activeTab==0 && library && !scanning &&
            !EmulatorSettings.menuVisible(this) && activeSplitTileMenu()?.shortcutSelected!=true)
            games.getOrNull(gameCursor)?.let { system to it } else null
    internal fun adjacentGames(game: Game): List<Game> {
        if (games.getOrNull(gameCursor) != game) return emptyList()
        val range = if (activeGameWheel()?.isShown == true) 2 else 1
        return (1..range).flatMap { offset ->
            listOfNotNull(games.getOrNull(gameCursor + offset), games.getOrNull(gameCursor - offset))
        }
    }
    fun refreshCompanionMedia(refresh:Boolean=false) { companionPanel?.refreshMedia(refresh) }
    internal fun preloadCompanionGame(system:SystemSpec,game:Game,loaded:(() -> Unit)?=null) {
        companionPanel?.preloadGame(system,game,loaded) ?: loaded?.invoke()
    }
    internal fun showCompanionGame(system:SystemSpec,game:Game) { companionPanel?.showGame(system,game) }
    internal fun previewCompanionBackground(system: SystemSpec, game: Game) {
        companionPanel?.previewWheelBackground(system, game)
    }
    internal fun setCompanionWheelScrolling(scrolling: Boolean) {
        companionPanel?.setWheelScrolling(scrolling)
    }
    internal fun toggleCompanionVideo(system:SystemSpec,game:Game)=companionPanel?.toggleVideoPreview(system,game)==true
    internal fun finishCompanionVideo() { companionPanel?.finishVideoPreview() }
    internal val companionVideoActive get()=companionPanel?.manualVideoActive==true
    fun companionBrowse():CompanionBrowse? {
        if(!ready || showingCompanion || scanning)return null
        EmulatorSettings.companionBrowse(this)?.let { return it }
        activeSplitTileMenu()?.shortcutBrowse()?.let { return it }
        // An open shelf shows its own card, as its tile on Home does.
        openShelf?.let { return shelfBrowse(it.second) }
        shownGlowHome?.let { home -> glowHomeBrowse(home)?.let { return it } }
        if((activeTab==0 && !library) || activeTab==3) {
            if (activeTab == 0 && artworkBrowseSystem == retroAchievementsSystem) {
                return CompanionBrowse("retroachievements", retroAchievementsSystem.title,
                    iconResource = R.drawable.ic_companion_star)
            }
            val spec=(if (activeTab == 0) artworkBrowseSystem else focusedBrowseSystem)?.takeIf { it in populated }
                ?: populated.firstOrNull() ?: return null
            val theme=OrbitThemes.current()
            val identity="${theme.id}/${theme.hashCode()}"
            return CompanionBrowse("system/${spec.id}/$identity",spec.title,"${pages[spec.id]?.games?.size ?: 0} games",system=spec)
        }
        if(activeTab==1) {
            val app=appsPanel?.companionSelection()
            return CompanionBrowse("app/${app?.info?.activityInfo?.packageName}/${app?.info?.activityInfo?.name}",app?.label ?: "Android apps",icon=app?.icon,iconResource=R.drawable.ic_companion_apps)
        }
        if(activeTab==2) {
            val names=settingsCategories
            val icons = listOf(R.drawable.ic_companion_settings, R.drawable.ic_companion_edit)
            return CompanionBrowse("settings/$settingsCategory",names[settingsCategory.coerceIn(names.indices)],"Settings",iconResource=icons[settingsCategory.coerceIn(icons.indices)])
        }
        if(activeTab==4)return CompanionBrowse("scraping","Scraping","Game media and metadata",iconResource=R.drawable.ic_companion_search)
        if(activeTab==3)return CompanionBrowse("themes","Themes","Choose a look for your collection",iconResource=R.drawable.ic_companion_artwork)
        return null
    }

    /** The second screen's card for Ember's Home tiles: a system's picture, or the icon and name of the other tiles. */
    private fun glowHomeBrowse(home: GlowHomeView): CompanionBrowse? {
        home.focusedSystem?.let { spec ->
            val theme = OrbitThemes.current()
            return CompanionBrowse("system/${spec.id}/${theme.id}/${theme.hashCode()}", spec.title,
                "${pages[spec.id]?.games?.size ?: 0} games", system = spec)
        }
        home.focusedSetting?.let { index ->
            val name = glowSettings.getOrNull(index)?.first ?: return null
            return CompanionBrowse("glowSettings/$index", name, "Settings", iconResource = R.drawable.ic_companion_settings)
        }
        return when (home.focusedLibraryTile) {
            GlowHomeView.ALL_GAMES -> CompanionBrowse("glowAllGames", "All Games",
                "${populated.sumOf { pages[it.id]?.games?.size ?: 0 }} games", iconResource = R.drawable.ic_companion_search)
            GlowHomeView.FAVOURITES -> CompanionBrowse("glowFavourites/${CustomCollections.version}", "Favourites",
                gamesLabel(listedGames(GameShortcuts.favourites()).size), iconResource = R.drawable.ic_companion_star)
            GlowHomeView.COLLECTIONS -> CompanionBrowse("glowCollections/${CustomCollections.version}", "Collections",
                CustomCollections.list(this).size.let { if (it == 1) "1 collection" else "$it collections" }, iconResource = R.drawable.ic_companion_apps)
            GlowHomeView.THEATRE -> shelfBrowse(0)
            GlowHomeView.REMOTE_PLAY -> shelfBrowse(1)
            GlowHomeView.APPS -> CompanionBrowse("glowApps", "Apps", "Android apps", iconResource = R.drawable.ic_companion_apps)
            else -> null
        }
    }

    /** The second screen's card for a shelf: 0 the Theatre, 1 PS Remote Play. */
    private fun shelfBrowse(shelf: Int) = if (shelf == 0)
        CompanionBrowse("glowTheatre", "Theatre", "${shelfApps(0).size} video apps", iconResource = R.drawable.ic_companion_theatre)
    else CompanionBrowse("glowRemotePlay", "PS Remote Play", "Play your PlayStation from here",
        icon = getDrawable(R.drawable.glow_playstation), iconResource = R.drawable.ic_companion_display)

    private fun discardViews() {
        systemArtworkSelection.clear()
        romLibraryScan?.onUpdate = null
        romLibraryScan?.cancel()
        mediaTransferPanel?.destroy(); mediaTransferPanel = null; mediaTransferBack = null
        themeBackdrop?.destroy();themeBackdrop=null;themeBackdropHost=null;themeBackdropKey=null
        startMenu?.dismiss();startMenu=null
        colorfulSystems?.destroy();colorfulSystems=null
        importedSystems?.destroy();importedSystems=null;importedScene?.destroy();importedScene=null
        artworkPanel?.destroy();artworkPanel=null
        discardPreparedArtwork()
        appsPanel?.destroy();appsPanel=null
        gameLogos.cancelPreload();discardPreparedSplitGameView()
        gameMediaRoot=null;gameMediaSurface=null
        libraryDock=null;libraryDockContent=null;dockPadding.clear()
        screenHost=null;gameScrapeProgressBar=null;tabViews.clear();tabFocus.clear();settingsKeyHandlers.clear();gameList=null;settingsKeys=null
    }
    fun showCompanionScreen() {
        cancelSwapKey();generation++;discardViews();showingCompanion=true
        updateSystemsMusic()
        // Android can focus this display before the library host regains focus.
        window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        companionPanel?.destroy()
        companionPanel=CompanionPanel(this)
        super.setContentView(companionPanel!!.view)
        applyWindowChrome(themed=true)
        companionPanel!!.view.requestApplyInsets()
        companionPanel!!.start()
    }
    fun copyLibraryFrom(source:MainActivity) {
        val cursor=source.gameCursor
        val splitCursor=source.activeSplitGrid()?.cursorPosition
        val first=source.gameList?.firstVisiblePosition ?: 0
        val offset=source.gameList?.getChildAt(0)?.top ?: 0
        selected=source.selected;focusedSystemIndex=source.focusedSystemIndex
        carouselPosition=source.carouselPosition;library=source.library;activeTab=source.activeTab
        gameCursor=cursor
        settingsCategory=source.settingsCategory
        scrapingCategory=source.scrapingCategory
        pageHistory.clear();pageHistory.addAll(source.pageHistory)
        games=source.games;pages=source.pages;populated=source.populated;error=source.error
        repository=LibraryRepository(this);startupFinished=true;ready=true;scanning=false
        companionPanel?.destroy();companionPanel=null
        discardViews();showingCompanion=false
        window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        render()
        val splitGrid=activeSplitGrid()
        if(splitGrid!=null) {
            if(splitCursor!=null)splitGrid.select(splitCursor,animate=false)
            else if(library)splitGrid.selectLibrary(cursor)
        } else if(library && activeTab==0)gameList?.post {
            moveGameCursor(cursor)
            gameList?.setSelectionFromTop(first,offset)
        }
        FrontendRefreshRate.apply(this)
    }
    private val blue get()=OrbitThemes.current().accent
    private val muted get()=OrbitThemes.current().muted
    internal fun canPlaceLibrary()=ready && !scanning
    private var nativeSystems:OrbitSystemsView?=null
    private var selected = 0
    private var focusedSystemIndex = 0
    private var carouselPosition = 0
    private var library = false
    private var activeTab = 0
    private data class PageDestination(val tab:Int,val library:Boolean=false)
    private val pageHistory=mutableListOf<PageDestination>()
    private val settingsCategories = listOf("Library", "Appearance", "Artwork & media", "System")
    private var appsPanel: AppsPanel? = null
    private var scraperSettingsPanel:ScraperSettingsPanel?=null
    private var screenHost: FrameLayout? = null
    private var gameScrapeProgressBar: GameScrapeProgressBar? = null
    private var libraryDock:BottomScreenControls?=null
    private var libraryDockContent:View?=null
    private val dockPadding=java.util.WeakHashMap<View,Int>()
    internal fun refreshBottomControls() {
        if (showingCompanion) companionPanel?.refreshBottomControls() else refreshLibraryDock()
    }
    private fun refreshLibraryDock() {
        val dock=libraryDock ?: return
        dock.visibility=if(ready && OrbitThemeArtwork.screen(this)=="bottom")View.VISIBLE else View.GONE
        dock.refresh()
        libraryDockContent?.let { padForLibraryDock(it,dock) }
    }
    private fun padForLibraryDock(content:View,dock:BottomScreenControls) {
        val base=dockPadding.getOrPut(content) { content.paddingBottom }
        val bottom=base+if(dock.visibility==View.VISIBLE)dock.minimumHeight else 0
        if(content.paddingBottom!=bottom)content.setPadding(content.paddingLeft,content.paddingTop,content.paddingRight,bottom)
    }
    private var themeBackdropHost:FrameLayout?=null
    private var themeBackdrop:EsDeScene?=null
    private var themeBackdropKey:String?=null
    private var themeGallery:ThemeGalleryPanel?=null
    private var themeImageResult:((Uri?)->Unit)?=null
    fun pickThemeImage(result:(Uri?)->Unit) {
        themeImageResult=result
        runCatching { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),108,popupLaunchOptions()) }
            .onFailure { themeImageResult=null;showDataError(it) }
    }
    private var romLibraryScan: RomLibraryScan? = null
    private var romFolderResult: ((Uri?) -> Unit)? = null
    private var mediaTransferPanel: MediaTransferPanel? = null
    private var mediaTransferBack: (() -> Unit)? = null
    private var welcomeSetup: WelcomeSetup? = null
    private var setupFolderResult: ((Intent?) -> Unit)? = null
    private val tabViews = mutableMapOf<Int, View>()
    private val tabFocus = mutableMapOf<Int, View>()
    private var warmingTabs = false
    private fun refreshThemeBackdrop() {
    val external=if(ready && activeTab==0)ImportedThemes.active(this) else null
    themeBackdropHost?.visibility=if(external!=null)View.VISIBLE else View.GONE
    if(external!=null) {
        val spec=if(library)system else systems.getOrNull(focusedSystemIndex) ?: system
        val key="${external.id}/${spec.id}/${ImportedThemes.options(this,external)}"
        if(themeBackdropKey!=key) {
            themeBackdropKey=key
            val backdrop=EsDeScene(this,external,"system",backgroundLayer=true)
            val previous=themeBackdrop
            themeBackdrop=backdrop
            backdrop.onReady={
                if(themeBackdrop===backdrop) {
                    themeBackdropHost?.removeAllViews();themeBackdropHost?.addView(backdrop,FrameLayout.LayoutParams(-1,-1));previous?.destroy()
                } else backdrop.destroy()
            }
            backdrop.showSystem(spec,pages[spec.id]?.games?.size ?: 0)
        }
    }
    }
    private fun applyWindowChrome(themed:Boolean) {
        window.decorView.systemUiVisibility=if(themed)View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION else 0
        window.statusBarColor=if(themed)Color.TRANSPARENT else Color.BLACK
        window.navigationBarColor=if(themed)Color.TRANSPARENT else Color.BLACK
        window.isStatusBarContrastEnforced=false
        window.isNavigationBarContrastEnforced=false
        FrontendNavigationBar.apply(this)
        updateBottomSettingsGestureArea()
    }

    private val bottomSettingsGestureLayout = View.OnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
        setBottomSettingsGestureArea(view)
    }

    private fun updateBottomSettingsGestureArea() {
        val decor = window.decorView
        decor.removeOnLayoutChangeListener(bottomSettingsGestureLayout)
        if (OrbitThemeArtwork.screen(this) != "bottom" && showingCompanion) {
            decor.systemGestureExclusionRects = emptyList()
            return
        }
        decor.addOnLayoutChangeListener(bottomSettingsGestureLayout)
        setBottomSettingsGestureArea(decor)
    }

    private fun setBottomSettingsGestureArea(decor: View) {
        val edgeWidth = dp(32)
        if (decor.width <= edgeWidth || decor.height == 0) return
        // Android limits exclusions along each side. Reserve only a central strip for Orbit.
        val height = minOf(decor.height, dp(192))
        val top = (decor.height - height) / 2
        val bottom = top + height
        decor.systemGestureExclusionRects = listOf(android.graphics.Rect(0, top, edgeWidth, bottom))
    }

    private fun pageBackground(view:View):android.graphics.drawable.Drawable {
        val theme=OrbitThemes.current()
        // The bottom grid's Systems and game pages can each have their own background image.
        val pageRole=when {
            activeTab!=0 || view.findViewWithTag<View>(SplitTileMenu.TAG)==null -> null
            view.findViewWithTag<View>("orbit-game-list")!=null -> "gamesBackground"
            view.findViewWithTag<View>("orbit-systems-grid")!=null -> "systemsBackground"
            else -> null
        }
        val fallback=OrbitThemeArtwork.background(this,theme,pageRole=pageRole)
        if(activeTab!=0 || library || scanning || OrbitThemeArtwork.screen(this)=="bottom" ||
            view.findViewWithTag<View>("orbit-systems-grid")!=null)return fallback
        val focused = artworkBrowseSystem
        if (focused == retroAchievementsSystem || focusedSystemTile != null) return fallback
        val spec=focused?.takeIf { it in populated } ?: populated.firstOrNull() ?: return fallback
        val screen=OrbitThemeArtwork.artworkScreen(this)
        if(!OrbitThemeArtwork.hasSystemHero(theme,spec.id,screen))return fallback
        val previous = (view.background as? OrbitThemeArtwork.SystemHeroBackground)?.displayedImage
        // The frosted systems panel covers the left of this screen; keep each hero's logo clear of it.
        return OrbitThemeArtwork.systemHeroBackground(this,theme,spec,screen,fallback,previous,leftInset=if (systemsAppearance() == SystemsAppearance.HORIZONTAL_VIEW) 0f else SystemsPanel.inset(),
            nameBottom=if (systemsAppearance() == SystemsAppearance.HORIZONTAL_VIEW) 0.72f else 0.86f).also { hero ->
            OrbitThemeArtwork.requestHero(this,theme,spec,screen,hero::artworkReady)
        }
    }
    /** The placeholder tile selected on the Systems screen, if any (tiles are not systems). */
    private var focusedSystemTile: SystemSpec? = null
    private fun focusSystem(spec:SystemSpec) {
        if (SystemTiles.isTile(spec)) {
            focusedSystemTile = spec
            nativeSystems?.removeCallbacks(warmWheelSelection)
            tabViews[0]?.let { it.background = pageBackground(it) }
            DualScreenCoordinator.refreshMedia()
            return
        }
        focusedSystemTile = null
        focusedSystemIndex=systems.indexOf(spec)
        // The wheel and the horizontal row both wait until scrolling settles to warm the game list.
        val wheel=nativeSystems?.takeIf { it.isShown && systemsAppearance() in
            listOf(SystemsAppearance.VERTICAL_SCROLL, SystemsAppearance.HORIZONTAL_VIEW) }
        if(spec==retroAchievementsSystem) wheel?.removeCallbacks(warmWheelSelection)
        else if(wheel==null)preloadListArtwork(spec)
        else {
            // Keep the preview in sync, but wait until the wheel settles to warm its game list.
            wheel.removeCallbacks(warmWheelSelection)
            wheel.postDelayed(warmWheelSelection,160L)
        }
        updateSystemArtwork(spec)
    }
    private val systemArtworkHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val systemArtworkSelection by lazy {
        SettledSelection<SystemSpec>(
            post = { task, delay -> systemArtworkHandler.postDelayed(task, delay); Unit },
            remove = { systemArtworkHandler.removeCallbacks(it) },
            moving = { nativeSystems?.takeIf { it.isShown }?.artworkScrolling == true ||
                (!library && activeSplitGrid()?.scrollState?.let { it != RecyclerView.SCROLL_STATE_IDLE } == true) },
            changed = {
                nativeSystems?.invalidate()
                if (activeTab == 0 && !library && !isDestroyed) {
                    tabViews[0]?.let { it.background = pageBackground(it) }
                    DualScreenCoordinator.refreshMedia()
                }
            }
        )
    }
    private val artworkBrowseSystem: SystemSpec? get() =
        systemArtworkSelection.current?.takeIf {
            SystemBackgroundTransition.waitForSelection() && (it in populated || it == retroAchievementsSystem)
        } ?: focusedBrowseSystem
    private fun updateSystemArtwork(spec: SystemSpec) {
        // Native artwork and the companion read the same committed selection.
        systemArtworkSelection.select(spec, SystemBackgroundTransition.waitForSelection())
    }
    private val warmWheelSelection=Runnable {
        if(nativeSystems?.isShown==true)systems.getOrNull(focusedSystemIndex)?.let(::preloadListArtwork)
    }
    private fun present(contentView: View) {
        finishCrossfade()
        val view=if(contentView===gameMediaRoot)gameMediaSurface ?: contentView else contentView
        if (view is GameMediaSurface) view.prepareGameView()
        val host = screenHost ?: FrameLayout(this).also { content ->
            screenHost=content
            val shell=FrameLayout(this).apply {
                setBackgroundColor(OrbitPalette.window)
                val backdrop=FrameLayout(this@MainActivity)
                themeBackdropHost=backdrop
                addView(backdrop,FrameLayout.LayoutParams(-1,-1))
                addView(content,FrameLayout.LayoutParams(-1,-1))
                if(OrbitThemeArtwork.screen(this@MainActivity)=="bottom") {
                    val dock=BottomScreenControls(this@MainActivity)
                    libraryDock=dock
                    addView(dock,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
                }
                val progress = GameScrapeProgressBar(this@MainActivity)
                gameScrapeProgressBar = progress
                addView(progress, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.RIGHT).apply {
                    rightMargin = dp(10)
                })

            }
            super.setContentView(shell)
        }
        val previousLibraryPage = tabViews[if (library) 0 else 6]
        val systemSwitch = pendingGameListSwitch.takeIf { !warmingTabs && activeTab == 0 && library }
        if (!warmingTabs) pendingGameListSwitch = null
        val switchOutgoing = systemSwitch?.let { tabViews[6] }?.takeIf { it !== view && it.isShown && it.parent === host }
        val switchBackground = host.background
        val switchingLibraryViews = !warmingTabs && activeTab == 0 &&
            previousLibraryPage != null && previousLibraryPage !== view && previousLibraryPage.isShown
        if(!warmingTabs) {
            if(library || activeTab!=0) {
                gameLogos.cancelPreload()
                discardPreparedSplitGameView()
            }
            refreshThemeBackdrop()
            val topSettings=activeTab==2 && OrbitThemeArtwork.screen(this)=="top"
            // The logo screen keeps a black status bar like setup over it, even once the library is ready behind it.
            val themed=ready && view.tag!=LOGO_SCREEN && (activeTab==0 || topSettings || OrbitThemeArtwork.image(this,OrbitThemes.current(),"background")!=null)
            val splitPage=activeTab==0 && view.findViewWithTag<View>(SplitTileMenu.TAG)!=null
            val switchingSplitPages = splitPage && switchingLibraryViews &&
                previousLibraryPage?.findViewWithTag<View>(SplitTileMenu.TAG) != null
            if(!switchingSplitPages)applyWindowChrome(themed)
            // Keep the old background through the animation.
            val animationView = TransitionSettings.View.GAMES
            if (switchingLibraryViews && pageTransition(animationView) != instantTransition) {
                crossfadeOutgoing=previousLibraryPage
                crossfadeBackground=host.background
                crossfadeOpening=library
            }
            val bottomGrid=libraryDock!=null && splitPage
            if(bottomGrid) {
                host.background=pageBackground(view)
                if(view.background!=null)view.background=null
            } else {
                if(host.background!=null)host.background=null
                if(ready && view !is GameMediaSurface)view.background=pageBackground(view)
            }
            val padded=if(view is GameMediaSurface)view.content else view
            if(themed) {
                val topPadding=if(bottomGrid)bottomGridTopPadding() else {
                    val statusInset=resources.getIdentifier("status_bar_height","dimen","android").let { if(it!=0)resources.getDimensionPixelSize(it) else 0 }
                    statusInset+if(library)dp(12) else 0
                }
                if(padded.paddingTop!=topPadding)padded.setPadding(padded.paddingLeft,topPadding,padded.paddingRight,padded.paddingBottom)
            }
            libraryDockContent=padded;refreshLibraryDock()
            gameScrapeProgressBar?.let { progress ->
                val margin = padded.paddingTop + dp(6)
                val params = progress.layoutParams as FrameLayout.LayoutParams
                if (params.topMargin != margin) {
                    params.topMargin = margin
                    progress.layoutParams = params
                }
                progress.inGameView = ready && activeTab == 0 && library
            }
            (host.layoutParams as FrameLayout.LayoutParams).apply {
                if(topMargin!=0) {
                    topMargin=0
                    host.layoutParams=this
                }
            }
        }
        val slot = if (!ready) -1 else if (activeTab == 0 && library) 6 else activeTab
        val previous = tabViews.put(slot, view)
        if (previous != null && previous !== view && previous !== switchOutgoing) host.removeView(previous)
        if (view.parent == null) host.addView(view, FrameLayout.LayoutParams(-1, -1))
        if (!warmingTabs) {
            updateSystemsMusic()
            DualScreenCoordinator.refreshMedia()
        }
        if (warmingTabs) view.visibility = View.INVISIBLE
        else for(i in 0 until host.childCount) {
            val child=host.getChildAt(i)
            child.visibility=if(child===view)View.VISIBLE else View.INVISIBLE
        }
        if (switchingLibraryViews) {
            val gridTag = if (library) "orbit-game-list" else "orbit-systems-grid"
            (view.findViewWithTag<View>(gridTag) as? SplitLibraryGrid)?.cascadeIn()
        }
        val outgoing=crossfadeOutgoing
        crossfadeOutgoing=null
        if (switchOutgoing != null) {
            startCrossfade(host, switchOutgoing, switchBackground, view, opening = true, systemSwitch = systemSwitch)
        } else if(!warmingTabs && outgoing!=null && outgoing.parent===host) {
            startCrossfade(host,outgoing,crossfadeBackground,view,opening=crossfadeOpening)
        }
        crossfadeBackground=null
    }
    // 150 ms reads as a background fade on the Thor; 90 ms already reads as a flash.
    private val pageCrossfadeMs=150L
    private var crossfadeOutgoing:View?=null
    /** Direction of the page change: true going forward (e.g. into a game list), false going back. */
    private var crossfadeOpening=true
    private var crossfadeBackground:android.graphics.drawable.Drawable?=null
    private var crossfade:android.animation.ValueAnimator?=null
    private var crossfadeEnd:(()->Unit)?=null

    private val pageSlideMs=220L
    // A full-screen slide reads smoother a little longer, on Material's standard curve.
    private val pageSlideSmoothMs=220L
    private val slideEase=android.view.animation.DecelerateInterpolator(1.6f)
    private val pageTransitionKey="pageTransition"
    // Stored values stay stable for saved settings; the menu cycles them in [pageTransitionOrder].
    // Value 2 is the old "Slide up and down"; it now shows as Slide, with a Direction of From bottom.
    private val pageTransitionLabels=listOf("Fade","Slide","Slide","Instant","Zoom","Scale","Flip","Dip","RESET-style fade")
    private val pageTransitionOrder=listOf(0,Transition.RESET_FADE,1,4,5,6,7,3)
    private val instantTransition=3
    private object Transition { const val FADE=0; const val SLIDE_X=1; const val SLIDE_Y=2; const val ZOOM=4; const val SCALE=5; const val FLIP=6; const val DIP=7; const val RESET_FADE=8 }
    private enum class SystemSwitchAnimation(val label: String, val transition: Int) {
        INSTANT("Instant", 3),
        FADE("Fade", Transition.FADE),
        SLIDE("Slide", Transition.SLIDE_X),
        ZOOM("Zoom", Transition.ZOOM)
    }
    private data class GameListSwitch(val animation: SystemSwitchAnimation, val speed: Int, val slideDirection: Int)
    private var pendingGameListSwitch: GameListSwitch? = null
    private val systemSwitchAnimationKey = "gameListSystemSwitchAnimation"
    private val systemSwitchSpeedKey = "gameListSystemSwitchSpeed"
    private val systemSwitchDirectionKey = "gameListSystemSwitchDirection"
    private val slideDirectionLabels = listOf("From right", "From left", "From bottom", "From top")
    private val systemSwitchDirectionLabels = listOf("Follow L/R") + slideDirectionLabels
    private fun systemSwitchAnimation() = SystemSwitchAnimation.entries.getOrElse(
        TransitionSettings.int(systemSwitchAnimationKey, 0, TransitionSettings.View.GAMES)
    ) { SystemSwitchAnimation.INSTANT }
    private fun systemSwitchSpeed() = TransitionSettings.int(systemSwitchSpeedKey, 1, TransitionSettings.View.GAMES)
        .coerceIn(transitionSpeedLabels.indices)
    private fun systemSwitchDirection() = TransitionSettings.int(systemSwitchDirectionKey, 0, TransitionSettings.View.GAMES)
        .coerceIn(systemSwitchDirectionLabels.indices)
    // Dip: the old page fades away, the background holds briefly, then the new page fades in.
    // Systems fading out is the big brightness drop, so it keeps 100 ms; the blank and the game list
    // fading in (mostly background) can be shorter.
    private val dipOutMs=100L
    private val dipHoldMs=25L
    private val dipGameInMs=80L
    private val dipInMs=100L
    // Going back is quicker: the mostly-empty game page fades out fast and the blank is short. The
    // Systems page fading in is the big brightness change, so it keeps the full 100 ms.
    private val dipBackOutMs=80L
    private val dipBackHoldMs=20L
    private fun pageTransition(view: TransitionSettings.View) =
        TransitionSettings.int(pageTransitionKey, 0, view).coerceIn(pageTransitionLabels.indices)
    private fun nextPageTransition(current:Int):Int {
        val position=pageTransitionOrder.indexOf(if(current==Transition.SLIDE_Y)Transition.SLIDE_X else current)
        return pageTransitionOrder[(position+1)%pageTransitionOrder.size]
    }
    /** The Direction choices for a style, or null when the style has no direction. */
    private fun transitionDirectionLabels(style:Int):List<String>? = when(style) {
        Transition.SLIDE_X,Transition.SLIDE_Y -> slideDirectionLabels
        Transition.FLIP -> flipDirectionLabels
        Transition.ZOOM -> listOf("From tile","From centre")
        Transition.SCALE -> listOf("Grow in","Shrink in")
        else -> null
    }
    private fun transitionDirectionKey(style:Int)=when(style) {
        Transition.FLIP -> flipDirectionKey
        Transition.SLIDE_X,Transition.SLIDE_Y -> "transitionDirection.${Transition.SLIDE_X}"
        else -> "transitionDirection.$style"
    }
    /** The chosen Direction for a style (0 when it has none). The old up-and-down slide defaults to From bottom. */
    private fun transitionDirection(style: Int, view: TransitionSettings.View): Int {
        val labels=transitionDirectionLabels(style) ?: return 0
        val default=if(style==Transition.SLIDE_Y)2 else 0
        return TransitionSettings.int(transitionDirectionKey(style), default, view).coerceIn(labels.indices)
    }
    private val transitionSpeedKey="transitionSpeed"
    private val transitionSpeedLabels=listOf("Slow","Normal","Fast","Very fast")
    private val transitionSpeedFactors=listOf(1.4f,1f,0.75f,0.55f)
    private fun transitionSpeed(view: TransitionSettings.View) =
        TransitionSettings.int(transitionSpeedKey, 1, view).coerceIn(transitionSpeedLabels.indices)
    private val flipDirectionKey="flipDirection"
    private val flipDirectionLabels=listOf("Sideways","Forwards","Backwards")

    /** The selected tile on [page], as a rectangle in [host]'s coordinates, for the zoom transition. */
    private fun selectedTileRect(page:View,host:View):android.graphics.RectF? {
        val grid=page.findViewWithTag<View>("orbit-systems-grid") as? SplitLibraryGrid ?: return null
        val tile=grid.cursorTile ?: return null
        if(tile.width==0)return null
        val a=IntArray(2);val b=IntArray(2)
        tile.getLocationInWindow(a);host.getLocationInWindow(b)
        val left=(a[0]-b[0]).toFloat();val top=(a[1]-b[1]).toFloat()
        return android.graphics.RectF(left,top,left+tile.width,top+tile.height)
    }

    /**
     * Animates a Systems <-> game page change in the chosen style. Every style changes the overall
     * picture gradually (fading, moving or turning), so the Thor's panel never sees the brightness
     * change in a single frame. The outgoing page keeps its old background while it animates.
     *
     * Fade: the outgoing page fades out on top. Slides: both pages move together, the game page
     * entering from the right (or bottom) and leaving that way. Zoom: the game page grows out of the
     * selected system tile, and shrinks back into it. Scale: the incoming page eases up from 92%
     * while the old one fades. Flip: the page turns over like a card.
     */
    private fun startCrossfade(host:FrameLayout,outgoing:View,background:android.graphics.drawable.Drawable?,
        incoming:View,opening:Boolean, systemSwitch: GameListSwitch? = null) {
        val animationView = TransitionSettings.View.GAMES
        val style = systemSwitch?.animation?.transition ?: pageTransition(animationView)
        val resetFade = style == Transition.RESET_FADE
        // Fades show a cached image of the old page, starting once the new page is ready to draw.
        val cachedFade = resetFade || style == Transition.FADE
        // Raise the old page without detaching it: removing and re-adding it made it redraw blank
        // for a frame, so the Systems page flashed as the game list opened.
        if (outgoing.parent === host) outgoing.bringToFront()
        else {
            (outgoing.parent as? ViewGroup)?.removeView(outgoing)
            host.addView(outgoing, FrameLayout.LayoutParams(-1, -1))
        }
        // Bottom-grid pages share the host's background, so lend the old one to the outgoing page;
        // other layouts draw their own page background and keep it.
        val ownBackground=outgoing.background
        if(background!=null)outgoing.background=background
        outgoing.visibility=View.VISIBLE
        outgoing.alpha=1f
        val outgoingLayer = outgoing.layerType
        val pages=listOf(outgoing,incoming)
        fun reset() { for(page in pages) {
            page.alpha=1f;page.translationX=0f;page.translationY=0f;page.scaleX=1f;page.scaleY=1f;page.rotationY=0f;page.rotationX=0f
            page.pivotX=page.width/2f;page.pivotY=page.height/2f
        } }
        // Slide Direction: 0 from right, 1 from left, 2 from bottom, 3 from top.
        val slideDirection = if (style == Transition.SLIDE_X || style == Transition.SLIDE_Y) {
            systemSwitch?.slideDirection ?: transitionDirection(style, animationView)
        } else 0
        val vertical=slideDirection>=2
        val slideSign=if(slideDirection==1 || slideDirection==3)-1f else 1f
        val distance=(if(vertical)host.height else host.width).toFloat()
        fun View.offset(value:Float) { if(vertical)translationY=value else translationX=value }
        // Opening: the game page comes from the chosen side and Systems leaves the other way; back reverses.
        val direction=(if(opening)1f else -1f)*slideSign
        // Zoom: the game page is the one that grows or shrinks; it is drawn above the Systems page.
        val gamePage=if(opening)incoming else outgoing
        val systemsPage=if(opening)outgoing else incoming
        // Zoom Direction: 0 grows out of the selected tile, 1 grows from the centre.
        val tile=if(systemSwitch==null && style==Transition.ZOOM && transitionDirection(style, animationView)==0)selectedTileRect(systemsPage,host) else null
        // Scale Direction: 0 grows in from slightly smaller, 1 shrinks in from slightly larger.
        val scaleFrom=if(transitionDirection(Transition.SCALE, animationView)==0)0.92f else 1.08f
        val zoomFrom=tile?.let { maxOf(it.width()/host.width,it.height()/host.height).coerceIn(0.05f,1f) }
            ?: if (systemSwitch != null) 0.88f else 0.3f
        when(style) {
            Transition.FADE, Transition.RESET_FADE -> outgoing.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            Transition.SLIDE_X,Transition.SLIDE_Y -> {
                incoming.offset(distance*direction)
                // Slide cached images of both pages instead of redrawing every tile each frame.
                for(page in pages)page.setLayerType(View.LAYER_TYPE_HARDWARE,null)
            }
            Transition.ZOOM -> {
                gamePage.pivotX=tile?.centerX() ?: host.width/2f
                gamePage.pivotY=tile?.centerY() ?: host.height/2f
                if(opening) { incoming.bringToFront();incoming.alpha=0f;incoming.scaleX=zoomFrom;incoming.scaleY=zoomFrom }
            }
            Transition.SCALE -> if(opening) { incoming.scaleX=scaleFrom;incoming.scaleY=scaleFrom }
            Transition.FLIP -> {
                // A distant camera keeps the turning page from stretching at its edges, and hardware
                // layers turn a cached image of each page instead of redrawing every tile per frame.
                val camera=14000*resources.displayMetrics.density
                for(page in pages) { page.cameraDistance=camera;page.setLayerType(View.LAYER_TYPE_HARDWARE,null) }
                incoming.alpha=0f
            }
            Transition.DIP -> incoming.alpha=0f
        }
        var done=false
        val end={
            if(!done) {
                done=true
                crossfadeEnd=null
                outgoing.background=ownBackground
                reset()
                if (cachedFade) outgoing.setLayerType(outgoingLayer, null)
                if(style==Transition.FLIP || style==Transition.SLIDE_X || style==Transition.SLIDE_Y)
                    for(page in pages)page.setLayerType(View.LAYER_TYPE_NONE,null)
                // Stays in the page host, hidden unless it became the current page meanwhile.
                if (systemSwitch != null) host.removeView(outgoing)
                else outgoing.visibility=if(outgoing===activeHostPage())View.VISIBLE else View.INVISIBLE
                if (opening) releaseVideosWithGameArt()
            }
        }
        crossfadeEnd=end
        // Speed scales every duration. Fades keep a floor, because a fade of about 100 ms (6 frames)
        // between two very different pages still read as a flicker on Thor; motion (slide, zoom,
        // scale, flip) can go all the way.
        val speed = transitionSpeedFactors[systemSwitch?.speed ?: transitionSpeed(animationView)]
        fun scaled(ms:Long,floor:Long=0L)=maxOf(floor,(ms*speed).toLong())
        val fadeMs=scaled(pageCrossfadeMs,150L)
        val dipOut=scaled(if(opening)dipOutMs else dipBackOutMs,if(opening)100L else 80L)
        val dipHold=scaled(if(opening)dipHoldMs else dipBackHoldMs)
        val dipIn=scaled(if(opening)dipGameInMs else dipInMs,if(opening)80L else 100L)
        val total=when(style) {
            Transition.FADE -> fadeMs
            Transition.RESET_FADE -> scaled(175L, 150L)
            Transition.FLIP -> scaled(380L)
            Transition.SLIDE_X,Transition.SLIDE_Y -> scaled(pageSlideSmoothMs)
            Transition.DIP -> dipOut+dipHold+dipIn
            else -> scaled(pageSlideMs)
        }
        val ease=slideEase
        // Material's standard curve: a soft start and a long, gentle settle.
        val flipEase=android.view.animation.PathInterpolator(0.4f,0f,0.2f,1f)
        // Sideways turns around the vertical axis; forwards and backwards tip over the horizontal axis
        // (a negative X rotation brings the top edge toward the viewer).
        val flip = transitionDirection(Transition.FLIP, animationView)
        val flipSign=when(flip) { 1 -> -1f; 2 -> 1f; else -> 1f }*(if(opening)1f else -1f)
        fun View.turn(degrees:Float) { if(flip==0)rotationY=degrees*flipSign else rotationX=degrees*flipSign }
        crossfade=android.animation.ValueAnimator.ofFloat(0f,1f).apply {
            duration=total
            interpolator=android.view.animation.LinearInterpolator()
            addUpdateListener {
                val t=it.animatedValue as Float
                // The fading part always runs linearly over the fade time, so brightness changes evenly.
                val fade=(t*total/fadeMs).coerceIn(0f,1f)
                val move=ease.getInterpolation(t)
                when(style) {
                    // Eased at both ends, so the change in brightness starts and settles gently.
                    Transition.FADE -> outgoing.alpha=1f-t*t*(3f-2f*t)
                    Transition.RESET_FADE -> outgoing.alpha = 1f - t * (0.65f + 0.35f * t)
                    Transition.SLIDE_X,Transition.SLIDE_Y -> {
                        val glide=flipEase.getInterpolation(t)
                        incoming.offset(distance*direction*(1f-glide))
                        outgoing.offset(-distance*direction*glide)
                    }
                    Transition.ZOOM -> {
                        val scale=if(opening)zoomFrom+(1f-zoomFrom)*move else 1f-(1f-zoomFrom)*move
                        gamePage.scaleX=scale;gamePage.scaleY=scale
                        if(opening) { incoming.alpha=fade;outgoing.alpha=1f-fade } else outgoing.alpha=1f-fade
                    }
                    Transition.SCALE -> {
                        outgoing.alpha=1f-fade
                        val scale=if(opening)scaleFrom+(1f-scaleFrom)*move else 1f+(scaleFrom-1f)*move
                        val page=if(opening)incoming else outgoing
                        page.scaleX=scale;page.scaleY=scale
                    }
                    Transition.DIP -> {
                        val elapsed=t*total
                        outgoing.alpha=1f-(elapsed/dipOut).coerceIn(0f,1f)
                        incoming.alpha=((elapsed-dipOut-dipHold)/dipIn).coerceIn(0f,1f)
                    }
                    Transition.FLIP -> {
                        val turn=flipEase.getInterpolation(t)
                        // The card lifts back slightly as it turns edge-on, then settles.
                        val lift=1f-0.08f*kotlin.math.sin(Math.PI*turn).toFloat()
                        for(page in pages) { page.scaleX=lift;page.scaleY=lift }
                        if(turn<0.5f) {
                            outgoing.alpha=1f;incoming.alpha=0f
                            outgoing.turn(180f*turn)
                        } else {
                            outgoing.alpha=0f;incoming.alpha=1f
                            incoming.turn(-180f*(1f-turn))
                        }
                    }
                }
            }
            addListener(object:android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation:android.animation.Animator) { end() }
            })
            if (!cachedFade) start()
        }
        if (cachedFade) {
            OneShotPreDrawListener.add(host) {
                if (!done) crossfade?.start()
            }
        }
    }
    /**
     * Dip into a game list where only the background dips: the game tiles show at once on top, the
     * Systems page (tiles and old background) fades out underneath, a blank holds briefly, then the
     * new background fades in. Brightness still changes gradually, so the Thor's panel does not blink.
     */
    private fun activeHostPage():View?=tabViews[if(!ready) -1 else if(activeTab==0 && library) 6 else activeTab]
    private fun finishCrossfade() { crossfade?.cancel();crossfade=null;crossfadeEnd?.invoke() }

    private fun bottomGridTopPadding():Int {
        val insets=window.decorView.rootWindowInsets
        val statusInset=if(android.os.Build.VERSION.SDK_INT>=30)insets?.getInsets(WindowInsets.Type.statusBars())?.top else insets?.systemWindowInsetTop
        return maxOf(dp(12),statusInset ?: 0)
    }
    private fun warmTabViews() {
        val oldTab = activeTab; val oldLibrary = library; val oldRoot = root
        warmingTabs = true
        try {
            activeTab = 3; renderThemesPage()
            activeTab = 1
            val panel = appsPanel ?: AppsPanel(this, ::navigateTab, ::returnToPreviousPage,showNavigation=false).also { appsPanel = it }
            present(panel.view)
            tabFocus[1] = panel.initialFocus
            panel.resume()
        } finally { activeTab = oldTab; library = oldLibrary; root = oldRoot; warmingTabs = false }
    }
    private fun selectedScrapingSystems():List<SystemSpec> {
        val selected=getSharedPreferences("scraper_credentials",0).getStringSet("scrape.systems",emptySet()).orEmpty()
        return ScrapePolicy.systemsForSelection(populated,selected)
    }
    private fun openScrapingPage(category:Int=1) {
        scrapingCategory=category
        tabViews.remove(4)?.let { screenHost?.removeView(it) };tabFocus.remove(4)
        navigateTab(4)
    }
    /** The NeoAssets gallery last shown, kept so going into and out of it does not draw it afresh. */
    private var neoAssetsGallery: NeoAssetsPackGallery? = null
    private var neoAssetsLook: Any? = null
    private fun neoAssetsGallery(packs: List<NeoAssetsStore.Pack>, exit: () -> Unit, download: (String) -> Unit): NeoAssetsPackGallery {
        // Its colours are those of the theme it was made in.
        val look = listOf(OrbitThemes.current(), OrbitPalette.glass, GlowStyle.ink(), resources.configuration.screenWidthDp)
        neoAssetsGallery?.takeIf { it.packs === packs && neoAssetsLook == look }?.let {
            it.exit = exit; it.download = download; it.closeDetails()
            return it
        }
        neoAssetsLook = look
        return NeoAssetsPackGallery(this, packs, exit, download).also { neoAssetsGallery = it }
    }
    private fun scraperPanel():ScraperSettingsPanel = scraperSettingsPanel ?: ScraperSettingsPanel(
        this, ::selectedScrapingSystems, { spec -> pages[spec.id]?.games.orEmpty() }
    ) { scrapedMediaChanged() }.also { scraperSettingsPanel=it }
    /** Drops the artwork already read, so newly scraped pictures show. */
    private fun scrapedMediaChanged() {
        GameArtworkPanel.clearMediaCache();EsDeScene.clearMediaCache();gameLogos.forgetChanged();preloadKey=null;artPreparedFor=null
        discardPreparedArtwork()
        DualScreenCoordinator.refreshMedia(true)
    }
    private var scrapingSidebar:View?=null
    private var scrapingDetails:View?=null
    private var scrapingCategory = 1
    private var settingsCategory = 0
    private var settingsCategoryView: View? = null
    private var settingsDetailView: View? = null
    private val settingsKeyHandlers=mutableMapOf<Int,(KeyEvent)->Boolean>()
    private var settingsKeys: ((KeyEvent) -> Boolean)? = null
    private var games = emptyList<Game>()
    private var scanning = false
    private var error: String? = null
    private var generation = 0
    private var pickingSystem: SystemSpec? = null
    private val worker = Executors.newSingleThreadExecutor()
    private val retroAchievementsWorker = Executors.newSingleThreadExecutor()
    private val libraryRefreshWorker=Executors.newSingleThreadExecutor()
    /** Looks up artwork for new recomps, apart from [worker] so library scans don't wait on the network. */
    private val recompArtworkWorker = Executors.newSingleThreadExecutor()
    private lateinit var repository: LibraryRepository
    private lateinit var root: LinearLayout
    private var ready = false
    private var populated = emptyList<SystemSpec>()
    private val browsingSystems get() = populated
    private val focusedBrowseSystem get() = systems.getOrNull(focusedSystemIndex)
    private data class LibraryPage(val games: List<Game>, val errors: List<String>)
    private var pages = emptyMap<String, LibraryPage>()
    private var gameList: AbsListView? = null
    private var artworkPanel: GameArtworkPanel? = null
    private var preparedArtworkPanel: GameArtworkPanel? = null
    private var colorfulSystems: ColorfulSystemsView? = null
    private var importedSystems:ImportedSystemsView?=null
    private var importedScene:EsDeScene?=null
    private var gamePreloader:EsDeScene?=null
    private var preloadKey:String?=null
    internal fun firstGameForArtwork(spec: SystemSpec): Game? =
        if (ready && !library && !scanning && OrbitThemes.current().libraryScreen == "top") pages[spec.id]?.games?.firstOrNull() else null

    private fun preloadListArtwork(spec: SystemSpec) {
        if (!ready || showingCompanion || activeTab != 0 || library || scanning) return
        val entries = pages[spec.id]?.games.orEmpty()
        val first = entries.firstOrNull() ?: return
        val panel = preparedArtworkPanel ?: GameArtworkPanel(this, OrbitThemes.current().systemLayout == "artwork")
            .also { preparedArtworkPanel = it }
        panel.preload(spec, first)
        if (gameAppearance() != GameAppearance.THEME_DEFAULT) {
            val media = gameWheelMedia()
            gameLogos.preload(spec, media.artworkType, delayMillis = 75,
                spinDiscs = media == GameWheelMedia.PHYSICAL_MEDIA && spinDiscsEnabled()) { entries.take(8) }
        } else if (UserDataStore.cachedInt("nativeListLogos", 0) == 1) {
            gameLogos.preload(spec, "marquee", delayMillis = 75) { entries.take(8) }
        }
    }

    private fun discardPreparedArtwork() {
        preparedArtworkPanel?.destroy()
        preparedArtworkPanel = null
    }

    private fun preloadFirstGame(spec:SystemSpec) {
        if(activeTab!=0 || library)return
        val theme=ImportedThemes.active(this) ?: return
        val page=pages[spec.id] ?: return
        val first=page.games.firstOrNull() ?: return
        val key="${theme.id}/${spec.id}/${first.uri}/${ImportedThemes.options(this,theme)}"
        if(preloadKey==key)return
        preloadKey=key;gamePreloader?.destroy()
        val loader=EsDeScene(this,theme,"gamelist",preloadOnly=true,backgroundLayer=false)
        gamePreloader=loader
        loader.onReady={
            loader.destroy();if(gamePreloader===loader)gamePreloader=null
            val props=ImportedThemes.model(this,theme,spec.id).views["gamelist"]?.firstOrNull { it.type in setOf("carousel","grid","textlist") }?.props.orEmpty()
            val type=props["imageType"]?.split(Regex("[,\\s]+"))?.firstOrNull()?.takeIf { it!="none" }
            if(type!=null)page.games.take(4).forEach { game ->
                val label=TextView(this);val row=FrameLayout(this).apply { addView(label) }
                gameLogos.bind(row,label,spec,game,true,type)
            }
        }
        loader.initialise(spec,page.games.size,first)
    }
    private val gameLogos=GameLogoRows(this)
    private var gameCursor = 0
    private fun moveGameCursor(position: Int) {
        if (library) activeGameWheel()?.let { it.select(position, animate = false); return }
        if (library) deckLibrary?.let { if (games.isNotEmpty()) { gameCursor = position.coerceIn(games.indices); it.jumpTo(gameCursor) }; return }
        if(library)activeSplitGrid()?.let { it.selectLibrary(position);return }
        val list = gameList ?: return
        if (list.count == 0) return
        val previous = gameCursor
        gameCursor = position.coerceIn(0, list.count - 1)
        if (gameCursor == previous) return
        // Keep the viewport anchored while the highlight moves between visible rows.
        // ListView.setSelection() and adapter notifications can otherwise pull each game
        // toward Android's preferred selection position even when it is already visible.
        val first=list.firstVisiblePosition
        val row=list.getChildAt(gameCursor-first)
        val rowHeight=row?.height ?: list.getChildAt(0)?.height ?: dp(54)
        val top=list.paddingTop
        val bottom=(list.height-list.paddingBottom-rowHeight).coerceAtLeast(top)
        val targetTop=when {
            row!=null -> row.top.coerceIn(top,bottom)
            gameCursor<first -> top
            else -> bottom
        }
        if (row == null || row.top != targetTop) list.setSelectionFromTop(gameCursor, targetTop - top)
        list.getChildAt(previous - first)?.let { list.adapter.getView(previous, it, list) }
        row?.let { list.adapter.getView(gameCursor, it, list) }
        artworkPanel?.show(system, games.getOrNull(gameCursor))
        games.getOrNull(gameCursor)?.let { artworkPanel?.warmAdjacentBackgrounds(system, adjacentGames(it)) }
        importedScene?.showGame(games.getOrNull(gameCursor))
        DualScreenCoordinator.refreshMedia()
    }
    /** [spec]'s games as the library shows them, with the names the player gave them in Retro Cove. */
    private fun page(spec: SystemSpec, report: RomScanResult) = GameNames.apply(spec, report).let { named ->
        LibraryPage(named.games.map { Game(it.title, android.net.Uri.parse(it.uri), it.fileName,it.directory) }, named.errors)
    }
    private fun openBrowseSystem(spec: SystemSpec) {
        if (SystemTiles.isTile(spec)) { openSystemTile(spec); return }
        if (spec == retroAchievementsSystem) {
            openRetroAchievementsPage()
        } else openSystem(systems.indexOf(spec))
    }

    private fun openRetroAchievementsPage() {
        openDrawerSection("RetroAchievements")
    }

    /** Opens a system's game list; with [page], on that game's page in the console look's library. */
    /** A film or television service the Theatre always offers: its app's package, and its site for when that is not installed. */
    private class TheatreService(val name: String, val packages: Set<String>, val site: String, val color: Int)
    private val theatreServices = listOf(
        TheatreService("Disney+", setOf("com.disney.disneyplus"), "https://www.disneyplus.com", Color.WHITE),
        TheatreService("Plex", setOf("com.plexapp.android"), "https://app.plex.tv", Color.rgb(229, 160, 13)),
        TheatreService("Pluto TV", setOf("tv.pluto.android"), "https://pluto.tv", Color.rgb(255, 242, 0)),
        TheatreService("Tubi", setOf("com.tubitv"), "https://tubitv.com", Color.rgb(123, 44, 255)),
        TheatreService("YouTube", setOf("com.google.android.youtube", "com.google.android.youtube.tv"), "https://www.youtube.com", Color.rgb(255, 0, 0)))

    /**
     * What the Theatre holds, by name: the services above (the app when installed, otherwise its site) and
     * any other installed app Android marks as a video app.
     */
    /**
     * Each shelf's apps, kept once found: finding them asks Android for every installed app, too slow to do on
     * every step across the tabs. They are found afresh in the background each time Orbit comes back to the front.
     */
    private val shelfCache = arrayOfNulls<List<GlowTheatreView.App>>(2)
    private fun shelfApps(shelf: Int) = shelfCache[shelf] ?: (if (shelf == 0) theatreApps() else remotePlayApps()).also { shelfCache[shelf] = it }
    private fun prepareShelves() {
        if (!DeckStyle.glow(OrbitThemes.current())) return
        Thread {
            val found = runCatching { listOf(theatreApps(), remotePlayApps()) }.getOrNull() ?: return@Thread
            runOnUiThread { shelfCache[0] = found[0]; shelfCache[1] = found[1] }
        }.start()
    }

    /** An app's icon painted once into a picture, so a shelf draws it in one step rather than rebuilding its layers each frame. */
    private fun flatIcon(icon: android.graphics.drawable.Drawable?): android.graphics.drawable.Drawable? {
        icon ?: return null
        return runCatching {
            val size = 192
            val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
            icon.setBounds(0, 0, size, size)
            icon.draw(android.graphics.Canvas(bitmap))
            android.graphics.drawable.BitmapDrawable(resources, bitmap).apply { isFilterBitmap = true }
        }.getOrDefault(icon)
    }

    private fun theatreApps(): List<GlowTheatreView.App> {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val installed = runCatching { packageManager.queryIntentActivities(launcher, 0) }.getOrDefault(emptyList())
            .filter { it.activityInfo.packageName != packageName }
        fun app(info: android.content.pm.ResolveInfo, name: String = info.loadLabel(packageManager).toString()): GlowTheatreView.App {
            val component = android.content.ComponentName(info.activityInfo.packageName, info.activityInfo.name)
            return GlowTheatreView.App(name, flatIcon(runCatching { info.loadIcon(packageManager) }.getOrNull()), Color.WHITE) { AppDock.launchApp(this, component) }
        }
        val known = theatreServices.flatMap { it.packages }.toSet()
        val services = theatreServices.map { service ->
            installed.firstOrNull { it.activityInfo.packageName in service.packages }?.let { app(it, service.name) }
                ?: GlowTheatreView.App(service.name, null, service.color) {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(service.site))) }
                        .onFailure { Toast.makeText(this, "Nothing on this device can open ${service.name}.", Toast.LENGTH_SHORT).show() }
                }
        }
        val others = installed.filter {
            it.activityInfo.packageName !in known && it.activityInfo.applicationInfo.category == android.content.pm.ApplicationInfo.CATEGORY_VIDEO
        }.map { app(it) }
        return (services + others).sortedBy { it.name.lowercase() }
    }

    /**
     * PlayStation Remote Play apps for the glow look's Remote Play tab. One that is installed opens straight from
     * the tile; one that is not opens its page in the Play Store.
     */
    private class RemotePlayApp(val name: String, val packages: Set<String>, val labels: List<String>, val store: String)
    private val remotePlayServices = listOf(
        RemotePlayApp("PS Remote Play", setOf("com.playstation.remoteplay"), listOf("ps remote play"), "details?id=com.playstation.remoteplay"),
        // PXPlay was called PSPlay before, and keeps that app's package.
        RemotePlayApp("PXPlay", setOf("psplay.grill.com"), listOf("pxplay", "psplay"), "details?id=psplay.grill.com"),
        RemotePlayApp("Chiaki", setOf("com.metallic.chiaki"), listOf("chiaki"), "search?q=Chiaki"))

    private fun remotePlayApps(): List<GlowTheatreView.App> {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val installed = runCatching { packageManager.queryIntentActivities(launcher, 0) }.getOrDefault(emptyList())
            .filter { it.activityInfo.packageName != packageName }
        val blue = Color.rgb(0, 112, 209)
        return remotePlayServices.map { service ->
            // Found by its package, or by its name for builds published under other packages.
            val found = installed.firstOrNull { it.activityInfo.packageName in service.packages }
                ?: installed.firstOrNull { info -> info.loadLabel(packageManager).toString().lowercase().let { label -> service.labels.any(label::contains) } }
            if (found != null) {
                val component = android.content.ComponentName(found.activityInfo.packageName, found.activityInfo.name)
                GlowTheatreView.App(service.name, flatIcon(runCatching { found.loadIcon(packageManager) }.getOrNull()), Color.WHITE) { AppDock.launchApp(this, component) }
            } else {
                // The official app keeps its glass mark from the front end this look follows even before it is installed.
                val icon = if (service.name == "PS Remote Play") getDrawable(R.drawable.glow_ps_remote_play) else null
                GlowTheatreView.App(service.name, icon, blue) {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://${service.store}"))) }
                        .recoverCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/${service.store}"))) }
                        .onFailure { Toast.makeText(this, "Nothing on this device can open the Play Store.", Toast.LENGTH_SHORT).show() }
                }
            }
        }
    }

    /** The library's tabs before the systems in the glow look: every game, then the two shelves of apps. */
    /** The systems in the order the library's tabs show them: Ember's follow Home's tiles, which the player can move. */
    private val tabSystems get() = if (OrbitPalette.glass) GlowHomeView.inHomeOrder(populated) else populated
    private val glowLeadTabs = listOf("All Games", "Theatre", "PS Remote Play")

    /**
     * The covers on the first screen of the systems either side of the open tab, loaded while it is shown, so
     * L1 or R1 opens the next one with its covers already in place. From All Games, the first system is next.
     */
    private fun warmNeighbourTabs() {
        if (allGames && gameListId != null) return
        val order = tabSystems
        val at = if (allGames) -1 else order.indexOf(system)
        val picks = listOf(at + 1, at - 1).mapNotNull(order::getOrNull).flatMap { spec ->
            pages[spec.id]?.games.orEmpty().take(NEIGHBOUR_COVERS).map { spec to it }
        }
        gameLogos.warm(picks, "cover", "3dbox")
    }
    private val NEIGHBOUR_COVERS = 24

    /**
     * The open shelf of apps (the Theatre or PS Remote Play) and which it is. It lies over the page in Orbit's own
     * window, so moving between it and the library's other tabs changes the screen in one frame, as moving between
     * systems does. Presses reach it through the page underneath.
     */
    private var theatre: Pair<GlowTheatreView, Int>? = null
    private val openShelf get() = theatre?.takeIf { it.first.isAttachedToWindow && it.first.visibility == View.VISIBLE }
    /** The one shelf, kept over the page between uses and shown or hidden, so opening it builds nothing. */
    private var shelfView: GlowTheatreView? = null
    private var shelfTheme: OrbitThemes.Theme? = null

    private fun showTheatre() = showShelf(0)
    private fun showRemotePlay() = showShelf(1)

    /** Takes the shelf away; the library's page underneath, its tab row taking over from the shelf's, shows again. */
    private fun closeShelf() {
        val open = theatre ?: return
        theatre = null
        open.first.visibility = View.GONE
        GlowStyle.tabsLeader = null
        deckLibrary?.invalidate()
        refreshMediaAfterSlide()
    }

    /** The glow look's shelves of apps ([shelf] 0 the Theatre, 1 PS Remote Play), over the whole screen as tabs of the library. */
    private fun showShelf(shelf: Int) {
        // With a shelf already open, moving to the other one changes it in place, as the library's tabs do.
        openShelf?.let { open ->
            if (open.second != shelf) {
                theatre = open.first to shelf
                open.first.show(shelfApps(shelf), shelf + 1, glowLeadTabs[shelf + 1])
                refreshMediaAfterSlide()
            }
            return
        }
        closeShelf()
        // Opened from Home, the tab row was not on screen, so its bar starts on the shelf.
        if (!library) GlowStyle.jumpLibraryTabs()
        // The shelf lines its tab row up with the library's pages; opened from Home before any page has been
        // drawn, Home's place stands in for theirs, as both fill the same part of the screen.
        if (GlowStyle.libraryTop < 0) getSharedPreferences("glow_layout", MODE_PRIVATE).let { saved ->
            GlowStyle.libraryTop = saved.getInt("libraryTop", -1); GlowStyle.libraryHeight = saved.getInt("libraryHeight", -1)
        }
        if (GlowStyle.libraryTop < 0) glowHome?.takeIf { it.isShown && it.height > 0 }?.let { home ->
            val at = IntArray(2).also(home::getLocationOnScreen)
            GlowStyle.libraryTop = at[1]; GlowStyle.libraryHeight = home.height
        }
        val tabs = glowLeadTabs + tabSystems.map { it.title }
        val title = glowLeadTabs[shelf + 1]
        val theme = OrbitThemes.current()
        val content = findViewById<ViewGroup>(android.R.id.content)
        val view = shelfView?.takeIf { shelfTheme === theme && it.parent === content } ?: GlowTheatreView(this, theme, shelfApps(shelf), tabs,
            shelf + 1, title, close = { if (openShelf != null) closeShelf() }, switchTab = ::stepShelf).also { made ->
            (shelfView?.parent as? ViewGroup)?.removeView(shelfView)
            shelfView = made; shelfTheme = theme
            made.visibility = View.GONE
            content.addView(made, ViewGroup.LayoutParams(-1, -1))
        }
        view.show(shelfApps(shelf), shelf + 1, title, tabs)
        theatre = view to shelf
        GlowStyle.tabsLeader = java.lang.ref.WeakReference(view)
        // The page underneath stays drawn, so stepping back to it costs no more than stepping onto the shelf.
        if (content.getChildAt(content.childCount - 1) !== view) view.bringToFront()
        view.visibility = View.VISIBLE
        view.requestFocus()
        // The game's video stops while the shelf is open.
        refreshMediaAfterSlide()
    }

    /**
     * Updates the second screen once the tab row has finished sliding: stopping or starting a video there runs on
     * this same thread and would stall the slide. Steps in quick succession update it once, after the last.
     */
    private val shelfMediaHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val shelfMediaRefresh = Runnable { DualScreenCoordinator.refreshMedia() }
    private fun refreshMediaAfterSlide() {
        shelfMediaHandler.removeCallbacks(shelfMediaRefresh)
        shelfMediaHandler.postDelayed(shelfMediaRefresh, 260L)
    }

    /** L1 or R1 on a shelf: to the other shelf in place, or out to All Games or the first system. */
    private fun stepShelf(step: Int) {
        val open = openShelf?.second ?: return
        val next = open + step
        if (next in 0..1) { showShelf(next); return }
        // The page underneath changes and the shelf goes in the same frame. When the page the step leads to is
        // already the one underneath (the shelf was opened from it), the shelf just goes.
        val first = tabSystems.firstOrNull()
        val already = deckLibrary != null && library && activeTab == 0 &&
            if (next < 0) allGames && gameListId == null else !allGames && first != null && system == first
        closeShelf()
        if (already) return
        // The shelf's tab row was on screen, so its bar slides along to the page it steps to.
        steppingFromShelf = true
        try {
            if (next < 0) openAllGames()
            else first?.let { systems.indexOf(it) }?.takeIf { it >= 0 }?.let { focusedSystemIndex = it; openSystem(it) }
        } finally { steppingFromShelf = false }
    }
    private var steppingFromShelf = false

    /**
     * The glow look's Settings tiles, named as on the front end it follows, each with the Orbit section it opens.
     * The ones with no section have no settings in Orbit.
     */
    private val glowSettings = listOf(
        "General" to "Appearance", "Libraries" to "Library", "Performance" to "Performance", "Controller" to null,
        "Integrations" to "Scraping", "PC Game Streaming" to null, "Updates & Support" to "System")

    /** A small panel with a title and a line of text; A or B closes it. */
    private fun showNotice(title: String, body: String) {
        val dialog = android.app.Dialog(this).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        dialog.setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(20))
            addView(text(title, 22f).apply { typeface = Typeface.DEFAULT_BOLD })
            addView(text(body, 15f, OrbitPalette.muted))
        })
        dialog.setOnKeyListener { _, key, event ->
            if (StickPress.ignored(event)) return@setOnKeyListener true
            if (key == KeyEvent.KEYCODE_BUTTON_A || key == KeyEvent.KEYCODE_BUTTON_B) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) dialog.dismiss()
                true
            } else false
        }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(GradientDrawable().apply { setColor(OrbitPalette.panel); cornerRadius = dp(16).toFloat() })
            setLayout((resources.displayMetrics.widthPixels * 0.4f).toInt(), WindowManager.LayoutParams.WRAP_CONTENT)
        }
    }

    /** Search across every system's games; a match opens as it would from Home. */
    private fun showGameSearch() {
        val entries = populated.flatMap { spec -> pages[spec.id]?.games.orEmpty().map { spec to it } }
        if (entries.isEmpty()) return
        GameSearch.show(this, entries) { spec, game ->
            val index = systems.indexOf(spec)
            if (DeckStyle.active(OrbitThemes.current()) && index >= 0) openSystem(index, game) else chooseEmulator(game, spec = spec)
        }
    }

    /** The glow look's list of every system's games is showing, rather than one system's. */
    private var allGames = false
    private var allGamesCursor = 0

    /** Opens the library on the list of every system's games. */
    private fun openAllGames() = openGameList(null)

    /** Which list the library shows in place of every game: the favourites, or a collection by its ID. */
    private var gameListId: String? = null
    private val FAVOURITES_LIST = "favourites"
    /** The games [entries] name that are still in the library, by title. */
    private fun listedGames(entries: List<CustomCollections.Entry>): List<Pair<SystemSpec, Game>> {
        val byId = systems.associateBy { it.id }
        return entries.groupBy { it.systemId }.flatMap { (id, wanted) ->
            val spec = byId[id] ?: return@flatMap emptyList()
            val uris = wanted.mapTo(HashSet()) { it.uri }
            pages[id]?.games.orEmpty().filter { it.uri.toString() in uris }.map { spec to it }
        }.sortedBy { it.second.title.lowercase() }
    }
    private class GameList(val id: String, val name: String, val games: List<Pair<SystemSpec, Game>>)
    private var gameListsRead: Triple<Int, Any, List<GameList>>? = null
    /** The favourites, then each collection: the ones with a game to show. */
    private fun gameLists(): List<GameList> {
        val version = CustomCollections.version
        gameListsRead?.let { (was, library, lists) -> if (was == version && library === pages) return lists }
        val lists = listOf(GameList(FAVOURITES_LIST, "Favourites", listedGames(GameShortcuts.favourites()))) +
            CustomCollections.list(this).map { GameList(it.id, it.name, listedGames(it.games)) }
        return lists.filter { it.games.isNotEmpty() }.also { gameListsRead = Triple(version, pages, it) }
    }
    private fun gamesLabel(count: Int) = if (count == 1) "1 game" else "$count games"

    /** The Favourites card. */
    private fun openFavourites() {
        if (gameLists().any { it.id == FAVOURITES_LIST }) openGameList(FAVOURITES_LIST)
        else showNotice("No favourites yet", "Press Y on a game and choose Add to favourites.")
    }

    /** The Collections card: the first collection, with the others on the tabs beside it. */
    private fun openCollections() {
        val first = gameLists().firstOrNull { it.id != FAVOURITES_LIST }
        if (first != null) openGameList(first.id)
        else showNotice("No games in a collection yet", "Press Y on a game and choose Collections to add it to one.")
    }

    /** After the favourites or a collection change: the list on screen follows, and one left empty closes. */
    private fun refreshGameList() {
        if (!library || activeTab != 0 || !allGames || gameListId == null || deckLibrary == null) return
        val now = gameLists().firstOrNull { it.id == gameListId }?.games
        if (now == null) { deckPageOpen = false; returnToPreviousPage(); return }
        if (now == gameListShown) return
        tabViews.remove(6)?.let { screenHost?.removeView(it) }; tabFocus.remove(6)
        render()
    }
    private var gameListShown: List<Pair<SystemSpec, Game>>? = null

    private fun openGameList(id: String?) {
        val first = populated.firstOrNull { pages[it.id] != null } ?: return
        gameListId = id
        allGamesCursor = 0
        openSystem(systems.indexOf(first), all = true)
    }

    private fun openSystem(index: Int, page: Game? = null, all: Boolean = false) {
        allGames = all
        deckPageOpen = false
        // Opening a game list from Systems: hold game videos until the game artwork is showing.
        if (!library) GameVideoGate.hold()
        // Coming in from Home or Systems, the tab row was not on screen, so its bar starts on this system.
        if (!library && !steppingFromShelf) GlowStyle.jumpLibraryTabs()
        rememberPage(PageDestination(0,true))
        activeTab = 0; selected = index; library = true
        gameCursor = 0
        val cached = pages[system.id]
        if (cached == null) { scan(); return }
        if (page != null) cached.games.indexOfFirst { it.uri == page.uri }.takeIf { it >= 0 }?.let { gameCursor = it; deckPageOpen = true }
        generation++; scanning = false; games = cached.games
        error = cached.errors.takeIf { it.isNotEmpty() }?.let { "${games.size} games · ${it.size} folder errors. Check ROM library settings." }
        render()
        checkOpenList()
        // Without a page transition, the game list is already fully shown.
        if (crossfadeEnd == null) releaseVideosWithGameArt()
    }

    /** Lets held game videos play once the top screen shows the game artwork. */
    private fun releaseVideosWithGameArt() {
        if (!GameVideoGate.held) return
        val surface = gameMediaSurface
        if (surface == null || surface.showingArtwork) {
            GameVideoGate.release()
            return
        }
        surface.artworkShown = {
            surface.artworkShown = null
            GameVideoGate.release()
        }
        // A game without artwork still gets its video shortly after the page appears.
        GameVideoGate.hold(600L)
    }

    private fun switchGameListSystem(step: Int) {
        if (deckLibrary != null && allGames && gameListId != null) {
            // The favourites and the collections have tabs of their own, apart from the systems'.
            val lists = gameLists()
            if (lists.size < 2) return
            openGameList(lists[Math.floorMod(lists.indexOfFirst { it.id == gameListId } + step, lists.size)].id)
            return
        }
        // The glow look's library has the list of every game as its first tab, before the systems.
        val order = tabSystems
        if (deckLibrary != null && OrbitPalette.glass && order.isNotEmpty()) {
            val current = order.indexOf(system)
            // The tabs run All Games, Theatre, PS Remote Play, then the systems, and wrap round.
            if (allGames) {
                if (step > 0) { showTheatre(); return }
                val target = systems.indexOf(order.last())
                if (target >= 0) { focusedSystemIndex = target; openSystem(target) }
                return
            }
            if (step < 0 && current == 0) { showRemotePlay(); return }
            if (step > 0 && current == order.lastIndex) { openAllGames(); return }
        }
        if (order.size < 2) return
        val current = order.indexOf(system)
        val next = if (current < 0) {
            if (step < 0) order.last() else order.first()
        } else order[Math.floorMod(current + step, order.size)]
        val index = systems.indexOf(next)
        if (index < 0 || index == selected) return
        activeGameWheel()?.endMotion()
        deckPageOpen = false
        focusedSystemIndex = index
        val animation = systemSwitchAnimation()
        val direction = systemSwitchDirection()
        val slideDirection = if (direction == 0) (if (step < 0) 1 else 0) else direction - 1
        pendingGameListSwitch = if (animation == SystemSwitchAnimation.INSTANT) null
            else GameListSwitch(animation, systemSwitchSpeed(), slideDirection)
        openSystem(index)
    }

    private var pendingSplitSystemOpen:Any?=null
    private fun openSplitSystem(grid:SplitLibraryGrid,index:Int) {
        if(android.os.Build.VERSION.SDK_INT<33 || libraryDock==null || DualScreenCoordinator.companionDisplay()==null) {
            openSystem(index)
            return
        }
        if(pendingSplitSystemOpen!=null)return
        val request=Any()
        pendingSplitSystemOpen=request
        val choreographer=Choreographer.getInstance()
        choreographer.postVsyncCallback(object:Choreographer.VsyncCallback {
            private var skippedEarlyFrame=false
            override fun onVsync(data:Choreographer.FrameData) {
                if(pendingSplitSystemOpen!==request)return
                if(isFinishing || isDestroyed || library || activeSplitGrid()!==grid || !grid.isShown) {
                    pendingSplitSystemOpen=null
                    return
                }
                // Some displays also run an input-driven frame without a compositor timeline.
                if(!skippedEarlyFrame && data.preferredFrameTimeline.vsyncId<0) {
                    skippedEarlyFrame=true
                    choreographer.postVsyncCallback(this)
                    return
                }
                pendingSplitSystemOpen=null
                openSystem(index)
            }
        })
    }
    private var startMenu: AlertDialog? = null
    private var remoteSettingsDialog: AlertDialog? = null
    /** The activity on the other screen that shows Settings, while Settings is open there. */
    private var remoteSettingsHost: Activity? = null
    /** Popups opened from Settings belong on the screen Settings is showing on. */
    internal fun popupContext(): Activity =
        remoteSettingsHost?.takeIf { remoteSettingsDialog?.isShowing == true && !it.isFinishing && !it.isDestroyed } ?: this
    /** Popups shown on the other screen; controller buttons still arrive here and are passed on. */
    private val remotePopups = mutableListOf<android.app.Dialog>()
    internal fun trackPopup(dialog: android.app.Dialog) {
        remotePopups.removeAll { !it.isShowing }
        if (popupContext() !== this) remotePopups.add(dialog)
    }
    /** Launch options that open system pickers (files, folders) on the screen Settings is showing on. */
    internal fun popupLaunchOptions(): android.os.Bundle? {
        val host = popupContext().takeIf { it !== this } ?: return null
        return android.app.ActivityOptions.makeBasic().setLaunchDisplayId(host.windowManager.defaultDisplay.displayId).toBundle()
    }
    private val skipStartup = java.util.concurrent.atomic.AtomicBoolean(false)
    private var startupFinished = false
    /** False while the loading screen shows, before the theme and library are read. */
    internal val libraryShown get() = ready
    private var startupNotice: String? = null
    private val system get() = systems[selected]
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        ScraperMediaTypes.enableBoxArt3DOnce(this)
        showingCompanion=state?.getBoolean("companionRole") ?: intent.getBooleanExtra("companionRole",this is CompanionActivity)
        if(intent.getBooleanExtra("startLibrary",false)) {
            intent.removeExtra("startLibrary")
            showingCompanion=false
        } else if(this !is CompanionActivity && !intent.getBooleanExtra("companionRole",false)) {
            showingCompanion=DualScreenCoordinator.startLibraryOnBottom(this)
        }
        if(showingCompanion) {
            showCompanionScreen()
            DualScreenCoordinator.panelCreated(this)
            return
        }
        startLibrary(state)
    }
    private fun startLibrary(state:Bundle?) {
        val startupBegan=android.os.SystemClock.elapsedRealtime()
        val restoreGameList = state?.getBoolean("library") == true
        startupFinished = state?.getBoolean("startupFinished") ?: false
        // A fresh start opens with the logo switching on to the chime; coming back to a running library does not.
        val fresh = state == null && !intent.hasExtra("navigationTab")
        // On a first start the welcome plays the opening itself and rises straight on from it, all in one window; the
        // logo screen behind it shows only the sky, so no logo shows before the welcome's.
        val introInSetup = fresh && WelcomeSetup.needed(this)
        // Every other fresh start plays the full opening over the sky, and Home shows once it has and the library is read.
        present(logoScreen(showLogo = !fresh))
        if (fresh && !introInSetup) {
            introEndsAt = android.os.SystemClock.uptimeMillis() + CoveOpening.LENGTH
            playOpening(endWhenDone = false)
        }
        if (introInSetup) {
            introEndsAt = android.os.SystemClock.uptimeMillis() + introLength + WELCOME_ARRIVAL
            StartupChime.play(this)
            showWelcomeSetup(intro = introLength)
        }
        // The other screen opens once the opening has played, rather than stuttering it.
        if (fresh) DualScreenCoordinator.holdPanel(introEndsAt + 300L)
        worker.execute {
            var scannedOnStartup=false
            var refreshSavedLibrary = false
            val result = runCatching {
                // The music is built in, so it starts as soon as the opening logo and chime are done rather than after
                // the data folder is ready. Waiting also keeps the intro smooth.
                if (!restoreGameList) runOnUiThread { afterIntro {
                    if (!isDestroyed && !isFinishing && !ready && !showingCompanion &&
                        intent.getIntExtra("navigationTab", 0) == 0) {
                        musicDuringStartup = true
                        updateSystemsMusic()
                    }
                } }
                UserDataStore.initialize(this)
                if (UserDataStore.accessError != null) {
                    // Straight after a reboot shared storage may not be ready yet; wait for it instead of
                    // reporting the folder as unavailable. B stops waiting.
                    UserDataStore.awaitAccess(this, cancelled = { skipStartup.get() || isDestroyed })
                }
                // Now the real setting is known: music the player turned off stops.
                runOnUiThread { afterIntro { if (!isDestroyed) updateSystemsMusic() } }
                SystemCatalog.initialize(this)
                repository = LibraryRepository(this)
                val startupReports = mutableMapOf<SystemSpec, RomScanResult>()
                // A new install's first scan is in the welcome setup's Games step, where its progress shows.
                val scanOnStartup=!startupFinished && UserDataStore.int(this,"scanOnStartup",1)!=0 && !WelcomeSetup.needed(this)
                refreshSavedLibrary = scanOnStartup && repository.populatedSystems().isNotEmpty()
                scannedOnStartup = scanOnStartup && !refreshSavedLibrary
                if(scannedOnStartup) {
                    prepareLaunchProfiles()
                    try {
                        val warnings=StartupScanner.scan(repository,{ skipStartup.get() },{ spec,report ->
                            startupReports[spec]=report
                        }) { _,_,_ -> }
                        startupNotice=warnings.takeIf { it.isNotEmpty() }?.let { "Startup scan: ${it.size} folder errors. Check ROM library settings." }
                    } catch(_:java.util.concurrent.CancellationException) { }
                }
                val available = repository.populatedSystems(startupReports)
                val requested = systems[(state?.getInt("system") ?: 0).coerceIn(systems.indices)]
                val first = requested.takeIf { it in available } ?: available.firstOrNull() ?: requested
                val loaded = available.associate { spec -> spec.id to page(spec, startupReports[spec] ?: repository.cached(spec) ?: RomScanResult(emptyList(), emptyList())) }
                runCatching { InstalledApps.load(applicationContext) }
                runCatching { OrbitThemes.refresh(this) }
                // Restore only the tiny local logo cache before the first list frame, even with scanning off.
                OrbitThemeArtwork.restoreSystemLogos(applicationContext, OrbitThemes.current(), available)
                // Queue artwork before rendering, with no wait and no dependency on ROM scanning.
                OrbitThemeArtwork.warmSystems(applicationContext, OrbitThemes.current(), available, first)
                Triple(available, first, loaded)
            }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                musicDuringStartup = false
                result.onSuccess { (available, first, loaded) ->
                    // The welcome playing the opening can go on into setup now the library's data is read.
                    welcomeSetup?.libraryLoaded()
                    populated = available
                    pages = loaded
                    selected = systems.indexOf(first)
                    focusedSystemIndex = selected
                    games = loaded[first.id]?.games.orEmpty()
                    error = loaded[first.id]?.errors?.takeIf { it.isNotEmpty() }?.let { "${games.size} games · ${it.size} folder errors. Check ROM library settings." }
                    library = state?.getBoolean("library") ?: false
                    pickingSystem = systems.find { it.id == state?.getString("picking") }
                    // Ember's Home opens on the first recent game's art: it is read while the loading screen is still
                    // up, so Home's first frame has it rather than a blank screen the pictures then fade into.
                    warmHome { afterIntro {
                        if (isDestroyed || isFinishing) return@afterIntro
                        startupFinished = true; ready = true; scanning = false
                        val firstSetup = !showingCompanion && WelcomeSetup.needed(this)
                        // The rest builds the library, which is heavy. On a first start the welcome takes over from the
                        // opening logo first, and the library is built behind it once it has arrived, so that motion runs
                        // smoothly; setup covers the screen until then.
                        val finishStartup = finishStartup@{
                            if (isDestroyed || isFinishing) return@finishStartup
                            render()
                            // The bottom screen shows Home's game now rather than at its next update.
                            DualScreenCoordinator.refreshMedia()
                            // The look is known only now, so the snow can start (onResume came before the theme was read).
                            if (!showingCompanion && resumedNow) HolidaySnow.update(this, resumed = true)
                            // Setup offers the home screen itself; otherwise Android's own "use Retro Cove as home" choice
                            // is offered once.
                            if (!firstSetup) window.decorView.postDelayed({ if (!isDestroyed && !showingCompanion) HomeRole.askOnce(this) }, 1200L)
                            android.util.Log.i("OrbitStartup","Library ready in ${android.os.SystemClock.elapsedRealtime()-startupBegan} ms; startupScan=$scannedOnStartup")
                            FrontendRefreshRate.apply(this)
                            warmTabViews()
                            intent.takeIf { it.hasExtra("navigationTab") }?.let { navigateTab(it.getIntExtra("navigationTab", 0)); it.removeExtra("navigationTab") }
                            DualScreenCoordinator.libraryReady()
                            if (refreshSavedLibrary && !skipStartup.get()) libraryScanner().start()
                            if(!scannedOnStartup)libraryRefreshWorker.execute { runCatching { prepareLaunchProfiles() } }
                            // The opening fades away to Home, now built under it.
                            opening?.let { shown -> window.decorView.post { endOpening(shown) } }
                        }
                        if (firstSetup && welcomeSetup?.isShowing == true) finishStartup()
                        else if (firstSetup) {
                            showWelcomeSetup(arrivingFrom = shownLogoRect())
                            window.decorView.postDelayed({ finishStartup() }, 2800L)
                        } else finishStartup()
                    } }
                }.onFailure {
                    // The welcome that played the opening cannot go on without the library, so the error shows instead.
                    welcomeSetup?.dismiss(); welcomeSetup = null
                    opening?.let(::endOpening)
                    updateSystemsMusic()
                    showDataError(it)
                }
            }
        }
    }

    private val HOME_WARM_MS = 1200L
    /**
     * Before Home first shows in the glow look, reads the pictures it opens on (the first recent game's fan art and
     * logo, and the covers in view), then calls [ready]; at most [HOME_WARM_MS] later if any is slow.
     */
    private fun warmHome(ready: () -> Unit) {
        val theme = OrbitThemes.current()
        val recent = if (DeckStyle.glow(theme) && activeTab == 0 && !library) homeRecent() else emptyList()
        if (recent.isEmpty()) { ready(); return }
        val wanted = listOf(Triple(recent[0], "fanart", "screenshot"), Triple(recent[0], "marquee", null)) +
            recent.take(6).map { Triple(it, "cover", "3dbox") }
        var waiting = wanted.size + 1
        var done = false
        val handler = android.os.Handler(mainLooper)
        fun finish() { if (!done) { done = true; handler.removeCallbacksAndMessages(null); ready() } }
        handler.postDelayed(::finish, HOME_WARM_MS)
        // The bottom screen loads the same game's fan art and video meanwhile, so it shows with Home.
        (recent.getOrNull(homeCursor) ?: recent[0]).let { (spec, game) ->
            DualScreenCoordinator.prepareGameArtwork(this, spec, game) { runOnUiThread { waiting--; if (waiting <= 0 && !isDestroyed) finish() } }
        }
        for ((entry, media, fallback) in wanted) {
            gameLogos.artwork(entry.first, entry.second, media, fallback, Any()) {
                runOnUiThread { waiting--; if (waiting <= 0 && !isDestroyed) finish() }
            }
        }
    }
    private fun prepareLaunchProfiles() {
        val began=android.os.SystemClock.elapsedRealtime()
        val profiles=EmulatorProfileRepository(this)
        val playStation=systems.first { it.id=="psx" }
        if(profiles.selected(playStation)==null)profiles.forSystem(playStation).firstOrNull {
            it.component.packageName=="com.github.stenzek.duckstation" && it.stringExtras["bootPath"] in listOf("{file.uri}","{romUri}") && it.installed(this)
        }?.let { runCatching { profiles.select(playStation,it) } }
        android.util.Log.i("OrbitStartup","Emulator profiles ready in ${android.os.SystemClock.elapsedRealtime()-began} ms")
    }
    private fun publishScannedSystem(spec:SystemSpec,report:RomScanResult) {
        // Converted games have taken over their old files' artwork, and what was kept with it.
        val artMoved = !showingCompanion && ConvertedGames.takeMoved(spec.id)
        if (artMoved) scrapedMediaChanged()
        val scannedPage = page(spec, report)
        val previous = pages[spec.id]
        if (showingCompanion || (previous == scannedPage && !artMoved)) return
        pages = pages + (spec.id to scannedPage)
        populated = if (scannedPage.games.isEmpty()) populated - spec else systems.filter { it == spec || it in populated }
        val countChanged = (previous?.games?.size ?: 0) != scannedPage.games.size
        if (countChanged) {
            tabViews.remove(0)?.let { screenHost?.removeView(it) };tabFocus.remove(0)
        }
        if (spec == system) {
            // The selection stays on its game, wherever the new list puts it.
            val chosen = games.getOrNull(gameCursor)?.uri
            games = scannedPage.games
            if (library && !allGames && chosen != null) {
                val now = games.indexOfFirst { it.uri == chosen }
                if (now < 0) deckPageOpen = false
                gameCursor = if (now >= 0) now else gameCursor.coerceIn(0, (games.size - 1).coerceAtLeast(0))
            }
            error = scannedPage.errors.takeIf { it.isNotEmpty() }
                ?.let { "${games.size} games · ${it.size} folder errors. Check ROM folders & scanner." }
            tabViews.remove(6)?.let { screenHost?.removeView(it) };tabFocus.remove(6)
        }
        // While the logo waits for setup's scan, the library is drawn once, full, when the scan is done.
        if (ready && activeTab == 0 && (if (library) spec == system else countChanged)) render()
    }
    /** When each system's folders were last read again for its open list. */
    private val listsChecked = mutableMapOf<String, Long>()
    /**
     * Reads the open list's folders again behind it, so games added, converted or deleted since Retro Cove started
     * show. As the Home app it can run for days, and the whole library is only scanned as it starts.
     */
    private fun checkOpenList() {
        if (!ready || showingCompanion || !library || allGames || activeTab != 0) return
        val spec = system
        // Moving quickly through the systems reads none of them until it stops on one.
        window.decorView.postDelayed({
            val now = android.os.SystemClock.elapsedRealtime()
            if (isDestroyed || !library || allGames || activeTab != 0 || system != spec || pages[spec.id] == null ||
                scanning || libraryScanner().busy || listsChecked[spec.id]?.let { now - it < 30_000L } == true) return@postDelayed
            listsChecked[spec.id] = now
            libraryRefreshWorker.execute {
                if (RecompGames.isRecomp(spec) || repository.folders(spec).isEmpty()) return@execute
                runCatching { repository.scanReport(spec, { isDestroyed }) }
                    .onSuccess { report -> runOnUiThread { if (!isDestroyed) publishScannedSystem(spec, report) } }
                    .onFailure { android.util.Log.w("OrbitLibrary", "Could not read ${spec.title} again", it) }
            }
        }, 700L)
    }
    private fun libraryScanner(): RomLibraryScan =
        romLibraryScan ?: RomLibraryScan(this, repository, worker, ::publishScannedSystem)
            .also { romLibraryScan = it }

    /**
     * Only the logo on the cove's night sky (as in setup, whatever look is chosen), while the library loads or scans.
     * With [switchOn] the logo switches on like an old TV to the startup chime. B still skips a scan (see onKeyDown).
     */
    private fun logoScreen(switchOn: Boolean = false, showLogo: Boolean = true): View = FrameLayout(this).apply {
        tag = LOGO_SCREEN
        addView(CoveSkyView(this@MainActivity, moveFor = if (switchOn) introLength else 0L), FrameLayout.LayoutParams(-1, -1))
        if (!showLogo) { shownLogo = null; return@apply }
        val logo = CoveLogoView(this@MainActivity)
        addView(logo, FrameLayout.LayoutParams(dp(140), dp(140), Gravity.CENTER))
        shownLogo = logo
        if (switchOn) {
            introEndsAt = android.os.SystemClock.uptimeMillis() + introLength
            logo.powerOn(introLength)
            StartupChime.play(this@MainActivity)
        }
    }

    private val introLength = 1300L
    /** The full opening over the screen, while it shows (see [playOpening]). */
    private var opening: CoveOpening? = null

    /**
     * Plays the full opening over everything, to the chime: the TV switching on, then rising as "Retro Cove" writes
     * itself in. With [endWhenDone] it fades away to the screen under it once it has played; otherwise it stays until
     * [endOpening].
     */
    private fun playOpening(endWhenDone: Boolean) {
        val decor = window.decorView as? ViewGroup ?: return
        opening?.let { decor.removeView(it) }
        val shown = CoveOpening(this)
        opening = shown
        // Game videos wait on both screens until the opening goes, so Home shows its fan art first and the video
        // follows after its usual delay rather than starting unseen behind the opening.
        GameVideoGate.hold(OPENING_VIDEO_HOLD_MS)
        decor.addView(shown, ViewGroup.LayoutParams(-1, -1))
        shown.play { if (endWhenDone) endOpening(shown) }
        StartupChime.play(this)
    }

    private fun endOpening(shown: CoveOpening) {
        // Home shows as the opening fades: only now does the second screen show its game's fan art, and the video
        // follows after its usual delay, counted from here.
        GameVideoGate.release()
        if (opening === shown) opening = null
        DualScreenCoordinator.refreshMedia()
        shown.leave()
    }
    /** At most this long, in case the library is slow to read; the opening normally lets videos go sooner. */
    private val OPENING_VIDEO_HOLD_MS = 60_000L

    /** How long the welcome takes to rise in after the opening, so the library is built behind it once it has. */
    private val WELCOME_ARRIVAL = 2600L
    private val LOGO_SCREEN = "logoScreen"
    /** The logo on the logo screen showing, which the welcome takes over from. */
    private var shownLogo: CoveLogoView? = null

    /** Where the logo screen's logo is on screen, while it shows. */
    private fun shownLogoRect(): android.graphics.Rect? = shownLogo?.takeIf { it.isAttachedToWindow && it.width > 0 }?.let { logo ->
        val at = IntArray(2); logo.getLocationOnScreen(at)
        android.graphics.Rect(at[0], at[1], at[0] + logo.width, at[1] + logo.height)
    }
    /** When the opening logo's switch-on ends: the library waits for it, so it is never cut off part way. */
    private var introEndsAt = 0L

    /** Runs [block] once the opening logo has finished switching on. */
    private fun afterIntro(block: () -> Unit) {
        val wait = introEndsAt - android.os.SystemClock.uptimeMillis()
        if (wait <= 0) block() else window.decorView.postDelayed({ if (!isDestroyed && !isFinishing) block() }, wait)
    }

    /**
     * The first scan of a new library, straight after setup: the logo shows until every games folder is read, then
     * the library opens full rather than filling in system by system. B stops it and opens what was found so far.
     */
    private fun scanBehindLogo() {
        skipStartup.set(false); ready = false
        present(logoScreen())
        worker.execute {
            val reports = mutableMapOf<SystemSpec, RomScanResult>()
            runCatching { StartupScanner.scan(repository, { skipStartup.get() || isDestroyed }, { spec, report -> reports[spec] = report }) { _, _, _ -> } }
            val available = runCatching { repository.populatedSystems(reports) }.getOrDefault(emptyList())
            val loaded = available.associate { spec -> spec.id to page(spec, reports[spec] ?: repository.cached(spec) ?: RomScanResult(emptyList(), emptyList())) }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                populated = available; pages = loaded
                available.firstOrNull()?.let { first ->
                    selected = systems.indexOf(first); focusedSystemIndex = selected
                    games = loaded[first.id]?.games.orEmpty()
                }
                tabViews.values.forEach { screenHost?.removeView(it) }; tabViews.clear(); tabFocus.clear()
                ready = true; render()
                DualScreenCoordinator.libraryReady()
            }
        }
    }

    /** True while the logo shows for the scan setup started; B opens the library before it finishes. */
    private var waitingForSetupScan = false

    private fun waitForSetupScan() {
        val scanner = libraryScanner()
        waitingForSetupScan = true; ready = false
        present(logoScreen())
        scanner.onUpdate = { if (!scanner.busy) openAfterSetupScan() }
    }

    private fun openAfterSetupScan() {
        if (!waitingForSetupScan || isDestroyed || isFinishing) return
        waitingForSetupScan = false
        libraryScanner().onUpdate = null
        tabViews.values.forEach { screenHost?.removeView(it) }; tabViews.clear(); tabFocus.clear()
        ready = true; render()
        DualScreenCoordinator.libraryReady()
    }

    /** The welcome and setup screens, over the library: on first start, and from Settings → System. */
    private fun showWelcomeSetup(arrivingFrom: android.graphics.Rect? = null, intro: Long = 0L) {
        if (isDestroyed || isFinishing || welcomeSetup?.isShowing == true) return
        welcomeSetup = WelcomeSetup(this, object : WelcomeSetup.Host {
            override fun pickGamesFolder(result: (Uri?) -> Unit) = pickRomFolder(result)
            override fun pickFolder(initial: Uri?, result: (Intent?) -> Unit) {
                setupFolderResult = result
                runCatching {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                        .apply { initial?.let { putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, it) } }
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),
                        113, popupLaunchOptions())
                }.onFailure { setupFolderResult = null; showDataError(it) }
            }
            override fun scanner() = libraryScanner()
            override fun addGamesFolder(uri: Uri) = repository.addCollectionRoot(uri)
            override fun removeGamesFolder(tree: Uri) {
                fun inTree(uri: Uri) = runCatching {
                    uri.authority == tree.authority &&
                        android.provider.DocumentsContract.getTreeDocumentId(uri) == android.provider.DocumentsContract.getTreeDocumentId(tree)
                }.getOrDefault(false)
                repository.collectionRoots().filter(::inTree).forEach(repository::removeCollectionRoot)
                systems.forEach { spec -> repository.folders(spec).filter(::inTree).forEach { repository.removeFolder(spec, it) } }
            }
            override fun gamesFolders() = repository.collectionRoots() + systems.flatMap { repository.folders(it) }
            override fun gamesFound() = pages.values.sumOf { it.games.size } to populated.size
            override fun themeChosen() = themeApplied()
            override fun dataFolderChanged() {
                worker.execute {
                    runCatching { OrbitThemes.refresh(this@MainActivity) }
                    runOnUiThread { if (!isDestroyed) { themeApplied(); scan() } }
                }
            }
            override fun importArtwork() {
                runCatching {
                    startActivityForResult(Intent(this@MainActivity, MediaTransferActivity::class.java)
                        .putStringArrayListExtra("populatedSystems", ArrayList(populated.map { it.id })), 106)
                }.onFailure(::showDataError)
            }
            override fun finished(completed: Boolean) {
                welcomeSetup = null
                // Finishing setup opens Retro Cove as every start does, with the full opening; closing it part way does not.
                if (completed) playOpening(endWhenDone = true)
                // Setup no longer holds back the second screen's game and video.
                DualScreenCoordinator.refreshMedia()
                when {
                    // Setup started the scan when the games folder was chosen: the logo shows until it is done.
                    libraryScanner().busy -> waitForSetupScan()
                    // Folders from a setup Retro Cove closed part way through, never scanned.
                    populated.isEmpty() && gamesFolders().isNotEmpty() -> scanBehindLogo()
                    else -> render()
                }
            }
        }, intro).also {
            // Run again from Settings, the library is already read, so setup can go on at once.
            if (ready) it.libraryLoaded()
            it.show(arrivingFrom)
        }
    }
    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putBoolean("companionRole",showingCompanion); out.putBoolean("startupFinished", startupFinished); out.putInt("system", selected); out.putBoolean("library", library); out.putString("picking", pickingSystem?.id) }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!ready && intent.getIntExtra("navigationTab", 0) != 0) {
            musicDuringStartup = false
            updateSystemsMusic()
        }
        val startLibrary=intent.getBooleanExtra("startLibrary",false)
        intent.removeExtra("startLibrary")
        val reopenLibrary=showingCompanion && this !is CompanionActivity && !intent.getBooleanExtra("companionRole",false) &&
            !DualScreenCoordinator.hasLibraryHost() && !DualScreenCoordinator.startLibraryOnBottom(this)
        if(showingCompanion && (startLibrary || reopenLibrary)) {
            companionPanel?.destroy();companionPanel=null
            showingCompanion=false;ready=false
            window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            DualScreenCoordinator.attach(this)
            startLibrary(null)
            return
        }
        DualScreenCoordinator.attach(this)
        if(showingCompanion) { DualScreenCoordinator.restoreHostFocus();return }
        if (ready && intent.hasExtra("navigationTab")) {
            navigateTab(intent.getIntExtra("navigationTab", 0)); intent.removeExtra("navigationTab")
        }
    }
    override fun onStart() {
        super.onStart()
        musicVisible = true
        updateSystemsMusic()
        companionPanel?.start()
        DualScreenCoordinator.attach(this)
    }
    /** Whether Orbit is in front, between onResume and onPause. */
    private var resumedNow = false
    override fun onResume() {
        super.onResume()
        resumedNow = true
        gameLogos.active = true
        welcomeSetup?.resumed()
        if (!showingCompanion) prepareShelves()
        FrontendNavigationBar.apply(this)
        if (windowManager.defaultDisplay.displayId != android.view.Display.DEFAULT_DISPLAY) ThorAudioFocus.bottomScreenResumed()
        if(ready || showingCompanion)FrontendRefreshRate.apply(this)
        if(showingCompanion) {
            DualScreenCoordinator.companionResumed(this)
            return
        }
        finishPlaySession()
        updateSystemsMusic()
        HolidaySnow.update(this, resumed = true)
        refreshLibraryDock()
        watchRecomps()
        refreshRecomps()
        checkOpenList()
        if(ready && activeTab==1)appsPanel?.resume()
        if(ready && library && activeTab==0) {
            artworkPanel?.show(system,games.getOrNull(gameCursor),true)
            importedScene?.showGame(games.getOrNull(gameCursor),true)
        }
    }
    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        // A game on the other screen leaves Orbit resumed; coming back to the front is the return from it.
        if (isTopResumedActivity && !showingCompanion) finishPlaySession()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            FrontendNavigationBar.apply(this)
            // Recents can cover a still-resumed Home activity. Reassert the
            // frontend rate when its window returns, on either display.
            if(ready || showingCompanion)FrontendRefreshRate.apply(this)
            // Settings may have changed what the open list, or Home's cards, hold.
            if (ready && !showingCompanion) { if (systemQuickMenu == null) refreshGameList(); glowHome?.invalidate() }
            if (!showingCompanion) updateSystemsMusic()
            if (windowManager.defaultDisplay.displayId == android.view.Display.DEFAULT_DISPLAY) ThorAudioFocus.topScreenFocused()
        }
    }
    override fun onPause() {
        resumedNow = false
        gameLogos.active = false
        pendingSplitSystemOpen=null;cancelSwapKey();artworkPanel?.pause();importedScene?.pause()
        if(!showingCompanion)DualScreenCoordinator.finishCompanionVideo()
        // The snow stops while a game is played, and picks up again on the way back.
        if(!showingCompanion)HolidaySnow.update(this, resumed = false)
        super.onPause()
    }
    override fun onStop() {
        musicVisible = false
        updateSystemsMusic()
        companionPanel?.stop()
        DualScreenCoordinator.detach(this)
        super.onStop()
    }
    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); gameLogos.trim(level); NeoAssetsStore.trim(level) }
    /** Tells Retro Cove when an app is installed or removed, so a recomp joins or leaves the library at once. */
    private val packageChanges = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { refreshRecomps() }
    }
    private var watchingPackages = false
    private fun watchRecomps() {
        if (watchingPackages) return
        val filter = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED); addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        watchingPackages = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(packageChanges, filter, Context.RECEIVER_NOT_EXPORTED)
            else registerReceiver(packageChanges, filter)
        }.isSuccess
    }
    /** Reads the installed recomps again and updates the Recomps tab: one installed joins it, one removed leaves it. */
    private fun refreshRecomps() {
        if (!ready || showingCompanion) return
        val spec = systems.firstOrNull(RecompGames::isRecomp) ?: return
        val context = applicationContext
        runCatching { worker.execute {
            val report = runCatching { RecompGames.scan(context, fresh = true) }.getOrNull() ?: return@execute
            runOnUiThread { if (!isDestroyed && ready && !showingCompanion) publishScannedSystem(spec, report) }
            val games = page(spec, report).games
            runCatching { recompArtworkWorker.execute {
                val saved = RecompGames.fetchMissingArtwork(context, spec, games)
                if (saved.isNotEmpty()) runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    GameArtworkPanel.clearMediaCache();EsDeScene.clearMediaCache();gameLogos.forget(saved)
                    discardPreparedArtwork()
                    DualScreenCoordinator.refreshMedia(true)
                    // Home or the Recomps list redrawn, so the new covers replace the app icons in view.
                    if (ready && !showingCompanion && activeTab == 0 && (!library || spec == system)) render()
                }
            } }
        } }
    }
    override fun onDestroy() { if (watchingPackages) runCatching { unregisterReceiver(packageChanges) }; watchingPackages = false
        welcomeSetup?.dismiss();welcomeSetup=null;HolidaySnow.remove(this);systemArtworkSelection.clear();remoteSettingsDialog?.dismiss();systemsMusic.destroy();mediaTransferPanel?.destroy();scraperSettingsPanel?.destroy();themeBackdrop?.destroy();gamePreloader?.destroy();importedSystems?.destroy();importedScene?.destroy();gameLogos.destroy();companionPanel?.destroy();if(showingCompanion)DualScreenCoordinator.panelDestroyed(this);colorfulSystems?.destroy(); artworkPanel?.destroy(); discardPreparedArtwork(); appsPanel?.destroy(); skipStartup.set(true); generation++; libraryRefreshWorker.shutdownNow();recompArtworkWorker.shutdownNow();worker.shutdownNow();retroAchievementsWorker.shutdownNow(); super.onDestroy() }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    /** Gives text drawn in one of the old colours the new one in its place (keyed by colour, alpha kept). */
    private fun recolourText(view: View, colours: Map<Int, Int>) {
        val byColour = colours.entries.associate { (from, to) -> (from and 0xFFFFFF) to (to and 0xFFFFFF) }
        fun walk(v: View) {
            if (v is TextView) {
                val colour = v.currentTextColor
                byColour[colour and 0xFFFFFF]?.let { v.setTextColor((colour and 0xFF000000.toInt()) or it) }
            }
            (v as? ViewGroup)?.let { group -> for (i in 0 until group.childCount) walk(group.getChildAt(i)) }
        }
        walk(view)
    }
    private fun text(value: String, size: Float, color: Int = GlowStyle.ink()) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color); setPadding(0, dp(5), 0, dp(5))
    }
    private fun surface(color: Int, stroke: Int = Color.TRANSPARENT) = GradientDrawable().apply { setColor(color); cornerRadius = dp(18).toFloat(); setStroke(dp(1), stroke) }
    /** A menu button: outlined, or filled when focused in the console look. */
    private fun buttonSurface(focused: Boolean) = if (OrbitPalette.glass)
        GradientDrawable().apply { OrbitPalette.glassRow(this, focused, resources.displayMetrics.density) }
        else if (OrbitPalette.filledRows)
        GradientDrawable().apply { setColor(if (focused) OrbitPalette.rowFill else OrbitPalette.row); cornerRadius = dp(3).toFloat() }
        else surface(Color.TRANSPARENT, if (focused) blue else OrbitPalette.outline)
    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        defaultFocusHighlightEnabled = false
        backgroundTintList = null
        text = label; isAllCaps = false; setTextColor(GlowStyle.ink()); textSize = 14f
        background = buttonSurface(false); setPadding(dp(16), dp(8), dp(16), dp(8))
        setOnFocusChangeListener { v, focus -> v.background = buttonSurface(focus) }
        setOnClickListener { action() }
    }
    private fun LinearLayout.addButton(label: String, action: () -> Unit) { addView(button(label, action), LinearLayout.LayoutParams(-2, dp(52)).apply { setMargins(0, 0, dp(10), 0) }) }
    private fun render() {
        if (activeTab == 1) {
            val panel = appsPanel ?: AppsPanel(this, ::navigateTab, ::returnToPreviousPage,showNavigation=false).also { appsPanel = it }
            present(panel.view)
            panel.resume()
            return
        }
        if (activeTab == 3) { renderThemesPage();return }
        if (activeTab == 2 || activeTab==4) { renderSettingsPage(); return }
        nativeSystems=null
        homeView=null
        glowHome=null
        deckLibrary=null
        gameInfoLine=null
        if(!library)preloadKey=null
        importedScene?.destroy();importedScene=null
        importedSystems?.destroy();importedSystems=null
        artworkPanel?.destroy(); artworkPanel = null
        gameMediaRoot=null;gameMediaSurface=null
        gameList = null
        val nativeTheme=OrbitThemes.current()
        val screen=OrbitThemeArtwork.screen(this)
        val splitDisplays=nativeTheme.libraryScreen=="bottom" && (screen=="bottom" || DualScreenManager(this).displays().any {
            it.displayId!=android.view.Display.DEFAULT_DISPLAY && it.state!=android.view.Display.STATE_OFF
        })
        useSplitGameGrid = splitDisplays
        val visibleSystems = browsingSystems
        val focusedPosition = visibleSystems.indexOf(focusedBrowseSystem).coerceAtLeast(0)
        val gameView = gameAppearance()
        if (library && !scanning && games.isNotEmpty() && DeckStyle.active(nativeTheme)) {
            renderDeckLibrary(nativeTheme)
            return
        }
        if (library && !scanning && games.isNotEmpty() && gameView != GameAppearance.THEME_DEFAULT) {
            renderGameWheel(nativeTheme, gameView, splitDisplays)
            return
        }
        val appearance = systemsAppearance()
        if (!library && appearance == SystemsAppearance.HOME && populated.isNotEmpty() && !scanning) {
            renderHome(nativeTheme)
            return
        }
        val useTileGrid = if (library) splitDisplays else when (appearance) {
            SystemsAppearance.THEME_DEFAULT -> splitDisplays
            SystemsAppearance.HORIZONTAL_VIEW, SystemsAppearance.VERTICAL_SCROLL -> false
            SystemsAppearance.VERTICAL_GRID, SystemsAppearance.HORIZONTAL_SCROLL -> true
            SystemsAppearance.HOME -> false
        }
        if(useTileGrid && !scanning && populated.isNotEmpty() && (!library || games.isNotEmpty())) {
            renderSplitLibrary(nativeTheme)
            return
        }
        val showSystemHero=screen!="bottom"
        val verticalScroll = appearance == SystemsAppearance.VERTICAL_SCROLL
        val useArtworkCarousel = verticalScroll || appearance == SystemsAppearance.HORIZONTAL_VIEW || nativeTheme.systemLayout == "artwork" ||
            OrbitThemeArtwork.image(this, nativeTheme, "hero", target = screen) != null
        if(useArtworkCarousel && !library && populated.isNotEmpty() && !scanning) {
            // Placeholder tiles sit among the systems in the wheel and the horizontal row.
            val withTiles = SystemOrder.apply(SystemTiles.merge(visibleSystems), SystemSpec::id)
            val tilePosition = focusedSystemTile?.let { tile -> withTiles.indexOfFirst { it.id == tile.id } }?.takeIf { it >= 0 }
            val scene=OrbitSystemsView(this,withTiles,tilePosition ?: withTiles.indexOf(visibleSystems.getOrNull(focusedPosition)).coerceAtLeast(0),
                { pages[it.id]?.games?.size ?: 0 },::focusSystem,::openBrowseSystem,
                showHero=showSystemHero, verticalScroll=verticalScroll, artworkSelection = { artworkBrowseSystem },
                bottomStrip = appearance == SystemsAppearance.HORIZONTAL_VIEW,
                reordered = { order -> runCatching { SystemOrder.save(this, order.map { it.id }) }.onFailure(::showDataError) })
            root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setBackgroundColor(nativeTheme.background);addView(scene,LinearLayout.LayoutParams(-1,-1)) }
            nativeSystems=scene;present(root);tabFocus[0]=scene
            scene.post { if(activeTab==0 && !library)scene.requestFocus() }
            return
        }
        val externalTheme=ImportedThemes.active(this)
        if(externalTheme!=null && !library && populated.isNotEmpty() && !scanning) {
            val scene=ImportedSystemsView(this,externalTheme,visibleSystems,focusedPosition,
                { pages[it.id]?.games?.size ?: 0 },{ focusedSystemIndex=systems.indexOf(it);preloadFirstGame(it);refreshThemeBackdrop();systemArtworkSelection.select(it, false);DualScreenCoordinator.refreshMedia() },::openBrowseSystem)
            root=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL
                addView(scene,LinearLayout.LayoutParams(-1,-1))
            }
            importedSystems=scene;present(root);tabFocus[0]=scene
            scene.post { if(activeTab==0 && !library)scene.requestFocus() }
            return
        }
        val colorful = externalTheme==null && EsDeTheme.enabled(this)
        if (colorful && !library && populated.isNotEmpty() && !scanning) {
            colorfulSystems?.destroy()
            root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(OrbitPalette.window) }
            val view = ColorfulSystemsView(this,visibleSystems,focusedPosition,
                { pages[it.id]?.games?.size ?: 0 }, { focusedSystemIndex=systems.indexOf(it);systemArtworkSelection.select(it, false);DualScreenCoordinator.refreshMedia() }, ::openBrowseSystem)
            colorfulSystems=view
            root.addView(view,LinearLayout.LayoutParams(-1,0,1f));present(root)
            tabFocus[0]=view;view.post { if(activeTab==0 && !library)view.requestFocus() }
            return
        }
        val colorfulModel = if (colorful && library) EsDeTheme.model(this,system.id) else null
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(if (library) 16 else 28), dp(12), dp(if (library) 16 else 28), dp(12)); setBackgroundColor(nativeTheme.background) }
        if(externalTheme!=null) { root.setPadding(0,0,0,0);root.setBackgroundColor(Color.TRANSPARENT) }
        if (colorfulModel != null) {
            root.setPadding(0,0,0,0)
            root.setBackgroundColor(colorfulModel.color("gamelist","background","color",colorfulModel.variable("systemColor","326BB1")))
        }
        if(library && externalTheme==null && colorfulModel==null) {
            root.setBackgroundColor(Color.TRANSPARENT)
            gameMediaRoot=root;gameMediaSurface=GameMediaSurface(this,root)
        }
        if(externalTheme==null || !library || populated.isEmpty() || scanning)present(root)
        if (library && colorfulModel == null && externalTheme==null) root.addView(text(system.title, 22f, blue).apply { typeface = Typeface.DEFAULT_BOLD })
        val scroll = ScrollView(this).apply { defaultFocusHighlightEnabled = false }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(body); root.addView(scroll, LinearLayout.LayoutParams(-1, if (library) -2 else 0, if (library) 0f else 1f))
        UserDataStore.accessError?.let { body.addView(text(it, 13f, Color.rgb(255, 185, 110))) }
        startupNotice?.let { body.addView(text(it, 13f, Color.rgb(255, 185, 110))) }
        if (!library) body.addView(text("COLLECTION  /  CHOOSE A SYSTEM", 12f, muted))
        if (populated.isEmpty()) {
            body.addView(text(if (scanning) "Loading your collection…" else "No games found. Add your ROM folders and scan from ROM library.", 20f, muted))
            body.addView(button("Settings") { openDrawerSection("Library") })
            return
        }
        if (!library) {
            val rail = SystemCarousel(this)
            val cards = LinearLayout(this)
            val focused = visibleSystems[focusedPosition]
            visibleSystems.forEach { spec ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; isFocusable = true; isFocusableInTouchMode = true; isClickable = true
                    defaultFocusHighlightEnabled = false
                    setPadding(dp(16), dp(12), dp(16), dp(12))
                    background = surface(nativeTheme.surface, OrbitPalette.outline)
                    val artworkScreen=OrbitThemeArtwork.artworkScreen(this@MainActivity)
                    val showCardArt=if(showSystemHero)OrbitThemeArtwork.hasSystemHero(nativeTheme,spec.id,artworkScreen) ||
                        nativeTheme.systemImages[spec.id]?.containsKey(artworkScreen)==true
                    else nativeTheme.showSystemArtwork(spec.id,artworkScreen)
                    if(showCardArt) {
                        val console=ImageView(this@MainActivity).apply {
                            scaleType=ImageView.ScaleType.FIT_CENTER;contentDescription=spec.title
                            setImageDrawable(OrbitSystemArtwork.drawable(spec,nativeTheme,this@MainActivity,showHero=false))
                        }
                        addView(console,LinearLayout.LayoutParams(-1,0,1f))
                        OrbitThemeArtwork.requestSystemImage(this@MainActivity,nativeTheme,spec) { console.invalidate() }
                        OrbitConsoleImages.request(this@MainActivity,spec) { console.invalidate() }
                    }
                    val titleLabel = text(spec.title, 15f)
                    if (spec == retroAchievementsSystem) {
                        titleLabel.gravity = Gravity.CENTER
                        titleLabel.setCompoundDrawablesWithIntrinsicBounds(0, android.R.drawable.btn_star_big_on, 0, 0)
                    }
                    val logo = ImageView(this@MainActivity).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        visibility = View.GONE
                    }
                    addView(titleLabel)
                    addView(logo, LinearLayout.LayoutParams(-1, dp(30)))
                    fun bindLogo() {
                        val bitmap = OrbitThemeArtwork.systemLogo(nativeTheme, spec)
                        logo.setImageBitmap(bitmap)
                        logo.visibility = if (bitmap == null) View.GONE else View.VISIBLE
                        titleLabel.visibility = if (bitmap == null) View.VISIBLE else View.GONE
                        contentDescription = spec.title
                    }
                    bindLogo()
                    OrbitThemeArtwork.requestSystemLogo(this@MainActivity, nativeTheme, spec, ::bindLogo)
                    setOnFocusChangeListener { v, focused ->
                        if (focused) { tabFocus[0] = v; rail.reveal(v);focusSystem(spec) }
                        v.background = surface(nativeTheme.surface, if (focused) blue else OrbitPalette.outline)
                    }
                    setOnClickListener { carouselPosition = rail.scrollX; openBrowseSystem(spec) }
                }
                cards.addView(card, LinearLayout.LayoutParams(dp(190), dp(164)).apply { setMargins(0, dp(10), dp(12), dp(12)) })
                if (spec == focused) tabFocus[0] = card
            }
            rail.addView(cards); body.addView(rail)
            rail.restore(carouselPosition) {
                if (startMenu?.isShowing != true) cards.getChildAt(focusedPosition)?.requestFocus()
            }
        }
        if (library && (scanning || error != null)) {
            body.addView(text(if(scanning) "Scanning your folder…" else error!!, 12f, muted))
        }
        if (library && !scanning) {
            if (games.isEmpty() && error == null) body.addView(text("No games yet. Add a folder containing ${system.extensions.joinToString { ".$it" }} files.", 14f, muted))
            val entries = games
            gameCursor = 0
            val list = ListView(this).apply {
                defaultFocusHighlightEnabled = false
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                isFocusableInTouchMode = true
                isSmoothScrollbarEnabled = false
                setSelector(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                if(colorfulModel!=null) { divider=null;dividerHeight=0 }
                adapter = object : ArrayAdapter<Game>(this@MainActivity, android.R.layout.simple_list_item_1, entries) {
                    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                        val row=convertView as? FrameLayout ?: FrameLayout(this@MainActivity).apply {
                            addView(TextView(this@MainActivity),FrameLayout.LayoutParams(-1,-1))
                        }
                        val logoMode=UserDataStore.int(this@MainActivity,"nativeListLogos",0)==1
                        val label=(row.getChildAt(0) as TextView).apply {
                            textSize = UserDataStore.int(this@MainActivity, "gameListTextSize", 16).toFloat(); setTextColor(nativeTheme.text); gravity = Gravity.CENTER_VERTICAL
                            isSingleLine=true;ellipsize=android.text.TextUtils.TruncateAt.END
                            setPadding(dp(18), dp(8), dp(18), dp(8)); minHeight = dp(54)
                            text = entries[position].title
                            if(colorfulModel!=null) {
                                isSingleLine=true;ellipsize=android.text.TextUtils.TruncateAt.END
                                typeface=EsDeTheme.font(this@MainActivity,colorfulModel.property("gamelist","gamelist-textlist","fontPath","_inc/fonts/Gilroy-Regular.ttf"))
                                setTextColor(colorfulModel.color("gamelist","gamelist-textlist",if(position==gameCursor) "selectedColor" else "primaryColor"))
                                val themeFontSize=resources.displayMetrics.heightPixels*(colorfulModel.property("gamelist","gamelist-textlist","fontSize").toFloatOrNull() ?: 0.0407f)
                                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,themeFontSize)
                                minHeight=(themeFontSize*1.69f).toInt()
                                setPadding(dp(8),dp(3),dp(8),dp(3))
                            } else if(externalTheme!=null) {
                                val props=importedScene?.textListProperties().orEmpty()
                                setTextColor(EsDeTheme.parseColor(props[if(position==gameCursor) "selectedColor" else "primaryColor"] ?: props["textColor"] ?: "ffffff"))
                                val pixels=resources.displayMetrics.heightPixels*(props["fontSize"]?.toFloatOrNull() ?: 0.035f)
                                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,pixels);minHeight=(pixels*1.7f).toInt()
                                isSingleLine=true;ellipsize=android.text.TextUtils.TruncateAt.END
                            }
                        }
                        val importedProps=importedScene?.textListProperties().orEmpty()
                        val importedImage=importedProps["imageType"]?.split(Regex("[,\\s]+"))?.firstOrNull()?.takeIf { it!="none" }
                        val imageHeight=importedProps["itemSize"]?.split(Regex("\\s+"))?.getOrNull(1)?.toFloatOrNull()
                        row.layoutParams=AbsListView.LayoutParams(-1,if(externalTheme!=null && importedImage!=null)
                            ((imageHeight ?: 0.18f)*resources.displayMetrics.heightPixels).toInt().coerceAtLeast(dp(60))
                            else if(logoMode)dp(84) else label.minHeight)
                        gameLogos.bind(row,label,system,entries[position],logoMode || importedImage!=null,importedImage ?: "marquee")
                        row.background=if(position==gameCursor)GradientDrawable().apply {
                                setColor(Color.TRANSPARENT)
                                setStroke(dp(2),blue)
                                cornerRadius=dp(3).toFloat()
                            } else android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
                        return row
                    }
                }
                setOnItemClickListener { _, _, position, _ -> moveGameCursor(position);chooseEmulator(entries[position]) }
            }
            list.tag="orbit-game-list"
            gameList = list
            list.setOnKeyListener { _, key, event ->
                if (key == KeyEvent.KEYCODE_DPAD_DOWN || key == KeyEvent.KEYCODE_DPAD_UP) {
                    if (key == KeyEvent.KEYCODE_DPAD_UP && gameCursor == 0) false
                    else {
                        if (event.action == KeyEvent.ACTION_DOWN) moveGameCursor(gameCursor + if (key == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1)
                        true
                    }
                } else false
            }
            if(externalTheme!=null) {
                val scene=EsDeScene(this,externalTheme,"gamelist",list,backgroundLayer=false)
                val preparedRoot=root
                scene.onReady={ if(!isDestroyed && activeTab==0 && library && root === preparedRoot)present(preparedRoot) }
                importedScene=scene
                root.addView(scene,LinearLayout.LayoutParams(-1,0,1f))
                scene.initialise(system,entries.size,entries.firstOrNull())
            } else {
            val artwork = (preparedArtworkPanel.takeIf { colorfulModel == null }
                ?: GameArtworkPanel(this, nativeTheme.systemLayout=="artwork", colorfulModel)).also {
                if (it === preparedArtworkPanel) preparedArtworkPanel = null else discardPreparedArtwork()
                artworkPanel = it
            }
            gameMediaSurface?.let { surface ->
                artwork.backgroundMediaChanged=surface::update
                artwork.backgroundMediaPaused=surface::pause
            }
            if(colorfulModel != null) {
                val content=ThemeFrame(this)
                content.place(View(this).apply { setBackgroundColor(colorfulModel.color("gamelist","gamelist-background","color","00000000")) },colorfulModel,"gamelist","gamelist-background","0 0 0.401 1")
                val title=text(colorfulModel.variable("systemName",system.title),22f).apply {
                    setTextColor(colorfulModel.color("gamelist","system-name","color"))
                    typeface=EsDeTheme.font(this@MainActivity,colorfulModel.property("gamelist","system-name","fontPath","_inc/fonts/Gilroy-Bold.ttf"))
                }
                content.place(title,colorfulModel,"gamelist","system-name","0.046875 0.074 0.3073 0.093",colorfulModel.property("gamelist","system-name","fontSize").toFloatOrNull() ?: 0.0426f)
                content.place(list,colorfulModel,"gamelist","gamelist-textlist","0.046875 0.213 0.3073 0.62")
                content.place(artwork.view,colorfulModel,"gamelist","orbit-cover-area",if(colorfulModel.variant.contains("metadata")) "0.401 0 0.599 1" else "0.401 0.08 0.599 0.84")
                root.addView(content,LinearLayout.LayoutParams(-1,0,1f))
            } else {
                val content = object : LinearLayout(this) {
                    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                        val width = MeasureSpec.getSize(widthMeasureSpec)
                        val height = MeasureSpec.getSize(heightMeasureSpec)
                        val stacked = !usesThorLayout && height >= dp(480) && width < height && width < dp(600)
                        orientation = if (stacked) VERTICAL else HORIZONTAL
                        (list.layoutParams as LayoutParams).apply {
                            this.width = if (stacked) -1 else 0
                            this.height = if (stacked) 0 else -1
                            weight = when {
                                stacked -> 0.58f
                                usesThorLayout -> nativeTheme.listFraction
                                else -> nativeTheme.listFraction.coerceAtLeast(
                                    minOf(0.5f, dp(145).toFloat() / width.coerceAtLeast(1)))
                            }
                        }
                        (artwork.view.layoutParams as LayoutParams).apply {
                            this.width = if (stacked) -1 else 0
                            this.height = if (stacked) 0 else -1
                            weight = 1f - (list.layoutParams as LayoutParams).weight
                        }
                        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                    }
                }
                content.addView(list, LinearLayout.LayoutParams(0, -1, nativeTheme.listFraction))
                content.addView(artwork.view, LinearLayout.LayoutParams(0, -1, 1f-nativeTheme.listFraction))
                root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
            }
            artwork.show(system, entries.firstOrNull())
            entries.firstOrNull()?.let { artwork.warmAdjacentBackgrounds(system, adjacentGames(it)) }
            }
            list.post { if (startMenu?.isShowing != true) { list.requestFocus(); if (entries.isNotEmpty()) list.setSelection(0) } }
        }
        val footer = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, 0) }
        if (!library) footer.addView(text("D-PAD  Navigate     A  Open     SELECT  System settings     START  Menu", 11f, muted), LinearLayout.LayoutParams(0, -2, 1f))
        if (!library) root.addView(footer)
    }

    private enum class SystemsAppearance(val label: String, val savedName: String? = null) {
        THEME_DEFAULT("Theme default"),
        HORIZONTAL_VIEW("Horizontal view"),
        VERTICAL_SCROLL("Vertical scroll", savedName = "VERTICAL_WHEEL"),
        VERTICAL_GRID("Vertical grid", savedName = "VERTICAL_SCROLL"),
        HORIZONTAL_SCROLL("Horizontal scroll"),
        HOME("Home")
    }

    private enum class GameAppearance(val label: String) {
        THEME_DEFAULT("Theme default"),
        VERTICAL_WHEEL("Vertical wheel"),
        HORIZONTAL_WHEEL("Horizontal wheel")
    }

    private enum class GameWheelMedia(val label: String, val artworkType: String) {
        MARQUEES("Marquees", "marquee"),
        BOX_ART("2D box art", "cover"),
        BOX_ART_3D("3D box art", "3dbox"),
        PHYSICAL_MEDIA("Physical media", "physicalmedia");

        val sizeKey get() = "gameWheelSize.$name"
        val defaultSize get() = if (this == MARQUEES) GameWheelSize.MEDIUM else GameWheelSize.LARGE
    }

    private enum class GameWheelSize(val label: String, val scale: Float) {
        SMALL("Small", 0.75f),
        MEDIUM("Medium", 1f),
        LARGE("Large", 1.35f),
        EXTRA_LARGE("Extra large", 1.60f)
    }

    private fun gameWheelSize(media: GameWheelMedia): GameWheelSize {
        val stored = UserDataStore.cachedString("settings", media.sizeKey)
        return GameWheelSize.entries.firstOrNull { it.name == stored } ?: media.defaultSize
    }

    private val discSpinKey = "splitGameDiscSpin"
    private fun spinDiscsEnabled() = UserDataStore.cachedInt(discSpinKey, 0) == 1

    private fun gameWheelMedia(): GameWheelMedia {
        val stored = UserDataStore.cachedString("settings", "gameWheelMedia")
        return GameWheelMedia.entries.firstOrNull { it.name == stored } ?: GameWheelMedia.MARQUEES
    }

    private fun gameAppearance(): GameAppearance {
        val stored = UserDataStore.cachedString("settings", "gameAppearance")
        return GameAppearance.entries.firstOrNull { it.name == stored } ?: GameAppearance.THEME_DEFAULT
    }

    private fun activeGameWheel() = tabViews[6]?.findViewWithTag<GameWheelView>("orbit-game-wheel")

    /** Wraps [content] (which has no parent yet) with the system header. */
    private fun withSystemHeader(content: View, spec: SystemSpec, theme: OrbitThemes.Theme): View =
        FrameLayout(this).apply {
            addView(content, FrameLayout.LayoutParams(-1, -1))
            addSystemHeader(this, spec, theme)
        }

    /** The open system's logo (or name, if it has none) in the top-left corner of [host]. */
    private fun addSystemHeader(host: FrameLayout, spec: SystemSpec, theme: OrbitThemes.Theme) {
        host.findViewWithTag<View>("orbit-system-header-logo")?.let(host::removeView)
        host.findViewWithTag<View>("orbit-system-header-name")?.let(host::removeView)
        val logo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_START
            adjustViewBounds = true
            colorFilter = LogoHalo.systemFilter(spec.id)
            contentDescription = spec.title
        }
        val name = TextView(this).apply {
            text = spec.title; textSize = 20f; setTextColor(theme.text); typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(dp(4).toFloat(), 0f, dp(1).toFloat(), Color.argb(170, 0, 0, 0))
        }
        fun bind() {
            val bitmap = OrbitThemeArtwork.systemLogo(OrbitThemes.current(), spec)
            logo.setImageBitmap(bitmap)
            logo.visibility = if (bitmap == null) View.GONE else View.VISIBLE
            name.visibility = if (bitmap == null) View.VISIBLE else View.GONE
        }
        bind()
        OrbitThemeArtwork.requestSystemLogo(this, OrbitThemes.current(), spec, ::bind)
        logo.tag = "orbit-system-header-logo"; name.tag = "orbit-system-header-name"
        host.addView(logo, FrameLayout.LayoutParams(dp(200), dp(44), Gravity.TOP or Gravity.START).apply {
            leftMargin = dp(20); topMargin = dp(16)
        })
        host.addView(name, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            leftMargin = dp(20); topMargin = dp(16)
        })
    }

    private fun renderGameWheel(theme: OrbitThemes.Theme, appearance: GameAppearance, splitDisplays: Boolean) {
        val spec = system
        val entries = games
        gameCursor = gameCursor.coerceIn(entries.indices)
        val panel = if (splitDisplays) null else {
            (preparedArtworkPanel ?: GameArtworkPanel(this, theme.systemLayout == "artwork")).also {
                preparedArtworkPanel = null
                artworkPanel = it
            }
        }
        val vertical = appearance == GameAppearance.VERTICAL_WHEEL
        val media = gameWheelMedia()
        val artworkScale = gameWheelSize(media).scale
        lateinit var wheel: GameWheelView
        val gameInfo = GameInfoLine(this, theme).also { gameInfoLine = it; entries.getOrNull(gameCursor)?.let { game -> it.show(spec, game) } }
        val showSelectedMedia = {
            if (activeTab == 0 && library && wheel.isShown && activeGameWheel() === wheel) {
                val game = entries[gameCursor]
                panel?.show(spec, game)
                panel?.warmAdjacentBackgrounds(spec, adjacentGames(game))
                DualScreenCoordinator.refreshMedia()
            }
        }
        val showWheelBackground = Runnable {
            if (activeTab == 0 && library && wheel.isShown && activeGameWheel() === wheel) {
                val game = entries[gameCursor]
                panel?.previewWheelBackground(spec, game) {
                    activeTab == 0 && library && wheel.isShown && activeGameWheel() === wheel && entries.getOrNull(gameCursor) == game
                }
                DualScreenCoordinator.previewWheelBackground(this, spec, game)
            }
        }
        wheel = GameWheelView(this, entries, vertical, artworkScale, gameCursor, theme,
            bindArtwork = { cell, label, game, scheduleArtwork ->
                gameLogos.bind(cell, label, spec, game, true, mediaType = media.artworkType,
                    spinDiscs = media == GameWheelMedia.PHYSICAL_MEDIA && spinDiscsEnabled(),
                    blendFromTitle = true, scheduleArtwork = scheduleArtwork)
            },
            recycleArtwork = gameLogos::recycle,
            prioritizeArtwork = gameLogos::prioritize,
            selected = { index ->
                gameCursor = index
                gameInfo.show(spec, entries[index])
                wheel.removeCallbacks(showWheelBackground)
                wheel.postOnAnimation(showWheelBackground)
            },
            motionChanged = { scrolling ->
                gameMediaSurface?.takeIf { activeGameWheel() === wheel }?.setWheelScrolling(scrolling)
                panel?.setWheelScrolling(scrolling)
                DualScreenCoordinator.setWheelScrolling(this, scrolling)
            },
            settled = {
                wheel.removeCallbacks(showWheelBackground)
                showSelectedMedia()
                entries.getOrNull(gameCursor)?.let { game ->
                    lookUpAchievements(spec, game) { if (gameInfo.isShowing(spec, game)) gameInfo.refresh() }
                }
            },
            open = { index -> chooseEmulator(entries[index]) }
        ).apply { tag = "orbit-game-wheel" }
        root = LinearLayout(this).apply {
            orientation = if (!vertical || resources.configuration.screenWidthDp < 500) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            setPadding(dp(12), 0, dp(12), dp(8))
            if (panel == null) addView(wheel, LinearLayout.LayoutParams(-1, -1))
            else if (orientation == LinearLayout.HORIZONTAL) {
                addView(wheel, LinearLayout.LayoutParams(0, -1, theme.listFraction))
                addView(panel.view, LinearLayout.LayoutParams(0, -1, 1f - theme.listFraction))
            } else {
                val wheelShare = if (vertical) 0.35f else (0.35f * artworkScale).coerceAtMost(0.85f)
                addView(panel.view, LinearLayout.LayoutParams(-1, 0, 1f - wheelShare))
                addView(wheel, LinearLayout.LayoutParams(-1, 0, wheelShare))
            }
            // A drag that starts beside the wheel, on the game's artwork, scrolls the wheel too. Taps there do nothing.
            setOnTouchListener { _, event ->
                val forwarded = MotionEvent.obtain(event)
                forwarded.offsetLocation(-wheel.left.toFloat(), -wheel.top.toFloat())
                wheel.onTouchEvent(forwarded)
                forwarded.recycle()
                true
            }
        }
        if (panel != null) {
            gameMediaRoot = root
            gameMediaSurface = GameMediaSurface(this, root).also {
                panel.backgroundMediaChanged = it::update
                panel.backgroundMediaPaused = it::pause
            }
        }
        // With background media the game view already sits in the media layer; the header goes on top of that.
        val surface = gameMediaSurface?.takeIf { root === gameMediaRoot }
        val page = surface ?: withSystemHeader(root, spec, theme) as FrameLayout
        if (surface != null) addSystemHeader(surface, spec, theme)
        // Time played and achievement progress for the selected game, in the top-right corner.
        page.addView(gameInfo, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            rightMargin = dp(20); topMargin = dp(18)
        })
        present(if (surface != null) root else page)
        tabFocus[6] = wheel
        if (startMenu?.isShowing != true) wheel.requestFocus()
        showSelectedMedia()
    }

    private val systemsAppearanceKey = "systemsAppearance"
    private var useSplitGameGrid = false

    private fun systemsAppearance(): SystemsAppearance {
        val saved = UserDataStore.cachedString("settings", systemsAppearanceKey)
        return SystemsAppearance.entries.firstOrNull { (it.savedName ?: it.name) == saved } ?: SystemsAppearance.THEME_DEFAULT
    }

    private fun splitTileArrangement(prefix:String,key:String,fallback:SplitLibraryGrid.Arrangement):SplitLibraryGrid.Arrangement {
        val layouts=SplitLibraryGrid.Arrangement.entries
        return layouts[UserDataStore.cachedInt(prefix+key,fallback.ordinal).coerceIn(layouts.indices)]
    }

    private val physicalMediaKey="splitGameTilePhysicalMedia"
    private fun physicalMediaTiles()=UserDataStore.cachedInt(physicalMediaKey,0)==1

    private fun preloadSplitGames(grid:SplitLibraryGrid, initial: Boolean = false) {
        val spec=grid.selectedLibraryIndex?.let(populated::getOrNull)
        if (!useSplitGameGrid) {
            spec?.let(::preloadListArtwork)
            return
        }
        if (gameAppearance() != GameAppearance.THEME_DEFAULT) {
            spec?.let(::preloadListArtwork)
            return
        }
        val entries=spec?.let { pages[it.id]?.games }
        if(grid.scrollState!=RecyclerView.SCROLL_STATE_IDLE || grid.shortcutSelected || spec==null || entries.isNullOrEmpty()) {
            gameLogos.cancelPreload()
            return
        }
        val physicalMedia = physicalMediaTiles()
        gameLogos.preload(spec, if (physicalMedia) "physicalmedia" else "cover",
            fallback = if (physicalMedia) "cover" else null,
            delayMillis = if (initial) 0L else 150L, onReady = {
            if(grid.isShown && activeTab==0 && !library && grid.scrollState==RecyclerView.SCROLL_STATE_IDLE &&
                matchingSplitGamePage(preparedSplitGameView,spec,entries,OrbitThemes.current())!=null)
                stagePreparedSplitGameView()
        }, spinDiscs = physicalMedia && spinDiscsEnabled()) {
            val tile=grid.cursorTile
            if(!grid.isShown || activeTab!=0 || library || grid.scrollState!=RecyclerView.SCROLL_STATE_IDLE ||
                (!initial && (tile==null || tile.right<=0 || tile.left>=grid.width)))emptyList()
            else {
                val prefix="splitGameTile"
                val legacy=splitTileArrangement(prefix,"Size",SplitLibraryGrid.Arrangement.TWO_ROWS)
                val layout=splitTileArrangement(prefix,"Layout",legacy)
                // Leave room for the system title above the game grid.
                val width = grid.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
                val height = grid.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
                val columnWidth=layout.columnWidth(width,(height-dp(48)).coerceAtLeast(1))
                val visibleSlots=(((width+columnWidth-1)/columnWidth)*layout.rows).coerceAtMost(32)
                val theme=OrbitThemes.current()
                val cached=listOfNotNull(tabViews[6],preparedSplitGameView)
                    .firstNotNullOfOrNull { matchingSplitGamePage(it,spec,entries,theme) }
                val slots=cached?.slots ?: SplitTileSlots(this,"games/${spec.id}",entries.map { it.uri.toString() }).also {
                    discardPreparedSplitGameView()
                    preparedSplitGameView=createSplitGrid(theme,true,spec,entries,it).first
                }
                slots.libraryIndex(0)?.let(entries::get)?.let { DualScreenCoordinator.prepareGameArtwork(this,spec,it) }
                (0 until visibleSlots).mapNotNull { slots.libraryIndex(it)?.let(entries::get) }
            }
        }
    }

    private data class SplitGamePage(
        val system:SystemSpec,val entries:List<Game>,val theme:OrbitThemes.Theme,
        val artworkGeneration:Int,val slots:SplitTileSlots,val grid:SplitLibraryGrid
    )
    private var preparedSplitGameView:LinearLayout?=null

    private fun stagePreparedSplitGameView() {
        val view=preparedSplitGameView ?: return
        val dock=libraryDock ?: return
        val host=screenHost ?: return
        if(view.parent!=null)return
        view.setPadding(view.paddingLeft,bottomGridTopPadding(),view.paddingRight,view.paddingBottom)
        padForLibraryDock(view,dock)
        view.visibility=View.INVISIBLE
        // An invisible page still measures, lays out and binds the first viewport.
        host.addView(view,FrameLayout.LayoutParams(-1,-1))
    }

    private fun discardPreparedSplitGameView() {
        preparedSplitGameView?.let { screenHost?.removeView(it) }
        preparedSplitGameView=null
    }

    private fun matchingSplitGamePage(view:View?,spec:SystemSpec,entries:List<Game>,theme:OrbitThemes.Theme) =
        (view?.tag as? SplitGamePage)?.takeIf {
            it.system==spec && it.entries===entries && it.theme===theme && it.artworkGeneration==gameLogos.generation
        }

    private fun showSplitGrid(grid:SplitLibraryGrid,initialSlot:Int,reused:Boolean=false,openingGames:Boolean=false) {
        if(openingGames) {
            val page=root.tag as? SplitGamePage
            val first=page?.slots?.libraryIndex(initialSlot)?.let(page.entries::get)
            if(first!=null)DualScreenCoordinator.showGameArtwork(this,page.system,first)
        }
        present(root)
        tabFocus[if(library)6 else 0]=grid
        if(reused)grid.reopen() else grid.select(initialSlot,animate=false)
        if(grid.isShown && startMenu?.isShowing!=true && !grid.requestFocus())
            grid.post { if(grid.isShown && startMenu?.isShowing!=true)grid.requestFocus() }
    }

    private fun renderSplitLibrary(theme:OrbitThemes.Theme) {
        val inGames=library
        val openingGames=inGames && tabViews[0]?.isShown==true
        val previousSlot = if (inGames) null else activeSplitGrid()?.cursorPosition
        val entries=games
        val spec=system
        if(openingGames) {
            val staged=preparedSplitGameView
            val available=listOfNotNull(tabViews[6] as? LinearLayout,staged)
            for(view in available) {
                val page=matchingSplitGamePage(view,spec,entries,theme) ?: continue
                if(view===staged)preparedSplitGameView=null else discardPreparedSplitGameView()
                gameCursor=0
                root=view
                showSplitGrid(page.grid,0,reused=view.parent!=null,openingGames=true)
                return
            }
            discardPreparedSplitGameView()
        }
        val libraryKeys=if(inGames)entries.map { it.uri.toString() } else browsingSystems.map { it.id }
        val slots=SplitTileSlots(this,if(inGames)"games/${spec.id}" else "systems",libraryKeys)
        val initialSlot = if (inGames) 0 else previousSlot
            ?: slots.librarySlot(browsingSystems.indexOf(focusedBrowseSystem)) ?: 0
        val (view,grid)=createSplitGrid(theme,inGames,spec,entries,slots)
        if(inGames)gameCursor=0
        root=view
        showSplitGrid(grid,initialSlot,openingGames=openingGames)
        if (!inGames) preloadSplitGames(grid, initial = true)
    }

    private fun createSplitGrid(
        theme:OrbitThemes.Theme,inGames:Boolean,spec:SystemSpec,entries:List<Game>,slots:SplitTileSlots
    ):Pair<LinearLayout,SplitLibraryGrid> {
        val systemsHere=if(inGames) emptyList() else browsingSystems
        val verticalScroll = !inGames && systemsAppearance() == SystemsAppearance.VERTICAL_GRID
        val prefix = when {
            inGames -> "splitGameTile"
            verticalScroll -> "verticalSystemTile"
            else -> "splitSystemTile"
        }
        val scaleKey=prefix+"Scale"
        fun spinDiscs() = spinDiscsEnabled()
        val defaultLayout = if (verticalScroll) SplitLibraryGrid.Arrangement.FOUR_ROWS else SplitLibraryGrid.Arrangement.TWO_ROWS
        val legacyLayout=splitTileArrangement(prefix,"Size",defaultLayout)
        val initialLayout=splitTileArrangement(prefix,"Layout",legacyLayout)
        val sizes=SplitLibraryGrid.TileSize.entries
        val oldScale=if(legacyLayout>=SplitLibraryGrid.Arrangement.ONE_ROW)
            SplitLibraryGrid.TileSize.EXTRA_LARGE else SplitLibraryGrid.defaultSize
        val initialSize=sizes[UserDataStore.cachedInt(scaleKey,oldScale.ordinal).coerceIn(sizes.indices)]
        lateinit var tileMenu:SplitTileMenu
        lateinit var grid:SplitLibraryGrid
        val changeTileSize:(SplitLibraryGrid.TileSize)->Unit={ next ->
            runCatching { UserDataStore.put(this,"settings",scaleKey,next.ordinal) }
                .onSuccess { grid.resize(next) }.onFailure(::showDataError)
        }
        val changeLayout:(SplitLibraryGrid.Arrangement,Boolean)->Unit={ next,animate ->
            runCatching { UserDataStore.put(this,"settings",prefix+"Layout",next.ordinal) }
                .onSuccess { grid.arrange(next,animate) }.onFailure(::showDataError)
        }
        val animationView = if (inGames) TransitionSettings.View.GAMES else TransitionSettings.View.SYSTEMS
        grid=SplitLibraryGrid(this,theme,slots,animationView,
            title={ if(inGames)entries[it].title else systemsHere[it].title },
            bind={ cell,label,index,artworkPending ->
                if(inGames) {
                    val physicalMedia=physicalMediaTiles()
                    gameLogos.bind(cell,label,spec,entries[index],true,
                        mediaType=if(physicalMedia)"physicalmedia" else "cover",
                        fallbackMediaType=if(physicalMedia)"cover" else null,
                        spinDiscs=physicalMedia && spinDiscs(),showTitleWhileLoading=false,
                        onArtworkPending=artworkPending)
                } else {
                    artworkPending(false)
                    bindSplitConsole(cell,label,systemsHere[index],theme)
                }
            },onSelected={ position ->
                slots.libraryIndex(position)?.let { index ->
                    if(inGames)gameCursor=index
                    else {
                        focusedSystemIndex=systems.indexOf(systemsHere[index])
                        updateSystemArtwork(systemsHere[index])
                    }
                }
                if(!inGames)preloadSplitGames(grid)
                DualScreenCoordinator.refreshMedia()
            },initialSize=initialSize,initialArrangement=initialLayout,open={ position ->
                val index=slots.libraryIndex(position)
                when {
                    tileMenu.isOpen -> tileMenu.close()
                    grid.emptyShortcutSelected -> tileMenu.show()
                    index==null -> slots.openApp(position)
                    inGames -> chooseEmulator(entries[index])
                    systemsHere[index] == retroAchievementsSystem -> openRetroAchievementsPage()
                    else -> openSplitSystem(grid,systems.indexOf(systemsHere[index]))
                }
            }, hold = { tileMenu.show() }, changeLayout = { changeLayout(it, true) }, verticalScroll = verticalScroll)
        grid.tag=if(inGames)"orbit-game-list" else "orbit-systems-grid"
        if(!inGames)grid.addOnScrollListener(object:RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView:RecyclerView,newState:Int) {
                if(!grid.isShown || activeTab!=0 || library)return
                if(newState==RecyclerView.SCROLL_STATE_IDLE)preloadSplitGames(grid)
                else gameLogos.cancelPreload()
            }
        })
        fun targetSystem()=if(inGames)spec else systemsHere[requireNotNull(grid.selectedLibraryIndex)]
        fun targetGame()=if(inGames)grid.selectedLibraryIndex?.let(entries::get) else null
        tileMenu=SplitTileMenu(this,theme,grid,inGames,
            launchScreen={
                if(grid.shortcutSelected)OrbitThemeArtwork.screen(this)
                else GameLaunchDisplay.resolve(targetGame()?.let { GameLaunchDisplay.game(this,spec,it) },GameLaunchDisplay.system(this,targetSystem()))
            },
            chooseScreen={ screen ->
                if (targetSystem() != retroAchievementsSystem) runCatching { GameLaunchDisplay.save(this,targetSystem(),targetGame(),screen) }.onFailure(::showDataError)
            },launchOnce={ screen ->
                if(grid.shortcutSelected)slots.openApp(grid.cursorPosition,screen)
                else targetGame()?.let { chooseEmulator(it,screen) }
            },
            resizeTiles={ changeTileSize(grid.size.next()) },
            changeLayout={ changeLayout(grid.arrangement.next(),false) },
            tileArtworkLabel={ if(physicalMediaTiles())"Physical media" else "Box art" },
            toggleTileArtwork={
                runCatching { UserDataStore.put(this,"settings",physicalMediaKey,if(physicalMediaTiles())0 else 1) }
                    .onSuccess { grid.refreshTiles() }.onFailure(::showDataError)
            },discSpinEnabled=::spinDiscs,toggleDiscSpin={
                runCatching { UserDataStore.put(this,"settings",discSpinKey,if(spinDiscs())0 else 1) }
                    .onSuccess { grid.refreshTiles() }.onFailure(::showDataError)
            },openSettings={
                val target = targetSystem()
                if (target == retroAchievementsSystem) openRetroAchievementsPage()
                else showSystemMenu(target,settingsShortcutHost())
            }, canSetLaunchScreen = { targetSystem() != retroAchievementsSystem })
        val view=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            val bottom=OrbitThemeArtwork.screen(this@MainActivity)=="bottom"
            setPadding(0,0,0,dp(if(bottom && !inGames)29 else 3))
            if(inGames)addView(text(spec.title,20f,theme.accent),LinearLayout.LayoutParams(-1,-2))
            addView(tileMenu,LinearLayout.LayoutParams(-1,0,1f).apply { bottomMargin=dp(3) })
            if(inGames)tag=SplitGamePage(spec,entries,theme,gameLogos.generation,slots,grid)
        }
        return view to grid
    }

    private fun bindSplitConsole(cell:FrameLayout,label:TextView,spec:SystemSpec,theme:OrbitThemes.Theme) {
        val image=(cell.getChildAt(1) as? ImageView) ?: ImageView(this).apply {
            scaleType=ImageView.ScaleType.FIT_CENTER
            cell.addView(this,FrameLayout.LayoutParams(-1,-1))
        }
        cell.tag=spec.id
        if (spec == retroAchievementsSystem) {
            image.setImageDrawable(null)
            image.visibility = View.INVISIBLE
            label.setCompoundDrawablesWithIntrinsicBounds(0, android.R.drawable.btn_star_big_on, 0, 0)
            label.visibility = View.VISIBLE
            return
        }
        label.setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, 0)
        val screen=OrbitThemeArtwork.artworkScreen(this)
        val visible=theme.showSystemArtwork(spec.id,screen)
        fun bind() {
            if(cell.tag!=spec.id)return
            val bitmap=OrbitThemeArtwork.systemLogo(theme,spec)
                ?: if(visible)OrbitThemeArtwork.systemImage(this,theme,spec,screen) ?: OrbitConsoleImages.cached(spec) else null
            image.setImageBitmap(bitmap)
            image.visibility=if(bitmap==null)View.INVISIBLE else View.VISIBLE
            label.visibility=if(bitmap==null)View.VISIBLE else View.INVISIBLE
        }
        bind()
        OrbitThemeArtwork.requestSystemLogo(this,theme,spec,::bind)
        if(visible) {
            OrbitThemeArtwork.requestSystemImage(this,theme,spec,screen,::bind)
            OrbitConsoleImages.request(this,spec,::bind)
        }
    }
    private fun chooseSystem() {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), 0) }
        val search = EditText(this).apply { hint = "Search ${populated.size} systems"; setSingleLine(); keepKeyboardInline() }
        val list = ListView(this)
        var matches = systems.indices.toList()
        fun update(query: String) {
            matches = populated.map { systems.indexOf(it) }.filter { systems[it].title.contains(query, true) || systems[it].id.contains(query, true) }
            list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, matches.map { systems[it].title })
        }
        panel.addView(search); panel.addView(list, LinearLayout.LayoutParams(-1, dp(270)))
        val dialog = AlertDialog.Builder(this).setTitle("Choose system").setView(panel).setNegativeButton("Close", null).create()
        list.setOnItemClickListener { _, _, position, _ -> dialog.dismiss(); openSystem(matches[position]) }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { update(s.toString()) }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        update(""); dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN); dialog.show()
    }
    private fun scan(force: Boolean = false) {
        val spec = system; val ticket = ++generation
        scanning = true; error = null; games = emptyList(); render()
        worker.execute {
            val result = runCatching { if (force) repository.scanReport(spec) else repository.cached(spec) ?: repository.scanReport(spec) }
            val available = runCatching { repository.populatedSystems() }.getOrDefault(populated)
            val next = if (spec in available || available.isEmpty()) spec else available.first()
            val displayResult = if (next == spec) result else runCatching { repository.cached(next) ?: RomScanResult(emptyList(), emptyList()) }
            val loaded = available.associate { entry -> entry.id to page(entry, (if (entry == spec) result.getOrNull() else null) ?: repository.cached(entry) ?: RomScanResult(emptyList(), emptyList())) }
            runOnUiThread {
                if (ticket == generation && !isDestroyed) {
                    populated = available; selected = systems.indexOf(next)
                    pages = loaded
                    scanning = false; games = displayResult.getOrNull()?.let { page(next, it).games }.orEmpty()
                    error = displayResult.exceptionOrNull()?.let { "Could not scan ROM folders: ${it.message}" } ?: displayResult.getOrNull()?.errors?.takeIf { it.isNotEmpty() }?.let { "${games.size} games · ${it.size} folder errors. Open ROM folders & scanner for details." }; render()
                    DualScreenCoordinator.libraryReady()
                }
            }
        }
    }
    @Deprecated("Platform folder picker callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if(requestCode==108) {
            val callback=themeImageResult;themeImageResult=null
            callback?.invoke(if(resultCode==RESULT_OK)data?.data else null)
            return
        }
        if(requestCode==107) {
            val callback=romFolderResult;romFolderResult=null
            val uri=if(resultCode==RESULT_OK)data?.data else null
            if(uri==null)callback?.invoke(null)
            else runCatching { RomAccessManager.persistFolderAccess(this,data!!,uri) }
                .onSuccess { callback?.invoke(uri) }.onFailure { showDataError(it);callback?.invoke(null) }
            return
        }
        if (requestCode == 151) {
            if (resultCode == RESULT_OK && data != null) mediaTransferPanel?.folderSelected(data)
            return
        }
        if (requestCode == 106) {
            if (resultCode == RESULT_OK) refreshTransferredMedia()
            welcomeSetup?.artworkImported(resultCode == RESULT_OK)
            return
        }
        if (requestCode == 113) {
            val callback = setupFolderResult; setupFolderResult = null
            callback?.invoke(if (resultCode == RESULT_OK) data else null)
            return
        }
        if (requestCode == 103) { scan(); return }
        if (requestCode == 102) {
            if (resultCode != RESULT_OK) return
            val uri = data?.data ?: return
            worker.execute {
                val result = runCatching {
                    val source = contentResolver.openInputStream(uri)?.use { stream ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            require(output.size() + count <= 2 * 1024 * 1024) { "System JSON must be smaller than 2 MB" }
                            output.write(buffer, 0, count)
                        }
                        val bytes = output.toByteArray()
                        bytes.toString(Charsets.UTF_8)
                    } ?: error("Could not read JSON")
                    UserDataStore.importSystem(this, source).also { EmulatorProfileRepository(this) }
                }
                runOnUiThread {
                    if (!isDestroyed) result.onSuccess { showSettingsMessage("System profiles imported", it) }
                        .onFailure { showDataError(it) }
                }
            }
            return
        }
        if (requestCode == 101) {
            if (resultCode != RESULT_OK) return
            val uri = data?.data ?: return
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                .onFailure { showDataError(it); return }
            val progress = ProgressDialog(this).apply {
                setTitle("Moving user data")
                setMessage("Copying and verifying files…")
                isIndeterminate = true
                setCancelable(false)
                styleArtworkWindow(this@MainActivity)
                show()
            }
            worker.execute {
                val result = runCatching { UserDataStore.migrate(this, uri) }
                runOnUiThread {
                    if (!isDestroyed) {
                        progress.dismiss()
                        result.onSuccess { name ->
                            scan()
                            showSettingsMessage("User data folder changed",
                                "Your frontend data is now directly in $name. Platform JSON files are in its systems folder. The previous copy has been kept.")
                        }.onFailure { showDataError(it) }
                    }
                }
            }
            return
        }
        if (requestCode != 100) return
        val spec = pickingSystem ?: system; pickingSystem = null
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        runCatching {
            RomAccessManager.persistFolderAccess(this, data, uri)
            repository.save(spec, uri)
        }.onFailure { Toast.makeText(this, "Folder access could not be saved. Please choose another folder.", Toast.LENGTH_LONG).show() }
        scan()
    }
    private fun chooseEmulator(game: Game, screenOverride:String?=null, spec:SystemSpec=system) {
        if (RecompGames.isGame(game)) { playRecomp(game, screenOverride, spec); return }
        val emulatorRepository=EmulatorProfileRepository(this)
        fun accepts(candidate: EmulatorProfile) = candidate.filenameRegex?.let { Regex(it,RegexOption.IGNORE_CASE).matches(game.fileName) }
            ?: (game.fileName.substringAfterLast('.').lowercase() in candidate.extensions)
        val chosenProfile=emulatorRepository.selectedForGame(spec,game)
        // A system can mix formats that only one emulator opens, such as Peanuts Native's .nup files beside
        // NSPs for Eden. Such a file uses an emulator that accepts it, and the system's choice stays as it is.
        val savedProfile=chosenProfile?.takeIf(::accepts)
        val profile = savedProfile ?: InstalledEmulators.available(this,emulatorRepository.choices(spec,null))
            .filter { candidate -> candidate.installed(this) && accepts(candidate) }
            .sortedBy { it.component.packageName.startsWith("com.retroarch") }
            .firstOrNull()
        if (profile != null) {
            runCatching {
                EmulatorLaunchManager(this).launch(game, GameLaunchDisplay.display(this,spec,game,screenOverride), profile)
                if(chosenProfile==null)emulatorRepository.select(spec,profile)
                // A problem saving the list must not look like a failed launch.
                runCatching { GameStats.startSession(this, spec, game) }
                // Home opens on the game just played, which is now first in its row.
                homeCursor = 0
                runCatching { GameShortcuts.recordPlayed(this, spec, game) }.onSuccess { refreshShortcutTiles() }
            }
                .onFailure { AlertDialog.Builder(this).setTitle("Unable to launch ${profile.name}").setMessage(it.message).setPositiveButton("OK", null).show() }
            return
        }
        if (emulatorRepository.forSystem(spec).isNotEmpty()) {
            AlertDialog.Builder(this).setTitle("No compatible emulator")
                .setMessage("No visible, installed emulator accepts ${game.fileName}. Choose an emulator in Game Settings or install a compatible emulator.")
                .setPositiveButton("OK",null).show()
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(game.uri, "application/octet-stream").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val matches = packageManager.queryIntentActivities(intent, 0).filter { it.activityInfo.packageName != packageName }
        if (matches.isEmpty()) {
            AlertDialog.Builder(this).setTitle("No compatible ROM handler").setMessage("Install an emulator that accepts ROM content URIs through Android's Open with interface. Emulators requiring custom launch commands need a dedicated integration in a later version.").setPositiveButton("OK", null).show(); return
        }
        AlertDialog.Builder(this).setTitle("Open ${game.title}").setItems(matches.map { it.loadLabel(packageManager).toString() }.toTypedArray()) { _, index ->
            val info = matches[index].activityInfo
            runCatching { EmulatorLaunchManager(this).launch(game, GameLaunchDisplay.display(this,spec,game,screenOverride), ComponentName(info.packageName, info.name)) }
                .onFailure { AlertDialog.Builder(this).setTitle("Unable to launch").setMessage(it.message ?: "Emulator launch failed").setPositiveButton("OK", null).show() }
        }.show()
    }
    /** Play on a recomp opens the game's own app, with no emulator between. */
    private fun playRecomp(game: Game, screenOverride: String?, spec: SystemSpec) {
        runCatching {
            EmulatorLaunchManager(this).launchApp(game, GameLaunchDisplay.display(this, spec, game, screenOverride),
                RecompGames.launchIntent(this, game))
            runCatching { GameStats.startSession(this, spec, game) }
            homeCursor = 0
            runCatching { GameShortcuts.recordPlayed(this, spec, game) }.onSuccess { refreshShortcutTiles() }
        }.onFailure { AlertDialog.Builder(this).setTitle("Unable to open ${game.title}").setMessage(it.message).setPositiveButton("OK", null).show() }
    }
    private fun selectEmulator(onSelected: (() -> Unit)? = null) {
        val menu=EmulatorSettings.MenuWindow(this)
        EmulatorSettings.showForSystemIn(menu,system,{
            if(onSelected!=null) {
                menu.dialog.dismiss()
                onSelected()
            }
        }, { menu.dialog.dismiss() })
    }
    private fun pickSystemProfile() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE), 102, popupLaunchOptions())
    }
    private fun showDataError(error: Throwable) {
        showSettingsMessage("User data could not be saved", error.message ?: "Check folder access and try again.")
    }
    private fun showSettingsMessage(title: String, message: String) {
        val host = popupContext()
        val dialog = AlertDialog.Builder(host).setTitle(title).setMessage(message).setPositiveButton("OK", null).create()
        dialog.styleArtworkWindow(host)
        dialog.show()
        trackPopup(dialog)
        SelectionStyle.apply(dialog.getButton(AlertDialog.BUTTON_POSITIVE))
        FrontendNavigationBar.apply(host, dialog.window)
    }
    private fun exitOrbit() {
        startMenu?.dismiss()
        DualScreenCoordinator.exit()
        getSystemService(android.app.ActivityManager::class.java).appTasks.forEach { it.finishAndRemoveTask() }
    }
    private fun pickRomFolder(result: (Uri?) -> Unit) {
        romFolderResult = result
        runCatching {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),107,popupLaunchOptions())
        }.onFailure { romFolderResult = null; showDataError(it) }
    }
    private fun selectedTileSettingsScreen():String? {
        val grid=activeSplitGrid() ?: return null
        if(grid.shortcutSelected)return null
        val spec=if(library)system else focusedBrowseSystem ?: return null
        if (spec == retroAchievementsSystem) return null
        val gameScreen=if(library)games.getOrNull(gameCursor)?.let { GameLaunchDisplay.game(this,spec,it) } else null
        return gameScreen ?: GameLaunchDisplay.system(this,spec)
    }
    /** The screen Settings should open on: the Settings shortcuts choice always wins when it is set. */
    private fun settingsShortcutScreen():String? =
        UserDataStore.cachedString("settings","settingsShortcutScreen") ?: selectedTileSettingsScreen()
    private fun settingsShortcutHost():Activity {
        val screen=settingsShortcutScreen() ?: return this
        if(screen==OrbitThemeArtwork.screen(this))return this
        val display=runCatching { DualScreenManager(this).displayForScreen(screen) }.getOrNull() ?: return this
        return DualScreenCoordinator.companionOnDisplay(display)
            ?.takeIf { it.window.decorView.windowVisibility==View.VISIBLE } ?: this
    }

    internal fun showBottomScreenSettings(host: MainActivity) {
        if (!ready || showingCompanion || startMenu?.isShowing == true || OrbitThemeArtwork.screen(host) != "bottom") return
        if (!OrbitPalette.glass) { showSettingsWindow(host, bottomOnly = true); return }
        // The glow look lays the bottom screen's settings out as its other settings: a tab bar between L1 and R1,
        // rows on the left and the glass panel explaining the selected one.
        val menu = settingsMenuWindow(host, fullScreen = true, smoothSelection = true)
        val tabs = listOf("General", "Media", "Customisation")
        val toTabs = { if (!menu.focusSidebar()) menu.dialog.dismiss() }
        menu.sidebar(tabs, 0, slideIn = false, leave = { menu.dialog.dismiss() }) { index ->
            renderSettingsPage(menu, toTabs, bottomOnly = true, onlySection = tabs[index],
                windowTitle = if (index == 0) "Dual screen settings" else tabs[index])
        }
        updateSystemsMusic()
    }
    private fun showSettingsWindow(host: Activity, bottomOnly: Boolean, onlySection: String? = null,
        title: String? = null, links: (EmulatorSettings.MenuWindow, reopen: () -> Unit) -> List<SettingsLink> = { _, _ -> emptyList() }) {
        startMenu?.dismiss()
        val menu=settingsMenuWindow(host, fullScreen = true)
        lateinit var reopen: () -> Unit
        reopen = { renderSettingsPage(menu, menu.dialog::dismiss, bottomOnly, onlySection, title, links(menu, reopen)) }
        reopen()
        updateSystemsMusic()
    }
    private fun settingsMenuWindow(host: Activity, fullScreen: Boolean, smoothSelection: Boolean = false): EmulatorSettings.MenuWindow {
        val menu = EmulatorSettings.MenuWindow(host, fullScreen = fullScreen, smoothSelection = smoothSelection)
        startMenu = menu.dialog
        if (host !== this) {
            remoteSettingsDialog = menu.dialog
            remoteSettingsHost = host
        }
        menu.dialog.setOnDismissListener { settingsWindowClosed(menu.dialog) }
        // The game's video on the second screen stops while settings are open.
        DualScreenCoordinator.refreshMedia()
        return menu
    }
    private fun settingsWindowClosed(dialog:AlertDialog) {
        if(startMenu===dialog)startMenu=null
        if(remoteSettingsDialog===dialog) {
            remoteSettingsDialog=null
            remoteSettingsHost=null
            DualScreenCoordinator.restoreHostFocus()
        }
        updateSystemsMusic()
        if (activeTab == 0) {
            val focus = if (library) activeGameWheel() ?: deckLibrary ?: gameList ?: activeSplitGrid() else tabFocus[0]
            focus?.requestFocus()
        }
        DualScreenCoordinator.refreshMedia()
    }
    private fun rememberPage(destination:PageDestination) {
        val current=PageDestination(activeTab,activeTab==0 && library)
        if(current==destination)return
        if(pageHistory.lastOrNull()!=current)pageHistory.add(current)
        if(pageHistory.size>50)pageHistory.removeAt(0)
    }
    private fun returnToPreviousPage() {
        val previous=if(pageHistory.isNotEmpty())pageHistory.removeAt(pageHistory.lastIndex) else PageDestination(0)
        showPage(previous)
    }
    private fun navigateTab(tab: Int) {
        val destination=PageDestination(if (tab == 2) 0 else tab)
        rememberPage(destination)
        showPage(destination)
    }
    private fun showPage(destination:PageDestination) {
        pendingGameListSwitch = null
        activeGameWheel()?.endMotion()
        activeSplitTileMenu()?.close()
        activeSplitGrid()?.cancelMove()
        val tab=destination.tab
        artworkPanel?.pause();importedScene?.pause()
        currentFocus?.let { tabFocus[if(activeTab==0 && library)6 else activeTab] = it }
        if (tab != 0) discardPreparedArtwork()
        val closingMenu=startMenu?.takeIf { it.isShowing }
        activeTab = tab
        library = destination.library
        val slot=if(tab==0 && library)6 else tab
        // System views own their controller handlers; rebuild them after leaving a game list.
        val cached = tabViews[slot].takeUnless {
            slot==0 && nativeSystems==null && importedSystems==null && colorfulSystems==null && it?.findViewWithTag<View>("orbit-systems-grid")==null
        }
        if (cached != null) {
            if(slot==6)gameList=cached.findViewWithTag<View>("orbit-game-list") as? AbsListView
            present(cached)
            if (slot == 0) activeSplitGrid()?.let { grid ->
                val index = browsingSystems.indexOf(focusedBrowseSystem)
                if (index >= 0 && index != grid.selectedLibraryIndex) grid.selectLibrary(index)
                else preloadSplitGames(grid)
            }
            if(tab==3)themeGallery?.initialFocus?.requestFocus()
            else if (tabFocus[slot]?.requestFocus() != true) cached.requestFocus()
            if(slot==6) {
                artworkPanel?.show(system,games.getOrNull(gameCursor))
                importedScene?.showGame(games.getOrNull(gameCursor))
            }
        } else {
            val cursor=gameCursor
            render()
            if(slot==6)(activeGameWheel() ?: deckLibrary ?: gameList ?: activeSplitGrid())?.post { moveGameCursor(cursor) }
        }
        if(closingMenu!=null) {
            val destination=screenHost ?: window.decorView
            val finish=Runnable {
                if(closingMenu.isShowing) {
                    closingMenu.window?.setWindowAnimations(0)
                    closingMenu.dismiss()
                }
                if(!isDestroyed && activeTab==tab) {
                    if(tab==3)themeGallery?.initialFocus?.requestFocus()
                    else tabFocus[slot]?.requestFocus()
                }
            }
            // Keep the menu covering the old system frame until the destination is rendered.
            if(destination.isHardwareAccelerated) {
                destination.viewTreeObserver.registerFrameCommitCallback { runOnUiThread(finish) }
                destination.invalidate()
            } else destination.postOnAnimation(finish)
        }
    }
    private fun themeChanged(keepSettings:Boolean=false) {
        discardPreparedArtwork()
        gameLogos.cancelPreload()
        discardPreparedSplitGameView()
        nativeSystems=null
        homeView=null
        glowHome=null
        colorfulSystems?.destroy();colorfulSystems=null
        importedSystems?.destroy();importedSystems=null;importedScene?.destroy();importedScene=null
        for(slot in if(keepSettings)listOf(0,3,6) else listOf(0,2,6)) {
            tabViews.remove(slot)?.let { screenHost?.removeView(it) };tabFocus.remove(slot)
        }
        preloadKey=null;gamePreloader?.destroy();gamePreloader=null
        val slot=if(activeTab==0 && library)6 else activeTab
        tabViews[slot]?.let { present(it) } ?: if(activeTab==0)render() else Unit
        DualScreenCoordinator.refreshMedia(true)
    }
    private fun themeApplied(keepSettings:Boolean=false) {
        themeChanged(keepSettings)
        DualScreenCoordinator.themeApplied()
        HolidaySnow.update(this, resumed = true)
    }
    fun refreshGameMediaOptions() {
        if(ready && library)artworkPanel?.show(system,games.getOrNull(gameCursor))
        DualScreenCoordinator.refreshMedia()
    }
    internal fun refreshGameArtwork() = refreshTransferredMedia(everything = false)

    private fun onGameScraped() {
        if (!isDestroyed && !isFinishing && !showingCompanion) refreshTransferredMedia(everything = false)
        else {
            GameArtworkPanel.clearMediaCache()
            EsDeScene.clearMediaCache()
            DualScreenCoordinator.refreshMedia(true)
        }
    }
    /** [everything]: any game's artwork may have changed (a transfer), rather than only those saved since. */
    private fun refreshTransferredMedia(everything: Boolean = true) {
        discardPreparedArtwork()
        GameArtworkPanel.clearMediaCache(); EsDeScene.clearMediaCache(); if (everything) gameLogos.clear() else gameLogos.forgetChanged(); preloadKey = null; artPreparedFor = null
        artworkPanel?.show(system, games.getOrNull(gameCursor), true)
        importedScene?.showGame(games.getOrNull(gameCursor), true)
        refreshGameTiles()
        DualScreenCoordinator.refreshMedia(true)
    }
    fun mediaArtworkVisibilityChanged(themeId:String) {
        tabViews.remove(3)?.let { screenHost?.removeView(it) };tabFocus.remove(3)
        if(OrbitThemes.current().id!=themeId)return
        fun redraw(view:View) {
            view.invalidate()
            if(view is ViewGroup)for(i in 0 until view.childCount)redraw(view.getChildAt(i))
        }
        screenHost?.let(::redraw)
        DualScreenCoordinator.refreshMedia()
    }
    fun mediaArtworkChanged(themeId:String) {
        if(OrbitThemes.current().id==themeId)themeChanged(keepSettings=true)
        else {
            tabViews.remove(3)?.let { screenHost?.removeView(it) };tabFocus.remove(3)
        }
    }
    private fun renderThemesPage() {
        val gallery=ThemeGalleryPanel(this) {
            themeApplied()
        }
        themeGallery=gallery
        present(gallery.view);tabFocus[3]=gallery.initialFocus
        if(!warmingTabs)gallery.initialFocus.post { if(activeTab==3)gallery.initialFocus.requestFocus() }
    }
    /** A link added below a single settings section, such as artwork for the focused system or game. */
    private class SettingsLink(val title: String, val description: String, val section: String? = null,
        /** When set, the row shows its value in a drop-down box and A opens the list over the row. */
        val dropdown: Dropdown? = null,
        /** A picture Ember's settings panel shows while the row is selected. */
        val media: (() -> View)? = null, val open: () -> Unit = {})

    /** A drop-down's choices, which one is chosen, and what choosing does. */
    private class Dropdown(val items: List<String>, val selected: () -> Int, val choose: (Int) -> Unit)

    /**
     * Opens [dropdown]'s list over [row], the chosen item lying across the row's value box, as on the front end
     * the glow look follows. Up and Down move, A chooses and B closes; [chosen] runs after a choice.
     */
    private fun showDropdown(row: View, dropdown: Dropdown, chosen: () -> Unit) {
        val accent = OrbitThemes.current().accent
        val itemHeight = dp(44)
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = GradientDrawable().apply {
                setColor(if (GlowStyle.light) Color.argb(248, 243, 243, 245) else Color.argb(245, 34, 30, 33)); cornerRadius = dp(10).toFloat()
                setStroke(maxOf(1, dp(1)), Color.argb(60, 255, 255, 255))
            }
        }
        val popup = android.widget.PopupWindow(list, dp(240), android.view.ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            elevation = dp(12).toFloat()
            isOutsideTouchable = true
        }
        val current = dropdown.selected()
        // The press that opened the list lets go over it; only a press that also started in the list counts.
        var pressed = -1
        val items = dropdown.items.mapIndexed { index, label ->
            object : TextView(this) {
                private val bar = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = accent }
                override fun onDraw(canvas: android.graphics.Canvas) {
                    super.onDraw(canvas)
                    // The chosen item has a short bar of the accent colour at its left edge.
                    if (index == current) {
                        val half = height * 0.22f; val wide = dp(3).toFloat()
                        canvas.drawRoundRect(dp(4).toFloat(), height / 2f - half, dp(4) + wide, height / 2f + half, wide, wide, bar)
                    }
                }
            }.apply {
                text = label; textSize = 16f; setTextColor(GlowStyle.ink())
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), 0, dp(12), 0)
                isFocusable = true; isFocusableInTouchMode = true; isClickable = true
                defaultFocusHighlightEnabled = false
                fun paintState(focus: Boolean) {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(6).toFloat()
                        setColor(when { focus -> Color.argb(52, 255, 255, 255); index == current -> Color.argb(26, 255, 255, 255); else -> Color.TRANSPARENT })
                    }
                }
                paintState(false)
                setOnFocusChangeListener { _, focus -> paintState(focus) }
                setOnClickListener {
                    popup.dismiss()
                    if (index != current) { dropdown.choose(index); chosen() }
                }
                setOnKeyListener { view, keyCode, event ->
                    when (keyCode) {
                        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            if (event.action == KeyEvent.ACTION_DOWN) { if (event.repeatCount == 0) pressed = keyCode }
                            else if (event.action == KeyEvent.ACTION_UP && pressed == keyCode && !event.isCanceled) {
                                pressed = -1
                                if (keyCode == KeyEvent.KEYCODE_BUTTON_B) popup.dismiss() else view.performClick()
                            }
                            true
                        }
                        // Left and Right stay in the list rather than leaving it.
                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                        else -> false
                    }
                }
            }.also { list.addView(it, LinearLayout.LayoutParams(-1, itemHeight)) }
        }
        // The list's right edge meets the row's, and the chosen item lies across the row's middle, kept on screen.
        val at = IntArray(2).also(row::getLocationInWindow)
        val screen = resources.displayMetrics.heightPixels
        val total = items.size * itemHeight + dp(10)
        val x = at[0] + row.width - dp(240) - dp(12)
        val y = (at[1] + row.height / 2 - dp(5) - current.coerceAtLeast(0) * itemHeight - itemHeight / 2)
            .coerceIn(dp(8), (screen - total - dp(8)).coerceAtLeast(dp(8)))
        // The list takes focus, so it carries the full-screen flags too or Android's bars come back while it is open.
        @Suppress("DEPRECATION")
        list.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        popup.showAtLocation(row, Gravity.NO_GRAVITY, x, y)
        (items.getOrNull(current) ?: items.firstOrNull())?.requestFocus()
    }

    /**
     * [onlySection] shows one section on its own, without the category tabs, followed by [links].
     */
    private fun renderSettingsPage(popup:EmulatorSettings.MenuWindow?=null,back:()->Unit={},bottomOnly:Boolean=false,
        onlySection: String? = null, windowTitle: String? = null, links: List<SettingsLink> = emptyList()) {
        // Read as settings opens, the NeoAssets packs are there by the time their row is reached.
        if (!warmingTabs) NeoAssetsStore.warm(this)
        val single = onlySection != null
        val scrapingPage=popup==null && activeTab==4
        val topTabs = !scrapingPage
        val originalWideOptions = (popup?.activity ?: this).resources.configuration.screenWidthDp >= 680
        val pageTab=activeTab
        var pageCategory = when {
            bottomOnly || single -> 0
            scrapingPage -> scrapingCategory
            else -> settingsCategory
        }
        val mediaScreen = if (bottomOnly) "bottom" else "top"
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (topTabs) setPadding(dp(16), dp(8), dp(16), dp(8))
            else setPadding(dp(28), dp(12), dp(28), dp(12))
            setBackgroundColor(OrbitPalette.window)
        }
        if (scrapingPage) root.addView(text("Scraping", 24f).apply { typeface = Typeface.DEFAULT_BOLD })
        val categories = LinearLayout(this).apply { orientation = if (topTabs) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
        val sidebar = if (topTabs) null else ScrollView(this).apply { defaultFocusHighlightEnabled = false; addView(categories) }
        val detailScroll = ScrollView(this).apply {
            defaultFocusHighlightEnabled = false
            isFillViewport = topTabs
        }
        val detailHost=FrameLayout(this).apply { addView(detailScroll,FrameLayout.LayoutParams(-1,-1)) }
        if(popup==null) { if(!scrapingPage)settingsDetailView = detailHost else scrapingDetails=detailHost }
        // A whole page of settings fills the window; pages opened from it can open in Ember's glass panel.
        if (popup != null) root.tag = GlowDetailPanel.SETTINGS_PAGE
        val listDetail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (topTabs) setPadding(dp(12), dp(6), dp(12), dp(8))
            else setPadding(dp(20), dp(10), dp(20), dp(16))
            background = surface(OrbitPalette.detail)
        }
        detailScroll.addView(listDetail)
        /** Where option rows go: the list, or Ember's glass panel while a setting's own options are open in it. */
        var detail: LinearLayout = listDetail
        /** Ember's glass panel beside the list, where a setting's own options open, as Winhanced's do. */
        fun glassPanel(): GlowDetailPanel? =
            if (popup?.fullScreen == true && OrbitPalette.glass && topTabs && root.isAttachedToWindow) GlowDetailPanel.find(root.rootView) else null
        fun inPanel() = detail !== listDetail
        var listScrollY = 0
        /** Set while a row's page is being drawn into the panel as a preview. */
        var previewing = false
        var previewed: View? = null
        val previewTask = arrayOfNulls<Runnable>(1)
        if (sidebar == null) {
            val tabBar = HorizontalScrollView(this).apply {
                isFillViewport = true
                isHorizontalScrollBarEnabled = false
                defaultFocusHighlightEnabled = false
                addView(categories)
                if (single) visibility = View.GONE
            }
            root.addView(tabBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            root.addView(detailHost, LinearLayout.LayoutParams(-1, 0, 1f))
        } else {
            val columns = LinearLayout(this)
            columns.addView(sidebar, LinearLayout.LayoutParams(dp(245), -1).apply { rightMargin = dp(22) })
            columns.addView(detailHost, LinearLayout.LayoutParams(0, -1, 1f))
            root.addView(columns, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val scraperCategories = listOf("Account", "Scraping", "Scrape Mode", "Systems", "Region", "Languages", "Media types")
        val names = when {
            onlySection != null -> listOf(onlySection)
            bottomOnly -> listOf("General", "Media", "Customisation")
            scrapingPage -> scraperCategories
            else -> settingsCategories
        }
        val categoryButtons = mutableListOf<Button>()
        val optionRows = mutableListOf<View>()
        fun firstOption() = optionRows.firstOrNull { it.isEnabled && it.visibility == View.VISIBLE }
        fun scrollDetailToTop() {
            detailScroll.scrollTo(0, 0)
            // ScrollView captures its current offset when starting a fling.
            detailScroll.fling(0)
        }
        fun revealOption(row: View) {
            if (row === firstOption()) { if (inPanel()) glassPanel()?.nestedScroll?.scrollTo(0, 0) else scrollDetailToTop() }
            else row.requestRectangleOnScreen(android.graphics.Rect(0, 0, row.width, row.height), true)
        }
        var updatingCategory=false
        data class Choice(val title: String, val description: String = "", val value: String = "",
            val section: String? = null, val liveValue: (() -> String)? = null, val choose: () -> Unit)
        data class Subpage(val title: String, val back: () -> Unit, val choices: List<Choice>? = null,
            val description: String = "", val screenMediaTypes: Boolean = false)
        var returnFromSubpage: (() -> Unit)? = null
        /** Where B goes from the list itself, when the list is a page opened from another (the ROM folders). */
        var listBack: (() -> Unit)? = null
        var embeddedView: View? = null
        var embeddedFocus: View? = null
        var embeddedKeys: ((KeyEvent) -> Boolean)? = null
        var embeddedConfirmDown: Long? = null
        fun clearEmbeddedPage(keepShown: Boolean = false) {
            if (!keepShown) embeddedView?.let { (it.parent as? ViewGroup)?.removeView(it) }
            embeddedView = null
            embeddedFocus = null
            embeddedKeys = null
            embeddedConfirmDown = null
        }
        fun embedPage(content: View, back: () -> Unit, focus: View? = null, keys: (KeyEvent) -> Boolean = { false },
            title: String? = null, showBack: Boolean = true) {
            updatingCategory = true
            val panel = glassPanel()
            if (panel != null && (embeddedView?.hasFocus() == true || panel.hasFocus())) {
                listDetail.isFocusableInTouchMode = true; listDetail.requestFocus()
            }
            clearEmbeddedPage()
            returnFromSubpage = back
            // In Ember it opens in the glass panel beside the list, which stays as it was.
            if (panel == null) detailScroll.visibility = View.GONE
            else if (inPanel()) { detail = listDetail; panel.closeNested() }
            val frame = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                if (panel == null) background = surface(OrbitPalette.detail)
                if (showBack && panel == null) {
                    addView(LinearLayout(this@MainActivity).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(button("‹ Back", back), LinearLayout.LayoutParams(dp(120), dp(44)))
                        if (title != null) {
                            addView(text(title, 20f).apply { setPadding(dp(12), 0, dp(12), 0) },
                                LinearLayout.LayoutParams(0, -2, 1f))
                        }
                    })
                }
                (content.parent as? ViewGroup)?.removeView(content)
                addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
            }
            embeddedView = frame
            embeddedFocus = focus
            embeddedKeys = keys
            if (panel != null) panel.openView(title, frame) else detailHost.addView(frame, FrameLayout.LayoutParams(-1, -1))
            (focus ?: content).requestFocus()
            listDetail.isFocusableInTouchMode = false
            updatingCategory = false
        }
        /**
         * A row of the list has been selected. In Ember, a row that opens a page shows that page in the panel straight
         * away, as Winhanced does, while the list keeps the selection; A then moves into it. Any other row shows its
         * description there again.
         */
        /**
         * Closes the page open in Ember's panel where it stands, leaving the list as it is: its rows are the page's
         * rows again. Selecting a row in the list does this, as in Winhanced, however the selection got there.
         */
        fun closePanelPage(keepShown: Boolean = false) {
            clearEmbeddedPage(keepShown)
            returnFromSubpage = listBack
            glassPanel()?.closeNested(keepShown)
            if (inPanel()) {
                detail = listDetail
                optionRows.clear()
                optionRows.addAll((0 until listDetail.childCount).map(listDetail::getChildAt).filter { it.isFocusable })
            }
            listDetail.isFocusableInTouchMode = false
        }
        fun selectedInList(row: View, opens: (() -> Unit)?) {
            if (previewing) return
            if (inPanel() || embeddedView != null || returnFromSubpage !== listBack) {
                // Only a row of the list itself, chosen while the page in the panel no longer has the selection.
                if (row.parent !== listDetail || glassPanel()?.hasFocus() == true || embeddedView?.hasFocus() == true) return
                closePanelPage(keepShown = opens != null)
                previewed = null
                if (opens == null) glassPanel()?.show(row)
            }
            val panel = glassPanel() ?: return
            previewTask[0]?.let(row::removeCallbacks)
            previewTask[0] = null
            if (opens == null) {
                // A row with no page of its own: settings opens on the list.
                if (panel.nested || panel.held) { panel.closeNested(); panel.show(row) }
                previewed = null
                return
            }
            if (previewed === row && panel.nested) return
            // A moment's wait, so scrolling quickly past rows does not draw each one's page. The panel keeps what it
            // was showing until then, so the row's name, description and page all appear together.
            val task = Runnable {
                previewTask[0] = null
                if (!row.hasFocus() || previewing || inPanel() || embeddedView != null || returnFromSubpage !== listBack) {
                    if (panel.held) panel.closeNested()
                    return@Runnable
                }
                val rows = optionRows.toList()
                // The panel names the selected row while its page shows.
                panel.closeNested(); panel.show(row)
                previewing = true
                popup?.previewOnly = true
                try { opens() } catch (error: Exception) { android.util.Log.w("OrbitSettings", "Preview failed", error) }
                finally {
                    popup?.previewOnly = false
                    // What it drew stays in the panel; the list keeps the selection and its rows.
                    optionRows.clear(); optionRows.addAll(rows)
                    detail = listDetail
                    returnFromSubpage = listBack
                    embeddedView = null; embeddedFocus = null; embeddedKeys = null
                    previewed = row
                    if (!row.hasFocus()) row.requestFocus()
                    previewing = false
                    // Touched, the page opens properly first, as it does with A.
                    if (panel.nested) panel.preview = { row.performClick() }
                }
            }
            previewTask[0] = task
            // An empty panel, as on a tab just opened, has nothing to keep: its page is drawn straight away.
            if (panel.blank) row.post(task) else row.postDelayed(task, 90L)
        }
        fun showCategory(index: Int, enter: Boolean = false, restoreOption: Int? = null,
            romFoldersOption: Int? = null, subpage: Subpage? = null) {
            updatingCategory=true
            val sameCategory = pageCategory == index && optionRows.isNotEmpty() &&
                romFoldersOption == null && subpage == null && returnFromSubpage == null
            val panel = glassPanel()
            // In Ember a setting's own options open in the glass panel, and the list stays beside them.
            val nest = panel != null && subpage != null
            val leavingPanel = !nest && (inPanel() || panel?.nested == true)
            val focusedOption = optionRows.indexOfFirst { it.hasFocus() }
            // Keep focus from falling back to the category buttons while replacing option rows.
            listDetail.isFocusableInTouchMode = true
            if (focusedOption >= 0 || panel?.hasFocus() == true || embeddedView?.hasFocus() == true) listDetail.requestFocus()
            returnFromSubpage = subpage?.back
            if (!nest) listBack = null
            // Going back to the list, the page stays in sight until the row it belongs to has drawn it again.
            clearEmbeddedPage(keepShown = !nest && enter && panel?.nested == true)
            if (!scrapingPage) romLibraryScan?.onUpdate = null
            val previousScroll = if (sameCategory) detailScroll.scrollY else 0
            if (nest && !inPanel()) listScrollY = detailScroll.scrollY
            val previousCategory = pageCategory
            pageCategory = index
            if (scrapingPage) scrapingCategory=index
            else if (!bottomOnly && !single) settingsCategory=index
            if(!warmingTabs && activeTab==2)DualScreenCoordinator.refreshMedia()
            if(popup==null) { if(!scrapingPage)settingsCategoryView = categoryButtons.getOrNull(index) else scrapingSidebar=categoryButtons.getOrNull(index) }
            if (previousCategory != index || optionRows.isEmpty()) {
                categoryButtons.forEachIndexed { i, row ->
                    row.background = buttonSurface(i == index)
                }
            }
            if (nest) detail = panel!!.openRows(subpage!!.title)
            else {
                panel?.closeNested(keepShown = enter)
                detail = listDetail
                detail.removeAllViews()
                if (!leavingPanel) scrollDetailToTop()
            }
            detailScroll.visibility=View.VISIBLE
            optionRows.clear()
            val heading = when {
                subpage != null -> subpage.title
                romFoldersOption != null -> "ROM folders & scanner"
                else -> names[index]
            }
            if (!nest && (!topTabs || subpage != null || romFoldersOption != null)) {
                val headingText = text(heading, if (topTabs) 20f else 24f).apply { typeface = Typeface.DEFAULT_BOLD }
                if (subpage == null) detail.addView(headingText)
                else detail.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(headingText, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(button("‹ Back") { subpage.back() }.apply { isFocusable = false },
                        LinearLayout.LayoutParams(dp(112), dp(42)))
                })
            }
            var first: View? = null
            var linksShown = false
            fun option(title: String, description: String, value: String = "", compact: Boolean = false,
                /** Whether the row opens a page, which Ember shows in its panel as soon as the row is selected. */
                preview: Boolean = false, action: () -> Unit): LinearLayout {
                val row = object : LinearLayout(this) {
                    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                        // The console look keeps each description under its title, as its settings do.
                        if (topTabs && childCount == 2 && !OrbitPalette.filledRows) {
                            val wide = if (usesThorLayout) originalWideOptions
                                else MeasureSpec.getSize(widthMeasureSpec) >= dp(620)
                            orientation = if (wide) HORIZONTAL else VERTICAL
                            for (childIndex in 0 until childCount) {
                                (getChildAt(childIndex).layoutParams as LayoutParams).apply {
                                    width = if (wide) 0 else -1
                                    weight = if (wide) 1f else 0f
                                    marginEnd = if (wide && childIndex == 0) dp(12) else 0
                                }
                            }
                        }
                        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                    }
                }.apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    isFocusable = true; isFocusableInTouchMode = true; isClickable = true
                    defaultFocusHighlightEnabled = false
                    if (topTabs) {
                        minimumHeight = dp(if (compact) 44 else 48)
                        setPadding(dp(12), dp(4), dp(12), dp(4))
                    } else setPadding(dp(16), dp(10), dp(16), dp(10))
                    background = buttonSurface(false)
                    val label = if (value.isBlank()) title else "$title  ·  $value"
                    // The console look draws the value as a drop-down box or a switch at the row's right.
                    val titleView = if (OrbitPalette.filledRows) DeckRowLabel(this@MainActivity).apply {
                        text = label; textSize = 16f; setTextColor(GlowStyle.ink())
                    } else text(label, 16f)
                    val descriptionView = description.takeIf { it.isNotBlank() }?.let { text(it, 12f, muted) }
                    if (topTabs) {
                        titleView.setPadding(0, 0, 0, 0)
                        descriptionView?.setPadding(0, 0, 0, 0)
                    }
                    addView(titleView, LinearLayout.LayoutParams(-1, -2))
                    descriptionView?.let { addView(it, LinearLayout.LayoutParams(-1, -2)) }
                    // Beside the glow look's glass panel the row shows its state, and the panel says what it does.
                    // Rows open in the panel itself keep their descriptions.
                    if (OrbitPalette.glass && popup?.fullScreen == true && !inPanel()) descriptionView?.visibility = View.GONE
                    setOnFocusChangeListener { v, focus ->
                        v.background = buttonSurface(focus); titleView.invalidate()
                        if (focus) selectedInList(v, if (preview) action else null)
                    }
                    if (preview) GlowDetailPanel.pages[this] = true
                    setOnClickListener {
                        // Pressed before its page was drawn: the panel still names the row before it.
                        previewTask[0]?.let { task ->
                            removeCallbacks(task); previewTask[0] = null
                            glassPanel()?.let { it.closeNested(); it.show(this) }
                        }
                        action()
                    }
                }
                detail.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(if (compact) 2 else if (topTabs) 4 else 10) })
                optionRows.add(row)
                if (first == null) first = row
                return row
            }
            fun screenMediaOptions(options: List<GameMediaSettingsPanel.Option>, compact: Boolean = false) {
                options.forEach { mediaOption ->
                    lateinit var row: LinearLayout
                    fun label() = "${mediaOption.title}  ·  ${mediaOption.value()}"
                    fun updateDescription() {
                        if (compact) row.contentDescription = "${label()}. ${mediaOption.description}"
                    }
                    val description = if (compact) "" else mediaOption.description
                    row = option(mediaOption.title, description, mediaOption.value(), compact = compact) {
                        mediaOption.choose {
                            (row.getChildAt(0) as TextView).text = label()
                            updateDescription()
                        }
                    }
                    updateDescription()
                }
            }
            fun showChoices(title: String, parent: () -> Unit, choices: List<Choice>, description: String = "",
                focused: Int? = null) {
                showCategory(index, enter = true, restoreOption = focused, subpage = Subpage(title, parent, choices, description))
            }
            fun returnToParent(row: Int, parentPage: Subpage? = null): () -> Unit =
                { showCategory(index, enter = true, restoreOption = row, subpage = parentPage) }
            fun isCurrent(parent: () -> Unit): Boolean =
                activeTab == pageTab && root.isShown && returnFromSubpage === parent
            fun showSystemLogoOptions(spec: SystemSpec, parent: () -> Unit, focused: Int = 0) {
                val theme = OrbitThemes.current()
                val configured = spec.id in theme.systemLogos
                val choices = buildList {
                    add(Choice("Search artwork", "Find a logo for ${spec.title}.") {
                        val backToLogo: () -> Unit = { showSystemLogoOptions(spec, parent) }
                        ArtworkSearchPicker(this@MainActivity, "marquees", spec.title, emptySet()) { bytes ->
                            ThemeMediaSettings.applyDownloaded(this@MainActivity, theme, "systemLogo", emptySet(), spec, bytes) {
                                if (isCurrent(backToLogo) || isCurrent(parent)) backToLogo()
                            }
                        }.show(
                            embed = { content, focus, keys, back -> embedPage(content, back, focus, keys, "System logo · Search artwork") },
                            closePage = backToLogo
                        )
                    })
                    add(Choice("Choose from device", "Select a PNG, JPEG or WebP logo.") {
                        pickThemeImage { uri ->
                            if (uri != null) ThemeMediaSettings.setSystemLogo(this@MainActivity, theme, spec, uri) {
                                if (isCurrent(parent)) showSystemLogoOptions(spec, parent, 1)
                            }
                        }
                    })
                    if (configured) add(Choice("Remove system logo", "Go back to the default system artwork or name.") {
                        ThemeMediaSettings.setSystemLogo(this@MainActivity, theme, spec, null) {
                            if (isCurrent(parent)) showSystemLogoOptions(spec, parent, 1)
                        }
                    })
                }
                showChoices("System logo · ${spec.title}", parent, choices, if (configured) "Custom logo" else "Default", focused)
            }
            fun showArtworkImages(parent: () -> Unit, focused: Int? = null) {
                val theme = OrbitThemes.current()
                val choices = mutableListOf<Choice>()
                val screens = setOf(OrbitThemeArtwork.artworkScreen(this, mediaScreen, theme))
                val screen = screens.first()
                val everySystem = SystemCatalog.entries
                /** "Remove all …" for one artwork type, always shown in that type's own section. */
                fun removeAll(kind: String, label: String) {
                    val allRemoved = everySystem.all { spec -> when (kind) {
                        "hero" -> theme.heroRemoved(spec.id, screen)
                        "logo" -> theme.logoRemoved(spec.id)
                        else -> !theme.showSystemArtwork(spec.id, screen)
                    } }
                    val row = choices.size
                    choices += Choice("Remove all $label", "Hide $label for every system, including the bundled defaults.",
                        if (allRemoved) "All removed" else "") {
                        ThemeMediaSettings.setArtworkRemovedForAll(this, everySystem, kind, screen, true) {
                            if (isCurrent(parent)) showArtworkImages(parent, row)
                        }
                    }
                }
                val role = "hero"
                val title = "Hero image"
                val heroRow = choices.size
                fun update(focus: Int): () -> Unit = {
                    if (isCurrent(parent)) showArtworkImages(parent, focus)
                }
                choices += Choice("Search artwork", "Find and download an image sized for this screen.", section = title) {
                    val backToImages = { showArtworkImages(parent, heroRow) }
                    ArtworkSearchPicker(this, role, "", screens) { bytes ->
                        ThemeMediaSettings.applyDownloaded(this, theme, role, screens, null, bytes, update(heroRow))
                    }.show(
                        embed = { content, focus, keys, back -> embedPage(content, back, focus, keys, "$title · Search artwork") },
                        closePage = backToImages
                    )
                }
                choices += Choice("Choose from device", "Select a PNG, JPEG or WebP image for this screen.") {
                    pickThemeImage { uri ->
                        if (uri != null) ThemeMediaSettings.setImage(this, theme, role, screens, uri, update(heroRow + 1))
                    }
                }
                if (theme.artwork.any { it.role == role && it.screen in screens }) {
                    choices += Choice("Remove image", "Clear this image from this screen.") {
                        ThemeMediaSettings.setImage(this, theme, role, screens, null, update(heroRow + 1))
                    }
                }
                removeAll("hero", "hero images")
                val logosRow = choices.size
                choices += Choice("System logo", "Choose a logo for a system in your library.", section = "System artwork") {
                    val backToImages: () -> Unit = { showArtworkImages(parent, logosRow) }
                    fun showSystems(focus: Int? = null) {
                        val current = OrbitThemes.current()
                        val rows = populated.mapIndexed { row, spec ->
                            Choice(spec.title, value = if (spec.id in current.systemLogos) "Custom" else "") {
                                showSystemLogoOptions(spec, { showSystems(row) })
                            }
                        }
                        showChoices("System logos", backToImages, rows, if (rows.isEmpty()) "No systems in your library yet." else "", focus)
                    }
                    showSystems()
                }
                removeAll("system", "system images")
                removeAll("logo", "system logos")
                showChoices("Artwork images", parent, choices, focused = focused)
            }
            fun showAnimations(parent: () -> Unit, focused: Int? = null) {
                val view = TransitionSettings.View.GAMES
                val gameList = Choice("Game list", "Choose the transition and effects for the game list.",
                    pageTransitionLabels[pageTransition(view)]) {
                    val options = animationOptions(view).map { option ->
                        Choice(option.title, option.description, liveValue = option.value, choose = option.change)
                    }
                    showChoices("Game list animations", { showAnimations(parent, 0) }, options)
                }
                showChoices("Animations", parent, listOf(gameList), focused = focused)
            }
            fun heading(title: String) = detail.addView(
                // The glow look names its groups in small grey type, as Winhanced does.
                if (OrbitPalette.glass) text(title, 13f, muted).apply { setPadding(dp(2), dp(if (optionRows.isEmpty()) 4 else 16), 0, dp(4)) }
                else text(title, 18f).apply {
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, dp(if (optionRows.isEmpty()) 4 else 14), 0, dp(2))
                })
            /**
             * NeoAssets' downloadable system artwork packs. Ember lists them under Integrations, with the scraper, and
             * shows them in its panel as soon as the row is selected.
             */
            fun neoAssetsOption() {
                val title = "NeoAssets artwork packs"
                val packsRow = optionRows.size
                var row: View? = null
                var show = {}
                show = {
                    val parent = returnToParent(packsRow, subpage)
                    fun gallery(packs: List<NeoAssetsStore.Pack>) {
                        NeoAssetsStore.saveAll(this)
                        val gallery = neoAssetsGallery(packs, parent) { folder ->
                            // Ember's Start scraping row, first in the list, shows the download's progress beside it.
                            if (OrbitPalette.glass && subpage == null) showCategory(index, enter = true, restoreOption = 0)
                            else showCategory(index, enter = true, subpage = Subpage("Scraping", parent))
                            scraperPanel().downloadPack(folder)
                        }
                        embedPage(gallery.view, gallery::back, gallery.initialFocus, gallery::handle, title)
                    }
                    val ready = NeoAssetsStore.packs
                    if (ready != null) gallery(ready)
                    else {
                        // It holds the selection: with nothing to select here, Android gave it to another row of the
                        // list, which closed this page and opened that row's instead.
                        val loading = text("Loading packs…", 15f).apply {
                            isFocusable = true; isFocusableInTouchMode = true; defaultFocusHighlightEnabled = false
                        }
                        embedPage(loading, parent, loading, title = title)
                        NeoAssetsStore.load(this) { result ->
                            val shown = row
                            if (loading.isAttachedToWindow) result.onSuccess { packs ->
                                if (embeddedView != null && embeddedView === loading.parent) gallery(packs)
                                else if (shown != null && previewed === shown && shown.hasFocus()) {
                                    // Still only previewed: drawn again, now with the packs.
                                    previewed = null
                                    selectedInList(shown, show)
                                }
                            }.onFailure { loading.text = "Could not load the packs. ${it.message.orEmpty()}".trim() }
                        }
                    }
                }
                row = option(title, "Browse downloadable system artwork packs.", preview = OrbitPalette.glass) { show() }
            }
            /** Where media comes from. What each screen shows is set on that screen's own settings. */
            fun mediaLibraryOptions() {
                heading("Media library")
                if (!OrbitPalette.glass) neoAssetsOption()
                val transferRow = optionRows.size
                option("Media transfer", "Copy or move media from NeoStation, your personal NeoStation build or ES-DE into Retro Cove.", preview = true) {
                    mediaTransferBack = returnToParent(transferRow, subpage)
                    val panel = mediaTransferPanel ?: MediaTransferPanel(
                        this, { populated }, { mediaTransferBack?.invoke() }, { refreshTransferredMedia() }
                    ) { picker -> startActivityForResult(picker, 151, popupLaunchOptions()) }.also { mediaTransferPanel = it }
                    panel.restyle()
                    embedPage(panel.view, panel::back, panel.initialFocus)
                }
            }
            val section = subpage?.title ?: names[index]
            fun redrawSection() {
                val focused = optionRows.indexOfFirst { it.hasFocus() }.takeIf { it >= 0 && subpage != null }
                showCategory(index, enter = true, subpage = subpage, restoreOption = focused)
            }
            /** A link's row; one with a drop-down shows its value in a box and opens its list over the row. */
            fun linkOption(link: SettingsLink) {
                val dropdown = link.dropdown
                lateinit var row: LinearLayout
                row = option(link.title, link.description, dropdown?.let { it.items.getOrNull(it.selected()) }.orEmpty(), preview = dropdown == null) {
                    // A choice changes the row's value where it stands, so the page keeps its place rather than being rebuilt.
                    if (dropdown != null) showDropdown(row, dropdown) {
                        val value = dropdown.items.getOrNull(dropdown.selected()).orEmpty()
                        (row.getChildAt(0) as? TextView)?.text = if (value.isBlank()) link.title else "${link.title}  ·  $value"
                        GlowDetailPanel.find(row.rootView)?.show(row)
                    } else link.open()
                }
                link.media?.let { GlowDetailPanel.media[row] = it }
            }
            fun openingTransitionOption() {
                val transitionRow = optionRows.size
                option("Opening a game list", "Choose the transition between Systems and a game list.",
                    pageTransitionLabels[pageTransition(TransitionSettings.View.GAMES)], preview = true) {
                    val choices = animationOptions(TransitionSettings.View.GAMES).map { option ->
                        Choice(option.title, option.description, liveValue = option.value, choose = option.change)
                    }
                    showChoices("Opening a game list", returnToParent(transitionRow), choices)
                }
            }
            fun displayOption() {
                val displayRow = optionRows.size
                option("Display", "See screen sizes, set the refresh rate and choose where settings open.", preview = true) {
                    showCategory(index, enter = true, subpage = Subpage("Display", returnToParent(displayRow)))
                }
            }
            fun artworkLinks() {
                val imagesRow = optionRows.size
                option("Hero image & system logos", "Set the hero image and choose or remove system logos and images.", preview = true) {
                    showArtworkImages(returnToParent(imagesRow))
                }
            }
            fun showCollections() {
                fun showCollectionsHome() = showCategory(index, enter = true, restoreOption = 0, subpage = subpage)
                fun showList(id: String, focused: Int? = null) {
                    val collection = CustomCollections.list(this).firstOrNull { it.id == id } ?: return
                    val titles = systems.associateBy { it.id }
                    val gameIndex = collection.games.map { it.systemId }.distinct().associateWith { systemId ->
                        pages[systemId]?.games.orEmpty().associateBy { it.uri.toString() }
                    }
                    val choices = buildList {
                        add(Choice("Rename collection") {
                            editFields("Rename collection", listOf(InputField("Collection name", collection.name))) { values ->
                                CustomCollections.rename(this@MainActivity, id, values.single())
                                showList(id, 0)
                            }
                        })
                        add(Choice("Delete collection") {
                            showChoices("Delete collection?", { showList(id, 1) }, listOf(
                                Choice("Keep collection") { showList(id, 1) },
                                Choice("Delete ${collection.name}") {
                                    runCatching { CustomCollections.delete(this@MainActivity, id) }
                                        .onSuccess { showCollectionsHome() }.onFailure(::showDataError)
                                }
                            ), "Your ROMs and artwork stay in the library.")
                        })
                        collection.games.forEachIndexed { position, entry ->
                            val spec = titles[entry.systemId]
                            val game = gameIndex[entry.systemId]?.get(entry.uri)
                            add(Choice(game?.title ?: entry.title, spec?.title ?: entry.systemId,
                                if (game == null) "Unavailable" else "", if (position == 0) "Games" else null) {
                                val actions = buildList {
                                    if (spec != null && game != null) add(Choice("Launch game") {
                                        chooseEmulator(game, spec = spec)
                                    })
                                    add(Choice("Remove from collection") {
                                        runCatching { CustomCollections.setMember(this@MainActivity, id, entry, false) }
                                            // Focus the game that takes its place (or the one before, if it was last).
                                        .onSuccess { showList(id, if (collection.games.size > 1) 2 + minOf(position, collection.games.size - 2) else 0) }
                                        .onFailure(::showDataError)
                                    })
                                }
                                showChoices(game?.title ?: entry.title, { showList(id, position + 2) }, actions,
                                    if (game == null) "Scan the ROM folder to make this game available again." else spec?.title.orEmpty())
                            })
                        }
                    }
                    showChoices(collection.name, { showCollectionsHome() }, choices,
                        if (collection.games.isEmpty()) "Add games from Game Settings → Customisation → Collections." else "", focused)
                }

                option("New collection", "Create a named list of games from any system.") {
                    editFields("New collection", listOf(InputField("Collection name"))) { values ->
                        CustomCollections.create(this, values.single())
                        showCollectionsHome()
                    }
                }
                val collections = CustomCollections.list(this)
                if (collections.isEmpty()) detail.addView(text("Add games from Game Settings → Customisation → Collections.", 14f, muted))
                collections.forEach { collection ->
                    option(collection.name, "", "${collection.games.size} games") { showList(collection.id) }
                }
            }

            fun showRetroAchievements() {
                val account = RetroAchievements.account(this)
                val connectionRow = optionRows.size
                option("Account", "Enter your RetroAchievements username and Web API key.", account?.username.orEmpty()) {
                    editFields("RetroAchievements account", listOf(
                        InputField("Username", account?.username.orEmpty()),
                        InputField("Web API key", account?.key.orEmpty(), secret = true)
                    )) { values ->
                        val (username, key) = values
                        require(username.isNotBlank() && key.isNotBlank()) { "Enter your username and Web API key." }
                        RetroAchievements.save(this, RetroAchievements.Account(username, key))
                        showCategory(index, enter = true, restoreOption = connectionRow)
                    }
                }
                option("Get a Web API key", "Open the RetroAchievements control panel.") {
                    openRetroAchievements(RetroAchievements.ACCOUNT_URL)
                }
                if (account == null) return

                fun <T> load(title: String, back: () -> Unit, retry: () -> Unit, fetch: () -> T, display: (T) -> Unit) {
                    showChoices(title, back, emptyList(), "Loading…")
                    retroAchievementsWorker.execute {
                        val result = runCatching(fetch)
                        runOnUiThread {
                            if (!isDestroyed && isCurrent(back)) result.fold(display) {
                                val message = (it as? RetroAchievements.RequestError)?.message
                                    ?: "Couldn’t load RetroAchievements. Check your connection and try again."
                                showChoices(title, back, listOf(Choice("Retry", choose = retry)), message)
                            }
                        }
                    }
                }
                fun profile(back: () -> Unit) {
                    load("Profile", back, { profile(back) }, { RetroAchievements.profile(account) }) { profile ->
                        showChoices(profile.name, back, listOf(
                            Choice("Refresh") { profile(back) }
                        ), "${profile.points} hardcore points · ${profile.softcorePoints} softcore points")
                    }
                }
                fun recent(back: () -> Unit) {
                    load("Recent unlocks", back, { recent(back) }, { RetroAchievements.recent(account) }) { unlocks ->
                        val rows = unlocks.map { unlock ->
                            Choice(unlock.title, "${unlock.game} · ${unlock.points} points",
                                if (unlock.hardcore) "Hardcore" else "Softcore") {
                                openRetroAchievements("https://retroachievements.org/achievement/${unlock.id}")
                            }
                        }
                        showChoices("Recent unlocks", back, rows + Choice("Refresh") { recent(back) },
                            if (rows.isEmpty()) "No achievements unlocked in the last 24 hours." else "Unlocks in the last 24 hours.")
                    }
                }
                fun progress(back: () -> Unit, offset: Int = 0) {
                    load("Game progress", back, { progress(back, offset) },
                        { RetroAchievements.progress(account, offset) }) { page ->
                        val rows = buildList {
                            page.games.forEach { game ->
                                add(Choice(game.title, "${game.system} · ${game.earned}/${game.total} softcore · ${game.hardcore}/${game.total} hardcore") {
                                    openRetroAchievements("https://retroachievements.org/game/${game.id}")
                                })
                            }
                            if (offset > 0) add(Choice("Previous games") {
                                progress(back, offset - RetroAchievements.PAGE_SIZE)
                            })
                            if (page.games.isNotEmpty() && offset + page.games.size < page.total) {
                                add(Choice("More games") { progress(back, offset + RetroAchievements.PAGE_SIZE) })
                            }
                            add(Choice("Refresh") { progress(back, offset) })
                        }
                        val summary = if (page.games.isEmpty()) "No game progress to display."
                            else "${offset + 1}–${offset + page.games.size} of ${page.total} games"
                        showChoices("Game progress", back, rows, summary)
                    }
                }
                fun row(title: String, description: String, open: (() -> Unit) -> Unit) {
                    val position = optionRows.size
                    option(title, description) { open(returnToParent(position)) }
                }
                row("Profile", "View your points.", ::profile)
                row("Recent unlocks", "View achievements earned in the last 24 hours.", ::recent)
                row("Game progress", "Browse achievement progress by game.") { progress(it) }
                option("Disconnect", "Remove the saved RetroAchievements account from Retro Cove.") {
                    RetroAchievements.save(this, null)
                    showCategory(index, enter = true, restoreOption = connectionRow)
                }
            }

            val subpageChoices = subpage?.choices
            if (subpageChoices != null) {
                if (subpage.description.isNotBlank()) detail.addView(text(subpage.description, 14f, muted))
                val liveLabels = mutableListOf<Pair<TextView, () -> String>>()
                subpageChoices.forEach { choice ->
                    choice.section?.let { sectionTitle ->
                        detail.addView(text(sectionTitle, 18f).apply {
                            typeface = Typeface.DEFAULT_BOLD
                            setPadding(0, dp(if (optionRows.isEmpty()) 4 else 16), 0, dp(2))
                        })
                    }
                    val liveValue = choice.liveValue
                    if (liveValue == null) {
                        option(choice.title, choice.description, choice.value, action = choice.choose)
                    } else {
                        val row = option(choice.title, choice.description, liveValue()) {
                            choice.choose()
                            if (isCurrent(subpage.back)) {
                                liveLabels.forEach { (label, read) ->
                                    val updated = read()
                                    if (label.text.toString() != updated) label.text = updated
                                }
                            }
                        }
                        liveLabels += (row.getChildAt(0) as TextView) to { "${choice.title}  ·  ${liveValue()}" }
                    }
                }
            } else if (subpage?.screenMediaTypes == true) {
                screenMediaOptions(GameMediaSettingsPanel.options(this, mediaScreen, ::refreshGameMediaOptions).drop(1))
            } else if (romFoldersOption != null || (nest && subpage?.title == "ROM folders & scanner")) {
                // Ember opens it in its panel, beside the list; the other looks give it the page.
                fun openRomFolders(focused: Int? = null) {
                    if (nest) showCategory(index, enter = true, restoreOption = focused, subpage = subpage)
                    else showCategory(index, enter = true, romFoldersOption = romFoldersOption)
                }
                val scanner = libraryScanner()
                val status = text(scanner.status, 14f, muted)
                fun showRomFolders() {
                    if (activeTab == pageTab && root.isShown && status.parent === detail) openRomFolders()
                }
                if (!nest) {
                    returnFromSubpage = { showCategory(index, enter = true, restoreOption = romFoldersOption) }
                    listBack = returnFromSubpage
                    option("Back", "Return to Library.") { returnFromSubpage?.invoke() }
                    first = null
                }
                detail.addView(status)
                val add = option("Add ROM folder", "Choose a global folder. Retro Cove will look for system folders inside it.") {
                    if (!scanner.busy) pickRomFolder { uri ->
                        if (uri != null) runCatching { repository.addCollectionRoot(uri) }
                            .onSuccess { showRomFolders(); scanner.start() }
                            .onFailure { showDataError(it) }
                    }
                }
                val scan = option("Scan all games", "Scan your global ROM folders and update the library.") { scanner.start() }
                val cancel = option("Cancel scan", "Stop scanning and keep the results found so far.") { scanner.cancel() }
                val folders = repository.collectionRoots().map { uri ->
                    val path = runCatching { android.provider.DocumentsContract.getTreeDocumentId(uri) }.getOrDefault(uri.toString())
                    val folderRow = optionRows.size
                    option("ROM folder · $path", "Remove this folder from automatic discovery.") {
                        val backToFolders = { openRomFolders(folderRow) }
                        showChoices("Remove ROM folder?", backToFolders, listOf(
                            Choice("Keep folder", choose = backToFolders),
                            Choice("Remove folder reference") {
                                runCatching { repository.removeCollectionRoot(uri) }
                                    .onSuccess { openRomFolders() }.onFailure { showDataError(it) }
                            }
                        ), "$path\n\nExisting system assignments and ROM files are kept.")
                    }
                }
                val notes = text("", 13f, muted).apply { visibility = View.GONE }
                val scanDetails = option("Scan details", "Show the scanned systems and any folder errors.") {
                    notes.visibility = if (notes.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                }
                detail.addView(notes)
                fun updateScanner() {
                    status.text = scanner.status
                    if (scanner.busy) {
                        cancel.visibility = View.VISIBLE
                        // In the panel it stays selectable while cancelling: losing the selection there closes the page.
                        cancel.isEnabled = nest || !scanner.cancelling
                        if (add.hasFocus() || scan.hasFocus() || scanDetails.hasFocus() || folders.any { it.hasFocus() }) cancel.requestFocus()
                        add.visibility = View.GONE
                        scan.visibility = View.GONE
                    } else {
                        add.visibility = View.VISIBLE
                        scan.visibility = View.VISIBLE
                        if (cancel.hasFocus()) scan.requestFocus()
                        cancel.visibility = View.GONE
                    }
                    folders.forEach { it.visibility = add.visibility }
                    scanDetails.visibility = if (scanner.details.isEmpty()) View.GONE else View.VISIBLE
                    if (scanner.details.isEmpty()) notes.visibility = View.GONE
                    else notes.text = scanner.details.joinToString("\n")
                }
                scanner.onUpdate = ::updateScanner
                updateScanner()
                first = if (scanner.busy) cancel else add
            } else for (part in settingsParts(section, bottomOnly)) when (part) {
                "Collections" -> showCollections()
                "RetroAchievements" -> {
                    // Under Ember's Integrations tab it follows the scraper, so it gets its own heading.
                    if (part != section) heading("RetroAchievements")
                    showRetroAchievements()
                }
                "Controller" -> {
                    heading("Shortcuts")
                    val shortcutsOn = SelectShortcuts.enabled(this)
                    val serviceOn = SelectShortcuts.serviceOn(this)
                    option(SelectShortcuts.TITLE, SelectShortcuts.ABOUT + if (serviceOn) "" else " " + SelectShortcuts.NEEDS_SERVICE,
                        if (shortcutsOn) "On" else "Off") {
                        runCatching { UserDataStore.put(this, "settings", SelectShortcuts.KEY, if (shortcutsOn) 0 else 1) }
                            .onSuccess {
                                redrawSection()
                                // Switched on without Android's permission: its page, to turn Orbit's service on.
                                if (!shortcutsOn && !SelectShortcuts.serviceOn(this)) runCatching {
                                    startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS), popupLaunchOptions())
                                }
                            }.onFailure { showDataError(it) }
                    }
                }
                "PC Game Streaming" -> detail.addView(text("Retro Cove has nothing to set here yet.", 16f, muted))
                "General" -> if (bottomOnly) {
                    val dockEnabled = AppDock.enabled(this)
                    option("App dock", "Show the app dock on the bottom screen.", if (dockEnabled) "On" else "Off") {
                        runCatching { UserDataStore.put(this, "settings", "appDockEnabled", if (dockEnabled) 0 else 1) }
                            .onSuccess { DualScreenCoordinator.refreshBottomControls(); redrawSection() }
                            .onFailure(::showDataError)
                    }
                }
                "Library" -> {
                    val romFoldersRow = optionRows.size
                    option("ROM folders & scanner", "Add global ROM folders and scan your collection.", preview = true) {
                        if (glassPanel() == null) showCategory(index, enter = true, romFoldersOption = romFoldersRow)
                        else showCategory(index, enter = true, subpage = Subpage("ROM folders & scanner", returnToParent(romFoldersRow)))
                    }
                    val startup = UserDataStore.int(this, "scanOnStartup", 1) != 0
                    option("Scan on startup", "Refresh saved ROM folders when Retro Cove starts.", if (startup) "On" else "Off") {
                        runCatching { UserDataStore.put(this, "settings", "scanOnStartup", if (startup) 0 else 1) }
                            .onSuccess { redrawSection() }.onFailure { showDataError(it) }
                    }
                    val collectionsRow = optionRows.size
                    option("Collections", "Browse and manage your custom game collections.", preview = true) {
                        showCategory(index, enter = true, subpage = Subpage("Collections", returnToParent(collectionsRow)))
                    }
                }
                "System" -> {
                    // The glow look shows the display on its Performance tab.
                    if (!OrbitPalette.glass) displayOption()
                    // The app dock's switch is with the bottom screen's own settings.
                    val isHome = HomeRole.isDefault(this)
                    option("Default home app", "Use Retro Cove when you press Home. Android asks you to confirm.",
                        if (isHome) "Retro Cove" else "Not set") { if (!isHome) HomeRole.request(this) else startActivity(Intent(android.provider.Settings.ACTION_HOME_SETTINGS)) }
                    option("User data folder", UserDataStore.accessError ?: "Move your Retro Cove settings and media to another folder. Now: ${UserDataStore.locationLabel(this)}") {
                        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                        ), 101, popupLaunchOptions())
                    }
                    option("Run setup again", "Go through the welcome setup again: data folder, look, games, artwork and home screen. Nothing is reset; B on the first page closes it.") {
                        // It opens as on a first start: the TV switching on to the chime, then rising into the welcome.
                        StartupChime.play(this)
                        showWelcomeSetup(intro = introLength)
                    }
                    option("Exit Retro Cove", "Close Retro Cove on both screens.") { exitOrbit() }
                }
                "Display" -> {
                    val refresh = FrontendRefreshRate.selected(this)
                    option("Refresh rate", "Press A to switch between 60 and 120 Hz.", "$refresh Hz") {
                        val rate = if (refresh == 60) 120 else 60
                        if (!FrontendRefreshRate.supported(this, rate)) {
                            Toast.makeText(this, "$rate Hz is not supported on this display", Toast.LENGTH_SHORT).show()
                        } else runCatching {
                            FrontendRefreshRate.save(this, rate)
                            FrontendRefreshRate.apply(this)
                        }.onSuccess { redrawSection() }.onFailure { showDataError(it) }
                    }
                    val shortcutScreen = UserDataStore.cachedString("settings", "settingsShortcutScreen")
                    val shortcutLabel = shortcutScreen?.let(GameLaunchDisplay::label) ?: "Follow tile"
                    option("Settings shortcut display", "Choose where Start and Select open settings.", shortcutLabel) {
                        val next = when (shortcutScreen) {
                            null -> "top"
                            "top" -> "bottom"
                            else -> null
                        }
                        runCatching { UserDataStore.put(this, "settings", "settingsShortcutScreen", next) }
                            .onSuccess { redrawSection() }.onFailure(::showDataError)
                    }
                    val sizesRow = optionRows.size
                    option("Display sizes", "See the detected resolution of each screen.", preview = true) {
                        showCategory(index, enter = true,
                            subpage = Subpage("Display sizes", returnToParent(sizesRow, subpage)))
                    }
                }
                "Display sizes" -> {
                    val displays = DualScreenManager(this).displays().sortedBy { it.displayId }
                    val bottomId = displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }?.displayId
                    for (display in displays) {
                        val title = when {
                            displays.size == 1 -> "Screen"
                            display.displayId == Display.DEFAULT_DISPLAY -> "Top screen"
                            display.displayId == bottomId -> "Bottom screen"
                            else -> display.name
                        }
                        val mode = display.mode
                        detail.addView(text("$title  ·  ${mode.physicalWidth} × ${mode.physicalHeight} px", 16f))
                    }
                    if (displays.isEmpty()) detail.addView(text("No displays detected.", 16f))
                }
                "Customisation" -> artworkLinks()
                "Appearance" -> {
                    heading("Theme")
                    val theme = OrbitThemes.current()
                    if (OrbitPalette.glass && popup != null) {
                        // Winhanced's Theme panel: a background and an accent colour for Ember, chosen in the panel.
                        val coloursRow = optionRows.size
                        val colours = { focus: Int ->
                            val parent = returnToParent(coloursRow, subpage)
                            val picker = GlowColourPicker(this, focus, { background, accent ->
                                val was = OrbitThemes.current()
                                val wasInk = GlowStyle.ink()
                                runCatching { GlowColours.choose(this, background, accent) }.onFailure { showDataError(it) }.onSuccess {
                                    themeApplied(keepSettings = true)
                                    // The page takes the new colours where it stands, so nothing moves under the swatches.
                                    val now = OrbitThemes.current()
                                    popup.dialog.window?.decorView?.let { recolourText(it, mapOf(wasInk to GlowStyle.ink(), was.muted to now.muted, was.accent to now.accent)) }
                                    optionRows.forEach { row -> row.background = buttonSurface(row.hasFocus()) }
                                    optionRows.firstOrNull { ((it as? ViewGroup)?.getChildAt(0) as? TextView)?.text?.startsWith("Theme background") == true }
                                        ?.let { ((it as ViewGroup).getChildAt(0) as TextView).text = "Theme background  ·  › " + GlowColours.summary(this) }
                                    popup.restyle()
                                }
                            })
                            embedPage(picker.view, parent, picker.focusView, picker::handle, "Theme background", showBack = false)
                        }
                        option("Theme background", "Pick a background and accent colour for Retro Cove. They apply to the Ember look only.",
                            "› " + GlowColours.summary(this), preview = true) { colours(0) }
                    }
                    val themesRow = optionRows.size
                    option("Themes", "Open the theme gallery to preview, apply or create a theme.", if (OrbitPalette.glass) "› " + theme.name else theme.name, preview = true) {
                        val parent = returnToParent(themesRow)
                        val gallery = ThemeGalleryPanel(this, columns = 2, exit = parent) { themeApplied(keepSettings = true) }
                        embedPage(gallery.view, { if (!gallery.back()) parent() }, gallery.initialFocus,
                            gallery::handleNavigation, showBack = false)
                    }
                    val musicOn = UserDataStore.int(this, "systemsMusic", 1) != 0
                    option("Background music", "Play music while browsing Systems.", if (musicOn) "On" else "Off") {
                        runCatching { UserDataStore.put(this, "settings", "systemsMusic", if (musicOn) 0 else 1) }
                            .onSuccess { updateSystemsMusic(); redrawSection() }.onFailure { showDataError(it) }
                    }
                    val chimeOn = StartupChime.enabled(this)
                    option("Startup chime", "Play a short chime as the logo switches on when Retro Cove opens.", if (chimeOn) "On" else "Off") {
                        StartupChime.setEnabled(this, !chimeOn); redrawSection()
                    }
                    // Animations, with the page transition beside the others.
                    links.forEach { link ->
                        link.section?.let(::heading)
                        linkOption(link)
                    }
                    linksShown = true
                    if (!OrbitPalette.glass) openingTransitionOption()
                    if (OrbitPalette.glass) {
                        heading("Weather")
                        val snowOn = HolidaySnow.enabled(this)
                        option(HolidaySnow.TITLE, HolidaySnow.ABOUT, if (snowOn) "On" else "Off") {
                            runCatching { UserDataStore.put(this, "settings", HolidaySnow.KEY, if (snowOn) 0 else 1) }
                                .onSuccess { HolidaySnow.update(this, resumed = true); redrawSection() }.onFailure { showDataError(it) }
                        }
                    }
                }
                // The glow look's Performance tab: how Orbit moves, and the display it draws on.
                "Performance" -> {
                    // Pulse tunes the Thor's clocks, fan and frame cap through its own privileged shell, which Orbit
                    // has no way to do, so its settings are reached by opening it; Back returns here.
                    heading("Pulse")
                    val pulse = runCatching {
                        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                            .setPackage(PULSE_PACKAGE), 0).firstOrNull()
                    }.getOrNull()
                    val pulseVersion = pulse?.let { runCatching { packageManager.getPackageInfo(PULSE_PACKAGE, 0).versionName }.getOrNull() }
                    option("Pulse", if (pulse != null) "Tune the Thor's CPU and GPU clocks, fan curve, AutoTDP, frame cap and " +
                        "per-game profiles. Pulse applies them itself; A opens it, and Back comes back here." +
                        (pulseVersion?.let { " Pulse $it is installed." } ?: "")
                        else "Install Pulse to tune the Thor's clocks, fan curve, AutoTDP and frame cap from here.") {
                        if (pulse != null) AppDock.launchApp(this, android.content.ComponentName(pulse.activityInfo.packageName, pulse.activityInfo.name))
                        else Toast.makeText(this, "Pulse is not installed", Toast.LENGTH_SHORT).show()
                    }
                    heading("Animations")
                    links.forEach { link -> linkOption(link) }
                    linksShown = true
                    openingTransitionOption()
                    heading("Display")
                    displayOption()
                }
                // The glow look's Updates & Support tab ends with the device, as Winhanced's does.
                "Device" -> {
                    heading("Device information")
                    val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
                    listOf("Manufacturer" to android.os.Build.MANUFACTURER, "Model" to android.os.Build.MODEL,
                        "Android" to android.os.Build.VERSION.RELEASE, "Retro Cove" to version).forEach { (name, value) ->
                        detail.addView(text("$name:  $value", 15f).apply { setPadding(dp(2), dp(2), 0, dp(2)) })
                    }
                }
                "Artwork & media" -> {
                    heading("Theme artwork")
                    artworkLinks()
                    mediaLibraryOptions()
                }
                "Account" -> {
                    val providerPreferences=getSharedPreferences("scraper_credentials",0)
                    val providers=listOf("ScreenScraper","SteamGridDB","TheGamesDB","NeoAssets")
                    val provider=providerPreferences.getString("scrape.provider","ScreenScraper") ?: "ScreenScraper"
                    option("Scraper provider","Choose the service used by Start scraping.",provider) {
                        providerPreferences.edit().putString("scrape.provider",providers[(providers.indexOf(provider)+1)%providers.size]).apply()
                        redrawSection()
                    }
                    detail.addView(text("Logins & API keys", 24f).apply {
                        typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(24), 0, dp(5))
                    })
                    listOf("ScreenScraper", "SteamGridDB", "TheGamesDB").forEach { provider ->
                        detail.addView(text(provider, 21f).apply {
                            typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(20), 0, dp(5))
                        })
                        val credentials = getSharedPreferences("scraper_credentials", 0)
                        if (provider != "NeoAssets") {
                            if (provider == "ScreenScraper" && ScraperCredentials.hasDeveloperAccount)
                                detail.addView(text("Developer connection configured. Add your personal ScreenScraper account below if needed.", 13f, muted))
                            val fields = if (provider == "ScreenScraper" && ScraperCredentials.hasDeveloperAccount) listOf(
                                "username" to "Username", "password" to "Password"
                            ) else if (provider == "ScreenScraper") listOf(
                                "developerId" to "Developer ID", "developerPassword" to "Developer password",
                                "username" to "Username", "password" to "Password"
                            ) else listOf("apiKey" to "API key")
                            val editors = fields.map { (key, title) ->
                                detail.addView(text(title, 13f, muted))
                                val editor = EditText(this).apply {
                                    isSingleLine = true; textSize = 16f; setTextColor(GlowStyle.ink()); keepKeyboardInline()
                                    inputType = android.text.InputType.TYPE_CLASS_TEXT or
                                        if (key.contains("password", true) || key == "apiKey") android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                                        else android.text.InputType.TYPE_TEXT_VARIATION_NORMAL
                                    setText(credentials.getString("$provider.$key", ""))
                                    hint = title; setHintTextColor(muted)
                                }
                                detail.addView(editor, LinearLayout.LayoutParams(-1, dp(52)))
                                optionRows.add(editor)
                                key to editor
                            }
                            option("Save $provider credentials", "Save the account details entered above.") {
                                credentials.edit().apply {
                                    editors.forEach { (key, editor) -> putString("$provider.$key", editor.text.toString().trim()) }
                                }.apply()
                                Toast.makeText(this, "$provider credentials saved", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                "Scraping" -> {
                    // The first tiles of the Systems page, drawn ahead so it opens with its artwork in place.
                    OrbitThemes.current().let { theme ->
                        populated.sortedBy { it.title }.take(9).filter { scrapeTileArt.get(scrapeTileKey(it, theme)) == null }
                            .forEach { worker.execute { drawScrapeTile(it, theme) } }
                    }
                    val panel = scraperPanel()
                    val mainScrapingTab = !scrapingPage && subpage == null
                    val startRow = optionRows.size
                    val chooseSystems = {
                        if (mainScrapingTab) {
                            showCategory(index, enter = true, subpage = Subpage("Systems", returnToParent(startRow)))
                        } else if (subpage == null) openScrapingPage(3)
                        else showCategory(index, enter = true, subpage = Subpage("Systems", subpage.back))
                    }
                    if (OrbitPalette.glass) {
                        // Ember: Start scraping is a row like the others, and the glass panel beside it shows the
                        // progress, each game's tile filling with its artwork as it downloads.
                        val progress = panel.attachProgress(chooseSystems)
                        val start = option(panel.startLabel, "Scrape artwork for the chosen systems. The progress and each game's artwork show here as it downloads.") { panel.toggle() }
                        GlowDetailPanel.media[start] = { progress.also { (it.parent as? ViewGroup)?.removeView(it) } }
                        val problems = option("Show games with scrape issues", "List the games whose artwork could not be found or saved.") { panel.showProblems() }
                        problems.visibility = if (panel.hasProblems) View.VISIBLE else View.GONE
                        panel.labelChanged = {
                            (start.getChildAt(0) as? TextView)?.let { if (it.text.toString() != panel.startLabel) it.text = panel.startLabel }
                            problems.visibility = if (panel.hasProblems) View.VISIBLE else View.GONE
                            if (start.hasFocus()) GlowDetailPanel.find(start.rootView)?.show(start)
                        }
                        first = start
                    } else {
                        panel.attach(detail, chooseSystems)
                        optionRows.addAll(panel.navigationRows)
                        first = panel.navigationRows.firstOrNull { it.isEnabled && it.visibility == View.VISIBLE }
                    }
                    if (mainScrapingTab) {
                        detail.addView(text("Scraper settings", 21f).apply { typeface = Typeface.DEFAULT_BOLD })
                        listOf(
                            "Account" to "Choose a scraper and sign in.",
                            "Scrape Mode" to "Choose what to replace and how many games to scrape at once.",
                            "Systems" to "Choose which systems to scrape.",
                            "Region" to "Choose the preferred artwork region.",
                            "Languages" to "Choose the preferred language.",
                            "Media types" to "Choose which artwork and media to download."
                        ).forEach { (label, description) ->
                            val row = optionRows.size
                            option(label, description, preview = true) {
                                showCategory(index, enter = true, subpage = Subpage(label, returnToParent(row)))
                            }
                        }
                        if (OrbitPalette.glass) {
                            heading("Artwork packs")
                            neoAssetsOption()
                        }
                    }
                }
                "Media" -> if (bottomOnly) {
                    screenMediaOptions(GameMediaSettingsPanel.options(this, mediaScreen, ::refreshGameMediaOptions), compact = true)
                } else mediaLibraryOptions()
                "Media types" -> {
                    val preferences = getSharedPreferences("scraper_credentials", 0)
                    val categories = ScraperMediaTypes.categories
                    val defaults = categories.map { it.folder }.toSet()
                    fun enabledMedia() = preferences.getStringSet("media.categories", defaults).orEmpty()
                    categories.forEach { category ->
                        fun value() = if (category.folder in enabledMedia()) "On" else "Off"
                        lateinit var row: LinearLayout
                        row = option(category.title, "Include when scraping, where available.", value()) {
                            val next = enabledMedia().toMutableSet()
                            if (!next.add(category.folder)) next.remove(category.folder)
                            preferences.edit().putStringSet("media.categories", next).apply()
                            (row.getChildAt(0) as TextView).text = "${category.title}  ·  ${value()}"
                        }
                    }
                }
                "Scrape Mode" -> {
                    val preferences=getSharedPreferences("scraper_credentials",0)
                    val mode=ScrapePolicy.mode(this)
                    val requested=ScrapePolicy.requestedConcurrency(this)
                    val concurrencyRow = optionRows.size
                    option("Games at once","Use ScreenScraper’s account allowance or up to six games with other providers.",if(requested==0)"Account maximum" else requested.toString()) {
                        val parent = { showCategory(index, enter = true, restoreOption = concurrencyRow, subpage = subpage) }
                        val choices = (0..ScrapePolicy.MAX_MANUAL_GAMES).map { count ->
                            Choice(if (count == 0) "Account maximum" else count.toString(),
                                value = if (requested == count) "Selected" else "") {
                                preferences.edit().putInt("scrape.gamesAtOnce", count).apply()
                                parent()
                            }
                        }
                        showChoices("Games at once", parent, choices, focused = requested.coerceIn(0, ScrapePolicy.MAX_MANUAL_GAMES))
                    }
                    listOf(Triple("all","All selected games","Scrape every selected game and replace selected media."),
                        Triple("missing","Missing media only","Fill missing media types while keeping existing artwork."),
                        Triple("new","Games without media","Skip games that already have downloaded artwork.")).forEach { (id,title,description) ->
                        option(title,description,if(mode==id) "Selected" else "") {
                            preferences.edit().putString("scrape.mode",id).apply();redrawSection()
                        }
                    }
                }
                "Region", "Languages" -> {
                    val region=section=="Region"
                    val preferences=getSharedPreferences("scraper_credentials",0)
                    val selected=if(region)ScrapePolicy.region(this) else ScrapePolicy.language(this)
                    val asset=if(region) "screenscraper-regions.json" else "screenscraper-langues.json"
                    val choices=ScraperClient.objects(org.json.JSONArray(assets.open(asset).bufferedReader().use { it.readText() }))
                        .let { entries -> if(region)entries else entries.sortedWith(compareBy<org.json.JSONObject> { if(it.optString("code")==selected)0 else 1 }.thenBy { it.optString("name") }) }
                    detail.addView(text(if(region) "Preferred artwork region. USA is the default; other regions are used when unavailable." else "Preferred artwork and description language. English is the default.",13f,muted))
                    choices.forEach { choice ->
                        val code=choice.getString("code")
                        val title=if(region && code=="us")"USA" else choice.getString("name")
                        option(title,code.uppercase(java.util.Locale.ROOT),if(code==selected)"Selected" else "") {
                            preferences.edit().putString(if(region)"scrape.region" else "scrape.language",code).apply()
                            GameArtworkPanel.clearMediaCache();EsDeScene.clearMediaCache()
                            redrawSection()
                        }
                    }
                }
                "Systems" -> {
                    val preferences=getSharedPreferences("scraper_credentials",0)
                    val choices=populated.sortedBy { it.title }
                    val selected=preferences.getStringSet("scrape.systems",emptySet()).orEmpty().intersect(choices.map { it.id }.toSet()).toMutableSet()
                    val heading=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
                    heading.addView(text("None selected = all systems",13f,muted),LinearLayout.LayoutParams(0,-2,1f))
                    val toggle=button(if(selected.size==choices.size && choices.isNotEmpty())"Deselect all" else "Select all") { }.apply { isFocusableInTouchMode=true }
                    heading.addView(toggle,LinearLayout.LayoutParams(dp(150),dp(46)))
                    detail.addView(heading);optionRows.add(toggle)
                    if(choices.isEmpty())detail.addView(text("Scan your ROM folders first.",16f))
                    else {
                        val tileTheme=OrbitThemes.current()
                        val loadingArt=mutableSetOf<String>()
                        // Beside Ember's list the grid takes just the room the panel has, so nothing of the page is out of sight.
                        val besideList=inPanel()
                        val grid=ResponsiveGridView(this, 140).apply {
                            fillsScroll=besideList
                            horizontalSpacing=dp(12);verticalSpacing=dp(12)
                            stretchMode=GridView.STRETCH_COLUMN_WIDTH;isFocusable=true;isFocusableInTouchMode=true
                            defaultFocusHighlightEnabled=false;setDrawSelectorOnTop(true)
                            selector=GradientDrawable().apply { setColor(Color.TRANSPARENT);cornerRadius=dp(12).toFloat();setStroke(dp(2),blue) }
                            adapter=object:BaseAdapter() {
                                override fun getCount()=choices.size
                                override fun getItem(position:Int)=choices[position]
                                override fun getItemId(position:Int)=position.toLong()
                                override fun getView(position:Int,convertView:View?,parent:ViewGroup):View {
                                    val spec=choices[position]
                                    return FrameLayout(this@MainActivity).apply {
                                        isFocusable=false
                                        layoutParams=AbsListView.LayoutParams(-1,dp(if(besideList)100 else 124));setPadding(dp(2),dp(2),dp(2),dp(2))
                                        background=surface(Color.TRANSPARENT,OrbitPalette.outline)
                                        addView(ImageView(this@MainActivity).apply {
                                            scaleType=if(usesThorLayout)ImageView.ScaleType.FIT_XY else ImageView.ScaleType.FIT_CENTER
                                            contentDescription="${spec.title} artwork"
                                            tag="system-art:${spec.id}"
                                            setImageBitmap(scrapeTileArt.get(scrapeTileKey(spec,tileTheme)))
                                        },FrameLayout.LayoutParams(-1,-1))
                                        addView(text(if(spec.id in selected) "✓" else "",18f,Color.rgb(65,200,115)).apply {
                                            gravity=Gravity.CENTER;tag="system-tick:${spec.id}"
                                            setShadowLayer(dp(2).toFloat(),0f,0f,Color.BLACK)
                                        },FrameLayout.LayoutParams(dp(26),dp(26),Gravity.TOP or Gravity.RIGHT))
                                        if(scrapeTileArt.get(scrapeTileKey(spec,tileTheme))==null && loadingArt.add(spec.id))worker.execute {
                                            val bitmap=drawScrapeTile(spec,tileTheme)
                                            runOnUiThread { if(!isDestroyed) {
                                                parent.findViewWithTag<ImageView>("system-art:${spec.id}")?.setImageBitmap(bitmap)
                                            } }
                                        }
                                    }
                                }
                            }
                        }
                        fun saveSelection() {
                            preferences.edit().putStringSet("scrape.systems",selected.toSet()).apply()
                            toggle.text=if(selected.size==choices.size)"Deselect all" else "Select all"
                            choices.forEach { spec ->
                                grid.findViewWithTag<TextView>("system-tick:${spec.id}")?.text=if(spec.id in selected)"✓" else ""
                            }
                        }
                        toggle.setOnClickListener {
                            if(selected.size==choices.size)selected.clear() else selected.addAll(choices.map { it.id })
                            saveSelection()
                        }
                        grid.setOnItemClickListener { _,_,position,_ ->
                            val id=choices[position].id
                            if(!selected.add(id))selected.remove(id)
                            saveSelection()
                        }
                        detail.addView(grid,LinearLayout.LayoutParams(-1,if(besideList)-2 else (resources.displayMetrics.heightPixels-dp(210)).coerceAtLeast(dp(200))))
                        optionRows.add(grid);first=grid
                    }
                }

            }
            if (subpage == null && romFoldersOption == null && !linksShown) links.forEach { link ->
                link.section?.let { detail.addView(text(it, 21f).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(12), 0, 0) }) }
                linkOption(link)
            }
            if (leavingPanel) detailScroll.scrollTo(0, listScrollY)
            if (enter) {
                val preferred = restoreOption ?: focusedOption.takeIf { sameCategory }
                val target = preferred?.let(optionRows::getOrNull)?.takeIf { it.isEnabled && it.visibility==View.VISIBLE } ?: first
                val destination = target ?: firstOption()
                if (sameCategory && restoreOption == null) detailScroll.scrollTo(0, previousScroll)
                // A page with nothing to choose holds the selection itself, or the list would take it and close the page.
                if (destination == null && nest) { detail.isFocusableInTouchMode = true; detail.requestFocus() }
                destination?.requestFocus()
                if (destination != null && (restoreOption != null || destination === firstOption())) {
                    OneShotPreDrawListener.add(detailScroll) {
                        if (detailScroll.isShown && destination.hasFocus() && destination in optionRows) {
                            revealOption(destination)
                        }
                    }
                }
            }
            // Only once the new rows have focus does the list give up the focus it held while they were built.
            // Before, Android handed it to the list's first row for a moment, and selecting that row closed a
            // page that had just opened in Ember's panel.
            listDetail.isFocusableInTouchMode = false
            listDetail.isFocusable = false
            // Nothing is on its way to replace the page left in sight.
            if (panel?.held == true && previewTask[0] == null) panel.closeNested()
            updatingCategory=false
        }
        names.forEachIndexed { index, name ->
            val row = button(name) { showCategory(index, true) }
            row.isFocusableInTouchMode = true
            row.defaultFocusHighlightEnabled = false
            row.stateListAnimator = null
            row.backgroundTintList = null
            row.textSize = 19f
            row.setOnFocusChangeListener { _, focus -> if (focus && !updatingCategory && pageCategory != index) showCategory(index) }
            val size = if (topTabs) LinearLayout.LayoutParams(-2, dp(48), 1f).apply {
                if (index < names.lastIndex) marginEnd = dp(8)
            } else LinearLayout.LayoutParams(-1, dp(58)).apply { bottomMargin = dp(8) }
            categories.addView(row, size)
            categoryButtons.add(row)
        }
        showCategory(pageCategory.coerceIn(names.indices))
        fun focusOption(row: View) {
            row.requestFocus()
            revealOption(row)
        }
        fun focusCategory(index: Int) {
            val row = categoryButtons[index]
            row.requestFocus()
            sidebar?.fling(0)
            row.requestRectangleOnScreen(android.graphics.Rect(0, 0, row.width, row.height), true)
        }
        fun returnToCategory() {
            // A single section has no category tabs; Left goes back to the drawer instead.
            if (single) { popup?.focusSidebar(); return }
            updatingCategory=true
            try { focusCategory(pageCategory) }
            finally { updatingCategory=false }
        }
        fun focusDetail() {
            val embedded = embeddedView
            if (embedded != null) {
                if (embeddedFocus?.requestFocus() != true) embedded.requestFocus()
            } else firstOption()?.let(::focusOption)
        }
        fun focusedView()=popup?.dialog?.currentFocus ?: currentFocus
        val handleSettings: (KeyEvent)->Boolean = { event ->
            val key = event.keyCode
            val focusedGrid=optionRows.filterIsInstance<GridView>().firstOrNull { it.hasFocus() }
            val tabStep = if (!topTabs || single) 0 else NavigationTabs.direction(key).takeIf { it != 0 } ?: when {
                focusedGrid != null || embeddedView?.hasFocus() == true || focusedView() is EditText -> 0
                key == KeyEvent.KEYCODE_DPAD_LEFT -> -1
                key == KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                else -> 0
            }
            if (tabStep != 0) {
                // The shoulders run through the tabs at a steady pace while held; Left and Right step at the key's own pace.
                val steps = if (NavigationTabs.direction(key) != 0) NavigationTabs.steps(event)
                    else event.action == KeyEvent.ACTION_DOWN && !event.isCanceled
                if (steps) {
                    val count = categoryButtons.size
                    focusCategory((pageCategory + tabStep + count) % count)
                }
                true
            } else if (topTabs && categories.hasFocus() && key == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (event.action == KeyEvent.ACTION_DOWN && !event.isCanceled) focusDetail()
                true
            } else if(key in listOf(KeyEvent.KEYCODE_BUTTON_B,KeyEvent.KEYCODE_BACK) && (returnFromSubpage != null || (!bottomOnly && !single && detailHost.hasFocus()))) {
                if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0) {
                    returnFromSubpage?.invoke() ?: returnToCategory()
                }
                true
            } else if(embeddedView?.hasFocus() == true) {
                val confirm = key in listOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER)
                val strayRelease = confirm && event.action == KeyEvent.ACTION_UP && embeddedConfirmDown != event.downTime
                if (confirm) embeddedConfirmDown = if (event.action == KeyEvent.ACTION_DOWN) event.downTime else null
                if (strayRelease || embeddedKeys?.invoke(event) == true) true
                else if (key == KeyEvent.KEYCODE_BUTTON_A && focusedView() !is EditText) {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && !event.isCanceled) focusedView()?.performClick()
                    true
                } else false
            } else if(embeddedView != null && key == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (event.action == KeyEvent.ACTION_DOWN) focusDetail()
                true
            } else if(focusedView() !is EditText && key in listOf(KeyEvent.KEYCODE_BUTTON_A,KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER)) {
                if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0 && !event.isCanceled) {
                    if(focusedGrid!=null) {
                        val position=if(scraperSettingsPanel?.ownsGrid(focusedGrid)==true)scraperSettingsPanel!!.tilePosition() else focusedGrid.selectedItemPosition.coerceAtLeast(0)
                        if(position<focusedGrid.count)focusedGrid.performItemClick(focusedGrid.selectedView,position,focusedGrid.getItemIdAtPosition(position))
                    } else {
                        val focus=focusedView()
                        val category=categoryButtons.indexOfFirst { it===focus }
                        if(category>=0) {
                            if (topTabs) focusDetail() else showCategory(category,true)
                        }
                        else focus?.performClick()
                    }
                }
                true
            } else if(focusedGrid!=null && key in listOf(KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN,KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT)) {
                if(event.action==KeyEvent.ACTION_DOWN) {
                    val position=if(scraperSettingsPanel?.ownsGrid(focusedGrid)==true)scraperSettingsPanel!!.tilePosition() else focusedGrid.selectedItemPosition.coerceAtLeast(0)
                    val columns = focusedGrid.numColumns.coerceAtLeast(1)
                    if(key==KeyEvent.KEYCODE_DPAD_UP && position<columns) {
                        val previous=optionRows.takeWhile { it!==focusedGrid }.lastOrNull { it.isEnabled && it.visibility==View.VISIBLE }
                        if (previous != null) focusOption(previous)
                        else {
                            revealOption(focusedGrid)
                            returnToCategory()
                        }
                    } else if(key==KeyEvent.KEYCODE_DPAD_DOWN && position / columns == (focusedGrid.count - 1) / columns) {
                        val next = optionRows.dropWhile { it !== focusedGrid }.drop(1)
                            .firstOrNull { it.isEnabled && it.visibility == View.VISIBLE }
                        if (next != null) focusOption(next)
                    } else if(key==KeyEvent.KEYCODE_DPAD_LEFT && position%columns==0) {
                        if (!topTabs && !inPanel()) returnToCategory()
                    }
                    else {
                        val next=when(key) {
                            KeyEvent.KEYCODE_DPAD_UP -> position-columns
                            KeyEvent.KEYCODE_DPAD_DOWN -> (position+columns).coerceAtMost(focusedGrid.count-1)
                            KeyEvent.KEYCODE_DPAD_LEFT -> position-1
                            else -> if(position%columns<columns-1 && position+1<focusedGrid.count)position+1 else position
                        }
                        if(scraperSettingsPanel?.ownsGrid(focusedGrid)==true)scraperSettingsPanel!!.selectTile(next)
                        else focusedGrid.onKeyDown(key,event)
                    }
                }
                true
            } else if (focusedView() is EditText && key in listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) false
            else if (key !in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) false
            else {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val navigableRows=optionRows.filter { it.isEnabled && it.visibility==View.VISIBLE }
                    val panelOpen = inPanel() || (embeddedView != null && glassPanel()?.nested == true)
                    val inOptions = detailScroll.hasFocus() || (panelOpen && glassPanel()?.hasFocus() == true)
                    when (key) {
                        // In Ember only B goes back from a setting's options in the panel to the list.
                        KeyEvent.KEYCODE_DPAD_LEFT -> if (!panelOpen) returnToCategory()
                        KeyEvent.KEYCODE_DPAD_RIGHT -> if (!single || !inOptions) navigableRows.firstOrNull()?.let(::focusOption)
                        else -> {
                            val step = if (key == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1
                            if (inOptions && navigableRows.isNotEmpty()) {
                                val current = navigableRows.indexOfFirst { it.hasFocus() }.coerceAtLeast(0)
                                if (topTabs && !single && step < 0 && current == 0) {
                                    revealOption(navigableRows.first())
                                    returnToCategory()
                                } else if (inPanel() && step > 0 && current == navigableRows.lastIndex) {
                                    // Text under the last option, such as the scan's details, scrolls into view.
                                    glassPanel()?.nestedScroll?.smoothScrollBy(0, dp(90))
                                } else focusOption(navigableRows[(current + step).coerceIn(navigableRows.indices)])
                            } else if (!topTabs) {
                                val next = (pageCategory + step).coerceIn(categoryButtons.indices)
                                focusCategory(next)
                            }
                        }
                    }
                }
                true
            }
        }
        val initial = (if (single) firstOption() else null) ?: categoryButtons[pageCategory]
        if(popup!=null) {
            val title = windowTitle ?: if (bottomOnly) "Dual Screen Settings" else "Retro Cove options"
            popup.clearTabs(title)
            popup.page(title,root,back=back,handle={ _,event -> handleSettings(event) })
            initial.post { if(popup.dialog.isShowing)initial.requestFocus() }
        } else {
            settingsKeys=handleSettings;settingsKeyHandlers[pageTab]=handleSettings
            present(root);tabFocus[pageTab]=initial
            if(!warmingTabs)initial.post { if(activeTab==pageTab && startMenu?.isShowing!=true)initial.requestFocus() }
        }
    }
    /** The scraper's system tiles, kept so opening, entering and leaving that page does not draw them in again. */
    private val scrapeTileArt=object:android.util.LruCache<String,android.graphics.Bitmap>(24*1024*1024) {
        override fun sizeOf(key:String,value:android.graphics.Bitmap)=value.allocationByteCount
    }
    private fun scrapeTileKey(spec:SystemSpec,theme:OrbitThemes.Theme)=
        "${spec.id}/${theme.id}/${theme.surface}/${theme.background}/${theme.accent}/${theme.text}/${theme.muted}"
    private fun drawScrapeTile(spec:SystemSpec,theme:OrbitThemes.Theme):android.graphics.Bitmap? {
        val key=scrapeTileKey(spec,theme)
        return scrapeTileArt.get(key) ?: runCatching {
            OrbitConsoleImages.load(this,spec)
            OrbitSystemArtwork.bitmap(spec,theme)
        }.getOrNull()?.also { scrapeTileArt.put(key,it) }
    }
    private val swapKeyHandler=android.os.Handler(android.os.Looper.getMainLooper())
    private var swapKeyDown:KeyEvent?=null
    private var swapKeyTriggered=false
    private val swapKeyHold=Runnable {
        if(swapKeyDown!=null && !swapKeyTriggered && ready && !showingCompanion && startMenu?.isShowing!=true) {
            swapKeyTriggered=true
            DualScreenCoordinator.swapScreens(this)
        }
    }
    private fun cancelSwapKey() {
        swapKeyHandler.removeCallbacks(swapKeyHold);swapKeyDown=null;swapKeyTriggered=false
    }
    private fun activeSplitTileMenu():SplitTileMenu? {
        if(!ready || activeTab!=0 || startMenu?.isShowing==true)return null
        return tabViews[if(library)6 else 0]?.findViewWithTag<SplitTileMenu>(SplitTileMenu.TAG)?.takeIf { it.isShown }
    }
    private fun activeSplitGrid():SplitLibraryGrid? {
        if(activeTab!=0)return null
        val tag=if(library)"orbit-game-list" else "orbit-systems-grid"
        return tabViews[if(library)6 else 0]?.findViewWithTag<View>(tag) as? SplitLibraryGrid
    }
    private fun refreshGameTiles() {
        activeGameWheel()?.adapter?.notifyDataSetChanged()
        (gameList?.adapter as? BaseAdapter)?.notifyDataSetChanged()
        if(library)activeSplitGrid()?.refreshTiles()
    }
    internal fun handleStartShortcut(event:KeyEvent):Boolean {
        if(!ready || showingCompanion || event.keyCode!=KeyEvent.KEYCODE_BUTTON_START)return false
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
            val dialog = startMenu?.takeIf { it.isShowing }
            val tileMenu = activeSplitTileMenu()
            when {
                dialog != null -> dialog.dismiss()
                tileMenu?.isOpen == true -> tileMenu.launch()
                else -> startPressed()
            }
        }
        return true
    }

    /** Start opens the settings drawer. In the glow look it plays the game selected on Home, and does nothing elsewhere. */
    private fun startPressed() {
        if (!OrbitPalette.glass) { showSettingsDrawer(); return }
        if (!library && activeTab == 0) glowHome?.takeIf { it.isShown }?.playSelected()
    }
    private var swipeOpensLibrarySettings = false
    private var trackingBottomSettingsSwipe = false
    private var bottomEdgeX = 0f
    private var bottomEdgeY = 0f
    private var bottomEdgeSwipeCaptured = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            bottomEdgeSwipeCaptured = false
            trackingBottomSettingsSwipe = false
            swipeOpensLibrarySettings = ready && !showingCompanion && activeTab == 0
            val canOpenFromEdge = swipeOpensLibrarySettings || OrbitThemeArtwork.screen(this) == "bottom"
            if (event.x < dp(32) && canOpenFromEdge && startMenu?.isShowing != true &&
                (ready || showingCompanion) && !scanning && !companionVideoActive &&
                artworkPanel?.manualVideoActive != true &&
                activeSplitTileMenu()?.isOpen != true && activeSplitGrid()?.isMoving != true
            ) {
                trackingBottomSettingsSwipe = true
                bottomEdgeX = event.x
                bottomEdgeY = event.y
            }
        } else if (bottomEdgeSwipeCaptured) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL ||
                action == MotionEvent.ACTION_POINTER_DOWN
            ) {
                if (action == MotionEvent.ACTION_UP && trackingBottomSettingsSwipe) {
                    if (swipeOpensLibrarySettings) showSettingsDrawer()
                    else DualScreenCoordinator.openBottomSettings(this)
                }
                trackingBottomSettingsSwipe = false
                if (action != MotionEvent.ACTION_POINTER_DOWN) bottomEdgeSwipeCaptured = false
            }
            return true
        } else if (action == MotionEvent.ACTION_MOVE && trackingBottomSettingsSwipe) {
            val inward = event.x - bottomEdgeX
            val vertical = kotlin.math.abs(event.y - bottomEdgeY)
            val slop = ViewConfiguration.get(this).scaledTouchSlop
            if (inward >= dp(64) && inward >= vertical * 1.5f) {
                bottomEdgeSwipeCaptured = true
                val cancel = MotionEvent.obtain(event)
                cancel.action = MotionEvent.ACTION_CANCEL
                try {
                    super.dispatchTouchEvent(cancel)
                } finally {
                    cancel.recycle()
                }
                return true
            }
            if (inward < -slop || (vertical > slop && vertical > inward)) trackingBottomSettingsSwipe = false
        } else if (action != MotionEvent.ACTION_MOVE) {
            trackingBottomSettingsSwipe = false
        }
        return super.dispatchTouchEvent(event)
    }

    /** Select is held down, for Select + X (search). */
    private var selectHeld = false
    /** Select was used with another button, so letting it go does nothing of its own. */
    private var selectChord = false

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (StickPress.ignored(event)) return true
        if (showingCompanion) return DualScreenCoordinator.dispatchCompanionKey(this, event)
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_SELECT) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) { selectHeld = true; selectChord = false }
            else if (event.action == KeyEvent.ACTION_UP) selectHeld = false
        }
        // Nothing behind the opening is pressed while it plays. Once it has, buttons work again (B still stops a slow
        // start's wait for storage, say) even if it stays up until the library is ready.
        if (opening?.playing == true) return true
        openShelf?.let { return it.first.handle(event) }
        systemQuickMenu?.let { return it.handle(event) }
        remotePopups.removeAll { !it.isShowing }
        remotePopups.lastOrNull()?.let { popup ->
            val key=event.keyCode
            if(KeyEvent.isGamepadButton(key) || key in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER ||
                key==KeyEvent.KEYCODE_ENTER || key==KeyEvent.KEYCODE_BACK) {
                // B normally reaches a dialog as Back; passing the raw button on needs the same meaning.
                val handled=popup.dispatchKeyEvent(event)
                if(!handled && key==KeyEvent.KEYCODE_BUTTON_B && event.action==KeyEvent.ACTION_UP && !event.isCanceled)popup.dismiss()
                return true
            }
        }
        remoteSettingsDialog?.takeIf { it.isShowing }?.let { dialog ->
            val key=event.keyCode
            if(KeyEvent.isGamepadButton(key) || key in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER ||
                key==KeyEvent.KEYCODE_ENTER || key==KeyEvent.KEYCODE_BACK) {
                dialog.dispatchKeyEvent(event)
                return true
            }
        }
        if(artworkPanel?.manualVideoActive==true || DualScreenCoordinator.companionVideoActive) {
            when(event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_X -> Unit
                KeyEvent.KEYCODE_BACK,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_MENU,
                in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER -> return true
                else -> if(KeyEvent.isGamepadButton(event.keyCode))return true
            }
        }
        if(activeSplitGrid()?.takeIf { it.isMoving && it.isShown }?.handleController(event)==true)return true
        if(handleStartShortcut(event))return true
        activeSplitTileMenu()?.let { menu ->
            if(event.keyCode==KeyEvent.KEYCODE_BUTTON_Y) {
                if(event.action==KeyEvent.ACTION_UP && !event.isCanceled)menu.onY()
                return true
            }
            if(menu.isOpen && menu.handle(event))return true
        }
        if(ready && event.keyCode==KeyEvent.KEYCODE_BUTTON_X && startMenu?.isShowing!=true) {
            if(event.action==KeyEvent.ACTION_DOWN) {
                if(event.repeatCount==0) {
                    cancelSwapKey();swapKeyDown=KeyEvent(event)
                    swapKeyHandler.postDelayed(swapKeyHold,android.view.ViewConfiguration.getLongPressTimeout().toLong())
                } else if(event.isLongPress)swapKeyHold.run()
            } else if(event.action==KeyEvent.ACTION_UP) {
                val down=swapKeyDown;val held=swapKeyTriggered
                cancelSwapKey()
                if(!held && !event.isCanceled && down!=null) {
                    dispatchFrontendKeyEvent(down)
                    dispatchFrontendKeyEvent(event)
                }
            }
            return true
        }
        return dispatchFrontendKeyEvent(event)
    }
    private fun dispatchFrontendKeyEvent(event:KeyEvent):Boolean {
        if (ready && activeTab == 0 && library && startMenu?.isShowing != true && activeSplitTileMenu()?.isOpen != true) {
            val step = when (event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_L2 -> -1
                KeyEvent.KEYCODE_BUTTON_R2 -> 1
                else -> NavigationTabs.direction(event.keyCode)
            }
            if (step != 0) {
                // Held, the shoulders keep running through the tabs.
                if (NavigationTabs.steps(event) && !scanning) {
                    switchGameListSystem(step)
                }
                return true
            }
        }
        if(ready && activeTab==0 && library && event.keyCode==KeyEvent.KEYCODE_BUTTON_X &&
            startMenu?.isShowing!=true && activeSplitTileMenu()?.isOpen!=true) {
            if(activeSplitTileMenu()?.shortcutSelected==true)return true
            // The console look's library has no other artwork to step through: Select + X searches.
            if (deckLibrary != null) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled && selectHeld) { selectChord = true; showGameSearch() }
                return true
            }
            if (OrbitThemes.current().id != OrbitThemes.SPLIT_THEME) {
                // On a game wheel, X steps through the artwork the games are shown with.
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled && activeGameWheel() != null) {
                    val options = GameWheelMedia.entries
                    val next = options[(gameWheelMedia().ordinal + 1) % options.size]
                    runCatching { UserDataStore.put(this, "settings", "gameWheelMedia", next.name) }
                        .onSuccess { render() }.onFailure(::showDataError)
                }
                return true
            }
            if(event.action==KeyEvent.ACTION_UP && !event.isCanceled)games.getOrNull(gameCursor)?.let { game ->
                val local=artworkPanel
                if(local!=null)local.toggleVideoPreview(system,game)
                else if(!DualScreenCoordinator.toggleCompanionVideo(system,game)) {
                    Toast.makeText(this,"The artwork screen is unavailable.",Toast.LENGTH_SHORT).show()
                }
            }
            return true
        }
        if(ready && activeTab==0 && !library && startMenu?.isShowing!=true && event.keyCode==KeyEvent.KEYCODE_BUTTON_X &&
            activeSplitTileMenu()?.isOpen!=true && activeSplitGrid()?.isMoving!=true && nativeSystems?.moving!=true) {
            // On Systems, X steps through the views. Theme default is left out, as it repeats one of the others.
            // A theme built around one view (Slate's Home) keeps it, so X does nothing there.
            if(event.action==KeyEvent.ACTION_UP && !event.isCanceled && !scanning && populated.isNotEmpty() &&
                OrbitThemes.current().systemsView==null) {
                val views=SystemsAppearance.entries.filter { it!=SystemsAppearance.THEME_DEFAULT }
                val next=views[(views.indexOf(systemsAppearance())+1)%views.size]
                runCatching { UserDataStore.put(this,"settings",systemsAppearanceKey,next.savedName ?: next.name) }
                    .onSuccess { render() }.onFailure(::showDataError)
            } else if(event.action==KeyEvent.ACTION_UP && !event.isCanceled && !scanning && (homeView!=null || glowHome!=null) &&
                OrbitThemes.current().systemsView!=null) {
                val ember=glowHome?.takeIf { it.isShown }
                // Ember's Home: X alone picks the selected tile up to move it, and sets it down.
                if(selectHeld && ember?.isMoving!=true) { selectChord = true; showGameSearch() } else ember?.toggleMoving()
            }
            return true
        }
        // On the glow look's Home the shoulders switch its own tabs.
        if(ready && activeTab==0 && !library && startMenu?.isShowing!=true &&
            (event.keyCode==KeyEvent.KEYCODE_BUTTON_L1 || event.keyCode==KeyEvent.KEYCODE_BUTTON_R1) &&
            glowHome?.takeIf { it.isShown }?.handle(event)==true)return true
        if(ready && activeTab==0 && !library && startMenu?.isShowing!=true) {
            if(event.keyCode==KeyEvent.KEYCODE_BUTTON_R2) {
                if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0 && !event.isCanceled)navigateTab(1)
                return true
            }
            val step=NavigationTabs.direction(event.keyCode)
            if(step!=0) {
                // Reuse each theme's normal system navigation, including key repeats.
                val vertical = when (systemsAppearance()) {
                    SystemsAppearance.VERTICAL_GRID, SystemsAppearance.VERTICAL_SCROLL -> true
                    else -> false
                }
                val key = if (vertical) {
                    if (step < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
                } else {
                    if (step < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                }
                return dispatchFrontendKeyEvent(KeyEvent(event.downTime,event.eventTime,event.action,key,
                    event.repeatCount,event.metaState,event.deviceId,event.scanCode,event.flags,event.source))
            }
        }
        if(ready && startMenu?.isShowing!=true &&
            activeSplitGrid()?.takeIf { it.isShown }?.handleController(event)==true)return true
        if (ready && activeTab == 0 && library && startMenu?.isShowing != true &&
            activeGameWheel()?.takeIf { it.isShown }?.handle(event) == true) return true
        if (ready && activeTab == 0 && library && startMenu?.isShowing != true &&
            deckLibrary?.takeIf { it.isShown }?.handle(event) == true) return true
        if (ready && activeTab == 0 && library && event.keyCode == KeyEvent.KEYCODE_BUTTON_Y) {
            if (event.action == KeyEvent.ACTION_UP) onKeyUp(event.keyCode, event)
            return true
        }
        if (ready && activeTab == 0 && !library && startMenu?.isShowing != true &&
            (homeView?.takeIf { it.isShown }?.handle(event) == true || glowHome?.takeIf { it.isShown }?.handle(event) == true)) return true
        // Y on a highlighted system: a tap opens its quick menu; holding picks it up to move it.
        if (ready && activeTab == 0 && !library && event.keyCode == KeyEvent.KEYCODE_BUTTON_Y && startMenu?.isShowing != true &&
            nativeSystems?.moving != true) {
            val wheel = nativeSystems?.takeIf { it.isShown }
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                yHoldStarted = false
                wheel?.let { view -> view.removeCallbacks(startSystemMove); view.postDelayed(startSystemMove, 450L) }
            } else if (event.action == KeyEvent.ACTION_DOWN && !yHoldStarted && event.eventTime - event.downTime >= 400L) {
                // Android repeats a held button; this starts rearranging even if the timer and release race.
                wheel?.removeCallbacks(startSystemMove)
                startSystemMove.run()
            } else if (event.action == KeyEvent.ACTION_UP) {
                wheel?.removeCallbacks(startSystemMove)
                if (!yHoldStarted && !event.isCanceled)
                    (focusedSystemTile ?: focusedBrowseSystem?.takeIf { it != retroAchievementsSystem })?.let(::showSystemQuickMenu)
                yHoldStarted = false
            }
            return true
        }
        if (ready && activeTab in listOf(2,4) && settingsKeyHandlers[activeTab]?.invoke(event) == true) return true
        if (ready && activeTab==3 && themeGallery?.handleNavigation(event)==true)return true
        if(ready && activeTab==0 && !library && startMenu?.isShowing!=true && nativeSystems?.handle(event)==true)return true
        if(ready && activeTab==0 && !library && startMenu?.isShowing!=true && importedSystems?.handle(event)==true)return true
        if (ready && activeTab == 0 && !library && EsDeTheme.enabled(this) && startMenu?.isShowing != true && colorfulSystems?.handleController(event) == true) return true
        if (ready && activeTab == 1 && event.action == KeyEvent.ACTION_DOWN && appsPanel?.onKeyDown(event.keyCode, event) == true) return true
        return super.dispatchKeyEvent(event)
    }
    private class AnimationOption(
        val title: String,
        val description: String,
        val value: () -> String,
        val change: () -> Unit
    )

    private fun animationOptions(view: TransitionSettings.View): List<AnimationOption> {
        val systems = view == TransitionSettings.View.SYSTEMS
        fun refreshGrid() {
            val slot = if (systems) 0 else 6
            val tag = if (systems) "orbit-systems-grid" else "orbit-game-list"
            (tabViews[slot]?.findViewWithTag<View>(tag) as? SplitLibraryGrid)?.refreshTiles()
        }

        fun save(key: String, value: Int, refreshSelection: Boolean = false) {
            runCatching { TransitionSettings.put(this, key, value, view) }
                .onSuccess { if (refreshSelection) refreshGrid() }
                .onFailure(::showDataError)
        }

        fun toggle(title: String, description: String, key: String, refreshSelection: Boolean = false) =
            AnimationOption(title, description, { if (TransitionSettings.flag(key, view)) "On" else "Off" }) {
                save(key, if (TransitionSettings.flag(key, view)) 0 else 1, refreshSelection)
            }

        val pageOptions = if (systems) emptyList() else listOf(
            AnimationOption("Transition style", "Choose how Systems and Games switch in both directions.",
                { pageTransitionLabels[pageTransition(view)] }) {
                save(pageTransitionKey, nextPageTransition(pageTransition(view)))
            },
            AnimationOption("Direction", "Change which way the transition moves.",
                {
                    val style = pageTransition(view)
                    transitionDirectionLabels(style)?.get(transitionDirection(style, view)) ?: "Not used"
                }) {
                val style = pageTransition(view)
                transitionDirectionLabels(style)?.let { directions ->
                    save(transitionDirectionKey(style), (transitionDirection(style, view) + 1) % directions.size)
                }
            },
            AnimationOption("Speed", "Change the transition speed in both directions.",
                { transitionSpeedLabels[transitionSpeed(view)] }) {
                save(transitionSpeedKey, (transitionSpeed(view) + 1) % transitionSpeedLabels.size)
            }
        )
        return pageOptions + listOf(
            AnimationOption("Apply to", "Share animation settings across all themes or set them for each theme.",
                { if (TransitionSettings.perTheme(view)) "Each theme (${OrbitThemes.current().name})" else "All themes" }) {
                runCatching {
                    TransitionSettings.setPerTheme(this, view, !TransitionSettings.perTheme(view))
                }.onSuccess { refreshGrid() }.onFailure(::showDataError)
            },
            toggle("Tile cascade", "Tiles appear one after another when this view opens.", SplitLibraryGrid.TILE_CASCADE_KEY),
            toggle("Gliding selection", "The selection outline slides from tile to tile.", SplitLibraryGrid.GLIDING_SELECTION_KEY,
                refreshSelection = true)
        ) + if (systems) listOf(systemLogoAnimationOption()) else listOf(
            toggle("Artwork crossfade", "Blend between artwork as you browse this view.", GameMediaSurface.ART_CROSSFADE_KEY),
            artworkAnimationOption(), launchAnimationOption())
    }

    private fun saveSystemBackgroundSetting(key: String, value: Int) {
        runCatching { TransitionSettings.put(this, key, value, TransitionSettings.View.SYSTEMS) }
            .onSuccess { if (key == SystemBackgroundTransition.WAIT_KEY) focusedBrowseSystem?.let(::updateSystemArtwork) }
            .onFailure(::showDataError)
    }

    private fun systemBackgroundAnimationOptions(): List<AnimationOption> = listOf(
        AnimationOption("Transition style", "Choose how artwork blends or moves when changing systems.",
            { SystemBackgroundTransition.style().label }) {
            val styles = SystemBackgroundTransition.Style.entries
            saveSystemBackgroundSetting(SystemBackgroundTransition.STYLE_KEY,
                styles[(SystemBackgroundTransition.style().ordinal + 1) % styles.size].id)
        },
        AnimationOption("Speed", "Change how quickly the background transition finishes.",
            { SystemBackgroundTransition.speed().label }) {
            saveSystemBackgroundSetting(SystemBackgroundTransition.SPEED_KEY,
                (SystemBackgroundTransition.speed().ordinal + 1) % SystemBackgroundTransition.Speed.entries.size)
        },
        AnimationOption("Direction", "Choose the movement direction for Slide.",
            { if (SystemBackgroundTransition.style() == SystemBackgroundTransition.Style.SLIDE)
                SystemBackgroundTransition.direction().label else "Not used" }) {
            if (SystemBackgroundTransition.style() == SystemBackgroundTransition.Style.SLIDE)
                saveSystemBackgroundSetting(SystemBackgroundTransition.DIRECTION_KEY,
                    (SystemBackgroundTransition.direction().ordinal + 1) % SystemBackgroundTransition.Direction.entries.size)
        },
        AnimationOption("Wait for selection", "Wait until scrolling settles on a system before changing its artwork on both screens.",
            { if (SystemBackgroundTransition.waitForSelection()) "On" else "Off" }) {
            saveSystemBackgroundSetting(SystemBackgroundTransition.WAIT_KEY, if (SystemBackgroundTransition.waitForSelection()) 0 else 1)
        },
        AnimationOption("Apply to", "Share system animation settings across all themes or remember them for each theme.",
            { if (TransitionSettings.perTheme(TransitionSettings.View.SYSTEMS)) "Each theme (${OrbitThemes.current().name})" else "All themes" }) {
            runCatching { TransitionSettings.setPerTheme(this, TransitionSettings.View.SYSTEMS,
                !TransitionSettings.perTheme(TransitionSettings.View.SYSTEMS)) }.onFailure(::showDataError)
        }
    )

    private fun showSystemBackgroundAnimations(menu: EmulatorSettings.MenuWindow, back: () -> Unit, focused: Int = 0) {
        val options = systemBackgroundAnimationOptions()
        menu.liveActions("Backgrounds", options.map { option -> { "${option.title} · ${option.value()}" } }, { index ->
            val returnToBackgrounds = { showSystemBackgroundAnimations(menu, back, index) }
            fun values(title: String, labels: List<String>, selected: () -> Int, key: String, ids: List<Int> = labels.indices.toList()) {
                menu.liveActions(title, labels.mapIndexed { row, label ->
                    { if (row == selected()) "$label (selected)" else label }
                }, { saveSystemBackgroundSetting(key, ids[it]) }, returnToBackgrounds, initialSelection = selected())
            }
            when (index) {
                0 -> values("Transition style", SystemBackgroundTransition.Style.entries.map { it.label },
                    { SystemBackgroundTransition.style().ordinal }, SystemBackgroundTransition.STYLE_KEY,
                    SystemBackgroundTransition.Style.entries.map { it.id })
                1 -> values("Speed", SystemBackgroundTransition.Speed.entries.map { it.label },
                    { SystemBackgroundTransition.speed().ordinal }, SystemBackgroundTransition.SPEED_KEY)
                2 -> if (SystemBackgroundTransition.style() == SystemBackgroundTransition.Style.SLIDE)
                    values("Direction", SystemBackgroundTransition.Direction.entries.map { it.label },
                        { SystemBackgroundTransition.direction().ordinal }, SystemBackgroundTransition.DIRECTION_KEY)
                else -> options[index].change()
            }
        }, back, initialSelection = focused)
    }

    private fun showSystemAnimations(menu: EmulatorSettings.MenuWindow, back: () -> Unit, focused: Int = 0) {
        val options = animationOptions(TransitionSettings.View.SYSTEMS)
        val labels = options.map { option -> { "${option.title} · ${option.value()}" } } +
            listOf({ "Backgrounds · ${SystemBackgroundTransition.style().label}" })
        menu.liveActions("Animations", labels, { index ->
            if (index == options.size) {
                showSystemBackgroundAnimations(menu, { showSystemAnimations(menu, back, index) })
            } else {
                options[index].change()
            }
        }, back, initialSelection = focused)
    }

    private fun systemLogoAnimationOption() = AnimationOption("Zoom selected logo",
        "Smoothly enlarge the system name logo as it scrolls into selection.",
        { if (SystemLogoAnimation.enabled()) "On" else "Off" }) {
        runCatching { TransitionSettings.put(this, SystemLogoAnimation.KEY,
            if (SystemLogoAnimation.enabled()) 0 else 1, TransitionSettings.View.SYSTEMS) }
            .onSuccess { nativeSystems?.refreshLogoAnimation() }.onFailure(::showDataError)
    }

    private fun artworkAnimationOption() = AnimationOption(
        "Background animation", "Choose how the game artwork background appears.", { TransitionSettings.ArtworkAnimation.selected().label }
    ) {
        val styles = TransitionSettings.ArtworkAnimation.entries
        val next = styles[(TransitionSettings.ArtworkAnimation.selected().ordinal + 1) % styles.size]
        saveArtworkAnimation(next)
    }

    private fun saveArtworkAnimation(style: TransitionSettings.ArtworkAnimation) {
        runCatching {
            TransitionSettings.put(this, TransitionSettings.ArtworkAnimation.KEY, style.id, TransitionSettings.View.GAMES)
        }.onFailure(::showDataError)
    }

    private fun launchAnimationOption() = AnimationOption(
        "Launch animation", "Choose the transition when a game opens.", { TransitionSettings.LaunchAnimation.selected().label }
    ) {
        val styles = TransitionSettings.LaunchAnimation.entries
        val next = styles[(TransitionSettings.LaunchAnimation.selected().ordinal + 1) % styles.size]
        saveLaunchAnimation(next)
    }

    private fun saveLaunchAnimation(style: TransitionSettings.LaunchAnimation) {
        runCatching {
            TransitionSettings.put(this, TransitionSettings.LaunchAnimation.KEY, style.id, TransitionSettings.View.GAMES)
        }.onFailure(::showDataError)
    }

    private fun showGameAnimations(menu: EmulatorSettings.MenuWindow, back: () -> Unit, focused: Int = 0) {
        val labels = listOf<() -> String>(
            { "Background animation · ${TransitionSettings.ArtworkAnimation.selected().label}" },
            { "Launch animation · ${TransitionSettings.LaunchAnimation.selected().label}" },
            { "System switching · ${systemSwitchAnimation().label}" },
            { "Scrolling · ${GameWheelMotion.selected().label}" },
            { "Spin discs · ${if (spinDiscsEnabled()) "On" else "Off"}" }
        )
        menu.liveActions("Animation", labels, { index ->
            val backToAnimations = { showGameAnimations(menu, back, index) }
            if (index == 3) showGameWheelMotions(menu, backToAnimations)
            else if (index == 0) showGameArtworkAnimations(menu, backToAnimations)
            else if (index == 1) {
                val styles = TransitionSettings.LaunchAnimation.entries
                val styleLabels = styles.map { style ->
                    { if (style == TransitionSettings.LaunchAnimation.selected()) "${style.label} (selected)" else style.label }
                }
                menu.liveActions("Launch animation", styleLabels, { saveLaunchAnimation(styles[it]) },
                    backToAnimations, initialSelection = TransitionSettings.LaunchAnimation.selected().ordinal)
            } else if (index == 2) {
                showSystemSwitchAnimations(menu, backToAnimations)
            } else {
                runCatching { UserDataStore.put(this, "settings", discSpinKey, if (spinDiscsEnabled()) 0 else 1) }
                    .onSuccess { refreshGameTiles() }
                    .onFailure(::showDataError)
            }
        }, back, initialSelection = focused)
    }

    /** How games move as the game wheel scrolls; it applies at once to an open wheel. */
    private fun showGameWheelMotions(menu: EmulatorSettings.MenuWindow, back: () -> Unit) {
        val styles = GameWheelMotion.entries
        val labels = styles.map { style ->
            { if (style == GameWheelMotion.selected()) "${style.label} (selected)" else style.label }
        }
        menu.liveActions("Scrolling", labels, { index ->
            runCatching {
                TransitionSettings.put(this, GameWheelMotion.KEY, styles[index].id, TransitionSettings.View.GAMES)
            }.onSuccess { activeGameWheel()?.requestLayout() }.onFailure(::showDataError)
        }, back, initialSelection = GameWheelMotion.selected().ordinal)
    }

    private fun showGameArtworkAnimations(menu: EmulatorSettings.MenuWindow, back: () -> Unit) {
        val styles = TransitionSettings.ArtworkAnimation.entries
        val labels = styles.map { style ->
            { if (style == TransitionSettings.ArtworkAnimation.selected()) "${style.label} (selected)" else style.label }
        }
        menu.liveActions("Background animation", labels, { saveArtworkAnimation(styles[it]) },
            back, initialSelection = TransitionSettings.ArtworkAnimation.selected().ordinal)
    }

    private fun showSystemSwitchAnimations(menu: EmulatorSettings.MenuWindow, back: () -> Unit) {
        val labels = listOf<() -> String>(
            { "Animation · ${systemSwitchAnimation().label}" },
            {
                val direction = if (systemSwitchAnimation() == SystemSwitchAnimation.SLIDE)
                    systemSwitchDirectionLabels[systemSwitchDirection()] else "Not used"
                "Direction · $direction"
            },
            { "Speed · ${transitionSpeedLabels[systemSwitchSpeed()]}" }
        )
        menu.liveActions("System switching", labels, { index ->
            runCatching {
                when (index) {
                    0 -> {
                        val next = (systemSwitchAnimation().ordinal + 1) % SystemSwitchAnimation.entries.size
                        TransitionSettings.put(this, systemSwitchAnimationKey, next, TransitionSettings.View.GAMES)
                    }
                    1 -> if (systemSwitchAnimation() == SystemSwitchAnimation.SLIDE) {
                        val next = (systemSwitchDirection() + 1) % systemSwitchDirectionLabels.size
                        TransitionSettings.put(this, systemSwitchDirectionKey, next, TransitionSettings.View.GAMES)
                    }
                    2 -> {
                        val next = (systemSwitchSpeed() + 1) % transitionSpeedLabels.size
                        TransitionSettings.put(this, systemSwitchSpeedKey, next, TransitionSettings.View.GAMES)
                    }
                }
                Unit
            }.onFailure(::showDataError)
        }, back)
    }

    private var systemQuickMenu: QuickMenuOverlay? = null
    private var yHoldStarted = false
    /** Holding Y on the Systems screen picks up the selected system or tile to move it. */
    private val startSystemMove = Runnable {
        nativeSystems?.takeIf { it.isShown }?.let { yHoldStarted = true; it.startMove() }
    }

    /** Rebuilds the Systems screen with its tiles, keeping the selection on [tileId] when given. */
    private fun refreshSystemTiles(tileId: String? = null) {
        focusedSystemTile = tileId?.let { id -> SystemTiles.merge(browsingSystems).firstOrNull { it.id == id } }
        tabViews.remove(0)?.let { screenHost?.removeView(it) }; tabFocus.remove(0)
        render()
    }

    private var homeView: HomeView? = null
    private var glowHome: GlowHomeView? = null
    private var deckLibrary: DeckLibraryView? = null
    /** Whether a game's page was open in the console-look library, so it reopens after playing. */
    private var deckPageOpen = false

    /** A system's games as the console look's tabs and cover grid, with a page for each game. */
    private fun renderDeckLibrary(theme: OrbitThemes.Theme) {
        if (allGames && DeckStyle.glow(theme)) { renderAllGames(theme); return }
        val spec = system
        val entries = games
        gameCursor = gameCursor.coerceIn(entries.indices)
        val order = tabSystems
        val systemTabs = order.map { it.title to (pages[it.id]?.games?.size ?: 0) }
        // The glow look puts the list of every game first.
        val tabs = if (DeckStyle.glow(theme)) listOf("All Games" to systemTabs.sumOf { it.second }) + glowLeadTabs.drop(1).map { it to 0 } + systemTabs else systemTabs
        lateinit var view: DeckLibraryView
        view = DeckLibraryView(this, theme, spec, entries, tabs, order.indexOf(spec).coerceAtLeast(0) + (tabs.size - systemTabs.size), gameLogos, gameCursor, deckPageOpen,
            selected = { gameCursor = it },
            settled = { index ->
                DualScreenCoordinator.refreshMedia()
                entries.getOrNull(index)?.let { game -> lookUpAchievements(spec, game) { if (deckLibrary === view) view.refreshInfo() } }
            },
            pageChanged = { deckPageOpen = it },
            play = { index -> chooseEmulator(entries[index]) })
        showDeckLibrary(view)
    }

    /** The glow look's list of every system's games, by name. Selecting a game makes its system the current one. */
    /**
     * Every game of every system in title order, kept until a system's games change: sorting thousands of titles
     * each time All Games opens would hold up the step to its tab.
     */
    private var allGamesSorted: Pair<List<Any?>, List<Pair<SystemSpec, Game>>>? = null
    private fun allGamesEntries(): List<Pair<SystemSpec, Game>> {
        val key = populated.flatMap { listOf(it, pages[it.id]?.games) }
        allGamesSorted?.let { (was, entries) -> if (was.size == key.size && was.indices.all { was[it] === key[it] }) return entries }
        val entries = populated.flatMap { spec -> pages[spec.id]?.games.orEmpty().map { spec to it } }
            .map { it.second.title.lowercase() to it }.sortedBy { it.first }.map { it.second }
        allGamesSorted = key to entries
        return entries
    }

    private fun renderAllGames(theme: OrbitThemes.Theme) {
        val lists = if (gameListId == null) emptyList() else gameLists()
        val list = lists.firstOrNull { it.id == gameListId }
        if (list == null) gameListId = null
        gameListShown = list?.games
        val entries = list?.games ?: allGamesEntries()
        if (entries.isEmpty()) { allGames = false; renderDeckLibrary(theme); return }
        allGamesCursor = allGamesCursor.coerceIn(entries.indices)
        // The rest of the page (the options menu, the other screen, Play) works on the current system and game.
        fun follow(index: Int) {
            val (spec, game) = entries[index]
            allGamesCursor = index
            val at = systems.indexOf(spec)
            if (at < 0) return
            selected = at
            focusedSystemIndex = at
            games = pages[spec.id]?.games.orEmpty()
            gameCursor = games.indexOf(game).coerceAtLeast(0)
        }
        follow(allGamesCursor)
        val tabs = if (list != null) lists.map { it.name to it.games.size }
            else listOf("All Games" to entries.size) + glowLeadTabs.drop(1).map { it to 0 } + tabSystems.map { it.title to (pages[it.id]?.games?.size ?: 0) }
        lateinit var view: DeckLibraryView
        view = DeckLibraryView(this, theme, entries[allGamesCursor].first, entries.map { it.second }, tabs, lists.indexOf(list).coerceAtLeast(0), gameLogos, allGamesCursor, deckPageOpen,
            selected = ::follow,
            settled = { index ->
                DualScreenCoordinator.refreshMedia()
                entries.getOrNull(index)?.let { (spec, game) -> lookUpAchievements(spec, game) { if (deckLibrary === view) view.refreshInfo() } }
            },
            pageChanged = { deckPageOpen = it },
            play = { index -> follow(index); chooseEmulator(entries[index].second, spec = entries[index].first) },
            systemOf = { entries[it].first },
            heading = list?.name ?: "All Games")
        showDeckLibrary(view)
    }

    private fun showDeckLibrary(view: DeckLibraryView) {
        deckLibrary = view
        // After the open tab has asked for its own covers, so the next tabs' wait behind them.
        view.postDelayed({ if (deckLibrary === view) warmNeighbourTabs() }, 300)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(DeckStyle.LIBRARY_BOTTOM)
            // The library draws up under the status bar, through the padding the page gets for it.
            clipToPadding = false
            clipChildren = false
            addView(view, LinearLayout.LayoutParams(-1, -1))
        }
        present(root)
        tabFocus[6] = view
        if (startMenu?.isShowing != true) view.requestFocus()
    }
    private var homeCursor = 0
    private var gameInfoLine: GameInfoLine? = null

    private fun homeRecent(): List<Pair<SystemSpec, Game>> {
        val byId = systems.associateBy { it.id }
        return GameShortcuts.recent().mapNotNull { entry ->
            val spec = byId[entry.systemId] ?: return@mapNotNull null
            pages[entry.systemId]?.games?.firstOrNull { it.uri.toString() == entry.uri }?.let { spec to it }
        }.take(1)
    }

    private fun homeSystems() = browsingSystems.filter { it != retroAchievementsSystem && !SystemTiles.isTile(it) }

    /** Ember's Home in each layout in turn, drawn from the real recent games, for the Home layout setting. */
    private fun homeLayoutReel(): View = HomeLayoutReel(this, GlowHomeView(this, OrbitThemes.current(), homeRecent(), homeSystems(), gameLogos,
        { pages[it.id]?.games?.size ?: 0 }, glowSettings.map { it.first }, 0,
        selected = {}, settled = { _, _ -> }, openGame = { _, _ -> }, openSystem = {}, openLibrary = {}, search = {}, openApps = {},
        theatreCount = shelfApps(0).size, openTheatre = {}, openRemotePlay = {}, play = { _, _ -> }, openSettings = {}, listed = ::homeListed))

    /** The games whose covers stand behind Home's Favourites and Collections cards. */
    private fun homeListed() = gameLists().let { lists ->
        lists.firstOrNull { it.id == FAVOURITES_LIST }?.games.orEmpty() to lists.filter { it.id != FAVOURITES_LIST }.flatMap { it.games }.distinct()
    }

    private var artPreparedFor: Any? = null
    /**
     * With Home in view: puts the first covers of the favourites, collections and every system in memory, so their
     * pages open with them in place, then makes the saved copies of any artwork that has none yet.
     */
    private fun prepareGameArt() {
        val library = pages
        if (artPreparedFor === library) return
        artPreparedFor = library
        val lists = gameLists().map { it.games } + tabSystems.map { spec -> pages[spec.id]?.games.orEmpty().map { spec to it } }
        val context = applicationContext
        kotlin.concurrent.thread(name = "artwork-list", isDaemon = true) {
            runCatching {
                val recorded = lists.flatten().map { it.first.id }.distinct().flatMapTo(HashSet()) { UserDataStore.recordedGroups(context, it) }
                val grouped = lists.map { list -> list.map { it to GameCustomArtwork.group(it.first, it.second) } }
                val first = grouped.flatMap { list -> list.take(NEIGHBOUR_COVERS).filter { it.second in recorded }.map { it.first } }.distinct()
                val all = grouped.flatten().map { it.second }.filter { it in recorded }.distinct()
                runOnUiThread {
                    if (isDestroyed || pages !== library) return@runOnUiThread
                    // A page already open is loading its own, and its neighbours'.
                    if (!this.library) gameLogos.warm(first, "cover", "3dbox")
                    gameLogos.prepare(all)
                }
            }.onFailure { android.util.Log.w("RetroCoveArt", "Could not list the artwork", it) }
        }
    }

    /** The Home view: recently played games, then every system, with the selected one large above. */
    private fun renderHome(theme: OrbitThemes.Theme) {
        val recent = homeRecent()
        val shown = homeSystems()
        // The console look opens the game's page first, as its home screen does; Play is one more press.
        val openGame = { spec: SystemSpec, game: Game ->
            val index = systems.indexOf(spec)
            if (DeckStyle.active(theme) && index >= 0) openSystem(index, game) else chooseEmulator(game, spec = spec)
        }
        val view: View = if (DeckStyle.glow(theme)) {
            GlowHomeView(this, theme, recent, shown, gameLogos, { pages[it.id]?.games?.size ?: 0 }, glowSettings.map { it.first }, homeCursor,
                selected = { homeCursor = it; DualScreenCoordinator.refreshMedia() },
                settled = { spec, game -> lookUpAchievements(spec, game) { glowHome?.refreshInfo() } },
                openGame = openGame,
                openSystem = ::openBrowseSystem,
                systemOptions = ::showSystemQuickMenu,
                openLibrary = ::openAllGames,
                listed = ::homeListed,
                openFavourites = ::openFavourites,
                openCollections = ::openCollections,
                search = ::showGameSearch,
                openApps = { navigateTab(1) },
                theatreCount = shelfApps(0).size,
                openTheatre = ::showTheatre,
                openRemotePlay = ::showRemotePlay,
                play = { spec, game -> chooseEmulator(game, spec = spec) },
                openSettings = { index ->
                    // Each tile opens its own tab, named as on Home.
                    openDrawerSection(glowSettings[index].first)
                }).also { glowHome = it }
        } else {
            lateinit var home: HomeView
            home = HomeView(this, theme, recent, shown, gameLogos, { pages[it.id]?.games?.size ?: 0 }, homeCursor,
                selected = { homeCursor = it },
                settled = { spec, game -> lookUpAchievements(spec, game) { if (homeView === home) home.refreshInfo() } },
                openGame = openGame,
                openSystem = ::openBrowseSystem,
                systemOptions = { spec -> if (spec != retroAchievementsSystem) showSystemQuickMenu(spec) })
            homeView = home
            home
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(theme.background)
            // Home draws its art up under the status bar, through the padding the page gets for it.
            clipToPadding = false
            clipChildren = false
            addView(view, LinearLayout.LayoutParams(-1, -1))
        }
        present(root); tabFocus[0] = view
        view.post { if (activeTab == 0 && !library) view.requestFocus() }
        view.postDelayed({ if (!isDestroyed) prepareGameArt() }, 1500L)
    }

    /** Ends a play session when Orbit is back in front, and shows the new time played. */
    private fun finishPlaySession() {
        val key = runCatching { GameStats.endSession(this) }.getOrNull() ?: return
        // Achievements may have been earned in that session.
        GameStats.forgetProgress(this, key)
        homeView?.refreshInfo()
        gameInfoLine?.refresh()
    }

    private val achievementLookups = mutableSetOf<String>()
    private val achievementHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * Fetches a game's achievement progress in the background when it is missing or old, then calls [done].
     * Waits a moment first, so scrolling past games does not send a request for each one.
     */
    private fun lookUpAchievements(spec: SystemSpec, game: Game, done: () -> Unit) {
        achievementHandler.removeCallbacksAndMessages(null)
        val account = RetroAchievements.account(this) ?: return
        if (!GameStats.progressStale(this, spec, game)) return
        achievementHandler.postDelayed({
            val key = GameStats.key(spec, game)
            if (isDestroyed || !achievementLookups.add(key)) return@postDelayed
            retroAchievementsWorker.execute {
                val result = runCatching { GameStats.fetchProgress(this, account, spec, game) }
                runOnUiThread {
                    achievementLookups.remove(key)
                    if (result.isSuccess && !isDestroyed) done()
                }
            }
        }, 700L)
    }

    /** The games in Recently played or Favourites; choosing one launches it. */
    private fun showShortcutGames(spec: SystemSpec) {
        if (startMenu?.isShowing == true) return
        val titles = systems.associateBy { it.id }
        val entries = GameShortcuts.games(spec)
        val menu = settingsMenuWindow(this, fullScreen = false, smoothSelection = true)
        menu.actions(spec.title, entries.map { entry ->
            val target = titles[entry.systemId]
            "${entry.title}  ·  ${target?.title ?: entry.systemId}" to {
                val game = pages[entry.systemId]?.games?.firstOrNull { it.uri.toString() == entry.uri }
                if (target == null || game == null) {
                    Toast.makeText(this, "${entry.title} is no longer in your library.", Toast.LENGTH_SHORT).show()
                } else {
                    menu.dialog.dismiss()
                    chooseEmulator(game, spec = target)
                }
            }
        })
    }

    /** Shows a change to Recently played or Favourites on the Systems screen. */
    private fun refreshShortcutTiles() {
        if (activeTab == 0 && !library) refreshSystemTiles(focusedSystemTile?.id)
        else { tabViews.remove(0)?.let { screenHost?.removeView(it) }; tabFocus.remove(0) }
    }

    /** A filled tile launches its app or game; an empty one opens its Y menu to fill it. */
    private fun openSystemTile(spec: SystemSpec) {
        if (GameShortcuts.isShortcutTile(spec)) { showShortcutGames(spec); return }
        val tile = SystemTiles.tile(spec) ?: return
        when (tile.kind) {
            SystemTiles.Kind.EMPTY -> showSystemQuickMenu(spec)
            SystemTiles.Kind.APP -> tile.target?.let(android.content.ComponentName::unflattenFromString)?.let { AppDock.launchApp(this, it) }
            SystemTiles.Kind.GAME -> {
                val (systemId, uri) = tile.target?.split("|", limit = 2)?.takeIf { it.size == 2 } ?: return
                val target = systems.firstOrNull { it.id == systemId } ?: return
                val game = pages[systemId]?.games?.firstOrNull { it.uri.toString() == uri }
                if (game == null) android.widget.Toast.makeText(this, "${tile.label} is no longer in your library.", android.widget.Toast.LENGTH_SHORT).show()
                else chooseEmulator(game, spec = target)
            }
        }
    }

    /** Y menu for a placeholder tile: fill it with an app or game, open, change or clear it, or remove it. */
    /**
     * App and game choices for the system list. [chosen] receives an app (component, label) or a game (its system
     * and the game) and saves it.
     */
    private fun gameOrAppPages(overlay: () -> QuickMenuOverlay,
        chosenApp: (String, String) -> Unit, chosenGame: (SystemSpec, Game) -> Unit): List<QuickMenuOverlay.Action> {
        fun appPage(): List<QuickMenuOverlay.Action> {
            val launcher = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            return packageManager.queryIntentActivities(launcher, 0)
                .filter { it.activityInfo.packageName != packageName }
                .map { it to it.loadLabel(packageManager).toString() }
                .sortedBy { it.second.lowercase() }
                .map { (info, label) ->
                    QuickMenuOverlay.Action({ label }, closes = true) {
                        chosenApp(android.content.ComponentName(info.activityInfo.packageName, info.activityInfo.name).flattenToString(), label)
                    }
                }
        }
        fun gamePage(source: SystemSpec): List<QuickMenuOverlay.Action> = pages[source.id]?.games.orEmpty().map { game ->
            QuickMenuOverlay.Action({ game.title }, closes = true) { chosenGame(source, game) }
        }
        return listOf(
            QuickMenuOverlay.Action({ "Game" }) {
                overlay().openPage("Choose system", populated.map { source ->
                    QuickMenuOverlay.Action({ source.title }) { overlay().openPage(source.title, gamePage(source)) }
                })
            },
            QuickMenuOverlay.Action({ "App" }) { overlay().openPage("Choose app", appPage()) }
        )
    }

    /** Adds a game or app straight into the system list, after [anchor]. */
    private fun addToSystemList(overlay: () -> QuickMenuOverlay, anchor: SystemSpec) = gameOrAppPages(overlay,
        chosenApp = { component, label ->
            runCatching {
                val id = SystemTiles.insertAfter(this, anchor)
                SystemTiles.assignApp(this, SystemSpec(id, "", "", "", emptySet()), component, label); id
            }.onSuccess(::refreshSystemTiles).onFailure(::showDataError)
        },
        chosenGame = { source, game ->
            runCatching {
                val id = SystemTiles.insertAfter(this, anchor)
                SystemTiles.assignGame(this, SystemSpec(id, "", "", "", emptySet()), source.id, game); id
            }.onSuccess(::refreshSystemTiles).onFailure(::showDataError)
        })

    /** Y menu for a game or app in the system list: open it, change it, or remove it from the list. */
    private fun systemTileActions(overlay: () -> QuickMenuOverlay, spec: SystemSpec): List<QuickMenuOverlay.Action> {
        val tile = SystemTiles.tile(spec) ?: return emptyList()
        fun change() = gameOrAppPages(overlay,
            chosenApp = { component, label ->
                runCatching { SystemTiles.assignApp(this, spec, component, label) }.onSuccess { refreshSystemTiles(spec.id) }.onFailure(::showDataError)
            },
            chosenGame = { source, game ->
                runCatching { SystemTiles.assignGame(this, spec, source.id, game) }.onSuccess { refreshSystemTiles(spec.id) }.onFailure(::showDataError)
            })
        val remove = QuickMenuOverlay.Action({ "Remove from system list" }, closes = true) {
            runCatching { SystemTiles.remove(this, spec) }.onSuccess { refreshSystemTiles() }.onFailure(::showDataError)
        }
        // Entries added before games and apps went straight into the list can still be empty.
        return if (tile.kind == SystemTiles.Kind.EMPTY) listOf(
            QuickMenuOverlay.Action({ "Add game or app" }) { overlay().openPage("Add game or app", change()) },
            remove
        ) else listOf(
            QuickMenuOverlay.Action({ "Open ${tile.label}" }, closes = true) { openSystemTile(spec) },
            QuickMenuOverlay.Action({ "Change" }) { overlay().openPage("Change", change()) },
            remove
        )
    }

    /**
     * Emulator choices for a Y menu page: a system's default emulator, or one game's (with "Use system
     * default"). RetroArch builds open in place to show their cores.
     */
    private fun emulatorActions(overlay: () -> QuickMenuOverlay, spec: SystemSpec, game: Game?): List<QuickMenuOverlay.Action> {
        val repository = EmulatorProfileRepository(this)
        val profiles = InstalledEmulators.available(this, repository.choices(spec, game), false)
            .sortedWith(compareBy<EmulatorProfile> { "LIBRETRO" in it.stringExtras }.thenBy { !it.installed(this) })
        fun selected() = if (game == null) repository.selected(spec)?.id else repository.gameOverride(spec, game)?.id
        fun save(profile: EmulatorProfile?) {
            if (profile != null && !profile.installed(this)) {
                android.widget.Toast.makeText(this, "Install ${profile.name} first", android.widget.Toast.LENGTH_SHORT).show(); return
            }
            runCatching { if (game == null) repository.select(spec, profile) else repository.selectForGame(spec, game, profile) }
                .onFailure { android.widget.Toast.makeText(this, "Unable to save emulator: ${it.message}", android.widget.Toast.LENGTH_LONG).show() }
        }
        val entries = EmulatorGroups.group(profiles)
        val expanded = entries.filterIsInstance<EmulatorGroups.Entry.Build>()
            .filter { build -> build.cores.any { it.id == selected() } }.map { it.key }.toMutableSet()
        fun installedNote(profile: EmulatorProfile) = if (!profile.installed(this)) " · Not installed" else ""
        val leading = if (game == null) 0 else 1
        val automatic = game?.let { repository.automatic(spec, it) }
        val byDefault = if (automatic == null) "Use system default" else "Automatic · ${automatic.name}"
        lateinit var page: () -> List<QuickMenuOverlay.Action>
        page = {
            (if (game == null) emptyList()
            else listOf(QuickMenuOverlay.Action({ "${if (selected() == null) "✓  " else ""}$byDefault" }) { save(null) })) +
                EmulatorGroups.rows(entries, expanded).mapIndexed { i, row ->
                    when (row) {
                        is EmulatorGroups.Row.Choose -> QuickMenuOverlay.Action({
                            "${if (row.core) "      " else ""}${if (row.profile.id == selected()) "✓  " else ""}" +
                                "${if (row.core) EmulatorGroups.coreLabel(row.profile) else row.profile.name}${installedNote(row.profile)}"
                        }) { save(row.profile) }
                        is EmulatorGroups.Row.Toggle -> QuickMenuOverlay.Action({
                            val chosen = row.build.cores.firstOrNull { it.id == selected() }
                            "${if (chosen != null) "✓  " else ""}${row.build.label}${chosen?.let { " · ${EmulatorGroups.coreLabel(it)}" } ?: ""}" +
                                if (row.build.key in expanded) "  ▾" else "  ▸"
                        }) {
                            if (!expanded.remove(row.build.key)) expanded.add(row.build.key)
                            overlay().replaceActions(page(), i + leading)
                        }
                    }
                }
        }
        return page()
    }

    /** Where [view] is in the window. */
    private fun windowRect(view: View): android.graphics.RectF {
        val location = IntArray(2).also(view::getLocationInWindow)
        return android.graphics.RectF(location[0].toFloat(), location[1].toFloat(), location[0] + view.width.toFloat(), location[1] + view.height.toFloat())
    }

    /** What [view] shows right now, so the Y menu can lift exactly that artwork. */
    private fun snapshot(view: View): android.graphics.Bitmap? = runCatching {
        if (view.width <= 0 || view.height <= 0) return null
        android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888).also {
            view.draw(android.graphics.Canvas(it))
        }
    }.getOrNull()

    /**
     * Y menu for the selected game: its artwork lifts towards the centre and the game options slide up.
     * Scraping and emulator choices continue in the settings window.
     */
    private fun showGameQuickMenu(game: Game) {
        if (systemQuickMenu != null) return
        val theme = OrbitThemes.current()
        val content = findViewById<View>(android.R.id.content)
        val source = activeGameWheel()?.takeIf { it.isShown }?.selectedItemView()
            ?: gameList?.takeIf { it.isShown }?.selectedView
            ?: currentFocus?.takeIf { it.isShown && it !== content }
        // Only a single item lifts and hides; a whole-screen scene (imported themes) stays put.
        val item = source?.takeIf { it.width < content.width * 0.6f && it.height < content.height * 0.6f }
        val from = (item ?: source)?.let(::windowRect)
            ?: android.graphics.RectF(content.width * 0.35f, content.height * 0.45f, content.width * 0.65f, content.height * 0.55f)
        // The disc holds its angle while lifted, so it lands as it left and spins on only after landing.
        fun discs(view: View): List<GameTileArtworkView> = when (view) {
            is GameTileArtworkView -> listOf(view)
            is android.view.ViewGroup -> (0 until view.childCount).flatMap { discs(view.getChildAt(it)) }
            else -> emptyList()
        }
        val spinning = item?.let(::discs).orEmpty()
        spinning.forEach { it.pauseSpin(true) }
        lateinit var overlay: QuickMenuOverlay
        val gameSystem = system
        // Scraping runs in the background, as before; its progress and result appear as usual.
        fun scrape(provider: String) {
            GameScraperPopup(EmulatorSettings.MenuWindow(this, compact = true), gameSystem, game, ::onGameScraped).scrape(provider)
        }
        val actions = mutableListOf(
            QuickMenuOverlay.Action({ "Scrape game" }) {
                overlay.openPage("Scrape game", listOf("ScreenScraper", "NeoAssets", "TheGamesDB", "SteamGridDB").map { provider ->
                    QuickMenuOverlay.Action({ provider }, closes = true) { scrape(provider) }
                })
            },
            QuickMenuOverlay.Action({ "Choose emulator" }) { overlay.openPage("Emulator", emulatorActions({ overlay }, gameSystem, game)) },
            gameArtworkAction(gameSystem, game),
            QuickMenuOverlay.Action({ if (GameShortcuts.isFavourite(gameSystem, game)) "Remove from favourites" else "Add to favourites" }) {
                runCatching { GameShortcuts.setFavourite(this, gameSystem, game, !GameShortcuts.isFavourite(gameSystem, game)) }
                    .onSuccess { refreshShortcutTiles() }.onFailure(::showDataError)
            },
            QuickMenuOverlay.Action({ "Collections" }) { overlay.openPage("Collections", collectionActions(gameSystem, game)) },
            QuickMenuOverlay.Action({ "Rename" }, closes = true) { renameGame(gameSystem, game) }
        )
        if (GameNames.custom(gameSystem, game) != null) {
            actions += QuickMenuOverlay.Action({ "Restore original name" }, closes = true) { applyGameName(gameSystem, game, "") }
        }

        if (ImportedThemes.active(this) == null && EsDeTheme.enabled(this)) {
            actions += QuickMenuOverlay.Action({ "Game list · ${if (UserDataStore.int(this, "colorfulListLogos", 0) == 1) "Logos" else "Text"}" }) {
                UserDataStore.put(this, "settings", "colorfulListLogos", if (UserDataStore.int(this, "colorfulListLogos", 0) == 1) 0 else 1)
                onGameScraped()
            }
            actions += QuickMenuOverlay.Action({ "Artwork logo · ${if (UserDataStore.int(this, "colorfulMarquees", 1) == 1) "On" else "Off"}" }) {
                UserDataStore.put(this, "settings", "colorfulMarquees", if (UserDataStore.int(this, "colorfulMarquees", 1) == 1) 0 else 1)
                onGameScraped()
            }
        }
        // Ember's grid draws its covers itself: the selected one lifts from its place, which stays empty meanwhile.
        val grid = deckLibrary?.takeIf { DeckStyle.glow(theme) && it.isShown }
        val cover = grid?.selectedCover()
        grid?.takeIf { cover != null }?.lifted = true
        grid?.menuOpen = true
        overlay = QuickMenuOverlay(this, theme, game.title, cover?.first ?: item?.let(::snapshot), null, cover?.second ?: from, actions, item,
            grow = item == null && cover == null) {
            grid?.lifted = false; grid?.menuOpen = false
            spinning.forEach { it.pauseSpin(false) }
            systemQuickMenu = null
            (activeGameWheel() ?: deckLibrary ?: gameList)?.requestFocus()
            refreshGameList()
        }
        systemQuickMenu = overlay
        overlay.open()
    }

    /** The Y menu's artwork page: see, replace or remove each picture of [game]. */
    private fun gameArtworkAction(spec: SystemSpec, game: Game): QuickMenuOverlay.Action {
        val menu = lazy { settingsMenuWindow(this, fullScreen = true, smoothSelection = true) }
        val panel = GameCustomArtworkPanel(this, { menu.value }, spec, game)
        return artworkAction("${game.title} · ${spec.title}", menu, panel::prepare) { panel.showImages(menu.value.dialog::dismiss) }
    }

    /** The same for a system: its hero image, its picture and its logo. */
    private fun systemArtworkAction(spec: SystemSpec): QuickMenuOverlay.Action {
        val menu = lazy { settingsMenuWindow(this, fullScreen = true, smoothSelection = true) }
        val panel = SystemArtworkSettingsPanel(this, { menu.value }, spec)
        return artworkAction(spec.title, menu, panel::prepare) { panel.show(menu.value.dialog::dismiss) }
    }

    /**
     * The Y menu's Artwork row. The page's pictures are read as the menu opens, so choosing the row shows the page at
     * once with them in place. The menu stays in sight under the page until that has drawn.
     */
    private fun artworkAction(about: String, menu: Lazy<EmulatorSettings.MenuWindow>, prepare: () -> Unit, page: () -> Unit): QuickMenuOverlay.Action {
        prepare()
        return QuickMenuOverlay.Action({ "Artwork" }, opens = opens@{ shown ->
            if (startMenu?.isShowing == true) { shown(); return@opens }
            val window = menu.value
            if (OrbitPalette.glass) {
                window.sideRoom = dp(28)
                window.sidebar(listOf("Artwork"), 0, slideIn = false, startInPage = true, leave = { window.dialog.dismiss() }) { page() }
            } else {
                window.tabs("Artwork", about, listOf("Artwork"), 0) { page() }
                page()
            }
            updateSystemsMusic()
            // The window's first frame reaches the screen a little after it is drawn.
            this.window.decorView.postDelayed({ if (!isDestroyed) shown() }, 120L)
        })
    }

    /** The Y menu's collections: choosing one adds the game to it or takes it out. */
    private fun collectionActions(spec: SystemSpec, game: Game): List<QuickMenuOverlay.Action> {
        val entry = CustomCollections.Entry(spec, game)
        fun member(id: String) = CustomCollections.list(this).firstOrNull { it.id == id }?.contains(entry) == true
        return CustomCollections.list(this).map { collection ->
            var included = collection.contains(entry)
            QuickMenuOverlay.Action({ if (included) "✓  ${collection.name}" else collection.name }) {
                runCatching { CustomCollections.setMember(this, collection.id, entry, !included) }.onFailure(::showDataError)
                included = member(collection.id)
            }
        } + QuickMenuOverlay.Action({ "New collection" }, closes = true) {
            editFields("New collection", listOf(InputField("Collection name"))) { values ->
                CustomCollections.create(this, values.single(), entry)
                refreshGameList()
            }
        }
    }

    /** Asks for a new name for [game], shown only in Retro Cove: its file keeps its own name. */
    private fun renameGame(spec: SystemSpec, game: Game) {
        val original = runCatching { repository.cached(spec) }.getOrNull()?.games
            ?.firstOrNull { it.uri == game.uri.toString() }?.title
        val hint = original?.takeIf { it != game.title }?.let { "Name (originally $it; leave blank to restore it)" } ?: "Name"
        editFields("Rename game", listOf(InputField(hint, game.title))) { values -> applyGameName(spec, game, values.single()) }
    }

    /** Saves [game]'s name ([name] blank: back to its file's) and shows it everywhere, keeping the game selected. */
    private fun applyGameName(spec: SystemSpec, game: Game, name: String) {
        runCatching { GameNames.set(this, spec, game, name) }.onFailure { showDataError(it); return }
        val report = runCatching { repository.cached(spec) }.getOrNull() ?: return
        val renamed = page(spec, report)
        pages = pages + (spec.id to renamed)
        // Home's row and the shortcut lists show the name too.
        tabViews.remove(0)?.let { screenHost?.removeView(it) };tabFocus.remove(0)
        if (spec == system) {
            games = renamed.games
            gameCursor = games.indexOfFirst { it.uri == game.uri }.coerceAtLeast(0)
            tabViews.remove(6)?.let { screenHost?.removeView(it) };tabFocus.remove(6)
        }
        if (ready && activeTab == 0) {
            render()
            if (library && spec == system) moveGameCursor(gameCursor)
        }
    }

    /**
     * Y menu for the highlighted system, in every systems view: its logo lifts towards the centre and the
     * options (open, and its own logo colour and text size) slide up in the theme's colours.
     */
    private fun showSystemQuickMenu(spec: SystemSpec) {
        // Recently played and Favourites fill themselves; they have no tile menu.
        if (systemQuickMenu != null || GameShortcuts.isShortcutTile(spec)) return
        val theme = OrbitThemes.current()
        val content = findViewById<View>(android.R.id.content)
        lateinit var menu: QuickMenuOverlay
        // Ember's Home: the logo comes to the middle of the screen, as a game's cover does. The other themes' panel
        // and added games and apps have no place on it, so neither do their settings.
        val ember = glowHome?.takeIf { DeckStyle.glow(theme) && it.isShown }
        val lifted = ember?.selectedLogo()
        if (ember != null && lifted != null) {
            val (logo, place) = lifted
            menu = QuickMenuOverlay(this, theme, spec.title, logo, logo?.let { ember.logoFilter(spec, it) }, place, listOf(
                QuickMenuOverlay.Action({ "Open ${spec.title}" }, closes = true) { openBrowseSystem(spec) },
                QuickMenuOverlay.Action({ "Emulator" }) { menu.openPage("Emulator", emulatorActions({ menu }, spec, null)) },
                systemArtworkAction(spec)
            )) {
                systemQuickMenu = null
                ember.liftedSystem = null
                ember.requestFocus()
            }
            systemQuickMenu = menu
            ember.liftedSystem = spec
            menu.open()
            return
        }
        val from = nativeSystems?.takeIf { it.isShown }?.selectedLogoRectInWindow()
            ?: currentFocus?.takeIf { it.isShown && it !== content }?.let { focus ->
                val location = IntArray(2).also(focus::getLocationInWindow)
                android.graphics.RectF(location[0].toFloat(), location[1].toFloat(), location[0] + focus.width.toFloat(), location[1] + focus.height.toFloat())
            }
            ?: android.graphics.RectF(content.width * 0.35f, content.height * 0.45f, content.width * 0.65f, content.height * 0.55f)
        fun redraw() { nativeSystems?.invalidate(); importedSystems?.invalidate(); colorfulSystems?.invalidate() }
        if (SystemTiles.isTile(spec)) {
            menu = QuickMenuOverlay(this, theme, spec.title, null, null, from, systemTileActions({ menu }, spec)) {
                systemQuickMenu = null
                nativeSystems?.liftedSystem = null
            }
            systemQuickMenu = menu
            nativeSystems?.liftedSystem = spec
            menu.open()
            return
        }
        // The console look's Home has no panel and no added games either.
        val console = homeView?.takeIf { it.isShown }
        if (console != null) {
            val middle = android.graphics.RectF(content.width * 0.35f, content.height * 0.45f, content.width * 0.65f, content.height * 0.55f)
            menu = QuickMenuOverlay(this, theme, spec.title, OrbitThemeArtwork.systemLogo(theme, spec), LogoHalo.systemFilter(spec.id), middle, listOf(
                QuickMenuOverlay.Action({ "Open ${spec.title}" }, closes = true) { openBrowseSystem(spec) },
                QuickMenuOverlay.Action({ "Emulator" }) { menu.openPage("Emulator", emulatorActions({ menu }, spec, null)) },
                systemArtworkAction(spec)
            )) {
                systemQuickMenu = null
                console.requestFocus()
            }
            systemQuickMenu = menu
            menu.open()
            return
        }
        menu = QuickMenuOverlay(this, theme, spec.title, OrbitThemeArtwork.systemLogo(theme, spec), LogoHalo.systemFilter(spec.id), from, listOf(
            QuickMenuOverlay.Action({ "Open ${spec.title}" }, closes = true) { openSystem(systems.indexOf(spec)) },
            QuickMenuOverlay.Action({ "Emulator" }) { menu.openPage("Emulator", emulatorActions({ menu }, spec, null)) },
            systemArtworkAction(spec),
            QuickMenuOverlay.Action({ "Panel settings" }) {
                fun row(label: () -> String, change: () -> Unit) = QuickMenuOverlay.Action(label) {
                    runCatching(change).onSuccess {
                        // The lifted logo in the menu takes the new colour at once.
                        menu.logoFilter = LogoHalo.systemFilter(spec.id)
                        redraw(); mediaArtworkVisibilityChanged(OrbitThemes.current().id)
                    }.onFailure(::showDataError)
                }
                fun glass() = SystemsPanel.style() == SystemsPanel.Style.GLASS
                menu.openPage("Panel settings", listOf(
                    row({ "Logo and name size · ${SystemsPanel.textSize().label}" }) { SystemsPanel.cycleTextSize(this) },
                    row({ "Panel look · ${SystemsPanel.style().label}" }) { SystemsPanel.cycleStyle(this) },
                    row({ "Panel colour · ${SystemsPanel.colour().label}" }) { SystemsPanel.cycleColour(this) },
                    row({ "Panel colour strength · ${if (glass()) SystemsPanel.tint().label else "Only with the Glass look"}" }) { if (glass()) SystemsPanel.cycleTint(this) },
                    row({ "Background blur · ${if (glass()) SystemsPanel.blur().label else "Only with the Glass look"}" }) { if (glass()) SystemsPanel.cycleBlur(this) },
                    row({ "Panel width · ${SystemsPanel.width().label}" }) { SystemsPanel.cycleWidth(this) }
                ))
            },
            // A game or app added to the system list, straight after this system.
            QuickMenuOverlay.Action({ "Add game or app" }) { menu.openPage("Add game or app", addToSystemList({ menu }, spec)) }
        )) {
            systemQuickMenu = null
            nativeSystems?.liftedSystem = null
        }
        systemQuickMenu = menu
        nativeSystems?.liftedSystem = spec
        menu.open()
        SystemSounds.play(this, spec.id)
    }

    /** The panel down the left of the Systems screen: style, width, blur, tint, colours and border. */
    private fun showSystemsPanel(menu: EmulatorSettings.MenuWindow, back: () -> Unit, focused: Int = 0) {
        val labels = listOf<() -> String>(
            { "Style · ${SystemsPanel.style().label}" },
            { "Width · ${SystemsPanel.width().label}" },
            { "Blur · ${if (SystemsPanel.style() == SystemsPanel.Style.GLASS) SystemsPanel.blur().label else "Glass only"}" },
            { "Tint strength · ${if (SystemsPanel.style() == SystemsPanel.Style.GLASS) SystemsPanel.tint().label else "Glass only"}" },
            { "Colour · ${SystemsPanel.colour().label}" },
            { "Logo colour · ${SystemsPanel.logoColour().label}" },
            { "Text size · ${SystemsPanel.textSize().label}" },
            { "Border · ${if (SystemsPanel.border()) "On" else "Off"}" },
            { "Border colour · ${SystemsPanel.borderColour().label}" },
            { "Y menu sound · ${if (SystemSounds.enabled()) "On" else "Off"}" }
        )
        menu.liveActions("Systems panel", labels, { index ->
            runCatching {
                when (index) {
                    0 -> SystemsPanel.cycleStyle(this)
                    1 -> SystemsPanel.cycleWidth(this)
                    2 -> if (SystemsPanel.style() == SystemsPanel.Style.GLASS) SystemsPanel.cycleBlur(this)
                    3 -> if (SystemsPanel.style() == SystemsPanel.Style.GLASS) SystemsPanel.cycleTint(this)
                    4 -> SystemsPanel.cycleColour(this)
                    5 -> SystemsPanel.cycleLogoColour(this)
                    6 -> SystemsPanel.cycleTextSize(this)
                    7 -> SystemsPanel.toggleBorder(this)
                    9 -> SystemSounds.toggle(this)
                    else -> SystemsPanel.cycleBorderColour(this)
                }
            }.onSuccess { mediaArtworkVisibilityChanged(OrbitThemes.current().id) }.onFailure(::showDataError)
        }, back, initialSelection = focused)
    }

    private fun showSystemViews(menu: EmulatorSettings.MenuWindow, back: () -> Unit) {
        val appearances = SystemsAppearance.entries
        val labels = appearances.map { appearance ->
            { if (appearance == systemsAppearance()) "✓  ${appearance.label}" else appearance.label }
        }
        menu.liveActions("Systems view", labels, { position ->
            val appearance = appearances[position]
            if (appearance != systemsAppearance()) {
                runCatching { UserDataStore.put(this, "settings", systemsAppearanceKey, appearance.savedName ?: appearance.name) }
                    .onSuccess { if (activeTab == 0 && !library) render() }
                    .onFailure(::showDataError)
            }
        }, back, initialSelection = systemsAppearance().ordinal)
    }

    private fun showGameViews(menu: EmulatorSettings.MenuWindow, back: () -> Unit, focused: Int = gameAppearance().ordinal) {
        val appearances = GameAppearance.entries
        val labels = appearances.map { appearance ->
            { if (appearance == gameAppearance()) "✓  ${appearance.label}" else appearance.label }
        } + listOf<() -> String>(
            { "Game media · ${gameWheelMedia().label}" },
            { "Artwork sizes" }
        )
        menu.liveActions("Game list view", labels, { position ->
            val appearance = appearances.getOrNull(position)
            if (position == appearances.size) {
                showGameWheelMedia(menu) { showGameViews(menu, back, position) }
            } else if (appearance == null) {
                showGameWheelSizes(menu, { showGameViews(menu, back, position) })
            } else if (appearance != gameAppearance()) {
                runCatching { UserDataStore.put(this, "settings", "gameAppearance", appearance.name) }
                    .onSuccess {
                        discardPreparedSplitGameView()
                        if (activeTab == 0 && library) {
                            val selectedGame = gameCursor
                            render()
                            moveGameCursor(selectedGame)
                        }
                    }
                    .onFailure(::showDataError)
            }
        }, back, initialSelection = focused)
    }

    private fun showGameWheelSizes(menu: EmulatorSettings.MenuWindow, back: () -> Unit, focused: Int = gameWheelMedia().ordinal) {
        val mediaTypes = GameWheelMedia.entries
        val labels = mediaTypes.map { media -> { "${media.label} · ${gameWheelSize(media).label}" } }
        menu.liveActions("Artwork sizes", labels, { position ->
            val media = mediaTypes[position]
            val sizes = GameWheelSize.entries
            val next = sizes[(gameWheelSize(media).ordinal + 1) % sizes.size]
            runCatching { UserDataStore.put(this, "settings", media.sizeKey, next.name) }
                .onSuccess {
                    if (media == gameWheelMedia() && activeTab == 0 && library && activeGameWheel() != null) render()
                }
                .onFailure(::showDataError)
        }, back, initialSelection = focused)
    }

    private fun showGameWheelMedia(menu: EmulatorSettings.MenuWindow, back: () -> Unit) {
        val mediaOptions = GameWheelMedia.entries
        val labels = mediaOptions.map { media ->
            { if (media == gameWheelMedia()) "✓  ${media.label}" else media.label }
        }
        menu.liveActions("Game media", labels, { position ->
            val media = mediaOptions[position]
            if (media != gameWheelMedia()) {
                runCatching { UserDataStore.put(this, "settings", "gameWheelMedia", media.name) }
                    .onSuccess { if (activeTab == 0 && library && activeGameWheel() != null) render() }
                    .onFailure(::showDataError)
            }
        }, back, initialSelection = gameWheelMedia().ordinal)
    }

    private data class InputField(val label: String, val value: String = "", val secret: Boolean = false)

    private fun editFields(title: String, fields: List<InputField>, save: (List<String>) -> Unit) {
        val host = popupContext()
        val body = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
            isFocusableInTouchMode = true
        }
        val editors = fields.map { field ->
            body.addView(TextView(host).apply { text = field.label })
            EditText(host).apply {
                isSingleLine = true; keepKeyboardInline()
                inputType = android.text.InputType.TYPE_CLASS_TEXT or if (field.secret)
                    android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD else android.text.InputType.TYPE_TEXT_VARIATION_NORMAL
                if (field.secret) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                setText(field.value)
                contentDescription = field.label
                body.addView(this, LinearLayout.LayoutParams(-1, -2))
            }
        }
        val dialog = AlertDialog.Builder(host).setTitle(title).setView(body)
            .setNegativeButton("Cancel", null).setPositiveButton("Save", null).create()
        dialog.styleArtworkWindow(host)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.show()
        trackPopup(dialog)
        body.requestFocus()
        val confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        val cancel = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
        SelectionStyle.apply(confirm)
        SelectionStyle.apply(cancel)
        FrontendNavigationBar.apply(host, dialog.window)
        confirm.setOnClickListener {
            runCatching { save(editors.map { it.text.toString().trim() }) }
                .onSuccess { dialog.dismiss() }
                .onFailure { editors.first().error = it.message ?: "Could not save. Try again." }
        }
        dialog.setOnKeyListener { _, key, event ->
            if (StickPress.ignored(event)) return@setOnKeyListener true
            when (key) {
                KeyEvent.KEYCODE_BUTTON_A -> {
                    if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                        val focus = dialog.currentFocus
                        if (focus === confirm || focus === cancel) focus?.performClick()
                        else {
                            val editor = focus as? EditText ?: editors.first()
                            editor.requestFocus()
                            host.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                                .showSoftInput(editor, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                        }
                    }
                    true
                }
                KeyEvent.KEYCODE_BUTTON_B -> {
                    if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) dialog.dismiss()
                    true
                }
                else -> false
            }
        }
    }

    private fun openRetroAchievements(url: String) {
        runCatching { popupContext().startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { showSettingsMessage("RetroAchievements", "A web browser is needed to open this page.") }
    }

    private fun showGameCollections(menu: EmulatorSettings.MenuWindow, spec: SystemSpec, game: Game, back: () -> Unit,
        focus: Int = 0) {
        val entry = CustomCollections.Entry(spec, game)
        val collections = CustomCollections.list(this)
        val labels = listOf({ "New collection" }) + collections.map { collection ->
            { if (collection.contains(entry)) "✓  ${collection.name}" else collection.name }
        }
        menu.liveActions("Collections", labels, { position ->
            if (position == 0) {
                editFields("New collection", listOf(InputField("Collection name"))) { values ->
                    CustomCollections.create(this, values.single(), entry)
                    showGameCollections(menu, spec, game, back, collections.size + 1)
                }
            } else {
                val collection = collections[position - 1]
                runCatching { CustomCollections.setMember(this, collection.id, entry, !collection.contains(entry)) }
                    .onSuccess { showGameCollections(menu, spec, game, back, position) }.onFailure(::showDataError)
            }
        }, back, initialSelection = focus)
    }


    private fun showGameAchievements(menu: EmulatorSettings.MenuWindow, spec: SystemSpec, game: Game, back: () -> Unit) {
        val title = "RetroAchievements"
        val account = RetroAchievements.account(this)
        if (account == null) {
            menu.page(title, TextView(menu.activity).apply {
                text = "Achievement progress is unavailable."
                textSize = 16f
                setTextColor(GlowStyle.ink())
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }, back = back)
            return
        }
        val key = GameCustomArtwork.group(spec, game)
        fun <T> load(retry: () -> Unit, fetch: () -> T, display: (T) -> Unit) {
            val status = TextView(menu.activity).apply {
                text = "Loading…"
                textSize = 16f
                setTextColor(GlowStyle.ink())
                setPadding(dp(12), dp(12), dp(12), dp(12))
                isFocusableInTouchMode = true
            }
            menu.page(title, status, back = back)
            status.requestFocus()
            val revision = menu.revision
            retroAchievementsWorker.execute {
                val result = runCatching(fetch)
                runOnUiThread {
                    if (!isDestroyed && menu.dialog.isShowing && menu.revision == revision) {
                        result.fold(display) { error ->
                            val message = if (error is RetroAchievements.AuthenticationError)
                                "Achievement progress is unavailable."
                            else (error as? RetroAchievements.RequestError)?.message
                                ?: "Couldn’t load RetroAchievements. Check your connection and try again."
                            menu.actions(message, listOf("Retry" to retry, "Change game match" to {
                                editAchievementSet(menu, key, null) { showGameAchievements(menu, spec, game, back) }
                            }), back)
                        }
                    }
                }
            }
        }

        fun showSet(set: RetroAchievements.GameSet) {
            val change = {
                editAchievementSet(menu, key, set.id) { showGameAchievements(menu, spec, game, back) }
            }
            load({ showSet(set) }, { RetroAchievements.gameBadges(account, set.id) }) { (name, badges) ->
                if (badges.isEmpty()) {
                    menu.actions("No badges for $name", listOf("Change game match" to change), back)
                } else AchievementBadgeGrid(menu, badges, change) { badge ->
                    val message = listOf(badge.progressSummary(), badge.description)
                        .filter(String::isNotBlank).joinToString("\n\n")
                    showSettingsMessage("${badge.title} · ${badge.points} points", message)
                }.show("$title · $name", back)
            }
        }

        val linked = RetroAchievements.linkedSet(this, key)
        if (linked != null) {
            showSet(RetroAchievements.GameSet(linked, ""))
        } else load({ showGameAchievements(menu, spec, game, back) },
            { RetroAchievements.match(this, account, spec, game) }) { matches ->
            when (matches.size) {
                0 -> menu.actions("No matching achievement set", listOf("Enter RetroAchievements game ID" to {
                    editAchievementSet(menu, key, null) { showGameAchievements(menu, spec, game, back) }
                }), back)
                1 -> showSet(matches.single())
                else -> menu.actions("Choose the matching game", matches.map { set ->
                    "${set.title} · #${set.id}" to {
                        RetroAchievements.linkSet(this, key, set.id)
                        showSet(set)
                    }
                } + ("Enter RetroAchievements game ID" to {
                    editAchievementSet(menu, key, null) { showGameAchievements(menu, spec, game, back) }
                }), back)
            }
        }
    }

    private fun editAchievementSet(menu: EmulatorSettings.MenuWindow, key: String, currentId: Int?, refresh: () -> Unit) {
        editFields("RetroAchievements game match", listOf(
            InputField("Game ID from retroachievements.org/game/… (blank for automatic)", currentId?.toString().orEmpty())
        )) { values ->
            val input = values.single()
            val id = input.toIntOrNull()
            require(input.isBlank() || id != null && id > 0) { "Enter the game’s numeric RetroAchievements ID." }
            RetroAchievements.linkSet(this, key, id)
            if (menu.dialog.isShowing) refresh()
        }
    }

    private fun settingsSections(forGame: Boolean): List<String> =
        listOf("Scraper", "Emulator", "Customisation") + if (forGame) listOf("RetroAchievements") else emptyList()

    /** Pulse, the Thor's performance tuner, which Ember's Performance tab opens. */
    private val PULSE_PACKAGE = "com.kei.pulse"

    private val drawerSections = listOf("Library", "Emulators", "Appearance", "Artwork & media", "Scraping", "RetroAchievements", "System")

    /**
     * Ember's settings tabs, named and ordered as Winhanced's, with Orbit's sections each one holds. General
     * holds the look and the artwork, Performance the animations and the display, Integrations the scraper and
     * RetroAchievements. A system's emulator is chosen from its Y menu on Home.
     * Winhanced's PC-only settings have no place here.
     */
    private val glowDrawerTabs = listOf(
        "General" to listOf("Appearance", "Artwork & media"), "Libraries" to listOf("Library"),
        "Performance" to listOf("Performance"), "Controller" to emptyList(), "Integrations" to listOf("Scraping", "RetroAchievements"),
        "PC Game Streaming" to emptyList(), "Updates & Support" to listOf("System", "Device"))
    private val drawerTabs get() = if (OrbitPalette.glass) glowDrawerTabs.map { it.first } else drawerSections

    /** The Orbit sections a settings page shows, in order: one, or several under one of Ember's tabs. */
    private fun settingsParts(section: String, bottomOnly: Boolean): List<String> =
        (if (bottomOnly) null else glowDrawerTabs.firstOrNull { it.first == section }?.second?.takeIf { it.isNotEmpty() })
            ?: listOf(section)

    /** Opens the settings on a tab, named by an Orbit section or, in Ember, by one of its own tabs. */
    private fun openDrawerSection(label: String) = showDrawerSettings((
        if (OrbitPalette.glass) glowDrawerTabs.indexOfFirst { label == it.first || label in it.second }
        else drawerSections.indexOf(label)).coerceAtLeast(0))

    /** Shows a drawer tab's settings for the focused system, or the selected game in a game list. */
    private fun showDrawerSection(menu: EmulatorSettings.MenuWindow, label: String, spec: SystemSpec, game: Game?,
        toDrawer: () -> Unit) {
        fun section(only: String, title: String = label, links: (reopen: () -> Unit) -> List<SettingsLink> = { emptyList() }) {
            lateinit var reopen: () -> Unit
            reopen = { renderSettingsPage(menu, toDrawer, false, only, title, links(reopen)) }
            reopen()
        }
        when (label) {
            "Library" -> section("Library") { reopen ->
                if (game == null) emptyList()
                else listOf(SettingsLink("Collections for this game", "Add or remove ${game.title} from your collections.", game.title) {
                    showGameCollections(menu, spec, game, reopen)
                })
            }
            "Appearance" -> section("Appearance") { reopen -> appearanceLinks(menu, reopen) }
            // The artwork of a system or a game is changed from its Y menu.
            "Artwork & media" -> section("Artwork & media")
            "Scraping" -> section("Scraping")
            "System" -> section("System")
            "RetroAchievements" -> section("RetroAchievements") { reopen ->
                if (game == null) emptyList()
                else listOf(SettingsLink("Achievements for this game", "See and match the achievement set for ${game.title}.", game.title) {
                    showGameAchievements(menu, spec, game, reopen)
                })
            }
            // Every scanned system, as the old "Choose default emulators" list showed.
            "Emulators" -> EmulatorSettings.showIn(menu, populated, back = toDrawer)
            "Performance" -> section("Performance", "Performance settings") { reopen -> animationLinks(menu, reopen) }
            // Ember's tabs: each shows the Orbit sections it holds on one page, with their links.
            "General" -> section("General", "General settings") { reopen ->
                appearanceLinks(menu, reopen)
            }
            "Libraries" -> section("Libraries") { reopen ->
                if (game == null) emptyList()
                else listOf(SettingsLink("Collections for this game", "Add or remove ${game.title} from your collections.", game.title) {
                    showGameCollections(menu, spec, game, reopen)
                })
            }
            "Integrations" -> section("Integrations") { reopen ->
                if (game == null) emptyList()
                else listOf(SettingsLink("Achievements for this game", "See and match the achievement set for ${game.title}.", game.title) {
                    showGameAchievements(menu, spec, game, reopen)
                })
            }
            "Controller", "PC Game Streaming" -> section(label)
            "Updates & Support" -> section(label, "Updates & support")
        }
    }

    /** Animations for Systems and the game list. Views are chosen from the Y menu on the page they belong to. */
    private fun appearanceLinks(menu: EmulatorSettings.MenuWindow, reopen: () -> Unit): List<SettingsLink> = listOfNotNull(
        // Only the glow look's Home has arrangements to choose between.
        if (OrbitPalette.glass) SettingsLink("Home layout", "Choose how Home looks while a recent game is selected. The change applies immediately.", "Home screen",
            dropdown = Dropdown(GlowHomeLayout.entries.map { it.label }, { GlowHomeLayout.selected().ordinal }) { index ->
                val layout = GlowHomeLayout.entries[index]
                runCatching { GlowHomeLayout.save(this, layout) }.onSuccess {
                    // Settings is opened from the tiles, so Home would come back looking no different.
                    homeCursor = 0
                    glowHome?.run { this.layout = layout; showRecent() }
                }.onFailure(::showDataError)
            }, media = ::homeLayoutReel) else null,
    ) + if (OrbitPalette.glass) emptyList() else animationLinks(menu, reopen)

    /** The animations; the glow look keeps them on its Performance tab. */
    private fun animationLinks(menu: EmulatorSettings.MenuWindow, reopen: () -> Unit): List<SettingsLink> = listOf(
        SettingsLink("Systems page", "Choose animations for the Systems page.", "Animations") { showSystemAnimations(menu, reopen) },
        SettingsLink("Game list", "Choose background, launch, system switching and scrolling animations.") { showGameAnimations(menu, reopen) }
    )

    /**
     * The settings drawer opens on its own over the current page. A or Right on a tab opens that
     * tab's settings with the drawer still beside them; there the tab it is on shows its settings
     * straight away, and B in the drawer closes the settings and returns to the drawer.
     */
    private fun showSettingsDrawer(initial: Int = 0, slideIn: Boolean = true, replacing: AlertDialog? = null) {
        if (!ready || activeTab != 0 || startMenu?.isShowing == true && startMenu !== replacing) return
        // The glow look has no side drawer: its settings open straight onto their tab bar.
        if (OrbitPalette.glass) { if (replacing == null) showDrawerSettings(initial); return }
        // The console look: a square dark panel, its rows lower down, the chosen one lit with a blue bar.
        val deck = OrbitPalette.filledRows
        val screenHeight = resources.displayMetrics.heightPixels
        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (deck) setPadding(0, (screenHeight * 0.24f).toInt(), 0, 0) else setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val drawer = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            setContentView(tabs)
        }
        val rows = drawerSections.mapIndexed { index, label ->
            button(label) {
                // Open the settings over the drawer, then remove the drawer underneath without its slide-out.
                showDrawerSettings(index)
                drawer.window?.setWindowAnimations(0)
                drawer.dismiss()
            }.apply {
                // Keep long labels such as RetroAchievements on one line in the narrow drawer.
                isSingleLine = true
                if (deck) {
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    setPadding(dp(22), 0, dp(8), 0)
                    setAutoSizeTextTypeUniformWithConfiguration(10, 16, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                    DeckIcons.forLabel(label, dp(20))?.let { setCompoundDrawables(it, null, null, null); compoundDrawablePadding = dp(14) }
                    // The focused row is lit with a blue bar on its left edge; the state list follows focus by itself.
                    val lit = android.graphics.drawable.LayerDrawable(arrayOf(
                        android.graphics.drawable.ColorDrawable(DeckStyle.ROW),
                        android.graphics.drawable.ColorDrawable(DeckStyle.ACCENT))).apply {
                        setLayerGravity(1, Gravity.START or Gravity.FILL_VERTICAL)
                        setLayerWidth(1, dp(4))
                    }
                    background = android.graphics.drawable.StateListDrawable().apply {
                        addState(intArrayOf(android.R.attr.state_selected), lit)
                        addState(intArrayOf(android.R.attr.state_pressed), lit)
                        addState(intArrayOf(), android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                    }
                    // Lit as chosen rather than focused, and focusable even after touch, so the first Down
                    // moves to the next row instead of only waking focus. A tap takes focus first, then clicks.
                    isSelected = index == initial
                    isFocusableInTouchMode = true
                    setOnTouchListener { view, event ->
                        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) view.requestFocus()
                        false
                    }
                    setOnFocusChangeListener { focused, has ->
                        if (has) for (i in 0 until tabs.childCount) tabs.getChildAt(i).isSelected = tabs.getChildAt(i) === focused
                    }
                    tabs.addView(this, LinearLayout.LayoutParams(-1, (screenHeight * 0.063f).toInt()))
                } else {
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                    tabs.addView(this, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(4) })
                }
            }
        }
        // In the console look the lit row is the one Up and Down move and A opens, whether or not it has focus yet.
        var chosen = initial.coerceIn(rows.indices)
        drawer.setOnKeyListener { _, key, event ->
            if (StickPress.ignored(event)) return@setOnKeyListener true
            when (key) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (!deck) false else {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        chosen = (chosen + if (key == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1).coerceIn(rows.indices)
                        rows.forEachIndexed { i, row -> row.isSelected = i == chosen }
                        rows[chosen].requestFocus()
                    }
                    true
                }
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                        if (deck) rows[chosen].performClick() else drawer.currentFocus?.performClick()
                    }
                    true
                }
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_START -> {
                    if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) drawer.dismiss()
                    true
                }
                else -> false
            }
        }
        drawer.window?.setWindowAnimations(if (slideIn) R.style.OrbitSettingsDrawerAnimation else 0)
        drawer.show()
        drawer.window?.apply {
            // A full-height panel flush with the left edge, not a floating box.
            setGravity(Gravity.LEFT or Gravity.TOP)
            setLayout(if (deck) maxOf(dp(168), (resources.displayMetrics.widthPixels * 0.25f).toInt()) else dp(168),
                android.view.WindowManager.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(GradientDrawable().apply {
                setColor(if (deck) DeckStyle.PANEL else OrbitPalette.panel)
                val r = if (deck) 0f else dp(18).toFloat()
                cornerRadii = floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
            })
            decorView.setPadding(0, 0, 0, 0)
            setDimAmount(if (deck) 0.6f else 0.15f)
            // Restore the slide-out for closing once it has appeared without one.
            if (!slideIn) decorView.post { setWindowAnimations(R.style.OrbitSettingsDrawerAnimation) }
            // Close the settings underneath only once the drawer has drawn over them, so the page
            // never shows without the drawer in between.
            if (replacing != null) OneShotPreDrawListener.add(decorView) {
                decorView.postDelayed({ replacing.dismiss() }, 32)
            }
        }
        rows.getOrNull(initial)?.requestFocus()
        // Once the window is up, so the first Down moves from the chosen row rather than onto it.
        drawer.window?.decorView?.post { rows.getOrNull(initial)?.requestFocus() }
        FrontendNavigationBar.apply(this, drawer.window)
    }

    /** The settings for one drawer tab, with the drawer beside them. */
    private fun showDrawerSettings(initial: Int) {
        if (!ready || activeTab != 0 || startMenu?.isShowing == true) return
        val host = settingsShortcutHost()
        val spec = if (library) system else focusedBrowseSystem ?: system
        val game = if (library) games.getOrNull(gameCursor) else null
        val menu = settingsMenuWindow(host, fullScreen = true, smoothSelection = true)
        val toDrawer = { if (!menu.focusSidebar()) menu.dialog.dismiss() }
        val tabs = drawerTabs
        menu.sidebar(tabs, initial, slideIn = false, leave = { index ->
            // The glow look opens settings from Home's tiles, so B on its tab bar goes straight back there.
            if (host === this && !OrbitPalette.glass) showSettingsDrawer(index, slideIn = false, replacing = menu.dialog)
            else menu.dialog.dismiss()
        }) { index ->
            val started = android.os.SystemClock.elapsedRealtime()
            showDrawerSection(menu, tabs[index], spec, game, toDrawer)
            android.util.Log.i("OrbitSettings", "${tabs[index]} shown in ${android.os.SystemClock.elapsedRealtime() - started} ms")
        }
        updateSystemsMusic()
    }

    private fun showSystemMenu(spec: SystemSpec, host: Activity = this, initialSection: Int = 0) {
        if (startMenu?.isShowing == true) return
        val currentGame = if (library && system == spec) games.getOrNull(gameCursor) else null
        val menu = settingsMenuWindow(host, fullScreen = OrbitThemeArtwork.screen(host) == "top", smoothSelection = true)
        val customArtwork = currentGame?.let { GameCustomArtworkPanel(this, { menu }, spec, it) }
        val sections = settingsSections(currentGame != null)
        var section = initialSection.coerceIn(sections.indices)
        fun showScraper(selected: Int = 0) {
            val artworkLabel = if (customArtwork == null) "System artwork" else "View or change artwork"
            val labels = buildList<() -> String> {
                add { artworkLabel }
                add { "Media types" }
                add { "Hide media" }
            }
            menu.liveActions("Scraper", labels, { position ->
                val back = { showScraper(position) }
                when (position) {
                    0 -> if (customArtwork != null) customArtwork.showImages(back)
                        else SystemArtworkSettingsPanel(this, { menu }, spec).show(back)
                    1 -> showScraperMediaTypes(menu, back)
                    2 -> GameMediaSettingsPanel(this, menu).show(back)
                }
            }, menu.dialog::dismiss, initialSelection = selected)
        }
        lateinit var restoreTabs: () -> Unit
        fun home() {
            menu.selectTab(section)
            when(sections[section]) {
                "Emulator" -> if(currentGame!=null) EmulatorSettings.showForGame(menu,spec,currentGame) { menu.dialog.dismiss() }
                    else EmulatorSettings.showForSystemIn(menu,spec,{}, { menu.dialog.dismiss() })
                "Scraper" -> showScraper()
                "RetroAchievements" -> currentGame?.let { showGameAchievements(menu, spec, it, menu.dialog::dismiss) }
                "Customisation" -> menu.actions("Customisation", buildList {
                    add((if (currentGame == null) "Animations" else "Animation") to {
                        if (currentGame != null) showGameAnimations(menu, ::home)
                        else showSystemAnimations(menu, ::home)
                    })
                    if (currentGame == null) {
                        add("Systems view" to { showSystemViews(menu, ::home) })
                        add("Systems panel" to { showSystemsPanel(menu, ::home) })
                    }
                    else {
                        add("Game list view" to { showGameViews(menu, ::home) })
                        add("Collections" to { showGameCollections(menu, spec, currentGame, ::home) })
                    }
                })
            }
        }
        restoreTabs = {
            menu.tabs(if (currentGame != null) "Game Settings" else "System Settings",
                currentGame?.let { "${it.title} · ${spec.title}" } ?: spec.title,
                sections, section, compactTabs = currentGame != null) { section = it; home() }
            menu.onShoulder = { direction -> section = (section + direction + sections.size) % sections.size; home() }
            home()
        }
        restoreTabs()
    }
    private fun showScraperMediaTypes(menu: EmulatorSettings.MenuWindow, back: () -> Unit) {
        val preferences = getSharedPreferences("scraper_credentials", 0)
        val categories = ScraperMediaTypes.categories
        val defaults = categories.map { it.folder }.toSet()
        fun enabled() = preferences.getStringSet("media.categories", defaults).orEmpty()
        val labels = categories.map { category ->
            { "${category.title} · ${if (category.folder in enabled()) "On" else "Off"}" }
        }
        menu.liveActions("Media types", labels, { position ->
            val type = categories[position].folder
            val next = enabled().toMutableSet()
            if (!next.add(type)) next.remove(type)
            preferences.edit().putStringSet("media.categories", next).apply()
        }, back)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if(showingCompanion)return true
        if (!ready) {
            if (keyCode == KeyEvent.KEYCODE_BUTTON_B || keyCode == KeyEvent.KEYCODE_BACK) {
                // Setup's scan carries on in the background; the library fills in as it finds the rest.
                if (waitingForSetupScan) openAfterSetupScan() else skipStartup.set(true)
            }
            if (keyCode == KeyEvent.KEYCODE_BUTTON_A) currentFocus?.performClick()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BUTTON_Y || keyCode == KeyEvent.KEYCODE_BUTTON_START || keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_BUTTON_SELECT) {
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BUTTON_B || keyCode == KeyEvent.KEYCODE_BACK) {
            if (activeTab == 2) {
                if (settingsDetailView?.hasFocus() == true) settingsCategoryView?.requestFocus() else if(event.repeatCount==0)returnToPreviousPage()
            } else if(activeTab==3) { if(event.repeatCount==0 && themeGallery?.back()!=true)returnToPreviousPage() }
            else if(activeTab==4) { if(scrapingDetails?.hasFocus()==true)scrapingSidebar?.requestFocus() else if(event.repeatCount==0)returnToPreviousPage() }
            else if(event.repeatCount==0 && (library || activeTab!=0))returnToPreviousPage()
            return true
        }
        if (gameList?.hasFocus() == true && (keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_DPAD_UP)) {
            if (keyCode != KeyEvent.KEYCODE_DPAD_UP || gameCursor > 0) {
                moveGameCursor(gameCursor + if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1)
                return true
            }
        }
        if (keyCode == KeyEvent.KEYCODE_BUTTON_A) {
            val list = gameList
            if (list?.hasFocus() == true && list.count > 0) {
                val position = gameCursor
                list.performItemClick(list.selectedView, position, list.getItemIdAtPosition(position))
            } else currentFocus?.performClick()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if(showingCompanion)return true
        if(keyCode in listOf(KeyEvent.KEYCODE_BACK,KeyEvent.KEYCODE_BUTTON_B) && !event.isCanceled && ready) {
            if(OrbitThemeArtwork.screen(this)=="top")DualScreenCoordinator.returnBottomToFrontend()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BUTTON_Y) {
            if (ready && activeTab == 0 && library && !event.isCanceled && startMenu?.isShowing != true) {
                games.getOrNull(gameCursor)?.let(::showGameQuickMenu)
            }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BUTTON_SELECT) {
            // Let go after Select + X, it has done its part.
            if (selectChord) { selectChord = false; return true }
            // Ember leaves Select alone, as Winhanced does: its menus open from Y and the settings tiles instead.
            if (OrbitPalette.glass) return true
            if (ready && activeTab == 0 && !event.isCanceled &&
                activeSplitTileMenu()?.shortcutSelected!=true) {
                val target = if (library) system else focusedBrowseSystem ?: return true
                if (target == retroAchievementsSystem) openRetroAchievementsPage()
                else if (populated.isNotEmpty()) showSystemMenu(target,settingsShortcutHost())
            }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BUTTON_START || keyCode == KeyEvent.KEYCODE_MENU) {
            if (ready && !event.isCanceled) startPressed()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }
}

class CompanionActivity : MainActivity()
