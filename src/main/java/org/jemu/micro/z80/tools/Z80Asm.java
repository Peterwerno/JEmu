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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;

import org.jemu.micro.asm.AsmResult;
import org.jemu.micro.asm.Assembler;
import org.jemu.micro.debug.SymbolTable;

/**
 * Two-pass assembler for the Zilog Z80 with Zilog's mnemonics:
 * <pre>
 *         ORG  8000H
 * START:  LD   HL,MSG
 * LOOP:   LD   A,(HL)
 *         OR   A
 *         RET  Z
 *         RST  10H            ; print on the Spectrum
 *         INC  HL
 *         JR   LOOP
 *         LD   (IX+5),A       ; index registers with displacement
 * MSG:    DEFM "Hello",13,0
 * </pre>
 * All instructions including the undocumented ones (SLL, IXH/IXL/IYH/IYL,
 * {@code RLC (IX+d),B} etc., IN F,(C), OUT (C),0). Directives, numbers and
 * expressions: see {@link Assembler}.
 * <p>
 * The instruction table is built from {@link Z80Disasm}: every encoding is
 * decoded once and its template becomes the pattern for the assembler.
 */
public final class Z80Asm extends Assembler {

    /** One pattern: the bytes (operands zero) and where the operands go. */
    private record Encoding(int[] bytes, Z80Disasm.Decoded decoded) {
    }

    private static final Map<String, Encoding> TABLE = new HashMap<>();
    private static final Set<String> MNEMONICS = new HashSet<>();
    private static final Set<String> RESERVED = Set.of("A", "B", "C", "D", "E", "H", "L", "I", "R", "F", "AF", "AF'",
            "BC", "DE", "HL", "SP", "IX", "IY", "IXH", "IXL", "IYH", "IYL", "NZ", "Z", "NC", "PO", "PE", "P", "M");

    static {
        List<int[]> sequences = new ArrayList<>();
        for (int op = 0; op < 256; op++) {
            if (op != 0xCB && op != 0xDD && op != 0xED && op != 0xFD) {
                sequences.add(new int[] {op, 0, 0, 0});
            }
        }
        for (int op = 0; op < 256; op++) {
            sequences.add(new int[] {0xCB, op, 0, 0});
        }
        for (int op = 0; op < 256; op++) {
            sequences.add(new int[] {0xED, op, 0, 0});
        }
        for (int prefix : new int[] {0xDD, 0xFD}) {
            for (int op = 0; op < 256; op++) {
                if (op != 0xCB) {
                    sequences.add(new int[] {prefix, op, 0, 0});
                }
            }
            for (int op = 0; op < 256; op++) {
                sequences.add(new int[] {prefix, 0xCB, 0, op});
            }
        }
        for (int[] seq : sequences) {
            Z80Disasm.Decoded d = Z80Disasm.decode(a -> seq[a & 3], 0);
            if (d.template().equals("NOP") && seq[0] != 0) {
                continue;                       // prefixes and holes doing nothing
            }
            String key = d.template();
            Encoding old = TABLE.get(key);
            if (old == null || (old.decoded().undocumented() && !d.undocumented())) {
                int[] bytes = new int[d.length()];
                System.arraycopy(seq, 0, bytes, 0, d.length());
                if (d.dispAt() == 2 && seq[1] == 0xCB) {
                    bytes[3] = seq[3];          // DD CB d op: the opcode after the displacement
                }
                TABLE.put(key, new Encoding(bytes, d));
            }
            int sp = key.indexOf(' ');
            MNEMONICS.add(sp < 0 ? key : key.substring(0, sp));
        }
    }

    private Z80Asm(String source, String fileName) {
        super(source, fileName);
    }

    public static AsmResult assemble(String source, String fileName) {
        return new Z80Asm(source, fileName).run();
    }

    /** With names from a symbol table (e.g. ROM routines) for what the source does not define. */
    public static AsmResult assemble(String source, String fileName, SymbolTable predefined) {
        Z80Asm asm = new Z80Asm(source, fileName);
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
        Z80Asm asm = new Z80Asm("  " + line, "line");
        asm.setExternalNames(names);
        return asm.runLine(address);
    }

    /** True if the word (any case) is a Z80 mnemonic. */
    public static boolean isInstruction(String word) {
        return MNEMONICS.contains(word.toUpperCase(Locale.ROOT));
    }

    @Override
    protected boolean isMnemonic(String word) {
        return MNEMONICS.contains(word);
    }

    @Override
    protected boolean isReserved(String word) {
        return RESERVED.contains(word);
    }

    // ------------------------------------------------------------------
    // operands
    // ------------------------------------------------------------------

    /** A way to read one operand: its form in the template and the value. */
    private record Form(String text, int value) {
    }

