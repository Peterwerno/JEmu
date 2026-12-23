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
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;

import org.jemu.micro.asm.AsmResult;
import org.jemu.micro.asm.Assembler;
import org.jemu.micro.debug.SymbolTable;
import org.jemu.micro.m6809.tools.M6809Ops.Op;

/**
 * Assembler for the Motorola 6809 in Motorola syntax.
 * <pre>
 *         ORG  $0000
 * * a comment line
 * START   LDA  #$7F            ; immediate
 *         STA  &lt;$C8           ; direct (forced), &gt;$C800 extended (forced)
 *         LDX  #TEXT
 *         LDA  ,X+             ; indexed: ,R ,R+ ,R++ ,-R ,--R  n,R  A,R B,R D,R
 *         LEAY TABLE,PCR       ; program counter relative
 *         JSR  [VECTOR]        ; indirect
 *         PSHS A,B,X
 *         TFR  X,Y
 *         BNE  START
 * TEXT    FCC  "HELLO"         ; also FCB, FDB, RMB, ZMB, FILL value,count
 *         FCB  $80
 *         SETDP $D0            ; plain addresses $D0xx become direct
 * </pre>
 * Without {@code <} or {@code >} an address uses direct addressing if it is
 * known in the first pass and its high byte is the SETDP page (default 0).
 * Index offsets take the shortest form (5, 8 or 16 bits; {@code <<}, {@code <}
 * and {@code >} force one). Besides these, everything of the common
 * {@link Assembler} engine works (EQU, labels with or without colon,
 * expressions with {@code *} as the current address).
 */
public final class M6809Asm extends Assembler {

    /** name -> mode -> bytes (prefix and opcode). */
    private static final Map<String, Map<Integer, int[]>> FORMS = new HashMap<>();
    private static final Set<String> RESERVED = Set.of("A", "B", "D", "X", "Y", "U", "S", "PC", "PCR", "CC", "DP");
    private static final Set<String> DIRECTIVES = Set.of("FCB", "FDB", "FCC", "RMB", "ZMB", "BSZ", "FILL", "SETDP");
    private static final String[] PAIR_NAMES = {"D", "X", "Y", "U", "S", "PC", "", "", "A", "B", "CC", "DP"};

    static {
        for (int page = 0; page < 3; page++) {
            for (int op = 0; op < 256; op++) {
                Op o = M6809Ops.get(page, op);
                if (o.undocumented() || o.mode() == M6809Ops.PREFIX) {
                    continue;
                }
                int[] bytes = page == 0 ? new int[]{op} : new int[]{page == 1 ? 0x10 : 0x11, op};
                FORMS.computeIfAbsent(o.name(), k -> new HashMap<>()).putIfAbsent(o.mode(), bytes);
            }
        }
        alias("LSL", "ASL");
        alias("LSLA", "ASLA");
        alias("LSLB", "ASLB");
        alias("BHS", "BCC");
        alias("BLO", "BCS");
        alias("LBHS", "LBCC");
        alias("LBLO", "LBCS");
    }

    private static void alias(String name, String of) {
        FORMS.put(name, FORMS.get(of));
    }

    private int dp;
    /** Size choices made in pass 1, by line: they must stay the same in pass 2. */
    private final Map<Integer, Integer> choices = new HashMap<>();

    private M6809Asm(String source, String fileName) {
        super(source, fileName);
    }

    /** Assembles a source text. */
    public static AsmResult assemble(String source, String fileName) {
        return assemble(source, fileName, null);
    }

    /** Assembles with predefined names (e.g. the routines of a ROM); the program's own names win. */
    public static AsmResult assemble(String source, String fileName, SymbolTable predefined) {
        M6809Asm asm = new M6809Asm(source, fileName);
        if (predefined != null) {
            asm.setExternalNames(predefined::address);
        }
        return asm.run();
    }

    public static AsmResult assemble(Path file) throws IOException {
        return assemble(Files.readString(file, StandardCharsets.ISO_8859_1), file.getFileName().toString());
    }

