/*
 * Copyright (C) 2026 peter.
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 2.1 of the License, or (at your option) any later version.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this library; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston,
 * MA 02110-1301  USA
 */
package org.jemu.micro.m6809;

import org.jemu.micro.CPU;

/**
 * The Motorola MC6809 (1978), written from the Motorola datasheet and
 * programming manual.
 * <p>
 * All documented instructions and addressing modes, the interrupts NMI (edge,
 * armed by the first load of S), FIRQ and IRQ (level), SWI/SWI2/SWI3, CWAI and
 * SYNC. Every clock cycle is one call to the {@link M6809Bus} (read, write or
 * idle), so the cycle counts are those of the datasheet and a machine can keep
 * its chips in step cycle by cycle.
 * <p>
 * Undocumented behaviour as found on real chips: the "holes" in the opcode map
 * ($01 = NEG, $02 = NEG or COM depending on C, $05 = LSR, $0B = DEC with C,
 * $4E/$5E = CLR without touching C, $18, $1B = NOP, $38 = ANDCC, $3E = reset
 * trap, $87/$C7, $8F/$CF = store immediate, $14/$15/$CD = halt), page 2/3
 * opcodes that do not exist run as their page 1 counterpart, TFR/EXG between
 * registers of different size, undefined indexed post bytes. Undefined flags:
 * H is left alone by subtraction, negation and shifts; V after DAA and SEX as
 * measured on real chips.
 */
public class M6809 implements CPU {

    public static final int CC_C = 0x01;
    public static final int CC_V = 0x02;
    public static final int CC_Z = 0x04;
    public static final int CC_N = 0x08;
    public static final int CC_I = 0x10;
    public static final int CC_H = 0x20;
    public static final int CC_F = 0x40;
    public static final int CC_E = 0x80;

    public static final int VEC_SWI3 = 0xFFF2;
    public static final int VEC_SWI2 = 0xFFF4;
    public static final int VEC_FIRQ = 0xFFF6;
    public static final int VEC_IRQ = 0xFFF8;
    public static final int VEC_SWI = 0xFFFA;
    public static final int VEC_NMI = 0xFFFC;
    public static final int VEC_RESET = 0xFFFE;

    private M6809Bus bus;

    private int a, b, dp, cc, x, y, u, s, pc;

    private boolean nmiArmed;
    private boolean nmiPending;
    private boolean irqLine;
    private boolean firqLine;
    /** After CWAI: the state is stacked, waiting for an interrupt. */
    private boolean cwai;
    /** After SYNC: waiting for any interrupt line. */
    private boolean sync;
    /** After $14/$15/$CD: the CPU is stuck until RESET. */
    private boolean hcf;

    private long cycles;
    private int instructionPc;
    private boolean lastUndocumented;

    public M6809(M6809Bus bus) {
        this.bus = bus;
        cc = CC_I | CC_F;
    }

    public M6809Bus getBus() {
        return bus;
    }

    public void setBus(M6809Bus bus) {
        this.bus = bus;
    }

    // ------------------------------------------------------------------
    // bus cycles

    private int rd(int addr) {
        cycles++;
        return bus.read(addr & 0xFFFF) & 0xFF;
    }

    private int rd16(int addr) {
        int hi = rd(addr);
        return (hi << 8) | rd(addr + 1);
    }

    private void wr(int addr, int v) {
        cycles++;
        bus.write(addr & 0xFFFF, v & 0xFF);
    }

    private void wr16(int addr, int v) {
        wr(addr, v >> 8);
        wr(addr + 1, v);
    }

    private void idle() {
        cycles++;
        bus.idle();
    }

    private void idle(int n) {
        for (int i = 0; i < n; i++) {
            idle();
        }
    }

    private int fetch() {
        int v = rd(pc);
        pc = (pc + 1) & 0xFFFF;
        return v;
    }

    private int fetch16() {
        int hi = fetch();
        return (hi << 8) | fetch();
    }

    private void pushS(int v) {
        s = (s - 1) & 0xFFFF;
        wr(s, v);
    }

    private void pushS16(int v) {
        pushS(v);
        pushS(v >> 8);
    }

    private int pullS() {
        int v = rd(s);
        s = (s + 1) & 0xFFFF;
        return v;
    }

    private int pullS16() {
        int hi = pullS();
        return (hi << 8) | pullS();
    }

    // ------------------------------------------------------------------
    // reset and interrupts

    /** RESET: DP = 0, I and F set, NMI disarmed, PC from $FFFE. */
    public void reset() {
        dp = 0;
        cc |= CC_I | CC_F;
        nmiArmed = false;
        nmiPending = false;
        cwai = false;
        sync = false;
        hcf = false;
        idle(5);
        pc = rd16(VEC_RESET);
        idle();
    }

    /** NMI input (falling edge): call once per edge. */
    public void nmi() {
        nmiPending = true;
    }

    /** IRQ input (level, true = active). */
    public void setIrqLine(boolean active) {
        irqLine = active;
    }

