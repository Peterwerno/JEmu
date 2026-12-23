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
package org.jemu.micro.m6809.tools;

/**
 * The 6809 opcode map, shared by the disassembler and the assembler: for each
 * opcode of the three pages its mnemonic, addressing mode and whether it is
 * undocumented.
 */
public final class M6809Ops {

    public static final int INH = 0;
    public static final int IMM8 = 1;
    public static final int IMM16 = 2;
    public static final int DIR = 3;
    public static final int IDX = 4;
    public static final int EXT = 5;
    public static final int REL8 = 6;
    public static final int REL16 = 7;
    /** TFR/EXG register pair. */
    public static final int PAIR = 8;
    /** PSHS/PULS register list. */
    public static final int LIST_S = 9;
    /** PSHU/PULU register list. */
    public static final int LIST_U = 10;
    /** A prefix byte ($10, $11). */
    public static final int PREFIX = 11;

    /** One opcode: mnemonic, mode, undocumented. */
    public record Op(String name, int mode, boolean undocumented) {
    }

    private static final Op[][] PAGES = new Op[3][256];

    private static final String[] RMW = {"NEG", "NEG", "XNC", "COM", "LSR", "LSR", "ROR", "ASR",
        "ASL", "ROL", "DEC", "XDEC", "INC", "TST", "JMP", "CLR"};
    private static final boolean[] RMW_UNDOC = {false, true, true, false, false, true, false, false,
        false, false, false, true, false, false, false, false};
    private static final String[] BRANCH = {"BRA", "BRN", "BHI", "BLS", "BCC", "BCS", "BNE", "BEQ",
        "BVC", "BVS", "BPL", "BMI", "BGE", "BLT", "BGT", "BLE"};
    private static final String[] ACC_A = {"SUBA", "CMPA", "SBCA", "SUBD", "ANDA", "BITA", "LDA", "STA",
        "EORA", "ADCA", "ORA", "ADDA", "CMPX", "JSR", "LDX", "STX"};
    private static final String[] ACC_B = {"SUBB", "CMPB", "SBCB", "ADDD", "ANDB", "BITB", "LDB", "STB",
        "EORB", "ADCB", "ORB", "ADDB", "LDD", "STD", "LDU", "STU"};

