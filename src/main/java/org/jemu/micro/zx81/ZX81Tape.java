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
package org.jemu.micro.zx81;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/**
 * The cassette of the ZX81, as a signal: a .P file is played into the EAR
 * input when the program loads it with LOAD, and what SAVE writes is
 * decoded back into a .P file. So the ROM's own LOAD and SAVE routines do
 * the work, as on the real machine.
 * <p>
 * Format: every byte MSB first; a 0 bit is 4 pulses, a 1 bit 9 pulses
 * (150 us on, 150 us off each), followed by 1300 us of silence. On the tape
 * the program name comes first (ZX81 characters, bit 7 set on the last
 * one), then the memory from 0x4009 (VERSN) to E_LINE - 1. A .P file
 * contains only that memory part.
 */
public class ZX81Tape {

    /** T-states (3.25 MHz) of half a pulse: 150 us. */
    static final int PULSE_HALF = 488;
    /** Silence after every bit: 1300 us. */
    static final int BIT_GAP = 4225;
    /** EAR level during a pulse. */
    static final int PULSE_LEVEL = 1;
    /** Silence before the recording starts: 0.5 s. */
    static final int LEADER = ZX81.CLOCK / 2;

    /** Offset of E_LINE (0x4014) in the saved memory, which starts at 0x4009. */
    static final int E_LINE_OFFSET = 0x4014 - 0x4009;

    private final long[] edges;
    private int position;
    private long start = -1;

    /**
     * A tape with one program.
     *
     * @param name program name (ZX81 characters; empty = a single space)
     * @param data contents of the .P file
     */
    public ZX81Tape(byte[] name, byte[] data) {
        if (name.length == 0) {
            name = new byte[] {0};
        }
        byte[] all = new byte[name.length + data.length];
        System.arraycopy(name, 0, all, 0, name.length);
        all[name.length - 1] |= (byte) 0x80;
        System.arraycopy(data, 0, all, name.length, data.length);

        long[] e = new long[all.length * 8 * 18 + 4];
        int n = 0;
        long t = LEADER;
        for (byte value : all) {
            for (int bit = 7; bit >= 0; bit--) {
                int pulses = ((value >> bit) & 1) != 0 ? 9 : 4;
                for (int p = 0; p < pulses; p++) {
                    e[n++] = t;               // signal on
                    t += PULSE_HALF;
                    e[n++] = t;               // signal off
                    t += PULSE_HALF;
                }
                t += BIT_GAP;
            }
        }
        e[n++] = t + LEADER;                  // end of the tape
        edges = Arrays.copyOf(e, n);
    }

    /** Starts the tape at this CPU time. */
    public void start(long tstates) {
        start = tstates;
        position = 0;
    }

    public boolean isRunning() {
        return start >= 0 && position < edges.length;
    }

    /** Fraction played, 0..1. */
    public double getProgress() {
        return start < 0 ? 0 : (double) position / edges.length;
    }

    /**
     * The signal at this CPU time: 1 during a pulse. (Edges at even
     * indices switch the signal on, at odd indices off.)
     */
    public int level(long tstates) {
        if (start < 0) {
            return 0;
        }
        long t = tstates - start;
        while (position < edges.length && edges[position] <= t) {
            position++;
        }
        return (position & 1) == 1 && position < edges.length ? PULSE_LEVEL : 1 - PULSE_LEVEL;
    }

    /** The length of the recording in T-states. */
    public long length() {
        return edges[edges.length - 1];
    }

    /** Converts text to ZX81 characters (unknown characters become '?'). */
    public static byte[] toZX81(String text) {
        byte[] b = new byte[text.length()];
        for (int i = 0; i < text.length(); i++) {
            b[i] = (byte) ZX81Charset.fromAscii(text.charAt(i));
        }
        return b;
    }

    /**
     * Decodes what SAVE sends to the tape: it records the start of every
     * pulse (the ZX81 makes a pulse with IN FE ... OUT) and turns them into
     * bits and bytes.
     */
    public static class Recorder {
        private long lastPulse = -1;
        private long lastActivity = -1;
        private int pulses;
        private int bits;
        private int bitCount;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        /** A pulse started at this CPU time. */
        public void pulse(long tstates) {
            if (lastPulse >= 0 && tstates - lastPulse > 2 * PULSE_HALF + BIT_GAP / 2) {
                endBit();
            }
            if (lastPulse < 0 || tstates - lastPulse > 100) {
                pulses++;
            }
            if (lastPulse >= 0 && tstates - lastPulse < 2 * PULSE_HALF + BIT_GAP / 2) {
                lastActivity = tstates; // part of a bit (single pulses are the picture's vsync)
            }
            lastPulse = tstates;
        }

        private void endBit() {
            if (pulses >= 2) {
                bits = (bits << 1) | (pulses >= 7 ? 1 : 0);
                bitCount++;
                if (bitCount == 8) {
                    bytes.write(bits);
                    bits = 0;
                    bitCount = 0;
                }
            }
            pulses = 0;
        }

        /** True if nothing came for a while after some data. */
        public boolean isFinished(long tstates) {
            return bytes.size() > 0 && tstates - lastActivity > ZX81.CLOCK / 2;
        }

        /** Everything recorded: name and data. */
        public byte[] getBytes() {
            ByteArrayOutputStream copy = new ByteArrayOutputStream();
            byte[] b = bytes.toByteArray();
            copy.write(b, 0, b.length);
            if (pulses >= 2 && bitCount == 7) {
                copy.write((bits << 1) | (pulses >= 7 ? 1 : 0));
            }
            return copy.toByteArray();
        }

        /** The program name (ZX81 characters, bit 7 removed). */
        public byte[] getName() {
            byte[] b = getBytes();
            for (int i = 0; i < b.length; i++) {
                if ((b[i] & 0x80) != 0) {
                    byte[] name = Arrays.copyOf(b, i + 1);
                    name[i] &= 0x7F;
                    return name;
                }
            }
            return new byte[0];
        }

        /** The .P file: the data after the name, cut at E_LINE. */
        public byte[] getProgram() {
            byte[] b = getBytes();
            int nameLength = getName().length;
            byte[] data = Arrays.copyOfRange(b, Math.min(nameLength, b.length), b.length);
            if (data.length > E_LINE_OFFSET + 1) {
                int eLine = (data[E_LINE_OFFSET] & 0xFF) | ((data[E_LINE_OFFSET + 1] & 0xFF) << 8);
                int length = eLine - 0x4009;
                if (length > 0 && length <= data.length) {
                    data = Arrays.copyOf(data, length);
                }
            }
            return data;
        }
    }
}
