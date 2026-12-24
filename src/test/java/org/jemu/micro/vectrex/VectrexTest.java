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
package org.jemu.micro.vectrex;

import org.jemu.micro.ay.AY38912;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import org.jemu.micro.asm.AsmResult;
import org.jemu.micro.m6809.tools.M6809Asm;
import org.jemu.micro.via.VIA6522;
import org.junit.jupiter.api.Test;

/**
 * Tests of the Vectrex: the VIA, the PSG, the analog beam (with a small
 * system ROM of its own) and, if the real system ROM is in
 * src/main/resources/vectrex/system.rom, Mine Storm and the example program.
 */
public class VectrexTest {

    @Test
    public void viaTimersAndShiftRegister() {
        VIA6522 via = new VIA6522();
        via.write(0xB, 0x98);                   // T1 one-shot with PB7, SR shifts out under the clock
        via.write(0x4, 10);
        via.write(0x5, 0);                      // T1 = 10: PB7 low
        assertEquals(0, via.portB() & 0x80);
        for (int i = 0; i < 10; i++) {
            via.tick();
        }
        assertEquals(0, via.read(0xD) & VIA6522.IFR_T1);
        via.tick();                             // N + 1 cycles
        assertEquals(VIA6522.IFR_T1, via.read(0xD) & VIA6522.IFR_T1);
        assertEquals(0x80, via.portB() & 0x80);
        via.read(0x4);                          // reading T1 low clears the flag
        assertEquals(0, via.read(0xD) & VIA6522.IFR_T1);

        via.write(0xA, 0xA5);                   // shift 1010 0101 out on CB2, a bit every two cycles
        StringBuilder bits = new StringBuilder();
        for (int i = 0; i < 16; i++) {
            via.tick();
            if (i % 2 == 1) {
                bits.append(via.cb2() ? '1' : '0');
            }
        }
        assertEquals("10100101", bits.toString());
        assertEquals(VIA6522.IFR_SR, via.read(0xD) & VIA6522.IFR_SR);

        via.write(0xB, 0x00);
        via.write(0xC, 0xCC);                   // CA2 low, CB2 low
        assertFalse(via.ca2());
        assertFalse(via.cb2());
        via.write(0xC, 0xEE);                   // both high
        assertTrue(via.ca2());
        assertTrue(via.cb2());
    }

    @Test
    public void psgTone() {
        AY38912 psg = new AY38912(Vectrex.CLOCK);
        psg.reset();
        psg.write(0, 0xD5);                     // 1.5 MHz / 16 / 213 = 440 Hz
        psg.write(1, 0x00);
        psg.write(7, 0x3E);                     // tone A
        psg.write(8, 0x0F);
        for (int i = 0; i < Vectrex.CLOCK; i++) {
            psg.tick();
        }
        short[] s = new short[50_000];
        int n = psg.readSamples(s, s.length);
        int edges = 0;
        for (int i = 1; i < n; i++) {
            if (s[i - 1] < 0 && s[i] >= 0) {
                edges++;
            }
        }
        assertTrue(Math.abs(edges - 440) <= 2, "rising edges in a second: " + edges);
    }

    /**
     * A system ROM of our own draws one line: Y = 40 into the sample and
     * hold, X = 20 to the DAC, brightness 100, timer 1 = 100 cycles of /RAMP.
     */
    @Test
    public void beamDrawsALine() throws IOException {
        AsmResult r = M6809Asm.assemble(String.join("\n",
                "        ORG  $E000",
                "START   LDS  #$CBEA",
                "        LDA  #$D0",
                "        TFR  A,DP",
                "        SETDP $D0",
                "        LDD  #$9FFF       ; port B: PB0-4, PB7 out; port A out",
                "        STA  <$02",
                "        STB  <$03",
                "        LDA  #$98",
                "        STA  <$0B         ; T1 drives PB7, SR shifts on CB2",
                "        LDA  #$CC",
                "        STA  <$0C         ; /ZERO: beam to the centre",
                "        LDA  #$CE",
                "        STA  <$0C         ; ZERO off, blank",
                "        LDA  #100",
                "        STA  <$01         ; DAC = 100 ...",
                "        LDA  #$04",
                "        STA  <$00         ; ... into Z (mux 2 on)",
                "        LDA  #1",
                "        STA  <$00         ; mux off before the DAC changes",
                "        LDA  #40",
                "        STA  <$01",
                "        CLR  <$00         ; Y sample and hold = 40 (mux 0 on)",
                "        LDA  #1",
                "        STA  <$00         ; mux off",
                "        LDA  #20",
                "        STA  <$01         ; X = 20",
                "        LDA  #$FF",
                "        STA  <$0A         ; beam on",
                "        LDD  #100",
                "        STB  <$04",
                "        STA  <$05         ; T1 = 100: ramp",
                "WAIT    LDA  <$0D",
                "        BITA #$40",
                "        BEQ  WAIT",
                "        CLR  <$0A         ; blank",
                "DONE    BRA  DONE",
                "        ORG  $FFFE",
                "        FDB  START"), "line.asm");
        assertTrue(r.isOk(), r.describeProblems());
        byte[] rom = Arrays.copyOfRange(r.getBytes(), 0, 0x2000);
        for (int a = 0xE000; a < 0x10000; a++) {
            rom[a - 0xE000] = (byte) r.get(a);
        }
        Vectrex v = new Vectrex(new ByteArrayInputStream(rom));
        v.run(2000);
        List<Vectrex.Segment> lines = v.recentSegments(100_000).stream()
                .filter(s -> Math.hypot(s.x1() - s.x0(), s.y1() - s.y0()) > 100).toList();
        assertEquals(1, lines.size(), lines.toString());
        Vectrex.Segment s = lines.get(0);
        String seg = s.toString();
        assertTrue(Math.abs(s.x0()) < 200 && Math.abs(s.y0()) < 200, "starts in the centre: " + seg);
        // T1 = 100: about 101 cycles of ramp
        assertTrue(Math.abs(s.x1() - 20 * 101) < 100 && Math.abs(s.y1() - 40 * 101) < 200, "ends at 20, 40: " + seg);
        assertTrue(Math.abs(s.brightness() - 100 / 127f) < 0.01, "brightness: " + seg);
    }

