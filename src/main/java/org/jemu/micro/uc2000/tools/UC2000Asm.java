/*
 * Copyright (C) 2026 Peter Werno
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
package org.jemu.micro.uc2000.tools;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Assembler for Seiko UC-2000 applications.
 *
 * Reads the source format of azya52's applications for the axasm assembler
 * (https://github.com/azya52/seiko) and produces the same binary image, so
 * axasm is no longer needed:
 * <ul>
 * <li>one instruction per line, mnemonics in any case, operands separated by
 *     commas; comments start with ';' (or '//')</li>
 * <li>labels: {@code name:} at the start of a line</li>
 * <li>{@code ##define NAME value} and {@code ##define NAME(a, b) expression},
 *     {@code ##undef}, {@code ##ifdef}/{@code ##ifndef}/{@code ##else}/{@code ##endif},
 *     {@code ##include "file"}</li>
 * <li>operands are C expressions: + - * / % &lt;&lt; &gt;&gt; &amp; | ^ ~ ! and
 *     comparisons, parentheses, numbers (0x1F, 0b101, 017 octal, 31), 'A';
 *     registers RA0..RD7 (0..31), SR0..SR15, banks B0..B3</li>
 * <li>{@code $} is the current location; like labels it is a byte offset in the
 *     application RAM (0 = byte 0x1800). Jumps and calls convert labels to word
 *     addresses (0xC00 + offset / 2), plain numbers (firmware addresses such as
 *     0x243) are used as they are</li>
 * <li>btjr/cpjr/cpfjr take a label, or the raw offset 0..31 ({@code +1} skips
 *     one instruction)</li>
 * <li>data: {@code ds "text"} (escapes \n \" \\ \xNN \ooo), {@code db 1, 2, 'A'},
 *     {@code dw 0x1234}; {@code org address}; instructions start at even bytes</li>
 * <li>{@code wfi} and {@code wfe} are the same instruction</li>
 * </ul>
 *
 * axasm inserts operands into C macros without parentheses, so an operand
 * like {@code (x * 2) & 0x0F} of ldi becomes {@code ... & 0x0F << 1}. This
 * assembler produces the same opcode (some sources rely on it) and warns;
 * operands in parentheses give the same value in both.
 *
 * Differences to axasm: the last byte of an odd-sized image is kept (axasm
 * drops it), labels in the first 32 bytes work in relative jumps, and
 * conditional jumps into another 1K page are reported as errors.
 *
 * Command line: {@code UC2000Asm [-o file.bin] [-l file.lst] [-D NAME[=value]]
 * file.asm} or {@code UC2000Asm -d outdir dir|file ...} (every .asm file below
 * a directory, output outdir/name.bin).
 *
 * @author Peter Werno
 */
public final class UC2000Asm {

    /** Byte address of the application RAM; labels are offsets from here. */
    public static final int BASE = 0x1800;
    /** Maximum size of an application in bytes (the whole application RAM). */
    public static final int MAX_SIZE = 0x800;

    /** End of the address space (bytes); with {@code org 0} a source can describe the whole ROM. */
    public static final int MEMORY_END = 0x2000;

    /** An error or warning with its position. */
    public static final class Message {
        public final String file;
        public final int line;
        public final String text;

        Message(String file, int line, String text) {
            this.file = file;
            this.line = line;
            this.text = text;
        }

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

        Result(byte[] image, List<Message> errors, List<Message> warnings, Map<String, Integer> labels,
                List<String> listing) {
            this.image = image;
            this.errors = errors;
            this.warnings = warnings;
            this.labels = labels;
            this.listing = listing;
        }

        /** Places where axasm computes an operand differently from C (see the class comment). */
        public List<Message> getWarnings() {
            return this.warnings;
        }

        /** The binary image (to be loaded at byte 0x1800), empty if there are errors. */
        public byte[] getImage() {
            return this.image;
        }

        public List<Message> getErrors() {
            return this.errors;
        }

        public boolean isOk() {
            return this.errors.isEmpty();
        }

        /** Labels with their word addresses (0xC00 + byte offset / 2), in source order. */
        public Map<String, Integer> getLabels() {
            return this.labels;
        }

        /** Listing: word address, opcode(s), source line. */
        public List<String> getListing() {
            return this.listing;
        }
    }

