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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.jemu.micro.asm.AsmResult;
import org.jemu.micro.spectrum.ZXSpectrum.Key;
import org.jemu.micro.z80.tools.Z80Asm;
import org.junit.jupiter.api.Test;

public class ZXSpectrumTest {

    /** A Spectrum after power on, at the copyright message. */
    static ZXSpectrum boot() {
        byte[] rom = ZXSpectrum.standardRom();
        assertNotNull(rom, "the 48K ROM is part of JEmu");
        ZXSpectrum m = new ZXSpectrum(rom);
        frames(m, 120);
        return m;
    }

    static void frames(ZXSpectrum m, int n) {
        for (int i = 0; i < n; i++) {
            m.runFrame();
        }
    }

    /** Presses each chord for 4 frames, then lets go for 4 frames. */
    static void keys(ZXSpectrum m, Key[]... chords) {
        for (Key[] chord : chords) {
            for (Key k : chord) {
                m.press(k);
            }
            frames(m, 4);
            m.releaseAll();
            frames(m, 4);
        }
    }

    static Key[] k(Key... keys) {
        return keys;
    }

    static final Key[] ENTER = k(Key.ENTER);
    static final Key[] QUOTE = k(Key.SYMBOL_SHIFT, Key.P);

    /** 10 PRINT 6*7 */
    static void typeProgram(ZXSpectrum m) {
        keys(m, k(Key.K1), k(Key.K0), k(Key.P), k(Key.K6), k(Key.SYMBOL_SHIFT, Key.B), k(Key.K7), ENTER);
    }

    @Test
    public void bootsToTheCopyrightMessage() {
        ZXSpectrum m = boot();
        String text = m.getScreenText();
        assertTrue(text.contains("© 1982 Sinclair Research Ltd"), text);
        assertEquals(7, m.getBorder());
        // the border is white, the paper white, the text black
        int[] px = m.getPicture();
        assertEquals(ZXSpectrum.PALETTE[7], px[0]);
    }

    @Test
    public void fiftyInterruptsPerSecond() {
        ZXSpectrum m = boot();
        int frames = m.peek(23672) | m.peek(23673) << 8;      // FRAMES, counted by the interrupt routine
        frames(m, 50);
        int after = m.peek(23672) | m.peek(23673) << 8;
        assertEquals(50, (after - frames) & 0xFFFF);
    }

    @Test
    public void basicProgram() {
        ZXSpectrum m = boot();
        typeProgram(m);
        keys(m, k(Key.R), ENTER);                              // RUN
        frames(m, 10);
        String text = m.getScreenText();
        assertTrue(text.startsWith("42"), text);
        assertTrue(text.contains("0 OK, 10:1"), text);
    }

    @Test
    public void borderColour() {
        ZXSpectrum m = boot();
        keys(m, k(Key.B), k(Key.K2), ENTER);                   // BORDER 2
        frames(m, 5);
        assertEquals(2, m.getBorder());
        assertEquals(ZXSpectrum.PALETTE[2], m.getPicture()[0]);
        assertEquals(ZXSpectrum.PALETTE[2], m.getPicture()[ZXSpectrum.SCREEN_WIDTH * ZXSpectrum.SCREEN_HEIGHT - 1]);
    }

    /** SAVE writes .tap blocks; LOAD "" with fast loading reads them back. */
    @Test
    public void saveAndFastLoad() {
        ZXSpectrum m = boot();
        typeProgram(m);
        keys(m, k(Key.S), QUOTE, k(Key.T), QUOTE, ENTER);       // SAVE "t"
        frames(m, 10);
        assertTrue(m.getScreenText().contains("Start tape, then press any key"), m.getScreenText());
        keys(m, k(Key.SPACE));
        frames(m, 100);
        List<byte[]> blocks = List.copyOf(m.getSaved());
        assertEquals(2, blocks.size());
        assertEquals("Program: \"t\"", SpectrumTape.describe(blocks.get(0)));
        byte[] tap = SpectrumTape.toTap(blocks);

        ZXSpectrum n = boot();
        n.getTape().insert(SpectrumTape.parseTap(tap));
        keys(n, k(Key.J), QUOTE, QUOTE, ENTER);                 // LOAD ""
        frames(n, 20);
        assertTrue(n.getScreenText().contains("Program: t"), n.getScreenText());
        assertFalse(n.getTape().hasNext());
        keys(n, k(Key.R), ENTER);
        frames(n, 10);
        assertTrue(n.getScreenText().startsWith("42"), n.getScreenText());
    }

