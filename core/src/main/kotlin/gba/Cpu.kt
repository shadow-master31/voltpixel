package gba

/**
 * ARM7TDMI interpreter (ARMv4T). No pipeline model: r[15] always holds the address of the NEXT
 * instruction, and reading PC as an operand adds 4 (ARM) or 2 (Thumb) to produce the architectural
 * "current + 8 / current + 4" value. Every instruction costs 1 cycle for now (no waitstates).
 *
 * TODO: banked-register access for LDM/STM with S bit, SWP edge cases, accurate cycle timing.
 */
class Cpu(private val bus: Bus) {
    companion object {
        const val USR = 0x10
        const val FIQ = 0x11
        const val IRQ = 0x12
        const val SVC = 0x13
        const val ABT = 0x17
        const val UND = 0x1B
        const val SYS = 0x1F
    }

    val r = IntArray(16)
    var nF = false; var zF = false; var cF = false; var vF = false
    var thumb = false
    var irqOff = true
    var fiqOff = true
    var mode = SYS
        private set

    private val bankSp = IntArray(32)
    private val bankLr = IntArray(32)
    private val spsr = IntArray(32)
    private val fiqRegs = IntArray(5)
    private val usrRegs = IntArray(5)
    private var shC = false

    var cpsr: Int
        get() = (if (nF) 1 shl 31 else 0) or (if (zF) 1 shl 30 else 0) or
            (if (cF) 1 shl 29 else 0) or (if (vF) 1 shl 28 else 0) or
            (if (irqOff) 0x80 else 0) or (if (fiqOff) 0x40 else 0) or
            (if (thumb) 0x20 else 0) or mode
        set(v) = restoreCpsr(v)

    // ---------------------------------------------------------------- setup / modes

    fun reset(skipBios: Boolean) {
        r.fill(0); bankSp.fill(0); bankLr.fill(0); spsr.fill(0); fiqRegs.fill(0); usrRegs.fill(0)
        nF = false; zF = false; cF = false; vF = false; thumb = false
        if (skipBios) {
            mode = SYS; irqOff = false; fiqOff = false
            r[13] = 0x03007F00
            bankSp[SVC] = 0x03007FE0
            bankSp[IRQ] = 0x03007FA0
            r[15] = 0x08000000
        } else {
            mode = SVC; irqOff = true; fiqOff = true
            r[15] = 0
        }
    }

    private fun bk(m: Int) = if (m == USR) SYS else m

    private fun switchMode(nm: Int) {
        val old = mode
        if (bk(old) == bk(nm)) { mode = nm; return }
        bankSp[bk(old)] = r[13]; bankLr[bk(old)] = r[14]
        if (old == FIQ) for (i in 0..4) { fiqRegs[i] = r[8 + i]; r[8 + i] = usrRegs[i] }
        if (nm == FIQ) for (i in 0..4) { usrRegs[i] = r[8 + i]; r[8 + i] = fiqRegs[i] }
        r[13] = bankSp[bk(nm)]; r[14] = bankLr[bk(nm)]
        mode = nm
    }

    private fun bit(v: Int, n: Int) = ((v ushr n) and 1) != 0

    private fun restoreCpsr(v: Int) {
        nF = bit(v, 31); zF = bit(v, 30); cF = bit(v, 29); vF = bit(v, 28)
        irqOff = bit(v, 7); fiqOff = bit(v, 6); thumb = bit(v, 5)
        switchMode(v and 0x1F)
    }

    private fun setCpsr(v: Int, mask: Int) {
        if ((mask and 8) != 0) { nF = bit(v, 31); zF = bit(v, 30); cF = bit(v, 29); vF = bit(v, 28) }
        if ((mask and 1) != 0 && mode != USR) {
            irqOff = bit(v, 7); fiqOff = bit(v, 6)
            switchMode(v and 0x1F)
        }
    }

    private fun enterException(newMode: Int, vector: Int, lr: Int) {
        val old = cpsr
        switchMode(newMode)
        spsr[newMode] = old
        r[14] = lr
        thumb = false
        irqOff = true
        if (newMode == FIQ) fiqOff = true
        r[15] = vector
    }

    private fun undefined() = enterException(UND, 0x04, r[15])

    // ---------------------------------------------------------------- stepping

