/*
 * Copyright (C) 2021, 2026 peter.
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
package org.jemu.micro.z80;

import java.util.List;

import org.jemu.micro.CPU;
import org.jemu.micro.IO;
import org.jemu.micro.Memory;
import org.jemu.micro.MemoryException;

/**
 * The Zilog Z80 CPU.
 * <p>
 * Complete instruction set including the undocumented instructions (SLL,
 * IXH/IXL/IYH/IYL, DDCB with register copy, ED mirrors, IN F,(C), OUT (C),0)
 * and the undocumented flags 3 and 5 including MEMPTR (WZ). Timing is exact
 * on the instruction level (T-states, without memory contention).
 * Interrupts: NMI and INT in modes 0, 1 and 2.
 * <p>
 * Tested with Frank D. Cringle's ZEXDOC and ZEXALL.
 */
public class Z80 implements CPU {

    public static final int FLAG_C = 0x01;
    public static final int FLAG_N = 0x02;
    public static final int FLAG_PV = 0x04;
    public static final int FLAG_3 = 0x08;
    public static final int FLAG_H = 0x10;
    public static final int FLAG_5 = 0x20;
    public static final int FLAG_Z = 0x40;
    public static final int FLAG_S = 0x80;

    private static final int FLAGS_35 = FLAG_3 | FLAG_5;
    private static final int FLAGS_SZP = FLAG_S | FLAG_Z | FLAG_PV;

    /** S, Z, 5 and 3 of a value. */
    private static final int[] SZ53 = new int[256];
    /** S, Z, 5, 3 and parity of a value. */
    private static final int[] SZ53P = new int[256];
    /** Parity flag (set = even) of a value. */
    private static final int[] PARITY = new int[256];

    static {
        for (int v = 0; v < 256; v++) {
            PARITY[v] = (Integer.bitCount(v) & 1) == 0 ? FLAG_PV : 0;
            SZ53[v] = (v & (FLAG_S | FLAGS_35)) | (v == 0 ? FLAG_Z : 0);
            SZ53P[v] = SZ53[v] | PARITY[v];
        }
    }

    /**
     * T-states of the unprefixed opcodes; conditional instructions have the
     * "not taken" value here, the extra states are added when taken.
     */
    private static final int[] CYCLES = {
        4, 10, 7, 6, 4, 4, 7, 4, 4, 11, 7, 6, 4, 4, 7, 4,
        8, 10, 7, 6, 4, 4, 7, 4, 12, 11, 7, 6, 4, 4, 7, 4,
        7, 10, 16, 6, 4, 4, 7, 4, 7, 11, 16, 6, 4, 4, 7, 4,
        7, 10, 13, 6, 11, 11, 10, 4, 7, 11, 13, 6, 4, 4, 7, 4,
        4, 4, 4, 4, 4, 4, 7, 4, 4, 4, 4, 4, 4, 4, 7, 4,
        4, 4, 4, 4, 4, 4, 7, 4, 4, 4, 4, 4, 4, 4, 7, 4,
        4, 4, 4, 4, 4, 4, 7, 4, 4, 4, 4, 4, 4, 4, 7, 4,
        7, 7, 7, 7, 7, 7, 4, 7, 4, 4, 4, 4, 4, 4, 7, 4,
        4, 4, 4, 4, 4, 4, 7, 4, 4, 4, 4, 4, 4, 4, 7, 4,
        4, 4, 4, 4, 4, 4, 7, 4, 4, 4, 4, 4, 4, 4, 7, 4,
        4, 4, 4, 4, 4, 4, 7, 4, 4, 4, 4, 4, 4, 4, 7, 4,
        4, 4, 4, 4, 4, 4, 7, 4, 4, 4, 4, 4, 4, 4, 7, 4,
        5, 10, 10, 10, 10, 11, 7, 11, 5, 10, 10, 0, 10, 17, 7, 11,
        5, 10, 10, 11, 10, 11, 7, 11, 5, 4, 10, 11, 10, 0, 7, 11,
        5, 10, 10, 19, 10, 11, 7, 11, 5, 4, 10, 4, 10, 0, 7, 11,
        5, 10, 10, 4, 10, 11, 7, 11, 5, 6, 10, 4, 10, 0, 7, 11
    };

    private static final int[] IM_MODES = {0, 0, 1, 2, 0, 0, 1, 2};

    // registers (all unsigned ints)
    protected int a, f, b, c, d, e, h, l;
    protected int a_, f_, b_, c_, d_, e_, h_, l_;
    protected int ix, iy, sp, pc, i, r;
    /** The internal MEMPTR (WZ) register; shows up in flags 3/5 of BIT n,(HL). */
    protected int memptr;
    protected boolean iff1, iff2;
    protected int im;
    protected boolean halted;

    // interrupt inputs
    private boolean intLine;
    private int intData = 0xFF;
    private boolean nmiPending;
    /** No interrupt directly after EI (and after a prefix chain). */
    private boolean eiDelay;

    /** T-states executed since reset. */
    protected long tstates;

    protected Z80Bus bus;

    // decoding state of the current instruction
    /** 0 = HL, 1 = IX, 2 = IY. */
    private int xmode;
    /** Extra T-states of the current instruction (index displacement). */
    private int extra;

    /**
     * Creates a Z80 with 64 KB of RAM.
     */
    public Z80() {
        this(new Z80RamBus());
    }

    /**
     * Creates a Z80 on the given bus.
     *
     * @param bus memory and I/O
     */
    public Z80(Z80Bus bus) {
        this.bus = bus;
        reset();
    }

    /**
     * Creates a Z80 on JEmu memory and I/O blocks (for the generic debugger).
     */
    public Z80(Memory memoryBlock, IO ioBlock) {
        this(List.of(memoryBlock), ioBlock == null ? List.of() : List.of(ioBlock));
    }

    /**
     * Creates a Z80 on JEmu memory and I/O blocks (for the generic debugger).
     */
    public Z80(List<Memory> memoryBlocks, List<IO> ioBlocks) {
        this(new MemoryBlockBus(memoryBlocks, ioBlocks));
    }