    /** FIRQ input (level, true = active). */
    public void setFirqLine(boolean active) {
        firqLine = active;
    }

    public boolean isIrqLine() {
        return irqLine;
    }

    public boolean isFirqLine() {
        return firqLine;
    }

    private void pushEntire() {
        pushS16(pc);
        pushS16(u);
        pushS16(y);
        pushS16(x);
        pushS(dp);
        pushS(b);
        pushS(a);
        pushS(cc);
    }

    private void vector(int vec) {
        idle();
        pc = rd16(vec);
        idle();
    }

    /** Accepts a pending interrupt if there is one; returns true if so. */
    private boolean interrupt() {
        if (nmiPending && nmiArmed) {
            nmiPending = false;
            if (!cwai) {
                idle(3);
                cc |= CC_E;
                pushEntire();
            }
            cwai = false;
            cc |= CC_I | CC_F;
            vector(VEC_NMI);
            return true;
        }
        if (firqLine && (cc & CC_F) == 0) {
            if (!cwai) {
                idle(3);
                cc &= ~CC_E;
                pushS16(pc);
                pushS(cc);
            }
            cwai = false;
            cc |= CC_I | CC_F;
            vector(VEC_FIRQ);
            return true;
        }
        if (irqLine && (cc & CC_I) == 0) {
            if (!cwai) {
                idle(3);
                cc |= CC_E;
                pushEntire();
            }
            cwai = false;
            cc |= CC_I;
            vector(VEC_IRQ);
            return true;
        }
        return false;
    }

    /**
     * Executes one instruction, or accepts an interrupt, or waits one cycle
     * (SYNC, CWAI, halted).
     *
     * @return the cycles used
     */
    @Override
    public int runNextOpCode() {
        long start = cycles;
        lastUndocumented = false;
        if (hcf) {
            idle();
            return 1;
        }
        if (sync) {
            if (nmiPending || (firqLine) || (irqLine)) {
                sync = false;
                idle(2);
                if (!interrupt()) {
                    return (int) (cycles - start);
                }
            } else {
                idle();
            }
            return (int) (cycles - start);
        }
        if (interrupt()) {
            return (int) (cycles - start);
        }
        if (cwai) {
            idle();
            return 1;
        }
        instructionPc = pc;
        int op = bus.fetchOpcode(pc) & 0xFF;
        cycles++;
        pc = (pc + 1) & 0xFFFF;
        if (op == 0x10 || op == 0x11) {
            int page = op;
            op = fetch();
            while (op == 0x10 || op == 0x11) {
                op = fetch();
                lastUndocumented = true;
            }
            if (page == 0x10) {
                page2(op);
            } else {
                page3(op);
            }
        } else {
            page1(op);
        }
        return (int) (cycles - start);
    }

    /** Runs at least the given number of cycles; returns the cycles actually run. */
    public long run(long minCycles) {
        long done = 0;
        while (done < minCycles) {
            done += runNextOpCode();
        }
        return done;
    }

    // ------------------------------------------------------------------
    // addressing

    /** Direct: DP:nn. */
    private int eaDirect() {
        int ea = (dp << 8) | fetch();
        idle();
        return ea;
    }

    /** Extended: nnnn. */
    private int eaExtended() {
        int ea = fetch16();
        idle();
        return ea;
    }

    private int getIndexReg(int r) {
        switch (r) {
            case 0: return x;
            case 1: return y;
            case 2: return u;
            default: return s;
        }
    }

    private void setIndexReg(int r, int v) {
        v &= 0xFFFF;
        switch (r) {
            case 0: x = v; break;
            case 1: y = v; break;
            case 2: u = v; break;
            default: s = v; break;
        }
    }

