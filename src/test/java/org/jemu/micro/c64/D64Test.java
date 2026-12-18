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
package org.jemu.micro.c64;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The .d64 format, and LOAD/SAVE through drive 8 on the C64. */
public class D64Test {

    private static byte[] p(String s) {
        return D64.asciiToPetscii(s);
    }

    @Test
    public void blankDisk() {
        D64 d = D64.blank("TEST DISK", "AB");
        assertEquals(D64.SIZE, d.getImage().length);
        assertEquals(664, d.blocksFree());
        assertEquals("TEST DISK", new String(d.getDiskName()));
        assertEquals("AB 2A", new String(d.getIdLine()));
        assertTrue(d.directory().isEmpty());
    }

    /** Files over several sectors come back byte for byte; blocks are counted. */
    @Test
    public void writeAndRead() {
        D64 d = D64.blank("X", "01");
        byte[] big = new byte[1000];
        for (int i = 0; i < big.length; i++) {
            big[i] = (byte) (i * 7);
        }
        assertTrue(d.write(p("BIG"), 2, big));
        assertTrue(d.write(p("SMALL"), 2, new byte[] {1, 8, 42}));
        List<D64.Entry> dir = d.directory();
        assertEquals(2, dir.size());
        assertEquals("BIG", dir.get(0).name());
        assertEquals(4, dir.get(0).blocks());       // 1000 / 254 = 3.9
        assertEquals("PRG", dir.get(0).typeName());
        assertArrayEquals(big, d.read(dir.get(0)));
        assertArrayEquals(new byte[] {1, 8, 42}, d.read(d.find(p("SM*"))));
        assertEquals(664 - 5, d.blocksFree());
        // the same name again replaces the file
        assertTrue(d.write(p("BIG"), 2, new byte[] {1, 8}));
        assertEquals(2, d.directory().size());
        assertEquals(664 - 2, d.blocksFree());
        // a reloaded image is the same disk
        D64 copy = new D64(d.getImage());
        assertArrayEquals(new byte[] {1, 8}, copy.read(copy.find(p("BIG"))));
    }

    /** More than 8 files: the directory gets another sector. Full disk: write fails. */
    @Test
    public void manyFilesAndFullDisk() {
        D64 d = D64.blank("X", "01");
        for (int i = 0; i < 20; i++) {
            assertTrue(d.write(p("FILE" + i), 2, new byte[] {0, 0x10, (byte) i}));
        }
        assertEquals(20, d.directory().size());
        assertEquals(19, d.read(d.find(p("FILE19")))[2]);
        assertFalse(d.write(p("HUGE"), 2, new byte[700 * 254]));
    }

    @Test
    public void patterns() {
        assertTrue(D64.matches(p("*"), p("ANYTHING")));
        assertTrue(D64.matches(p("GAM?"), p("GAME")));
        assertTrue(D64.matches(p("GA*"), p("GAME")));
        assertFalse(D64.matches(p("GAM"), p("GAME")));
        assertFalse(D64.matches(p("GAMES"), p("GAME")));
    }

    /** SAVE, LOAD"$" (directory), LOAD and RUN, FILE NOT FOUND - typed into BASIC. */
    @Test
    public void basicSaveAndLoad() throws IOException {
        C64 c = C64Test.boot();
        c.setDisk(D64.blank("JEMU TEST", "01"));
        type(c, "10 PRINT\"HALLO VON DISKETTE\"\nSAVE\"HALLO\",8\nNEW\n");
        type(c, "LOAD\"$\",8\nLIST\n");
        String text = c.getScreenText();
        assertTrue(text.contains("0 \"JEMU TEST       \" 01 2A"), text);
        assertTrue(text.contains("1    \"HALLO\"            PRG"), text);
        assertTrue(text.contains("663 BLOCKS FREE."), text);
        type(c, "LOAD\"HAL*\",8\nRUN\nLOAD\"NIX\",8\n");
        text = c.getScreenText();
        assertTrue(text.contains("\nHALLO VON DISKETTE"), text);
        assertTrue(text.contains("?FILE NOT FOUND  ERROR"), text);
        // the KERNAL's own messages, as on a real drive
        String lines = text.replaceAll(" +\n", "\n");
        assertTrue(lines.contains("SEARCHING FOR HAL*\nLOADING\n"), text);
        assertTrue(lines.contains("SEARCHING FOR NIX\n?FILE NOT FOUND"), text);
        assertTrue(c.getDisk().isModified());
    }

