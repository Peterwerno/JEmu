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
package org.jemu.micro.z80.tools;

import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;

/**
 * Disassembler for the Zilog Z80 with Zilog's mnemonics: all prefixes (CB,
 * ED, DD, FD, DD CB, FD CB) including the undocumented instructions (SLL,
 * IXH/IXL/IYH/IYL, the DD CB forms that copy the result into a register,
 * IN F,(C), OUT (C),0 and the ED duplicates), which are marked.
 * <p>
 * An instruction is first decoded into a template with placeholders for its
 * operands; {@link Z80Asm} builds its table from these templates, so
 * assembler and disassembler always agree.
 */
public final class Z80Disasm {

    /** Placeholders in templates: 16-bit value, 8-bit value, index displacement, relative target. */
    static final String W = "\u00a7W";
    static final String B = "\u00a7B";
    static final String D = "\u00a7D";
    static final String R = "\u00a7R";

    /**
     * A decoded instruction: template (operands as placeholders), length in
     * bytes, byte offsets of the operands (-1 = none), undocumented.
     */
    public record Decoded(String template, int length, int wordAt, int byteAt, int dispAt, int relAt,
            boolean undocumented) {
    }

    private static final String[] R8 = {"B", "C", "D", "E", "H", "L", "(HL)", "A"};
    private static final String[] RP = {"BC", "DE", "HL", "SP"};
    private static final String[] RP2 = {"BC", "DE", "HL", "AF"};
    private static final String[] CC = {"NZ", "Z", "NC", "C", "PO", "PE", "P", "M"};
    private static final String[] ALU = {"ADD A,", "ADC A,", "SUB ", "SBC A,", "AND ", "XOR ", "OR ", "CP "};
    private static final String[] ROT = {"RLC", "RRC", "RL", "RR", "SLA", "SRA", "SLL", "SRL"};
    private static final String[] ROT_A = {"RLCA", "RRCA", "RLA", "RRA", "DAA", "CPL", "SCF", "CCF"};
    private static final String[][] BLOCK = {
        {"LDI", "CPI", "INI", "OUTI"}, {"LDD", "CPD", "IND", "OUTD"},
        {"LDIR", "CPIR", "INIR", "OTIR"}, {"LDDR", "CPDR", "INDR", "OTDR"}};

    private Z80Disasm() {
    }

    // ------------------------------------------------------------------
    // decoding
    // ------------------------------------------------------------------

    /** Builds the result of one decode. */
    private static final class Out {
        String text;
        int length;
        int wordAt = -1;
        int byteAt = -1;
        int dispAt = -1;
        int relAt = -1;
        boolean undoc;

        Decoded done() {
            return new Decoded(text, length, wordAt, byteAt, dispAt, relAt, undoc);
        }
    }

    /** Decodes the instruction at address into a template. */
    public static Decoded decode(IntUnaryOperator memory, int address) {
        int op = memory.applyAsInt(address & 0xFFFF) & 0xFF;
        Out o = new Out();
        switch (op) {
            case 0xCB -> cb(memory.applyAsInt((address + 1) & 0xFFFF) & 0xFF, o);
            case 0xED -> ed(memory.applyAsInt((address + 1) & 0xFFFF) & 0xFF, o);
            case 0xDD, 0xFD -> indexed(memory, address, op == 0xDD ? "IX" : "IY", o);
            default -> main(op, null, o);
        }
        return o.done();
    }

