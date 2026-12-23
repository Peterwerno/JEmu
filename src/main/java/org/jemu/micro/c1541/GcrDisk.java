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
package org.jemu.micro.c1541;

import org.jemu.micro.c64.D64;

/**
 * A disk as the 1541's read head sees it: per track a ring of GCR bytes,
 * exactly as Commodore DOS writes them (sync, header block, gap, sync, data
 * block, gap). Built from a .d64 image; what the drive writes is decoded back
 * into the image ({@link #flush}).
 * <p>
 * GCR: every 4 bits become 5, so that there are never more than two 0 bits in
 * a row and never ten 1 bits - ten or more 1 bits are a sync mark.
 */
public class GcrDisk {

    /** 4-bit value -> 5-bit GCR code. */
    private static final int[] GCR = {0x0A, 0x0B, 0x12, 0x13, 0x0E, 0x0F, 0x16, 0x17,
        0x09, 0x19, 0x1A, 0x1B, 0x0D, 0x1D, 0x1E, 0x15};
    /** 5-bit GCR code -> 4-bit value, -1 = not a GCR code. */
    private static final int[] DECODE = new int[32];

    static {
        java.util.Arrays.fill(DECODE, -1);
        for (int i = 0; i < 16; i++) {
            DECODE[GCR[i]] = i;
        }
    }

    public static final int TRACKS = 35;

    private final D64 image;
    private final byte[][] tracks = new byte[TRACKS + 1][];
    private final boolean[] dirty = new boolean[TRACKS + 1];
    private boolean writeProtected;

    public GcrDisk(D64 image) {
        this.image = image;
        byte[] bam = image.readSector(18, 0);
        int id1 = bam[0xA2] & 0xFF;
        int id2 = bam[0xA3] & 0xFF;
        for (int t = 1; t <= TRACKS; t++) {
            tracks[t] = encodeTrack(t, id1, id2);
        }
    }

    public D64 getImage() {
        return image;
    }

    public boolean isWriteProtected() {
        return writeProtected;
    }

    public void setWriteProtected(boolean on) {
        writeProtected = on;
    }

    /** Bytes per track: 7692, 7142, 6666 or 6250 depending on the speed zone. */
    public static int trackLength(int track) {
        return track <= 17 ? 7692 : track <= 24 ? 7142 : track <= 30 ? 6666 : 6250;
    }

    /** Cycles (1 MHz) per byte for a speed zone (VIA2 PB5-6: 0 = slowest, tracks 31-35). */
    public static int cyclesPerByte(int zone) {
        return 32 - 2 * (zone & 3);
    }

    public int length(int track) {
        return tracks[track].length;
    }

    public int get(int track, int pos) {
        return tracks[track][pos] & 0xFF;
    }

    public void put(int track, int pos, int value) {
        if (!writeProtected) {
            tracks[track][pos] = (byte) value;
            dirty[track] = true;
        }
    }

    // ------------------------------------------------------------------
    // encoding
    // ------------------------------------------------------------------

    /** 4 bytes -> 5 GCR bytes. */
    static void encode4(int[] in, int inOff, byte[] out, int outOff) {
        long bits = 0;
        for (int i = 0; i < 4; i++) {
            int b = in[inOff + i];
            bits = (bits << 10) | ((long) GCR[b >> 4] << 5) | GCR[b & 15];
        }
        for (int i = 0; i < 5; i++) {
            out[outOff + i] = (byte) (bits >> (32 - 8 * i));
        }
    }

    /** 5 GCR bytes -> 4 bytes; false if a code is invalid. */
    static boolean decode5(byte[] in, int inOff, int[] out, int outOff) {
        long bits = 0;
        for (int i = 0; i < 5; i++) {
            bits = (bits << 8) | (in[inOff + i] & 0xFF);
        }
        boolean ok = true;
        for (int i = 0; i < 4; i++) {
            int hi = DECODE[(int) (bits >> (35 - 10 * i)) & 31];
            int lo = DECODE[(int) (bits >> (30 - 10 * i)) & 31];
            if (hi < 0 || lo < 0) {
                ok = false;
            }
            out[outOff + i] = ((hi & 15) << 4) | (lo & 15);
        }
        return ok;
    }

    private byte[] encodeTrack(int track, int id1, int id2) {
        int n = D64.sectors(track);
        byte[] out = new byte[trackLength(track)];
        java.util.Arrays.fill(out, (byte) 0x55);
        int perSector = 5 + 10 + 9 + 5 + 325;
        int gap = (out.length - n * perSector) / n;
        int pos = 0;
        for (int s = 0; s < n; s++) {
            for (int i = 0; i < 5; i++) {
                out[pos++] = (byte) 0xFF;
            }
            int[] header = {0x08, s ^ track ^ id2 ^ id1, s, track, id2, id1, 0x0F, 0x0F};
            encode4(header, 0, out, pos);
            encode4(header, 4, out, pos + 5);
            pos += 10 + 9;                              // header, gap of $55
            for (int i = 0; i < 5; i++) {
                out[pos++] = (byte) 0xFF;
            }
            byte[] data = image.readSector(track, s);
            int[] block = new int[260];
            block[0] = 0x07;
            int sum = 0;
            for (int i = 0; i < 256; i++) {
                block[1 + i] = data[i] & 0xFF;
                sum ^= block[1 + i];
            }
            block[257] = sum;
            for (int i = 0; i < 260; i += 4) {
                encode4(block, i, out, pos);
                pos += 5;
            }
            pos += gap;
        }
        return out;
    }

    // ------------------------------------------------------------------
    // decoding what the drive wrote
    // ------------------------------------------------------------------

    /** Decodes the tracks the drive wrote back into the .d64 image. */
    public void flush() {
        for (int t = 1; t <= TRACKS; t++) {
            if (dirty[t]) {
                decodeTrack(t);
                dirty[t] = false;
            }
        }
    }

    private void decodeTrack(int track) {
        byte[] tr = tracks[track];
        int len = tr.length;
        // the track as a ring: copy twice, so blocks across the end are whole
        byte[] ring = new byte[2 * len + 400];
        for (int i = 0; i < ring.length; i++) {
            ring[i] = tr[i % len];
        }
        int sectors = D64.sectors(track);
        int[] header = new int[8];
        int[] block = new int[260];
        int pendingSector = -1;
        for (int i = 2; i < len + 2; i++) {
            // a block starts after two or more $FF bytes
            if ((ring[i] & 0xFF) == 0xFF || (ring[i - 1] & 0xFF) != 0xFF || (ring[i - 2] & 0xFF) != 0xFF) {
                continue;
            }
            if (!decode5(ring, i, header, 0)) {
                continue;
            }
            if (header[0] == 0x08) {
                if (decode5(ring, i + 5, header, 4) && header[3] == track && header[2] < sectors) {
                    pendingSector = header[2];
                }
            } else if (header[0] == 0x07 && pendingSector >= 0) {
                boolean ok = true;
                for (int k = 0; k < 65; k++) {
                    ok &= decode5(ring, i + 5 * k, block, 4 * k);
                }
                if (ok) {
                    byte[] data = new byte[256];
                    for (int k = 0; k < 256; k++) {
                        data[k] = (byte) block[1 + k];
                    }
                    image.writeSector(track, pendingSector, data);
                }
                pendingSector = -1;
            }
        }
    }
}