    /** ,8,1 loads machine code to its own address; SYS runs it. */
    @Test
    public void loadToOwnAddress() throws IOException {
        C64 c = C64Test.boot();
        D64 d = D64.blank("CODE", "01");
        // C000: INC $D020 / RTS
        d.write(p("BORDER"), 2, new byte[] {0x00, (byte) 0xC0, (byte) 0xEE, 0x20, (byte) 0xD0, 0x60});
        c.setDisk(d);
        type(c, "LOAD\"BORDER\",8,1\n");
        assertEquals(0xEE, c.peekRam(0xC000));
        int border = c.read(0xD020) & 0x0F;
        type(c, "SYS49152\n");
        assertEquals((border + 1) & 0x0F, c.read(0xD020) & 0x0F);
    }

    private static void type(C64 c, String text) {
        c.type(text);
        while (c.isTyping()) {
            c.runFrame();
        }
        C64Test.frames(c, 30);
    }

    /** The demo disk of the Examples menu: three programs that start without an error. */
    @Test
    public void demoDisk() throws IOException {
        byte[] image;
        try (java.io.InputStream in = D64Test.class.getResourceAsStream("/c64-examples/jemu-demos.d64")) {
            assertTrue(in != null, "demo disk missing");
            image = in.readAllBytes();
        }
        D64 d = new D64(image);
        assertEquals(3, d.directory().size());
        for (String name : new String[] {"SPRITES", "MUSIK", "JOYSTICK"}) {
            C64 c = C64Test.boot();
            c.setDisk(d);
            type(c, "LOAD\"" + name + "\",8\nRUN\n");
            C64Test.frames(c, 100);
            assertFalse(c.getScreenText().contains("ERROR"), name + ":\n" + c.getScreenText());
        }
    }

    /**
     * Separator lines in the directory are DEL entries: LOAD"*" takes the
     * first real file, as the 1541 does.
     */
    @Test
    public void starSkipsDelEntries() {
        D64 d = D64.blank("X", "01");
        d.write(p("----------------"), 0, new byte[] {0});       // type 0 = DEL
        d.write(p("GAME"), 2, new byte[] {1, 8, 7});
        assertEquals("GAME", d.find(p("*")).name());
    }

    /**
     * Loaders print LOAD"..." and RUN on the screen and let RETURNs from the
     * keyboard buffer execute them: RUN must be where the cursor lands after
     * the SEARCHING/LOADING lines.
     */
    @Test
    public void loaderTrickWithRun() throws IOException {
        C64 c = C64Test.boot();
        D64 d = D64.blank("X", "01");
        // the game: 10 PRINT "LOADED AND RUN"
        d.write(p("GAME"), 2, new byte[] {0x01, 0x08, 0x15, 0x08, 0x0A, 0x00, (byte) 0x99, 0x22,
            'L', 'O', 'A', 'D', 'E', 'D', ' ', 'A', 'N', 'D', ' ', 'R', 'U', 'N', 0x22, 0, 0, 0});
        c.setDisk(d);
        // clear screen, LOAD line in row 0, RUN in row 5 (below SEARCHING, LOADING, READY.), home, RETURN x 2
        type(c, "Q$=CHR$(34)\nPRINT CHR$(147)\"LOAD\"Q$\"GAME\"Q$\",8\":PRINT:PRINT:PRINT:PRINT:PRINT\"RUN\"\n");
        c.type("\u0013\n\n".replace('\u0013', (char) 0x13));
        while (c.isTyping()) {
            c.runFrame();
        }
        C64Test.frames(c, 50);
        assertTrue(c.getScreenText().contains("\nLOADED AND RUN"), c.getScreenText());
    }
}
