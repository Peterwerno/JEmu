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
package org.jemu.micro.i4004.tools;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.jemu.micro.SyntaxErrorException;
import org.jemu.micro.i4004.Intel4004Debugger;

/**
 * Two-pass assembler for the Intel 4004 (Intel mnemonics, as in the MCS-4
 * manual). Source format, one statement per line:
 * <pre>
 * label:  MNEMONIC operand, operand   ; comment
 * NAME    EQU  expression             (or NAME = expression)
 *         ORG  address
 *         DB   byte, byte, "text"     (bytes)
 *         DS   count                  (count zero bytes)
 * </pre>
 * <ul>
 * <li>registers {@code R0}..{@code R15} (or 0..15), pairs {@code P0}..{@code P7},
 *     {@code 0P}..{@code 7P} (or 0..7)</li>
 * <li>JCN conditions: TZ, C1, AZ, TN, C0, AN, letters N/Z/C/T (NZ, NC, ZC ...)
 *     or 0..15</li>
 * <li>numbers: 42, $2A, 0x2A, 2AH, 0b101010, 'A'; {@code $} alone is the address
 *     of the statement; operators + - * / % &amp; | ^ &lt;&lt; &gt;&gt; ~ and ()</li>
 * <li>JCN and ISZ jump within the page of the address after the instruction;
 *     a target in another page is an error (on the 4004 it would silently go
 *     somewhere else)</li>
 * </ul>
 * Operands are separated by commas; without commas, the first blank separates
 * the two operands of JCN, FIM and ISZ.
 *
 * @author peter
 */
public final class I4004Asm {

    public static final int ROM_SIZE = 4096;

    private static final Set<String> TWO_BYTES = Set.of("JCN", "FIM", "JUN", "JMS", "ISZ");
    private static final List<String> ACC = List.of("CLB", "CLC", "IAC", "CMC", "CMA", "RAL", "RAR", "TCC",
            "DAC", "TCS", "STC", "DAA", "KBP", "DCL");
    private static final List<String> IO = List.of("WRM", "WMP", "WRR", "WPM", "WR0", "WR1", "WR2", "WR3",
            "SBM", "RDM", "RDR", "ADM", "RD0", "RD1", "RD2", "RD3");
    private static final Map<String, Integer> REG_OPS = Map.of("INC", 0x60, "ADD", 0x80, "SUB", 0x90,
            "LD", 0xA0, "XCH", 0xB0);

    /** An error or warning with its line. */
    public record Message(String file, int line, String text) {
        @Override
        public String toString() {
            return this.file + ":" + this.line + ": " + this.text;
        }
    }

    /** The result of an assembly. */
    public static final class Result {
        private final byte[] image;
        private final List<Message> errors;
        private final List<Message> warnings;
        private final Map<String, Integer> labels;
        private final List<String> listing;
        private final boolean[] data;

        Result(byte[] image, List<Message> errors, List<Message> warnings, Map<String, Integer> labels,
                List<String> listing, boolean[] data) {
            this.image = image;
            this.data = data;
            this.errors = errors;
            this.warnings = warnings;
            this.labels = labels;
            this.listing = listing;
        }

        /** The ROM image from address 0 to the highest address used. */
        public byte[] getImage() { return this.image; }
        public List<Message> getErrors() { return this.errors; }
        public List<Message> getWarnings() { return this.warnings; }
        /** Labels and EQU names with their values. */
        public Map<String, Integer> getLabels() { return this.labels; }
        public List<String> getListing() { return this.listing; }
        public boolean isOk() { return this.errors.isEmpty(); }
        /** True for the bytes of DB and DS (not instructions). */
        public boolean isData(int address) { return address < this.data.length && this.data[address]; }

        /** Labels and DB/DS bytes as symbols for the disassembler and debuggers. */
        public I4004Symbols toSymbols() {
            return I4004Symbols.of(this.labels, this.data);
        }
    }