    /** The line assembler of the debugger: one instruction at an address. */
    public static byte[] assembleInstruction(String line, int address, ToIntFunction<String> names) {
        M6809Asm asm = new M6809Asm("  " + line, "line");
        asm.setExternalNames(names);
        return asm.runLine(address);
    }

    /** The names of a machine's ROM ("vectrex"). */
    public static SymbolTable machineSymbols(String machine) {
        return SymbolTable.resource("/m6809/" + machine + ".sym");
    }

    public static boolean isInstruction(String word) {
        return FORMS.containsKey(word.toUpperCase(Locale.ROOT));
    }

    // ------------------------------------------------------------------

    @Override
    protected boolean isMnemonic(String word) {
        return FORMS.containsKey(word);
    }

    @Override
    protected boolean isReserved(String word) {
        return RESERVED.contains(word);
    }

    @Override
    protected boolean isExtraDirective(String word) {
        return DIRECTIVES.contains(word);
    }

    @Override
    protected boolean isCommentLine(String raw) {
        return raw.startsWith("*");
    }

    @Override
    protected boolean bigEndian() {
        return true;
    }

    @Override
    protected boolean starIsPc() {
        return true;
    }

    @Override
    protected int[] extraDirective(String op, String args) {
        switch (op) {
            case "FCB": {
                List<String> items = splitArgs(args);
                int[] out = new int[items.size()];
                for (int i = 0; i < out.length; i++) {
                    out[i] = byteValue(expr(items.get(i)));
                }
                return out;
            }
            case "FDB": {
                List<String> items = splitArgs(args);
                int[] out = new int[items.size() * 2];
                for (int i = 0; i < items.size(); i++) {
                    int v = expr(items.get(i));
                    out[2 * i] = (v >> 8) & 0xFF;
                    out[2 * i + 1] = v & 0xFF;
                }
                return out;
            }
            case "FCC": {
                String a = args.strip();
                if (a.length() < 2) {
                    throw new AsmError("FCC needs a text between delimiters, e.g. \"HELLO\"");
                }
                char delim = a.charAt(0);
                int end = a.indexOf(delim, 1);
                if (end < 0) {
                    throw new AsmError("closing " + delim + " missing");
                }
                String text = a.substring(1, end);
                List<Integer> out = new ArrayList<>();
                for (char ch : text.toCharArray()) {
                    out.add(ch & 0xFF);
                }
                String rest = a.substring(end + 1).strip();
                if (rest.startsWith(",")) {
                    for (String item : splitArgs(rest.substring(1))) {
                        out.add(byteValue(expr(item)));
                    }
                } else if (!rest.isEmpty()) {
                    throw new AsmError("cannot read '" + rest + "'");
                }
                return out.stream().mapToInt(Integer::intValue).toArray();
            }
            case "RMB":
                advance(exprDefined(args));
                return new int[0];
            case "ZMB": case "BSZ":
                return new int[Math.max(0, exprDefined(args))];
            case "FILL": {
                List<String> a = splitArgs(args);
                count(a, 2, op);
                int v = byteValue(expr(a.get(0)));
                int[] out = new int[Math.max(0, exprDefined(a.get(1)))];
                java.util.Arrays.fill(out, v);
                return out;
            }
            case "SETDP":
                dp = exprDefined(args) & 0xFF;
                return new int[0];
            default:
                return null;
        }
    }

    // ------------------------------------------------------------------

    /** Value of an expression if it is known already in pass 1, else null. */
    private Integer known(String s) {
        try {
            return exprDefined(s);
        } catch (AsmError ex) {
            return null;
        }
    }

    /** A size decided once (pass 1) for this line. */
    private int choose(int key, java.util.function.IntSupplier decide) {
        int k = lineNumber() * 4 + key;
        Integer c = choices.get(k);
        if (c == null || pass() == 1) {
            c = decide.getAsInt();
            choices.put(k, c);
        }
        return c;
    }

