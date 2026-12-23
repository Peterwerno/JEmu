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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;

import org.jemu.micro.m6809.tools.M6809Ops.Op;

/**
 * Disassembler for the 6809 in Motorola syntax ({@code LDA #$12},
 * {@code STA <$C8}, {@code JSR >$F192}, {@code LDA [,X++]},
 * {@code LEAX MSG,PCR}). Where the assembler would choose a shorter form,
 * the text forces the long one with {@code >} (and 8-bit index offsets with
 * {@code <}), so that the output assembles back to the same bytes.
 */
public final class M6809Disasm {

    /** One instruction: text, length, undocumented, address it refers to (or -1). */
    public record Line(String text, int length, boolean undocumented, int target) {
    }

    private static final String[] TFR_REGS = {"D", "X", "Y", "U", "S", "PC", "?6", "?7",
        "A", "B", "CC", "DP", "?C", "?D", "?E", "?F"};
    private static final String[] INDEX_REGS = {"X", "Y", "U", "S"};

    private M6809Disasm() {
    }

    private static String hex8(int v) {
        return String.format("$%02X", v & 0xFF);
    }

    private static String hex16(int v) {
        return String.format("$%04X", v & 0xFFFF);
    }

    private static String addr(int v, IntFunction<String> names) {
        String n = names == null ? null : names.apply(v & 0xFFFF);
        return n != null ? n : hex16(v);
    }

    /** Disassembles the instruction at address. */
    public static Line disassemble(IntUnaryOperator memory, int address, IntFunction<String> names) {
        int a = address & 0xFFFF;
        int len = 1;
        int page = 0;
        int op = memory.applyAsInt(a) & 0xFF;
        boolean extraPrefix = false;
        if (op == 0x10 || op == 0x11) {
            page = op == 0x10 ? 1 : 2;
            op = memory.applyAsInt((a + 1) & 0xFFFF) & 0xFF;
            len = 2;
            while (op == 0x10 || op == 0x11) {
                extraPrefix = true;
                op = memory.applyAsInt((a + len) & 0xFFFF) & 0xFF;
                len++;
            }
        }
        Op o = M6809Ops.get(page, op);
        if (o.mode() == M6809Ops.PREFIX) {
            return new Line("FCB " + hex8(op), len, true, -1);
        }
        int p = (a + len) & 0xFFFF;
        int b1 = memory.applyAsInt(p) & 0xFF;
        int w = (b1 << 8) | (memory.applyAsInt((p + 1) & 0xFFFF) & 0xFF);
        String name = o.name();
        String text;
        int target = -1;
        switch (o.mode()) {
            case M6809Ops.INH -> text = name;
            case M6809Ops.IMM8 -> {
                text = name + " #" + hex8(b1);
                len += 1;
            }
            case M6809Ops.IMM16 -> {
                text = name + " #" + hex16(w);
                len += 2;
            }
            case M6809Ops.DIR -> {
                text = name + " <" + hex8(b1);
                len += 1;
            }
            case M6809Ops.EXT -> {
                target = w;
                String n = names == null ? null : names.apply(w);
                text = name + " " + (n != null ? n : (w >> 8) == 0 ? ">" + hex16(w) : hex16(w));
                len += 2;
            }
            case M6809Ops.REL8 -> {
                target = (a + len + 1 + (byte) b1) & 0xFFFF;
                text = name + " " + addr(target, names);
                len += 1;
            }
            case M6809Ops.REL16 -> {
                target = (a + len + 2 + w) & 0xFFFF;
                text = name + " " + addr(target, names);
                len += 2;
            }
            case M6809Ops.PAIR -> {
                text = name + " " + TFR_REGS[b1 >> 4] + "," + TFR_REGS[b1 & 15];
                len += 1;
            }
            case M6809Ops.LIST_S, M6809Ops.LIST_U -> {
                text = name + " " + regList(b1, o.mode() == M6809Ops.LIST_S ? "U" : "S");
                len += 1;
            }
            default -> {   // IDX
                int extra = M6809Ops.indexedExtra(b1);
                int[] ex = new int[extra];
                for (int i = 0; i < extra; i++) {
                    ex[i] = memory.applyAsInt((p + 1 + i) & 0xFFFF) & 0xFF;
                }
                int next = (a + len + 1 + extra) & 0xFFFF;
                Indexed ix = indexed(b1, ex, next, names);
                text = name + " " + ix.text;
                target = ix.target;
                len += 1 + extra;
                if (ix.undocumented) {
                    return new Line(text, len, true, target);
                }
            }
        }
        return new Line(text, len, o.undocumented() || extraPrefix, target);
    }

    private record Indexed(String text, int target, boolean undocumented) {
    }

