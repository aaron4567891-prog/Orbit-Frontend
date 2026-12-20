package au.retrocove.frontend

import java.text.Normalizer
import java.util.Locale

/**
 * Matches another frontend's artwork to scanned ROMs without guessing across systems or duplicate names. It reads the
 * layouts Android frontends and scrapers leave behind:
 * - ES-DE and NeoStation: system / type / Game.png
 * - Skraper, Batocera and RetroPie: system / media / box2dfront / Game.png, or Game-image.png suffixes
 * - LaunchBox: Images / Super Nintendo Entertainment System / Box - Front / Game-01.png
 * - RetroArch: thumbnails / Nintendo - Super Nintendo Entertainment System / Named_Boxarts / Game.png
 * - Pegasus: system / media / Game / boxFront.png
 */
object MediaImportPlan {
    private val personalSystems=mapOf("2600" to "atari2600","5200" to "atari5200","cv" to "colecovision",
        "dc" to "dreamcast","gg" to "gamegear","jag" to "atarijaguar","lynx" to "atarilynx",
        "mini" to "pokemini","sat" to "saturn","scd" to "segacd","sms" to "mastersystem",
        "vb" to "virtualboy","vita" to "psvita","segamodel3" to "model3","gbahacks" to "gba")
    data class Kind(val folder:String,val type:String,val extensions:Set<String>)
    private val pictures=setOf("png","jpg","jpeg","webp","gif","bmp")
    private fun image(folder:String,type:String)=Kind(folder,type,pictures)
    private val cover=image("covers","box-2D")
    private val marquee=image("marquees","marquee")
    private val fanart=image("fanart","fanart")
    private val screenshot=image("screenshots","screenshot")
    private val physical=image("physicalmedia","physicalmedia")
    private val video=Kind("videos","video",setOf("mp4","webm","mkv","avi","mov"))
    private val manual=Kind("manuals","manual",setOf("pdf"))
    private val titleScreen=image("titlescreens","titlescreen")
    private val mix=image("miximages","miximage")
    private val box3d=image("3dboxes","box-3D")
    private val backCover=image("backcovers","backcover")

    /** Folders named for a kind of artwork, by their letters and digits ("Box - Front" is "boxfront"). */
    private val folders=mapOf(
        // ES-DE, NeoStation and other ES-style layouts.
        "covers" to cover,"cover" to cover,"box2d" to cover,"boxart" to cover,"boxarts" to cover,
        "marquees" to marquee,"wheels" to marquee,"wheel" to marquee,"logos" to marquee,
        "fanart" to fanart,"fanarts" to fanart,"backgrounds" to fanart,
        "screenshots" to screenshot,"snaps" to screenshot,
        "physicalmedia" to physical,"discs" to physical,"cartridges" to physical,
        "videos" to video,"manuals" to manual,"titlescreens" to titleScreen,"miximages" to mix,
        "3dboxes" to box3d,"box3d" to box3d,"backcovers" to backCover,
        // Skraper, as Batocera, RetroPie and Recalbox use it.
        "box2dfront" to cover,"box2dback" to backCover,"wheelcarbon" to marquee,"wheelsteel" to marquee,"wheelhd" to marquee,
        "marquee" to marquee,"screenshot" to screenshot,"screenshottitle" to titleScreen,"sstitle" to titleScreen,
        "video" to video,"videonormalized" to video,"manual" to manual,"support" to physical,"supporttexture" to physical,
        "mixrbv1" to mix,"mixrbv2" to mix,
        // LaunchBox.
        "boxfront" to cover,"boxfrontreconstructed" to cover,"boxback" to backCover,"clearlogo" to marquee,
        "screenshotgameplay" to screenshot,"screenshotgametitle" to titleScreen,"fanartbackground" to fanart,
        "cartfront" to physical,"disc" to physical,
        // RetroArch's thumbnails.
        "namedboxarts" to cover,"namedsnaps" to screenshot,"namedtitles" to titleScreen,"namedlogos" to marquee
    )
    /** Files named for their kind, in a folder named for the game (Pegasus: media/Game/boxFront.png). */
    private val fileKinds=mapOf("boxfront" to cover,"boxart" to cover,"boxback" to backCover,"box3d" to box3d,
        "logo" to marquee,"wheel" to marquee,"marquee" to marquee,"screenshot" to screenshot,"titlescreen" to titleScreen,
        "video" to video,"background" to fanart,"fanart" to fanart,"cartridge" to physical,"disc" to physical,"manual" to manual)
    /** ES and Batocera name a game's artwork with a suffix: Game-image.png, Game-marquee.png, Game-video.mp4. */
    private val suffixKinds=mapOf("image" to screenshot,"thumb" to cover,"thumbnail" to cover,"boxart" to cover,"cover" to cover,
        "marquee" to marquee,"wheel" to marquee,"logo" to marquee,"video" to video,"fanart" to fanart,"screenshot" to screenshot,
        "titlescreen" to titleScreen,"manual" to manual)

