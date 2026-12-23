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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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
 * TABLE:  DW   START, LOOP+3
 * BUF:    DS   16
 * STACK   EQU  $+100H
 *         END  START
 * </pre>
 * Labels in column 1 (colon optional) or anywhere with a colon; {@code EQU},
 * {@code SET} and {@code =}; {@code ORG}, {@code DB}/{@code DEFB},
 * {@code DW}/{@code DEFW}, {@code DS}/{@code DEFS}, {@code END [entry]}.
 * Numbers: 123, 123D, 0FFH, $FF, 0xFF, 1010B, 17Q/17O, 'c'; {@code $} is the
 * current address. Operators: {@code + - * / MOD SHL SHR AND OR XOR NOT
 * HIGH LOW} (also {@code % << >> & | ^ ~}) and parentheses.
 */
public final class I8080Asm {

    /** An error or warning with its line. */
    public record Message(String file, int line, String text) {
        @Override
        public String toString() {
            return file + ":" + line + ": " + text;
        }
    }

    /** The assembled program. */
    public static final class Result {
        private final int[] memory = new int[0x10000];
        private final boolean[] used = new boolean[0x10000];
        private final List<Message> errors = new ArrayList<>();
        private final List<Message> warnings = new ArrayList<>();
        private final Map<String, Integer> labels = new LinkedHashMap<>();
        private final List<String> listing = new ArrayList<>();
        private int start = -1;
        private int end = -1;
        private int entry = -1;

        public boolean isOk() { return errors.isEmpty(); }
        public List<Message> getErrors() { return errors; }
        public List<Message> getWarnings() { return warnings; }
        /** Lowest address written, or -1. */
        public int getStart() { return start; }
        /** One past the highest address written. */
        public int getEnd() { return end; }
        /** From END, else the start. */
        public int getEntry() { return entry >= 0 ? entry : start; }
        /** Labels and EQU names (upper case) with their values. */
        public Map<String, Integer> getLabels() { return labels; }
        public List<String> getListing() { return listing; }
        public int get(int address) { return memory[address & 0xFFFF]; }
        public boolean isUsed(int address) { return used[address & 0xFFFF]; }

        /** The bytes from start to end (gaps are 0). */
        public byte[] getBytes() {
            if (start < 0) {
                return new byte[0];
            }
            byte[] out = new byte[end - start];
            for (int i = 0; i < out.length; i++) {
                out[i] = (byte) memory[start + i];
            }
            return out;
        }

        /** Intel HEX, 16 bytes per record, with the entry in the end record. */
        public String toIntelHex() {
            StringBuilder sb = new StringBuilder();
            int a = 0;
            while (a < 0x10000) {
                if (!used[a]) {
                    a++;
                    continue;
                }
                int n = 0;
                while (n < 16 && a + n < 0x10000 && used[a + n]) {
                    n++;
                }
                int sum = n + (a >> 8) + (a & 0xFF);
                sb.append(String.format(":%02X%04X00", n, a));
                for (int i = 0; i < n; i++) {
                    sb.append(String.format("%02X", memory[a + i]));
                    sum += memory[a + i];
                }
                sb.append(String.format("%02X%n", (-sum) & 0xFF));
                a += n;
            }
            int e = Math.max(0, getEntry());
            sb.append(String.format(":00%04X01%02X%n", e, (-(1 + (e >> 8) + (e & 0xFF))) & 0xFF));
            return sb.toString();
        }

        /** All errors (and warnings) as text, one per line. */
        public String describeProblems() {
            StringBuilder sb = new StringBuilder();
            for (Message m : errors) {
                sb.append("error: ").append(m).append('\n');
            }
            for (Message m : warnings) {
                sb.append("warning: ").append(m).append('\n');
            }
            return sb.toString();
        }
    }

    private static final class AsmError extends RuntimeException {
        private static final long serialVersionUID = 1L;

        AsmError(String text) {
            super(text);
        }
    }

    private static final Map<String, Integer> REG = Map.of("B", 0, "C", 1, "D", 2, "E", 3, "H", 4, "L", 5, "M", 6, "A", 7);
    private static final Map<String, Integer> CC = Map.of("NZ", 0, "Z", 1, "NC", 2, "C", 3, "PO", 4, "PE", 5, "P", 6, "M", 7);
    private static final List<String> ALU = List.of("ADD", "ADC", "SUB", "SBB", "ANA", "XRA", "ORA", "CMP");
    private static final List<String> ALU_IMM = List.of("ADI", "ACI", "SUI", "SBI", "ANI", "XRI", "ORI", "CPI");
    /** Instructions without operands. */
    private static final Map<String, Integer> SIMPLE = new HashMap<>();
    private static final List<String> DIRECTIVES = List.of("ORG", "EQU", "SET", "DB", "DEFB", "DW", "DEFW",
            "DS", "DEFS", "END", "TITLE", "PAGE", "IF", "ENDIF");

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