    static {
        Op[] p1 = PAGES[0];
        for (int i = 0; i < 16; i++) {
            p1[i] = new Op(RMW[i], DIR, RMW_UNDOC[i]);
            p1[0x60 + i] = new Op(RMW[i], IDX, RMW_UNDOC[i]);
            p1[0x70 + i] = new Op(RMW[i], EXT, RMW_UNDOC[i]);
            if (i != 0xE) {
                String n = RMW[i];
                boolean u = RMW_UNDOC[i];
                if (i == 0xF) {
                    n = "CLR";
                }
                p1[0x40 + i] = new Op(n + "A", INH, u);
                p1[0x50 + i] = new Op(n + "B", INH, u);
            }
            p1[0x20 + i] = new Op(BRANCH[i], REL8, false);
        }
        p1[0x4E] = new Op("XCLRA", INH, true);
        p1[0x5E] = new Op("XCLRB", INH, true);
        p1[0x10] = new Op("", PREFIX, false);
        p1[0x11] = new Op("", PREFIX, false);
        p1[0x12] = new Op("NOP", INH, false);
        p1[0x13] = new Op("SYNC", INH, false);
        p1[0x14] = new Op("HCF", INH, true);
        p1[0x15] = new Op("HCF", INH, true);
        p1[0x16] = new Op("LBRA", REL16, false);
        p1[0x17] = new Op("LBSR", REL16, false);
        p1[0x18] = new Op("X18", INH, true);
        p1[0x19] = new Op("DAA", INH, false);
        p1[0x1A] = new Op("ORCC", IMM8, false);
        p1[0x1B] = new Op("NOP", INH, true);
        p1[0x1C] = new Op("ANDCC", IMM8, false);
        p1[0x1D] = new Op("SEX", INH, false);
        p1[0x1E] = new Op("EXG", PAIR, false);
        p1[0x1F] = new Op("TFR", PAIR, false);
        p1[0x30] = new Op("LEAX", IDX, false);
        p1[0x31] = new Op("LEAY", IDX, false);
        p1[0x32] = new Op("LEAS", IDX, false);
        p1[0x33] = new Op("LEAU", IDX, false);
        p1[0x34] = new Op("PSHS", LIST_S, false);
        p1[0x35] = new Op("PULS", LIST_S, false);
        p1[0x36] = new Op("PSHU", LIST_U, false);
        p1[0x37] = new Op("PULU", LIST_U, false);
        p1[0x38] = new Op("ANDCC", IMM8, true);
        p1[0x39] = new Op("RTS", INH, false);
        p1[0x3A] = new Op("ABX", INH, false);
        p1[0x3B] = new Op("RTI", INH, false);
        p1[0x3C] = new Op("CWAI", IMM8, false);
        p1[0x3D] = new Op("MUL", INH, false);
        p1[0x3E] = new Op("XRES", INH, true);
        p1[0x3F] = new Op("SWI", INH, false);
        for (int i = 0; i < 16; i++) {
            boolean wide = i == 0x3 || i == 0xC || i == 0xE;
            for (int m = 0; m < 4; m++) {
                int mode = m == 0 ? (wide ? IMM16 : IMM8) : m == 1 ? DIR : m == 2 ? IDX : EXT;
                p1[0x80 + 16 * m + i] = new Op(ACC_A[i], mode, false);
                p1[0xC0 + 16 * m + i] = new Op(ACC_B[i], mode, false);
            }
        }
        p1[0x87] = new Op("STA", IMM8, true);
        p1[0xC7] = new Op("STB", IMM8, true);
        p1[0x8D] = new Op("BSR", REL8, false);
        p1[0x8F] = new Op("STX", IMM16, true);
        p1[0xCD] = new Op("HCF", INH, true);
        p1[0xCF] = new Op("STU", IMM16, true);

        Op[] p2 = PAGES[1];
        Op[] p3 = PAGES[2];
        for (int i = 0; i < 256; i++) {
            Op o = p1[i];
            Op und = new Op(o.name(), o.mode(), true);
            p2[i] = und;
            p3[i] = und;
        }
        for (int i = 1; i < 16; i++) {
            p2[0x20 + i] = new Op("L" + BRANCH[i], REL16, false);
        }
        p2[0x20] = new Op("LBRA", REL16, true);
        p2[0x3E] = new Op("SWI2", INH, true);
        p2[0x3F] = new Op("SWI2", INH, false);
        p3[0x3E] = new Op("XFIRQ", INH, true);
        p3[0x3F] = new Op("SWI3", INH, false);
        int[] modes = {IMM16, DIR, IDX, EXT};
        for (int m = 0; m < 4; m++) {
            p2[0x83 + 16 * m] = new Op("CMPD", modes[m], false);
            p2[0x8C + 16 * m] = new Op("CMPY", modes[m], false);
            p2[0x8E + 16 * m] = new Op("LDY", modes[m], false);
            p2[0x8F + 16 * m] = new Op("STY", modes[m], m == 0);
            p2[0xC3 + 16 * m] = new Op("XADDD", modes[m], true);
            p2[0xCE + 16 * m] = new Op("LDS", modes[m], false);
            p2[0xCF + 16 * m] = new Op("STS", modes[m], m == 0);
            p3[0x83 + 16 * m] = new Op("CMPU", modes[m], false);
            p3[0x8C + 16 * m] = new Op("CMPS", modes[m], false);
            p3[0xC3 + 16 * m] = new Op("XADDU", modes[m], true);
        }
    }

    private M6809Ops() {
    }

    /** The opcode on page 0 (no prefix), 1 ($10) or 2 ($11). */
    public static Op get(int page, int opcode) {
        return PAGES[page][opcode & 0xFF];
    }

    /** Bytes after the opcode for a mode (indexed: the post byte only). */
    public static int operandBytes(int mode) {
        return switch (mode) {
            case IMM8, DIR, REL8, PAIR, LIST_S, LIST_U, IDX -> 1;
            case IMM16, EXT, REL16 -> 2;
            default -> 0;
        };
    }

    /** Bytes following an indexed post byte. */
    public static int indexedExtra(int pb) {
        if ((pb & 0x80) == 0) {
            return 0;
        }
        return switch (pb & 0x0F) {
            case 0x8, 0xC -> 1;
            case 0x9, 0xD, 0xF -> 2;
            default -> 0;
        };
    }
}
