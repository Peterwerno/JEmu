/*
 * Copyright (C) 2021, 2026 peter.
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
package org.jemu.micro.altair.ui;

import java.awt.BorderLayout;
import java.awt.Toolkit;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.prefs.Preferences;

import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.filechooser.FileNameExtensionFilter;

import org.jemu.micro.altair.Altair8800;
import org.jemu.micro.altair.ui.AltairPanel.Control;
import org.jemu.micro.asm.AsmResult;
import org.jemu.micro.debug.CpuDebugger;
import org.jemu.micro.debug.SymbolTable;
import org.jemu.micro.debug.ui.CpuDebuggerWindow;
import org.jemu.micro.i8080.tools.I8080Asm;
import org.jemu.micro.i8080.tools.I8080View;
import org.jemu.micro.z80.cpm.ui.CpmTerminal;

/**
 * Window of the MITS Altair 8800: the front panel, and a terminal on the
 * serial board in a second window.
 */
public class AltairViewer {

    private static final String PREF_DIR = "altairDirectory";
    private static final String PREF_FULL = "altairFullSpeed";

    /** The examples: menu text, resource, whether they use the terminal. */
    private static final String[][] EXAMPLES = {
        {"BIT HUNT - put out the bit with the sense switches", "killbit.asm", "panel"},
        {"SCANNER - a light runs over the address lamps", "scanner.asm", "panel"},
        {"HELLO - greets you on the terminal and echoes", "hello.asm", "terminal"},
        {"GUESS - guess my number, on the terminal", "guess.asm", "terminal"},
    };

    private final Preferences prefs = Preferences.userNodeForPackage(AltairViewer.class);
    private final JFrame frame = new JFrame("JEmu - MITS Altair 8800");
    private final JFrame terminalFrame = new JFrame("JEmu - Altair terminal (88-2SIO)");
    private final CpmTerminal terminal = new CpmTerminal();
    private final AltairPanel panel = new AltairPanel();
    private final JLabel status = new JLabel(" ");
    private final Altair8800 altair = new Altair8800();
    private final StringBuilder pendingOutput = new StringBuilder();
    private final Timer timer;
    private final Thread worker;
    private volatile boolean closed;
    private volatile boolean fullSpeed;
    private volatile boolean power = true;
    private File lastSource;
    private String programName = "";
    private long statesRun;
    private long statesAt = System.nanoTime();
    private double mhz;