    private static Indexed indexed(int pb, int[] ex, int next, IntFunction<String> names) {
        String r = INDEX_REGS[(pb >> 5) & 3];
        if ((pb & 0x80) == 0) {
            int off = pb & 0x1F;
            if (off >= 16) {
                off -= 32;
            }
            return new Indexed((off == 0 ? "<<0" : signedDec(off)) + "," + r, -1, false);
        }
        boolean ind = (pb & 0x10) != 0;
        String t;
        int target = -1;
        boolean und = false;
        switch (pb & 0x0F) {
            case 0x0 -> {
                t = "," + r + "+";
                und = ind;
            }
            case 0x1 -> t = "," + r + "++";
            case 0x2 -> {
                t = ",-" + r;
                und = ind;
            }
            case 0x3 -> t = ",--" + r;
            case 0x4 -> t = "," + r;
            case 0x5 -> t = "B," + r;
            case 0x6 -> t = "A," + r;
            case 0x7 -> {
                t = "A," + r;
                und = true;
            }
            case 0x8 -> {
                int off = (byte) ex[0];
                t = (off >= -16 && off <= 15 ? "<" : "") + signedDec(off) + "," + r;
            }
            case 0x9 -> {
                int off = (short) ((ex[0] << 8) | ex[1]);
                t = (off >= -128 && off <= 127 ? ">" : "") + signedDec(off) + "," + r;
            }
            case 0xA -> {
                t = "?," + r;
                und = true;
            }
            case 0xB -> t = "D," + r;
            case 0xC -> {
                int off = (byte) ex[0];
                target = (next + off) & 0xFFFF;
                t = addr(target, names) + ",PCR";
            }
            case 0xD -> {
                int off = (short) ((ex[0] << 8) | ex[1]);
                target = (next + off) & 0xFFFF;
                t = (off >= -128 && off <= 127 ? ">" : "") + addr(target, names) + ",PCR";
            }
            case 0xE -> {
                t = "?," + r;
                und = true;
            }
            default -> {
                target = (ex[0] << 8) | ex[1];
                t = addr(target, names);
                und = !ind || (pb & 0x60) != 0;
                if (!ind) {
                    return new Indexed(t, target, true);
                }
            }
        }
        if (ind) {
            t = "[" + t + "]";
        }
        return new Indexed(t, target, und);
    }

    private static String signedDec(int v) {
        return Integer.toString(v);
    }

    /** Register list of PSHS/PULS/PSHU/PULU; other = the other stack pointer. */
    private static String regList(int pb, String other) {
        StringBuilder sb = new StringBuilder();
        String[] n = {"CC", "A", "B", "DP", "X", "Y", other, "PC"};
        for (int i = 0; i < 8; i++) {
            if ((pb & (1 << i)) != 0) {
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(n[i]);
            }
        }
        return sb.length() == 0 ? "#0" : sb.toString();
    }

    /** True if the instruction at address is a subroutine call (BSR, LBSR, JSR, SWI). */
    public static boolean isCall(IntUnaryOperator memory, int address) {
        int op = memory.applyAsInt(address & 0xFFFF) & 0xFF;
        if (op == 0x10 || op == 0x11) {
            return (memory.applyAsInt((address + 1) & 0xFFFF) & 0xFF) == 0x3F;
        }
        return op == 0x8D || op == 0x17 || op == 0x9D || op == 0xAD || op == 0xBD || op == 0x3F;
    }

    /** True if the instruction at address returns (RTS, RTI, PULS with PC). */
    public static boolean isReturn(IntUnaryOperator memory, int address) {
        int op = memory.applyAsInt(address & 0xFFFF) & 0xFF;
        if (op == 0x35) {
            return (memory.applyAsInt((address + 1) & 0xFFFF) & 0x80) != 0;
        }
        return op == 0x39 || op == 0x3B;
    }

    /** Disassembles a memory range as source text (with addresses as comments). */
    public static String listing(IntUnaryOperator memory, int from, int to, IntFunction<String> names) {
        StringBuilder sb = new StringBuilder();
        int a = from;
        while (a < to) {
            Line l = disassemble(memory, a, names);
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < l.length(); i++) {
                hex.append(String.format("%02X", memory.applyAsInt((a + i) & 0xFFFF) & 0xFF));
            }
            String label = names == null ? null : names.apply(a);
            sb.append(String.format("%-10s%-24s; %04X  %s%s%n", label == null ? "" : label, l.text(), a, hex,
                    l.undocumented() ? "  (undocumented)" : ""));
            a += l.length();
        }
        return sb.toString();
    }

    /** Command line: binary file, load address (hex) -> listing on stdout. */
    public static void main(String[] args) throws IOException {
        if (args.length < 2) {
            System.err.println("usage: M6809Disasm file.bin loadAddressHex");
            System.exit(2);
        }
        byte[] data = Files.readAllBytes(Path.of(args[0]));
        int base = Integer.parseInt(args[1], 16);
        int[] mem = new int[0x10000];
        for (int i = 0; i < data.length && base + i < 0x10000; i++) {
            mem[base + i] = data[i] & 0xFF;
        }
        System.out.print("        ORG " + hex16(base) + "\n");
        System.out.print(listing(ad -> mem[ad & 0xFFFF], base, Math.min(0x10000, base + data.length), null));
    }
}
