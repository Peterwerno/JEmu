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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

import org.jemu.micro.i4004.Intel4004Debugger;

/**
 * Disassembles a 4004 ROM image into a source for {@link I4004Asm} that
 * assembles to the same bytes: names and notes from a symbol file
 * ({@link I4004Symbols}), DATA ranges as DB, labels L_xxx for the other
 * jump targets.
 *
 * @author peter
 */
public final class I4004Disasm {

    private I4004Disasm() {
    }

    /** Which bytes start an instruction: linear from 0, the DATA ranges are skipped. */
    public static boolean[] instructionStarts(byte[] image, I4004Symbols symbols) {
        boolean[] start = new boolean[image.length];
        int a = 0;
        while (a < image.length) {
            if (symbols.isData(a)) {
                a++;
                continue;
            }
            start[a] = true;
            a += Intel4004Debugger.instructionLength(image[a] & 0xFF);
        }
        return start;
    }

    public static String disassemble(byte[] image, I4004Symbols symbols, String header) {
        boolean[] start = instructionStarts(image, symbols);
        Map<Integer, String> labels = new TreeMap<>(symbols.getNames());
        // labels for jump targets
        for (int a = 0; a < image.length; a++) {
            if (!start[a] || symbols.isData(a)) {
                continue;
            }
            int target = target(image, a);
            if (target >= 0 && target < image.length && (start[target] || symbols.isData(target))) {
                labels.putIfAbsent(target, String.format("L_%03X", target));
            }
        }

        StringBuilder sb = new StringBuilder();
        if (header != null) {
            header.lines().forEach(l -> sb.append("; ").append(l).append('\n'));
            sb.append('\n');
        }
        sb.append("        ORG 0\n");
        int a = 0;
        while (a < image.length) {
            String label = labels.get(a);
            String note = symbols.getNotes().get(a);
            if (label != null || (note != null && start[a])) {
                if (!sb.isEmpty() && sb.charAt(sb.length() - 1) == '\n' && label != null && symbols.getNames().containsKey(a)) {
                    sb.append('\n');
                }
                StringBuilder head = new StringBuilder(label == null ? "" : label + ":");
                if (note != null) {
                    pad(head, 24).append("; ").append(note);
                }
                sb.append(head).append('\n');
            }
            if (symbols.isData(a)) {
                StringBuilder line = new StringBuilder("        DB ");
                int n = 0;
                do {
                    line.append(n > 0 ? ", " : "").append(String.format("$%02X", image[a] & 0xFF));
                    a++;
                    n++;
                } while (a < image.length && symbols.isData(a) && n < 8 && !labels.containsKey(a));
                sb.append(line).append('\n');
                continue;
            }
            int op = image[a] & 0xFF;
            int len = Intel4004Debugger.instructionLength(op);
            int b2 = len == 2 && a + 1 < image.length ? image[a + 1] & 0xFF : 0;
            if (len == 2 && a + 1 >= image.length) {
                sb.append(String.format("        DB $%02X%n", op));
                break;
            }
            String text = Intel4004Debugger.disassemble(a, op, b2);
            int target = target(image, a);
            if (target >= 0 && labels.containsKey(target) && (start[target] || symbols.isData(target))) {
                text = text.replace(String.format("$%03X", target), labels.get(target));
            }
            StringBuilder line = new StringBuilder("        ").append(text);
            pad(line, 40).append(String.format("; %03X  %02X", a, op));
            if (len == 2) {
                line.append(String.format(" %02X", b2));
            }
            // a name inside the instruction (second byte) is kept as a comment
            if (len == 2 && labels.containsKey(a + 1) && !symbols.isData(a + 1)) {
                line.append("   (").append(labels.get(a + 1)).append(" = $").append(String.format("%03X", a + 1)).append(')');
            }
            sb.append(line).append('\n');
            a += len;
        }
        return sb.toString();
    }

    /** Jump target of JCN, ISZ, JUN, JMS at address a, or -1. */
    private static int target(byte[] image, int a) {
        int op = image[a] & 0xFF;
        if (a + 1 >= image.length) {
            return -1;
        }
        int b2 = image[a + 1] & 0xFF;
        switch (op >> 4) {
            case 0x1: case 0x7: return ((a + 2) & 0xF00) | b2;
            case 0x4: case 0x5: return (op & 0xF) << 8 | b2;
            default: return -1;
        }
    }

    private static StringBuilder pad(StringBuilder sb, int column) {
        int lineStart = sb.lastIndexOf("\n") + 1;
        do {
            sb.append(' ');
        } while (sb.length() - lineStart < column);
        return sb;
    }

    /**
     * {@code I4004Disasm [-s names.sym] [-o out.asm] image.bin}; without -s the
     * Busicom names are used for a 1280-byte image.
     */
    public static void main(String[] args) throws IOException {
        Path sym = null;
        Path out = null;
        Path in = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "-s" -> sym = Path.of(args[++i]);
                case "-o" -> out = Path.of(args[++i]);
                default -> in = Path.of(args[i]);
            }
        }
        if (in == null) {
            System.err.println("Usage: I4004Disasm [-s names.sym] [-o out.asm] image.bin");
            System.exit(2);
        }
        byte[] image = Files.readAllBytes(in);
        I4004Symbols symbols = sym != null ? I4004Symbols.read(sym)
                : image.length == 1280 ? I4004Symbols.busicom() : I4004Symbols.empty();
        String text = disassemble(image, symbols, in.getFileName() + " (" + image.length + " bytes), disassembled by JEmu");
        if (out == null) {
            System.out.print(text);
        }
        else {
            Files.writeString(out, text, StandardCharsets.UTF_8);
            System.out.println(in + " -> " + out);
        }
    }
}