    public AltairViewer() {
        fullSpeed = prefs.getBoolean(PREF_FULL, false);
        altair.powerOn();
        altair.setOutput(ch -> {
            synchronized (pendingOutput) {
                pendingOutput.append((char) ch);
            }
        });

        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        frame.setJMenuBar(createMenu());
        frame.getContentPane().add(panel, BorderLayout.CENTER);
        status.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
        frame.getContentPane().add(status, BorderLayout.SOUTH);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                close();
            }
        });
        panel.setListener(new AltairPanel.Listener() {
            @Override
            public void control(Control c, boolean up) {
                AltairViewer.this.control(c, up);
            }

            @Override
            public void power(boolean on) {
                setPower(on);
            }

            @Override
            public void switchesChanged(int value) {
                altair.setSwitches(value);
            }
        });
        panel.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                panelKey(e);
            }

            @Override
            public void keyReleased(KeyEvent e) {
                panel.release();
            }
        });

        terminalFrame.setDefaultCloseOperation(JFrame.HIDE_ON_CLOSE);
        terminalFrame.getContentPane().add(terminal);
        terminal.addKeyListener(new KeyAdapter() {
            @Override
            public void keyTyped(KeyEvent e) {
                if (e.isMetaDown()) {
                    return;
                }
                char ch = e.getKeyChar();
                if (ch == '\n') {
                    ch = '\r';
                }
                if (ch < 0x80) {
                    altair.type(ch);
                }
            }
        });
        terminalFrame.pack();

        timer = new Timer(20, e -> refresh());
        timer.start();
        worker = new Thread(this::work, "Altair 8800");
        worker.setDaemon(true);
        worker.start();

        frame.pack();
        frame.setLocationByPlatform(true);
        frame.setVisible(true);
        terminalFrame.setLocation(frame.getX() + 40, frame.getY() + frame.getHeight() + 10);
        panel.requestFocusInWindow();
    }

    // ------------------------------------------------------------------
    // menus
    // ------------------------------------------------------------------

    private JMenuBar createMenu() {
        int menuKey = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        JMenuBar bar = new JMenuBar();

        JMenu file = new JMenu("File");
        JMenuItem open = new JMenuItem("Load and run program (.asm, .hex, .bin)...");
        open.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, menuKey));
        open.addActionListener(e -> chooseProgram(true));
        file.add(open);
        JMenuItem load = new JMenuItem("Load program without running...");
        load.addActionListener(e -> chooseProgram(false));
        file.add(load);
        JMenuItem again = new JMenuItem("Assemble again and run");
        again.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_R, menuKey));
        again.addActionListener(e -> {
            if (lastSource == null) {
                chooseProgram(true);
            } else {
                loadFile(lastSource, true);
            }
        });
        file.add(again);
        file.addSeparator();
        JMenu examples = new JMenu("Examples");
        for (String[] ex : EXAMPLES) {
            JMenuItem item = new JMenuItem(ex[0]);
            item.addActionListener(e -> runExample(ex));
            examples.add(item);
        }
        examples.addSeparator();
        JMenu sources = new JMenu("Save the source of");
        for (String[] ex : EXAMPLES) {
            JMenuItem item = new JMenuItem(ex[1]);
            item.addActionListener(e -> saveSource(ex[1]));
            sources.add(item);
        }
        examples.add(sources);
        file.add(examples);
        file.addSeparator();
        JMenuItem close = new JMenuItem("Close");
        close.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_W, menuKey));
        close.addActionListener(e -> frame.dispose());
        file.add(close);
        bar.add(file);

        JMenu machine = new JMenu("Machine");
        JMenuItem runStop = new JMenuItem("Run / stop");
        runStop.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0));
        runStop.addActionListener(e -> control(Control.STOP_RUN, altair.isRunning()));
        machine.add(runStop);
        JMenuItem step = new JMenuItem("Single step");
        step.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F6, 0));
        step.addActionListener(e -> control(Control.SINGLE_STEP, true));
        machine.add(step);
        JMenuItem reset = new JMenuItem("Reset");
        reset.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F12, 0));
        reset.addActionListener(e -> control(Control.RESET, true));
        machine.add(reset);
        JMenuItem powerCycle = new JMenuItem("Power off and on (clears the memory)");
        powerCycle.addActionListener(e -> {
            setPower(false);
            setPower(true);
        });
        machine.add(powerCycle);
        machine.addSeparator();
        ButtonGroup speed = new ButtonGroup();
        JRadioButtonMenuItem real = new JRadioButtonMenuItem("Real speed (2 MHz)", !fullSpeed);
        real.addActionListener(e -> setFullSpeed(false));
        JRadioButtonMenuItem full = new JRadioButtonMenuItem("Full speed", fullSpeed);
        full.addActionListener(e -> setFullSpeed(true));
        speed.add(real);
        speed.add(full);
        machine.add(real);
        machine.add(full);
        bar.add(machine);

        JMenu view = new JMenu("View");
        JMenuItem term = new JMenuItem("Terminal");
        term.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_T, menuKey));
        term.addActionListener(e -> showTerminal());
        view.add(term);
        bar.add(view);

        JMenu debug = new JMenu("Debug");
        JMenuItem debuggerItem = new JMenuItem("Debugger (code, registers, memory)");
        debuggerItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_D, menuKey));
        debuggerItem.addActionListener(e -> showDebugger());
        debug.add(debuggerItem);
        JMenuItem stop = new JMenuItem("Pause here and show the debugger");
        stop.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_B, menuKey));
        stop.addActionListener(e -> {
            synchronized (altair) {
                altair.getDebugger().pause();
            }
            showDebugger();
        });
        debug.add(stop);
        bar.add(debug);

        JMenu help = new JMenu("Help");
        JMenuItem panelHelp = new JMenuItem("Front panel");
        panelHelp.addActionListener(e -> showHelp());
        help.add(panelHelp);
        bar.add(help);
        return bar;
    }

    private void showHelp() {
        JTextArea text = new JTextArea("""
                The Altair 8800 had no keyboard and no screen: you entered
                programs bit by bit with the switches and read the lamps.

                Switches 0-15 (click to flip): an address, or with 0-7 a byte.
                Switches 8-15 are also the sense switches a program can read
                (IN 0FFH).

                Control switches (click the upper or lower half):
                  EXAMINE       show the address set on the switches
                  EXAMINE NEXT  show the next address
                  DEPOSIT       store switches 0-7 at the address shown
                  DEPOSIT NEXT  next address, then store
                  RUN / STOP    start at the address shown / stop
                  SINGLE STEP   one instruction
                  RESET         back to address 0
                  PROTECT       write-protect the 1 KB around the address

                Entering a program, e.g. INR A / OUT 0FFH / JMP 0:
                  all switches down, EXAMINE; switches 3CH, DEPOSIT;
                  D3H, DEPOSIT NEXT; FFH, DEPOSIT NEXT; C3H, DEPOSIT NEXT;
                  00H, DEPOSIT NEXT; 00H, DEPOSIT NEXT; then all down,
                  EXAMINE and RUN.

                Keyboard on the panel:
                  0-9, A-F   shift a hex digit into the switches
                  Delete     all switches down
                  Enter      DEPOSIT NEXT, Shift+Enter DEPOSIT
                  Space      EXAMINE NEXT, Shift+Space EXAMINE
                  F5 run/stop, F6 single step, F12 reset

                Lamps: A0-A15 and D0-D7 show the address and data bus,
                the status lamps what kind of bus cycle it is. While a
                program runs they glow as bright as the lines are active.

                The terminal (View > Terminal, Cmd/Ctrl+T) is on a 88-2SIO
                serial board (ports 10H/11H); the older 88-SIO at ports 0/1
                works as well. Programs can be written in 8080 assembly
                and loaded with File > Load (Cmd/Ctrl+R assembles again).
                """);
        text.setEditable(false);
        text.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 12));
        JOptionPane.showMessageDialog(frame, new JScrollPane(text), "Altair 8800 front panel",
                JOptionPane.INFORMATION_MESSAGE);
    }

    private void setFullSpeed(boolean full) {
        fullSpeed = full;
        prefs.putBoolean(PREF_FULL, full);
    }

    private void showTerminal() {
        terminalFrame.setVisible(true);
        terminalFrame.toFront();
        terminal.requestFocusInWindow();
    }

    // ------------------------------------------------------------------
    // panel
    // ------------------------------------------------------------------

    private void control(Control c, boolean up) {
        if (!power) {
            return;
        }
        switch (c) {
            case STOP_RUN -> {
                if (up) {
                    altair.stop();
                } else {
                    altair.run();
                }
            }
            case SINGLE_STEP -> altair.singleStep();
            case EXAMINE -> {
                if (up) {
                    altair.examine();
                } else {
                    altair.examineNext();
                }
            }
            case DEPOSIT -> {
                if (up) {
                    altair.deposit();
                } else {
                    altair.depositNext();
                }
            }
            case RESET -> {
                altair.reset();
                if (!up) {
                    terminal.clear();       // CLR: the external clear line - here the terminal
                }
            }
            case PROTECT -> altair.protect(up);
            case AUX -> {
            }
        }
        refresh();
    }

    private void panelKey(KeyEvent e) {
        int code = e.getKeyCode();
        int digit = Character.digit(e.getKeyChar(), 16);
        if (digit >= 0 && !e.isMetaDown() && !e.isControlDown()) {
            panel.setSwitches((panel.getSwitches() << 4) | digit);
        } else if (code == KeyEvent.VK_DELETE || code == KeyEvent.VK_BACK_SPACE) {
            panel.setSwitches(0);
        } else if (code == KeyEvent.VK_ENTER) {
            panel.showPressed(Control.DEPOSIT, e.isShiftDown());
            control(Control.DEPOSIT, e.isShiftDown());
        } else if (code == KeyEvent.VK_SPACE) {
            panel.showPressed(Control.EXAMINE, e.isShiftDown());
            control(Control.EXAMINE, e.isShiftDown());
        }
    }

    private void setPower(boolean on) {
        power = on;
        panel.setPower(on);
        if (on) {
            altair.powerOn();
            programName = "";
        } else {
            altair.stop();
        }
        refresh();
    }

    // ------------------------------------------------------------------
    // programs
    // ------------------------------------------------------------------

    private void chooseProgram(boolean run) {
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setFileFilter(new FileNameExtensionFilter("8080 programs (*.asm, *.hex, *.bin, *.com)",
                "asm", "s", "a80", "mac", "hex", "bin", "com"));
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = chooser.getSelectedFile();
        prefs.put(PREF_DIR, f.getParent());
        loadFile(f, run);
    }

    private void loadFile(File f, boolean run) {
        String name = f.getName().toLowerCase(Locale.ROOT);
        try {
            if (name.endsWith(".hex")) {
                int entry = loadHex(Files.readString(f.toPath(), StandardCharsets.ISO_8859_1));
                start(f.getName(), entry, run);
            } else if (name.endsWith(".bin") || name.endsWith(".com")) {
                String def = name.endsWith(".com") ? "100" : "0";
                String adr = JOptionPane.showInputDialog(frame, "Load " + f.getName() + " at address (hex):", def);
                if (adr == null) {
                    return;
                }
                int address = Integer.parseInt(adr.strip().replaceFirst("(?i)h$", ""), 16) & 0xFFFF;
                powerOnIfOff();
                altair.stop();
                altair.load(address, Files.readAllBytes(f.toPath()));
                start(f.getName(), address, run);
            } else {
                lastSource = f;
                assembleAndStart(Files.readString(f.toPath(), StandardCharsets.ISO_8859_1), f.getName(), run);
            }
        } catch (IOException | RuntimeException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot load " + f.getName() + ":\n" + ex.getMessage(),
                    "Load program", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void assembleAndStart(String source, String name, boolean run) {
        AsmResult r = I8080Asm.assemble(source, name);
        if (!r.isOk()) {
            JTextArea text = new JTextArea(r.describeProblems(), 12, 60);
            text.setEditable(false);
            JOptionPane.showMessageDialog(frame, new JScrollPane(text), "Errors in " + name,
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        powerOnIfOff();
        altair.stop();
        for (int a = 0; a < 0x10000; a++) {
            if (r.isUsed(a)) {
                altair.poke(a, r.get(a));
            }
        }
        programSymbols.clear();
        for (java.util.Map.Entry<String, Integer> e : r.getAddressLabels().entrySet()) {
            programSymbols.put(e.getValue(), e.getKey(), null);
        }
        start(name, r.getEntry(), run);
    }

    private int loadHex(String text) {
        powerOnIfOff();
        altair.stop();
        int entry = -1;
        int first = -1;
        for (String line : text.lines().toList()) {
            line = line.strip();
            if (!line.startsWith(":") || line.length() < 11) {
                continue;
            }
            int n = Integer.parseInt(line.substring(1, 3), 16);
            int address = Integer.parseInt(line.substring(3, 7), 16);
            int type = Integer.parseInt(line.substring(7, 9), 16);
            if (type == 0) {
                for (int i = 0; i < n; i++) {
                    altair.poke(address + i, Integer.parseInt(line.substring(9 + 2 * i, 11 + 2 * i), 16));
                }
                if (first < 0) {
                    first = address;
                }
            } else if (type == 1 && address != 0) {
                entry = address;
            }
        }
        return entry >= 0 ? entry : Math.max(first, 0);
    }

    private void powerOnIfOff() {
        if (!power) {
            setPower(true);
        }
    }

    private void start(String name, int entry, boolean run) {
        programName = name;
        altair.setAddress(entry);
        if (run) {
            altair.run();
        }
        refresh();
    }

    private void runExample(String[] example) {
        try (InputStream in = AltairViewer.class.getResourceAsStream("/altair-examples/" + example[1])) {
            if (in == null) {
                throw new IOException(example[1] + " is missing");
            }
            lastSource = null;
            powerOnIfOff();
            terminal.clear();
            assembleAndStart(new String(in.readAllBytes(), StandardCharsets.ISO_8859_1), example[1], true);
            if (example[2].equals("terminal")) {
                showTerminal();
            } else {
                panel.requestFocusInWindow();
            }
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, ex.getMessage(), "Examples", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void saveSource(String resource) {
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), resource));
        if (chooser.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = chooser.getSelectedFile();
        try (InputStream in = AltairViewer.class.getResourceAsStream("/altair-examples/" + resource)) {
            Files.write(f.toPath(), in.readAllBytes());
            prefs.put(PREF_DIR, f.getParent());
        } catch (IOException | NullPointerException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot write " + f.getName() + ":\n" + ex.getMessage(),
                    "Save", JOptionPane.ERROR_MESSAGE);
        }
    }

    // ------------------------------------------------------------------
    // debugger
    // ------------------------------------------------------------------

    /** Labels of the assembled program. */
    private final SymbolTable programSymbols = new SymbolTable();
    private CpuDebuggerWindow debuggerWindow;

    private void showDebugger() {
        if (debuggerWindow == null) {
            debuggerWindow = new CpuDebuggerWindow("JEmu - Altair 8800 Debugger (8080)", new CpuDebuggerWindow.Target() {
                @Override
                public Object lock() {
                    return altair;
                }

                @Override
                public CpuDebugger debugger() {
                    return altair.getDebugger();
                }

                @Override
                public int peek(int address) {
                    return altair.peek(address);
                }

                @Override
                public void poke(int address, int value) {
                    altair.poke(address, value);
                }

                @Override
                public void step() {
                    altair.debugStep();
                }

                @Override
                public long cycles() {
                    return altair.getCpu().getStates();
                }

                @Override
                public String state() {
                    return altair.debugState();
                }
            }, new I8080View(altair.getCpu()), programSymbols);
        }
        debuggerWindow.setVisible(true);
        debuggerWindow.toFront();
    }

    // ------------------------------------------------------------------
    // running
    // ------------------------------------------------------------------

    /** The emulation thread: 2 MHz in slices of 10 ms (or as fast as possible). */
    private void work() {
        final long slice = Altair8800.CLOCK / 100;
        long next = System.nanoTime();
        while (!closed) {
            if (!altair.isRunning() || altair.getDebugger().isPaused()) {
                sleep(10);
                next = System.nanoTime();
                continue;
            }
            long done = altair.run(fullSpeed ? slice * 20 : slice);
            synchronized (this) {
                statesRun += done;
            }
            if (fullSpeed) {
                Thread.yield();
                next = System.nanoTime();
            } else {
                next += 10_000_000L;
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

    /** Lamps, terminal output and status line (EDT). */
    private void refresh() {
        panel.setLamps(altair.lamps());
        String out;
        synchronized (pendingOutput) {
            out = pendingOutput.toString();
            pendingOutput.setLength(0);
        }
        if (!out.isEmpty()) {
            if (!terminalFrame.isVisible()) {
                terminalFrame.setVisible(true);
            }
            terminal.write(out);
        }
        long now = System.nanoTime();
        if (now - statesAt > 500_000_000L) {
            synchronized (this) {
                mhz = statesRun / ((now - statesAt) / 1e9) / 1e6;
                statesRun = 0;
            }
            statesAt = now;
        }
        StringBuilder sb = new StringBuilder();
        if (!power) {
            sb.append("Power off");
        } else if (altair.isRunning() && altair.getDebugger().isPaused()) {
            sb.append("stopped in the debugger (F5 there runs on)");
        } else if (altair.isRunning()) {
            sb.append(altair.getCpu().isHalted() ? "HALT" : "RUN").append(String.format(" - %.2f MHz", mhz));
        } else {
            sb.append(String.format("STOP - address %04XH, data %02XH", altair.getCpu().getPC(),
                    altair.peek(altair.getCpu().getPC())));
        }
        sb.append(String.format(" - switches %04XH", panel.getSwitches()));
        if (!programName.isEmpty()) {
            sb.append(" - ").append(programName);
        }
        status.setText(sb.toString());
    }

    private void close() {
        closed = true;
        if (debuggerWindow != null) {
            debuggerWindow.dispose();
        }
        timer.stop();
        altair.stop();
        terminalFrame.dispose();
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            AltairViewer v = new AltairViewer();
            if (args.length > 0) {
                v.loadFile(new File(args[0]), true);
            }
        });
    }
}
