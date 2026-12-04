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
package org.jemu.micro;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Tests for {@link SeikoUC2000Hardware}.
 *
 * The instruction tests use small hand-assembled programs. The firmware test
 * runs the original UC-2000 ROM (src/main/resources/UC2000.rom, not part of
 * the repository) and compares the CPU state with reference states recorded
 * from Emulator2000; it is skipped if the ROM is missing.
 */
class SeikoUC2000HardwareTest {

    // --- tiny assembler -------------------------------------------------

    static int LDI(int r, int imm)          { return 0x8800 | (r << 5) | (imm << 1); }
    static int ADD(int d, int s)            { return 0x0000 | (d << 5) | s; }
    static int ADB(int d, int s)            { return 0x0400 | (d << 5) | s; }
    static int SUB(int d, int s)            { return 0x0800 | (d << 5) | s; }
    static int INCB(int first, int last)    { return 0x4C08 | (first << 5) | (last & 7); }
    static int IN(int r, int sr)            { return 0x5400 | (r << 5) | sr; }
    static int OUT(int sr, int r)           { return 0x5800 | (r << 5) | sr; }
    static int OUTI(int sr, int imm)        { return 0x5C00 | (imm << 6) | sr; }
    static int STSM(int hi, int lo)         { return 0x6400 | (hi << 5) | (lo & 7); }
    static int LDSM(int hi, int lo)         { return 0x6408 | (hi << 5) | (lo & 7); }
    static int PSAI(int sa)                 { return 0x7000 | sa; }
    static int CALL(int addr)               { return 0xA000 | addr; }
    static final int RET = 0xB000;
    static final int WFE = 0xBC00;
    static int JMP(int addr)                { return 0xC000 | addr; }
    static int BTJR(int r, int bit, int off){ return 0xE000 | (bit << 10) | (r << 5) | off; }
    static int CPJR(int r, int val, int off){ return 0xF000 | (val << 10) | (r << 5) | off; }

    static SeikoUC2000Hardware cpuWith(int... program) {
        byte[] rom = new byte[UC2000Memory.INTERNAL_SIZE];
        for (int i = 0; i < program.length; i++) {
            rom[2 * i] = (byte)(program[i] >> 8);
            rom[2 * i + 1] = (byte)program[i];
        }
        UC2000Memory mem = new UC2000Memory();
        mem.setInternal(rom);
        return new SeikoUC2000Hardware(mem);
    }

    static void run(SeikoUC2000Hardware cpu, int steps) {
        for (int i = 0; i < steps; i++) cpu.runNextOpCode();
    }

    // --- instructions ---------------------------------------------------

    @Test
    void addSetsCarryAndWrapsToFourBits() {
        SeikoUC2000Hardware cpu = cpuWith(LDI(1, 9), LDI(2, 8), ADD(1, 2));
        run(cpu, 3);
        assertEquals(1, cpu.getGR(0, 1));   // 9 + 8 = 17 -> 1, carry
        assertEquals(1, cpu.getFlagC());
        assertEquals(3, cpu.getPC());
    }

    @Test
    void adbWorksDecimal() {
        SeikoUC2000Hardware cpu = cpuWith(LDI(1, 7), LDI(2, 5), ADB(1, 2));
        run(cpu, 3);
        assertEquals(2, cpu.getGR(0, 1));   // 7 + 5 = 12 -> 2, decimal carry
        assertEquals(1, cpu.getFlagC());
    }

    @Test
    void subSetsZeroAndBorrow() {
        SeikoUC2000Hardware cpu = cpuWith(LDI(1, 4), LDI(2, 4), SUB(1, 2), SUB(1, 2));
        run(cpu, 3);
        assertEquals(0, cpu.getGR(0, 1));
        assertEquals(1, cpu.getFlagZ());
        assertEquals(0, cpu.getFlagC());
        run(cpu, 1);                        // 0 - 4 = -4 -> 12, borrow
        assertEquals(12, cpu.getGR(0, 1));
        assertEquals(0, cpu.getFlagZ());
        assertEquals(1, cpu.getFlagC());
    }

