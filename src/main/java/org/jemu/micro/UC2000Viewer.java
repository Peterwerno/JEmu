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

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.InputStream;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/**
 * Simple preview window for the low-level UC-2000 emulation: shows the LCD,
 * offers the four watch buttons and runs the firmware in real time.
 *
 * Keyboard: 1 / Left = left button (SET), 2 / M = MODE,
 * 3 / Space = TRANSMIT, 4 / Right = right button (SELECT).
 *
 * Requires UC2000.rom in src/main/resources.
 *
 * @author Peter Werno
 */
public class UC2000Viewer {

    /** Machine cycles per second: 32768 Hz main clock, 8 clocks per machine cycle. */
    private static final int MCYCLES_PER_SECOND = SeikoUC2000Hardware.MAIN_FREQ / 8;
    private static final int FPS = 60;

    /** Distance between two dots in screen pixels; a dot covers 80% of it. */
    private static final int DOT = 10;
    private static final int DOT_SIZE = DOT * 8 / 10;
    /** Characters are drawn in cells of 6x8 dots: one empty dot between characters and rows. */
    private static final int CELL_X = UC2000Charset.WIDTH + 1;
    private static final int CELL_Y = UC2000Charset.HEIGHT + 1;
    private static final int LCD_WIDTH = (UC2000LcdController.CHAR_COUNT_X * CELL_X - 1) * DOT;
    private static final int LCD_HEIGHT = (UC2000LcdController.CHAR_COUNT_Y * CELL_Y - 1) * DOT;
    private static final Color GLASS = new Color(0xC8, 0xD4, 0xB0);

    private final SeikoUC2000Hardware cpu;
    private final UC2000LcdController lcd;
    private final LcdPanel panel = new LcdPanel();
    private final JLabel status = new JLabel(" ");

    private long startNanos;
    private long emulatedMcycles;

    public UC2000Viewer(SeikoUC2000Hardware cpu, UC2000LcdController lcd) {
        this.cpu = cpu;
        this.lcd = lcd;
    }

    private void show() {
        JFrame frame = new JFrame("JEmu - Seiko UC-2000");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

        JPanel buttons = new JPanel(new FlowLayout());
        buttons.add(keyButton("SET (1)", SeikoUC2000Hardware.KEY_LEFT));
        buttons.add(keyButton("MODE (2)", SeikoUC2000Hardware.KEY_MODE));
        buttons.add(keyButton("TRANSMIT (3)", SeikoUC2000Hardware.KEY_TRANSMIT));
        buttons.add(keyButton("SELECT (4)", SeikoUC2000Hardware.KEY_RIGHT));

        this.status.setBorder(BorderFactory.createEmptyBorder(2, 8, 4, 8));

        frame.getContentPane().setBackground(Color.DARK_GRAY);
        frame.add(this.panel, BorderLayout.CENTER);
        JPanel south = new JPanel(new BorderLayout());
        south.add(buttons, BorderLayout.CENTER);
        south.add(this.status, BorderLayout.SOUTH);
        frame.add(south, BorderLayout.SOUTH);

        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(new Keys());

        frame.pack();
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);

