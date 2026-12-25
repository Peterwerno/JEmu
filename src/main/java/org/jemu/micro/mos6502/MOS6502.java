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
package org.jemu.micro.mos6502;

import org.jemu.micro.CPU;
import org.jemu.micro.mos6502.M6502Opcodes.Mode;

/**
 * The MOS 6502 (NMOS), the CPU of the Apple II, the Commodore PET, VIC-20
 * and (as 6510) C64, the Atari 2600 (as 6507) and many more.
 * <p>
 * All 256 opcodes including the undocumented ones, the decimal mode with
 * the NMOS flag behaviour, IRQ (level) and NMI (edge) with the interrupt
 * delay of CLI/SEI/PLP. Every bus cycle is a call of the bus in the order
 * of the real chip, including the dummy reads and the double write of
 * read-modify-write instructions, so the cycle count is exact and devices
 * see what they would see on a real machine.
 */
public class MOS6502 implements CPU {

    public static final int FLAG_C = 0x01;
    public static final int FLAG_Z = 0x02;
    public static final int FLAG_I = 0x04;
    public static final int FLAG_D = 0x08;
    public static final int FLAG_B = 0x10;
    public static final int FLAG_U = 0x20;
    public static final int FLAG_V = 0x40;
    public static final int FLAG_N = 0x80;

    /** The magic constant of the unstable ANE and LXA opcodes. */
    public static final int MAGIC = 0xEE;

    private enum Op {
        ADC, AND, ASL, BCC, BCS, BEQ, BIT, BMI, BNE, BPL, BRK, BVC, BVS, CLC, CLD, CLI, CLV, CMP,
        CPX, CPY, DEC, DEX, DEY, EOR, INC, INX, INY, JMP, JSR, LDA, LDX, LDY, LSR, NOP, ORA, PHA,
        PHP, PLA, PLP, ROL, ROR, RTI, RTS, SBC, SEC, SED, SEI, STA, STX, STY, TAX, TAY, TSX, TXA,
        TXS, TYA,
        SLO, RLA, SRE, RRA, SAX, LAX, DCP, ISC, ANC, ALR, ARR, ANE, LXA, SBX, LAS, SHA, SHX, SHY,
        TAS, JAM
    }

    private static final Op[] OPS = new Op[256];
    private static final Mode[] MODES = M6502Opcodes.MODE;

    static {
        for (int i = 0; i < 256; i++) {
            OPS[i] = Op.valueOf(M6502Opcodes.MNEMONIC[i]);
        }
    }

    protected int a, x, y, s, p, pc;
    protected long cycles;
    protected boolean jammed;
    protected M6502Bus bus;

    private boolean irqLine;
    private boolean nmiPending;
    /** The I flag as seen by the interrupt poll at the end of the last instruction. */
    private boolean pollI = true;
    private boolean decimalEnabled = true;
    private int lxaMagic = MAGIC;
    /** Address of the last executed instruction (-1: an interrupt was taken). */
    private int lastInstruction = -1;

    public MOS6502() {
        this(new M6502RamBus());
    }

    public MOS6502(M6502Bus bus) {
        this.bus = bus;
        p = FLAG_U | FLAG_B | FLAG_I;
        s = 0xFD;
    }

    public M6502Bus getBus() {
        return bus;
    }

    public void setBus(M6502Bus bus) {
        this.bus = bus;
    }

    /**
     * The decimal mode can be switched off (the Ricoh 2A03 of the NES has
     * the D flag but no decimal arithmetic).
     */
    public void setDecimalEnabled(boolean enabled) {
        this.decimalEnabled = enabled;
    }

    /**
     * The constant LXA (opcode AB) ORs into A, which differs between chips:
     * EE on most 6502/6510, FF on the NES's 2A03.
     */
    public void setLxaMagic(int magic) {
        this.lxaMagic = magic & 0xFF;
    }

