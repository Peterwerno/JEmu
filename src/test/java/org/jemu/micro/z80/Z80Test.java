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
package org.jemu.micro.z80;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Unit tests of the Z80 core. The complete instruction set is checked by
 * ZEXDOC/ZEXALL (see Z80ZexTest); these tests cover what the exerciser does
 * not look at: T-states, interrupts, HALT, R and some results.
 */
public class Z80Test {

    private final Z80RamBus bus = new Z80RamBus();
    private final Z80 cpu = new Z80(bus);

    /** Loads code at 0x0000, runs one instruction and returns its T-states. */
    private int step(int... code) {
        bus.load(0, code);
        cpu.setPC(0);
        return cpu.runNextOpCode();
    }

    @Test
    public void loadAndArithmetic() {
        cpu.setB(0x42);
        step(0x78);                 // LD A,B
        assertEquals(0x42, cpu.getA());
        step(0x3C);                 // INC A
        assertEquals(0x43, cpu.getA());
        step(0x3D);                 // DEC A
        assertEquals(0x42, cpu.getA());

        cpu.setA(0x15);
        cpu.setB(0x27);
        step(0x80);                 // ADD A,B
        step(0x27);                 // DAA
        assertEquals(0x42, cpu.getA());

        cpu.setA(0x7F);
        step(0xC6, 0x01);           // ADD A,1: overflow
        assertEquals(0x80, cpu.getA());
        assertEquals(Z80.FLAG_S | Z80.FLAG_H | Z80.FLAG_PV, cpu.getF() & 0xD7);

        cpu.setA(0x10);
        step(0xFE, 0x10);           // CP 0x10
        assertTrue((cpu.getF() & Z80.FLAG_Z) != 0);
        assertTrue((cpu.getF() & Z80.FLAG_N) != 0);
    }

    @Test
    public void tStates() {
        assertEquals(4, step(0x00));                           // NOP
        assertEquals(10, step(0x21, 0x34, 0x12));              // LD HL,nn
        assertEquals(7, step(0x7E));                           // LD A,(HL)
        assertEquals(11, step(0x34));                          // INC (HL)
        assertEquals(17, step(0xCD, 0x00, 0x10));              // CALL nn
        assertEquals(19, step(0xDD, 0x36, 0x05, 0x99));        // LD (IX+5),n
        assertEquals(19, step(0xDD, 0x7E, 0x01));              // LD A,(IX+1)
        assertEquals(23, step(0xFD, 0x34, 0x01));              // INC (IY+1)
        assertEquals(15, step(0xDD, 0x09));                    // ADD IX,BC
        assertEquals(15, step(0xDD, 0xE5));                    // PUSH IX
        assertEquals(23, step(0xDD, 0xE3));                    // EX (SP),IX
        assertEquals(8, step(0xDD, 0x00));                     // DD + NOP
        assertEquals(8, step(0xDD, 0x44));                     // LD B,IXH
        assertEquals(8, step(0xCB, 0x00));                     // RLC B
        assertEquals(12, step(0xCB, 0x46));                    // BIT 0,(HL)
        assertEquals(15, step(0xCB, 0xC6));                    // SET 0,(HL)
        assertEquals(20, step(0xDD, 0xCB, 0x01, 0x46));        // BIT 0,(IX+1)
        assertEquals(23, step(0xDD, 0xCB, 0x01, 0xC6));        // SET 0,(IX+1)
        assertEquals(8, step(0xED, 0x44));                     // NEG
        assertEquals(12, step(0xED, 0x78));                    // IN A,(C)
        assertEquals(15, step(0xED, 0x4A));                    // ADC HL,BC
        assertEquals(20, step(0xED, 0x43, 0x00, 0x20));        // LD (nn),BC
        assertEquals(18, step(0xED, 0x6F));                    // RLD
        assertEquals(8, step(0xED, 0x00));                     // undefined ED: NOP

        cpu.setF(0);
        assertEquals(12, step(0x20, 0x00));                     // JR NZ taken
        assertEquals(7, step(0x28, 0x00));                     // JR Z not taken
        cpu.setB(2);
        assertEquals(13, step(0x10, 0xFE));                    // DJNZ taken
        assertEquals(8, step(0x10, 0xFE));                     // DJNZ not taken
        cpu.setSP(0x8000);
        assertEquals(11, step(0xC0));                          // RET NZ taken
        assertEquals(5, step(0xC8));                           // RET Z not taken
        assertEquals(10, step(0xCC, 0x00, 0x10));              // CALL Z not taken
    }

    @Test
    public void blockTransfer() {
        bus.load(0x4000, 1, 2, 3);
        cpu.setHL(0x4000);
        cpu.setDE(0x5000);
        cpu.setBC(3);
        bus.load(0, 0xED, 0xB0);    // LDIR
        cpu.setPC(0);
        assertEquals(21, cpu.runNextOpCode());
        assertEquals(0, cpu.getPC());
        assertEquals(21, cpu.runNextOpCode());
        assertEquals(16, cpu.runNextOpCode());
        assertEquals(2, cpu.getPC());
        assertEquals(3, bus.read(0x5002));
        assertEquals(0, cpu.getBC());
        assertFalse((cpu.getF() & Z80.FLAG_PV) != 0);
    }

