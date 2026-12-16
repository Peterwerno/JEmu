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
package org.jemu.micro.i4004;

import org.jemu.micro.CPU;
import org.jemu.micro.OpCodeException;

/**
 * The Intel 4004 CPU (MCS-4 Assembly Language Programming Manual, 1973).
 * <ul>
 * <li>accumulator A and carry C, 16 index registers R0..R15 of 4 bits
 *     (pairs P0..P7 = R0R1 .. R14R15, the even register is the high nibble)</li>
 * <li>12-bit program counter (byte address in the 4096-byte ROM) and a
 *     3-level address stack; a 4th call overwrites the oldest entry</li>
 * <li>JCN, ISZ, FIN and JIN work in the "current page": the page of the
 *     address after the instruction, so an instruction in the last
 *     bytes of a page reaches into the next page</li>
 * <li>RAM and I/O instructions use the address of the last SRC and the
 *     command line chosen with DCL (see {@link MCS4})</li>
 * </ul>
 * {@link #runNextOpCode()} returns the clock periods: 8 for a one-byte,
 * 16 for a two-byte instruction (one instruction cycle = 8 clocks,
 * 10.8 us at 740 kHz).
 *
 * @author peter
 */
public class Intel4004 implements CPU {

    public static final int CLOCKS_PER_CYCLE = 8;
    public static final int CLOCK_HZ = 740_000;

    protected final MCS4 system;

    protected int pc;
    protected final int[] stack = new int[3];
    protected int sp;
    protected int acc;
    protected int carry;
    protected final int[] reg = new int[16];
    protected int src;              // address of the last SRC
    protected int dcl;              // last DCL value 0..7
    protected boolean testPin;      // level of the TEST input (JCN jumps on "TEST = 0")
    protected long cycles;          // instruction cycles

    public Intel4004() {
        this(new MCS4());
    }

    public Intel4004(MCS4 system) {
        this.system = system;
        reset();
    }

    public final void reset() {
        this.pc = 0;
        this.sp = 0;
        java.util.Arrays.fill(this.stack, 0);
        this.acc = 0;
        this.carry = 0;
        java.util.Arrays.fill(this.reg, 0);
        this.src = 0;
        this.dcl = 0;
        this.testPin = true;
        this.cycles = 0;
    }

    public MCS4 getSystem() { return this.system; }

    // ------------------------------------------------------------------
    // Execution
    // ------------------------------------------------------------------

