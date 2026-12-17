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
package org.jemu.micro.zx81.ui;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.EnumSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

import javax.swing.JComponent;

import org.jemu.micro.zx81.ZX81.Key;

/**
 * The keyboard of the ZX81 as it is printed on the machine: on every key the
 * character and (red) what SHIFT gives, above it the function (FUNCTION
 * mode), below it the keyword (K cursor). Keys can be clicked: SHIFT stays
 * down until the next key, so Shift and then P gives '"'.
 */
public class ZX81Keyboard extends JComponent {

    private static final long serialVersionUID = 1L;

    /** One key: the matrix key, its face, the red shifted legend, the keyword below, the function above. */
    private record Cap(Key key, String face, String shifted, String keyword, String function) {
    }

    private static final Cap[][] ROWS = {
        {
            new Cap(Key.N1, "1", "EDIT", "", ""),
            new Cap(Key.N2, "2", "AND", "", ""),
            new Cap(Key.N3, "3", "THEN", "", ""),
            new Cap(Key.N4, "4", "TO", "", ""),
            new Cap(Key.N5, "5", "\u2190", "", ""),
            new Cap(Key.N6, "6", "\u2193", "", ""),
            new Cap(Key.N7, "7", "\u2191", "", ""),
            new Cap(Key.N8, "8", "\u2192", "", ""),
            new Cap(Key.N9, "9", "GRAPHICS", "", ""),
            new Cap(Key.N0, "0", "RUBOUT", "", "")
        },
        {
            new Cap(Key.Q, "Q", "\"\"", "PLOT", "SIN"),
            new Cap(Key.W, "W", "OR", "UNPLOT", "COS"),
            new Cap(Key.E, "E", "STEP", "REM", "TAN"),
            new Cap(Key.R, "R", "<=", "RUN", "INT"),
            new Cap(Key.T, "T", "<>", "RAND", "RND"),
            new Cap(Key.Y, "Y", ">=", "RETURN", "STR$"),
            new Cap(Key.U, "U", "$", "IF", "CHR$"),
            new Cap(Key.I, "I", "(", "INPUT", "CODE"),
            new Cap(Key.O, "O", ")", "POKE", "PEEK"),
            new Cap(Key.P, "P", "\"", "PRINT", "TAB")
        },
        {
            new Cap(Key.A, "A", "STOP", "NEW", "ASN"),
            new Cap(Key.S, "S", "LPRINT", "SAVE", "ACS"),
            new Cap(Key.D, "D", "SLOW", "DIM", "ATN"),
            new Cap(Key.F, "F", "FAST", "FOR", "SGN"),
            new Cap(Key.G, "G", "LLIST", "GOTO", "ABS"),
            new Cap(Key.H, "H", "**", "GOSUB", "SQR"),
            new Cap(Key.J, "J", "-", "LOAD", "VAL"),
            new Cap(Key.K, "K", "+", "LIST", "LEN"),
            new Cap(Key.L, "L", "=", "LET", "USR"),
            new Cap(Key.ENTER, "NEW\nLINE", "FUNCTION", "", "")
        },
        {
            new Cap(Key.SHIFT, "SHIFT", "", "", ""),
            new Cap(Key.Z, "Z", ":", "COPY", "LN"),
            new Cap(Key.X, "X", ";", "CLEAR", "EXP"),
            new Cap(Key.C, "C", "?", "CONT", "AT"),
            new Cap(Key.V, "V", "/", "CLS", ""),
            new Cap(Key.B, "B", "*", "SCROLL", "INKEY$"),
            new Cap(Key.N, "N", "<", "NEXT", "NOT"),
            new Cap(Key.M, "M", ">", "PAUSE", "PI"),
            new Cap(Key.DOT, ".", ",", "", ""),
            new Cap(Key.SPACE, "SPACE", "\u00a3", "BREAK", "")
        }
    };

    private static final int KEY_W = 58;
    private static final int KEY_H = 38;
    private static final int GAP_X = 6;
    private static final int LABEL_H = 13;
    private static final int ROW_H = LABEL_H + KEY_H + LABEL_H + 4;
    private static final int MARGIN = 10;

    private static final Color BACKGROUND = new Color(0x16, 0x16, 0x18);
    private static final Color KEY = new Color(0x2c, 0x2c, 0x30);
    private static final Color KEY_EDGE = new Color(0x55, 0x55, 0x5c);
    private static final Color KEY_DOWN = new Color(0x6a, 0x6a, 0x40);
    private static final Color WHITE = new Color(0xee, 0xee, 0xe8);
    private static final Color LABEL = new Color(0xb8, 0xb8, 0xb0);
    private static final Color RED = new Color(0xf0, 0x50, 0x48);

    private final Font faceFont = new Font(Font.SANS_SERIF, Font.BOLD, 17);
    private final Font smallFaceFont = new Font(Font.SANS_SERIF, Font.BOLD, 10);
    private final Font redFont = new Font(Font.SANS_SERIF, Font.BOLD, 9);
    private final Font labelFont = new Font(Font.SANS_SERIF, Font.PLAIN, 10);

