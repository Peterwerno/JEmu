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
package org.jemu.micro.spectrum;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A cassette for the Spectrum: blocks as in a .tap file (flag byte, data,
 * parity byte) and a player that turns them into the signal of the ROM's
 * save routine (pilot tone, two sync pulses, two pulses per bit, a second of
 * silence after each block), for loaders that read the EAR input themselves.
 * The ROM loader itself is usually served at once by the machine's trap.
 *
 * @author peter
 */
public final class SpectrumTape {

    public static final int PILOT = 2168;
    public static final int SYNC1 = 667;
    public static final int SYNC2 = 735;
    public static final int ZERO = 855;
    public static final int ONE = 1710;
    public static final int PILOT_HEADER = 8063;
    public static final int PILOT_DATA = 3223;
    public static final int PAUSE = 3_500_000;

    private final List<byte[]> blocks = new ArrayList<>();
    private int next;

    // player
    private boolean playing;
    private int level;
    private int remaining;      // T-states until the next edge
    private int phase;          // 0 pilot, 1 sync1, 2 sync2, 3 data, 4 pause
    private int pulses;         // pilot pulses left
    private int bytePos;
    private int bitPos;
    private boolean secondHalf;
    private byte[] current;

    /** Reads a .tap file: blocks of 2-byte length (little endian) + data. */
    public static List<byte[]> parseTap(byte[] data) {
        List<byte[]> out = new ArrayList<>();
        int p = 0;
        while (p + 2 <= data.length) {
            int len = (data[p] & 0xFF) | (data[p + 1] & 0xFF) << 8;
            p += 2;
            if (len == 0) {
                continue;
            }
            if (p + len > data.length) {
                throw new IllegalArgumentException("the .tap file ends inside a block");
            }
            byte[] b = new byte[len];
            System.arraycopy(data, p, b, 0, len);
            out.add(b);
            p += len;
        }
        return out;
    }

    /** Writes blocks as a .tap file. */
    public static byte[] toTap(List<byte[]> blocks) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] b : blocks) {
            out.write(b.length & 0xFF);
            out.write(b.length >> 8);
            out.write(b, 0, b.length);
        }
        return out.toByteArray();
    }

    /** Inserts a tape (rewound, stopped). */
    public void insert(List<byte[]> newBlocks) {
        blocks.clear();
        blocks.addAll(newBlocks);
        rewind();
    }

    public void eject() {
        blocks.clear();
        rewind();
    }

    public void rewind() {
        next = 0;
        stop();
    }

    public List<byte[]> getBlocks() {
        return Collections.unmodifiableList(blocks);
    }

    /** Number of the block that comes next (0-based). */
    public int getPosition() {
        return next;
    }

    public boolean hasNext() {
        return next < blocks.size();
    }

    /** True if the player is not in the middle of a block (stopped, or still in its pilot tone). */
    public boolean atBlockStart() {
        return !playing || phase == 0 || phase == 4;
    }

    /** The next block for the ROM trap; the player stops. */
    public byte[] takeBlock() {
        if (playing && phase == 0 && current != null) {
            next--;                     // the pilot of this block was playing: hand it over
        }
        stop();
        return blocks.get(next++);
    }

    /** A short description, e.g. for the status line: Program: "NAME" or Bytes: "NAME". */
    public static String describe(byte[] block) {
        if (block.length == 19 && block[0] == 0) {
            String[] types = {"Program", "Number array", "Character array", "Bytes"};
            int type = block[1] & 0xFF;
            String name = new String(block, 2, 10, java.nio.charset.StandardCharsets.ISO_8859_1).trim();
            return (type < 4 ? types[type] : "Header") + ": \"" + name + "\"";
        }
        return "data, " + Math.max(0, block.length - 2) + " bytes";
    }

    // ------------------------------------------------------------------
    // player
    // ------------------------------------------------------------------

    public boolean isPlaying() {
        return playing;
    }

    public void play() {
        if (playing || !hasNext()) {
            return;
        }
        playing = true;
        startBlock();
    }

    public void stop() {
        playing = false;
        current = null;
        level = 0;
    }

    /** The EAR signal now (0 or 1). */
    public int level() {
        return level;
    }

    private void startBlock() {
        if (!hasNext()) {
            stop();
            return;
        }
        current = blocks.get(next++);
        phase = 0;
        pulses = (current.length > 0 && (current[0] & 0x80) == 0) ? PILOT_HEADER : PILOT_DATA;
        remaining = PILOT;
        bytePos = 0;
        bitPos = 7;
        secondHalf = false;
    }

    /** Advances the tape by t T-states. */
    public void advance(int t) {
        while (playing && t > 0) {
            if (remaining > t) {
                remaining -= t;
                return;
            }
            t -= remaining;
            edge();
        }
    }

    /** The end of a pulse: the level flips and the next pulse begins. */
    private void edge() {
        switch (phase) {
            case 0:
                level ^= 1;
                if (--pulses > 0) {
                    remaining = PILOT;
                } else {
                    phase = 1;
                    remaining = SYNC1;
                }
                break;
            case 1:
                level ^= 1;
                phase = 2;
                remaining = SYNC2;
                break;
            case 2:
                level ^= 1;
                phase = 3;
                remaining = bitLength();
                break;
            case 3:
                level ^= 1;
                if (!secondHalf) {
                    secondHalf = true;
                    remaining = bitLength();
                } else {
                    secondHalf = false;
                    if (--bitPos < 0) {
                        bitPos = 7;
                        bytePos++;
                    }
                    if (bytePos >= current.length) {
                        phase = 4;
                        remaining = PAUSE;
                    } else {
                        remaining = bitLength();
                    }
                }
                break;
            default:
                level = 0;
                startBlock();
                break;
        }
    }

    private int bitLength() {
        return ((current[bytePos] >> bitPos) & 1) != 0 ? ONE : ZERO;
    }
}