    /**
     * Reset: 7 cycles (three dummy stack reads), S decreases by 3, I is set,
     * PC from the vector at 0xFFFC.
     */
    public void reset() {
        jammed = false;
        nmiPending = false;
        rd(pc);
        rd(pc);
        rd(0x100 | s);
        s = (s - 1) & 0xFF;
        rd(0x100 | s);
        s = (s - 1) & 0xFF;
        rd(0x100 | s);
        s = (s - 1) & 0xFF;
        p |= FLAG_I | FLAG_U;
        pollI = true;
        int lo = rd(0xFFFC);
        pc = lo | (rd(0xFFFD) << 8);
    }

    /** Sets the level of the /IRQ input (true = interrupt requested). */
    public void setIrqLine(boolean active) {
        irqLine = active;
    }

    public boolean isIrqLine() {
        return irqLine;
    }

    /** The /SO input (set overflow): a falling edge sets V - the 1541 signals "byte ready" this way. */
    public void setOverflow() {
        p |= FLAG_V;
    }

    /** Triggers a non-maskable interrupt (falling edge of /NMI). */
    public void nmi() {
        nmiPending = true;
    }

    // ------------------------------------------------------------------
    // execution
    // ------------------------------------------------------------------

    /**
     * Executes one instruction, or takes an interrupt.
     *
     * @return the number of cycles
     */
    @Override
    public int runNextOpCode() {
        long start = cycles;
        if (jammed) {
            rd(0xFFFF);
            return 1;
        }
        lastInstruction = -1;
        if (nmiPending) {
            nmiPending = false;
            interrupt(0xFFFA);
        } else if (irqLine && !pollI) {
            interrupt(0xFFFE);
        } else {
            lastInstruction = pc;
            int op = rd(pc);
            pc = (pc + 1) & 0xFFFF;
            boolean iBefore = (p & FLAG_I) != 0;
            execute(op);
            // CLI, SEI and PLP change I after the interrupt poll
            pollI = (op == 0x58 || op == 0x78 || op == 0x28) ? iBefore : (p & FLAG_I) != 0;
        }
        return (int) (cycles - start);
    }

    /** Runs at least the given number of cycles. */
    public long run(long minCycles) {
        long done = 0;
        while (done < minCycles) {
            done += runNextOpCode();
        }
        return done;
    }

    private void interrupt(int vector) {
        rd(pc);
        rd(pc);
        push(pc >> 8);
        push(pc & 0xFF);
        push((p & ~FLAG_B) | FLAG_U);
        p |= FLAG_I;
        pollI = true;
        int lo = rd(vector);
        pc = lo | (rd(vector + 1) << 8);
    }

    private int rd(int address) {
        cycles++;
        return bus.read(address & 0xFFFF);
    }

    private void wr(int address, int value) {
        cycles++;
        bus.write(address & 0xFFFF, value & 0xFF);
    }

    private int fetch() {
        int v = rd(pc);
        pc = (pc + 1) & 0xFFFF;
        return v;
    }

    private void push(int value) {
        wr(0x100 | s, value);
        s = (s - 1) & 0xFF;
    }

    private int pull() {
        s = (s + 1) & 0xFF;
        return rd(0x100 | s);
    }

    private void setNZ(int v) {
        p = (p & ~(FLAG_N | FLAG_Z)) | (v & FLAG_N) | (v == 0 ? FLAG_Z : 0);
    }

    private void setC(boolean c) {
        p = c ? p | FLAG_C : p & ~FLAG_C;
    }

    // ------------------------------------------------------------------
    // addressing: each method does the bus cycles of the real chip
    // ------------------------------------------------------------------

    /** Address of a read operand (page crossing costs a dummy read). */
    private int readAddress(Mode mode) {
        switch (mode) {
            case ZP:
                return fetch();
            case ZPX:
                return zpIndexed(x);
            case ZPY:
                return zpIndexed(y);
            case ABS:
                return fetch() | (fetch() << 8);
            case ABX:
                return absIndexed(x, false);
            case ABY:
                return absIndexed(y, false);
            case IZX:
                return indexedIndirect();
            case IZY:
                return indirectIndexed(false);
            default:
                throw new IllegalStateException(mode.name());
        }
    }