    /**
     * Reset: PC, I, R, IFF and IM are cleared; AF and SP are set to 0xFFFF
     * (which is what a real Z80 shows after power-on).
     */
    public final void reset() {
        pc = 0;
        i = 0;
        r = 0;
        iff1 = false;
        iff2 = false;
        im = 0;
        halted = false;
        eiDelay = false;
        nmiPending = false;
        a = 0xFF;
        f = 0xFF;
        sp = 0xFFFF;
        memptr = 0;
        tstates = 0;
    }

    public Z80Bus getBus() {
        return bus;
    }

    public void setBus(Z80Bus bus) {
        this.bus = bus;
    }

    // ------------------------------------------------------------------
    // interrupts
    // ------------------------------------------------------------------

    /**
     * Sets the level of the /INT input (true = interrupt requested). The
     * line stays active until the hardware releases it.
     */
    public void setIntLine(boolean active) {
        this.intLine = active;
    }

    public boolean isIntLine() {
        return intLine;
    }

    /**
     * The byte the interrupting device puts on the data bus (IM 0: the
     * instruction, usually an RST; IM 2: the low byte of the vector).
     * Default 0xFF.
     */
    public void setIntData(int value) {
        this.intData = value & 0xFF;
    }

    /** Triggers a non-maskable interrupt (edge). */
    public void nmi() {
        nmiPending = true;
    }

    // ------------------------------------------------------------------
    // execution
    // ------------------------------------------------------------------

    /**
     * Executes one instruction (or accepts an interrupt).
     *
     * @return the T-states used
     */
    @Override
    public int runNextOpCode() {
        int cycles;
        if (nmiPending) {
            nmiPending = false;
            halted = false;
            iff1 = false;
            incR();
            push(pc);
            pc = 0x66;
            memptr = pc;
            cycles = 11;
        } else if (intLine && iff1 && !eiDelay) {
            cycles = acceptInterrupt();
        } else {
            eiDelay = false;
            if (halted) {
                // the CPU executes NOPs (and refreshes) until an interrupt
                incR();
                cycles = 4;
            } else {
                cycles = execute(fetchOpcode());
            }
        }
        tstates += cycles;
        return cycles;
    }

    /**
     * Runs at least the given number of T-states.
     *
     * @return the T-states actually executed
     */
    public long run(long minCycles) {
        long done = 0;
        while (done < minCycles) {
            done += runNextOpCode();
        }
        return done;
    }

    private int acceptInterrupt() {
        halted = false;
        iff1 = false;
        iff2 = false;
        incR();
        bus.interruptAcknowledged();
        switch (im) {
            case 1:
                push(pc);
                pc = 0x38;
                memptr = pc;
                return 13;
            case 2: {
                push(pc);
                int vector = (i << 8) | intData;
                pc = read16(vector);
                memptr = pc;
                return 19;
            }
            default:
                // IM 0: the device supplies an instruction, almost always RST
                if ((intData & 0xC7) == 0xC7) {
                    push(pc);
                    pc = intData & 0x38;
                    memptr = pc;
                    return 13;
                }
                return execute(intData) + 2;
        }
    }

    private int fetchOpcode() {
        int v = bus.fetchOpcode(pc);
        pc = (pc + 1) & 0xFFFF;
        incR();
        return v;
    }

    private int fetch() {
        int v = bus.read(pc);
        pc = (pc + 1) & 0xFFFF;
        return v;
    }

    private int fetch16() {
        int lo = fetch();
        return lo | (fetch() << 8);
    }

    private void incR() {
        r = (r & 0x80) | ((r + 1) & 0x7F);
    }

    private int read16(int address) {
        return bus.read(address) | (bus.read((address + 1) & 0xFFFF) << 8);
    }

    private void write16(int address, int value) {
        bus.write(address, value & 0xFF);
        bus.write((address + 1) & 0xFFFF, value >> 8);
    }

    private void push(int value) {
        sp = (sp - 1) & 0xFFFF;
        bus.write(sp, value >> 8);
        sp = (sp - 1) & 0xFFFF;
        bus.write(sp, value & 0xFF);
    }

    private int pop() {
        int lo = bus.read(sp);
        sp = (sp + 1) & 0xFFFF;
        int hi = bus.read(sp);
        sp = (sp + 1) & 0xFFFF;
        return lo | (hi << 8);
    }

    /** Executes an unprefixed opcode or a prefix chain starting with it. */
    private int execute(int op) {
        xmode = 0;
        extra = 0;
        int prefixCycles = 0;
        while (op == 0xDD || op == 0xFD) {
            xmode = op == 0xDD ? 1 : 2;
            prefixCycles += 4;
            op = fetchOpcode();
        }
        if (op == 0xED) {
            xmode = 0;
            return prefixCycles + executeED(fetchOpcode());
        }
        if (op == 0xCB) {
            if (xmode != 0) {
                return prefixCycles + executeIndexCB();
            }
            return executeCB(fetchOpcode());
        }
        int cycles = executeMain(op);
        if (prefixCycles > 0) {
            cycles += prefixCycles + extra;
        }
        return cycles;
    }

    // ------------------------------------------------------------------
    // register access by encoding
    // ------------------------------------------------------------------

    private int hl() {
        return (h << 8) | l;
    }

    public void setHL(int v) {
        v &= 0xFFFF;
        h = (v >> 8) & 0xFF;
        l = v & 0xFF;
    }

    /** HL, IX or IY, depending on the prefix. */
    private int xhl() {
        return xmode == 0 ? (h << 8) | l : xmode == 1 ? ix : iy;
    }

    private void setXHL(int v) {
        v &= 0xFFFF;
        if (xmode == 0) {
            setHL(v);
        } else if (xmode == 1) {
            ix = v;
        } else {
            iy = v;
        }
    }

