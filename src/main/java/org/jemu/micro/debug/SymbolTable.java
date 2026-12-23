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
package org.jemu.micro.debug;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Names and notes for addresses, for the disassemblers and debuggers of all
 * processors. A .sym file has one entry per line: {@code address name [; note]},
 * the address in hex; lines starting with '#' are comments. Addresses have up
 * to 24 bits.
 */
public final class SymbolTable {

    private final Map<Integer, String> names = new TreeMap<>();
    private final Map<Integer, String> notes = new HashMap<>();
    private final Map<String, Integer> addresses = new HashMap<>();

    /** Names looked up when this table has none (null: none). */
    private final SymbolTable parent;

    public SymbolTable() {
        this(null);
    }

    private SymbolTable(SymbolTable parent) {
        this.parent = parent;
    }

    public static SymbolTable empty() {
        return new SymbolTable();
    }

    /**
     * A table in front of another: its own names win, the others still show
     * (e.g. the labels of an assembled program over the KERNAL names).
     */
    public static SymbolTable over(SymbolTable parent) {
        return new SymbolTable(parent);
    }

    /** Removes this table's own names (not the parent's). */
    public synchronized void clear() {
        names.clear();
        notes.clear();
        addresses.clear();
    }

    /** A symbol file from the class path (empty if missing). */
    public static SymbolTable resource(String path) {
        SymbolTable s = new SymbolTable();
        try (InputStream in = SymbolTable.class.getResourceAsStream(path)) {
            if (in != null) {
                s.read(in);
            }
        } catch (IOException ex) {
            // no names then
        }
        return s;
    }

    public void read(InputStream in) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = r.readLine()) != null) {
            line = line.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String note = null;
            int semi = line.indexOf(';');
            if (semi >= 0) {
                note = line.substring(semi + 1).strip();
                line = line.substring(0, semi).strip();
            }
            String[] parts = line.split("\\s+");
            if (parts.length < 2) {
                continue;
            }
            try {
                int address = Integer.parseInt(parts[0], 16) & 0xFFFFFF;
                put(address, parts[1], note);
            } catch (NumberFormatException ex) {
                // skip the line
            }
        }
    }

    public synchronized void put(int address, String name, String note) {
        names.put(address, name);
        addresses.put(name.toUpperCase(Locale.ROOT), address);
        if (note != null && !note.isEmpty()) {
            notes.put(address, note);
        }
    }

    public synchronized String name(int address) {
        String n = names.get(address & 0xFFFFFF);
        return n == null && parent != null ? parent.name(address) : n;
    }

    public synchronized String note(int address) {
        String n = notes.get(address & 0xFFFFFF);
        if (n == null && parent != null && !names.containsKey(address & 0xFFFFFF)) {
            return parent.note(address);
        }
        return n;
    }

    /** The address of a name (any case), or -1. */
    public synchronized int address(String name) {
        Integer a = addresses.get(name.toUpperCase(Locale.ROOT));
        if (a == null) {
            return parent == null ? -1 : parent.address(name);
        }
        return a;
    }

    /** This table's own names (without the parent's). */
    public synchronized Map<Integer, String> getNames() {
        return new java.util.TreeMap<>(names);
    }
}