    @Test
    public void refreshRegister() {
        cpu.setR(0x7F | 0x80);
        step(0x00);                                             // NOP: +1
        assertEquals(0x80, cpu.getR());                         // bit 7 stays
        cpu.setR(0);
        step(0xDD, 0xCB, 0x01, 0x06);                           // DDCB: +2
        assertEquals(2, cpu.getR());
        cpu.setR(0);
        step(0xED, 0xA0);                                        // LDI: +2
        assertEquals(2, cpu.getR());
    }

    @Test
    public void undocumentedIndexCbCopiesTheResult() {
        cpu.setIX(0x4000);
        bus.write(0x4001, 0x81);
        step(0xDD, 0xCB, 0x01, 0x00);                           // RLC (IX+1),B
        assertEquals(0x03, bus.read(0x4001));
        assertEquals(0x03, cpu.getB());
        assertEquals(0x4001, cpu.getMemptr());
    }

    @Test
    public void haltAndInterruptMode1() {
        cpu.setSP(0x8000);
        bus.load(0x38, 0xC9);       // RET
        bus.load(0, 0xFB, 0x76);    // EI; HALT
        cpu.setIM(1);
        cpu.setPC(0);
        cpu.runNextOpCode();        // EI
        cpu.setIntLine(true);
        assertEquals(4, cpu.runNextOpCode());     // HALT runs despite INT (EI delay)
        assertTrue(cpu.isHalted());
        assertEquals(13, cpu.runNextOpCode());    // interrupt accepted
        cpu.setIntLine(false);
        assertFalse(cpu.isHalted());
        assertEquals(0x38, cpu.getPC());
        assertFalse(cpu.getIFF1());
        assertEquals(2, bus.read(0x7FFE));        // return address after HALT
        cpu.runNextOpCode();        // RET
        assertEquals(2, cpu.getPC());
    }

    @Test
    public void interruptMode2() {
        cpu.setSP(0x8000);
        cpu.setI(0x12);
        cpu.setIntData(0x34);
        bus.load(0x1234, 0x78, 0x56);
        cpu.setIM(2);
        cpu.setIFF1(true);
        cpu.setIFF2(true);
        cpu.setPC(0x0100);
        cpu.setIntLine(true);
        assertEquals(19, cpu.runNextOpCode());
        assertEquals(0x5678, cpu.getPC());
        assertEquals(0x0100, bus.read(0x7FFE) | (bus.read(0x7FFF) << 8));
    }

    @Test
    public void nmiKeepsIff2() {
        cpu.setSP(0x8000);
        cpu.setIFF1(true);
        cpu.setIFF2(true);
        cpu.setPC(0x0200);
        cpu.nmi();
        assertEquals(11, cpu.runNextOpCode());
        assertEquals(0x66, cpu.getPC());
        assertFalse(cpu.getIFF1());
        assertTrue(cpu.getIFF2());
        bus.load(0x66, 0xED, 0x45); // RETN
        cpu.runNextOpCode();
        assertEquals(0x0200, cpu.getPC());
        assertTrue(cpu.getIFF1());
    }

    @Test
    public void ioPortsCarryTheFullAddress() {
        int[] seen = new int[2];
        Z80 io = new Z80(new Z80RamBus() {
            @Override
            public int in(int port) {
                seen[0] = port;
                return 0x80;
            }

            @Override
            public void out(int port, int value) {
                seen[1] = port;
            }
        });
        Z80RamBus ram = (Z80RamBus) io.getBus();
        ram.load(0, 0xDB, 0xFE, 0xD3, 0x10, 0xED, 0x70); // IN A,(FE); OUT (10),A; IN F,(C)
        io.setA(0x7F);
        io.runNextOpCode();
        assertEquals(0x7FFE, seen[0]);
        assertEquals(0x80, io.getA());
        io.runNextOpCode();
        assertEquals(0x8010, seen[1]);
        io.setBC(0x1234);
        io.runNextOpCode();
        assertEquals(0x1234, seen[0]);
        assertTrue((io.getF() & Z80.FLAG_S) != 0);
        assertEquals(0x80, io.getA());              // IN F,(C) leaves A alone
    }

    @Test
    public void registerNames() {
        cpu.setRegister("HL'", 0xBEEF);
        assertEquals(0xBE, cpu.getRegister("H'"));
        cpu.setRegister("IX", 0x1234);
        assertEquals(0x1234, cpu.getRegister("IX"));
        assertEquals(16, Z80.registerSize("BC"));
        assertEquals(8, Z80.registerSize("R"));
        assertEquals(0, Z80.registerSize("Q"));
    }
}
