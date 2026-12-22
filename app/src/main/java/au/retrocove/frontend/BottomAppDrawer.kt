package au.retrocove.frontend

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AlphaAnimation
import android.view.animation.Animation
import android.view.animation.AnimationSet
import android.view.animation.GridLayoutAnimationController
import android.view.animation.OvershootInterpolator
import android.view.animation.ScaleAnimation
import android.widget.*
import java.util.concurrent.Executors

/** A separate drawer window on the companion display; never navigates the main screen. */
object BottomAppDrawer {
    /** Drawer colours taken from the current theme. */
    private data class Colors(val panelTop:Int,val panelBottom:Int,val edge:Int,val text:Int,val muted:Int,val field:Int,val fieldEdge:Int) {
        companion object {
            fun of(theme:OrbitThemes.Theme):Colors {
                fun alpha(color:Int,amount:Int)=Color.argb(amount,Color.red(color),Color.green(color),Color.blue(color))
                fun mix(a:Int,b:Int,f:Float)=Color.rgb((Color.red(a)+(Color.red(b)-Color.red(a))*f).toInt(),
                    (Color.green(a)+(Color.green(b)-Color.green(a))*f).toInt(),(Color.blue(a)+(Color.blue(b)-Color.blue(a))*f).toInt())
                return Colors(
                    // A hint of the accent at the top, settling into the theme's surface colour.
                    panelTop=alpha(mix(theme.surface,theme.accent,0.20f),246),
                    panelBottom=alpha(mix(theme.surface,theme.background,0.35f),246),
                    edge=alpha(theme.accent,140),
                    text=theme.text,
                    muted=theme.muted,
                    field=alpha(theme.text,22),
                    fieldEdge=alpha(theme.accent,90)
                )
            }
        }
    }

    /** The top of the app dock on [activity]'s screen, in screen coordinates, while the dock is showing. */
    private fun dockTop(activity:Activity):Int? {
        fun find(view:View):BottomScreenControls? {
            if(view is BottomScreenControls)return view
            if(view is ViewGroup) for(index in 0 until view.childCount) find(view.getChildAt(index))?.let { return it }
            return null
        }
        val controls=find(activity.window.decorView)?.takeIf { it.isShown && it.height>0 } ?: return null
        val location=IntArray(2)
        controls.getLocationOnScreen(location)
        return location[1]
    }

    private val worker=Executors.newSingleThreadExecutor()
    private var showing=java.lang.ref.WeakReference<AlertDialog>(null)
    fun close() { showing.get()?.dismiss() }

