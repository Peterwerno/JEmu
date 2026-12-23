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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Tests of the 6809 core: cycle counts from the datasheet, arithmetic and
 * flags, the stack, TFR/EXG, and the interrupts with CWAI and SYNC.
 */
public class M6809Test {

    private final int[] mem = new int[0x10000];
    private int busCycles;
    private final M6809 cpu = new M6809(new M6809Bus() {
        @Override
        public int read(int address) {
            busCycles++;
            return mem[address];
        }

        @Override
        public void write(int address, int value) {
            busCycles++;
            mem[address] = value;
        }

        @Override
        public void idle() {
            busCycles++;
        }
    });

    private void load(int at, int... code) {
        for (int i = 0; i < code.length; i++) {
            mem[at + i] = code[i];
        }
    }

    private int step(int... code) {
        load(0x1000, code);
        cpu.setPC(0x1000);
        return cpu.runNextOpCode();
    }

    @Test
    public void cyclesAsInTheDatasheet() {
        cpu.setS(0x8000);
        cpu.setU(0x7000);
        cpu.setX(0x2000);
        cpu.setY(0x3000);
        assertEquals(2, step(0x12));                    // NOP
        assertEquals(2, step(0x86, 0x12));              // LDA #
        assertEquals(4, step(0x96, 0x10));              // LDA <
        assertEquals(5, step(0xB6, 0x20, 0x00));        // LDA >
        assertEquals(4, step(0xA6, 0x84));              // LDA ,X
        assertEquals(5, step(0xA6, 0x01));              // LDA 1,X (5 bit)
        assertEquals(5, step(0xA6, 0x88, 0x40));        // LDA 64,X
        assertEquals(8, step(0xA6, 0x89, 0x01, 0x00));  // LDA 256,X
        assertEquals(6, step(0xA6, 0x80));              // LDA ,X+
        assertEquals(7, step(0xA6, 0x81));              // LDA ,X++
        assertEquals(8, step(0xA6, 0x8B));              // LDA D,X
        assertEquals(10, step(0xA6, 0x91));             // LDA [,X++]
        assertEquals(9, step(0xA6, 0x9F, 0x20, 0x00));  // LDA [$2000]
        assertEquals(3, step(0xCC, 0x12, 0x34));        // LDD #
        assertEquals(4, step(0xC3, 0x12, 0x34));        // ADDD #
        assertEquals(4, step(0x10, 0x8E, 0, 0));        // LDY #
        assertEquals(5, step(0x10, 0x83, 0, 0));        // CMPD #
        assertEquals(6, step(0x0C, 0x10));              // INC <
        assertEquals(7, step(0x7C, 0x20, 0x00));        // INC >
        assertEquals(3, step(0x0E, 0x10));              // JMP <
        assertEquals(4, step(0x7E, 0x20, 0x00));        // JMP >
        assertEquals(3, step(0x20, 0x00));              // BRA
        assertEquals(5, step(0x10, 0x21, 0, 0));        // LBRN
        assertEquals(6, step(0x10, 0x26, 0, 0));        // LBNE taken (Z clear)
        assertEquals(7, step(0x8D, 0x00));              // BSR
        assertEquals(8, step(0xBD, 0x20, 0x00));        // JSR >
        assertEquals(5, step(0x39));                    // RTS
        assertEquals(9, step(0x34, 0x0F));              // PSHS CC,A,B,DP
        assertEquals(9, step(0x35, 0x0F));              // PULS CC,A,B,DP
        assertEquals(11, step(0x3D));                   // MUL
        assertEquals(8, step(0x1E, 0x89));              // EXG A,B
        assertEquals(6, step(0x1F, 0x12));              // TFR X,Y
        assertEquals(3, step(0x3A));                    // ABX
        cpu.setPC(0);
        assertEquals(busCycles, cpu.getCycles());       // every cycle went over the bus
        assertEquals(19, step(0x3F));                   // SWI
        assertEquals(20, step(0x10, 0x3F));             // SWI2
        assertEquals(20, step(0x11, 0x3F));             // SWI3
    }

