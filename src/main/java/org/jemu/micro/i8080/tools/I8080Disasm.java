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
package org.jemu.micro.i8080.tools;

import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;

/**
 * Disassembler for the Intel 8080 with Intel's mnemonics. The undocumented
 * duplicates are shown as what they do, marked with an asterisk
 * ({@code *NOP}, {@code *JMP}, {@code *CALL}, {@code *RET}).
 */
public final class I8080Disasm {

    private static final String[] REG = {"B", "C", "D", "E", "H", "L", "M", "A"};
    private static final String[] RP = {"B", "D", "H", "SP"};
    private static final String[] RP_PSW = {"B", "D", "H", "PSW"};
    private static final String[] CC = {"NZ", "Z", "NC", "C", "PO", "PE", "P", "M"};
    private static final String[] ALU = {"ADD", "ADC", "SUB", "SBB", "ANA", "XRA", "ORA", "CMP"};
    private static final String[] ALU_IMM = {"ADI", "ACI", "SUI", "SBI", "ANI", "XRI", "ORI", "CPI"};
    private static final String[] ROT = {"RLC", "RRC", "RAL", "RAR", "DAA", "CMA", "STC", "CMC"};

    /** Mnemonic with operand placeholders: n = byte, w = word. */
    private static final String[] TEXT = new String[256];
    private static final int[] LENGTH = new int[256];

    static {
        for (int op = 0; op < 256; op++) {
            String t;
            int x = op >> 6;
            int y = (op >> 3) & 7;
            int z = op & 7;
            int p = y >> 1;
            if (x == 1) {
                t = op == 0x76 ? "HLT" : "MOV " + REG[y] + "," + REG[z];
            } else if (x == 2) {
                t = ALU[y] + " " + REG[z];
            } else if (x == 0) {
                t = switch (z) {
                    case 0 -> y == 0 ? "NOP" : "*NOP";
                    case 1 -> (y & 1) == 0 ? "LXI " + RP[p] + ",w" : "DAD " + RP[p];
                    case 2 -> switch (y) {
                        case 0 -> "STAX B";
                        case 1 -> "LDAX B";
                        case 2 -> "STAX D";
                        case 3 -> "LDAX D";
                        case 4 -> "SHLD w";
                        case 5 -> "LHLD w";
                        case 6 -> "STA w";
                        default -> "LDA w";
                    };
                    case 3 -> ((y & 1) == 0 ? "INX " : "DCX ") + RP[p];
                    case 4 -> "INR " + REG[y];
                    case 5 -> "DCR " + REG[y];
                    case 6 -> "MVI " + REG[y] + ",n";
                    default -> ROT[y];
                };
            } else {
                t = switch (z) {
                    case 0 -> "R" + CC[y];
                    case 1 -> switch (y) {
                        case 1 -> "RET";
                        case 3 -> "*RET";
                        case 5 -> "PCHL";
                        case 7 -> "SPHL";
                        default -> "POP " + RP_PSW[p];
                    };
                    case 2 -> "J" + CC[y] + " w";
                    case 3 -> switch (y) {
                        case 0 -> "JMP w";
                        case 1 -> "*JMP w";
                        case 2 -> "OUT n";
                        case 3 -> "IN n";
                        case 4 -> "XTHL";
                        case 5 -> "XCHG";
                        case 6 -> "DI";
                        default -> "EI";
                    };
                    case 4 -> "C" + CC[y] + " w";
                    case 5 -> (y & 1) == 0 ? "PUSH " + RP_PSW[p] : (y == 1 ? "CALL w" : "*CALL w");
                    case 6 -> ALU_IMM[y] + " n";
                    default -> "RST " + y;
                };
            }
            TEXT[op] = t;
            LENGTH[op] = t.endsWith("w") ? 3 : t.endsWith("n") ? 2 : 1;
        }
    }

    private I8080Disasm() {
    }

    /** Length in bytes of the instruction with this opcode. */
    public static int length(int opcode) {
        return LENGTH[opcode & 0xFF];
    }

    /** True for the undocumented duplicates. */
    public static boolean isUndocumented(int opcode) {
        return TEXT[opcode & 0xFF].startsWith("*");
    }

    /** The instruction at address, e.g. "MVI A,3EH" or "JMP 0100H". */
    public static String disassemble(IntUnaryOperator memory, int address) {
        return disassemble(memory, address, null);
    }

    /**
     * The instruction at address; names (may be null) gives a label for a
     * word operand or null.
     */
    public static String disassemble(IntUnaryOperator memory, int address, IntFunction<String> names) {
        int op = memory.applyAsInt(address & 0xFFFF) & 0xFF;
        String t = TEXT[op];
        if (t.endsWith("w")) {
            int w = (memory.applyAsInt((address + 1) & 0xFFFF) & 0xFF)
                    | ((memory.applyAsInt((address + 2) & 0xFFFF) & 0xFF) << 8);
            String name = names == null ? null : names.apply(w);
            return t.substring(0, t.length() - 1) + (name != null ? name : hex(w, 4));
        }
        if (t.endsWith("n")) {
            int n = memory.applyAsInt((address + 1) & 0xFFFF) & 0xFF;
            return t.substring(0, t.length() - 1) + hex(n, 2);
        }
        return t;
    }

    /** Intel style hex: 3EH, 0FFH, 0100H. */
    public static String hex(int v, int digits) {
        String s = String.format("%0" + digits + "X", v);
        return (Character.isLetter(s.charAt(0)) ? "0" : "") + s + "H";
    }
}