    /** True if the word (any case) is an 8080 mnemonic. */
    public static boolean isMnemonic(String word) {
        String w = word.toUpperCase(Locale.ROOT);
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

    // ------------------------------------------------------------------
    // state of one run
    // ------------------------------------------------------------------

    private final String fileName;
    private final List<String> lines;
    private final Result result = new Result();
    private final Map<String, Integer> symbols = new HashMap<>();
    private int pass;
    private int pc;
    private int lineNo;
    private boolean ended;
    private boolean undefinedSeen;

    private I8080Asm(String source, String fileName) {
        this.fileName = fileName;
        this.lines = source.lines().toList();
    }

    public static Result assemble(String source, String fileName) {
        I8080Asm asm = new I8080Asm(source, fileName);
        asm.run(1);
        asm.run(2);                 // also after errors, to report undefined names
        asm.result.errors.sort(java.util.Comparator.comparingInt(Message::line));
        return asm.result;
    }

    public static Result assemble(Path file) throws IOException {
        return assemble(Files.readString(file, StandardCharsets.ISO_8859_1), file.getFileName().toString());
    }

    private void run(int p) {
        pass = p;
        pc = 0;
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
            result.labels.putAll(new java.util.TreeMap<>(symbols));
        }
    }

    private void error(String text) {
        Message m = new Message(fileName, lineNo, text);
        if (!result.errors.contains(m)) {
            result.errors.add(m);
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

    /** Splits off the comment (outside quotes). */
    private static String stripComment(String s) {
        boolean quote = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\'') {
                quote = !quote;
            } else if (ch == ';' && !quote) {
                return s.substring(0, i);
            }
        }
        return s;
    }

    private int[] line(String raw) {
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
        if (first.endsWith(":")) {
            label = first.substring(0, first.length() - 1);
            rest = after;
        } else if (column1 && !(isMnemonic(first) || isDirective(first)) || isEquate(after)) {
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
            if (isMnemonic(label) || REG.containsKey(label) || label.equals("SP") || label.equals("PSW")) {
                throw new AsmError("'" + label + "' is a reserved word");
            }
            if (op.equals("EQU") || op.equals("SET")) {
                int v = expr(args);
                define(label, v, op.equals("SET"));
                return new int[0];
            }
            define(label, pc, false);
        }
        if (op.isEmpty()) {
            return new int[0];
        }
        return statement(op, args);
    }

    private static boolean isEquate(String after) {
        String u = after.toUpperCase(Locale.ROOT);
        return u.startsWith("EQU ") || u.startsWith("EQU\t") || u.startsWith("SET ") || u.startsWith("=");
    }

    private static boolean isDirective(String w) {
        return DIRECTIVES.contains(w.toUpperCase(Locale.ROOT));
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
        Integer old = symbols.get(name);
        if (pass == 1 && old != null && !redefinable && !redefinable(name)) {
            throw new AsmError("'" + name + "' is defined twice");
        }
        symbols.put(name, value & 0xFFFF);
        if (redefinable) {
            setNames.add(name);
        }
    }

    private final java.util.Set<String> setNames = new java.util.HashSet<>();

