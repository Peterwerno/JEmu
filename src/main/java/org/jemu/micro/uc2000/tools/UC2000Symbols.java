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
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Names and comments for addresses of a UC-2000 program, read from a symbol
 * file. They contain no code of the program itself: the firmware's symbol
 * file ({@code /uc2000-firmware.sym}) is JEmu's own description of the
 * firmware and may be distributed, the firmware ROM may not.
 * <p>
 * Format (word addresses, hex as {@code 0x142}):
 * <pre>
 * # file comment (ignored)
 * 0x142  TIME_TICK        ; comment shown at the instruction
 *        ; block comment, shown above the address (any number of lines)
 * 0x190  -                ; only a comment, no name
 * 0x9C0..0x9CF  data  TEXTS  ; words that are data, not code
 * </pre>
 */
public final class UC2000Symbols {

    /** Resource with the symbols of the firmware. */
    public static final String FIRMWARE_RESOURCE = "/uc2000-firmware.sym";

    private final Map<Integer, String> names = new TreeMap<>();
    private final Map<Integer, String> comments = new TreeMap<>();
    private final Map<Integer, List<String>> blocks = new TreeMap<>();
    private final List<int[]> data = new ArrayList<>();
    private final List<String> problems = new ArrayList<>();

    /** Empty symbol table. */
    public UC2000Symbols() {
    }

    /**
     * Parses a symbol file.
     *
     * @param text (String) the content
     * @return the symbols; lines that could not be read are in {@link #getProblems()}
     */
    public static UC2000Symbols parse(String text) {
        UC2000Symbols s = new UC2000Symbols();
        Integer last = null;
        int number = 0;
        for (String raw : text.split("\r?\n", -1)) {
            number++;
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith(";")) {
                if (last == null || !Character.isWhitespace(raw.charAt(0))) {
                    s.problems.add("line " + number + ": a block comment must be indented and follow an address");
                    continue;
                }
                s.blocks.computeIfAbsent(last, k -> new ArrayList<>()).add(line.substring(1).strip());
                continue;
            }
            String comment = null;
            int semi = line.indexOf(';');
            if (semi >= 0) {
                comment = line.substring(semi + 1).strip();
                line = line.substring(0, semi).strip();
            }
            String[] parts = line.split("\\s+");
            try {
                int from;
                int to;
                int dots = parts[0].indexOf("..");
                if (dots >= 0) {
                    from = Integer.decode(parts[0].substring(0, dots));
                    to = Integer.decode(parts[0].substring(dots + 2));
                }
                else {
                    from = Integer.decode(parts[0]);
                    to = from;
                }
                if (from < 0 || to > 0xFFF || to < from) {
                    throw new NumberFormatException();
                }
                int next = 1;
                if (next < parts.length && parts[next].equals("data")) {
                    s.data.add(new int[] {from, to});
                    next++;
                }
                else if (to != from) {
                    s.problems.add("line " + number + ": a range needs the word data");
                    continue;
                }
                if (next < parts.length && !parts[next].equals("-")) {
                    String name = parts[next];
                    if (!name.matches("[A-Za-z_][A-Za-z0-9_]*")) {
                        s.problems.add("line " + number + ": not a valid name: " + name);
                        continue;
                    }
                    s.names.put(from, name);
                }
                if (comment != null && !comment.isEmpty()) {
                    s.comments.put(from, comment);
                }
                last = from;
            }
            catch (NumberFormatException ex) {
                s.problems.add("line " + number + ": address 0x000..0xFFF expected: " + parts[0]);
            }
        }
        return s;
    }

    /**
     * The symbols of the firmware ({@link #FIRMWARE_RESOURCE}) plus the
     * entry points the assembler knows (OS_PRINT0 ...).
     *
     * @return the symbols (empty if the resource is missing)
     */
    public static UC2000Symbols firmware() {
        UC2000Symbols s;
        try (InputStream in = UC2000Symbols.class.getResourceAsStream(FIRMWARE_RESOURCE)) {
            s = in == null ? new UC2000Symbols() : parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        catch (IOException ex) {
            s = new UC2000Symbols();
        }
        for (Map.Entry<String, Integer> e : UC2000Asm.firmwareEntryPoints().entrySet()) {
            s.names.putIfAbsent(e.getValue(), e.getKey());
        }
        return s;
    }

    /** Names by word address. */
    public Map<Integer, String> getNames() {
        return Collections.unmodifiableMap(this.names);
    }

    /** Addresses by name. */
    public Map<String, Integer> getAddresses() {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (Map.Entry<Integer, String> e : this.names.entrySet()) {
            m.put(e.getValue(), e.getKey());
        }
        return m;
    }

    /** Short comments by word address. */
    public Map<Integer, String> getComments() {
        return Collections.unmodifiableMap(this.comments);
    }

    /** Block comments (shown above the address) by word address. */
    public Map<Integer, List<String>> getBlocks() {
        return Collections.unmodifiableMap(this.blocks);
    }

    /** True if the word at the address is marked as data. */
    public boolean isData(int address) {
        for (int[] r : this.data) {
            if (address >= r[0] && address <= r[1]) {
                return true;
            }
        }
        return false;
    }

    /** Lines that could not be read. */
    public List<String> getProblems() {
        return Collections.unmodifiableList(this.problems);
    }
}
