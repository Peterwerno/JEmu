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
package org.jemu.micro.c64.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.prefs.Preferences;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.filechooser.FileNameExtensionFilter;

import org.jemu.micro.c64.C64;
import org.jemu.micro.c64.C64.Key;
import org.jemu.micro.c64.SID6581;
import org.jemu.micro.c64.VIC6569;

/**
 * Window of the Commodore 64: the VIC-II picture, the keyboard on the PC
 * keys (symbols as printed on the PC keyboard), loading .prg files and
 * pasting text.
 * <p>
 * The ROMs are not part of JEmu: basic.901226-01.bin, kernal.901227-03.bin
 * and characters.901225-01.bin in src/main/resources/c64, or in a folder
 * chosen when the window asks for it.
 */
public class C64Viewer {

    static final String[] ROM_FILES = {"basic.901226-01.bin", "kernal.901227-03.bin", "characters.901225-01.bin"};
    private static final String PREF_ROMDIR = "c64RomDirectory";
    private static final String PREF_DIR = "c64Directory";
    private static final String PREF_FULL = "c64FullSpeed";
    private static final String PREF_JOY = "c64Joystick";
    private static final String PREF_SOUND = "c64Sound";

    private final Preferences prefs = Preferences.userNodeForPackage(C64Viewer.class);
    private final JFrame frame = new JFrame("JEmu - Commodore 64");
    private final JLabel status = new JLabel(" ");
    private final BufferedImage image = new BufferedImage(VIC6569.SCREEN_WIDTH, VIC6569.SCREEN_HEIGHT,
            BufferedImage.TYPE_INT_RGB);
    private final Screen screen = new Screen();
    private final Map<Integer, Key[]> heldKeys = new HashMap<>();
    /** PC keys typed as symbols: the C64 shift comes from the symbol, not from the PC's shift key. */
    private final Map<Integer, Boolean> symbolKeys = new HashMap<>();
    private final Timer repaintTimer;
    private final Thread worker;
    private final KeyEventDispatcher keyDispatcher = this::dispatchKey;
    private final byte[][] roms;

    private volatile C64 c64;
    private volatile boolean paused;
    private volatile boolean fullSpeed;
    private volatile boolean closed;
    private volatile int joystickPort;
    private int joystickBits = 0x1F;
    private long shownFrame = -1;
    private volatile String programName = "";
    private volatile boolean soundOn;
    private SourceDataLine audio;
    private final short[] samples = new short[8192];
    private final byte[] audioBytes = new byte[2 * 8192];

    public C64Viewer(byte[][] roms) {
        this.roms = roms;
        c64 = new C64(roms[0], roms[1], roms[2]);
        fullSpeed = prefs.getBoolean(PREF_FULL, false);
        joystickPort = prefs.getInt(PREF_JOY, 0);
        soundOn = prefs.getBoolean(PREF_SOUND, true);

        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        frame.setJMenuBar(createMenu());
        frame.getContentPane().add(screen, BorderLayout.CENTER);
        status.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
        frame.getContentPane().add(status, BorderLayout.SOUTH);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                close();
            }

