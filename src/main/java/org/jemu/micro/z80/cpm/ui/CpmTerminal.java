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
package org.jemu.micro.z80.cpm.ui;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.util.Arrays;

import javax.swing.JComponent;

/**
 * An 80x24 character terminal as it was connected to CP/M machines.
 * Understands CR, LF, BS, BEL, FF and ^Z (clear screen), VT52 escapes
 * (ESC Y row col, ESC H, ESC J, ESC K, ESC E) and the ADM-3A cursor
 * address ESC = row col.
 */
public class CpmTerminal extends JComponent {

    private static final long serialVersionUID = 1L;

    public static final int COLUMNS = 80;
    public static final int ROWS = 24;

    private static final Color BACKGROUND = new Color(0x10, 0x14, 0x10);
    private static final Color FOREGROUND = new Color(0x7C, 0xF0, 0x8C);

    private final char[][] screen = new char[ROWS][COLUMNS];
    private int cursorX;
    private int cursorY;
    private boolean cursorVisible = true;

    /** Escape state: 0 none, 1 after ESC, 2/3 waiting for row/column. */
    private int escape;
    private int escapeRow;

    private final Font font = new Font(Font.MONOSPACED, Font.PLAIN, 15);
    private int charWidth;
    private int charHeight;
    private int ascent;

    public CpmTerminal() {
        clear();
        setFocusable(true);
        setOpaque(true);
        FontMetrics fm = getFontMetrics(font);
        charWidth = fm.charWidth('M');
        charHeight = fm.getHeight();
        ascent = fm.getAscent();
        setPreferredSize(new Dimension(COLUMNS * charWidth + 16, ROWS * charHeight + 16));
    }

    /** Clears the screen and puts the cursor home. */
    public final void clear() {
        for (char[] row : screen) {
            Arrays.fill(row, ' ');
        }
        cursorX = 0;
        cursorY = 0;
        escape = 0;
        repaint();
    }

    public void setCursorVisible(boolean visible) {
        if (visible != cursorVisible) {
            cursorVisible = visible;
            repaint();
        }
    }

    /** Writes text (call on the event dispatch thread). */
    public void write(CharSequence text) {
        for (int k = 0; k < text.length(); k++) {
            put(text.charAt(k) & 0x7F);
        }
        repaint();
    }

    /** The visible text, rows separated by '\n' (trailing blanks removed). */
    public String getText() {
        StringBuilder sb = new StringBuilder();
        for (char[] row : screen) {
            sb.append(new String(row).stripTrailing()).append('\n');
        }
        return sb.toString();
    }

    private void put(int ch) {
        switch (escape) {
            case 1:
                escape = 0;
                switch (ch) {
                    case 'Y':
                    case '=':
                        escape = 2;
                        return;
                    case 'H':
                        cursorX = 0;
                        cursorY = 0;
                        return;
                    case 'E':
                        clear();
                        return;
                    case 'J':
                        clearToEndOfLine();
                        for (int y = cursorY + 1; y < ROWS; y++) {
                            Arrays.fill(screen[y], ' ');
                        }
                        return;
                    case 'K':
                        clearToEndOfLine();
                        return;
                    default:
                        return;
                }
            case 2:
                escapeRow = ch - 32;
                escape = 3;
                return;
            case 3:
                escape = 0;
                cursorY = Math.max(0, Math.min(ROWS - 1, escapeRow));
                cursorX = Math.max(0, Math.min(COLUMNS - 1, ch - 32));
                return;
            default:
                break;
        }
        switch (ch) {
            case '\r':
                cursorX = 0;
                break;
            case '\n':
                lineFeed();
                break;
            case 8:
                if (cursorX > 0) {
                    cursorX--;
                }
                break;
            case 7:
                Toolkit.getDefaultToolkit().beep();
                break;
            case 9:
                cursorX = Math.min(COLUMNS - 1, (cursorX + 8) & ~7);
                break;
            case 0x0C:
            case 0x1A:
                clear();
                break;
            case 0x1B:
                escape = 1;
                break;
            default:
                if (ch >= ' ' && ch < 0x7F) {
                    if (cursorX >= COLUMNS) {
                        cursorX = 0;
                        lineFeed();
                    }
                    screen[cursorY][cursorX++] = (char) ch;
                }
                break;
        }
    }

    private void clearToEndOfLine() {
        for (int x = Math.min(cursorX, COLUMNS); x < COLUMNS; x++) {
            screen[cursorY][x] = ' ';
        }
    }

    private void lineFeed() {
        if (cursorY < ROWS - 1) {
            cursorY++;
            return;
        }
        char[] first = screen[0];
        System.arraycopy(screen, 1, screen, 0, ROWS - 1);
        Arrays.fill(first, ' ');
        screen[ROWS - 1] = first;
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g;
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setColor(BACKGROUND);
        g2.fillRect(0, 0, getWidth(), getHeight());
        int left = Math.max(8, (getWidth() - COLUMNS * charWidth) / 2);
        int top = Math.max(8, (getHeight() - ROWS * charHeight) / 2);
        g2.setFont(font);
        g2.setColor(FOREGROUND);
        for (int y = 0; y < ROWS; y++) {
            g2.drawChars(screen[y], 0, COLUMNS, left, top + y * charHeight + ascent);
        }
        if (cursorVisible) {
            int x = Math.min(cursorX, COLUMNS - 1);
            g2.fillRect(left + x * charWidth, top + cursorY * charHeight + charHeight - 3,
                    charWidth, 2);
        }
    }
}