    private static int[] concat(int[] a, int... b) {
        int[] out = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    @Override
    protected int[] instruction(String op, List<String> args) {
        Map<Integer, int[]> forms = FORMS.get(op);
        String operand = String.join(",", args).strip();
        if (forms.containsKey(M6809Ops.INH)) {
            if (!operand.isEmpty()) {
                throw new AsmError(op + " takes no operand");
            }
            return forms.get(M6809Ops.INH);
        }
        if (operand.isEmpty()) {
            throw new AsmError(op + " needs an operand");
        }
        if (forms.containsKey(M6809Ops.REL8)) {
            int[] b = forms.get(M6809Ops.REL8);
            int target = expr(operand);
            int off = target - ((pc() + b.length + 1) & 0xFFFF);
            off = wrap16(off);
            if (pass() == 2 && (off < -128 || off > 127)) {
                throw new AsmError("branch too far (" + off + " bytes), use L" + op);
            }
            return concat(b, off & 0xFF);
        }
        if (forms.containsKey(M6809Ops.REL16)) {
            int[] b = forms.get(M6809Ops.REL16);
            int target = expr(operand);
            int off = (target - (pc() + b.length + 2)) & 0xFFFF;
            return concat(b, off >> 8, off & 0xFF);
        }
        if (forms.containsKey(M6809Ops.PAIR)) {
            List<String> a = splitArgs(operand);
            count(a, 2, op);
            return concat(forms.get(M6809Ops.PAIR), (pairCode(a.get(0)) << 4) | pairCode(a.get(1)));
        }
        if (forms.containsKey(M6809Ops.LIST_S) || forms.containsKey(M6809Ops.LIST_U)) {
            boolean onS = forms.containsKey(M6809Ops.LIST_S);
            int[] b = forms.get(onS ? M6809Ops.LIST_S : M6809Ops.LIST_U);
            return concat(b, regList(operand, onS));
        }
        if (operand.startsWith("#")) {
            String v = operand.substring(1);
            if (forms.containsKey(M6809Ops.IMM8)) {
                return concat(forms.get(M6809Ops.IMM8), byteValue(expr(v)));
            }
            if (forms.containsKey(M6809Ops.IMM16)) {
                int w = expr(v) & 0xFFFF;
                return concat(forms.get(M6809Ops.IMM16), w >> 8, w & 0xFF);
            }
            throw new AsmError(op + " has no immediate form");
        }
        if (operand.startsWith("[") || hasTopLevelComma(operand)) {
            int[] b = forms.get(M6809Ops.IDX);
            if (b == null) {
                throw new AsmError(op + " has no indexed form");
            }
            return concat(b, indexed(operand, b.length));
        }
        int[] dir = forms.get(M6809Ops.DIR);
        int[] ext = forms.get(M6809Ops.EXT);
        if (dir == null && ext == null) {
            throw new AsmError(op + " needs an indexed operand, e.g. 2,X");
        }
        String v = operand;
        boolean direct;
        if (v.startsWith("<")) {
            v = v.substring(1);
            direct = true;
        } else if (v.startsWith(">")) {
            v = v.substring(1);
            direct = false;
        } else {
            String fv = v;
            direct = choose(0, () -> {
                Integer k = known(fv);
                return k != null && ((k >> 8) & 0xFF) == dp ? 1 : 0;
            }) == 1;
        }
        if (direct && dir == null) {
            throw new AsmError(op + " has no direct form");
        }
        int value = expr(v);
        if (direct) {
            return concat(dir, value & 0xFF);
        }
        return concat(ext, (value >> 8) & 0xFF, value & 0xFF);
    }

    private static int wrap16(int off) {
        off &= 0xFFFF;
        return off >= 0x8000 ? off - 0x10000 : off;
    }

    private static boolean hasTopLevelComma(String s) {
        int depth = 0;
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (quote != 0) {
                if (ch == quote) {
                    quote = 0;
                }
            } else if (ch == '\'' || ch == '"') {
                quote = ch;
            } else if (ch == '(' || ch == '[') {
                depth++;
            } else if (ch == ')' || ch == ']') {
                depth--;
            } else if (ch == ',' && depth == 0) {
                return true;
            }
        }
        return false;
    }

