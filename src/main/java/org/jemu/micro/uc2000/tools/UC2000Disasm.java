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
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Disassembles a UC-2000 image - the firmware ROM or an application - into
 * a source file for {@link UC2000Asm}, which assembles it back to exactly
 * the same bytes (this is checked).
 * <p>
 * Names and comments come from a symbol file ({@link UC2000Symbols}); for
 * the firmware JEmu's own {@code uc2000-firmware.sym} is used. The comments
 * belong into the symbol file, not into the generated source: the source
 * can then be generated again at any time. The firmware itself is Seiko's
 * work and is not part of JEmu, so the generated source must not be
 * distributed either - everybody generates it from his own ROM.
 * <p>
 * Command line:
 * <pre>
 * java -cp target/classes org.jemu.micro.uc2000.tools.UC2000Disasm [-s file.sym] [-o out.asm] [--if-present] image
 * </pre>
 */
public final class UC2000Disasm {

    /** Size of the firmware ROM in bytes. */
    public static final int ROM_SIZE = 0x1800;

    private static final int COMMENT_COLUMN = 40;

    /** The entries of an application's jump table at 0xC00 (see uc2000-firmware.sym). */
    private static final String[] APP_ENTRIES = {
        "start (MODE reached the application)", "every second (return with ret)", "SR12 bit 1",
        "SR12 bit 2", "SR12 bit 3", "MODE", "TRANSMIT", "SELECT", "SET", "SELECT with another key held",
        "SET with another key held", "SR0 bit 3 event", "serial event", "end of every event",
    };

    private UC2000Disasm() {
    }

    /** Result of a disassembly. */
    public static final class Result {
        private final String source;
        private final int instructions;
        private final int dataWords;
        private final int unreached;
        private final boolean identical;

        Result(String source, int instructions, int dataWords, int unreached, boolean identical) {
            this.source = source;
            this.instructions = instructions;
            this.dataWords = dataWords;
            this.unreached = unreached;
            this.identical = identical;
        }

        /** The generated source. */
        public String getSource() {
            return this.source;
        }

        /** Number of words written as instructions. */
        public int getInstructions() {
            return this.instructions;
        }

        /** Number of words written as {@code dw} (marked as data or not reproducible as instruction). */
        public int getDataWords() {
            return this.dataWords;
        }

        /** Number of words the code analysis did not reach from the known entry points. */
        public int getUnreached() {
            return this.unreached;
        }

        /** True if the source assembles to the same bytes as the image. */
        public boolean isIdentical() {
            return this.identical;
        }
    }