    /** Executes one instruction (or takes an IRQ / idles while halted). Returns cycles used. */
    fun step(): Int {
        if (bus.halted) {
            if ((bus.ie and bus.irqFlags) != 0) bus.halted = false else return 1
        }
        if (!irqOff && bus.ime && (bus.ie and bus.irqFlags) != 0) {
            enterException(IRQ, 0x18, r[15] + 4)
            return 3
        }
        val pc = r[15]
        if (thumb) {
            val op = bus.read16(pc)
            r[15] = pc + 2
            execThumb(op)
        } else {
            val op = bus.read32(pc)
            r[15] = pc + 4
            execArm(op)
        }
        return 1
    }

    private fun reg(n: Int) = if (n == 15) r[15] + (if (thumb) 2 else 4) else r[n]

    private fun condPass(c: Int): Boolean = when (c) {
        0 -> zF
        1 -> !zF
        2 -> cF
        3 -> !cF
        4 -> nF
        5 -> !nF
        6 -> vF
        7 -> !vF
        8 -> cF && !zF
        9 -> !cF || zF
        10 -> nF == vF
        11 -> nF != vF
        12 -> !zF && nF == vF
        13 -> zF || nF != vF
        14 -> true
        else -> false
    }

    // ---------------------------------------------------------------- ALU helpers

    private fun setNZ(v: Int) { nF = v < 0; zF = v == 0 }
    private fun carry() = if (cF) 1 else 0

    private fun add(a: Int, b: Int, cin: Int, setf: Boolean): Int {
        val sum = (a.toLong() and 0xFFFFFFFFL) + (b.toLong() and 0xFFFFFFFFL) + cin
        val res = sum.toInt()
        if (setf) {
            nF = res < 0; zF = res == 0
            cF = (sum ushr 32) != 0L
            vF = ((a xor res) and (b xor res)) < 0
        }
        return res
    }

    private fun logic(res: Int, setf: Boolean) {
        if (setf) { setNZ(res); cF = shC }
    }

    /** Barrel shifter. type: 0=LSL 1=LSR 2=ASR 3=ROR. Sets shC. imm = amount came from an immediate field. */
    private fun shift(type: Int, v: Int, amt: Int, imm: Boolean): Int {
        when (type) {
            0 -> {
                if (amt == 0) { shC = cF; return v }
                if (amt < 32) { shC = ((v ushr (32 - amt)) and 1) != 0; return v shl amt }
                shC = amt == 32 && (v and 1) != 0
                return 0
            }
            1 -> {
                var n = amt
                if (n == 0) { if (!imm) { shC = cF; return v }; n = 32 }
                if (n < 32) { shC = ((v ushr (n - 1)) and 1) != 0; return v ushr n }
                shC = n == 32 && v < 0
                return 0
            }
            2 -> {
                var n = amt
                if (n == 0) { if (!imm) { shC = cF; return v }; n = 32 }
                if (n < 32) { shC = ((v ushr (n - 1)) and 1) != 0; return v shr n }
                shC = v < 0
                return v shr 31
            }
            else -> {
                if (amt == 0) {
                    if (!imm) { shC = cF; return v }
                    shC = (v and 1) != 0 // RRX
                    return (v ushr 1) or (if (cF) Int.MIN_VALUE else 0)
                }
                val n = amt and 31
                if (n == 0) { shC = v < 0; return v }
                shC = ((v ushr (n - 1)) and 1) != 0
                return Integer.rotateRight(v, n)
            }
        }
    }

    private fun ldrWord(addr: Int) = Integer.rotateRight(bus.read32(addr), (addr and 3) shl 3)
    private fun ldrHalf(addr: Int): Int {
        val v = bus.read16(addr)
        return if ((addr and 1) != 0) Integer.rotateRight(v, 8) else v
    }
    private fun ldrSignedHalf(addr: Int): Int =
        if ((addr and 1) != 0) bus.read8(addr).toByte().toInt() else bus.read16(addr).toShort().toInt()

    // ---------------------------------------------------------------- ARM

