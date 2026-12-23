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
package org.jemu.micro.c64;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * A .t64 tape archive: not a recording of a tape, but a container with
 * programs (name, load address, data) - in fact a small directory.
 * <p>
 * Many .t64 files have a wrong end address in their directory (often C3C6,
 * written by an old converter); the real length then follows from where the
 * next file starts.
 */
public class T64 {

    /** A program in the archive; {@code rawName} is PETSCII without the padding. */
    public record Entry(String name, byte[] rawName, int start, byte[] data) {

        /** The program as a .prg file (load address first). */
        public byte[] toPrg() {
            byte[] prg = new byte[data.length + 2];
            prg[0] = (byte) start;
            prg[1] = (byte) (start >> 8);
            System.arraycopy(data, 0, prg, 2, data.length);
            return prg;
        }
    }

    private final String name;
    private final List<Entry> entries;

    private T64(String name, List<Entry> entries) {
        this.name = name;
        this.entries = entries;
    }

    /** True when the data starts like a .t64 file ("C64" in the signature). */
    public static boolean isT64(byte[] data) {
        return data.length >= 0x40 && data[0] == 'C' && data[1] == '6' && data[2] == '4';
    }

    /** Reads a .t64 archive. */
    public static T64 load(byte[] t64) {
        if (!isT64(t64)) {
            throw new IllegalArgumentException("not a .t64 tape archive (no \"C64\" signature)");
        }
        int maxEntries = Math.max(1, le16(t64, 0x22));
        String tapeName = petsciiToString(trim(Arrays.copyOfRange(t64, 0x28, 0x40)));
        record Raw(int offset, int start, int end, byte[] name) { }
        List<Raw> raws = new ArrayList<>();
        for (int i = 0; i < maxEntries; i++) {
            int e = 0x40 + 32 * i;
            if (e + 32 > t64.length) {
                break;
            }
            if (t64[e] == 0) {
                continue;                               // free slot
            }
            int offset = le16(t64, e + 8) | (le16(t64, e + 10) << 16);
            if (offset <= 0 || offset >= t64.length) {
                continue;
            }
            raws.add(new Raw(offset, le16(t64, e + 2), le16(t64, e + 4),
                    trim(Arrays.copyOfRange(t64, e + 16, e + 32))));
        }
        if (raws.isEmpty()) {
            throw new IllegalArgumentException("the tape archive contains no programs");
        }
        // the space up to the next file (by offset) bounds the length
        List<Raw> byOffset = new ArrayList<>(raws);
        byOffset.sort(Comparator.comparingInt(Raw::offset));
        List<Entry> list = new ArrayList<>();
        for (Raw r : raws) {
            int next = t64.length;
            for (Raw o : byOffset) {
                if (o.offset() > r.offset()) {
                    next = o.offset();
                    break;
                }
            }
            int room = next - r.offset();
            int length = r.end() - r.start();
            if (length <= 0 || length > room) {
                length = room;                          // wrong end address: take the room
            }
            length = Math.min(length, 0x10000 - r.start());
            byte[] data = Arrays.copyOfRange(t64, r.offset(), r.offset() + length);
            list.add(new Entry(petsciiToString(r.name()), r.name(), r.start(), data));
        }
        return new T64(tapeName, List.copyOf(list));
    }

    public String getName() {
        return name;
    }

    public List<Entry> getEntries() {
        return entries;
    }

    /** All programs on a fresh .d64 disk, so the loader of a game finds its other parts. */
    public D64 toDisk() {
        String diskName = name.isEmpty() ? "TAPE" : name.toUpperCase();
        D64 d = D64.blank(diskName.length() > 16 ? diskName.substring(0, 16) : diskName, "64");
        for (Entry e : entries) {
            byte[] n = e.rawName().length == 0 ? "PRG".getBytes(StandardCharsets.US_ASCII) : e.rawName();
            if (!d.write(n, 2, e.toPrg())) {
                break;                                  // disk full
            }
        }
        d.setModified(false);
        return d;
    }

    private static byte[] trim(byte[] b) {
        int n = b.length;
        while (n > 0 && (b[n - 1] == 0x20 || b[n - 1] == (byte) 0xA0 || b[n - 1] == 0)) {
            n--;
        }
        return Arrays.copyOf(b, n);
    }

    private static String petsciiToString(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            int c = x & 0xFF;
            sb.append(c >= 0x20 && c < 0x7F ? (char) c : c >= 0xC1 && c <= 0xDA ? (char) (c - 0x80) : '?');
        }
        return sb.toString();
    }

    private static int le16(byte[] d, int i) {
        return (d[i] & 0xFF) | ((d[i + 1] & 0xFF) << 8);
    }
}
