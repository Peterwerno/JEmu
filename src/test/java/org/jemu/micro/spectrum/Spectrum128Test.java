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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.jemu.micro.spectrum.ZXSpectrum.Key;
import org.junit.jupiter.api.Test;

/** The 128K (paging, AY, timing, snapshots) and .tzx tapes. */
public class Spectrum128Test {

    static ZXSpectrum boot128() {
        assertNotNull(ZXSpectrum.rom128(), "the 128K ROMs are part of JEmu");
        ZXSpectrum m = ZXSpectrum.create(ZXSpectrum.Model.SPECTRUM_128K);
        ZXSpectrumTest.frames(m, 100);
        return m;
    }

    @Test
    public void bootsToTheMenu() {
        ZXSpectrum m = boot128();
        String screen = m.getScreenText();
        assertTrue(screen.contains("128"), screen);
        assertTrue(screen.contains("Sinclair Research"), screen);
        assertEquals(70_908, m.getTPerFrame());
        assertEquals(3_546_900, m.getClock());
    }

    /** Three times cursor down and ENTER: 48 BASIC, with ROM 1 and the paging locked. */
    @Test
    public void menuTo48Basic() {
        ZXSpectrum m = boot128();
        Key[] down = ZXSpectrumTest.k(Key.CAPS_SHIFT, Key.K6);
        ZXSpectrumTest.keys(m, down, down, down, ZXSpectrumTest.ENTER);
        ZXSpectrumTest.frames(m, 150);                  // 48 BASIC tests the RAM again
        assertTrue(m.getScreenText().contains("1982 Sinclair"), m.getScreenText());
        assertEquals(0x30, m.getPort7ffd() & 0x30);
    }

    @Test
    public void paging() {
        ZXSpectrum m = ZXSpectrum.create(ZXSpectrum.Model.SPECTRUM_128K);
        int rom0 = m.peek(0x0100);
        m.out(0x7FFD, 0x10);                        // ROM 1 (48 BASIC)
        assertTrue(rom0 != m.peek(0x0100), "the other ROM");
        assertEquals(ZXSpectrum.rom128()[0x4100] & 0xFF, m.peek(0x0100));
        for (int bank = 0; bank < 8; bank++) {
            m.out(0x7FFD, 0x10 | bank);
            m.poke(0xC000, 0x40 + bank);
        }
        for (int bank = 0; bank < 8; bank++) {
            assertEquals(0x40 + bank, m.peekBank(bank, 0));
        }
        // bank 5 is also at 4000, bank 2 at 8000
        assertEquals(0x45, m.peek(0x4000));
        assertEquals(0x42, m.peek(0x8000));
        // only A15 and A1 low matter: 0x7FFD = 0x0FFD = ...
        m.out(0x0FFD, 0x13);
        assertEquals(0x43, m.peek(0xC000));
        // bit 5 locks the paging until reset
        m.out(0x7FFD, 0x34);
        m.out(0x7FFD, 0x10);
        assertEquals(0x44, m.peek(0xC000));
        m.reset();
        assertEquals(0, m.getPort7ffd());
    }

    @Test
    public void screenInBank7() {
        ZXSpectrum m = ZXSpectrum.create(ZXSpectrum.Model.SPECTRUM_128K);
        for (int i = 0; i < 0x1800; i++) {
            m.pokeBank(7, i, 0xFF);                // bank 7: all ink
        }
        m.pokeBank(7, 0x1800, 0x38);               // white paper, black ink
        m.out(0x7FFD, 0x08);                        // show bank 7
        m.getCpu().setIFF1(false);
        m.getCpu().setPC(0x0000);
        ZXSpectrumTest.frames(m, 2);
        int[] pic = m.getPicture();
        int x = ZXSpectrum.BORDER;
        int y = ZXSpectrum.BORDER;
        assertEquals(ZXSpectrum.PALETTE[0], pic[y * ZXSpectrum.SCREEN_WIDTH + x] & 0xFFFFFF);
    }