    /** The same tape, played as a signal into the ROM loader (no trap). */
    @Test
    public void loadFromTheTapeSignal() {
        ZXSpectrum m = boot();
        typeProgram(m);
        keys(m, k(Key.S), QUOTE, k(Key.T), QUOTE, ENTER);
        frames(m, 10);
        keys(m, k(Key.SPACE));
        frames(m, 100);
        assertEquals(2, m.getSaved().size());
        byte[] tap = SpectrumTape.toTap(m.getSaved());

        ZXSpectrum n = boot();
        n.setFastLoad(false);
        n.getTape().insert(SpectrumTape.parseTap(tap));
        keys(n, k(Key.J), QUOTE, QUOTE, ENTER);
        assertTrue(n.getTape().isPlaying(), "the tape starts when the ROM loader runs");
        for (int i = 0; i < 1500 && !n.getScreenText().contains("0 OK"); i++) {
            n.runFrame();
        }
        String text = n.getScreenText();
        assertTrue(text.contains("Program: t"), text);
        assertTrue(text.contains("0 OK"), text);
        keys(n, k(Key.R), ENTER);
        frames(n, 10);
        assertTrue(n.getScreenText().startsWith("42"), n.getScreenText());
    }

    @Test
    public void snapshotsKeepTheMachine() {
        ZXSpectrum m = boot();
        typeProgram(m);
        frames(m, 3);
        for (boolean sna : new boolean[] {false, true}) {
            byte[] snap = sna ? SpectrumSnapshot.saveSna(m) : SpectrumSnapshot.saveZ80(m);
            ZXSpectrum n = new ZXSpectrum(ZXSpectrum.standardRom());
            SpectrumSnapshot.load(n, snap, sna ? "x.sna" : "x.z80");
            assertEquals(m.getCpu().getPC(), n.getCpu().getPC(), "PC " + sna);
            assertEquals(m.getCpu().getSP(), n.getCpu().getSP(), "SP " + sna);
            assertEquals(m.getCpu().getAF(), n.getCpu().getAF());
            assertEquals(m.getCpu().getIY(), n.getCpu().getIY());
            byte[] a = new byte[0xC000];
            byte[] b = new byte[0xC000];
            int sp = m.getCpu().getSP();
            for (int i = 0; i < 0xC000; i++) {
                int addr = 0x4000 + i;
                boolean belowSp = sna && (addr == ((sp - 1) & 0xFFFF) || addr == ((sp - 2) & 0xFFFF));
                a[i] = belowSp ? 0 : (byte) m.peek(addr);
                b[i] = belowSp ? 0 : (byte) n.peek(addr);
            }
            assertArrayEquals(a, b, "RAM " + sna);
            keys(n, k(Key.R), ENTER);
            frames(n, 10);
            assertTrue(n.getScreenText().startsWith("42"), n.getScreenText());
        }
    }

    /** BEEP .5,0 plays middle C (261.6 Hz). */
    @Test
    public void beeper() {
        ZXSpectrum m = boot();
        short[] buf = new short[200000];
        m.readSamples(buf, buf.length);
        keys(m, k(Key.CAPS_SHIFT, Key.SYMBOL_SHIFT), k(Key.SYMBOL_SHIFT, Key.Z),    // BEEP
                k(Key.K1), k(Key.SYMBOL_SHIFT, Key.N), k(Key.K0), ENTER);            // 1,0
        frames(m, 60);
        int n = m.readSamples(buf, buf.length);
        // the edges of the square wave (big jumps; an edge inside a sample gives two jumps the same way)
        List<Integer> edges = new java.util.ArrayList<>();
        int lastSign = 0;
        for (int i = 1; i < n; i++) {
            int jump = buf[i] - buf[i - 1];
            int sign = Integer.signum(jump);
            if (Math.abs(jump) > 3000 && sign != lastSign) {
                lastSign = sign;
                edges.add(i);
            }
        }
        // the half period: the median distance (key clicks do not disturb it)
        List<Integer> gaps = new java.util.ArrayList<>();
        for (int i = 1; i < edges.size(); i++) {
            gaps.add(edges.get(i) - edges.get(i - 1));
        }
        java.util.Collections.sort(gaps);
        double half = gaps.get(gaps.size() / 2);
        double hz = ZXSpectrum.SAMPLE_RATE / (2 * half);
        long regular = gaps.stream().filter(g -> Math.abs(g - half) <= 2).count();
        double seconds = regular * half / ZXSpectrum.SAMPLE_RATE;
        assertTrue(Math.abs(hz - 261.6) < 4, "frequency " + hz);
        assertTrue(Math.abs(seconds - 1.0) < 0.1, "duration " + seconds);
    }

