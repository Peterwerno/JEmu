/*
 * Copyright (C) 2026 Peter Werno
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
package org.jemu.micro.uc2000;

import java.util.function.IntConsumer;

import org.jemu.micro.CPU;

/**
 * Low level emulation of the Seiko UC-2000 CPU (Cal. UW01/UW02) including
 * the peripheral status registers SR0-SR15 (timers, keys, stopwatch, serial
 * interface "ISP" and beeper). Unlike {@link SeikoUC2000}, which emulates the
 * firmware routines in Java, this class runs the original firmware ROM.
 *
 * <ul>
 * <li>32 general registers (4 bit) in 4 banks, current bank CB, additional bank AB</li>
 * <li>12 bit program counter (word address), 3 level hardware stack</li>
 * <li>flags C and Z</li>
 * <li>SR0 collects pending events; WFE waits until SR0 != 0</li>
 * </ul>
 *
 * Behaviour ported from Emulator2000 by azya52 (CC0),
 * https://github.com/azya52/Emulator2000 - instruction set documentation at
 * https://github.com/azya52/seiko/wiki/Instruction-Set
 *
 * @author Peter Werno
 */
public class UC2000Cpu implements CPU {

    public static final int MAIN_FREQ = 32768;
    public static final int STACK_SIZE = 3;

    public static final int KEY_LEFT = 0;
    public static final int KEY_RIGHT = 1;
    public static final int KEY_TRANSMIT = 2;
    public static final int KEY_MODE = 3;

    private static final int SM_DISABLE = 0;
    private static final int SM_ENABLE = 1;
    private static final int SM_STOP = 2;
    private static final int SM_RUN = 3;

    private static final int IM_REGISTERS = 0;
    private static final int IM_DMA = 1;

    private final UC2000Memory memory;
    private final UC2000Lcd lcd;
    private final UC2000Beeper beeper;
    private final IntConsumer transmitter;

    private final int[][] gr = new int[4][32];
    private final int[] sr = new int[16];

    private final int[] stack = new int[STACK_SIZE];
    private int stackDepth = 0;

    private int regPC = 0;
    private int regCB = 0;
    private int regAB = 0;
    private int flagC = 0;
    private int flagZ = 0;
    private int bSA = 0;

    private long counter0 = 0;
    private double counter1 = 0;
    private int stopwatchMode = SM_DISABLE;

    private long ispCounter = 0;
    private int ispMode = IM_REGISTERS;
    private boolean ispTransmitEnable = false;
    private boolean ispReceiveEnable = false;
    private boolean ispTransmit = false;
    private int ispTransmitBuffer = 0;

    private long mcyclesCounter = 0;

    public UC2000Cpu(UC2000Memory memory) {
        this(memory, UC2000Lcd.NONE, UC2000Beeper.NONE, null);
    }

    public UC2000Cpu(UC2000Memory memory, UC2000Lcd lcd, UC2000Beeper beeper, IntConsumer transmitter) {
        this.memory = memory;
        this.lcd = lcd != null ? lcd : UC2000Lcd.NONE;
        this.beeper = beeper != null ? beeper : UC2000Beeper.NONE;
        this.transmitter = transmitter;
    }

    // ------------------------------------------------------------------
    // Execution
    // ------------------------------------------------------------------

    /**
     * Executes one instruction, advances timers, serial interface and LCD.
     *
     * @return the number of machine cycles used (1 machine cycle = 8 clocks)
     */
    @Override
    public int runNextOpCode() {
        int opcode = this.memory.getOpcode(this.regPC);
        int mcycles = execute(opcode);
        this.mcyclesCounter += mcycles;

        timer0(mcycles);
        timer1(mcycles);
        isp(mcycles);
        this.lcd.clock(mcycles);

        return mcycles;
    }

