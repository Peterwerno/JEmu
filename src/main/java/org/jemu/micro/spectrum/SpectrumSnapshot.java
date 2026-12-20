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

import org.jemu.micro.z80.Z80;

/**
 * Snapshots of a 48K Spectrum: .sna (registers, then the 48 KB of RAM; the
 * PC is on the stack) and .z80 (versions 1 to 3, 48K models; saved as
 * version 1 with compression).
 *
 * @author peter
 */
public final class SpectrumSnapshot {

    private SpectrumSnapshot() {
    }

    /** Loads a .sna or .z80 snapshot (by its content) into the machine. */
    public static void load(ZXSpectrum m, byte[] data, String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        if (n.endsWith(".sna")) {
            loadSna(m, data);
        } else {
            loadZ80(m, data);
        }
    }

    // ------------------------------------------------------------------
    // .sna
    // ------------------------------------------------------------------

    public static void loadSna(ZXSpectrum m, byte[] d) {
        if (d.length != 27 + 49152) {
            throw new IllegalArgumentException(d.length > 27 + 49152
                    ? "this .sna is from a 128K Spectrum - JEmu emulates the 48K"
                    : "not a 48K .sna snapshot (" + d.length + " bytes)");
        }
        Z80 c = m.getCpu();
        m.reset();
        c.setI(u8(d, 0));
        c.setHL_(u16(d, 1));
        c.setDE_(u16(d, 3));
        c.setBC_(u16(d, 5));
        c.setAF_(u16(d, 7));
        c.setHL(u16(d, 9));
        c.setDE(u16(d, 11));
        c.setBC(u16(d, 13));
        c.setIY(u16(d, 15));
        c.setIX(u16(d, 17));
        boolean iff = (d[19] & 4) != 0;
        c.setIFF1(iff);
        c.setIFF2(iff);
        c.setR(u8(d, 20));
        c.setAF(u16(d, 21));
        c.setSP(u16(d, 23));
        c.setIM(u8(d, 25) & 3);
        m.setBorder(u8(d, 26));
        for (int i = 0; i < 49152; i++) {
            m.poke(0x4000 + i, d[27 + i]);
        }
        // RETN: the PC is on the stack
        int sp = c.getSP();
        c.setPC(m.peek(sp) | m.peek(sp + 1) << 8);
        c.setSP((sp + 2) & 0xFFFF);
    }

    /**
     * The PC is stored on the stack inside the snapshot, as the format wants;
     * the running machine is not changed.
     */
    public static byte[] saveSna(ZXSpectrum m) {
        Z80 c = m.getCpu();
        int sp = (c.getSP() - 2) & 0xFFFF;
        byte[] d = new byte[27 + 49152];
        d[0] = (byte) c.getI();
        put16(d, 1, c.getHL_());
        put16(d, 3, c.getDE_());
        put16(d, 5, c.getBC_());
        put16(d, 7, c.getAF_());
        put16(d, 9, c.getHL());
        put16(d, 11, c.getDE());
        put16(d, 13, c.getBC());
        put16(d, 15, c.getIY());
        put16(d, 17, c.getIX());
        d[19] = (byte) (c.getIFF2() ? 4 : 0);
        d[20] = (byte) c.getR();
        put16(d, 21, c.getAF());
        put16(d, 23, sp);
        d[25] = (byte) c.getIM();
        d[26] = (byte) m.getBorder();
        for (int i = 0; i < 49152; i++) {
            d[27 + i] = (byte) m.peek(0x4000 + i);
        }
        for (int i = 0; i < 2; i++) {
            int a = (sp + i) & 0xFFFF;
            if (a >= 0x4000) {
                d[27 + a - 0x4000] = (byte) (c.getPC() >> (8 * i));
            }
        }
        return d;
    }

    // ------------------------------------------------------------------
    // .z80
    // ------------------------------------------------------------------