    /** Indexed: reads the post byte and everything after it, returns the address. */
    private int eaIndexed() {
        int pb = fetch();
        int r = (pb >> 5) & 3;
        int reg = getIndexReg(r);
        if ((pb & 0x80) == 0) {
            // 5-bit offset
            int off = pb & 0x1F;
            if (off >= 0x10) {
                off -= 0x20;
            }
            idle(2);
            return (reg + off) & 0xFFFF;
        }
        boolean indirect = (pb & 0x10) != 0;
        int ea;
        switch (pb & 0x0F) {
            case 0x0:      // ,R+
                ea = reg;
                setIndexReg(r, reg + 1);
                idle(3);
                if (indirect) {
                    lastUndocumented = true;
                }
                break;
            case 0x1:      // ,R++
                ea = reg;
                setIndexReg(r, reg + 2);
                idle(4);
                break;
            case 0x2:      // ,-R
                reg = (reg - 1) & 0xFFFF;
                setIndexReg(r, reg);
                ea = reg;
                idle(3);
                if (indirect) {
                    lastUndocumented = true;
                }
                break;
            case 0x3:      // ,--R
                reg = (reg - 2) & 0xFFFF;
                setIndexReg(r, reg);
                ea = reg;
                idle(4);
                break;
            case 0x4:      // ,R
                ea = reg;
                idle();
                break;
            case 0x5:      // B,R
                ea = reg + (byte) b;
                idle(2);
                break;
            case 0x6:      // A,R
                ea = reg + (byte) a;
                idle(2);
                break;
            case 0x7:      // undefined: like A,R
                ea = reg + (byte) a;
                idle(2);
                lastUndocumented = true;
                break;
            case 0x8: {    // n8,R
                int off = (byte) fetch();
                ea = reg + off;
                idle();
                break;
            }
            case 0x9: {    // n16,R
                int off = fetch16();
                ea = reg + off;
                idle(3);
                break;
            }
            case 0xA:      // undefined: PC | $FF
                ea = pc | 0xFF;
                idle(5);
                lastUndocumented = true;
                break;
            case 0xB:      // D,R
                ea = reg + getD();
                idle(5);
                break;
            case 0xC: {    // n8,PC
                int off = (byte) fetch();
                ea = pc + off;
                idle();
                break;
            }
            case 0xD: {    // n16,PC
                int off = fetch16();
                ea = pc + off;
                idle(4);
                break;
            }
            case 0xE:      // undefined: $FFFF
                ea = 0xFFFF;
                idle(6);
                lastUndocumented = true;
                break;
            default:       // $xF: [n16] (with bit 4); without it undefined: n16
                ea = fetch16();
                idle();
                if (!indirect || (pb & 0x60) != 0) {
                    lastUndocumented = true;
                }
                break;
        }
        ea &= 0xFFFF;
        if (indirect) {
            ea = rd16(ea);
            idle();
        }
        return ea;
    }

    /** Address for the memory form of an instruction (bits 4-5: imm, dir, idx, ext). */
    private int ea(int op, int immBytes) {
        switch ((op >> 4) & 3) {
            case 0: {
                int ea = pc;
                pc = (pc + immBytes) & 0xFFFF;
                return ea;
            }
            case 1:
                return eaDirect();
            case 2:
                return eaIndexed();
            default:
                return eaExtended();
        }
    }

    /** Address for the read-modify-write rows 0, 6 and 7. */
    private int eaRmw(int op) {
        switch (op >> 4) {
            case 0x0: case 0x1:
                return eaDirect();
            case 0x6:
                return eaIndexed();
            default:
                return eaExtended();
        }
    }

    // ------------------------------------------------------------------
    // flags and ALU

    private void nz8(int v) {
        cc &= ~(CC_N | CC_Z);
        if ((v & 0xFF) == 0) {
            cc |= CC_Z;
        }
        if ((v & 0x80) != 0) {
            cc |= CC_N;
        }
    }

    private void nz16(int v) {
        cc &= ~(CC_N | CC_Z);
        if ((v & 0xFFFF) == 0) {
            cc |= CC_Z;
        }
        if ((v & 0x8000) != 0) {
            cc |= CC_N;
        }
    }

    private void setFlag(int flag, boolean on) {
        if (on) {
            cc |= flag;
        } else {
            cc &= ~flag;
        }
    }

    private int carry() {
        return cc & CC_C;
    }

    private int add8(int v, int m, int cin) {
        int r = v + m + cin;
        setFlag(CC_C, (r & 0x100) != 0);
        setFlag(CC_V, ((v ^ r) & (m ^ r) & 0x80) != 0);
        setFlag(CC_H, ((v ^ m ^ r) & 0x10) != 0);
        nz8(r);
        return r & 0xFF;
    }

    private int sub8(int v, int m, int cin) {
        int r = v - m - cin;
        setFlag(CC_C, (r & 0x100) != 0);
        setFlag(CC_V, ((v ^ m) & (v ^ r) & 0x80) != 0);
        nz8(r);
        return r & 0xFF;
    }

    private int add16(int v, int m) {
        int r = v + m;
        setFlag(CC_C, (r & 0x10000) != 0);
        setFlag(CC_V, ((v ^ r) & (m ^ r) & 0x8000) != 0);
        nz16(r);
        return r & 0xFFFF;
    }

    private int sub16(int v, int m) {
        int r = v - m;
        setFlag(CC_C, (r & 0x10000) != 0);
        setFlag(CC_V, ((v ^ m) & (v ^ r) & 0x8000) != 0);
        nz16(r);
        return r & 0xFFFF;
    }

    private int logic8(int r) {
        nz8(r);
        cc &= ~CC_V;
        return r & 0xFF;
    }

    private int neg(int v) {
        int r = (-v) & 0xFF;
        setFlag(CC_V, v == 0x80);
        setFlag(CC_C, v != 0);
        nz8(r);
        return r;
    }

    private int com(int v) {
        int r = ~v & 0xFF;
        nz8(r);
        cc = (cc & ~CC_V) | CC_C;
        return r;
    }

    private int lsr(int v) {
        setFlag(CC_C, (v & 1) != 0);
        int r = v >> 1;
        nz8(r);
        return r;
    }