    private final Consumer<Set<Key>> onChange;
    private Predicate<Key> pressedState = k -> false;
    private final Set<Key> mouseKeys = EnumSet.noneOf(Key.class);
    private boolean shiftLatched;
    private long lastPressedMask = -1;

    /**
     * @param onChange gets the keys held with the mouse whenever they change
     */
    public ZX81Keyboard(Consumer<Set<Key>> onChange) {
        this.onChange = onChange;
        setPreferredSize(new Dimension(2 * MARGIN + 10 * KEY_W + 9 * GAP_X + KEY_W / 2,
                2 * MARGIN + 4 * ROW_H));
        setOpaque(true);
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                Key k = keyAt(e.getX(), e.getY());
                if (k == null) {
                    return;
                }
                if (k == Key.SHIFT) {
                    shiftLatched = !shiftLatched;
                    mouseKeys.clear();
                    if (shiftLatched) {
                        mouseKeys.add(Key.SHIFT);
                    }
                } else {
                    mouseKeys.add(k);
                }
                changed();
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (mouseKeys.isEmpty() || (mouseKeys.size() == 1 && shiftLatched)) {
                    return;
                }
                mouseKeys.clear();
                shiftLatched = false;
                changed();
            }
        };
        addMouseListener(mouse);
    }

    /** Where to ask which keys are down (for drawing them pressed). */
    public void setPressedState(Predicate<Key> pressed) {
        this.pressedState = pressed;
    }

    /** Repaints if the pressed keys changed (call regularly). */
    public void refresh() {
        long mask = 0;
        for (Key k : Key.values()) {
            if (pressedState.test(k)) {
                mask |= 1L << (k.row * 5 + k.bit);
            }
        }
        if (mask != lastPressedMask) {
            lastPressedMask = mask;
            repaint();
        }
    }

    private void changed() {
        onChange.accept(EnumSet.copyOf(mouseKeys.isEmpty() ? EnumSet.noneOf(Key.class) : mouseKeys));
        lastPressedMask = -1;
        repaint();
    }

    private Rectangle bounds(int row, int col) {
        int x = MARGIN + row * KEY_W / 6 + col * (KEY_W + GAP_X);
        int y = MARGIN + row * ROW_H + LABEL_H;
        return new Rectangle(x, y, KEY_W, KEY_H);
    }

    private Key keyAt(int x, int y) {
        for (int r = 0; r < ROWS.length; r++) {
            for (int c = 0; c < ROWS[r].length; c++) {
                Rectangle b = bounds(r, c);
                b.grow(GAP_X / 2, LABEL_H / 2);
                if (b.contains(x, y)) {
                    return ROWS[r][c].key();
                }
            }
        }
        return null;
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g;
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setColor(BACKGROUND);
        g2.fillRect(0, 0, getWidth(), getHeight());
        int offset = Math.max(0, (getWidth() - getPreferredSize().width) / 2);
        g2.translate(offset, 0);
        for (int r = 0; r < ROWS.length; r++) {
            for (int c = 0; c < ROWS[r].length; c++) {
                drawCap(g2, ROWS[r][c], bounds(r, c));
            }
        }
        g2.translate(-offset, 0);
    }

    private void drawCap(Graphics2D g2, Cap cap, Rectangle b) {
        boolean down = pressedState.test(cap.key()) || mouseKeys.contains(cap.key());
        g2.setColor(down ? KEY_DOWN : KEY);
        g2.fillRoundRect(b.x, b.y, b.width, b.height, 8, 8);
        g2.setColor(KEY_EDGE);
        g2.drawRoundRect(b.x, b.y, b.width, b.height, 8, 8);

        // function above, keyword below the key
        g2.setFont(labelFont);
        g2.setColor(LABEL);
        centered(g2, cap.function(), b.x + b.width / 2, b.y - 3);
        g2.setColor(WHITE);
        centered(g2, cap.keyword(), b.x + b.width / 2, b.y + b.height + LABEL_H - 2);

        // red shifted legend at the top of the key
        g2.setFont(redFont);
        g2.setColor(RED);
        centered(g2, cap.shifted(), b.x + b.width / 2, b.y + 11);

        // the character
        boolean longFace = cap.face().length() > 1;
        g2.setFont(longFace ? smallFaceFont : faceFont);
        g2.setColor(cap.key() == Key.SHIFT ? RED : WHITE);
        String[] lines = cap.face().split("\n");
        int baseline = longFace ? b.y + b.height - 7 - (lines.length - 1) * 11 : b.y + b.height - 6;
        for (String line : lines) {
            centered(g2, line, b.x + b.width / 2, baseline);
            baseline += 11;
        }
    }

    private static void centered(Graphics2D g2, String text, int cx, int baseline) {
        if (text.isEmpty()) {
            return;
        }
        FontMetrics fm = g2.getFontMetrics();
        g2.drawString(text, cx - fm.stringWidth(text) / 2, baseline);
    }
}
