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

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.prefs.Preferences;

import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JComponent;
import javax.swing.JPanel;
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

import org.jemu.micro.debug.CpuDebugger;
import org.jemu.micro.debug.SymbolTable;
import org.jemu.micro.debug.ui.CpuDebuggerWindow;
import org.jemu.micro.z80.tools.Z80Asm;
import org.jemu.micro.z80.tools.Z80View;
import org.jemu.micro.zx81.ZX81;
import org.jemu.micro.zx81.ZX81.Key;
import org.jemu.micro.zx81.ZX81Tape;

/**
 * Window of the Sinclair ZX81: TV picture, keyboard on the PC keys, loading
 * and saving .P files through the emulated cassette.
 * <p>
 * The ROM is not part of JEmu: put it as {@code zx81.rom} (or the editions
 * {@code zx81.edition1.rom} .. {@code zx81.edition3.rom}) into
 * src/main/resources, or choose it when the window asks for it.
 */
public class ZX81Viewer {

    private static final String PREF_ROM = "zx81Rom";
    private static final String PREF_DIR = "zx81Directory";
    private static final String PREF_RAM = "zx81Ram";
    private static final String PREF_WRX = "zx81Wrx";
    private static final String PREF_RAM8K = "zx81Ram8k";
    private static final String PREF_FULL = "zx81FullSpeed";
    private static final String PREF_EDITION = "zx81Edition";
    private static final String PREF_KEYBOARD = "zx81Keyboard";

    /** ROM files looked for on the class path (src/main/resources), with their menu names. */
    static final String[][] ROMS = {
        {"zx81.rom", "zx81.rom"},
        {"zx81.edition1.rom", "Edition 1 (1981, first ROM)"},
        {"zx81.edition2.rom", "Edition 2 (improved ROM)"},
        {"zx81.edition3.rom", "Edition 3 (last ROM)"}};

    private final Preferences prefs = Preferences.userNodeForPackage(ZX81Viewer.class);
    private final JFrame frame = new JFrame("JEmu - Sinclair ZX81");
    private final JLabel status = new JLabel(" ");
    private final BufferedImage image = new BufferedImage(ZX81.SCREEN_WIDTH, ZX81.SCREEN_HEIGHT,
            BufferedImage.TYPE_INT_ARGB);
    private final int[] pixels = new int[ZX81.SCREEN_WIDTH * ZX81.SCREEN_HEIGHT];
    private final Screen screen = new Screen();
    private final Map<Integer, Key[]> heldKeys = new HashMap<>();
    private Set<Key> mouseKeys = EnumSet.noneOf(Key.class);
    private final ZX81Keyboard keyboard = new ZX81Keyboard(keys -> {
        mouseKeys = keys;
        applyKeys();
    });
    private final Timer repaintTimer;
    private final Thread worker;
    private final KeyEventDispatcher keyDispatcher = this::dispatchKey;

    private byte[] rom;
    private volatile ZX81 zx;
    private volatile boolean paused;
    private volatile boolean fullSpeed;
    private volatile boolean closed;
    private long shownFrame = -1;
    private String programName = "";