    private int execute(int opcode) {
        switch (opcode >> 10) {
            case 0:  return opADD(opcode);
            case 1:  return opADB(opcode);
            case 2:  return opSUB(opcode);
            case 3:  return opSBB(opcode);
            case 4:  return opADI(opcode);
            case 5:  return opADBI(opcode);
            case 6:  return opSBI(opcode);
            case 7:  return opSBBI(opcode);
            case 8:  return opADM(opcode);
            case 9:  return opADBM(opcode);
            case 10: return opSBM(opcode);
            case 11: return opSBBM(opcode);
            case 12: return opCMP(opcode);
            case 13: return opCPM(opcode);
            case 14: return opCPI(opcode);
            case 15: return ((opcode >> 9) & 0x01) == 0 ? opLCRB(opcode) : opLARB(opcode);
            case 16: return opANDI(opcode);
            case 17: return opORI(opcode);
            case 18: return opXORI(opcode);
            case 19:
                switch ((opcode >> 3) & 0x03) {
                    case 0:  return opINC(opcode);
                    case 1:  return opINCB(opcode);
                    case 2:  return opDEC(opcode);
                    default: return opDECB(opcode);
                }
            case 20: return ((opcode >> 3) & 0x01) == 0 ? opRSHM(opcode) : opLSHM(opcode);
            case 21: return opIN(opcode);
            case 22: return opOUT(opcode);
            case 23: return opOUTI(opcode);
            case 24: return ((opcode >> 4) & 0x01) == 0 ? opPSAM(opcode) : opPLAM(opcode);
            case 25: return ((opcode >> 3) & 0x01) == 0 ? opSTSM(opcode) : opLDSM(opcode);
            case 26: return opSTLM(opcode);
            case 27: return opSTL(opcode);
            case 28:
            case 29: return opPSAI(opcode);
            case 30: return opPLAI(opcode);
            case 31:
                switch ((opcode >> 3) & 0x03) {
                    case 0:  return opSTLS(opcode);
                    case 1:  return opSTLSA(opcode);
                    case 2:  return opSTLI(opcode);
                    default: return opSTLIA(opcode);
                }
            case 32: return opMOV(opcode);
            case 33: return opMOVM(opcode);
            case 34: return opLDI(opcode);
            case 35: return opCLRM(opcode);
            case 36: return opMVAC(opcode);
            case 37: return opMVACM(opcode);
            case 38: return opMVCA(opcode);
            case 39: return opMVCAM(opcode);
            case 40:
            case 41:
            case 42:
            case 43: return opCALL(opcode);
            case 44: return opRET(opcode);
            case 45: return opCPFJR(opcode);
            case 46: return opIJMR(opcode);
            case 47: return opWFE(opcode);
            case 48:
            case 49:
            case 50:
            case 51: return opJMP(opcode);
            case 52: return opJZ(opcode);
            case 53: return opJNZ(opcode);
            case 54: return opJC(opcode);
            case 55: return opJNC(opcode);
            case 56:
            case 57:
            case 58:
            case 59: return opBTJR(opcode);
            default: return opCPJR(opcode);
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /** Every instruction shifts the destination register into the hidden SA buffer. */
    private void shiftBSA(int reg) {
        this.bSA = (this.bSA >> 4) | (this.gr[this.regCB][reg] << 8);
    }

    private void nextPC() {
        this.regPC = (this.regPC + 1) & 0xFFF;
    }

    private static int bit(boolean b) {
        return b ? 1 : 0;
    }

    /** Number of registers of a multi-register operation (1..8). */
    private static int multiLength(int first, int last) {
        return ((last - first) & 0x07) + 1;
    }

    // ------------------------------------------------------------------
    // Arithmetic
    // ------------------------------------------------------------------

    private int opADD(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        int s = opcode & 0x1F;
        int[] r = this.gr[this.regCB];
        shiftBSA(d);
        r[d] += r[s];
        this.flagC = bit(r[d] > 15);
        r[d] &= 0xF;
        nextPC();
        return 1;
    }

    private int opADB(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        int s = opcode & 0x1F;
        int[] r = this.gr[this.regCB];
        shiftBSA(d);
        r[d] += r[s];
        this.flagC = bit(r[d] > 9);
        if (this.flagC != 0) r[d] -= 10;
        r[d] &= 0xF;
        nextPC();
        return 1;
    }

    private int opSUB(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        int s = opcode & 0x1F;
        int[] r = this.gr[this.regCB];
        shiftBSA(d);
        r[d] -= r[s];
        this.flagZ = bit(r[d] == 0);
        this.flagC = bit(r[d] < 0);
        r[d] &= 0xF;
        nextPC();
        return 1;
    }

    private int opSBB(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        int s = opcode & 0x1F;
        int[] r = this.gr[this.regCB];
        shiftBSA(d);
        r[d] -= r[s];
        this.flagZ = bit(r[d] == 0);
        this.flagC = bit(r[d] < 0);
        r[d] -= 6 * this.flagC;
        r[d] &= 0xF;
        nextPC();
        return 1;
    }

    private int opADI(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        int imd = (opcode >> 1) & 0xF;
        int[] r = this.gr[this.regCB];
        shiftBSA(d);
        r[d] += imd;
        this.flagC = bit(r[d] > 15);
        r[d] &= 0xF;
        nextPC();
        return 1;
    }

    private int opADBI(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        int imd = (opcode >> 1) & 0xF;
        int[] r = this.gr[this.regCB];
        shiftBSA(d);
        r[d] += imd;
        this.flagC = bit(r[d] > 9);
        r[d] -= 10 * this.flagC;
        r[d] &= 0xF;
        nextPC();
        return 1;
    }

    private int opSBI(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        int imd = (opcode >> 1) & 0xF;
        int[] r = this.gr[this.regCB];
        shiftBSA(d);
        r[d] -= imd;
        this.flagZ = bit(r[d] == 0);
        this.flagC = bit(r[d] < 0);
        r[d] &= 0xF;
        nextPC();
        return 1;
    }

    private int opSBBI(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        int imd = (opcode >> 1) & 0xF;
        int[] r = this.gr[this.regCB];
        shiftBSA(d);
        r[d] -= imd;
        this.flagZ = bit(r[d] == 0);
        this.flagC = bit(r[d] < 0);
        r[d] -= 6 * this.flagC;
        r[d] &= 0xF;
        nextPC();
        return 1;
    }

    /** Multi-register add/subtract. mode: 0=ADM, 1=ADBM, 2=SBM, 3=SBBM */
    private int multiArith(int opcode, int mode) {
        int first = (opcode >> 5) & 0x1F;
        int last = opcode & 0x1F;
        int pageD = first & 0xF8;
        int pageS = last & 0xF8;
        int[] r = this.gr[this.regCB];
        boolean subtract = mode >= 2;

        this.flagC = 0;
        if (subtract) this.flagZ = 1;

        int len = multiLength(first, last);
        for (int g = first; g < first + len; g++) {
            int d = pageD + (g & 0x07);
            int s = pageS + (g & 0x07);
            shiftBSA(d);
            if (!subtract) {
                r[d] += r[s] + this.flagC;
                if (mode == 0) {
                    this.flagC = bit(r[d] > 15);
                }
                else {
                    this.flagC = bit(r[d] > 9);
                    r[d] -= 10 * this.flagC;
                }
            }
            else {
                r[d] -= r[s] + this.flagC;
                this.flagZ &= bit(r[d] == 0);
                this.flagC = bit(r[d] < 0);
                if (mode == 3) r[d] -= 6 * this.flagC;
            }
            r[d] &= 0xF;
        }
        nextPC();
        return len;
    }

    private int opADM(int opcode)  { return multiArith(opcode, 0); }
    private int opADBM(int opcode) { return multiArith(opcode, 1); }
    private int opSBM(int opcode)  { return multiArith(opcode, 2); }
    private int opSBBM(int opcode) { return multiArith(opcode, 3); }

    private int opCMP(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        int s = opcode & 0x1F;
        int[] r = this.gr[this.regCB];
        shiftBSA(d);
        this.flagZ = bit(r[d] == r[s]);
        this.flagC = bit(r[d] < r[s]);
        nextPC();
        return 1;
    }

    private int opCPM(int opcode) {
        int first = (opcode >> 5) & 0x1F;
        int last = opcode & 0x1F;
        int pageD = first & 0xF8;
        int pageS = last & 0xF8;
        int[] r = this.gr[this.regCB];

        this.flagC = 0;
        this.flagZ = 1;

        int len = multiLength(first, last);
        for (int g = first; g < first + len; g++) {
            int d = pageD + (g & 0x07);
            int s = pageS + (g & 0x07);
            shiftBSA(d);
            this.flagZ &= bit(r[d] == r[s] + this.flagC);
            this.flagC = bit(r[d] < r[s] + this.flagC);
        }
        nextPC();
        return len;
    }

    private int opCPI(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        int imd = (opcode >> 1) & 0x0F;
        int[] r = this.gr[this.regCB];
        shiftBSA(d);
        this.flagZ = bit(r[d] == imd);
        this.flagC = bit(r[d] < imd);
        nextPC();
        return 1;
    }

    private int opLCRB(int opcode) {
        shiftBSA((opcode >> 5) & 0x1F);
        this.regCB = (opcode >> 3) & 0x03;
        nextPC();
        return 1;
    }

    private int opLARB(int opcode) {
        shiftBSA((opcode >> 5) & 0x1F);
        this.regAB = (opcode >> 3) & 0x03;
        nextPC();
        return 1;
    }

    // ------------------------------------------------------------------
    // Logic, increment, shift
    // ------------------------------------------------------------------

    private int opANDI(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        int imd = (opcode >> 1) & 0x0F;
        int[] r = this.gr[this.regCB];
        shiftBSA(d);
        r[d] &= imd;
        this.flagZ = bit(r[d] == 0);
        nextPC();
        return 1;
    }

    private int opORI(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        int imd = (opcode >> 1) & 0x0F;
        shiftBSA(d);
        this.gr[this.regCB][d] |= imd;
        nextPC();
        return 1;
    }

    private int opXORI(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        int imd = (opcode >> 1) & 0x0F;
        shiftBSA(d);
        this.gr[this.regCB][d] ^= imd;
        nextPC();
        return 1;
    }

    /** Multi-register increment/decrement. mode: 0=INC, 1=INCB, 2=DEC, 3=DECB */
    private int multiIncDec(int opcode, int mode) {
        int first = (opcode >> 5) & 0x1F;
        int last = opcode & 0x07;
        int page = first & 0xF8;
        int[] r = this.gr[this.regCB];
        boolean decrement = mode >= 2;

        this.flagC = 1;
        if (decrement) this.flagZ = 1;

        int len = multiLength(first, last);
        for (int g = first; g < first + len; g++) {
            int d = page + (g & 0x07);
            shiftBSA(d);
            if (!decrement) {
                r[d] += this.flagC;
                if (mode == 0) {
                    this.flagC = bit(r[d] > 15);
                }
                else {
                    this.flagC = bit(r[d] > 9);
                    r[d] -= 10 * this.flagC;
                }
            }
            else {
                r[d] -= this.flagC;
                this.flagZ &= bit(r[d] == 0);
                this.flagC = bit(r[d] < 0);
                if (mode == 3) r[d] -= 6 * this.flagC;
            }
            r[d] &= 0xF;
        }
        nextPC();
        return len;
    }

    private int opINC(int opcode)  { return multiIncDec(opcode, 0); }
    private int opINCB(int opcode) { return multiIncDec(opcode, 1); }
    private int opDEC(int opcode)  { return multiIncDec(opcode, 2); }
    private int opDECB(int opcode) { return multiIncDec(opcode, 3); }

    private int opRSHM(int opcode) {
        int first = (opcode >> 5) & 0x1F;
        int last = opcode & 0x07;
        int page = first & 0xF8;
        int[] r = this.gr[this.regCB];

        int len = (last - first) & 0x07;
        for (int g = first + len; g > first; g--) {
            int s = page + ((g - 1) & 0x07);
            int d = page + (g & 0x07);
            shiftBSA(d);
            r[d] = r[s];
        }
        r[first] = 0;
        nextPC();
        return len;
    }

    private int opLSHM(int opcode) {
        int lo = (opcode >> 5) & 0x1F;
        int hi = opcode & 0x07;
        int page = lo & 0xF8;
        int[] r = this.gr[this.regCB];

        int len = (lo - hi) & 0x07;
        for (int g = hi; g < hi + len; g++) {
            int d = page + (g & 0x07);
            int s = page + ((g + 1) & 0x07);
            shiftBSA(d);
            r[d] = r[s];
        }
        r[lo] = 0;
        nextPC();
        return len;
    }

    // ------------------------------------------------------------------
    // I/O (status registers)
    // ------------------------------------------------------------------

    private int opIN(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        shiftBSA(d);
        this.gr[this.regCB][d] = srRead(opcode & 0x0F);
        nextPC();
        return 1;
    }

    private int opOUT(int opcode) {
        int s = (opcode >> 5) & 0x1F;
        shiftBSA(s);
        srWrite(opcode & 0x0F, this.gr[this.regCB][s]);
        nextPC();
        return 1;
    }

    private int opOUTI(int opcode) {
        shiftBSA((opcode >> 5) & 0x1F);
        srWrite(opcode & 0x0F, (opcode >> 6) & 0x0F);
        nextPC();
        return 1;
    }

    // ------------------------------------------------------------------
    // SA / LA addressing, external RAM and LCD transfers
    // ------------------------------------------------------------------

    private int opPSAM(int opcode) {
        int lo = (opcode >> 5) & 0x1F;
        int page = lo & 0x18;
        int hi = page | (opcode & 0x07);

        int len = multiLength(lo, hi);
        for (int g = lo; g < lo + len; g++) {
            shiftBSA(page + (g & 0x07));
        }
        this.memory.setSA(this.bSA);
        nextPC();
        return len;
    }

    private int opPLAM(int opcode) {
        int lo = (opcode >> 5) & 0x1F;
        int hi = (lo & 0x18) | (opcode & 0x07);
        int page = lo & 0xF8;
        int[] r = this.gr[this.regCB];

        int la = 0;
        int len = multiLength(lo, hi);
        for (int g = lo; g < lo + len; g++) {
            int s = page + (g & 0x07);
            shiftBSA(s);
            la = (la >> 4) | (r[s] << 4);
        }
        if (len > 1) {
            this.lcd.setLA(la);
        }
        nextPC();
        return len;
    }

    private int opLDSM(int opcode) {
        int hi = (opcode >> 5) & 0x1F;
        int lo = (hi & 0x18) | (opcode & 0x07);
        int page = hi & 0xF8;
        int[] r = this.gr[this.regCB];

        r[hi] = this.memory.readNibbleExternal();

        int len = multiLength(hi, lo);
        for (int g = hi + 1; g < hi + len; g++) {
            int d = page + (g & 0x07);
            shiftBSA(d);
            r[d] = (this.memory.readExternal() >> 4) & 0x0F;
        }
        nextPC();
        return len;
    }

    private int opSTSM(int opcode) {
        int hi = (opcode >> 5) & 0x1F;
        int lo = (hi & 0x18) | (opcode & 0x07);
        int page = hi & 0xF8;
        int[] r = this.gr[this.regCB];

        int len = multiLength(hi, lo);
        for (int g = hi + 1; g < hi + len; g++) {
            int s = page + (g & 0x07);
            int p = page + ((g - 1) & 0x07);
            shiftBSA(s);
            this.memory.writeExternal((r[s] << 4) | (r[p] & 0x0F));
        }
        nextPC();
        return len;
    }

    private int opSTLM(int opcode) {
        int hi = (opcode >> 5) & 0x1F;
        int lo = (hi & 0x18) | (opcode & 0x07);
        int page = hi & 0xF8;
        int[] r = this.gr[this.regCB];

        int len = multiLength(hi, lo);
        for (int g = hi + 1; g < hi + len; g++) {
            int s = page + (g & 0x07);
            int p = page + ((g - 1) & 0x07);
            shiftBSA(s);
            this.lcd.writeDDRAM((r[s] << 4) | (r[p] & 0x0F));
        }
        nextPC();
        return len;
    }

    private int opSTL(int opcode) {
        int s = (opcode >> 5) & 0x1F;
        shiftBSA(s);
        this.lcd.writeDDRAM(this.gr[this.regCB][s] | 0x30);
        nextPC();
        return 1;
    }

    private int opPSAI(int opcode) {
        shiftBSA((opcode >> 5) & 0x1F);
        this.memory.setSA(opcode);
        nextPC();
        return 1;
    }

    /** 8 bit immediate encoded in bits 9..5 (high part) and 2..0 (low part). */
    private static int imm8(int opcode) {
        return ((opcode >> 2) & 0xF8) | (opcode & 0x07);
    }

    private int opPLAI(int opcode) {
        shiftBSA((opcode >> 5) & 0x1F);
        this.lcd.setLA(imm8(opcode));
        nextPC();
        return 1;
    }

    private int opSTLS(int opcode) {
        shiftBSA((opcode >> 5) & 0x1F);
        this.lcd.writeDDRAM(this.memory.readExternal());
        nextPC();
        return 1;
    }

    private int opSTLSA(int opcode) {
        shiftBSA((opcode >> 5) & 0x1F);
        this.lcd.writeDDRAMaddr(imm8(opcode), this.memory.readExternal());
        nextPC();
        return 1;
    }

    private int opSTLI(int opcode) {
        shiftBSA((opcode >> 5) & 0x1F);
        this.lcd.writeDDRAM(imm8(opcode));
        nextPC();
        return 1;
    }

    private int opSTLIA(int opcode) {
        shiftBSA((opcode >> 5) & 0x1F);
        int imd = imm8(opcode);
        this.lcd.writeDDRAMaddr(imd, imd);
        nextPC();
        return 1;
    }

    // ------------------------------------------------------------------
    // Register transfers
    // ------------------------------------------------------------------

    private int opMOV(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        shiftBSA(d);
        this.gr[this.regCB][d] = this.gr[this.regCB][opcode & 0x1F];
        nextPC();
        return 1;
    }

    /** Multi-register move between banks. */
    private int multiMove(int opcode, int[] dst, int[] src) {
        int first = (opcode >> 5) & 0x1F;
        int last = opcode & 0x1F;
        int pageD = first & 0xF8;
        int pageS = last & 0xF8;

        int len = multiLength(first, last);
        for (int g = first; g < first + len; g++) {
            int d = pageD + (g & 0x07);
            shiftBSA(d);
            dst[d] = src[pageS + (g & 0x07)];
        }
        nextPC();
        return len;
    }

    private int opMOVM(int opcode) {
        return multiMove(opcode, this.gr[this.regCB], this.gr[this.regCB]);
    }

    private int opLDI(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        shiftBSA(d);
        this.gr[this.regCB][d] = (opcode >> 1) & 0x0F;
        nextPC();
        return 1;
    }

    private int opCLRM(int opcode) {
        int first = (opcode >> 5) & 0x1F;
        int last = opcode & 0x1F;
        int page = first & 0xF8;

        int len = multiLength(first, last);
        for (int g = first; g < first + len; g++) {
            int d = page + (g & 0x07);
            shiftBSA(d);
            this.gr[this.regCB][d] = 0;
        }
        nextPC();
        return len;
    }

    private int opMVAC(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        shiftBSA(d);
        this.gr[this.regAB][d] = this.gr[this.regCB][opcode & 0x1F];
        nextPC();
        return 1;
    }

    private int opMVACM(int opcode) {
        return multiMove(opcode, this.gr[this.regAB], this.gr[this.regCB]);
    }

    private int opMVCA(int opcode) {
        int d = (opcode >> 5) & 0x1F;
        shiftBSA(d);
        this.gr[this.regCB][d] = this.gr[this.regAB][opcode & 0x1F];
        nextPC();
        return 1;
    }

    private int opMVCAM(int opcode) {
        return multiMove(opcode, this.gr[this.regCB], this.gr[this.regAB]);
    }

    // ------------------------------------------------------------------
    // Control flow
    // ------------------------------------------------------------------

    private int opCALL(int opcode) {
        shiftBSA((opcode >> 5) & 0x1F);
        if (this.stackDepth == STACK_SIZE) {
            // the oldest return address is lost
            System.arraycopy(this.stack, 1, this.stack, 0, STACK_SIZE - 1);
            this.stackDepth--;
        }
        this.stack[this.stackDepth++] = this.regPC;
        this.regPC = opcode & 0xFFF;
        return 1;
    }

    private int opRET(int opcode) {
        shiftBSA((opcode >> 5) & 0x1F);
        if (this.stackDepth > 0) {
            this.regPC = this.stack[--this.stackDepth];
        }
        nextPC();
        return 1;
    }

    private int opCPFJR(int opcode) {
        int g = (opcode >> 5) & 0x1F;
        shiftBSA(g);
        if (this.gr[this.regCB][g] == 4) this.regPC += opcode & 0x1F;
        nextPC();
        return 1;
    }

    private int opIJMR(int opcode) {
        int g = (opcode >> 5) & 0x1F;
        shiftBSA(g);
        this.regPC += this.gr[this.regCB][g];
        nextPC();
        return 1;
    }

    /** Wait for event: stays on this instruction until SR0 signals an event. */
    private int opWFE(int opcode) {
        shiftBSA((opcode >> 5) & 0x1F);
        if (this.sr[0] != 0) {
            nextPC();
        }
        return 1;
    }

    private int opJMP(int opcode) {
        shiftBSA((opcode >> 5) & 0x1F);
        this.regPC = opcode & 0xFFF;
        return 1;
    }

    private int conditionalJump(int opcode, boolean condition) {
        shiftBSA((opcode >> 5) & 0x1F);
        if (condition) {
            this.regPC = (opcode & 0x03FF) | (this.regPC & 0xC00);
        }
        else {
            nextPC();
        }
        return 1;
    }

    private int opJZ(int opcode)  { return conditionalJump(opcode, this.flagZ != 0); }
    private int opJNZ(int opcode) { return conditionalJump(opcode, this.flagZ == 0); }
    private int opJC(int opcode)  { return conditionalJump(opcode, this.flagC != 0); }
    private int opJNC(int opcode) { return conditionalJump(opcode, this.flagC == 0); }

    private int opBTJR(int opcode) {
        int g = (opcode >> 5) & 0x1F;
        int bitNo = (opcode >> 10) & 0x03;
        shiftBSA(g);
        if ((this.gr[this.regCB][g] & (1 << bitNo)) != 0) this.regPC += opcode & 0x1F;
        nextPC();
        return 1;
    }

    private int opCPJR(int opcode) {
        int g = (opcode >> 5) & 0x1F;
        int value = (opcode >> 10) & 0x03;
        shiftBSA(g);
        if (this.gr[this.regCB][g] == value) this.regPC += opcode & 0x1F;
        nextPC();
        return 1;
    }

    // ------------------------------------------------------------------
    // Status registers
    // ------------------------------------------------------------------

    /**
     * Reads a status register. Reading SR3/SR4 clears them, reading SR15
     * clears bit 0.
     */
    public int srRead(int index) {
        int value = this.sr[index];
        if (index == 3 || index == 4) {
            this.sr[index] = 0;
        }
        if (index == 15) {
            this.sr[15] &= ~0x1;
        }
        return value;
    }

    /** Writes a status register (with the side effects of the hardware). */
    public void srWrite(int index, int value) {
        value &= 0xF;
        switch (index) {
            case 0:
                break;
            case 1:     // acknowledge serial events
                this.sr[1] = 0;
                this.sr[0] &= 0x7;
                break;
            case 2:
                this.sr[2] = 0;
                break;
            case 3:     // serial mode
                this.ispMode = value & 0x1;
                this.ispTransmitEnable = (value & 0x2) != 0;
                break;
            case 4:     // serial receive enable / start transmit
                this.ispReceiveEnable = (value & 0x2) != 0;
                this.ispTransmit = (value & 0x1) != 0;
                break;
            case 5:
                this.ispTransmitBuffer = (this.ispTransmitBuffer & 0x0F) | (value << 4);
                break;
            case 6:
                this.ispTransmitBuffer = (this.ispTransmitBuffer & 0xF0) | value;
                break;
            case 7:     // acknowledge key events
                this.sr[7] = 0;
                this.sr[0] &= 0xB;
                break;
            case 8:
                break;
            case 9:     // acknowledge stopwatch events
                this.sr[9] &= ~(value & 0x7);
                if ((this.sr[9] & 0x7) == 0) {
                    this.sr[0] &= 0xD;
                }
                break;
            case 10:    // stopwatch control
                if ((value & 0x8) != 0) {
                    this.stopwatchMode = SM_DISABLE;
                    this.sr[9] |= 0x8;
                }
                if ((value & 0x4) != 0) {
                    this.stopwatchMode = SM_DISABLE;
                    this.sr[9] &= ~0x8;
                }
                if ((value & 0x2) != 0) {
                    this.sr[10] = 0;
                    this.counter1 = 0;
                    this.stopwatchMode = SM_DISABLE;
                }
                if ((value & 0x1) != 0 && this.stopwatchMode == SM_DISABLE) {
                    this.stopwatchMode = SM_ENABLE;
                }
                break;
            case 11:
                break;
            case 12:    // acknowledge timer events
                this.sr[12] &= ~value;
                if (this.sr[12] == 0) {
                    this.sr[0] &= 0xE;
                }
                break;
            case 13:    // timer event mask
                this.sr[13] = value;
                break;
            case 14:
                this.sr[14] = 0;
                break;
            case 15:    // beeper
                double time = (double)this.mcyclesCounter / MAIN_FREQ;
                if ((value & 0b001) != 0) this.beeper.beep(time);
                if ((value & 0b100) != 0) this.beeper.startTremolo(time);
                if ((value & 0b010) != 0) this.beeper.stopTremolo(time);
                break;
            default:
                break;
        }
    }

    // ------------------------------------------------------------------
    // Timers
    // ------------------------------------------------------------------

    /** True if the counter crossed a multiple of period during the last step. */
    private static boolean crossed(long counter, int period, int mcycles) {
        return counter % period < mcycles;
    }

    private void timer0(int mcycles) {
        this.counter0 += mcycles;
        if (crossed(this.counter0, 128, mcycles) && (this.sr[13] & 0x8) == 0) {
            this.sr[12] |= 0x8;
        }
        if (crossed(this.counter0, 256, mcycles)) {
            if ((this.sr[13] & 0x4) == 0) {
                this.sr[12] |= 0x4;
            }
            this.sr[14] = (this.sr[14] + 1) & 0xF;
        }
        if (crossed(this.counter0, 1024, mcycles) && (this.sr[13] & 0x2) == 0) {
            this.sr[12] |= 0x2;
        }
        if (crossed(this.counter0, 4096, mcycles) && (this.sr[13] & 0x1) == 0) {
            this.sr[12] |= 0x1;
            this.sr[4] = (this.sr[4] + 1) & 0x3;
        }
        if (this.sr[12] != 0) {
            this.sr[0] |= 0x1;
        }
    }

    /** Stopwatch: counts 1/100 s while enabled. */
    private void timer1(int mcycles) {
        if ((this.sr[9] & 0x8) != 0) {
            this.counter1 += mcycles;
            if (this.counter1 > 40.96) {
                this.counter1 -= 40.96;
                this.sr[10] += 1;
                if (this.sr[10] > 9) {
                    this.sr[10] = 0;
                    this.sr[3] = (this.sr[3] + 1) & 0x3;
                    this.sr[9] |= 0x4;
                    this.sr[0] |= 0x2;
                }
            }
        }
    }

    private void timer1StopwatchProcess(int key) {
        if (key == KEY_LEFT) {
            if (this.stopwatchMode == SM_RUN) {
                this.sr[9] |= 0x2;              // split flag
                this.sr[11] = this.sr[10];      // split value
            }
            else if (this.stopwatchMode == SM_STOP) {
                this.sr[9] |= 0x1;              // clear flag
                this.sr[10] = 0;
                this.counter1 = 0;
            }
            this.sr[0] |= 0x2;
        }
        if (key == KEY_RIGHT) {
            if (this.stopwatchMode == SM_RUN) {
                this.stopwatchMode = SM_STOP;
                this.sr[9] &= ~0x8;
            }
            else {
                this.stopwatchMode = SM_RUN;
                this.sr[9] |= 0x8;
                this.sr[0] |= 0x2;
            }
        }
    }

    // ------------------------------------------------------------------
    // Serial interface (ISP)
    // ------------------------------------------------------------------

    private void isp(int mcycles) {
        this.ispCounter += mcycles;
        if (crossed(this.ispCounter, 24, mcycles) && this.ispTransmit && this.ispTransmitEnable) {
            if (this.ispMode == IM_DMA) {
                this.ispTransmitBuffer = this.memory.readExternal();
                if ((this.memory.getSA() & 0xFF) == 0) {
                    this.sr[1] |= 0x8;
                    this.sr[0] |= 0x8;
                    this.ispTransmit = false;
                }
            }
            else {
                this.sr[1] |= 0x4;
                this.sr[0] |= 0x8;
                this.ispTransmit = false;
            }
            if (this.transmitter != null) {
                this.transmitter.accept(this.ispTransmitBuffer);
            }
            if (this.ispReceiveEnable) {
                this.sr[5] = (this.ispTransmitBuffer >> 4) & 0x0F;
                this.sr[6] = this.ispTransmitBuffer & 0x0F;
            }
        }
    }

    /** A byte arrives on the serial interface (e.g. from a UC-2100 keyboard). */
    public void ispReceive(int data) {
        if (!this.ispReceiveEnable) return;
        this.sr[5] = (data >> 4) & 0x0F;
        this.sr[6] = data & 0x0F;
        if (this.ispMode == IM_DMA) {
            if (!this.ispTransmitEnable) {
                this.memory.writeExternal(data);
                if ((this.memory.getSA() & 0xFF) == 0) {
                    this.sr[1] |= 0x2;
                    this.sr[0] |= 0x8;
                }
            }
        }
        else {
            this.sr[1] |= 0x1;
            this.sr[1] |= this.ispTransmitEnable ? 0x4 : 0x1;
            this.sr[0] |= 0x8;
        }
    }

    // ------------------------------------------------------------------
    // Keys
    // ------------------------------------------------------------------

    public void pressKey(int key) {
        this.sr[7] |= 1 << key;
        this.sr[8] |= 1 << key;
        this.sr[0] |= 0x4;
        if (this.stopwatchMode != SM_DISABLE) {
            timer1StopwatchProcess(key);
        }
    }

    public void releaseKey(int key) {
        this.sr[8] &= ~(1 << key);
    }

    // ------------------------------------------------------------------
    // State access (debugger, tests)
    // ------------------------------------------------------------------

    public UC2000Memory getMemory() { return this.memory; }

    public int getPC() { return this.regPC; }
    public void setPC(int value) { this.regPC = value & 0xFFF; }

    public int getCB() { return this.regCB; }
    public void setCB(int value) { this.regCB = value & 0x3; }

    public int getAB() { return this.regAB; }
    public void setAB(int value) { this.regAB = value & 0x3; }

    public int getFlagC() { return this.flagC; }
    public void setFlagC(int value) { this.flagC = value & 0x1; }

    public int getFlagZ() { return this.flagZ; }
    public void setFlagZ(int value) { this.flagZ = value & 0x1; }

    public int getGR(int bank, int index) { return this.gr[bank][index]; }
    public void setGR(int bank, int index, int value) { this.gr[bank][index] = value & 0xF; }

    /** Raw status register value without read side effects. */
    public int getSR(int index) { return this.sr[index]; }

    public int getStackDepth() { return this.stackDepth; }
    public int getStack(int level) { return this.stack[level]; }

    public long getMachineCycles() { return this.mcyclesCounter; }
}
