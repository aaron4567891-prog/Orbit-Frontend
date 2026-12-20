package au.retrocove.frontend

import org.junit.Assert.*
import org.junit.Test

class MediaImportPlanTest {
    @Test fun singleSystemImportExcludesOtherSystemsAndAcceptsCategoryRoot() {
        val plan=MediaImportPlan.create(listOf(
            MediaImportPlan.Source("selected",listOf("psx","covers","Game.png")),
            MediaImportPlan.Source("other",listOf("steam","covers","Game.png")),
            MediaImportPlan.Source("category",listOf("videos","Game.mp4"))
        ),listOf(psx,steam),mapOf("psx" to listOf(RomRecord("Game","ps-rom","Game.chd")),
            "steam" to listOf(RomRecord("Game","steam-rom","Game.steam"))),psx)
        assertEquals(setOf("selected","category"),plan.matches.map { it.source.uri }.toSet())
        assertTrue(plan.matches.all { it.system.id=="psx" && it.game.uri=="ps-rom" })
    }

    @Test fun preservesNonLatinNamesAndDoesNotConflateRegions() {
        val plan=MediaImportPlan.create(listOf(
            MediaImportPlan.Source("a",listOf("psx","covers","星のカービィ.png")),
            MediaImportPlan.Source("b",listOf("psx","covers","Game (Europe).png"))
        ),listOf(psx),mapOf("psx" to listOf(RomRecord("星のカービィ","one","星のカービィ.chd"),RomRecord("Game (USA)","two","Game (USA).chd"))))
        assertEquals(1,plan.matches.size);assertEquals("one",plan.matches.single().game.uri);assertEquals(1,plan.unmatched)
    }
    @Test fun rejectsOverlapIncludingWholeVolumesButNotSiblingPrefixes() {
        assertTrue(MediaImportPlan.documentPathsOverlap("primary:Orbit/data","primary:"))
        assertTrue(MediaImportPlan.documentPathsOverlap("primary:Orbit/data","primary:Orbit/data/media"))
        assertFalse(MediaImportPlan.documentPathsOverlap("primary:Orbit/data","primary:Orbit/data2"))
        assertFalse(MediaImportPlan.documentPathsOverlap("primary:Orbit/data","ABCD-1234:Orbit/data"))
    }
    @Test fun personalNeoStationShortNamesResolveToCanonicalSystems() {
        val atari=SystemSpec("atari2600","Atari 2600","2600","",setOf("a26"))
        val plan=MediaImportPlan.create(listOf(MediaImportPlan.Source("a",listOf("Neostation 2","media","2600","box2d","Game.png"))),
            listOf(atari),mapOf(atari.id to listOf(RomRecord("Game","rom","Game.a26"))))
        assertEquals("atari2600",plan.matches.single().system.id)
        assertEquals("covers",plan.matches.single().kind.folder)
    }
    private val psx=SystemSpec("psx","PlayStation","PS","",setOf("cue","chd"))
    private val steam=SystemSpec("steam","Valve Steam","STM","",setOf("steam","steamappid"))
    @Test fun translatesBothLayoutsAndMatchesCaseAndPunctuation() {
        val plan=MediaImportPlan.create(listOf(
            MediaImportPlan.Source("cover",listOf("downloaded_media","psx","covers","Alone in the Dark The New Nightmare (USA).png")),
            MediaImportPlan.Source("logo",listOf("media","steam","wheels","Temtem.png")),
            MediaImportPlan.Source("fan",listOf("media","steam","fanarts","Temtem.jpg"))
        ),listOf(psx,steam),mapOf("psx" to listOf(RomRecord("Alone in the Dark - The New Nightmare (USA)","rom1","alone in the dark - the new nightmare (usa).chd")),
            "steam" to listOf(RomRecord("Temtem","rom2","Temtem.steam"))))
        assertEquals(3,plan.matches.size)
        assertEquals(listOf("covers","marquees","fanart"),plan.matches.map { it.kind.folder })
        assertEquals(0,plan.unmatched)
    }
    @Test fun skipsAmbiguousUnmatchedAndUnsupportedFilesWithoutCrossSystemMatches() {
        val plan=MediaImportPlan.create(listOf(
            MediaImportPlan.Source("a",listOf("psx","covers","Game.png")),
            MediaImportPlan.Source("b",listOf("steam","covers","Game.png")),
            MediaImportPlan.Source("c",listOf("psx","covers","Other.png")),
            MediaImportPlan.Source("d",listOf("psx","covers","Game.exe"))
        ),listOf(psx,steam),mapOf("psx" to listOf(RomRecord("Game","one","Game.cue"),RomRecord("Game","two","Game.chd"))))
        assertTrue(plan.matches.isEmpty());assertEquals(1,plan.ambiguous);assertEquals(2,plan.unmatched);assertEquals(1,plan.unsupported)
    }
    private val snes=SystemSpec("snes","Super Nintendo","SN","",setOf("sfc","smc"))
    private val genesis=SystemSpec("genesis","Sega Genesis","GEN","",setOf("md","bin"))
    private val megadrive=SystemSpec("megadrive","Sega Mega Drive","MD","",setOf("md","bin"))
    private val world=mapOf("snes" to listOf(RomRecord("Super Mario World (USA)","smw","Super Mario World (USA).sfc")),
        "megadrive" to listOf(RomRecord("Sonic The Hedgehog (USA, Europe)","sonic","Sonic The Hedgehog (USA, Europe).md")))

