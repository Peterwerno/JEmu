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
package org.jemu.micro.uc2000;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jemu.micro.SyntaxErrorException;
import org.jemu.micro.uc2000.tools.UC2000Asm;
import org.jemu.micro.uc2000.tools.UC2000Assembler;
import org.jemu.micro.uc2000.tools.UC2000Disassembler;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link UC2000Watch}: uploading applications through the
 * emulated TRANSMIT interface. Requires UC2000.rom (skipped otherwise).
 */
class UC2000WatchTest {

    /** {resource, text shown in the MODE cycle after the upload} */
    private static final String[][] APPS = {
        {"/tetris.bin", "TETRIS"},
        {"/race.bin", "RACE"},
        {"/card.bin", "30 CARDS"},
        {"/hit.bin", "HIT GAME"},
        {"/amida.bin", "AMIDA KUJI"},
        {"/sched.bin", "* 1- 1 SUN"},
        {"/platformer.bin", "START"},
        {"/invaders.bin", "INVADERS"},
        {"/connect4.bin", "GEWINNT"},
        {"/mines.bin", "MINENSUCHE"},
        {"/ships.bin", "SCHIFFE"},
        {"/mastermind.bin", "MASTERMIND"},
        {"/lights.bin", "LIGHTS OUT"},
        {"/frog.bin", "FROSCH"},
        {"/hangman.bin", "GALGEN"},
        {"/echo.bin", "ECHO"},
        {"/reversi.bin", "REVERSI"},
        {"/snake.bin", "SNAKE"},
        {"/blackjack.bin", "17 UND 4"},
        {"/backgammon.bin", "BACKGAMMON"},
        {"/breakout.bin", "BREAKOUT"},
        {"/kniffel.bin", "KNIFFEL"},
        {"/flappy.bin", "FLATTER"},
        {"/dino.bin", "DINO-LAUF"},
        {"/hanoi.bin", "HANOI"},
        {"/racer.bin", "AUTORENNEN"},
    };

