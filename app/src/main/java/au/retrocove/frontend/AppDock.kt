package au.retrocove.frontend

import android.animation.ValueAnimator
import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.*

/** Portable dock preferences shared by the bottom screen and its settings. */
object AppDock {
    fun enabled(context:Context)=UserDataStore.cachedInt("appDockEnabled",1)==1
    fun component(context:Context,slot:Int)=UserDataStore.cachedString("settings","appDockSlot$slot")
        ?.let(ComponentName::unflattenFromString)
    fun label(context:Context,slot:Int):String {
        val component=component(context,slot) ?: return "Empty"
        return runCatching { context.packageManager.getActivityInfo(component,0).loadLabel(context.packageManager).toString() }.getOrDefault("App unavailable")
    }
    fun choose(activity:Activity,slot:Int,changed:()->Unit={}) {
        BottomAppDrawer.show(activity) { component ->
            UserDataStore.put(activity,"settings","appDockSlot$slot",component?.flattenToString())
            changed()
        }
    }
    fun launch(activity:Activity,slot:Int) {
        val component=component(activity,slot) ?: return choose(activity,slot)
        launchApp(activity,component)
    }
    fun launchApp(activity:Activity,component:ComponentName,screen:String?=null):Boolean {
        return runCatching {
            val intent=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component)
            // Keep Orbit below ordinary app activities so Android Back returns here.
            // Apps declaring singleTask still control their own task and exit behavior.
            val current=activity.windowManager.defaultDisplay.displayId
            val display=screen?.let { DualScreenManager(activity).displayForScreen(it) } ?: current
            val source=DualScreenCoordinator.launchSource(activity,display)
            if(display!=current)intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            check(source.getSystemService(ActivityManager::class.java).isActivityStartAllowedOnDisplay(source,display,intent)) {
                "This app cannot open on the selected screen."
            }
            source.startActivity(intent,DualScreenManager(source).options(display))
        }.onFailure { Toast.makeText(activity,"Unable to open app: ${it.message}",Toast.LENGTH_LONG).show() }.isSuccess
    }
}

/**
 * The bottom screen's app dock. It rests as one button at the left edge; tapping it opens the dock out to the
 * right edge, with the Android apps button and as many app slots as fit across the screen.
 * Touch controls leave physical controller focus with the launcher or running game.
 */
class AppDockView(private val activity:Activity):LinearLayout(activity) {
    private var signature=""
    private var expanded=false
    private var resize:ValueAnimator?=null
    /** The width the open dock reaches, set by [BottomScreenControls] from the screen width. */
    internal var openWidth=0
        set(value) {
            if(field==value)return
            field=value
            if(expanded && resize==null) { layoutParams?.width=value;requestLayout() }
            refresh()
        }
    private fun dp(value:Int)=(value*resources.displayMetrics.density).toInt()
    private val cellWidth get()=dp(44)
    private val cellHeight get()=dp(52)
    private val closedWidth get()=paddingLeft+paddingRight+cellWidth

    init {
        orientation=HORIZONTAL;gravity=Gravity.START or Gravity.CENTER_VERTICAL;setPadding(dp(8),dp(4),dp(8),dp(4))
        // Slots beyond the current width stay hidden while the dock opens and closes.
        clipToOutline=true
        elevation=dp(6).toFloat()
        isFocusable=false
        refresh()
    }

    /** Dock colours taken from the current theme. */
    private data class Palette(val panelStart:Int,val panelEnd:Int,val edge:Int,val glyph:Int,val emptyFill:Int,val emptyGlyph:Int)

