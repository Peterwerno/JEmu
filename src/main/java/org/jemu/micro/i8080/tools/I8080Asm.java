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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;

import org.jemu.micro.asm.AsmResult;
import org.jemu.micro.asm.Assembler;
import org.jemu.micro.debug.SymbolTable;

/**
 * Two-pass assembler for the Intel 8080 with Intel's mnemonics, in the style
 * of the old CP/M ASM:
 * <pre>
 *         ORG  0
 * START:  LXI  SP,STACK    ; comment
 * LOOP    MVI  A,'*'
 *         OUT  11H
 *         JMP  LOOP
 * COUNT   EQU  10
 * MSG:    DB   'Hello',0DH,0AH,0
 *         END  START
 * </pre>
 * Directives, numbers and expressions: see {@link Assembler}.
 */
public final class I8080Asm extends Assembler {

    private static final Map<String, Integer> REG = Map.of("B", 0, "C", 1, "D", 2, "E", 3, "H", 4, "L", 5, "M", 6, "A", 7);
    private static final Map<String, Integer> CC = Map.of("NZ", 0, "Z", 1, "NC", 2, "C", 3, "PO", 4, "PE", 5, "P", 6, "M", 7);
    private static final List<String> ALU = List.of("ADD", "ADC", "SUB", "SBB", "ANA", "XRA", "ORA", "CMP");
    private static final List<String> ALU_IMM = List.of("ADI", "ACI", "SUI", "SBI", "ANI", "XRI", "ORI", "CPI");
    /** Instructions without operands. */
    private static final Map<String, Integer> SIMPLE = new HashMap<>();

    static {
        String[][] simple = {
            {"NOP", "00"}, {"RLC", "07"}, {"RRC", "0F"}, {"RAL", "17"}, {"RAR", "1F"}, {"DAA", "27"},
            {"CMA", "2F"}, {"STC", "37"}, {"CMC", "3F"}, {"HLT", "76"}, {"RET", "C9"}, {"XTHL", "E3"},
            {"PCHL", "E9"}, {"XCHG", "EB"}, {"DI", "F3"}, {"SPHL", "F9"}, {"EI", "FB"},
            {"RNZ", "C0"}, {"RZ", "C8"}, {"RNC", "D0"}, {"RC", "D8"}, {"RPO", "E0"}, {"RPE", "E8"},
            {"RP", "F0"}, {"RM", "F8"}};
        for (String[] s : simple) {
            SIMPLE.put(s[0], Integer.parseInt(s[1], 16));
        }
    }

    private I8080Asm(String source, String fileName) {
        super(source, fileName);
    }

    public static AsmResult assemble(String source, String fileName) {
        return new I8080Asm(source, fileName).run();
    }

    /** With names from a symbol table for what the source does not define. */
    public static AsmResult assemble(String source, String fileName, SymbolTable predefined) {
        I8080Asm asm = new I8080Asm(source, fileName);
        if (predefined != null) {
            asm.setExternalNames(predefined::address);
        }
        return asm.run();
    }

    public static AsmResult assemble(Path file) throws IOException {
        return assemble(Files.readString(file, StandardCharsets.ISO_8859_1), file.getFileName().toString());
    }

    /**
     * One instruction at an address (the debugger's line assembler).
     *
     * @throws IllegalArgumentException with the reason
     */
    public static byte[] assembleInstruction(String line, int address, ToIntFunction<String> names) {
        I8080Asm asm = new I8080Asm("  " + line, "line");
        asm.setExternalNames(names);
        return asm.runLine(address);
    }

    /** True if the word (any case) is an 8080 mnemonic. */
    public static boolean isInstruction(String word) {
        String w = word.toUpperCase(java.util.Locale.ROOT);
        if (SIMPLE.containsKey(w) || ALU.contains(w) || ALU_IMM.contains(w)) {
            return true;
        }
        return switch (w) {
            case "MOV", "MVI", "LXI", "LDA", "STA", "LHLD", "SHLD", "LDAX", "STAX", "INR", "DCR",
                 "INX", "DCX", "DAD", "PUSH", "POP", "JMP", "CALL", "RST", "IN", "OUT" -> true;
            default -> w.length() >= 2 && (w.charAt(0) == 'J' || w.charAt(0) == 'C')
                    && CC.containsKey(w.substring(1));
        };
    }

    @Override
    protected boolean isMnemonic(String word) {
        return isInstruction(word);
    }

    @Override
    protected boolean isReserved(String word) {
        return REG.containsKey(word) || word.equals("SP") || word.equals("PSW");
    }