    private boolean redefinable(String name) {
        return setNames.contains(name);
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
                pc = (pc + exprDefined(args)) & 0xFFFF;
                return new int[0];
            }
            case "TITLE", "PAGE" -> {
                return new int[0];
            }
            case "DB", "DEFB" -> {
                List<Integer> out = new ArrayList<>();
                for (String item : splitArgs(args)) {
                    if (item.length() >= 2 && item.startsWith("'") && item.endsWith("'") && item.length() != 3) {
                        String str = item.substring(1, item.length() - 1).replace("''", "'");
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
                    out[2 * i] = v & 0xFF;
                    out[2 * i + 1] = (v >> 8) & 0xFF;
                }
                return emit(out);
            }
            case "EQU", "SET" -> throw new AsmError(op + " needs a name");
            default -> {
                return emit(instruction(op, args));
            }
        }
    }

    private int byteValue(int v) {
        if (v < -128 || v > 255) {
            if (pass == 2) {
                result.warnings.add(new Message(fileName, lineNo, "value " + v + " does not fit in a byte"));
            }
        }
        return v & 0xFF;
    }

    private int[] emit(int[] bytes) {
        if (pass == 2) {
            for (int i = 0; i < bytes.length; i++) {
                int adr = (pc + i) & 0xFFFF;
                if (result.used[adr]) {
                    result.warnings.add(new Message(fileName, lineNo, String.format("address %04XH written twice", adr)));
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

    private static List<String> splitArgs(String args) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quote = false;
        int depth = 0;
        for (int i = 0; i < args.length(); i++) {
            char ch = args.charAt(i);
            if (ch == '\'') {
                quote = !quote;
            }
            if (!quote) {
                if (ch == '(') {
                    depth++;
                } else if (ch == ')') {
                    depth--;
                } else if (ch == ',' && depth == 0) {
                    out.add(cur.toString().strip());
                    cur.setLength(0);
                    continue;
                }
            }
            cur.append(ch);
        }
        if (!cur.toString().isBlank() || !out.isEmpty()) {
            out.add(cur.toString().strip());
        }
        return out;
    }

    // ------------------------------------------------------------------
    // instructions
    // ------------------------------------------------------------------

    private int[] instruction(String op, String args) {
        List<String> a = splitArgs(args);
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
                if (op.length() >= 2 && (op.charAt(0) == 'J' || op.charAt(0) == 'C') && CC.containsKey(op.substring(1))) {
                    count(a, 1, op);
                    int cc = CC.get(op.substring(1));
                    return word((op.charAt(0) == 'J' ? 0xC2 : 0xC4) | (cc << 3), expr(a.get(0)));
                }
                throw new AsmError("unknown instruction '" + op + "'");
            }
        }
    }

    private static void count(List<String> a, int n, String op) {
        if (a.size() != n || a.stream().anyMatch(String::isEmpty)) {
            throw new AsmError(op + " takes " + (n == 0 ? "no operands" : n == 1 ? "one operand" : n + " operands"));
        }
    }

    private static int[] word(int op, int v) {
        return new int[] {op, v & 0xFF, (v >> 8) & 0xFF};
    }

    private int reg(String s) {
        Integer r = REG.get(s.strip().toUpperCase(Locale.ROOT));
        if (r == null) {
            // the old assemblers also accept numbers 0..7 (and EQU names for them)
            int v = expr(s);
            if (v < 0 || v > 7) {
                throw new AsmError("register expected, not '" + s + "'");
            }
            return v;
        }
        return r;
    }

    private int rp(String s, boolean psw) {
        String u = s.strip().toUpperCase(Locale.ROOT);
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

    // ------------------------------------------------------------------
    // expressions
    // ------------------------------------------------------------------

    private String ex;
    private int pos;

    private int exprDefined(String s) {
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

    private int expr(String s) {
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

    /** Matches a symbol operator or a word operator (followed by a non-letter). */
    private boolean accept(String token) {
        skip();
        if (!ex.regionMatches(true, pos, token, 0, token.length())) {
            return false;
        }
        if (Character.isLetter(token.charAt(0))) {
            int end = pos + token.length();
            if (end < ex.length() && Character.isLetterOrDigit(ex.charAt(end))) {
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
        if (ch == '(') {
            pos++;
            int v = orExpr();
            if (!accept(")")) {
                throw new AsmError("')' missing");
            }
            return v;
        }
        if (ch == '\'') {
            int end = ex.indexOf('\'', pos + 1);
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
        if (ch == '$') {
            pos++;
            int start = pos;
            while (pos < ex.length() && Character.digit(ex.charAt(pos), 16) >= 0) {
                pos++;
            }
            return start == pos ? pc : Integer.parseInt(ex.substring(start, pos), 16);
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
        Integer v = symbols.get(word);
        if (v == null) {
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
     * Command line: {@code I8080Asm source.asm [out.bin|out.hex|out.com] [-l listing]}.
     * A .com file starts at 100H.
     */
    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            System.err.println("usage: I8080Asm source.asm [out.bin|out.hex|out.com] [-l listing.lst]");
            System.exit(2);
        }
        Result r = assemble(Path.of(args[0]));
        System.err.print(r.describeProblems());
        if (!r.isOk()) {
            System.exit(1);
        }
        for (int i = 1; i < args.length; i++) {
            if (args[i].equals("-l") && i + 1 < args.length) {
                Files.write(Path.of(args[++i]), r.getListing());
            } else if (args[i].toLowerCase(Locale.ROOT).endsWith(".hex")) {
                Files.writeString(Path.of(args[i]), r.toIntelHex());
            } else {
                Files.write(Path.of(args[i]), r.getBytes());
            }
        }
        System.err.printf("%04XH-%04XH, %d bytes, entry %04XH%n", r.getStart(), r.getEnd() - 1,
                r.getEnd() - r.getStart(), r.getEntry());
    }
}
