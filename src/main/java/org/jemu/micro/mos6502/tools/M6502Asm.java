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
package org.jemu.micro.mos6502.tools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.jemu.micro.mos6502.M6502Opcodes;
import org.jemu.micro.mos6502.M6502Opcodes.Mode;
import org.jemu.micro.mos6502.M6502Symbols;

/**
 * Two-pass assembler for the NMOS 6502 / 6510, for the C64 and the KIM-1.
 * One statement per line:
 * <pre>
 * label:  LDA #$12        ; comment       (the colon is optional in column 1)
 * @loop   DEX             ; local label, valid up to the next normal label
 * -       BNE -           ; anonymous labels: "-" jumps back, "+" forward
 * NAME    = expression    (or NAME EQU expression)
 *         * = $C000       (or .org $C000)
 *         .byte 1, $02, "text", 'x'
 *         .word label, $1234
 *         .text "HELLO"   ; PETSCII: letters as on the C64 screen
 *         .screen "HELLO" ; screen codes (for poking into screen memory)
 *         .ascii "Hello"  ; bytes as written
 *         .fill 10, $EA   ; count [, value]
 *         .align 256
 *         .basic          ; C64: BASIC line "10 SYS nnnn" at $0801 that starts the code after it
 * </pre>
 * Directives work with or without the dot ({@code .byte}, {@code !byte},
 * {@code byte}); also DB/DFB/BYT, DW/WORD, DS/RES. Numbers: {@code 42},
 * {@code $2A}, {@code 0x2A}, {@code %101010}, {@code 'A'}; {@code *} alone is
 * the address of the statement. Operators: {@code + - * / % & | ^ << >> ~}, ( ),
 * {@code <x} low byte, {@code >x} high byte. Zero page addressing is chosen
 * when the address is known in the first pass and below $100. All
 * undocumented opcodes are available (SLO, RLA, SRE, RRA, SAX, LAX, DCP, ISC,
 * ANC, ALR, ARR, ANE, LXA, SBX, LAS, SHA, SHX, SHY, TAS, JAM and the usual
 * other names).
 *
 * @author peter
 */
public final class M6502Asm {

    /** An error or warning with its line. */
    public record Message(String file, int line, String text) {
        @Override
        public String toString() {
            return this.file + ":" + this.line + ": " + this.text;
        }
    }

    /** The result of an assembly. */
    public static final class Result {
        private final int[] memory;
        private final int start;
        private final int end;
        private final int entry;
        private final boolean basic;
        private final List<Message> errors;
        private final List<Message> warnings;
        private final Map<String, Integer> labels;
        private final Map<String, Integer> constants;
        private final List<String> listing;

        Result(M6502Asm a) {
            this.memory = a.memory;
            int lo = -1;
            int hi = -1;
            for (int i = 0; i < 0x10000; i++) {
                if (a.memory[i] >= 0) {
                    if (lo < 0) {
                        lo = i;
                    }
                    hi = i;
                }
            }
            this.start = lo < 0 ? 0 : lo;
            this.end = hi + 1;
            this.basic = a.basicEntry >= 0;
            this.entry = a.basicEntry >= 0 ? a.basicEntry : this.start;
            this.errors = Collections.unmodifiableList(a.errors);
            this.warnings = Collections.unmodifiableList(a.warnings);
            this.labels = Collections.unmodifiableMap(a.labels);
            this.constants = Collections.unmodifiableMap(a.constants);
            this.listing = Collections.unmodifiableList(a.listing);
        }

        public boolean isOk() { return this.errors.isEmpty(); }
        public List<Message> getErrors() { return this.errors; }
        public List<Message> getWarnings() { return this.warnings; }
        /** Lowest address written. */
        public int getStart() { return this.start; }
        /** Highest address written + 1 (0 if nothing was written). */
        public int getEnd() { return this.end; }
        /** Where to start the program: after the BASIC line, else the lowest address. */
        public int getEntry() { return this.entry; }
        /** True if the program starts with a BASIC line (.basic): RUN starts it. */
        public boolean hasBasicStart() { return this.basic; }
        /** Labels (addresses in the program), in source order. */
        public Map<String, Integer> getLabels() { return this.labels; }
        /** Names given with = or EQU. */
        public Map<String, Integer> getConstants() { return this.constants; }
        public List<String> getListing() { return this.listing; }

        /** The byte at an address, or -1 if the program does not write it. */
        public int get(int address) { return this.memory[address & 0xFFFF]; }

        /** The bytes from start to end; gaps are 0. */
        public byte[] getBytes() {
            byte[] b = new byte[Math.max(0, this.end - this.start)];
            for (int i = 0; i < b.length; i++) {
                b[i] = (byte) Math.max(0, this.memory[this.start + i]);
            }
            return b;
        }

        /** A C64 .prg file: load address, then the bytes. */
        public byte[] toPrg() {
            byte[] b = getBytes();
            byte[] prg = new byte[b.length + 2];
            prg[0] = (byte) this.start;
            prg[1] = (byte) (this.start >> 8);
            System.arraycopy(b, 0, prg, 2, b.length);
            return prg;
        }

