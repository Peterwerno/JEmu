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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Names, notes and data ranges of a 4004 program (e.g. the resource
 * busicom-141pf.sym). Format, one entry per line:
 * <pre>
 * ADDRESS[-END]  [DATA]  NAME  ; note
 * </pre>
 * DATA marks bytes that are not executed (tables, pseudo code); NAME "-"
 * gives a note only; ';' alone starts a comment line.
 *
 * @author peter
 */
public final class I4004Symbols {

    private final Map<Integer, String> names = new TreeMap<>();
    private final Map<String, Integer> addresses = new HashMap<>();
    private final Map<Integer, String> notes = new TreeMap<>();
    private final boolean[] data = new boolean[4096];

    private I4004Symbols() {
    }

    public static I4004Symbols empty() {
        return new I4004Symbols();
    }

    /** Labels (name to address) and data bytes, e.g. from {@link I4004Asm.Result#toSymbols()}. */
    public static I4004Symbols of(Map<String, Integer> labels, boolean[] data) {
        I4004Symbols s = new I4004Symbols();
        for (Map.Entry<String, Integer> e : labels.entrySet()) {
            int a = e.getValue();
            if (a < 0 || a >= 4096) {
                continue;
            }
            s.addresses.put(e.getKey().toUpperCase(Locale.ROOT), a);
            s.names.merge(a, e.getKey(), (x, y) -> x.length() <= y.length() ? x : y);
        }
        for (int a = 0; a < data.length && a < 4096; a++) {
            s.data[a] = data[a];
        }
        return s;
    }

    public static I4004Symbols parse(String text) throws IOException {
        return parse(new StringReader(text));
    }

    public static I4004Symbols read(Path file) throws IOException {
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return parse(r);
        }
    }

    /** The names of the Busicom 141-PF program (resource busicom-141pf.sym), or none. */
    public static I4004Symbols busicom() {
        try (InputStream in = I4004Symbols.class.getResourceAsStream("/busicom-141pf.sym")) {
            return in == null ? empty() : parse(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        catch (IOException ex) {
            return empty();
        }
    }

    private static I4004Symbols parse(Reader reader) throws IOException {
        I4004Symbols s = new I4004Symbols();
        BufferedReader r = new BufferedReader(reader);
        String line;
        int number = 0;
        while ((line = r.readLine()) != null) {
            number++;
            String note = null;
            int semi = line.indexOf(';');
            if (semi >= 0) {
                note = line.substring(semi + 1).trim();
                line = line.substring(0, semi);
            }
            String[] f = line.trim().split("\\s+");
            if (f[0].isEmpty()) {
                continue;
            }
            try {
                String[] range = f[0].split("-");
                int from = Integer.decode(range[0]);
                int to = range.length > 1 ? Integer.decode(range[1]) : from;
                int i = 1;
                if (i < f.length && f[i].equalsIgnoreCase("DATA")) {
                    for (int a = from; a <= to; a++) {
                        s.data[a & 0xFFF] = true;
                    }
                    i++;
                }
                if (i < f.length && !f[i].equals("-")) {
                    s.names.put(from, f[i]);
                    s.addresses.put(f[i].toUpperCase(Locale.ROOT), from);
                }
                if (note != null && !note.isEmpty()) {
                    s.notes.put(from, note);
                }
            }
            catch (NumberFormatException ex) {
                throw new IOException("symbol file line " + number + ": address expected");
            }
        }
        return s;
    }

    /** Address to name. */
    public Map<Integer, String> getNames() { return Collections.unmodifiableMap(this.names); }

    /** Name (upper case) to address. */
    public Integer getAddress(String name) { return this.addresses.get(name.toUpperCase(Locale.ROOT)); }

    /** Address to note. */
    public Map<Integer, String> getNotes() { return Collections.unmodifiableMap(this.notes); }

    public boolean isData(int address) { return this.data[address & 0xFFF]; }
}