    /** Address for a write or read-modify-write: indexed modes always do the dummy read. */
    private int writeAddress(Mode mode) {
        switch (mode) {
            case ABX:
                return absIndexed(x, true);
            case ABY:
                return absIndexed(y, true);
            case IZY:
                return indirectIndexed(true);
            default:
                return readAddress(mode);
        }
    }

    private int zpIndexed(int index) {
        int base = fetch();
        rd(base);
        return (base + index) & 0xFF;
    }

    private int absIndexed(int index, boolean alwaysDummy) {
        int lo = fetch();
        int hi = fetch();
        int low = lo + index;
        if (alwaysDummy || low > 0xFF) {
            rd((hi << 8) | (low & 0xFF));
        }
        return ((hi << 8) + low) & 0xFFFF;
    }

    private int indexedIndirect() {
        int ptr = fetch();
        rd(ptr);
        ptr = (ptr + x) & 0xFF;
        int lo = rd(ptr);
        return lo | (rd((ptr + 1) & 0xFF) << 8);
    }

    private int indirectIndexed(boolean alwaysDummy) {
        int ptr = fetch();
        int lo = rd(ptr);
        int hi = rd((ptr + 1) & 0xFF);
        int low = lo + y;
        if (alwaysDummy || low > 0xFF) {
            rd((hi << 8) | (low & 0xFF));
        }
        return ((hi << 8) + low) & 0xFFFF;
    }

    /** Reads the operand of a read instruction (immediate or memory). */
    private int operand(Mode mode) {
        return mode == Mode.IMM ? fetch() : rd(readAddress(mode));
    }

    // ------------------------------------------------------------------
    // the instructions
    // ------------------------------------------------------------------