    /** Full platform names (LaunchBox, RetroArch) by their letters and digits, with the systems they may mean in order. */
    private val platformNames=mapOf(
        "nintendoentertainmentsystem" to listOf("nes","famicom"),"famicom" to listOf("famicom","nes"),"familycomputer" to listOf("famicom","nes"),
        "supernintendoentertainmentsystem" to listOf("snes","snesna","sfc"),"supernintendo" to listOf("snes","snesna","sfc"),
        "superfamicom" to listOf("sfc","snes"),"familycomputerdisksystem" to listOf("fds"),"famicomdisksystem" to listOf("fds"),
        "megadrivegenesis" to listOf("megadrive","genesis"),"genesis" to listOf("genesis","megadrive"),"segagenesis" to listOf("genesis","megadrive"),
        "megadrive" to listOf("megadrive","genesis"),"segamegadrive" to listOf("megadrive","genesis"),
        "mastersystemmarkiii" to listOf("mastersystem","mark3"),"megacdsegacd" to listOf("segacd","megacd"),
        "segacd" to listOf("segacd","megacd"),"megacd" to listOf("megacd","segacd"),"32x" to listOf("sega32x","sega32xna"),
        "sg1000" to listOf("sg-1000"),"saturn" to listOf("saturn","saturnjp"),
        "pcengineturbografx16" to listOf("pcengine","tg16"),"turbografx16" to listOf("tg16","pcengine"),"pcengine" to listOf("pcengine","tg16"),
        "pcenginecdturbografxcd" to listOf("pcenginecd","tg-cd"),"turbografxcd" to listOf("tg-cd","pcenginecd"),
        "pcenginecd" to listOf("pcenginecd","tg-cd"),"pcenginesupergrafx" to listOf("supergrafx"),
        "psp" to listOf("psp"),"playstationvita" to listOf("psvita"),"wiiu" to listOf("wiiu"),
        "neogeoaes" to listOf("neogeo"),"neogeomvs" to listOf("neogeo"),"neogeocd" to listOf("neogeocd","neogeocdjp"),
        "neogeopocket" to listOf("ngp"),"neogeopocketcolor" to listOf("ngpc"),
        "arcade" to listOf("arcade","mame","fbneo"),"arcadegames" to listOf("fbneo","arcade","mame"),
        "mame" to listOf("mame","arcade"),"fbneo" to listOf("fbneo","arcade"),
        "2600" to listOf("atari2600"),"5200" to listOf("atari5200"),"7800" to listOf("atari7800"),"7800prosystem" to listOf("atari7800"),
        "jaguar" to listOf("atarijaguar"),"jaguarcd" to listOf("atarijaguarcd"),"lynx" to listOf("atarilynx"),
        "3do" to listOf("3do"),"64" to listOf("c64"),"virtualboy" to listOf("virtualboy"),"pokemonmini" to listOf("pokemini"),
        "gameandwatch" to listOf("gameandwatch"),"gamewatch" to listOf("gameandwatch"),"msdos" to listOf("dos"),
        "zxspectrum3" to listOf("zxspectrum"),"intellivision" to listOf("intellivision"),"vectrex" to listOf("vectrex")
    )
    /** Makers that full platform names start with ("Sony - PlayStation", "Sega Genesis"), tried with and without. */
    private val makers=listOf("the3docompany","nintendo","sega","sony","nec","snk","atari","bandai","microsoft","commodore",
        "coleco","mattelelectronics","mattel","gce","sinclair","philips","magnavox","nokia","sharp","fujitsu","amstrad","acorn")

    data class Source(val uri:String,val path:List<String>,val size:Long=-1,val canDelete:Boolean=false)
    data class Match(val source:Source,val system:SystemSpec,val game:RomRecord,val kind:Kind)
    data class Plan(val matches:List<Match>,val unmatched:Int,val ambiguous:Int,val unsupported:Int)
    fun normalized(value:String):String=Normalizer.normalize(value,Normalizer.Form.NFKD)
        .lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
    fun documentPathsOverlap(first:String,second:String):Boolean {
        val left=first.trimEnd('/');val right=second.trimEnd('/')
        fun inside(child:String,parent:String)=child==parent || child.startsWith(if(parent.endsWith(':'))parent else "$parent/")
        return inside(left,right) || inside(right,left)
    }
    private fun stem(value:String,extensions:Set<String>):String {
        val ext=value.substringAfterLast('.',"").lowercase(Locale.ROOT)
        return if(ext in extensions)value.substringBeforeLast('.') else value
    }
    private val tags=Regex("\\s*[(\\[][^)\\]]*[)\\]]")
    /** A name without its region and revision tags: "Game (USA) [!]" is "Game". */
    private fun untagged(value:String)=tags.replace(value,"").trim()
    /** LaunchBox numbers each picture of a game: Game-01.png, Game-02.png. */
    private val numbering=Regex("-\\d{2}$")