    private fun execArm(op: Int) {
        if (!condPass(op ushr 28)) return
        when {
            (op and 0x0FFFFFF0) == 0x012FFF10 -> bx(op and 15)
            (op and 0x0FC000F0) == 0x00000090 -> armMul(op)
            (op and 0x0F8000F0) == 0x00800090 -> armMulLong(op)
            (op and 0x0FB00FF0) == 0x01000090 -> armSwp(op)
            (op and 0x0E000090) == 0x00000090 && (op and 0x60) != 0 -> armHalfword(op)
            (op and 0x0FBF0FFF) == 0x010F0000 -> { // MRS
                r[(op ushr 12) and 15] = if (bit(op, 22)) spsr[mode] else cpsr
            }
            (op and 0x0DB0F000) == 0x0120F000 -> armMsr(op)
            else -> when ((op ushr 25) and 7) {
                0, 1 -> armDataProc(op)
                2, 3 -> armSingle(op)
                4 -> armBlock(op)
                5 -> {
                    val off = (op shl 8) shr 6
                    if (bit(op, 24)) r[14] = r[15]
                    r[15] = r[15] + 4 + off
                }
                7 -> if (bit(op, 24)) enterException(SVC, 0x08, r[15]) else undefined()
                else -> undefined()
            }
        }
    }

    private fun bx(rm: Int) {
        val v = reg(rm)
        thumb = (v and 1) != 0
        r[15] = if (thumb) v and 1.inv() else v and 3.inv()
    }

    private fun armDataProc(op: Int) {
        val opc = (op ushr 21) and 0xF
        val s = bit(op, 20)
        val rn = (op ushr 16) and 15
        val rd = (op ushr 12) and 15
        var a = reg(rn)
        val op2: Int
        if (bit(op, 25)) {
            val rot = ((op ushr 8) and 0xF) * 2
            op2 = Integer.rotateRight(op and 0xFF, rot)
            shC = if (rot == 0) cF else op2 < 0
        } else {
            val rm = op and 15
            val type = (op ushr 5) and 3
            var v = reg(rm)
            if (bit(op, 4)) { // shift by register: PC reads one more word ahead
                if (rm == 15) v += 4
                if (rn == 15) a += 4
                op2 = shift(type, v, r[(op ushr 8) and 15] and 0xFF, false)
            } else {
                op2 = shift(type, v, (op ushr 7) and 31, true)
            }
        }
        val setf = s && rd != 15
        var res = 0
        var write = true
        when (opc) {
            0 -> { res = a and op2; logic(res, setf) }
            1 -> { res = a xor op2; logic(res, setf) }
            2 -> res = add(a, op2.inv(), 1, setf)
            3 -> res = add(op2, a.inv(), 1, setf)
            4 -> res = add(a, op2, 0, setf)
            5 -> res = add(a, op2, carry(), setf)
            6 -> res = add(a, op2.inv(), carry(), setf)
            7 -> res = add(op2, a.inv(), carry(), setf)
            8 -> { logic(a and op2, true); write = false }
            9 -> { logic(a xor op2, true); write = false }
            10 -> { add(a, op2.inv(), 1, true); write = false }
            11 -> { add(a, op2, 0, true); write = false }
            12 -> { res = a or op2; logic(res, setf) }
            13 -> { res = op2; logic(res, setf) }
            14 -> { res = a and op2.inv(); logic(res, setf) }
            else -> { res = op2.inv(); logic(res, setf) }
        }
        if (!write) return
        if (rd == 15) {
            if (s && mode != USR && mode != SYS) restoreCpsr(spsr[mode])
            r[15] = if (thumb) res and 1.inv() else res and 3.inv()
        } else {
            r[rd] = res
        }
    }

    private fun armMul(op: Int) {
        val rd = (op ushr 16) and 15; val rn = (op ushr 12) and 15
        val rs = (op ushr 8) and 15; val rm = op and 15
        var res = r[rm] * r[rs]
        if (bit(op, 21)) res += r[rn]
        r[rd] = res
        if (bit(op, 20)) setNZ(res)
    }

    private fun armMulLong(op: Int) {
        val rdHi = (op ushr 16) and 15; val rdLo = (op ushr 12) and 15
        val rs = (op ushr 8) and 15; val rm = op and 15
        val m = 0xFFFFFFFFL
        val a = r[rm].toLong(); val b = r[rs].toLong()
        var res = if (bit(op, 22)) a * b else (a and m) * (b and m)
        if (bit(op, 21)) res += (r[rdHi].toLong() shl 32) or (r[rdLo].toLong() and m)
        r[rdLo] = res.toInt()
        r[rdHi] = (res ushr 32).toInt()
        if (bit(op, 20)) { nF = res < 0; zF = res == 0L }
    }

