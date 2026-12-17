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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Unit tests of the 6502. The complete instruction set is checked by Klaus
 * Dormann's functional test and Tom Harte's single step tests (see
 * MOS6502SuiteTest); these tests cover cycles, interrupts and some details.
 */
public class MOS6502Test {

    /** Bus that records every access. */
    private static class TraceBus extends M6502RamBus {
        final List<String> trace = new ArrayList<>();

        @Override
        public int read(int address) {
            int v = super.read(address);
            trace.add(String.format("R%04X=%02X", address, v));
            return v;
        }

        @Override
        public void write(int address, int value) {
            super.write(address, value);
            trace.add(String.format("W%04X=%02X", address, value));
        }
    }

    private final TraceBus bus = new TraceBus();
    private final MOS6502 cpu = new MOS6502(bus);

    /** Runs one instruction at 0x0200 and returns its cycles. */
    private int step(int... code) {
        bus.load(0x0200, code);
        cpu.setPC(0x0200);
        bus.trace.clear();
        return cpu.runNextOpCode();
    }

    @Test
    public void cycles() {
        cpu.setX(0x10);
        cpu.setY(0x10);
        assertEquals(2, step(0xA9, 0x01));             // LDA #
        assertEquals(3, step(0xA5, 0x10));             // LDA zp
        assertEquals(4, step(0xB5, 0x10));             // LDA zp,X
        assertEquals(4, step(0xAD, 0x00, 0x30));       // LDA abs
        assertEquals(4, step(0xBD, 0x00, 0x30));       // LDA abs,X
        assertEquals(5, step(0xBD, 0xF8, 0x30));       // LDA abs,X page crossed
        assertEquals(5, step(0x9D, 0x00, 0x30));       // STA abs,X always 5
        assertEquals(6, step(0xA1, 0x10));             // LDA (zp,X)
        assertEquals(5, step(0xB1, 0x10));             // LDA (zp),Y
        assertEquals(6, step(0x91, 0x10));             // STA (zp),Y
        assertEquals(5, step(0xE6, 0x10));             // INC zp
        assertEquals(7, step(0xFE, 0x00, 0x30));       // INC abs,X
        assertEquals(8, step(0x03, 0x10));             // SLO (zp,X)
        assertEquals(6, step(0x20, 0x00, 0x30));       // JSR
        assertEquals(3, step(0x4C, 0x00, 0x30));       // JMP abs
        assertEquals(5, step(0x6C, 0x00, 0x30));       // JMP (ind)
        assertEquals(3, step(0x48));                   // PHA
        assertEquals(4, step(0x68));                   // PLA
        assertEquals(7, step(0x00, 0x00));             // BRK
        cpu.setP(0);
        assertEquals(2, step(0xF0, 0x10));             // BEQ not taken
        assertEquals(3, step(0xD0, 0x10));             // BNE taken
        assertEquals(4, step(0xD0, 0x80));             // BNE taken backwards, page crossed
    }

    @Test
    public void readModifyWriteWritesTwice() {
        bus.write(0x0010, 0x41);
        step(0xE6, 0x10);                              // INC $10
        assertEquals(List.of("R0200=E6", "R0201=10", "R0010=41", "W0010=41", "W0010=42"), bus.trace);
    }

    @Test
    public void indexedReadDoesTheDummyReadOnlyWhenCrossingAPage() {
        cpu.setX(0x20);
        step(0xBD, 0xF0, 0x30);                        // LDA $30F0,X
        assertEquals(List.of("R0200=BD", "R0201=F0", "R0202=30", "R3010=00", "R3110=00"), bus.trace);
    }

    @Test
    public void decimalMode() {
        cpu.setP(MOS6502.FLAG_D);
        cpu.setA(0x09);
        step(0x69, 0x01);                              // ADC #1
        assertEquals(0x10, cpu.getA());
        cpu.setA(0x99);
        step(0x69, 0x01);                              // 99 + 1 = 00, carry
        assertEquals(0x00, cpu.getA());
        assertTrue((cpu.getP() & MOS6502.FLAG_C) != 0);
        assertFalse((cpu.getP() & MOS6502.FLAG_Z) != 0); // NMOS: Z from the binary result 0x9A
        cpu.setP(MOS6502.FLAG_D | MOS6502.FLAG_C);
        cpu.setA(0x10);
        step(0xE9, 0x01);                              // SBC #1
        assertEquals(0x09, cpu.getA());
    }

