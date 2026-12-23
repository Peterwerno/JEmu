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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Unit tests of the 8080 core. The instruction set as a whole is checked by
 * the exercisers (I8080SuiteTest); these tests cover states, interrupts, HALT
 * and the fixed flag bits.
 */
public class I8080Test {

    private final int[] mem = new int[0x10000];
    private final int[] ports = new int[256];
    private final I8080 cpu = new I8080(new I8080Bus() {
        @Override
        public int read(int address) {
            return mem[address];
        }

        @Override
        public void write(int address, int value) {
            mem[address] = value;
        }

        @Override
        public int in(int port) {
            return port ^ 0x5A;
        }

        @Override
        public void out(int port, int value) {
            ports[port] = value;
        }
    });

    private int step(int... code) {
        for (int i = 0; i < code.length; i++) {
            mem[i] = code[i];
        }
        cpu.setPC(0);
        return cpu.runNextOpCode();
    }

    @Test
    public void states() {
        assertEquals(4, step(0x00));                    // NOP
        assertEquals(5, step(0x78));                    // MOV A,B
        assertEquals(7, step(0x7E));                    // MOV A,M
        assertEquals(10, step(0x36, 0));                // MVI M
        assertEquals(10, step(0x01, 0, 0));             // LXI B
        assertEquals(13, step(0x3A, 0, 0));             // LDA
        assertEquals(16, step(0x2A, 0, 0));             // LHLD
        assertEquals(10, step(0x34));                   // INR M
        assertEquals(5, step(0x03));                    // INX B
        assertEquals(10, step(0x09));                   // DAD B
        assertEquals(10, step(0xC3, 0, 0));             // JMP
        cpu.setSP(0x8000);
        assertEquals(17, step(0xCD, 0, 0));             // CALL
        assertEquals(10, step(0xC9));                   // RET
        cpu.setFlags(0);                                // Z clear
        assertEquals(11, step(0xCC, 0, 0));             // CZ not taken
        assertEquals(5, step(0xC8));                    // RZ not taken
        assertEquals(17, step(0xC4, 0, 0));             // CNZ taken
        assertEquals(11, step(0xC0));                   // RNZ taken
        assertEquals(11, step(0xC5));                   // PUSH B
        assertEquals(18, step(0xE3));                   // XTHL
        assertEquals(4, step(0xEB));                    // XCHG
        assertEquals(10, step(0xD3, 1));                // OUT
        assertEquals(7, step(0x76));                    // HLT
    }

    @Test
    public void flagByte() {
        cpu.setSP(0x8000);
        cpu.setA(0x12);
        cpu.setFlags(0xFF);
        step(0xF5);                                     // PUSH PSW
        assertEquals(0xD7, mem[0x7FFE]);                // bits 3, 5 always 0, bit 1 always 1
        assertEquals(0x12, mem[0x7FFF]);
        mem[0x7FFE] = 0x00;
        step(0xF1);                                     // POP PSW
        assertEquals(0x02, cpu.getF());
    }

    @Test
    public void auxiliaryCarry() {
        cpu.setA(0x10);
        cpu.setB(0x01);
        step(0x90);                                     // SUB B: borrow from bit 4 -> AC clear on the 8080
        assertEquals(0x0F, cpu.getA());
        assertEquals(0, cpu.getF() & I8080.FLAG_AC);
        cpu.setA(0x12);
        step(0x90);                                     // no borrow -> AC set
        assertTrue((cpu.getF() & I8080.FLAG_AC) != 0);
        cpu.setA(0x08);
        cpu.setB(0x00);
        step(0xA0);                                     // ANA B: AC = bit 3 of (A | B)
        assertTrue((cpu.getF() & I8080.FLAG_AC) != 0);
        cpu.setA(0x15);
        cpu.setB(0x27);
        step(0x80);                                     // ADD B
        step(0x27);                                     // DAA
        assertEquals(0x42, cpu.getA());
    }

    @Test
    public void ports() {
        step(0xDB, 0x10);                               // IN 10h
        assertEquals(0x10 ^ 0x5A, cpu.getA());
        cpu.setA(0x99);
        step(0xD3, 0x20);                               // OUT 20h
        assertEquals(0x99, ports[0x20]);
    }

    @Test
    public void interrupts() {
        cpu.setSP(0x8000);
        mem[0] = 0xFB;                                  // EI
        mem[1] = 0x00;                                  // NOP
        mem[2] = 0x76;                                  // HLT
        cpu.setPC(0);
        cpu.setIntLine(true);
        cpu.setIntData(0xD7);                           // RST 2
        cpu.runNextOpCode();                            // EI
        assertTrue(cpu.isInte());
        cpu.runNextOpCode();                            // one more instruction before the interrupt
        assertEquals(2, cpu.getPC());
        assertEquals(12, cpu.runNextOpCode());          // RST 2 from the bus
        assertEquals(0x10, cpu.getPC());
        assertFalse(cpu.isInte());
        assertEquals(2, mem[0x7FFE] | (mem[0x7FFF] << 8));

        // HLT waits for an interrupt
        cpu.setIntLine(false);
        cpu.setPC(2);
        cpu.setInte(true);
        cpu.runNextOpCode();
        assertTrue(cpu.isHalted());
        cpu.runNextOpCode();
        assertEquals(3, cpu.getPC());
        cpu.setIntLine(true);
        cpu.runNextOpCode();
        assertFalse(cpu.isHalted());
        assertEquals(0x10, cpu.getPC());
    }
}
