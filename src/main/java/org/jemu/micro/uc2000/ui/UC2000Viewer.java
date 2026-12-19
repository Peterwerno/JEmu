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
package org.jemu.micro.uc2000.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.filechooser.FileNameExtensionFilter;

import org.jemu.micro.uc2000.UC2000Charset;
import org.jemu.micro.uc2000.UC2000Cpu;
import org.jemu.micro.uc2000.UC2000LcdController;
import org.jemu.micro.uc2000.UC2000Memory;
import org.jemu.micro.uc2000.UC2000Watch;
import org.jemu.micro.uc2000.tools.UC2000Asm;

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
 * Needs the firmware UC2000.rom (6 KB): from the class path
 * (src/main/resources), or a file the user chooses once.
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
        {"Froschsprung (TRANSMIT = springen)", "/frog.bin"},
        {"Galgenmännchen (SET/SELECT = Buchstabe, TRANSMIT = raten)", "/hangman.bin"},
        {"Echo (alle vier Tasten, MODE lang = Ende)", "/echo.bin"},
        {"Reversi (SET/SELECT = Cursor, TRANSMIT = setzen)", "/reversi.bin"},
        {"Snake (SET = links, SELECT = rechts drehen)", "/snake.bin"},
        {"17 und 4 (TRANSMIT = Karte, SELECT = halt)", "/blackjack.bin"},
        {"Backgammon (SET = Stein wählen, TRANSMIT = ziehen, SELECT = Würfel tauschen)", "/backgammon.bin"},
        {"Breakout (SET = links, SELECT = rechts, TRANSMIT = Ball abschießen)", "/breakout.bin"},
        {"Kniffel (SET = Cursor, SELECT = halten / Kategorie, TRANSMIT = würfeln / eintragen)", "/kniffel.bin"},
        {"Flattervogel (TRANSMIT = flattern)", "/flappy.bin"},
        {"Dino-Lauf (TRANSMIT = springen)", "/dino.bin"},
        {"Türme von Hanoi (SET / SELECT = Cursor, TRANSMIT = Scheibe nehmen / ablegen)", "/hanoi.bin"},
        {"Autorennen (SET = Spur hoch, SELECT = Spur runter, TRANSMIT = Gas)", "/racer.bin"},
        // homebrew by azya52, https://github.com/azya52/seiko/tree/master/apps
        {"The Platformer", "/platformer.bin"},
        {"Watch faces (FacePack: SELECT+MODE changes face)", "/facepack.bin"},
        {"Graphic mode demo", "/graphicmode.bin"},
    };

    // Layout of the original JEmu display (2021), with one row of buttons
    private static final int PANEL_WIDTH = 800;
    private static final int PANEL_HEIGHT = 720;
    /** Distance between two dots in screen pixels; a dot covers 80% of it. */
    private static final int DOT = 8;
    private static final int DOT_SIZE = DOT * 8 / 10;
    /** Characters are drawn in cells of 6x8 dots: one empty dot between characters and rows. */
    private static final int CELL_X = UC2000Charset.WIDTH + 1;
    private static final int CELL_Y = UC2000Charset.HEIGHT + 1;
    private static final int LCD_X = 160;
    private static final int LCD_Y = 228;
    private static final int BUTTON_Y = 628;
    private static final Color CASE = new Color(30, 30, 15);
    private static final Color FRAME = new Color(128, 128, 77);
    private static final Color LABEL = new Color(196, 196, 196);
    /** Greenish LCD glass; dots that are on are drawn dark on it, dots that are off are not drawn. */
    private static final Color GLASS = new Color(0xC8, 0xD4, 0xB0);
    private static final Color BUTTON_ORANGE = new Color(230, 60, 20);
    private static final Color BUTTON_DARK = new Color(60, 60, 30);
    private static final Font LABEL_FONT = new Font("Courier", Font.PLAIN, 80);

    private final UC2000Watch watch;
    private final UC2000LcdController lcd;
    private final LcdPanel panel = new LcdPanel();
    private final JLabel status = new JLabel(" ");
    private JFrame frame;

    private UC2000DebuggerWindow debugger;
    private final JMenuItem reloadItem = new JMenuItem("Reload source");
    private Path lastSource;
    private Map<String, Integer> labels = Map.of();
    private byte[] pendingImage;
    private String pendingName;
    private long pendingSince;

    private long lastNanos;
    private double targetMcycles;
    private String message = "";
    private Timer ticker;
    private final Keys keys = new Keys();
    private Runnable onClose = () -> { };

    public UC2000Viewer(UC2000Watch watch) {
        this.watch = watch;
        this.lcd = watch.getLcd();
        watch.setStatusListener(s -> this.message = s);
    }

    private void show() {
        this.frame = new JFrame("JEmu - Seiko UC-2000");
        // not EXIT_ON_CLOSE: started from the JEmu window, that one stays open
        this.frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        this.frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                close();
            }
        });
        this.frame.setJMenuBar(menu());

        this.status.setBorder(BorderFactory.createEmptyBorder(2, 8, 4, 8));
        this.status.setForeground(GLASS);

        this.frame.getContentPane().setBackground(CASE);
        this.frame.add(this.panel, BorderLayout.CENTER);
        this.frame.add(this.status, BorderLayout.SOUTH);

        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(this.keys);

        this.frame.pack();
        this.frame.setLocationRelativeTo(null);
        this.frame.setVisible(true);

        this.lastNanos = System.nanoTime();
        this.targetMcycles = this.watch.getMachineCycles();
        this.ticker = new Timer(1000 / FPS, e -> tick());
        this.ticker.start();
    }

    /**
     * Stops the emulation when the window has been closed: timer, keyboard,
     * debugger window and sound. Without running timers and windows the JVM
     * ends by itself when the viewer was started directly.
     */
    private void close() {
        if (this.ticker != null) {
            this.ticker.stop();
        }
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(this.keys);
        if (this.debugger != null) {
            this.debugger.dispose();
        }
        this.onClose.run();
    }

    private JMenuBar menu() {
        JMenu file = new JMenu("File");
        JMenuItem close = new JMenuItem("Close");
        close.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_W,
                java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
        close.addActionListener(e -> this.frame.dispose());
        file.add(close);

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
        JMenuItem fromSource = new JMenuItem("Assemble and upload source (.asm)...");
        fromSource.addActionListener(e -> chooseSource());
        apps.add(fromSource);
        this.reloadItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_R, InputEvent.CTRL_DOWN_MASK));
        this.reloadItem.setEnabled(false);
        this.reloadItem.addActionListener(e -> assembleAndUpload(this.lastSource));
        apps.add(this.reloadItem);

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
        bar.add(file);
        bar.add(apps);
        bar.add(display);
        bar.add(debug);
        return bar;
    }

    private void chooseSource() {
        JFileChooser chooser = new JFileChooser();
        if (this.lastSource != null) {
            chooser.setCurrentDirectory(this.lastSource.toFile().getParentFile());
        }
        else if (Files.isDirectory(Path.of("apps"))) {
            chooser.setCurrentDirectory(new File("apps"));         // started from the project directory
        }
        chooser.setFileFilter(new FileNameExtensionFilter("UC-2000 assembler sources (*.asm)", "asm"));
        if (chooser.showOpenDialog(this.frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        assembleAndUpload(chooser.getSelectedFile().toPath());
    }

    /**
     * Assembles a source file with {@link UC2000Asm} and uploads it; shows the
     * errors (with line numbers) instead if there are any. The labels go to
     * the debugger.
     */
    private void assembleAndUpload(Path file) {
        if (file == null) {
            return;
        }
        this.lastSource = file;
        this.reloadItem.setText("Reload " + file.getFileName());
        this.reloadItem.setEnabled(true);
        UC2000Asm.Result result;
        try {
            result = UC2000Asm.assemble(file, null);
        }
        catch (IOException ex) {
            this.message = "Cannot read " + file + ": " + ex.getMessage();
            return;
        }
        if (!result.isOk() || !result.getWarnings().isEmpty()) {
            showMessages(file, result);
        }
        if (!result.isOk()) {
            this.message = file.getFileName() + ": " + result.getErrors().size() + " error(s), nothing uploaded";
            return;
        }
        setLabels(result.getLabels());
        if (applicationRunning()) {
            // an upload needs the firmware: leave the application with MODE first
            this.watch.pressKey(UC2000Cpu.KEY_MODE);
            this.pendingImage = result.getImage();
            this.pendingName = file.getFileName().toString();
            this.pendingSince = this.watch.getMachineCycles();
            this.message = "Leaving the application ...";
            return;
        }
        startUpload(result.getImage(), file.getFileName().toString());
    }

    /** True while an uploaded application runs (firmware mode 1 with an application in RAM). */
    private boolean applicationRunning() {
        return this.watch.getCpu().getGR(0, 12) == 1
                && (this.watch.getMemory().getOpcode(0xC00) & 0xF000) == 0xC000;
    }

    /** Called every frame: finishes "leave the application, then upload". */
    private void pendingUpload() {
        if (this.pendingImage == null) {
            return;
        }
        long held = this.watch.getMachineCycles() - this.pendingSince;
        if (held > MCYCLES_PER_SECOND / 8) {
            this.watch.releaseKey(UC2000Cpu.KEY_MODE);
        }
        if (held > MCYCLES_PER_SECOND / 2 && !applicationRunning()) {
            byte[] image = this.pendingImage;
            this.pendingImage = null;
            startUpload(image, this.pendingName);
        }
        else if (held > 3L * MCYCLES_PER_SECOND) {
            this.pendingImage = null;
            this.message = "The application did not end - leave it with MODE and press Ctrl+R";
        }
    }

    private void showMessages(Path file, UC2000Asm.Result result) {
        StringBuilder sb = new StringBuilder();
        for (UC2000Asm.Message m : result.getErrors()) {
            sb.append(m).append('\n');
        }
        for (UC2000Asm.Message m : result.getWarnings()) {
            sb.append(m).append('\n');
        }
        JTextArea text = new JTextArea(sb.toString(), Math.min(20, result.getErrors().size()
                + result.getWarnings().size() + 1), 90);
        text.setEditable(false);
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        String title = result.isOk() ? file.getFileName() + ": warnings" : file.getFileName() + ": errors";
        JOptionPane.showMessageDialog(this.frame, new JScrollPane(text), title,
                result.isOk() ? JOptionPane.WARNING_MESSAGE : JOptionPane.ERROR_MESSAGE);
    }

    /** Labels of the uploaded source (empty for binaries) for the debugger. */
    private void setLabels(Map<String, Integer> labels) {
        this.labels = labels;
        if (this.debugger != null) {
            this.debugger.setLabels(labels);
        }
    }

    private void uploadResource(String name, String resource) {
        try (InputStream in = UC2000Viewer.class.getResourceAsStream(resource)) {
            if (in == null) {
                this.message = name + " not found (" + resource + ")";
                return;
            }
            setLabels(Map.of());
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
            setLabels(Map.of());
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
            this.debugger.setLabels(this.labels);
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
            pendingUpload();
        }

        this.status.setText(String.format("PC %03X   %s%s", this.watch.getCpu().getPC(),
                this.watch.isPaused() ? "PAUSED (Debug menu / debugger window) " : speed > 1 ? "(fast) " : "",
                this.message));
        this.panel.repaint();
    }

    /**
     * The watch as in the original JEmu display (2021): dark
     * case with "SEIKO" and "UC-2000", olive frame, greenish glass with
     * the dot matrix, and the four buttons
     * below - SET and SELECT orange, MODE and TRANSMIT dark. The buttons
     * can be clicked (held as long as the mouse button is down).
     */
    private class LcdPanel extends JPanel {
        private static final long serialVersionUID = 1L;

        /** Button areas, in the order SET, MODE, TRANSMIT, SELECT. */
        private final Rectangle[] buttonAreas = new Rectangle[4];
        private final int[] buttonKeys = {UC2000Cpu.KEY_LEFT, UC2000Cpu.KEY_MODE,
            UC2000Cpu.KEY_TRANSMIT, UC2000Cpu.KEY_RIGHT};
        private int mouseKey = -1;

        LcdPanel() {
            setPreferredSize(new Dimension(PANEL_WIDTH, PANEL_HEIGHT));
            setBackground(CASE);
            for (int i = 0; i < 4; i++) {
                this.buttonAreas[i] = new Rectangle(100 + i * 160, BUTTON_Y, 120, 60);
            }
            setToolTipText("");
            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    int key = keyAt(e.getX(), e.getY());
                    if (key >= 0) {
                        LcdPanel.this.mouseKey = key;
                        UC2000Viewer.this.watch.pressKey(key);
                        repaint();
                    }
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (LcdPanel.this.mouseKey >= 0) {
                        UC2000Viewer.this.watch.releaseKey(LcdPanel.this.mouseKey);
                        LcdPanel.this.mouseKey = -1;
                        repaint();
                    }
                }
            });
        }

        private int keyAt(int x, int y) {
            for (int i = 0; i < 4; i++) {
                if (this.buttonAreas[i].contains(x, y)) {
                    return this.buttonKeys[i];
                }
            }
            return -1;
        }

        @Override
        public String getToolTipText(MouseEvent e) {
            int key = keyAt(e.getX(), e.getY());
            switch (key) {
                case UC2000Cpu.KEY_LEFT:     return "SET (key 1 or cursor left)";
                case UC2000Cpu.KEY_MODE:     return "MODE (key 2 or M)";
                case UC2000Cpu.KEY_TRANSMIT: return "TRANSMIT (key 3 or space)";
                case UC2000Cpu.KEY_RIGHT:    return "SELECT (key 4 or cursor right)";
                default:                               return null;
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D)g;
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int ox = (getWidth() - PANEL_WIDTH) / 2;
            int oy = (getHeight() - PANEL_HEIGHT) / 2;
            g2.translate(ox, oy);

            g2.setColor(FRAME);
            g2.fillRoundRect(75, 130, 650, 450, 20, 20);
            g2.setColor(LABEL);
            g2.setFont(LABEL_FONT);
            g2.drawString("SEIKO", 30, 78);
            g2.drawString("UC-2000", 420, 78);
            g2.setColor(GLASS);
            g2.fillRoundRect(130, 168, 540, 380, 10, 10);

            for (int y = 0; y < UC2000LcdController.HEIGHT; y++) {
                int py = LCD_Y + ((y / UC2000Charset.HEIGHT) * CELL_Y + y % UC2000Charset.HEIGHT) * DOT;
                for (int x = 0; x < UC2000LcdController.WIDTH; x++) {
                    double o = UC2000Viewer.this.lcd.getPixelOpacity(x, y);
                    if (o <= 0.05) {
                        continue;                                   // off (at normal contrast)
                    }
                    // the firmware's normal contrast gives 0.94 for a dot that is on: show it fully dark
                    o = Math.min(1.0, o / 0.94);
                    int px = LCD_X + ((x / UC2000Charset.WIDTH) * CELL_X + x % UC2000Charset.WIDTH) * DOT;
                    g2.setColor(new Color((int)(GLASS.getRed() * (1 - o) * 0.9 + 16 * o),
                            (int)(GLASS.getGreen() * (1 - o) * 0.9 + 16 * o),
                            (int)(GLASS.getBlue() * (1 - o) * 0.9 + 16 * o)));
                    g2.fillRect(px, py, DOT_SIZE, DOT_SIZE);
                }
            }

            for (int i = 0; i < 4; i++) {
                Rectangle r = this.buttonAreas[i];
                Color c = i == 0 || i == 3 ? BUTTON_ORANGE : BUTTON_DARK;
                if (this.buttonKeys[i] == this.mouseKey) {
                    c = c.darker();
                }
                g2.setColor(c);
                g2.fillRect(r.x, r.y, r.width, r.height);
            }
            g2.translate(-ox, -oy);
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
                case KeyEvent.VK_1: case KeyEvent.VK_LEFT:  key = UC2000Cpu.KEY_LEFT; break;
                case KeyEvent.VK_2: case KeyEvent.VK_M:     key = UC2000Cpu.KEY_MODE; break;
                case KeyEvent.VK_3: case KeyEvent.VK_SPACE: key = UC2000Cpu.KEY_TRANSMIT; break;
                case KeyEvent.VK_4: case KeyEvent.VK_RIGHT: key = UC2000Cpu.KEY_RIGHT; break;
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

    private static final String PREF_ROM = "romFile";
    private static final int ROM_SIZE = 6144;

    /**
     * The firmware from the file chosen before, or asks for it (once: the
     * path is remembered). Returns null if the user cancels.
     */
    static byte[] chooseRom() {
        java.util.prefs.Preferences p = java.util.prefs.Preferences.userNodeForPackage(UC2000Viewer.class);
        String saved = p.get(PREF_ROM, null);
        if (saved != null) {
            try {
                byte[] r = Files.readAllBytes(Path.of(saved));
                if (r.length == ROM_SIZE) {
                    return r;
                }
            } catch (IOException ex) {
                // ask again
            }
        }
        JOptionPane.showMessageDialog(null,
                "The firmware of the watch (UC2000.rom, 6 KB) is not part of JEmu.\n"
                + "It is in the folder assets of the Emulator2000 project:\n"
                + "https://github.com/azya52/Emulator2000\n\n"
                + "Please choose the file - JEmu remembers it.",
                "Seiko UC-2000", JOptionPane.INFORMATION_MESSAGE);
        JFileChooser chooser = new JFileChooser(System.getProperty("user.home"));
        chooser.setFileFilter(new FileNameExtensionFilter("ROM images (*.rom, *.bin)", "rom", "bin"));
        while (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            File f = chooser.getSelectedFile();
            try {
                byte[] r = Files.readAllBytes(f.toPath());
                if (r.length == ROM_SIZE) {
                    p.put(PREF_ROM, f.getAbsolutePath());
                    return r;
                }
                JOptionPane.showMessageDialog(null, f.getName() + " has " + r.length
                        + " bytes; the UC-2000 firmware has " + ROM_SIZE + ".", "Seiko UC-2000",
                        JOptionPane.ERROR_MESSAGE);
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(null, "Cannot read " + f.getName() + ":\n" + ex.getMessage(),
                        "Seiko UC-2000", JOptionPane.ERROR_MESSAGE);
            }
        }
        return null;
    }

    public static void main(String[] args) throws Exception {
        UC2000SoundBeeper sound = new UC2000SoundBeeper();
        UC2000Watch watch = UC2000Watch.fromClasspath(sound);
        if (watch == null) {
            byte[] rom = chooseRom();
            if (rom == null) {
                sound.close();
                return;
            }
            watch = new UC2000Watch(rom, sound);
        }
        UC2000Watch w = watch;
        SwingUtilities.invokeLater(() -> {
            UC2000Viewer viewer = new UC2000Viewer(w);
            viewer.onClose = sound::close;
            viewer.show();
        });
    }
}