    @Override
    public int runNextOpCode() throws OpCodeException {
        int op = this.system.readRom(this.pc);
        int lo = op & 0xF;
        switch (op >> 4) {
            case 0x0:                                   // NOP
                if (op != 0x00) {
                    throw new OpCodeException(String.format("Illegal opcode %02X at %03X", op, this.pc));
                }
                return one();

            case 0x1: {                                 // JCN c, a
                int target = page(this.pc + 2) | this.system.readRom(this.pc + 1);
                boolean jump = ((lo & 4) != 0 && this.acc == 0)
                        || ((lo & 2) != 0 && this.carry == 1)
                        || ((lo & 1) != 0 && !this.testPin);
                if ((lo & 8) != 0) {
                    jump = !jump;
                }
                return two(jump ? target : -1);
            }

            case 0x2:
                if ((lo & 1) == 0) {                    // FIM Pp, d
                    int data = this.system.readRom(this.pc + 1);
                    this.reg[lo] = data >> 4;
                    this.reg[lo + 1] = data & 0xF;
                    return two(-1);
                }
                this.src = pair(lo & 0xE);              // SRC Pp
                return one();

            case 0x3:
                if ((lo & 1) == 0) {                    // FIN Pp: ROM byte at P0 in the current page
                    int data = this.system.readRom(page(this.pc + 1) | pair(0));
                    this.reg[lo] = data >> 4;
                    this.reg[lo + 1] = data & 0xF;
                    this.cycles++;                      // FIN takes two cycles
                    this.pc = (this.pc + 1) & 0xFFF;
                    return 2 * CLOCKS_PER_CYCLE;
                }
                this.cycles++;                          // JIN Pp
                this.pc = page(this.pc + 1) | pair(lo & 0xE);
                return CLOCKS_PER_CYCLE;

            case 0x4:                                   // JUN a
                return two(lo << 8 | this.system.readRom(this.pc + 1));

            case 0x5:                                   // JMS a
                push((this.pc + 2) & 0xFFF);
                return two(lo << 8 | this.system.readRom(this.pc + 1));

            case 0x6:                                   // INC Rr
                this.reg[lo] = (this.reg[lo] + 1) & 0xF;
                return one();

            case 0x7: {                                 // ISZ Rr, a
                int target = page(this.pc + 2) | this.system.readRom(this.pc + 1);
                this.reg[lo] = (this.reg[lo] + 1) & 0xF;
                return two(this.reg[lo] != 0 ? target : -1);
            }

            case 0x8:                                   // ADD Rr
                add(this.reg[lo], this.carry);
                return one();

            case 0x9:                                   // SUB Rr: A + ~R + ~C, C = no borrow
                add(this.reg[lo] ^ 0xF, this.carry ^ 1);
                return one();

            case 0xA:                                   // LD Rr
                this.acc = this.reg[lo];
                return one();

            case 0xB: {                                 // XCH Rr
                int t = this.acc;
                this.acc = this.reg[lo];
                this.reg[lo] = t;
                return one();
            }

            case 0xC:                                   // BBL d
                this.acc = lo;
                this.cycles++;
                this.pc = pop();
                return CLOCKS_PER_CYCLE;

            case 0xD:                                   // LDM d
                this.acc = lo;
                return one();

            case 0xE:
                ioAndRam(lo);
                return one();

            default:
                accumulator(op);
                return one();
        }
    }

    private void ioAndRam(int lo) {
        int cm = cmMask();
        switch (lo) {
            case 0x0: this.system.writeRam(cm, this.src, this.acc); break;                // WRM
            case 0x1: this.system.writeRamPort(cm, this.src >> 6, this.acc); break;       // WMP
            case 0x2: this.system.writeRomPort(this.src >> 4, this.acc); break;           // WRR
            case 0x3: break;                                                              // WPM (program RAM 4008/4009: not emulated)
            case 0x4: case 0x5: case 0x6: case 0x7:                                       // WR0..WR3
                this.system.writeStatus(cm, this.src, lo - 4, this.acc);
                break;
            case 0x8:                                                                     // SBM
                add(this.system.readRam(cm, this.src) ^ 0xF, this.carry ^ 1);
                break;
            case 0x9: this.acc = this.system.readRam(cm, this.src); break;                // RDM
            case 0xA: this.acc = this.system.readRomPort(this.src >> 4); break;           // RDR
            case 0xB: add(this.system.readRam(cm, this.src), this.carry); break;          // ADM
            default:                                                                      // RD0..RD3
                this.acc = this.system.readStatus(cm, this.src, lo - 0xC);
                break;
        }
    }

