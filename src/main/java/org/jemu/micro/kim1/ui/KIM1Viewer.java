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
package org.jemu.micro.kim1.ui;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.prefs.Preferences;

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

import org.jemu.micro.kim1.KIM1;
import org.jemu.micro.kim1.KIM1.Key;
import org.jemu.micro.kim1.KIM1Program;
import org.jemu.micro.kim1.MOS6530;
import org.jemu.micro.mos6502.M6502Debugger;
import org.jemu.micro.mos6502.M6502Symbols;
import org.jemu.micro.mos6502.MOS6502;
import org.jemu.micro.mos6502.tools.M6502Asm;
import org.jemu.micro.mos6502.ui.AsmDialogs;
import org.jemu.micro.mos6502.ui.M6502DebuggerWindow;

/**
 * Window of the KIM-1: the six LED digits, the keypad with the SST switch,
 * loading of programs (paper tape, Intel HEX, binary).
 * <p>
 * The ROMs are not part of JEmu: 6530-002.bin and 6530-003.bin go into
 * src/main/resources/kim1 (or are chosen when the window asks).
 */
public class KIM1Viewer {

    private static final String PREF_DIR = "kim1Directory";
    private static final String PREF_ROMDIR = "kim1RomDirectory";
    private static final String PREF_FULL = "kim1FullSpeed";
    private static final String PREF_EXPANDED = "kim1ExpandedRam";

    private final Preferences prefs = Preferences.userNodeForPackage(KIM1Viewer.class);
    private final JFrame frame = new JFrame("JEmu - KIM-1");
    private final JLabel status = new JLabel(" ");
    private final Board board = new Board();
    private final Timer repaintTimer;
    private final Thread worker;
    private final KeyEventDispatcher keyDispatcher = this::dispatchKey;
    private final Map<Integer, Key> heldPcKeys = new HashMap<>();
    /** Releases wait a moment, so the release/press pairs of auto-repeat do not count as new presses. */
    private final Map<Integer, Timer> pendingReleases = new HashMap<>();
    private Key mouseKey;
    private JCheckBoxMenuItem sstItem;

    private final KIM1 kim;
    private volatile boolean paused;
    private volatile boolean fullSpeed;
    private volatile boolean closed;
    /** The program loaded last, for the status line. */
    private volatile String programName = "";

    public KIM1Viewer(byte[] rom002, byte[] rom003) {
        kim = new KIM1(rom002, rom003);
        kim.setExpandedRam(prefs.getBoolean(PREF_EXPANDED, false));
        fullSpeed = prefs.getBoolean(PREF_FULL, false);

        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        frame.setJMenuBar(createMenu());
        frame.getContentPane().add(board, BorderLayout.CENTER);
        status.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
        frame.getContentPane().add(status, BorderLayout.SOUTH);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                close();
            }