    private final String file;
    private final List<String> lines;
    private final Map<String, Integer> symbols = new LinkedHashMap<>();
    private final List<Message> errors = new ArrayList<>();
    private final List<Message> warnings = new ArrayList<>();
    private final List<String> listing = new ArrayList<>();
    private final int[] memory = new int[ROM_SIZE];
    private final boolean[] dataBytes = new boolean[ROM_SIZE];
    private boolean emittingData;
    private int pass;
    private int pc;
    private int lineNumber;
    private int top;                // highest address + 1

    private I4004Asm(String source, String file) {
        this.file = file;
        this.lines = source.lines().toList();
        Arrays.fill(this.memory, -1);
    }

    public static Result assemble(String source, String fileName) {
        I4004Asm a = new I4004Asm(source, fileName);
        a.run();
        byte[] image = new byte[a.top];
        for (int i = 0; i < a.top; i++) {
            image[i] = (byte)Math.max(a.memory[i], 0);
        }
        return new Result(image, Collections.unmodifiableList(a.errors), Collections.unmodifiableList(a.warnings),
                Collections.unmodifiableMap(a.symbols), Collections.unmodifiableList(a.listing),
                Arrays.copyOf(a.dataBytes, a.top));
    }

    public static Result assemble(Path file) throws IOException {
        return assemble(Files.readString(file, StandardCharsets.UTF_8), file.getFileName().toString());
    }

    // ------------------------------------------------------------------
    // Passes
    // ------------------------------------------------------------------

    private void run() {
        for (this.pass = 1; this.pass <= 2; this.pass++) {
            this.pc = 0;
            this.lineNumber = 0;
            for (String line : this.lines) {
                this.lineNumber++;
                int start = this.pc;
                List<Integer> bytes = new ArrayList<>();
                try {
                    statement(line, bytes);
                }
                catch (SyntaxErrorException ex) {
                    if (this.pass == 2) {
                        error(ex.getMessage());
                    }
                }
                if (this.pass == 2) {
                    StringBuilder sb = new StringBuilder();
                    if (bytes.isEmpty()) {
                        sb.append("            ");
                    }
                    else {
                        sb.append(String.format("%03X ", start));
                        for (int i = 0; i < 2; i++) {
                            sb.append(i < bytes.size() ? String.format("%02X ", bytes.get(i)) : "   ");
                        }
                        if (bytes.size() > 2) {
                            sb.setLength(sb.length() - 1);
                            sb.append('+');
                        }
                    }
                    sb.append(String.format("%5d  ", this.lineNumber)).append(line);
                    this.listing.add(sb.toString());
                }
            }
            if (this.pass == 1 && !this.errors.isEmpty()) {
                return;
            }
        }
    }

    private void error(String text) {
        this.errors.add(new Message(this.file, this.lineNumber, text));
    }

    private void warning(String text) {
        if (this.pass == 2) {
            this.warnings.add(new Message(this.file, this.lineNumber, text));
        }
    }

    private void emit(int value, List<Integer> bytes) throws SyntaxErrorException {
        if (this.pc >= ROM_SIZE) {
            throw new SyntaxErrorException("beyond the end of the address space (0xFFF)");
        }
        if (this.pass == 2) {
            if (this.memory[this.pc] >= 0) {
                error(String.format("address $%03X is used twice", this.pc));
            }
            this.memory[this.pc] = value & 0xFF;
            this.dataBytes[this.pc] = this.emittingData;
        }
        bytes.add(value & 0xFF);
        this.pc++;
        this.top = Math.max(this.top, this.pc);
    }

    // ------------------------------------------------------------------
    // Statements
    // ------------------------------------------------------------------

