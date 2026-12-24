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
 * Snapshots: .sna (registers, then the 48 KB of RAM; the PC is on the stack;
 * the 128K form adds PC, port 7FFD and the other banks) and .z80 (versions 1
 * to 3; 48K saved as version 1, 128K as version 3, both compressed).
 * {@link #needs128k} tells which machine a snapshot wants.
 *
 * @author peter
 */
public final class SpectrumSnapshot {

    private SpectrumSnapshot() {
    }

    private static final int SNA_48 = 27 + 49152;

    /** True if the snapshot is from a 128K Spectrum. */
    public static boolean needs128k(byte[] data, String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        if (n.endsWith(".sna")) {
            return data.length > SNA_48;
        }
        if (data.length < 35 || u16(data, 6) != 0) {
            return false;                       // version 1: always 48K
        }
        return !is48(data);
    }

    /** Version 2/3 .z80: the hardware byte says 48K? */
    private static boolean is48(byte[] d) {
        int extra = u16(d, 30);
        int hw = u8(d, 34);
        boolean v2 = extra == 23;
        return hw == 0 || hw == 1 || (!v2 && hw == 3);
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
        boolean big = d.length > SNA_48;
        if (d.length < SNA_48 || (big && d.length != SNA_48 + 4 + 5 * 16384 && d.length != SNA_48 + 4 + 6 * 16384)) {
            throw new IllegalArgumentException("not a .sna snapshot (" + d.length + " bytes)");
        }
        if (big != m.is128k()) {
            throw new IllegalArgumentException(big ? "this .sna is from a 128K Spectrum" : "this .sna is from a 48K");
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
        if (big) {
            int port = u8(d, SNA_48 + 2);
            m.writePort7ffd(port & 0x1F);           // lock last, after the banks are in
            int paged = port & 7;
            copyToBank(m, 5, d, 27);
            copyToBank(m, 2, d, 27 + 16384);
            copyToBank(m, paged, d, 27 + 32768);
            int p = SNA_48 + 4;
            for (int b = 0; b < 8; b++) {
                if (b != 5 && b != 2 && b != paged) {
                    copyToBank(m, b, d, p);
                    p += 16384;
                }
            }
            c.setPC(u16(d, SNA_48));
            m.writePort7ffd(port);
            return;
        }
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
        if (m.is128k()) {
            return saveSna128(m);
        }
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

    /** The 128K form: PC and port 7FFD after the 48 KB, then the other banks. */
    private static byte[] saveSna128(ZXSpectrum m) {
        Z80 c = m.getCpu();
        int port = m.getPort7ffd();
        int paged = port & 7;
        int rest = paged == 2 || paged == 5 ? 6 : 5;
        byte[] d = new byte[SNA_48 + 4 + rest * 16384];
        registers(c, d, c.getSP());
        d[26] = (byte) m.getBorder();
        copyFromBank(m, 5, d, 27);
        copyFromBank(m, 2, d, 27 + 16384);
        copyFromBank(m, paged, d, 27 + 32768);
        put16(d, SNA_48, c.getPC());
        d[SNA_48 + 2] = (byte) port;
        int p = SNA_48 + 4;
        for (int b = 0; b < 8; b++) {
            if (b != 5 && b != 2 && b != paged) {
                copyFromBank(m, b, d, p);
                p += 16384;
            }
        }
        return d;
    }

    private static void registers(Z80 c, byte[] d, int sp) {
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
    }

    private static void copyToBank(ZXSpectrum m, int bank, byte[] d, int from) {
        for (int i = 0; i < 16384; i++) {
            m.pokeBank(bank, i, d[from + i]);
        }
    }

    private static void copyFromBank(ZXSpectrum m, int bank, byte[] d, int to) {
        for (int i = 0; i < 16384; i++) {
            d[to + i] = (byte) m.peekBank(bank, i);
        }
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
        byte[][] banks = null;
        int port = 0;
        int[] ayRegs = null;
        int aySelect = 0;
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
            boolean is48 = is48(d);
            boolean is128 = (v2 && (hw == 3 || hw == 4)) || (!v2 && (hw == 4 || hw == 5 || hw == 6 || hw == 12));
            if (!is48 && !is128) {
                throw new IllegalArgumentException("this .z80 is from a model JEmu does not emulate"
                        + " (hardware " + hw + ", e.g. a +3 or a Pentagon)");
            }
            if (is128 != m.is128k()) {
                throw new IllegalArgumentException(is128 ? "this .z80 is from a 128K Spectrum"
                        : "this .z80 is from a 48K");
            }
            if (is128) {
                banks = new byte[8][16384];
                port = u8(d, 35);
                aySelect = u8(d, 38) & 0x0F;
                ayRegs = new int[16];
                for (int i = 0; i < 16; i++) {
                    ayRegs[i] = u8(d, 39 + i);
                }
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
                if (banks != null) {
                    offset = -1;
                    if (page >= 3 && page <= 10) {
                        if (len == 0xFFFF) {
                            System.arraycopy(d, p, banks[page - 3], 0, 16384);
                        } else {
                            decompress(d, p, p + len, banks[page - 3], 0, 16384);
                        }
                    }
                }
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
        if (banks != null) {
            for (int b = 0; b < 8; b++) {
                for (int i = 0; i < 16384; i++) {
                    m.pokeBank(b, i, banks[b][i]);
                }
            }
            for (int r = 0; r < 16; r++) {
                m.getAy().write(r, ayRegs[r]);
            }
            m.selectAyRegister(aySelect);
            m.writePort7ffd(port);
            return;
        }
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

    /** 48K: version 1, compressed; 128K: version 3 with all eight banks. */
    public static byte[] saveZ80(ZXSpectrum m) {
        Z80 c = m.getCpu();
        if (m.is128k()) {
            return saveZ80v3(m);
        }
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

    /** Version 3, 128K: the header with port 7FFD and the AY, then the banks as pages 3-10. */
    private static byte[] saveZ80v3(ZXSpectrum m) {
        Z80 c = m.getCpu();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] h = new byte[30 + 2 + 54];
        h[0] = (byte) c.getA();
        h[1] = (byte) c.getF();
        put16(h, 2, c.getBC());
        put16(h, 4, c.getHL());
        put16(h, 6, 0);                         // 0: version 2 or later
        put16(h, 8, c.getSP());
        h[10] = (byte) c.getI();
        h[11] = (byte) (c.getR() & 0x7F);
        h[12] = (byte) ((c.getR() >> 7) | (m.getBorder() << 1));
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
        put16(h, 30, 54);
        put16(h, 32, c.getPC());
        h[34] = 4;                              // 128K
        h[35] = (byte) m.getPort7ffd();
        h[38] = (byte) m.getSelectedAyRegister();
        for (int r = 0; r < 16; r++) {
            h[39 + r] = (byte) m.getAy().read(r);
        }
        out.write(h, 0, h.length);
        for (int b = 0; b < 8; b++) {
            byte[] bank = new byte[16384];
            for (int i = 0; i < 16384; i++) {
                bank[i] = (byte) m.peekBank(b, i);
            }
            byte[] packed = compress(bank);
            boolean raw = packed.length >= 16384;
            out.write(raw ? 0xFF : packed.length & 0xFF);
            out.write(raw ? 0xFF : packed.length >> 8);
            out.write(b + 3);
            out.write(raw ? bank : packed, 0, raw ? 16384 : packed.length);
        }
        return out.toByteArray();
    }

    /** The .z80 run-length coding of a block (ED ED nn bb), without end marker. */
    private static byte[] compress(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int i = 0;
        while (i < data.length) {
            int v = data[i] & 0xFF;
            int run = 1;
            while (i + run < data.length && run < 255 && (data[i + run] & 0xFF) == v) {
                run++;
            }
            if (run >= 5 || (v == 0xED && run >= 2)) {
                out.write(0xED);
                out.write(0xED);
                out.write(run);
                out.write(v);
                i += run;
            } else if (v == 0xED) {
                out.write(0xED);
                i++;
                if (i < data.length) {
                    out.write(data[i]);
                    i++;
                }
            } else {
                out.write(v);
                i++;
            }
        }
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