    /** Register r[k] (B C D E H L - A), H/L replaced by IXH/IXL etc. */
    private int reg8(int k) {
        switch (k) {
            case 0: return b;
            case 1: return c;
            case 2: return d;
            case 3: return e;
            case 4: return xmode == 0 ? h : (xhl() >> 8);
            case 5: return xmode == 0 ? l : (xhl() & 0xFF);
            default: return a;
        }
    }

    private void setReg8(int k, int v) {
        v &= 0xFF;
        switch (k) {
            case 0: b = v; break;
            case 1: c = v; break;
            case 2: d = v; break;
            case 3: e = v; break;
            case 4:
                if (xmode == 0) {
                    h = v;
                } else {
                    setXHL((xhl() & 0x00FF) | (v << 8));
                }
                break;
            case 5:
                if (xmode == 0) {
                    l = v;
                } else {
                    setXHL((xhl() & 0xFF00) | v);
                }
                break;
            default: a = v; break;
        }
    }

    /** Register r[k] without the IX/IY replacement. */
    private int plainReg8(int k) {
        switch (k) {
            case 0: return b;
            case 1: return c;
            case 2: return d;
            case 3: return e;
            case 4: return h;
            case 5: return l;
            default: return a;
        }
    }

    private void setPlainReg8(int k, int v) {
        v &= 0xFF;
        switch (k) {
            case 0: b = v; break;
            case 1: c = v; break;
            case 2: d = v; break;
            case 3: e = v; break;
            case 4: h = v; break;
            case 5: l = v; break;
            default: a = v; break;
        }
    }

    /**
     * Address of the (HL) operand: HL, or IX+d / IY+d (fetches d).
     */
    private int addrHL() {
        if (xmode == 0) {
            return hl();
        }
        int disp = (byte) fetch();
        int addr = (xhl() + disp) & 0xFFFF;
        memptr = addr;
        extra += 8;
        return addr;
    }

    /** rp[p]: BC DE HL SP. */
    private int rp(int p) {
        switch (p) {
            case 0: return (b << 8) | c;
            case 1: return (d << 8) | e;
            case 2: return xhl();
            default: return sp;
        }
    }

    private void setRp(int p, int v) {
        v &= 0xFFFF;
        switch (p) {
            case 0: b = v >> 8; c = v & 0xFF; break;
            case 1: d = v >> 8; e = v & 0xFF; break;
            case 2: setXHL(v); break;
            default: sp = v; break;
        }
    }

    /** rp2[p]: BC DE HL AF. */
    private int rp2(int p) {
        return p == 3 ? (a << 8) | f : rp(p);
    }

    private void setRp2(int p, int v) {
        if (p == 3) {
            a = (v >> 8) & 0xFF;
            f = v & 0xFF;
        } else {
            setRp(p, v);
        }
    }

    private boolean condition(int cc) {
        switch (cc) {
            case 0: return (f & FLAG_Z) == 0;
            case 1: return (f & FLAG_Z) != 0;
            case 2: return (f & FLAG_C) == 0;
            case 3: return (f & FLAG_C) != 0;
            case 4: return (f & FLAG_PV) == 0;
            case 5: return (f & FLAG_PV) != 0;
            case 6: return (f & FLAG_S) == 0;
            default: return (f & FLAG_S) != 0;
        }
    }

    // ------------------------------------------------------------------
    // ALU
    // ------------------------------------------------------------------

    private void add8(int v, int carry) {
        int res = a + v + carry;
        f = SZ53[res & 0xFF] | ((a ^ v ^ res) & FLAG_H) | ((res >> 8) & FLAG_C)
                | ((((a ^ ~v) & (a ^ res)) >> 5) & FLAG_PV);
        a = res & 0xFF;
    }

    private int sub8(int v, int carry) {
        int res = a - v - carry;
        f = FLAG_N | (res & FLAG_S) | ((res & 0xFF) == 0 ? FLAG_Z : 0)
                | ((a ^ v ^ res) & FLAG_H) | ((res >> 8) & FLAG_C)
                | ((((a ^ v) & (a ^ res)) >> 5) & FLAG_PV);
        return res & 0xFF;
    }

    private void alu(int op, int v) {
        switch (op) {
            case 0: add8(v, 0); break;
            case 1: add8(v, f & FLAG_C); break;
            case 2: a = sub8(v, 0); f |= a & FLAGS_35; break;
            case 3: a = sub8(v, f & FLAG_C); f |= a & FLAGS_35; break;
            case 4: a &= v; f = SZ53P[a] | FLAG_H; break;
            case 5: a ^= v; f = SZ53P[a]; break;
            case 6: a |= v; f = SZ53P[a]; break;
            default:
                // CP: flags 3 and 5 come from the operand
                sub8(v, 0);
                f |= v & FLAGS_35;
                break;
        }
    }

    private int inc8(int v) {
        int res = (v + 1) & 0xFF;
        f = (f & FLAG_C) | SZ53[res] | ((res & 0x0F) == 0 ? FLAG_H : 0)
                | (res == 0x80 ? FLAG_PV : 0);
        return res;
    }

    private int dec8(int v) {
        int res = (v - 1) & 0xFF;
        f = (f & FLAG_C) | FLAG_N | SZ53[res] | ((v & 0x0F) == 0 ? FLAG_H : 0)
                | (res == 0x7F ? FLAG_PV : 0);
        return res;
    }

    private int add16(int x, int y) {
        int res = x + y;
        memptr = (x + 1) & 0xFFFF;
        f = (f & FLAGS_SZP) | (((x ^ y ^ res) >> 8) & FLAG_H)
                | ((res >> 8) & FLAGS_35) | ((res >> 16) & FLAG_C);
        return res & 0xFFFF;
    }

    private void adc16(int v) {
        int x = hl();
        int res = x + v + (f & FLAG_C);
        memptr = (x + 1) & 0xFFFF;
        f = ((res >> 8) & (FLAG_S | FLAGS_35)) | (((x ^ v ^ res) >> 8) & FLAG_H)
                | ((res >> 16) & FLAG_C) | ((((x ^ ~v) & (x ^ res)) >> 13) & FLAG_PV)
                | ((res & 0xFFFF) == 0 ? FLAG_Z : 0);
        setHL(res & 0xFFFF);
    }