    private static int pairCode(String r) {
        String u = r.strip().toUpperCase(Locale.ROOT);
        for (int i = 0; i < PAIR_NAMES.length; i++) {
            if (!PAIR_NAMES[i].isEmpty() && PAIR_NAMES[i].equals(u)) {
                return i;
            }
        }
        throw new AsmError("'" + r.strip() + "' is not a register (D X Y U S PC A B CC DP)");
    }

    private static int regList(String operand, boolean onS) {
        int pb = 0;
        for (String r : operand.split(",")) {
            String u = r.strip().toUpperCase(Locale.ROOT);
            pb |= switch (u) {
                case "CC" -> 0x01;
                case "A" -> 0x02;
                case "B" -> 0x04;
                case "D" -> 0x06;
                case "DP" -> 0x08;
                case "X" -> 0x10;
                case "Y" -> 0x20;
                case "U" -> {
                    if (!onS) {
                        throw new AsmError("U cannot be pushed on its own stack");
                    }
                    yield 0x40;
                }
                case "S" -> {
                    if (onS) {
                        throw new AsmError("S cannot be pushed on its own stack");
                    }
                    yield 0x40;
                }
                case "PC" -> 0x80;
                case "ALL" -> 0xFF;
                default -> {
                    if (u.startsWith("#")) {
                        yield 0;
                    }
                    throw new AsmError("'" + r.strip() + "' cannot be pushed or pulled");
                }
            };
            if (u.startsWith("#") && u.length() > 1) {
                pb |= Integer.decode(u.substring(1).replace("$", "0x")) & 0xFF;
            }
        }
        return pb;
    }

    private static int indexReg(String r) {
        return switch (r) {
            case "X" -> 0;
            case "Y" -> 1;
            case "U" -> 2;
            case "S" -> 3;
            default -> -1;
        };
    }

