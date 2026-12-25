package au.retrocove.frontend

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class NeoAssetsStoreTest {
    private fun item(folder: String, vararg backgrounds: String) =
        JSONObject().put("folder", folder).put("version", "1.2").put("backgrounds", JSONArray(backgrounds.toList()))

    @Test fun keepsOnlyAPacksOwnPictures() {
        val packs = NeoAssetsStore.parse(listOf(item("riisu", "packs/riisu/backgrounds/snes.webp", "packs/other/backgrounds/a.webp",
            "packs/riisu/backgrounds/snes.webp"), item("../bad")))
        assertEquals(listOf("riisu"), packs.map { it.folder })
        assertEquals(listOf("packs/riisu/backgrounds/snes.webp"), packs[0].previews)
        assertEquals("riisu", packs[0].name)
    }

    @Test fun savedNamesStayInTheirFolderAndChangeWithTheVersion() {
        val path = "packs/riisu/backgrounds/../../snes.webp"
        val pack = NeoAssetsStore.Pack("riisu", "RiiSU", "", "", listOf(path), "1.2")
        val name = NeoAssetsStore.fileName(pack, path)
        assertFalse('/' in name)
        assertNotEquals(name, NeoAssetsStore.fileName(pack.copy(version = "1.3"), path))
        assertNotEquals(name, NeoAssetsStore.fileName(pack, "packs/riisu/backgrounds/ps1.webp"))
    }
}
