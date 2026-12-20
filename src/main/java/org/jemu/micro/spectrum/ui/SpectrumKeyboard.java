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
package org.jemu.micro.spectrum.ui;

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

import org.jemu.micro.spectrum.ZXSpectrum.Key;

/**
 * The keyboard of the 48K Spectrum as it is printed on the machine (legends
 * taken from the ROM's key tables): on every key the character, in red what
 * SYMBOL SHIFT gives and in white the keyword (K cursor, or the colour on the
 * digits); above the key in green the extended mode (E cursor: CAPS SHIFT and
 * SYMBOL SHIFT together, then the key; on the digits in white what CAPS
 * SHIFT gives), below it in red extended mode with SYMBOL SHIFT. Keys can be
 * clicked; the two shift keys stay down until the next key.
 */
public class SpectrumKeyboard extends JComponent {

    private static final long serialVersionUID = 1L;

    /** One key: matrix key, face, red symbol, keyword, legend above, legend below. */
    private record Cap(Key key, String face, String symbol, String keyword, String above, String below) {
    }

    private static final Cap[][] ROWS = {
        {
            new Cap(Key.K1, "1", "!", "BLUE", "EDIT", "DEF FN"),
            new Cap(Key.K2, "2", "@", "RED", "CAPS LOCK", "FN"),
            new Cap(Key.K3, "3", "#", "MAGENTA", "TRUE VIDEO", "LINE"),
            new Cap(Key.K4, "4", "$", "GREEN", "INV. VIDEO", "OPEN #"),
            new Cap(Key.K5, "5", "%", "CYAN", "\u2190", "CLOSE #"),
            new Cap(Key.K6, "6", "&", "YELLOW", "\u2193", "MOVE"),
            new Cap(Key.K7, "7", "'", "WHITE", "\u2191", "ERASE"),
            new Cap(Key.K8, "8", "(", "", "\u2192", "POINT"),
            new Cap(Key.K9, "9", ")", "", "GRAPHICS", "CAT"),
            new Cap(Key.K0, "0", "_", "BLACK", "DELETE", "FORMAT")
        },
        {
            new Cap(Key.Q, "Q", "<=", "PLOT", "SIN", "ASN"),
            new Cap(Key.W, "W", "<>", "DRAW", "COS", "ACS"),
            new Cap(Key.E, "E", ">=", "REM", "TAN", "ATN"),
            new Cap(Key.R, "R", "<", "RUN", "INT", "VERIFY"),
            new Cap(Key.T, "T", ">", "RANDOMIZE", "RND", "MERGE"),
            new Cap(Key.Y, "Y", "AND", "RETURN", "STR$", "["),
            new Cap(Key.U, "U", "OR", "IF", "CHR$", "]"),
            new Cap(Key.I, "I", "AT", "INPUT", "CODE", "IN"),
            new Cap(Key.O, "O", ";", "POKE", "PEEK", "OUT"),
            new Cap(Key.P, "P", "\"", "PRINT", "TAB", "\u00a9")
        },
        {
            new Cap(Key.A, "A", "STOP", "NEW", "READ", "~"),
            new Cap(Key.S, "S", "NOT", "SAVE", "RESTORE", "|"),
            new Cap(Key.D, "D", "STEP", "DIM", "DATA", "\\"),
            new Cap(Key.F, "F", "TO", "FOR", "SGN", "{"),
            new Cap(Key.G, "G", "THEN", "GO TO", "ABS", "}"),
            new Cap(Key.H, "H", "^", "GO SUB", "SQR", "CIRCLE"),
            new Cap(Key.J, "J", "-", "LOAD", "VAL", "VAL$"),
            new Cap(Key.K, "K", "+", "LIST", "LEN", "SCREEN$"),
            new Cap(Key.L, "L", "=", "LET", "USR", "ATTR"),
            new Cap(Key.ENTER, "ENTER", "", "", "", "")
        },
        {
            new Cap(Key.CAPS_SHIFT, "CAPS\nSHIFT", "", "", "", ""),
            new Cap(Key.Z, "Z", ":", "COPY", "LN", "BEEP"),
            new Cap(Key.X, "X", "\u00a3", "CLEAR", "EXP", "INK"),
            new Cap(Key.C, "C", "?", "CONTINUE", "LPRINT", "PAPER"),
            new Cap(Key.V, "V", "/", "CLS", "LLIST", "FLASH"),
            new Cap(Key.B, "B", "*", "BORDER", "BIN", "BRIGHT"),
            new Cap(Key.N, "N", ",", "NEXT", "INKEY$", "OVER"),
            new Cap(Key.M, "M", ".", "PAUSE", "PI", "INVERSE"),
            new Cap(Key.SYMBOL_SHIFT, "SYMBOL\nSHIFT", "", "", "", ""),
            new Cap(Key.SPACE, "BREAK\nSPACE", "", "", "", "")
        }
    };

    private static final int KEY_W = 62;
    private static final int KEY_H = 40;
    private static final int GAP_X = 6;
    private static final int LABEL_H = 13;
    private static final int ROW_H = LABEL_H + KEY_H + LABEL_H + 4;
    private static final int MARGIN = 10;

