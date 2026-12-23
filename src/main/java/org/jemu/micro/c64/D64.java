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

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * A 1541 disk image (.d64): 35 tracks, 683 sectors of 256 bytes. Track 18
 * holds the BAM (sector 0: allocation, disk name and ID) and the directory
 * (sectors 1..), eight 32-byte entries per sector. Files are chains of
 * sectors: the first two bytes point to the next track and sector, in the
 * last sector track 0 and the index of the last used byte.
 */
public class D64 {

    public static final int SIZE = 174_848;
    private static final int TRACKS = 35;
    private static final int DIR_TRACK = 18;

    /** File types in the directory (bits 0-2 of the type byte). */
    public static final String[] TYPES = {"DEL", "SEQ", "PRG", "USR", "REL"};

    /** A directory entry. */
    public record Entry(String name, byte[] rawName, int type, int track, int sector, int blocks) {
        public String typeName() {
            return (type & 7) < TYPES.length ? TYPES[type & 7] : "???";
        }
    }

    private final byte[] image;
    private boolean modified;

    /** An image read from a .d64 file (the variant with error bytes is accepted). */
    public D64(byte[] data) {
        if (data.length != SIZE && data.length != SIZE + 683) {
            throw new IllegalArgumentException("not a 35-track .d64 image: " + data.length + " bytes");
        }
        image = java.util.Arrays.copyOf(data, SIZE);
    }

    /** A freshly formatted, empty disk. */
    public static D64 blank(String name, String id) {
        D64 d = new D64(new byte[SIZE]);
        d.format(name, id);
        d.modified = false;
        return d;
    }

    public static int sectors(int track) {
        return track <= 17 ? 21 : track <= 24 ? 19 : track <= 30 ? 18 : 17;
    }

    private static int offset(int track, int sector) {
        if (track < 1 || track > TRACKS || sector < 0 || sector >= sectors(track)) {
            throw new IllegalArgumentException("no sector " + track + "/" + sector);
        }
        int off = 0;
        for (int t = 1; t < track; t++) {
            off += sectors(t) * 256;
        }
        return off + sector * 256;
    }

    private int get(int track, int sector, int i) {
        return image[offset(track, sector) + i] & 0xFF;
    }

    private void put(int track, int sector, int i, int v) {
        image[offset(track, sector) + i] = (byte) v;
    }

    /** The 256 bytes of a sector. */
    public byte[] readSector(int track, int sector) {
        int o = offset(track, sector);
        return java.util.Arrays.copyOfRange(image, o, o + 256);
    }

    /** Replaces a sector (marks the disk as changed if it differs). */
    public void writeSector(int track, int sector, byte[] data) {
        int o = offset(track, sector);
        if (!java.util.Arrays.equals(image, o, o + 256, data, 0, 256)) {
            System.arraycopy(data, 0, image, o, 256);
            modified = true;
        }
    }

    public byte[] getImage() {
        return image.clone();
    }

    public boolean isModified() {
        return modified;
    }

    public void setModified(boolean modified) {
        this.modified = modified;
    }

    // ------------------------------------------------------------------
    // reading
    // ------------------------------------------------------------------

    /** The disk name (16 characters, PETSCII, padding A0 removed). */
    public byte[] getDiskName() {
        return unpad(image, offset(DIR_TRACK, 0) + 0x90, 16);
    }

    /** Disk ID and DOS type as shown in the directory: e.g. "01 2A". */
    public byte[] getIdLine() {
        int o = offset(DIR_TRACK, 0);
        return new byte[] {image[o + 0xA2], image[o + 0xA3], 0x20, image[o + 0xA5], image[o + 0xA6]};
    }

    private static byte[] unpad(byte[] b, int from, int len) {
        int n = len;
        while (n > 0 && (b[from + n - 1] & 0xFF) == 0xA0) {
            n--;
        }
        return java.util.Arrays.copyOfRange(b, from, from + n);
    }