    private int ror(int v) {
        int r = (v >> 1) | (carry() << 7);
        setFlag(CC_C, (v & 1) != 0);
        nz8(r);
        return r;
    }

    private int asr(int v) {
        setFlag(CC_C, (v & 1) != 0);
        int r = (v & 0x80) | (v >> 1);
        nz8(r);
        return r;
    }

    private int asl(int v) {
        int r = (v << 1) & 0xFF;
        setFlag(CC_C, (v & 0x80) != 0);
        setFlag(CC_V, ((v ^ (v << 1)) & 0x80) != 0);
        nz8(r);
        return r;
    }

    private int rol(int v) {
        int r = ((v << 1) | carry()) & 0xFF;
        setFlag(CC_C, (v & 0x80) != 0);
        setFlag(CC_V, ((v ^ (v << 1)) & 0x80) != 0);
        nz8(r);
        return r;
    }

    private int dec(int v) {
        int r = (v - 1) & 0xFF;
        setFlag(CC_V, v == 0x80);
        nz8(r);
        return r;
    }

    private int inc(int v) {
        int r = (v + 1) & 0xFF;
        setFlag(CC_V, v == 0x7F);
        nz8(r);
        return r;
    }

    private void tst(int v) {
        nz8(v);
        cc &= ~CC_V;
    }

    private int clr() {
        cc = (cc & ~(CC_N | CC_V | CC_C)) | CC_Z;
        return 0;
    }

    /** The read-modify-write operations of rows 0, 4, 5, 6, 7 (low nibble). */
    private int unary(int lo, int v) {
        switch (lo) {
            case 0x0: case 0x1:
                if (lo == 1) {
                    lastUndocumented = true;
                }
                return neg(v);
            case 0x2:
                lastUndocumented = true;
                return (cc & CC_C) == 0 ? neg(v) : com(v);
            case 0x3: return com(v);
            case 0x4: case 0x5:
                if (lo == 5) {
                    lastUndocumented = true;
                }
                return lsr(v);
            case 0x6: return ror(v);
            case 0x7: return asr(v);
            case 0x8: return asl(v);
            case 0x9: return rol(v);
            case 0xA: return dec(v);
            case 0xB:
                lastUndocumented = true;
                setFlag(CC_C, v != 0);
                return dec(v);
            case 0xC: return inc(v);
            case 0xD: tst(v); return v;
            default: return clr();
        }
    }

    private boolean condition(int c) {
        boolean n = (cc & CC_N) != 0;
        boolean z = (cc & CC_Z) != 0;
        boolean v = (cc & CC_V) != 0;
        boolean cf = (cc & CC_C) != 0;
        switch (c & 0x0F) {
            case 0x0: return true;          // BRA
            case 0x1: return false;         // BRN
            case 0x2: return !(cf || z);    // BHI
            case 0x3: return cf || z;       // BLS
            case 0x4: return !cf;           // BCC/BHS
            case 0x5: return cf;            // BCS/BLO
            case 0x6: return !z;            // BNE
            case 0x7: return z;             // BEQ
            case 0x8: return !v;            // BVC
            case 0x9: return v;             // BVS
            case 0xA: return !n;            // BPL
            case 0xB: return n;             // BMI
            case 0xC: return n == v;        // BGE
            case 0xD: return n != v;        // BLT
            case 0xE: return !z && n == v;  // BGT
            default:  return z || n != v;   // BLE
        }
    }

    // ------------------------------------------------------------------
    // TFR / EXG

    private static boolean isWide(int code) {
        return code < 8;
    }

    private static boolean isDefined(int code) {
        return code <= 5 || (code >= 8 && code <= 11);
    }

    /** Raw value of a register by its TFR/EXG code; undefined = $FFFF. */
    private int regValue(int code) {
        switch (code) {
            case 0: return getD();
            case 1: return x;
            case 2: return y;
            case 3: return u;
            case 4: return s;
            case 5: return pc;
            case 8: return a;
            case 9: return b;
            case 10: return cc;
            case 11: return dp;
            default: return 0xFFFF;
        }
    }

    private void regStore(int code, int v) {
        switch (code) {
            case 0: setD(v); break;
            case 1: x = v & 0xFFFF; break;
            case 2: y = v & 0xFFFF; break;
            case 3: u = v & 0xFFFF; break;
            case 4: s = v & 0xFFFF; nmiArmed = true; break;
            case 5: pc = v & 0xFFFF; break;
            case 8: a = v & 0xFF; break;
            case 9: b = v & 0xFF; break;
            case 10: cc = v & 0xFF; break;
            case 11: dp = v & 0xFF; break;
            default: break;
        }
    }

    /** The value register src gives to register dst in a transfer. */
    private int transferValue(int src, int dst) {
        int v = regValue(src);
        if (!isDefined(src)) {
            return isWide(dst) ? 0xFFFF : 0xFF;
        }
        if (isWide(dst) && !isWide(src)) {
            if (src == 10 || src == 11) {
                return (v << 8) | v;
            }
            return 0xFF00 | v;
        }
        return v;
    }

