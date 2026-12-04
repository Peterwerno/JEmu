/*
 * Copyright (C) 2026 Peter Werno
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
package org.jemu.micro;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Tests for {@link UC2000LcdController}.
 */
class UC2000LcdControllerTest {

    /** One complete scan of the display takes 128 machine cycles. */
    private static final int FRAME = 128;

    private static final int CR = UC2000LcdController.DCTRL_OFFSET;

    @Test
    void characterIsDrawnFromCharset() {
        UC2000LcdController lcd = new UC2000LcdController();
        lcd.writeDDRAMaddr(0, 'H');
        lcd.clock(FRAME);
        for (int y = 0; y < UC2000Charset.HEIGHT; y++) {
            for (int x = 0; x < UC2000Charset.WIDTH; x++) {
                assertEquals(UC2000Charset.dot('H', y, x), lcd.getPixel(x, y));
            }
        }
    }

    @Test
    void writeIncrementsAddressRegister() {
        UC2000LcdController lcd = new UC2000LcdController();
        lcd.setLA(10);
        lcd.writeDDRAM('A');
        lcd.writeDDRAM('B');
        assertEquals(12, lcd.getLA());
        assertEquals("AB", lcd.getText().split("\n")[1].trim());
    }

    @Test
    void blinkingCharacterIsBlankedInFirstPhase() {
        UC2000LcdController lcd = new UC2000LcdController();
        lcd.writeDDRAMaddr(0, 'H');
        lcd.writeDDRAMaddr(UC2000LcdController.DARAM_OFFSET, 1);
        lcd.clock(FRAME);
        for (int y = 0; y < UC2000Charset.HEIGHT; y++) {
            for (int x = 0; x < UC2000Charset.WIDTH; x++) {
                assertEquals(0, lcd.getPixel(x, y));
            }
        }
    }

    @Test
    void testFillSetsAllDots() {
        UC2000LcdController lcd = new UC2000LcdController();
        lcd.writeDDRAMaddr(CR + UC2000LcdController.CR_TEST_FILL, 1);
        for (int y = 0; y < UC2000LcdController.HEIGHT; y++) {
            for (int x = 0; x < UC2000LcdController.WIDTH; x++) {
                assertEquals(1, lcd.getPixel(x, y));
            }
        }
    }

    @Test
    void contrastChangesOpacity() {
        UC2000LcdController lcd = new UC2000LcdController();
        lcd.writeDDRAMaddr(CR + UC2000LcdController.CR_TEST_FILL, 1);
        lcd.writeDDRAMaddr(CR + UC2000LcdController.CR_TEST_FILL, 0);
        double normal = lcd.getPixelOpacity(0, 0);
        lcd.writeDDRAMaddr(CR + UC2000LcdController.CR_CONTRAST_DOWN, 0);
        assertEquals(15, lcd.getContrast());
        assertTrue(lcd.getPixelOpacity(0, 0) < normal);
    }

    @Test
    void clearCharacterRegisters() {
        UC2000LcdController lcd = new UC2000LcdController();
        lcd.writeDDRAMaddr(5, 'X');
        lcd.writeDDRAMaddr(CR + UC2000LcdController.CR_CLEAR_CHAR_REGS, 0);
        assertEquals(0, lcd.getDDRAM(5));
    }

    // --- original firmware ---------------------------------------------

    @Test
    void firmwareDisplayMatchesReferenceEmulator() throws IOException {
        InputStream romStream = getClass().getResourceAsStream("/UC2000.rom");
        assumeTrue(romStream != null, "UC2000.rom not available - skipping firmware test");

        UC2000Memory mem = new UC2000Memory();
        try (romStream) {
            mem.setInternal(romStream);
        }
        UC2000LcdController lcd = new UC2000LcdController();
        SeikoUC2000Hardware cpu = new SeikoUC2000Hardware(mem, lcd, null, null);

        Map<Integer, List<int[]>> keys = new HashMap<>();
        for (String line : readLines("/uc2000/keys.txt")) {
            String[] p = line.trim().split(" ");
            int[] ev = {Integer.parseInt(p[1]), Integer.parseInt(p[2])};
            keys.computeIfAbsent(Integer.parseInt(p[0]), k -> new ArrayList<>()).add(ev);
        }

        Map<Integer, String> golden = new HashMap<>();
        int lastStep = 0;
        for (String line : readLines("/uc2000/golden-lcd.txt")) {
            if (line.startsWith("#")) continue;
            int step = Integer.parseInt(line.substring(0, line.indexOf(' ')));
            golden.put(step, line);
            lastStep = Math.max(lastStep, step);
        }

        for (int step = 1; step <= lastStep; step++) {
            for (int[] ev : keys.getOrDefault(step - 1, List.of())) {
                if (ev[1] == 1) cpu.pressKey(ev[0]); else cpu.releaseKey(ev[0]);
            }
            cpu.runNextOpCode();
            String expected = golden.get(step);
            if (expected != null) {
                assertEquals(expected, state(step, cpu, lcd), "display after step " + step);
            }
        }
    }

    private List<String> readLines(String resource) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(resource);
             BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            return r.lines().filter(l -> !l.isBlank()).toList();
        }
    }

    private static String state(int step, SeikoUC2000Hardware cpu, UC2000LcdController lcd) {
        StringBuilder ctrl = new StringBuilder();
        for (int i = 0; i < UC2000LcdController.DCTRL_COUNT; i++) ctrl.append(Integer.toHexString(lcd.getDCTRL(i)));
        StringBuilder blink = new StringBuilder();
        StringBuilder chars = new StringBuilder();
        for (int i = 0; i < UC2000LcdController.CHAR_COUNT; i++) {
            blink.append(lcd.getDARAM(i));
            chars.append(String.format("%02x", lcd.getDDRAM(i) & 0xFF));
        }
        StringBuilder pixels = new StringBuilder();
        int w = UC2000LcdController.WIDTH;
        int n = w * UC2000LcdController.HEIGHT;
        for (int p = 0; p < n; p += 4) {
            int v = 0;
            for (int j = 0; j < 4 && p + j < n; j++) {
                if (lcd.getPixel((p + j) % w, (p + j) / w) != 0) v |= 1 << j;
            }
            pixels.append(Integer.toHexString(v));
        }
        return String.format("%d %d %02x %d %d %s %s %s %s", step, cpu.getPC(), lcd.getLA(), lcd.getContrast(),
                lcd.getScanCounter(), ctrl, blink, chars, pixels);
    }
}
