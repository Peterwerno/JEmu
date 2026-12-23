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
package org.jemu.micro.i8080;

import org.jemu.micro.CPU;

/**
 * The Intel 8080 (1974): all 256 opcodes, including the undocumented
 * duplicates, with the flags exactly as the real chip sets them (auxiliary
 * carry on subtraction and AND included) and the number of states per
 * instruction from Intel's data sheet.
 * <p>
 * The flag register has the fixed bits of the 8080: bit 1 is always 1,
 * bits 3 and 5 always 0. Interrupts: while {@link #setIntLine(boolean)} is
 * active and interrupts are enabled, the CPU takes the instruction on the
 * data bus ({@link #setIntData(int)}, normally an RST; default RST 7).
 */
public class I8080 implements CPU {

    public static final int FLAG_C = 0x01;
    public static final int FLAG_P = 0x04;
    public static final int FLAG_AC = 0x10;
    public static final int FLAG_Z = 0x40;
    public static final int FLAG_S = 0x80;

    /** Sign, zero and parity flags of each byte value. */
    private static final int[] SZP = new int[256];

    static {
        for (int v = 0; v < 256; v++) {
            int f = v & FLAG_S;
            if (v == 0) {
                f |= FLAG_Z;
            }
            if (Integer.bitCount(v) % 2 == 0) {
                f |= FLAG_P;
            }
            SZP[v] = f;
        }
    }

    /** States of each opcode (conditional CALL/RET: the not-taken value). */
    private static final int[] STATES = {
        //  0  1   2   3   4   5   6  7  8   9   A   B   C   D   E  F
            4, 10, 7,  5,  5,  5,  7, 4, 4, 10,  7,  5,  5,  5,  7, 4,   // 0
            4, 10, 7,  5,  5,  5,  7, 4, 4, 10,  7,  5,  5,  5,  7, 4,   // 1
            4, 10, 16, 5,  5,  5,  7, 4, 4, 10, 16,  5,  5,  5,  7, 4,   // 2
            4, 10, 13, 5, 10, 10, 10, 4, 4, 10, 13,  5,  5,  5,  7, 4,   // 3
            5, 5, 5, 5, 5, 5, 7, 5, 5, 5, 5, 5, 5, 5, 7, 5,              // 4
            5, 5, 5, 5, 5, 5, 7, 5, 5, 5, 5, 5, 5, 5, 7, 5,              // 5
            5, 5, 5, 5, 5, 5, 7, 5, 5, 5, 5, 5, 5, 5, 7, 5,              // 6
            7, 7, 7, 7, 7, 7, 7, 7, 5, 5, 5, 5, 5, 5, 7, 5,              // 7
            4, 4, 4, 4, 4, 4, 7, 4, 4, 4, 4, 4, 4, 4, 7, 4,              // 8
            4, 4, 4, 4, 4, 4, 7, 4, 4, 4, 4, 4, 4, 4, 7, 4,              // 9
            4, 4, 4, 4, 4, 4, 7, 4, 4, 4, 4, 4, 4, 4, 7, 4,              // A
            4, 4, 4, 4, 4, 4, 7, 4, 4, 4, 4, 4, 4, 4, 7, 4,              // B
            5, 10, 10, 10, 11, 11, 7, 11, 5, 10, 10, 10, 11, 17, 7, 11,  // C
            5, 10, 10, 10, 11, 11, 7, 11, 5, 10, 10, 10, 11, 17, 7, 11,  // D
            5, 10, 10, 18, 11, 11, 7, 11, 5, 5, 10, 4, 11, 17, 7, 11,    // E
            5, 10, 10, 4, 11, 11, 7, 11, 5, 5, 10, 4, 11, 17, 7, 11      // F
    };

    private I8080Bus bus;

    private int a, b, c, d, e, h, l;
    private int sp, pc;
    /** Flags kept apart: sign/zero/parity as bits, carry and AC as booleans. */
    private int szp;
    private boolean cy, ac;

    private boolean inte;
    private boolean eiDelay;
    private boolean halted;
    private boolean intLine;
    private int intData = 0xFF;
    private long states;

    public I8080(I8080Bus bus) {
        this.bus = bus;
        reset();
    }

    /** RESET: PC = 0, interrupts off, the CPU runs again. Registers stay. */
    public final void reset() {
        pc = 0;
        inte = false;
        eiDelay = false;
        halted = false;
    }

    public I8080Bus getBus() {
        return bus;
    }

    public void setBus(I8080Bus bus) {
        this.bus = bus;
    }

    /** The INT input (level). */
    public void setIntLine(boolean active) {
        intLine = active;
    }

    public boolean isIntLine() {
        return intLine;
    }

