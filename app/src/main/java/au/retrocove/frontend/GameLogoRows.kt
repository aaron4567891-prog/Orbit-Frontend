package au.retrocove.frontend

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Decodes row artwork off the UI thread; recycled rows retain their own identity. */
class GameLogoRows(private val context:Context) {
    private data class Artwork(val bitmap:Bitmap,val disc:DiscArtwork.Center?)
    private data class ArtworkKey(val location:String,val group:String,val mediaType:String,val fallbackMediaType:String?,val detectDisc:Boolean)
    private data class Binding(val key:ArtworkKey,val spinDiscs:Boolean)
    private val pendingTasks = LinkedBlockingDeque<Runnable>()
    private val worker = ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS, pendingTasks)
    private val handler=Handler(Looper.getMainLooper())
    /**
     * Decoded covers and logos, sized to the device's memory so a whole system's grid stays loaded when it is
     * left and opened again: a large system's covers come to around 100 MB. Fanart and screenshots are far larger and keep a cache of their own, so looking
     * through a few games' backgrounds never pushes the covers out.
     */
    // The heap limit, read without the context: rows are made while their activity is still being built.
    private val memoryMb=(Runtime.getRuntime().maxMemory()/(1024*1024)).toInt()
    private val rowCache=artworkCache((memoryMb/2).coerceIn(24,192))
    private val backgroundCache=artworkCache((memoryMb/12).coerceIn(12,40))
    private fun artworkCache(megabytes:Int)=object:LruCache<ArtworkKey,Artwork>(megabytes*1024*1024) {
        override fun sizeOf(key:ArtworkKey,value:Artwork)=value.bitmap.allocationByteCount
    }
    private fun cache(key:ArtworkKey)=if(key.mediaType in backgroundTypes)backgroundCache else rowCache
    private val missing=mutableSetOf<ArtworkKey>()
    private class PendingArtwork {
        lateinit var task: Runnable
        val listeners = mutableMapOf<Any, (Artwork?) -> Unit>()
    }

    private val waiting = mutableMapOf<ArtworkKey, PendingArtwork>()
    private val requests = mutableMapOf<Any, ArtworkKey>()
    private val preloadOwner = Any()
    internal var generation=0
        private set
    private var preloadGeneration=0
    private var pendingPreload:Runnable?=null
    fun clear() {
        cancelPreload()
        generation++
        pendingTasks.clear()
        rowCache.evictAll()
        backgroundCache.evictAll()
        // Artwork has changed (a scrape, a transfer, a picture chosen): the saved copies go with the decoded ones.
        saver.execute { savedDir.deleteRecursively() }
        missing.clear()
        waiting.clear()
        requests.clear()
    }
    /** Drops [groups]' decoded artwork, for pictures newly saved for those games; every other game's stays. */
    fun forget(groups: Set<String>) {
        for (cache in listOf(rowCache, backgroundCache)) cache.snapshot().keys.filter { it.group in groups }.forEach(cache::remove)
        missing.removeAll { it.group in groups }
    }
    fun destroy() { cancelPreload();generation++;pendingTasks.clear();rowCache.evictAll();backgroundCache.evictAll();worker.shutdownNow();saver.shutdown() }
    /** When Android is short of memory while Orbit waits behind a game, gives most of the decoded artwork back. */
    fun trim(level:Int) {
        if(level<android.content.ComponentCallbacks2.TRIM_MEMORY_MODERATE)return
        backgroundCache.evictAll()
        rowCache.trimToSize(if(level>=android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE)0 else rowCache.maxSize()/4)
    }
    internal fun cancelPreload() {
        preloadGeneration++
        pendingPreload?.let(handler::removeCallbacks)
        pendingPreload=null
        release(preloadOwner)
    }

    internal fun preload(
        system: SystemSpec, mediaType: String, fallback: String? = null,
        delayMillis: Long = 0, onReady: () -> Unit = {}, spinDiscs: Boolean = false, visibleGames: () -> List<Game>
    ) {
        cancelPreload()
        val ticket=preloadGeneration
        pendingPreload=Runnable {
            pendingPreload=null
            val games=visibleGames().iterator()
            val location=UserDataStore.location(context)
            var warmedBytes=0
            fun next() {
                while(ticket==preloadGeneration && games.hasNext() && warmedBytes<20*1024*1024) {
                    val key=ArtworkKey(location,GameCustomArtwork.group(system,games.next()),mediaType,fallback,spinDiscs)
                    val cached=cache(key).get(key)
                    if(cached!=null) {
                        warmedBytes+=cached.bitmap.allocationByteCount
                        continue
                    }
                    if(key in missing)continue
                    // Queue only one speculative read so navigation can stop the rest immediately.
                    request(key, preloadOwner) {
                        warmedBytes+=it?.bitmap?.allocationByteCount ?: 0
                        next()
                    }
                    return
                }
                if(ticket==preloadGeneration)onReady()
            }
            next()
        }.also { handler.postDelayed(it,delayMillis) }
    }

    fun bind(
        row:FrameLayout,text:TextView,system:SystemSpec,game:Game,enabled:Boolean,
        mediaType:String="marquee",fallbackMediaType:String?=null,spinDiscs:Boolean=false,
        showTitleWhileLoading:Boolean=true,onArtworkPending:((Boolean)->Unit)?=null,
        blendFromTitle:Boolean=false, scheduleArtwork: ((() -> Unit) -> Unit)? = null
    ) {
        val image=(row.getChildAt(1) as? ImageView) ?: GameTileArtworkView(context).apply {
            scaleType=ImageView.ScaleType.FIT_CENTER;isFocusable=false
            setPadding(16,6,16,6)
            row.addView(this,FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
        }
        val key=ArtworkKey(UserDataStore.location(context),GameCustomArtwork.group(system,game),mediaType,fallbackMediaType,spinDiscs)
        if (!enabled || requests[row] != key) release(row)
        val previous=(row.tag as? Binding)?.key
        val binding=Binding(key,spinDiscs)
        val spinView=image as? GameTileArtworkView
        fun setArtwork(bitmap: Bitmap?) {
            if (scheduleArtwork != null && spinView != null) {
                spinView.updateWheelDrawable(bitmap?.let { BitmapDrawable(image.resources, it) })
            } else image.setImageBitmap(bitmap)
        }
        image.animate().cancel()
        text.animate().cancel()
        image.alpha=1f
        text.alpha=1f
        if(!enabled || !spinDiscs || row.tag!=binding)spinView?.showDisc(null)
        if(!enabled || previous?.group!=key.group || previous.location!=key.location) {
            setArtwork(null);image.visibility=View.INVISIBLE;text.visibility=View.VISIBLE
        }
        row.tag=if(enabled)binding else null
        spinView?.setSpinSelected(row.isSelected)
        row.contentDescription=game.title
        if(!enabled) {
            onArtworkPending?.invoke(false)
            return
        }
        fun display(artwork:Artwork?, loadedAsync:Boolean=false) {
            if(row.tag !== binding)return
            val bitmap=artwork?.bitmap
            val blend = blendFromTitle && loadedAsync && bitmap != null &&
                text.visibility == View.VISIBLE && row.isShown && row.isSelected
            setArtwork(bitmap);image.visibility=if(bitmap==null)View.INVISIBLE else View.VISIBLE
            if (blend) {
                image.alpha=0f
                image.animate().alpha(1f).setDuration(140L).start()
                text.animate().alpha(0f).setDuration(140L).withEndAction {
                    if (row.tag === binding) text.visibility=View.INVISIBLE
                }.start()
            } else text.visibility=if(bitmap==null)View.VISIBLE else View.INVISIBLE
            spinView?.showDisc(artwork?.disc?.takeIf { spinDiscs })
            onArtworkPending?.invoke(false)
        }
        cache(key).get(key)?.let { display(it);return }
        if(key in missing) { display(null);return }
        val awaitingArtwork=image.drawable==null
        if(!showTitleWhileLoading && awaitingArtwork)text.visibility=View.INVISIBLE
        onArtworkPending?.invoke(awaitingArtwork)
        request(key, row) { artwork ->
            if (row.tag === binding) {
                if (scheduleArtwork == null) display(artwork, loadedAsync = true)
                else scheduleArtwork { display(artwork, loadedAsync = true) }
            }
        }
    }

    /**
     * One game's artwork for a view that draws it itself. A newer request from the same [owner] replaces
     * the older one, so only the latest answer arrives. "fanart" and "screenshot" load at background size.
     */
    internal fun artwork(system: SystemSpec, game: Game, mediaType: String, fallbackMediaType: String?, owner: Any, done: (Bitmap?) -> Unit) {
        release(owner)
        val key = ArtworkKey(UserDataStore.location(context), GameCustomArtwork.group(system, game), mediaType, fallbackMediaType, false)
        cache(key).get(key)?.let { done(it.bitmap); return }
        if (key in missing) { done(null); return }
        request(key, owner) { done(it?.bitmap) }
    }

    private val warming = ArrayList<Any>()
    /**
     * Loads [games]' pictures meanwhile, behind anything already asked for, so a page about to be opened (the
     * library's next tab) has them in place. A newer call replaces the games still waiting from the last one.
     */
    internal fun warm(games: List<Pair<SystemSpec, Game>>, mediaType: String, fallbackMediaType: String?) {
        warming.forEach(::release); warming.clear()
        val location = UserDataStore.location(context)
        for ((system, game) in games) {
            val key = ArtworkKey(location, GameCustomArtwork.group(system, game), mediaType, fallbackMediaType, false)
            if (cache(key).get(key) != null || key in missing) continue
            val owner = Any().also(warming::add)
            request(key, owner) {}
        }
    }

    /** Drops [owner]'s waiting request. */
    internal fun cancel(owner: Any) = release(owner)

    internal fun recycle(row: View) {
        release(row)
        row.tag = null
    }

    internal fun prioritize(row: View) {
        val task = waiting[requests[row]]?.task ?: return
        if (pendingTasks.remove(task)) pendingTasks.addFirst(task)
    }

    private fun release(owner: Any) {
        val key = requests.remove(owner) ?: return
        val pending = waiting[key] ?: return
        pending.listeners.remove(owner)
        // A decode already in progress can still warm the cache. Drop queued reads with no row to update.
        if (pending.listeners.isEmpty() && worker.remove(pending.task)) waiting.remove(key)
    }

    private fun request(key: ArtworkKey, owner: Any, callback: (Artwork?) -> Unit) {
        requests[owner] = key
        waiting[key]?.let {
            it.listeners[owner] = callback
            return
        }
        val pending = PendingArtwork().apply { listeners[owner] = callback }
        pending.task = Runnable {
            val result = runCatching { load(key) }
            handler.post {
                if (waiting[key] !== pending) return@post
                waiting.remove(key)
                val artwork = result.getOrNull()
                if (artwork != null) cache(key).put(key, artwork) else if (result.isSuccess) missing.add(key)
                pending.listeners.keys.forEach(requests::remove)
                pending.listeners.values.forEach { it(artwork) }
            }
        }
        waiting[key] = pending
        worker.execute(pending.task)
    }

    private fun load(key:ArtworkKey):Artwork? {
        // A copy saved on an earlier run shows at once, without reading the game's record first; the record is
        // checked afterwards, and a copy it no longer matches is dropped for next time.
        fromSaved(key)?.let { return it }
        val hidden = GameCustomArtwork.removed(key.group, OrbitThemeArtwork.artworkScreen(context))
        fun visibleTypes(mediaType: String): List<String> {
            val role = when (mediaType) {
                "cover" -> "covers"
                "3dbox" -> "3dboxes"
                "physicalmedia" -> "physicalmedia"
                "fanart" -> "fanart"
                "screenshot" -> "screenshots"
                else -> "marquees"
            }
            return if (role in hidden) emptyList() else mediaTypes(mediaType)
        }
        val preferred = visibleTypes(key.mediaType)
        val types = preferred + key.fallbackMediaType?.let(::visibleTypes).orEmpty()
        val best=types.firstOrNull() ?: return null
        val remaining=types.drop(1)
        val alternatives=mutableListOf<Pair<String,String>>()
        val stamps=HashMap<String,Int>()
        fun find(type:String,files:List<Pair<String,String>>)=files.firstNotNullOfOrNull { (kind,path) ->
            if(kind!=type || path.isBlank())null
            else runCatching { decode(key,path,key.detectDisc && key.mediaType=="physicalmedia" && type in preferred,
                if(key.mediaType in backgroundTypes)1600 else 700, stamps[path] ?: 0) }.getOrNull()
        }
        for(bytes in UserDataStore.readScrapedRecords(context,key.group)) {
            val record=runCatching { JSONObject(bytes.toString(Charsets.UTF_8)) }.getOrNull() ?: continue
            if (!ScrapedMediaPlatform.matches(record, key.group.substringBefore('/'))) continue
            val files=ScraperClient.objects(record.opt("files")).map { it.optString("type") to it.optString("file") }
            // The record each picture came from, so a picture scraped or chosen again is never taken from a saved copy.
            val stamp=bytes.contentHashCode()
            files.forEach { (_,path) -> stamps.putIfAbsent(path,stamp) }
            find(best,files)?.let { return it }
            files.filterTo(alternatives) { it.first in remaining }
        }
        return remaining.firstNotNullOfOrNull { find(it,alternatives) }
            // A recomp with no cover found shows its app's icon instead.
            ?: if (key.mediaType in setOf("cover", "3dbox") && key.group.startsWith(RecompGames.SYSTEM_ID + "/"))
                RecompGames.icon(context, key.group, 512)?.let { artwork(it, false) } else null
    }

    /** Media shown across the screen, decoded larger than wheel and tile artwork. */
    private val backgroundTypes=setOf("fanart","screenshot")

    private fun decodeSource(group:String,path:String,maxSize:Int):Bitmap? {
        val bytes=UserDataStore.readScraped(context,group,path) ?: return null
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        var sample=1
        while(bounds.outWidth/sample>maxSize || bounds.outHeight/sample>maxSize)sample*=2
        return BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply { inSampleSize=sample })
    }

    /**
     * Every picture once decoded is also kept small in Orbit's own storage, so after Orbit restarts the covers and
     * fan art come from there: a fraction of the size, and without reading the full images from the media folder.
     */
    private val savedDir by lazy { java.io.File(context.cacheDir,"artwork-saved") }
    private val saver = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it,"artwork-saver").apply { isDaemon=true; priority=Thread.MIN_PRIORITY } }
    private var savedTrimmed=false
    private fun savedCopy(key:ArtworkKey):java.io.File {
        val digest=java.security.MessageDigest.getInstance("SHA-1")
            .digest("${key.location}|${key.group}|${key.mediaType}|${key.fallbackMediaType}|${key.detectDisc}".toByteArray())
        return java.io.File(savedDir,digest.joinToString("") { "%02x".format(it) })
    }
    private fun fromSaved(key:ArtworkKey):Artwork? {
        val saved=savedCopy(key).takeIf { it.isFile } ?: return null
        val meta=runCatching { java.io.File(saved.path+".m").readText().lines() }.getOrNull()?.takeIf { it.size>=3 } ?: return null
        val bitmap=runCatching { BitmapFactory.decodeFile(saved.path) }.getOrNull() ?: return null
        saver.execute { checkSaved(key,saved,meta[0],meta[1].toIntOrNull()) }
        return artwork(bitmap,meta[2]=="1")
    }
    private val checked=HashSet<String>()
    /** Drops a saved copy whose picture is no longer the game's: the record it came from has changed or gone. */
    private fun checkSaved(key:ArtworkKey,saved:java.io.File,path:String,stamp:Int?) {
        if(!checked.add(saved.name))return
        runCatching {
            val current=UserDataStore.readScrapedRecords(context,key.group).any { bytes ->
                bytes.contentHashCode()==stamp && runCatching { JSONObject(bytes.toString(Charsets.UTF_8)) }.getOrNull()?.let { record ->
                    ScrapedMediaPlatform.matches(record,key.group.substringBefore('/')) &&
                        ScraperClient.objects(record.opt("files")).any { it.optString("file")==path }
                } == true
            }
            if(!current) { saved.delete(); java.io.File(saved.path+".m").delete() }
        }
    }
    private fun keepCopy(file:java.io.File,bitmap:Bitmap,meta:String) = saver.execute {
        runCatching {
            if(!savedTrimmed) { savedTrimmed=true; trimSaved() }
            savedDir.mkdirs()
            val part=java.io.File(savedDir,file.name+".part")
            part.outputStream().buffered().use {
                // Covers with see-through edges (3D boxes, discs) keep them; the rest are stored as JPEG.
                if(bitmap.hasAlpha())bitmap.compress(Bitmap.CompressFormat.PNG,100,it)
                else bitmap.compress(Bitmap.CompressFormat.JPEG,92,it)
            }
            if(!part.renameTo(file))part.delete()
            else java.io.File(file.path+".m").writeText(meta)
        }
    }
    /** Keeps the saved copies under about 300 MB, the oldest going first. */
    private fun trimSaved() {
        java.io.File(context.cacheDir,"artwork").deleteRecursively()
        val files=savedDir.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: return
        var total=files.sumOf { it.length() }
        for(file in files) { if(total<=300L*1024*1024 && file.name.endsWith(".part").not())continue; total-=file.length(); file.delete() }
    }

    private fun decode(key:ArtworkKey,path:String,physicalMedia:Boolean,maxSize:Int,stamp:Int):Artwork? {
        val bitmap=decodeSource(key.group,path,maxSize) ?: return null
        keepCopy(savedCopy(key),bitmap,listOf(path,stamp,if(physicalMedia)1 else 0).joinToString(System.lineSeparator()))
        return artwork(bitmap,physicalMedia)
    }
    private fun artwork(bitmap:Bitmap,physicalMedia:Boolean):Artwork {
        val disc=if(physicalMedia && bitmap.hasAlpha()) {
            DiscArtwork.center(bitmap.width,bitmap.height) { x,y -> bitmap.getPixel(x,y) ushr 24 }
        } else null
        bitmap.prepareToDraw()
        return Artwork(bitmap,disc)
    }

    private fun mediaTypes(mediaType:String)=when(mediaType) {
        "cover" -> listOf("box-2D","cover","boxart","grids")
        "3dbox" -> ScraperMediaTypes.boxArt3D.types
        "physicalmedia" -> listOf("support-2D","physicalmedia")
        "fanart" -> listOf("fanart","heroes")
        "screenshot" -> listOf("ss-hd","ss","screenshot","screenshots")
        else -> listOf("wheel-hd","wheel","logo","logos","marquee")
    }
}