    private fun armSwp(op: Int) {
        val rn = (op ushr 16) and 15; val rd = (op ushr 12) and 15; val rm = op and 15
        val addr = r[rn]
        if (bit(op, 22)) {
            val t = bus.read8(addr); bus.write8(addr, r[rm]); r[rd] = t
        } else {
            val t = ldrWord(addr); bus.write32(addr, r[rm]); r[rd] = t
        }
    }

    private fun armMsr(op: Int) {
        val value = if (bit(op, 25)) Integer.rotateRight(op and 0xFF, ((op ushr 8) and 15) * 2) else reg(op and 15)
        val m = (op ushr 16) and 0xF
        if (bit(op, 22)) {
            if (mode == USR || mode == SYS) return
            var fm = 0
            if ((m and 1) != 0) fm = fm or 0x000000FF
            if ((m and 2) != 0) fm = fm or 0x0000FF00
            if ((m and 4) != 0) fm = fm or 0x00FF0000
            if ((m and 8) != 0) fm = fm or 0xFF000000.toInt()
            spsr[mode] = (spsr[mode] and fm.inv()) or (value and fm)
        } else {
            setCpsr(value, m)
        }
    }

    private fun armSingle(op: Int) {
        val regOff = bit(op, 25); val pre = bit(op, 24); val up = bit(op, 23)
        val byte = bit(op, 22); val wb = bit(op, 21); val load = bit(op, 20)
        val rn = (op ushr 16) and 15; val rd = (op ushr 12) and 15
        val offset = if (!regOff) op and 0xFFF
        else shift((op ushr 5) and 3, reg(op and 15), (op ushr 7) and 31, true)
        val base = reg(rn)
        val moved = if (up) base + offset else base - offset
        val ea = if (pre) moved else base
        if (load) {
            val v = if (byte) bus.read8(ea) else ldrWord(ea)
            if (!pre || wb) r[rn] = moved
            if (rd == 15) r[15] = v and 3.inv() else r[rd] = v
        } else {
            val v = if (rd == 15) r[15] + 8 else r[rd]
            if (byte) bus.write8(ea, v and 0xFF) else bus.write32(ea, v)
            if (!pre || wb) r[rn] = moved
        }
    }

    private fun armHalfword(op: Int) {
        val pre = bit(op, 24); val up = bit(op, 23); val immOff = bit(op, 22)
        val wb = bit(op, 21); val load = bit(op, 20)
        val sgn = bit(op, 6); val half = bit(op, 5)
        val rn = (op ushr 16) and 15; val rd = (op ushr 12) and 15
        val offset = if (immOff) ((op ushr 4) and 0xF0) or (op and 0xF) else reg(op and 15)
        val base = reg(rn)
        val moved = if (up) base + offset else base - offset
        val ea = if (pre) moved else base
        if (load) {
            val v = when {
                !sgn -> ldrHalf(ea)
                !half -> bus.read8(ea).toByte().toInt()
                else -> ldrSignedHalf(ea)
            }
            if (!pre || wb) r[rn] = moved
            if (rd == 15) r[15] = v and 3.inv() else r[rd] = v
        } else {
            bus.write16(ea, if (rd == 15) r[15] + 8 else r[rd])
            if (!pre || wb) r[rn] = moved
        }
    }

    private fun armBlock(op: Int) {
        val pre = bit(op, 24); val up = bit(op, 23); val sBit = bit(op, 22)
        val wb = bit(op, 21); val load = bit(op, 20)
        val rn = (op ushr 16) and 15
        val list = op and 0xFFFF
        val n = Integer.bitCount(list)
        val base = r[rn]
        val newBase = if (up) base + 4 * n else base - 4 * n
        var addr = if (up) (if (pre) base + 4 else base) else (if (pre) base - 4 * n else base - 4 * n + 4)
        if (load) {
            if (wb) r[rn] = newBase
            for (i in 0..15) {
                if (!bit(list, i)) continue
                val v = bus.read32(addr)
                addr += 4
                if (i == 15) {
                    if (sBit && mode != USR && mode != SYS) restoreCpsr(spsr[mode])
                    r[15] = if (thumb) v and 1.inv() else v and 3.inv()
                } else {
                    r[i] = v
                }
            }
        } else {
            for (i in 0..15) {
                if (!bit(list, i)) continue
                bus.write32(addr, if (i == 15) r[15] + 8 else r[i])
                addr += 4
            }
            if (wb) r[rn] = newBase
        }
    }