    @Override
    protected int[] instruction(String op, List<String> a) {
        Integer simple = SIMPLE.get(op);
        if (simple != null) {
            count(a, 0, op);
            return new int[] {simple};
        }
        int alu = ALU.indexOf(op);
        if (alu >= 0) {
            count(a, 1, op);
            return new int[] {0x80 | (alu << 3) | reg(a.get(0))};
        }
        alu = ALU_IMM.indexOf(op);
        if (alu >= 0) {
            count(a, 1, op);
            return new int[] {0xC6 | (alu << 3), byteValue(expr(a.get(0)))};
        }
        switch (op) {
            case "MOV" -> {
                count(a, 2, op);
                int d = reg(a.get(0));
                int s = reg(a.get(1));
                if (d == 6 && s == 6) {
                    throw new AsmError("MOV M,M does not exist (that is HLT)");
                }
                return new int[] {0x40 | (d << 3) | s};
            }
            case "MVI" -> {
                count(a, 2, op);
                return new int[] {0x06 | (reg(a.get(0)) << 3), byteValue(expr(a.get(1)))};
            }
            case "INR", "DCR" -> {
                count(a, 1, op);
                return new int[] {(op.equals("INR") ? 0x04 : 0x05) | (reg(a.get(0)) << 3)};
            }
            case "LXI" -> {
                count(a, 2, op);
                return word(0x01 | (rp(a.get(0), false) << 4), expr(a.get(1)));
            }
            case "INX", "DCX", "DAD" -> {
                count(a, 1, op);
                int base = op.equals("INX") ? 0x03 : op.equals("DCX") ? 0x0B : 0x09;
                return new int[] {base | (rp(a.get(0), false) << 4)};
            }
            case "PUSH", "POP" -> {
                count(a, 1, op);
                return new int[] {(op.equals("PUSH") ? 0xC5 : 0xC1) | (rp(a.get(0), true) << 4)};
            }
            case "LDAX", "STAX" -> {
                count(a, 1, op);
                int p = rp(a.get(0), false);
                if (p > 1) {
                    throw new AsmError(op + " takes B or D");
                }
                return new int[] {(op.equals("STAX") ? 0x02 : 0x0A) | (p << 4)};
            }
            case "LDA", "STA", "LHLD", "SHLD", "JMP", "CALL" -> {
                count(a, 1, op);
                int code = switch (op) {
                    case "LDA" -> 0x3A;
                    case "STA" -> 0x32;
                    case "LHLD" -> 0x2A;
                    case "SHLD" -> 0x22;
                    case "JMP" -> 0xC3;
                    default -> 0xCD;
                };
                return word(code, expr(a.get(0)));
            }
            case "IN", "OUT" -> {
                count(a, 1, op);
                return new int[] {op.equals("IN") ? 0xDB : 0xD3, byteValue(expr(a.get(0)))};
            }
            case "RST" -> {
                count(a, 1, op);
                int n = expr(a.get(0));
                if (n < 0 || n > 7) {
                    throw new AsmError("RST takes 0..7");
                }
                return new int[] {0xC7 | (n << 3)};
            }
            default -> {
                // Jcc / Ccc
                count(a, 1, op);
                int cc = CC.get(op.substring(1));
                return word((op.charAt(0) == 'J' ? 0xC2 : 0xC4) | (cc << 3), expr(a.get(0)));
            }
        }
    }

    private static int[] word(int op, int v) {
        return new int[] {op, v & 0xFF, (v >> 8) & 0xFF};
    }

    private int reg(String s) {
        Integer r = REG.get(s.strip().toUpperCase(java.util.Locale.ROOT));
        if (r == null) {
            int v = expr(s);                // the old assemblers also accept 0..7
            if (v < 0 || v > 7) {
                throw new AsmError("register expected, not '" + s + "'");
            }
            return v;
        }
        return r;
    }

    private static int rp(String s, boolean psw) {
        String u = s.strip().toUpperCase(java.util.Locale.ROOT);
        switch (u) {
            case "B", "BC" -> {
                return 0;
            }
            case "D", "DE" -> {
                return 1;
            }
            case "H", "HL" -> {
                return 2;
            }
            case "SP" -> {
                if (psw) {
                    throw new AsmError("PUSH/POP take B, D, H or PSW");
                }
                return 3;
            }
            case "PSW" -> {
                if (!psw) {
                    throw new AsmError("PSW only with PUSH and POP");
                }
                return 3;
            }
            default -> throw new AsmError("register pair expected, not '" + s + "'");
        }
    }

    /** {@code I8080Asm source.asm [out.bin|out.hex|out.com] [-l listing]}. */
    public static void main(String[] args) throws IOException {
        commandLine(args, p -> {
            try {
                return assemble(p);
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }, "I8080Asm");
    }
}