        /** MOS paper tape (KIM-1), 24 bytes per record, only the bytes written. */
        public String toPaperTape() {
            StringBuilder sb = new StringBuilder();
            int records = 0;
            int a = 0;
            while (a < 0x10000) {
                if (this.memory[a] < 0) {
                    a++;
                    continue;
                }
                int count = 0;
                while (count < 24 && a + count < 0x10000 && this.memory[a + count] >= 0) {
                    count++;
                }
                int sum = count + (a >> 8) + (a & 0xFF);
                sb.append(String.format(";%02X%04X", count, a));
                for (int i = 0; i < count; i++) {
                    sb.append(String.format("%02X", this.memory[a + i]));
                    sum += this.memory[a + i];
                }
                sb.append(String.format("%04X%n", sum & 0xFFFF));
                records++;
                a += count;
            }
            sb.append(String.format(";00%04X%04X%n", records, records));
            return sb.toString();
        }

        /**
         * Labels and names as symbols for the debugger: they win over the
         * system's names, labels win over = names at the same address.
         */
        public void addTo(M6502Symbols symbols) {
            Map<Integer, String> own = symbols.getNames();
            for (Map.Entry<String, Integer> e : this.constants.entrySet()) {
                if (!own.containsKey(e.getValue()) && e.getValue() >= 0 && e.getValue() < 0x10000) {
                    symbols.put(e.getValue(), e.getKey(), null);
                }
            }
            for (Map.Entry<String, Integer> e : this.labels.entrySet()) {
                symbols.put(e.getValue(), e.getKey(), null);
            }
        }

        /** Errors (and warnings) as text, one per line. */
        public String describeProblems() {
            StringBuilder sb = new StringBuilder();
            for (Message m : this.errors) {
                sb.append(m).append('\n');
            }
            for (Message m : this.warnings) {
                sb.append(m).append(" (warning)\n");
            }
            return sb.toString();
        }
    }

    /** Thrown inside the assembler for an error in the current line. */
    private static final class AsmError extends RuntimeException {
        private static final long serialVersionUID = 1L;

        AsmError(String message) {
            super(message, null, false, false);
        }
    }

    // ------------------------------------------------------------------
    // the opcode table, by mnemonic
    // ------------------------------------------------------------------

