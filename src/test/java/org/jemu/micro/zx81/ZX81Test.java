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
package org.jemu.micro.zx81;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import org.jemu.micro.zx81.ZX81.Key;
import org.junit.jupiter.api.Test;

/**
 * Tests of the ZX81 with its ROM (src/main/resources/zx81.rom or
 * zx81.editionN.rom; skipped if there is none).
 */
public class ZX81Test {

    private static byte[] rom() throws IOException {
        for (String name : new String[] {"/zx81.rom", "/zx81.edition2.rom", "/zx81.edition3.rom",
            "/zx81.edition1.rom"}) {
            try (InputStream in = ZX81Test.class.getResourceAsStream(name)) {
                if (in != null) {
                    return in.readAllBytes();
                }
            }
        }
        assumeTrue(false, "no ZX81 ROM in src/main/resources - skipping");
        return null;
    }

    private static ZX81 booted() throws IOException {
        ZX81 zx = new ZX81(rom(), 16);
        zx.run(4L * ZX81.CLOCK);
        return zx;
    }

    /** Types text: letters, digits, space, '"' and '\n' (ENTER), then waits 2 s. */
    private static void type(ZX81 zx, String text) {
        List<Key[]> keys = new ArrayList<>();
        for (char ch : text.toCharArray()) {
            if (ch == '"') {
                keys.add(new Key[] {Key.SHIFT, Key.P});
            } else if (ch == '\n') {
                keys.add(new Key[] {Key.ENTER});
            } else if (ch == ',') {
                keys.add(new Key[] {Key.SHIFT, Key.DOT});
            } else if (ch == ' ') {
                keys.add(new Key[] {Key.SPACE});
            } else if (Character.isDigit(ch)) {
                keys.add(new Key[] {Key.valueOf("N" + ch)});
            } else {
                keys.add(new Key[] {Key.valueOf(String.valueOf(ch))});
            }
        }
        zx.type(keys, null);
        while (zx.isTyping()) {
            zx.runFrame();
        }
        zx.run(2L * ZX81.CLOCK);
    }

    private static String screen(ZX81 zx) {
        return ZX81Charset.screenText(zx).replaceAll("(?m) +$", "").trim();
    }

    @Test
    public void bootsAndShowsTheCursor() throws IOException {
        ZX81 zx = booted();
        assertTrue(zx.isNmiEnabled(), "SLOW mode");
        assertEquals("K", screen(zx));
        long frames = zx.getFrames();
        zx.run(ZX81.CLOCK);
        long perSecond = zx.getFrames() - frames;
        assertTrue(perSecond >= 49 && perSecond <= 52, perSecond + " frames per second");

        // the inverse K is drawn in the bottom line, left
        int[] px = new int[ZX81.SCREEN_WIDTH * ZX81.SCREEN_HEIGHT];
        zx.getScreen(px);
        int black = 0;
        for (int y = 24 + 23 * 8; y < 24 + 24 * 8; y++) {
            for (int x = 32; x < 40; x++) {
                if (px[y * ZX81.SCREEN_WIDTH + x] == ZX81.BLACK) {
                    black++;
                }
            }
        }
        assertTrue(black > 30, "cursor at the start of the bottom line: " + black);
    }

    @Test
    public void basicProgramRuns() throws IOException {
        ZX81 zx = booted();
        type(zx, "10P\"HELLO\"\n");      // 10 PRINT "HELLO" (P = PRINT)
        assertTrue(screen(zx).startsWith("10>PRINT \"HELLO\""), screen(zx));
        type(zx, "R\n");                 // RUN
        assertTrue(screen(zx).startsWith("HELLO"), screen(zx));
        assertTrue(screen(zx).endsWith("0/10"), screen(zx));
    }

    @Test
    public void saveAndLoadThroughTheTape() throws IOException {
        ZX81 zx = booted();
        type(zx, "10P\"TAPE\"\n");
        zx.startRecording();
        type(zx, "S\"X\"\n");             // SAVE "X"
        long start = zx.getCpu().getTStates();
        while (!zx.getRecorder().isFinished(zx.getCpu().getTStates())
                && zx.getCpu().getTStates() - start < 60L * ZX81.CLOCK) {
            zx.runFrame();
        }
        ZX81Tape.Recorder recorded = zx.stopRecording();
        assertArrayEquals(new byte[] {(byte) ZX81Charset.fromAscii('X')}, recorded.getName());
        byte[] program = recorded.getProgram();
        int eLine = (program[11] & 0xFF) | ((program[12] & 0xFF) << 8);
        assertEquals(eLine - 0x4009, program.length);

        ZX81 other = booted();
        other.loadProgram("X", program);
        start = other.getCpu().getTStates();
        while ((other.isTyping() || other.getTape() != null)
                && other.getCpu().getTStates() - start < 60L * ZX81.CLOCK) {
            other.runFrame();
        }
        other.run(2L * ZX81.CLOCK);
        assertEquals("0/0", screen(other));
        type(other, "R\n");
        assertTrue(screen(other).startsWith("TAPE"), screen(other));
    }

    @Test
    public void fastModeHasNoPicture() throws IOException {
        ZX81 zx = booted();
        type(zx, "10G10\n");             // 10 GOTO 10
        zx.type(List.of(new Key[] {Key.SHIFT, Key.F}, new Key[] {Key.ENTER}), null); // FAST
        while (zx.isTyping()) {
            zx.runFrame();
        }
        zx.run(ZX81.CLOCK);
        assertFalse(zx.isNmiEnabled());
        type(zx, "R\n");                 // RUN: endless loop in FAST mode
        zx.run(ZX81.CLOCK);
        assertTrue(zx.hasNoSignal());
    }

    @Test
    public void plottedPointIsAClean4x4Block() throws IOException {
        ZX81 zx = booted();
        type(zx, "Q10,20\n");            // PLOT 10,20
        int[] px = new int[ZX81.SCREEN_WIDTH * ZX81.SCREEN_HEIGHT];
        zx.getScreen(px);
        // the text area starts at (32, 24); PLOT x,y is 4x4 pixels at
        // column x, counted from the bottom of the 44 rows
        int left = 32 + 10 * 4;
        int top = 24 + (43 - 20) * 4;
        int black = 0;
        for (int y = 0; y < ZX81.SCREEN_HEIGHT - 40; y++) {
            for (int x = 0; x < ZX81.SCREEN_WIDTH; x++) {
                if (px[y * ZX81.SCREEN_WIDTH + x] == ZX81.BLACK) {
                    black++;
                    assertTrue(x >= left && x < left + 4 && y >= top && y < top + 4,
                            "black pixel outside the block at " + x + "," + y);
                }
            }
        }
        assertEquals(16, black);
    }

    @Test
    public void charset() {
        assertEquals(38, ZX81Charset.fromAscii('A'));
        assertEquals(28, ZX81Charset.fromAscii('0'));
        assertEquals(0, ZX81Charset.fromAscii(' '));
        assertEquals('"', ZX81Charset.toAscii(11));
        assertEquals('Z', ZX81Charset.toAscii(63 + 128));
    }
}