    private static final Color BACKGROUND = new Color(0x12, 0x12, 0x14);
    private static final Color KEY = new Color(0x3a, 0x3a, 0x3e);
    private static final Color KEY_EDGE = new Color(0x5a, 0x5a, 0x62);
    private static final Color KEY_DOWN = new Color(0x6a, 0x6a, 0x40);
    private static final Color WHITE = new Color(0xee, 0xee, 0xe8);
    private static final Color GREEN = new Color(0x40, 0xc8, 0x60);
    private static final Color RED = new Color(0xf0, 0x50, 0x48);
    private static final Color STRIPES[] = {new Color(0xd0, 0x20, 0x20), new Color(0xe8, 0xc0, 0x20),
        new Color(0x30, 0xa0, 0x40), new Color(0x20, 0x80, 0xd0)};

    private final Font faceFont = new Font(Font.SANS_SERIF, Font.BOLD, 18);
    private final Font smallFaceFont = new Font(Font.SANS_SERIF, Font.BOLD, 10);
    private final Font keyFont = new Font(Font.SANS_SERIF, Font.BOLD, 9);
    private final Font labelFont = new Font(Font.SANS_SERIF, Font.PLAIN, 10);

    private final Consumer<Set<Key>> onChange;
    private Predicate<Key> pressedState = k -> false;
    private final Set<Key> mouseKeys = EnumSet.noneOf(Key.class);
    private final Set<Key> latched = EnumSet.noneOf(Key.class);
    private long lastPressedMask = -1;

    /**
     * @param onChange gets the keys held with the mouse whenever they change
     */
    public SpectrumKeyboard(Consumer<Set<Key>> onChange) {
        this.onChange = onChange;
        setPreferredSize(new Dimension(2 * MARGIN + 10 * KEY_W + 9 * GAP_X + KEY_W / 2,
                2 * MARGIN + 4 * ROW_H + 6));
        setOpaque(true);
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                Key k = keyAt(e.getX() - offset(), e.getY());
                if (k == null) {
                    return;
                }
                if (k == Key.CAPS_SHIFT || k == Key.SYMBOL_SHIFT) {
                    if (!latched.remove(k)) {
                        latched.add(k);
                    }
                    mouseKeys.clear();
                    mouseKeys.addAll(latched);
                } else {
                    mouseKeys.add(k);
                }
                changed();
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (mouseKeys.isEmpty() || latched.containsAll(mouseKeys)) {
                    return;
                }
                mouseKeys.clear();
                latched.clear();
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
        onChange.accept(mouseKeys.isEmpty() ? EnumSet.noneOf(Key.class) : EnumSet.copyOf(mouseKeys));
        lastPressedMask = -1;
        repaint();
    }

    private int offset() {
        return Math.max(0, (getWidth() - getPreferredSize().width) / 2);
    }

    private Rectangle bounds(int row, int col) {
        int x = MARGIN + row * KEY_W / 6 + col * (KEY_W + GAP_X);
        int y = MARGIN + 6 + row * ROW_H + LABEL_H;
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
        int off = offset();
        g2.translate(off, 0);
        // the rainbow in the corner
        int w = getPreferredSize().width;
        for (int i = 0; i < STRIPES.length; i++) {
            g2.setColor(STRIPES[i]);
            g2.fillRect(w - MARGIN - 60 + i * 12, 4, 10, 6);
        }
        for (int r = 0; r < ROWS.length; r++) {
            for (int c = 0; c < ROWS[r].length; c++) {
                drawCap(g2, ROWS[r][c], bounds(r, c));
            }
        }
        g2.translate(-off, 0);
    }

    private void drawCap(Graphics2D g2, Cap cap, Rectangle b) {
        boolean down = pressedState.test(cap.key()) || mouseKeys.contains(cap.key());
        g2.setColor(down ? KEY_DOWN : KEY);
        g2.fillRoundRect(b.x, b.y, b.width, b.height, 6, 6);
        g2.setColor(KEY_EDGE);
        g2.drawRoundRect(b.x, b.y, b.width, b.height, 6, 6);

        boolean digit = cap.face().length() == 1 && Character.isDigit(cap.face().charAt(0));
        g2.setFont(labelFont);
        g2.setColor(digit ? WHITE : GREEN);
        centered(g2, cap.above(), b.x + b.width / 2, b.y - 3);
        g2.setColor(RED);
        centered(g2, cap.below(), b.x + b.width / 2, b.y + b.height + LABEL_H - 2);

        if (cap.face().length() > 1) {
            g2.setFont(smallFaceFont);
            g2.setColor(cap.key() == Key.SYMBOL_SHIFT ? RED : WHITE);
            String[] lines = cap.face().split("\n");
            int baseline = b.y + b.height / 2 - (lines.length - 1) * 6 + 4;
            for (String line : lines) {
                centered(g2, line, b.x + b.width / 2, baseline);
                baseline += 12;
            }
            return;
        }
        g2.setFont(faceFont);
        g2.setColor(WHITE);
        g2.drawString(cap.face(), b.x + 6, b.y + 18);
        g2.setFont(keyFont);
        g2.setColor(RED);
        FontMetrics fm = g2.getFontMetrics();
        g2.drawString(cap.symbol(), b.x + b.width - 5 - fm.stringWidth(cap.symbol()), b.y + 13);
        g2.setColor(WHITE);
        centered(g2, cap.keyword(), b.x + b.width / 2, b.y + b.height - 6);
    }

    private static void centered(Graphics2D g2, String text, int cx, int baseline) {
        if (text.isEmpty()) {
            return;
        }
        FontMetrics fm = g2.getFontMetrics();
        g2.drawString(text, cx - fm.stringWidth(text) / 2, baseline);
    }
}