    /** The systems a folder may be, for system folders and full platform names alike; empty when it is none. */
    internal fun systemsFor(name:String,catalogue:List<SystemSpec>):List<SystemSpec> {
        fun lookup(key:String):List<SystemSpec>? =
            platformNames[key]?.mapNotNull { id -> catalogue.firstOrNull { it.id==id } }?.takeIf { it.isNotEmpty() }
                ?: RomScanner.matchFolder(key,catalogue)?.let(::listOf)
                ?: personalSystems[key]?.let { id -> catalogue.firstOrNull { it.id==id } }?.let(::listOf)
        var key=normalized(name)
        if(key.isEmpty())return emptyList()
        RomScanner.matchFolder(name,catalogue)?.let { if(platformNames[key]==null)return listOf(it) }
        repeat(3) {
            lookup(key)?.let { return it }
            val maker=makers.firstOrNull { key.startsWith(it) && key.length>it.length } ?: return emptyList()
            key=key.removePrefix(maker)
        }
        return emptyList()
    }

    fun create(sources:List<Source>,catalogue:List<SystemSpec>,games:Map<String,List<RomRecord>>,onlySystem:SystemSpec?=null):Plan {
        val matches=mutableListOf<Match>();var unmatched=0;var ambiguous=0;var unsupported=0
        val seen=mutableSetOf<String>()
        // Build each index once, rather than comparing every source file with every ROM.
        fun index(spec:SystemSpec,key:(String)->String)=linkedMapOf<String,MutableList<RomRecord>>().also { entries ->
            games[spec.id].orEmpty().distinctBy { it.uri }.forEach { game ->
                setOf(key(stem(game.fileName,spec.extensions+"m3u")),key(game.title)).filter { it.isNotEmpty() }.forEach {
                    entries.getOrPut(it) { mutableListOf() }.add(game)
                }
            }
        }
        val exact=catalogue.associate { it.id to index(it,::normalized) }
        // Names without tags, for frontends that file artwork by plain title ("Game" for "Game (USA).sfc").
        val loose=HashMap<String,Map<String,MutableList<RomRecord>>>()
        val systemsByFolder=HashMap<String,List<SystemSpec>>()
        fun systems(folder:String)=systemsByFolder.getOrPut(folder) { systemsFor(folder,catalogue) }
        sources.forEach { source ->
            if(!seen.add(source.uri))return@forEach
            val parts=source.path
            val file=parts.lastOrNull()
            if(file==null) { unsupported++;return@forEach }
            val ext=file.substringAfterLast('.',"").lowercase(Locale.ROOT)
            val stemmed=file.substringBeforeLast('.')
            val folderIndex=parts.dropLast(1).indexOfLast { normalized(it) in folders }
            var kind=parts.getOrNull(folderIndex)?.let { folders[normalized(it)] }
            val suffix=stemmed.substringAfterLast('-',"").takeIf { stemmed.substringBeforeLast('-',"").isNotBlank() }
            val suffixKind=suffix?.let { suffixKinds[normalized(it)] }
            var name:String?=stemmed
            var gameFolder=-1
            if(kind==null && suffixKind!=null) { kind=suffixKind;name=stemmed.substringBeforeLast('-') }
            else if(kind==null) {
                val byFile=fileKinds[normalized(stemmed)]
                if(byFile!=null) { kind=byFile;gameFolder=parts.lastIndex-1;name=parts.getOrNull(gameFolder) }
            } else if(suffixKind!=null && suffixKind.folder==kind.folder) name=stemmed.substringBeforeLast('-')
            val found=kind
            if(found==null || ext !in found.extensions || name.isNullOrBlank() || gameFolder==0) { unsupported++;return@forEach }
            val title=name.replace(numbering,"")
            val anchor=when { gameFolder>0 -> gameFolder;folderIndex>=0 -> folderIndex;else -> parts.lastIndex }
            // The system is the nearest folder above the artwork; LaunchBox's Videos/Platform/Game puts it below.
            val named=parts.take(anchor).asReversed().firstNotNullOfOrNull { folder -> systems(folder).takeIf { it.isNotEmpty() } }
                ?: if(folderIndex>=0 && gameFolder<0) parts.subList(folderIndex+1,parts.lastIndex).firstNotNullOfOrNull { folder -> systems(folder).takeIf { it.isNotEmpty() } } else null
            if(onlySystem!=null && named!=null && named.none { it.id==onlySystem.id })return@forEach
            val candidates=if(onlySystem!=null) listOf(onlySystem) else named
            if(candidates==null) { unmatched++;return@forEach }
            var matched=false;var tied=false
            for(spec in candidates) {
                val key=normalized(stem(title,spec.extensions+"m3u"))
                var hits=exact[spec.id]?.get(key).orEmpty().distinctBy { it.uri }
                // A plain title may stand for a tagged ROM, but a tagged one never for a different region.
                if(hits.isEmpty() && untagged(title)==title) {
                    val plain=loose.getOrPut(spec.id) { index(spec) { normalized(untagged(it)) } }
                    hits=plain[normalized(stem(title,spec.extensions+"m3u"))].orEmpty().distinctBy { it.uri }
                }
                when(hits.size) {
                    0 -> continue
                    1 -> { matches.add(Match(source,spec,hits.single(),found));matched=true }
                    else -> tied=true
                }
                break
            }
            if(tied)ambiguous++ else if(!matched)unmatched++
        }
        return Plan(matches,unmatched,ambiguous,unsupported)
    }
}