    @Test
    public void ayRegisters() {
        ZXSpectrum m = ZXSpectrum.create(ZXSpectrum.Model.SPECTRUM_128K);
        m.out(0xFFFD, 7);                           // select the mixer
        m.out(0xBFFD, 0x3E);
        assertEquals(0x3E, m.in(0xFFFD));
        m.out(0xFFFD, 0);
        m.out(0xBFFD, 0xFE);
        m.out(0xFFFD, 1);
        m.out(0xBFFD, 0x00);
        m.out(0xFFFD, 8);
        m.out(0xBFFD, 0x0F);                        // channel A: tone, full volume
        m.getCpu().setIFF1(false);
        short[] buf = new short[8192];
        m.readSamples(buf, buf.length);
        ZXSpectrumTest.frames(m, 10);
        int n = m.readSamples(buf, buf.length);
        int crossings = 0;
        for (int i = 1; i < n; i++) {
            if ((buf[i - 1] < 0) != (buf[i] < 0)) {
                crossings++;
            }
        }
        // 1773450 / 16 / 254 = 436 Hz: about 87 crossings in 0.2 s
        assertTrue(crossings > 70 && crossings < 100, "crossings " + crossings + " in " + n);
    }

    @Test
    public void contendedOddBanks() {
        ZXSpectrum m = ZXSpectrum.create(ZXSpectrum.Model.SPECTRUM_128K);
        long[] took = new long[2];
        int[] banks = {0, 1};
        for (int run = 0; run < 2; run++) {
            m.out(0x7FFD, banks[run]);
            for (int i = 0; i < 64; i++) {
                m.poke(0xC000 + i, 0x00);           // NOPs
            }
            m.getCpu().setIFF1(false);
            m.getCpu().setPC(0xC000);
            m.setFrameT(m.getFirstPixelT() + 10 * m.getTPerLine());
            int t0 = m.getFrameT();
            for (int i = 0; i < 32; i++) {
                m.step();
            }
            took[run] = m.getFrameT() - t0;
        }
        assertEquals(32 * 4, took[0]);
        assertTrue(took[1] > took[0] + 32, "bank 1 is contended: " + took[1]);
    }

    // ------------------------------------------------------------------
    // a program on tape
    // ------------------------------------------------------------------

    /** 10 PRINT "text", as a header and a data block with autostart in line 10. */
    static List<byte[]> program(String text) {
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        p.write(0);
        p.write(10);
        int len = text.length() + 4;
        p.write(len);
        p.write(0);
        p.write(0xF5);                              // PRINT
        p.write('"');
        p.writeBytes(text.getBytes(StandardCharsets.US_ASCII));
        p.write('"');
        p.write(0x0D);
        byte[] prog = p.toByteArray();
        byte[] header = new byte[19];
        header[1] = 0;                              // Program
        byte[] name = "TEST      ".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(name, 0, header, 2, 10);
        header[12] = (byte) prog.length;
        header[14] = 10;                            // autostart line
        header[16] = (byte) prog.length;
        header[18] = parity(header, 18);
        byte[] data = new byte[prog.length + 2];
        data[0] = (byte) 0xFF;
        System.arraycopy(prog, 0, data, 1, prog.length);
        data[data.length - 1] = parity(data, data.length - 1);
        return List.of(header, data);
    }

    private static byte parity(byte[] b, int n) {
        int x = 0;
        for (int i = 0; i < n; i++) {
            x ^= b[i];
        }
        return (byte) x;
    }

    /** Waits up to the given number of frames for the text on the screen. */
    static boolean waitFor(ZXSpectrum m, String text, int maxFrames) {
        for (int i = 0; i < maxFrames; i++) {
            m.runFrame();
            if (i % 10 == 0 && m.getScreenText().contains(text)) {
                return true;
            }
        }
        return m.getScreenText().contains(text);
    }

    @Test
    public void tapeLoaderOn128() {
        ZXSpectrum m = boot128();
        m.getTape().insert(program("128 OK"));
        ZXSpectrumTest.keys(m, ZXSpectrumTest.ENTER);      // Tape Loader
        assertTrue(waitFor(m, "128 OK", 300), m.getScreenText());
        assertFalse(m.getTape().hasNext());
    }