    private void statement(String raw, List<Integer> bytes) throws SyntaxErrorException {
        String line = stripComment(raw).trim();
        if (line.isEmpty()) {
            return;
        }
        // NAME EQU expr / NAME = expr
        String[] eq = line.split("\\s+", 3);
        if (eq.length >= 3 && (eq[1].equalsIgnoreCase("EQU") || eq[1].equals("="))) {
            define(eq[0], eq[2]);
            return;
        }
        java.util.regex.Matcher assign = java.util.regex.Pattern.compile("([A-Za-z_.][A-Za-z0-9_.]*)\\s*=(.*)").matcher(line);
        if (assign.matches()) {
            define(assign.group(1), assign.group(2));
            return;
        }
        // labels
        while (true) {
            int colon = labelEnd(line);
            if (colon < 0) {
                break;
            }
            String name = line.substring(0, colon).trim();
            defineLabel(name);
            line = line.substring(colon + 1).trim();
        }
        if (line.isEmpty()) {
            return;
        }
        int blank = indexOfBlank(line);
        String mnemonic = (blank < 0 ? line : line.substring(0, blank)).toUpperCase(Locale.ROOT);
        String rest = blank < 0 ? "" : line.substring(blank).trim();
        directiveOrInstruction(mnemonic, rest, bytes);
    }

    private void directiveOrInstruction(String mnemonic, String rest, List<Integer> bytes) throws SyntaxErrorException {
        this.emittingData = mnemonic.equals("DB") || mnemonic.equals("DS");
        switch (mnemonic) {
            case "ORG": {
                int a = evaluateNow(rest);
                if (a < 0 || a >= ROM_SIZE) {
                    throw new SyntaxErrorException("ORG address out of range");
                }
                this.pc = a;
                return;
            }
            case "DB":
                for (String item : splitList(rest)) {
                    if (item.length() >= 2 && item.startsWith("\"") && item.endsWith("\"")) {
                        for (char ch : item.substring(1, item.length() - 1).toCharArray()) {
                            emit(ch, bytes);
                        }
                    }
                    else {
                        int v = evaluate(item);
                        if (v < -128 || v > 255) {
                            throw new SyntaxErrorException("DB value out of range: " + item);
                        }
                        emit(v, bytes);
                    }
                }
                return;
            case "DS": {
                int n = evaluateNow(rest);
                for (int i = 0; i < n; i++) {
                    emit(0, bytes);
                }
                return;
            }
            case "END":
                return;
            default:
                instruction(mnemonic, rest, bytes);
        }
    }

    private void instruction(String m, String rest, List<Integer> bytes) throws SyntaxErrorException {
        int address = this.pc;
        if (m.equals("XCHG")) {
            m = "XCH";
        }
        boolean two = TWO_BYTES.contains(m);
        if (this.pass == 1) {
            if (!two && !m.equals("NOP") && !ACC.contains(m) && !IO.contains(m) && !REG_OPS.containsKey(m)
                    && !m.equals("SRC") && !m.equals("FIN") && !m.equals("JIN")
                    && !m.equals("BBL") && !m.equals("LDM")) {
                throw new SyntaxErrorException("unknown instruction " + m);
            }
            this.pc += two ? 2 : 1;          // operands may refer to later labels
            this.top = Math.max(this.top, this.pc);
            return;
        }
        String[] ops = operands(rest, two && !m.equals("JUN") && !m.equals("JMS") ? 2 : rest.isEmpty() ? 0 : 1);
        int i = ACC.indexOf(m);
        if (i >= 0) {
            count(m, ops, 0);
            emit(0xF0 | i, bytes);
            return;
        }
        i = IO.indexOf(m);
        if (i >= 0) {
            count(m, ops, 0);
            emit(0xE0 | i, bytes);
            return;
        }
        Integer base = REG_OPS.get(m);
        if (base != null) {
            count(m, ops, 1);
            emit(base | register(ops[0]), bytes);
            return;
        }
        switch (m) {
            case "NOP":
                count(m, ops, 0);
                emit(0x00, bytes);
                return;
            case "SRC": case "FIN": case "JIN": {
                count(m, ops, 1);
                int op = m.equals("SRC") ? 0x21 : m.equals("FIN") ? 0x30 : 0x31;
                emit(op | pair(ops[0]) << 1, bytes);
                return;
            }
            case "BBL": case "LDM": {
                count(m, ops, 1);
                int v = evaluate(ops[0]);
                if (v < 0 || v > 15) {
                    throw new SyntaxErrorException(m + ": value 0..15 expected");
                }
                emit((m.equals("BBL") ? 0xC0 : 0xD0) | v, bytes);
                return;
            }
            case "FIM": {
                count(m, ops, 2);
                int v = evaluate(ops[1]);
                if (v < -128 || v > 255) {
                    throw new SyntaxErrorException("FIM: data 0..255 expected");
                }
                emit(0x20 | pair(ops[0]) << 1, bytes);
                emit(v, bytes);
                return;
            }
            case "JUN": case "JMS": {
                count(m, ops, 1);
                int a = evaluate(ops[0]);
                if (a < 0 || a >= ROM_SIZE) {
                    throw new SyntaxErrorException(m + ": address out of range");
                }
                emit((m.equals("JUN") ? 0x40 : 0x50) | a >> 8, bytes);
                emit(a, bytes);
                return;
            }
            case "JCN": case "ISZ": {
                count(m, ops, 2);
                int first = m.equals("JCN") ? Intel4004Debugger.condition(ops[0].trim()) : register(ops[0]);
                int target = evaluate(ops[1]);
                int page = (address + 2) & 0xF00;
                if (target < 0 || target >= ROM_SIZE || (target & 0xF00) != page) {
                    throw new SyntaxErrorException(String.format(
                            "%s at $%03X can only jump within page $%03X-$%03X, not to $%03X",
                            m, address, page, page + 0xFF, target));
                }
                emit((m.equals("JCN") ? 0x10 : 0x70) | first, bytes);
                emit(target, bytes);
                return;
            }
            default:
                throw new SyntaxErrorException("unknown instruction " + m);
        }
    }

