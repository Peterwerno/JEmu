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
package org.jemu.micro.nes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.jemu.micro.mos6502.M6502Symbols;
import org.jemu.micro.mos6502.tools.M6502Asm;
import org.junit.jupiter.api.Test;

/**
 * The NES: cartridges and mappers, the PPU, the APU, the joypads, DMA and
 * JEmu's own example program. No game ROM needed - the programs are
 * assembled here.
 */
public class NesTest {

    static final M6502Symbols NAMES = M6502Symbols.resource("/mos6502/nes.sym");

    /** A 16 KB NROM image from 6502 source (ORG C000, vectors at FFFA). */
    static byte[] cartridge(String source) {
        M6502Asm.Result r = M6502Asm.assemble(source, "test.asm", NAMES);
        assertTrue(r.isOk(), r.describeProblems());
        byte[] prg = new byte[0x4000];
        for (int i = 0; i < prg.length; i++) {
            int v = r.get(0xC000 + i);
            prg[i] = (byte) (v < 0 ? 0xFF : v);
        }
        return Cartridge.nrom(prg, new byte[0], true);
    }

    static Nes run(String source) {
        Nes nes = new Nes(false);
        nes.insert(Cartridge.read(cartridge(source)));
        return nes;
    }

    static final String VECTORS = """
                    * = $FFFA
                    .word NMI, RESET, IRQ
            """;

    static byte[] example() throws Exception {
        try (InputStream in = NesTest.class.getResourceAsStream("/nes-examples/jemu.asm")) {
            return cartridge(new String(in.readAllBytes(), StandardCharsets.ISO_8859_1));
        }
    }

    // ---- cartridges and mappers

    @Test
    public void headers() {
        byte[] image = cartridge("* = $C000\nRESET\nNMI\nIRQ jmp RESET\n" + VECTORS);
        Cartridge c = Cartridge.read(image);
        assertEquals(0, c.getMapper().number());
        assertTrue(c.getMapper().isChrRam());
        assertEquals(Mapper.VERTICAL[1], c.getMapper().nametablePage(1));
        assertEquals(0xC0, c.getMapper().cpuRead(0xFFFC + 1));    // 16 KB mirrored at 8000 and C000
        assertEquals(c.getMapper().cpuRead(0xBFFD), c.getMapper().cpuRead(0xFFFD));
        image[6] |= 0x40;                                          // mapper 4
        image[6] |= 0x02;
        Cartridge mmc3 = Cartridge.read(image);
        assertEquals("MMC3", mmc3.getMapper().name());
        assertTrue(mmc3.hasBattery());
        image[6] = (byte) 0xF0;                                    // mapper 15: unknown
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Cartridge.read(image));
        assertTrue(e.getMessage().contains("mapper 15"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> Cartridge.read(new byte[] {1, 2, 3}));
    }

    static byte[] banks(int count, int size) {
        byte[] b = new byte[count * size];
        for (int i = 0; i < count; i++) {
            b[i * size] = (byte) i;
            b[i * size + size - 1] = (byte) (0x80 | i);
        }
        return b;
    }

    @Test
    public void mmc1() {
        Mappers.Mmc1 m = (Mappers.Mmc1) Mappers.create(1, banks(8, 0x4000), banks(16, 0x1000), Mapper.HORIZONTAL);
        assertEquals(0x87, m.cpuRead(0xFFFF));                    // the last bank fixed at C000
        long cycle = 100;
        for (int value : new int[] {3, 3 >> 1, 3 >> 2, 3 >> 3, 3 >> 4}) {   // PRG bank 3 through the serial port
            m.setCycle(cycle);
            cycle += 4;
            m.cpuWrite(0xE000, value);
        }
        assertEquals(3, m.cpuRead(0x8000));
        // a read-modify-write instruction writes twice in a row: the second write is ignored
        m.setCycle(200);
        m.cpuWrite(0x8000, 0x80);
        assertEquals(0x87, m.cpuRead(0xFFFF));
        int[] control = {0x12 & 1, 0x12 >> 1 & 1, 0x12 >> 2 & 1, 0x12 >> 3 & 1, 0x12 >> 4 & 1};   // 4 KB CHR, vertical
        for (int i = 0; i < 5; i++) {
            m.setCycle(300 + i * 2);
            m.cpuWrite(0x8000, control[i]);
        }
        assertEquals(1, m.nametablePage(1));
        assertEquals(0, m.nametablePage(2));
    }