            @Override
            public void windowDeactivated(WindowEvent e) {
                releasePcKeys();
            }
        });
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(keyDispatcher);

        repaintTimer = new Timer(20, e -> refresh());
        repaintTimer.start();
        worker = new Thread(this::work, "KIM-1");
        worker.setDaemon(true);
        worker.start();

        frame.pack();
        frame.setResizable(false);
        frame.setLocationByPlatform(true);
        frame.setVisible(true);
    }

    private JMenuBar createMenu() {
        int menuKey = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        JMenuBar bar = new JMenuBar();

        JMenu file = new JMenu("File");
        JMenuItem load = new JMenuItem("Load program (.ptp, .hex, .bin or .asm source)...");
        load.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, menuKey));
        load.addActionListener(e -> loadProgram());
        file.add(load);
        JMenuItem again = new JMenuItem("Assemble again and run" + (sourceFile == null ? ""
                : " (" + sourceFile.getName() + ")"));
        again.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_R, menuKey));
        again.addActionListener(e -> assembleAgain());
        file.add(again);
        JMenuItem save = new JMenuItem("Save memory as paper tape...");
        save.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_S, menuKey));
        save.addActionListener(e -> saveMemory());
        file.add(save);
        file.addSeparator();
        JMenuItem close = new JMenuItem("Close");
        close.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_W, menuKey));
        close.addActionListener(e -> frame.dispose());
        file.add(close);
        bar.add(file);

        JMenu examples = new JMenu("Examples");
        for (String[] ex : EXAMPLES) {
            JMenuItem item = new JMenuItem(ex[1]);
            item.addActionListener(e -> runExample(ex[0], ex[1]));
            examples.add(item);
        }
        JMenuItem helloSource = new JMenuItem("Save the source of HELLO 6502 (hello6502.asm) to change it...");
        helloSource.addActionListener(e -> {
            File f = AsmDialogs.saveResource(frame, "/kim1-examples/hello6502.asm", "hello6502.asm",
                    new File(prefs.get(PREF_DIR, System.getProperty("user.home"))));
            if (f != null) {
                prefs.put(PREF_DIR, f.getAbsoluteFile().getParent());
                sourceFile = f;
                frame.setJMenuBar(createMenu());
                frame.validate();
                JOptionPane.showMessageDialog(frame, "Saved " + f.getName() + ".\nChange it in any editor, then "
                        + "File > Assemble again and run (Cmd/Ctrl+R).", "Assembler", JOptionPane.INFORMATION_MESSAGE);
            }
        });
        examples.add(helloSource);
        examples.addSeparator();
        JMenuItem typeIn = new JMenuItem("Type one in yourself...");
        typeIn.addActionListener(e -> showHelp());
        examples.add(typeIn);
        bar.add(examples);

        JMenu machine = new JMenu("Machine");
        JMenuItem rs = new JMenuItem("RS (reset)");
        rs.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F12, 0));
        rs.addActionListener(e -> tap(Key.RS));
        machine.add(rs);
        JMenuItem st = new JMenuItem("ST (stop)");
        st.addActionListener(e -> tap(Key.ST));
        machine.add(st);
        sstItem = new JCheckBoxMenuItem("SST (single step)");
        sstItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F9, 0));
        sstItem.addActionListener(e -> {
            kim.setSingleStep(sstItem.isSelected());
            board.repaint();
        });
        machine.add(sstItem);
        JMenuItem power = new JMenuItem("Power off and on (clears the RAM)");
        power.addActionListener(e -> {
            synchronized (kim) {
                kim.powerOn();
            }
        });
        machine.add(power);
        JMenuItem pause = new JMenuItem("Pause / continue");
        pause.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0));
        pause.addActionListener(e -> paused = !paused);
        machine.add(pause);
        machine.addSeparator();
        JCheckBoxMenuItem expanded = new JCheckBoxMenuItem("Expansion RAM (0400-13FF)", kim.isExpandedRam());
        expanded.addActionListener(e -> {
            kim.setExpandedRam(expanded.isSelected());
            prefs.putBoolean(PREF_EXPANDED, expanded.isSelected());
        });
        machine.add(expanded);
        machine.addSeparator();
        ButtonGroup speed = new ButtonGroup();
        JRadioButtonMenuItem real = new JRadioButtonMenuItem("Real speed (1 MHz)", !fullSpeed);
        real.addActionListener(e -> setFullSpeed(false));
        JRadioButtonMenuItem full = new JRadioButtonMenuItem("Full speed", fullSpeed);
        full.addActionListener(e -> setFullSpeed(true));
        speed.add(real);
        speed.add(full);
        machine.add(real);
        machine.add(full);
        bar.add(machine);

        JMenu debug = new JMenu("Debug");
        JMenuItem debugger = new JMenuItem("Debugger (code, registers, memory, 6530s)");
        debugger.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_D, menuKey));
        debugger.addActionListener(e -> showDebugger());
        debug.add(debugger);
        JMenuItem stop = new JMenuItem("Pause here and show the debugger");
        stop.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_B, menuKey));
        stop.addActionListener(e -> {
            synchronized (kim) {
                kim.getDebugger().pause();
            }
            showDebugger();
        });
        debug.add(stop);
        bar.add(debug);

        JMenu help = new JMenu("Help");
        JMenuItem keys = new JMenuItem("Using the KIM-1");
        keys.addActionListener(e -> showHelp());
        help.add(keys);
        bar.add(help);
        return bar;
    }

    private void showHelp() {
        JOptionPane.showMessageDialog(frame,
                "The monitor shows an address (4 digits) and the byte stored there.\n\n"
                + "  AD, then 4 hex digits    choose the address\n"
                + "  DA, then 2 hex digits    change the byte\n"
                + "  +                        next address\n"
                + "  PC                       back to the program counter\n"
                + "  GO                       run the program at the address\n"
                + "  ST                       stop the program, back to the monitor\n"
                + "  RS                       reset\n"
                + "  SST                      single step: GO runs one instruction\n\n"
                + "PC keys: 0-9 and A-F, F1 = AD, F2 = DA, F3 = PC, Enter = GO,\n"
                + "+ or Space = +, Esc = ST, F12 = RS, F9 = SST, F5 = pause.\n\n"
                + "Try it: AD 0200, DA A9 + 42 + 85 + 10 + 00 (BRK), AD 0200, GO -\n"
                + "the program stores 42 in 0010 and returns to the monitor (AD 0010 shows it).\n\n"
                + "Ready-made programs are in the Examples menu; File > Load program\n"
                + "loads paper tapes (.ptp), Intel HEX and binaries.",
                "Using the KIM-1", JOptionPane.INFORMATION_MESSAGE);
    }

    private void setFullSpeed(boolean full) {
        fullSpeed = full;
        prefs.putBoolean(PREF_FULL, full);
    }

    private void tap(Key key) {
        synchronized (kim) {
            kim.press(key);
        }
        Timer t = new Timer(120, e -> {
            synchronized (kim) {
                kim.release(key);
            }
        });
        t.setRepeats(false);
        t.start();
    }

    // ------------------------------------------------------------------
    // programs
    // ------------------------------------------------------------------

    /** Example programs in the class path: resource, menu text. */
    private static final String[][] EXAMPLES = {
        {"/kim1-examples/hello6502.ptp", "HELLO 6502 - a scrolling message"},
    };

    /** Loads an example, resets and presses GO; ST (Esc) stops it. */
    private void runExample(String resource, String title) {
        try (InputStream in = KIM1Viewer.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException(resource + " not found");
            }
            List<KIM1Program.Block> blocks = KIM1Program.parse(in.readAllBytes(), 0x0200);
            programSymbols.clear();
            start(blocks, -1, title.replaceFirst(" - .*", ""));
        } catch (IOException | RuntimeException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot load the example:\n" + ex.getMessage(),
                    "Examples", JOptionPane.ERROR_MESSAGE);
        }
    }

    /** Loads, resets and presses GO at the start address (or the lowest address). */
    private void start(List<KIM1Program.Block> blocks, int entry, String name) {
        synchronized (kim) {
            kim.releaseAll();
            kim.reset();
            int start = KIM1Program.load(kim, blocks);
            if (entry >= 0) {
                start = entry;
            }
            kim.poke(0xFA, start & 0xFF);
            kim.poke(0xFB, start >> 8);
        }
        paused = false;
        // give the monitor a moment after the reset, then GO - as on the real board
        Timer t = new Timer(150, e -> tap(Key.GO));
        t.setRepeats(false);
        t.start();
        programName = name;
    }

    // ------------------------------------------------------------------
    // the assembler
    // ------------------------------------------------------------------

    /** The source of File > Assemble again. */
    private File sourceFile;

    /** Assembles (monitor names like SCAND are known), loads and starts with GO. */
    boolean assembleAndRun(String source, String name) {
        M6502Asm.Result r = M6502Asm.assemble(source, name, KIM_SYMBOLS);
        if (!r.isOk()) {
            AsmDialogs.showProblems(frame, r, name);
            return false;
        }
        if (r.getEnd() == 0) {
            JOptionPane.showMessageDialog(frame, name + " contains no code.", "Assembler",
                    JOptionPane.WARNING_MESSAGE);
            return false;
        }
        List<KIM1Program.Block> blocks = new java.util.ArrayList<>();
        int a = 0;
        while (a < 0x10000) {
            if (r.get(a) < 0) {
                a++;
                continue;
            }
            int from = a;
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            while (a < 0x10000 && r.get(a) >= 0) {
                bytes.write(r.get(a++));
            }
            blocks.add(new KIM1Program.Block(from, bytes.toByteArray()));
        }
        programSymbols.clear();
        r.addTo(programSymbols);
        start(blocks, r.getEntry(), name);
        if (!r.getWarnings().isEmpty()) {
            JOptionPane.showMessageDialog(frame, r.describeProblems(), name + ": warnings",
                    JOptionPane.WARNING_MESSAGE);
        }
        return true;
    }

    private void assembleAgain() {
        if (sourceFile == null) {
            loadProgram();
            return;
        }
        try {
            assembleAndRun(Files.readString(sourceFile.toPath()), sourceFile.getName());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot read " + sourceFile.getName() + ":\n" + ex.getMessage(),
                    "Assembler", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void loadProgram() {
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setFileFilter(new FileNameExtensionFilter("KIM-1 programs and sources (*.ptp, *.hex, *.bin, *.asm)",
                "ptp", "pap", "hex", "ihx", "bin", "asm", "s", "a65", "src"));
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = chooser.getSelectedFile();
        prefs.put(PREF_DIR, f.getParent());
        try {
            byte[] data = Files.readAllBytes(f.toPath());
            if (AsmDialogs.isSource(f)) {
                sourceFile = f;
                frame.setJMenuBar(createMenu());
                frame.validate();
                assembleAndRun(new String(data, java.nio.charset.StandardCharsets.UTF_8), f.getName());
                return;
            }
            programSymbols.clear();
            int address = 0x0200;
            if (!KIM1Program.hasAddresses(data)) {
                String answer = JOptionPane.showInputDialog(frame,
                        "Load address of " + f.getName() + " (hex):", "0200");
                if (answer == null) {
                    return;
                }
                address = Integer.parseInt(answer.trim(), 16) & 0xFFFF;
            }
            List<KIM1Program.Block> blocks = KIM1Program.parse(data, address);
            synchronized (kim) {
                int start = KIM1Program.load(kim, blocks);
                // the monitor's address pointer: the display shows the program, GO starts it
                kim.poke(0xFA, start & 0xFF);
                kim.poke(0xFB, start >> 8);
            }
            programName = f.getName();
        } catch (IOException | RuntimeException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot load " + f.getName() + ":\n" + ex.getMessage(),
                    "Load program", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void saveMemory() {
        String range = JOptionPane.showInputDialog(frame,
                "Memory range to save (hex, from-to):", "0200-03FF");
        if (range == null) {
            return;
        }
        String[] parts = range.trim().split("\\s*-\\s*");
        int from;
        int to;
        try {
            from = Integer.parseInt(parts[0], 16);
            to = Integer.parseInt(parts[1], 16);
        } catch (RuntimeException ex) {
            JOptionPane.showMessageDialog(frame, "Please give the range like 0200-03FF.",
                    "Save memory", JOptionPane.ERROR_MESSAGE);
            return;
        }
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), "program.ptp"));
        if (chooser.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        String text;
        synchronized (kim) {
            text = KIM1Program.toPaperTape(kim, from, to);
        }
        try {
            Files.writeString(chooser.getSelectedFile().toPath(), text);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot write the file:\n" + ex.getMessage(),
                    "Save memory", JOptionPane.ERROR_MESSAGE);
        }
    }

    // ------------------------------------------------------------------
    // emulation thread
    // ------------------------------------------------------------------

    private void work() {
        long next = System.nanoTime();
        while (!closed) {
            if (paused) {
                sleep(20);
                next = System.nanoTime();
                continue;
            }
            if (kim.getDebugger().isPaused()) {
                sleep(20);                          // held by the debugger
                next = System.nanoTime();
                continue;
            }
            synchronized (kim) {
                kim.run(fullSpeed ? 2_000_000 : KIM1.CLOCK / 50);
            }
            if (fullSpeed) {
                Thread.yield();
                next = System.nanoTime();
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

    private static void sleep(long millis) {
        try {
            Thread.sleep(Math.max(1, millis));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private void refresh() {
        board.repaint();
        int pc;
        synchronized (kim) {
            pc = kim.getCpu().getPC();
        }
        boolean monitor = (pc & 0x1C00) == 0x1C00 || (pc & 0x1C00) == 0x1800;
        status.setText(String.format("%s RAM - PC %04X%s%s%s%s",
                kim.isExpandedRam() ? "5 KB" : "1 KB", pc,
                monitor ? " (monitor)" : "",
                kim.isSingleStep() ? " - SST" : "",
                paused ? " - paused (F5)" : fullSpeed ? " - full speed" : "",
                programName.isEmpty() ? "" : " - " + programName + (monitor ? "" : " (Esc = ST stops it)"))
                + (kim.getDebugger().isPaused() ? " - stopped in the debugger" : ""));
    }

    // ------------------------------------------------------------------
    // keyboard
    // ------------------------------------------------------------------

    private static final Map<Integer, Key> KEYMAP = new HashMap<>();

    static {
        for (int d = 0; d < 10; d++) {
            KEYMAP.put(KeyEvent.VK_0 + d, Key.hex(d));
            KEYMAP.put(KeyEvent.VK_NUMPAD0 + d, Key.hex(d));
        }
        for (int d = 0; d < 6; d++) {
            KEYMAP.put(KeyEvent.VK_A + d, Key.hex(10 + d));
        }
        KEYMAP.put(KeyEvent.VK_F1, Key.AD);
        KEYMAP.put(KeyEvent.VK_F2, Key.DA);
        KEYMAP.put(KeyEvent.VK_F3, Key.PC);
        KEYMAP.put(KeyEvent.VK_ENTER, Key.GO);
        KEYMAP.put(KeyEvent.VK_G, Key.GO);
        KEYMAP.put(KeyEvent.VK_PLUS, Key.PLUS);
        KEYMAP.put(KeyEvent.VK_ADD, Key.PLUS);
        KEYMAP.put(KeyEvent.VK_SPACE, Key.PLUS);
        KEYMAP.put(KeyEvent.VK_ESCAPE, Key.ST);
    }

    private boolean dispatchKey(KeyEvent e) {
        if (!frame.isActive() || e.isMetaDown() || e.isControlDown()) {
            return false;
        }
        Key key = KEYMAP.get(e.getKeyCode());
        if (key == null && e.getID() == KeyEvent.KEY_PRESSED && e.getKeyChar() == '+') {
            key = Key.PLUS;
        }
        if (e.getID() == KeyEvent.KEY_RELEASED && key == null) {
            key = heldPcKeys.get(e.getKeyCode());
        }
        if (key == null) {
            return false;
        }
        int code = e.getKeyCode();
        if (e.getID() == KeyEvent.KEY_PRESSED) {
            Timer pending = pendingReleases.remove(code);
            if (pending != null) {
                pending.stop();       // auto-repeat (X11 sends release + press): the key stays down
                return true;
            }
            if (!heldPcKeys.containsKey(code)) {
                heldPcKeys.put(code, key);
                synchronized (kim) {
                    kim.press(key);
                }
            }
        } else if (e.getID() == KeyEvent.KEY_RELEASED) {
            Key released = key;
            Timer t = new Timer(40, ev -> {
                pendingReleases.remove(code);
                heldPcKeys.remove(code);
                synchronized (kim) {
                    if (!heldPcKeys.containsValue(released) && released != mouseKey) {
                        kim.release(released);
                    }
                }
            });
            t.setRepeats(false);
            Timer old = pendingReleases.put(code, t);
            if (old != null) {
                old.stop();
            }
            t.start();
        }
        return true;
    }

    private void releasePcKeys() {
        synchronized (kim) {
            for (Key k : heldPcKeys.values()) {
                kim.release(k);
            }
            heldPcKeys.clear();
        }
    }

    // ------------------------------------------------------------------
    // debugger
    // ------------------------------------------------------------------

    private M6502DebuggerWindow debuggerWindow;
    private static final M6502Symbols KIM_SYMBOLS = M6502Symbols.resource("/mos6502/kim1.sym");
    /** Labels of the assembled program over the monitor's names. */
    private final M6502Symbols programSymbols = M6502Symbols.over(KIM_SYMBOLS);

    private void showDebugger() {
        if (debuggerWindow == null) {
            debuggerWindow = new M6502DebuggerWindow("JEmu - KIM-1 Debugger (6502)", new M6502DebuggerWindow.Target() {
                @Override
                public Object lock() {
                    return kim;
                }

                @Override
                public MOS6502 cpu() {
                    return kim.getCpu();
                }

                @Override
                public M6502Debugger debugger() {
                    return kim.getDebugger();
                }

                @Override
                public int peek(int address) {
                    return kim.debugPeek(address);
                }

                @Override
                public void poke(int address, int value) {
                    kim.poke(address, value);
                }

                @Override
                public void step() {
                    kim.step();
                }

                @Override
                public long cycles() {
                    return kim.getCpu().getCycles();
                }

                @Override
                public String state() {
                    return kimState();
                }
            }, programSymbols);
        }
        debuggerWindow.setVisible(true);
        debuggerWindow.toFront();
    }

    private String kimState() {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("Display \"%s\"   SST %s   RAM %s%n", kim.getDisplayText(),
                kim.isSingleStep() ? "on" : "off", kim.isExpandedRam() ? "5 KB" : "1 KB"));
        sb.append(String.format("Monitor: address (POINTH/POINTL FB/FA) %02X%02X  input INH/INL %02X%02X%n",
                kim.debugPeek(0xFB), kim.debugPeek(0xFA), kim.debugPeek(0xF9), kim.debugPeek(0xF8)));
        sb.append(String.format("Vectors: NMI %02X%02X  RESET %02X%02X  IRQ %02X%02X%n",
                kim.debugPeek(0x17FB), kim.debugPeek(0x17FA), kim.debugPeek(0x17FD), kim.debugPeek(0x17FC),
                kim.debugPeek(0x17FF), kim.debugPeek(0x17FE)));
        MOS6530[] chips = {kim.getRiot002(), kim.getRiot003()};
        String[] names = {"6530-002 (1740: display, keypad)", "6530-003 (1700: free ports)"};
        for (int i = 0; i < 2; i++) {
            MOS6530 r = chips[i];
            sb.append(String.format("%s%n  port A %02X (dir %02X)  port B %02X (dir %02X)  timer %02X  flag %s%s%n",
                    names[i], r.getPortA(), r.getPortADirection(), r.getPortB(), r.getPortBDirection(),
                    r.timer(), r.isFlagSet() ? "set" : "clear", r.isIrq() ? "  IRQ" : ""));
        }
        return sb.toString();
    }

    private void close() {
        closed = true;
        if (debuggerWindow != null) {
            debuggerWindow.dispose();
        }
        repaintTimer.stop();
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(keyDispatcher);
    }

    // ------------------------------------------------------------------
    // the board
    // ------------------------------------------------------------------

    private static final Color PCB = new Color(0x1F, 0x4D, 0x36);
    private static final Color PCB_DARK = new Color(0x16, 0x3A, 0x28);
    private static final Color DISPLAY_BG = new Color(0x2A, 0x08, 0x08);
    private static final Color LED_ON = new Color(0xFF, 0x3A, 0x22);
    private static final Color LED_OFF = new Color(0x3C, 0x10, 0x0E);
    private static final Color KEY_FACE = new Color(0xEE, 0xEA, 0xDC);
    private static final Color KEY_DOWN = new Color(0xC8, 0xC2, 0xAE);
    private static final Color SILK = new Color(0xE8, 0xE8, 0xD8);

    /** Keypad layout of the KIM-1, top to bottom; null = empty place. */
    private static final Key[][] PAD = {
        {Key.GO, Key.ST, Key.RS, null},
        {Key.AD, Key.DA, Key.PC, Key.PLUS},
        {Key.KC, Key.KD, Key.KE, Key.KF},
        {Key.K8, Key.K9, Key.KA, Key.KB},
        {Key.K4, Key.K5, Key.K6, Key.K7},
        {Key.K0, Key.K1, Key.K2, Key.K3}
    };

    private static final Map<Key, String> LABELS = new EnumMap<>(Key.class);

    static {
        for (int d = 0; d < 16; d++) {
            LABELS.put(Key.hex(d), Integer.toHexString(d).toUpperCase());
        }
        LABELS.put(Key.AD, "AD");
        LABELS.put(Key.DA, "DA");
        LABELS.put(Key.PC, "PC");
        LABELS.put(Key.PLUS, "+");
        LABELS.put(Key.GO, "GO");
        LABELS.put(Key.ST, "ST");
        LABELS.put(Key.RS, "RS");
    }

    private static final int DIGIT_W = 46;
    private static final int DIGIT_H = 74;
    private static final int KEY = 54;
    private static final int KEY_GAP = 12;
    private static final int PAD_X = 60;
    private static final int PAD_Y = 170;

    private class Board extends JComponent {
        private static final long serialVersionUID = 1L;
        private final Rectangle sst = new Rectangle(PAD_X + 3 * (KEY + KEY_GAP) + 6, PAD_Y + 8, 42, 38);

        Board() {
            setPreferredSize(new Dimension(2 * PAD_X + 4 * KEY + 3 * KEY_GAP, PAD_Y + 6 * (KEY + KEY_GAP) + 30));
            MouseAdapter mouse = new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    if (sst.contains(e.getPoint())) {
                        boolean on = !kim.isSingleStep();
                        kim.setSingleStep(on);
                        sstItem.setSelected(on);
                        repaint();
                        return;
                    }
                    Key k = keyAt(e.getX(), e.getY());
                    if (k != null) {
                        mouseKey = k;
                        synchronized (kim) {
                            kim.press(k);
                        }
                        repaint();
                    }
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (mouseKey != null) {
                        Key k = mouseKey;
                        mouseKey = null;
                        synchronized (kim) {
                            if (!heldPcKeys.containsValue(k)) {
                                kim.release(k);
                            }
                        }
                        repaint();
                    }
                }
            };
            addMouseListener(mouse);
        }

        private Rectangle keyBounds(int row, int col) {
            return new Rectangle(PAD_X + col * (KEY + KEY_GAP), PAD_Y + row * (KEY + KEY_GAP), KEY, KEY);
        }

        private Key keyAt(int x, int y) {
            for (int r = 0; r < PAD.length; r++) {
                for (int c = 0; c < 4; c++) {
                    if (PAD[r][c] != null && keyBounds(r, c).contains(x, y)) {
                        return PAD[r][c];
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
            g2.setPaint(new GradientPaint(0, 0, PCB, 0, getHeight(), PCB_DARK));
            g2.fillRect(0, 0, getWidth(), getHeight());

            // silkscreen
            g2.setColor(SILK);
            g2.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
            g2.drawString("MOS TECHNOLOGY  KIM-1", 22, 24);

            // display
            int width = 6 * DIGIT_W + 5 * 6 + 10;
            int dx = (getWidth() - width) / 2;
            int dy = 44;
            g2.setColor(DISPLAY_BG);
            g2.fillRoundRect(dx - 12, dy - 12, width + 24, DIGIT_H + 24, 10, 10);
            for (int d = 0; d < 6; d++) {
                int seg;
                synchronized (kim) {
                    seg = kim.getSegments(d);
                }
                drawDigit(g2, dx + d * (DIGIT_W + 6) + (d >= 4 ? 10 : 0), dy, seg);
            }

            // keypad
            for (int r = 0; r < PAD.length; r++) {
                for (int c = 0; c < 4; c++) {
                    Key k = PAD[r][c];
                    if (k != null) {
                        drawKey(g2, k, keyBounds(r, c));
                    }
                }
            }

            // SST switch
            g2.setColor(new Color(0x10, 0x10, 0x10));
            g2.fillRoundRect(sst.x, sst.y + 6, sst.width, 18, 8, 8);
            g2.setColor(new Color(0xD8, 0xD8, 0xD8));
            int knob = kim.isSingleStep() ? sst.x + sst.width - 20 : sst.x + 2;
            g2.fillRoundRect(knob, sst.y + 8, 18, 14, 6, 6);
            g2.setColor(SILK);
            g2.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
            g2.drawString("SST", sst.x + 9, sst.y + 40);
            g2.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 9));
            g2.drawString("OFF", sst.x - 2, sst.y + 3);
            g2.drawString("ON", sst.x + sst.width - 12, sst.y + 3);
        }

        private void drawKey(Graphics2D g2, Key k, Rectangle b) {
            boolean down = kim.isPressed(k);
            g2.setColor(new Color(0, 0, 0, 90));
            g2.fillRoundRect(b.x + 2, b.y + 4, b.width, b.height, 10, 10);
            g2.setColor(down ? KEY_DOWN : KEY_FACE);
            g2.fillRoundRect(b.x + (down ? 1 : 0), b.y + (down ? 2 : 0), b.width, b.height, 10, 10);
            g2.setColor(new Color(0x80, 0x7A, 0x6A));
            g2.setStroke(new BasicStroke(1f));
            g2.drawRoundRect(b.x + (down ? 1 : 0), b.y + (down ? 2 : 0), b.width, b.height, 10, 10);
            String label = LABELS.get(k);
            g2.setColor(new Color(0x20, 0x20, 0x20));
            g2.setFont(new Font(Font.SANS_SERIF, Font.BOLD, label.length() > 1 ? 16 : 22));
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(label, b.x + (b.width - fm.stringWidth(label)) / 2 + (down ? 1 : 0),
                    b.y + (b.height + fm.getAscent() - fm.getDescent()) / 2 + (down ? 2 : 0));
        }

        /** A slanted 7-segment digit; bit 0 = a (top) ... bit 6 = g (middle). */
        private void drawDigit(Graphics2D g2, int x, int y, int seg) {
            int w = DIGIT_W - 10;
            int h = DIGIT_H;
            int t = 7;
            double slant = 0.12;
            int[][] segs = {
                {t, 0, w - t, 0, w - 2 * t, t, 2 * t, t},                          // a
                {w, 0, w, h / 2 - t / 2, w - t, h / 2 - t, w - t, t},              // b
                {w, h / 2 + t / 2, w, h, w - t, h - t, w - t, h / 2 + t},          // c
                {2 * t, h - t, w - 2 * t, h - t, w - t, h, t, h},                  // d
                {0, h / 2 + t / 2, t, h / 2 + t, t, h - t, 0, h},                  // e
                {0, 0, t, t, t, h / 2 - t, 0, h / 2 - t / 2},                      // f
                {t, h / 2 - t / 2, w - t, h / 2 - t / 2, w - t, h / 2 + t / 2, t, h / 2 + t / 2} // g
            };
            for (int s = 0; s < 7; s++) {
                Polygon p = new Polygon();
                for (int i = 0; i < 8; i += 2) {
                    int px = segs[s][i];
                    int py = segs[s][i + 1];
                    p.addPoint(x + 6 + px + (int) ((h - py) * slant), y + py);
                }
                g2.setColor((seg & (1 << s)) != 0 ? LED_ON : LED_OFF);
                g2.fillPolygon(p);
            }
        }
    }

    // ------------------------------------------------------------------
    // start
    // ------------------------------------------------------------------

    private static byte[] resource(String name) {
        try (InputStream in = KIM1Viewer.class.getResourceAsStream("/kim1/" + name)) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException ex) {
            return null;
        }
    }

    /** The two ROMs: from the class path (kim1/), the folder chosen before, or asks. */
    static byte[][] findRoms(JFrame parent) {
        byte[] r002 = resource("6530-002.bin");
        byte[] r003 = resource("6530-003.bin");
        if (r002 != null && r003 != null) {
            return new byte[][] {r002, r003};
        }
        Preferences p = Preferences.userNodeForPackage(KIM1Viewer.class);
        String dir = p.get(PREF_ROMDIR, null);
        for (int attempt = 0; attempt < 2; attempt++) {
            if (dir != null) {
                File f002 = new File(dir, "6530-002.bin");
                File f003 = new File(dir, "6530-003.bin");
                if (f002.isFile() && f003.isFile()) {
                    try {
                        return new byte[][] {Files.readAllBytes(f002.toPath()), Files.readAllBytes(f003.toPath())};
                    } catch (IOException ex) {
                        // ask
                    }
                }
            }
            if (attempt == 1) {
                break;
            }
            JOptionPane.showMessageDialog(parent,
                    "The KIM-1 ROMs (6530-002.bin and 6530-003.bin, 1 KB each) are not part of JEmu.\n"
                    + "Please choose the folder that contains them - or copy them to src/main/resources/kim1.",
                    "KIM-1 ROMs", JOptionPane.INFORMATION_MESSAGE);
            JFileChooser chooser = new JFileChooser(System.getProperty("user.home"));
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) {
                return null;
            }
            dir = chooser.getSelectedFile().getAbsolutePath();
            p.put(PREF_ROMDIR, dir);
        }
        JOptionPane.showMessageDialog(parent, "6530-002.bin and 6530-003.bin were not found there.",
                "KIM-1 ROMs", JOptionPane.ERROR_MESSAGE);
        return null;
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            byte[][] roms = findRoms(null);
            if (roms != null) {
                new KIM1Viewer(roms[0], roms[1]);
            }
        });
    }
}