    // ---------------------------------------------------------------- Thumb

    private fun execThumb(op: Int) {
        when (op ushr 13) {
            0 -> {
                val rd = op and 7; val rs = (op ushr 3) and 7
                if (((op ushr 11) and 3) == 3) { // ADD/SUB reg or imm3
                    val n = (op ushr 6) and 7
                    val v = if (bit(op, 10)) n else r[n]
                    r[rd] = if (bit(op, 9)) add(r[rs], v.inv(), 1, true) else add(r[rs], v, 0, true)
                } else {                         // LSL/LSR/ASR imm5
                    val res = shift((op ushr 11) and 3, r[rs], (op ushr 6) and 31, true)
                    r[rd] = res; setNZ(res); cF = shC
                }
            }
            1 -> {
                val rd = (op ushr 8) and 7; val imm = op and 0xFF
                when ((op ushr 11) and 3) {
                    0 -> { r[rd] = imm; setNZ(imm) }
                    1 -> { add(r[rd], imm.inv(), 1, true) }
                    2 -> { r[rd] = add(r[rd], imm, 0, true) }
                    else -> { r[rd] = add(r[rd], imm.inv(), 1, true) }
                }
            }
            2 -> {
                val top = op ushr 10
                when {
                    top == 0x10 -> thumbAlu(op)
                    top == 0x11 -> thumbHiReg(op)
                    (op ushr 11) == 9 ->
                        r[(op ushr 8) and 7] = bus.read32(((r[15] + 2) and 3.inv()) + (op and 0xFF) * 4)
                    else -> thumbLoadStoreReg(op)
                }
            }
            3 -> {
                val rd = op and 7; val rb = (op ushr 3) and 7; val off = (op ushr 6) and 31
                val load = bit(op, 11)
                if (bit(op, 12)) {
                    val addr = r[rb] + off
                    if (load) { r[rd] = bus.read8(addr) } else { bus.write8(addr, r[rd]) }
                } else {
                    val addr = r[rb] + off * 4
                    if (load) { r[rd] = ldrWord(addr) } else { bus.write32(addr, r[rd]) }
                }
            }
            4 -> {
                val load = bit(op, 11)
                if (!bit(op, 12)) {
                    val rd = op and 7; val rb = (op ushr 3) and 7
                    val addr = r[rb] + ((op ushr 6) and 31) * 2
                    if (load) { r[rd] = ldrHalf(addr) } else { bus.write16(addr, r[rd]) }
                } else {
                    val rd = (op ushr 8) and 7
                    val addr = r[13] + (op and 0xFF) * 4
                    if (load) { r[rd] = ldrWord(addr) } else { bus.write32(addr, r[rd]) }
                }
            }
            5 -> {
                if (!bit(op, 12)) {
                    val rd = (op ushr 8) and 7
                    val base = if (bit(op, 11)) r[13] else ((r[15] + 2) and 3.inv())
                    r[rd] = base + (op and 0xFF) * 4
                } else if ((op and 0x0F00) == 0) {
                    val imm = (op and 0x7F) * 4
                    r[13] = if (bit(op, 7)) r[13] - imm else r[13] + imm
                } else if ((op and 0x0600) == 0x0400) {
                    thumbPushPop(op)
                } else {
                    undefined()
                }
            }
            6 -> {
                if (!bit(op, 12)) {
                    thumbBlock(op)
                } else {
                    val c = (op ushr 8) and 0xF
                    if (c == 0xF) {
                        enterException(SVC, 0x08, r[15])
                    } else if (c == 0xE) {
                        undefined()
                    } else if (condPass(c)) {
                        r[15] = r[15] + 2 + (op and 0xFF).toByte().toInt() * 2
                    }
                }
            }
            else -> {
                when (op ushr 11) {
                    0x1C -> r[15] = r[15] + 2 + (((op and 0x7FF) shl 21) shr 20)
                    0x1E -> r[14] = r[15] + 2 + (((op and 0x7FF) shl 21) shr 9)
                    0x1F -> {
                        val target = r[14] + ((op and 0x7FF) shl 1)
                        r[14] = r[15] or 1
                        r[15] = target
                    }
                    else -> undefined()
                }
            }
        }
    }