    private static void count(String m, String[] ops, int n) throws SyntaxErrorException {
        if (ops.length != n) {
            throw new SyntaxErrorException(m + " needs " + (n == 0 ? "no operand" : n == 1 ? "one operand" : n + " operands"));
        }
    }

    /** Operands separated by commas; without commas the first blank separates two operands. */
    private static String[] operands(String rest, int expected) {
        if (rest.isEmpty()) {
            return new String[0];
        }
        List<String> list = splitList(rest);
        if (list.size() == 1 && expected == 2) {
            int blank = indexOfBlank(rest);
            if (blank > 0) {
                return new String[] {rest.substring(0, blank).trim(), rest.substring(blank).trim()};
            }
        }
        return list.toArray(new String[0]);
    }

    private int register(String text) throws SyntaxErrorException {
        String t = text.trim().toUpperCase(Locale.ROOT);
        if (t.matches("R\\d+")) {
            t = t.substring(1);
        }
        int r = evaluate(t);
        if (r < 0 || r > 15) {
            throw new SyntaxErrorException("register R0..R15 expected: " + text);
        }
        return r;
    }

    private int pair(String text) throws SyntaxErrorException {
        String t = text.trim().toUpperCase(Locale.ROOT);
        if (t.matches("P\\d+")) {
            t = t.substring(1);
        }
        else if (t.matches("\\d+[P<]")) {
            t = t.substring(0, t.length() - 1);
        }
        int p = evaluate(t);
        if (p < 0 || p > 7) {
            throw new SyntaxErrorException("register pair P0..P7 expected: " + text);
        }
        return p;
    }

    // ------------------------------------------------------------------
    // Symbols
    // ------------------------------------------------------------------

    private void defineLabel(String name) throws SyntaxErrorException {
        checkName(name);
        Integer old = this.symbols.get(name);
        if (this.pass == 1 && old != null) {
            error("label " + name + " is defined twice");
            return;
        }
        this.symbols.put(name, this.pc);
    }

    private void define(String name, String expression) throws SyntaxErrorException {
        checkName(name);
        if (this.pass == 1) {
            try {
                this.symbols.put(name, evaluate(expression));
            }
            catch (SyntaxErrorException ex) {
                // a later label: evaluated in pass 2
            }
            return;
        }
        this.symbols.put(name, evaluate(expression));
    }

    private static void checkName(String name) throws SyntaxErrorException {
        if (!name.matches("[A-Za-z_.][A-Za-z0-9_.]*")) {
            throw new SyntaxErrorException("invalid name: " + name);
        }
        String u = name.toUpperCase(Locale.ROOT);
        if (u.matches("R\\d+|P\\d") ) {
            throw new SyntaxErrorException(name + " is a register name");
        }
    }