    private UC2000Watch watch() throws IOException {
        UC2000Watch watch = UC2000Watch.fromClasspath(null);
        assumeTrue(watch != null, "UC2000.rom not available - skipping");
        return watch;
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = UC2000WatchTest.class.getResourceAsStream(name)) {
            return in.readAllBytes();
        }
    }

    private static void press(UC2000Watch watch, int key) {
        watch.pressKey(key);
        watch.runSeconds(0.1);
        watch.releaseKey(key);
        watch.runSeconds(1);
    }

    private static void finishUpload(UC2000Watch watch) {
        while (watch.isBusy()) {
            watch.step();
        }
        watch.runSeconds(1);
    }

    @Test
    void uploadedApplicationsAppearAndStart() throws IOException {
        for (String[] app : APPS) {
            UC2000Watch watch = watch();
            List<String> status = new ArrayList<>();
            watch.setStatusListener(status::add);
            watch.runSeconds(2);

            byte[] image = resource(app[0]);
            watch.upload(image, app[0]);
            finishUpload(watch);

            for (int i = 0; i < image.length; i++) {
                assertEquals(image[i] & 0xFF, watch.getMemory().readByte(0x1800 + i), app[0] + " byte " + i);
            }
            assertTrue(status.get(status.size() - 1).contains("uploaded"));

            press(watch, UC2000Cpu.KEY_MODE);
            assertTrue(watch.getLcd().getText().contains(app[1]),
                    app[0] + ": expected '" + app[1] + "' but display shows\n" + watch.getLcd().getText());

            press(watch, UC2000Cpu.KEY_RIGHT);
            boolean runsApplication = false;
            long end = watch.getMachineCycles() + UC2000Watch.MCYCLES_PER_SECOND;
            while (watch.getMachineCycles() < end) {
                watch.step();
                runsApplication |= watch.getCpu().getPC() >= 0xC00;   // RAM starts at word 0xC00
            }
            assertTrue(runsApplication, app[0] + " did not start");
        }
    }

    @Test
    void withoutApplicationCommandDataIsMemo() throws IOException {
        // sanity check of the protocol: an upload is shown as application only
        // because of the 0x11 0x18 command, otherwise MODE shows MEMO
        UC2000Watch watch = watch();
        watch.runSeconds(2);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("MEMO"));
    }

    @Test
    void uploadWorksFromOtherModes() throws IOException {
        UC2000Watch watch = watch();
        List<String> status = new ArrayList<>();
        watch.setStatusListener(status::add);
        watch.runSeconds(2);
        press(watch, UC2000Cpu.KEY_MODE);
        press(watch, UC2000Cpu.KEY_MODE);
        press(watch, UC2000Cpu.KEY_MODE);       // alarm setting
        watch.upload(resource("/tetris.bin"), "tetris");
        finishUpload(watch);
        assertTrue(status.get(status.size() - 1).contains("uploaded"), String.join(" / ", status));
    }

    @Test
    void uploadIsAbortedWhileApplicationRuns() throws IOException {
        UC2000Watch watch = watch();
        List<String> status = new ArrayList<>();
        watch.setStatusListener(status::add);
        watch.runSeconds(2);
        byte[] hit = resource("/hit.bin");
        watch.upload(hit, "hit");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);       // HIT GAME
        press(watch, UC2000Cpu.KEY_RIGHT);      // start
        press(watch, UC2000Cpu.KEY_RIGHT);      // READY? -> play
        status.clear();
        watch.upload(hit, "hit");
        finishUpload(watch);
        assertTrue(status.get(status.size() - 1).contains("failed"), String.join(" / ", status));
    }

    @Test
    void facePackAddsWatchFaces() throws IOException {
        UC2000Watch watch = watch();
        watch.runSeconds(2);
        watch.upload(resource("/facepack.bin"), "facepack");
        finishUpload(watch);
        for (int i = 0; i < 4; i++) {
            press(watch, UC2000Cpu.KEY_MODE);   // alarm, stopwatch, time, face pack
        }
        String face = watch.getLcd().getText();
        assertTrue(face.contains("JAN"), face);

        // SELECT held + MODE switches to the next face
        watch.pressKey(UC2000Cpu.KEY_RIGHT);
        press(watch, UC2000Cpu.KEY_MODE);
        watch.releaseKey(UC2000Cpu.KEY_RIGHT);
        watch.runSeconds(1);
        assertTrue(!watch.getLcd().getText().equals(face), "face did not change");
    }

    @Test
    void graphicModeDemoRuns() throws IOException {
        UC2000Watch watch = watch();
        watch.runSeconds(2);
        watch.upload(resource("/graphicmode.bin"), "graphicmode");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);
        press(watch, UC2000Cpu.KEY_RIGHT);
        boolean inApplication = false;
        long end = watch.getMachineCycles() + UC2000Watch.MCYCLES_PER_SECOND;
        while (watch.getMachineCycles() < end) {
            watch.step();
            inApplication |= watch.getCpu().getPC() >= 0xC00;
        }
        assertTrue(inApplication, "not running in application RAM");
        int dots = 0;
        for (int y = 0; y < UC2000LcdController.HEIGHT; y++) {
            for (int x = 0; x < UC2000LcdController.WIDTH; x++) {
                dots += watch.getLcd().getPixel(x, y);
            }
        }
        assertTrue(dots > 100, "picture expected, only " + dots + " dots set");
    }

    @Test
    void contrastCanBeChanged() throws IOException {
        UC2000Watch watch = watch();
        watch.runSeconds(2);
        int initial = watch.getLcd().getContrast();
        watch.adjustContrast(3);
        finishUpload(watch);
        assertEquals(initial + 3, watch.getLcd().getContrast());
        watch.adjustContrast(-5);
        finishUpload(watch);
        assertEquals(initial - 2, watch.getLcd().getContrast());
        assertTrue(watch.getLcd().getText().contains("SUNDAY"), "back to the time display expected");
    }

    @Test
    void spaceInvadersPlays() throws IOException {
        UC2000Watch watch = watch();
        watch.runSeconds(2);
        watch.upload(resource("/invaders.bin"), "invaders");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("SPACE"), watch.getLcd().getText());
        press(watch, UC2000Cpu.KEY_RIGHT);
        assertTrue(watch.getLcd().getText().contains("WAVE 1"), watch.getLcd().getText());

        // play: keep the cannon under the next invader and fire
        UC2000Cpu cpu = watch.getCpu();
        boolean scored = false;
        long end = watch.getMachineCycles() + 20L * UC2000Watch.MCYCLES_PER_SECOND;
        while (watch.getMachineCycles() < end && !scored) {
            watch.runSeconds(1 / 16.0);
            int formX = cpu.getGR(3, 10);
            int alive = cpu.getGR(3, 8) | cpu.getGR(3, 9);
            int playerX = cpu.getGR(3, 16);
            int target = -1;
            for (int k = 0; k < 4 && target < 0; k++) {
                if ((alive >> k & 1) != 0) target = formX + 2 * k;
            }
            watch.releaseKey(UC2000Cpu.KEY_LEFT);
            watch.releaseKey(UC2000Cpu.KEY_RIGHT);
            watch.releaseKey(UC2000Cpu.KEY_TRANSMIT);
            if (target < playerX) watch.pressKey(UC2000Cpu.KEY_LEFT);
            else if (target > playerX) watch.pressKey(UC2000Cpu.KEY_RIGHT);
            else watch.pressKey(UC2000Cpu.KEY_TRANSMIT);
            scored = cpu.getGR(3, 24) > 0;      // score (in tens)
        }
        assertTrue(scored, "no invader hit within 20 seconds");

        // MODE leaves the game and returns to the watch modes
        watch.releaseKey(UC2000Cpu.KEY_LEFT);
        watch.releaseKey(UC2000Cpu.KEY_RIGHT);
        watch.releaseKey(UC2000Cpu.KEY_TRANSMIT);
        watch.runSeconds(0.2);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("ALARM"), watch.getLcd().getText());
    }

    /** Value of a cell of the Vier gewinnt board (0 empty, 1, 2). */
    private static int connect4Cell(UC2000Watch watch, int row, int col) {
        return watch.getMemory().readByte(0x1800 + 0x7C0 + (row + 1) * 8 + col) & 0x0F;
    }

    private UC2000Watch startConnect4(int modeKey) throws IOException {
        UC2000Watch watch = watch();
        watch.runSeconds(2);
        watch.upload(resource("/connect4.bin"), "connect4");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);       // title
        press(watch, modeKey);
        watch.runSeconds(1);
        return watch;
    }

    @Test
    void connect4TwoPlayersVerticalWin() throws IOException {
        UC2000Watch watch = startConnect4(UC2000Cpu.KEY_RIGHT);
        // player 1 in column 3, player 2 in column 4, alternating
        for (int i = 0; i < 4; i++) {
            press(watch, UC2000Cpu.KEY_TRANSMIT);            // player 1, column 3
            watch.runSeconds(1);
            if (i == 3) break;
            press(watch, UC2000Cpu.KEY_RIGHT);
            press(watch, UC2000Cpu.KEY_TRANSMIT);            // player 2, column 4
            watch.runSeconds(1);
            press(watch, UC2000Cpu.KEY_LEFT);
        }
        for (int r = 2; r < 6; r++) {
            assertEquals(1, connect4Cell(watch, r, 3), "row " + r);
        }
        watch.runSeconds(4);
        String text = watch.getLcd().getText();
        assertTrue(text.contains("SPIELER 1") && text.contains("GEWINNT!") && text.contains("1:0"), text);
    }

    @Test
    void connect4WatchAnswersAndBlocks() throws IOException {
        UC2000Watch watch = startConnect4(UC2000Cpu.KEY_LEFT);
        // three discs of the player in column 3: the watch has to block on top
        int watchDiscs = 0;
        for (int i = 0; i < 3; i++) {
            press(watch, UC2000Cpu.KEY_TRANSMIT);
            watch.runSeconds(5);                                       // the watch moves
            // move the cursor back to column 3 if the watch moved it
            int cursor = watch.getCpu().getGR(3, 26);
            for (; cursor > 3; cursor--) press(watch, UC2000Cpu.KEY_LEFT);
            for (; cursor < 3; cursor++) press(watch, UC2000Cpu.KEY_RIGHT);
        }
        for (int r = 0; r < 6; r++) {
            for (int c = 0; c < 7; c++) {
                if (connect4Cell(watch, r, c) == 2) watchDiscs++;
            }
        }
        assertEquals(3, watchDiscs, "the watch made a move every time");
        // three discs of player 1 in column 3? then the watch must have blocked above
        if (connect4Cell(watch, 5, 3) == 1 && connect4Cell(watch, 4, 3) == 1 && connect4Cell(watch, 3, 3) == 1) {
            assertEquals(2, connect4Cell(watch, 2, 3), "watch blocks the vertical four");
        }
    }

    /** Minensuche: content (low nibble) and state (high nibble) of a cell. */
    private static int minesCell(UC2000Watch watch, int row, int col) {
        return watch.getMemory().readByte(0x1800 + 0x700 + (row + 1) * 16 + col + 1);
    }

    private static void minesMoveTo(UC2000Watch watch, int col, int row) {
        UC2000Cpu cpu = watch.getCpu();
        while (cpu.getGR(3, 16) != col) {
            press(watch, UC2000Cpu.KEY_LEFT, 0.15);
        }
        while (cpu.getGR(3, 17) != row) {
            press(watch, UC2000Cpu.KEY_RIGHT, 0.15);
        }
    }

    private static void press(UC2000Watch watch, int key, double after) {
        watch.pressKey(key);
        watch.runSeconds(0.1);
        watch.releaseKey(key);
        watch.runSeconds(after);
    }

    private UC2000Watch startMines() throws IOException {
        UC2000Watch watch = watch();
        watch.runSeconds(2);
        watch.upload(resource("/mines.bin"), "mines");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);       // title
        press(watch, UC2000Cpu.KEY_RIGHT);      // start with 6 mines
        press(watch, UC2000Cpu.KEY_TRANSMIT);   // first move: always safe
        watch.runSeconds(1);
        return watch;
    }

    @Test
    void minesweeperFirstMoveIsSafeAndFieldIsConsistent() throws IOException {
        UC2000Watch watch = startMines();
        int mines = 0;
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 10; c++) {
                int cell = minesCell(watch, r, c);
                if ((cell & 0x0F) == 9) {
                    mines++;
                    continue;
                }
                int count = 0;                              // check the neighbour counts
                for (int dr = -1; dr <= 1; dr++) {
                    for (int dc = -1; dc <= 1; dc++) {
                        int rr = r + dr;
                        int cc = c + dc;
                        if (rr >= 0 && rr < 4 && cc >= 0 && cc < 10 && (minesCell(watch, rr, cc) & 0x0F) == 9) {
                            count++;
                        }
                    }
                }
                assertEquals(count, cell & 0x0F, "count at " + r + "/" + c);
            }
        }
        assertEquals(6, mines);
        assertEquals(0x20, minesCell(watch, 1, 4) & 0xF0, "cursor cell uncovered");
        assertTrue((minesCell(watch, 1, 4) & 0x0F) == 0, "no mine next to the first move");
    }

    @Test
    void minesweeperWinAndLose() throws IOException {
        UC2000Watch watch = startMines();
        // flag one mine with a long press, then uncover all safe cells
        boolean flagged = false;
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 10; c++) {
                int cell = minesCell(watch, r, c);
                if (!flagged && (cell & 0x0F) == 9) {
                    minesMoveTo(watch, c, r);
                    watch.pressKey(UC2000Cpu.KEY_TRANSMIT);
                    watch.runSeconds(0.8);
                    watch.releaseKey(UC2000Cpu.KEY_TRANSMIT);
                    watch.runSeconds(0.4);
                    assertEquals(0x10, minesCell(watch, r, c) & 0xF0, "flag set");
                    flagged = true;
                }
            }
        }
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 10; c++) {
                int cell = minesCell(watch, r, c);
                if ((cell & 0x0F) != 9 && (cell & 0xF0) == 0) {
                    minesMoveTo(watch, c, r);
                    press(watch, UC2000Cpu.KEY_TRANSMIT, 0.5);
                }
            }
        }
        watch.runSeconds(4);
        assertTrue(watch.getLcd().getText().contains("GEWONNEN"), watch.getLcd().getText());

        // next game: step on a mine
        press(watch, UC2000Cpu.KEY_RIGHT, 1);
        press(watch, UC2000Cpu.KEY_TRANSMIT, 1);
        outer:
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 10; c++) {
                if ((minesCell(watch, r, c) & 0x0F) == 9) {
                    minesMoveTo(watch, c, r);
                    press(watch, UC2000Cpu.KEY_TRANSMIT, 0.3);
                    break outer;
                }
            }
        }
        watch.runSeconds(5);
        assertTrue(watch.getLcd().getText().contains("VERLOREN"), watch.getLcd().getText());
    }

    /** Schiffe versenken: cell of the own (grid 0) or the watch's (grid 1) sea. */
    private static int shipsCell(UC2000Watch watch, int grid, int row, int col) {
        return watch.getMemory().readByte(0x1800 + (grid == 0 ? 0x780 : 0x7C0) + row * 8 + col);
    }

    private UC2000Watch startShips() throws IOException {
        UC2000Watch watch = watch();
        watch.runSeconds(2);
        watch.upload(resource("/ships.bin"), "ships");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);       // title
        press(watch, UC2000Cpu.KEY_RIGHT);      // start
        watch.runSeconds(4);                              // place the fleets, draw both seas
        return watch;
    }

    @Test
    void battleshipFleetsArePlacedCorrectly() throws IOException {
        UC2000Watch watch = startShips();
        for (int grid = 0; grid < 2; grid++) {
            int[] lengths = {0, 4, 3, 2, 2};
            for (int ship = 1; ship <= 4; ship++) {
                int minR = 8, maxR = -1, minC = 8, maxC = -1, cells = 0;
                for (int r = 0; r < 8; r++) {
                    for (int c = 0; c < 8; c++) {
                        int cell = shipsCell(watch, grid, r, c);
                        assertEquals(0, cell >> 4, "nothing shot yet");
                        if ((cell & 0x0F) == ship) {
                            cells++;
                            minR = Math.min(minR, r);
                            maxR = Math.max(maxR, r);
                            minC = Math.min(minC, c);
                            maxC = Math.max(maxC, c);
                        }
                    }
                }
                assertEquals(lengths[ship], cells, "ship " + ship + " in sea " + grid);
                assertTrue((minR == maxR && maxC - minC + 1 == cells) || (minC == maxC && maxR - minR + 1 == cells),
                        "ship " + ship + " is a straight line");
            }
        }
    }

    @Test
    void battleshipPlayerWinsAndWatchShoots() throws IOException {
        UC2000Watch watch = startShips();
        UC2000Cpu cpu = watch.getCpu();
        int shots = 0;
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                if ((shipsCell(watch, 1, r, c) & 0x0F) == 0) {
                    continue;
                }
                while (cpu.getGR(3, 23) != c) {
                    press(watch, UC2000Cpu.KEY_LEFT, 0.3);
                }
                while (cpu.getGR(3, 22) != r) {
                    press(watch, UC2000Cpu.KEY_RIGHT, 0.3);
                }
                press(watch, UC2000Cpu.KEY_TRANSMIT, 3);
                shots++;
                assertEquals(1, shipsCell(watch, 1, r, c) >> 4, "shot registered");
            }
        }
        watch.runSeconds(6);
        assertTrue(watch.getLcd().getText().contains("GEWONNEN"), watch.getLcd().getText());
        assertTrue(watch.getLcd().getText().contains("11"), watch.getLcd().getText());
        int watchShots = 0;
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                watchShots += shipsCell(watch, 0, r, c) >> 4;
            }
        }
        assertEquals(shots - 1, watchShots, "the watch answered every shot but the last");
    }

    /** Mastermind: digit i of the secret code (RD4..RD7) and of the guess (RC0..RC3). */
    private static int mastermindCode(UC2000Watch watch, int i) {
        return watch.getCpu().getGR(3, 28 + i);
    }

    private static int mastermindHistory(UC2000Watch watch, int tryNo, int i) {
        return watch.getMemory().readByte(0x1800 + 0x700 + tryNo * 8 + i);
    }

    private static void mastermindEnter(UC2000Watch watch, int[] digits) {
        UC2000Cpu cpu = watch.getCpu();
        for (int i = 0; i < 4; i++) {
            while (cpu.getGR(3, 20) != i) {
                press(watch, UC2000Cpu.KEY_LEFT, 0.15);
            }
            while (cpu.getGR(3, 16 + i) != digits[i]) {
                press(watch, UC2000Cpu.KEY_RIGHT, 0.2);
            }
        }
        press(watch, UC2000Cpu.KEY_TRANSMIT, 0.8);
    }

    /** {right place, right digit on a wrong place} */
    private static int[] mastermindScore(int[] guess, int[] code) {
        int black = 0;
        int[] g = new int[10];
        int[] c = new int[10];
        for (int i = 0; i < 4; i++) {
            if (guess[i] == code[i]) {
                black++;
            } else {
                g[guess[i]]++;
                c[code[i]]++;
            }
        }
        int white = 0;
        for (int v = 0; v < 10; v++) {
            white += Math.min(g[v], c[v]);
        }
        return new int[] {black, white};
    }

    private UC2000Watch startMastermind() throws IOException {
        UC2000Watch watch = watch();
        watch.runSeconds(2);
        watch.upload(resource("/mastermind.bin"), "mastermind");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);       // title
        press(watch, UC2000Cpu.KEY_RIGHT);      // start with 6 digits
        return watch;
    }

    @Test
    void mastermindScoresAndIsSolved() throws IOException {
        UC2000Watch watch = startMastermind();
        int[] code = new int[4];
        for (int i = 0; i < 4; i++) {
            code[i] = mastermindCode(watch, i);
            assertTrue(code[i] >= 1 && code[i] <= 6, "code digit " + code[i]);
        }
        int[][] guesses = {{1, 2, 3, 4}, {code[3], code[2], code[1], code[0]}, {code[0], code[0], 5, 6}};
        for (int t = 0; t < guesses.length; t++) {
            if (java.util.Arrays.equals(guesses[t], code)) {
                continue;
            }
            mastermindEnter(watch, guesses[t]);
            int[] score = mastermindScore(guesses[t], code);
            assertEquals(score[0], mastermindHistory(watch, t, 4), "right place, try " + t);
            assertEquals(score[1], mastermindHistory(watch, t, 5), "wrong place, try " + t);
        }
        mastermindEnter(watch, code);
        watch.runSeconds(5);
        assertTrue(watch.getLcd().getText().contains("GELOEST"), watch.getLcd().getText());
    }

    @Test
    void mastermindIsLostAfterTenTries() throws IOException {
        UC2000Watch watch = startMastermind();
        int[] code = new int[4];
        for (int i = 0; i < 4; i++) {
            code[i] = mastermindCode(watch, i);
        }
        int[] wrong = {code[0] % 6 + 1, code[1], code[2], code[3]};
        for (int t = 0; t < 10; t++) {
            mastermindEnter(watch, wrong);
        }
        watch.runSeconds(5);
        String text = watch.getLcd().getText();
        assertTrue(text.contains("VERLOREN"), text);
        assertTrue(text.contains("" + code[0] + code[1] + code[2] + code[3]), "code shown: " + text);
    }

    /** Lights Out: the lights as a bit mask, bit row * 5 + col. */
    private static int lightsGrid(UC2000Watch watch) {
        int mask = 0;
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 5; c++) {
                if ((watch.getMemory().readByte(0x1800 + 0x700 + (r + 1) * 16 + c + 1) & 0x0F) == 1) {
                    mask |= 1 << (r * 5 + c);
                }
            }
        }
        return mask;
    }

    private static int lightsPressMask(int i) {
        int r = i / 5;
        int c = i % 5;
        int mask = 1 << i;
        if (c > 0) {
            mask |= 1 << (i - 1);
        }
        if (c < 4) {
            mask |= 1 << (i + 1);
        }
        if (r > 0) {
            mask |= 1 << (i - 5);
        }
        if (r < 3) {
            mask |= 1 << (i + 5);
        }
        return mask;
    }

    private static void lightsPress(UC2000Watch watch, int i) {
        UC2000Cpu cpu = watch.getCpu();
        while (cpu.getGR(3, 12) != i % 5) {
            press(watch, UC2000Cpu.KEY_LEFT, 0.12);
        }
        while (cpu.getGR(3, 11) != i / 5) {
            press(watch, UC2000Cpu.KEY_RIGHT, 0.12);
        }
        press(watch, UC2000Cpu.KEY_TRANSMIT, 0.5);
    }

    @Test
    void lightsOutPressRestartAndSolve() throws IOException {
        UC2000Watch watch = watch();
        watch.runSeconds(2);
        watch.upload(resource("/lights.bin"), "lights");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);       // title
        press(watch, UC2000Cpu.KEY_RIGHT, 2);   // level 1
        int start = lightsGrid(watch);
        assertTrue(start != 0, "some lights are on");

        lightsPress(watch, 7);
        assertEquals(start ^ lightsPressMask(7), lightsGrid(watch), "light and neighbours switched");
        watch.pressKey(UC2000Cpu.KEY_TRANSMIT);     // held: restart the level
        watch.runSeconds(0.8);
        watch.releaseKey(UC2000Cpu.KEY_TRANSMIT);
        watch.runSeconds(1);
        assertEquals(start, lightsGrid(watch), "same puzzle after the restart");

        int solution = -1;                                    // every combination of presses
        for (int s = 0; s < (1 << 20) && solution < 0; s++) {
            int grid = start;
            for (int i = 0; i < 20; i++) {
                if ((s >> i & 1) != 0) {
                    grid ^= lightsPressMask(i);
                }
            }
            if (grid == 0) {
                solution = s;
            }
        }
        assertTrue(solution >= 0, "the puzzle can be solved");
        for (int i = 0; i < 20; i++) {
            if ((solution >> i & 1) != 0) {
                lightsPress(watch, i);
            }
        }
        watch.runSeconds(4);
        assertTrue(watch.getLcd().getText().contains("GESCHAFFT"), watch.getLcd().getText());
    }

    @Test
    void debuggerBreakpointsAndSteps() throws IOException {
        UC2000Watch watch = watch();
        watch.runSeconds(2);
        byte[] image = resource("/lights.bin");
        watch.upload(image, "lights");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);
        press(watch, UC2000Cpu.KEY_RIGHT, 2);       // Lights Out, level 1
        UC2000Cpu cpu = watch.getCpu();

        // main loop: "call drawCursor", then gameWait: "in RA7, SR12" (clock), ..., "in RA7, SR7" (buttons)
        int wait = -1;
        for (int i = 2; i + 1 < image.length && wait < 0; i += 2) {
            int pc = 0xC00 + i / 2;
            if (watch.getMemory().getOpcode(pc) == 0x54EC && UC2000Disassembler.isCall(watch.getMemory().getOpcode(pc - 1))) {
                wait = pc;
            }
        }
        assertTrue(wait > 0, "main loop found");
        int buttons = wait;
        while (watch.getMemory().getOpcode(buttons) != 0x54E7) {
            buttons++;
        }

        watch.toggleBreakpoint(wait);
        watch.runSeconds(1);
        assertTrue(watch.isPaused(), "stopped at the breakpoint");
        assertEquals(wait, cpu.getPC());
        long cycles = watch.getMachineCycles();
        watch.runSeconds(1);
        assertEquals(cycles, watch.getMachineCycles(), "nothing runs while paused");
        watch.stepInstruction();
        assertEquals(wait + 1, cpu.getPC(), "one step");
        watch.resume();
        watch.runSeconds(0.5);
        assertTrue(watch.isPaused(), "the loop comes back to the breakpoint");
        assertEquals(wait, cpu.getPC());

        // step over the call before the loop: break at the call, press a light
        watch.clearBreakpoints();
        watch.toggleBreakpoint(wait - 1);
        watch.resume();
        press(watch, UC2000Cpu.KEY_TRANSMIT, 1);
        assertTrue(watch.isPaused(), "stopped at the call");
        assertEquals(wait - 1, cpu.getPC());
        assertTrue(watch.stepOver(), "a call is stepped over by running");
        watch.runSeconds(0.5);
        assertTrue(watch.isPaused(), "stopped after the call");
        assertEquals(wait, cpu.getPC());
        assertEquals(0, cpu.getStackDepth());

        // inline assembly: patch the program and run it
        watch.clearBreakpoints();
        int op = assemble("ldi RA7, 0x4", buttons);           // pretend TRANSMIT (bit 2) is pressed all the time
        watch.getMemory().writeByte(buttons * 2, op >> 8);
        watch.getMemory().writeByte(buttons * 2 + 1, op & 0xFF);
        assertEquals("ldi RA7, 0x4", UC2000Disassembler.disassemble(watch.getMemory().getOpcode(buttons), buttons));
        int moves = cpu.getGR(3, 22) * 100 + cpu.getGR(3, 21) * 10 + cpu.getGR(3, 20);   // BCD move counter
        watch.resume();
        watch.runSeconds(1);
        int after = cpu.getGR(3, 22) * 100 + cpu.getGR(3, 21) * 10 + cpu.getGR(3, 20);
        assertTrue(after > moves, "the patched program presses lights by itself (" + moves + " -> " + after + ")");
    }

    private static int assemble(String line, int pc) {
        try {
            return UC2000Assembler.assemble(line, pc);
        }
        catch (SyntaxErrorException ex) {
            throw new AssertionError(ex);
        }
    }

    /** Character on the LCD (row 0..3, column 0..9). */
    private static int lcdChar(UC2000Watch watch, int row, int col) {
        return ((UC2000LcdController)watch.getLcd()).getDDRAM(row * 10 + col);
    }

    private static UC2000Watch frogStart(UC2000Watch watch) throws IOException {
        watch.runSeconds(2);
        watch.upload(resource("/frog.bin"), "frog");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("FROSCH"), watch.getLcd().getText());
        press(watch, UC2000Cpu.KEY_RIGHT, 0.5);
        assertTrue(watch.getLcd().getText().contains("LEVEL 1"), watch.getLcd().getText());
        watch.runSeconds(2);
        assertEquals(0xFF, lcdChar(watch, 0, 0), "hedge");
        return watch;
    }

    /** One frame of a simple Froschsprung player: returns the key to press or -1. */
    private static int frogMove(UC2000Watch watch) {
        UC2000Cpu cpu = watch.getCpu();
        int fx = cpu.getGR(3, 11);
        int fy = cpu.getGR(3, 12);
        int homes = cpu.getGR(3, 14) | cpu.getGR(3, 15) << 4;
        int hole = -1;
        for (int i = 0, best = 99; i < 5; i++) {
            if ((homes >> i & 1) == 0 && Math.abs(2 * i + 1 - fx) < best) {
                best = Math.abs(2 * i + 1 - fx);
                hole = 2 * i + 1;
            }
        }
        if (fy == 3) {
            if (hole != fx) {
                return hole > fx ? UC2000Cpu.KEY_RIGHT : UC2000Cpu.KEY_LEFT;
            }
            boolean free = lcdChar(watch, 2, fx) == 0x20 && (fx < 1 || lcdChar(watch, 2, fx - 1) == 0x20)
                    && (fx < 2 || lcdChar(watch, 2, fx - 2) == 0x20);
            return free ? UC2000Cpu.KEY_TRANSMIT : -1;
        }
        if (fy == 2) {
            boolean danger = fx > 0 && lcdChar(watch, 2, fx - 1) != 0x20;
            if (lcdChar(watch, 1, fx) == 0xF1 && (fx == hole || danger)) {
                return UC2000Cpu.KEY_TRANSMIT;
            }
            return danger && fx < 9 && lcdChar(watch, 2, fx + 1) == 0x20 ? UC2000Cpu.KEY_RIGHT : -1;
        }
        if (fy == 1) {
            if (fx == hole) {
                return UC2000Cpu.KEY_TRANSMIT;
            }
            if (hole > fx && lcdChar(watch, 1, fx + 1) == 0xF1) {
                return UC2000Cpu.KEY_RIGHT;
            }
            if (hole < fx && lcdChar(watch, 1, fx - 1) == 0xF1) {
                return UC2000Cpu.KEY_LEFT;
            }
        }
        return -1;
    }

    @Test
    void froschsprungFillsTheHolesAndReachesTheNextLevel() throws IOException {
        UC2000Watch watch = frogStart(watch());
        UC2000Cpu cpu = watch.getCpu();
        long end = watch.getMachineCycles() + 60L * UC2000Watch.MCYCLES_PER_SECOND;
        while (watch.getMachineCycles() < end && cpu.getGR(3, 28) < 2 && cpu.getGR(3, 27) > 0) {
            watch.runSeconds(1 / 16.0);
            int key = frogMove(watch);
            if (key >= 0) {
                watch.pressKey(key);
                watch.runSeconds(1 / 16.0);
                watch.releaseKey(key);
            }
        }
        assertEquals(2, cpu.getGR(3, 28), "level 2 not reached within 60 s");
        // 5 holes + 5 bonus, BCD in tens
        assertTrue(cpu.getGR(3, 25) >= 1, "score " + cpu.getGR(3, 25) + cpu.getGR(3, 24) + "0");

        watch.runSeconds(3);                          // level screen
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("ALARM"), watch.getLcd().getText());
    }

    @Test
    void froschsprungCarCostsALife() throws IOException {
        UC2000Watch watch = frogStart(watch());
        UC2000Cpu cpu = watch.getCpu();
        assertEquals(3, cpu.getGR(3, 27));
        long end = watch.getMachineCycles() + 10L * UC2000Watch.MCYCLES_PER_SECOND;
        while (watch.getMachineCycles() < end && lcdChar(watch, 2, 4) == 0x20) {
            watch.runSeconds(1 / 32.0);
        }
        press(watch, UC2000Cpu.KEY_TRANSMIT, 1.5);   // jump into the car
        assertEquals(2, cpu.getGR(3, 27), "one life lost");
    }

    /** The current Galgenmaennchen word from RAM (address in bank 3 RB0..RB2). */
    private static String hangmanWord(UC2000Watch watch) {
        UC2000Cpu cpu = watch.getCpu();
        int a = cpu.getGR(3, 8) | cpu.getGR(3, 9) << 4 | cpu.getGR(3, 10) << 8;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            sb.append((char)watch.getMemory().readByte(0x1800 + a + i));
        }
        return sb.toString().trim();
    }

    /** Selects a letter with SET/SELECT and guesses it with TRANSMIT. */
    private static void hangmanGuess(UC2000Watch watch, char letter) {
        UC2000Cpu cpu = watch.getCpu();
        for (int n = 0; n < 30; n++) {
            int current = cpu.getGR(3, 16) | cpu.getGR(3, 17) << 4;
            if (current == letter) {
                break;
            }
            press(watch, (letter - current + 26) % 26 <= 13 ? UC2000Cpu.KEY_RIGHT : UC2000Cpu.KEY_LEFT, 0.15);
        }
        // a press exactly between the game's "in SR7" and "outi SR7, 0" is lost - press again
        for (int n = 0; n < 3 && watch.getMemory().readByte(0x1800 + 0x500 + letter) == 0; n++) {
            press(watch, UC2000Cpu.KEY_TRANSMIT, 0.4);
        }
    }

    @Test
    void galgenmaennchenSolveAndLose() throws IOException {
        UC2000Watch watch = watch();
        watch.runSeconds(2);
        watch.upload(resource("/hangman.bin"), "hangman");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("GALGEN"), watch.getLcd().getText());
        press(watch, UC2000Cpu.KEY_RIGHT, 0.5);
        UC2000Cpu cpu = watch.getCpu();
        String word = hangmanWord(watch);
        assertTrue(word.matches("[A-Z]{4,8}"), word);
        assertEquals("_".repeat(word.length()), watch.getLcd().getText().substring(0, word.length()));

        // one wrong letter (twice: counts once), then the word
        char wrong = 'A';
        while (word.indexOf(wrong) >= 0) {
            wrong++;
        }
        hangmanGuess(watch, wrong);
        hangmanGuess(watch, wrong);
        assertEquals(1, cpu.getGR(3, 18), "misses");
        for (char ch : word.toCharArray()) {
            hangmanGuess(watch, ch);
        }
        watch.runSeconds(1.5);
        assertTrue(watch.getLcd().getText().contains("RICHTIG"), watch.getLcd().getText());
        assertEquals(1, cpu.getGR(3, 24), "points");

        // next word: seven wrong letters
        press(watch, UC2000Cpu.KEY_RIGHT, 1);
        word = hangmanWord(watch);
        int wrongLetters = 0;
        for (char ch = 'A'; ch <= 'Z' && wrongLetters < 7; ch++) {
            if (word.indexOf(ch) < 0) {
                hangmanGuess(watch, ch);
                wrongLetters++;
            }
        }
        watch.runSeconds(1.5);
        String text = watch.getLcd().getText();
        assertTrue(text.contains("VERLOREN") && text.startsWith(word), text);

        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("ALARM"), watch.getLcd().getText());
    }

    /** Echo: runs until the player may press (PC in the input loop, position 0, length len). */
    private static void echoWaitForInput(UC2000Watch watch, int len, int inputFrom, int inputTo) {
        UC2000Cpu cpu = watch.getCpu();
        for (int i = 0; i < 2000; i++) {
            int pc = cpu.getPC();
            int length = cpu.getGR(3, 10) | cpu.getGR(3, 11) << 4;
            if (pc >= inputFrom && pc < inputTo && length == len && cpu.getGR(3, 8) == 0 && cpu.getGR(3, 9) == 0) {
                return;
            }
            watch.runSeconds(0.01);
        }
        throw new AssertionError("no input phase for length " + len);
    }

    @Test
    void echoRepeatsTheSequenceUntilAWrongButton() throws IOException {
        UC2000Asm.Result asm = UC2000Asm.assemble(
                Path.of(System.getProperty("jemu.basedir", System.getProperty("user.dir")), "apps/echo/echo.asm"), null);
        int inputFrom = asm.getLabels().get("input");
        int inputTo = asm.getLabels().get("inputKeys");
        int[] keys = {UC2000Cpu.KEY_LEFT, UC2000Cpu.KEY_MODE, UC2000Cpu.KEY_TRANSMIT, UC2000Cpu.KEY_RIGHT};

        UC2000Watch watch = watch();
        watch.runSeconds(2);
        watch.upload(resource("/echo.bin"), "echo");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("ECHO"), watch.getLcd().getText());
        press(watch, UC2000Cpu.KEY_RIGHT, 0.3);
        for (int round = 1; round <= 5; round++) {
            echoWaitForInput(watch, round, inputFrom, inputTo);
            for (int i = 0; i < round; i++) {
                int field = watch.getMemory().readByte(0x1F00 + i) & 0x0F;
                press(watch, keys[field], 0.3);
            }
        }
        echoWaitForInput(watch, 6, inputFrom, inputTo);
        int field = watch.getMemory().readByte(0x1F00) & 0x0F;
        press(watch, keys[(field + 2) % 4], 3);       // wrong (and not MODE held)
        String text = watch.getLcd().getText();
        assertTrue(text.contains("GAME OVER") && text.contains("RUNDEN 05") && text.contains("BESTE  05"), text);

        // MODE held for two seconds ends the game, MODE then leaves it
        press(watch, UC2000Cpu.KEY_RIGHT, 0.3);
        echoWaitForInput(watch, 1, inputFrom, inputTo);
        watch.pressKey(UC2000Cpu.KEY_MODE);
        watch.runSeconds(2.5);
        watch.releaseKey(UC2000Cpu.KEY_MODE);
        watch.runSeconds(0.5);
        assertTrue(watch.getLcd().getText().contains("GAME OVER"), watch.getLcd().getText());
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("ALARM"), watch.getLcd().getText());
    }

    /** Reversi: stones turned by "me" at (r, x), at most 15; doIt = make the move. */
    private static int reversiFlips(int[][] b, int r, int x, int me, boolean doIt) {
        if (b[r][x] != 0) {
            return 0;
        }
        int total = 0;
        int[][] dirs = {{-1, -1}, {-1, 0}, {-1, 1}, {0, -1}, {0, 1}, {1, -1}, {1, 0}, {1, 1}};
        for (int[] d : dirs) {
            int rr = r + d[0];
            int cc = x + d[1];
            int k = 0;
            while (rr >= 0 && rr < 8 && cc >= 0 && cc < 8 && b[rr][cc] != 0 && b[rr][cc] != me) {
                rr += d[0];
                cc += d[1];
                k++;
            }
            if (k > 0 && rr >= 0 && rr < 8 && cc >= 0 && cc < 8 && b[rr][cc] == me) {
                total += k;
                for (int i = 0; doIt && i <= k; i++) {
                    b[r + d[0] * i][x + d[1] * i] = me;
                }
            }
        }
        return Math.min(total, 15);
    }

    private static int[][] reversiBoard(UC2000Watch watch) {
        int[][] b = new int[8][8];
        for (int r = 0; r < 8; r++) {
            for (int x = 0; x < 8; x++) {
                b[r][x] = watch.getMemory().readByte(0x1F80 + r * 8 + x) & 0x0F;
            }
        }
        return b;
    }

    private static void reversiWaitForPlayer(UC2000Watch watch, int from, int to) {
        for (int i = 0; i < 3000; i++) {
            int pc = watch.getCpu().getPC();
            if (pc >= from && pc < to) {
                return;
            }
            watch.runSeconds(0.01);
        }
        throw new AssertionError("the player's turn does not come");
    }

    @Test
    void reversiFollowsTheRules() throws IOException {
        UC2000Asm.Result asm = UC2000Asm.assemble(
                Path.of(System.getProperty("jemu.basedir", System.getProperty("user.dir")), "apps/reversi/reversi.asm"), null);
        int waitFrom = asm.getLabels().get("playerWait");
        int waitTo = asm.getLabels().get("playerKey");
        UC2000Watch watch = watch();
        UC2000Cpu cpu = watch.getCpu();
        watch.runSeconds(2);
        watch.upload(resource("/reversi.bin"), "reversi");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("REVERSI"), watch.getLcd().getText());
        press(watch, UC2000Cpu.KEY_RIGHT, 0.1);
        reversiWaitForPlayer(watch, waitFrom, waitTo);
        int[][] expected = {
            {0, 0, 0, 0, 0, 0, 0, 0}, {0, 0, 0, 0, 0, 0, 0, 0}, {0, 0, 0, 0, 0, 0, 0, 0}, {0, 0, 0, 2, 1, 0, 0, 0},
            {0, 0, 0, 1, 2, 0, 0, 0}, {0, 0, 0, 0, 0, 0, 0, 0}, {0, 0, 0, 0, 0, 0, 0, 0}, {0, 0, 0, 0, 0, 0, 0, 0}};
        assertTrue(java.util.Arrays.deepEquals(expected, reversiBoard(watch)), "start position");

        // a stone on an occupied cell is refused
        while (cpu.getGR(3, 22) != 3) {
            press(watch, UC2000Cpu.KEY_RIGHT, 0.3);
        }
        press(watch, UC2000Cpu.KEY_TRANSMIT, 0.5);
        assertTrue(java.util.Arrays.deepEquals(expected, reversiBoard(watch)), "nothing changed");

        int clockBefore = clockSeconds(cpu);
        long cyclesBefore = watch.getMachineCycles();
        for (int move = 0; move < 6; move++) {
            reversiWaitForPlayer(watch, waitFrom, waitTo);
            int[][] b = reversiBoard(watch);
            int mr = -1;
            int mc = -1;
            for (int r = 0; r < 8 && mr < 0; r++) {
                for (int x = 0; x < 8; x++) {
                    if (reversiFlips(b, r, x, 1, false) > 0) {
                        mr = r;
                        mc = x;
                        break;
                    }
                }
            }
            while (cpu.getGR(3, 23) != mc) {
                press(watch, UC2000Cpu.KEY_LEFT, 0.3);
            }
            while (cpu.getGR(3, 22) != mr) {
                press(watch, UC2000Cpu.KEY_RIGHT, 0.3);
            }
            reversiFlips(b, mr, mc, 1, true);
            // the watch: corner 15, edge + 4, next to a corner diagonally 1, else the stones turned
            int bestS = 0;
            int br = -1;
            int bc = -1;
            for (int r = 0; r < 8; r++) {
                for (int x = 0; x < 8; x++) {
                    int score = reversiFlips(b, r, x, 2, false);
                    if (score == 0) {
                        continue;
                    }
                    boolean er = r == 0 || r == 7;
                    boolean ec = x == 0 || x == 7;
                    if (er && ec) {
                        score = 15;
                    } else if (er || ec) {
                        score = Math.min(15, score + 4);
                    } else if ((r == 1 || r == 6) && (x == 1 || x == 6)) {
                        score = 1;
                    }
                    if (score > bestS) {
                        bestS = score;
                        br = r;
                        bc = x;
                    }
                }
            }
            reversiFlips(b, br, bc, 2, true);
            press(watch, UC2000Cpu.KEY_TRANSMIT, 0.5);
            reversiWaitForPlayer(watch, waitFrom, waitTo);
            assertTrue(java.util.Arrays.deepEquals(b, reversiBoard(watch)), "move " + move);
        }
        // the clock ran on while the watch was thinking
        int elapsed = (int)((watch.getMachineCycles() - cyclesBefore) / UC2000Watch.MCYCLES_PER_SECOND);
        int advanced = clockSeconds(cpu) - clockBefore;
        assertTrue(Math.abs(advanced - elapsed) <= 1, "clock " + advanced + " s, time " + elapsed + " s");

        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("ALARM"), watch.getLcd().getText());
    }

    @Test
    void snakeEatsAndHitsTheWall() throws IOException {
        UC2000Watch watch = watch();
        UC2000Cpu cpu = watch.getCpu();
        UC2000LcdController lcd = (UC2000LcdController)watch.getLcd();
        watch.runSeconds(2);
        watch.upload(resource("/snake.bin"), "snake");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("SNAKE"), watch.getLcd().getText());
        press(watch, UC2000Cpu.KEY_RIGHT, 1.2);

        // a greedy player: straight, left or right, whichever is free and nearer to the food
        int[][] d = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};
        int lastHead = -1;
        long end = watch.getMachineCycles() + 40L * UC2000Watch.MCYCLES_PER_SECOND;
        while (watch.getMachineCycles() < end && cpu.getGR(3, 22) < 3) {
            watch.runSeconds(1 / 64.0);
            int hx = cpu.getGR(3, 8) * 5 + cpu.getGR(3, 9);
            int hy = cpu.getGR(3, 10) * 7 + cpu.getGR(3, 11);
            if (hx * 100 + hy == lastHead) {
                continue;
            }
            lastHead = hx * 100 + hy;
            int dir = cpu.getGR(3, 12);
            int fx = cpu.getGR(3, 28) * 5 + cpu.getGR(3, 29);
            int fy = cpu.getGR(3, 30) * 7 + cpu.getGR(3, 31);
            int best = 0;
            int bestDistance = Integer.MAX_VALUE;
            for (int turn = -1; turn <= 1; turn++) {
                int nd = (dir + turn + 4) % 4;
                int nx = hx + d[nd][0];
                int ny = hy + d[nd][1];
                boolean food = nx == fx && ny == fy;
                if (nx < 0 || nx >= 50 || ny < 0 || ny >= 28 || (!food && lcd.getPixelOpacity(nx, ny) > 0.5)) {
                    continue;
                }
                int distance = Math.abs(nx - fx) + Math.abs(ny - fy);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = turn;
                }
            }
            if (best != 0) {
                int key = best < 0 ? UC2000Cpu.KEY_LEFT : UC2000Cpu.KEY_RIGHT;
                watch.pressKey(key);
                watch.runSeconds(0.03);
                watch.releaseKey(key);
            }
        }
        assertTrue(cpu.getGR(3, 22) >= 3, "food eaten: " + cpu.getGR(3, 22));

        // no more steering: the snake runs into the edge
        watch.runSeconds(20);
        String text = watch.getLcd().getText();
        assertTrue(text.contains("GAME OVER") && text.contains("FUTTER 0" + cpu.getGR(3, 22)), text);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("ALARM"), watch.getLcd().getText());
    }

    @Test
    void blackjackPaysAccordingToTheRules() throws IOException {
        UC2000Watch watch = watch();
        UC2000Cpu cpu = watch.getCpu();
        watch.runSeconds(2);
        watch.upload(resource("/blackjack.bin"), "blackjack");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("17 UND 4"), watch.getLcd().getText());
        press(watch, UC2000Cpu.KEY_RIGHT, 0.5);
        assertTrue(watch.getLcd().getText().contains("EINSATZ 10"), watch.getLcd().getText());
        press(watch, UC2000Cpu.KEY_LEFT, 0.3);                 // bet 20
        assertTrue(watch.getLcd().getText().contains("EINSATZ 20"), watch.getLcd().getText());

        int[] outcomes = new int[5];
        for (int round = 0; round < 15; round++) {
            int before = cpu.getGR(3, 26) * 100 + cpu.getGR(3, 25) * 10 + cpu.getGR(3, 24);
            if (before < 20) {
                break;
            }
            int bet = cpu.getGR(3, 17) * 10;
            press(watch, UC2000Cpu.KEY_RIGHT, 3.5);            // deal
            for (int i = 0; i < 8 && watch.getLcd().getText().contains("KARTE"); i++) {
                int total = cpu.getGR(3, 28) * 10 + cpu.getGR(3, 27);
                press(watch, total < 17 ? UC2000Cpu.KEY_TRANSMIT : UC2000Cpu.KEY_RIGHT, 1.0);
            }
            watch.runSeconds(5);
            String text = watch.getLcd().getText();
            int after = cpu.getGR(3, 26) * 100 + cpu.getGR(3, 25) * 10 + cpu.getGR(3, 24);
            int you = cpu.getGR(3, 28) * 10 + cpu.getGR(3, 27);
            int bank = cpu.getGR(3, 14) * 10 + cpu.getGR(3, 13);
            int expected;
            if (text.contains("17 UND 4!")) {
                assertEquals(21, you, text);
                expected = before + bet * 3 / 2;
                outcomes[0]++;
            } else if (you > 21) {
                assertTrue(text.contains("UEBER 21"), text);
                expected = before - bet;
                outcomes[1]++;
            } else if (bank > 21 || you > bank) {
                assertTrue(text.contains("GEWONNEN") || text.contains("UHR > 21"), text);
                expected = before + bet;
                outcomes[2]++;
            } else if (you < bank) {
                assertTrue(text.contains("VERLOREN"), text);
                expected = before - bet;
                outcomes[3]++;
            } else {
                assertTrue(text.contains("GLEICHSTND"), text);
                expected = before;
                outcomes[4]++;
            }
            assertTrue(bank >= 17 || you > 21 || text.contains("17 UND 4!"), "the bank stopped at " + bank);
            assertEquals(expected, after, text);
            press(watch, UC2000Cpu.KEY_RIGHT, 0.8);            // next round
        }
        assertTrue(outcomes[1] + outcomes[3] > 0 && outcomes[2] > 0, java.util.Arrays.toString(outcomes));
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("ALARM"), watch.getLcd().getText());
    }

    /** Türme von Hanoi: the pegs as the test expects them. */
    private static final class Hanoi {
        final UC2000Watch watch;
        final int waitFrom, waitTo, n;
        final List<List<Integer>> pegs = new ArrayList<>();
        int cursor, held, moves;

        Hanoi(UC2000Watch watch, int waitFrom, int waitTo, int n) {
            this.watch = watch;
            this.waitFrom = waitFrom;
            this.waitTo = waitTo;
            this.n = n;
            for (int p = 0; p < 3; p++) {
                pegs.add(new ArrayList<>());
            }
            for (int d = n; d >= 1; d--) {
                pegs.get(0).add(d);
            }
        }

        void key(int k) {
            watch.pressKey(k);
            watch.runSeconds(0.08);
            watch.releaseKey(k);
            watch.runSeconds(0.05);
            UC2000Cpu cpu = watch.getCpu();
            for (int i = 0; i < 4000 && !(cpu.getPC() >= waitFrom && cpu.getPC() < waitTo); i++) {
                watch.runSeconds(0.005);
            }
            watch.runSeconds(0.3);
        }

        void cursorTo(int peg) {
            while (cursor != peg) {
                key(UC2000Cpu.KEY_RIGHT);
                cursor = (cursor + 1) % 3;
                assertEquals(cursor, watch.getCpu().getGR(3, 12), "cursor");
            }
        }

        void lift(int peg) {
            cursorTo(peg);
            key(UC2000Cpu.KEY_TRANSMIT);
            held = pegs.get(peg).remove(pegs.get(peg).size() - 1);
            assertEquals(held, watch.getCpu().getGR(3, 13), "lifted disc");
            checkScreen();
        }

        void put(int peg, int from) {
            cursorTo(peg);
            key(UC2000Cpu.KEY_TRANSMIT);
            pegs.get(peg).add(held);
            held = 0;
            moves += peg != from ? 1 : 0;
            if (!watch.getLcd().getText().contains("GESCHAFFT")) {
                checkScreen();
            }
        }

        void move(int from, int to) {
            lift(from);
            put(to, from);
        }

        void solve(int k, int from, int to, int via) {
            if (k > 0) {
                solve(k - 1, from, via, to);
                move(from, to);
                solve(k - 1, via, to, from);
            }
        }

        int width(int disc) {
            return n <= 7 ? 2 * disc + 1 : disc + 5;
        }

        /** The pegs (lifted disc, peg, discs, base, cursor) and the move counter in column 9. */
        void checkScreen() {
            UC2000LcdController lcd = (UC2000LcdController) watch.getLcd();
            for (int p = 0; p < 3; p++) {
                int[] widths = new int[28];
                if (held != 0 && cursor == p) {
                    widths[0] = widths[1] = width(held);
                }
                for (int y = 4; y <= 25; y++) {
                    widths[y] = 1;                      // the peg
                }
                for (int j = 0; j < pegs.get(p).size(); j++) {   // 2 lines, a free line below
                    widths[24 - 3 * j] = widths[23 - 3 * j] = width(pegs.get(p).get(j));
                }
                widths[26] = 15;
                widths[27] = cursor == p ? 3 : 0;
                for (int y = 0; y < 28; y++) {
                    int left = 7 - (widths[y] - 1) / 2;
                    for (int x = 0; x < 15; x++) {
                        boolean on = widths[y] > 0 && x >= left && x < left + widths[y];
                        assertEquals(on, lcd.getPixelOpacity(15 * p + x, y) > 0.5, "peg " + p + " pixel " + x + ", line " + y);
                    }
                }
            }
            String[][] font = {{"111", "101", "101", "101", "111"}, {"010", "110", "010", "010", "111"},
                {"111", "001", "111", "100", "111"}, {"111", "001", "111", "001", "111"}, {"101", "101", "111", "001", "001"},
                {"111", "100", "111", "001", "111"}, {"111", "100", "111", "101", "111"}, {"111", "001", "010", "010", "010"},
                {"111", "101", "111", "101", "111"}, {"111", "101", "111", "001", "111"}};
            String count = String.format("%04d", moves);
            for (int k = 0; k < 4; k++) {
                for (int row = 0; row < 5; row++) {
                    for (int i = 0; i < 3; i++) {
                        boolean on = font[count.charAt(k) - '0'][row].charAt(i) == '1';
                        assertEquals(on, lcd.getPixelOpacity(46 + i, 7 * k + 1 + row) > 0.5, "move counter " + count);
                    }
                }
            }
        }
    }

    @Test
    void hanoiMovesTheTower() throws IOException {
        UC2000Asm.Result asm = UC2000Asm.assemble(
                Path.of(System.getProperty("jemu.basedir", System.getProperty("user.dir")), "apps/hanoi/hanoi.asm"), null);
        UC2000Watch watch = watch();
        UC2000Cpu cpu = watch.getCpu();
        watch.runSeconds(2);
        watch.upload(resource("/hanoi.bin"), "hanoi");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("SCHEIBEN 5") && watch.getLcd().getText().contains("MIN   0031"),
                watch.getLcd().getText());
        Hanoi hanoi = new Hanoi(watch, asm.getLabels().get("waitKeyLoop"), asm.getLabels().get("waitKeyExit"), 6);
        for (int i = 0; i < 6; i++) {
            hanoi.key(UC2000Cpu.KEY_RIGHT);
        }
        assertTrue(watch.getLcd().getText().contains("SCHEIBEN 8") && watch.getLcd().getText().contains("MIN   0255"),
                watch.getLcd().getText());
        for (int i = 0; i < 9; i++) {
            hanoi.key(UC2000Cpu.KEY_LEFT);
        }
        assertTrue(watch.getLcd().getText().contains("SCHEIBEN 3") && watch.getLcd().getText().contains("MIN   0007"),
                watch.getLcd().getText());
        for (int i = 0; i < 3; i++) {
            hanoi.key(UC2000Cpu.KEY_RIGHT);
        }
        hanoi.key(UC2000Cpu.KEY_TRANSMIT);
        hanoi.checkScreen();

        // a disc cannot go onto a smaller one: it stays lifted
        hanoi.move(0, 1);
        hanoi.lift(0);
        hanoi.cursorTo(1);
        hanoi.key(UC2000Cpu.KEY_TRANSMIT);
        assertEquals(hanoi.held, cpu.getGR(3, 13), "a bigger disc onto a smaller one");
        hanoi.checkScreen();
        hanoi.put(0, 0);                                  // put back: not a move
        hanoi.move(1, 0);
        hanoi.solve(6, 0, 2, 1);
        assertEquals(65, hanoi.moves);
        watch.runSeconds(2);
        String text = watch.getLcd().getText();
        assertTrue(text.contains("GESCHAFFT") && text.contains("ZUEGE 0065") && text.contains("MIN   0063"), text);
        hanoi.key(UC2000Cpu.KEY_TRANSMIT);
        assertTrue(watch.getLcd().getText().contains("SCHEIBEN 6"), watch.getLcd().getText());
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("ALARM"), watch.getLcd().getText());
    }

    /** Autorennen: can your car (lane 1..3) survive {@code depth} frames after action {@code move} (-1, 0, +1)? */
    private static boolean racerSurvives(int lane, int[][] lanes, int rear, int move, int depth) {
        if (depth == 0) {
            return true;
        }
        int next = Math.max(1, Math.min(3, lane + move));
        int[][] moved = new int[4][10];
        for (int y = 1; y <= 3; y++) {
            System.arraycopy(lanes[y], 1, moved[y], 0, 9);
            moved[y][9] = y == rear ? 0xF3 : ' ';
        }
        if (moved[next][0] != ' ' || moved[next][1] != ' ') {
            return false;
        }
        for (int m = -1; m <= 1; m++) {
            if (racerSurvives(next, moved, 0, m, depth - 1)) {
                return true;
            }
        }
        return false;
    }

    @Test
    void autorennenDodgesTheTraffic() throws IOException {
        UC2000Asm.Result asm = UC2000Asm.assemble(
                Path.of(System.getProperty("jemu.basedir", System.getProperty("user.dir")), "apps/racer/racer.asm"), null);
        int frameStart = asm.getLabels().get("gameFrame");
        UC2000Watch watch = watch();
        UC2000Cpu cpu = watch.getCpu();
        UC2000LcdController lcd = (UC2000LcdController) watch.getLcd();
        watch.runSeconds(2);
        watch.upload(resource("/racer.bin"), "racer");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("AUTORENNEN"), watch.getLcd().getText());
        watch.pressKey(UC2000Cpu.KEY_RIGHT);
        watch.runSeconds(0.08);
        watch.releaseKey(UC2000Cpu.KEY_RIGHT);

        // 300 frames looking ahead, the second half with gas (TRANSMIT held)
        int changes = 0, cars = 0;
        long gasStart = 0, gasFrames = 0, slowStart = watch.getMachineCycles();
        for (int frame = 0; frame < 300; frame++) {
            if (frame == 150) {
                gasStart = watch.getMachineCycles();
                watch.pressKey(UC2000Cpu.KEY_TRANSMIT);
            }
            long end = watch.getMachineCycles() + 3 * UC2000Watch.MCYCLES_PER_SECOND;
            do {
                watch.step();
            } while (cpu.getPC() != frameStart && watch.getMachineCycles() < end);
            assertEquals(frameStart, cpu.getPC(), "frame " + frame + ": " + watch.getLcd().getText());
            int lane = cpu.getGR(3, 10);
            int[][] lanes = new int[4][10];
            for (int y = 1; y <= 3; y++) {
                for (int x = 0; x < 10; x++) {
                    lanes[y][x] = watch.getMemory().readByte(0x1F00 + (y - 1) * 16 + x) & 0xFF;
                    // the LCD shows the lanes, and your car in its lane
                    int shown = lcd.getDDRAM(10 * y + x);
                    int expected = y == lane && x < 2 ? 0xFD + x : lanes[y][x];
                    assertEquals(expected, shown, "lane " + y + ", column " + x);
                }
                cars += lanes[y][9] == 0xF2 ? 1 : 0;
            }
            int move = 0;
            int rear = cpu.getGR(3, 25);
            if (!racerSurvives(lane, lanes, rear, 0, 5)) {
                move = racerSurvives(lane, lanes, rear, -1, 5) ? -1 : 1;
            }
            if (move != 0) {
                int key = move < 0 ? UC2000Cpu.KEY_LEFT : UC2000Cpu.KEY_RIGHT;
                watch.pressKey(key);
                for (int i = 0; i < 8; i++) {
                    watch.step();
                }
                watch.releaseKey(key);
                changes++;
            }
            if (frame == 149) {
                gasFrames = watch.getMachineCycles() - slowStart;
            }
        }
        long withGas = watch.getMachineCycles() - gasStart;
        assertEquals("0299", String.format("%d%d%d%d", cpu.getGR(3, 19), cpu.getGR(3, 18), cpu.getGR(3, 17), cpu.getGR(3, 16)));
        assertTrue(changes >= 10 && cars >= 40, changes + " lane changes, " + cars + " cars");
        assertTrue(withGas < gasFrames, "gas: " + withGas + " cycles for 150 frames, without " + gasFrames);

        // no more steering: a car ends the race
        watch.releaseKey(UC2000Cpu.KEY_TRANSMIT);
        watch.runSeconds(20);
        String text = watch.getLcd().getText();
        assertTrue(text.contains("GAME OVER"), text);
        String metres = text.substring(text.indexOf("METER ") + 6, text.indexOf("METER ") + 10);
        assertTrue(Integer.parseInt(metres) > 300 && text.contains("BEST  " + metres), text);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("ALARM"), watch.getLcd().getText());
    }

    /** Dino-Lauf: can the runner (jump phase) survive {@code depth} frames, pressing now or not? */
    private static boolean dinoSurvives(int jump, int[][] rows, boolean press, int depth) {
        if (depth == 0) {
            return true;
        }
        int next = jump == 0 ? (press ? 1 : 0) : (jump + 1) % 5;
        int[][] moved = new int[4][10];
        for (int y = 2; y <= 3; y++) {
            System.arraycopy(rows[y], 1, moved[y], 0, 9);
            moved[y][9] = ' ';
        }
        int row = next == 0 ? 3 : next == 1 || next == 4 ? 2 : 1;
        if (row >= 2 && moved[row][1] != ' ') {
            return false;
        }
        return dinoSurvives(next, moved, false, depth - 1) || dinoSurvives(next, moved, true, depth - 1);
    }

    @Test
    void dinoLaufJumpsOverCacti() throws IOException {
        UC2000Asm.Result asm = UC2000Asm.assemble(
                Path.of(System.getProperty("jemu.basedir", System.getProperty("user.dir")), "apps/dino/dino.asm"), null);
        int frameStart = asm.getLabels().get("gameFrame");
        UC2000Watch watch = watch();
        UC2000Cpu cpu = watch.getCpu();
        watch.runSeconds(2);
        watch.upload(resource("/dino.bin"), "dino");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("DINO-LAUF"), watch.getLcd().getText());
        watch.pressKey(UC2000Cpu.KEY_RIGHT);
        watch.runSeconds(0.08);
        watch.releaseKey(UC2000Cpu.KEY_RIGHT);

        // 300 frames looking ahead: jump only when staying on the ground would hit something
        int jumps = 0, cacti = 0, birds = 0;
        for (int frame = 0; frame < 300; frame++) {
            long end = watch.getMachineCycles() + 3 * UC2000Watch.MCYCLES_PER_SECOND;
            do {
                watch.step();
            } while (cpu.getPC() != frameStart && watch.getMachineCycles() < end);
            assertEquals(frameStart, cpu.getPC(), "frame " + frame + ": " + watch.getLcd().getText());
            int[][] rows = new int[4][10];
            for (int y = 1; y <= 3; y++) {
                for (int x = 0; x < 10; x++) {
                    rows[y][x] = watch.getMemory().readByte(0x1F00 + (y - 1) * 16 + x) & 0xFF;
                }
            }
            // the rows on the LCD are the rows in memory (but the runner's place)
            String[] lcd = watch.getLcd().getText().split("\n");
            for (int y = 1; y <= 3; y++) {
                for (int x = 0; x < 10; x++) {
                    char expected = rows[y][x] == 0x5C ? '\\' : (char) rows[y][x];
                    assertTrue(x == 1 || lcd[y].charAt(x) == expected, "row " + y + ": " + lcd[y]);
                }
            }
            cacti += rows[3][9] == 0x5C ? 1 : 0;
            birds += rows[2][9] == 'w' ? 1 : 0;
            int jump = cpu.getGR(3, 10);
            if (jump == 0 && !dinoSurvives(0, rows, false, 6) && dinoSurvives(0, rows, true, 6)) {
                watch.pressKey(UC2000Cpu.KEY_TRANSMIT);
                for (int i = 0; i < 8; i++) {
                    watch.step();
                }
                watch.releaseKey(UC2000Cpu.KEY_TRANSMIT);
                jumps++;
            }
        }
        assertEquals("0299", String.format("%d%d%d%d", cpu.getGR(3, 19), cpu.getGR(3, 18), cpu.getGR(3, 17), cpu.getGR(3, 16)));
        assertTrue(jumps >= 15 && cacti >= 15 && birds >= 3, jumps + " jumps, " + cacti + " cacti, " + birds + " birds");
        assertTrue(cpu.getGR(3, 12) == 2, "faster after 200 metres: " + cpu.getGR(3, 12) + " ticks per frame");

        // no more jumps: a cactus ends the run
        watch.runSeconds(15);
        String text = watch.getLcd().getText();
        assertTrue(text.contains("GAME OVER"), text);
        String metres = text.substring(text.indexOf("METER ") + 6, text.indexOf("METER ") + 10);
        assertTrue(Integer.parseInt(metres) > 300, text);
        assertTrue(text.contains("BEST  " + metres), text);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("ALARM"), watch.getLcd().getText());
    }

    @Test
    void flattervogelFliesThroughPipes() throws IOException {
        UC2000Asm.Result asm = UC2000Asm.assemble(
                Path.of(System.getProperty("jemu.basedir", System.getProperty("user.dir")), "apps/flappy/flappy.asm"), null);
        int loopTo = asm.getLabels().get("gameFrame");      // a frame begins
        UC2000Watch watch = watch();
        UC2000Cpu cpu = watch.getCpu();
        UC2000LcdController lcd = (UC2000LcdController) watch.getLcd();
        watch.runSeconds(2);
        watch.upload(resource("/flappy.bin"), "flappy");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("FLATTER"), watch.getLcd().getText());
        press(watch, UC2000Cpu.KEY_RIGHT, 0.1);

        // game 1: flap whenever the bird sinks below the middle of the next gap, 8 pipes
        boolean down = false;
        int checked = 0, passed = 0;
        int[] lastX = {99, 99};
        for (int i = 0; i < 2000 && !watch.getLcd().getText().contains("GAME OVER"); i++) {
            // to the start of the next frame: the LCD shows the pipes in memory
            long end = watch.getMachineCycles() + UC2000Watch.MCYCLES_PER_SECOND;
            do {
                watch.step();
            } while (cpu.getPC() != loopTo && watch.getMachineCycles() < end);
            int pc = cpu.getPC();
            int birdY = cpu.getGR(3, 16) * 7 + cpu.getGR(3, 17);
            int nextX = 99, gap = 0;
            for (int k = 0; k < 2; k++) {
                int b = watch.getMemory().readByte(0x1FF0 + 2 * k) & 0xFF;
                int x = (b & 15) == 15 ? -5 + (b >> 4) : (b & 15) * 5 + (b >> 4);
                int g = watch.getMemory().readByte(0x1FF1 + 2 * k) & 15;
                assertTrue(g >= 4 && g <= 13 || pc != loopTo, "gap " + g);
                if (x < lastX[k] && lastX[k] != 99 && x <= 5 && lastX[k] > 5) {
                    passed++;
                }
                lastX[k] = x;
                if (x + 2 >= 9 && x < nextX) {
                    nextX = x;
                    gap = g;
                }
                // between frames: the pipe on the LCD is solid above and below its gap
                if (pc == loopTo && x >= 0 && x <= 44) {        // (47: back, drawn next frame)
                    for (int y = 0; y < 28; y++) {
                        if (y >= birdY - 1 && y <= birdY + 2) {
                            continue;
                        }
                        boolean solid = y < g || y >= g + 10;
                        for (int px = x; px < x + 3; px++) {
                            assertEquals(solid, lcd.getPixelOpacity(px, y) > 0.5, "pipe at x " + px + ", y " + y);
                        }
                    }
                    checked++;
                }
            }
            int vel = cpu.getGR(3, 18) - 8;
            if (birdY + vel > gap + 5 && !down && passed < 8) {   // (then it falls)
                watch.pressKey(UC2000Cpu.KEY_TRANSMIT);
                down = true;
            } else if (down) {
                watch.releaseKey(UC2000Cpu.KEY_TRANSMIT);
                down = false;
            }
        }
        if (down) {
            watch.releaseKey(UC2000Cpu.KEY_TRANSMIT);
        }
        watch.runSeconds(3);
        String text = watch.getLcd().getText();
        assertTrue(text.contains("GAME OVER"), text);
        assertTrue(checked > 100, "pipes checked " + checked);
        assertEquals(8, passed, "pipes passed");
        String score = String.format("%03d", passed);
        assertTrue(text.contains("PUNKTE " + score) && text.contains("BEST   " + score), text);

        // game 2: no flapping, the bird falls to the ground; the best score stays
        press(watch, UC2000Cpu.KEY_RIGHT);
        watch.runSeconds(8);
        text = watch.getLcd().getText();
        assertTrue(text.contains("PUNKTE 000") && text.contains("BEST   " + score), text);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("ALARM"), watch.getLcd().getText());
    }

    /** Points of Kniffel category {@code cat} for the dice in memory (reference). */
    private static int knPoints(UC2000Watch watch, int cat) {
        int[] count = new int[7];
        int sum = 0;
        for (int i = 0; i < 5; i++) {
            int d = watch.getMemory().readByte(0x1F00 + i) & 15;
            count[d]++;
            sum += d;
        }
        int max = 0, run = 0, r = 0;
        boolean three = false, two = false;
        for (int f = 1; f <= 6; f++) {
            max = Math.max(max, count[f]);
            three |= count[f] == 3;
            two |= count[f] == 2;
            r = count[f] > 0 ? r + 1 : 0;
            run = Math.max(run, r);
        }
        switch (cat) {
            case 6: return max >= 3 ? sum : 0;
            case 7: return max >= 4 ? sum : 0;
            case 8: return three && two ? 25 : 0;
            case 9: return run >= 4 ? 30 : 0;
            case 10: return run >= 5 ? 40 : 0;
            case 11: return max == 5 ? 50 : 0;
            case 12: return sum;
            default: return count[cat + 1] * (cat + 1);
        }
    }

    @Test
    void kniffelCountsTheCategories() throws IOException {
        UC2000Asm.Result asm = UC2000Asm.assemble(
                Path.of(System.getProperty("jemu.basedir", System.getProperty("user.dir")), "apps/kniffel/kniffel.asm"), null);
        int waitFrom = asm.getLabels().get("waitKeyLoop");
        int waitTo = asm.getLabels().get("waitKeyExit");
        UC2000Watch watch = watch();
        UC2000Cpu cpu = watch.getCpu();
        watch.runSeconds(2);
        watch.upload(resource("/kniffel.bin"), "kniffel");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("KNIFFEL"), watch.getLcd().getText());
        java.util.function.IntConsumer key = k -> {
            watch.pressKey(k);
            watch.runSeconds(0.08);
            watch.releaseKey(k);
            watch.runSeconds(0.05);
            for (int i = 0; i < 4000 && !(cpu.getPC() >= waitFrom && cpu.getPC() < waitTo); i++) {
                watch.runSeconds(0.005);
            }
            watch.runSeconds(0.05);
        };
        key.accept(UC2000Cpu.KEY_RIGHT);
        java.util.Random random = new java.util.Random(3);
        for (int game = 0; game < 2; game++) {
            int total = 0, upper = 0;
            boolean[] entered = new boolean[13];
            for (int round = 0; round < 13; round++) {
                while (true) {
                    int cur = cpu.getGR(3, 10), rolls = cpu.getGR(3, 11), cat = cpu.getGR(3, 12);
                    assertTrue(!entered[cat], "an entered category is shown");
                    int points = knPoints(watch, cat);
                    String[] rows = watch.getLcd().getText().split("\n");
                    StringBuilder dice = new StringBuilder();
                    for (int i = 0; i < 5; i++) {
                        dice.append(i == cur ? '>' : ' ').append(watch.getMemory().readByte(0x1F00 + i) & 15);
                    }
                    assertEquals(dice.toString(), rows[0]);
                    assertEquals(String.format("W%d +%2d %03d", rolls, points, total), rows[3]);
                    if (rolls < 3 && random.nextInt(10) < 7) {
                        // hold or release some dice, then roll the others
                        for (int i = 0; i < 5; i++) {
                            if (random.nextInt(3) == 0) {
                                while (cpu.getGR(3, 10) != i) {
                                    key.accept(UC2000Cpu.KEY_LEFT);
                                }
                                key.accept(UC2000Cpu.KEY_RIGHT);
                            }
                        }
                        while (cpu.getGR(3, 10) == 5) {
                            key.accept(UC2000Cpu.KEY_LEFT);
                        }
                        int[] before = new int[5];
                        for (int i = 0; i < 5; i++) {
                            before[i] = watch.getMemory().readByte(0x1F00 + i) & 0xFF;
                        }
                        key.accept(UC2000Cpu.KEY_TRANSMIT);
                        assertEquals(rolls + 1, cpu.getGR(3, 11), "rolls");
                        for (int i = 0; i < 5; i++) {
                            int d = watch.getMemory().readByte(0x1F00 + i) & 0xFF;
                            assertTrue((d & 15) >= 1 && (d & 15) <= 6, "die " + d);
                            assertTrue((before[i] >> 4) == 0 || d == before[i], "a held die changed");
                        }
                        continue;
                    }
                    // enter a category, browsed to with SELECT (or SET after the third roll)
                    while (rolls < 3 && cpu.getGR(3, 10) != 5) {
                        key.accept(UC2000Cpu.KEY_LEFT);
                    }
                    for (int n = random.nextInt(4); n > 0; n--) {
                        key.accept(rolls == 3 && random.nextBoolean() ? UC2000Cpu.KEY_LEFT : UC2000Cpu.KEY_RIGHT);
                    }
                    cat = cpu.getGR(3, 12);
                    assertTrue(!entered[cat], "browsed to an entered category");
                    if (game == 1 && round == 12) {
                        cpu.setGR(3, 19, 15);                   // 63 above: the bonus
                        cpu.setGR(3, 20, 3);
                        upper = 63;
                    }
                    points = knPoints(watch, cat);
                    total += points;
                    upper += cat < 6 ? points : 0;
                    entered[cat] = true;
                    key.accept(UC2000Cpu.KEY_TRANSMIT);
                    break;
                }
            }
            total += upper >= 63 ? 35 : 0;
            assertEquals(String.format("OBEN   %03d\nBONUS   %s\nPUNKTE %03d\n     START", upper, upper >= 63 ? "35" : " 0", total),
                    watch.getLcd().getText());
            key.accept(UC2000Cpu.KEY_RIGHT);
        }
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("ALARM"), watch.getLcd().getText());
    }

    /** Bricks per row (3 rows) in the breakout framebuffer, without the ball; null if a brick is broken. */
    private static int[] boBricks(UC2000Watch watch) {
        UC2000Cpu cpu = watch.getCpu();
        int[] rows = new int[3];
        int[][] lines = {{1, 2}, {4, 5}, {8, 9}};
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 10; col++) {
                int[] v = new int[2];
                for (int i = 0; i < 2; i++) {
                    int line = lines[row][i];
                    v[i] = watch.getMemory().readByte(0x1EAA + line * 10 + col) & 15;
                    if (cpu.getGR(3, 14) < 2 && cpu.getGR(3, 14) * 8 + cpu.getGR(3, 15) == line && cpu.getGR(3, 12) == col) {
                        v[i] &= ~(1 << cpu.getGR(3, 13));     // the ball
                    }
                }
                if (v[0] != v[1] || (v[0] != 0 && v[0] != 15)) {
                    return null;
                }
                rows[row] += v[0] == 15 ? 1 : 0;
            }
        }
        return rows;
    }

    @Test
    void breakoutCountsBricksAndPoints() throws IOException {
        UC2000Watch watch = watch();
        UC2000Cpu cpu = watch.getCpu();
        watch.runSeconds(2);
        watch.upload(resource("/breakout.bin"), "breakout");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("BREAKOUT"), watch.getLcd().getText());
        press(watch, UC2000Cpu.KEY_RIGHT);
        assertTrue(watch.getLcd().getText().contains("LEVEL 1"), watch.getLcd().getText());
        watch.runSeconds(2.5);
        assertArrayEquals(new int[] {10, 10, 10}, boBricks(watch));

        // the aiming offsets: with this seed the bot clears a wall (luck - other seeds lose earlier)
        java.util.Random random = new java.util.Random(5);
        int[] last = {10, 10, 10};
        int expected = 0, held = -1, offset = 0, maxLevel = 1;
        boolean aimed = false;
        for (int frame = 0; frame < 16 * 1500 && !watch.getLcd().getText().contains("GAME OVER"); frame++) {
            if (cpu.getGR(3, 30) == 0) {                   // the ball lies on the paddle: launch
                if (held >= 0) {
                    watch.releaseKey(held);
                    held = -1;
                }
                watch.pressKey(UC2000Cpu.KEY_TRANSMIT);
                watch.runSeconds(0.1);
                watch.releaseKey(UC2000Cpu.KEY_TRANSMIT);
                watch.runSeconds(0.3);
                continue;
            }
            // play: where will the ball come down (without bricks)? aim a bit beside it
            int bx = cpu.getGR(3, 12) * 5 + cpu.getGR(3, 13), by = cpu.getGR(3, 14) * 7 + cpu.getGR(3, 15);
            int dx = cpu.getGR(3, 20), dy = cpu.getGR(3, 21);
            int steps = dy == 0 ? 26 - by : by + 26;
            int x = bx + ((dx & 1) != 0 ? -1 : 1) * ((dx & 2) != 0 ? steps / 2 : steps);
            while (x < 0 || x > 49) {
                x = x < 0 ? -x : 98 - x;
            }
            if (dy == 1 && by < 12 && !aimed) {
                offset = random.nextInt(7) - 3;
                aimed = true;
            }
            aimed &= dy == 1;
            int paddle = cpu.getGR(3, 16) * 5 + cpu.getGR(3, 17) + 3;
            int want = Math.max(4, Math.min(45, x + offset));
            int key = want < paddle - 1 ? UC2000Cpu.KEY_LEFT : want > paddle + 1 ? UC2000Cpu.KEY_RIGHT : -1;
            if (key != held) {
                if (held >= 0) {
                    watch.releaseKey(held);
                }
                if (key >= 0) {
                    watch.pressKey(key);
                }
                held = key;
            }
            watch.runSeconds(1 / 16.0);
            assertTrue(cpu.getGR(3, 12) * 5 + cpu.getGR(3, 13) <= 49 && cpu.getGR(3, 14) * 7 + cpu.getGR(3, 15) <= 27,
                    "the ball left the screen");

            // the bricks on the screen match the counter (allow a moment while a brick is removed)
            int[] rows = null;
            for (int i = 0; i < 6; i++) {
                rows = boBricks(watch);
                if (rows != null && rows[0] + rows[1] + rows[2] == cpu.getGR(3, 27) + 16 * cpu.getGR(3, 28)) {
                    break;
                }
                rows = null;
                watch.runSeconds(0.05);
            }
            assertNotNull(rows, "the bricks on the screen and the counter differ");
            maxLevel = Math.max(maxLevel, cpu.getGR(3, 31));
            if (rows[0] + rows[1] + rows[2] == 30) {           // a (new) wall
                last = rows;
                continue;
            }
            for (int row = 0; row < 3; row++) {
                assertTrue(rows[row] <= last[row], "bricks came back");
                expected += (last[row] - rows[row]) * (3 - row);
            }
            last = rows;
            // the paddle: 8 pixels in the bottom line (framebuffer line 16; 9 with a lost ball,
            //    for a moment also while it moves)
            int paddlePixels = 0;
            for (int i = 0; i < 4 && paddlePixels != 8 && cpu.getGR(3, 30) == 1; i++) {
                paddlePixels = 0;
                for (int col = 0; col < 10; col++) {
                    paddlePixels += Integer.bitCount(watch.getMemory().readByte(0x1EAA + 160 + col) & 0x1F);
                }
                watch.runSeconds(paddlePixels == 8 ? 0 : 0.05);
            }
            assertTrue(paddlePixels == 8 || cpu.getGR(3, 30) != 1 || cpu.getGR(3, 14) * 7 + cpu.getGR(3, 15) == 27,
                    "paddle pixels " + paddlePixels);
        }
        if (held >= 0) {
            watch.releaseKey(held);
        }
        String text = watch.getLcd().getText();
        assertTrue(text.contains("GAME OVER"), text);
        int score = cpu.getGR(3, 26) * 100 + cpu.getGR(3, 25) * 10 + cpu.getGR(3, 24);
        assertEquals(expected, score, "points of the bricks hit");
        assertTrue(text.contains(String.format("PUNKTE %03d", score)), text);
        assertTrue(maxLevel >= 2, "a wall was cleared");
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("ALARM"), watch.getLcd().getText());
    }

    /** Point {@code abs} of the backgammon board: (owner << 4) | count. */
    private static int bgPoint(UC2000Watch watch, int abs) {
        return watch.getMemory().readByte(0x1FE0 + abs) & 0xFF;
    }

    /** Reference rules for "you" (side 1): 0 not possible, 1 move, 2 hit, 3 bear off. */
    private static int bgLegal(UC2000Watch watch, int s, int die) {
        int[] p = new int[26];
        for (int a = 0; a < 26; a++) {
            p[a] = bgPoint(watch, a);
        }
        if ((p[s] & 15) == 0 || p[s] >> 4 != 1 || ((p[25] & 15) > 0 && s != 25)) {
            return 0;
        }
        int t = s - die;
        if (t <= 0) {
            return watch.getCpu().getGR(3, 20) == 0 ? 3 : 0;
        }
        if ((p[t] & 15) == 0 || p[t] >> 4 == 1) {
            return 1;
        }
        return (p[t] & 15) >= 2 ? 0 : 2;
    }

    /** Waits for the player's turn; false if the game ends first. */
    private static boolean bgWaitForPlayer(UC2000Watch watch, int from, int to) {
        for (int i = 0; i < 6000; i++) {
            int pc = watch.getCpu().getPC();
            if (pc >= from && pc < to) {
                return true;
            }
            String text = watch.getLcd().getText();
            if (text.contains("GEWONNEN") || text.contains("VERLOREN")) {
                return false;
            }
            watch.runSeconds(0.01);
        }
        throw new AssertionError("the player's turn does not come");
    }

    /** True if the board on the LCD (points 1..24, without the bar) shows the stones in memory. */
    private static boolean bgBoardShown(UC2000Watch watch, int blink) {
        UC2000Cpu cpu = watch.getCpu();
        UC2000LcdController lcd = (UC2000LcdController) watch.getLcd();
        int cursor = cpu.getGR(3, 24) + 16 * cpu.getGR(3, 25);
        int[] stoneLines = {0, 3, 7, 10};
        for (int p = 1; p <= 24; p++) {
            int n = bgPoint(watch, p) & 15, owner = bgPoint(watch, p) >> 4;
            if (blink == 1 && p == cursor && n > 0) {
                n--;
            }
            boolean top = p >= 13;
            int col = top ? (p - 13) / 2 : (12 - p) / 2;
            col += col >= 3 ? 1 : 0;
            int x = col * 5 + ((top ? p % 2 == 1 : p % 2 == 0) ? 0 : 3);
            for (int e = 0; e < 14; e++) {
                int pattern = e == 0 && n == 0 ? 1 : 0;
                for (int k = 0; k < 4 && k < n; k++) {
                    if (e == stoneLines[k]) {
                        pattern = owner == 1 ? 3 : 1;
                    } else if (e == stoneLines[k] + 1) {
                        pattern = owner == 1 ? 3 : 2;
                    }
                }
                pattern = e == 12 && n > 4 ? 3 : pattern;
                int y = top ? e : 27 - e;
                for (int i = 0; i < 2; i++) {
                    if (((pattern >> i) & 1) != 0 != lcd.getPixelOpacity(x + i, y) > 0.5) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static void bgCheckStones(UC2000Watch watch) {
        UC2000Cpu cpu = watch.getCpu();
        int you = cpu.getGR(3, 22), it = cpu.getGR(3, 23), outYou = 0, outIt = 0;
        for (int a = 0; a < 26; a++) {
            int n = bgPoint(watch, a) & 15, owner = bgPoint(watch, a) >> 4;
            if (n > 0 && owner == 1) {
                you += n;
                outYou += a > 6 ? n : 0;
            } else if (n > 0) {
                assertEquals(2, owner);
                it += n;
                outIt += a < 19 ? n : 0;
            }
        }
        assertEquals(15, you, "your stones");
        assertEquals(15, it, "stones of the watch");
        assertEquals(outYou, cpu.getGR(3, 20), "your stones outside the home");
        assertEquals(outIt, cpu.getGR(3, 21), "stones of the watch outside the home");
    }

    @Test
    void backgammonFollowsTheRules() throws IOException {
        UC2000Asm.Result asm = UC2000Asm.assemble(
                Path.of(System.getProperty("jemu.basedir", System.getProperty("user.dir")), "apps/backgammon/backgammon.asm"), null);
        int waitFrom = asm.getLabels().get("playerWait");
        int waitTo = asm.getLabels().get("playerKey");
        UC2000Watch watch = watch();
        UC2000Cpu cpu = watch.getCpu();
        watch.runSeconds(2);
        watch.upload(resource("/backgammon.bin"), "backgammon");
        finishUpload(watch);
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("BACKGAMMON"), watch.getLcd().getText());
        press(watch, UC2000Cpu.KEY_RIGHT, 0.1);
        assertTrue(bgWaitForPlayer(watch, waitFrom, waitTo));
        int[] start = {0x20, 0x22, 0, 0, 0, 0, 0x15, 0, 0x13, 0, 0, 0, 0x25, 0x15, 0, 0, 0, 0x23, 0, 0x25, 0, 0, 0, 0, 0x12, 0x10};
        for (int a = 0; a < 26; a++) {
            assertEquals(start[a], bgPoint(watch, a), "start position, point " + a);
        }

        int moves = 0, hits = 0, refused = 0;
        int[] lastMine = null;
        for (int turn = 0; turn < 400 && !watch.getLcd().getText().contains("GEWONNEN"); turn++) {
            if (!bgWaitForPlayer(watch, waitFrom, waitTo)) {
                break;                                      // the game is over
            }
            if (lastMine != null) {
                watch.runSeconds(1.5);
                for (int a = 1; a < 25; a++) {      // the watch may only have hit stones
                    int now = bgPoint(watch, a) >> 4 == 1 ? bgPoint(watch, a) & 15 : 0;
                    assertTrue(now <= lastMine[a], "your stones on point " + a + " moved by themselves");
                }
                lastMine = null;
                if (!bgWaitForPlayer(watch, waitFrom, waitTo)) {
                    break;
                }
            }
            bgCheckStones(watch);
            boolean shown = false;          // (the cursor stone blinks: either state, retry while it redraws)
            for (int i = 0; i < 4 && !shown; i++) {
                shown = bgBoardShown(watch, 0) || bgBoardShown(watch, 1);
                watch.runSeconds(shown ? 0 : 0.13);
            }
            assertTrue(shown, "the board on the LCD differs from the stones in memory");
            int d0 = cpu.getGR(3, 16), d1 = cpu.getGR(3, 17);
            assertTrue(d0 >= 1 && d0 <= 6, "die " + d0);
            // the cursor point: a move that is not possible is refused
            int cur = cpu.getGR(3, 24) + 16 * cpu.getGR(3, 25);
            if (bgLegal(watch, cur, d0) == 0 && refused < 3) {
                int before = bgPoint(watch, cur);
                press(watch, UC2000Cpu.KEY_TRANSMIT, 0.5);
                assertEquals(before, bgPoint(watch, cur), "refused move from " + cur);
                refused++;
            }
            // play: bear off, hit, close a point, otherwise the stone furthest back
            int best = -1, bestScore = Integer.MIN_VALUE;
            for (int s = 0; s < 26; s++) {
                int kind = bgLegal(watch, s, d0);
                if (kind == 0) {
                    continue;
                }
                int score = kind * 100 + s;
                if (kind == 1 && (bgPoint(watch, s - d0) & 15) == 1) {
                    score += 50;
                }
                if ((bgPoint(watch, s) & 15) == 2) {
                    score -= 60;
                }
                if (score > bestScore) {
                    bestScore = score;
                    best = s;
                }
            }
            if (best < 0) {
                boolean other = false;
                for (int s = 0; s < 26 && d1 > 0; s++) {
                    other |= bgLegal(watch, s, d1) > 0;
                }
                assertTrue(other, "your turn although no move is possible");
                press(watch, UC2000Cpu.KEY_RIGHT, 0.3);     // swap the dice
                continue;
            }
            for (int i = 0; i < 30 && cpu.getGR(3, 24) + 16 * cpu.getGR(3, 25) != best; i++) {
                press(watch, UC2000Cpu.KEY_LEFT, 0.15);
            }
            assertEquals(best, cpu.getGR(3, 24) + 16 * cpu.getGR(3, 25), "cursor");
            int kind = bgLegal(watch, best, d0);
            hits += kind == 2 ? 1 : 0;
            if (d1 == 0) {
                // the last move of the turn, pressed twice by an impatient player: the
                // second press must not move a stone in the next turn
                lastMine = new int[26];
                for (int a = 1; a < 26; a++) {
                    lastMine[a] = bgPoint(watch, a) >> 4 == 1 ? bgPoint(watch, a) & 15 : 0;
                }
                lastMine[best]--;
                if (kind != 3) {
                    lastMine[best - d0]++;
                }
                press(watch, UC2000Cpu.KEY_TRANSMIT, 0.15);
                press(watch, UC2000Cpu.KEY_TRANSMIT, 0.3);
            } else {
                press(watch, UC2000Cpu.KEY_TRANSMIT, 0.3);
            }
            moves++;
        }
        watch.runSeconds(3);
        String text = watch.getLcd().getText();
        assertTrue(text.contains("GEWONNEN") || text.contains("VERLOREN"), "the game ends: " + text);
        assertTrue(moves > 30 && refused > 0, moves + " moves, " + refused + " refused, " + hits + " hits");
        if (text.contains("GEWONNEN")) {
            assertEquals(15, cpu.getGR(3, 22), "all your stones borne off");
        } else {
            assertEquals(15, cpu.getGR(3, 23), "all stones of the watch borne off");
        }
        press(watch, UC2000Cpu.KEY_MODE);
        assertTrue(watch.getLcd().getText().contains("ALARM"), watch.getLcd().getText());
    }

    /** Time of day in seconds from the firmware registers (bank 0: RA1 RA0 minutes, RB6 RB5 seconds). */
    private static int clockSeconds(UC2000Cpu cpu) {
        return (cpu.getGR(0, 1) * 10 + cpu.getGR(0, 0)) * 60 + cpu.getGR(0, 14) * 10 + cpu.getGR(0, 13);
    }

    /**
     * The firmware counts the minutes without a key in bank 0 RC0 and, after
     * 10 of them, goes back to the time (0x80D: automatic LCD redraw off,
     * mode 0). The games read the keys themselves, so their clock blocks
     * have to reset that counter - otherwise the cursor of Minensuche stopped
     * blinking after 10 minutes of play.
     */
    @Test
    void gamesDoNotFallBackToTheTimeAfterTenMinutes() throws IOException {
        for (String app : new String[] {"/invaders.bin", "/connect4.bin", "/mines.bin", "/ships.bin",
            "/mastermind.bin", "/lights.bin", "/frog.bin", "/hangman.bin", "/echo.bin", "/reversi.bin", "/snake.bin", "/blackjack.bin", "/backgammon.bin", "/breakout.bin", "/kniffel.bin", "/flappy.bin", "/dino.bin", "/hanoi.bin", "/racer.bin"}) {
            UC2000Watch watch = watch();
            watch.runSeconds(2);
            watch.upload(resource(app), "app");
            finishUpload(watch);
            press(watch, UC2000Cpu.KEY_MODE);       // title
            press(watch, UC2000Cpu.KEY_RIGHT, 1);   // start, then wait without a key
            watch.toggleBreakpoint(0x80F);          // the firmware's "10 minutes without a key"
            watch.runSeconds(11 * 60);
            assertTrue(!watch.isPaused(), app + ": the firmware went back to the time after 10 minutes");
        }
    }

    @Test
    void clockKeepsRunningDuringTheGames() throws IOException {
        for (String app : new String[] {"/invaders.bin", "/connect4.bin", "/mines.bin", "/ships.bin",
            "/mastermind.bin", "/lights.bin", "/frog.bin", "/hangman.bin", "/echo.bin", "/reversi.bin", "/snake.bin", "/blackjack.bin", "/backgammon.bin", "/breakout.bin", "/kniffel.bin", "/flappy.bin", "/dino.bin", "/hanoi.bin", "/racer.bin"}) {
            UC2000Watch watch = watch();
            watch.runSeconds(2);
            watch.upload(resource(app), "app");
            finishUpload(watch);
            press(watch, UC2000Cpu.KEY_MODE);       // title
            int before = clockSeconds(watch.getCpu());
            watch.runSeconds(10);
            press(watch, UC2000Cpu.KEY_RIGHT, 20);  // start, play (or wait) 20 s
            int advanced = clockSeconds(watch.getCpu()) - before;
            assertTrue(advanced >= 29 && advanced <= 32, app + ": the clock advanced " + advanced + " s in 30 s");
        }
    }
}