    private fun palette():Palette {
        val theme=OrbitThemes.current()
        fun alpha(color:Int,amount:Int)=Color.argb(amount,Color.red(color),Color.green(color),Color.blue(color))
        fun mix(a:Int,b:Int,f:Float)=Color.rgb((Color.red(a)+(Color.red(b)-Color.red(a))*f).toInt(),
            (Color.green(a)+(Color.green(b)-Color.green(a))*f).toInt(),(Color.blue(a)+(Color.blue(b)-Color.blue(a))*f).toInt())
        fun contrast(a:Int,b:Int):Float {
            val la=Color.luminance(a);val lb=Color.luminance(b)
            return (maxOf(la,lb)+0.05f)/(minOf(la,lb)+0.05f)
        }
        // The accent marks the buttons unless it would be hard to read on the panel.
        val glyph=if(contrast(theme.accent,theme.surface)>=3f)theme.accent else theme.text
        return Palette(
            panelStart=alpha(theme.surface,228),
            panelEnd=alpha(mix(theme.surface,theme.accent,0.22f),228),
            edge=alpha(theme.accent,130),
            glyph=glyph,
            emptyFill=alpha(theme.text,34),
            emptyGlyph=theme.muted
        )
    }

    private fun applyPalette(colors:Palette) {
        background=GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,intArrayOf(colors.panelStart,colors.panelEnd)).apply {
            cornerRadius=dp(30).toFloat()
            setStroke(dp(1),colors.edge)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if(visibility==View.VISIBLE)playEntrance()
    }

