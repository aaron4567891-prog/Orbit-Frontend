package au.retrocove.frontend

import android.app.Activity
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*
import java.util.concurrent.Executors

/** The player's own games for the theme gallery's pictures: recent games, systems, one system's library and its art. */
internal class ThemeSamples(val recent: List<Pair<SystemSpec, Game>>, val systems: List<SystemSpec>, val count: (SystemSpec) -> Int,
    val spec: SystemSpec, val games: List<Game>, val artwork: GameLogoRows, val settings: List<String>, val theatreCount: Int)

/** Gallery and authoring for original Orbit themes. */
class ThemeGalleryPanel(private val activity:Activity,private val columns:Int=3,private val exit:(()->Unit)?=null,
    private val changed:()->Unit) {
    companion object {
        private val worker=Executors.newSingleThreadExecutor()
        /** The console looks' previews, drawn by their own screens, kept by theme, colours and page once their art is in. */
        private val looks=HashMap<String,Bitmap>()
        /** How many times a look is drawn again while its covers and fan art arrive, half a second apart. */
        private const val LOOK_RENDERS=8
    }
    /** The player's own games, when Orbit has them; the pictures fall back to sample names without. */
    private val samples=(activity as? MainActivity)?.themeSamples()
    /** Looks still being drawn as their art arrives: the screen drawn off screen, its latest picture and how often it was drawn. */
    private class Building(val view:View, var picture:Bitmap?=null, var renders:Int=0)
    private val building=HashMap<String,Building>()
    private val blue=OrbitPalette.highlight
    private val muted=OrbitPalette.muted
    private val wide get() = activity.resources.configuration.screenWidthDp >= 600
    val view=LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(6), dp(8), dp(6))
        // In Ember it opens in the settings' glass panel, which shows through it.
        setBackgroundColor(if (OrbitPalette.glass) Color.TRANSPARENT else OrbitPalette.window)
    }
    var initialFocus:View=view
        private set
    private var details:OrbitThemes.Theme?=null
    private var returnFromTool: (() -> Unit)? = null
    var isRebuilding=false
        private set
    private val controls=mutableListOf<View>()
    private var scroll:ScrollView?=null
    private var galleryColumns = columns
    init { gallery(false) }
    private fun dp(value:Int)=(value*activity.resources.displayMetrics.density).toInt()
    private fun text(value:String,size:Float,color:Int=GlowStyle.ink())=TextView(activity).apply { text=value;textSize=size;setTextColor(color) }
    private fun background(focused:Boolean=false)=GradientDrawable().apply {
        if (OrbitPalette.glass) { OrbitPalette.glassRow(this,focused,activity.resources.displayMetrics.density); return@apply }
        setColor(Color.rgb(20,29,42));cornerRadius=dp(14).toFloat();setStroke(dp(if(focused)2 else 1),if(focused)blue else Color.rgb(38,51,68))
    }
    private fun focusable(row:View,click:()->Unit) {
        row.isFocusable=true;row.isFocusableInTouchMode=true;row.isClickable=true;row.defaultFocusHighlightEnabled=false
        row.background=background();row.setOnFocusChangeListener { v,focus -> v.background=background(focus) };row.setOnClickListener { click() }
        var startX=0f;var startY=0f
        row.setOnTouchListener { v,event ->
            when(event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startX=event.x;startY=event.y;true }
                MotionEvent.ACTION_UP -> {
                    if(kotlin.math.abs(event.x-startX)<dp(12) && kotlin.math.abs(event.y-startY)<dp(12)) { v.requestFocus();v.performClick() }
                    true
                }
                else -> true
            }
        }
    }
    private fun action(label:String,click:()->Unit)=Button(activity).apply {
        text=label;isAllCaps=false;textSize=14f;setTextColor(GlowStyle.ink());backgroundTintList=null;focusable(this,click)
        setPadding(dp(6), 0, dp(6), 0)
    }
    private fun toolbar(title: String, back: (() -> Unit)? = null) = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        if (back != null) {
            val size = if (title.isEmpty()) LinearLayout.LayoutParams(0, dp(44), 1f)
                else LinearLayout.LayoutParams(dp(88), dp(44))
            addView(action("‹ Back", back), size)
        }
        if (title.isNotEmpty()) {
            addView(text(title, 20f).apply {
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(if (back == null) 0 else 10), 0, dp(6), 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }
    private fun retainFocus() {
        isRebuilding=true
        if(view.hasFocus()) {
            val policy=view.descendantFocusability
            view.descendantFocusability=ViewGroup.FOCUS_BLOCK_DESCENDANTS
            view.isFocusableInTouchMode=true;view.requestFocus()
            view.descendantFocusability=policy
        }
    }
    /**
     * Slate's and Ember's own Home and game list, drawn off screen at the screen's size from the player's own games
     * and shrunk, so a preview looks just as the theme will. It is drawn again a few times as the covers and fan art
     * arrive, then kept. Other looks, and the two-screen layout, are sketched instead. Null until there is a picture.
     */
    private fun lookPreview(theme:OrbitThemes.Theme,games:Boolean):Pair<Bitmap,Boolean>? {
        if(!DeckStyle.active(theme) || theme.libraryScreen=="bottom")return null
        val key="${theme.id}/$games/${theme.background}/${theme.accent}/${samples?.recent?.firstOrNull()?.second?.uri}"
        looks[key]?.let { return it to true }
        val metrics=activity.resources.displayMetrics
        val w=maxOf(metrics.widthPixels,metrics.heightPixels).coerceAtLeast(960); val h=(w*9/16)
        val look=building[key] ?: (runCatching { OrbitThemes.drawingPreview(theme) { lookView(theme,games) } }.getOrNull()
            ?.let { Building(it) } ?: return null).also { building[key]=it }
        val drawn=runCatching { OrbitThemes.drawingPreview(theme) {
            look.view.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY))
            look.view.layout(0,0,w,h)
            val full=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            look.view.draw(Canvas(full))
            Bitmap.createScaledBitmap(full,960,540,true).also { if(it!==full)full.recycle() }
        } }.getOrNull() ?: return look.picture?.let { it to false }
        look.picture=drawn
        look.renders++
        val done=samples==null || look.renders>=LOOK_RENDERS
        if(done) { looks[key]=drawn;building.remove(key) }
        return drawn to done
    }

    /** The theme's own screen for a preview: Home, or the first system's game list, with the player's games. */
    private fun lookView(theme:OrbitThemes.Theme,games:Boolean):View {
        val own=samples
        val picks=own?.systems?.take(8) ?: listOf("psx","snes","gba","n64","genesis").mapNotNull { id -> SystemCatalog.entries.firstOrNull { it.id==id } }
        val spec=own?.spec ?: picks.first()
        val sample=own?.games?.takeIf { it.isNotEmpty() } ?: listOf("Crash Bandicoot: Warped","Final Fantasy VII","Gran Turismo","Spyro the Dragon",
            "Tekken 3","Metal Gear Solid","Ape Escape","MediEvil","Driver","Resident Evil 2","Silent Hill","Tony Hawk's Pro Skater 2")
            .mapIndexed { i,title -> Game(title,android.net.Uri.parse("orbit-preview://game/$i")) }
        val recent=own?.recent ?: sample.take(4).map { spec to it }
        val count:(SystemSpec)->Int=own?.count ?: { 184 }
        val artwork=own?.artwork ?: GameLogoRows(activity)
        return when {
            games -> DeckLibraryView(activity,theme,spec,sample,picks.map { it.title to count(it) },picks.indexOf(spec).coerceAtLeast(0),
                artwork,0,false,{},{},{},{}).also { it.prepareOffscreen() }
            DeckStyle.glow(theme) -> GlowHomeView(activity,theme,recent.take(6),picks,artwork,count,
                own?.settings ?: listOf("General","Libraries","Performance","Integrations"),0,{},{ _,_ -> },{ _,_ -> },{},{},{},{},{},
                own?.theatreCount ?: 5,{},{},{ _,_ -> })
            else -> HomeView(activity,theme,recent.take(6),picks,artwork,count,0,{},{ _,_ -> },{ _,_ -> },{})
        }
    }

    /** A theme's picture, a screen's shape, as the gallery draws it: for the welcome setup's choice of look. */
    internal fun picture(theme: OrbitThemes.Theme): View = preview(theme, screenShape = true)

    /** [screenShape] makes the preview as tall as a screen of its width, so the whole picture shows. */
    private fun preview(theme:OrbitThemes.Theme,games:Boolean=false,screenShape:Boolean=false)=object:View(activity) {
        val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
            if(!screenShape) { super.onMeasure(widthMeasureSpec,heightMeasureSpec);return }
            val w=MeasureSpec.getSize(widthMeasureSpec)
            setMeasuredDimension(w,w*9/16)
        }
        val split=theme.libraryScreen=="bottom"
        // The player's own systems and games where Orbit has them, so the sketch shows their library.
        val spec=samples?.spec ?: SystemSpec("psx","PlayStation","PS","",emptySet())
        val consoles=samples?.systems?.take(18) ?: listOf(spec,SystemSpec("snes","Super Nintendo","SNES","",emptySet()),
            SystemSpec("gba","Game Boy Advance","GBA","",emptySet()))
        val titles=samples?.games?.takeIf { it.isNotEmpty() }?.take(18)
        val pictures=HashMap<String,Bitmap?>()
        /** A game's picture from the player's scraped art, asked for once and drawn when it arrives. */
        fun picture(game:Game,type:String,fallback:String?):Bitmap? {
            val own=samples ?: return null
            val key="${game.uri}/$type"
            if(key !in pictures) { pictures[key]=null;own.artwork.artwork(spec,game,type,fallback,Any()) { pictures[key]=it;invalidate() } }
            return pictures[key]
        }
        override fun onDraw(canvas:Canvas) {
            val scale = minOf(width / 960f, height / 540f)
            canvas.drawColor(theme.background)
            lookPreview(theme,games)?.let { (look,done) ->
                val left=(width-960*scale)/2; val top=(height-540*scale)/2
                paint.isFilterBitmap=true;canvas.drawBitmap(look,null,RectF(left,top,left+960*scale,top+540*scale),paint)
                if(!done)postInvalidateDelayed(500)
                return
            }
            val checkpoint = canvas.save()
            canvas.translate((width - 960 * scale) / 2, (height - 540 * scale) / 2)
            canvas.scale(scale, scale)
            if(split) {
                val top=Rect(232,8,728,267)
                val topScreen=OrbitThemeArtwork.artworkScreen(activity,"top",theme)
                val screen=canvas.save()
                canvas.clipPath(Path().apply { addRoundRect(RectF(top),18f,18f,Path.Direction.CW) })
                OrbitThemeArtwork.systemHeroBackground(activity,theme,spec,topScreen).apply { bounds=top;draw(canvas) }
                canvas.restoreToCount(screen)
                canvas.translate(264f,281f);canvas.scale(0.45f,0.45f)
                canvas.clipPath(Path().apply { addRoundRect(RectF(0f,0f,960f,540f),32f,32f,Path.Direction.CW) })
            }
            OrbitThemeArtwork.background(activity,theme,if(split)"bottom" else OrbitThemeArtwork.screen(activity)).apply { setBounds(0,0,960,540);draw(canvas) }
            paint.color=theme.muted;paint.textSize=15f;if(games)canvas.drawText("${spec.title.uppercase()} / GAMES",38f,45f,paint)
            if(split) {
                drawSplitTiles(canvas)
            } else if(games) {
                val labels=titles?.take(6)?.map { it.title } ?: listOf("007: The World Is Not Enough","Crash Bandicoot: Warped","Final Fantasy VII","Gran Turismo","Spyro the Dragon")
                paint.textSize=20f
                labels.forEachIndexed { i,name ->
                    paint.color=if(i==1)theme.accent else theme.text
                    canvas.drawText(android.text.TextUtils.ellipsize(name,android.text.TextPaint(paint),360f,android.text.TextUtils.TruncateAt.END).toString(),44f,132f+i*59f,paint)
                }
                paint.style=Paint.Style.STROKE;paint.strokeWidth=2f;paint.color=theme.accent
                canvas.drawRoundRect(RectF(32f,150f,418f,208f),6f,6f,paint);paint.style=Paint.Style.FILL
                // The selected game's own screenshot and cover, as its media view shows them.
                val chosen=titles?.getOrNull(1) ?: titles?.firstOrNull()
                val area=RectF(460f,100f,914f,435f)
                val shot=chosen?.let { picture(it,"screenshot","fanart") }
                if(shot!=null) {
                    val clip=canvas.save()
                    canvas.clipPath(Path().apply { addRoundRect(area,14f,14f,Path.Direction.CW) })
                    OrbitThemeArtwork.drawImage(canvas,shot,area,true)
                    canvas.restoreToCount(clip)
                    chosen.let { picture(it,"cover","3dbox") }?.let { cover ->
                        val h=area.height()*0.62f; val w=h*cover.width/cover.height
                        OrbitThemeArtwork.drawImage(canvas,cover,RectF(area.right-w-16f,area.bottom-h-16f,area.right-16f,area.bottom-16f))
                    }
                } else OrbitSystemArtwork.draw(canvas,area,spec,theme)
            } else if(theme.systemLayout=="artwork" || OrbitThemeArtwork.image(activity,theme,"hero",spec)!=null) {
                paint.color=theme.text;paint.textSize=45f;paint.typeface=Typeface.DEFAULT_BOLD
                canvas.drawText(android.text.TextUtils.ellipsize(spec.title,android.text.TextPaint(paint),400f,android.text.TextUtils.TruncateAt.END).toString(),38f,235f,paint)
                val games=samples?.count?.invoke(spec) ?: 184
                paint.typeface=Typeface.DEFAULT;paint.color=theme.muted;paint.textSize=19f;canvas.drawText(if(games==1)"1 game" else "$games games",38f,281f,paint)
                // The next systems along, as small marks under the selected one.
                consoles.filter { it!=spec }.take(4).forEachIndexed { i,next ->
                    val mark=RectF(38f+i*96f,330f,118f+i*96f,410f)
                    OrbitConsoleImages.cached(next)?.let { OrbitThemeArtwork.drawImage(canvas,it,mark) }
                        ?: OrbitSystemArtwork.draw(canvas,mark,next,theme)
                }
                val area=RectF(466f,103f,918f,425f)
                OrbitSystemArtwork.drawForScreen(activity,canvas,area,spec,theme)
            } else {
                listOf("PlayStation","Super Nintendo","Game Boy Advance").forEachIndexed { i,name ->
                    paint.color=theme.surface;val left=38f+i*300f;canvas.drawRoundRect(RectF(left,150f,left+280f,388f),14f,14f,paint)
                    paint.color=theme.text;paint.textSize=22f;canvas.drawText(name,left+16f,264f,paint)
                }
            }
            canvas.restoreToCount(checkpoint)
        }
        private fun drawSplitTiles(canvas:Canvas) {
            val inset=8f
            for(index in 0 until 18) {
                val x=78f+(index%6)*135f
                val y=66f+(index/6)*139f
                val tile=RectF(x,y,x+125f,y+125f)
                paint.color=theme.text
                canvas.drawRoundRect(tile,17f,17f,paint)
                val icon=RectF(tile).apply { inset(inset,inset) }
                val cover=if(games) titles?.getOrNull(index)?.let { picture(it,"cover","3dbox") } else null
                if(!games && index<consoles.size) {
                    OrbitConsoleImages.cached(consoles[index])?.let { OrbitThemeArtwork.drawImage(canvas,it,icon) }
                        ?: OrbitSystemArtwork.draw(canvas,icon,consoles[index],theme)
                } else if(cover!=null) {
                    OrbitThemeArtwork.drawImage(canvas,cover,icon)
                } else {
                    paint.color=if(index%3==0)theme.accent else if(index%3==1)theme.surface else theme.muted
                    canvas.drawRoundRect(icon,11f,11f,paint)
                }
                if(index==0) {
                    paint.color=Color.WHITE;paint.style=Paint.Style.STROKE;paint.strokeWidth=9f
                    canvas.drawRoundRect(tile,17f,17f,paint)
                    paint.color=SplitLibraryGrid.selectionBlue;paint.strokeWidth=6f
                    canvas.drawRoundRect(tile,17f,17f,paint);paint.style=Paint.Style.FILL
                }
            }
            if(games) {
                paint.color=theme.surface
                canvas.drawRoundRect(RectF(32f,485f,928f,529f),14f,14f,paint)
                paint.color=theme.text;paint.textSize=20f
                canvas.drawText("‹ Systems",48f,514f,paint)
                canvas.drawText(android.text.TextUtils.ellipsize(titles?.firstOrNull()?.title ?: "007: The World Is Not Enough",android.text.TextPaint(paint),720f,android.text.TextUtils.TruncateAt.END).toString(),185f,514f,paint)
            }
        }
        init { contentDescription="${theme.name} · ${if(games)"Game list" else "Systems"} preview"
            (if(!games)consoles.take(if(split)18 else 5) else listOf(spec)).forEach { OrbitConsoleImages.request(activity,it) { invalidate() } }
            if(split)OrbitThemeArtwork.requestHero(activity,theme,spec,OrbitThemeArtwork.artworkScreen(activity,"top",theme)) { invalidate() }
            else OrbitThemeArtwork.requestSystemArtwork(activity,theme,spec) { invalidate() }
        }
    }
    private fun gallery(focus:Boolean=true) {
        retainFocus();details=null;returnFromTool=null;controls.clear();view.removeAllViews()
        // Ember's panel already names the page, and B goes back from it.
        val header = if (OrbitPalette.glass) LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
            else toolbar(if (wide) "Themes" else "", exit)
        val create=action("＋ Create theme",::createTheme)
        val reload=action("Reload") { worker.execute {
            val result=runCatching { OrbitThemes.refresh(activity) }
            activity.runOnUiThread { if(!activity.isDestroyed)result.onSuccess { gallery() }.onFailure { error(it) } }
        } }
        controls.add(create);controls.add(reload)
        header.addView(create, if (OrbitPalette.glass) LinearLayout.LayoutParams(0, dp(44), 1.5f).apply { marginEnd = dp(8) }
            else if (wide) LinearLayout.LayoutParams(dp(150), dp(44)) else LinearLayout.LayoutParams(0, dp(44), 1.5f))
        header.addView(reload, if (wide && !OrbitPalette.glass) LinearLayout.LayoutParams(dp(90), dp(44)) else LinearLayout.LayoutParams(0, dp(44), 1f))
        view.addView(header)
        val horizontalInset = if (exit == null) 16 else 48
        val availableWidth = activity.resources.configuration.screenWidthDp - horizontalInset
        galleryColumns = if (usesThorLayout) columns else (availableWidth / 160).coerceIn(1, columns)
        val grid=GridLayout(activity).apply { columnCount=galleryColumns }
        scroll=ScrollView(activity).apply { defaultFocusHighlightEnabled=false;addView(grid) }
        view.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val cardWidth = availableWidth / galleryColumns - 10
        val cardHeight = (cardWidth * 9 / 16 + 54).coerceIn(144, 280)
        val activeTheme = OrbitThemes.current().id
        OrbitThemes.list().forEachIndexed { index,theme ->
            val card=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(6),dp(6),dp(6),dp(8)) }
            // In Ember's panel the cards are sized by the panel, not the screen: each picture keeps the screen's shape.
            if (OrbitPalette.glass) card.addView(preview(theme,screenShape=true),LinearLayout.LayoutParams(-1,-2))
            else card.addView(preview(theme),LinearLayout.LayoutParams(-1,0,1f))
            card.addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(6), dp(4), 0)
                addView(text(theme.name, 18f).apply {
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (theme.id == activeTheme) addView(text("✓ Active", 12f, if (OrbitPalette.glass) GlowStyle.accentInk() else blue))
            })
            focusable(card) { showDetails(theme) };controls.add(card)
            grid.addView(card,GridLayout.LayoutParams(GridLayout.spec(index/galleryColumns),GridLayout.spec(index%galleryColumns,1f)).apply {
                width=0;height=if (OrbitPalette.glass) GridLayout.LayoutParams.WRAP_CONTENT else dp(cardHeight);setMargins(dp(5),dp(5),dp(5),dp(9))
            })
            if(theme.id==activeTheme)initialFocus=card
        }
        if(initialFocus !in controls)initialFocus=controls.first()
        controls.forEach { it.setOnKeyListener { _,_,event -> handleNavigation(event) } }
        if(focus)initialFocus.post { initialFocus.requestFocus();isRebuilding=false } else isRebuilding=false
    }
    private fun showDetails(theme:OrbitThemes.Theme) {
        retainFocus();details=theme;returnFromTool=null;view.removeAllViews()
        val header = toolbar(theme.name) { gallery() }
        header.addView(action("Artwork credits") {
            val credits=activity.assets.open("system-artwork/ARTWORK-CREDITS.md").bufferedReader().use { it.readText() }
            showTool("Console artwork credits", { showDetails(theme) }) {
                val creditsView = text("Artwork by viking, faeran and contributors. Creative Commons Attribution-NonCommercial-ShareAlike 2.0.\n\n$credits", 14f)
                addView(ScrollView(activity).apply { defaultFocusHighlightEnabled = false; addView(creditsView) },
                    LinearLayout.LayoutParams(-1, 0, 1f))
            }
        },LinearLayout.LayoutParams(dp(if (wide) 132 else 105),dp(44)))
        view.addView(header)
        if (theme.description.isNotBlank()) {
            view.addView(text(theme.description, 13f, muted).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(4), 0, dp(4))
            })
        }
        val previewHost=FrameLayout(activity)
        previewHost.addView(preview(theme),FrameLayout.LayoutParams(-1,-1))
        view.addView(previewHost,LinearLayout.LayoutParams(-1,0,1f).apply { topMargin=dp(4);bottomMargin=dp(6) })
        worker.execute {
            OrbitThemeArtwork.prepare(activity,theme)
            activity.runOnUiThread { if(details?.id==theme.id)previewHost.getChildAt(0)?.invalidate() }
        }
        val choices=LinearLayout(activity)
        choices.addView(action("Systems preview") { previewHost.removeAllViews();previewHost.addView(preview(theme),FrameLayout.LayoutParams(-1,-1)) },LinearLayout.LayoutParams(0,dp(44),1f))
        choices.addView(action("Game list preview") { previewHost.removeAllViews();previewHost.addView(preview(theme,true),FrameLayout.LayoutParams(-1,-1)) },LinearLayout.LayoutParams(0,dp(44),1f))
        val apply=action(if(OrbitThemes.current().id==theme.id)"✓ Applied" else "Apply theme") {
            worker.execute {
                val result=runCatching { OrbitThemes.apply(activity,theme) }
                activity.runOnUiThread { if(!activity.isDestroyed)result.onSuccess {
                    changed()
                    if(view.isAttachedToWindow)showDetails(theme)
                }.onFailure { error(it) } }
            }
        }
        val actions=if (wide) choices else LinearLayout(activity)
        actions.addView(apply,LinearLayout.LayoutParams(0,dp(48),1f))
        if(OrbitThemes.canDelete(theme))actions.addView(action("Delete theme") { deleteTheme(theme) },LinearLayout.LayoutParams(0,dp(48),1f).apply { leftMargin=dp(8) })
        if (!wide) view.addView(choices)
        view.addView(actions,LinearLayout.LayoutParams(-1,dp(48)).apply { topMargin=dp(4) })
        initialFocus=apply;apply.post { apply.requestFocus();isRebuilding=false }
    }
    private fun showTool(title: String, back: () -> Unit, body: LinearLayout.() -> Unit) {
        retainFocus()
        returnFromTool = back
        controls.clear()
        view.removeAllViews()
        val header = toolbar(title, back)
        view.addView(header)
        view.body()
        header.getChildAt(0).requestFocus()
        isRebuilding = false
    }
    private fun deleteTheme(theme:OrbitThemes.Theme) {
        if(!OrbitThemes.canDelete(theme))return
        val back = { showDetails(theme) }
        showTool("Delete ${theme.name}?", back) {
            addView(text("If this theme is active, Midnight will be applied.", 14f, muted))
            lateinit var delete: Button
            delete = action("Delete theme") {
                if (delete.isEnabled) {
                    delete.isEnabled = false
                    val active = OrbitThemes.current().id == theme.id
                    worker.execute {
                        val result = runCatching { OrbitThemes.delete(activity, theme) }
                        activity.runOnUiThread {
                            if (!activity.isDestroyed) {
                                delete.isEnabled = true
                                result.onSuccess {
                                    if (active) changed()
                                    gallery(focus = view.hasFocus())
                                }.onFailure { error(it) }
                            }
                        }
                    }
                }
            }
            addView(delete, LinearLayout.LayoutParams(-1, dp(48)))
        }
    }
    private fun createTheme() {
        val back = { gallery() }
        val bases = OrbitThemes.list()
        var baseIndex = bases.indexOfFirst { it.id == OrbitThemes.current().id }.coerceAtLeast(0)
        val name = EditText(activity).apply { hint = "Theme name"; setSingleLine(); keepKeyboardInline(); setText("My Retro Cove theme"); selectAll() }
        showTool("Create Retro Cove theme", back) {
            addView(name)
            lateinit var base: Button
            base = action("Starting layout · ${bases[baseIndex].name}") {
                baseIndex = (baseIndex + 1) % bases.size
                base.text = "Starting layout · ${bases[baseIndex].name}"
            }
            addView(base, LinearLayout.LayoutParams(-1, dp(48)))
            lateinit var create: Button
            create = action("Create") {
                val title = name.text.toString().trim()
                if (title.isEmpty() || title.length > 60) name.error = "Enter a name with 1–60 characters"
                else if (create.isEnabled) {
                    create.isEnabled = false
                    val selected = bases[baseIndex]
                    worker.execute {
                        val result = runCatching { OrbitThemes.create(activity, title, selected) }
                        activity.runOnUiThread {
                            if (!activity.isDestroyed) {
                                create.isEnabled = true
                                result.onSuccess { if (returnFromTool === back) showDetails(it) else gallery(focus = view.hasFocus()) }
                                    .onFailure { error(it) }
                            }
                        }
                    }
                }
            }
            addView(create, LinearLayout.LayoutParams(-1, dp(48)))
        }
        name.requestFocus()
    }
    private fun error(error:Throwable)=Toast.makeText(activity,error.message ?: "Could not update theme",Toast.LENGTH_LONG).show()
    fun back():Boolean {
        returnFromTool?.let { it(); return true }
        if(details==null)return false
        gallery()
        return true
    }
    fun handleNavigation(event:KeyEvent):Boolean {
        if(details!=null)return false
        val current=controls.indexOfFirst { it.hasFocus() };if(current<0)return false
        val key=event.keyCode
        if(key in setOf(KeyEvent.KEYCODE_BUTTON_A,KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER)) {
            if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0)controls[current].performClick();return true
        }
        val next=when(key) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if(current==0 || (current>=2 && (current-2)%galleryColumns==0))return false else current-1
            KeyEvent.KEYCODE_DPAD_RIGHT -> if(current==0)1 else if(current>=2 && (current-2)%galleryColumns<galleryColumns-1)minOf(current+1,controls.lastIndex) else current
            KeyEvent.KEYCODE_DPAD_UP -> if(current<2)current else if(current-2<galleryColumns)minOf(current-2,1) else current-galleryColumns
            KeyEvent.KEYCODE_DPAD_DOWN -> if(current<2)minOf(2+minOf(current,galleryColumns-1),controls.lastIndex) else minOf(current+galleryColumns,controls.lastIndex)
            else -> return false
        }
        if(event.action==KeyEvent.ACTION_DOWN) {
            val target=controls[next];target.requestFocus()
            if(next>=2)target.requestRectangleOnScreen(Rect(0,0,target.width,target.height),false)
        }
        return true
    }
}
