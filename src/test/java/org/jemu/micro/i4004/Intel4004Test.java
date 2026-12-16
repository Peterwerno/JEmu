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
package org.jemu.micro.i4004;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.jemu.micro.OpCodeException;
import org.jemu.micro.SyntaxErrorException;
import org.junit.jupiter.api.Test;

/**
 * The 4004 instructions as described in Intel's MCS-4 Assembly Language
 * Programming Manual (1973).
 */
public class Intel4004Test {

    private final Intel4004Debugger cpu = new Intel4004Debugger();
    private final MCS4 mcs4 = this.cpu.getSystem();

    /** Assembles the lines one after another, starting at address. */
    private int load(int address, String... lines) throws SyntaxErrorException {
        for (String line : lines) {
            for (byte b : this.cpu.translate(line)) {
                this.mcs4.writeRom(address++, b & 0xFF);
            }
        }
        return address;
    }

    private void run(int instructions) throws OpCodeException {
        for (int i = 0; i < instructions; i++) {
            this.cpu.runNextOpCode();
        }
    }

    /** Loads the program at 0 and runs it until the PC reaches the end of it. */
    private void runProgram(String... lines) throws Exception {
        int end = load(0, lines);
        this.cpu.setPC(0);
        for (int i = 0; i < 10_000 && this.cpu.getPC() != end; i++) {
            this.cpu.runNextOpCode();
        }
        assertEquals(end, this.cpu.getPC(), "program did not finish");
    }

    // ------------------------------------------------------------------
    // Arithmetic
    // ------------------------------------------------------------------

    @Test
    void addWithCarry() throws Exception {
        runProgram("LDM 9", "XCH R3", "LDM 8", "CLC", "ADD R3");      // 8 + 9 = 17
        assertEquals(1, this.cpu.getAcc());
        assertEquals(1, this.cpu.getCarry());
        this.cpu.reset();
        runProgram("LDM 2", "XCH R3", "LDM 3", "STC", "ADD R3");      // 3 + 2 + 1
        assertEquals(6, this.cpu.getAcc());
        assertEquals(0, this.cpu.getCarry());
    }

    @Test
    void subtractCarryMeansNoBorrow() throws Exception {
        // the manual: SUB adds the complement of the register and of the carry
        runProgram("LDM 2", "XCH R1", "LDM 6", "CLC", "SUB R1");      // 6 - 2
        assertEquals(4, this.cpu.getAcc());
        assertEquals(1, this.cpu.getCarry(), "no borrow");
        this.cpu.reset();
        runProgram("LDM 6", "XCH R1", "LDM 2", "CLC", "SUB R1");      // 2 - 6 = -4
        assertEquals(12, this.cpu.getAcc());
        assertEquals(0, this.cpu.getCarry(), "borrow");
        this.cpu.reset();
        runProgram("LDM 2", "XCH R1", "LDM 6", "STC", "SUB R1");      // 6 - 2 - 1 (borrow from before)
        assertEquals(3, this.cpu.getAcc());
        assertEquals(1, this.cpu.getCarry());
    }

    @Test
    void incrementAndDecrementAccumulator() throws Exception {
        runProgram("LDM 15", "IAC");
        assertEquals(0, this.cpu.getAcc());
        assertEquals(1, this.cpu.getCarry());
        runProgram("LDM 0", "DAC");                     // 0 - 1: borrow
        assertEquals(15, this.cpu.getAcc());
        assertEquals(0, this.cpu.getCarry());
        runProgram("LDM 5", "DAC");
        assertEquals(4, this.cpu.getAcc());
        assertEquals(1, this.cpu.getCarry(), "no borrow");
    }

    @Test
    void decimalAdjust() throws Exception {
        runProgram("CLC", "LDM 11", "DAA");              // 11 -> 1, carry
        assertEquals(1, this.cpu.getAcc());
        assertEquals(1, this.cpu.getCarry());
        runProgram("STC", "LDM 5", "DAA");               // carry set: +6
        assertEquals(11, this.cpu.getAcc());
        assertEquals(1, this.cpu.getCarry(), "the carry is never cleared by DAA");
        runProgram("CLC", "LDM 7", "DAA");
        assertEquals(7, this.cpu.getAcc());
        assertEquals(0, this.cpu.getCarry());
    }

