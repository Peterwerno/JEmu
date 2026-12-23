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
package org.jemu.micro.asm;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.ToIntFunction;

import org.jemu.micro.asm.AsmResult.Message;

/**
 * The engine of JEmu's assemblers for 8-bit processors with 16-bit
 * addresses: two passes, labels, directives and expressions; the
 * instructions come from the subclass.
 * <p>
 * Source format (as the old CP/M and Zilog assemblers):
 * <pre>
 *         ORG  100H
 * START:  ...              ; comment
 * LOOP    ...              ; a label in column 1 needs no colon
 * COUNT   EQU  10          ; also SET (may change) and =
 * MSG:    DB   'Hello',0DH,0AH,0     ; also DEFB, DEFM, "text"
 * TABLE:  DW   START, LOOP+3         ; also DEFW
 * BUF:    DS   16                    ; also DEFS
 *         END  START
 * </pre>
 * Numbers: 123, 123D, 0FFH, $FF, #FF, 0xFF, 1010B, %1010, 17Q, 17O, 'c',
 * "c"; {@code $} is the current address. Operators (low to high): OR XOR |
 * ^, AND &amp;, NOT, SHL SHR &lt;&lt; &gt;&gt;, + -, * / MOD %, unary - + ~
 * HIGH LOW, parentheses.
 */
public abstract class Assembler {