        this.startNanos = System.nanoTime();
        new Timer(1000 / FPS, e -> tick()).start();
    }

    private JButton keyButton(String label, int key) {
        JButton button = new JButton(label);
        button.setFocusable(false);
        button.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                UC2000Viewer.this.cpu.pressKey(key);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                UC2000Viewer.this.cpu.releaseKey(key);
            }
        });
        return button;
    }

    /** Runs the emulation up to the current real time and repaints. */
    private void tick() {
        long target = (System.nanoTime() - this.startNanos) * MCYCLES_PER_SECOND / 1_000_000_000L;
        if (target - this.emulatedMcycles > MCYCLES_PER_SECOND) {
            // we fell far behind (e.g. window was suspended): skip ahead
            this.emulatedMcycles = target - MCYCLES_PER_SECOND / FPS;
        }
        while (this.emulatedMcycles < target) {
            this.emulatedMcycles += this.cpu.runNextOpCode();
        }
        this.status.setText(String.format("PC %03X   emulated time %.1f s",
                this.cpu.getPC(), this.cpu.getMachineCycles() / (double)MCYCLES_PER_SECOND));
        this.panel.repaint();
    }

    private class LcdPanel extends JPanel {
        private static final long serialVersionUID = 1L;

        LcdPanel() {
            setPreferredSize(new Dimension(LCD_WIDTH + 40, LCD_HEIGHT + 40));
            setBackground(Color.DARK_GRAY);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            int ox = (getWidth() - LCD_WIDTH) / 2;
            int oy = (getHeight() - LCD_HEIGHT) / 2;
            g.setColor(GLASS);
            g.fillRect(ox - 8, oy - 8, LCD_WIDTH + 16, LCD_HEIGHT + 16);
            for (int y = 0; y < UC2000LcdController.HEIGHT; y++) {
                int py = oy + ((y / UC2000Charset.HEIGHT) * CELL_Y + y % UC2000Charset.HEIGHT) * DOT;
                for (int x = 0; x < UC2000LcdController.WIDTH; x++) {
                    double o = UC2000Viewer.this.lcd.getPixelOpacity(x, y);
                    if (o <= 0) continue;
                    int px = ox + ((x / UC2000Charset.WIDTH) * CELL_X + x % UC2000Charset.WIDTH) * DOT;
                    g.setColor(new Color((int)(GLASS.getRed() * (1 - o)), (int)(GLASS.getGreen() * (1 - o)),
                            (int)(GLASS.getBlue() * (1 - o))));
                    g.fillRect(px, py, DOT_SIZE, DOT_SIZE);
                }
            }
        }
    }

    private class Keys implements KeyEventDispatcher {
        /** Keys currently held, to ignore the auto-repeat of the host keyboard. */
        private final boolean[] held = new boolean[4];

        @Override
        public boolean dispatchKeyEvent(KeyEvent e) {
            int key;
            switch (e.getKeyCode()) {
                case KeyEvent.VK_1: case KeyEvent.VK_LEFT:  key = SeikoUC2000Hardware.KEY_LEFT; break;
                case KeyEvent.VK_2: case KeyEvent.VK_M:     key = SeikoUC2000Hardware.KEY_MODE; break;
                case KeyEvent.VK_3: case KeyEvent.VK_SPACE: key = SeikoUC2000Hardware.KEY_TRANSMIT; break;
                case KeyEvent.VK_4: case KeyEvent.VK_RIGHT: key = SeikoUC2000Hardware.KEY_RIGHT; break;
                default: return false;
            }
            if (e.getID() == KeyEvent.KEY_PRESSED && !this.held[key]) {
                this.held[key] = true;
                UC2000Viewer.this.cpu.pressKey(key);
            }
            else if (e.getID() == KeyEvent.KEY_RELEASED) {
                this.held[key] = false;
                UC2000Viewer.this.cpu.releaseKey(key);
            }
            return true;
        }
    }

    public static void main(String[] args) throws Exception {
        UC2000Memory memory = new UC2000Memory();
        try (InputStream rom = UC2000Viewer.class.getResourceAsStream("/UC2000.rom")) {
            if (rom == null) {
                JOptionPane.showMessageDialog(null,
                        "UC2000.rom not found.\nPlease copy it to src/main/resources (see README).",
                        "JEmu", JOptionPane.ERROR_MESSAGE);
                return;
            }
            memory.setInternal(rom);
        }
        UC2000LcdController lcd = new UC2000LcdController();
        SeikoUC2000Hardware cpu = new SeikoUC2000Hardware(memory, lcd, null, null);
        SwingUtilities.invokeLater(() -> new UC2000Viewer(cpu, lcd).show());
    }
}