    @Test
    void carryAndAccumulatorOperations() throws Exception {
        runProgram("STC", "TCS");
        assertEquals(10, this.cpu.getAcc());
        assertEquals(0, this.cpu.getCarry());
        runProgram("TCS");
        assertEquals(9, this.cpu.getAcc());
        runProgram("STC", "TCC");
        assertEquals(1, this.cpu.getAcc());
        assertEquals(0, this.cpu.getCarry());
        runProgram("LDM 5", "CMA", "CMC");
        assertEquals(10, this.cpu.getAcc());
        assertEquals(1, this.cpu.getCarry());
        runProgram("STC", "LDM 9", "CLB");
        assertEquals(0, this.cpu.getAcc());
        assertEquals(0, this.cpu.getCarry());
    }

    @Test
    void rotateThroughCarry() throws Exception {
        runProgram("CLC", "LDM 9", "RAL");               // 1001 -> 0010, C = 1
        assertEquals(2, this.cpu.getAcc());
        assertEquals(1, this.cpu.getCarry());
        runProgram("RAL");                               // 0010 + C -> 0101, C = 0
        assertEquals(5, this.cpu.getAcc());
        assertEquals(0, this.cpu.getCarry());
        runProgram("STC", "LDM 3", "RAR");               // C 0011 -> 1001, C = 1
        assertEquals(9, this.cpu.getAcc());
        assertEquals(1, this.cpu.getCarry());
    }

    @Test
    void keyboardProcess() throws Exception {
        int[] expected = {0, 1, 2, 15, 3, 15, 15, 15, 4, 15, 15, 15, 15, 15, 15, 15};
        for (int a = 0; a < 16; a++) {
            this.cpu.setPC(0);
            runProgram("LDM " + a, "KBP");
            assertEquals(expected[a], this.cpu.getAcc(), "KBP " + a);
        }
    }

    @Test
    void registerTransfers() throws Exception {
        runProgram("FIM P3, $A5", "LD R6", "XCH R7", "INC R6", "INC R6", "LDM 15", "XCH R0", "INC R0");
        // LD R6 -> A = 10; XCH R7 -> R7 = 10, A = 5; INC R6 twice -> R6 = 12
        assertEquals(12, this.cpu.getReg(6));
        assertEquals(10, this.cpu.getReg(7));
        assertEquals(0, this.cpu.getReg(0), "INC wraps");
        assertEquals(0, this.cpu.getCarry(), "INC does not touch the carry");
    }

    // ------------------------------------------------------------------
    // Jumps
    // ------------------------------------------------------------------

    @Test
    void conditionalJumps() throws Exception {
        String[][] cases = {   // condition, setup -> jumps?
            {"Z", "LDM 0", "y"}, {"Z", "LDM 1", "n"}, {"NZ", "LDM 1", "y"}, {"NZ", "LDM 0", "n"},
            {"C", "STC", "y"}, {"C", "CLC", "n"}, {"NC", "CLC", "y"}, {"NC", "STC", "n"},
            // invert applies to the whole condition: NZC = not (A = 0 or C = 1)
            {"ZC", "CLB", "y"}, {"NZC", "CLB", "n"}, {"NZC", "LDM 3", "y"},
            {"0", "CLB", "n"}, {"N", "CLB", "y"},
        };
        for (String[] c : cases) {
            this.cpu.reset();
            load(0, c[1], "CLC".equals(c[1]) || "STC".equals(c[1]) ? "LDM 1" : "NOP", "JCN " + c[0] + ", $20");
            run(3);
            assertEquals("y".equals(c[2]) ? 0x20 : 0x04, this.cpu.getPC(), "JCN " + c[0] + " after " + c[1]);
        }
    }

    @Test
    void testPinIsActiveLow() throws Exception {
        load(0, "JCN T, $40");
        this.cpu.setTestPin(true);
        run(1);
        assertEquals(2, this.cpu.getPC());
        this.cpu.setPC(0);
        this.cpu.setTestPin(false);
        run(1);
        assertEquals(0x40, this.cpu.getPC());
        this.cpu.setPC(0);
        load(0, "JCN NT, $40");
        run(1);
        assertEquals(2, this.cpu.getPC());
    }