    /** The instruction the interrupting device puts on the bus (single byte, e.g. RST n = 0xC7 + 8n). */
    public void setIntData(int opcode) {
        intData = opcode & 0xFF;
    }

    /**
     * Executes one instruction (or accepts an interrupt).
     *
     * @return the states used
     */
    @Override
    public int runNextOpCode() {
        int used;
        if (intLine && inte && !eiDelay) {
            inte = false;
            halted = false;
            used = execute(intData) + 1;     // the interrupt cycle does not advance PC
        } else {
            eiDelay = false;
            if (halted) {
                used = 4;
            } else {
                int op = bus.fetchOpcode(pc);
                pc = (pc + 1) & 0xFFFF;
                used = execute(op);
            }
        }
        states += used;
        return used;
    }

    /** Runs at least the given number of states; returns the states actually run. */
    public long run(long minStates) {
        long done = 0;
        while (done < minStates) {
            done += runNextOpCode();
        }
        return done;
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private int next() {
        int v = bus.read(pc);
        pc = (pc + 1) & 0xFFFF;
        return v;
    }

    private int next16() {
        int lo = next();
        return lo | (next() << 8);
    }

    private void push(int v) {
        sp = (sp - 1) & 0xFFFF;
        bus.writeStack(sp, v >> 8);
        sp = (sp - 1) & 0xFFFF;
        bus.writeStack(sp, v & 0xFF);
    }

    private int pop() {
        int lo = bus.readStack(sp);
        sp = (sp + 1) & 0xFFFF;
        int hi = bus.readStack(sp);
        sp = (sp + 1) & 0xFFFF;
        return lo | (hi << 8);
    }

    private int getM() {
        return bus.read((h << 8) | l);
    }

    private void setM(int v) {
        bus.write((h << 8) | l, v);
    }

    /** Register by its 3-bit code: B C D E H L M A. */
    private int reg(int r) {
        return switch (r) {
            case 0 -> b;
            case 1 -> c;
            case 2 -> d;
            case 3 -> e;
            case 4 -> h;
            case 5 -> l;
            case 6 -> getM();
            default -> a;
        };
    }

    private void setReg(int r, int v) {
        switch (r) {
            case 0 -> b = v;
            case 1 -> c = v;
            case 2 -> d = v;
            case 3 -> e = v;
            case 4 -> h = v;
            case 5 -> l = v;
            case 6 -> setM(v);
            default -> a = v;
        }
    }

    private int rp(int p) {
        return switch (p) {
            case 0 -> (b << 8) | c;
            case 1 -> (d << 8) | e;
            case 2 -> (h << 8) | l;
            default -> sp;
        };
    }

    private void setRp(int p, int v) {
        switch (p) {
            case 0 -> { b = v >> 8; c = v & 0xFF; }
            case 1 -> { d = v >> 8; e = v & 0xFF; }
            case 2 -> { h = v >> 8; l = v & 0xFF; }
            default -> sp = v;
        }
    }

    /** Condition by its 3-bit code: NZ Z NC C PO PE P M. */
    private boolean cond(int cc) {
        return switch (cc) {
            case 0 -> (szp & FLAG_Z) == 0;
            case 1 -> (szp & FLAG_Z) != 0;
            case 2 -> !cy;
            case 3 -> cy;
            case 4 -> (szp & FLAG_P) == 0;
            case 5 -> (szp & FLAG_P) != 0;
            case 6 -> (szp & FLAG_S) == 0;
            default -> (szp & FLAG_S) != 0;
        };
    }

    private void add(int v, int carry) {
        int r = a + v + carry;
        ac = ((a ^ v ^ r) & 0x10) != 0;
        cy = r > 0xFF;
        a = r & 0xFF;
        szp = SZP[a];
    }

    /** Subtraction as the 8080 does it: adding the complement; AC is the carry out of bit 3 of that sum. */
    private int sub(int v, int borrow) {
        int r = a - v - borrow;
        ac = ((~(a ^ v ^ r)) & 0x10) != 0;
        cy = r < 0;
        r &= 0xFF;
        szp = SZP[r];
        return r;
    }

    private void alu(int op, int v) {
        switch (op) {
            case 0 -> add(v, 0);                                  // ADD
            case 1 -> add(v, cy ? 1 : 0);                         // ADC
            case 2 -> a = sub(v, 0);                              // SUB
            case 3 -> a = sub(v, cy ? 1 : 0);                     // SBB
            case 4 -> {                                           // ANA
                ac = ((a | v) & 0x08) != 0;
                a &= v;
                cy = false;
                szp = SZP[a];
            }
            case 5 -> {                                           // XRA
                a ^= v;
                ac = false;
                cy = false;
                szp = SZP[a];
            }
            case 6 -> {                                           // ORA
                a |= v;
                ac = false;
                cy = false;
                szp = SZP[a];
            }
            default -> sub(v, 0);                                 // CMP
        }
    }

    private int inr(int v) {
        v = (v + 1) & 0xFF;
        ac = (v & 0x0F) == 0;
        szp = SZP[v];
        return v;
    }

    private int dcr(int v) {
        v = (v - 1) & 0xFF;
        ac = (v & 0x0F) != 0x0F;
        szp = SZP[v];
        return v;
    }

    private void daa() {
        int corr = 0;
        boolean carry = cy;
        int lsb = a & 0x0F;
        int msb = a >> 4;
        if (ac || lsb > 9) {
            corr = 0x06;
        }
        if (cy || msb > 9 || (msb >= 9 && lsb > 9)) {
            corr |= 0x60;
            carry = true;
        }
        add(corr, 0);
        cy = carry;
    }

    // ------------------------------------------------------------------
    // execution
    // ------------------------------------------------------------------

    private int execute(int op) {
        int st = STATES[op];
        switch (op >> 6) {
            case 1 -> {                                           // MOV / HLT
                if (op == 0x76) {
                    halted = true;
                } else {
                    setReg((op >> 3) & 7, reg(op & 7));
                }
                return st;
            }
            case 2 -> {
                alu((op >> 3) & 7, reg(op & 7));
                return st;
            }
            default -> {
            }
        }
        switch (op) {
            case 0x00, 0x08, 0x10, 0x18, 0x20, 0x28, 0x30, 0x38 -> { }               // NOP (and copies)
            case 0x01, 0x11, 0x21, 0x31 -> setRp(op >> 4, next16());                // LXI
            case 0x02 -> bus.write((b << 8) | c, a);                                 // STAX B
            case 0x12 -> bus.write((d << 8) | e, a);                                 // STAX D
            case 0x0A -> a = bus.read((b << 8) | c);                                 // LDAX B
            case 0x1A -> a = bus.read((d << 8) | e);                                 // LDAX D
            case 0x22 -> {                                                           // SHLD
                int adr = next16();
                bus.write(adr, l);
                bus.write((adr + 1) & 0xFFFF, h);
            }
            case 0x2A -> {                                                           // LHLD
                int adr = next16();
                l = bus.read(adr);
                h = bus.read((adr + 1) & 0xFFFF);
            }
            case 0x32 -> bus.write(next16(), a);                                     // STA
            case 0x3A -> a = bus.read(next16());                                     // LDA
            case 0x03, 0x13, 0x23, 0x33 -> setRp(op >> 4, (rp(op >> 4) + 1) & 0xFFFF);   // INX
            case 0x0B, 0x1B, 0x2B, 0x3B -> setRp(op >> 4, (rp(op >> 4) - 1) & 0xFFFF);   // DCX
            case 0x09, 0x19, 0x29, 0x39 -> {                                         // DAD
                int r = ((h << 8) | l) + rp(op >> 4);
                cy = r > 0xFFFF;
                h = (r >> 8) & 0xFF;
                l = r & 0xFF;
            }
            case 0x04, 0x0C, 0x14, 0x1C, 0x24, 0x2C, 0x34, 0x3C -> {
                int r = (op >> 3) & 7;
                setReg(r, inr(reg(r)));
            }
            case 0x05, 0x0D, 0x15, 0x1D, 0x25, 0x2D, 0x35, 0x3D -> {
                int r = (op >> 3) & 7;
                setReg(r, dcr(reg(r)));
            }
            case 0x06, 0x0E, 0x16, 0x1E, 0x26, 0x2E, 0x36, 0x3E -> setReg((op >> 3) & 7, next());   // MVI
            case 0x07 -> {                                                           // RLC
                cy = (a & 0x80) != 0;
                a = ((a << 1) | (cy ? 1 : 0)) & 0xFF;
            }
            case 0x0F -> {                                                           // RRC
                cy = (a & 1) != 0;
                a = (a >> 1) | (cy ? 0x80 : 0);
            }
            case 0x17 -> {                                                           // RAL
                boolean n = (a & 0x80) != 0;
                a = ((a << 1) | (cy ? 1 : 0)) & 0xFF;
                cy = n;
            }
            case 0x1F -> {                                                           // RAR
                boolean n = (a & 1) != 0;
                a = (a >> 1) | (cy ? 0x80 : 0);
                cy = n;
            }
            case 0x27 -> daa();
            case 0x2F -> a ^= 0xFF;                                                  // CMA
            case 0x37 -> cy = true;                                                  // STC
            case 0x3F -> cy = !cy;                                                   // CMC

            case 0xC0, 0xC8, 0xD0, 0xD8, 0xE0, 0xE8, 0xF0, 0xF8 -> {                 // Rcc
                if (cond((op >> 3) & 7)) {
                    pc = pop();
                    st = 11;
                }
            }
            case 0xC1, 0xD1, 0xE1 -> setRp((op >> 4) & 3, pop());                    // POP
            case 0xF1 -> {                                                           // POP PSW
                int v = pop();
                setFlags(v & 0xFF);
                a = v >> 8;
            }
            case 0xC2, 0xCA, 0xD2, 0xDA, 0xE2, 0xEA, 0xF2, 0xFA -> {                 // Jcc
                int adr = next16();
                if (cond((op >> 3) & 7)) {
                    pc = adr;
                }
            }
            case 0xC3, 0xCB -> pc = next16();                                        // JMP
            case 0xC4, 0xCC, 0xD4, 0xDC, 0xE4, 0xEC, 0xF4, 0xFC -> {                 // Ccc
                int adr = next16();
                if (cond((op >> 3) & 7)) {
                    push(pc);
                    pc = adr;
                    st = 17;
                }
            }
            case 0xC5, 0xD5, 0xE5 -> push(rp((op >> 4) & 3));                        // PUSH
            case 0xF5 -> push((a << 8) | getF());                                    // PUSH PSW
            case 0xC6, 0xCE, 0xD6, 0xDE, 0xE6, 0xEE, 0xF6, 0xFE -> alu((op >> 3) & 7, next());
            case 0xC7, 0xCF, 0xD7, 0xDF, 0xE7, 0xEF, 0xF7, 0xFF -> {                 // RST
                push(pc);
                pc = op & 0x38;
            }
            case 0xC9, 0xD9 -> pc = pop();                                           // RET
            case 0xCD, 0xDD, 0xED, 0xFD -> {                                         // CALL
                int adr = next16();
                push(pc);
                pc = adr;
            }
            case 0xD3 -> bus.out(next(), a);                                         // OUT
            case 0xDB -> a = bus.in(next()) & 0xFF;                                  // IN
            case 0xE3 -> {                                                           // XTHL
                int v = bus.readStack(sp) | (bus.readStack((sp + 1) & 0xFFFF) << 8);
                bus.writeStack(sp, l);
                bus.writeStack((sp + 1) & 0xFFFF, h);
                h = v >> 8;
                l = v & 0xFF;
            }
            case 0xE9 -> pc = (h << 8) | l;                                          // PCHL
            case 0xEB -> {                                                           // XCHG
                int t = h;
                h = d;
                d = t;
                t = l;
                l = e;
                e = t;
            }
            case 0xF3 -> inte = false;                                               // DI
            case 0xFB -> {                                                           // EI
                inte = true;
                eiDelay = true;
            }
            case 0xF9 -> sp = (h << 8) | l;                                          // SPHL
            default -> throw new IllegalStateException("opcode " + op);
        }
        return st;
    }

    // ------------------------------------------------------------------
    // registers
    // ------------------------------------------------------------------

    /** The flag byte as PUSH PSW stores it: S Z 0 AC 0 P 1 C. */
    public int getF() {
        return szp | (ac ? FLAG_AC : 0) | 0x02 | (cy ? FLAG_C : 0);
    }

    public void setFlags(int f) {
        szp = f & (FLAG_S | FLAG_Z | FLAG_P);
        ac = (f & FLAG_AC) != 0;
        cy = (f & FLAG_C) != 0;
    }

    public int getA() { return a; }
    public int getB() { return b; }
    public int getC() { return c; }
    public int getD() { return d; }
    public int getE() { return e; }
    public int getH() { return h; }
    public int getL() { return l; }
    public int getBC() { return (b << 8) | c; }
    public int getDE() { return (d << 8) | e; }
    public int getHL() { return (h << 8) | l; }
    public int getPSW() { return (a << 8) | getF(); }
    public int getSP() { return sp; }
    public int getPC() { return pc; }
    public boolean isInte() { return inte; }
    public boolean isHalted() { return halted; }
    public long getStates() { return states; }

    public void setA(int v) { a = v & 0xFF; }
    public void setB(int v) { b = v & 0xFF; }
    public void setC(int v) { c = v & 0xFF; }
    public void setD(int v) { d = v & 0xFF; }
    public void setE(int v) { e = v & 0xFF; }
    public void setH(int v) { h = v & 0xFF; }
    public void setL(int v) { l = v & 0xFF; }
    public void setBC(int v) { setRp(0, v & 0xFFFF); }
    public void setDE(int v) { setRp(1, v & 0xFFFF); }
    public void setHL(int v) { setRp(2, v & 0xFFFF); }
    public void setSP(int v) { sp = v & 0xFFFF; }
    public void setPC(int v) { pc = v & 0xFFFF; }
    public void setInte(boolean on) { inte = on; }
    public void setHalted(boolean h) { halted = h; }
}