    @Test
    void incbCountsDecimalOverSeveralRegisters() {
        // r0..r1 = 99 (r0 is the low digit), INCB r0..r1 -> 00 with carry
        SeikoUC2000Hardware cpu = cpuWith(LDI(0, 9), LDI(1, 9), INCB(0, 1));
        run(cpu, 3);
        assertEquals(0, cpu.getGR(0, 0));
        assertEquals(0, cpu.getGR(0, 1));
        assertEquals(1, cpu.getFlagC());
    }

    @Test
    void callAndReturn() {
        SeikoUC2000Hardware cpu = cpuWith(CALL(0x010), LDI(5, 1));
        cpu.getMemory().writeByte(0x20, RET >> 8);  // word 0x010: RET
        cpu.getMemory().writeByte(0x21, RET & 0xFF);
        run(cpu, 1);
        assertEquals(0x010, cpu.getPC());
        assertEquals(1, cpu.getStackDepth());
        run(cpu, 2);                        // RET continues after the CALL
        assertEquals(0, cpu.getStackDepth());
        assertEquals(1, cpu.getGR(0, 5));
    }

    @Test
    void stackHasOnlyThreeLevels() {
        // word 0: CALL 1, word 1: CALL 2, word 2: CALL 3, word 3: CALL 4
        SeikoUC2000Hardware cpu = cpuWith(CALL(1), CALL(2), CALL(3), CALL(4));
        run(cpu, 4);
        assertEquals(3, cpu.getStackDepth());
        assertEquals(1, cpu.getStack(0));   // return address 0 was lost
        assertEquals(3, cpu.getStack(2));
    }

    @Test
    void wfeWaitsForTimerEvent() {
        // enable only the 128 machine cycle timer (mask bits are "disable")
        SeikoUC2000Hardware cpu = cpuWith(OUTI(13, 0x7), OUTI(12, 0xF), WFE, JMP(3));
        run(cpu, 3);
        assertEquals(2, cpu.getPC());       // waiting
        run(cpu, 100);
        assertEquals(2, cpu.getPC());       // still waiting
        run(cpu, 30);                       // 128 machine cycles reached
        assertEquals(3, cpu.getPC());
        assertEquals(0x8, cpu.getSR(12));
        assertEquals(0x1, cpu.getSR(0));
    }

    @Test
    void acknowledgingTimerClearsEvent() {
        SeikoUC2000Hardware cpu = cpuWith(OUTI(13, 0x7), WFE, OUTI(12, 0x8), JMP(1));
        run(cpu, 200);
        assertTrue(cpu.getPC() >= 1);
        cpu.setPC(2);
        run(cpu, 1);                        // OUTI SR12, 8 acknowledges
        assertEquals(0, cpu.getSR(12));
        assertEquals(0, cpu.getSR(0) & 0x1);
    }

    @Test
    void keyPressSetsStatusAndWakesCpu() {
        SeikoUC2000Hardware cpu = cpuWith(OUTI(13, 0xF), OUTI(12, 0xF), WFE, IN(3, 7), OUTI(7, 0), JMP(5));
        run(cpu, 10);
        assertEquals(2, cpu.getPC());       // all timers masked: waits forever
        cpu.pressKey(SeikoUC2000Hardware.KEY_MODE);
        assertEquals(0x8, cpu.getSR(8));    // key held
        run(cpu, 2);                        // WFE passes, IN r3, SR7
        assertEquals(0x8, cpu.getGR(0, 3));
        run(cpu, 1);                        // OUTI SR7 acknowledges
        assertEquals(0, cpu.getSR(7));
        assertEquals(0, cpu.getSR(0) & 0x4);
        cpu.releaseKey(SeikoUC2000Hardware.KEY_MODE);
        assertEquals(0, cpu.getSR(8));
    }

    @Test
    void relativeJumpsOnBitAndValue() {
        SeikoUC2000Hardware cpu = cpuWith(LDI(1, 0b0100), BTJR(1, 2, 5), BTJR(1, 0, 5));
        run(cpu, 2);
        assertEquals(1 + 5 + 1, cpu.getPC());   // bit 2 set: jump

        cpu = cpuWith(LDI(1, 0b0100), BTJR(1, 0, 5));
        run(cpu, 2);
        assertEquals(2, cpu.getPC());           // bit 0 clear: no jump

        cpu = cpuWith(LDI(1, 3), CPJR(1, 3, 4));
        run(cpu, 2);
        assertEquals(1 + 4 + 1, cpu.getPC());   // value matches: jump
    }