    @Test
    public void arithmeticAndFlags() {
        cpu.setCC(0);
        step(0x86, 0x7F);                               // LDA #$7F
        step(0x8B, 0x01);                               // ADDA #1
        assertEquals(0x80, cpu.getA());
        int cc = cpu.getCC();
        assertTrue((cc & M6809.CC_V) != 0 && (cc & M6809.CC_N) != 0 && (cc & M6809.CC_H) != 0);
        step(0x80, 0x81);                               // SUBA #$81 -> $FF, borrow
        assertEquals(0xFF, cpu.getA());
        assertTrue((cpu.getCC() & M6809.CC_C) != 0);
        step(0x86, 0x0C);
        step(0xC6, 0x0D);
        step(0x3D);                                     // MUL 12*13
        assertEquals(156, cpu.getD());
        assertTrue((cpu.getCC() & M6809.CC_C) != 0);    // bit 7 of B
        step(0x86, 0x19);                               // A = $19
        step(0x8B, 0x28);                               // + $28 = $41, H set
        step(0x19);                                     // DAA -> $47
        assertEquals(0x47, cpu.getA());
        step(0xC6, 0x80);
        step(0x1D);                                     // SEX
        assertEquals(0xFF80, cpu.getD());
        assertTrue((cpu.getCC() & M6809.CC_N) != 0);
        cpu.setD(0x1234);
        step(0x83, 0x12, 0x35);                         // SUBD #$1235 -> $FFFF
        assertEquals(0xFFFF, cpu.getD());
        assertTrue((cpu.getCC() & M6809.CC_C) != 0);
    }

    @Test
    public void indexedAndStack() {
        cpu.setS(0x8000);
        cpu.setX(0x2000);
        load(0x2000, 0x11, 0x22, 0x33);
        step(0xA6, 0x80);                               // LDA ,X+
        step(0xE6, 0x80);                               // LDB ,X+
        assertEquals(0x1122, cpu.getD());
        assertEquals(0x2002, cpu.getX());
        step(0x30, 0x1F);                               // LEAX -1,X
        assertEquals(0x2001, cpu.getX());
        step(0x34, 0x16);                               // PSHS X,B,A
        assertEquals(0x8000 - 4, cpu.getS());
        assertEquals(0x11, mem[0x7FFC]);                // A lowest
        assertEquals(0x22, mem[0x7FFD]);
        assertEquals(0x20, mem[0x7FFE]);
        assertEquals(0x01, mem[0x7FFF]);
        cpu.setD(0);
        cpu.setX(0);
        step(0x35, 0x16);                               // PULS A,B,X
        assertEquals(0x1122, cpu.getD());
        assertEquals(0x2001, cpu.getX());
        cpu.setY(0x3000);
        step(0x10, 0xAF, 0xA1);                         // STY ,Y++ stores Y after the increment
        assertEquals(0x30, mem[0x3000]);
        assertEquals(0x02, mem[0x3001]);
    }

    @Test
    public void transferBetweenSizes() {
        cpu.setA(0x12);
        cpu.setB(0x34);
        step(0x1F, 0x81);                               // TFR A,X -> $FF12
        assertEquals(0xFF12, cpu.getX());
        cpu.setDP(0x56);
        step(0x1F, 0xB2);                               // TFR DP,Y -> $5656
        assertEquals(0x5656, cpu.getY());
        step(0x1F, 0x19);                               // TFR X,B -> low byte
        assertEquals(0x12, cpu.getB());
        cpu.setD(0x1234);
        step(0x1E, 0x80);                               // EXG A,D swaps A and B
        assertEquals(0x3412, cpu.getD());
        step(0x1F, 0x61);                               // TFR (undefined),X -> $FFFF
        assertEquals(0xFFFF, cpu.getX());
    }