    private void execute(int op) {
        Mode mode = MODES[op];
        switch (OPS[op]) {
            // ---- loads, stores, transfers
            case LDA: a = operand(mode); setNZ(a); break;
            case LDX: x = operand(mode); setNZ(x); break;
            case LDY: y = operand(mode); setNZ(y); break;
            case STA: wr(writeAddress(mode), a); break;
            case STX: wr(writeAddress(mode), x); break;
            case STY: wr(writeAddress(mode), y); break;
            case TAX: rd(pc); x = a; setNZ(x); break;
            case TAY: rd(pc); y = a; setNZ(y); break;
            case TXA: rd(pc); a = x; setNZ(a); break;
            case TYA: rd(pc); a = y; setNZ(a); break;
            case TSX: rd(pc); x = s; setNZ(x); break;
            case TXS: rd(pc); s = x; break;

            // ---- arithmetic and logic
            case ORA: a |= operand(mode); setNZ(a); break;
            case AND: a &= operand(mode); setNZ(a); break;
            case EOR: a ^= operand(mode); setNZ(a); break;
            case ADC: adc(operand(mode)); break;
            case SBC: sbc(operand(mode)); break;
            case CMP: compare(a, operand(mode)); break;
            case CPX: compare(x, operand(mode)); break;
            case CPY: compare(y, operand(mode)); break;
            case BIT: {
                int v = operand(mode);
                p = (p & ~(FLAG_N | FLAG_V | FLAG_Z)) | (v & (FLAG_N | FLAG_V)) | ((a & v) == 0 ? FLAG_Z : 0);
                break;
            }
            case INX: rd(pc); x = (x + 1) & 0xFF; setNZ(x); break;
            case INY: rd(pc); y = (y + 1) & 0xFF; setNZ(y); break;
            case DEX: rd(pc); x = (x - 1) & 0xFF; setNZ(x); break;
            case DEY: rd(pc); y = (y - 1) & 0xFF; setNZ(y); break;

            // ---- read-modify-write
            case ASL: case LSR: case ROL: case ROR: case INC: case DEC:
            case SLO: case RLA: case SRE: case RRA: case DCP: case ISC:
                if (mode == Mode.ACC) {
                    rd(pc);
                    a = modify(OPS[op], a);
                } else {
                    int addr = writeAddress(mode);
                    int v = rd(addr);
                    wr(addr, v);
                    wr(addr, modify(OPS[op], v));
                }
                break;

            // ---- flags
            case CLC: rd(pc); p &= ~FLAG_C; break;
            case SEC: rd(pc); p |= FLAG_C; break;
            case CLI: rd(pc); p &= ~FLAG_I; break;
            case SEI: rd(pc); p |= FLAG_I; break;
            case CLV: rd(pc); p &= ~FLAG_V; break;
            case CLD: rd(pc); p &= ~FLAG_D; break;
            case SED: rd(pc); p |= FLAG_D; break;

            // ---- branches
            case BPL: branch((p & FLAG_N) == 0); break;
            case BMI: branch((p & FLAG_N) != 0); break;
            case BVC: branch((p & FLAG_V) == 0); break;
            case BVS: branch((p & FLAG_V) != 0); break;
            case BCC: branch((p & FLAG_C) == 0); break;
            case BCS: branch((p & FLAG_C) != 0); break;
            case BNE: branch((p & FLAG_Z) == 0); break;
            case BEQ: branch((p & FLAG_Z) != 0); break;

            // ---- jumps and the stack
            case JMP:
                if (mode == Mode.ABS) {
                    int lo = fetch();
                    pc = lo | (rd(pc) << 8);
                } else {
                    int lo = fetch();
                    int ptr = lo | (fetch() << 8);
                    int target = rd(ptr);
                    // the famous bug: the pointer does not cross a page
                    pc = target | (rd((ptr & 0xFF00) | ((ptr + 1) & 0xFF)) << 8);
                }
                break;
            case JSR: {
                int lo = fetch();
                rd(0x100 | s);
                push(pc >> 8);
                push(pc & 0xFF);
                pc = lo | (rd(pc) << 8);
                break;
            }
            case RTS: {
                rd(pc);
                rd(0x100 | s);
                int lo = pull();
                pc = lo | (pull() << 8);
                rd(pc);
                pc = (pc + 1) & 0xFFFF;
                break;
            }
            case RTI: {
                rd(pc);
                rd(0x100 | s);
                p = (pull() & ~FLAG_B) | FLAG_U;
                int lo = pull();
                pc = lo | (pull() << 8);
                break;
            }
            case BRK:
                fetch(); // the padding byte
                push(pc >> 8);
                push(pc & 0xFF);
                push(p | FLAG_B | FLAG_U);
                p |= FLAG_I;
                pc = rd(0xFFFE) | (rd(0xFFFF) << 8);
                break;
            case PHA: rd(pc); push(a); break;
            case PHP: rd(pc); push(p | FLAG_B | FLAG_U); break;
            case PLA: rd(pc); rd(0x100 | s); a = pull(); setNZ(a); break;
            case PLP: rd(pc); rd(0x100 | s); p = (pull() & ~FLAG_B) | FLAG_U; break;

            case NOP:
                if (mode == Mode.IMP) {
                    rd(pc);
                } else {
                    operand(mode);
                }
                break;

            // ---- undocumented
            case SAX: wr(writeAddress(mode), a & x); break;
            case LAX: a = operand(mode); x = a; setNZ(a); break;
            case ANC: a &= fetch(); setNZ(a); setC((a & 0x80) != 0); break;
            case ALR: a &= fetch(); setC((a & 1) != 0); a >>= 1; setNZ(a); break;
            case ARR: arr(fetch()); break;
            case ANE: a = (a | MAGIC) & x & fetch(); setNZ(a); break;
            case LXA: a = (a | lxaMagic) & fetch(); x = a; setNZ(a); break;
            case SBX: {
                int t = (a & x) - fetch();
                setC(t >= 0);
                x = t & 0xFF;
                setNZ(x);
                break;
            }
            case LAS: {
                int v = rd(readAddress(mode)) & s;
                a = v;
                x = v;
                s = v;
                setNZ(v);
                break;
            }
            case SHA: storeHigh(mode, a & x); break;
            case SHX: storeHigh(mode, x); break;
            case SHY: storeHigh(mode, y); break;
            case TAS: s = a & x; storeHigh(mode, s); break;
            case JAM:
                jammed = true;
                rd(pc);
                break;
            default:
                throw new IllegalStateException("opcode " + op);
        }
    }