    private fun thumbAlu(op: Int) {
        val rd = op and 7; val rs = (op ushr 3) and 7
        val a = r[rd]; val b = r[rs]
        val opc = (op ushr 6) and 0xF
        when (opc) {
            0 -> { r[rd] = a and b; setNZ(r[rd]) }
            1 -> { r[rd] = a xor b; setNZ(r[rd]) }
            2, 3, 4, 7 -> {
                val type = when (opc) { 2 -> 0; 3 -> 1; 4 -> 2; else -> 3 }
                val res = shift(type, a, b and 0xFF, false)
                r[rd] = res; setNZ(res); cF = shC
            }
            5 -> r[rd] = add(a, b, carry(), true)
            6 -> r[rd] = add(a, b.inv(), carry(), true)
            8 -> setNZ(a and b)
            9 -> r[rd] = add(0, b.inv(), 1, true)
            10 -> { add(a, b.inv(), 1, true) }
            11 -> { add(a, b, 0, true) }
            12 -> { r[rd] = a or b; setNZ(r[rd]) }
            13 -> { r[rd] = a * b; setNZ(r[rd]) }
            14 -> { r[rd] = a and b.inv(); setNZ(r[rd]) }
            else -> { r[rd] = b.inv(); setNZ(r[rd]) }
        }
    }

    private fun thumbHiReg(op: Int) {
        val opc = (op ushr 8) and 3
        val rs = (op ushr 3) and 15
        val rd = (op and 7) or ((op ushr 4) and 8)
        val vs = reg(rs)
        when (opc) {
            0 -> {
                val v = reg(rd) + vs
                if (rd == 15) { r[15] = v and 1.inv() } else { r[rd] = v }
            }
            1 -> { add(reg(rd), vs.inv(), 1, true) }
            2 -> { if (rd == 15) { r[15] = vs and 1.inv() } else { r[rd] = vs } }
            else -> {
                thumb = (vs and 1) != 0
                r[15] = if (thumb) vs and 1.inv() else vs and 3.inv()
            }
        }
    }

    private fun thumbLoadStoreReg(op: Int) {
        val rd = op and 7; val rb = (op ushr 3) and 7; val ro = (op ushr 6) and 7
        val addr = r[rb] + r[ro]
        if (!bit(op, 9)) {
            val load = bit(op, 11); val byte = bit(op, 10)
            if (load) {
                r[rd] = if (byte) bus.read8(addr) else ldrWord(addr)
            } else if (byte) {
                bus.write8(addr, r[rd])
            } else {
                bus.write32(addr, r[rd])
            }
        } else {
            val h = bit(op, 11); val s = bit(op, 10)
            when {
                !s && !h -> bus.write16(addr, r[rd])
                !s && h -> r[rd] = ldrHalf(addr)
                s && !h -> r[rd] = bus.read8(addr).toByte().toInt()
                else -> r[rd] = ldrSignedHalf(addr)
            }
        }
    }

    private fun thumbPushPop(op: Int) {
        val list = op and 0xFF
        val extra = bit(op, 8)
        if (!bit(op, 11)) {
            val n = Integer.bitCount(list) + (if (extra) 1 else 0)
            r[13] -= n * 4
            var addr = r[13]
            for (i in 0..7) if (bit(list, i)) { bus.write32(addr, r[i]); addr += 4 }
            if (extra) bus.write32(addr, r[14])
        } else {
            var addr = r[13]
            for (i in 0..7) if (bit(list, i)) { r[i] = bus.read32(addr); addr += 4 }
            if (extra) { r[15] = bus.read32(addr) and 1.inv(); addr += 4 }
            r[13] = addr
        }
    }

    private fun thumbBlock(op: Int) {
        val rb = (op ushr 8) and 7
        val list = op and 0xFF
        var addr = r[rb]
        val newBase = addr + 4 * Integer.bitCount(list)
        if (bit(op, 11)) {
            for (i in 0..7) if (bit(list, i)) { r[i] = bus.read32(addr); addr += 4 }
            if (!bit(list, rb)) r[rb] = newBase
        } else {
            for (i in 0..7) if (bit(list, i)) { bus.write32(addr, r[i]); addr += 4 }
            r[rb] = newBase
        }
    }
}