    private void sbc16(int v) {
        int x = hl();
        int res = x - v - (f & FLAG_C);
        memptr = (x + 1) & 0xFFFF;
        f = FLAG_N | ((res >> 8) & (FLAG_S | FLAGS_35)) | (((x ^ v ^ res) >> 8) & FLAG_H)
                | ((res >> 16) & FLAG_C) | ((((x ^ v) & (x ^ res)) >> 13) & FLAG_PV)
                | ((res & 0xFFFF) == 0 ? FLAG_Z : 0);
        setHL(res & 0xFFFF);
    }

    /** CB rotate/shift group: RLC RRC RL RR SLA SRA SLL SRL. */
    private int rotate(int op, int v) {
        int res;
        int carry;
        switch (op) {
            case 0: carry = v >> 7; res = (v << 1) | carry; break;
            case 1: carry = v & 1; res = (v >> 1) | (carry << 7); break;
            case 2: carry = v >> 7; res = (v << 1) | (f & FLAG_C); break;
            case 3: carry = v & 1; res = (v >> 1) | ((f & FLAG_C) << 7); break;
            case 4: carry = v >> 7; res = v << 1; break;
            case 5: carry = v & 1; res = (v >> 1) | (v & 0x80); break;
            case 6: carry = v >> 7; res = (v << 1) | 1; break;
            default: carry = v & 1; res = v >> 1; break;
        }
        res &= 0xFF;
        f = SZ53P[res] | carry;
        return res;
    }

    /** BIT n: flags 3 and 5 come from xy. */
    private void bit(int n, int v, int xy) {
        int set = v & (1 << n);
        f = (f & FLAG_C) | FLAG_H | (xy & FLAGS_35)
                | (set == 0 ? FLAG_Z | FLAG_PV : 0) | (n == 7 && set != 0 ? FLAG_S : 0);
    }

    private void daa() {
        int t = 0;
        int carry = f & FLAG_C;
        if ((f & FLAG_H) != 0 || (a & 0x0F) > 9) {
            t = 0x06;
        }
        if (carry != 0 || a > 0x99) {
            t |= 0x60;
            carry = FLAG_C;
        }
        int res = (f & FLAG_N) != 0 ? a - t : a + t;
        res &= 0xFF;
        f = SZ53P[res] | ((a ^ res) & FLAG_H) | (f & FLAG_N) | carry;
        a = res;
    }

    // ------------------------------------------------------------------
    // unprefixed opcodes (with DD/FD: IX/IY)
    // ------------------------------------------------------------------