    private void tfr(int pb) {
        int src = pb >> 4;
        int dst = pb & 0x0F;
        if (isWide(src) != isWide(dst) || !isDefined(src) || !isDefined(dst)) {
            lastUndocumented = true;
        }
        if (isDefined(dst)) {
            regStore(dst, transferValue(src, dst));
        }
    }

    private void exg(int pb) {
        int r1 = pb >> 4;
        int r2 = pb & 0x0F;
        if (isWide(r1) != isWide(r2) || !isDefined(r1) || !isDefined(r2)) {
            lastUndocumented = true;
        }
        int tmp = regValue(r2);
        boolean tmpDefined = isDefined(r2);
        if (isDefined(r2)) {
            regStore(r2, transferValue(r1, r2));
        }
        if (isDefined(r1)) {
            int v;
            if (!tmpDefined) {
                v = isWide(r1) ? 0xFFFF : 0xFF;
            } else if (isWide(r1) && !isWide(r2)) {
                v = 0xFF00 | tmp;
            } else {
                v = tmp;
            }
            regStore(r1, v);
        }
    }

    // ------------------------------------------------------------------
    // PSH / PUL

    private void psh(int pb, boolean onS) {
        int sp = onS ? s : u;
        int other = onS ? u : s;
        if ((pb & 0x80) != 0) {
            sp = push16(sp, pc);
        }
        if ((pb & 0x40) != 0) {
            sp = push16(sp, other);
        }
        if ((pb & 0x20) != 0) {
            sp = push16(sp, y);
        }
        if ((pb & 0x10) != 0) {
            sp = push16(sp, x);
        }
        if ((pb & 0x08) != 0) {
            sp = push8(sp, dp);
        }
        if ((pb & 0x04) != 0) {
            sp = push8(sp, b);
        }
        if ((pb & 0x02) != 0) {
            sp = push8(sp, a);
        }
        if ((pb & 0x01) != 0) {
            sp = push8(sp, cc);
        }
        if (onS) {
            s = sp;
        } else {
            u = sp;
        }
    }

    private int push8(int sp, int v) {
        sp = (sp - 1) & 0xFFFF;
        wr(sp, v);
        return sp;
    }

    private int push16(int sp, int v) {
        sp = push8(sp, v);
        return push8(sp, v >> 8);
    }

    private void pul(int pb, boolean onS) {
        int sp = onS ? s : u;
        if ((pb & 0x01) != 0) {
            cc = rd(sp);
            sp = (sp + 1) & 0xFFFF;
        }
        if ((pb & 0x02) != 0) {
            a = rd(sp);
            sp = (sp + 1) & 0xFFFF;
        }
        if ((pb & 0x04) != 0) {
            b = rd(sp);
            sp = (sp + 1) & 0xFFFF;
        }
        if ((pb & 0x08) != 0) {
            dp = rd(sp);
            sp = (sp + 1) & 0xFFFF;
        }
        if ((pb & 0x10) != 0) {
            x = rd16(sp);
            sp = (sp + 2) & 0xFFFF;
        }
        if ((pb & 0x20) != 0) {
            y = rd16(sp);
            sp = (sp + 2) & 0xFFFF;
        }
        if ((pb & 0x40) != 0) {
            int v = rd16(sp);
            sp = (sp + 2) & 0xFFFF;
            if (onS) {
                u = v;
            } else {
                s = v;
                nmiArmed = true;
            }
        }
        if ((pb & 0x80) != 0) {
            pc = rd16(sp);
            sp = (sp + 2) & 0xFFFF;
        }
        if (onS) {
            s = sp;
        } else {
            u = sp;
        }
    }

    // ------------------------------------------------------------------
    // page 1

    private void page1(int op) {
        int hi = op >> 4;
        int lo = op & 0x0F;
        switch (hi) {
            case 0x0: case 0x6: case 0x7:
                memoryUnary(op);
                return;
            case 0x1:
                misc(op);
                return;
            case 0x2: {
                int off = (byte) fetch();
                idle();
                if (condition(lo)) {
                    pc = (pc + off) & 0xFFFF;
                }
                return;
            }
            case 0x3:
                row3(op);
                return;
            case 0x4:
                idle();
                if (lo == 0xE) {
                    lastUndocumented = true;
                    a = xclr();
                } else if (lo == 0xF) {
                    a = clr();
                } else {
                    a = unary(lo, a);
                }
                return;
            case 0x5:
                idle();
                if (lo == 0xE) {
                    lastUndocumented = true;
                    b = xclr();
                } else if (lo == 0xF) {
                    b = clr();
                } else {
                    b = unary(lo, b);
                }
                return;
            default:
                accumulatorOp(op);
        }
    }

    /** $4E/$5E: like CLR, but C stays. */
    private int xclr() {
        cc = (cc & ~(CC_N | CC_V)) | CC_Z;
        return 0;
    }