    /**
     * Unprefixed instruction; with ix = "IX"/"IY" the DD/FD version (offsets
     * then count the prefix: opcode at 1, displacement at 2).
     */
    private static void main(int op, String ix, Out o) {
        int x = op >> 6;
        int y = (op >> 3) & 7;
        int z = op & 7;
        int p = y >> 1;
        int q = y & 1;
        int base = ix == null ? 1 : 2;          // offset of the first operand byte
        o.length = base;
        switch (x) {
            case 0 -> {
                switch (z) {
                    case 0 -> {
                        switch (y) {
                            case 0 -> o.text = "NOP";
                            case 1 -> o.text = "EX AF,AF'";
                            case 2 -> rel(o, "DJNZ " + R, base);
                            case 3 -> rel(o, "JR " + R, base);
                            default -> rel(o, "JR " + CC[y - 4] + "," + R, base);
                        }
                    }
                    case 1 -> {
                        if (q == 0) {
                            word(o, "LD " + rp(p, ix) + "," + W, base);
                        } else {
                            o.text = "ADD " + hl(ix) + "," + rp(p, ix);
                        }
                    }
                    case 2 -> {
                        switch (y) {
                            case 0 -> o.text = "LD (BC),A";
                            case 1 -> o.text = "LD A,(BC)";
                            case 2 -> o.text = "LD (DE),A";
                            case 3 -> o.text = "LD A,(DE)";
                            case 4 -> word(o, "LD (" + W + ")," + hl(ix), base);
                            case 5 -> word(o, "LD " + hl(ix) + ",(" + W + ")", base);
                            case 6 -> word(o, "LD (" + W + "),A", base);
                            default -> word(o, "LD A,(" + W + ")", base);
                        }
                    }
                    case 3 -> o.text = (q == 0 ? "INC " : "DEC ") + rp(p, ix);
                    case 4 -> o.text = "INC " + r8(y, ix, o);
                    case 5 -> o.text = "DEC " + r8(y, ix, o);
                    case 6 -> {
                        String r = r8(y, ix, o);
                        o.text = "LD " + r + "," + B;
                        o.byteAt = o.length;
                        o.length++;
                    }
                    default -> o.text = ROT_A[y];
                }
            }
            case 1 -> {
                if (op == 0x76) {
                    o.text = "HALT";
                } else if (ix != null && (y == 6 || z == 6)) {
                    // with (IX+d) the other register stays H or L
                    String dst = y == 6 ? r8(6, ix, o) : R8[y];
                    String src = z == 6 ? r8(6, ix, o) : R8[z];
                    o.text = "LD " + dst + "," + src;
                } else {
                    String dst = r8(y, ix, o);
                    o.text = "LD " + dst + "," + r8(z, ix, o);
                }
            }
            case 2 -> o.text = ALU[y] + r8(z, ix, o);
            default -> {
                switch (z) {
                    case 0 -> o.text = "RET " + CC[y];
                    case 1 -> {
                        if (q == 0) {
                            o.text = "POP " + (p == 2 ? hl(ix) : RP2[p]);
                        } else {
                            switch (p) {
                                case 0 -> o.text = "RET";
                                case 1 -> o.text = "EXX";
                                case 2 -> o.text = "JP (" + hl(ix) + ")";
                                default -> o.text = "LD SP," + hl(ix);
                            }
                        }
                    }
                    case 2 -> word(o, "JP " + CC[y] + "," + W, base);
                    case 3 -> {
                        switch (y) {
                            case 0 -> word(o, "JP " + W, base);
                            case 2 -> {
                                o.text = "OUT (" + B + "),A";
                                o.byteAt = base;
                                o.length = base + 1;
                            }
                            case 3 -> {
                                o.text = "IN A,(" + B + ")";
                                o.byteAt = base;
                                o.length = base + 1;
                            }
                            case 4 -> o.text = "EX (SP)," + hl(ix);
                            case 5 -> o.text = "EX DE,HL";
                            case 6 -> o.text = "DI";
                            case 7 -> o.text = "EI";
                            default -> o.text = "?";          // CB, handled elsewhere
                        }
                    }
                    case 4 -> word(o, "CALL " + CC[y] + "," + W, base);
                    case 5 -> {
                        if (q == 0) {
                            o.text = "PUSH " + (p == 2 ? hl(ix) : RP2[p]);
                        } else {
                            word(o, "CALL " + W, base);
                        }
                    }
                    case 6 -> {
                        o.text = ALU[y] + B;
                        o.byteAt = base;
                        o.length = base + 1;
                    }
                    default -> o.text = String.format("RST %02XH", y * 8);
                }
            }
        }
    }

    private static void word(Out o, String text, int at) {
        o.text = text;
        o.wordAt = at;
        o.length = at + 2;
    }