    private int executeMain(int op) {
        int cycles = CYCLES[op];
        int x = op >> 6;
        int y = (op >> 3) & 7;
        int z = op & 7;
        int p = y >> 1;
        int q = y & 1;

        switch (x) {
            case 0:
                switch (z) {
                    case 0:
                        switch (y) {
                            case 0: // NOP
                                break;
                            case 1: { // EX AF,AF'
                                int t = a; a = a_; a_ = t;
                                t = f; f = f_; f_ = t;
                                break;
                            }
                            case 2: { // DJNZ
                                int disp = (byte) fetch();
                                b = (b - 1) & 0xFF;
                                if (b != 0) {
                                    pc = (pc + disp) & 0xFFFF;
                                    memptr = pc;
                                    cycles += 5;
                                }
                                break;
                            }
                            case 3: { // JR
                                int disp = (byte) fetch();
                                pc = (pc + disp) & 0xFFFF;
                                memptr = pc;
                                break;
                            }
                            default: { // JR cc
                                int disp = (byte) fetch();
                                if (condition(y - 4)) {
                                    pc = (pc + disp) & 0xFFFF;
                                    memptr = pc;
                                    cycles += 5;
                                }
                                break;
                            }
                        }
                        break;
                    case 1:
                        if (q == 0) { // LD rp,nn
                            setRp(p, fetch16());
                        } else { // ADD HL,rp
                            setXHL(add16(xhl(), rp(p)));
                        }
                        break;
                    case 2:
                        switch (y) {
                            case 0: { // LD (BC),A
                                int addr = (b << 8) | c;
                                bus.write(addr, a);
                                memptr = (a << 8) | ((addr + 1) & 0xFF);
                                break;
                            }
                            case 1: { // LD A,(BC)
                                int addr = (b << 8) | c;
                                a = bus.read(addr);
                                memptr = (addr + 1) & 0xFFFF;
                                break;
                            }
                            case 2: { // LD (DE),A
                                int addr = (d << 8) | e;
                                bus.write(addr, a);
                                memptr = (a << 8) | ((addr + 1) & 0xFF);
                                break;
                            }
                            case 3: { // LD A,(DE)
                                int addr = (d << 8) | e;
                                a = bus.read(addr);
                                memptr = (addr + 1) & 0xFFFF;
                                break;
                            }
                            case 4: { // LD (nn),HL
                                int addr = fetch16();
                                write16(addr, xhl());
                                memptr = (addr + 1) & 0xFFFF;
                                break;
                            }
                            case 5: { // LD HL,(nn)
                                int addr = fetch16();
                                setXHL(read16(addr));
                                memptr = (addr + 1) & 0xFFFF;
                                break;
                            }
                            case 6: { // LD (nn),A
                                int addr = fetch16();
                                bus.write(addr, a);
                                memptr = (a << 8) | ((addr + 1) & 0xFF);
                                break;
                            }
                            default: { // LD A,(nn)
                                int addr = fetch16();
                                a = bus.read(addr);
                                memptr = (addr + 1) & 0xFFFF;
                                break;
                            }
                        }
                        break;
                    case 3: // INC rp / DEC rp
                        setRp(p, rp(p) + (q == 0 ? 1 : -1));
                        break;
                    case 4: // INC r
                        if (y == 6) {
                            int addr = addrHL();
                            bus.write(addr, inc8(bus.read(addr)));
                        } else {
                            setReg8(y, inc8(reg8(y)));
                        }
                        break;
                    case 5: // DEC r
                        if (y == 6) {
                            int addr = addrHL();
                            bus.write(addr, dec8(bus.read(addr)));
                        } else {
                            setReg8(y, dec8(reg8(y)));
                        }
                        break;
                    case 6: // LD r,n
                        if (y == 6) {
                            int addr = addrHL();
                            if (xmode != 0) {
                                extra -= 3; // LD (IX+d),n: 19 T-states
                            }
                            bus.write(addr, fetch());
                        } else {
                            setReg8(y, fetch());
                        }
                        break;
                    default:
                        switch (y) {
                            case 0: // RLCA
                                a = ((a << 1) | (a >> 7)) & 0xFF;
                                f = (f & FLAGS_SZP) | (a & (FLAGS_35 | FLAG_C));
                                break;
                            case 1: { // RRCA
                                int carry = a & 1;
                                a = (a >> 1) | (carry << 7);
                                f = (f & FLAGS_SZP) | (a & FLAGS_35) | carry;
                                break;
                            }
                            case 2: { // RLA
                                int carry = a >> 7;
                                a = ((a << 1) | (f & FLAG_C)) & 0xFF;
                                f = (f & FLAGS_SZP) | (a & FLAGS_35) | carry;
                                break;
                            }
                            case 3: { // RRA
                                int carry = a & 1;
                                a = (a >> 1) | ((f & FLAG_C) << 7);
                                f = (f & FLAGS_SZP) | (a & FLAGS_35) | carry;
                                break;
                            }
                            case 4: // DAA
                                daa();
                                break;
                            case 5: // CPL
                                a ^= 0xFF;
                                f = (f & (FLAGS_SZP | FLAG_C)) | FLAG_H | FLAG_N | (a & FLAGS_35);
                                break;
                            case 6: // SCF
                                f = (f & FLAGS_SZP) | (a & FLAGS_35) | FLAG_C;
                                break;
                            default: // CCF
                                f = ((f & (FLAGS_SZP | FLAG_C)) | ((f & FLAG_C) << 4)
                                        | (a & FLAGS_35)) ^ FLAG_C;
                                break;
                        }
                        break;
                }
                break;

            case 1:
                if (op == 0x76) { // HALT
                    halted = true;
                } else if (z == 6) { // LD r,(HL)
                    setPlainReg8(y, bus.read(addrHL()));
                } else if (y == 6) { // LD (HL),r
                    bus.write(addrHL(), plainReg8(z));
                } else {
                    setReg8(y, reg8(z));
                }
                break;

            case 2: // ALU A,r
                alu(y, z == 6 ? bus.read(addrHL()) : reg8(z));
                break;

            default:
                switch (z) {
                    case 0: // RET cc
                        if (condition(y)) {
                            pc = pop();
                            memptr = pc;
                            cycles += 6;
                        }
                        break;
                    case 1:
                        if (q == 0) { // POP rp2
                            setRp2(p, pop());
                        } else {
                            switch (p) {
                                case 0: // RET
                                    pc = pop();
                                    memptr = pc;
                                    break;
                                case 1: { // EXX
                                    int t = b; b = b_; b_ = t;
                                    t = c; c = c_; c_ = t;
                                    t = d; d = d_; d_ = t;
                                    t = e; e = e_; e_ = t;
                                    t = h; h = h_; h_ = t;
                                    t = l; l = l_; l_ = t;
                                    break;
                                }
                                case 2: // JP (HL)
                                    pc = xhl();
                                    break;
                                default: // LD SP,HL
                                    sp = xhl();
                                    break;
                            }
                        }
                        break;
                    case 2: { // JP cc,nn
                        int addr = fetch16();
                        memptr = addr;
                        if (condition(y)) {
                            pc = addr;
                        }
                        break;
                    }
                    case 3:
                        switch (y) {
                            case 0: { // JP nn
                                pc = fetch16();
                                memptr = pc;
                                break;
                            }
                            case 2: { // OUT (n),A
                                int n = fetch();
                                bus.out((a << 8) | n, a);
                                memptr = (a << 8) | ((n + 1) & 0xFF);
                                break;
                            }
                            case 3: { // IN A,(n)
                                int port = (a << 8) | fetch();
                                a = bus.in(port) & 0xFF;
                                memptr = (port + 1) & 0xFFFF;
                                break;
                            }
                            case 4: { // EX (SP),HL
                                int v = read16(sp);
                                write16(sp, xhl());
                                setXHL(v);
                                memptr = v;
                                break;
                            }
                            case 5: { // EX DE,HL (never IX/IY)
                                int t = d; d = h; h = t;
                                t = e; e = l; l = t;
                                break;
                            }
                            case 6: // DI
                                iff1 = false;
                                iff2 = false;
                                break;
                            case 7: // EI
                                iff1 = true;
                                iff2 = true;
                                eiDelay = true;
                                break;
                            default: // CB is handled in execute()
                                break;
                        }
                        break;
                    case 4: { // CALL cc,nn
                        int addr = fetch16();
                        memptr = addr;
                        if (condition(y)) {
                            push(pc);
                            pc = addr;
                            cycles += 7;
                        }
                        break;
                    }
                    case 5:
                        if (q == 0) { // PUSH rp2
                            push(rp2(p));
                        } else if (p == 0) { // CALL nn
                            int addr = fetch16();
                            push(pc);
                            pc = addr;
                            memptr = addr;
                        }
                        break;
                    case 6: // ALU A,n
                        alu(y, fetch());
                        break;
                    default: // RST
                        push(pc);
                        pc = y << 3;
                        memptr = pc;
                        break;
                }
                break;
        }
        return cycles;
    }

    // ------------------------------------------------------------------
    // CB prefix
    // ------------------------------------------------------------------

