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
package org.jemu.micro.vectrex.ui;

import java.awt.BorderLayout;
import java.awt.KeyboardFocusManager;
import java.awt.Toolkit;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.prefs.Preferences;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JCheckBoxMenuItem;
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

import org.jemu.micro.asm.AsmResult;
import org.jemu.micro.debug.CpuDebugger;
import org.jemu.micro.debug.SymbolTable;
import org.jemu.micro.debug.ui.CpuDebuggerWindow;
import org.jemu.micro.m6809.tools.M6809Asm;
import org.jemu.micro.m6809.tools.M6809View;
import org.jemu.micro.vectrex.AY38912;
import org.jemu.micro.vectrex.Vectrex;

/**
 * Window of the Vectrex: the vector screen, the controller on the keyboard,
 * cartridges and programs in 6809 assembler.
 */
public class VectrexViewer {

    private static final String PREF_DIR = "vectrexDirectory";
    private static final String PREF_FULL = "vectrexFullSpeed";
    private static final String PREF_SOUND = "vectrexSound";
    private static final String PREF_ROM = "vectrexRom";
    private static final String EXAMPLE = "star.asm";
    private static final SymbolTable ROM_SYMBOLS = M6809Asm.machineSymbols("vectrex");

    private final Preferences prefs = Preferences.userNodeForPackage(VectrexViewer.class);
    private final JFrame frame = new JFrame("JEmu - Vectrex");
    private final VectrexScreen screen = new VectrexScreen();
    private final JLabel status = new JLabel(" ");
    private final Vectrex vectrex;
    private final Timer timer;
    private final Thread worker;
    private volatile boolean closed;
    private volatile boolean paused;
    private volatile boolean fullSpeed;
    private volatile boolean soundOn;
    private SourceDataLine audio;
    private final short[] samples = new short[8192];
    private final byte[] audioBytes = new byte[2 * 8192];
    private final SymbolTable programSymbols = SymbolTable.over(ROM_SYMBOLS);
    private File lastSource;
    private String cartridgeName = "";
    private long cyclesRun;
    private long cyclesAt = System.nanoTime();
    private double mhz;
    private int keys;
    private final KeyboardFocusManager focus = KeyboardFocusManager.getCurrentKeyboardFocusManager();
    private final java.awt.KeyEventDispatcher dispatcher = this::key;