    // ------------------------------------------------------------------
    // .tzx
    // ------------------------------------------------------------------

    private static void le16(ByteArrayOutputStream o, int v) {
        o.write(v);
        o.write(v >> 8);
    }

    private static void le24(ByteArrayOutputStream o, int v) {
        le16(o, v);
        o.write(v >> 16);
    }

    private static ByteArrayOutputStream tzxWithHeader(byte[] header) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes("ZXTape!".getBytes(StandardCharsets.US_ASCII));
        o.write(0x1A);
        o.write(1);
        o.write(20);
        o.write(0x30);                              // a text block, read over
        o.write(4);
        o.writeBytes("JEmu".getBytes(StandardCharsets.US_ASCII));
        o.write(0x10);                              // the header: standard speed
        le16(o, 500);
        le16(o, header.length);
        o.writeBytes(header);
        return o;
    }

    /** LOAD "" on a 48K with a .tzx whose data block is not standard: it is played. */
    private static void loadTzx(byte[] tzx, String expect) {
        Tzx t = Tzx.parse(tzx);
        ZXSpectrum m = ZXSpectrumTest.boot();
        m.getTape().insertBlocks(t.getBlocks());
        ZXSpectrumTest.keys(m, ZXSpectrumTest.k(Key.J), ZXSpectrumTest.QUOTE, ZXSpectrumTest.QUOTE,
                ZXSpectrumTest.ENTER);
        assertTrue(waitFor(m, expect, 600), m.getScreenText());
    }

    @Test
    public void tzxTurboBlock() {
        List<byte[]> p = program("TURBO OK");
        ByteArrayOutputStream o = tzxWithHeader(p.get(0));
        byte[] data = p.get(1);
        o.write(0x11);                              // turbo: a little faster than the ROM
        le16(o, 2000);
        le16(o, 600);
        le16(o, 700);
        le16(o, 800);
        le16(o, 1600);
        le16(o, 3000);                              // the ROM waits about a second before it counts the pilot
        o.write(8);
        le16(o, 1000);
        le24(o, data.length);
        o.writeBytes(data);
        Tzx t = Tzx.parse(o.toByteArray());
        assertEquals(List.of("JEmu"), t.getTexts());
        assertFalse(t.getBlocks().get(1).isStandard());
        loadTzx(o.toByteArray(), "TURBO OK");
    }

    @Test
    public void tzxToneAndPulsesAndPureData() {
        List<byte[]> p = program("PIECES OK");
        ByteArrayOutputStream o = tzxWithHeader(p.get(0));
        byte[] data = p.get(1);
        o.write(0x12);                              // pilot
        le16(o, 2168);
        le16(o, 3223);
        o.write(0x13);                              // sync
        o.write(2);
        le16(o, 667);
        le16(o, 735);
        o.write(0x14);                              // the bits
        le16(o, 855);
        le16(o, 1710);
        o.write(8);
        le16(o, 1000);
        le24(o, data.length);
        o.writeBytes(data);
        loadTzx(o.toByteArray(), "PIECES OK");
    }

    @Test
    public void tzxGeneralizedData() {
        List<byte[]> p = program("GENERAL OK");
        ByteArrayOutputStream o = tzxWithHeader(p.get(0));
        byte[] data = p.get(1);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        le16(b, 1000);                              // pause
        b.writeBytes(new byte[]{2, 0, 0, 0});       // TOTP: two pilot entries
        b.write(2);                                 // NPP: up to 2 pulses per symbol
        b.write(2);                                 // ASP: 2 symbols
        int bits = data.length * 8;
        b.writeBytes(new byte[]{(byte) bits, (byte) (bits >> 8), 0, 0});   // TOTD
        b.write(2);                                 // NPD
        b.write(2);                                 // ASD: 1 bit per symbol
        // pilot symbols: 0 = one pilot pulse, 1 = the two sync pulses
        b.write(0);
        le16(b, 2168);
        le16(b, 0);
        b.write(0);
        le16(b, 667);
        le16(b, 735);
        // pilot stream: symbol 0 x 3223, symbol 1 x 1
        b.write(0);
        le16(b, 3223);
        b.write(1);
        le16(b, 1);
        // data symbols: 0 bit, 1 bit
        b.write(0);
        le16(b, 855);
        le16(b, 855);
        b.write(0);
        le16(b, 1710);
        le16(b, 1710);
        b.writeBytes(data);
        byte[] block = b.toByteArray();
        o.write(0x19);
        o.writeBytes(new byte[]{(byte) block.length, (byte) (block.length >> 8), 0, 0});
        o.writeBytes(block);
        loadTzx(o.toByteArray(), "GENERAL OK");
    }

    /** A loader of its own polls the EAR input: the stopped tape starts by itself. */
    @Test
    public void tapeStartsWhenALoaderPolls() {
        ZXSpectrum m = ZXSpectrumTest.boot();
        m.getTape().insertBlocks(List.of(SpectrumTape.Block.tone(2168, 50_000)));
        // DI; loop: IN A,(FE); JR loop
        int[] code = {0xF3, 0xDB, 0xFE, 0x18, 0xFC};
        for (int i = 0; i < code.length; i++) {
            m.poke(0x8000 + i, code[i]);
        }
        m.getCpu().setPC(0x8000);
        ZXSpectrumTest.frames(m, 4);
        assertTrue(m.getTape().isPlaying());
    }

    // ------------------------------------------------------------------
    // snapshots
    // ------------------------------------------------------------------

    private static ZXSpectrum prepared() {
        ZXSpectrum m = boot128();
        for (int b = 0; b < 8; b++) {
            for (int i = 0; i < 64; i++) {
                m.pokeBank(b, 0x2000 + i, b * 16 + i);
            }
        }
        m.out(0xFFFD, 3);
        m.out(0xBFFD, 0x0A);
        m.out(0x7FFD, 0x16);                        // bank 6, ROM 1
        return m;
    }

    private static void sameMachine(ZXSpectrum a, ZXSpectrum b) {
        assertEquals(a.getPort7ffd(), b.getPort7ffd());
        assertEquals(a.getCpu().getPC(), b.getCpu().getPC());
        assertEquals(a.getCpu().getSP(), b.getCpu().getSP());
        for (int bank = 0; bank < 8; bank++) {
            for (int i = 0; i < 16384; i++) {
                if (a.peekBank(bank, i) != b.peekBank(bank, i)) {
                    throw new AssertionError("bank " + bank + " differs at " + i);
                }
            }
        }
    }

    @Test
    public void z80Snapshot128() {
        ZXSpectrum m = prepared();
        byte[] z80 = SpectrumSnapshot.saveZ80(m);
        assertTrue(SpectrumSnapshot.needs128k(z80, "x.z80"));
        ZXSpectrum n = ZXSpectrum.create(ZXSpectrum.Model.SPECTRUM_128K);
        SpectrumSnapshot.load(n, z80, "x.z80");
        sameMachine(m, n);
        assertEquals(0x0A, n.getAy().read(3));
        assertEquals(3, n.getSelectedAyRegister());
        assertTrue(z80.length < 40_000, "compressed: " + z80.length);
    }

    @Test
    public void snaSnapshot128() {
        ZXSpectrum m = prepared();
        byte[] sna = SpectrumSnapshot.saveSna(m);
        assertEquals(27 + 49152 + 4 + 5 * 16384, sna.length);
        assertTrue(SpectrumSnapshot.needs128k(sna, "x.sna"));
        ZXSpectrum n = ZXSpectrum.create(ZXSpectrum.Model.SPECTRUM_128K);
        SpectrumSnapshot.load(n, sna, "x.sna");
        sameMachine(m, n);
        // and it runs on
        ZXSpectrumTest.frames(n, 10);
        assertFalse(SpectrumSnapshot.needs128k(SpectrumSnapshot.saveZ80(ZXSpectrumTest.boot()), "y.z80"));
    }
}