    private void memoryUnary(int op) {
        int lo = op & 0x0F;
        int ea = eaRmw(op);
        if (lo == 0xE) {             // JMP: the address cycles are all it takes
            pc = ea;
            return;
        }
        int v = rd(ea);
        idle();
        if (lo == 0xD) {             // TST
            tst(v);
            idle();
            return;
        }
        int r;
        if (lo == 0xF) {
            r = clr();
        } else {
            r = unary(lo, v);
        }
        wr(ea, r);
    }

    private void misc(int op) {
        switch (op) {
            case 0x12:              // NOP
                idle();
                break;
            case 0x13:              // SYNC
                idle();
                sync = true;
                break;
            case 0x14: case 0x15:   // halt and catch fire
                lastUndocumented = true;
                hcf = true;
                break;
            case 0x16: {            // LBRA
                int off = fetch16();
                idle(2);
                pc = (pc + off) & 0xFFFF;
                break;
            }
            case 0x17: {            // LBSR
                int off = fetch16();
                idle(4);
                pushS16(pc);
                pc = (pc + off) & 0xFFFF;
                break;
            }
            case 0x18: {            // undocumented: shifts CC left, masked by the next byte
                lastUndocumented = true;
                int m = rd(pc);
                idle();
                int c = cc;
                int r = 0;
                if ((m & 0x40) != 0 && (c & CC_F) != 0) r |= CC_E;
                if ((m & 0x20) != 0 && (c & CC_H) != 0) r |= CC_F;
                if ((m & 0x10) != 0 && (c & CC_I) != 0) r |= CC_H;
                if ((m & 0x08) != 0 && (c & CC_N) != 0) r |= CC_I;
                if ((m & 0x04) != 0 && (c & CC_Z) != 0) r |= CC_N;
                if ((m & 0x02) != 0 && (c & CC_V) != 0) r |= CC_Z;
                if (((m & 0x01) != 0 && (c & CC_C) != 0)
                        || ((m & 0x04) != 0 && (c & CC_Z) != 0)) r |= CC_V;
                cc = r;
                break;
            }
            case 0x19:              // DAA
                idle();
                daa();
                break;
            case 0x1A:              // ORCC
                cc |= fetch();
                idle();
                break;
            case 0x1B:              // undocumented NOP
                lastUndocumented = true;
                idle();
                break;
            case 0x1C:              // ANDCC
                cc &= fetch();
                idle();
                break;
            case 0x1D:              // SEX
                idle();
                a = (b & 0x80) != 0 ? 0xFF : 0;
                nz16(getD());
                break;
            case 0x1E: {            // EXG
                int pb = fetch();
                idle(6);
                exg(pb);
                break;
            }
            case 0x1F: {            // TFR
                int pb = fetch();
                idle(4);
                tfr(pb);
                break;
            }
            default:
                break;
        }
    }

    private void daa() {
        int lo = a & 0x0F;
        int hi = a >> 4;
        int corr = 0;
        if ((cc & CC_H) != 0 || lo > 9) {
            corr |= 0x06;
        }
        if ((cc & CC_C) != 0 || hi > 9 || (hi > 8 && lo > 9)) {
            corr |= 0x60;
        }
        int t = a + corr;
        if ((t & 0x100) != 0) {
            cc |= CC_C;
        }
        setFlag(CC_V, (((t >> 7) & 1) ^ (cc & CC_C)) != 0);
        a = t & 0xFF;
        nz8(a);
    }

    private void row3(int op) {
        switch (op) {
            case 0x30: {            // LEAX
                x = eaIndexed();
                idle();
                setFlag(CC_Z, x == 0);
                break;
            }
            case 0x31: {            // LEAY
                y = eaIndexed();
                idle();
                setFlag(CC_Z, y == 0);
                break;
            }
            case 0x32:              // LEAS
                s = eaIndexed();
                idle();
                nmiArmed = true;
                break;
            case 0x33:              // LEAU
                u = eaIndexed();
                idle();
                break;
            case 0x34: {            // PSHS
                int pb = fetch();
                idle(3);
                psh(pb, true);
                break;
            }
            case 0x35: {            // PULS
                int pb = fetch();
                idle(2);
                pul(pb, true);
                idle();
                break;
            }
            case 0x36: {            // PSHU
                int pb = fetch();
                idle(3);
                psh(pb, false);
                break;
            }
            case 0x37: {            // PULU
                int pb = fetch();
                idle(2);
                pul(pb, false);
                idle();
                break;
            }
            case 0x38:              // undocumented ANDCC (4 cycles)
                lastUndocumented = true;
                cc &= fetch();
                idle(2);
                break;
            case 0x39:              // RTS
                idle();
                pc = pullS16();
                idle();
                break;
            case 0x3A:              // ABX
                idle(2);
                x = (x + b) & 0xFFFF;
                break;
            case 0x3B:              // RTI
                idle();
                cc = pullS();
                if ((cc & CC_E) != 0) {
                    a = pullS();
                    b = pullS();
                    dp = pullS();
                    x = pullS16();
                    y = pullS16();
                    u = pullS16();
                }
                pc = pullS16();
                idle();
                break;
            case 0x3C: {            // CWAI
                cc &= fetch();
                idle(2);
                cc |= CC_E;
                pushEntire();
                cwai = true;
                break;
            }
            case 0x3D: {            // MUL
                idle(10);
                int r = a * b;
                setD(r);
                setFlag(CC_Z, r == 0);
                setFlag(CC_C, (r & 0x80) != 0);
                break;
            }
            case 0x3E:              // undocumented: like SWI, but RESET vector and no E
                lastUndocumented = true;
                idle(2);
                pushEntire();
                cc |= CC_I | CC_F;
                vector(VEC_RESET);
                break;
            case 0x3F:              // SWI
                swi(VEC_SWI, true);
                break;
            default:
                break;
        }
    }