    private int modify(Op op, int v) {
        switch (op) {
            case ASL: setC((v & 0x80) != 0); v = (v << 1) & 0xFF; break;
            case LSR: setC((v & 1) != 0); v >>= 1; break;
            case ROL: {
                int c = p & FLAG_C;
                setC((v & 0x80) != 0);
                v = ((v << 1) | c) & 0xFF;
                break;
            }
            case ROR: {
                int c = p & FLAG_C;
                setC((v & 1) != 0);
                v = (v >> 1) | (c << 7);
                break;
            }
            case INC: v = (v + 1) & 0xFF; break;
            case DEC: v = (v - 1) & 0xFF; break;
            case SLO: v = modify(Op.ASL, v); a |= v; setNZ(a); return v;
            case RLA: v = modify(Op.ROL, v); a &= v; setNZ(a); return v;
            case SRE: v = modify(Op.LSR, v); a ^= v; setNZ(a); return v;
            case RRA: v = modify(Op.ROR, v); adc(v); return v;
            case DCP: v = (v - 1) & 0xFF; compare(a, v); return v;
            case ISC: v = (v + 1) & 0xFF; sbc(v); return v;
            default: throw new IllegalStateException(op.name());
        }
        setNZ(v);
        return v;
    }

    private void branch(boolean taken) {
        int offset = (byte) fetch();
        if (!taken) {
            return;
        }
        rd(pc);
        int target = (pc + offset) & 0xFFFF;
        if ((target & 0xFF00) != (pc & 0xFF00)) {
            rd((pc & 0xFF00) | (target & 0xFF));
        }
        pc = target;
    }

    private void compare(int reg, int v) {
        int t = reg - v;
        setC(t >= 0);
        setNZ(t & 0xFF);
    }

    private void adc(int v) {
        int c = p & FLAG_C;
        if ((p & FLAG_D) == 0 || !decimalEnabled) {
            int sum = a + v + c;
            p &= ~(FLAG_V | FLAG_C);
            if ((~(a ^ v) & (a ^ sum) & 0x80) != 0) {
                p |= FLAG_V;
            }
            if (sum > 0xFF) {
                p |= FLAG_C;
            }
            a = sum & 0xFF;
            setNZ(a);
            return;
        }
        // NMOS decimal mode: Z from the binary sum, N and V before the high adjustment
        int binary = (a + v + c) & 0xFF;
        int al = (a & 0x0F) + (v & 0x0F) + c;
        if (al >= 0x0A) {
            al = ((al + 0x06) & 0x0F) + 0x10;
        }
        int sum = (a & 0xF0) + (v & 0xF0) + al;
        p &= ~(FLAG_N | FLAG_V | FLAG_Z | FLAG_C);
        p |= sum & FLAG_N;
        if ((~(a ^ v) & (a ^ sum) & 0x80) != 0) {
            p |= FLAG_V;
        }
        if (binary == 0) {
            p |= FLAG_Z;
        }
        if (sum >= 0xA0) {
            sum += 0x60;
        }
        if (sum >= 0x100) {
            p |= FLAG_C;
        }
        a = sum & 0xFF;
    }

