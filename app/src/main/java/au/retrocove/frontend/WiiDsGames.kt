package au.retrocove.frontend

import android.content.Context
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.Inflater

/**
 * WiiDS plays a fixed set of GameCube and Wii discs, each in one version only, so it is not an emulator for a whole
 * system. A game's own disc header says whether it is one of them: those games open in WiiDS, all others in the
 * emulator chosen for the system.
 */
internal object WiiDsGames {
    const val PACKAGE = "io.github.maddex712.wiids"
    private const val DISCS = 2000L
    private const val PREVIEW_3 = 2070L

    /** A disc's six-character ID and its revision, from the start of the disc. */
    data class Disc(val id: String, val revision: Int)

    /** The discs WiiDS 2.0 opens, from its own catalogue. */
    private val games = setOf(
        Disc("RMCP01", 0), // Mario Kart Wii, Europe
        Disc("SMNE01", 1), // New Super Mario Bros. Wii, USA
        Disc("GMSE01", 0), // Super Mario Sunshine, USA
        Disc("GMSE04", 0), // Super Mario Eclipse 1.1.0
        Disc("RSBE01", 2), // Super Smash Bros. Brawl, USA
        Disc("RMGE01", 0), // Super Mario Galaxy, USA
        Disc("GM4E01", 0), // Mario Kart: Double Dash!!, USA
        Disc("GXXE01", 0), // Pokémon XD, USA
        Disc("GC6E01", 0), // Pokémon Colosseum, USA
        Disc("RUUP01", 1), // Animal Crossing: Let's Go to the City, Europe
    )
    /** What its Preview 3 opens besides. */
    private val previewGames = setOf(
        Disc("SMNE03", 1), // Newer Super Mario Bros. Wii 1.30
        Disc("GMSP01", 0), // Super Mario Sunshine, Europe
        Disc("GMSE03", 0), // Super Mario Sunburn 1.8
        Disc("RMGP01", 0), // Super Mario Galaxy, Europe
        Disc("RB4E08", 0), // Resident Evil 4 Wii Edition, USA
        Disc("R8PP01", 1), // Super Paper Mario, Europe
        Disc("GZLE01", 0), // The Wind Waker, USA
        Disc("SB4E01", 0), // Super Mario Galaxy 2, USA
        Disc("R9IE01", 0), // Pikmin (Wii), USA
        Disc("R92E01", 0), // Pikmin 2 (Wii), USA
    )

    fun opens(disc: Disc, version: Long) = disc in games || version >= PREVIEW_3 && disc in previewGames

    fun isWiiDs(profile: EmulatorProfile) = profile.component.packageName == PACKAGE

    private val discs = ConcurrentHashMap<String, Disc>()

    private fun version(context: Context): Long? =
        runCatching { context.packageManager.getPackageInfo(PACKAGE, 0).longVersionCode }.getOrNull()

    /** Whether [game] is one WiiDS plays: the installed version, or 2.0 when it is not installed. */
    fun supports(context: Context, spec: SystemSpec, game: Game): Boolean {
        if (spec.id != "gc" && spec.id != "wii") return false
        if (game.directory || game.fileName.contains(".nkit.", ignoreCase = true)) return false
        val disc = discs[game.uri.toString()] ?: runCatching {
            context.contentResolver.openFileDescriptor(game.uri, "r")?.use { file ->
                FileInputStream(file.fileDescriptor).use { stream ->
                    read { offset, length ->
                        val buffer = ByteBuffer.allocate(length)
                        while (buffer.hasRemaining() && stream.channel.read(buffer, offset + buffer.position()) > 0) Unit
                        buffer.array().copyOf(buffer.position())
                    }
                }
            }
        }.getOrNull()?.also { discs[game.uri.toString()] = it } ?: return false
        return opens(disc, version(context) ?: DISCS)
    }

    /**
     * Whether WiiDS can be chosen for [game]. A WiiDS newer than the lists above may play more than they say, so
     * it can then be chosen for any game of its systems, while only the listed ones open in it by themselves.
     */
    fun offers(context: Context, spec: SystemSpec, game: Game): Boolean =
        (spec.id == "gc" || spec.id == "wii") && newer(version(context)) || supports(context, spec, game)

    fun newer(version: Long?) = version != null && version > PREVIEW_3

    /** Whether [game] opens in WiiDS by itself. Hiding WiiDS in an emulator list stops that. */
    fun plays(context: Context, spec: SystemSpec, game: Game, profile: EmulatorProfile): Boolean =
        (version(context) ?: 0L) >= DISCS && !InstalledEmulators.hidden(context, profile) && supports(context, spec, game)

    /** The disc in an image of any format WiiDS reads; [at] gives the bytes at an offset, fewer at the file's end. */
    fun read(at: (Long, Int) -> ByteArray): Disc? {
        val start = at(0, 32)
        if (start.size < 32) return null
        fun magic(text: String) = text.indices.all { start[it] == text[it].code.toByte() }
        val header = when {
            // These keep a copy of the disc's header among their own.
            magic("RVZ\u0001") || magic("WIA\u0001") -> at(0x58, 0x80)
            magic("WBFS") -> at(1L shl start[8].toInt().coerceIn(9, 16), 0x100)
            magic("CISO") -> at(0x8000, HEADER)
            little(start, 0, 4) == 0xB10BC001L -> gcz(start, at)
            else -> at(0, HEADER)
        } ?: return null
        return disc(header)
    }

    private const val HEADER = 0x204

    private fun disc(header: ByteArray): Disc? {
        if (header.size < 0x20) return null
        val wii = big(header, 0x18) == 0x5D1C9EA3L
        val gameCube = big(header, 0x1C) == 0xC2339F3DL
        if (!wii && !gameCube) return null
        // A second disc, or an NKit image, which WiiDS cannot read.
        if (header[6].toInt() != 0) return null
        if (header.size >= HEADER && String(header, 0x200, 4, Charsets.ISO_8859_1) == "NKIT") return null
        return Disc(String(header, 0, 6, Charsets.ISO_8859_1), header[7].toInt() and 255)
    }

    /** The first block of Dolphin's older compressed format. */
    private fun gcz(start: ByteArray, at: (Long, Int) -> ByteArray): ByteArray? {
        val blockSize = little(start, 24, 4).toInt()
        val blocks = little(start, 28, 4)
        if (blockSize !in HEADER..(4 shl 20) || blocks !in 1..(1L shl 24)) return null
        val pointer = at(32, 8).takeIf { it.size == 8 } ?: return null
        val data = 32 + blocks * 12
        // The top bit marks a block stored as it is.
        if (pointer[7].toInt() and 0x80 != 0) return at(data, HEADER)
        val inflater = Inflater()
        return try {
            inflater.setInput(at(data, blockSize))
            val out = ByteArray(HEADER)
            var count = 0
            while (count < out.size) {
                val more = inflater.inflate(out, count, out.size - count)
                if (more <= 0) break
                count += more
            }
            out.copyOf(count)
        } finally { inflater.end() }
    }

    private fun little(bytes: ByteArray, offset: Int, length: Int): Long =
        (length - 1 downTo 0).fold(0L) { value, i -> value shl 8 or (bytes[offset + i].toLong() and 255) }
    private fun big(bytes: ByteArray, offset: Int): Long =
        (0 until 4).fold(0L) { value, i -> value shl 8 or (bytes[offset + i].toLong() and 255) }
}
