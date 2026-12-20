package gba

/** Scanline renderer. Bitmap modes 3/4/5 only; tiled modes 0-2, sprites, windows, blending are TODO. */
class Ppu(private val bus: Bus) {
    val framebuffer = IntArray(240 * 160)
    var vcount = 0
        private set

    fun reset() {
        vcount = 0
        framebuffer.fill(0xFF000000.toInt())
    }

    private fun color(c: Int): Int {
        val r = c and 31
        val g = (c ushr 5) and 31
        val b = (c ushr 10) and 31
        return -16777216 or
            (((r shl 3) or (r ushr 2)) shl 16) or
            (((g shl 3) or (g ushr 2)) shl 8) or
            ((b shl 3) or (b ushr 2))
    }

    fun renderScanline(y: Int) {
        val dispcnt = rd16(bus.io, 0)
        val base = y * 240
        if ((dispcnt and 0x80) != 0) { // forced blank
            for (x in 0 until 240) framebuffer[base + x] = -1
            return
        }
        val backdrop = color(rd16(bus.pal, 0))
        val bg2 = (dispcnt and 0x400) != 0
        val frame = if ((dispcnt and 0x10) != 0) 0xA000 else 0
        when (dispcnt and 7) {
            3 -> for (x in 0 until 240)
                framebuffer[base + x] = if (bg2) color(rd16(bus.vram, (y * 240 + x) * 2)) else backdrop
            4 -> for (x in 0 until 240) {
                if (!bg2) { framebuffer[base + x] = backdrop; continue }
                val idx = bus.vram[frame + y * 240 + x].toInt() and 0xFF
                framebuffer[base + x] = color(rd16(bus.pal, idx * 2))
            }
            5 -> for (x in 0 until 240) {
                framebuffer[base + x] =
                    if (bg2 && x < 160 && y < 128) color(rd16(bus.vram, frame + (y * 160 + x) * 2)) else backdrop
            }
            else -> for (x in 0 until 240) framebuffer[base + x] = backdrop
        }
    }

    private fun setStatus(mask: Int, on: Boolean) {
        val v = bus.io[4].toInt()
        bus.io[4] = (if (on) v or mask else v and mask.inv()).toByte()
    }

    fun setHBlank(on: Boolean) {
        setStatus(0x02, on)
        if (on && vcount < 160 && (bus.io[4].toInt() and 0x10) != 0) bus.requestIrq(1)
    }

    fun nextLine() {
        vcount = (vcount + 1) % 228
        bus.io[6] = vcount.toByte()
        if (vcount == 160) {
            setStatus(0x01, true)
            if ((bus.io[4].toInt() and 0x08) != 0) bus.requestIrq(0)
        } else if (vcount == 227 || vcount == 0) {
            setStatus(0x01, false)
        }
        val match = vcount == (bus.io[5].toInt() and 0xFF)
        setStatus(0x04, match)
        if (match && (bus.io[4].toInt() and 0x20) != 0) bus.requestIrq(2)
    }
}