    private void accumulator(int op) throws OpCodeException {
        switch (op & 0xF) {
            case 0x0: this.acc = 0; this.carry = 0; break;                        // CLB
            case 0x1: this.carry = 0; break;                                      // CLC
            case 0x2: add(1, 0); break;                                           // IAC
            case 0x3: this.carry ^= 1; break;                                     // CMC
            case 0x4: this.acc ^= 0xF; break;                                     // CMA
            case 0x5: {                                                           // RAL
                int v = this.acc << 1 | this.carry;
                this.carry = v >> 4;
                this.acc = v & 0xF;
                break;
            }
            case 0x6: {                                                           // RAR
                int c = this.acc & 1;
                this.acc = this.acc >> 1 | this.carry << 3;
                this.carry = c;
                break;
            }
            case 0x7: this.acc = this.carry; this.carry = 0; break;              // TCC
            case 0x8: add(0xF, 0); break;                                         // DAC: C = no borrow
            case 0x9: this.acc = this.carry == 1 ? 10 : 9; this.carry = 0; break; // TCS
            case 0xA: this.carry = 1; break;                                      // STC
            case 0xB:                                                             // DAA
                if (this.carry == 1 || this.acc > 9) {
                    int v = this.acc + 6;
                    if (v > 0xF) {
                        this.carry = 1;                                           // else C stays
                    }
                    this.acc = v & 0xF;
                }
                break;
            case 0xC:                                                             // KBP
                switch (this.acc) {
                    case 0: case 1: case 2: break;
                    case 4: this.acc = 3; break;
                    case 8: this.acc = 4; break;
                    default: this.acc = 0xF; break;
                }
                break;
            case 0xD: this.dcl = this.acc & 7; break;                             // DCL
            default:
                throw new OpCodeException(String.format("Illegal opcode %02X at %03X", op, this.pc));
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private void add(int value, int carryIn) {
        int v = this.acc + value + carryIn;
        this.carry = v >> 4;
        this.acc = v & 0xF;
    }

    private int pair(int even) {
        return this.reg[even] << 4 | this.reg[even + 1];
    }

    private static int page(int address) {
        return address & 0xF00;
    }

    private int one() {
        this.cycles++;
        this.pc = (this.pc + 1) & 0xFFF;
        return CLOCKS_PER_CYCLE;
    }

    /** Two-byte instruction: continue after it, or jump to target (if >= 0). */
    private int two(int target) {
        this.cycles += 2;
        this.pc = target >= 0 ? target & 0xFFF : (this.pc + 2) & 0xFFF;
        return 2 * CLOCKS_PER_CYCLE;
    }

    private void push(int address) {
        this.stack[this.sp] = address;
        this.sp = (this.sp + 1) % this.stack.length;
    }

    private int pop() {
        this.sp = (this.sp + this.stack.length - 1) % this.stack.length;
        return this.stack[this.sp];
    }

    /** The CM-RAM lines chosen with DCL: 0 = line 0, otherwise bit 0..2 = line 1..3. */
    protected int cmMask() {
        return this.dcl == 0 ? 1 : this.dcl << 1;
    }

    // ------------------------------------------------------------------
    // State (tests, debugger, peripherals)
    // ------------------------------------------------------------------

    public int getPC() { return this.pc; }
    public void setPC(int pc) { this.pc = pc & 0xFFF; }
    public int getAcc() { return this.acc; }
    public void setAcc(int value) { this.acc = value & 0xF; }
    public int getCarry() { return this.carry; }
    public void setCarry(int value) { this.carry = value & 1; }
    public int getReg(int r) { return this.reg[r]; }
    public void setReg(int r, int value) { this.reg[r] = value & 0xF; }
    public int getPair(int p) { return pair(p * 2); }
    public void setPair(int p, int value) { this.reg[p * 2] = (value >> 4) & 0xF; this.reg[p * 2 + 1] = value & 0xF; }
    public int getSRC() { return this.src; }
    public void setSRC(int value) { this.src = value & 0xFF; }
    public int getDCL() { return this.dcl; }
    public void setDCL(int value) { this.dcl = value & 7; }
    public boolean getTestPin() { return this.testPin; }
    public void setTestPin(boolean high) { this.testPin = high; }
    public long getCycles() { return this.cycles; }

    /** Stack entry: level 0 = the most recent return address. */
    public int getStack(int level) {
        return this.stack[(this.sp + this.stack.length - 1 - level) % this.stack.length];
    }

    public void setStack(int level, int address) {
        this.stack[(this.sp + this.stack.length - 1 - level) % this.stack.length] = address & 0xFFF;
    }
}