    public ZX81Viewer(byte[] rom) {
        this.rom = rom;
        fullSpeed = prefs.getBoolean(PREF_FULL, false);
        zx = new ZX81(rom, prefs.getInt(PREF_RAM, 16));
        zx.setWrx(prefs.getBoolean(PREF_WRX, true));
        zx.setRam8k(prefs.getBoolean(PREF_RAM8K, false));
        zx.startRecording();

        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        frame.setJMenuBar(createMenu());
        frame.getContentPane().add(screen, BorderLayout.CENTER);
        status.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
        JPanel bottom = new JPanel(new BorderLayout());
        keyboard.setPressedState(k -> zx.isPressed(k) || mouseKeys.contains(k));
        keyboard.setVisible(prefs.getBoolean(PREF_KEYBOARD, true));
        bottom.add(keyboard, BorderLayout.CENTER);
        bottom.add(status, BorderLayout.SOUTH);
        frame.getContentPane().add(bottom, BorderLayout.SOUTH);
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
        worker = new Thread(this::work, "ZX81");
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
        JMenuItem load = new JMenuItem("Load program (.P)...");
        load.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, menuKey));
        load.addActionListener(e -> chooseProgram());
        file.add(load);
        JMenuItem saveHelp = new JMenuItem("Save program...");
        saveHelp.addActionListener(e -> JOptionPane.showMessageDialog(frame,
                "Type SAVE \"NAME\" on the ZX81 (SAVE is the S key, \" is Shift+P).\n"
                + "When the ZX81 has written the program to the tape,\n"
                + "JEmu asks where to store the .P file.",
                "Save program", JOptionPane.INFORMATION_MESSAGE));
        file.add(saveHelp);
        file.addSeparator();
        JMenuItem close = new JMenuItem("Close");
        close.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_W, menuKey));
        close.addActionListener(e -> frame.dispose());
        file.add(close);
        bar.add(file);

        JMenu machine = new JMenu("Machine");
        JMenuItem reset = new JMenuItem("Reset (power off and on)");
        reset.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F12, 0));
        reset.addActionListener(e -> newMachine(zx.getRamSize() / 1024));
        machine.add(reset);
        JMenuItem pause = new JMenuItem("Pause / continue");
        pause.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0));
        pause.addActionListener(e -> paused = !paused);
        machine.add(pause);
        machine.addSeparator();
        ButtonGroup ram = new ButtonGroup();
        for (int kb : new int[] {1, 16}) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(
                    kb == 1 ? "1 KB RAM (without RAM pack)" : "16 KB RAM pack", zx.getRamSize() == kb * 1024);
            item.addActionListener(e -> {
                prefs.putInt(PREF_RAM, kb);
                newMachine(kb);
            });
            ram.add(item);
            machine.add(item);
        }
        JCheckBoxMenuItem wrx = new JCheckBoxMenuItem("RAM answers during refresh (WRX hi-res)", zx.isWrx());
        wrx.addActionListener(e -> {
            prefs.putBoolean(PREF_WRX, wrx.isSelected());
            zx.setWrx(wrx.isSelected());
        });
        machine.add(wrx);
        JCheckBoxMenuItem ram8k = new JCheckBoxMenuItem("Static RAM at 8-16K (hi-res modification)", zx.isRam8k());
        ram8k.addActionListener(e -> {
            prefs.putBoolean(PREF_RAM8K, ram8k.isSelected());
            newMachine(zx.getRamSize() / 1024);
        });
        machine.add(ram8k);
        JMenu roms = new JMenu("ROM");
        ButtonGroup romGroup = new ButtonGroup();
        String current = prefs.get(PREF_EDITION, "");
        for (String[] r : ROMS) {
            byte[] data = readResource(r[0]);
            if (data == null) {
                continue;
            }
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(r[1], r[0].equals(current) || java.util.Arrays.equals(data, rom));
            item.addActionListener(e -> {
                prefs.put(PREF_EDITION, r[0]);
                rom = data;
                newMachine(zx.getRamSize() / 1024);
            });
            romGroup.add(item);
            roms.add(item);
        }
        if (roms.getItemCount() > 0) {
            machine.add(roms);
        }
        machine.addSeparator();
        ButtonGroup speed = new ButtonGroup();
        JRadioButtonMenuItem real = new JRadioButtonMenuItem("Real speed (3.25 MHz)", !fullSpeed);
        real.addActionListener(e -> setFullSpeed(false));
        JRadioButtonMenuItem full = new JRadioButtonMenuItem("Full speed", fullSpeed);
        full.addActionListener(e -> setFullSpeed(true));
        speed.add(real);
        speed.add(full);
        machine.add(real);
        machine.add(full);
        bar.add(machine);

        JMenu view = new JMenu("View");
        JCheckBoxMenuItem showKeyboard = new JCheckBoxMenuItem("ZX81 keyboard", keyboard.isVisible());
        showKeyboard.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_K, menuKey));
        showKeyboard.addActionListener(e -> showKeyboard(showKeyboard.isSelected()));
        view.add(showKeyboard);
        bar.add(view);

        JMenu debug = new JMenu("Debug");
        JMenuItem debuggerItem = new JMenuItem("Debugger (code, registers, memory)");
        debuggerItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_D, menuKey));
        debuggerItem.addActionListener(e -> showDebugger());
        debug.add(debuggerItem);
        JMenuItem stop = new JMenuItem("Pause here and show the debugger");
        stop.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_B, menuKey));
        stop.addActionListener(e -> {
            ZX81 m = zx;
            synchronized (m) {
                m.getDebugger().pause();
            }
            showDebugger();
        });
        debug.add(stop);
        bar.add(debug);

        JMenu help = new JMenu("Help");
        JMenuItem keys = new JMenuItem("Keyboard");
        keys.addActionListener(e -> JOptionPane.showMessageDialog(frame,
                "The ZX81 enters BASIC keywords with single keys: at the start of a\n"
                + "line (cursor K) every letter key gives a command, e.g. P = PRINT,\n"
                + "J = LOAD, S = SAVE, R = RUN, L = LET, G = GOTO, E = REM.\n"
                + "Shift + key gives the red symbol on the key, e.g. Shift+P = \".\n"
                + "Shift+Enter = FUNCTION mode, Shift+9 = GRAPHICS mode.\n\n"
                + "View > ZX81 keyboard (Cmd/Ctrl+K) shows the original keyboard with\n"
                + "all keywords; its keys can be clicked (click SHIFT, then the key).\n\n"
                + "PC keys:\n"
                + "  Letters, digits, Enter, Space, Shift, . as on the ZX81\n"
                + "  Symbols as on your keyboard: \" $ ( ) + - * / = < > : ; ? ,\n"
                + "  Backspace = RUBOUT (Shift+0)\n"
                + "  Cursor keys = Shift+5/6/7/8\n"
                + "  Esc = BREAK (Shift+Space)\n"
                + "  F5 pause, F12 reset",
                "ZX81 keyboard", JOptionPane.INFORMATION_MESSAGE));
        help.add(keys);
        bar.add(help);
        return bar;
    }

    private void showKeyboard(boolean show) {
        if (show == keyboard.isVisible()) {
            return;
        }
        prefs.putBoolean(PREF_KEYBOARD, show);
        int height = keyboard.getPreferredSize().height;
        keyboard.setVisible(show);
        if (show && frame.getWidth() < keyboard.getPreferredSize().width) {
            frame.pack();
        } else {
            frame.setSize(frame.getWidth(), frame.getHeight() + (show ? height : -height));
        }
        frame.validate();
    }

    private void setFullSpeed(boolean full) {
        fullSpeed = full;
        prefs.putBoolean(PREF_FULL, full);
    }

    private void newMachine(int ramKB) {
        ZX81 fresh = new ZX81(rom, ramKB);
        fresh.setWrx(prefs.getBoolean(PREF_WRX, true));
        fresh.setRam8k(prefs.getBoolean(PREF_RAM8K, false));
        fresh.startRecording();
        zx = fresh;
        programName = "";
        shownFrame = -1;
        machineChanged();
    }

    // ------------------------------------------------------------------
    // debugger
    // ------------------------------------------------------------------

    private static final SymbolTable ZX81_SYMBOLS = Z80Asm.machineSymbols("zx81");
    private CpuDebuggerWindow debuggerWindow;

    private void showDebugger() {
        if (debuggerWindow == null) {
            ZX81 m = zx;
            debuggerWindow = new CpuDebuggerWindow("JEmu - ZX81 Debugger (Z80)", new CpuDebuggerWindow.Target() {
                @Override
                public Object lock() {
                    return m;
                }

                @Override
                public CpuDebugger debugger() {
                    return m.getDebugger();
                }

                @Override
                public int peek(int address) {
                    return m.peek(address);
                }

                @Override
                public void poke(int address, int value) {
                    m.poke(address, value);
                }

                @Override
                public void step() {
                    m.step();
                }

                @Override
                public long cycles() {
                    return m.getCpu().getTStates();
                }

                @Override
                public String state() {
                    return m.debugState();
                }
            }, new Z80View(m.getCpu()), ZX81_SYMBOLS);
        }
        debuggerWindow.setVisible(true);
        debuggerWindow.toFront();
    }

    /** A new machine: the debugger follows it (breakpoints start empty). */
    private void machineChanged() {
        if (debuggerWindow != null) {
            boolean visible = debuggerWindow.isVisible();
            debuggerWindow.dispose();
            debuggerWindow = null;
            if (visible) {
                SwingUtilities.invokeLater(this::showDebugger);
            }
        }
    }

    private void chooseProgram() {
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setFileFilter(new FileNameExtensionFilter("ZX81 programs (*.p, *.81)", "p", "81"));
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = chooser.getSelectedFile();
        prefs.put(PREF_DIR, f.getParent());
        try {
            byte[] data = Files.readAllBytes(f.toPath());
            String name = f.getName().replaceFirst("\\.[^.]*$", "");
            // a fresh machine, so the keyboard is waiting for a command
            newMachine(zx.getRamSize() / 1024);
            ZX81 m = zx;
            synchronized (m) {
                m.run(4L * ZX81.CLOCK); // boot: RAM test and clearing take some seconds
                m.loadProgram(name, data);
            }
            programName = f.getName();
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot read " + f + ":\n" + ex.getMessage(),
                    "Load program", JOptionPane.ERROR_MESSAGE);
        }
    }

    /** The emulation thread: 50 frames per second (or as fast as possible). */
    private void work() {
        long next = System.nanoTime();
        while (!closed) {
            ZX81 m = zx;
            if (paused || m.getDebugger().isPaused()) {
                sleep(20);
                next = System.nanoTime();
                continue;
            }
            boolean turbo = fullSpeed || m.getTape() != null || m.isTyping();
            synchronized (m) {
                m.runFrame();
                if (turbo) {
                    for (int i = 0; i < 9; i++) {
                        m.runFrame();
                    }
                }
            }
            checkRecording(m);
            if (turbo) {
                next = System.nanoTime();
                Thread.yield();
            } else {
                next += 20_000_000L;
                long wait = next - System.nanoTime();
                if (wait > 0) {
                    sleep(wait / 1_000_000L);
                } else if (wait < -200_000_000L) {
                    next = System.nanoTime();
                }
            }
        }
    }

    /** After a SAVE: ask where to store the program. */
    private void checkRecording(ZX81 m) {
        ZX81Tape.Recorder r = m.getRecorder();
        if (r == null || !r.isFinished(m.getCpu().getTStates())) {
            return;
        }
        m.startRecording();
        byte[] program = r.getProgram();
        if (program.length < 0x407D - 0x4009) {
            return; // not a program (e.g. a few stray pulses)
        }
        StringBuilder name = new StringBuilder();
        for (byte b : r.getName()) {
            name.append(org.jemu.micro.zx81.ZX81Charset.toAscii(b & 0x7F));
        }
        SwingUtilities.invokeLater(() -> saveProgram(name.toString().trim(), program));
    }

    private void saveProgram(String name, byte[] program) {
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setSelectedFile(new File(chooser.getCurrentDirectory(),
                (name.isEmpty() ? "program" : name.toLowerCase()) + ".p"));
        chooser.setDialogTitle("The ZX81 saved \"" + name + "\" - store it as");
        if (chooser.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        try {
            Files.write(chooser.getSelectedFile().toPath(), program);
            prefs.put(PREF_DIR, chooser.getSelectedFile().getParent());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot write the file:\n" + ex.getMessage(),
                    "Save program", JOptionPane.ERROR_MESSAGE);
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
        ZX81 m = zx;
        long f = m.getFrames();
        boolean held = m.getDebugger().isPaused();
        if (f != shownFrame || held) {
            shownFrame = f;
            m.getScreen(pixels);
            image.setRGB(0, 0, ZX81.SCREEN_WIDTH, ZX81.SCREEN_HEIGHT, pixels, 0, ZX81.SCREEN_WIDTH);
            screen.repaint();
        }
        if (keyboard.isVisible()) {
            keyboard.refresh();
        }
        StringBuilder sb = new StringBuilder();
        sb.append(m.getRamSize() / 1024).append(" KB RAM");
        sb.append((m.peek(0x403B) & 0x80) != 0 ? " - SLOW" : " - FAST"); // CDFLAG bit 7
        ZX81Tape t = m.getTape();
        if (t != null) {
            sb.append(String.format(" - loading %s %d %%", programName, Math.round(t.getProgress() * 100)));
        } else if (!programName.isEmpty()) {
            sb.append(" - ").append(programName);
        }
        if (paused) {
            sb.append(" - paused (F5)");
        }
        if (held) {
            sb.append(" - stopped in the debugger (F5 there runs on)");
        }
        status.setText(sb.toString());
    }

    // ------------------------------------------------------------------
    // keyboard
    // ------------------------------------------------------------------

    private static final Map<Integer, Key[]> KEYMAP = new HashMap<>();

    /** Characters typed on the PC that are SHIFT + a key on the ZX81. */
    private static final Map<Character, Key> SYMBOLS = new HashMap<>();

    static {
        for (char c = 'A'; c <= 'Z'; c++) {
            KEYMAP.put(KeyEvent.VK_A + (c - 'A'), new Key[] {Key.valueOf(String.valueOf(c))});
        }
        for (int d = 0; d <= 9; d++) {
            KEYMAP.put(KeyEvent.VK_0 + d, new Key[] {Key.valueOf("N" + d)});
            KEYMAP.put(KeyEvent.VK_NUMPAD0 + d, new Key[] {Key.valueOf("N" + d)});
        }
        KEYMAP.put(KeyEvent.VK_ENTER, new Key[] {Key.ENTER});
        KEYMAP.put(KeyEvent.VK_SPACE, new Key[] {Key.SPACE});
        KEYMAP.put(KeyEvent.VK_SHIFT, new Key[] {Key.SHIFT});
        KEYMAP.put(KeyEvent.VK_PERIOD, new Key[] {Key.DOT});
        KEYMAP.put(KeyEvent.VK_DECIMAL, new Key[] {Key.DOT});
        KEYMAP.put(KeyEvent.VK_COMMA, new Key[] {Key.SHIFT, Key.DOT});
        KEYMAP.put(KeyEvent.VK_BACK_SPACE, new Key[] {Key.SHIFT, Key.N0});
        KEYMAP.put(KeyEvent.VK_LEFT, new Key[] {Key.SHIFT, Key.N5});
        KEYMAP.put(KeyEvent.VK_DOWN, new Key[] {Key.SHIFT, Key.N6});
        KEYMAP.put(KeyEvent.VK_UP, new Key[] {Key.SHIFT, Key.N7});
        KEYMAP.put(KeyEvent.VK_RIGHT, new Key[] {Key.SHIFT, Key.N8});
        KEYMAP.put(KeyEvent.VK_ESCAPE, new Key[] {Key.SHIFT, Key.SPACE});

        String symbols = ":;?/\"()$=+-£,><*";
        Key[] keys = {Key.Z, Key.X, Key.C, Key.V, Key.P, Key.I, Key.O, Key.U, Key.L, Key.K, Key.J,
            Key.SPACE, Key.DOT, Key.M, Key.N, Key.B};
        for (int i = 0; i < keys.length; i++) {
            SYMBOLS.put(symbols.charAt(i), keys[i]);
        }
    }

    private boolean dispatchKey(KeyEvent e) {
        if (!frame.isActive() || e.isMetaDown() || (e.isControlDown() && e.getKeyCode() != KeyEvent.VK_CONTROL)) {
            return false;
        }
        Key[] keys = null;
        if (e.getID() == KeyEvent.KEY_PRESSED) {
            Key symbol = SYMBOLS.get(e.getKeyChar());
            if (symbol != null) {
                keys = new Key[] {Key.SHIFT, symbol};
            }
        } else if (e.getID() == KeyEvent.KEY_RELEASED) {
            keys = heldKeys.get(e.getKeyCode());
        }
        if (keys == null) {
            keys = KEYMAP.get(e.getKeyCode());
        }
        if (keys == null) {
            return e.getID() == KeyEvent.KEY_TYPED && SYMBOLS.containsKey(e.getKeyChar());
        }
        if (e.getID() == KeyEvent.KEY_PRESSED) {
            heldKeys.put(e.getKeyCode(), keys);
        } else if (e.getID() == KeyEvent.KEY_RELEASED) {
            heldKeys.remove(e.getKeyCode());
        } else {
            return true;
        }
        applyKeys();
        return true;
    }

    private void applyKeys() {
        ZX81 m = zx;
        if (m.isTyping()) {
            return;
        }
        m.releaseAll();
        for (Key[] keys : heldKeys.values()) {
            for (Key k : keys) {
                m.press(k);
            }
        }
        for (Key k : mouseKeys) {
            m.press(k);
        }
    }

    private void releaseKeys() {
        heldKeys.clear();
        applyKeys();
    }

    private void close() {
        closed = true;
        if (debuggerWindow != null) {
            debuggerWindow.dispose();
        }
        repaintTimer.stop();
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(keyDispatcher);
    }

    /** The TV picture, scaled to the window. */
    private class Screen extends JComponent {
        private static final long serialVersionUID = 1L;

        Screen() {
            setPreferredSize(new Dimension(ZX81.SCREEN_WIDTH * 2, ZX81.SCREEN_HEIGHT * 2));
            setOpaque(true);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g;
            g2.setColor(Color.DARK_GRAY);
            g2.fillRect(0, 0, getWidth(), getHeight());
            double scale = Math.min((double) getWidth() / ZX81.SCREEN_WIDTH,
                    (double) getHeight() / ZX81.SCREEN_HEIGHT);
            int w = (int) (ZX81.SCREEN_WIDTH * scale);
            int h = (int) (ZX81.SCREEN_HEIGHT * scale);
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g2.drawImage(image, (getWidth() - w) / 2, (getHeight() - h) / 2, w, h, null);
        }
    }

    // ------------------------------------------------------------------
    // start
    // ------------------------------------------------------------------

    /** A file from the class path, or null. */
    static byte[] readResource(String name) {
        try (InputStream in = ZX81Viewer.class.getResourceAsStream("/" + name)) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException ex) {
            return null;
        }
    }

    /**
     * The ROM: the edition chosen last, else the first of {@link #ROMS} on
     * the class path, else the file chosen before / now.
     */
    static byte[] findRom(JFrame parent) {
        Preferences p = Preferences.userNodeForPackage(ZX81Viewer.class);
        byte[] chosen = readResource(p.get(PREF_EDITION, "-"));
        if (chosen != null) {
            return chosen;
        }
        for (String[] r : ROMS) {
            byte[] data = readResource(r[0]);
            if (data != null) {
                return data;
            }
        }
        String saved = p.get(PREF_ROM, null);
        if (saved != null && new File(saved).isFile()) {
            try {
                return Files.readAllBytes(new File(saved).toPath());
            } catch (IOException ex) {
                // ask again
            }
        }
        JOptionPane.showMessageDialog(parent,
                "The ZX81 ROM (zx81.rom, 8 KB) is not part of JEmu.\n"
                + "Please choose the file - or copy it to src/main/resources.",
                "ZX81 ROM", JOptionPane.INFORMATION_MESSAGE);
        JFileChooser chooser = new JFileChooser(System.getProperty("user.home"));
        chooser.setFileFilter(new FileNameExtensionFilter("ROM images (*.rom, *.bin)", "rom", "bin"));
        if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return null;
        }
        try {
            byte[] r = Files.readAllBytes(chooser.getSelectedFile().toPath());
            if (r.length != 8192) {
                JOptionPane.showMessageDialog(parent, "That file has " + r.length
                        + " bytes; the ZX81 ROM has 8192.", "ZX81 ROM", JOptionPane.ERROR_MESSAGE);
                return null;
            }
            p.put(PREF_ROM, chooser.getSelectedFile().getAbsolutePath());
            return r;
        } catch (IOException ex) {
            return null;
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            byte[] rom = findRom(null);
            if (rom != null) {
                new ZX81Viewer(rom);
            }
        });
    }
}