    public static void loadZ80(ZXSpectrum m, byte[] d) {
        if (d.length < 30) {
            throw new IllegalArgumentException("not a .z80 snapshot");
        }
        Z80 c = m.getCpu();
        int pc = u16(d, 6);
        int flags = u8(d, 12) == 255 ? 1 : u8(d, 12);
        byte[] ram = new byte[49152];
        if (pc != 0) {
            // version 1: 48K, possibly compressed, up to the end marker
            boolean compressed = (flags & 0x20) != 0;
            if (compressed) {
                decompress(d, 30, d.length, ram, 0, 49152);
            } else {
                System.arraycopy(d, 30, ram, 0, Math.min(49152, d.length - 30));
            }
        } else {
            int extra = u16(d, 30);
            pc = u16(d, 32);
            int hw = u8(d, 34);
            boolean v2 = extra == 23;
            boolean is48 = hw == 0 || hw == 1 || (!v2 && hw == 3);
            if (!is48) {
                throw new IllegalArgumentException("this .z80 is from a 128K or other model - JEmu emulates the 48K");
            }
            int p = 32 + extra;
            while (p + 3 <= d.length) {
                int len = u16(d, p);
                int page = u8(d, p + 2);
                p += 3;
                int offset;
                switch (page) {
                    case 8: offset = 0; break;
                    case 4: offset = 0x4000; break;
                    case 5: offset = 0x8000; break;
                    default: offset = -1; break;
                }
                int dataLen = len == 0xFFFF ? 16384 : len;
                if (offset >= 0) {
                    if (len == 0xFFFF) {
                        System.arraycopy(d, p, ram, offset, 16384);
                    } else {
                        decompress(d, p, p + len, ram, offset, offset + 16384);
                    }
                }
                p += dataLen;
            }
        }
        m.reset();
        c.setA(u8(d, 0));
        c.setF(u8(d, 1));
        c.setBC(u16(d, 2));
        c.setHL(u16(d, 4));
        c.setPC(pc);
        c.setSP(u16(d, 8));
        c.setI(u8(d, 10));
        c.setR((u8(d, 11) & 0x7F) | (flags & 1) << 7);
        m.setBorder((flags >> 1) & 7);
        c.setDE(u16(d, 13));
        c.setBC_(u16(d, 15));
        c.setDE_(u16(d, 17));
        c.setHL_(u16(d, 19));
        c.setAF_(u8(d, 21) << 8 | u8(d, 22));
        c.setIY(u16(d, 23));
        c.setIX(u16(d, 25));
        c.setIFF1(d[27] != 0);
        c.setIFF2(d[28] != 0);
        c.setIM(u8(d, 29) & 3);
        for (int i = 0; i < 49152; i++) {
            m.poke(0x4000 + i, ram[i]);
        }
    }

    /** ED ED nn bb = nn times bb; anything else as it is. */
    private static void decompress(byte[] src, int from, int to, byte[] dst, int at, int end) {
        int p = from;
        int q = at;
        while (p < to && q < end) {
            int b = src[p] & 0xFF;
            if (b == 0xED && p + 3 < to && (src[p + 1] & 0xFF) == 0xED) {
                int count = src[p + 2] & 0xFF;
                byte v = src[p + 3];
                for (int i = 0; i < count && q < end; i++) {
                    dst[q++] = v;
                }
                p += 4;
            } else {
                dst[q++] = (byte) b;
                p++;
            }
        }
    }

    /** Version 1, compressed. */
    public static byte[] saveZ80(ZXSpectrum m) {
        Z80 c = m.getCpu();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] h = new byte[30];
        h[0] = (byte) c.getA();
        h[1] = (byte) c.getF();
        put16(h, 2, c.getBC());
        put16(h, 4, c.getHL());
        put16(h, 6, c.getPC());
        put16(h, 8, c.getSP());
        h[10] = (byte) c.getI();
        h[11] = (byte) (c.getR() & 0x7F);
        h[12] = (byte) ((c.getR() >> 7) | (m.getBorder() << 1) | 0x20);
        put16(h, 13, c.getDE());
        put16(h, 15, c.getBC_());
        put16(h, 17, c.getDE_());
        put16(h, 19, c.getHL_());
        h[21] = (byte) (c.getAF_() >> 8);
        h[22] = (byte) c.getAF_();
        put16(h, 23, c.getIY());
        put16(h, 25, c.getIX());
        h[27] = (byte) (c.getIFF1() ? 1 : 0);
        h[28] = (byte) (c.getIFF2() ? 1 : 0);
        h[29] = (byte) (c.getIM() & 3);
        out.write(h, 0, 30);
        int i = 0x4000;
        while (i < 0x10000) {
            int v = m.peek(i);
            int run = 1;
            while (i + run < 0x10000 && run < 255 && m.peek(i + run) == v) {
                run++;
            }
            if (run >= 5 || (v == 0xED && run >= 2)) {
                out.write(0xED);
                out.write(0xED);
                out.write(run);
                out.write(v);
                i += run;
            } else if (v == 0xED) {
                // a single ED: the byte after it is written as it is
                out.write(0xED);
                i++;
                if (i < 0x10000) {
                    out.write(m.peek(i));
                    i++;
                }
            } else {
                out.write(v);
                i++;
            }
        }
        out.write(0);
        out.write(0xED);
        out.write(0xED);
        out.write(0);
        return out.toByteArray();
    }

    private static int u8(byte[] d, int i) {
        return d[i] & 0xFF;
    }

    private static int u16(byte[] d, int i) {
        return (d[i] & 0xFF) | (d[i + 1] & 0xFF) << 8;
    }

    private static void put16(byte[] d, int i, int v) {
        d[i] = (byte) v;
        d[i + 1] = (byte) (v >> 8);
    }
}