    /** The post byte and offset bytes of an indexed operand; opLen = prefix + opcode bytes. */
    private int[] indexed(String operand, int opLen) {
        boolean ind = false;
        String s = operand.strip();
        if (s.startsWith("[")) {
            if (!s.endsWith("]")) {
                throw new AsmError("']' missing");
            }
            ind = true;
            s = s.substring(1, s.length() - 1).strip();
        }
        int ib = ind ? 0x10 : 0;
        if (!hasTopLevelComma(s)) {
            if (!ind) {
                throw new AsmError("indexed operand expected");
            }
            String v = s.startsWith(">") ? s.substring(1) : s;
            int w = expr(v) & 0xFFFF;
            return new int[]{0x9F, w >> 8, w & 0xFF};
        }
        int comma = lastTopLevelComma(s);
        String left = s.substring(0, comma).strip();
        String right = s.substring(comma + 1).strip().toUpperCase(Locale.ROOT).replace(" ", "");
        if (right.equals("PCR") || right.equals("PC")) {
            return pcRelative(left, right.equals("PCR"), ib, opLen);
        }
        int inc = 0;
        String reg = right;
        if (reg.endsWith("++")) {
            inc = 2;
            reg = reg.substring(0, reg.length() - 2);
        } else if (reg.endsWith("+")) {
            inc = 1;
            reg = reg.substring(0, reg.length() - 1);
        } else if (reg.startsWith("--")) {
            inc = -2;
            reg = reg.substring(2);
        } else if (reg.startsWith("-")) {
            inc = -1;
            reg = reg.substring(1);
        }
        int r = indexReg(reg);
        if (r < 0) {
            throw new AsmError("'" + right + "' is not an index register (X Y U S, PCR)");
        }
        int rb = r << 5;
        if (inc != 0) {
            if (!left.isEmpty()) {
                throw new AsmError("auto increment/decrement takes no offset");
            }
            if (ind && (inc == 1 || inc == -1)) {
                throw new AsmError("[,R+] and [,-R] do not exist, use ++ or --");
            }
            int code = switch (inc) {
                case 1 -> 0x80;
                case 2 -> 0x81;
                case -1 -> 0x82;
                default -> 0x83;
            };
            return new int[]{code | rb | ib};
        }
        String lu = left.toUpperCase(Locale.ROOT);
        switch (lu) {
            case "" -> {
                return new int[]{0x84 | rb | ib};
            }
            case "A" -> {
                return new int[]{0x86 | rb | ib};
            }
            case "B" -> {
                return new int[]{0x85 | rb | ib};
            }
            case "D" -> {
                return new int[]{0x8B | rb | ib};
            }
            default -> {
            }
        }
        int size;     // 0 none, 5, 8, 16
        String v;
        if (left.startsWith("<<")) {
            v = left.substring(2);
            size = 5;
        } else if (left.startsWith("<")) {
            v = left.substring(1);
            size = 8;
        } else if (left.startsWith(">")) {
            v = left.substring(1);
            size = 16;
        } else {
            v = left;
            boolean indirect = ind;
            size = choose(1, () -> {
                Integer k = known(left);
                if (k == null) {
                    return 16;
                }
                int o = (short) k.intValue();
                if (o == 0) {
                    return 0;
                }
                if (o >= -16 && o <= 15 && !indirect) {
                    return 5;
                }
                return o >= -128 && o <= 127 ? 8 : 16;
            });
        }
        int off = expr(v);
        if (size == 0) {
            return new int[]{0x84 | rb | ib};
        }
        if (size == 5) {
            if (ind) {
                throw new AsmError("5-bit offsets cannot be indirect");
            }
            if (off < -16 || off > 15) {
                throw new AsmError("offset " + off + " does not fit in 5 bits");
            }
            return new int[]{rb | (off & 0x1F)};
        }
        if (size == 8) {
            if (pass() == 2 && (off < -128 || off > 255)) {
                throw new AsmError("offset " + off + " does not fit in 8 bits");
            }
            return new int[]{0x88 | rb | ib, off & 0xFF};
        }
        return new int[]{0x89 | rb | ib, (off >> 8) & 0xFF, off & 0xFF};
    }

    private int[] pcRelative(String left, boolean pcr, int ib, int opLen) {
        String v = left;
        int size;
        if (left.startsWith("<")) {
            v = left.substring(1);
            size = 8;
        } else if (left.startsWith(">")) {
            v = left.substring(1);
            size = 16;
        } else {
            String fv = v;
            size = choose(2, () -> {
                Integer k = known(fv);
                if (k == null) {
                    return 16;
                }
                int o = pcr ? wrap16(k - (pc() + opLen + 2)) : (short) k.intValue();
                return o >= -128 && o <= 127 ? 8 : 16;
            });
        }
        int value = expr(v);
        if (size == 8) {
            int o = pcr ? wrap16(value - (pc() + opLen + 2)) : value;
            if (pass() == 2 && (o < -128 || o > 127)) {
                throw new AsmError("offset " + o + " does not fit in 8 bits");
            }
            return new int[]{0x8C | ib, o & 0xFF};
        }
        int o = pcr ? (value - (pc() + opLen + 3)) & 0xFFFF : value & 0xFFFF;
        return new int[]{0x8D | ib, o >> 8, o & 0xFF};
    }

    private static int lastTopLevelComma(String s) {
        int depth = 0;
        int last = -1;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '(' || ch == '[') {
                depth++;
            } else if (ch == ')' || ch == ']') {
                depth--;
            } else if (ch == ',' && depth == 0) {
                last = i;
            }
        }
        return last;
    }

    /** Command line: {@code M6809Asm [--vectrex] source.asm [out.bin|out.hex] [-l listing]}. */
    public static void main(String[] args) throws IOException {
        SymbolTable names = null;
        List<String> rest = new ArrayList<>();
        for (String a : args) {
            if (a.equals("--vectrex")) {
                names = machineSymbols("vectrex");
            } else {
                rest.add(a);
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
        }, "M6809Asm [--vectrex]");
    }
}