    @Test fun readsLaunchBoxPlatformNamesNumberedFilesAndVideosBelowTheirFolder() {
        val plan=MediaImportPlan.create(listOf(
            MediaImportPlan.Source("box",listOf("LaunchBox","Images","Super Nintendo Entertainment System","Box - Front","North America","Super Mario World-01.png")),
            MediaImportPlan.Source("logo",listOf("LaunchBox","Images","Super Nintendo Entertainment System","Clear Logo","Super Mario World-01.png")),
            MediaImportPlan.Source("clip",listOf("LaunchBox","Videos","Super Nintendo Entertainment System","Super Mario World-01.mp4")),
            MediaImportPlan.Source("sega",listOf("LaunchBox","Images","Sega Genesis","Screenshot - Gameplay","Sonic The Hedgehog-01.jpg"))
        ),listOf(snes,genesis,megadrive),world)
        assertEquals(mapOf("box" to "covers","logo" to "marquees","clip" to "videos","sega" to "screenshots"),
            plan.matches.associate { it.source.uri to it.kind.folder })
        // Sega Genesis artwork reaches the Mega Drive library when that is where the ROMs are.
        assertEquals("megadrive",plan.matches.single { it.source.uri=="sega" }.system.id)
    }

    @Test fun readsRetroArchThumbnailsSkraperFoldersAndSuffixes() {
        val plan=MediaImportPlan.create(listOf(
            MediaImportPlan.Source("ra",listOf("thumbnails","Nintendo - Super Nintendo Entertainment System","Named_Boxarts","Super Mario World (USA).png")),
            MediaImportPlan.Source("ra-md",listOf("thumbnails","Sega - Mega Drive - Genesis","Named_Snaps","Sonic The Hedgehog (USA, Europe).png")),
            MediaImportPlan.Source("skraper",listOf("roms","snes","media","box2dfront","Super Mario World (USA).png")),
            MediaImportPlan.Source("wheel",listOf("roms","snes","media","wheel","Super Mario World (USA).png")),
            MediaImportPlan.Source("suffix",listOf("roms","snes","images","Super Mario World (USA)-marquee.png")),
            MediaImportPlan.Source("video",listOf("roms","snes","videos","Super Mario World (USA)-video.mp4"))
        ),listOf(snes,megadrive),world)
        assertEquals(mapOf("ra" to "covers","ra-md" to "screenshots","skraper" to "covers","wheel" to "marquees","suffix" to "marquees","video" to "videos"),
            plan.matches.associate { it.source.uri to it.kind.folder })
        assertEquals(0,plan.unmatched)
    }

    @Test fun readsPegasusGameFoldersAndLeavesOtherFilesAlone() {
        val plan=MediaImportPlan.create(listOf(
            MediaImportPlan.Source("front",listOf("snes","media","Super Mario World","boxFront.png")),
            MediaImportPlan.Source("logo",listOf("snes","media","Super Mario World","logo.png")),
            MediaImportPlan.Source("text",listOf("snes","metadata.pegasus.txt")),
            MediaImportPlan.Source("spider",listOf("snes","covers","Spider-Man.png"))
        ),listOf(snes),world)
        assertEquals(mapOf("front" to "covers","logo" to "marquees"),plan.matches.associate { it.source.uri to it.kind.folder })
        assertEquals(1,plan.unsupported)
        // A dash in a game's own name is not taken for a suffix.
        assertEquals(1,plan.unmatched)
    }

    @Test fun plainTitlesNeedOneTaggedRomToMatch() {
        val both=mapOf("snes" to listOf(RomRecord("Game (USA)","usa","Game (USA).sfc"),RomRecord("Game (Europe)","eu","Game (Europe).sfc")))
        val plan=MediaImportPlan.create(listOf(MediaImportPlan.Source("a",listOf("snes","covers","Game.png"))),listOf(snes),both)
        assertTrue(plan.matches.isEmpty());assertEquals(1,plan.ambiguous)
    }

    @Test fun acceptsSystemFolderRootsRomExtensionsAndAliasNames() {
        val gba=SystemSpec("gba","Game Boy Advance","GBA","",setOf("gba"))
        val files=listOf(MediaImportPlan.Source("a",listOf("Game Boy Advance","videos","Game.gba.mp4")),
            MediaImportPlan.Source("b",listOf("gba","manuals","Game.pdf")),
            MediaImportPlan.Source("c",listOf("gba","3dboxes","Game.png")))
        val plan=MediaImportPlan.create(files+files.first(),listOf(gba),mapOf("gba" to listOf(RomRecord("Game","rom","Game.gba"))))
        assertEquals(3,plan.matches.size)
    }
}
