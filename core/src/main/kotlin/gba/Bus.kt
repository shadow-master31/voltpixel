package gba

internal fun rd16(a: ByteArray, o: Int): Int =
    (a[o].toInt() and 0xFF) or ((a[o + 1].toInt() and 0xFF) shl 8)

internal fun rd32(a: ByteArray, o: Int): Int = rd16(a, o) or (rd16(a, o + 2) shl 16)

internal fun wr16(a: ByteArray, o: Int, v: Int) {
    a[o] = v.toByte()
    a[o + 1] = (v ushr 8).toByte()
}

internal fun wr32(a: ByteArray, o: Int, v: Int) {
    wr16(a, o, v)
    wr16(a, o + 2, v ushr 16)
}

/** GBA memory map. Reads/writes are aligned here; the CPU applies rotation for unaligned loads. */
class Bus {
    var cart = Cartridge(ByteArray(0))
    val bios = ByteArray(0x4000)
    val ewram = ByteArray(0x40000)
    val iwram = ByteArray(0x8000)
    val io = ByteArray(0x400)
    val pal = ByteArray(0x400)
    val vram = ByteArray(0x18000)
    val oam = ByteArray(0x400)
    var halted = false
    private var keys = 0x3FF

    val ie: Int get() = rd16(io, 0x200)
    val irqFlags: Int get() = rd16(io, 0x202)
    val ime: Boolean get() = (io[0x208].toInt() and 1) != 0

    fun reset() {
        ewram.fill(0); iwram.fill(0); io.fill(0); pal.fill(0); vram.fill(0); oam.fill(0)
        halted = false
        keys = 0x3FF
        wr16(io, 0x130, keys)
    }

    /** bit: A=0 B=1 Select=2 Start=3 Right=4 Left=5 Up=6 Down=7 R=8 L=9 (active-low in KEYINPUT) */
    fun setKey(bit: Int, pressed: Boolean) {
        keys = if (pressed) keys and (1 shl bit).inv() else keys or (1 shl bit)
        wr16(io, 0x130, keys)
    }

    fun requestIrq(bit: Int) = wr16(io, 0x202, rd16(io, 0x202) or (1 shl bit))

    private fun vramOff(a: Int): Int {
        val o = a and 0x1FFFF
        return if (o >= 0x18000) o - 0x8000 else o
    }

    fun read8(addr: Int): Int = when (addr ushr 24) {
        0 -> if (addr < 0x4000) bios[addr].toInt() and 0xFF else 0
        2 -> ewram[addr and 0x3FFFF].toInt() and 0xFF
        3 -> iwram[addr and 0x7FFF].toInt() and 0xFF
        4 -> if ((addr and 0xFFFFFF) < 0x400) io[addr and 0x3FF].toInt() and 0xFF else 0
        5 -> pal[addr and 0x3FF].toInt() and 0xFF
        6 -> vram[vramOff(addr)].toInt() and 0xFF
        7 -> oam[addr and 0x3FF].toInt() and 0xFF
        in 8..0xD -> cart.read8(addr and 0x1FFFFFF)
        0xE, 0xF -> cart.readSave(addr and 0xFFFF)
        else -> 0
    }

    fun read16(addr: Int): Int {
        val a = addr and 1.inv()
        return when (a ushr 24) {
            0 -> if (a < 0x4000) rd16(bios, a) else 0
            2 -> rd16(ewram, a and 0x3FFFF)
            3 -> rd16(iwram, a and 0x7FFF)
            4 -> if ((a and 0xFFFFFF) < 0x400) rd16(io, a and 0x3FF) else 0
            5 -> rd16(pal, a and 0x3FF)
            6 -> rd16(vram, vramOff(a))
            7 -> rd16(oam, a and 0x3FF)
            in 8..0xD -> cart.read16(a and 0x1FFFFFF)
            0xE, 0xF -> cart.readSave(a and 0xFFFF) * 0x0101
            else -> 0
        }
    }

    fun read32(addr: Int): Int {
        val a = addr and 3.inv()
        return when (a ushr 24) {
            0 -> if (a < 0x4000) rd32(bios, a) else 0
            2 -> rd32(ewram, a and 0x3FFFF)
            3 -> rd32(iwram, a and 0x7FFF)
            4 -> if ((a and 0xFFFFFF) < 0x400) rd32(io, a and 0x3FF) else 0
            5 -> rd32(pal, a and 0x3FF)
            6 -> rd32(vram, vramOff(a))
            7 -> rd32(oam, a and 0x3FF)
            in 8..0xD -> cart.read32(a and 0x1FFFFFF)
            0xE, 0xF -> cart.readSave(a and 0xFFFF) * 0x01010101
            else -> 0
        }
    }

    fun write8(addr: Int, v: Int) {
        when (addr ushr 24) {
            2 -> ewram[addr and 0x3FFFF] = v.toByte()
            3 -> iwram[addr and 0x7FFF] = v.toByte()
            4 -> if ((addr and 0xFFFFFF) < 0x400) ioWrite8(addr and 0x3FF, v)
            5 -> {
                val o = addr and 0x3FE
                pal[o] = v.toByte(); pal[o + 1] = v.toByte()
            }
            6 -> {
                // 8-bit writes only land (duplicated) in the BG area of VRAM
                val o = vramOff(addr) and 1.inv()
                val limit = if ((io[0].toInt() and 7) >= 3) 0x14000 else 0x10000
                if (o < limit) { vram[o] = v.toByte(); vram[o + 1] = v.toByte() }
            }
            0xE, 0xF -> cart.writeSave(addr and 0xFFFF, v)
        }
    }

    fun write16(addr: Int, v: Int) {
        val a = addr and 1.inv()
        when (a ushr 24) {
            2 -> wr16(ewram, a and 0x3FFFF, v)
            3 -> wr16(iwram, a and 0x7FFF, v)
            4 -> if ((a and 0xFFFFFF) < 0x400) { ioWrite8(a and 0x3FF, v); ioWrite8((a and 0x3FF) + 1, v ushr 8) }
            5 -> wr16(pal, a and 0x3FF, v)
            6 -> wr16(vram, vramOff(a), v)
            7 -> wr16(oam, a and 0x3FF, v)
            0xE, 0xF -> cart.writeSave(a and 0xFFFF, v)
        }
    }

    fun write32(addr: Int, v: Int) {
        val a = addr and 3.inv()
        when (a ushr 24) {
            2 -> wr32(ewram, a and 0x3FFFF, v)
            3 -> wr32(iwram, a and 0x7FFF, v)
            4 -> if ((a and 0xFFFFFF) < 0x400) for (i in 0..3) ioWrite8((a and 0x3FF) + i, v ushr (8 * i))
            5 -> wr32(pal, a and 0x3FF, v)
            6 -> wr32(vram, vramOff(a), v)
            7 -> wr32(oam, a and 0x3FF, v)
            0xE, 0xF -> cart.writeSave(a and 0xFFFF, v)
        }
    }

    private fun ioWrite8(o: Int, v: Int) {
        val b = v and 0xFF
        when (o) {
            0x004 -> io[o] = ((io[o].toInt() and 0x07) or (b and 0xF8)).toByte() // DISPSTAT status bits are read-only
            0x006, 0x007, 0x130, 0x131 -> {}                                        // VCOUNT, KEYINPUT read-only
            0x202, 0x203 -> io[o] = (io[o].toInt() and b.inv()).toByte()            // IF: write 1 to acknowledge
            0x301 -> halted = true                                                  // HALTCNT
            else -> io[o] = b.toByte()
        }
    }
}