    private int executeCB(int op) {
        int x = op >> 6;
        int y = (op >> 3) & 7;
        int z = op & 7;
        if (z == 6) {
            int addr = hl();
            int v = bus.read(addr);
            switch (x) {
                case 0: bus.write(addr, rotate(y, v)); return 15;
                case 1: bit(y, v, memptr >> 8); return 12;
                case 2: bus.write(addr, v & ~(1 << y)); return 15;
                default: bus.write(addr, v | (1 << y)); return 15;
            }
        }
        int v = plainReg8(z);
        switch (x) {
            case 0: setPlainReg8(z, rotate(y, v)); break;
            case 1: bit(y, v, v); break;
            case 2: setPlainReg8(z, v & ~(1 << y)); break;
            default: setPlainReg8(z, v | (1 << y)); break;
        }
        return 8;
    }

    /** DDCB d op / FDCB d op. The result is also copied into r[z] (z != 6). */
    private int executeIndexCB() {
        int disp = (byte) fetch();
        int op = fetch(); // not an M1 cycle: R is not incremented
        int addr = (xhl() + disp) & 0xFFFF;
        memptr = addr;
        int x = op >> 6;
        int y = (op >> 3) & 7;
        int z = op & 7;
        int v = bus.read(addr);
        int res;
        switch (x) {
            case 0: res = rotate(y, v); break;
            case 1:
                bit(y, v, addr >> 8);
                return 16;
            case 2: res = v & ~(1 << y); break;
            default: res = v | (1 << y); break;
        }
        bus.write(addr, res);
        if (z != 6) {
            setPlainReg8(z, res);
        }
        return 19;
    }

    // ------------------------------------------------------------------
    // ED prefix
    // ------------------------------------------------------------------

    private int executeED(int op) {
        int x = op >> 6;
        int y = (op >> 3) & 7;
        int z = op & 7;
        int p = y >> 1;
        int q = y & 1;

        if (x == 1) {
            switch (z) {
                case 0: { // IN r,(C) / IN F,(C)
                    int port = (b << 8) | c;
                    int v = bus.in(port) & 0xFF;
                    memptr = (port + 1) & 0xFFFF;
                    f = (f & FLAG_C) | SZ53P[v];
                    if (y != 6) {
                        setPlainReg8(y, v);
                    }
                    return 12;
                }
                case 1: { // OUT (C),r / OUT (C),0
                    int port = (b << 8) | c;
                    bus.out(port, y == 6 ? 0 : plainReg8(y));
                    memptr = (port + 1) & 0xFFFF;
                    return 12;
                }
                case 2: { // SBC HL,rp / ADC HL,rp
                    int v = p == 2 ? hl() : rp(p);
                    if (q == 0) {
                        sbc16(v);
                    } else {
                        adc16(v);
                    }
                    return 15;
                }
                case 3: { // LD (nn),rp / LD rp,(nn)
                    int addr = fetch16();
                    if (q == 0) {
                        write16(addr, p == 2 ? hl() : rp(p));
                    } else {
                        int v = read16(addr);
                        if (p == 2) {
                            setHL(v);
                        } else {
                            setRp(p, v);
                        }
                    }
                    memptr = (addr + 1) & 0xFFFF;
                    return 20;
                }
                case 4: { // NEG
                    int v = a;
                    a = 0;
                    a = sub8(v, 0);
                    f |= a & FLAGS_35;
                    return 8;
                }
                case 5: // RETN / RETI
                    iff1 = iff2;
                    pc = pop();
                    memptr = pc;
                    return 14;
                case 6: // IM
                    im = IM_MODES[y];
                    return 8;
                default:
                    switch (y) {
                        case 0: // LD I,A
                            i = a;
                            return 9;
                        case 1: // LD R,A
                            r = a;
                            return 9;
                        case 2: // LD A,I
                            a = i;
                            f = (f & FLAG_C) | SZ53[a] | (iff2 ? FLAG_PV : 0);
                            return 9;
                        case 3: // LD A,R
                            a = r;
                            f = (f & FLAG_C) | SZ53[a] | (iff2 ? FLAG_PV : 0);
                            return 9;
                        case 4: { // RRD
                            int addr = hl();
                            int v = bus.read(addr);
                            bus.write(addr, ((a << 4) | (v >> 4)) & 0xFF);
                            a = (a & 0xF0) | (v & 0x0F);
                            f = (f & FLAG_C) | SZ53P[a];
                            memptr = (addr + 1) & 0xFFFF;
                            return 18;
                        }
                        case 5: { // RLD
                            int addr = hl();
                            int v = bus.read(addr);
                            bus.write(addr, ((v << 4) | (a & 0x0F)) & 0xFF);
                            a = (a & 0xF0) | (v >> 4);
                            f = (f & FLAG_C) | SZ53P[a];
                            memptr = (addr + 1) & 0xFFFF;
                            return 18;
                        }
                        default: // ED 77, ED 7F: NOP
                            return 8;
                    }
            }
        }
        if (x == 2 && z <= 3 && y >= 4) {
            return blockInstruction(y, z);
        }
        return 8; // all other ED codes act as an 8 T-state NOP
    }

