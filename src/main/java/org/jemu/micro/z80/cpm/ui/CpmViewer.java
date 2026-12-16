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

import java.awt.BorderLayout;
import java.awt.Toolkit;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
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
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.filechooser.FileNameExtensionFilter;

import org.jemu.micro.z80.cpm.CpmRunner;

/**
 * Window of the CP/M machine: a Z80 with 64 KB RAM and a terminal. It runs
 * .COM programs that use the console of the BDOS (no disks yet), for
 * example the instruction exercisers ZEXDOC and ZEXALL.
 * <pre>
 *   java org.jemu.JEmu cpm [program.com]
 * </pre>
 */
public class CpmViewer {

    /** T-states per 10 ms at 4 MHz. */
    private static final long SLICE_4MHZ = 40_000;
    /** T-states per slice at full speed (keeps the GUI responsive). */
    private static final long SLICE_FULL = 20_000_000;

    private static final String PREF_DIR = "cpmDirectory";
    private static final String PREF_FULL = "cpmFullSpeed";

    private final Preferences prefs = Preferences.userNodeForPackage(CpmViewer.class);
    private final JFrame frame = new JFrame("JEmu - CP/M machine (Z80)");
    private final CpmTerminal terminal = new CpmTerminal();
    private final JLabel status = new JLabel(" ");
    private final StringBuilder pendingOutput = new StringBuilder();
    private final Timer screenTimer;
    private final Thread worker;

    private volatile CpmRunner runner;
    private volatile boolean paused;
    private volatile boolean fullSpeed;
    private volatile boolean closed;
    private File program;
    private long startNanos;
    private long lastTStates;
    private long lastNanos;
    private double mhz;