    @Test
    public void interrupts() {
        mem[0xFFF8] = 0x40;                             // IRQ -> $4000
        mem[0xFFF6] = 0x50;                             // FIRQ -> $5000
        mem[0xFFFC] = 0x60;                             // NMI -> $6000
        mem[0xFFFE] = 0x10;                             // RESET -> $1000
        load(0x1000, 0x10, 0xCE, 0x80, 0x00,            // LDS #$8000
                0x1C, 0xAF,                             // ANDCC #$AF (enable IRQ, FIRQ)
                0x12, 0x12, 0x12);
        load(0x4000, 0x3B);                             // RTI
        load(0x5000, 0x3B);
        load(0x6000, 0x3B);
        cpu.reset();
        assertEquals(0x1000, cpu.getPC());
        cpu.nmi();                                      // not armed yet: ignored
        cpu.runNextOpCode();                            // LDS arms NMI
        assertEquals(0x1004, cpu.getPC());
        cpu.runNextOpCode();                            // NMI (pending from before) is taken now
        assertEquals(0x6000, cpu.getPC());
        assertEquals(0x8000 - 12, cpu.getS());
        cpu.runNextOpCode();                            // RTI
        assertEquals(0x1004, cpu.getPC());
        cpu.runNextOpCode();                            // ANDCC
        cpu.setIrqLine(true);
        assertEquals(19, cpu.runNextOpCode());          // IRQ: entire state, 19 cycles
        assertEquals(0x4000, cpu.getPC());
        assertTrue((cpu.getCC() & M6809.CC_I) != 0);
        cpu.setIrqLine(false);
        assertEquals(15, cpu.runNextOpCode());          // RTI with E: 15 cycles
        cpu.setFirqLine(true);
        assertEquals(10, cpu.runNextOpCode());          // FIRQ: PC and CC, 10 cycles
        assertEquals(0x5000, cpu.getPC());
        assertEquals(0x8000 - 3, cpu.getS());
        cpu.setFirqLine(false);
        assertEquals(6, cpu.runNextOpCode());           // RTI without E: 6 cycles
        assertEquals(0x1006, cpu.getPC());
    }

    @Test
    public void cwaiAndSync() {
        mem[0xFFF8] = 0x40;
        load(0x4000, 0x3B);
        cpu.setS(0x8000);
        cpu.setCC(0xFF);
        assertEquals(16, step(0x3C, 0xEF));             // CWAI #$EF: stack everything, wait
        assertTrue(cpu.isWaitingCwai());
        assertEquals(0x8000 - 12, cpu.getS());
        assertEquals(1, cpu.runNextOpCode());           // waiting
        cpu.setIrqLine(true);
        assertEquals(4, cpu.runNextOpCode());           // 16 + 4 = 20 cycles in all
        assertEquals(0x4000, cpu.getPC());
        assertFalse(cpu.isWaitingCwai());
        assertEquals(0x8000 - 12, cpu.getS());          // nothing stacked twice
        cpu.setIrqLine(false);
        cpu.runNextOpCode();                            // RTI
        assertEquals(0x1002, cpu.getPC());
        assertEquals(0x8000, cpu.getS());

        cpu.setCC(0xFF);                                // IRQ masked
        step(0x13, 0x12);                               // SYNC
        assertTrue(cpu.isSyncing());
        cpu.runNextOpCode();
        assertTrue(cpu.isSyncing());
        cpu.setIrqLine(true);                           // masked interrupt ends SYNC ...
        cpu.runNextOpCode();
        assertFalse(cpu.isSyncing());
        cpu.runNextOpCode();                            // ... and the program goes on
        assertEquals(0x1002, cpu.getPC());
        cpu.setIrqLine(false);
    }

    @Test
    public void program() {
        // sum of 1..100 in D, the loop counter in X
        load(0x1000,
                0xCC, 0x00, 0x00,       // LDD #0
                0x8E, 0x00, 0x64,       // LDX #100
                0x34, 0x10,             // loop: PSHS X
                0xE3, 0xE1,             // ADDD ,S++
                0x30, 0x1F,             // LEAX -1,X
                0x26, 0xF8,             // BNE loop
                0x20, 0xFE);            // BRA *
        cpu.setS(0x8000);
        cpu.setPC(0x1000);
        for (int i = 0; i < 1000 && cpu.getPC() != 0x100E; i++) {
            cpu.runNextOpCode();
        }
        assertEquals(5050, cpu.getD());
        assertEquals(0, cpu.getX());
        assertEquals(0x8000, cpu.getS());
    }
}