    private void swi(int vec, boolean masks) {
        idle(2);
        cc |= CC_E;
        pushEntire();
        if (masks) {
            cc |= CC_I | CC_F;
        }
        vector(vec);
    }

    /** Columns 8..F: accumulator A (8-B) or B (C-F) with all addressing modes. */
    private void accumulatorOp(int op) {
        int lo = op & 0x0F;
        boolean useB = op >= 0xC0;
        int mode = (op >> 4) & 3;
        switch (lo) {
            case 0x3: {             // SUBD / ADDD
                int ea = ea(op, 2);
                int m = rd16(ea);
                idle();
                if (useB) {
                    setD(add16(getD(), m));
                } else {
                    setD(sub16(getD(), m));
                }
                return;
            }
            case 0x7: {             // STA / STB
                if (mode == 0) {
                    lastUndocumented = true;
                    pc = (pc + 1) & 0xFFFF;
                    rd(pc - 1);
                    storeImmediateFlags();
                    return;
                }
                int ea = ea(op, 1);
                int v = useB ? b : a;
                logic8(v);
                wr(ea, v);
                return;
            }
            case 0xC: {             // CMPX / LDD
                int ea = ea(op, 2);
                int m = rd16(ea);
                if (useB) {
                    setD(m);
                    nz16(m);
                    cc &= ~CC_V;
                } else {
                    idle();
                    sub16(x, m);
                }
                return;
            }
            case 0xD: {             // BSR / JSR / STD
                if (!useB) {
                    if (mode == 0) {        // BSR
                        int off = (byte) fetch();
                        idle(3);
                        pushS16(pc);
                        pc = (pc + off) & 0xFFFF;
                    } else {                // JSR
                        int ea = ea(op, 0);
                        idle(2);
                        pushS16(pc);
                        pc = ea;
                    }
                    return;
                }
                if (mode == 0) {            // $CD: halt
                    lastUndocumented = true;
                    hcf = true;
                    return;
                }
                int ea = ea(op, 2);
                int v = getD();
                nz16(v);
                cc &= ~CC_V;
                wr16(ea, v);
                return;
            }
            case 0xE: {             // LDX / LDU
                int ea = ea(op, 2);
                int m = rd16(ea);
                nz16(m);
                cc &= ~CC_V;
                if (useB) {
                    u = m;
                } else {
                    x = m;
                }
                return;
            }
            case 0xF: {             // STX / STU
                if (mode == 0) {
                    storeImmediate(useB ? u : x);
                    return;
                }
                int ea = ea(op, 2);
                int v = useB ? u : x;
                nz16(v);
                cc &= ~CC_V;
                wr16(ea, v);
                return;
            }
            default:
                break;
        }
        int ea = ea(op, 1);
        int m = rd(ea);
        int acc = useB ? b : a;
        int r;
        switch (lo) {
            case 0x0: r = sub8(acc, m, 0); break;
            case 0x1: sub8(acc, m, 0); return;
            case 0x2: r = sub8(acc, m, carry()); break;
            case 0x4: r = logic8(acc & m); break;
            case 0x5: logic8(acc & m); return;
            case 0x6: r = logic8(m); break;
            case 0x8: r = logic8(acc ^ m); break;
            case 0x9: r = add8(acc, m, carry()); break;
            case 0xA: r = logic8(acc | m); break;
            default:  r = add8(acc, m, 0); break;
        }
        if (useB) {
            b = r;
        } else {
            a = r;
        }
    }

    /** Flags of the undocumented immediate stores (as after most instructions). */
    private void storeImmediateFlags() {
        cc = (cc & ~(CC_Z | CC_V)) | CC_N;
    }

    /** $8F/$CF/$108F/$10CF: reads one byte, writes the low byte of the register over the next. */
    private void storeImmediate(int reg) {
        lastUndocumented = true;
        fetch();
        wr(pc, reg);
        pc = (pc + 1) & 0xFFFF;
        storeImmediateFlags();
    }

    // ------------------------------------------------------------------
    // pages 2 and 3

