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
package org.jemu.micro.sms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.jemu.micro.asm.AsmResult;
import org.jemu.micro.z80.tools.Z80Asm;
import org.junit.jupiter.api.Test;

/**
 * The Master System: VDP, sound chip, mapper and ports, and JEmu's own
 * example program running on it. No Sega ROM needed.
 */
public class MasterSystemTest {

    static byte[] assemble(String src) {
        AsmResult r = Z80Asm.assemble(src, "test.asm");
        assertTrue(r.isOk(), r.describeProblems());
        return r.getBytes();
    }

    static byte[] example() throws Exception {
        try (InputStream in = MasterSystemTest.class.getResourceAsStream("/sms-examples/jemu.asm")) {
            byte[] image = assemble(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            assertTrue(MasterSystem.fixChecksum(image));
            return image;
        }
    }

    static void reg(SmsVdp v, int r, int value) {
        v.writeControl(value);
        v.writeControl(0x80 | r);
    }

    // ---- VDP

    @Test
    public void vramAndCramPorts() {
        SmsVdp v = new SmsVdp();
        v.writeControl(0x34);
        v.writeControl(0x52);                // write VRAM 1234
        v.writeData(0xAB);
        v.writeData(0xCD);
        assertEquals(0xAB, v.peekVram(0x1234));
        assertEquals(0xCD, v.peekVram(0x1235));
        v.writeControl(0x34);
        v.writeControl(0x12);                // read VRAM 1234: buffered
        assertEquals(0xAB, v.readData());
        assertEquals(0xCD, v.readData());
        v.writeControl(0x05);
        v.writeControl(0xC0);                // CRAM 5
        v.writeData(0x3F);
        assertEquals(0x3F, v.getCram(5));
        assertEquals(0xFFFFFF, SmsVdp.rgb(0x3F) & 0xFFFFFF);
        assertEquals(0xFF0000, SmsVdp.rgb(0x03) & 0xFFFFFF);
        reg(v, 7, 0x0C);
        assertEquals(0x0C, v.getRegister(7));
    }

    @Test
    public void frameAndLineInterrupts() {
        SmsVdp v = new SmsVdp();
        reg(v, 1, 0x20);                     // frame interrupt
        reg(v, 10, 9);                       // line interrupt every 10 lines, still off
        for (int y = 0; y < 193; y++) {
            v.line(y);
            assertFalse(v.irq(), "line " + y);
        }
        v.line(193);
        assertTrue(v.irq());
        assertTrue((v.readStatus() & 0x80) != 0);
        assertFalse(v.irq());                // reading the status acknowledges
        reg(v, 0, 0x14);                     // line interrupts on
        reg(v, 1, 0x00);
        int count = 0;
        for (int y = 0; y < 262; y++) {
            v.line(y);
            if (v.irq()) {
                count++;
                v.readStatus();
            }
        }
        assertEquals(19, count);             // lines 9, 19, ... 189
    }

    @Test
    public void backgroundTileFlipAndPalette() {
        SmsVdp v = new SmsVdp();
        reg(v, 0, 0x04);
        reg(v, 1, 0x40);                     // display on
        reg(v, 2, 0xFF);                     // name table 3800
        // tile 1: the left column in colour 1 (plane 0)
        for (int r = 0; r < 8; r++) {
            v.pokeVram(32 + r * 4, 0x80);
        }
        v.pokeVram(0x3800, 1);               // (0,0): tile 1
        v.pokeVram(0x3802, 1);               // (1,0): tile 1 flipped horizontally, sprite palette
        v.pokeVram(0x3803, 0x0A);
        v.writeControl(0x01);
        v.writeControl(0xC0);
        v.writeData(0x03);                   // colour 1: red
        v.writeControl(0x11);
        v.writeControl(0xC0);
        v.writeData(0x0C);                   // colour 17: green
        v.line(0);
        int[] s = v.getScreen();
        assertEquals(SmsVdp.rgb(0x03), s[0]);
        assertEquals(SmsVdp.rgb(0x00), s[1]);
        assertEquals(SmsVdp.rgb(0x0C), s[15]);
        assertEquals(SmsVdp.rgb(0x00), s[8]);
    }

    @Test
    public void spritesOverflowAndCollision() {
        SmsVdp v = new SmsVdp();
        reg(v, 0, 0x04);
        reg(v, 1, 0x40);
        reg(v, 2, 0xFF);
        reg(v, 5, 0xFF);                     // sprites at 3F00
        reg(v, 6, 0xFB);                     // tiles from 0000
        for (int r = 0; r < 8; r++) {
            v.pokeVram(32 + r * 4, 0xFF);    // tile 1 solid colour 1
        }
        v.writeControl(0x11);
        v.writeControl(0xC0);
        v.writeData(0x30);                   // sprite colour 1: blue
        for (int i = 0; i < 10; i++) {
            v.pokeVram(0x3F00 + i, 49);      // Y = 49: first line 50
            v.pokeVram(0x3F80 + i * 2, 20 + i * 4);
            v.pokeVram(0x3F81 + i * 2, 1);
        }
        v.pokeVram(0x3F0A, 0xD0);
        for (int y = 0; y <= 50; y++) {
            v.line(y);
        }
        int[] s = v.getScreen();
        assertEquals(SmsVdp.rgb(0x30), s[50 * 256 + 20]);
        assertEquals(SmsVdp.rgb(0x30), s[50 * 256 + 20 + 7 * 4 + 7]);   // the eighth
        assertEquals(SmsVdp.rgb(0x00), s[50 * 256 + 20 + 9 * 4 + 7]);   // the ninth is dropped
        int st = v.readStatus();
        assertTrue((st & 0x40) != 0, "overflow");
        assertTrue((st & 0x20) != 0, "collision");
    }

    // ---- sound

    @Test
    public void psgToneAndVolume() {
        Sn76489 p = new Sn76489(MasterSystem.CLOCK_NTSC);
        p.write(0x8E);
        p.write(0x0F);                       // tone 0: period 0FE
        p.write(0x90);                       // volume 0 = loudest
        assertEquals(0xFE, p.getPeriod(0));
        assertEquals(0, p.getVolume(0));
        p.advance(MasterSystem.CLOCK_NTSC / 10);
        short[] buf = new short[8000];
        int n = p.readSamples(buf, buf.length);
        assertTrue(n > 4000);
        int crossings = 0;
        for (int i = 1; i < n; i++) {
            if ((buf[i - 1] < 0) != (buf[i] < 0)) {
                crossings++;
            }
        }
        // 3579545 / 32 / 254 = 440 Hz: 88 sign changes in 0.1 s
        assertTrue(crossings > 80 && crossings < 96, "crossings " + crossings);
        p.write(0x9F);                       // silent
        p.advance(MasterSystem.CLOCK_NTSC / 100);
        n = p.readSamples(buf, buf.length);
        for (int i = n / 2; i < n; i++) {
            assertEquals(0, buf[i]);
        }
    }

    // ---- mapper and ports

    @Test
    public void segaMapperAndCartRam() {
        byte[] image = new byte[8 * 0x4000];
        for (int b = 0; b < 8; b++) {
            image[b * 0x4000 + 0x1000] = (byte) (0x40 + b);
        }
        MasterSystem sms = new MasterSystem(false);
        sms.insert(image);
        assertEquals(0x40, sms.read(0x1000));
        assertEquals(0x41, sms.read(0x5000));
        assertEquals(0x42, sms.read(0x9000));
        sms.write(0xFFFF, 5);
        assertEquals(0x45, sms.read(0x9000));
        sms.write(0xFFFE, 7);
        assertEquals(0x47, sms.read(0x5000));
        sms.write(0xC123, 0x99);
        assertEquals(0x99, sms.read(0xE123));   // RAM mirrored
        sms.write(0xFFFC, 0x08);                 // cart RAM in slot 2
        sms.write(0x8010, 0x5A);
        assertEquals(0x5A, sms.read(0x8010));
        assertTrue(sms.isCartRamUsed());
        sms.write(0xFFFC, 0x00);
        assertEquals(0x45, sms.read(0x9000));
    }

    @Test
    public void joypadAndCounters() {
        MasterSystem sms = new MasterSystem(false);
        sms.insert(new byte[0x8000]);
        assertEquals(0xFF, sms.in(0xDC));
        sms.setButton(1, MasterSystem.Button.LEFT, true);
        sms.setButton(1, MasterSystem.Button.BUTTON_1, true);
        assertEquals(0xFF & ~0x04 & ~0x10, sms.in(0xDC));
        sms.setButton(2, MasterSystem.Button.UP, true);
        assertEquals(0, sms.in(0xDC) & 0x40);
        sms.setButton(2, MasterSystem.Button.BUTTON_2, true);
        assertEquals(0, sms.in(0xDD) & 0x08);
        sms.releaseAll();
        assertEquals(0xFF, sms.in(0xDC));
        sms.runFrame();
        int v1 = sms.in(0x7E);
        sms.runFrame();
        assertEquals(v1, sms.in(0x7E));         // the same place in each frame
    }

    @Test
    public void checksumAndHeader() throws Exception {
        byte[] image = example();
        assertEquals(0x8000, image.length);
        int sum = 0;
        for (int i = 0; i < 0x7FF0; i++) {
            sum += image[i] & 0xFF;
        }
        assertEquals(sum & 0xFFFF, (image[0x7FFA] & 0xFF) | (image[0x7FFB] & 0xFF) << 8);
        MasterSystem sms = new MasterSystem(false);
        sms.insert(image);
        assertTrue(sms.getHeaderRegion().contains("Export"), sms.getHeaderRegion());
        assertFalse(MasterSystem.fixChecksum(new byte[0x8000]));
    }

    // ---- the example program

    @Test
    public void exampleRuns() throws Exception {
        MasterSystem sms = new MasterSystem(false);
        sms.insert(example());
        for (int i = 0; i < 30; i++) {
            sms.runFrame();
        }
        SmsVdp v = sms.getVdp();
        assertEquals(0xE0, v.getRegister(1) & 0xE0);
        int[] pic = sms.getPicture();
        // the title (in yellow) in the top rows, the background below it
        int yellow = SmsVdp.rgb(0x0F);
        int found = 0;
        for (int i = 0; i < 256 * 8; i++) {
            if (pic[i] == yellow) {
                found++;
            }
        }
        assertTrue(found > 100, "title pixels " + found);
        // the ball at 120/100+1
        assertEquals(SmsVdp.rgb(0x0F), pic[101 * 256 + 122]);
        // the background scrolls, the title does not
        int scroll = v.getRegister(8);
        sms.runFrame();
        assertEquals((scroll - 1) & 0xFF, v.getRegister(8));
        int[] pic2 = sms.getPicture();
        for (int i = 0; i < 256 * 16; i++) {
            assertEquals(pic[i], pic2[i]);
        }
    }

    @Test
    public void exampleJoypadAndBeep() throws Exception {
        MasterSystem sms = new MasterSystem(false);
        sms.insert(example());
        for (int i = 0; i < 20; i++) {
            sms.runFrame();                  // clearing the video RAM takes 12 frames
        }
        sms.setButton(1, MasterSystem.Button.RIGHT, true);
        for (int i = 0; i < 10; i++) {
            sms.runFrame();
        }
        assertEquals(130, sms.peek(0xC002));
        sms.setButton(1, MasterSystem.Button.RIGHT, false);
        short[] buf = new short[20000];
        sms.readSamples(buf, buf.length);
        sms.setButton(1, MasterSystem.Button.BUTTON_1, true);
        for (int i = 0; i < 3; i++) {
            sms.runFrame();
        }
        assertEquals(0xFE, sms.getPsg().getPeriod(0));
        int n = sms.readSamples(buf, buf.length);
        int max = 0;
        for (int i = 0; i < n; i++) {
            max = Math.max(max, Math.abs(buf[i]));
        }
        assertTrue(max > 1000, "beep " + max);
        sms.setButton(1, MasterSystem.Button.BUTTON_2, true);
        sms.runFrame();
        assertEquals(1, sms.getVdp().getRegister(1) & 1);   // zoomed
    }
}