    public VectrexViewer(byte[] systemRom) throws IOException {
        vectrex = new Vectrex(new ByteArrayInputStream(systemRom));
        fullSpeed = prefs.getBoolean(PREF_FULL, false);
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
        });
        focus.addKeyEventDispatcher(dispatcher);

        timer = new Timer(16, e -> refresh());
        timer.start();
        worker = new Thread(this::work, "Vectrex");
        worker.setDaemon(true);
        worker.start();

        frame.pack();
        frame.setLocationByPlatform(true);
        frame.setVisible(true);
        screen.requestFocusInWindow();
    }

    // ------------------------------------------------------------------
    // menus
    // ------------------------------------------------------------------

    private JMenuBar createMenu() {
        int menuKey = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        JMenuBar bar = new JMenuBar();

        JMenu file = new JMenu("File");
        JMenuItem open = new JMenuItem("Insert cartridge or program (.bin, .vec, .asm)...");
        open.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, menuKey));
        open.addActionListener(e -> chooseCartridge());
        file.add(open);
        JMenuItem again = new JMenuItem("Assemble again and run");
        again.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_R, menuKey));
        again.addActionListener(e -> {
            if (lastSource == null) {
                chooseCartridge();
            } else {
                loadFile(lastSource);
            }
        });
        file.add(again);
        JMenuItem remove = new JMenuItem("Remove the cartridge (Mine Storm)");
        remove.addActionListener(e -> {
            lastSource = null;
            insert(null, "", false);
        });
        file.add(remove);
        file.addSeparator();
        JMenu examples = new JMenu("Examples");
        JMenuItem star = new JMenuItem("JEMU STAR - a star in 6809 assembler");
        star.addActionListener(e -> runExample());
        examples.add(star);
        examples.addSeparator();
        JMenuItem save = new JMenuItem("Save the source of JEMU STAR (" + EXAMPLE + ")...");
        save.addActionListener(e -> saveSource());
        examples.add(save);
        file.add(examples);
        file.addSeparator();
        JMenuItem close = new JMenuItem("Close");
        close.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_W, menuKey));
        close.addActionListener(e -> frame.dispose());
        file.add(close);
        bar.add(file);

        JMenu machine = new JMenu("Machine");
        JMenuItem reset = new JMenuItem("Reset");
        reset.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F12, 0));
        reset.addActionListener(e -> {
            synchronized (vectrex) {
                vectrex.reset();
            }
        });
        machine.add(reset);
        JMenuItem power = new JMenuItem("Switch off and on (with the start screen)");
        power.addActionListener(e -> {
            synchronized (vectrex) {
                vectrex.powerOn();
            }
        });
        machine.add(power);
        JMenuItem pause = new JMenuItem("Pause / go on");
        pause.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0));
        pause.addActionListener(e -> paused = !paused);
        machine.add(pause);
        machine.addSeparator();
        ButtonGroup speed = new ButtonGroup();
        JRadioButtonMenuItem real = new JRadioButtonMenuItem("Real speed (1.5 MHz)", !fullSpeed);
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
        bar.add(machine);

        JMenu debug = new JMenu("Debug");
        JMenuItem debuggerItem = new JMenuItem("Debugger (code, registers, memory)");
        debuggerItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_D, menuKey));
        debuggerItem.addActionListener(e -> showDebugger());
        debug.add(debuggerItem);
        JMenuItem stop = new JMenuItem("Pause here and show the debugger");
        stop.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_B, menuKey));
        stop.addActionListener(e -> {
            synchronized (vectrex) {
                vectrex.getDebugger().pause();
            }
            showDebugger();
        });
        debug.add(stop);
        bar.add(debug);

        JMenu help = new JMenu("Help");
        JMenuItem controls = new JMenuItem("Controller");
        controls.addActionListener(e -> showHelp());
        help.add(controls);
        JMenuItem about = new JMenuItem("About the system ROM");
        about.addActionListener(e -> JOptionPane.showMessageDialog(frame, """
                The Vectrex's system ROM (with the game Mine Storm) is not part of JEmu.
                Smith Engineering allowed copies of the Vectrex software for
                non-commercial use only; JEmu asks for the file once and remembers it.""",
                "Vectrex system ROM", JOptionPane.INFORMATION_MESSAGE));
        help.add(about);
        bar.add(help);
        return bar;
    }

    private void showHelp() {
        JTextArea text = new JTextArea("""
                The controller on the keyboard:

                  arrow keys   joystick
                  A or 1       button 1
                  S or 2       button 2
                  D or 3       button 3
                  F or 4       button 4   (also the space bar)

                Mine Storm (no cartridge): button 4 starts the game.

                Programs in 6809 assembler (.asm) start at ORG 0 with a cartridge
                header; the routines of the system ROM (Wait_Recal, Moveto_d,
                Draw_VLc, Print_Str_d, ...) are known by name. See the example
                JEMU STAR (File > Examples), Cmd/Ctrl+R assembles again.""");
        text.setEditable(false);
        text.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 13));
        JOptionPane.showMessageDialog(frame, text, "Vectrex controller", JOptionPane.INFORMATION_MESSAGE);
    }

    private void setFullSpeed(boolean full) {
        fullSpeed = full;
        prefs.putBoolean(PREF_FULL, full);
        vectrex.getPsg().clearSamples();
    }

    // ------------------------------------------------------------------
    // controller
    // ------------------------------------------------------------------

    private static final int K_LEFT = 0x100;
    private static final int K_RIGHT = 0x200;
    private static final int K_UP = 0x400;
    private static final int K_DOWN = 0x800;

    /** Keys go to the controller while the Vectrex window is active. */
    private boolean key(KeyEvent e) {
        if (!frame.isActive() || e.isMetaDown() || e.isControlDown()
                || (e.getID() != KeyEvent.KEY_PRESSED && e.getID() != KeyEvent.KEY_RELEASED)) {
            return false;
        }
        int bit = switch (e.getKeyCode()) {
            case KeyEvent.VK_LEFT -> K_LEFT;
            case KeyEvent.VK_RIGHT -> K_RIGHT;
            case KeyEvent.VK_UP -> K_UP;
            case KeyEvent.VK_DOWN -> K_DOWN;
            case KeyEvent.VK_A, KeyEvent.VK_1 -> 0x01;
            case KeyEvent.VK_S, KeyEvent.VK_2 -> 0x02;
            case KeyEvent.VK_D, KeyEvent.VK_3 -> 0x04;
            case KeyEvent.VK_F, KeyEvent.VK_4, KeyEvent.VK_SPACE -> 0x08;
            default -> 0;
        };
        if (bit == 0) {
            return false;
        }
        if (e.getID() == KeyEvent.KEY_PRESSED) {
            keys |= bit;
        } else {
            keys &= ~bit;
        }
        vectrex.setButtons(keys & 0x0F);
        vectrex.setPot(0, (keys & K_LEFT) != 0 ? -128 : (keys & K_RIGHT) != 0 ? 127 : 0);
        vectrex.setPot(1, (keys & K_DOWN) != 0 ? -128 : (keys & K_UP) != 0 ? 127 : 0);
        return true;
    }

    // ------------------------------------------------------------------
    // cartridges and programs
    // ------------------------------------------------------------------

    private void chooseCartridge() {
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setFileFilter(new FileNameExtensionFilter("Vectrex cartridges and programs (*.bin, *.vec, *.gam, *.asm)",
                "bin", "vec", "gam", "asm", "s", "a09"));
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = chooser.getSelectedFile();
        prefs.put(PREF_DIR, f.getParent());
        loadFile(f);
    }

    private void loadFile(File f) {
        String name = f.getName().toLowerCase(Locale.ROOT);
        try {
            if (name.endsWith(".asm") || name.endsWith(".s") || name.endsWith(".a09")) {
                lastSource = f;
                assembleAndRun(Files.readString(f.toPath(), StandardCharsets.ISO_8859_1), f.getName());
            } else {
                lastSource = null;
                programSymbols.clear();
                insert(Files.readAllBytes(f.toPath()), f.getName(), false);
            }
        } catch (IOException | RuntimeException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot load " + f.getName() + ":\n" + ex.getMessage(),
                    "Vectrex", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void assembleAndRun(String source, String name) {
        AsmResult r = M6809Asm.assemble(source, name, ROM_SYMBOLS);
        if (r.isOk() && r.getStart() != 0) {
            JOptionPane.showMessageDialog(frame, "A Vectrex cartridge starts at address 0: use ORG 0\n"
                    + "and begin with the header (see the example JEMU STAR).", "Errors in " + name,
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (!r.isOk()) {
            JTextArea text = new JTextArea(r.describeProblems(), 12, 60);
            text.setEditable(false);
            JOptionPane.showMessageDialog(frame, new JScrollPane(text), "Errors in " + name,
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        byte[] image = Arrays.copyOf(r.getBytes(), Math.min(r.getEnd(), 0x8000));
        programSymbols.clear();
        for (Map.Entry<String, Integer> e : r.getAddressLabels().entrySet()) {
            programSymbols.put(e.getValue(), e.getKey(), null);
        }
        insert(image, name, true);
    }

    /** Inserts a cartridge (null = none) and resets; a program from source skips the start screen. */
    private void insert(byte[] image, String name, boolean quick) {
        synchronized (vectrex) {
            vectrex.setCartridge(image);
            if (quick) {
                vectrex.poke(0xCBFE, 0x73);           // the ROM's "warm" mark: no start screen
                vectrex.poke(0xCBFF, 0x21);
                vectrex.reset();
            } else {
                vectrex.powerOn();
            }
        }
        cartridgeName = name;
        paused = false;
        screen.requestFocusInWindow();
    }

    private void runExample() {
        try (InputStream in = VectrexViewer.class.getResourceAsStream("/vectrex-examples/" + EXAMPLE)) {
            if (in == null) {
                throw new IOException(EXAMPLE + " is missing");
            }
            lastSource = null;
            assembleAndRun(new String(in.readAllBytes(), StandardCharsets.ISO_8859_1), EXAMPLE);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, ex.getMessage(), "Examples", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void saveSource() {
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), EXAMPLE));
        if (chooser.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = chooser.getSelectedFile();
        try (InputStream in = VectrexViewer.class.getResourceAsStream("/vectrex-examples/" + EXAMPLE)) {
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

    private CpuDebuggerWindow debuggerWindow;

    private void showDebugger() {
        if (debuggerWindow == null) {
            debuggerWindow = new CpuDebuggerWindow("JEmu - Vectrex Debugger (6809)", new CpuDebuggerWindow.Target() {
                @Override
                public Object lock() {
                    return vectrex;
                }

                @Override
                public CpuDebugger debugger() {
                    return vectrex.getDebugger();
                }

                @Override
                public int peek(int address) {
                    return vectrex.peek(address);
                }

                @Override
                public void poke(int address, int value) {
                    vectrex.poke(address, value);
                }

                @Override
                public void step() {
                    vectrex.debugStep();
                }

                @Override
                public long cycles() {
                    return vectrex.getCycles();
                }

                @Override
                public String state() {
                    return vectrex.debugState();
                }
            }, new M6809View(vectrex.getCpu()), programSymbols);
        }
        debuggerWindow.setVisible(true);
        debuggerWindow.toFront();
    }

    // ------------------------------------------------------------------
    // running
    // ------------------------------------------------------------------

    /** Java Sound: 16-bit mono, about 0.2 s of buffer. Without a sound device JEmu stays silent. */
    private void openAudio() {
        try {
            AudioFormat format = new AudioFormat(AY38912.SAMPLE_RATE, 16, 1, true, false);
            SourceDataLine line = AudioSystem.getSourceDataLine(format);
            line.open(format, AY38912.SAMPLE_RATE * 2 / 5);
            line.start();
            audio = line;
        } catch (Exception | LinkageError ex) {
            audio = null;
        }
    }

    /** Passes the samples of the last slice to the sound card, without ever blocking. */
    private void playAudio() {
        int n = vectrex.getPsg().readSamples(samples, samples.length);
        SourceDataLine line = audio;
        if (line == null || !soundOn || fullSpeed || n == 0) {
            return;
        }
        for (int i = 0; i < n; i++) {
            audioBytes[2 * i] = (byte) samples[i];
            audioBytes[2 * i + 1] = (byte) (samples[i] >> 8);
        }
        int bytes = Math.min(2 * n, line.available() & ~1);
        if (bytes > 0) {
            line.write(audioBytes, 0, bytes);
        }
    }

    /** The emulation thread: 1.5 MHz in slices of 10 ms (or as fast as possible). */
    private void work() {
        openAudio();
        final long slice = Vectrex.CLOCK / 100;
        long next = System.nanoTime();
        while (!closed) {
            if (paused || vectrex.getDebugger().isPaused()) {
                sleep(10);
                next = System.nanoTime();
                continue;
            }
            long done = vectrex.run(fullSpeed ? slice * 10 : slice);
            synchronized (this) {
                cyclesRun += done;
            }
            playAudio();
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
        SourceDataLine line = audio;
        if (line != null) {
            line.close();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(Math.max(1, millis));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    /** Screen and status line (EDT). */
    private void refresh() {
        long now = vectrex.getCycles();
        screen.show(vectrex.recentSegments(VectrexScreen.PERSISTENCE), now);
        boolean held = vectrex.getDebugger().isPaused();
        screen.setMessage(held ? "stopped in the debugger" : paused ? "paused - F5 goes on" : null);
        long t = System.nanoTime();
        if (t - cyclesAt > 500_000_000L) {
            synchronized (this) {
                mhz = cyclesRun / ((t - cyclesAt) / 1e9) / 1e6;
                cyclesRun = 0;
            }
            cyclesAt = t;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(cartridgeName.isEmpty() ? "No cartridge: Mine Storm" : cartridgeName);
        if (held) {
            sb.append(" - stopped in the debugger (F5 there runs on)");
        } else if (paused) {
            sb.append(" - paused");
        } else {
            sb.append(String.format(" - %.2f MHz", mhz));
        }
        status.setText(sb.toString());
    }

    private void close() {
        closed = true;
        focus.removeKeyEventDispatcher(dispatcher);
        if (debuggerWindow != null) {
            debuggerWindow.dispose();
        }
        timer.stop();
    }

    // ------------------------------------------------------------------
    // the system ROM
    // ------------------------------------------------------------------

    /**
     * The system ROM: from the class path (a private build), from the file
     * chosen before, or asks for it once. Null if the user cancels.
     */
    public static byte[] systemRom() {
        try (InputStream in = VectrexViewer.class.getResourceAsStream("/vectrex/system.rom")) {
            if (in != null) {
                byte[] r = in.readAllBytes();
                if (r.length == 0x2000) {
                    return r;
                }
            }
        } catch (IOException ex) {
            // ask
        }
        Preferences p = Preferences.userNodeForPackage(VectrexViewer.class);
        String saved = p.get(PREF_ROM, null);
        if (saved != null) {
            try {
                byte[] r = Files.readAllBytes(Path.of(saved));
                if (r.length == 0x2000) {
                    return r;
                }
            } catch (IOException ex) {
                // ask again
            }
        }
        JOptionPane.showMessageDialog(null,
                "The Vectrex system ROM (8 KB, with Mine Storm) is not part of JEmu.\n"
                + "Smith Engineering allowed copies of it for non-commercial use; it is\n"
                + "e.g. the file rom.dat of the vecx emulator, or exec_rom.bin in MAME's vectrex.zip.\n\n"
                + "Please choose the file - JEmu remembers it.",
                "Vectrex", JOptionPane.INFORMATION_MESSAGE);
        JFileChooser chooser = new JFileChooser(System.getProperty("user.home"));
        chooser.setFileFilter(new FileNameExtensionFilter("ROM images (*.bin, *.rom, *.dat)", "bin", "rom", "dat"));
        while (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            File f = chooser.getSelectedFile();
            try {
                byte[] r = Files.readAllBytes(f.toPath());
                if (r.length == 0x2000) {
                    p.put(PREF_ROM, f.getAbsolutePath());
                    return r;
                }
                JOptionPane.showMessageDialog(null, f.getName() + " has " + r.length
                        + " bytes; the Vectrex system ROM has 8192.", "Vectrex", JOptionPane.ERROR_MESSAGE);
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(null, "Cannot read " + f.getName() + ":\n" + ex.getMessage(),
                        "Vectrex", JOptionPane.ERROR_MESSAGE);
            }
        }
        return null;
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            byte[] rom = systemRom();
            if (rom == null) {
                return;
            }
            try {
                VectrexViewer v = new VectrexViewer(rom);
                if (args.length > 0) {
                    v.loadFile(new File(args[0]));
                }
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(null, ex.getMessage(), "Vectrex", JOptionPane.ERROR_MESSAGE);
            }
        });
    }
}