    /** Reads included files; the default reads them relative to the including file. */
    public interface SourceReader {
        String read(String name, String includingFile) throws IOException;
    }

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    /** Assembles a file (includes are read relative to it). */
    public static Result assemble(Path file, Map<String, String> defines) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        Path dir = file.toAbsolutePath().getParent();
        SourceReader reader = (name, including) -> {
            Path base = including == null ? dir : Path.of(including).toAbsolutePath().getParent();
            return Files.readString(base.resolve(name), StandardCharsets.UTF_8);
        };
        return new UC2000Asm(reader, defines).run(text, file.toString());
    }

    /** Assembles source text; includes are not possible unless a reader is given. */
    public static Result assemble(String source, String fileName, SourceReader reader, Map<String, String> defines) {
        return new UC2000Asm(reader, defines).run(source, fileName);
    }

    // ------------------------------------------------------------------
    // Assembler state
    // ------------------------------------------------------------------

    /** A source line after the preprocessor. */
    private static final class Line {
        final String file;
        final int number;
        final String original;
        final String text;              // with macros expanded

        Line(String file, int number, String original, String text) {
            this.file = file;
            this.number = number;
            this.original = original;
            this.text = text;
        }
    }

    private static final class Macro {
        final List<String> params;      // null: object-like
        final String body;

        Macro(List<String> params, String body) {
            this.params = params;
            this.body = body;
        }
    }

    /** A value with its C type: labels and $ are "unsigned int" (byte offsets). */
    private static final class Value {
        final long v;
        final boolean label;

        Value(long v, boolean label) {
            this.v = label ? (v & 0xFFFFFFFFL) : (int)v;
            this.label = label;
        }
    }

    private final SourceReader reader;
    private final Map<String, Macro> macros = new HashMap<>();
    private final List<Message> errors = new ArrayList<>();
    private final List<Message> warnings = new ArrayList<>();
    private final Set<String> reported = new HashSet<>();
    private final List<Line> lines = new ArrayList<>();
    private final Map<String, Long> labels = new LinkedHashMap<>();
    private final Map<String, Line> labelLines = new HashMap<>();

    private int base = BASE;
    private int location;
    private Line current;

    /**
     * Entry points of the firmware routines, with the names of azya52's
     * uc2000.inc (https://github.com/azya52/seiko); can be redefined.
     */
    private static final String[][] FIRMWARE = {
        {"OS_CLRCB", "0x8F2"},              // clear the registers of the current bank
        {"OS_PRINTLINE10", "0x9CB"},        // "----------"
        {"OS_PRINTSTARLINE5", "0x9C1"},     // "*****"
        {"OS_PRINTSTARLINE10", "0x9C0"},    // "**********"
        {"OS_PRINTWATCH", "0xA1F"},         // watch screen from the current bank
        {"OS_PRINTDAYOFWEEK", "0xA33"},
        {"OS_PRINTALARMSCR", "0xAFB"},
        {"OS_PRINTAM", "0xB30"},
        {"OS_PRINTPM", "0xB32"},
        {"OS_MEMOB", "0xB85"},
        {"OS_BIGB", "0xB8A"},
        {"OS_PRINT3LINE", "0xBAC"},
        {"OS_PRINT0", "0xBD0"},             // call OS_PRINT0-n prints n characters from SA
        {"OS_PRINTSTAR0", "0xBD6"},
        {"OS_PRINTLINE0", "0xBDC"},
        {"OS_PRINTZERO0", "0xBE6"},
        {"OS_COPY0BTOCB", "0xBE7"},
        {"OS_PRINTDAY", "0xBDD"},
    };

    /** The predefined firmware entry points (name to word address). */
    static Map<String, Integer> firmwareEntryPoints() {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (String[] f : FIRMWARE) {
            m.put(f[0], Integer.decode(f[1]));
        }
        return m;
    }

    private UC2000Asm(SourceReader reader, Map<String, String> defines) {
        this.reader = reader;
        for (String[] f : FIRMWARE) {
            this.macros.put(f[0], new Macro(null, f[1]));
        }
        if (defines != null) {
            for (Map.Entry<String, String> e : defines.entrySet()) {
                this.macros.put(e.getKey(), new Macro(null, e.getValue() == null ? "1" : e.getValue()));
            }
        }
    }

    private Result run(String source, String fileName) {
        preprocess(source, fileName, 0);
        // pass 1: labels; pass 2: code (also after errors, to report all of them)
        pass(false, null);
        byte[] image = new byte[MEMORY_END];
        List<String> listing = new ArrayList<>();
        int size = pass(true, new Output(image, listing));
        sortMessages(this.errors);
        sortMessages(this.warnings);
        Map<String, Integer> words = new LinkedHashMap<>();
        for (Map.Entry<String, Long> e : this.labels.entrySet()) {
            words.put(e.getKey(), (int)((e.getValue() + this.base) / 2));
        }
        if (!this.errors.isEmpty()) {
            return new Result(new byte[0], this.errors, this.warnings, words, listing);
        }
        return new Result(Arrays.copyOf(image, size), this.errors, this.warnings, words, listing);
    }

    private void error(String text) {
        if (this.current != null) {
            error(this.current.file, this.current.number, text);
        }
        else {
            error("?", 0, text);
        }
    }

    /** Sorts messages by file (in the order the files appear) and line. */
    private static void sortMessages(List<Message> list) {
        List<String> files = new ArrayList<>();
        for (Message m : list) {
            if (!files.contains(m.file)) {
                files.add(m.file);
            }
        }
        list.sort((x, y) -> x.file.equals(y.file) ? Integer.compare(x.line, y.line)
                : Integer.compare(files.indexOf(x.file), files.indexOf(y.file)));
    }

    private void warning(String text) {
        this.warnings.add(new Message(this.current.file, this.current.number, "warning: " + text));
    }

    private void error(String file, int line, String text) {
        Message m = new Message(file, line, text);
        if (this.reported.add(m.toString())) {                  // pass 2 repeats the errors of pass 1
            this.errors.add(m);
        }
    }

    // ------------------------------------------------------------------
    // Preprocessor
    // ------------------------------------------------------------------

    private void preprocess(String source, String fileName, int depth) {
        if (depth > 16) {
            error(fileName, 0, "includes nested too deeply");
            return;
        }
        String[] src = source.split("\r?\n", -1);
        // conditional stack: each entry tells whether the lines are active
        List<boolean[]> conditions = new ArrayList<>();       // {active, anyBranchTaken}
        for (int i = 0; i < src.length; i++) {
            String raw = src[i];
            int number = i + 1;
            String trimmed = raw.trim();
            boolean active = conditions.isEmpty() || conditions.get(conditions.size() - 1)[0];
            if (trimmed.startsWith("##")) {
                String directive = stripComment(trimmed.substring(2)).trim();
                String word = directive.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
                String rest = directive.length() > word.length() ? directive.substring(word.length()).trim() : "";
                switch (word) {
                    case "ifdef":
                    case "ifndef": {
                        boolean defined = this.macros.containsKey(rest);
                        boolean cond = word.equals("ifdef") ? defined : !defined;
                        conditions.add(new boolean[] {active && cond, cond});
                        if (!active) {
                            conditions.get(conditions.size() - 1)[1] = true;
                        }
                        continue;
                    }
                    case "else": {
                        if (conditions.isEmpty()) {
                            error(fileName, number, "##else without ##ifdef");
                            continue;
                        }
                        boolean[] c = conditions.get(conditions.size() - 1);
                        boolean outer = conditions.size() < 2 || conditions.get(conditions.size() - 2)[0];
                        c[0] = outer && !c[1];
                        c[1] = true;
                        continue;
                    }
                    case "endif":
                        if (conditions.isEmpty()) {
                            error(fileName, number, "##endif without ##ifdef");
                        }
                        else {
                            conditions.remove(conditions.size() - 1);
                        }
                        continue;
                    default:
                        break;
                }
                if (!active) {
                    continue;
                }
                switch (word) {
                    case "define":
                        define(rest, fileName, number);
                        break;
                    case "undef":
                        this.macros.remove(rest);
                        break;
                    case "include":
                        include(rest, fileName, number, depth);
                        break;
                    default:
                        error(fileName, number, "unknown directive ##" + word);
                        break;
                }
                continue;
            }
            if (!active) {
                continue;
            }
            if (trimmed.startsWith("#")) {
                // axasm passes such lines to the C compiler; only comments make sense here
                String c = trimmed.substring(1).trim();
                if (!(c.isEmpty() || c.startsWith("//") || c.startsWith(";"))) {
                    error(fileName, number, "C code (lines starting with a single #) is not supported");
                }
                continue;
            }
            Line probe = new Line(fileName, number, raw, raw);
            this.current = probe;
            this.lines.add(new Line(fileName, number, raw, expand(raw, new HashSet<>())));
        }
        if (!conditions.isEmpty()) {
            error(fileName, src.length, "##ifdef without ##endif");
        }
        this.current = null;
    }

    private void define(String rest, String file, int number) {
        int i = 0;
        while (i < rest.length() && isIdentifierChar(rest.charAt(i))) {
            i++;
        }
        String name = rest.substring(0, i);
        if (name.isEmpty() || !Character.isJavaIdentifierStart(name.charAt(0))) {
            error(file, number, "##define needs a name");
            return;
        }
        List<String> params = null;
        if (i < rest.length() && rest.charAt(i) == '(') {
            int close = rest.indexOf(')', i);
            if (close < 0) {
                error(file, number, "missing ) in ##define");
                return;
            }
            params = new ArrayList<>();
            for (String p : rest.substring(i + 1, close).split(",")) {
                if (!p.trim().isEmpty()) {
                    params.add(p.trim());
                }
            }
            i = close + 1;
        }
        String body = stripComment(rest.substring(i)).trim();
        if (body.contains("//")) {
            body = body.substring(0, body.indexOf("//")).trim();
        }
        this.macros.put(name, new Macro(params, body));
    }

    private void include(String rest, String file, int number, int depth) {
        String name = rest.trim();
        if (name.length() < 2 || !(name.startsWith("\"") && name.endsWith("\""))) {
            error(file, number, "##include \"file\" expected");
            return;
        }
        name = name.substring(1, name.length() - 1);
        if (this.reader == null) {
            error(file, number, "cannot include " + name + " here");
            return;
        }
        try {
            preprocess(this.reader.read(name, file), name, depth + 1);
        }
        catch (IOException ex) {
            error(file, number, "cannot read " + name + ": " + ex.getMessage());
        }
    }

    private static boolean isIdentifierChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /** Removes a ';' comment (outside quotes). */
    private static String stripComment(String s) {
        boolean dq = false;
        boolean sq = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && (dq || sq)) {
                i++;
                continue;
            }
            if (c == '"' && !sq) {
                dq = !dq;
            }
            else if (c == '\'' && !dq) {
                sq = !sq;
            }
            else if (!dq && !sq && (c == ';' || (c == '/' && i + 1 < s.length() && s.charAt(i + 1) == '/'))) {
                return s.substring(0, i);
            }
        }
        return s;
    }

    /** Expands macros in a line (not inside quotes or after the comment). */
    private String expand(String text, Set<String> active) {
        String s = stripComment(text);
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '"' || c == '\'') {                       // copy literals unchanged
                int j = i + 1;
                while (j < s.length() && s.charAt(j) != c) {
                    if (s.charAt(j) == '\\') {
                        j++;
                    }
                    j++;
                }
                j = Math.min(j + 1, s.length());
                out.append(s, i, j);
                i = j;
                continue;
            }
            if (Character.isJavaIdentifierStart(c) && c != '$') {
                int j = i;
                while (j < s.length() && isIdentifierChar(s.charAt(j))) {
                    j++;
                }
                String name = s.substring(i, j);
                Macro m = active.contains(name) ? null : this.macros.get(name);
                if (m == null) {
                    out.append(name);
                    i = j;
                    continue;
                }
                if (m.params == null) {
                    Set<String> inner = new HashSet<>(active);
                    inner.add(name);
                    out.append(expand(m.body, inner));
                    i = j;
                    continue;
                }
                int k = j;
                while (k < s.length() && s.charAt(k) == ' ') {
                    k++;
                }
                if (k >= s.length() || s.charAt(k) != '(') {
                    out.append(name);                          // function-like macro without ( : no call
                    i = j;
                    continue;
                }
                List<String> args = new ArrayList<>();
                int level = 0;
                int start = k + 1;
                int p = k + 1;
                for (; p < s.length(); p++) {
                    char ch = s.charAt(p);
                    if (ch == '(') {
                        level++;
                    }
                    else if (ch == ')') {
                        if (level == 0) {
                            break;
                        }
                        level--;
                    }
                    else if (ch == ',' && level == 0) {
                        args.add(s.substring(start, p).trim());
                        start = p + 1;
                    }
                }
                if (p >= s.length()) {
                    error("missing ) in call of " + name);
                    return out.toString();
                }
                String last = s.substring(start, p).trim();
                if (!last.isEmpty() || !args.isEmpty()) {
                    args.add(last);
                }
                if (args.size() != m.params.size()) {
                    error(name + " needs " + m.params.size() + " argument(s), got " + args.size());
                }
                Set<String> inner = new HashSet<>(active);
                inner.add(name);
                List<String> expandedArgs = new ArrayList<>();
                for (String a : args) {
                    expandedArgs.add(expand(a, active));
                }
                out.append(expand(substitute(m, expandedArgs), inner));
                i = p + 1;
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static String substitute(Macro m, List<String> args) {
        StringBuilder out = new StringBuilder();
        String b = m.body;
        int i = 0;
        while (i < b.length()) {
            char c = b.charAt(i);
            if (Character.isJavaIdentifierStart(c) && c != '$') {
                int j = i;
                while (j < b.length() && isIdentifierChar(b.charAt(j))) {
                    j++;
                }
                String name = b.substring(i, j);
                int idx = m.params.indexOf(name);
                out.append(idx >= 0 && idx < args.size() ? args.get(idx) : name);
                i = j;
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    // ------------------------------------------------------------------
    // Passes
    // ------------------------------------------------------------------

    private static final class Output {
        final byte[] image;
        final List<String> listing;

        Output(byte[] image, List<String> listing) {
            this.image = image;
            this.listing = listing;
        }
    }

    /** One pass over all lines; returns the image size (in bytes). */
    private int pass(boolean emit, Output out) {
        this.location = 0;
        this.base = BASE;
        int size = 0;
        for (Line line : this.lines) {
            this.current = line;
            String text = line.text.trim();
            // label(s)
            while (true) {
                int colon = labelEnd(text);
                if (colon < 0) {
                    break;
                }
                String name = text.substring(0, colon).trim();
                if (!emit) {
                    if (this.labels.containsKey(name)) {
                        Line first = this.labelLines.get(name);
                        error("label " + name + " already defined in line " + first.number);
                    }
                    else if (isRegisterName(name)) {
                        error(name + " is a register name and cannot be a label");
                    }
                    else {
                        this.labels.put(name, (long)this.location);
                        this.labelLines.put(name, line);
                    }
                }
                text = text.substring(colon + 1).trim();
            }
            if (text.isEmpty()) {
                if (emit) {
                    out.listing.add(listingLine(out.image, this.location, this.location, line, this.base));
                }
                continue;
            }
            int sp = 0;
            while (sp < text.length() && !Character.isWhitespace(text.charAt(sp))) {
                sp++;
            }
            String mnemonic = text.substring(0, sp).toLowerCase(Locale.ROOT);
            String operands = text.substring(sp).trim();
            int start = this.location;
            try {
                statement(mnemonic, operands, line, emit, out);
            }
            catch (AsmException ex) {
                error(ex.getMessage());
                // keep the layout of pass 1: a wrong instruction still occupies one word
                if (this.location == start || (emit && this.location == ((start + 1) & ~1))) {
                    this.location = ((start + 1) & ~1) + 2;
                }
            }
            if (this.location > MEMORY_END - this.base) {
                error(this.base == BASE
                        ? String.format("the program is too large: %d bytes, the application RAM has %d", this.location, MAX_SIZE)
                        : String.format("the program is too large: it ends at byte 0x%X, the memory at 0x%X", this.location + this.base, MEMORY_END));
                this.current = null;
                return size;
            }
            if (emit) {
                out.listing.add(listingLine(out.image, start, this.location, line, this.base));
            }
            size = Math.max(size, this.location);
        }
        this.current = null;
        return size;
    }

    private static String listingLine(byte[] image, int from, int to, Line line, int base) {
        StringBuilder sb = new StringBuilder();
        if (to > from) {
            sb.append(String.format("%03X  ", ((from & ~1) + base) / 2));
            int shown = 0;
            for (int a = from; a < to && shown < 4; a++, shown++) {
                sb.append(String.format("%02X", image[a] & 0xFF));
                if ((a & 1) == 1) {
                    sb.append(' ');
                }
            }
            if (to - from > 4) {
                sb.append("..");
            }
        }
        while (sb.length() < 20) {
            sb.append(' ');
        }
        return sb.append(String.format("%5d  ", line.number)).append(line.original).toString();
    }

    /** Index of the ':' of a label at the start of the text, or -1. */
    private static int labelEnd(String text) {
        int i = 0;
        if (text.isEmpty() || !(Character.isJavaIdentifierStart(text.charAt(0)) && text.charAt(0) != '$')) {
            return -1;
        }
        while (i < text.length() && isIdentifierChar(text.charAt(i))) {
            i++;
        }
        return i < text.length() && text.charAt(i) == ':' ? i : -1;
    }

    private static final class AsmException extends Exception {
        private static final long serialVersionUID = 1L;

        AsmException(String message) {
            super(message);
        }
    }

    private void align() {
        if ((this.location & 1) != 0) {
            this.location++;
        }
    }

    private void word(boolean emit, Output out, int opcode) {
        if (emit) {
            out.image[this.location] = (byte)(opcode >> 8);
            out.image[this.location + 1] = (byte)opcode;
        }
        this.location += 2;
    }

    private void statement(String m, String operands, Line line, boolean emit, Output out) throws AsmException {
        switch (m) {
            case "ds": {
                byte[] bytes = string(line);
                if (emit) {
                    System.arraycopy(bytes, 0, out.image, this.location, Math.min(bytes.length, MEMORY_END - this.base - this.location));
                }
                this.location += bytes.length;
                return;
            }
            case "db": {
                List<String> ops = split(operands);
                if (ops.size() > 1 && ops.get(ops.size() - 1).isEmpty()) {
                    ops.remove(ops.size() - 1);                // "db 1, 2," as in a C initializer
                }
                for (String op : ops) {
                    if (emit) {
                        out.image[this.location] = (byte)field(op, 8, "byte");
                    }
                    this.location++;
                }
                return;
            }
            case "dw": {
                align();
                for (String op : split(operands)) {
                    word(emit, out, emit ? field(op, 16, "word") : 0);
                }
                return;
            }
            case "org": {
                long a = eval(operands).v;
                if (this.location == 0 && !emit) {
                    this.base = (int)a;
                    return;
                }
                if (this.location == 0) {
                    this.base = (int)a;
                    return;
                }
                long target = a - this.base;
                if (target < this.location) {
                    throw new AsmException("org would move the location backwards");
                }
                this.location = (int)target;
                return;
            }
            case "end":
                return;
            default:
                break;
        }
        Integer op = OPCODES.get(m);
        if (op == null) {
            throw new AsmException("unknown instruction: " + m);
        }
        align();
        if (!emit) {
            this.location += 2;
            return;
        }
        List<String> ops = split(operands);
        int clean = encode(m, op, ops);
        Integer axasm = axasmEncoding(m, op, ops);
        if (axasm != null && axasm != clean) {
            warning(String.format("axasm-compatible opcode %04X used (in C it would be %04X): "
                    + "put the operand in parentheses", axasm, clean));
            word(true, out, axasm);
        }
        else {
            word(true, out, clean);
        }
    }

    /**
     * The opcode as axasm computes it: it inserts the operand texts into the
     * C macros of uc2000.inc, without parentheses around them, so operators
     * with a lower precedence than the shifts (&amp;, |, ^, comparisons) of an
     * operand bind differently. Null where this cannot make a difference.
     */
    private Integer axasmEncoding(String m, int op, List<String> ops) throws AsmException {
        String o = String.valueOf(op);
        String e;
        switch (FORMATS.get(m)) {
            case 'R':
            case 'S':
                e = o + "|(" + ops.get(0) + "<<5)|" + ops.get(1);
                break;
            case 'O':
                e = o + "|(" + ops.get(1) + "<<5)|" + ops.get(0);
                break;
            case 'I':
                e = o + "|(" + ops.get(0) + "<<5)|(" + ops.get(1) + "<<1)";
                break;
            case 'M':
                if (eval(ops.get(1)).v > 7) {
                    return null;                                // a register name: axasm cannot do this
                }
                e = o + "|(" + ops.get(0) + "<<5)|" + ops.get(1);
                break;
            case 'B':
                e = o + "|(" + ops.get(0) + "<<3)";
                break;
            case '1':
                e = o + "|(" + ops.get(0) + "<<5)";
                break;
            case 'T':
                e = o + "|(" + ops.get(1) + "<<6)|" + ops.get(0);
                break;
            case '8': {
                String r = ops.get(0);
                e = o + "|((" + r + "&0xF0)<<2)|((" + r + "&0x08)<<2)|(" + r + "&0x07)";
                break;
            }
            default:
                return null;
        }
        return (int)(eval(e).v & 0xFFFF);
    }

    // ------------------------------------------------------------------
    // Instructions
    // ------------------------------------------------------------------

    private static final Map<String, Integer> OPCODES = new HashMap<>();
    private static final Map<String, Character> FORMATS = new HashMap<>();

    private static void op(char format, int opcode, String... names) {
        for (String n : names) {
            OPCODES.put(n, opcode);
            FORMATS.put(n, format);
        }
    }

    static {
        // R: register, register   I: register, 4 bit immediate   M: register, last register (3 bits)
        op('R', 0x0000, "add");
        op('R', 0x0400, "adb");
        op('R', 0x0800, "sub");
        op('R', 0x0C00, "sbb");
        op('I', 0x1000, "adi");
        op('I', 0x1400, "adbi");
        op('I', 0x1800, "sbi");
        op('I', 0x1C00, "sbbi");
        op('R', 0x2000, "adm");
        op('R', 0x2400, "adbm");
        op('R', 0x2800, "sbm");
        op('R', 0x2C00, "sbbm");
        op('R', 0x3000, "cmp");
        op('R', 0x3400, "cpm");
        op('I', 0x3800, "cpi");
        op('B', 0x3C00, "lcrb");
        op('B', 0x3E00, "larb");
        op('I', 0x4000, "andi");
        op('I', 0x4400, "ori");
        op('I', 0x4800, "xori");
        op('M', 0x4C00, "inc");
        op('M', 0x4C08, "incb");
        op('M', 0x4C10, "dec");
        op('M', 0x4C18, "decb");
        op('M', 0x5000, "rshm");
        op('M', 0x5008, "lshm");
        op('S', 0x5400, "in");
        op('O', 0x5800, "out");
        op('T', 0x5C00, "outi");
        op('M', 0x6000, "psam");
        op('M', 0x6010, "plam");
        op('M', 0x6400, "stsm");
        op('M', 0x6408, "ldsm");
        op('M', 0x6800, "stlm");
        op('1', 0x6C00, "stl");
        op('A', 0x7000, "psai");
        op('8', 0x7800, "plai");
        op('0', 0x7C00, "stls");
        op('8', 0x7C08, "stlsa");
        op('8', 0x7C10, "stli");
        op('8', 0x7C18, "stlia");
        op('R', 0x8000, "mov");
        op('R', 0x8400, "movm");
        op('I', 0x8800, "ldi");
        op('M', 0x8C00, "clrm");
        op('R', 0x9000, "mvac");
        op('R', 0x9400, "mvacm");
        op('R', 0x9800, "mvca");
        op('R', 0x9C00, "mvcam");
        op('C', 0xA000, "call");
        op('0', 0xB000, "ret");
        op('F', 0xB400, "cpfjr");
        op('1', 0xB800, "ijmr");
        op('0', 0xBC00, "wfi", "wfe");
        op('C', 0xC000, "jmp");
        op('P', 0xD000, "jz");
        op('P', 0xD400, "jnz");
        op('P', 0xD800, "jc");
        op('P', 0xDC00, "jnc");
        op('J', 0xE000, "btjr");
        op('J', 0xF000, "cpjr");
    }

    private int encode(String m, int op, List<String> ops) throws AsmException {
        switch (FORMATS.get(m)) {
            case '0':
                count(ops, 0, m);
                return op;
            case '1':
                count(ops, 1, m);
                return op | field(ops.get(0), 5, "register") << 5;
            case 'R':
                count(ops, 2, m);
                return op | field(ops.get(0), 5, "register") << 5 | field(ops.get(1), 5, "register");
            case 'I':
                count(ops, 2, m);
                return op | field(ops.get(0), 5, "register") << 5 | field(ops.get(1), 4, "immediate value") << 1;
            case 'M': {                                         // first register, last register (0..7)
                count(ops, 2, m);
                int first = field(ops.get(0), 5, "register");
                long last = eval(ops.get(1)).v;
                if (last > 7 && last <= 31) {                   // a register name: must be in the same group
                    if ((last & 0x18) != (first & 0x18)) {
                        throw new AsmException(String.format("%s: %s is not in the register group of %s",
                                m, ops.get(1).trim(), ops.get(0).trim()));
                    }
                    last &= 7;
                }
                return op | first << 5 | checked(last, 3, "last register " + ops.get(1).trim());
            }
            case 'B':
                count(ops, 1, m);
                return op | field(ops.get(0), 2, "bank") << 3;
            case 'S':
                count(ops, 2, m);
                return op | field(ops.get(0), 5, "register") << 5 | field(ops.get(1), 5, "status register");
            case 'O':                                           // out SRx, Ry
                count(ops, 2, m);
                return op | field(ops.get(1), 5, "register") << 5 | field(ops.get(0), 5, "status register");
            case 'T':                                           // outi SRx, value
                count(ops, 2, m);
                return op | field(ops.get(1), 4, "value") << 6 | field(ops.get(0), 5, "status register");
            case 'A': {                                         // psai: 11 bit data address
                count(ops, 1, m);
                long v = eval(ops.get(0)).v;
                return op | (int)((v % 2048) & 0x7FF);
            }
            case '8': {
                count(ops, 1, m);
                int v = field(ops.get(0), 8, "8 bit value");
                return op | (v & 0xF8) << 2 | (v & 0x07);
            }
            case 'C': {                                         // call, jmp: 12 bit word address
                count(ops, 1, m);
                return op | checked(wordAddress(eval(ops.get(0))), 12, "address");
            }
            case 'P': {                                         // jz/jnz/jc/jnc: within the 1K page
                count(ops, 1, m);
                long target = wordAddress(eval(ops.get(0)));
                long pc = (this.location + this.base) / 2;
                if (((target ^ pc) & 0xC00) != 0) {
                    throw new AsmException(String.format("%s: target 0x%03X is not in the 1K page of 0x%03X (use jmp)",
                            m, target, pc));
                }
                return op | (int)(target & 0x3FF);
            }
            case 'F':                                           // cpfjr R, target
                count(ops, 2, m);
                return op | field(ops.get(0), 5, "register") << 5 | relative(ops.get(1), m);
            case 'J':                                           // btjr/cpjr R, bit/value, target
                count(ops, 3, m);
                return op | field(ops.get(1), 2, "bit number / value (0..3)") << 10
                        | field(ops.get(0), 5, "register") << 5 | relative(ops.get(2), m);
            default:
                throw new AsmException("internal error: " + m);
        }
    }

    /** Labels and $ are byte offsets: word address = (offset + base) / 2; numbers are word addresses. */
    private long wordAddress(Value v) {
        return v.label ? (v.v + this.base) / 2 : (v.v & 0xFFFF);
    }

    /** Offset of btjr/cpjr/cpfjr: label (or address above 31) -> relative, small numbers are offsets. */
    private int relative(String text, String m) throws AsmException {
        Value v = eval(text);
        long offset = v.v;
        if (v.label || v.v > 31) {
            long diff = v.v - this.location;
            if (diff < 0) {
                throw new AsmException(m + " can only jump forwards (target " + text.trim() + " is before this line)");
            }
            offset = diff / 2 - 1;
        }
        if (offset < 0 || offset > 31) {
            throw new AsmException(String.format("%s: target %s is %d instructions ahead, at most 31 are possible "
                    + "(use a jmp in between)", m, text.trim(), offset));
        }
        return (int)offset;
    }

    private static void count(List<String> ops, int n, String m) throws AsmException {
        if (ops.size() != n) {
            throw new AsmException(m + " needs " + n + " operand(s), found " + ops.size());
        }
    }

    private int field(String text, int bits, String what) throws AsmException {
        return checked(eval(text).v, bits, what + " " + text.trim());
    }

    private static int checked(long v, int bits, String what) throws AsmException {
        if ((v >> bits) != 0) {
            throw new AsmException(String.format("%s: value %d out of range (%d bits)", what, v, bits));
        }
        return (int)v;
    }

    /** Splits operands at commas outside parentheses and quotes. */
    private static List<String> split(String s) {
        List<String> result = new ArrayList<>();
        if (s.trim().isEmpty()) {
            return result;
        }
        int level = 0;
        boolean quote = false;
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\'' ) {
                quote = !quote;
            }
            else if (c == '\\' && quote && i + 1 < s.length()) {
                cur.append(c).append(s.charAt(++i));
                continue;
            }
            if (!quote) {
                if (c == '(') {
                    level++;
                }
                else if (c == ')') {
                    level--;
                }
                else if (c == ',' && level == 0) {
                    result.add(cur.toString().trim());
                    cur.setLength(0);
                    continue;
                }
            }
            cur.append(c);
        }
        result.add(cur.toString().trim());
        return result;
    }

    /** The bytes of a ds string (from the original line, as in axasm). */
    private byte[] string(Line line) throws AsmException {
        String s = line.original;
        int q = s.indexOf('"');
        if (q < 0) {
            throw new AsmException("ds needs a string in quotes");
        }
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        int i = q + 1;
        while (i < s.length() && s.charAt(i) != '"') {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char e = s.charAt(i + 1);
                i += 2;
                switch (e) {
                    case 'n':  bytes.write('\n'); break;
                    case 't':  bytes.write('\t'); break;
                    case 'r':  bytes.write('\r'); break;
                    case '0': case '1': case '2': case '3': case '4': case '5': case '6': case '7': {
                        int v = e - '0';
                        for (int k = 0; k < 2 && i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '7'; k++, i++) {
                            v = v * 8 + s.charAt(i) - '0';
                        }
                        bytes.write(v);
                        break;
                    }
                    case 'x': case 'X': {
                        int v = 0;
                        int k = 0;
                        for (; k < 2 && i < s.length() && Character.digit(s.charAt(i), 16) >= 0; k++, i++) {
                            v = v * 16 + Character.digit(s.charAt(i), 16);
                        }
                        if (k == 0) {
                            throw new AsmException("\\x needs hex digits");
                        }
                        bytes.write(v);
                        break;
                    }
                    default:   bytes.write(e); break;
                }
                continue;
            }
            if (c > 0xFF) {
                throw new AsmException("character '" + c + "' does not fit into a byte");
            }
            bytes.write(c);
            i++;
        }
        if (i >= s.length()) {
            throw new AsmException("ds: closing quote missing");
        }
        return bytes.toByteArray();
    }

    // ------------------------------------------------------------------
    // Expressions (C syntax and C types: labels are unsigned)
    // ------------------------------------------------------------------

    private static boolean isRegisterName(String name) {
        return register(name) >= 0;
    }

    /** RA0..RD7 -> 0..31, SR0..SR15, B0..B3; -1 for other names. */
    private static int register(String name) {
        String n = name.toUpperCase(Locale.ROOT);
        if (n.length() == 3 && n.charAt(0) == 'R' && n.charAt(1) >= 'A' && n.charAt(1) <= 'D'
                && n.charAt(2) >= '0' && n.charAt(2) <= '7') {
            return (n.charAt(1) - 'A') * 8 + n.charAt(2) - '0';
        }
        if ((n.startsWith("SR") || n.startsWith("RS")) && n.length() >= 3 && n.length() <= 4
                && n.substring(2).chars().allMatch(Character::isDigit)) {
            int v = Integer.parseInt(n.substring(2));
            return v <= 15 ? v : -1;
        }
        if (n.length() == 2 && n.charAt(0) == 'B' && n.charAt(1) >= '0' && n.charAt(1) <= '3') {
            return n.charAt(1) - '0';
        }
        return -1;
    }

    private String expr;
    private int pos;

    private Value eval(String text) throws AsmException {
        this.expr = text;
        this.pos = 0;
        if (text.trim().isEmpty()) {
            throw new AsmException("operand missing");
        }
        Value v = ternary();
        skip();
        if (this.pos < this.expr.length()) {
            throw new AsmException("cannot read operand '" + text.trim() + "' at '" + this.expr.substring(this.pos) + "'");
        }
        return v;
    }

    private void skip() {
        while (this.pos < this.expr.length() && Character.isWhitespace(this.expr.charAt(this.pos))) {
            this.pos++;
        }
    }

    private boolean accept(String token) {
        skip();
        if (this.expr.startsWith(token, this.pos)) {
            // do not take "<" from "<<" or "&" from "&&" etc.
            if (token.length() == 1 && this.pos + 1 < this.expr.length()) {
                char next = this.expr.charAt(this.pos + 1);
                char t = token.charAt(0);
                if ((t == '<' || t == '>') && (next == t || next == '=')) {
                    return false;
                }
                if ((t == '&' || t == '|') && next == t) {
                    return false;
                }
                if ((t == '!' || t == '=') && next == '=') {
                    return false;
                }
            }
            this.pos += token.length();
            return true;
        }
        return false;
    }

    private static Value bin(Value a, Value b, long v) {
        return new Value(v, a.label || b.label);
    }

    private Value ternary() throws AsmException {
        Value c = logicalOr();
        if (accept("?")) {
            Value a = ternary();
            if (!accept(":")) {
                throw new AsmException("':' expected");
            }
            Value b = ternary();
            return c.v != 0 ? a : b;
        }
        return c;
    }

    private Value logicalOr() throws AsmException {
        Value a = logicalAnd();
        while (accept("||")) {
            Value b = logicalAnd();
            a = new Value(a.v != 0 || b.v != 0 ? 1 : 0, false);
        }
        return a;
    }

    private Value logicalAnd() throws AsmException {
        Value a = bitOr();
        while (accept("&&")) {
            Value b = bitOr();
            a = new Value(a.v != 0 && b.v != 0 ? 1 : 0, false);
        }
        return a;
    }

    private Value bitOr() throws AsmException {
        Value a = bitXor();
        while (accept("|")) {
            Value b = bitXor();
            a = bin(a, b, a.v | b.v);
        }
        return a;
    }

    private Value bitXor() throws AsmException {
        Value a = bitAnd();
        while (accept("^")) {
            Value b = bitAnd();
            a = bin(a, b, a.v ^ b.v);
        }
        return a;
    }

    private Value bitAnd() throws AsmException {
        Value a = equality();
        while (accept("&")) {
            Value b = equality();
            a = bin(a, b, a.v & b.v);
        }
        return a;
    }

    private Value equality() throws AsmException {
        Value a = relation();
        while (true) {
            if (accept("==")) {
                Value b = relation();
                a = new Value(a.v == b.v ? 1 : 0, false);
            }
            else if (accept("!=")) {
                Value b = relation();
                a = new Value(a.v != b.v ? 1 : 0, false);
            }
            else {
                return a;
            }
        }
    }

    private Value relation() throws AsmException {
        Value a = shift();
        while (true) {
            if (accept("<=")) {
                Value b = shift();
                a = new Value(a.v <= b.v ? 1 : 0, false);
            }
            else if (accept(">=")) {
                Value b = shift();
                a = new Value(a.v >= b.v ? 1 : 0, false);
            }
            else if (accept("<")) {
                Value b = shift();
                a = new Value(a.v < b.v ? 1 : 0, false);
            }
            else if (accept(">")) {
                Value b = shift();
                a = new Value(a.v > b.v ? 1 : 0, false);
            }
            else {
                return a;
            }
        }
    }

    private Value shift() throws AsmException {
        Value a = additive();
        while (true) {
            if (accept("<<")) {
                Value b = additive();
                a = new Value(a.v << (b.v & 31), a.label);
            }
            else if (accept(">>")) {
                Value b = additive();
                a = new Value(a.label ? a.v >>> (b.v & 31) : a.v >> (b.v & 31), a.label);
            }
            else {
                return a;
            }
        }
    }

    private Value additive() throws AsmException {
        Value a = multiplicative();
        while (true) {
            if (accept("+")) {
                Value b = multiplicative();
                a = bin(a, b, a.v + b.v);
            }
            else if (accept("-")) {
                Value b = multiplicative();
                a = bin(a, b, a.v - b.v);
            }
            else {
                return a;
            }
        }
    }

    private Value multiplicative() throws AsmException {
        Value a = unary();
        while (true) {
            if (accept("*")) {
                Value b = unary();
                a = bin(a, b, a.v * b.v);
            }
            else if (accept("/")) {
                Value b = unary();
                if (b.v == 0) {
                    throw new AsmException("division by zero");
                }
                a = bin(a, b, a.v / b.v);
            }
            else if (accept("%")) {
                Value b = unary();
                if (b.v == 0) {
                    throw new AsmException("division by zero");
                }
                a = bin(a, b, a.v % b.v);
            }
            else {
                return a;
            }
        }
    }

    private Value unary() throws AsmException {
        if (accept("-")) {
            Value a = unary();
            return new Value(-a.v, a.label);
        }
        if (accept("+")) {
            return unary();
        }
        if (accept("~")) {
            Value a = unary();
            return new Value(~a.v, a.label);
        }
        if (accept("!")) {
            Value a = unary();
            return new Value(a.v == 0 ? 1 : 0, false);
        }
        return primary();
    }

    private Value primary() throws AsmException {
        skip();
        if (this.pos >= this.expr.length()) {
            throw new AsmException("value expected in '" + this.expr.trim() + "'");
        }
        char c = this.expr.charAt(this.pos);
        if (c == '(') {
            this.pos++;
            Value v = ternary();
            if (!accept(")")) {
                throw new AsmException("')' expected in '" + this.expr.trim() + "'");
            }
            return v;
        }
        if (c == '\'') {
            int end = this.expr.indexOf('\'', this.pos + 2);
            if (this.expr.charAt(this.pos + 1) == '\\') {
                end = this.expr.indexOf('\'', this.pos + 3);
            }
            if (end < 0) {
                throw new AsmException("character constant not closed");
            }
            String inner = this.expr.substring(this.pos + 1, end);
            this.pos = end + 1;
            int v;
            if (inner.startsWith("\\")) {
                char e = inner.length() > 1 ? inner.charAt(1) : '\\';
                v = e == 'n' ? '\n' : e == 't' ? '\t' : e == '0' ? 0 : e;
            }
            else if (inner.length() == 1) {
                v = inner.charAt(0);
            }
            else {
                throw new AsmException("character constant '" + inner + "' too long");
            }
            return new Value(v, false);
        }
        if (c == '$' && (this.pos + 1 >= this.expr.length() || !isIdentifierChar(this.expr.charAt(this.pos + 1)))) {
            this.pos++;
            int here = this.location;
            return new Value(here, true);
        }
        if (Character.isDigit(c)) {
            int start = this.pos;
            while (this.pos < this.expr.length() && isIdentifierChar(this.expr.charAt(this.pos))) {
                this.pos++;
            }
            return new Value(number(this.expr.substring(start, this.pos)), false);
        }
        if (Character.isJavaIdentifierStart(c)) {
            int start = this.pos;
            while (this.pos < this.expr.length() && isIdentifierChar(this.expr.charAt(this.pos))) {
                this.pos++;
            }
            String name = this.expr.substring(start, this.pos);
            Long label = this.labels.get(name);
            if (label != null) {
                return new Value(label, true);
            }
            int r = register(name);
            if (r >= 0) {
                return new Value(r, false);
            }
            throw new AsmException("unknown name: " + name);
        }
        throw new AsmException("unexpected '" + c + "' in '" + this.expr.trim() + "'");
    }

    private static long number(String t) throws AsmException {
        String s = t.toLowerCase(Locale.ROOT);
        while (s.endsWith("u") || s.endsWith("l")) {
            s = s.substring(0, s.length() - 1);
        }
        try {
            if (s.startsWith("0x")) {
                return Long.parseLong(s.substring(2), 16);
            }
            if (s.startsWith("0b")) {
                return Long.parseLong(s.substring(2), 2);
            }
            if (s.length() > 1 && s.startsWith("0")) {
                return Long.parseLong(s.substring(1), 8);
            }
            return Long.parseLong(s);
        }
        catch (NumberFormatException ex) {
            throw new AsmException("not a number: " + t);
        }
    }

    // ------------------------------------------------------------------
    // Command line
    // ------------------------------------------------------------------

    private static void usage(PrintStream out) {
        out.println("UC-2000 assembler (JEmu)");
        out.println("  UC2000Asm [-o file.bin] [-l file.lst] [-D NAME[=value]] file.asm");
        out.println("  UC2000Asm -d outdir [-D NAME[=value]] file.asm|directory ...");
        out.println("    -o  output file (default: file.bin next to the source)");
        out.println("    -l  listing file");
        out.println("    -d  output directory for several files (directories are searched for .asm files)");
        out.println("    -D  define a name as with ##define");
    }

    /**
     * Command line entry; returns the exit code (0 = all files assembled).
     *
     * @param args (String[]) the arguments as described in the class comment
     * @param out (PrintStream) messages
     */
    public static int run(String[] args, PrintStream out) {
        String output = null;
        String listing = null;
        String outDir = null;
        Map<String, String> defines = new LinkedHashMap<>();
        List<Path> inputs = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if ((a.equals("-o") || a.equals("-l") || a.equals("-d") || a.equals("-D")) && i + 1 >= args.length) {
                usage(out);
                return 2;
            }
            switch (a) {
                case "-o": output = args[++i]; break;
                case "-l": listing = args[++i]; break;
                case "-d": outDir = args[++i]; break;
                case "-D": {
                    String d = args[++i];
                    int eq = d.indexOf('=');
                    defines.put(eq < 0 ? d : d.substring(0, eq), eq < 0 ? "1" : d.substring(eq + 1));
                    break;
                }
                case "-h":
                case "--help":
                    usage(out);
                    return 0;
                default:
                    if (a.startsWith("-")) {
                        usage(out);
                        return 2;
                    }
                    inputs.add(Path.of(a));
            }
        }
        List<Path> files = new ArrayList<>();
        try {
            for (Path p : inputs) {
                if (Files.isDirectory(p)) {
                    try (Stream<Path> walk = Files.walk(p)) {
                        walk.filter(f -> f.toString().toLowerCase(Locale.ROOT).endsWith(".asm")).sorted().forEach(files::add);
                    }
                }
                else {
                    files.add(p);
                }
            }
        }
        catch (IOException ex) {
            out.println(ex.getMessage());
            return 1;
        }
        if (files.isEmpty() || (files.size() > 1 && outDir == null) || (outDir != null && (output != null || listing != null))) {
            usage(out);
            return 2;
        }
        int failed = 0;
        for (Path f : files) {
            try {
                Result r = assemble(f, defines);
                for (Message m : r.getWarnings()) {
                    out.println(m);
                }
                if (!r.isOk()) {
                    for (Message m : r.getErrors()) {
                        out.println(m);
                    }
                    failed++;
                    continue;
                }
                String name = f.getFileName().toString().replaceFirst("(?i)\\.asm$", "") + ".bin";
                Path target = outDir != null ? Path.of(outDir, name)
                        : output != null ? Path.of(output) : f.resolveSibling(name);
                if (target.toAbsolutePath().getParent() != null) {
                    Files.createDirectories(target.toAbsolutePath().getParent());
                }
                Files.write(target, r.getImage());
                if (listing != null) {
                    Files.write(Path.of(listing), r.getListing(), StandardCharsets.UTF_8);
                }
                out.println(f + " -> " + target + " (" + r.getImage().length + " bytes)");
            }
            catch (IOException ex) {
                out.println(f + ": " + ex.getMessage());
                failed++;
            }
        }
        return failed == 0 ? 0 : 1;
    }

    public static void main(String[] args) {
        int code = run(args, System.out);
        if (code != 0) {
            if (Boolean.getBoolean("uc2000asm.build")) {
                // inside the Maven build (exec:java): fail the build without ending the JVM
                throw new IllegalStateException("UC-2000 assembly failed, see the messages above");
            }
            System.exit(code);
        }
    }
}