    /**
     * Disassembles an image.
     *
     * @param image (byte[]) the firmware ROM (6144 bytes, from address 0) or
     *              an application (at most 2048 bytes, from 0x1800)
     * @param symbols (UC2000Symbols) names and comments, may be null
     * @param title (String) name of the image for the header
     * @return the source and statistics
     */
    public static Result disassemble(byte[] image, UC2000Symbols symbols, String title) {
        if (symbols == null) {
            symbols = new UC2000Symbols();
        }
        boolean rom = image.length == ROM_SIZE;
        if (!rom && image.length > UC2000Asm.MAX_SIZE) {
            throw new IllegalArgumentException("neither the firmware (6144 bytes) nor an application (at most 2048 bytes): "
                    + image.length + " bytes");
        }
        int start = rom ? 0 : UC2000Asm.BASE / 2;
        int count = (image.length + 1) / 2;
        int[] words = new int[count];
        for (int i = 0; i < count; i++) {
            int hi = image[2 * i] & 0xFF;
            int lo = 2 * i + 1 < image.length ? image[2 * i + 1] & 0xFF : 0;
            words[i] = hi << 8 | lo;
        }
        boolean[] data = new boolean[count];
        for (int i = 0; i < count; i++) {
            data[i] = symbols.isData(start + i);
        }
        boolean[] reached = analyse(words, start, data, symbols);

        // labels: names from the symbols, else generated for jump and call targets
        Map<Integer, String> labels = new HashMap<>();
        for (int i = 0; i < count; i++) {
            if (data[i]) {
                continue;
            }
            int op = words[i];
            int pc = start + i;
            int target = target(op, pc);
            if (target >= start && target < start + count) {
                labels.putIfAbsent(target, String.format(isCall(op) ? "sub_%03X" : "l_%03X", target));
            }
        }
        for (Map.Entry<Integer, String> e : symbols.getNames().entrySet()) {
            if (e.getKey() >= start && e.getKey() < start + count) {
                labels.put(e.getKey(), e.getValue());
            }
        }

        // generate, assemble, and write the words that do not come back as data words
        boolean[] raw = Arrays.copyOf(data, count);
        String source = null;
        boolean identical = false;
        for (int attempt = 0; attempt < 4 && !identical; attempt++) {
            source = generate(words, start, rom, raw, data, reached, labels, symbols, title, image.length);
            UC2000Asm.Result r = UC2000Asm.assemble(source, title + ".asm", (n, f) -> null, null);
            byte[] back = r.getImage();
            identical = r.isOk() && Arrays.equals(back, image);
            if (!identical) {
                for (int i = 0; i < count; i++) {
                    int hi = 2 * i < back.length ? back[2 * i] & 0xFF : -1;
                    int lo = 2 * i + 1 < back.length ? back[2 * i + 1] & 0xFF : 0;
                    if (hi < 0 || (hi << 8 | lo) != words[i]) {
                        raw[i] = true;
                    }
                }
                for (UC2000Asm.Message m : r.getErrors()) {
                    int i = lineToWord(source, m.line, start);
                    if (i >= 0 && i < count) {
                        raw[i] = true;
                    }
                }
            }
        }
        int dataWords = 0;
        int unreached = 0;
        for (int i = 0; i < count; i++) {
            dataWords += raw[i] ? 1 : 0;
            unreached += reached[i] ? 0 : 1;
        }
        return new Result(source, count - dataWords, dataWords, unreached, identical);
    }

    /** Word index of the instruction in a source line (from the address in its comment). */
    private static int lineToWord(String source, int line, int start) {
        String[] lines = source.split("\n", -1);
        if (line < 1 || line > lines.length) {
            return -1;
        }
        String l = lines[line - 1];
        int semi = l.lastIndexOf("; ");
        if (semi < 0 || semi + 5 > l.length()) {
            return -1;
        }
        try {
            return Integer.parseInt(l.substring(semi + 2, semi + 5), 16) - start;
        }
        catch (NumberFormatException ex) {
            return -1;
        }
    }

    private static boolean isCall(int op) {
        int o = op >> 10;
        return o >= 40 && o <= 43;
    }

    private static boolean isJmp(int op) {
        int o = op >> 10;
        return o >= 48 && o <= 51;
    }

    private static boolean isPageJump(int op) {
        int o = op >> 10;
        return o >= 52 && o <= 55;
    }

    private static boolean isRelative(int op) {
        int o = op >> 10;
        return o == 45 || o >= 56;
    }

    /** Jump/call target of an instruction or -1. */
    private static int target(int op, int pc) {
        if (isCall(op) || isJmp(op)) {
            return op & 0xFFF;
        }
        if (isPageJump(op)) {
            return (op & 0x3FF) | (pc & 0xC00);
        }
        if (isRelative(op)) {
            return pc + (op & 0x1F) + 1;
        }
        return -1;
    }

    /**
     * Marks the words reachable from the entry points (reset or the
     * application's jump table, named addresses); the 16 words after an
     * ijmr count as its jump table.
     */
    private static boolean[] analyse(int[] words, int start, boolean[] data, UC2000Symbols symbols) {
        int count = words.length;
        boolean[] reached = new boolean[count];
        Deque<Integer> todo = new ArrayDeque<>();
        todo.push(start);
        if (start == UC2000Asm.BASE / 2) {
            // an application: the firmware jumps into its table of 14 entries
            for (int k = 1; k < 14; k++) {
                todo.push(start + k);
            }
        }
        for (Integer a : symbols.getNames().keySet()) {
            todo.push(a);
        }
        while (!todo.isEmpty()) {
            int pc = todo.pop();
            while (pc >= start && pc < start + count && !reached[pc - start] && !data[pc - start]) {
                reached[pc - start] = true;
                int op = words[pc - start];
                int o = op >> 10;
                int t = target(op, pc);
                if (isJmp(op)) {
                    pc = t;
                    continue;
                }
                if (o == 46) {                                   // ijmr R: jumps to PC + 1 + R (0..15)
                    for (int k = 1; k <= 16; k++) {
                        todo.push(pc + k);
                    }
                    break;
                }
                if (o == 44) {                                   // ret: end of the path
                    break;
                }
                if (t >= 0) {
                    todo.push(t);
                }
                pc++;
            }
        }
        return reached;
    }