    public CpmViewer() {
        fullSpeed = prefs.getBoolean(PREF_FULL, false);
        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        frame.setJMenuBar(createMenu());
        frame.getContentPane().add(terminal, BorderLayout.CENTER);
        status.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
        frame.getContentPane().add(status, BorderLayout.SOUTH);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                close();
            }
        });
        terminal.addKeyListener(new KeyAdapter() {
            @Override
            public void keyTyped(KeyEvent e) {
                if (e.isMetaDown() || e.isAltDown()) {
                    return;
                }
                char ch = e.getKeyChar();
                if (ch == '\n') {
                    ch = '\r';
                }
                if (ch < 0x80 && runner != null) {
                    runner.type(String.valueOf(ch));
                }
            }
        });

        terminal.write("JEmu CP/M machine - Z80 with 64 KB RAM and console\r\n\r\n"
                + "File > Open program... loads a CP/M .COM program that uses\r\n"
                + "the console only (no disk files yet), for example the Z80\r\n"
                + "instruction exercisers ZEXDOC and ZEXALL\r\n"
                + "(github.com/agn453/ZEXALL).\r\n");
        terminal.setCursorVisible(false);

        screenTimer = new Timer(40, e -> updateScreen());
        screenTimer.start();
        worker = new Thread(this::work, "CP/M machine");
        worker.setDaemon(true);
        worker.start();

        frame.pack();
        frame.setLocationByPlatform(true);
        frame.setVisible(true);
        terminal.requestFocusInWindow();
    }

    private JMenuBar createMenu() {
        int menuKey = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        JMenuBar bar = new JMenuBar();

        JMenu file = new JMenu("File");
        JMenuItem open = new JMenuItem("Open program...");
        open.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, menuKey));
        open.addActionListener(e -> chooseProgram());
        file.add(open);
        JMenuItem restart = new JMenuItem("Restart program");
        restart.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0));
        restart.addActionListener(e -> {
            if (program != null) {
                load(program);
            }
        });
        file.add(restart);
        file.addSeparator();
        JMenuItem closeItem = new JMenuItem("Close");
        closeItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_W, menuKey));
        closeItem.addActionListener(e -> frame.dispose());
        file.add(closeItem);
        bar.add(file);

        JMenu machine = new JMenu("Machine");
        JMenuItem pause = new JMenuItem("Pause / continue");
        pause.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0));
        pause.addActionListener(e -> paused = !paused);
        machine.add(pause);
        machine.addSeparator();
        ButtonGroup speed = new ButtonGroup();
        JRadioButtonMenuItem real = new JRadioButtonMenuItem("4 MHz (like a real machine)", !fullSpeed);
        real.addActionListener(e -> setFullSpeed(false));
        JRadioButtonMenuItem full = new JRadioButtonMenuItem("Full speed", fullSpeed);
        full.addActionListener(e -> setFullSpeed(true));
        speed.add(real);
        speed.add(full);
        machine.add(real);
        machine.add(full);
        bar.add(machine);

        JMenu help = new JMenu("Help");
        JMenuItem about = new JMenuItem("About");
        about.addActionListener(e -> JOptionPane.showMessageDialog(frame,
                "CP/M machine: Z80 (complete instruction set, passes ZEXALL),\n"
                + "64 KB RAM, BDOS console functions 1, 2, 6, 9, 10, 11, 12.\n"
                + "The program is loaded at 0100h; a jump to 0000h ends it.\n\n"
                + "Keys go to the program; F2 restarts, F5 pauses.",
                "About", JOptionPane.INFORMATION_MESSAGE));
        help.add(about);
        bar.add(help);
        return bar;
    }

    private void setFullSpeed(boolean full) {
        fullSpeed = full;
        prefs.putBoolean(PREF_FULL, full);
    }

    private void chooseProgram() {
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setFileFilter(new FileNameExtensionFilter("CP/M programs (*.com)", "com"));
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File file = chooser.getSelectedFile();
        prefs.put(PREF_DIR, file.getParent());
        load(file);
    }

    /** Loads a .COM file and starts it. */
    public void load(File file) {
        byte[] code;
        try {
            code = Files.readAllBytes(file.toPath());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot read " + file + ":\n" + ex.getMessage(),
                    "Open program", JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (code.length > CpmRunner.BDOS - 0x0100 - 0x0200) {
            JOptionPane.showMessageDialog(frame, file.getName() + " is too large for the TPA.",
                    "Open program", JOptionPane.ERROR_MESSAGE);
            return;
        }
        program = file;
        synchronized (pendingOutput) {
            pendingOutput.setLength(0);
        }
        CpmRunner newRunner = new CpmRunner(code, console);
        newRunner.setBlockingInput(true);
        terminal.clear();
        terminal.setCursorVisible(true);
        frame.setTitle("JEmu - CP/M machine (Z80) - " + file.getName());
        startNanos = System.nanoTime();
        lastNanos = startNanos;
        lastTStates = 0;
        mhz = 0;
        paused = false;
        runner = newRunner;
        terminal.requestFocusInWindow();
    }

    /** Console output of the program (worker thread). */
    private void output(CharSequence text) {
        synchronized (pendingOutput) {
            pendingOutput.append(text);
        }
    }

    /** What the program writes to the console. */
    private final Appendable console = new Appendable() {
        @Override
        public Appendable append(CharSequence csq) {
            output(csq);
            return this;
        }

        @Override
        public Appendable append(CharSequence csq, int start, int end) {
            output(csq.subSequence(start, end));
            return this;
        }

        @Override
        public Appendable append(char c) {
            output(String.valueOf(c));
            return this;
        }
    };

    /** The emulation thread: runs the CPU in slices of 10 ms. */
    private void work() {
        long next = System.nanoTime();
        while (!closed) {
            CpmRunner r = runner;
            if (r == null || paused || r.isFinished()) {
                sleep(20);
                next = System.nanoTime();
                continue;
            }
            try {
                long slice = fullSpeed ? SLICE_FULL : SLICE_4MHZ;
                boolean done = r.run(r.getCpu().getTStates() + slice);
                if (done) {
                    long t = r.getCpu().getTStates();
                    double seconds = (System.nanoTime() - startNanos) / 1e9;
                    output(String.format("%n[program ended after %,d T-states, %.1f s]%n", t, seconds)
                            .replace("\n", "\r\n"));
                    continue;
                }
                if (r.isWaitingForInput()) {
                    sleep(10);
                    next = System.nanoTime();
                    continue;
                }
            } catch (IOException | RuntimeException ex) {
                output("\r\n[error: " + ex + "]\r\n");
                paused = true;
                continue;
            }
            if (!fullSpeed) {
                next += 10_000_000L;
                long wait = next - System.nanoTime();
                if (wait > 0) {
                    sleep(wait / 1_000_000L);
                } else if (wait < -100_000_000L) {
                    next = System.nanoTime(); // do not catch up after a pause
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

    /** Copies new output to the terminal and updates the status line (EDT). */
    private void updateScreen() {
        String text;
        synchronized (pendingOutput) {
            text = pendingOutput.toString();
            pendingOutput.setLength(0);
        }
        if (!text.isEmpty()) {
            terminal.write(text);
        }
        CpmRunner r = runner;
        if (r == null) {
            status.setText("No program loaded");
            return;
        }
        long now = System.nanoTime();
        long t = r.getCpu().getTStates();
        if (now - lastNanos >= 500_000_000L) {
            mhz = (t - lastTStates) / ((now - lastNanos) / 1e3);
            lastTStates = t;
            lastNanos = now;
        }
        String state;
        if (r.isFinished()) {
            state = "ended";
        } else if (paused) {
            state = "paused (F5)";
        } else if (r.isWaitingForInput()) {
            state = "waiting for input";
        } else {
            state = String.format("running, %.1f MHz", mhz);
        }
        terminal.setCursorVisible(!r.isFinished());
        status.setText(String.format("%s - %s - %,d T-states", program.getName(), state, t));
    }

    private void close() {
        closed = true;
        screenTimer.stop();
        worker.interrupt();
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            CpmViewer viewer = new CpmViewer();
            if (args.length > 0) {
                viewer.load(new File(args[0]));
            }
        });
    }
}
