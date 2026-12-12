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
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.filechooser.FileNameExtensionFilter;

/**
 * Window for the low-level UC-2000 emulation: shows the LCD, offers the four
 * watch buttons, plays the sounds and runs the firmware in real time.
 * Applications are uploaded through the emulated TRANSMIT interface (menu
 * "Application"); during an upload the emulation runs faster.
 *
 * Keyboard: 1 / Left = left button (SET), 2 / M = MODE,
 * 3 / Space = TRANSMIT, 4 / Right = right button (SELECT),
 * + / - = contrast (like the CNT key of the UC-2200 keyboard).
 *
 * Requires UC2000.rom in src/main/resources.
 *
 * @author Peter Werno
 */
public class UC2000Viewer {

    private static final int MCYCLES_PER_SECOND = UC2000Watch.MCYCLES_PER_SECOND;
    private static final int FPS = 60;
    private static final int UPLOAD_SPEED = 25;

    /** Applications delivered as resources: {menu label, resource}; null = separator. */
    private static final String[][] BUILTIN_APPS = {
        {"Tetris", "/tetris.bin"},
        {"Race", "/race.bin"},
        {"Card", "/card.bin"},
        {"Hit", "/hit.bin"},
        {"Amida", "/amida.bin"},
        {"Schedule", "/sched.bin"},
        null,
        // own developments, sources in apps/
        {"Space Invaders", "/invaders.bin"},
        {"Vier gewinnt (SET: gegen die Uhr, SELECT: zu zweit)", "/connect4.bin"},
        {"Minensuche (TRANSMIT lang = Flagge)", "/mines.bin"},
        {"Schiffe versenken", "/ships.bin"},
        {"Mastermind (TRANSMIT lang = ältere Versuche)", "/mastermind.bin"},
        {"Lights Out (TRANSMIT lang = Level neu)", "/lights.bin"},
        // homebrew by azya52, https://github.com/azya52/seiko/tree/master/apps
        {"The Platformer", "/platformer.bin"},
        {"Watch faces (FacePack: SELECT+MODE changes face)", "/facepack.bin"},
        {"Graphic mode demo", "/graphicmode.bin"},
    };

    /** Distance between two dots in screen pixels; a dot covers 80% of it. */
    private static final int DOT = 10;
    private static final int DOT_SIZE = DOT * 8 / 10;
    /** Characters are drawn in cells of 6x8 dots: one empty dot between characters and rows. */
    private static final int CELL_X = UC2000Charset.WIDTH + 1;
    private static final int CELL_Y = UC2000Charset.HEIGHT + 1;
    private static final int LCD_WIDTH = (UC2000LcdController.CHAR_COUNT_X * CELL_X - 1) * DOT;
    private static final int LCD_HEIGHT = (UC2000LcdController.CHAR_COUNT_Y * CELL_Y - 1) * DOT;
    private static final Color GLASS = new Color(0xC8, 0xD4, 0xB0);

    private final UC2000Watch watch;
    private final UC2000LcdController lcd;
    private final LcdPanel panel = new LcdPanel();
    private final JLabel status = new JLabel(" ");
    private JFrame frame;

    private UC2000DebuggerWindow debugger;

    private long lastNanos;
    private double targetMcycles;
    private String message = "";

    public UC2000Viewer(UC2000Watch watch) {
        this.watch = watch;
        this.lcd = watch.getLcd();
        watch.setStatusListener(s -> this.message = s);
    }

    private void show() {
        this.frame = new JFrame("JEmu - Seiko UC-2000");
        this.frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        this.frame.setJMenuBar(menu());

        JPanel buttons = new JPanel(new FlowLayout());
        buttons.add(keyButton("SET (1)", SeikoUC2000Hardware.KEY_LEFT));
        buttons.add(keyButton("MODE (2)", SeikoUC2000Hardware.KEY_MODE));
        buttons.add(keyButton("TRANSMIT (3)", SeikoUC2000Hardware.KEY_TRANSMIT));
        buttons.add(keyButton("SELECT (4)", SeikoUC2000Hardware.KEY_RIGHT));

        this.status.setBorder(BorderFactory.createEmptyBorder(2, 8, 4, 8));

        this.frame.getContentPane().setBackground(Color.DARK_GRAY);
        this.frame.add(this.panel, BorderLayout.CENTER);
        JPanel south = new JPanel(new BorderLayout());
        south.add(buttons, BorderLayout.CENTER);
        south.add(this.status, BorderLayout.SOUTH);
        this.frame.add(south, BorderLayout.SOUTH);

        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(new Keys());

        this.frame.pack();
        this.frame.setLocationRelativeTo(null);
        this.frame.setVisible(true);

        this.lastNanos = System.nanoTime();
        this.targetMcycles = this.watch.getMachineCycles();
        new Timer(1000 / FPS, e -> tick()).start();
    }