    @Override
    protected int[] instruction(String op, List<String> args) {
        if (args.size() > 3) {
            throw new AsmError("too many operands");
        }
        List<List<Form>> choices = new ArrayList<>();
        for (String a : args) {
            if (a.isEmpty()) {
                throw new AsmError("operand missing");
            }
            choices.add(forms(a));
        }
        int[] index = new int[choices.size()];
        while (true) {
            StringBuilder key = new StringBuilder(op);
            for (int i = 0; i < index.length; i++) {
                key.append(i == 0 ? " " : ",").append(choices.get(i).get(index[i]).text());
            }
            Encoding e = TABLE.get(key.toString());
            if (e != null) {
                return encode(e, choices, index);
            }
            int k = index.length - 1;
            while (k >= 0 && ++index[k] == choices.get(k).size()) {
                index[k] = 0;
                k--;
            }
            if (k < 0) {
                break;
            }
        }
        throw new AsmError("no such instruction: " + op + (args.isEmpty() ? "" : " " + String.join(",", args)));
    }

    /** The possible readings of an operand, the most specific first. */
    private List<Form> forms(String arg) {
        List<Form> out = new ArrayList<>();
        String u = arg.strip().toUpperCase(Locale.ROOT).replaceAll("\\s+", "");
        if (RESERVED.contains(u)) {
            out.add(new Form(u, 0));
            return out;
        }
        if (u.startsWith("(") && closingParen(u) == u.length() - 1) {
            String inner = u.substring(1, u.length() - 1);
            if (Set.of("BC", "DE", "HL", "SP", "C").contains(inner)) {
                out.add(new Form("(" + inner + ")", 0));
                return out;
            }
            if (inner.equals("IX") || inner.equals("IY")) {
                out.add(new Form("(" + inner + ")", 0));                  // JP (IX)
                out.add(new Form("(" + inner + Z80Disasm.D + ")", 0));    // (IX+0)
                return out;
            }
            if ((inner.startsWith("IX") || inner.startsWith("IY")) && inner.length() > 2
                    && (inner.charAt(2) == '+' || inner.charAt(2) == '-')) {
                String reg = inner.substring(0, 2);
                int d = expr(arg.strip().substring(1, arg.strip().length() - 1).strip().substring(2));
                out.add(new Form("(" + reg + Z80Disasm.D + ")", d));
                return out;
            }
            int v = expr(arg.strip().substring(1, arg.strip().length() - 1));
            out.add(new Form("(" + Z80Disasm.W + ")", v));
            out.add(new Form("(" + Z80Disasm.B + ")", v));
            return out;
        }
        int v = expr(arg);
        out.add(new Form(String.valueOf(v), v));                     // BIT 3, IM 1, OUT (C),0
        out.add(new Form(String.format("%02XH", v & 0xFF), v));     // RST 38H
        out.add(new Form(Z80Disasm.W, v));
        out.add(new Form(Z80Disasm.B, v));
        out.add(new Form(Z80Disasm.R, v));
        return out;
    }

    private static int closingParen(String s) {
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '(') {
                depth++;
            } else if (s.charAt(i) == ')' && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    private int[] encode(Encoding e, List<List<Form>> choices, int[] index) {
        int[] out = e.bytes().clone();
        Z80Disasm.Decoded d = e.decoded();
        for (int i = 0; i < index.length; i++) {
            Form f = choices.get(i).get(index[i]);
            String t = f.text();
            int v = f.value();
            if (t.contains(Z80Disasm.W)) {
                out[d.wordAt()] = v & 0xFF;
                out[d.wordAt() + 1] = (v >> 8) & 0xFF;
            } else if (t.contains(Z80Disasm.B)) {
                out[d.byteAt()] = byteValue(v);
            } else if (t.contains(Z80Disasm.D)) {
                if (v < -128 || v > 127) {
                    throw new AsmError("index displacement " + v + " is out of range (-128..127)");
                }
                out[d.dispAt()] = v & 0xFF;
            } else if (t.equals(Z80Disasm.R)) {
                int dist = v - ((pc() + d.length()) & 0xFFFF);
                if ((dist < -128 || dist > 127) && pass() == 2) {
                    throw new AsmError("jump too far for JR/DJNZ (" + dist + " bytes)");
                }
                out[d.relAt()] = dist & 0xFF;
            }
        }
        return out;
    }

    /** The names of a machine's ROM and system variables: "spectrum48", "zx81", "cpm" or "sms". */
    public static SymbolTable machineSymbols(String machine) {
        return SymbolTable.resource("/z80/" + machine + ".sym");
    }

    /**
     * {@code Z80Asm [--spectrum|--zx81|--cpm|--sms] source.asm [out.bin|out.hex|out.com] [-l listing]};
     * the option makes the names of that machine's ROM known.
     */
    public static void main(String[] args) throws IOException {
        SymbolTable names = null;
        List<String> rest = new ArrayList<>();
        for (String a : args) {
            switch (a) {
                case "--spectrum" -> names = machineSymbols("spectrum48");
                case "--zx81" -> names = machineSymbols("zx81");
                case "--cpm" -> names = machineSymbols("cpm");
                case "--sms" -> names = machineSymbols("sms");
                default -> rest.add(a);
            }
        }
        SymbolTable predefined = names;
        commandLine(rest.toArray(new String[0]), p -> {
            try {
                return assemble(Files.readString(p, StandardCharsets.ISO_8859_1), p.getFileName().toString(),
                        predefined);
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }, "Z80Asm [--spectrum|--zx81|--cpm|--sms]");
    }
}
