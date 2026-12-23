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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What an assembler produced: 64 KB image with the bytes written, labels,
 * errors and warnings with their lines, and the listing.
 */
/** The assembled program. */
public final class AsmResult {

    /** An error or warning with its line. */
    public record Message(String file, int line, String text) {
        @Override
        public String toString() {
            return file + ":" + line + ": " + text;
        }
    }

    final int[] memory = new int[0x10000];
    final boolean[] used = new boolean[0x10000];
    final List<Message> errors = new ArrayList<>();
    final List<Message> warnings = new ArrayList<>();
    final Map<String, Integer> labels = new LinkedHashMap<>();
    final List<String> listing = new ArrayList<>();
    final java.util.Set<String> constants = new java.util.HashSet<>();
    int start = -1;
    int end = -1;
    int entry = -1;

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

    /** Only the labels of code and data (without EQU/SET constants) - for debuggers. */
    public Map<String, Integer> getAddressLabels() {
        Map<String, Integer> out = new LinkedHashMap<>(labels);
        out.keySet().removeAll(constants);
        return out;
    }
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