    private static final Map<String, Map<Mode, Integer>> OPCODES = new HashMap<>();
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("DCM", "DCP"), Map.entry("ISB", "ISC"), Map.entry("INS", "ISC"),
            Map.entry("ASR", "ALR"), Map.entry("AXS", "SBX"), Map.entry("LSE", "SRE"),
            Map.entry("XAA", "ANE"), Map.entry("LAR", "LAS"), Map.entry("SHS", "TAS"),
            Map.entry("XAS", "SHX"), Map.entry("SAY", "SHY"), Map.entry("AHX", "SHA"),
            Map.entry("AXA", "SHA"), Map.entry("KIL", "JAM"), Map.entry("HLT", "JAM"),
            Map.entry("AXR", "ARR"), Map.entry("OAL", "LXA"), Map.entry("AAX", "SAX"));

    static {
        for (int pass = 0; pass < 2; pass++) {
            for (int op = 0; op < 256; op++) {
                if (M6502Opcodes.isDocumented(op) == (pass == 0)) {
                    OPCODES.computeIfAbsent(M6502Opcodes.MNEMONIC[op], k -> new EnumMap<>(Mode.class))
                            .putIfAbsent(M6502Opcodes.MODE[op], op);
                }
            }
        }
    }

    /** True for a 6502 mnemonic (also the undocumented ones and their other names). */
    public static boolean isMnemonic(String word) {
        String w = word.toUpperCase(Locale.ROOT);
        return OPCODES.containsKey(w) || ALIASES.containsKey(w);
    }

    // ------------------------------------------------------------------
    // state
    // ------------------------------------------------------------------

    private final String file;
    private final List<String> lines;
    private final int[] memory = new int[0x10000];
    private final Map<String, Integer> symbols = new HashMap<>();
    private final Map<String, Integer> labels = new LinkedHashMap<>();
    private final Map<String, Integer> constants = new LinkedHashMap<>();
    private final List<Message> errors = new ArrayList<>();
    private final List<Message> warnings = new ArrayList<>();
    private final List<String> listing = new ArrayList<>();
    /** Per line: the instruction size chosen in pass 1 (2 = zero page form, 3 = absolute). */
    private final Map<Integer, Integer> sizes = new HashMap<>();
    /** Anonymous labels: "-" or "+" ... with their addresses, in source order (line, name, address). */
    private final List<int[]> anonymous = new ArrayList<>();
    private final List<String> anonymousNames = new ArrayList<>();
    private int pass;
    private int pc;
    private boolean pcSet;
    private int lineIndex;
    private String scope = "";
    private boolean unknown;            // the last expression used an undefined name
    private int basicEntry = -1;
    private int written;                // bytes written by the current line (listing)

    private M6502Asm(String source, String file) {
        this.file = file;
        this.lines = source.lines().toList();
    }

    public static Result assemble(String source, String fileName) {
        return assemble(source, fileName, null);
    }

    /**
     * Assembles with names known in advance, e.g. the KERNAL routines from
     * c64.sym ({@code JSR CHROUT}); names in the source win.
     */
    public static Result assemble(String source, String fileName, M6502Symbols predefined) {
        M6502Asm a = new M6502Asm(source, fileName);
        a.predefined = predefined;
        a.run();
        return new Result(a);
    }

    public static Result assemble(Path file) throws IOException {
        return assemble(file, null);
    }

    public static Result assemble(Path file, M6502Symbols predefined) throws IOException {
        return assemble(Files.readString(file, StandardCharsets.UTF_8), file.getFileName().toString(), predefined);
    }

    private M6502Symbols predefined;

    /**
     * Assembles one instruction at an address (for the debugger).
     *
     * @param names looks up a name, -1 if unknown (may be null)
     * @return the bytes
     * @throws IllegalArgumentException with the reason
     */
    public static byte[] assembleInstruction(String text, int address, IntUnaryOperatorByName names) {
        M6502Asm a = new M6502Asm("", "line");
        a.pass = 2;
        a.pc = address & 0xFFFF;
        a.pcSet = true;
        a.external = names;
        java.util.Arrays.fill(a.memory, -1);
        String t = stripComment(text).strip();
        int sp = firstBlank(t);
        String mnemonic = sp < 0 ? t : t.substring(0, sp);
        String operand = sp < 0 ? "" : t.substring(sp).strip();
        try {
            if (!isMnemonic(mnemonic)) {
                throw new AsmError("unknown instruction: " + mnemonic);
            }
            a.instruction(mnemonic, operand);
        } catch (AsmError ex) {
            throw new IllegalArgumentException(ex.getMessage());
        }
        byte[] b = new byte[a.written];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) a.memory[(address + i) & 0xFFFF];
        }
        return b;
    }

    /** Looks up names that the assembler does not know itself. */
    @FunctionalInterface
    public interface IntUnaryOperatorByName {
        /** The value of a name, or -1. */
        int valueOf(String name);
    }

    private IntUnaryOperatorByName external;

    // ------------------------------------------------------------------
    // passes
    // ------------------------------------------------------------------

    private void run() {
        for (this.pass = 1; this.pass <= 2; this.pass++) {
            java.util.Arrays.fill(this.memory, -1);
            this.pc = 0;
            this.pcSet = false;
            this.scope = "";
            this.basicEntry = -1;
            for (this.lineIndex = 0; this.lineIndex < this.lines.size(); this.lineIndex++) {
                String line = this.lines.get(this.lineIndex);
                int before = this.pc;
                this.written = 0;
                boolean end = false;
                try {
                    end = statement(line);
                } catch (AsmError ex) {
                    if (this.pass == 2) {
                        this.errors.add(new Message(this.file, this.lineIndex + 1, ex.getMessage()));
                        // keep the addresses of pass 1, so one error does not move all labels after it
                        Integer after = this.endPc.get(this.lineIndex);
                        if (after != null) {
                            this.pc = after;
                        }
                    }
                }
                if (this.pass == 1) {
                    this.endPc.put(this.lineIndex, this.pc);
                }
                if (this.pass == 2) {
                    list(before, line);
                }
                if (end) {
                    break;
                }
            }
        }
    }

    private void list(int address, String line) {
        StringBuilder bytes = new StringBuilder();
        int shown = Math.min(this.written, 3);
        for (int i = 0; i < shown; i++) {
            bytes.append(String.format("%02X ", this.memory[(address + i) & 0xFFFF]));
        }
        if (this.written > 3) {
            bytes.append("..");
        }
        String a = this.written > 0 ? String.format("%04X  ", address) : "      ";
        this.listing.add(String.format("%5d  %s%-11s %s", this.lineIndex + 1, a, bytes, line));
    }

    // ------------------------------------------------------------------
    // statements
    // ------------------------------------------------------------------

    private static final Map<String, String> DIRECTIVES = new HashMap<>();

    static {
        String[][] names = {
            {"ORG", "ORG"},
            {"BYTE", "BYTE"}, {"BYT", "BYTE"}, {"DB", "BYTE"}, {"DFB", "BYTE"}, {"BY", "BYTE"}, {"DC.B", "BYTE"},
            {"WORD", "WORD"}, {"WOR", "WORD"}, {"DW", "WORD"}, {"WO", "WORD"}, {"ADDR", "WORD"}, {"DC.W", "WORD"},
            {"TEXT", "TEXT"}, {"PET", "TEXT"}, {"PETSCII", "TEXT"},
            {"ASCII", "ASCII"}, {"ASC", "ASCII"}, {"RAW", "ASCII"},
            {"SCREEN", "SCREEN"}, {"SCR", "SCREEN"},
            {"FILL", "FILL"}, {"DS", "FILL"}, {"RES", "FILL"}, {"DSB", "FILL"},
            {"ALIGN", "ALIGN"}, {"BASIC", "BASIC"}, {"END", "END"}, {"EQU", "EQU"},
        };
        for (String[] n : names) {
            DIRECTIVES.put(n[0], n[1]);
        }
    }

    /** The directive for a word (with or without '.' or '!'), or null. */
    private static String directive(String word) {
        String w = word.toUpperCase(Locale.ROOT);
        if (w.startsWith(".") || w.startsWith("!")) {
            w = w.substring(1);
        } else if (w.equals("BY") || w.equals("WO")) {
            return null;                        // only with a dot
        }
        return DIRECTIVES.get(w);
    }

    /** One line; returns true for END. */
    private boolean statement(String raw) {
        String line = stripComment(raw);
        if (line.isBlank()) {
            return false;
        }
        String rest = line;
        // label in column 1, or any word followed by ':'
        boolean column1 = !Character.isWhitespace(rest.charAt(0));
        String first = firstWord(rest.strip());
        String trimmed = rest.strip();
        // "* = expr"
        if (trimmed.startsWith("*")) {
            String after = trimmed.substring(1).strip();
            if (after.startsWith("=")) {
                org(after.substring(1));
                return false;
            }
        }
        // NAME = expr / NAME EQU expr
        String afterFirst = trimmed.substring(first.length()).strip();
        if (!first.isEmpty() && isName(stripColon(first))) {
            if (afterFirst.startsWith("=") && !afterFirst.startsWith("==")) {
                define(stripColon(first), afterFirst.substring(1));
                return false;
            }
            String second = firstWord(afterFirst);
            if ("EQU".equals(directive(second)) || second.equalsIgnoreCase(".set")) {
                define(stripColon(first), afterFirst.substring(second.length()));
                return false;
            }
        }
        // label
        if (!first.isEmpty()) {
            boolean colon = first.endsWith(":");
            String name = stripColon(first);
            boolean anon = name.matches("-+|\\++");
            String next = firstWord(afterFirst);
            boolean statementFollows = isMnemonic(next) || directive(next) != null;
            if (colon || anon && column1
                    || column1 && !isMnemonic(name) && isName(name)
                        && (directive(name) == null || statementFollows || afterFirst.isEmpty()
                            && !"END".equals(directive(name)))) {
                label(name);
                trimmed = afterFirst;
                first = firstWord(trimmed);
                afterFirst = trimmed.substring(first.length()).strip();
            }
        }
        if (trimmed.isEmpty()) {
            return false;
        }
        String dir = directive(first);
        if (dir != null) {
            return directive(dir, afterFirst);
        }
        if (isMnemonic(first)) {
            instruction(first, afterFirst);
            return false;
        }
        throw new AsmError("unknown instruction or directive: " + first);
    }

    private static String stripColon(String w) {
        return w.endsWith(":") ? w.substring(0, w.length() - 1) : w;
    }

    private static boolean isName(String w) {
        return w.matches("[@_A-Za-z][A-Za-z0-9_.@]*");
    }

    private static String firstWord(String s) {
        int i = firstBlank(s);
        return i < 0 ? s : s.substring(0, i);
    }

    private static int firstBlank(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    /** Removes a ';' comment, not inside quotes. */
    private static String stripComment(String s) {
        boolean dq = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') {
                dq = !dq;
            } else if (!dq && c == '\'' && i + 2 < s.length() && s.charAt(i + 2) == '\'') {
                i += 2;                         // 'x', also ';'
            } else if (!dq && c == ';') {
                return s.substring(0, i);
            }
        }
        return s;
    }

    private String fullName(String name) {
        if (name.startsWith("@")) {
            return this.scope + name;
        }
        return name;
    }

    private void label(String name) {
        requirePc();
        if (name.matches("-+|\\++")) {
            if (this.pass == 1) {
                this.anonymous.add(new int[] {this.lineIndex, this.pc});
                this.anonymousNames.add(name);
            }
            return;
        }
        if (!name.startsWith("@")) {
            this.scope = name;
        }
        String full = fullName(name);
        if (this.pass == 1) {
            if (this.symbols.containsKey(full.toUpperCase(Locale.ROOT))) {
                this.errors.add(new Message(this.file, this.lineIndex + 1, "label defined twice: " + name));
            }
            this.symbols.put(full.toUpperCase(Locale.ROOT), this.pc);
            this.labels.put(full, this.pc);
        } else if (!Integer.valueOf(this.pc).equals(this.symbols.get(full.toUpperCase(Locale.ROOT)))) {
            this.symbols.put(full.toUpperCase(Locale.ROOT), this.pc);
            this.labels.put(full, this.pc);
            throw new AsmError("internal: label " + name + " moved between the passes");
        }
    }

    private void define(String name, String expression) {
        String full = fullName(name);
        int v = eval(expression);
        if (this.unknown) {
            if (this.pass == 2) {
                throw new AsmError("undefined name in " + expression.strip());
            }
            return;
        }
        Integer old = this.symbols.get(full.toUpperCase(Locale.ROOT));
        if (this.pass == 1 && old != null && old != v) {
            this.errors.add(new Message(this.file, this.lineIndex + 1, "name defined twice: " + name));
        }
        this.symbols.put(full.toUpperCase(Locale.ROOT), v);
        this.constants.put(full, v);
    }

    /** The address after each line in pass 1. */
    private final Map<Integer, Integer> endPc = new HashMap<>();

    /** Lines whose size depended on a name defined later (pass 1). */
    private final java.util.Set<Integer> forward = new java.util.HashSet<>();

    /** In pass 1 remembers an unknown value; in pass 2 such a line is an error (it would move labels). */
    private void mustBeKnown(String what) {
        if (this.pass == 1 && this.unknown) {
            this.forward.add(this.lineIndex);
        }
        if (this.forward.contains(this.lineIndex) || this.unknown) {
            throw new AsmError(what + " must be defined before this line");
        }
    }

    private void org(String expression) {
        int v = eval(expression);
        if (this.unknown || this.forward.contains(this.lineIndex)) {
            mustBeKnown("the address");
        }
        if (v < 0 || v > 0xFFFF) {
            throw new AsmError("address out of range: " + v);
        }
        this.pc = v;
        this.pcSet = true;
    }

    private void requirePc() {
        if (!this.pcSet) {
            throw new AsmError("no start address: begin with  * = $C000  (or .org)");
        }
    }

    private boolean directive(String dir, String args) {
        switch (dir) {
            case "ORG":
                org(args);
                return false;
            case "END":
                return true;
            case "EQU":
                throw new AsmError("EQU needs a name in front");
            case "BYTE":
            case "TEXT":
            case "ASCII":
            case "SCREEN":
                data(dir, args);
                return false;
            case "WORD":
                for (String part : splitArgs(args)) {
                    int v = eval(part);
                    check(v, -0x8000, 0xFFFF, part);
                    emit(v & 0xFF);
                    emit((v >> 8) & 0xFF);
                }
                return false;
            case "FILL": {
                List<String> parts = splitArgs(args);
                int count = eval(parts.get(0));
                mustBeKnown("the count " + parts.get(0).strip());
                if (count < 0 || count > 0x10000) {
                    throw new AsmError("bad count: " + count);
                }
                int value = parts.size() > 1 ? eval(parts.get(1)) : 0;
                check(value, -128, 255, args);
                for (int i = 0; i < count; i++) {
                    emit(value & 0xFF);
                }
                return false;
            }
            case "ALIGN": {
                List<String> parts = splitArgs(args);
                int n = eval(parts.get(0));
                mustBeKnown("the alignment");
                if (n <= 0) {
                    throw new AsmError("bad alignment: " + args.strip());
                }
                int value = parts.size() > 1 ? eval(parts.get(1)) : 0;
                requirePc();
                while (this.pc % n != 0) {
                    emit(value & 0xFF);
                }
                return false;
            }
            case "BASIC":
                basic(args);
                return false;
            default:
                throw new AsmError("unknown directive " + dir);
        }
    }

    /** "10 SYS nnnn": the line link, line number, SYS token, digits, end of line, end of program. */
    private void basic(String args) {
        requirePc();
        int lineNo = args.isBlank() ? 10 : eval(args);
        check(lineNo, 0, 63999, args);
        int digits = 1;
        int target;
        while (true) {
            target = this.pc + 2 + 2 + 1 + digits + 1 + 2;
            if (String.valueOf(target).length() == digits) {
                break;
            }
            digits++;
        }
        int link = this.pc + 2 + 2 + 1 + digits + 1;
        emit(link & 0xFF);
        emit(link >> 8);
        emit(lineNo & 0xFF);
        emit(lineNo >> 8);
        emit(0x9E);                     // SYS
        for (char c : String.valueOf(target).toCharArray()) {
            emit(c);
        }
        emit(0);
        emit(0);
        emit(0);
        this.basicEntry = target;
    }

    private void data(String kind, String args) {
        for (String part : splitArgs(args)) {
            String p = part.strip();
            if (p.length() >= 2 && p.startsWith("\"") && p.endsWith("\"")) {
                for (char c : p.substring(1, p.length() - 1).toCharArray()) {
                    emit(convert(kind, c));
                }
            } else {
                int v = eval(p);
                check(v, -128, 255, p);
                emit(v & 0xFF);
            }
        }
    }

    /** A character of a string: as written, PETSCII or C64 screen code. */
    private static int convert(String kind, char c) {
        if (c > 0xFF && c != '£' && c != '←' && c != '↑' && c != 'π') {
            throw new AsmError("character not available: " + c);
        }
        switch (kind) {
            case "TEXT":            // PETSCII, letters shown as capitals in the normal C64 character set
                if (c >= 'a' && c <= 'z') {
                    return c - 0x20;
                }
                return switch (c) {
                    case '£' -> 0x5C;
                    case '↑' -> 0x5E;
                    case '←' -> 0x5F;
                    case 'π' -> 0xFF;
                    default -> c;
                };
            case "SCREEN":
                if (c >= 'a' && c <= 'z') {
                    return c - 0x60;
                }
                if (c >= '@' && c <= '_') {
                    return c - 0x40;
                }
                return switch (c) {
                    case '£' -> 0x1C;
                    case '↑' -> 0x1E;
                    case '←' -> 0x1F;
                    case 'π' -> 0x5E;
                    default -> c;
                };
            default:
                return c & 0xFF;
        }
    }

    private void check(int v, int min, int max, String what) {
        if (!this.unknown && (v < min || v > max)) {
            throw new AsmError("value out of range: " + what.strip() + " = " + v);
        }
    }

    private void emit(int b) {
        requirePc();
        if (this.pc > 0xFFFF) {
            throw new AsmError("the program runs past $FFFF");
        }
        if (this.pass == 2) {
            if (this.memory[this.pc] >= 0) {
                throw new AsmError(String.format("address $%04X is written twice", this.pc));
            }
            this.memory[this.pc] = b & 0xFF;
        }
        this.written++;
        this.pc++;                      // may become 10000: the last byte was at FFFF
    }

    // ------------------------------------------------------------------
    // instructions
    // ------------------------------------------------------------------

    private void instruction(String word, String operand) {
        requirePc();
        String m = word.toUpperCase(Locale.ROOT);
        m = ALIASES.getOrDefault(m, m);
        Map<Mode, Integer> modes = OPCODES.get(m);
        String op = operand.strip();
        int address = this.pc;

        // implied and accumulator
        if (op.isEmpty() || op.equalsIgnoreCase("A") && modes.containsKey(Mode.ACC)) {
            Mode mode = modes.containsKey(Mode.IMP) ? Mode.IMP : Mode.ACC;
            if (!modes.containsKey(mode)) {
                throw new AsmError(m + " needs an operand");
            }
            emit(modes.get(mode));
            return;
        }
        if (op.startsWith("#")) {
            need(modes, Mode.IMM, m, "#immediate");
            int v = eval(op.substring(1));
            check(v, -128, 255, op);
            emit(modes.get(Mode.IMM));
            emit(v & 0xFF);
            return;
        }
        if (modes.containsKey(Mode.REL)) {
            int target = anonymousOrEval(op);
            int offset = target - (address + 2);
            if (!this.unknown && this.pass == 2 && (offset < -128 || offset > 127)) {
                throw new AsmError(String.format("branch too far (%d bytes); use the opposite branch and JMP",
                        offset));
            }
            emit(modes.get(Mode.REL));
            emit(offset & 0xFF);
            return;
        }
        if (op.startsWith("(")) {
            int close = matchingParen(op, 0);
            if (close == op.length() - 1) {
                String inner = op.substring(1, close).strip();
                List<String> parts = splitArgs(inner);
                if (parts.size() == 2 && parts.get(1).strip().equalsIgnoreCase("X")) {
                    need(modes, Mode.IZX, m, "(zp,X)");
                    zeroPage(modes.get(Mode.IZX), parts.get(0));
                    return;
                }
                if (modes.containsKey(Mode.IND)) {
                    int v = anonymousOrEval(inner);
                    check(v, 0, 0xFFFF, inner);
                    if (!this.unknown && (v & 0xFF) == 0xFF) {
                        warn(String.format("JMP ($%04X) reads the high byte from $%04X (6502 page bug)",
                                v, v & 0xFF00));
                    }
                    emit(modes.get(Mode.IND));
                    emit(v & 0xFF);
                    emit((v >> 8) & 0xFF);
                    return;
                }
                throw new AsmError(m + " (...) does not exist on the 6502; use (zp),Y or (zp,X)");
            }
            if (close > 0) {
                String after = op.substring(close + 1).strip();
                if (after.matches(",\\s*[Yy]")) {
                    need(modes, Mode.IZY, m, "(zp),Y");
                    zeroPage(modes.get(Mode.IZY), op.substring(1, close));
                    return;
                }
            }
        }
        // plain or indexed
        List<String> parts = splitArgs(op);
        Mode zp;
        Mode abs;
        String expr;
        if (parts.size() == 1) {
            zp = Mode.ZP;
            abs = Mode.ABS;
            expr = op;
        } else if (parts.size() == 2 && parts.get(1).strip().equalsIgnoreCase("X")) {
            zp = Mode.ZPX;
            abs = Mode.ABX;
            expr = parts.get(0);
        } else if (parts.size() == 2 && parts.get(1).strip().equalsIgnoreCase("Y")) {
            zp = Mode.ZPY;
            abs = Mode.ABY;
            expr = parts.get(0);
        } else {
            throw new AsmError("cannot read the operand: " + op);
        }
        int v = anonymousOrEval(expr);
        check(v, 0, 0xFFFF, expr);
        Integer size = this.sizes.get(this.lineIndex);
        if (this.pass == 1 || size == null) {
            boolean fitsZp = !this.unknown && v >= 0 && v < 0x100;
            size = modes.containsKey(zp) && (fitsZp || !modes.containsKey(abs)) ? 2 : 3;
            this.sizes.put(this.lineIndex, size);
        }
        if (size == 2) {
            if (!modes.containsKey(zp)) {
                throw new AsmError(m + " has no " + zp + " addressing");
            }
            if (!this.unknown && (v < 0 || v > 0xFF)) {
                throw new AsmError(m + " " + zp + " needs a zero page address, not " + String.format("$%04X", v));
            }
            emit(modes.get(zp));
            emit(v & 0xFF);
        } else {
            if (!modes.containsKey(abs)) {
                throw new AsmError(m + " cannot use this addressing (" + op + ")");
            }
            emit(modes.get(abs));
            emit(v & 0xFF);
            emit((v >> 8) & 0xFF);
        }
    }

    private void zeroPage(int opcode, String expr) {
        int v = eval(expr);
        if (!this.unknown && (v < 0 || v > 0xFF)) {
            throw new AsmError("the pointer must be in the zero page: " + expr.strip());
        }
        emit(opcode);
        emit(v & 0xFF);
    }

    private static void need(Map<Mode, Integer> modes, Mode mode, String m, String text) {
        if (!modes.containsKey(mode)) {
            throw new AsmError(m + " has no " + text + " addressing");
        }
    }

    private void warn(String text) {
        if (this.pass == 2) {
            this.warnings.add(new Message(this.file, this.lineIndex + 1, text));
        }
    }

    // ------------------------------------------------------------------
    // anonymous labels
    // ------------------------------------------------------------------

    private int anonymousOrEval(String expr) {
        String e = expr.strip();
        if (e.matches("-+|\\++")) {
            this.unknown = false;
            if (this.external != null) {
                throw new AsmError("anonymous labels only in a program");
            }
            if (e.startsWith("-")) {
                for (int i = this.anonymous.size() - 1; i >= 0; i--) {
                    if (this.anonymous.get(i)[0] <= this.lineIndex && this.anonymousNames.get(i).equals(e)) {
                        return this.anonymous.get(i)[1];
                    }
                }
            } else {
                for (int i = 0; i < this.anonymous.size(); i++) {
                    if (this.anonymous.get(i)[0] > this.lineIndex && this.anonymousNames.get(i).equals(e)) {
                        return this.anonymous.get(i)[1];
                    }
                }
            }
            if (this.pass == 1) {
                this.unknown = true;
                return 0;
            }
            throw new AsmError("no anonymous label " + e + (e.startsWith("-") ? " before" : " after") + " this line");
        }
        return eval(expr);
    }

    // ------------------------------------------------------------------
    // expressions
    // ------------------------------------------------------------------

    /** Splits at commas outside quotes and parentheses. */
    private static List<String> splitArgs(String s) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        boolean dq = false;
        int from = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') {
                dq = !dq;
            } else if (dq) {
                continue;
            } else if (c == '\'' && i + 2 < s.length() && s.charAt(i + 2) == '\'') {
                i += 2;
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (c == ',' && depth == 0) {
                out.add(s.substring(from, i));
                from = i + 1;
            }
        }
        out.add(s.substring(from));
        if (out.size() == 1 && out.get(0).isBlank()) {
            throw new AsmError("missing operand");
        }
        return out;
    }

    private static int matchingParen(String s, int open) {
        int depth = 0;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\'' && i + 2 < s.length() && s.charAt(i + 2) == '\'') {
                i += 2;
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    private String text;
    private int pos;

    private int eval(String expression) {
        this.text = expression.strip();
        this.pos = 0;
        this.unknown = false;
        if (this.text.isEmpty()) {
            throw new AsmError("missing value");
        }
        int v = or();
        skip();
        if (this.pos < this.text.length()) {
            throw new AsmError("cannot read " + this.text.substring(this.pos) + " in " + this.text);
        }
        return v;
    }

    private void skip() {
        while (this.pos < this.text.length() && Character.isWhitespace(this.text.charAt(this.pos))) {
            this.pos++;
        }
    }

    private boolean take(String op) {
        skip();
        if (this.text.startsWith(op, this.pos)) {
            this.pos += op.length();
            return true;
        }
        return false;
    }

    private boolean peek(String op) {
        skip();
        return this.text.startsWith(op, this.pos);
    }

    private int or() {
        int v = xor();
        while (peek("|") && !peek("||")) {
            take("|");
            v |= xor();
        }
        return v;
    }

    private int xor() {
        int v = and();
        while (take("^")) {
            v ^= and();
        }
        return v;
    }

    private int and() {
        int v = shift();
        while (peek("&") && !peek("&&")) {
            take("&");
            v &= shift();
        }
        return v;
    }

    private int shift() {
        int v = sum();
        while (true) {
            if (take("<<")) {
                v <<= sum();
            } else if (take(">>")) {
                v >>= sum();
            } else {
                return v;
            }
        }
    }

    private int sum() {
        int v = product();
        while (true) {
            if (take("+")) {
                v += product();
            } else if (peek("-")) {
                take("-");
                v -= product();
            } else {
                return v;
            }
        }
    }

    private int product() {
        int v = unary();
        while (true) {
            if (take("*")) {
                v *= unary();
            } else if (take("/")) {
                int d = unary();
                if (d == 0) {
                    if (this.unknown) {
                        v = 0;
                        continue;
                    }
                    throw new AsmError("division by zero");
                }
                v /= d;
            } else if (take("%")) {             // after a value: modulo (binary numbers start a value)
                int d = unary();
                v = d == 0 ? 0 : v % d;
            } else {
                return v;
            }
        }
    }

    private int unary() {
        skip();
        if (take("-")) {
            return -unary();
        }
        if (take("+")) {
            return unary();
        }
        if (take("~")) {
            return ~unary() & 0xFFFF;
        }
        if (take("<")) {
            return unary() & 0xFF;
        }
        if (take(">")) {
            return (unary() >> 8) & 0xFF;
        }
        return primary();
    }

    private int primary() {
        skip();
        if (this.pos >= this.text.length()) {
            throw new AsmError("missing value at the end of " + this.text);
        }
        char c = this.text.charAt(this.pos);
        if (c == '(') {
            this.pos++;
            int v = or();
            if (!take(")")) {
                throw new AsmError("missing ) in " + this.text);
            }
            return v;
        }
        if (c == '*') {
            this.pos++;
            requirePc();
            return this.pc;
        }
        if (c == '\'') {
            if (this.pos + 2 < this.text.length() && this.text.charAt(this.pos + 2) == '\'') {
                int v = this.text.charAt(this.pos + 1);
                this.pos += 3;
                return v;
            }
            throw new AsmError("bad character constant in " + this.text);
        }
        if (c == '"' && this.pos + 2 < this.text.length() && this.text.charAt(this.pos + 2) == '"') {
            int v = this.text.charAt(this.pos + 1);
            this.pos += 3;
            return v;
        }
        if (c == '$') {
            return number(1, 16);
        }
        if (c == '%') {
            return number(1, 2);
        }
        if (c == '0' && this.pos + 1 < this.text.length()
                && (this.text.charAt(this.pos + 1) == 'x' || this.text.charAt(this.pos + 1) == 'X')) {
            return number(2, 16);
        }
        if (c == '0' && this.pos + 1 < this.text.length()
                && (this.text.charAt(this.pos + 1) == 'b' || this.text.charAt(this.pos + 1) == 'B')
                && this.pos + 2 < this.text.length() && "01".indexOf(this.text.charAt(this.pos + 2)) >= 0) {
            return number(2, 2);
        }
        if (Character.isDigit(c)) {
            return number(0, 10);
        }
        if (c == '_' || c == '@' || Character.isLetter(c)) {
            int from = this.pos;
            while (this.pos < this.text.length()) {
                char d = this.text.charAt(this.pos);
                if (d == '_' || d == '@' || d == '.' || Character.isLetterOrDigit(d)) {
                    this.pos++;
                } else {
                    break;
                }
            }
            return lookup(this.text.substring(from, this.pos));
        }
        throw new AsmError("cannot read " + this.text.substring(this.pos));
    }

    private int number(int prefix, int radix) {
        this.pos += prefix;
        int from = this.pos;
        while (this.pos < this.text.length() && Character.digit(this.text.charAt(this.pos), radix) >= 0) {
            this.pos++;
        }
        if (this.pos == from) {
            throw new AsmError("bad number in " + this.text);
        }
        if (radix == 10 && this.pos < this.text.length() && Character.isLetter(this.text.charAt(this.pos))) {
            throw new AsmError("bad number in " + this.text + " (hex numbers start with $)");
        }
        long v = Long.parseLong(this.text.substring(from, this.pos), radix);
        if (v > 0xFFFFFF) {
            throw new AsmError("number too big: " + this.text.substring(from, this.pos));
        }
        return (int) v;
    }

    private int lookup(String name) {
        String full = fullName(name).toUpperCase(Locale.ROOT);
        Integer v = this.symbols.get(full);
        if (v != null) {
            return v;
        }
        if (this.predefined != null && !name.startsWith("@")) {
            int p = this.predefined.address(name);
            if (p >= 0) {
                return p;
            }
        }
        if (this.external != null) {
            int e = this.external.valueOf(name);
            if (e >= 0) {
                return e;
            }
            throw new AsmError("unknown name: " + name);
        }
        if (this.pass == 1) {
            this.unknown = true;
            return 0;
        }
        throw new AsmError("undefined name: " + name);
    }

    // ------------------------------------------------------------------
    // command line
    // ------------------------------------------------------------------

    /**
     * {@code M6502Asm source.asm [output] [-l listing]}: the output's extension
     * decides the format: .prg (C64, with load address), .ptp (KIM-1 paper
     * tape), .bin (bytes only) or .nes (NROM cartridge). Without output: source name with .prg.
     */
    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            System.err.println("usage: M6502Asm source.asm [out.prg|out.ptp|out.bin|out.nes] [-l listing.txt]"
                    + " [--c64|--kim1|--nes]");
            System.err.println("  --c64 / --kim1 / --nes: the KERNAL, monitor or PPU/APU names (CHROUT, SCAND, PPUCTRL ...)"
                    + " are known");
            System.err.println("  .nes: an NROM cartridge with CHR RAM (program at $8000 or $C000, vectors at $FFFA)");
            System.exit(2);
        }
        Path source = Path.of(args[0]);
        Path out = null;
        Path list = null;
        M6502Symbols names = null;
        for (int i = 1; i < args.length; i++) {
            if (args[i].equals("-l") && i + 1 < args.length) {
                list = Path.of(args[++i]);
            } else if (args[i].equals("--c64") || args[i].equals("--kim1") || args[i].equals("--nes")) {
                names = M6502Symbols.resource("/mos6502/" + args[i].substring(2) + ".sym");
            } else {
                out = Path.of(args[i]);
            }
        }
        if (out == null) {
            out = Path.of(source.toString().replaceFirst("\\.[^./\\\\]*$", "") + ".prg");
        }
        Result r = assemble(source, names);
        System.err.print(r.describeProblems());
        if (list != null) {
            Files.write(list, r.getListing(), StandardCharsets.UTF_8);
        }
        if (!r.isOk()) {
            System.err.println(r.getErrors().size() + " error(s)");
            System.exit(1);
        }
        String name = out.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".ptp") || name.endsWith(".pap")) {
            Files.writeString(out, r.toPaperTape(), StandardCharsets.US_ASCII);
        } else if (name.endsWith(".bin")) {
            Files.write(out, r.getBytes());
        } else if (name.endsWith(".nes")) {
            Files.write(out, org.jemu.micro.nes.Cartridge.fromProgram(r::get, r.getStart()));
        } else {
            Files.write(out, r.toPrg());
        }
        System.err.printf("%s: $%04X-$%04X, %d bytes%n", out, r.getStart(), r.getEnd() - 1,
                r.getEnd() - r.getStart());
    }
}