    private JMenuBar menu() {
        JMenu apps = new JMenu("Application");
        for (String[] app : BUILTIN_APPS) {
            if (app == null) {
                apps.addSeparator();
                continue;
            }
            JMenuItem item = new JMenuItem("Upload " + app[0]);
            item.addActionListener(e -> uploadResource(app[0], app[1]));
            apps.add(item);
        }
        apps.addSeparator();
        JMenuItem fromFile = new JMenuItem("Upload from file...");
        fromFile.addActionListener(e -> uploadFile());
        apps.add(fromFile);

        JMenu display = new JMenu("Display");
        JMenuItem more = new JMenuItem("Contrast +   (key +)");
        more.addActionListener(e -> contrast(1));
        display.add(more);
        JMenuItem less = new JMenuItem("Contrast -   (key -)");
        less.addActionListener(e -> contrast(-1));
        display.add(less);

        JMenu debug = new JMenu("Debug");
        JMenuItem debuggerItem = new JMenuItem("Debugger...");
        debuggerItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_D, InputEvent.CTRL_DOWN_MASK));
        debuggerItem.addActionListener(e -> showDebugger());
        debug.add(debuggerItem);
        JMenuItem pauseItem = new JMenuItem("Pause / continue");
        pauseItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_P, InputEvent.CTRL_DOWN_MASK));
        pauseItem.addActionListener(e -> {
            if (this.watch.isPaused()) {
                this.watch.resume();
            }
            else {
                this.watch.pause();
            }
        });
        debug.add(pauseItem);

        JMenuBar bar = new JMenuBar();
        bar.add(apps);
        bar.add(display);
        bar.add(debug);
        return bar;
    }

    private void uploadResource(String name, String resource) {
        try (InputStream in = UC2000Viewer.class.getResourceAsStream(resource)) {
            if (in == null) {
                this.message = name + " not found (" + resource + ")";
                return;
            }
            startUpload(in.readAllBytes(), name);
        }
        catch (IOException ex) {
            this.message = "Cannot read " + resource + ": " + ex.getMessage();
        }
    }

    private void uploadFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("UC-2000 applications (*.bin, *.ram)", "bin", "ram"));
        if (chooser.showOpenDialog(this.frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File file = chooser.getSelectedFile();
        try {
            startUpload(Files.readAllBytes(file.toPath()), file.getName());
        }
        catch (IOException ex) {
            this.message = "Cannot read " + file + ": " + ex.getMessage();
        }
    }

    private void startUpload(byte[] image, String name) {
        if (this.watch.isBusy()) {
            this.message = "Please wait - an upload is in progress";
            return;
        }
        if (image.length > UC2000Memory.EXTERNAL_SIZE) {
            this.message = name + " is too large (" + image.length + " bytes, max. 2048)";
            return;
        }
        this.watch.upload(image, name);
    }

    private void showDebugger() {
        if (this.debugger == null) {
            this.debugger = new UC2000DebuggerWindow(this.watch);
        }
        this.debugger.setVisible(true);
        this.debugger.toFront();
    }

    /** Changes the contrast through the emulated keyboard (CNT key). */
    private void contrast(int steps) {
        if (this.watch.isBusy()) {
            this.message = "Please wait - the watch is busy";
            return;
        }
        this.watch.adjustContrast(steps);
    }

    private JButton keyButton(String label, int key) {
        JButton button = new JButton(label);
        button.setFocusable(false);
        button.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                UC2000Viewer.this.watch.pressKey(key);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                UC2000Viewer.this.watch.releaseKey(key);
            }
        });
        return button;
    }

    /** Runs the emulation up to the current (real) time and repaints. */
    private void tick() {
        long now = System.nanoTime();
        double elapsed = Math.min((now - this.lastNanos) / 1e9, 0.25);   // at most 1/4 s per frame
        this.lastNanos = now;
        int speed = this.watch.isBusy() ? UPLOAD_SPEED : 1;
        if (this.watch.isPaused()) {
            this.targetMcycles = this.watch.getMachineCycles();      // no catching up after a pause
        }
        else {
            this.targetMcycles = Math.max(this.targetMcycles, this.watch.getMachineCycles())
                    + elapsed * MCYCLES_PER_SECOND * speed;
            this.watch.runUntil((long)this.targetMcycles);
        }

        this.status.setText(String.format("PC %03X   %s%s", this.watch.getCpu().getPC(),
                this.watch.isPaused() ? "PAUSED (Debug menu / debugger window) " : speed > 1 ? "(fast) " : "",
                this.message));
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
            if (UC2000Viewer.this.frame == null || !UC2000Viewer.this.frame.isFocused()) {
                return false;
            }
            if (e.getID() == KeyEvent.KEY_TYPED) {
                if (e.getKeyChar() == '+') {
                    contrast(1);
                    return true;
                }
                if (e.getKeyChar() == '-') {
                    contrast(-1);
                    return true;
                }
                return false;
            }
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
                UC2000Viewer.this.watch.pressKey(key);
            }
            else if (e.getID() == KeyEvent.KEY_RELEASED) {
                this.held[key] = false;
                UC2000Viewer.this.watch.releaseKey(key);
            }
            return true;
        }
    }

    public static void main(String[] args) throws Exception {
        UC2000Watch watch = UC2000Watch.fromClasspath(new UC2000SoundBeeper());
        if (watch == null) {
            JOptionPane.showMessageDialog(null,
                    "UC2000.rom not found.\nPlease copy it to src/main/resources (see README).",
                    "JEmu", JOptionPane.ERROR_MESSAGE);
            return;
        }
        SwingUtilities.invokeLater(() -> new UC2000Viewer(watch).show());
    }
}