    private static String generate(int[] words, int start, boolean rom, boolean[] raw, boolean[] data,
            boolean[] reached, Map<Integer, String> labels, UC2000Symbols symbols, String title, int size) {
        StringBuilder sb = new StringBuilder();
        sb.append("; ").append(title).append(" - disassembled by JEmu (org.jemu.micro.uc2000.tools.UC2000Disasm)\n");
        if (rom) {
            sb.append(";\n");
            sb.append("; The firmware of the Seiko UC-2000 is Seiko's copyrighted work. This file is\n");
            sb.append("; generated from your own copy of the ROM - do not distribute it. Names and\n");
            sb.append("; comments come from JEmu's uc2000-firmware.sym: improve them there and\n");
            sb.append("; generate this file again (it is overwritten).\n");
        }
        sb.append(";\n");
        sb.append("; Assemble with: java -cp target/classes org.jemu.micro.uc2000.tools.UC2000Asm -o out.bin <this file>\n");
        sb.append("; Addresses in the comments are word addresses (as in the debugger).\n");
        sb.append("; \"(?)\" marks code that the analysis did not reach from the known entry points:\n");
        sb.append("; data, or code that is only reached through ijmr.\n\n");
        // names of the predefined firmware constants would be replaced by the preprocessor
        Set<String> predefined = UC2000Asm.firmwareEntryPoints().keySet();
        boolean undef = false;
        for (String name : new TreeSet<>(labels.values())) {
            if (predefined.contains(name)) {
                sb.append("##undef ").append(name).append('\n');
                undef = true;
            }
        }
        if (undef) {
            sb.append('\n');
        }
        if (rom) {
            sb.append("        org 0x0000\n\n");
        }
        int count = words.length;
        for (int i = 0; i < count; i++) {
            int pc = start + i;
            List<String> block = symbols.getBlocks().get(pc);
            String label = labels.get(pc);
            if ((label != null && (symbols.getNames().containsKey(pc) || label.startsWith("sub_"))) || block != null) {
                sb.append('\n');
            }
            if (block != null) {
                for (String b : block) {
                    sb.append("; ").append(b).append('\n');
                }
            }
            if (label != null) {
                sb.append(label).append(":\n");
            }
            int op = words[i];
            String text;
            boolean halfWord = i == count - 1 && (size & 1) != 0;   // odd image: the last byte alone
            if (halfWord) {
                text = String.format("db 0x%02X", op >> 8);
            }
            else if (raw[i]) {
                text = String.format("dw 0x%04X", op);
            }
            else {
                text = instruction(op, pc, start, count, labels);
            }
            StringBuilder line = new StringBuilder("        ").append(text);
            while (line.length() < COMMENT_COLUMN) {
                line.append(' ');
            }
            line.append(String.format("; %03X  %04X", pc, op));
            if ((raw[i] || halfWord) && !data[i]) {
                line.append("  ").append(UC2000Disassembler.disassemble(op, pc));
            }
            if (!reached[i] && !data[i]) {
                line.append("  (?)");
            }
            String c = UC2000Disassembler.comment(op);
            if (!c.isEmpty() && !raw[i]) {
                line.append("  ").append(c);
            }
            String own = symbols.getComments().get(pc);
            if (own == null && !rom && i < APP_ENTRIES.length) {
                own = "entry: " + APP_ENTRIES[i];
            }
            if (own != null) {
                line.append("  ").append(own);
            }
            sb.append(line.toString().stripTrailing()).append('\n');
        }
        return sb.toString();
    }

