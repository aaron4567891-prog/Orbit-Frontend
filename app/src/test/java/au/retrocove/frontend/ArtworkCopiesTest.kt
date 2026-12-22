package au.retrocove.frontend

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

class ArtworkCopiesTest {
    @Test fun oldestGamesGoFirstAndOnlyUntilTheRestFit() {
        val root = Files.createTempDirectory("copies").toFile()
        try {
            val folders = listOf("a", "b", "c").map { name -> File(root, name).apply { mkdirs(); File(this, "x").writeBytes(ByteArray(100)) } }
            ArtworkCopies.trim(folders, 300)
            assertEquals(listOf("a", "b", "c"), root.list()!!.sorted())
            ArtworkCopies.trim(folders, 250)
            assertEquals(listOf("b", "c"), root.list()!!.sorted())
        } finally { root.deleteRecursively() }
    }
}
