package au.retrocove.frontend

import au.retrocove.frontend.WiiDsGames.Disc
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import org.junit.Assert.*
import org.junit.Test

class WiiDsGamesTest {
    private fun disc(id: String, revision: Int, number: Int = 0) = ByteArray(0x10000).also {
        id.toByteArray().copyInto(it); it[6] = number.toByte(); it[7] = revision.toByte()
        if (id[0] == 'G') ByteBuffer.wrap(it).putInt(0x1C, 0xC2339F3D.toInt()) else ByteBuffer.wrap(it).putInt(0x18, 0x5D1C9EA3)
    }
    private fun read(file: ByteArray) = WiiDsGames.read { offset, length ->
        if (offset >= file.size) ByteArray(0) else file.copyOfRange(offset.toInt(), minOf(file.size, offset.toInt() + length))
    }
    private fun gcz(disc: ByteArray, compressed: Boolean): ByteArray {
        val block = if (!compressed) disc else Deflater().run {
            setInput(disc); finish(); val out = ByteArray(disc.size + 100); out.copyOf(deflate(out))
        }
        return ByteBuffer.allocate(32 + 12 + block.size).order(ByteOrder.LITTLE_ENDIAN).putInt(0xB10BC001.toInt()).putInt(0)
            .putLong(block.size.toLong()).putLong(disc.size.toLong()).putInt(disc.size).putInt(1)
            .putLong(if (compressed) 0 else Long.MIN_VALUE).putInt(0).put(block).array()
    }

    @Test fun readsTheDiscFromEveryFormat() {
        val source = disc("SMNE01", 1)
        val expected = Disc("SMNE01", 1)
        assertEquals(expected, read(source))
        for (magic in listOf("RVZ\u0001", "WIA\u0001"))
            assertEquals(expected, read(magic.toByteArray() + ByteArray(0x54) + source.copyOf(0x80) + ByteArray(100)))
        assertEquals(expected, read("WBFS".toByteArray() + ByteArray(4) + byteArrayOf(9) + ByteArray(0x200 - 9) + source))
        assertEquals(expected, read("CISO".toByteArray() + ByteArray(0x8000 - 4) + source))
        assertEquals(expected, read(gcz(source, compressed = true)))
        assertEquals(expected, read(gcz(source, compressed = false)))
        assertEquals(Disc("GMSE01", 0), read(disc("GMSE01", 0)))
    }

    @Test fun leavesOutWhatIsNotADiscItCanRead() {
        assertNull(read(ByteArray(0x1000)))
        assertNull(read(ByteArray(10)))
        assertNull(read(disc("GC6E01", 0, number = 1)))
        assertNull(read(disc("SMNE01", 1).also { "NKIT".toByteArray().copyInto(it, 0x200) }))
    }

    @Test fun opensOnlyTheVersionsWiiDsLists() {
        assertTrue(WiiDsGames.opens(Disc("SMNE01", 1), 2000))
        assertFalse(WiiDsGames.opens(Disc("SMNE01", 2), 2000))
        assertFalse(WiiDsGames.opens(Disc("RMCE01", 0), 2070))
        assertFalse(WiiDsGames.opens(Disc("GZLE01", 0), 2000))
        assertTrue(WiiDsGames.opens(Disc("GZLE01", 0), 2070))
        // A later version may play more, so it can be chosen by hand.
        assertFalse(WiiDsGames.newer(null)); assertFalse(WiiDsGames.newer(2070)); assertTrue(WiiDsGames.newer(2071))
    }
}
