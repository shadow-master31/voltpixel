package gba

enum class SaveType { NONE, SRAM, FLASH64, FLASH128, EEPROM }

/** ROM image plus battery save. Only SRAM is implemented; Flash/EEPROM are TODO. */
class Cartridge(val rom: ByteArray) {
    val title: String =
        if (rom.size >= 0xAC) String(rom, 0xA0, 12, Charsets.US_ASCII).trimEnd('\u0000') else ""
    val gameCode: String =
        if (rom.size >= 0xB0) String(rom, 0xAC, 4, Charsets.US_ASCII) else ""
    val saveType: SaveType = detectSaveType(rom)
    val sram = ByteArray(0x10000)

    fun read16(off: Int): Int =
        if (off + 1 < rom.size) rd16(rom, off) else (off ushr 1) and 0xFFFF // open-bus-ish

    fun read32(off: Int): Int = read16(off) or (read16(off + 2) shl 16)

    fun read8(off: Int): Int = (read16(off and 1.inv()) ushr ((off and 1) * 8)) and 0xFF

    fun readSave(off: Int): Int = if (saveType == SaveType.SRAM) sram[off].toInt() and 0xFF else 0xFF

    fun writeSave(off: Int, v: Int) {
        if (saveType == SaveType.SRAM) sram[off] = v.toByte()
    }

    fun loadSave(bytes: ByteArray) {
        bytes.copyInto(sram, 0, 0, minOf(bytes.size, sram.size))
    }
}

private fun detectSaveType(rom: ByteArray): SaveType {
    fun has(s: String): Boolean {
        val p = s.toByteArray(Charsets.US_ASCII)
        outer@ for (i in 0..rom.size - p.size) {
            if (rom[i] != p[0]) continue
            for (j in 1 until p.size) if (rom[i + j] != p[j]) continue@outer
            return true
        }
        return false
    }
    return when {
        has("FLASH1M_V") -> SaveType.FLASH128
        has("FLASH512_V") || has("FLASH_V") -> SaveType.FLASH64
        has("EEPROM_V") -> SaveType.EEPROM
        has("SRAM_V") || has("SRAM_F_V") -> SaveType.SRAM
        else -> SaveType.NONE
    }
}