            @Override
            public void windowDeactivated(WindowEvent e) {
                releaseKeys();
            }
        });
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(keyDispatcher);

        repaintTimer = new Timer(20, e -> refresh());
        repaintTimer.start();
        worker = new Thread(this::work, "C64");
        worker.setDaemon(true);
        worker.start();

        frame.pack();
        frame.setLocationByPlatform(true);
        frame.setVisible(true);
    }

    private JMenuBar createMenu() {
        int menuKey = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        JMenuBar bar = new JMenuBar();

        JMenu file = new JMenu("File");
        JMenuItem load = new JMenuItem("Load and run program (.prg)...");
        load.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, menuKey));
        load.addActionListener(e -> chooseProgram());
        file.add(load);
        file.addSeparator();
        JMenuItem close = new JMenuItem("Close");
        close.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_W, menuKey));
        close.addActionListener(e -> frame.dispose());
        file.add(close);
        bar.add(file);

        JMenu edit = new JMenu("Edit");
        JMenuItem paste = new JMenuItem("Paste (type the text)");
        paste.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_V, menuKey));
        paste.addActionListener(e -> paste());
        edit.add(paste);
        bar.add(edit);

        JMenu machine = new JMenu("Machine");
        JMenuItem reset = new JMenuItem("Reset (power off and on)");
        reset.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F12, 0));
        reset.addActionListener(e -> powerCycle());
        machine.add(reset);
        JMenuItem pause = new JMenuItem("Pause / continue");
        pause.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_P, menuKey));
        pause.addActionListener(e -> paused = !paused);
        machine.add(pause);
        machine.addSeparator();
        ButtonGroup speed = new ButtonGroup();
        JRadioButtonMenuItem real = new JRadioButtonMenuItem("Real speed (PAL, 0.985 MHz)", !fullSpeed);
        real.addActionListener(e -> setFullSpeed(false));
        JRadioButtonMenuItem full = new JRadioButtonMenuItem("Full speed", fullSpeed);
        full.addActionListener(e -> setFullSpeed(true));
        speed.add(real);
        speed.add(full);
        machine.add(real);
        machine.add(full);
        JCheckBoxMenuItem sound = new JCheckBoxMenuItem("Sound", soundOn);
        sound.addActionListener(e -> {
            soundOn = sound.isSelected();
            prefs.putBoolean(PREF_SOUND, soundOn);
        });
        machine.add(sound);
        machine.addSeparator();
        ButtonGroup joy = new ButtonGroup();
        String[] joyNames = {"No joystick", "Joystick in port 1 (numeric keypad)", "Joystick in port 2 (numeric keypad)"};
        for (int i = 0; i < 3; i++) {
            int port = i;
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(joyNames[i], joystickPort == i);
            item.addActionListener(e -> {
                joystickPort = port;
                prefs.putInt(PREF_JOY, port);
                c64.setJoystick(1, 0x1F);
                c64.setJoystick(2, 0x1F);
            });
            joy.add(item);
            machine.add(item);
        }
        bar.add(machine);

        JMenu help = new JMenu("Help");
        JMenuItem keys = new JMenuItem("Keyboard");
        keys.addActionListener(e -> JOptionPane.showMessageDialog(frame,
                "Type as on your PC keyboard: letters, digits and symbols such as\n"
                + "\" $ ( ) + - * / = < > : ; ? , @ give the same character on the C64.\n\n"
                + "  Enter = RETURN, Backspace = DEL, Shift+Backspace = INST\n"
                + "  Home = CLR/HOME, cursor keys = CRSR\n"
                + "  Esc = RUN/STOP, Page Up = RESTORE\n"
                + "  F1-F8 = f1-f8 (F2 = Shift+f1 ...)\n"
                + "  Tab = CTRL, Alt/Option = the Commodore key\n"
                + "  Shift+letter = the graphics character on the front of the key\n\n"
                + "Joystick (Machine menu): numeric keypad 8 4 6 2 (7 9 1 3 diagonal),\n"
                + "0 or 5 = fire.\n\n"
                + "Edit > Paste types the text on the clipboard - handy for BASIC listings.\n"
                + "Cmd/Ctrl+P pause, F12 reset.",
                "C64 keyboard", JOptionPane.INFORMATION_MESSAGE));
        help.add(keys);
        bar.add(help);
        return bar;
    }

    private void setFullSpeed(boolean full) {
        fullSpeed = full;
        prefs.putBoolean(PREF_FULL, full);
    }

    private void powerCycle() {
        c64 = new C64(roms[0], roms[1], roms[2]);
        programName = "";
        shownFrame = -1;
    }

    private void chooseProgram() {
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setFileFilter(new FileNameExtensionFilter("C64 programs (*.prg)", "prg"));
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = chooser.getSelectedFile();
        prefs.put(PREF_DIR, f.getParent());
        try {
            loadAndRun(f.getName(), Files.readAllBytes(f.toPath()));
        } catch (IOException | RuntimeException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot load " + f.getName() + ":\n" + ex.getMessage(),
                    "Load program", JOptionPane.ERROR_MESSAGE);
        }
    }

    /** A fresh machine, boot, load, then RUN (BASIC) or SYS (machine code). */
    void loadAndRun(String name, byte[] prg) {
        C64 m = new C64(roms[0], roms[1], roms[2]);
        synchronized (m) {
            for (int i = 0; i < 150; i++) {
                m.runFrame();               // boot: about 2.5 s
            }
            int start = m.loadPrg(prg);
            if (start == 0x0801) {
                m.type("RUN\n");
            } else {
                m.type("SYS" + start + "\n");
            }
        }
        c64 = m;
        programName = name;
        shownFrame = -1;
    }

    private void paste() {
        try {
            Object text = Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
            if (text instanceof String s) {
                c64.type(s.replace("\r\n", "\n"));
            }
        } catch (Exception ex) {
            Toolkit.getDefaultToolkit().beep();
        }
    }

    /** Java Sound: 16-bit mono, about 0.2 s of buffer. Without a sound device JEmu stays silent. */
    private void openAudio() {
        try {
            AudioFormat format = new AudioFormat(SID6581.SAMPLE_RATE, 16, 1, true, false);
            SourceDataLine line = AudioSystem.getSourceDataLine(format);
            line.open(format, SID6581.SAMPLE_RATE * 2 / 5);
            line.start();
            audio = line;
        } catch (Exception | LinkageError ex) {
            audio = null;
        }
    }

    /** Passes the samples of the last frame to the sound card, without ever blocking. */
    private void playAudio(C64 m) {
        int n = m.getSid().readSamples(samples, samples.length);
        SourceDataLine line = audio;
        if (line == null || !soundOn || fullSpeed || n == 0) {
            return;
        }
        for (int i = 0; i < n; i++) {
            audioBytes[2 * i] = (byte) samples[i];
            audioBytes[2 * i + 1] = (byte) (samples[i] >> 8);
        }
        // keep the delay short: what does not fit is dropped
        int bytes = Math.min(2 * n, line.available() & ~1);
        if (bytes > 0) {
            line.write(audioBytes, 0, bytes);
        }
    }

    /** The emulation thread: 50 frames per second (or as fast as possible). */
    private void work() {
        openAudio();
        long next = System.nanoTime();
        long frameNanos = 1_000_000_000L * C64.CYCLES_PER_FRAME / C64.CLOCK;
        while (!closed) {
            C64 m = c64;
            if (paused) {
                sleep(20);
                next = System.nanoTime();
                continue;
            }
            boolean turbo = fullSpeed;
            synchronized (m) {
                m.runFrame();
                if (turbo) {
                    for (int i = 0; i < 4; i++) {
                        m.runFrame();
                    }
                }
            }
            playAudio(m);
            if (turbo) {
                next = System.nanoTime();
                Thread.yield();
            } else {
                next += frameNanos;
                long wait = next - System.nanoTime();
                if (wait > 0) {
                    sleep(wait / 1_000_000L);
                } else if (wait < -200_000_000L) {
                    next = System.nanoTime();
                }
            }
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(Math.max(1, millis));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    /** Copies a new picture and updates the status line (EDT). */
    private void refresh() {
        C64 m = c64;
        long f = m.getVic().getFrames();
        if (f != shownFrame) {
            shownFrame = f;
            int[] px = m.getVic().getScreen();
            image.setRGB(0, 0, VIC6569.SCREEN_WIDTH, VIC6569.SCREEN_HEIGHT, px, 0, VIC6569.SCREEN_WIDTH);
            screen.repaint();
        }
        StringBuilder sb = new StringBuilder("PAL");
        sb.append(fullSpeed ? " - full speed" : "");
        if (joystickPort > 0) {
            sb.append(" - joystick in port ").append(joystickPort);
        }
        if (!programName.isEmpty()) {
            sb.append(" - ").append(programName);
        }
        if (paused) {
            sb.append(" - paused (Cmd/Ctrl+P)");
        }
        status.setText(sb.toString());
    }

    // ------------------------------------------------------------------
    // keyboard
    // ------------------------------------------------------------------

    private static final Map<Integer, Key[]> KEYMAP = new HashMap<>();
    /** Characters typed on the PC and the C64 keys that give them. */
    private static final Map<Character, Key[]> SYMBOLS = new HashMap<>();

    static {
        for (char c = 'A'; c <= 'Z'; c++) {
            KEYMAP.put(KeyEvent.VK_A + (c - 'A'), new Key[] {Key.valueOf(String.valueOf(c))});
        }
        for (int d = 0; d <= 9; d++) {
            KEYMAP.put(KeyEvent.VK_0 + d, new Key[] {Key.valueOf("K" + d)});
        }
        KEYMAP.put(KeyEvent.VK_ENTER, new Key[] {Key.RETURN});
        KEYMAP.put(KeyEvent.VK_SPACE, new Key[] {Key.SPACE});
        KEYMAP.put(KeyEvent.VK_SHIFT, new Key[] {Key.LSHIFT});
        KEYMAP.put(KeyEvent.VK_BACK_SPACE, new Key[] {Key.DEL});
        KEYMAP.put(KeyEvent.VK_DELETE, new Key[] {Key.DEL});
        KEYMAP.put(KeyEvent.VK_INSERT, new Key[] {Key.LSHIFT, Key.DEL});
        KEYMAP.put(KeyEvent.VK_HOME, new Key[] {Key.HOME});
        KEYMAP.put(KeyEvent.VK_RIGHT, new Key[] {Key.CRSR_RIGHT});
        KEYMAP.put(KeyEvent.VK_LEFT, new Key[] {Key.LSHIFT, Key.CRSR_RIGHT});
        KEYMAP.put(KeyEvent.VK_DOWN, new Key[] {Key.CRSR_DOWN});
        KEYMAP.put(KeyEvent.VK_UP, new Key[] {Key.LSHIFT, Key.CRSR_DOWN});
        KEYMAP.put(KeyEvent.VK_ESCAPE, new Key[] {Key.RUN_STOP});
        KEYMAP.put(KeyEvent.VK_TAB, new Key[] {Key.CTRL});
        KEYMAP.put(KeyEvent.VK_ALT, new Key[] {Key.COMMODORE});
        KEYMAP.put(KeyEvent.VK_F1, new Key[] {Key.F1});
        KEYMAP.put(KeyEvent.VK_F2, new Key[] {Key.LSHIFT, Key.F1});
        KEYMAP.put(KeyEvent.VK_F3, new Key[] {Key.F3});
        KEYMAP.put(KeyEvent.VK_F4, new Key[] {Key.LSHIFT, Key.F3});
        KEYMAP.put(KeyEvent.VK_F5, new Key[] {Key.F5});
        KEYMAP.put(KeyEvent.VK_F6, new Key[] {Key.LSHIFT, Key.F5});
        KEYMAP.put(KeyEvent.VK_F7, new Key[] {Key.F7});
        KEYMAP.put(KeyEvent.VK_F8, new Key[] {Key.LSHIFT, Key.F7});

        String shifted = "!\"#$%&'()";
        for (int i = 0; i < shifted.length(); i++) {
            SYMBOLS.put(shifted.charAt(i), new Key[] {Key.LSHIFT, Key.valueOf("K" + (i + 1))});
        }
        for (int d = 0; d <= 9; d++) {
            SYMBOLS.put((char) ('0' + d), new Key[] {Key.valueOf("K" + d)});
        }
        Object[][] sym = {
            {'+', Key.PLUS}, {'-', Key.MINUS}, {'*', Key.ASTERISK}, {'@', Key.AT}, {':', Key.COLON},
            {';', Key.SEMICOLON}, {'=', Key.EQUALS}, {',', Key.COMMA}, {'.', Key.PERIOD}, {'/', Key.SLASH},
            {'£', Key.POUND}, {'^', Key.ARROW_UP}, {'_', Key.ARROW_LEFT}};
        for (Object[] s : sym) {
            SYMBOLS.put((Character) s[0], new Key[] {(Key) s[1]});
        }
        Object[][] shiftedSym = {{'<', Key.COMMA}, {'>', Key.PERIOD}, {'?', Key.SLASH}, {'[', Key.COLON},
            {']', Key.SEMICOLON}};
        for (Object[] s : shiftedSym) {
            SYMBOLS.put((Character) s[0], new Key[] {Key.LSHIFT, (Key) s[1]});
        }
    }

    /** Numeric keypad: joystick bits (0 up, 1 down, 2 left, 3 right, 4 fire). */
    private static final Map<Integer, Integer> JOYSTICK = Map.of(
            KeyEvent.VK_NUMPAD8, 0x01, KeyEvent.VK_NUMPAD2, 0x02, KeyEvent.VK_NUMPAD4, 0x04,
            KeyEvent.VK_NUMPAD6, 0x08, KeyEvent.VK_NUMPAD7, 0x05, KeyEvent.VK_NUMPAD9, 0x09,
            KeyEvent.VK_NUMPAD1, 0x06, KeyEvent.VK_NUMPAD3, 0x0A, KeyEvent.VK_NUMPAD0, 0x10,
            KeyEvent.VK_NUMPAD5, 0x10);

    private boolean dispatchKey(KeyEvent e) {
        if (!frame.isActive() || e.isMetaDown() || (e.isControlDown() && e.getKeyCode() != KeyEvent.VK_CONTROL)) {
            return false;
        }
        int code = e.getKeyCode();
        if (joystickPort > 0 && JOYSTICK.containsKey(code)) {
            if (e.getID() == KeyEvent.KEY_PRESSED) {
                joystickBits &= ~JOYSTICK.get(code);
            } else if (e.getID() == KeyEvent.KEY_RELEASED) {
                joystickBits |= JOYSTICK.get(code);
            }
            c64.setJoystick(joystickPort, joystickBits);
            return true;
        }
        if (code == KeyEvent.VK_PAGE_UP) {
            if (e.getID() != KeyEvent.KEY_TYPED) {
                c64.setRestore(e.getID() == KeyEvent.KEY_PRESSED);
            }
            return true;
        }
        Key[] keys = null;
        boolean symbol = false;
        if (e.getID() == KeyEvent.KEY_PRESSED) {
            if (code == KeyEvent.VK_BACK_SPACE && e.isShiftDown()) {
                keys = new Key[] {Key.LSHIFT, Key.DEL};
                symbol = true;
            } else if (code != KeyEvent.VK_SPACE && !Character.isLetter(e.getKeyChar())) {
                keys = SYMBOLS.get(e.getKeyChar());
                symbol = keys != null;
            }
        } else if (e.getID() == KeyEvent.KEY_RELEASED) {
            keys = heldKeys.get(code);
        }
        if (keys == null) {
            keys = KEYMAP.get(code);
            if (keys != null && code == KeyEvent.VK_SHIFT
                    && e.getKeyLocation() == KeyEvent.KEY_LOCATION_RIGHT) {
                keys = new Key[] {Key.RSHIFT};
            }
        }
        if (keys == null) {
            return e.getID() == KeyEvent.KEY_TYPED;
        }
        if (e.getID() == KeyEvent.KEY_PRESSED) {
            heldKeys.put(code, keys);
            symbolKeys.put(code, symbol);
        } else if (e.getID() == KeyEvent.KEY_RELEASED) {
            heldKeys.remove(code);
            symbolKeys.remove(code);
        } else {
            return true;
        }
        applyKeys();
        return true;
    }

    private void applyKeys() {
        C64 m = c64;
        boolean symbolHeld = symbolKeys.containsValue(Boolean.TRUE);
        m.releaseAll();
        for (Map.Entry<Integer, Key[]> held : heldKeys.entrySet()) {
            int code = held.getKey();
            if (symbolHeld && code == KeyEvent.VK_SHIFT) {
                continue;       // e.g. Shift+7 = / on a German keyboard: no shift on the C64
            }
            for (Key k : held.getValue()) {
                m.press(k);
            }
        }
    }

    private void releaseKeys() {
        heldKeys.clear();
        symbolKeys.clear();
        joystickBits = 0x1F;
        c64.setJoystick(1, 0x1F);
        c64.setJoystick(2, 0x1F);
        applyKeys();
    }

    private void close() {
        closed = true;
        SourceDataLine line = audio;
        if (line != null) {
            line.stop();
            line.close();
        }
        repaintTimer.stop();
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(keyDispatcher);
    }

    /** The TV picture, scaled to the window (2x at first). */
    private class Screen extends JComponent {
        private static final long serialVersionUID = 1L;

        Screen() {
            setPreferredSize(new Dimension(VIC6569.SCREEN_WIDTH * 2, VIC6569.SCREEN_HEIGHT * 2));
            setOpaque(true);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g;
            g2.setColor(Color.BLACK);
            g2.fillRect(0, 0, getWidth(), getHeight());
            double scale = Math.min((double) getWidth() / VIC6569.SCREEN_WIDTH,
                    (double) getHeight() / VIC6569.SCREEN_HEIGHT);
            int w = (int) (VIC6569.SCREEN_WIDTH * scale);
            int h = (int) (VIC6569.SCREEN_HEIGHT * scale);
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g2.drawImage(image, (getWidth() - w) / 2, (getHeight() - h) / 2, w, h, null);
        }
    }

    // ------------------------------------------------------------------
    // start
    // ------------------------------------------------------------------

    private static byte[] resource(String name) {
        try (InputStream in = C64Viewer.class.getResourceAsStream("/c64/" + name)) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException ex) {
            return null;
        }
    }

    /** BASIC, KERNAL, characters: from the class path or a folder chosen by the user. */
    static byte[][] findRoms(JFrame parent) {
        byte[][] r = new byte[3][];
        boolean all = true;
        for (int i = 0; i < 3; i++) {
            r[i] = resource(ROM_FILES[i]);
            all &= r[i] != null;
        }
        if (all) {
            return r;
        }
        Preferences p = Preferences.userNodeForPackage(C64Viewer.class);
        String dir = p.get(PREF_ROMDIR, null);
        for (int attempt = 0; attempt < 2; attempt++) {
            if (dir != null) {
                try {
                    for (int i = 0; i < 3; i++) {
                        r[i] = Files.readAllBytes(new File(dir, ROM_FILES[i]).toPath());
                    }
                    p.put(PREF_ROMDIR, dir);
                    return r;
                } catch (IOException ex) {
                    // ask
                }
            }
            if (attempt == 1) {
                break;
            }
            JOptionPane.showMessageDialog(parent,
                    "The C64 ROMs are not part of JEmu:\n  " + String.join("\n  ", ROM_FILES)
                    + "\nPlease choose the folder that contains them - or copy them to src/main/resources/c64.",
                    "C64 ROMs", JOptionPane.INFORMATION_MESSAGE);
            JFileChooser chooser = new JFileChooser(System.getProperty("user.home"));
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) {
                return null;
            }
            dir = chooser.getSelectedFile().getAbsolutePath();
        }
        JOptionPane.showMessageDialog(parent, "The folder does not contain all three ROMs.",
                "C64 ROMs", JOptionPane.ERROR_MESSAGE);
        return null;
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            byte[][] roms = findRoms(null);
            if (roms == null) {
                return;
            }
            C64Viewer v = new C64Viewer(roms);
            if (args.length > 0) {
                try {
                    File f = new File(args[0]);
                    v.loadAndRun(f.getName(), Files.readAllBytes(f.toPath()));
                } catch (IOException ex) {
                    JOptionPane.showMessageDialog(null, "Cannot read " + args[0]);
                }
            }
        });
    }
}