    /** Slides the dock in from the left edge of the screen. */
    private fun playEntrance() {
        animate().cancel()
        alpha=0f
        translationX=-dp(56).toFloat()
        animate().alpha(1f).translationX(0f).setStartDelay(150L).setDuration(420L)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.1f)).start()
    }

    /** The dock's buttons and slots after the first, appearing one after another as the dock widens. */
    private fun revealContents() {
        for(index in 1 until childCount) {
            val child=getChildAt(index)
            child.alpha=0f;child.scaleX=0.55f;child.scaleY=0.55f;child.translationX=-dp(10).toFloat()
            child.animate().alpha(1f).scaleX(1f).scaleY(1f).translationX(0f)
                .setStartDelay(minOf(40L+index*24L,260L)).setDuration(230L)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.6f)).start()
        }
        turnHandle(-90f)
    }

    private fun hideContents() {
        for(index in 1 until childCount) getChildAt(index).animate().alpha(0f).scaleX(0.75f).scaleY(0.75f)
            .setStartDelay(0L).setDuration(120L).start()
    }

    /** The open/close button turns into place as it changes symbol. */
    private fun turnHandle(from:Float) {
        val handle=getChildAt(0) ?: return
        handle.rotation=from
        handle.animate().rotation(0f).setDuration(240L).setInterpolator(PathInterpolator(0.2f,0f,0f,1f)).start()
    }

    /** How many app slots fit in the open dock beside its two buttons. */
    private fun slotCount():Int {
        val room=openWidth-paddingLeft-paddingRight-2*cellWidth
        return (room/cellWidth).coerceAtLeast(1)
    }

    fun refresh() {
        val count=if(expanded)slotCount() else 0
        val colors=palette()
        val next="${AppDock.enabled(activity)}/$expanded/$openWidth/$colors/"+(0 until count).joinToString { AppDock.component(activity,it)?.flattenToString().orEmpty() }
        if(next==signature)return
        signature=next
        val wasShown=visibility==View.VISIBLE
        visibility=if(AppDock.enabled(activity))View.VISIBLE else View.GONE
        removeAllViews()
        if(visibility!=View.VISIBLE)return
        applyPalette(colors)
        if(!wasShown && isAttachedToWindow)playEntrance()
        if(resize==null)layoutParams?.let { it.width=if(expanded && openWidth>0)openWidth else closedWidth }
        fun button(label:String,symbol:String,width:Int,action:()->Unit) {
            addView(TextView(activity).apply {
                text=symbol;textSize=28f;gravity=Gravity.CENTER;setTextColor(colors.glyph)
                contentDescription=label;tooltipText=label;isFocusable=false
                setOnClickListener { action() }
            },LayoutParams(width,cellHeight))
        }
        if(!expanded) {
            button("Open app dock","⠿",cellWidth) { setExpanded(true) }
            return
        }
        button("Close app dock","‹",cellWidth) { setExpanded(false) }
        button("Android apps","⠿",cellWidth) { BottomAppDrawer.show(activity) }
        // Share the leftover width between the slots so the last one ends at the right edge.
        val room=openWidth-paddingLeft-paddingRight-2*cellWidth
        val slotWidth=if(count>0)room/count else cellWidth
        repeat(count) { slot ->
            val component=AppDock.component(activity,slot)
            val label=if(component==null)"Add app to slot ${slot+1}" else AppDock.label(activity,slot)
            val cell=FrameLayout(activity).apply {
                isFocusable=false;contentDescription=label;tooltipText=label
                setOnClickListener {
                    if(component==null)AppDock.choose(activity,slot,::refresh)
                    else { AppDock.launch(activity,slot);setExpanded(false) }
                }
                setOnLongClickListener { AppDock.choose(activity,slot,::refresh);true }
            }
            val icon=runCatching { component?.let { activity.packageManager.getActivityIcon(it) } }.getOrNull()
            if(icon!=null)cell.addView(ImageView(activity).apply {
                setImageDrawable(icon);scaleType=ImageView.ScaleType.FIT_CENTER
            },FrameLayout.LayoutParams(dp(36),dp(36),Gravity.CENTER))
            else cell.addView(TextView(activity).apply {
                text="+";textSize=24f;gravity=Gravity.CENTER;setTextColor(colors.emptyGlyph)
                background=GradientDrawable().apply {
                    setColor(colors.emptyFill);shape=GradientDrawable.OVAL
                }
            },FrameLayout.LayoutParams(dp(32),dp(32),Gravity.CENTER))
            addView(cell,LayoutParams(slotWidth,cellHeight))
        }
    }

    private fun setExpanded(open:Boolean) {
        if(expanded==open || openWidth<=0)return
        expanded=open
        val from=width.takeIf { it>0 } ?: closedWidth
        val to=if(open)openWidth else closedWidth
        resize?.cancel()
        resize=ValueAnimator.ofInt(from,to).apply {
            duration=if(open)240L else 200L
            interpolator=PathInterpolator(0.2f,0f,0f,1f)
            addUpdateListener {
                layoutParams?.width=it.animatedValue as Int
                requestLayout()
            }
            addListener(object:android.animation.AnimatorListenerAdapter() {
                private var cancelled=false
                override fun onAnimationCancel(animation:android.animation.Animator) { cancelled=true }
                override fun onAnimationEnd(animation:android.animation.Animator) {
                    if(cancelled)return
                    resize=null
                    if(!expanded) {
                        refresh()
                        turnHandle(90f)
                    }
                }
            })
        }
        // Opening lays out the full contents at once and widens the dock over them; closing narrows it first.
        if(open) {
            refresh()
            revealContents()
        } else hideContents()
        resize?.start()
    }

    override fun onDetachedFromWindow() {
        resize?.cancel();resize=null
        super.onDetachedFromWindow()
    }
}

/** Holds the app dock at the left of the physical bottom screen in either layout. */
internal class BottomScreenControls(activity: MainActivity) : FrameLayout(activity) {
    private val dock = AppDockView(activity)
    private val margin = (8 * resources.displayMetrics.density).toInt()

    init {
        addView(dock, LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL).apply {
            leftMargin = margin
            rightMargin = margin
        })
        refresh()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // Laying the dock out again from inside a layout pass would be ignored, so do it next.
        post { dock.openWidth = (w - 2 * margin).coerceAtLeast(0) }
    }

    fun refresh() {
        dock.refresh()
        minimumHeight = if (dock.visibility == View.VISIBLE) {
            (60 * resources.displayMetrics.density).toInt()
        } else 0
    }
}