    @Test
    void jumpsAtTheEndOfAPageGoToTheNextPage() throws Exception {
        load(0x1FE, "JCN N, $33");                  // last two bytes of page 1: target in page 2
        this.cpu.setPC(0x1FE);
        run(1);
        assertEquals(0x233, this.cpu.getPC());
        load(0x2FE, "ISZ R5, $10");
        this.cpu.setPC(0x2FE);
        run(1);
        assertEquals(0x310, this.cpu.getPC());
        load(0x3FD, "JCN N, $44");                  // ends at 0x3FE: still page 3
        this.cpu.setPC(0x3FD);
        run(1);
        assertEquals(0x344, this.cpu.getPC());
    }

    @Test
    void incrementAndSkipLoopsUntilZero() throws Exception {
        // R2 = 12: the loop body runs 4 times (13, 14, 15 jump back, 0 falls through)
        runProgram("LDM 12", "XCH R2", "CLB", "IAC", "ISZ R2, $03");
        assertEquals(4, this.cpu.getAcc());
        assertEquals(0, this.cpu.getReg(2));
    }

    @Test
    void unconditionalJumpAndSubroutines() throws Exception {
        load(0x000, "JMS $123", "LDM 1", "JUN $345");
        load(0x123, "JMS $200", "BBL 7");
        load(0x200, "BBL 3");
        run(1);
        assertEquals(0x123, this.cpu.getPC());
        run(1);
        assertEquals(0x200, this.cpu.getPC());
        assertEquals(0x125, this.cpu.getStack(0));
        assertEquals(0x002, this.cpu.getStack(1));
        run(1);
        assertEquals(0x125, this.cpu.getPC());
        assertEquals(3, this.cpu.getAcc());
        run(1);
        assertEquals(0x002, this.cpu.getPC());
        assertEquals(7, this.cpu.getAcc());
        run(2);
        assertEquals(0x345, this.cpu.getPC());
    }

    @Test
    void theStackHasThreeLevelsAndOverwritesTheOldest() throws Exception {
        load(0x000, "JMS $100");
        load(0x100, "JMS $200");
        load(0x200, "JMS $300");
        load(0x300, "JMS $400");            // 4th level: the return to 0x002 is lost
        load(0x400, "BBL 0");
        load(0x302, "BBL 0");
        load(0x202, "BBL 0");
        run(5);
        assertEquals(0x302, this.cpu.getPC());
        run(2);
        assertEquals(0x102, this.cpu.getPC());
        load(0x102, "BBL 0");
        run(1);
        assertEquals(0x302, this.cpu.getPC(), "the stack is a ring: the return to 0x002 was overwritten by 0x302");
    }

    @Test
    void indirectFetchAndJump() throws Exception {
        load(0x000, "FIM P0, $80", "FIN P5", "FIM P1, $40", "JIN P1");
        this.mcs4.writeRom(0x080, 0x9C);
        run(2);
        assertEquals(9, this.cpu.getReg(10));
        assertEquals(12, this.cpu.getReg(11));
        run(2);
        assertEquals(0x040, this.cpu.getPC());
        // FIN and JIN in the last byte of a page use the next page
        load(0x1FF, "FIN P2");
        this.mcs4.writeRom(0x280, 0x5A);
        this.mcs4.writeRom(0x180, 0x11);
        this.cpu.setPair(0, 0x80);
        this.cpu.setPC(0x1FF);
        run(1);
        assertEquals(0x5A, this.cpu.getPair(2));
        assertEquals(0x200, this.cpu.getPC());
        load(0x2FF, "JIN P0");
        this.cpu.setPC(0x2FF);
        run(1);
        assertEquals(0x380, this.cpu.getPC());
    }

    @Test
    void clockPeriods() throws Exception {
        load(0, "LDM 1", "JUN $010");
        load(0x10, "FIM P0, $00", "FIN P1");
        assertEquals(8, this.cpu.runNextOpCode());
        assertEquals(16, this.cpu.runNextOpCode());
        assertEquals(16, this.cpu.runNextOpCode());
        assertEquals(16, this.cpu.runNextOpCode(), "FIN: one byte, two cycles");
        assertEquals(6, this.cpu.getCycles());
    }