    private static byte[] systemRom() throws IOException {
        try (InputStream in = VectrexTest.class.getResourceAsStream("/vectrex/system.rom")) {
            return in == null ? null : in.readAllBytes();
        }
    }

    @Test
    public void mineStorm() throws IOException {
        byte[] rom = systemRom();
        assumeTrue(rom != null, "no Vectrex ROM in src/main/resources/vectrex - skipping");
        Vectrex v = new Vectrex(new ByteArrayInputStream(rom));
        v.run(Vectrex.CLOCK);
        assertEquals(50, v.peek(0xC826), "frames in the first second");
        assertTrue(v.recentSegments(30_000).size() > 100, "the start screen");
        v.run(20L * Vectrex.CLOCK);                     // start screen, title of Mine Storm, game select
        v.setButtons(0x08);
        v.run(Vectrex.CLOCK / 5);
        v.setButtons(0);
        boolean inGame = false;
        for (int i = 0; i < 300_000 && !inGame; i++) {
            inGame = v.getCpu().getPC() >= 0xE000 && v.getCpu().getPC() < 0xF000;
            v.debugStep();
        }
        assertTrue(inGame, "Mine Storm runs");
    }

    @Test
    public void starExample() throws IOException {
        byte[] rom = systemRom();
        assumeTrue(rom != null, "no Vectrex ROM in src/main/resources/vectrex - skipping");
        String src;
        try (InputStream in = VectrexTest.class.getResourceAsStream("/vectrex-examples/star.asm")) {
            src = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        }
        AsmResult r = M6809Asm.assemble(src, "star.asm", M6809Asm.machineSymbols("vectrex"));
        assertTrue(r.isOk(), r.describeProblems());
        Vectrex v = new Vectrex(new ByteArrayInputStream(rom));
        v.setCartridge(Arrays.copyOf(r.getBytes(), r.getEnd()));
        v.poke(0xCBFE, 0x73);                           // warm start: no start screen
        v.poke(0xCBFF, 0x21);
        v.reset();
        v.run(8L * Vectrex.CLOCK);                      // title with its tune, then the program
        int angle = v.peek(0xC882);
        v.run(Vectrex.CLOCK);
        assertEquals((angle + 50) & 0x3F, v.peek(0xC882), "the star turns once per frame");
        v.setPot(0, 127);                               // joystick right
        v.run(Vectrex.CLOCK / 5);
        v.setPot(0, 0);
        assertTrue((byte) v.peek(0xC880) >= 16, "moved right: " + (byte) v.peek(0xC880));
        v.setButtons(0x04);                             // button 3: turn the other way
        v.run(Vectrex.CLOCK / 10);
        v.setButtons(0x08);                             // button 4: sound
        v.run(Vectrex.CLOCK / 25);
        v.setButtons(0);
        assertEquals(0xFF, v.peek(0xC883));
        assertTrue(v.peek(0xC885) > 0, "the sound plays");
        long lines = v.recentSegments(30_000).stream()
                .filter(s -> Math.hypot(s.x1() - s.x0(), s.y1() - s.y0()) > 1000).count();
        assertTrue(lines >= 10, "star and frame: " + lines);
    }
}