    @Test
    public void mmc3BanksAndScanlineCounter() {
        Mapper m = Mappers.create(4, banks(16, 0x2000), banks(64, 0x400), Mapper.HORIZONTAL);
        m.cpuWrite(0x8000, 6);
        m.cpuWrite(0x8001, 5);
        assertEquals(5, m.cpuRead(0x8000));
        assertEquals(14, m.cpuRead(0xC000));                       // second to last
        m.cpuWrite(0x8000, 0x46);                                   // swapped
        assertEquals(14, m.cpuRead(0x8000));
        assertEquals(5, m.cpuRead(0xC000));
        m.cpuWrite(0xC000, 2);                                      // IRQ after 2 more lines
        m.cpuWrite(0xC001, 0);
        m.cpuWrite(0xE001, 0);
        long dot = 0;
        for (int line = 0; line < 3; line++) {
            m.ppuAddress(0x0000, dot);
            m.ppuAddress(0x1000, dot + 20);                         // A12 rises once a line
            dot += 341;
        }
        assertTrue(m.irq());
        m.cpuWrite(0xE000, 0);
        assertFalse(m.irq());
    }

    // ---- PPU

    @Test
    public void ppuVramPaletteAndBuffer() {
        Nes nes = run("* = $C000\nRESET jmp RESET\nNMI\nIRQ rti\n" + VECTORS);
        NesPpu ppu = nes.getPpu();
        ppu.writeRegister(6, 0x21);
        ppu.writeRegister(6, 0x08);
        ppu.writeRegister(7, 0x55);
        ppu.writeRegister(7, 0x66);
        assertEquals(0x55, ppu.peek(0x2108));
        assertEquals(0x55, ppu.peek(0x2908));                      // vertical mirroring: 2800 = 2000
        ppu.writeRegister(6, 0x21);
        ppu.writeRegister(6, 0x08);
        ppu.readRegister(7);                                         // the buffer
        assertEquals(0x55, ppu.readRegister(7));
        assertEquals(0x66, ppu.readRegister(7));
        ppu.writeRegister(6, 0x3F);
        ppu.writeRegister(6, 0x10);
        ppu.writeRegister(7, 0x2A);                                  // 3F10 mirrors 3F00
        assertEquals(0x2A, ppu.peek(0x3F00));
        ppu.writeRegister(6, 0x3F);
        ppu.writeRegister(6, 0x00);
        assertEquals(0x2A, ppu.readRegister(7));                     // the palette without the buffer
    }

    @Test
    public void vblankNmiSixtyTimesASecond() {
        Nes nes = run("""
                    * = $C000
                RESET lda #$80
                    sta PPUCTRL
                @loop jmp @loop
                NMI inc $10
                    bne @done
                    inc $11
                @done rti
                IRQ rti
                """ + VECTORS);
        for (int i = 0; i < 60; i++) {
            nes.runFrame();
        }
        int nmis = nes.peek(0x10) | nes.peek(0x11) << 8;
        assertTrue(nmis >= 59 && nmis <= 60, "NMIs " + nmis);
        assertTrue(Math.abs(nes.getFrameRate() - 60.1) < 0.01, "frame rate " + nes.getFrameRate());
        long c = nes.getCycles();
        nes.runFrame();
        long perFrame = nes.getCycles() - c;
        assertTrue(Math.abs(perFrame - 29780) <= 2, "cycles per frame " + perFrame);
    }

    @Test
    public void spriteDmaTakes513Or514Cycles() {
        Nes nes = run("""
                    * = $C000
                RESET ldx #0
                @fill txa
                    sta $0300,x
                    inx
                    bne @fill
                    lda #3
                    sta OAMDMA
                    lda #1
                    sta $10
                @loop jmp @loop
                NMI
                IRQ rti
                """ + VECTORS);
        long before = 0;
        while (nes.peek(0x10) == 0) {
            long c = nes.getCycles();
            nes.getCpu().runNextOpCode();
            if (nes.getCycles() - c > 500) {
                before = nes.getCycles() - c;
            }
        }
        assertTrue(before == 4 + 513 || before == 4 + 514, "STA $4014 with DMA: " + before);
        for (int i = 0; i < 256; i++) {
            assertEquals(i, nes.getPpu().getOam(i));
        }
    }

    // ---- joypads