    private void page2(int op) {
        if (op >= 0x20 && op <= 0x2F) {         // long branches
            int off = fetch16();
            idle();
            if (op == 0x20) {
                lastUndocumented = true;
            }
            if (condition(op & 0x0F)) {
                idle();
                pc = (pc + off) & 0xFFFF;
            }
            return;
        }
        switch (op) {
            case 0x3E:      // undocumented
                lastUndocumented = true;
                swi(VEC_SWI2, false);
                return;
            case 0x3F:
                swi(VEC_SWI2, false);
                return;
            case 0x83: case 0x93: case 0xA3: case 0xB3: {     // CMPD
                int m = rd16(ea(op, 2));
                idle();
                sub16(getD(), m);
                return;
            }
            case 0x8C: case 0x9C: case 0xAC: case 0xBC: {     // CMPY
                int m = rd16(ea(op, 2));
                idle();
                sub16(y, m);
                return;
            }
            case 0x8E: case 0x9E: case 0xAE: case 0xBE:       // LDY
                y = load16(op);
                return;
            case 0x9F: case 0xAF: case 0xBF:                  // STY
                store16(op, 2);
                return;
            case 0x8F:
                storeImmediate(y);
                return;
            case 0xCE: case 0xDE: case 0xEE: case 0xFE:       // LDS
                s = load16(op);
                nmiArmed = true;
                return;
            case 0xDF: case 0xEF: case 0xFF:                  // STS
                store16(op, 4);
                return;
            case 0xCF:
                storeImmediate(s);
                return;
            case 0xC3: case 0xD3: case 0xE3: case 0xF3: {     // undocumented: ADDD flags only
                lastUndocumented = true;
                int m = rd16(ea(op, 2));
                idle();
                add16(getD(), m);
                return;
            }
            default:
                lastUndocumented = true;
                page1(op);
        }
    }

    private void page3(int op) {
        switch (op) {
            case 0x3E:      // undocumented: FIRQ vector
                lastUndocumented = true;
                swi(VEC_FIRQ, true);
                return;
            case 0x3F:
                swi(VEC_SWI3, false);
                return;
            case 0x83: case 0x93: case 0xA3: case 0xB3: {     // CMPU
                int m = rd16(ea(op, 2));
                idle();
                sub16(u, m);
                return;
            }
            case 0x8C: case 0x9C: case 0xAC: case 0xBC: {     // CMPS
                int m = rd16(ea(op, 2));
                idle();
                sub16(s, m);
                return;
            }
            case 0xC3: case 0xD3: case 0xE3: case 0xF3: {     // undocumented: ADDU flags only
                lastUndocumented = true;
                int m = rd16(ea(op, 2));
                idle();
                add16(u | 0xFF00, m);
                return;
            }
            default:
                lastUndocumented = true;
                page1(op);
        }
    }

    private int load16(int op) {
        int m = rd16(ea(op, 2));
        nz16(m);
        cc &= ~CC_V;
        return m;
    }

    /** Stores a 16-bit register (TFR code); it is read after the address, as ,R++ changes it. */
    private void store16(int op, int reg) {
        int ea = ea(op, 2);
        int v = regValue(reg);
        nz16(v);
        cc &= ~CC_V;
        wr16(ea, v);
    }

    // ------------------------------------------------------------------
    // registers

    public int getA() { return a; }
    public int getB() { return b; }
    public int getD() { return (a << 8) | b; }
    public int getDP() { return dp; }
    public int getCC() { return cc; }
    public int getX() { return x; }
    public int getY() { return y; }
    public int getU() { return u; }
    public int getS() { return s; }
    public int getPC() { return pc; }

    public void setA(int v) { a = v & 0xFF; }
    public void setB(int v) { b = v & 0xFF; }
    public void setD(int v) { a = (v >> 8) & 0xFF; b = v & 0xFF; }
    public void setDP(int v) { dp = v & 0xFF; }
    public void setCC(int v) { cc = v & 0xFF; }
    public void setX(int v) { x = v & 0xFFFF; }
    public void setY(int v) { y = v & 0xFFFF; }
    public void setU(int v) { u = v & 0xFFFF; }
    public void setS(int v) { s = v & 0xFFFF; nmiArmed = true; }
    public void setPC(int v) { pc = v & 0xFFFF; }

    /** Cycles run since the CPU was created. */
    public long getCycles() { return cycles; }

    /** Address of the instruction run last. */
    public int getInstructionPc() { return instructionPc; }

    /** True if the last instruction used undocumented behaviour. */
    public boolean wasUndocumented() { return lastUndocumented; }

    public boolean isNmiArmed() { return nmiArmed; }
    public void setNmiArmed(boolean armed) { nmiArmed = armed; }
    public boolean isWaitingCwai() { return cwai; }
    public boolean isSyncing() { return sync; }
    public boolean isHalted() { return hcf; }

    /** Leaves SYNC/CWAI/halt without an interrupt (for debuggers and tests). */
    public void clearWaits() {
        cwai = false;
        sync = false;
        hcf = false;
    }
}