    /** One instruction in UC2000Asm syntax, with labels for the targets. */
    private static String instruction(int op, int pc, int start, int count, Map<Integer, String> labels) {
        String text = UC2000Disassembler.disassemble(op, pc);
        int target = target(op, pc);
        if (target < 0) {
            return text;
        }
        String label = labels.get(target);
        boolean inside = target >= start && target < start + count;
        int comma = text.lastIndexOf(", ");
        int space = text.indexOf(' ');
        String head = isRelative(op) ? text.substring(0, comma + 2) : text.substring(0, space + 1);
        if (label != null && inside) {
            return head + label;
        }
        if (isRelative(op)) {
            return head + (op & 0x1F);                         // raw offset
        }
        return head + String.format("0x%03X", target);
    }

    // ------------------------------------------------------------------
    // Command line
    // ------------------------------------------------------------------

    /**
     * Command line: disassembles an image.
     *
     * @param args (String[]) the arguments
     * @param out (PrintStream) for the messages
     * @return 0 if ok
     */
    public static int run(String[] args, PrintStream out) {
        String symbolFile = null;
        String output = null;
        String input = null;
        boolean ifPresent = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "-s":
                case "-o":
                    if (i + 1 >= args.length) {
                        usage(out);
                        return 2;
                    }
                    if (args[i].equals("-s")) {
                        symbolFile = args[++i];
                    }
                    else {
                        output = args[++i];
                    }
                    break;
                case "--if-present":
                    ifPresent = true;
                    break;
                case "-h":
                case "--help":
                    usage(out);
                    return 0;
                default:
                    if (args[i].startsWith("-") || input != null) {
                        usage(out);
                        return 2;
                    }
                    input = args[i];
            }
        }
        if (input == null) {
            usage(out);
            return 2;
        }
        Path in = Path.of(input);
        if (!Files.exists(in) && ifPresent) {
            out.println(in + " not found - nothing to disassemble");
            return 0;
        }
        try {
            byte[] image = Files.readAllBytes(in);
            boolean rom = image.length == ROM_SIZE;
            UC2000Symbols symbols;
            if (symbolFile != null) {
                symbols = UC2000Symbols.parse(Files.readString(Path.of(symbolFile), StandardCharsets.UTF_8));
            }
            else {
                symbols = rom ? UC2000Symbols.firmware() : new UC2000Symbols();
            }
            for (String p : symbols.getProblems()) {
                out.println((symbolFile != null ? symbolFile : UC2000Symbols.FIRMWARE_RESOURCE) + ": " + p);
            }
            String name = in.getFileName().toString();
            Result r = disassemble(image, symbols, name);
            Path target = Path.of(output != null ? output : name.replaceFirst("\\.[^.]*$", "") + ".asm");
            if (target.getParent() != null) {
                Files.createDirectories(target.getParent());
            }
            Files.writeString(target, r.getSource(), StandardCharsets.UTF_8);
            out.println(String.format("%s -> %s: %d instructions, %d data words, %d words not reached (?)%s",
                    in, target, r.getInstructions(), r.getDataWords(), r.getUnreached(),
                    r.isIdentical() ? ", assembles to identical bytes" : " - DOES NOT assemble to identical bytes"));
            return r.isIdentical() ? 0 : 1;
        }
        catch (IOException | IllegalArgumentException ex) {
            out.println(in + ": " + ex.getMessage());
            return 1;
        }
    }

    private static void usage(PrintStream out) {
        out.println("Usage: UC2000Disasm [-s file.sym] [-o out.asm] [--if-present] image");
        out.println("  image         the firmware ROM (6144 bytes) or an application (.bin)");
        out.println("  -s file.sym   names and comments (default for the ROM: JEmu's uc2000-firmware.sym)");
        out.println("  -o out.asm    output (default: image name with .asm)");
        out.println("  --if-present  no error if the image does not exist (for the build)");
    }

    /**
     * Command line entry point.
     *
     * @param args (String[]) see {@link #run(String[], PrintStream)}
     */
    public static void main(String[] args) {
        int code = run(args, System.out);
        if (code != 0) {
            if (Boolean.getBoolean("uc2000asm.build")) {
                throw new IllegalStateException("UC-2000 disassembly failed, see the messages above");
            }
            System.exit(code);
        }
    }
}