    private static void rel(Out o, String text, int at) {
        o.text = text;
        o.relAt = at;
        o.length = at + 1;
    }

    private static String hl(String ix) {
        return ix == null ? "HL" : ix;
    }

    private static String rp(int p, String ix) {
        return p == 2 ? hl(ix) : RP[p];
    }

    /** Register y; with an index register H/L become IXH/IXL (undocumented) and (HL) becomes (IX+d). */
    private static String r8(int r, String ix, Out o) {
        if (ix == null) {
            return R8[r];
        }
        switch (r) {
            case 4 -> {
                o.undoc = true;
                return ix + "H";
            }
            case 5 -> {
                o.undoc = true;
                return ix + "L";
            }
            case 6 -> {
                if (o.dispAt < 0) {
                    o.dispAt = 2;
                    o.length++;
                }
                return "(" + ix + D + ")";
            }
            default -> {
                return R8[r];
            }
        }
    }

    private static void cb(int op, Out o) {
        int x = op >> 6;
        int y = (op >> 3) & 7;
        int z = op & 7;
        o.length = 2;
        switch (x) {
            case 0 -> {
                o.text = ROT[y] + " " + R8[z];
                o.undoc = y == 6;
            }
            case 1 -> o.text = "BIT " + y + "," + R8[z];
            case 2 -> o.text = "RES " + y + "," + R8[z];
            default -> o.text = "SET " + y + "," + R8[z];
        }
    }

    private static void ed(int op, Out o) {
        int x = op >> 6;
        int y = (op >> 3) & 7;
        int z = op & 7;
        int p = y >> 1;
        int q = y & 1;
        o.length = 2;
        if (x == 1) {
            switch (z) {
                case 0 -> {
                    o.text = y == 6 ? "IN F,(C)" : "IN " + R8[y] + ",(C)";
                    o.undoc = y == 6;
                }
                case 1 -> {
                    o.text = y == 6 ? "OUT (C),0" : "OUT (C)," + R8[y];
                    o.undoc = y == 6;
                }
                case 2 -> o.text = (q == 0 ? "SBC HL," : "ADC HL,") + RP[p];
                case 3 -> {
                    word(o, q == 0 ? "LD (" + W + ")," + RP[p] : "LD " + RP[p] + ",(" + W + ")", 2);
                    o.undoc = p == 2;
                }
                case 4 -> {
                    o.text = "NEG";
                    o.undoc = y != 0;
                }
                case 5 -> {
                    o.text = y == 1 ? "RETI" : "RETN";
                    o.undoc = y > 1;
                }
                case 6 -> {
                    int[] im = {0, 0, 1, 2, 0, 0, 1, 2};
                    o.text = "IM " + im[y];
                    o.undoc = y == 1 || y >= 4;
                }
                default -> {
                    String[] t = {"LD I,A", "LD R,A", "LD A,I", "LD A,R", "RRD", "RLD", "NOP", "NOP"};
                    o.text = t[y];
                    o.undoc = y >= 6;
                }
            }
        } else if (x == 2 && z <= 3 && y >= 4) {
            o.text = BLOCK[y - 4][z];
        } else {
            o.text = "NOP";
            o.undoc = true;
        }
    }

    private static void indexed(IntUnaryOperator memory, int address, String ix, Out o) {
        int op = memory.applyAsInt((address + 1) & 0xFFFF) & 0xFF;
        if (op == 0xCB) {
            int sub = memory.applyAsInt((address + 3) & 0xFFFF) & 0xFF;
            int x = sub >> 6;
            int y = (sub >> 3) & 7;
            int z = sub & 7;
            String m = "(" + ix + D + ")";
            o.length = 4;
            o.dispAt = 2;
            String copy = z == 6 ? "" : "," + R8[z];
            switch (x) {
                case 0 -> {
                    o.text = ROT[y] + " " + m + copy;
                    o.undoc = y == 6 || z != 6;
                }
                case 1 -> {
                    o.text = "BIT " + y + "," + m;
                    o.undoc = z != 6;
                }
                case 2 -> {
                    o.text = "RES " + y + "," + m + copy;
                    o.undoc = z != 6;
                }
                default -> {
                    o.text = "SET " + y + "," + m + copy;
                    o.undoc = z != 6;
                }
            }
            return;
        }
        if (op == 0xDD || op == 0xED || op == 0xFD || !usesHL(op)) {
            o.text = "NOP";                 // the prefix alone; the next instruction runs as usual
            o.length = 1;
            o.undoc = true;
            return;
        }
        main(op, ix, o);
    }