    /** The files in the directory (deleted entries left out). */
    public List<Entry> directory() {
        List<Entry> list = new ArrayList<>();
        int t = DIR_TRACK;
        int s = 1;
        int guard = 0;
        while (t != 0 && guard++ < 20) {
            for (int e = 0; e < 8; e++) {
                int type = get(t, s, e * 32 + 2);
                if ((type & 0x07) == 0 && (type & 0x80) == 0) {
                    continue;                           // empty or scratched
                }
                byte[] raw = unpad(image, offset(t, s) + e * 32 + 5, 16);
                StringBuilder name = new StringBuilder();
                for (byte b : raw) {
                    name.append(petsciiToAscii(b & 0xFF));
                }
                list.add(new Entry(name.toString(), raw, type, get(t, s, e * 32 + 3), get(t, s, e * 32 + 4),
                        get(t, s, e * 32 + 30) | (get(t, s, e * 32 + 31) << 8)));
            }
            int nt = get(t, s, 0);
            int ns = get(t, s, 1);
            t = nt;
            s = ns;
        }
        return list;
    }

    /** The contents of a file (for PRG with the load address in front). */
    public byte[] read(Entry entry) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int t = entry.track();
        int s = entry.sector();
        int guard = 0;
        while (t != 0 && guard++ < 700) {
            int nt = get(t, s, 0);
            int ns = get(t, s, 1);
            int last = nt == 0 ? ns : 255;
            int o = offset(t, s);
            out.write(image, o + 2, Math.max(0, last - 1));
            t = nt;
            s = ns;
        }
        return out.toByteArray();
    }

    /**
     * Finds a file as the 1541 does: '*' matches the rest, '?' one
     * character; "*" alone is the first file.
     */
    public Entry find(byte[] pattern) {
        for (Entry e : directory()) {
            // closed files only, and no DEL entries (often used as separator lines)
            if ((e.type() & 0x80) != 0 && (e.type() & 7) != 0 && matches(pattern, e.rawName())) {
                return e;
            }
        }
        return null;
    }

    static boolean matches(byte[] pattern, byte[] name) {
        for (int i = 0; i < pattern.length; i++) {
            int p = pattern[i] & 0xFF;
            if (p == '*') {
                return true;
            }
            if (i >= name.length) {
                return false;
            }
            if (p != '?' && p != (name[i] & 0xFF)) {
                return false;
            }
        }
        return pattern.length == name.length;
    }

    public int blocksFree() {
        int free = 0;
        for (int t = 1; t <= TRACKS; t++) {
            if (t != DIR_TRACK) {
                free += get(DIR_TRACK, 0, 4 * t);
            }
        }
        return free;
    }

    /**
     * The directory as the BASIC program LOAD"$",8 gives: one line per file,
     * the blocks as line number, loaded at the given address.
     */
    public byte[] directoryListing(int address) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(address & 0xFF);
        out.write(address >> 8);
        int[] addr = {address};
        // header: reverse on, "NAME" ID
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        text.write(0x12);
        text.write('"');
        byte[] name = getDiskName();
        text.writeBytes(name);
        for (int i = name.length; i < 16; i++) {
            text.write(' ');
        }
        text.write('"');
        text.write(' ');
        text.writeBytes(getIdLine());
        line(out, addr, 0, text.toByteArray());
        for (Entry e : directory()) {
            text.reset();
            int blocks = e.blocks();
            int pad = blocks < 10 ? 3 : blocks < 100 ? 2 : 1;
            for (int i = 0; i < pad; i++) {
                text.write(' ');
            }
            text.write('"');
            text.writeBytes(e.rawName());
            text.write('"');
            for (int i = e.rawName().length; i < 16; i++) {
                text.write(' ');
            }
            text.write((e.type() & 0x80) != 0 ? ' ' : '*');
            for (char c : e.typeName().toCharArray()) {
                text.write(c);
            }
            text.write((e.type() & 0x40) != 0 ? '<' : ' ');
            line(out, addr, blocks, text.toByteArray());
        }
        text.reset();
        text.writeBytes("BLOCKS FREE.".getBytes());
        for (int i = 0; i < 13; i++) {
            text.write(' ');
        }
        line(out, addr, blocksFree(), text.toByteArray());
        out.write(0);
        out.write(0);
        return out.toByteArray();
    }

    private static void line(ByteArrayOutputStream out, int[] addr, int number, byte[] text) {
        int next = addr[0] + 2 + 2 + text.length + 1;
        out.write(next & 0xFF);
        out.write(next >> 8);
        out.write(number & 0xFF);
        out.write(number >> 8);
        out.writeBytes(text);
        out.write(0);
        addr[0] = next;
    }

    // ------------------------------------------------------------------
    // writing
    // ------------------------------------------------------------------

    /** Formats the disk: empty directory, all sectors but track 18 free. */
    public final void format(String name, String id) {
        java.util.Arrays.fill(image, (byte) 0);
        int bam = offset(DIR_TRACK, 0);
        image[bam] = DIR_TRACK;
        image[bam + 1] = 1;
        image[bam + 2] = 0x41;                      // DOS version 'A'
        for (int t = 1; t <= TRACKS; t++) {
            int n = sectors(t);
            int[] bits = new int[3];
            for (int s = 0; s < n; s++) {
                bits[s >> 3] |= 1 << (s & 7);
            }
            image[bam + 4 * t] = (byte) n;
            for (int i = 0; i < 3; i++) {
                image[bam + 4 * t + 1 + i] = (byte) bits[i];
            }
        }
        java.util.Arrays.fill(image, bam + 0x90, bam + 0xAB, (byte) 0xA0);
        byte[] n = asciiToPetscii(name);
        System.arraycopy(n, 0, image, bam + 0x90, Math.min(16, n.length));
        byte[] i = asciiToPetscii(id);
        image[bam + 0xA2] = i.length > 0 ? i[0] : 0x30;
        image[bam + 0xA3] = i.length > 1 ? i[1] : 0x30;
        image[bam + 0xA5] = '2';
        image[bam + 0xA6] = 'A';
        allocate(DIR_TRACK, 0);
        allocate(DIR_TRACK, 1);
        int dir = offset(DIR_TRACK, 1);
        image[dir] = 0;
        image[dir + 1] = (byte) 0xFF;
        modified = true;
    }

    private boolean isFree(int t, int s) {
        return (get(DIR_TRACK, 0, 4 * t + 1 + (s >> 3)) & (1 << (s & 7))) != 0;
    }

    private void allocate(int t, int s) {
        if (isFree(t, s)) {
            int i = 4 * t + 1 + (s >> 3);
            put(DIR_TRACK, 0, i, get(DIR_TRACK, 0, i) & ~(1 << (s & 7)));
            put(DIR_TRACK, 0, 4 * t, get(DIR_TRACK, 0, 4 * t) - 1);
        }
    }

    private void free(int t, int s) {
        if (!isFree(t, s)) {
            int i = 4 * t + 1 + (s >> 3);
            put(DIR_TRACK, 0, i, get(DIR_TRACK, 0, i) | (1 << (s & 7)));
            put(DIR_TRACK, 0, 4 * t, get(DIR_TRACK, 0, 4 * t) + 1);
        }
    }

    /** A free sector, nearest to the directory track first (as the 1541 does, roughly). */
    private int[] freeSector() {
        for (int d = 1; d < TRACKS; d++) {
            for (int t : new int[] {DIR_TRACK - d, DIR_TRACK + d}) {
                if (t < 1 || t > TRACKS) {
                    continue;
                }
                for (int s = 0; s < sectors(t); s++) {
                    if (isFree(t, s)) {
                        return new int[] {t, s};
                    }
                }
            }
        }
        return null;
    }

    /**
     * Writes a file (replacing one of the same name): the data in a chain
     * of sectors, an entry in the directory.
     *
     * @return false if the disk is full
     */
    public boolean write(byte[] petsciiName, int type, byte[] data) {
        Entry old = find(petsciiName);
        if (old != null && !matchesWildcard(petsciiName)) {
            scratch(old);
        }
        int blocks = Math.max(1, (data.length + 253) / 254);
        if (blocks > blocksFree()) {
            return false;
        }
        // the directory slot first
        int[] slot = freeDirectorySlot();
        if (slot == null) {
            return false;
        }
        int[] first = null;
        int[] prev = null;
        for (int b = 0; b < blocks; b++) {
            int[] ts = freeSector();
            allocate(ts[0], ts[1]);
            if (prev == null) {
                first = ts;
            } else {
                put(prev[0], prev[1], 0, ts[0]);
                put(prev[0], prev[1], 1, ts[1]);
            }
            int from = b * 254;
            int len = Math.min(254, data.length - from);
            int o = offset(ts[0], ts[1]);
            java.util.Arrays.fill(image, o, o + 256, (byte) 0);
            System.arraycopy(data, from, image, o + 2, Math.max(0, len));
            image[o] = 0;
            image[o + 1] = (byte) (Math.max(0, len) + 1);
            prev = ts;
        }
        int e = offset(slot[0], slot[1]) + slot[2] * 32;
        image[e + 2] = (byte) (0x80 | type);
        image[e + 3] = (byte) first[0];
        image[e + 4] = (byte) first[1];
        java.util.Arrays.fill(image, e + 5, e + 21, (byte) 0xA0);
        System.arraycopy(petsciiName, 0, image, e + 5, Math.min(16, petsciiName.length));
        java.util.Arrays.fill(image, e + 21, e + 30, (byte) 0);
        image[e + 30] = (byte) blocks;
        image[e + 31] = (byte) (blocks >> 8);
        modified = true;
        return true;
    }

    private static boolean matchesWildcard(byte[] name) {
        for (byte b : name) {
            if (b == '*' || b == '?') {
                return true;
            }
        }
        return false;
    }

    private void scratch(Entry entry) {
        int t = entry.track();
        int s = entry.sector();
        int guard = 0;
        while (t != 0 && guard++ < 700) {
            int nt = get(t, s, 0);
            int ns = get(t, s, 1);
            free(t, s);
            t = nt;
            s = ns;
        }
        // clear the entry
        int dt = DIR_TRACK;
        int ds = 1;
        guard = 0;
        while (dt != 0 && guard++ < 20) {
            for (int e = 0; e < 8; e++) {
                if (get(dt, ds, e * 32 + 3) == entry.track() && get(dt, ds, e * 32 + 4) == entry.sector()
                        && (get(dt, ds, e * 32 + 2) & 0x80) != 0) {
                    put(dt, ds, e * 32 + 2, 0);
                }
            }
            int nt = get(dt, ds, 0);
            ds = get(dt, ds, 1);
            dt = nt;
        }
    }

    /** {track, sector, index} of a free directory entry; adds a directory sector if needed. */
    private int[] freeDirectorySlot() {
        int t = DIR_TRACK;
        int s = 1;
        while (true) {
            for (int e = 0; e < 8; e++) {
                if ((get(t, s, e * 32 + 2) & 0x87) == 0) {
                    return new int[] {t, s, e};
                }
            }
            int nt = get(t, s, 0);
            int ns = get(t, s, 1);
            if (nt == 0) {
                // a new directory sector on track 18
                for (int x = 1; x < sectors(DIR_TRACK); x++) {
                    if (isFree(DIR_TRACK, x)) {
                        allocate(DIR_TRACK, x);
                        put(t, s, 0, DIR_TRACK);
                        put(t, s, 1, x);
                        int o = offset(DIR_TRACK, x);
                        java.util.Arrays.fill(image, o, o + 256, (byte) 0);
                        image[o + 1] = (byte) 0xFF;
                        return new int[] {DIR_TRACK, x, 0};
                    }
                }
                return null;
            }
            t = nt;
            s = ns;
        }
    }

    // ------------------------------------------------------------------
    // characters
    // ------------------------------------------------------------------

    static char petsciiToAscii(int c) {
        if (c >= 0x41 && c <= 0x5A) {
            return (char) c;
        }
        if (c >= 0xC1 && c <= 0xDA) {
            return (char) (c - 0x80);
        }
        if (c >= 0x20 && c < 0x41) {
            return (char) c;
        }
        return '?';
    }

    static byte[] asciiToPetscii(String s) {
        byte[] b = new byte[s.length()];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) C64.toPetscii(s.charAt(i));
        }
        return b;
    }
}