    /** Index of the colon ending a label at the start of the line, or -1. */
    private static int labelEnd(String line) {
        int i = 0;
        while (i < line.length() && (Character.isLetterOrDigit(line.charAt(i)) || line.charAt(i) == '_'
                || line.charAt(i) == '.')) {
            i++;
        }
        return i > 0 && i < line.length() && line.charAt(i) == ':' ? i : -1;
    }

    private static int indexOfBlank(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    private static String stripComment(String line) {
        boolean quote = false;
        char q = 0;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (quote) {
                if (ch == q) {
                    quote = false;
                }
            }
            else if (ch == '"' || (ch == '\'' && i + 2 < line.length() && line.charAt(i + 2) == '\'')) {
                quote = true;
                q = ch;
            }
            else if (ch == ';') {
                return line.substring(0, i);
            }
        }
        return line;
    }

    /** Splits at commas outside of quotes and parentheses. */
    private static List<String> splitList(String s) {
        List<String> list = new ArrayList<>();
        int depth = 0;
        boolean quote = false;
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '"') {
                quote = !quote;
            }
            else if (!quote && ch == '(') {
                depth++;
            }
            else if (!quote && ch == ')') {
                depth--;
            }
            else if (!quote && depth == 0 && ch == ',') {
                list.add(s.substring(start, i).trim());
                start = i + 1;
            }
        }
        list.add(s.substring(start).trim());
        return list;
    }

    // ------------------------------------------------------------------
    // Expressions
    // ------------------------------------------------------------------

    /** In pass 1 only already defined names can be used (ORG, DS). */
    private int evaluateNow(String text) throws SyntaxErrorException {
        try {
            return evaluate(text);
        }
        catch (SyntaxErrorException ex) {
            if (this.pass == 1) {
                error(ex.getMessage() + " (must be defined before this line)");
            }
            throw ex;
        }
    }

    private int evaluate(String text) throws SyntaxErrorException {
        Expression e = new Expression(text.trim());
        int v = e.or();
        e.skip();
        if (e.pos < e.s.length()) {
            throw new SyntaxErrorException("cannot read the expression: " + text);
        }
        return v;
    }

    /** Recursive descent: | ^ &amp;, shifts, + -, * / %, unary. */
    private final class Expression {
        final String s;
        int pos;

        Expression(String s) {
            this.s = s;
        }

        void skip() {
            while (this.pos < this.s.length() && Character.isWhitespace(this.s.charAt(this.pos))) {
                this.pos++;
            }
        }

        boolean take(String op) {
            skip();
            if (this.s.startsWith(op, this.pos)) {
                this.pos += op.length();
                return true;
            }
            return false;
        }

        int or() throws SyntaxErrorException {
            int v = xor();
            while (take("|")) {
                v |= xor();
            }
            return v;
        }

        int xor() throws SyntaxErrorException {
            int v = and();
            while (take("^")) {
                v ^= and();
            }
            return v;
        }

        int and() throws SyntaxErrorException {
            int v = shift();
            while (take("&")) {
                v &= shift();
            }
            return v;
        }

        int shift() throws SyntaxErrorException {
            int v = sum();
            while (true) {
                if (take("<<")) {
                    v <<= sum();
                }
                else if (take(">>")) {
                    v >>= sum();
                }
                else {
                    return v;
                }
            }
        }

        int sum() throws SyntaxErrorException {
            int v = product();
            while (true) {
                if (take("+")) {
                    v += product();
                }
                else if (take("-")) {
                    v -= product();
                }
                else {
                    return v;
                }
            }
        }

        int product() throws SyntaxErrorException {
            int v = unary();
            while (true) {
                if (take("*")) {
                    v *= unary();
                }
                else if (take("/")) {
                    int d = unary();
                    if (d == 0) {
                        throw new SyntaxErrorException("division by zero");
                    }
                    v /= d;
                }
                else if (take("%")) {
                    int d = unary();
                    if (d == 0) {
                        throw new SyntaxErrorException("division by zero");
                    }
                    v %= d;
                }
                else {
                    return v;
                }
            }
        }

        int unary() throws SyntaxErrorException {
            if (take("-")) {
                return -unary();
            }
            if (take("~")) {
                return ~unary();
            }
            if (take("+")) {
                return unary();
            }
            return primary();
        }

        int primary() throws SyntaxErrorException {
            skip();
            if (take("(")) {
                int v = or();
                if (!take(")")) {
                    throw new SyntaxErrorException("')' expected in " + this.s);
                }
                return v;
            }
            if (this.pos >= this.s.length()) {
                throw new SyntaxErrorException("value expected" + (this.s.isEmpty() ? "" : " in " + this.s));
            }
            char ch = this.s.charAt(this.pos);
            if (ch == '\'' && this.pos + 2 < this.s.length() && this.s.charAt(this.pos + 2) == '\'') {
                this.pos += 3;
                return this.s.charAt(this.pos - 2);
            }
            if (ch == '$') {
                int start = ++this.pos;
                while (this.pos < this.s.length() && Character.digit(this.s.charAt(this.pos), 16) >= 0) {
                    this.pos++;
                }
                if (this.pos == start) {
                    return I4004Asm.this.pc;           // $ = address of this statement
                }
                return Integer.parseInt(this.s.substring(start, this.pos), 16);
            }
            int start = this.pos;
            while (this.pos < this.s.length() && (Character.isLetterOrDigit(this.s.charAt(this.pos))
                    || this.s.charAt(this.pos) == '_' || this.s.charAt(this.pos) == '.')) {
                this.pos++;
            }
            String token = this.s.substring(start, this.pos);
            if (token.isEmpty()) {
                throw new SyntaxErrorException("unexpected '" + ch + "' in " + this.s);
            }
            if (Character.isDigit(token.charAt(0))) {
                return number(token);
            }
            Integer v = I4004Asm.this.symbols.get(token);
            if (v == null) {
                throw new SyntaxErrorException("undefined name " + token);
            }
            return v;
        }

        private int number(String token) throws SyntaxErrorException {
            String t = token.toUpperCase(Locale.ROOT);
            try {
                if (t.startsWith("0X")) {
                    return Integer.parseInt(t.substring(2), 16);
                }
                if (t.startsWith("0B") && t.length() > 2 && !t.endsWith("H")) {
                    return Integer.parseInt(t.substring(2), 2);
                }
                if (t.endsWith("H")) {
                    return Integer.parseInt(t.substring(0, t.length() - 1), 16);
                }
                return Integer.parseInt(t);
            }
            catch (NumberFormatException ex) {
                throw new SyntaxErrorException("not a number: " + token);
            }
        }
    }

    // ------------------------------------------------------------------
    // Command line
    // ------------------------------------------------------------------

    /**
     * {@code I4004Asm [-o out.bin] [-l out.lst] source.asm}: assembles a
     * source; the image goes next to the source (.bin) unless -o is given.
     */
    public static void main(String[] args) throws IOException {
        Path out = null;
        Path list = null;
        Path source = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "-o" -> out = Path.of(args[++i]);
                case "-l" -> list = Path.of(args[++i]);
                default -> source = Path.of(args[i]);
            }
        }
        if (source == null) {
            System.err.println("Usage: I4004Asm [-o out.bin] [-l out.lst] source.asm");
            System.exit(2);
        }
        Result r = assemble(source);
        PrintStream err = System.err;
        r.getWarnings().forEach(w -> err.println("warning: " + w));
        if (!r.isOk()) {
            r.getErrors().forEach(e -> err.println("error: " + e));
            System.exit(1);
        }
        if (out == null) {
            String name = source.getFileName().toString().replaceFirst("\\.[^.]*$", "") + ".bin";
            out = source.resolveSibling(name);
        }
        Files.write(out, r.getImage());
        if (list != null) {
            Files.write(list, r.getListing(), StandardCharsets.UTF_8);
        }
        System.out.println(source + " -> " + out + " (" + r.getImage().length + " bytes)");
    }
}