    /** LDI CPI INI OUTI, LDD ..., LDIR ..., LDDR ... */
    private int blockInstruction(int y, int z) {
        int dir = (y & 1) == 0 ? 1 : -1;
        boolean repeat = y >= 6;
        switch (z) {
            case 0: { // LDI/LDD/LDIR/LDDR
                int v = bus.read(hl());
                int de = (d << 8) | e;
                bus.write(de, v);
                setHL(hl() + dir & 0xFFFF);
                de = (de + dir) & 0xFFFF;
                d = de >> 8;
                e = de & 0xFF;
                int bc = (((b << 8) | c) - 1) & 0xFFFF;
                b = bc >> 8;
                c = bc & 0xFF;
                int n = v + a;
                f = (f & (FLAG_S | FLAG_Z | FLAG_C)) | (bc != 0 ? FLAG_PV : 0)
                        | (n & FLAG_3) | ((n << 4) & FLAG_5);
                if (repeat && bc != 0) {
                    pc = (pc - 2) & 0xFFFF;
                    memptr = (pc + 1) & 0xFFFF;
                    return 21;
                }
                return 16;
            }
            case 1: { // CPI/CPD/CPIR/CPDR
                int v = bus.read(hl());
                int res = (a - v) & 0xFF;
                int hf = (a ^ v ^ res) & FLAG_H;
                setHL(hl() + dir & 0xFFFF);
                int bc = (((b << 8) | c) - 1) & 0xFFFF;
                b = bc >> 8;
                c = bc & 0xFF;
                int n = res - (hf >> 4);
                f = (f & FLAG_C) | FLAG_N | (res & FLAG_S) | (res == 0 ? FLAG_Z : 0) | hf
                        | (bc != 0 ? FLAG_PV : 0) | (n & FLAG_3) | ((n << 4) & FLAG_5);
                memptr = (memptr + dir) & 0xFFFF;
                if (repeat && bc != 0 && res != 0) {
                    pc = (pc - 2) & 0xFFFF;
                    memptr = (pc + 1) & 0xFFFF;
                    return 21;
                }
                return 16;
            }
            case 2: { // INI/IND/INIR/INDR
                int port = (b << 8) | c;
                int v = bus.in(port) & 0xFF;
                bus.write(hl(), v);
                memptr = (port + dir) & 0xFFFF;
                b = (b - 1) & 0xFF;
                setHL(hl() + dir & 0xFFFF);
                int k = v + ((c + dir) & 0xFF);
                blockIoFlags(v, k);
                if (repeat && b != 0) {
                    pc = (pc - 2) & 0xFFFF;
                    return 21;
                }
                return 16;
            }
            default: { // OUTI/OUTD/OTIR/OTDR
                int v = bus.read(hl());
                b = (b - 1) & 0xFF;
                int port = (b << 8) | c;
                memptr = (port + dir) & 0xFFFF;
                bus.out(port, v);
                setHL(hl() + dir & 0xFFFF);
                int k = v + l;
                blockIoFlags(v, k);
                if (repeat && b != 0) {
                    pc = (pc - 2) & 0xFFFF;
                    return 21;
                }
                return 16;
            }
        }
    }

    private void blockIoFlags(int v, int k) {
        f = SZ53[b] | ((v & 0x80) >> 6) | (k > 0xFF ? FLAG_H | FLAG_C : 0)
                | PARITY[(k & 7) ^ b];
    }

    // ------------------------------------------------------------------
    // register access for machines, debuggers and tests
    // ------------------------------------------------------------------

    public int getA() { return a; }
    public int getF() { return f; }
    public int getB() { return b; }
    public int getC() { return c; }
    public int getD() { return d; }
    public int getE() { return e; }
    public int getH() { return h; }
    public int getL() { return l; }
    public int getAF() { return (a << 8) | f; }
    public int getBC() { return (b << 8) | c; }
    public int getDE() { return (d << 8) | e; }
    public int getHL() { return (h << 8) | l; }
    public int getAF_() { return (a_ << 8) | f_; }
    public int getBC_() { return (b_ << 8) | c_; }
    public int getDE_() { return (d_ << 8) | e_; }
    public int getHL_() { return (h_ << 8) | l_; }
    public int getIX() { return ix; }
    public int getIY() { return iy; }
    public int getSP() { return sp; }
    public int getPC() { return pc; }
    public int getI() { return i; }
    public int getR() { return r; }
    public int getMemptr() { return memptr; }
    public boolean getIFF1() { return iff1; }
    public boolean getIFF2() { return iff2; }
    public int getIM() { return im; }
    public boolean isHalted() { return halted; }
    public long getTStates() { return tstates; }

    public void setA(int v) { a = v & 0xFF; }
    public void setF(int v) { f = v & 0xFF; }
    public void setB(int v) { b = v & 0xFF; }
    public void setC(int v) { c = v & 0xFF; }
    public void setD(int v) { d = v & 0xFF; }
    public void setE(int v) { e = v & 0xFF; }
    public void setH(int v) { h = v & 0xFF; }
    public void setL(int v) { l = v & 0xFF; }
    public void setAF(int v) { a = (v >> 8) & 0xFF; f = v & 0xFF; }
    public void setBC(int v) { b = (v >> 8) & 0xFF; c = v & 0xFF; }
    public void setDE(int v) { d = (v >> 8) & 0xFF; e = v & 0xFF; }
    public void setAF_(int v) { a_ = (v >> 8) & 0xFF; f_ = v & 0xFF; }
    public void setBC_(int v) { b_ = (v >> 8) & 0xFF; c_ = v & 0xFF; }
    public void setDE_(int v) { d_ = (v >> 8) & 0xFF; e_ = v & 0xFF; }
    public void setHL_(int v) { h_ = (v >> 8) & 0xFF; l_ = v & 0xFF; }
    public void setIX(int v) { ix = v & 0xFFFF; }
    public void setIY(int v) { iy = v & 0xFFFF; }
    public void setSP(int v) { sp = v & 0xFFFF; }
    public void setPC(int v) { pc = v & 0xFFFF; }
    public void setI(int v) { i = v & 0xFF; }
    public void setR(int v) { r = v & 0xFF; }
    public void setMemptr(int v) { memptr = v & 0xFFFF; }
    public void setIFF1(boolean v) { iff1 = v; }
    public void setIFF2(boolean v) { iff2 = v; }
    public void setIM(int v) { im = v; }
    public void setHalted(boolean v) { halted = v; }
    public void setTStates(long v) { tstates = v; }

    /** The register names understood by {@link #getRegister(String)}. */
    public static final List<String> REGISTER_NAMES = List.of(
            "A", "F", "B", "C", "D", "E", "H", "L",
            "A'", "F'", "B'", "C'", "D'", "E'", "H'", "L'",
            "PC", "SP", "IX", "IY", "I", "R",
            "AF", "BC", "DE", "HL", "AF'", "BC'", "DE'", "HL'",
            "IM", "IFF1", "IFF2", "MEMPTR");