    /** An error in one line; the message is shown with the line number. */
    public static final class AsmError extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public AsmError(String text) {
            super(text);
        }
    }

    private static final List<String> DIRECTIVES = List.of("ORG", "EQU", "SET", "DB", "DEFB", "DEFM", "DM", "DW",
            "DEFW", "DS", "DEFS", "END", "TITLE", "PAGE", "NAME", "LIST", "NOLIST");

    private final String fileName;
    private final List<String> lines;
    private final AsmResult result = new AsmResult();
    private final Map<String, Integer> symbols = new HashMap<>();
    private final Set<String> setNames = new HashSet<>();
    private ToIntFunction<String> external = name -> -1;
    private int pass;
    private int pc;
    private int lineNo;
    private boolean ended;
    private boolean undefinedSeen;
    private int origin;

    protected Assembler(String source, String fileName) {
        this.fileName = fileName;
        this.lines = source.lines().toList();
    }

    // ------------------------------------------------------------------
    // what the processor brings
    // ------------------------------------------------------------------

    /** True if the word (upper case) is an instruction. */
    protected abstract boolean isMnemonic(String word);

    /** True if the word (upper case) is a register or condition name, which cannot be a label. */
    protected abstract boolean isReserved(String word);

    /** Encodes one instruction; op is upper case, args are the operands as written. */
    protected abstract int[] instruction(String op, List<String> args);

    /** True if the processor's own directives include this word (upper case). */
    protected boolean isExtraDirective(String word) {
        return false;
    }

    /**
     * The processor's own directives (e.g. FCB, RMB): the bytes to emit, or
     * null if op is not one of them. {@link #advance} reserves space.
     */
    protected int[] extraDirective(String op, String args) {
        return null;
    }

    /** True if the whole line is a comment (besides lines starting with ';'). */
    protected boolean isCommentLine(String raw) {
        return false;
    }

    /** True if DW stores the high byte first (Motorola). */
    protected boolean bigEndian() {
        return false;
    }

    /** True if '*' as a value is the current address (Motorola). */
    protected boolean starIsPc() {
        return false;
    }

    // ------------------------------------------------------------------
    // running
    // ------------------------------------------------------------------

    /** Names not defined in the source are looked up here (e.g. ROM routines); -1 = unknown. */
    protected void setExternalNames(ToIntFunction<String> names) {
        external = names == null ? n -> -1 : names;
    }

    /** Assembles the whole source. */
    protected AsmResult run() {
        run(1);
        run(2);                                     // also after errors, to report undefined names
        result.errors.sort(Comparator.comparingInt(Message::line));
        return result;
    }

    /**
     * Assembles a single line at the given address (the line assembler of
     * the debuggers).
     *
     * @throws IllegalArgumentException with the reason
     */
    protected byte[] runLine(int address) {
        origin = address & 0xFFFF;
        run(1);
        run(2);
        if (!result.errors.isEmpty()) {
            throw new IllegalArgumentException(result.errors.get(0).text());
        }
        if (result.start < 0) {
            return new byte[0];
        }
        byte[] out = new byte[(result.end - result.start) & 0xFFFF];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) result.memory[(result.start + i) & 0xFFFF];
        }
        return out;
    }

    private void run(int p) {
        pass = p;
        pc = origin;
        ended = false;
        result.listing.clear();
        for (int i = 0; i < lines.size() && !ended; i++) {
            lineNo = i + 1;
            int before = pc;
            int[] bytes = new int[0];
            try {
                bytes = line(lines.get(i));
            } catch (AsmError ex) {
                if (pass == 2 || !ex.getMessage().startsWith("undefined")) {
                    error(ex.getMessage());
                }
            }
            if (pass == 2) {
                listLine(before, bytes, lines.get(i));
            }
        }
        if (pass == 2) {
            result.labels.putAll(new TreeMap<>(symbols));
        }
    }

    protected final int pass() {
        return pass;
    }

    /** The source line being assembled (1 = first). */
    protected final int lineNumber() {
        return lineNo;
    }

    /** Moves the address on without emitting bytes (reserving space). */
    protected final void advance(int n) {
        pc = (pc + n) & 0xFFFF;
    }

    /** The address of the instruction being assembled. */
    protected final int pc() {
        return pc;
    }

    private void error(String text) {
        Message m = new Message(fileName, lineNo, text);
        if (!result.errors.contains(m)) {
            result.errors.add(m);
        }
    }

    protected final void warning(String text) {
        if (pass == 2) {
            result.warnings.add(new Message(fileName, lineNo, text));
        }
    }

    private void listLine(int address, int[] bytes, String text) {
        StringBuilder hex = new StringBuilder();
        for (int i = 0; i < Math.min(bytes.length, 4); i++) {
            hex.append(String.format("%02X", bytes[i]));
        }
        result.listing.add(String.format("%5d  %s  %-8s  %s", lineNo,
                bytes.length > 0 ? String.format("%04X", address) : "    ", hex, text));
    }

    // ------------------------------------------------------------------
    // one line
    // ------------------------------------------------------------------

    private static boolean isQuote(char ch) {
        return ch == '\'' || ch == '"';
    }

    /** Splits off the comment (outside quotes). */
    private static String stripComment(String s) {
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (quote != 0) {
                if (ch == quote) {
                    quote = 0;
                }
            } else if (isQuote(ch) && !afAt(s, i)) {
                quote = ch;
            } else if (ch == ';') {
                return s.substring(0, i);
            }
        }
        return s;
    }

    /** The apostrophe of AF' is no quote. */
    private static boolean afAt(String s, int i) {
        return s.charAt(i) == '\'' && i >= 2 && s.substring(i - 2, i).equalsIgnoreCase("AF")
                && (i < 3 || !Character.isLetterOrDigit(s.charAt(i - 3)));
    }

    private int[] line(String raw) {
        if (isCommentLine(raw)) {
            return new int[0];
        }
        String s = stripComment(raw);
        if (s.isBlank()) {
            return new int[0];
        }
        String label = null;
        String rest;
        boolean column1 = !Character.isWhitespace(s.charAt(0));
        String trimmed = s.strip();
        int sp = firstSpace(trimmed);
        String first = sp < 0 ? trimmed : trimmed.substring(0, sp);
        String after = sp < 0 ? "" : trimmed.substring(sp).strip();
        String firstUp = first.toUpperCase(Locale.ROOT);
        if (first.endsWith(":")) {
            label = first.substring(0, first.length() - 1);
            rest = after;
        } else if (column1 && !(isMnemonic(firstUp) || DIRECTIVES.contains(firstUp) || isExtraDirective(firstUp)) || isEquate(after)) {
            label = first;
            rest = after;
        } else {
            rest = trimmed;
        }
        sp = firstSpace(rest);
        String op = (sp < 0 ? rest : rest.substring(0, sp)).toUpperCase(Locale.ROOT);
        String args = sp < 0 ? "" : rest.substring(sp).strip();
        if (op.equals("=")) {
            op = "EQU";
        }
        if (label != null) {
            label = label.toUpperCase(Locale.ROOT);
            if (!label.matches("[A-Z_?@.][A-Z0-9_?@.$]*")) {
                throw new AsmError("bad label '" + label + "'");
            }
            if (isMnemonic(label) || isReserved(label)) {
                throw new AsmError("'" + label + "' is a reserved word");
            }
            if (op.equals("EQU") || op.equals("SET") && !isSetInstruction(args)) {
                define(label, expr(args), op.equals("SET"));
                result.constants.add(label);
                return new int[0];
            }
            define(label, pc, false);
        }
        if (op.isEmpty()) {
            return new int[0];
        }
        return statement(op, args);
    }

    /** The Z80 has an instruction SET b,r - with a comma it is that, not the directive. */
    private boolean isSetInstruction(String args) {
        return isMnemonic("SET") && args.contains(",");
    }

    private static boolean isEquate(String after) {
        String u = after.toUpperCase(Locale.ROOT);
        return u.startsWith("EQU ") || u.startsWith("EQU\t") || u.startsWith("SET ") || u.startsWith("=");
    }

    private static int firstSpace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    private void define(String name, int value, boolean redefinable) {
        if (pass == 1 && symbols.containsKey(name) && !redefinable && !setNames.contains(name)) {
            throw new AsmError("'" + name + "' is defined twice");
        }
        symbols.put(name, value & 0xFFFF);
        if (redefinable) {
            setNames.add(name);
        }
    }

    private int[] statement(String op, String args) {
        switch (op) {
            case "ORG" -> {
                pc = exprDefined(args) & 0xFFFF;
                return new int[0];
            }
            case "END" -> {
                if (!args.isBlank()) {
                    result.entry = expr(args);
                }
                ended = true;
                return new int[0];
            }
            case "DS", "DEFS" -> {
                List<String> a = splitArgs(args);
                int n = exprDefined(a.get(0));
                if (a.size() > 1) {
                    int fill = byteValue(expr(a.get(1)));
                    int[] out = new int[Math.max(0, n)];
                    java.util.Arrays.fill(out, fill);
                    return emit(out);
                }
                pc = (pc + n) & 0xFFFF;
                return new int[0];
            }
            case "TITLE", "PAGE", "NAME", "LIST", "NOLIST" -> {
                return new int[0];
            }
            case "DB", "DEFB", "DEFM", "DM" -> {
                List<Integer> out = new ArrayList<>();
                for (String item : splitArgs(args)) {
                    if (item.length() >= 2 && isQuote(item.charAt(0)) && item.charAt(item.length() - 1) == item.charAt(0)
                            && item.length() != 3) {
                        String q = String.valueOf(item.charAt(0));
                        String str = item.substring(1, item.length() - 1).replace(q + q, q);
                        for (char ch : str.toCharArray()) {
                            out.add(ch & 0xFF);
                        }
                    } else {
                        out.add(byteValue(expr(item)));
                    }
                }
                return emit(out.stream().mapToInt(Integer::intValue).toArray());
            }
            case "DW", "DEFW" -> {
                List<String> items = splitArgs(args);
                int[] out = new int[items.size() * 2];
                for (int i = 0; i < items.size(); i++) {
                    int v = expr(items.get(i));
                    out[2 * i] = bigEndian() ? (v >> 8) & 0xFF : v & 0xFF;
                    out[2 * i + 1] = bigEndian() ? v & 0xFF : (v >> 8) & 0xFF;
                }
                return emit(out);
            }
            case "EQU" -> throw new AsmError("EQU needs a name");
            case "SET" -> {
                if (isSetInstruction(args)) {
                    return emit(instruction(op, splitArgs(args)));
                }
                throw new AsmError("SET needs a name");
            }
            default -> {
                int[] extra = extraDirective(op, args);
                if (extra != null) {
                    return emit(extra);
                }
                if (!isMnemonic(op)) {
                    throw new AsmError("unknown instruction '" + op + "'");
                }
                return emit(instruction(op, splitArgs(args)));
            }
        }
    }

    /** A byte value; warns if it does not fit. */
    protected final int byteValue(int v) {
        if (v < -128 || v > 255) {
            warning("value " + v + " does not fit in a byte");
        }
        return v & 0xFF;
    }

    private int[] emit(int[] bytes) {
        if (pass == 2) {
            for (int i = 0; i < bytes.length; i++) {
                int adr = (pc + i) & 0xFFFF;
                if (result.used[adr]) {
                    warning(String.format("address %04XH written twice", adr));
                }
                result.memory[adr] = bytes[i];
                result.used[adr] = true;
                if (result.start < 0 || adr < result.start) {
                    result.start = adr;
                }
                result.end = Math.max(result.end, adr + 1);
            }
        }
        pc = (pc + bytes.length) & 0xFFFF;
        return bytes;
    }

    /** Splits the operands at commas outside quotes and parentheses. */
    protected static List<String> splitArgs(String args) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        char quote = 0;
        int depth = 0;
        for (int i = 0; i < args.length(); i++) {
            char ch = args.charAt(i);
            if (quote != 0) {
                if (ch == quote) {
                    quote = 0;
                }
            } else if (isQuote(ch) && !afAt(args, i)) {
                quote = ch;
            } else if (ch == '(') {
                depth++;
            } else if (ch == ')') {
                depth--;
            } else if (ch == ',' && depth == 0) {
                out.add(cur.toString().strip());
                cur.setLength(0);
                continue;
            }
            cur.append(ch);
        }
        if (!cur.toString().isBlank() || !out.isEmpty()) {
            out.add(cur.toString().strip());
        }
        return out;
    }

    /** Throws unless there are n operands. */
    protected static void count(List<String> a, int n, String op) {
        if (a.size() != n || a.stream().anyMatch(String::isEmpty)) {
            throw new AsmError(op + " takes " + (n == 0 ? "no operands" : n == 1 ? "one operand" : n + " operands"));
        }
    }

    // ------------------------------------------------------------------
    // expressions
    // ------------------------------------------------------------------

    private String ex;
    private int pos;

    /** A value that must be known in pass 1 (ORG, DS). */
    protected final int exprDefined(String s) {
        boolean before = undefinedSeen;
        undefinedSeen = false;
        int v = expr(s);
        if (undefinedSeen) {
            undefinedSeen = before;
            throw new AsmError("the value must be known here (defined earlier)");
        }
        undefinedSeen = before;
        return v;
    }

    /** Evaluates an expression (unknown names: 0 in pass 1, an error in pass 2). */
    protected final int expr(String s) {
        ex = s.strip();
        pos = 0;
        if (ex.isEmpty()) {
            throw new AsmError("value missing");
        }
        int v = orExpr();
        skip();
        if (pos < ex.length()) {
            throw new AsmError("cannot read '" + ex.substring(pos) + "'");
        }
        return v;
    }

    private void skip() {
        while (pos < ex.length() && Character.isWhitespace(ex.charAt(pos))) {
            pos++;
        }
    }

    private boolean accept(String token) {
        skip();
        if (!ex.regionMatches(true, pos, token, 0, token.length())) {
            return false;
        }
        if (Character.isLetter(token.charAt(0))) {
            int end = pos + token.length();
            if (end < ex.length() && (Character.isLetterOrDigit(ex.charAt(end)) || ex.charAt(end) == '_')) {
                return false;
            }
        }
        pos += token.length();
        return true;
    }

    private int orExpr() {
        int v = andExpr();
        while (true) {
            if (accept("OR") || accept("|")) {
                v |= andExpr();
            } else if (accept("XOR") || accept("^")) {
                v ^= andExpr();
            } else {
                return v;
            }
        }
    }

    private int andExpr() {
        int v = notExpr();
        while (accept("AND") || accept("&")) {
            v &= notExpr();
        }
        return v;
    }

    private int notExpr() {
        if (accept("NOT")) {
            return ~notExpr() & 0xFFFF;
        }
        return shiftExpr();
    }

    private int shiftExpr() {
        int v = addExpr();
        while (true) {
            if (accept("SHL") || accept("<<")) {
                v = (v << addExpr()) & 0xFFFF;
            } else if (accept("SHR") || accept(">>")) {
                v = (v & 0xFFFF) >> addExpr();
            } else {
                return v;
            }
        }
    }

    private int addExpr() {
        int v = mulExpr();
        while (true) {
            if (accept("+")) {
                v += mulExpr();
            } else if (accept("-")) {
                v -= mulExpr();
            } else {
                return v;
            }
        }
    }

    private int mulExpr() {
        int v = unary();
        while (true) {
            if (accept("*")) {
                v *= unary();
            } else if (accept("/")) {
                int d = unary();
                if (d == 0) {
                    throw new AsmError("division by zero");
                }
                v /= d;
            } else if (accept("MOD") || accept("%")) {
                int d = unary();
                if (d == 0) {
                    throw new AsmError("division by zero");
                }
                v %= d;
            } else {
                return v;
            }
        }
    }

    private int unary() {
        if (accept("-")) {
            return -unary();
        }
        if (accept("+")) {
            return unary();
        }
        if (accept("~")) {
            return ~unary() & 0xFFFF;
        }
        if (accept("HIGH")) {
            return (unary() >> 8) & 0xFF;
        }
        if (accept("LOW")) {
            return unary() & 0xFF;
        }
        return primary();
    }

    private int primary() {
        skip();
        if (pos >= ex.length()) {
            throw new AsmError("value missing");
        }
        char ch = ex.charAt(pos);
        if (ch == '*' && starIsPc()) {
            pos++;
            return pc;
        }
        if (ch == '(') {
            pos++;
            int v = orExpr();
            if (!accept(")")) {
                throw new AsmError("')' missing");
            }
            return v;
        }
        if (isQuote(ch)) {
            int end = ex.indexOf(ch, pos + 1);
            if (end < 0) {
                throw new AsmError("quote missing");
            }
            String str = ex.substring(pos + 1, end);
            pos = end + 1;
            if (str.isEmpty() || str.length() > 2) {
                throw new AsmError("character constant must have 1 or 2 characters");
            }
            return str.length() == 1 ? str.charAt(0) & 0xFF : ((str.charAt(0) & 0xFF) << 8) | (str.charAt(1) & 0xFF);
        }
        if (ch == '$' || ch == '#' || ch == '%') {
            int radix = ch == '%' ? 2 : 16;
            pos++;
            int start = pos;
            while (pos < ex.length() && Character.digit(ex.charAt(pos), radix) >= 0) {
                pos++;
            }
            if (start == pos) {
                if (ch == '$') {
                    return pc;
                }
                throw new AsmError("number expected after '" + ch + "'");
            }
            return Integer.parseInt(ex.substring(start, pos), radix);
        }
        int start = pos;
        while (pos < ex.length() && (Character.isLetterOrDigit(ex.charAt(pos)) || "_?@.".indexOf(ex.charAt(pos)) >= 0)) {
            pos++;
        }
        if (start == pos) {
            throw new AsmError("cannot read '" + ex.substring(pos) + "'");
        }
        String word = ex.substring(start, pos).toUpperCase(Locale.ROOT);
        if (Character.isDigit(word.charAt(0))) {
            return number(word);
        }
        if (isReserved(word)) {
            throw new AsmError("'" + word + "' is a register, not a value");
        }
        Integer v = symbols.get(word);
        if (v == null) {
            int e = external.applyAsInt(word);
            if (e >= 0) {
                return e;
            }
            if (pass == 2) {
                throw new AsmError("undefined name '" + word + "'");
            }
            undefinedSeen = true;
            return 0;
        }
        return v;
    }

    private static int number(String w) {
        try {
            if (w.startsWith("0X")) {
                return Integer.parseInt(w.substring(2), 16);
            }
            char last = w.charAt(w.length() - 1);
            String body = w.substring(0, w.length() - 1);
            return switch (last) {
                case 'H' -> Integer.parseInt(body, 16);
                case 'B' -> Integer.parseInt(body, 2);
                case 'Q', 'O' -> Integer.parseInt(body, 8);
                case 'D' -> Integer.parseInt(body, 10);
                default -> Integer.parseInt(w, 10);
            };
        } catch (NumberFormatException ex) {
            throw new AsmError("bad number '" + w + "'");
        }
    }

    /**
     * Command line for an assembler: {@code source.asm [out.bin|out.hex|out.com] [-l listing]}.
     */
    protected static void commandLine(String[] args, java.util.function.Function<java.nio.file.Path, AsmResult> asm,
            String name) throws java.io.IOException {
        if (args.length == 0) {
            System.err.println("usage: " + name + " source.asm [out.bin|out.hex|out.com] [-l listing.lst]");
            System.exit(2);
        }
        AsmResult r = asm.apply(java.nio.file.Path.of(args[0]));
        System.err.print(r.describeProblems());
        if (!r.isOk()) {
            System.exit(1);
        }
        for (int i = 1; i < args.length; i++) {
            if (args[i].equals("-l") && i + 1 < args.length) {
                java.nio.file.Files.write(java.nio.file.Path.of(args[++i]), r.getListing());
            } else if (args[i].toLowerCase(Locale.ROOT).endsWith(".hex")) {
                java.nio.file.Files.writeString(java.nio.file.Path.of(args[i]), r.toIntelHex());
            } else {
                java.nio.file.Files.write(java.nio.file.Path.of(args[i]), r.getBytes());
            }
        }
        System.err.printf("%04XH-%04XH, %d bytes, entry %04XH%n", r.getStart(), r.getEnd() - 1,
                r.getEnd() - r.getStart(), r.getEntry());
    }
}