    fun show(
        activity:Activity,
        pickerTitle:String="Choose dock app",
        canRemove:Boolean=true,
        onSelected:((ComponentName?)->Unit)?=null
    ) {
        if(showing.get()?.isShowing==true)return
        fun dp(n:Int)=(n*activity.resources.displayMetrics.density).toInt()
        val colors=Colors.of(OrbitThemes.current())
        val panel=LinearLayout(activity).apply {
            orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(10),dp(16),dp(8))
            background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(colors.panelTop,colors.panelBottom)).apply {
                cornerRadius=dp(24).toFloat()
                setStroke(dp(1),colors.edge)
            }
        }
        val search=EditText(activity).apply {
            setTextColor(colors.text);setHintTextColor(colors.muted)
            background=GradientDrawable().apply {
                setColor(colors.field);cornerRadius=dp(14).toFloat();setStroke(dp(1),colors.fieldEdge)
            }
            setPadding(dp(14),0,dp(14),0)
            hint="Search apps";setSingleLine();textSize=16f;showSoftInputOnFocus=false
            isHapticFeedbackEnabled=false
            inputType=android.text.InputType.TYPE_CLASS_TEXT
            imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI or android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN
        }
        val status=TextView(activity).apply { text="Loading apps…";textSize=13f;setTextColor(colors.muted);setPadding(dp(4),dp(8),0,dp(8)) }
        val grid=GridView(activity).apply {
            numColumns=5;stretchMode=GridView.STRETCH_COLUMN_WIDTH
            verticalSpacing=dp(8);horizontalSpacing=dp(6);isFocusableInTouchMode=true
            clipToPadding=false;setPadding(0,dp(8),0,dp(8))
            // App icons ripple in, row by row, when the list first loads.
            layoutAnimation=GridLayoutAnimationController(AnimationSet(true).apply {
                addAnimation(AlphaAnimation(0f,1f))
                addAnimation(ScaleAnimation(0.6f,1f,0.6f,1f,Animation.RELATIVE_TO_SELF,0.5f,Animation.RELATIVE_TO_SELF,0.5f))
                duration=260L
                interpolator=OvershootInterpolator(1.4f)
            },0.12f,0.18f)
        }
        val close=Button(activity).apply { SelectionStyle.apply(this); text="Close";isAllCaps=false;textSize=14f;setTextColor(colors.text) }
        panel.addView(LinearLayout(activity).apply {
            gravity=Gravity.CENTER_VERTICAL
            addView(TextView(activity).apply {
                text=if(onSelected==null)"Android apps" else pickerTitle;textSize=20f;setTextColor(colors.text)
                typeface=android.graphics.Typeface.DEFAULT_BOLD
            },LinearLayout.LayoutParams(0,-2,1f))
            if(onSelected!=null && canRemove)addView(Button(activity).apply {
                text="Remove app";isAllCaps=false;SelectionStyle.apply(this);setTextColor(colors.text)
                setOnClickListener { runCatching { onSelected(null) }.onSuccess { close.performClick() }.onFailure { Toast.makeText(activity,it.message,Toast.LENGTH_LONG).show() } }
            },LinearLayout.LayoutParams(-2,dp(42)))
            addView(close,LinearLayout.LayoutParams(-2,dp(42)))
        },LinearLayout.LayoutParams(-1,dp(48)))
        panel.addView(search,LinearLayout.LayoutParams(-1,dp(48)))
        panel.addView(status)
        panel.addView(grid,LinearLayout.LayoutParams(-1,0,1f))
        val keyboard=CompactAppKeyboard(activity,search) { grid.requestFocus() }
        panel.addView(keyboard)
        search.setOnClickListener { keyboard.show() }
        search.setOnTouchListener { view,event ->
            if(event.action==android.view.MotionEvent.ACTION_UP) { view.requestFocus();view.performClick() }
            true
        }
        val dialog=AlertDialog.Builder(activity).setView(panel).create()
        close.setOnClickListener { dialog.dismiss() }
        showing=java.lang.ref.WeakReference(dialog)
        var restoreFocus=true
        var apps=emptyList<InstalledApps.Entry>()
        var filtered=apps
        fun open(position:Int) {
            val info=filtered.getOrNull(position)?.info?.activityInfo ?: return
            if(onSelected!=null) {
                runCatching { onSelected(ComponentName(info.packageName,info.name)) }.onSuccess { dialog.dismiss() }
                    .onFailure { Toast.makeText(activity,it.message,Toast.LENGTH_LONG).show() }
                return
            }
            restoreFocus=false
            if(AppDock.launchApp(activity,ComponentName(info.packageName,info.name)))dialog.dismiss() else restoreFocus=true
        }
        val adapter=object:BaseAdapter() {
            override fun getCount()=filtered.size
            override fun getItem(position:Int)=filtered[position]
            override fun getItemId(position:Int)=position.toLong()
            override fun getView(position:Int,convertView:View?,parent:ViewGroup):View {
                val app=filtered[position]
                val cell=(convertView as? LinearLayout) ?: LinearLayout(activity).apply {
                    orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER
                    setPadding(dp(3),dp(6),dp(3),dp(6))
                    addView(ImageView(activity).apply { scaleType=ImageView.ScaleType.FIT_CENTER },LinearLayout.LayoutParams(dp(46),dp(46)))
                    addView(TextView(activity).apply {
                        textSize=11f;setTextColor(colors.text);gravity=Gravity.CENTER;maxLines=2
                        ellipsize=android.text.TextUtils.TruncateAt.END
                    },LinearLayout.LayoutParams(-1,dp(34)))
                }
                (cell.getChildAt(0) as ImageView).setImageDrawable(app.icon.constantState?.newDrawable(activity.resources) ?: app.icon)
                (cell.getChildAt(1) as TextView).text=app.label
                cell.contentDescription=app.label
                return cell
            }
        }
        grid.adapter=adapter
        fun filter() {
            val query=search.text.toString().trim()
            // Narrow by the beginning of the displayed app name on every keystroke.
            filtered=apps.filter { it.label.startsWith(query,true) }
            adapter.notifyDataSetChanged()
            status.text=if(filtered.isEmpty())"No apps found" else "Hold an app or press Y for options"
            status.visibility=View.VISIBLE
            grid.setSelection(0)
        }
        search.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int)=Unit
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int)=filter()
            override fun afterTextChanged(s:Editable?)=Unit
        })
        search.setOnEditorActionListener { _,_,_ ->
            keyboard.hide();true
        }
        grid.setOnItemClickListener { _,_,position,_ -> open(position) }
        fun showAppActions(position: Int) {
            val app = filtered.getOrNull(position) ?: return
            val info = app.info.activityInfo
            AlertDialog.Builder(activity).setTitle(app.label)
                .setItems(arrayOf("Uninstall app")) { _, _ ->
                    if (AppActions.uninstall(activity, ComponentName(info.packageName, info.name))) {
                        restoreFocus = false
                        dialog.dismiss()
                    }
                }.setNegativeButton("Cancel", null).show()
        }
        grid.setOnItemLongClickListener { _, _, position, _ -> showAppActions(position); true }
        dialog.setOnKeyListener { _,key,event ->
            if (StickPress.ignored(event)) return@setOnKeyListener true
            when(key) {
                KeyEvent.KEYCODE_BUTTON_Y -> {
                    if (event.action == KeyEvent.ACTION_UP && !event.isCanceled && grid.hasFocus())
                        showAppActions(grid.selectedItemPosition)
                    true
                }
                KeyEvent.KEYCODE_BUTTON_B,KeyEvent.KEYCODE_BACK -> { if(event.action==KeyEvent.ACTION_UP && !event.isCanceled) { if(keyboard.visibility==View.VISIBLE)keyboard.hide() else dialog.dismiss() };true }
                KeyEvent.KEYCODE_BUTTON_X -> {
                    if(event.action==KeyEvent.ACTION_UP)keyboard.show()
                    true
                }
                KeyEvent.KEYCODE_BUTTON_A -> {
                    if(event.action==KeyEvent.ACTION_UP && !event.isCanceled) {
                        if(dialog.currentFocus is Button)dialog.currentFocus?.performClick()
                        else if(keyboard.visibility==View.VISIBLE && keyboard.hasFocus())dialog.currentFocus?.performClick()
                        else if(search.hasFocus())keyboard.show() else open(grid.selectedItemPosition.coerceAtLeast(0))
                    };true
                }
                else -> false
            }
        }
        dialog.setOnDismissListener {
            showing.clear()
            if(restoreFocus)DualScreenCoordinator.restoreHostFocus()
        }
        dialog.window?.apply {
            // The themed panel draws the drawer; the dialog's own grey frame would show around it.
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setWindowAnimations(R.style.OrbitAppDrawerAnimation)
        }
        dialog.show()
        FrontendNavigationBar.apply(activity,dialog.window)
        val metrics=activity.resources.displayMetrics
        // The drawer fills the whole screen above the app dock, which stays visible below it.
        val bottom=dockTop(activity) ?: metrics.heightPixels
        panel.layoutParams=panel.layoutParams.apply { height=bottom.coerceAtLeast(dp(200)) }
        // Square at the screen's edges; rounded only along the bottom, above the dock.
        (panel.background as? GradientDrawable)?.cornerRadii=dp(24).toFloat().let { r -> floatArrayOf(0f,0f,0f,0f,r,r,r,r) }
        dialog.window?.apply {
            setGravity(Gravity.TOP)
            attributes=attributes.apply { y=0 }
            addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
            // Don't darken the dock behind the drawer.
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        grid.requestFocus()
        worker.execute {
            val result=runCatching { InstalledApps.load(activity.applicationContext, forceRefresh = true) }
            activity.runOnUiThread {
                if(activity.isDestroyed || !dialog.isShowing)return@runOnUiThread
                result.onSuccess { apps=it;filter();grid.scheduleLayoutAnimation() }
                    .onFailure { status.text="Unable to load apps";status.visibility=View.VISIBLE }
            }
        }
    }
}
