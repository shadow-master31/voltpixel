package gba

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class CpuTest {
    private val base = 0x02000000

    private fun armProgram(vararg words: Int): Gba {
        val g = Gba()
        g.reset()
        words.forEachIndexed { i, w -> g.bus.write32(base + i * 4, w) }
        g.cpu.r[15] = base
        g.cpu.thumb = false
        return g
    }

    private fun thumbProgram(vararg ops: Int): Gba {
        val g = Gba()
        g.reset()
        ops.forEachIndexed { i, w -> g.bus.write16(base + i * 2, w) }
        g.cpu.r[15] = base
        g.cpu.thumb = true
        return g
    }

    private fun Gba.run(n: Int) = repeat(n) { cpu.step() }

    @Test fun armMovAdd() {
        val g = armProgram(0xE3A00005.toInt(), 0xE2800003.toInt()) // MOV r0,#5 ; ADD r0,r0,#3
        g.run(2)
        assertEquals(8, g.cpu.r[0])
    }

    @Test fun armConditionalExecution() {
        val g = armProgram(
            0xE3A00001.toInt(), // MOV r0,#1
            0xE3500001.toInt(), // CMP r0,#1
            0x03A01007,         // MOVEQ r1,#7
            0x13A02009,         // MOVNE r2,#9
        )
        g.run(4)
        assertEquals(7, g.cpu.r[1])
        assertEquals(0, g.cpu.r[2])
    }

    @Test fun armStoreLoad() {
        val g = armProgram(
            0xE3A00042.toInt(), // MOV r0,#0x42
            0xE3A01403.toInt(), // MOV r1,#0x03000000
            0xE5810000.toInt(), // STR r0,[r1]
            0xE5912000.toInt(), // LDR r2,[r1]
        )
        g.run(4)
        assertEquals(0x42, g.cpu.r[2])
    }

    @Test fun armBranchSkipsInstruction() {
        val g = armProgram(
            0xEA000000.toInt(), // B +0 (skips next instruction)
            0xE3A00001.toInt(), // MOV r0,#1 (skipped)
            0xE3A01002.toInt(), // MOV r1,#2
        )
        g.run(2)
        assertEquals(0, g.cpu.r[0])
        assertEquals(2, g.cpu.r[1])
    }

    @Test fun thumbMovAddShift() {
        val g = thumbProgram(0x2005, 0x3003, 0x0081) // MOV r0,#5 ; ADD r0,#3 ; LSL r1,r0,#2
        g.run(3)
        assertEquals(8, g.cpu.r[0])
        assertEquals(32, g.cpu.r[1])
    }

    /**
     * Optional: point GBA_TESTS_DIR at a checkout of jsmolka/gba-tests to run arm.gba / thumb.gba.
     * Check that repo's README for how a failure is reported; this just runs 120 frames and prints registers.
     */
    @Test fun jsmolkaRoms() {
        val dir = System.getenv("GBA_TESTS_DIR") ?: return
        for (name in listOf("arm/arm.gba", "thumb/thumb.gba")) {
            val f = File(dir, name)
            if (!f.exists()) continue
            val g = Gba()
            g.loadRom(f.readBytes())
            repeat(120) { g.runFrame() }
            println("$name -> r12=${g.cpu.r[12]} pc=0x${Integer.toHexString(g.cpu.r[15])}")
        }
    }
}