    @Test
    public void contendedMemoryIsSlower() {
        ZXSpectrum m = boot();
        for (int i = 0; i < 64; i++) {
            m.poke(0x6000 + i, 0x00);       // NOP in screen RAM (contended)
            m.poke(0x9000 + i, 0x00);
        }
        long[] took = new long[2];
        int[] base = {0x6000, 0x9000};
        for (int run = 0; run < 2; run++) {
            m.getCpu().setIFF1(false);
            m.getCpu().setPC(base[run]);
            m.setFrameT(ZXSpectrum.FIRST_PIXEL_T + 10 * ZXSpectrum.T_PER_LINE);
            int t0 = m.getFrameT();
            for (int i = 0; i < 32; i++) {
                m.step();
            }
            took[run] = m.getFrameT() - t0;
        }
        assertEquals(32 * 4, took[1]);
        assertTrue(took[0] > took[1] + 32, "contended: " + took[0]);
    }

    @Test
    public void kempstonAndFloatingBus() {
        ZXSpectrum m = boot();
        m.setKempston(ZXSpectrum.JOY_LEFT | ZXSpectrum.JOY_FIRE);
        assertEquals(0x12, m.in(0x001F));
        m.setFrameT(1000);                                    // top border: the ULA reads nothing
        assertEquals(0xFF, m.in(0x40FF));
    }

    /** The RAINBOW example: assembled with the ROM names, started with RANDOMIZE USR 32768. */
    @Test
    public void machineCodeExample() throws Exception {
        String src;
        try (java.io.InputStream in = ZXSpectrumTest.class.getResourceAsStream("/spectrum-examples/rainbow.asm")) {
            src = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1);
        }
        AsmResult r = Z80Asm.assemble(src, "rainbow.asm", Z80Asm.machineSymbols("spectrum48"));
        assertTrue(r.isOk(), r.describeProblems());
        assertEquals(0x8000, r.getEntry());
        ZXSpectrum m = boot();
        for (int a = r.getStart(); a < r.getEnd(); a++) {
            m.poke(a, r.get(a));
        }
        keys(m, k(Key.T), k(Key.CAPS_SHIFT, Key.SYMBOL_SHIFT), k(Key.L), k(Key.K3), k(Key.K2), k(Key.K7),
                k(Key.K6), k(Key.K8));
        assertTrue(m.getScreenText().contains("RANDOMIZE USR 32768"), m.getScreenText());
        keys(m, ENTER);
        frames(m, 50);
        String text = m.getScreenText();
        assertEquals(7, text.split("Z80 MACHINE CODE IN JEMU", -1).length - 1, text);
        assertTrue(text.contains("0 OK, 0:1"), text);
        // the third line is in ink 3 (magenta) on black paper, bright
        assertEquals(0x40 | 3, m.peek(0x5800 + 2 * 32 + 1) & 0x7F);
    }

    /** A breakpoint stops the machine before the instruction; stepping goes on from there. */
    @Test
    public void debuggerBreakpoint() {
        ZXSpectrum m = boot();
        m.getDebugger().toggleBreakpoint(0x0038);           // the 50 Hz interrupt
        frames(m, 2);
        assertTrue(m.getDebugger().isPaused());
        assertEquals(0x0038, m.getCpu().getPC());
        m.debugStep();                                      // PUSH AF
        assertEquals(0x0039, m.getCpu().getPC());
        m.getDebugger().clearBreakpoints();
        m.getDebugger().resume();
        frames(m, 2);
        assertFalse(m.getDebugger().isPaused());
    }
}