    /** True if DD/FD changes the instruction (it uses HL, H, L or (HL)). */
    private static boolean usesHL(int op) {
        if (op == 0xEB) {
            return false;                   // EX DE,HL stays
        }
        int x = op >> 6;
        int y = (op >> 3) & 7;
        int z = op & 7;
        return switch (x) {
            case 0 -> switch (z) {
                case 1 -> (y >> 1) == 2 || (y & 1) == 1;       // LD IX,nn and ADD IX,rp
                case 2 -> y == 4 || y == 5;
                case 3 -> (y >> 1) == 2;
                case 4, 5, 6 -> y == 4 || y == 5 || y == 6;
                default -> false;
            };
            case 1 -> op != 0x76 && (y == 4 || y == 5 || y == 6 || z == 4 || z == 5 || z == 6);
            case 2 -> z == 4 || z == 5 || z == 6;
            default -> op == 0xE1 || op == 0xE3 || op == 0xE5 || op == 0xE9 || op == 0xF9;
        };
    }

    // ------------------------------------------------------------------
    // text
    // ------------------------------------------------------------------

    /** Length of the instruction at address. */
    public static int length(IntUnaryOperator memory, int address) {
        return decode(memory, address).length();
    }

    /** The instruction at address, e.g. "LD A,(IX+05H)" or "JP 8000H". */
    public static String disassemble(IntUnaryOperator memory, int address) {
        return disassemble(memory, address, null);
    }

    /** The instruction at address; names (may be null) gives a label for an address or null. */
    public static String disassemble(IntUnaryOperator memory, int address, IntFunction<String> names) {
        return fill(decode(memory, address), memory, address, names);
    }

    /** The address a JP/CALL/JR/LD (nn) refers to, or -1. */
    public static int target(Decoded d, IntUnaryOperator memory, int address) {
        if (d.wordAt() >= 0) {
            return word(memory, address + d.wordAt());
        }
        if (d.relAt() >= 0) {
            return (address + d.length() + (byte) memory.applyAsInt((address + d.relAt()) & 0xFFFF)) & 0xFFFF;
        }
        return -1;
    }

    static String fill(Decoded d, IntUnaryOperator memory, int address, IntFunction<String> names) {
        String t = d.template();
        if (d.wordAt() >= 0) {
            int w = word(memory, address + d.wordAt());
            String name = names == null ? null : names.apply(w);
            t = t.replace(W, name != null ? name : hex(w, 4));
        }
        if (d.byteAt() >= 0) {
            t = t.replace(B, hex(memory.applyAsInt((address + d.byteAt()) & 0xFFFF) & 0xFF, 2));
        }
        if (d.dispAt() >= 0) {
            int disp = (byte) memory.applyAsInt((address + d.dispAt()) & 0xFFFF);
            t = t.replace(D, (disp < 0 ? "-" : "+") + hex(Math.abs(disp), 2));
        }
        if (d.relAt() >= 0) {
            int to = target(d, memory, address);
            String name = names == null ? null : names.apply(to);
            t = t.replace(R, name != null ? name : hex(to, 4));
        }
        return t;
    }

    private static int word(IntUnaryOperator memory, int at) {
        return (memory.applyAsInt(at & 0xFFFF) & 0xFF) | ((memory.applyAsInt((at + 1) & 0xFFFF) & 0xFF) << 8);
    }

    /** Intel style hex: 3EH, 0FFH, 0100H. */
    public static String hex(int v, int digits) {
        String s = String.format("%0" + digits + "X", v);
        return (Character.isLetter(s.charAt(0)) ? "0" : "") + s + "H";
    }
}