    @Test
    void illegalOpcodes() throws Exception {
        for (int op : new int[] {0x01, 0x0F, 0xFE, 0xFF}) {
            this.cpu.reset();
            this.mcs4.writeRom(0, op);
            assertThrows(OpCodeException.class, this.cpu::runNextOpCode);
        }
    }

    // ------------------------------------------------------------------
    // RAM and I/O
    // ------------------------------------------------------------------

    @Test
    void dataRamCharactersAndStatus() throws Exception {
        runProgram("FIM P0, $67", "SRC P0", "LDM 9", "WRM", "LDM 3", "WR2",
                "FIM P1, $60", "SRC P1", "LDM 4", "WRM");
        // SRC $67: chip 1, register 2, character 7
        assertEquals(9, this.mcs4.getRam(0, 1, 2, 7));
        assertEquals(3, this.mcs4.getStatus(0, 1, 2, 2));
        assertEquals(4, this.mcs4.getRam(0, 1, 2, 0));
        runProgram("SRC P0", "CLB", "RD2", "XCH R4", "RDM", "XCH R5", "STC", "LDM 2", "ADM");
        assertEquals(3, this.cpu.getReg(4));
        assertEquals(9, this.cpu.getReg(5));
        assertEquals(12, this.cpu.getAcc(), "2 + 9 + carry");
        runProgram("CLC", "LDM 15", "SBM");                // 15 - 9
        assertEquals(6, this.cpu.getAcc());
        assertEquals(1, this.cpu.getCarry());
    }

    @Test
    void designateCommandLineSelectsTheRamBank() throws Exception {
        runProgram("FIM P0, $00", "SRC P0",
                "LDM 0", "DCL", "LDM 1", "WRM",
                "LDM 1", "DCL", "LDM 2", "WRM",
                "LDM 2", "DCL", "LDM 3", "WRM",
                "LDM 4", "DCL", "LDM 4", "WRM",
                "LDM 7", "DCL", "RDM");
        for (int line = 0; line < 4; line++) {
            assertEquals(line + 1, this.mcs4.getRam(line, 0, 0, 0), "CM-RAM" + line);
        }
        assertEquals(2, this.cpu.getAcc(), "DCL 7 selects lines 1-3, reading the lowest");
        runProgram("LDM 3", "DCL", "LDM 8", "WRM");          // lines 1 and 2 together
        assertEquals(8, this.mcs4.getRam(1, 0, 0, 0));
        assertEquals(8, this.mcs4.getRam(2, 0, 0, 0));
        assertEquals(1, this.mcs4.getRam(0, 0, 0, 0));
    }

    @Test
    void ports() throws Exception {
        List<String> events = new ArrayList<>();
        this.mcs4.setIoListener(new MCS4.IoListener() {
            @Override
            public void romPortWritten(int chip, int value) { events.add("ROM" + chip + "=" + value); }
            @Override
            public int romPortRead(int chip, int lastOutput) { return chip == 3 ? 0xB : lastOutput; }
            @Override
            public void ramPortWritten(int cmLine, int chip, int value) { events.add("RAM" + cmLine + "." + chip + "=" + value); }
        });
        runProgram("FIM P0, $20", "SRC P0", "LDM 6", "WRR",          // ROM chip 2
                "FIM P0, $C0", "SRC P0", "LDM 2", "DCL", "LDM 5", "WMP", // RAM chip 3 on line 2
                "FIM P0, $30", "SRC P0", "RDR", "XCH R7",
                "FIM P0, $20", "SRC P0", "RDR");
        assertEquals(List.of("ROM2=6", "RAM2.3=5"), events);
        assertEquals(0xB, this.cpu.getReg(7));
        assertEquals(6, this.cpu.getAcc(), "an output port reads back its value");
    }