    @Test
    public void joypadShiftRegister() {
        Nes nes = run("* = $C000\nRESET jmp RESET\nNMI\nIRQ rti\n" + VECTORS);
        nes.setButton(1, Nes.Button.A, true);
        nes.setButton(1, Nes.Button.START, true);
        nes.setButton(1, Nes.Button.LEFT, true);
        nes.setButton(2, Nes.Button.B, true);
        nes.write(0x4016, 1);
        nes.write(0x4016, 0);
        int[] expected = {1, 0, 0, 1, 0, 0, 1, 0, 1, 1};            // after eight reads: 1
        for (int e : expected) {
            assertEquals(e, nes.read(0x4016) & 1);
        }
        assertEquals(0, nes.read(0x4017) & 1);
        assertEquals(1, nes.read(0x4017) & 1);
    }

    // ---- APU

    @Test
    public void apuPulseAndLengthCounter() {
        Nes nes = run("""
                    * = $C000
                RESET lda #$40
                    sta JOY2
                    lda #1
                    sta SND_CHN
                    lda #%10111111
                    sta SQ1_VOL
                    lda #$08
                    sta SQ1_SWEEP
                    lda #$FD
                    sta SQ1_LO
                    lda #$08
                    sta SQ1_HI
                @loop jmp @loop
                NMI
                IRQ rti
                """ + VECTORS);
        nes.runFrame();
        short[] buf = new short[20000];
        nes.readSamples(buf, buf.length);
        for (int i = 0; i < 30; i++) {
            nes.runFrame();
        }
        int n = nes.readSamples(buf, buf.length);
        int crossings = 0;
        for (int i = 1; i < n; i++) {
            if ((buf[i - 1] < 0) != (buf[i] < 0)) {
                crossings++;
            }
        }
        double seconds = n / (double) NesApu.SAMPLE_RATE;
        double hz = crossings / 2.0 / seconds;
        assertTrue(Math.abs(hz - 440) < 8, "tone " + hz + " Hz");
        assertEquals(1, nes.peek(0x4015) & 1);
        nes.write(0x4015, 0);
        assertEquals(0, nes.peek(0x4015) & 1);                     // disabling clears the length
    }

    @Test
    public void apuFrameInterrupt() {
        Nes nes = run("""
                    * = $C000
                RESET lda #0
                    sta JOY2
                    cli
                @loop jmp @loop
                IRQ lda SND_CHN
                    inc $10
                NMI rti
                """ + VECTORS);
        for (int i = 0; i < 60; i++) {
            nes.runFrame();
        }
        int irqs = nes.peek(0x10);
        assertTrue(irqs >= 58 && irqs <= 61, "frame IRQs " + irqs);
    }

    // ---- the example

    @Test
    public void exampleSplitScreenBallAndBeep() throws Exception {
        byte[] image = example();
        assertEquals(16 + 0x4000, image.length);
        Nes nes = new Nes(false);
        nes.insert(Cartridge.read(image));
        for (int i = 0; i < 30; i++) {
            nes.runFrame();
        }
        int[] a = nes.getPicture().clone();
        nes.runFrame();
        int[] b = nes.getPicture();
        for (int i = 0; i < 256 * 44; i++) {
            assertEquals(a[i], b[i], "the title must not move");
        }
        boolean moved = false;
        for (int i = 256 * 50; i < 256 * 220; i++) {
            moved |= a[i] != b[i];
        }
        assertTrue(moved, "the playfield scrolls");
        int yellow = NesPalette.rgb(0x28, 0);
        int titlePixels = 0;
        for (int i = 256 * 16; i < 256 * 24; i++) {
            if (a[i] == yellow) {
                titlePixels++;
            }
        }
        assertTrue(titlePixels > 50, "title pixels " + titlePixels);

        nes.setButton(1, Nes.Button.RIGHT, true);
        for (int i = 0; i < 10; i++) {
            nes.runFrame();
        }
        nes.setButton(1, Nes.Button.RIGHT, false);
        assertEquals(138, nes.peek(0x0207));
        short[] buf = new short[30000];
        nes.readSamples(buf, buf.length);
        nes.setButton(1, Nes.Button.A, true);
        nes.setButton(1, Nes.Button.B, true);
        for (int i = 0; i < 4; i++) {
            nes.runFrame();
        }
        assertEquals(0xFD, nes.getApu().getPeriod(0));
        assertEquals(1, nes.peek(0x0206));                          // the next colour
        int max = 0;
        int n = nes.readSamples(buf, buf.length);
        for (int i = 0; i < n; i++) {
            max = Math.max(max, Math.abs(buf[i]));
        }
        assertTrue(max > 1000, "beep " + max);
        assertTrue(nes.debugState().contains("MMC") || nes.debugState().contains("NROM"), nes.debugState());
    }
}