    @Test
    void storeAndLoadExternalRam() {
        // r8..r11 = 1,2,3,4; STSM r8..r11 writes 3 bytes from register pairs
        SeikoUC2000Hardware cpu = cpuWith(
                LDI(8, 1), LDI(9, 2), LDI(10, 3), LDI(11, 4),
                PSAI(0x10), STSM(8, 11), PSAI(0x10), LDSM(16, 19));
        run(cpu, 6);
        UC2000Memory mem = cpu.getMemory();
        assertEquals(0x21, mem.readByte(0x1810));
        assertEquals(0x32, mem.readByte(0x1811));
        assertEquals(0x43, mem.readByte(0x1812));
        assertEquals(0x13, mem.getSA());
        run(cpu, 2);
        assertEquals(1, cpu.getGR(0, 16));      // low nibble of the first byte
        assertEquals(2, cpu.getGR(0, 17));      // then high nibbles
        assertEquals(3, cpu.getGR(0, 18));
        assertEquals(4, cpu.getGR(0, 19));
    }

    // --- original firmware ---------------------------------------------

    @Test
    void firmwareMatchesReferenceEmulator() throws IOException {
        InputStream romStream = getClass().getResourceAsStream("/UC2000.rom");
        assumeTrue(romStream != null, "UC2000.rom not available - skipping firmware test");

        UC2000Memory mem = new UC2000Memory();
        try (romStream) {
            mem.setInternal(romStream);
        }
        SeikoUC2000Hardware cpu = new SeikoUC2000Hardware(mem);

        Map<Integer, List<int[]>> keys = new HashMap<>();
        for (String line : readLines("/uc2000/keys.txt")) {
            String[] p = line.trim().split(" ");
            int[] ev = {Integer.parseInt(p[1]), Integer.parseInt(p[2])};
            keys.computeIfAbsent(Integer.parseInt(p[0]), k -> new ArrayList<>()).add(ev);
        }

        Map<Integer, String> golden = new HashMap<>();
        int lastStep = 0;
        for (String line : readLines("/uc2000/golden.txt")) {
            if (line.startsWith("#")) continue;
            int space = line.indexOf(' ');
            int step = Integer.parseInt(line.substring(0, space));
            golden.put(step, line.substring(space + 1));
            lastStep = Math.max(lastStep, step);
        }

        for (int step = 1; step <= lastStep; step++) {
            for (int[] ev : keys.getOrDefault(step - 1, List.of())) {
                if (ev[1] == 1) cpu.pressKey(ev[0]); else cpu.releaseKey(ev[0]);
            }
            int mcycles = cpu.runNextOpCode();
            String expected = golden.get(step);
            if (expected != null) {
                assertEquals(expected, state(cpu, mcycles), "state after step " + step);
            }
        }
    }

    private List<String> readLines(String resource) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(resource);
             BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            return r.lines().filter(l -> !l.isBlank()).toList();
        }
    }

    private static String state(SeikoUC2000Hardware cpu, int mcycles) {
        StringBuilder sr = new StringBuilder();
        for (int i = 0; i < 16; i++) sr.append(Integer.toHexString(cpu.getSR(i)));
        StringBuilder gr = new StringBuilder();
        for (int b = 0; b < 4; b++) {
            for (int i = 0; i < 32; i++) gr.append(Integer.toHexString(cpu.getGR(b, i)));
        }
        StringBuilder stack = new StringBuilder();
        for (int i = 0; i < cpu.getStackDepth(); i++) {
            if (i > 0) stack.append(',');
            stack.append(Integer.toHexString(cpu.getStack(i)));
        }
        return String.format("%d %03x %d %d %d %d %03x %s %s %s %d", mcycles, cpu.getPC(), cpu.getCB(),
                cpu.getAB(), cpu.getFlagC(), cpu.getFlagZ(), cpu.getMemory().getSA(), sr, gr, stack,
                cpu.getMachineCycles());
    }
}