    /** Width of a register in bits (0 if unknown). */
    public static int registerSize(String name) {
        switch (name) {
            case "PC": case "SP": case "IX": case "IY": case "AF": case "BC":
            case "DE": case "HL": case "AF'": case "BC'": case "DE'": case "HL'":
            case "MEMPTR":
                return 16;
            case "IM":
                return 2;
            case "IFF1": case "IFF2":
                return 1;
            default:
                return REGISTER_NAMES.contains(name) ? 8 : 0;
        }
    }

    /**
     * Reads a register by name (see {@link #REGISTER_NAMES}).
     *
     * @throws IllegalArgumentException if the name is unknown
     */
    public int getRegister(String name) {
        switch (name) {
            case "A": return a;
            case "F": return f;
            case "B": return b;
            case "C": return c;
            case "D": return d;
            case "E": return e;
            case "H": return h;
            case "L": return l;
            case "A'": return a_;
            case "F'": return f_;
            case "B'": return b_;
            case "C'": return c_;
            case "D'": return d_;
            case "E'": return e_;
            case "H'": return h_;
            case "L'": return l_;
            case "PC": return pc;
            case "SP": return sp;
            case "IX": return ix;
            case "IY": return iy;
            case "I": return i;
            case "R": return r;
            case "AF": return getAF();
            case "BC": return getBC();
            case "DE": return getDE();
            case "HL": return getHL();
            case "AF'": return getAF_();
            case "BC'": return getBC_();
            case "DE'": return getDE_();
            case "HL'": return getHL_();
            case "IM": return im;
            case "IFF1": return iff1 ? 1 : 0;
            case "IFF2": return iff2 ? 1 : 0;
            case "MEMPTR": return memptr;
            default: throw new IllegalArgumentException("Register " + name + " does not exist");
        }
    }

    /**
     * Sets a register by name (see {@link #REGISTER_NAMES}).
     *
     * @throws IllegalArgumentException if the name is unknown
     */
    public void setRegister(String name, int v) {
        switch (name) {
            case "A": a = v & 0xFF; break;
            case "F": f = v & 0xFF; break;
            case "B": b = v & 0xFF; break;
            case "C": c = v & 0xFF; break;
            case "D": d = v & 0xFF; break;
            case "E": e = v & 0xFF; break;
            case "H": h = v & 0xFF; break;
            case "L": l = v & 0xFF; break;
            case "A'": a_ = v & 0xFF; break;
            case "F'": f_ = v & 0xFF; break;
            case "B'": b_ = v & 0xFF; break;
            case "C'": c_ = v & 0xFF; break;
            case "D'": d_ = v & 0xFF; break;
            case "E'": e_ = v & 0xFF; break;
            case "H'": h_ = v & 0xFF; break;
            case "L'": l_ = v & 0xFF; break;
            case "PC": setPC(v); break;
            case "SP": setSP(v); break;
            case "IX": setIX(v); break;
            case "IY": setIY(v); break;
            case "I": setI(v); break;
            case "R": setR(v); break;
            case "AF": setAF(v); break;
            case "BC": setBC(v); break;
            case "DE": setDE(v); break;
            case "HL": setHL(v & 0xFFFF); break;
            case "AF'": setAF_(v); break;
            case "BC'": setBC_(v); break;
            case "DE'": setDE_(v); break;
            case "HL'": setHL_(v); break;
            case "IM": im = v & 3; break;
            case "IFF1": iff1 = v != 0; break;
            case "IFF2": iff2 = v != 0; break;
            case "MEMPTR": setMemptr(v); break;
            default: throw new IllegalArgumentException("Register " + name + " does not exist");
        }
    }

    // ------------------------------------------------------------------
    // memory access for the old debugger interface
    // ------------------------------------------------------------------

    protected byte readMemory8(long address) throws MemoryException {
        return (byte) bus.read((int) address & 0xFFFF);
    }

    protected short readMemory16(long address) throws MemoryException {
        return (short) read16((int) address & 0xFFFF);
    }

    protected void writeMemory8(long address, byte value) throws MemoryException {
        bus.write((int) address & 0xFFFF, value & 0xFF);
    }

    /**
     * A {@link Z80Bus} on JEmu {@link Memory} and {@link IO} blocks: the
     * first block that accepts an address handles it.
     */
    public static class MemoryBlockBus implements Z80Bus {
        private final List<Memory> memoryBlocks;
        private final List<IO> ioBlocks;

        public MemoryBlockBus(List<Memory> memoryBlocks, List<IO> ioBlocks) {
            this.memoryBlocks = memoryBlocks;
            this.ioBlocks = ioBlocks;
        }

        @Override
        public int read(int address) {
            for (Memory m : memoryBlocks) {
                if (address >= m.getLowAddress() && address < m.getHighAddress()) {
                    try {
                        return m.getByte(address) & 0xFF;
                    } catch (MemoryException | RuntimeException ex) {
                        // try the next block
                    }
                }
            }
            return 0xFF;
        }

        @Override
        public void write(int address, int value) {
            for (Memory m : memoryBlocks) {
                if (address >= m.getLowAddress() && address < m.getHighAddress()) {
                    try {
                        m.setByte(address, (byte) value);
                        return;
                    } catch (MemoryException | RuntimeException ex) {
                        // try the next block
                    }
                }
            }
        }

        @Override
        public int in(int port) {
            for (IO io : ioBlocks) {
                try {
                    return io.getByte(port & 0xFF) & 0xFF;
                } catch (MemoryException | RuntimeException ex) {
                    // try the next block
                }
            }
            return 0xFF;
        }

        @Override
        public void out(int port, int value) {
            for (IO io : ioBlocks) {
                try {
                    io.setByte(port & 0xFF, (byte) value);
                    return;
                } catch (MemoryException | RuntimeException ex) {
                    // try the next block
                }
            }
        }
    }
}
