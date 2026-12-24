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
 * A cassette for the Spectrum and its player.
 * <p>
 * A tape is a list of {@link Block}s: data blocks with their timing (the
 * ROM's standard timing from a .tap file, or any other from a .tzx file -
 * turbo loaders), pure tones, pulse sequences, direct recordings, pauses and
 * "stop the tape" marks. The player turns them into the EAR signal: every
 * pulse ends with an edge. Lengths are T-states of a 3.5 MHz Spectrum.
 * <p>
 * Standard data blocks can be taken whole by the machine's trap in the ROM
 * loader ({@link #takeBlock()}); everything else is played.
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
    /** T-states per millisecond. */
    public static final int MS = 3500;

    /** What a block is. */
    public enum Kind {
        /** Pilot tone (may be empty), two sync pulses (may be 0), data bits. */
        DATA,
        /** A tone: pulses of one length. */
        TONE,
        /** Pulses of the given lengths. */
        PULSES,
        /** The signal level sample by sample (one bit each). */
        DIRECT,
        /** Silence for the given time; 0 = the tape stops here. */
        PAUSE,
        /** Stops the tape - on a 48K only. */
        STOP_48K,
        /** Sets the signal level. */
        LEVEL
    }

    /**
     * One block. For DATA: pilot pulse length and count, sync pulses, the
     * lengths of the two pulses of a 0 and a 1 bit, the bits used in the last
     * byte, the pause after it in ms. TONE uses pilot/pilotPulses, PULSES the
     * array, DIRECT zero = T-states per sample, PAUSE pauseMs, LEVEL lastBits.
     */
    public record Block(Kind kind, byte[] data, int pilot, int pilotPulses, int sync1, int sync2, int zero,
            int one, int lastBits, int pauseMs, int[] pulses) {

        /** A block as the ROM saves it (flag byte, data, parity), with a second of silence after it. */
        public static Block standard(byte[] data, int pauseMs) {
            int pilots = data.length > 0 && (data[0] & 0x80) == 0 ? PILOT_HEADER : PILOT_DATA;
            return new Block(Kind.DATA, data, PILOT, pilots, SYNC1, SYNC2, ZERO, ONE, 8, pauseMs, null);
        }

        public static Block tone(int length, int count) {
            return new Block(Kind.TONE, null, length, count, 0, 0, 0, 0, 0, 0, null);
        }

        public static Block pulses(int[] lengths) {
            return new Block(Kind.PULSES, null, 0, 0, 0, 0, 0, 0, 0, 0, lengths);
        }

        public static Block pause(int ms) {
            return new Block(Kind.PAUSE, null, 0, 0, 0, 0, 0, 0, 0, ms, null);
        }

        /** The ROM loader can read it (and the trap can take it whole). */
        public boolean isStandard() {
            return kind == Kind.DATA && pilot == PILOT && sync1 == SYNC1 && sync2 == SYNC2 && zero == ZERO
                    && one == ONE && lastBits == 8 && pilotPulses >= 1000 && data.length > 0;
        }
    }

    private final List<Block> blocks = new ArrayList<>();
    private int next;
    private boolean is48k = true;

    // player
    private static final int IDLE = 0;
    private static final int PILOT_TONE = 1;
    private static final int SYNC_1 = 2;
    private static final int SYNC_2 = 3;
    private static final int BITS = 4;
    private static final int RAW = 5;
    private static final int SAMPLES = 6;
    private static final int SILENCE = 7;

    private boolean playing;
    private int level;
    private long remaining;     // T-states until the next edge
    private int state = IDLE;
    private int pulsesLeft;
    private int bytePos;
    private int bitPos;
    private boolean secondHalf;
    private boolean silenceEdge;    // a pause starts with one more edge after 1 ms, if the level is high
    private Block current;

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

    /** Inserts a tape of standard blocks, as in a .tap file (rewound, stopped). */
    public void insert(List<byte[]> newBlocks) {
        List<Block> list = new ArrayList<>();
        for (byte[] b : newBlocks) {
            list.add(Block.standard(b, 1000));
        }
        insertBlocks(list);
    }

    /** Inserts a tape of any blocks, e.g. from a .tzx file (rewound, stopped). */
    public void insertBlocks(List<Block> newBlocks) {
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

    public List<Block> getBlocks() {
        return Collections.unmodifiableList(blocks);
    }

    /** The machine: on a 128K the "stop the tape if 48K" blocks are passed. */
    public void set48k(boolean is48) {
        this.is48k = is48;
    }

    /** Number of the block that comes next (0-based). */
    public int getPosition() {
        return next;
    }

    public boolean hasNext() {
        return next < blocks.size();
    }

    /** True if the player is not in the middle of a block (stopped, in a pilot tone or a pause). */
    public boolean atBlockStart() {
        return !playing || state == PILOT_TONE || state == SILENCE;
    }

    /**
     * The index of the standard data block the ROM loader would read next
     * (pauses and level changes before it don't matter), or -1.
     */
    private int standardIndex() {
        int i = next;
        if (playing && state == PILOT_TONE && current != null && current.isStandard()) {
            i = next - 1;                       // its pilot is playing: still to be had
        }
        while (i < blocks.size()) {
            Block b = blocks.get(i);
            if (b.kind() == Kind.PAUSE || b.kind() == Kind.LEVEL || b.kind() == Kind.STOP_48K) {
                i++;
            } else {
                return b.isStandard() ? i : -1;
            }
        }
        return -1;
    }

    /** A standard block comes next: the trap may take it. */
    public boolean standardNext() {
        return standardIndex() >= 0;
    }

    /** The next standard block for the ROM trap; the player stops after it. */
    public byte[] takeBlock() {
        int i = standardIndex();
        if (i < 0) {
            throw new IllegalStateException("no standard block next");
        }
        stop();
        next = i + 1;
        return blocks.get(i).data();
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

    /** A short description of any block. */
    public static String describe(Block b) {
        switch (b.kind()) {
            case DATA:
                return b.isStandard() ? describe(b.data()) : "turbo data, " + b.data().length + " bytes";
            case TONE:
                return "tone";
            case PULSES:
                return "pulses";
            case DIRECT:
                return "direct recording";
            case PAUSE:
                return b.pauseMs() == 0 ? "stop" : "pause";
            default:
                return b.kind().name().toLowerCase(java.util.Locale.ROOT);
        }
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
        state = IDLE;
        level = 0;
    }

    /** The EAR signal now (0 or 1). */
    public int level() {
        return level;
    }

    private void startBlock() {
        while (playing) {
            if (!hasNext()) {
                stop();
                return;
            }
            current = blocks.get(next++);
            switch (current.kind()) {
                case DATA:
                    bytePos = 0;
                    bitPos = 7;
                    secondHalf = false;
                    if (current.pilotPulses() > 0) {
                        state = PILOT_TONE;
                        pulsesLeft = current.pilotPulses();
                        remaining = current.pilot();
                    } else if (current.sync1() > 0) {
                        state = SYNC_1;
                        remaining = current.sync1();
                    } else if (!startBits()) {
                        continue;
                    }
                    return;
                case TONE:
                    if (current.pilotPulses() <= 0) {
                        continue;
                    }
                    state = PILOT_TONE;
                    pulsesLeft = current.pilotPulses();
                    remaining = current.pilot();
                    return;
                case PULSES:
                    if (current.pulses().length == 0) {
                        continue;
                    }
                    state = RAW;
                    pulsesLeft = 0;
                    remaining = current.pulses()[0];
                    return;
                case DIRECT:
                    if (current.data().length == 0) {
                        continue;
                    }
                    state = SAMPLES;
                    bytePos = 0;
                    bitPos = 7;
                    level = (current.data()[0] >> 7) & 1;
                    remaining = Math.max(1, current.zero());
                    return;
                case PAUSE:
                    if (current.pauseMs() == 0) {
                        stop();                 // "stop the tape": the loader will want it again later
                        return;
                    }
                    startSilence(current.pauseMs());
                    return;
                case STOP_48K:
                    if (is48k) {
                        stop();
                        return;
                    }
                    continue;
                case LEVEL:
                    level = current.lastBits() & 1;
                    continue;
                default:
                    continue;
            }
        }
    }

    /** The data bits begin; false if there are none. */
    private boolean startBits() {
        if (current.data().length == 0) {
            return false;
        }
        state = BITS;
        remaining = bitLength();
        return true;
    }

    private void startSilence(int ms) {
        state = SILENCE;
        if (level != 0) {
            silenceEdge = true;
            remaining = Math.min(MS, (long) ms * MS);
            pulsesLeft = Math.max(0, ms * MS - MS);
        } else {
            silenceEdge = false;
            remaining = (long) ms * MS;
        }
    }

    /** After a data block or a recording: its pause, or the next block at once. */
    private void endOfData() {
        if (current.pauseMs() > 0) {
            startSilence(current.pauseMs());
        } else {
            startBlock();
        }
    }

    /** Advances the tape by t T-states. */
    public void advance(int t) {
        while (playing && t > 0) {
            if (remaining > t) {
                remaining -= t;
                return;
            }
            t -= (int) remaining;
            edge();
        }
    }

    /** The end of a pulse: the level flips and the next pulse begins. */
    private void edge() {
        switch (state) {
            case PILOT_TONE:
                level ^= 1;
                if (--pulsesLeft > 0) {
                    remaining = current.pilot();
                } else if (current.kind() == Kind.TONE) {
                    startBlock();
                } else if (current.sync1() > 0) {
                    state = SYNC_1;
                    remaining = current.sync1();
                } else if (!startBits()) {
                    endOfData();
                }
                break;
            case SYNC_1:
                level ^= 1;
                if (current.sync2() > 0) {
                    state = SYNC_2;
                    remaining = current.sync2();
                } else if (!startBits()) {
                    endOfData();
                }
                break;
            case SYNC_2:
                level ^= 1;
                if (!startBits()) {
                    endOfData();
                }
                break;
            case BITS:
                level ^= 1;
                if (!secondHalf) {
                    secondHalf = true;
                    remaining = bitLength();
                } else {
                    secondHalf = false;
                    if (!nextBit()) {
                        endOfData();
                    } else {
                        remaining = bitLength();
                    }
                }
                break;
            case RAW:
                level ^= 1;
                if (++pulsesLeft < current.pulses().length) {
                    remaining = current.pulses()[pulsesLeft];
                } else {
                    startBlock();
                }
                break;
            case SAMPLES:
                if (!nextBit()) {
                    endOfData();
                } else {
                    level = (current.data()[bytePos] >> bitPos) & 1;
                    remaining = Math.max(1, current.zero());
                }
                break;
            case SILENCE:
                if (silenceEdge) {
                    silenceEdge = false;
                    level = 0;
                    if (pulsesLeft > 0) {
                        remaining = pulsesLeft;
                        break;
                    }
                }
                startBlock();
                break;
            default:
                stop();
                break;
        }
    }

    /** Moves to the next bit of the data; false at the end (the last byte may be shorter). */
    private boolean nextBit() {
        int lastByte = current.data().length - 1;
        int lastBits = current.lastBits() <= 0 || current.lastBits() > 8 ? 8 : current.lastBits();
        if (bytePos == lastByte && bitPos <= 8 - lastBits) {
            return false;
        }
        if (--bitPos < 0) {
            bitPos = 7;
            bytePos++;
        }
        return bytePos <= lastByte;
    }

    private long bitLength() {
        return ((current.data()[bytePos] >> bitPos) & 1) != 0 ? current.one() : current.zero();
    }
}