    @Test
    public void jumpIndirectDoesNotCrossAPage() {
        bus.load(0x30FF, 0x34);
        bus.load(0x3000, 0x12);
        bus.load(0x3100, 0x99);
        step(0x6C, 0xFF, 0x30);
        assertEquals(0x1234, cpu.getPC());
    }

    @Test
    public void subroutineAndStack() {
        cpu.setS(0xFF);
        bus.load(0x3000, 0x60);                        // RTS
        step(0x20, 0x00, 0x30);                        // JSR $3000
        assertEquals(0x3000, cpu.getPC());
        assertEquals(0x02, bus.read(0x01FF));          // pushed address = last byte of JSR
        assertEquals(0x02, bus.read(0x01FE));
        cpu.runNextOpCode();
        assertEquals(0x0203, cpu.getPC());
        assertEquals(0xFF, cpu.getS());
    }

    @Test
    public void interruptsAndTheirDelay() {
        bus.load(0xFFFE, 0x00, 0x40);                  // IRQ vector $4000
        bus.load(0xFFFA, 0x00, 0x50);                  // NMI vector $5000
        bus.load(0x0200, 0x58, 0xEA, 0xEA);            // CLI; NOP; NOP
        cpu.setS(0xFF);
        cpu.setP(MOS6502.FLAG_I);
        cpu.setPC(0x0200);
        cpu.setIrqLine(true);
        cpu.runNextOpCode();                           // CLI
        cpu.runNextOpCode();                           // NOP still runs (CLI delay)
        assertEquals(0x0202, cpu.getPC());
        assertEquals(7, cpu.runNextOpCode());          // now the IRQ
        assertEquals(0x4000, cpu.getPC());
        assertEquals(MOS6502.FLAG_U, bus.read(0x01FD) & (MOS6502.FLAG_B | MOS6502.FLAG_U)); // pushed P: B clear
        cpu.setIrqLine(false);
        cpu.nmi();
        assertEquals(7, cpu.runNextOpCode());
        assertEquals(0x5000, cpu.getPC());
    }

    @Test
    public void undocumentedOpcodes() {
        bus.write(0x0010, 0x0F);
        cpu.setA(0xF0);
        step(0xA7, 0x10);                              // LAX $10
        assertEquals(0x0F, cpu.getA());
        assertEquals(0x0F, cpu.getX());
        cpu.setA(0xF3);
        cpu.setX(0x1F);
        step(0x87, 0x20);                              // SAX $20
        assertEquals(0x13, bus.read(0x0020));
        bus.write(0x0030, 0x05);
        cpu.setA(0x04);
        step(0xC7, 0x30);                              // DCP $30: dec, compare
        assertEquals(0x04, bus.read(0x0030));
        assertTrue((cpu.getP() & MOS6502.FLAG_Z) != 0);
        step(0x02);                                    // JAM
        assertTrue(cpu.isJammed());
    }

    @Test
    public void disassembler() {
        assertEquals("LDA ($12),Y", M6502Opcodes.disassemble(0x0200, 0xB1, 0x12, 0));
        assertEquals("JMP ($30FF)", M6502Opcodes.disassemble(0x0200, 0x6C, 0xFF, 0x30));
        assertEquals("BNE $01F0", M6502Opcodes.disassemble(0x0200, 0xD0, 0xEE, 0));
        assertEquals("ASL A", M6502Opcodes.disassemble(0x0200, 0x0A, 0, 0));
        assertTrue(M6502Opcodes.isDocumented(0xEA));
        assertFalse(M6502Opcodes.isDocumented(0x1A));
    }

    @Test
    public void port6510() {
        M6502RamBus ram = new M6502RamBus();
        MOS6510 cpu6510 = new MOS6510(ram);
        int[] seen = new int[2];
        cpu6510.setPortListener((value, direction) -> {
            seen[0] = value;
            seen[1] = direction;
        });
        cpu6510.setPortInputs(0xFF);
        ram.load(0x0200, 0xA9, 0x2F, 0x85, 0x00, 0xA9, 0x37, 0x85, 0x01, 0xA5, 0x01);
        cpu6510.setPC(0x0200);
        for (int i = 0; i < 5; i++) {
            cpu6510.runNextOpCode();
        }
        assertEquals(0x37, seen[0]);
        assertEquals(0x2F, seen[1]);
        assertEquals(0x37 & 0x2F | 0xD0, cpu6510.getA()); // inputs read 1
    }
}