    /** An 8-digit BCD addition in RAM, the kind of loop the Busicom calculator is made of. */
    @Test
    void decimalAdditionInRam() throws Exception {
        long a = 12345678L, b = 87654329L;
        for (int i = 0; i < 8; i++) {   // least significant digit in character 0
            this.mcs4.setRam(0, 0, 0, i, (int)(a / pow10(i) % 10));
            this.mcs4.setRam(0, 0, 1, i, (int)(b / pow10(i) % 10));
        }
        runProgram(
                "FIM P0, $00",      // 00: register 0
                "FIM P1, $10",      // 02: register 1
                "LDM 8",            // 04
                "XCH R5",           // 05: R5 = 8 (counts up to 16)
                "CLC",              // 06
                "SRC P1",           // 07: loop
                "RDM",              // 08
                "SRC P0",           // 09
                "ADM",              // 0A
                "DAA",              // 0B
                "WRM",              // 0C
                "INC R1",           // 0D
                "INC R3",           // 0E
                "ISZ R5, $07");     // 0F
        long sum = 0;
        for (int i = 7; i >= 0; i--) {
            sum = sum * 10 + this.mcs4.getRam(0, 0, 0, i);
        }
        assertEquals((a + b) % 100_000_000L, sum);
        assertEquals(1, this.cpu.getCarry(), "overflow into a 9th digit");
    }

    private static long pow10(int n) {
        long p = 1;
        for (int i = 0; i < n; i++) {
            p *= 10;
        }
        return p;
    }

    // ------------------------------------------------------------------
    // Debugger
    // ------------------------------------------------------------------

    @Test
    void disassemblerAndAssemblerAgreeOnEveryOpcode() throws Exception {
        int checked = 0;
        for (int op = 0; op < 256; op++) {
            int len = Intel4004Debugger.instructionLength(op);
            String text = Intel4004Debugger.disassemble(0x100, op, 0x5C);
            if (text.startsWith("DB")) {
                continue;
            }
            byte[] code = this.cpu.translate(text);
            assertEquals(len, code.length, text);
            assertEquals(op, code[0] & 0xFF, text);
            if (len == 2) {
                assertEquals(0x5C, code[1] & 0xFF, text);
            }
            checked++;
        }
        assertEquals(256 - 15 - 2, checked, "all 46 instructions with all operands");
    }

    @Test
    void assemblerSyntax() throws Exception {
        assertEquals(0x2A, this.cpu.translate("fim 5p, 0x12")[0] & 0xFF, "Intel's pair names");
        assertEquals(0xBA, this.cpu.translate("XCHG R10")[0] & 0xFF, "the old spelling");
        assertEquals(0x1C, this.cpu.translate("JCN NZ, 10")[0] & 0xFF);
        assertEquals(0x1A, this.cpu.translate("JCN 10, 10")[0] & 0xFF);
        assertEquals(0x1A, this.cpu.translate("JCN CN, 10")[0] & 0xFF, "letters in any order");
        assertEquals(0x4F, this.cpu.translate("JUN 0FFFH")[0] & 0xFF);
        assertThrows(SyntaxErrorException.class, () -> this.cpu.translate("LDM 16"));
        assertThrows(SyntaxErrorException.class, () -> this.cpu.translate("ADD"));
        assertThrows(SyntaxErrorException.class, () -> this.cpu.translate("FOO"));
        assertTrue(this.cpu.getCode(0).equals("NOP"));
    }

    @Test
    void debuggerRegisters() throws Exception {
        this.cpu.setRegisterValue("P3", 0xA7);
        assertEquals(0xA, this.cpu.getRegisterValue("R6"));
        assertEquals(7, this.cpu.getRegisterValue("R7"));
        this.cpu.setRegisterValue("DCL", 5);
        assertEquals(5, this.cpu.getDCL());
        this.cpu.setRegisterValue("TEST", 0);
        assertEquals(false, this.cpu.getTestPin());
        assertThrows(org.jemu.micro.IllegalRegisterValueException.class, () -> this.cpu.setRegisterValue("A", 16));
        assertThrows(org.jemu.micro.IllegalRegisterException.class, () -> this.cpu.getRegisterValue("R16"));
        for (String name : this.cpu.getRegisterNames()) {
            this.cpu.getRegisterValue(name);
            this.cpu.getRegisterSize(name);
        }
    }
}
