package gba

class Gba {
    val bus = Bus()
    val cpu = Cpu(bus)
    val ppu = Ppu(bus)

    @Volatile var romLoaded = false
        private set
    private var hasBios = false

    @Synchronized
    fun loadBios(bytes: ByteArray) {
        bytes.copyInto(bus.bios, 0, 0, minOf(bytes.size, bus.bios.size))
        hasBios = true
    }

    @Synchronized
    fun loadRom(bytes: ByteArray) {
        bus.cart = Cartridge(bytes)
        reset()
        romLoaded = true
    }

    @Synchronized
    fun reset() {
        bus.reset()
        ppu.reset()
        cpu.reset(skipBios = true) // boots straight into the ROM; the BIOS (if loaded) still serves IRQ/SWI
    }

    fun setKey(bit: Int, pressed: Boolean) = bus.setKey(bit, pressed)

    /** One frame: 228 scanlines x 1232 cycles (960 draw + 272 HBlank) = 280,896 cycles. */
    @Synchronized
    fun runFrame() {
        repeat(228) {
            val line = ppu.vcount
            ppu.setHBlank(false)
            runCycles(960)
            if (line < 160) ppu.renderScanline(line)
            ppu.setHBlank(true)
            runCycles(272)
            ppu.nextLine()
        }
    }

    private fun runCycles(n: Int) {
        var c = 0
        while (c < n) c += cpu.step()
    }
}