    private void sbc(int v) {
        int c = p & FLAG_C;
        int diff = a - v - (1 - c);
        // flags as in binary mode, also in decimal mode
        int flags = p & ~(FLAG_N | FLAG_V | FLAG_Z | FLAG_C);
        if (((a ^ v) & (a ^ diff) & 0x80) != 0) {
            flags |= FLAG_V;
        }
        if (diff >= 0) {
            flags |= FLAG_C;
        }
        flags |= diff & FLAG_N;
        if ((diff & 0xFF) == 0) {
            flags |= FLAG_Z;
        }
        if ((p & FLAG_D) == 0 || !decimalEnabled) {
            a = diff & 0xFF;
        } else {
            int al = (a & 0x0F) - (v & 0x0F) + c - 1;
            if (al < 0) {
                al = ((al - 0x06) & 0x0F) - 0x10;
            }
            int res = (a & 0xF0) - (v & 0xF0) + al;
            if (res < 0) {
                res -= 0x60;
            }
            a = res & 0xFF;
        }
        p = flags;
    }

    private void arr(int v) {
        int t = a & v;
        int c = p & FLAG_C;
        a = (t >> 1) | (c << 7);
        p &= ~(FLAG_N | FLAG_V | FLAG_Z | FLAG_C);
        p |= (c << 7) | (a == 0 ? FLAG_Z : 0);
        if ((p & FLAG_D) == 0 || !decimalEnabled) {
            if ((a & 0x40) != 0) {
                p |= FLAG_C;
            }
            if ((((a >> 6) ^ (a >> 5)) & 1) != 0) {
                p |= FLAG_V;
            }
            return;
        }
        if (((t ^ a) & 0x40) != 0) {
            p |= FLAG_V;
        }
        int lo = t & 0x0F;
        int hi = t >> 4;
        if (lo + (lo & 1) > 5) {
            a = (a & 0xF0) | ((a + 6) & 0x0F);
        }
        if (hi + (hi & 1) > 5) {
            p |= FLAG_C;
            a = (a + 0x60) & 0xFF;
        }
    }

    /**
     * SHA, SHX, SHY, TAS: store value AND (high byte of the base address + 1);
     * if the index crosses a page, that value also becomes the high byte of
     * the address.
     */
    private void storeHigh(Mode mode, int reg) {
        int hi;
        int lo;
        int index = mode == Mode.ABX ? x : y;
        if (mode == Mode.IZY) {
            int ptr = fetch();
            lo = rd(ptr);
            hi = rd((ptr + 1) & 0xFF);
        } else {
            lo = fetch();
            hi = fetch();
        }
        int low = lo + index;
        rd((hi << 8) | (low & 0xFF));
        int value = reg & ((hi + 1) & 0xFF);
        int addr = ((hi << 8) + low) & 0xFFFF;
        if (low > 0xFF) {
            addr = (value << 8) | (addr & 0xFF);
        }
        wr(addr, value);
    }

    // ------------------------------------------------------------------
    // registers
    // ------------------------------------------------------------------

    public int getA() { return a; }
    public int getX() { return x; }
    public int getY() { return y; }
    public int getS() { return s; }
    public int getP() { return p; }
    public int getPC() { return pc; }
    public long getCycles() { return cycles; }
    public boolean isJammed() { return jammed; }

    /**
     * Address of the instruction executed by the last {@link #runNextOpCode()}
     * (where SYNC was high), or -1 if it took an interrupt instead.
     */
    public int getLastInstruction() { return lastInstruction; }

    public void setA(int v) { a = v & 0xFF; }
    public void setX(int v) { x = v & 0xFF; }
    public void setY(int v) { y = v & 0xFF; }
    public void setS(int v) { s = v & 0xFF; }
    public void setP(int v) { p = v & 0xFF; pollI = (p & FLAG_I) != 0; }
    public void setPC(int v) { pc = v & 0xFFFF; }
    public void setCycles(long v) { cycles = v; }
    public void setJammed(boolean v) { jammed = v; }
}
