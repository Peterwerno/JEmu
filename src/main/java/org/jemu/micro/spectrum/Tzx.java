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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.jemu.micro.spectrum.SpectrumTape.Block;
import org.jemu.micro.spectrum.SpectrumTape.Kind;

/**
 * Reads .tzx tape files (format 1.20): a description of the signal block by
 * block, so that tapes with turbo loaders and copy protections can be kept
 * exactly.
 * <p>
 * Supported: standard speed data (10), turbo data (11), pure tone (12),
 * pulse sequence (13), pure data (14), direct recording (15), generalized
 * data (19, with symbol tables), pause / stop (20), loops (24, 25), stop
 * if 48K (2A) and set level (2B). Groups, texts, archive info, hardware
 * info, custom info and glue blocks are read over; jumps, call sequences,
 * select blocks and CSW recordings are skipped (played straight on).
 */
public final class Tzx {

    private final List<Block> blocks = new ArrayList<>();
    private final List<String> texts = new ArrayList<>();
    private final List<String> skipped = new ArrayList<>();

    private Tzx() {
    }

    /** True when the data starts like a .tzx file ("ZXTape!" + 1A). */
    public static boolean isTzx(byte[] d) {
        return d.length >= 10 && new String(d, 0, 7, StandardCharsets.ISO_8859_1).equals("ZXTape!") && d[7] == 0x1A;
    }

    /** Reads a .tzx file. */
    public static Tzx parse(byte[] d) {
        if (!isTzx(d)) {
            throw new IllegalArgumentException("not a .tzx file (no \"ZXTape!\" header)");
        }
        Tzx t = new Tzx();
        int p = 10;
        int loopStart = -1;
        int loopCount = 0;
        while (p < d.length) {
            int id = d[p++] & 0xFF;
            try {
                switch (id) {
                    case 0x10: {
                        int pause = u16(d, p);
                        int len = u16(d, p + 2);
                        t.blocks.add(Block.standard(slice(d, p + 4, len), pause));
                        p += 4 + len;
                        break;
                    }
                    case 0x11: {
                        int len = u24(d, p + 15);
                        t.blocks.add(new Block(Kind.DATA, slice(d, p + 18, len), u16(d, p), u16(d, p + 10),
                                u16(d, p + 2), u16(d, p + 4), u16(d, p + 6), u16(d, p + 8), d[p + 12] & 0xFF,
                                u16(d, p + 13), null));
                        p += 18 + len;
                        break;
                    }
                    case 0x12:
                        t.blocks.add(Block.tone(u16(d, p), u16(d, p + 2)));
                        p += 4;
                        break;
                    case 0x13: {
                        int n = d[p] & 0xFF;
                        int[] pulses = new int[n];
                        for (int i = 0; i < n; i++) {
                            pulses[i] = u16(d, p + 1 + 2 * i);
                        }
                        t.blocks.add(Block.pulses(pulses));
                        p += 1 + 2 * n;
                        break;
                    }
                    case 0x14: {
                        int len = u24(d, p + 7);
                        t.blocks.add(new Block(Kind.DATA, slice(d, p + 10, len), 0, 0, 0, 0, u16(d, p),
                                u16(d, p + 2), d[p + 4] & 0xFF, u16(d, p + 5), null));
                        p += 10 + len;
                        break;
                    }
                    case 0x15: {
                        int len = u24(d, p + 5);
                        t.blocks.add(new Block(Kind.DIRECT, slice(d, p + 8, len), 0, 0, 0, 0, u16(d, p), 0,
                                d[p + 4] & 0xFF, u16(d, p + 2), null));
                        p += 8 + len;
                        break;
                    }
                    case 0x18:
                        t.skipped.add("CSW recording");
                        p += 4 + u32(d, p);
                        break;
                    case 0x19: {
                        int len = u32(d, p);
                        t.generalized(d, p + 4, p + 4 + len);
                        p += 4 + len;
                        break;
                    }
                    case 0x20:
                        t.blocks.add(Block.pause(u16(d, p)));
                        p += 2;
                        break;
                    case 0x21:
                        p += 1 + (d[p] & 0xFF);
                        break;
                    case 0x22:
                    case 0x27:
                        break;
                    case 0x23:
                        t.skipped.add("jump");
                        p += 2;
                        break;
                    case 0x24:
                        loopCount = u16(d, p);
                        loopStart = t.blocks.size();
                        p += 2;
                        break;
                    case 0x25:
                        if (loopStart >= 0) {
                            List<Block> body = new ArrayList<>(t.blocks.subList(loopStart, t.blocks.size()));
                            for (int i = 1; i < loopCount; i++) {
                                t.blocks.addAll(body);
                            }
                            loopStart = -1;
                        }
                        break;
                    case 0x26:
                        t.skipped.add("call sequence");
                        p += 2 + 2 * u16(d, p);
                        break;
                    case 0x28:
                        t.skipped.add("select block");
                        p += 2 + u16(d, p);
                        break;
                    case 0x2A:
                        t.blocks.add(new Block(Kind.STOP_48K, null, 0, 0, 0, 0, 0, 0, 0, 0, null));
                        p += 4;
                        break;
                    case 0x2B:
                        t.blocks.add(new Block(Kind.LEVEL, null, 0, 0, 0, 0, 0, 0, d[p + 4] & 1, 0, null));
                        p += 5;
                        break;
                    case 0x30: {
                        int len = d[p] & 0xFF;
                        t.texts.add(new String(d, p + 1, len, StandardCharsets.ISO_8859_1));
                        p += 1 + len;
                        break;
                    }
                    case 0x31:
                        p += 2 + (d[p + 1] & 0xFF);
                        break;
                    case 0x32:
                        t.archiveInfo(d, p + 3, p + 2 + u16(d, p));
                        p += 2 + u16(d, p);
                        break;
                    case 0x33:
                        p += 1 + 3 * (d[p] & 0xFF);
                        break;
                    case 0x35:
                        p += 14 + u32(d, p + 10);
                        break;
                    case 0x5A:
                        p += 9;
                        break;
                    default:
                        // since version 1.10 every unknown block starts with its length
                        t.skipped.add(String.format("block %02X", id));
                        p += 4 + u32(d, p);
                        break;
                }
            } catch (ArrayIndexOutOfBoundsException ex) {
                throw new IllegalArgumentException(String.format("the .tzx file ends inside block %02X", id));
            }
        }
        return t;
    }

    /** Title and the like from the archive info block (32). */
    private void archiveInfo(byte[] d, int p, int end) {
        int n = d[p - 1] & 0xFF;
        for (int i = 0; i < n && p + 2 <= end; i++) {
            int type = d[p] & 0xFF;
            int len = d[p + 1] & 0xFF;
            if (type == 0x00 || type == 0x01 || type == 0x02 || type == 0x03) {
                texts.add(new String(d, p + 2, len, StandardCharsets.ISO_8859_1));
            }
            p += 2 + len;
        }
    }

    /**
     * Generalized data (19): a pilot/sync part and a data part, each made of
     * symbols; a symbol is a list of pulse lengths with an edge rule (0 flip,
     * 1 keep, 2 low, 3 high) for its first pulse. Turned into a pulse
     * sequence: the polarity rules other than "flip" are approximated.
     */
    private void generalized(byte[] d, int p, int end) {
        int pause = u16(d, p);
        long totp = u32(d, p + 2) & 0xFFFFFFFFL;
        int npp = d[p + 6] & 0xFF;
        int asp = d[p + 7] == 0 ? 256 : d[p + 7] & 0xFF;
        long totd = u32(d, p + 8) & 0xFFFFFFFFL;
        int npd = d[p + 12] & 0xFF;
        int asd = d[p + 13] == 0 ? 256 : d[p + 13] & 0xFF;
        int q = p + 14;
        List<Integer> out = new ArrayList<>();
        if (totp > 0) {
            int[][] table = symbols(d, q, asp, npp);
            q += asp * (2 * npp + 1);
            for (long i = 0; i < totp; i++) {
                int sym = d[q] & 0xFF;
                int rep = u16(d, q + 1);
                q += 3;
                for (int r = 0; r < rep; r++) {
                    addSymbol(out, table[sym]);
                }
            }
        }
        if (totd > 0) {
            int[][] table = symbols(d, q, asd, npd);
            q += asd * (2 * npd + 1);
            int bits = 1;
            while ((1 << bits) < asd) {
                bits++;
            }
            long bitPos = 0;
            for (long i = 0; i < totd; i++) {
                int sym = 0;
                for (int b = 0; b < bits; b++, bitPos++) {
                    int by = d[q + (int) (bitPos >> 3)] & 0xFF;
                    sym = (sym << 1) | ((by >> (7 - (bitPos & 7))) & 1);
                }
                addSymbol(out, table[Math.min(sym, asd - 1)]);
            }
        }
        if (q > end + 1) {
            throw new ArrayIndexOutOfBoundsException();
        }
        if (!out.isEmpty()) {
            blocks.add(Block.pulses(out.stream().mapToInt(Integer::intValue).toArray()));
        }
        if (pause > 0) {
            blocks.add(Block.pause(pause));
        }
    }

    private static int[][] symbols(byte[] d, int q, int count, int maxPulses) {
        int[][] table = new int[count][];
        for (int s = 0; s < count; s++) {
            int at = q + s * (2 * maxPulses + 1);
            List<Integer> pulses = new ArrayList<>();
            pulses.add(d[at] & 3);                  // the edge rule first
            for (int i = 0; i < maxPulses; i++) {
                int len = u16(d, at + 1 + 2 * i);
                if (len == 0) {
                    break;
                }
                pulses.add(len);
            }
            table[s] = pulses.stream().mapToInt(Integer::intValue).toArray();
        }
        return table;
    }

    /** The pulses of a symbol; "keep the level" merges its first pulse with the one before. */
    private static void addSymbol(List<Integer> out, int[] symbol) {
        for (int i = 1; i < symbol.length; i++) {
            if (i == 1 && symbol[0] == 1 && !out.isEmpty()) {
                out.set(out.size() - 1, out.get(out.size() - 1) + symbol[i]);
            } else {
                out.add(symbol[i]);
            }
        }
    }

    public List<Block> getBlocks() {
        return blocks;
    }

    /** Text from the file (description, title, publisher ...). */
    public List<String> getTexts() {
        return texts;
    }

    /** Blocks JEmu could not follow (jumps, call sequences ...), for a warning. */
    public List<String> getSkipped() {
        return skipped;
    }

    private static byte[] slice(byte[] d, int from, int len) {
        if (from + len > d.length) {
            throw new ArrayIndexOutOfBoundsException();
        }
        return java.util.Arrays.copyOfRange(d, from, from + len);
    }

    private static int u16(byte[] d, int i) {
        return (d[i] & 0xFF) | (d[i + 1] & 0xFF) << 8;
    }

    private static int u24(byte[] d, int i) {
        return u16(d, i) | (d[i + 2] & 0xFF) << 16;
    }

    private static int u32(byte[] d, int i) {
        return u24(d, i) | (d[i + 3] & 0xFF) << 24;
    }
}
