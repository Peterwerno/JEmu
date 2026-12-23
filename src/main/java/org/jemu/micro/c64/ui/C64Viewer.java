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
import org.jemu.micro.c64.Cartridge;
import org.jemu.micro.c64.D64;
import org.jemu.micro.c64.T64;
import org.jemu.micro.c64.SID6581;
import org.jemu.micro.mos6502.M6502Debugger;
import org.jemu.micro.mos6502.M6502Symbols;
import org.jemu.micro.mos6502.MOS6502;
import org.jemu.micro.mos6502.tools.M6502Asm;
import org.jemu.micro.mos6502.ui.AsmDialogs;
import org.jemu.micro.mos6502.ui.M6502DebuggerWindow;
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
    private static final String PREF_REAL_DRIVE = "c64RealDrive";
    private static final String PREF_DRIVE_WARP = "c64DriveWarp";
    private static final String PREF_ROM1541 = "c64Rom1541";
    /** Names the 1541 ROM (16 KB, $C000-$FFFF) goes by. */
    static final String[] ROM_1541 = {"1541.rom", "dos1541-325302-01+901229-05.bin", "dos1541.bin",
        "1541-II.251968-03.bin", "dos1541ii-251968-03.bin"};
    private static final String PREF_DIR = "c64Directory";
    private static final String PREF_FULL = "c64FullSpeed";
    private static final String PREF_JOY = "c64Joystick";
    private static final String PREF_JOY_KEYS = "c64JoystickKeys";
    private static final String PREF_SOUND = "c64Sound";
    private static final String PREF_SID = "c64SidModel";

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
    /** The ROM of the 1541 drive, or null (then LOAD and SAVE are served at once). */
    private byte[] rom1541;
    private volatile boolean realDrive;
    private volatile boolean driveWarp;

    private volatile C64 c64;
    private volatile boolean paused;
    private volatile boolean fullSpeed;
    private volatile boolean closed;
    private volatile int joystickPort;
    /** 0: numeric keypad, 1: the letter block Q W E / A S D / Y X C. */
    private volatile int joystickKeys;
    /** Cmd/Ctrl+J: the joystick keys type again while switched off. */
    private volatile boolean joystickActive = true;
    private final java.util.Set<Integer> joystickDown = new java.util.HashSet<>();
    private long shownFrame = -1;
    private volatile String programName = "";
    /** The disk in drive 8 and the file it came from (null: new, not saved yet). */
    private D64 disk;
    private File diskFile;
    /** The cartridge in the expansion port, or null; it stays in through resets and power cycles. */
    private Cartridge cartridge;
    private volatile boolean soundOn;
    private volatile SID6581.Model sidModel = SID6581.Model.MOS6581;
    private SourceDataLine audio;
    private final short[] samples = new short[8192];
    private final byte[] audioBytes = new byte[2 * 8192];

    public C64Viewer(byte[][] roms) {
        this.roms = roms;
        rom1541 = find1541Rom();
        realDrive = prefs.getBoolean(PREF_REAL_DRIVE, true);
        driveWarp = prefs.getBoolean(PREF_DRIVE_WARP, true);
        c64 = newC64();
        fullSpeed = prefs.getBoolean(PREF_FULL, false);
        joystickPort = prefs.getInt(PREF_JOY, 0);
        joystickKeys = prefs.getInt(PREF_JOY_KEYS, 0);
        soundOn = prefs.getBoolean(PREF_SOUND, true);
        try {
            sidModel = SID6581.Model.valueOf(prefs.get(PREF_SID, "MOS6581"));
        } catch (IllegalArgumentException ex) {
            sidModel = SID6581.Model.MOS6581;
        }
        c64.getSid().setModel(sidModel);

        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.setJMenuBar(createMenu());
        frame.getContentPane().add(screen, BorderLayout.CENTER);
        status.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
        frame.getContentPane().add(status, BorderLayout.SOUTH);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                requestClose();
            }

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
        JMenuItem load = new JMenuItem("Open and run (.prg, .t64, .d64, .crt cartridge or .asm)...");
        load.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, menuKey));
        load.addActionListener(e -> chooseProgram());
        file.add(load);
        JMenuItem again = new JMenuItem("Assemble again and run" + (sourceFile == null ? ""
                : " (" + sourceFile.getName() + ")"));
        again.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_R, menuKey));
        again.addActionListener(e -> assembleAgain());
        file.add(again);
        JMenuItem savePrg = new JMenuItem("Save assembled program (.prg, or .crt for a cartridge)...");
        savePrg.addActionListener(e -> saveAssembled());
        file.add(savePrg);
        file.addSeparator();
        JMenuItem insert = new JMenuItem("Insert disk (.d64) into drive 8...");
        insert.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_I, menuKey));
        insert.addActionListener(e -> chooseDisk());
        file.add(insert);
        JMenuItem blank = new JMenuItem("Insert new empty disk...");
        blank.addActionListener(e -> newDisk());
        file.add(blank);
        JMenuItem save = new JMenuItem("Save disk image as...");
        save.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_S, menuKey));
        save.addActionListener(e -> saveDisk());
        file.add(save);
        JMenuItem pull = new JMenuItem("Remove cartridge");
        pull.setEnabled(cartridge != null);
        pull.addActionListener(e -> {
            cartridge = null;
            frame.setJMenuBar(createMenu());
            frame.validate();
            powerCycle();
        });
        JMenuItem eject = new JMenuItem("Eject disk");
        eject.addActionListener(e -> {
            if (keepDiskChanges()) {
                setDisk(null, null);
            }
        });
        file.add(eject);
        file.add(pull);
        file.addSeparator();
        JMenuItem close = new JMenuItem("Close");
        close.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_W, menuKey));
        close.addActionListener(e -> requestClose());
        file.add(close);
        bar.add(file);

        JMenu edit = new JMenu("Edit");
        JMenuItem paste = new JMenuItem("Paste (type the text)");
        paste.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_V, menuKey));
        paste.addActionListener(e -> paste());
        edit.add(paste);
        bar.add(edit);

        JMenu examples = new JMenu("Examples");
        for (String[] ex : EXAMPLES) {
            JMenuItem item = new JMenuItem(ex[1]);
            item.addActionListener(e -> runExample(ex[0], ex[1]));
            examples.add(item);
        }
        examples.addSeparator();
        for (String[] ex : ASM_EXAMPLES) {
            JMenuItem run = new JMenuItem(ex[3]);
            run.addActionListener(e -> runAsmExample(ex));
            examples.add(run);
            JMenuItem source = new JMenuItem("Save its source (" + ex[1] + ") to change it...");
            source.addActionListener(e -> {
                File f = AsmDialogs.saveResource(frame, ex[0], ex[1],
                        new File(prefs.get(PREF_DIR, System.getProperty("user.home"))));
                if (f != null) {
                    prefs.put(PREF_DIR, f.getAbsoluteFile().getParent());
                    sourceFile = f;
                    frame.setJMenuBar(createMenu());
                    frame.validate();
                    JOptionPane.showMessageDialog(frame, "Saved " + f.getName() + ".\nChange it in any editor, then "
                            + "File > Assemble again and run (Cmd/Ctrl+R).", "Assembler",
                            JOptionPane.INFORMATION_MESSAGE);
                }
            });
            examples.add(source);
        }
        examples.addSeparator();
        JMenuItem demoDisk = new JMenuItem("Insert the demo disk (LOAD\"$\",8 shows it)");
        demoDisk.addActionListener(e -> {
            D64 d = demoDisk();
            if (d != null && keepDiskChanges()) {
                setDisk(d, null);
            }
        });
        examples.add(demoDisk);
        bar.add(examples);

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
        JMenu chip = new JMenu("SID chip");
        javax.swing.ButtonGroup chips = new javax.swing.ButtonGroup();
        String[][] models = {{"MOS6581", "6581 - the original C64 (filter curve, loud digis)"},
            {"MOS8580", "8580 - the C64C (linear filter, louder combined waveforms)"}};
        for (String[] mdl : models) {
            javax.swing.JRadioButtonMenuItem item = new javax.swing.JRadioButtonMenuItem(mdl[1],
                    sidModel.name().equals(mdl[0]));
            item.addActionListener(e -> {
                sidModel = SID6581.Model.valueOf(mdl[0]);
                prefs.put(PREF_SID, mdl[0]);
                C64 m = c64;
                synchronized (m) {
                    m.getSid().setModel(sidModel);
                }
            });
            chips.add(item);
            chip.add(item);
        }
        machine.add(chip);
        machine.addSeparator();
        JCheckBoxMenuItem drive = new JCheckBoxMenuItem("Real 1541 drive (Commodore DOS, fast loaders)",
                realDrive && rom1541 != null);
        drive.addActionListener(e -> {
            setRealDrive(drive.isSelected());
            drive.setSelected(realDrive && rom1541 != null);
        });
        machine.add(drive);
        JCheckBoxMenuItem warp = new JCheckBoxMenuItem("Full speed while the drive motor runs", driveWarp);
        warp.addActionListener(e -> {
            driveWarp = warp.isSelected();
            prefs.putBoolean(PREF_DRIVE_WARP, driveWarp);
        });
        machine.add(warp);
        machine.addSeparator();
        JMenu joystick = new JMenu("Joystick");
        ButtonGroup joy = new ButtonGroup();
        String[] joyNames = {"None", "In port 1", "In port 2 (most games)"};
        for (int i = 0; i < 3; i++) {
            int port = i;
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(joyNames[i], joystickPort == i);
            item.addActionListener(e -> {
                joystickPort = port;
                prefs.putInt(PREF_JOY, port);
                releaseJoystick();
            });
            joy.add(item);
            joystick.add(item);
        }
        joystick.addSeparator();
        ButtonGroup joyKeys = new ButtonGroup();
        String[] keyNames = {"Numeric keypad: 8 4 6 2 (7 9 1 3), fire 0 or 5",
            "Letters: Q W E / A S D / Y X C, fire S or Space"};
        for (int i = 0; i < 2; i++) {
            int set = i;
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(keyNames[i], joystickKeys == i);
            item.addActionListener(e -> {
                joystickKeys = set;
                prefs.putInt(PREF_JOY_KEYS, set);
                releaseJoystick();
            });
            joyKeys.add(item);
            joystick.add(item);
        }
        JMenuItem swap = new JMenuItem("Swap port 1 and 2");
        swap.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_J, menuKey | KeyEvent.SHIFT_DOWN_MASK));
        swap.addActionListener(e -> {
            joystickPort = joystickPort == 2 ? 1 : 2;
            prefs.putInt(PREF_JOY, joystickPort);
            releaseJoystick();
            frame.setJMenuBar(createMenu());        // show the new choice
            frame.validate();
        });
        joystick.add(swap);
        joystick.addSeparator();
        JCheckBoxMenuItem active = new JCheckBoxMenuItem("Joystick keys active (off: they type)", joystickActive);
        active.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_J, menuKey));
        active.addActionListener(e -> {
            joystickActive = active.isSelected();
            releaseJoystick();
        });
        joystick.add(active);
        machine.add(joystick);
        bar.add(machine);

        JMenu debug = new JMenu("Debug");
        JMenuItem debugger = new JMenuItem("Debugger (code, registers, memory, chips)");
        debugger.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_D, menuKey));
        debugger.addActionListener(e -> showDebugger());
        debug.add(debugger);
        JMenuItem stop = new JMenuItem("Pause here and show the debugger");
        stop.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_B, menuKey));
        stop.addActionListener(e -> {
            C64 m = c64;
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
                "Type as on your PC keyboard: letters, digits and symbols such as\n"
                + "\" $ ( ) + - * / = < > : ; ? , @ give the same character on the C64.\n\n"
                + "  Enter = RETURN, Backspace = DEL, Shift+Backspace = INST\n"
                + "  Home = CLR/HOME, cursor keys = CRSR\n"
                + "  Esc = RUN/STOP, Page Up = RESTORE\n"
                + "  F1-F8 = f1-f8 (F2 = Shift+f1 ...)\n"
                + "  Tab = CTRL, Alt/Option = the Commodore key\n"
                + "  Shift+letter = the graphics character on the front of the key\n\n"
                + "Joystick (Machine > Joystick): in port 1 or 2, on the numeric keypad\n"
                + "(8 4 6 2, 7 9 1 3 diagonal, 0 or 5 = fire) or on the letters\n"
                + "Q W E / A S D / Y X C (S or Space = fire). Cmd/Ctrl+J switches the\n"
                + "joystick keys off and on, e.g. to type a name; Cmd/Ctrl+Shift+J swaps\n"
                + "port 1 and 2 (most games use port 2, some - e.g. River Raid - port 1).\n\n"
                + "Edit > Paste types the text on the clipboard - handy for BASIC listings.\n\n"
                + "Disks (.d64) in drive 8: LOAD\"$\",8 and LIST show the directory,\n"
                + "LOAD\"NAME\",8 (or \"*\" for the first file) and RUN start a program,\n"
                + "SAVE\"NAME\",8 writes to the disk - File > Save disk image keeps it.\n"
                + "Machine > Real 1541 drive: Commodore DOS on the drive's own 6502, as slow\n"
                + "as it was - but fast loaders and copy protections work; while the drive\n"
                + "motor runs, JEmu goes at full speed (can be switched off). Without it,\n"
                + "LOAD and SAVE are served at once (needs no 1541 ROM).\n"
                + "Cartridges (.crt) start by themselves and stay in through resets until\n"
                + "File > Remove cartridge. Tape archives (.t64): the first program runs.\n"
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

    // ------------------------------------------------------------------
    // debugger
    // ------------------------------------------------------------------

    private static final M6502Symbols C64_SYMBOLS = M6502Symbols.resource("/mos6502/c64.sym");
    private M6502DebuggerWindow debuggerWindow;
    /** Labels of the assembled program over the KERNAL names. */
    private final M6502Symbols programSymbols = M6502Symbols.over(C64_SYMBOLS);

    private void showDebugger() {
        if (debuggerWindow == null) {
            C64 m = c64;
            debuggerWindow = new M6502DebuggerWindow("JEmu - C64 Debugger (6510)", new M6502DebuggerWindow.Target() {
                @Override
                public Object lock() {
                    return m;
                }

                @Override
                public MOS6502 cpu() {
                    return m.getCpu();
                }

                @Override
                public M6502Debugger debugger() {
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
                    m.stepInstruction();
                }

                @Override
                public long cycles() {
                    return m.getCycles();
                }

                @Override
                public String state() {
                    return m.getDebugState();
                }
            }, programSymbols);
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

    /** A new C64 - with a real 1541 if chosen; what the old drive wrote is kept first. */
    private C64 newC64() {
        C64 old = c64;
        if (old != null) {
            synchronized (old) {
                old.flushDisk();
            }
        }
        C64 m = new C64(roms[0], roms[1], roms[2]);
        m.getSid().setModel(sidModel);
        if (realDrive && rom1541 != null) {
            m.setDrive(rom1541);
        }
        if (cartridge != null) {
            m.setCartridge(cartridge);
            m.reset();
        }
        return m;
    }

    /** Switches between the real 1541 and LOAD/SAVE at once, in the running machine. */
    private void setRealDrive(boolean on) {
        if (on && rom1541 == null) {
            choose1541Rom();
            if (rom1541 == null) {
                return;
            }
        }
        realDrive = on;
        prefs.putBoolean(PREF_REAL_DRIVE, on);
        C64 m = c64;
        synchronized (m) {
            m.setDrive(on ? rom1541 : null);
            m.setDisk(disk);
        }
        if (on) {
            JOptionPane.showMessageDialog(frame, "The real 1541 starts with Commodore DOS like the drive at power on.\n"
                    + "If the C64 was talking to the drive just now, a reset (F12) helps.", "Real 1541",
                    JOptionPane.INFORMATION_MESSAGE);
        }
    }

    /** The 1541 ROM from the class path, the C64 ROM folder or a file chosen before. */
    private byte[] find1541Rom() {
        for (String n : ROM_1541) {
            byte[] r = resource(n);
            if (r != null && r.length == 0x4000) {
                return r;
            }
        }
        java.util.List<File> candidates = new java.util.ArrayList<>();
        String dir = prefs.get(PREF_ROMDIR, null);
        if (dir != null) {
            for (String n : ROM_1541) {
                candidates.add(new File(dir, n));
            }
        }
        String file = prefs.get(PREF_ROM1541, null);
        if (file != null) {
            candidates.add(new File(file));
        }
        for (File f : candidates) {
            try {
                byte[] r = Files.readAllBytes(f.toPath());
                if (r.length == 0x4000) {
                    return r;
                }
            } catch (IOException ex) {
                // next
            }
        }
        return null;
    }

    private void choose1541Rom() {
        JOptionPane.showMessageDialog(frame, "The ROM of the 1541 (16 KB, e.g. dos1541-325302-01+901229-05.bin)\n"
                + "is not part of JEmu. Please choose the file - JEmu remembers it.", "1541 ROM",
                JOptionPane.INFORMATION_MESSAGE);
        JFileChooser chooser = chooser("1541 ROM (16 KB)", "bin", "rom");
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = chooser.getSelectedFile();
        try {
            byte[] r = Files.readAllBytes(f.toPath());
            if (r.length != 0x4000) {
                JOptionPane.showMessageDialog(frame, f.getName() + " has " + r.length + " bytes; the 1541 ROM has 16384.",
                        "1541 ROM", JOptionPane.ERROR_MESSAGE);
                return;
            }
            rom1541 = r;
            prefs.put(PREF_ROM1541, f.getAbsolutePath());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot read " + f.getName() + ":\n" + ex.getMessage(), "1541 ROM",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    /** Power off and on; the disk stays in the drive. */
    private void powerCycle() {
        C64 m = newC64();
        m.setDisk(disk);
        c64 = m;
        programName = "";
        shownFrame = -1;
        machineChanged();
    }

    private JFileChooser chooser(String description, String... extensions) {
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setFileFilter(new FileNameExtensionFilter(description, extensions));
        return chooser;
    }

    private void chooseProgram() {
        JFileChooser chooser = chooser("C64 programs, tapes, disks, cartridges and sources "
                + "(*.prg, *.t64, *.d64, *.crt, *.asm)", "prg", "t64", "d64", "crt", "asm", "s", "a65", "src");
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        open(chooser.getSelectedFile());
    }

    /** A .d64 goes into the drive and LOAD"*",8,1 + RUN start it; a .prg is loaded and run. */
    void open(File f) {
        prefs.put(PREF_DIR, f.getAbsoluteFile().getParent());
        try {
            byte[] data = Files.readAllBytes(f.toPath());
            String lower = f.getName().toLowerCase();
            if (lower.endsWith(".crt") || Cartridge.isCrt(data)) {
                insertCartridge(Cartridge.load(data), f.getName());
            } else if (lower.endsWith(".t64")) {
                openTape(T64.load(data), f.getName());
            } else if (lower.endsWith(".d64")) {
                if (!keepDiskChanges()) {
                    return;
                }
                setDisk(new D64(data), f);
                programSymbols.clear();
                bootAnd(m -> m.type("LOAD\"*\",8,1\nRUN\n"), "");
            } else if (AsmDialogs.isSource(f)) {
                sourceFile = f;
                frame.setJMenuBar(createMenu());
                frame.validate();
                assembleAndRun(new String(data, java.nio.charset.StandardCharsets.UTF_8), f.getName());
            } else {
                programSymbols.clear();
                loadAndRun(f.getName(), data);
            }
        } catch (IOException | RuntimeException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot load " + f.getName() + ":\n" + ex.getMessage(),
                    "Open", JOptionPane.ERROR_MESSAGE);
        }
    }

    /** Plugs the cartridge in and switches on: it starts by itself. */
    private void insertCartridge(Cartridge cart, String fileName) {
        cartridge = cart;
        programSymbols.clear();
        frame.setJMenuBar(createMenu());
        frame.validate();
        powerCycle();
        programName = cart.getName().isEmpty() ? fileName : cart.getName();
    }

    /**
     * A .t64 archive: its first program is loaded and run; with more than one
     * program all of them go on a disk in drive 8, for loaders that want more.
     */
    private void openTape(T64 tape, String fileName) {
        java.util.List<T64.Entry> entries = tape.getEntries();
        if (entries.size() > 1) {
            if (!keepDiskChanges()) {
                return;
            }
            setDisk(tape.toDisk(), null);
        }
        programSymbols.clear();
        T64.Entry first = entries.get(0);
        loadAndRun(first.name().isEmpty() ? fileName : first.name(), first.toPrg());
    }

    /** A fresh machine, boot, load, then RUN (BASIC) or SYS (machine code). */
    void loadAndRun(String name, byte[] prg) {
        bootAnd(m -> {
            int start = m.loadPrg(prg);
            m.type(start == 0x0801 ? "RUN\n" : "SYS" + start + "\n");
        }, name);
    }

    // ------------------------------------------------------------------
    // the assembler
    // ------------------------------------------------------------------

    /** Assembler examples: resource, file name, program name, menu text. */
    private static final String[][] ASM_EXAMPLES = {
        {"/c64-examples/rasterbars.asm", "rasterbars.asm", "RASTER BARS",
            "RASTER BARS - assembler: colour bars with the raster interrupt"},
        {"/c64-examples/cartridge.asm", "cartridge.asm", "JEMU CARTRIDGE",
            "JEMU CARTRIDGE - assembler: your own module in the expansion port"},
    };
    /** The source of File > Assemble again. */
    private File sourceFile;
    private M6502Asm.Result assembled;

    /**
     * Assembles (KERNAL names like CHROUT are known), loads the program into a
     * fresh C64 and starts it: RUN with a BASIC line (.basic), else SYS.
     */
    boolean assembleAndRun(String source, String name) {
        M6502Asm.Result r = M6502Asm.assemble(source, name, C64_SYMBOLS);
        if (!r.isOk()) {
            AsmDialogs.showProblems(frame, r, name);
            return false;
        }
        if (r.getEnd() == 0) {
            JOptionPane.showMessageDialog(frame, name + " contains no code.", "Assembler",
                    JOptionPane.WARNING_MESSAGE);
            return false;
        }
        assembled = r;
        byte[] cart = cartridgeImage(r);
        if (cart != null) {
            String title = name.replaceFirst("\\.[^.]*$", "").toUpperCase(java.util.Locale.ROOT);
            insertCartridge(Cartridge.load(Cartridge.toCrt(title, cart)), name);
            r.addTo(programSymbols);
            return true;
        }
        programSymbols.clear();
        r.addTo(programSymbols);
        bootAnd(m -> {
            m.loadPrg(r.toPrg());
            m.type(r.hasBasicStart() ? "RUN\n" : "SYS" + r.getEntry() + "\n");
        }, name);
        if (!r.getWarnings().isEmpty()) {
            JOptionPane.showMessageDialog(frame, r.describeProblems(), name + ": warnings",
                    JOptionPane.WARNING_MESSAGE);
        }
        return true;
    }

    private void assembleAgain() {
        if (sourceFile == null) {
            chooseProgram();
            return;
        }
        try {
            assembleAndRun(Files.readString(sourceFile.toPath()), sourceFile.getName());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot read " + sourceFile.getName() + ":\n" + ex.getMessage(),
                    "Assembler", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void runAsmExample(String[] example) {
        try {
            assembleAndRun(AsmDialogs.resourceText(example[0]), example[2]);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, ex.getMessage(), "Examples", JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * The ROM of a cartridge if the program is one: it starts at 8000 with
     * "CBM80" at 8004 and fits into 8 or 16 KB; otherwise null.
     */
    static byte[] cartridgeImage(M6502Asm.Result r) {
        byte[] code = r.getBytes();
        byte[] cbm80 = {(byte) 0xC3, (byte) 0xC2, (byte) 0xCD, 0x38, 0x30};
        if (r.getStart() != 0x8000 || r.getEnd() > 0xC000 || code.length < 9
                || !java.util.Arrays.equals(java.util.Arrays.copyOfRange(code, 4, 9), cbm80)) {
            return null;
        }
        byte[] rom = new byte[code.length > 0x2000 ? 0x4000 : 0x2000];
        java.util.Arrays.fill(rom, (byte) 0xFF);          // an erased EPROM
        System.arraycopy(code, 0, rom, 0, code.length);
        return rom;
    }

    private void saveAssembled() {
        if (assembled == null) {
            JOptionPane.showMessageDialog(frame, "Assemble a source first (File > Open and run).", "Save .prg",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        byte[] cart = cartridgeImage(assembled);
        String ext = cart != null ? "crt" : "prg";
        JFileChooser chooser = chooser(cart != null ? "C64 cartridges (*.crt)" : "C64 programs (*.prg)", ext);
        String base = sourceFile == null ? (cart != null ? "cartridge" : "program")
                : sourceFile.getName().replaceFirst("\\.[^.]*$", "");
        chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), base + "." + ext));
        if (chooser.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        try {
            File f = chooser.getSelectedFile();
            if (!f.getName().toLowerCase().endsWith("." + ext)) {
                f = new File(f.getParentFile(), f.getName() + "." + ext);
            }
            Files.write(f.toPath(), cart != null
                    ? Cartridge.toCrt(base.toUpperCase(java.util.Locale.ROOT), cart) : assembled.toPrg());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot save:\n" + ex.getMessage(), "Save .prg",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    private void bootAnd(java.util.function.Consumer<C64> then, String name) {
        if (cartridge != null) {
            cartridge = null;                 // a program needs the plain machine
            frame.setJMenuBar(createMenu());
            frame.validate();
        }
        C64 m = newC64();
        m.setDisk(disk);
        synchronized (m) {
            for (int i = 0; i < 150; i++) {
                m.runFrame();               // boot: about 2.5 s
            }
            then.accept(m);
        }
        c64 = m;
        programName = name;
        shownFrame = -1;
        machineChanged();
    }

    // ------------------------------------------------------------------
    // examples: BASIC programs on a disk in the class path
    // ------------------------------------------------------------------

    private static final String DEMO_DISK = "/c64-examples/jemu-demos.d64";

    /** Program on the demo disk, menu text. The listings are next to it as .bas files. */
    private static final String[][] EXAMPLES = {
        {"SPRITES", "SPRITES - eight sprites bouncing around"},
        {"MUSIK", "MUSIK - \"Alle meine Entchen\" on the SID"},
        {"JOYSTICK", "JOYSTICK - move a sprite with the joystick in port 2"},
    };

    private D64 demoDisk() {
        try (InputStream in = C64Viewer.class.getResourceAsStream(DEMO_DISK)) {
            if (in == null) {
                throw new IOException(DEMO_DISK + " not found");
            }
            return new D64(in.readAllBytes());
        } catch (IOException | RuntimeException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot read the demo disk:\n" + ex.getMessage(),
                    "Examples", JOptionPane.ERROR_MESSAGE);
            return null;
        }
    }

    /** The demo disk into drive 8, a fresh C64, LOAD"NAME",8 and RUN. */
    private void runExample(String name, String title) {
        programSymbols.clear();
        D64 d = demoDisk();
        if (d == null || !keepDiskChanges()) {
            return;
        }
        setDisk(d, null);
        if (name.equals("JOYSTICK") && joystickPort == 0) {
            joystickPort = 2;
            prefs.putInt(PREF_JOY, 2);
            frame.setJMenuBar(createMenu());     // show the new choice
            frame.validate();
        }
        bootAnd(m -> m.type("LOAD\"" + name + "\",8\nRUN\n"), title.replaceFirst(" - .*", ""));
    }

    // ------------------------------------------------------------------
    // the disk drive
    // ------------------------------------------------------------------

    private void setDisk(D64 d, File f) {
        disk = d;
        diskFile = f;
        c64.setDisk(d);
    }

    private void chooseDisk() {
        if (!keepDiskChanges()) {
            return;
        }
        JFileChooser chooser = chooser("C64 disk images (*.d64)", "d64");
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = chooser.getSelectedFile();
        prefs.put(PREF_DIR, f.getParent());
        try {
            setDisk(new D64(Files.readAllBytes(f.toPath())), f);
        } catch (IOException | RuntimeException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot read " + f.getName() + ":\n" + ex.getMessage(),
                    "Insert disk", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void newDisk() {
        if (!keepDiskChanges()) {
            return;
        }
        String name = JOptionPane.showInputDialog(frame, "Name of the new disk (up to 16 characters):", "JEMU");
        if (name == null) {
            return;
        }
        name = name.trim().toUpperCase();
        setDisk(D64.blank(name.length() > 16 ? name.substring(0, 16) : name, "01"), null);
    }

    /** Saves the disk image; true if saved. */
    private boolean saveDisk() {
        C64 m = c64;
        synchronized (m) {
            m.flushDisk();
        }
        if (disk == null) {
            JOptionPane.showMessageDialog(frame, "There is no disk in drive 8.", "Save disk",
                    JOptionPane.INFORMATION_MESSAGE);
            return false;
        }
        JFileChooser chooser = chooser("C64 disk images (*.d64)", "d64");
        chooser.setSelectedFile(diskFile != null ? diskFile : new File(chooser.getCurrentDirectory(), "disk.d64"));
        if (chooser.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return false;
        }
        File f = chooser.getSelectedFile();
        if (!f.getName().toLowerCase().endsWith(".d64")) {
            f = new File(f.getParentFile(), f.getName() + ".d64");
        }
        try {
            Files.write(f.toPath(), disk.getImage());
            disk.setModified(false);
            diskFile = f;
            prefs.put(PREF_DIR, f.getParent());
            return true;
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot write " + f.getName() + ":\n" + ex.getMessage(),
                    "Save disk", JOptionPane.ERROR_MESSAGE);
            return false;
        }
    }

    /** Before the disk leaves the drive: offer to save what the C64 wrote on it. */
    private boolean keepDiskChanges() {
        C64 m = c64;
        synchronized (m) {
            m.flushDisk();
        }
        if (disk == null || !disk.isModified()) {
            return true;
        }
        int answer = JOptionPane.showConfirmDialog(frame,
                "The C64 has written to the disk in drive 8. Save the disk image?",
                "Disk changed", JOptionPane.YES_NO_CANCEL_OPTION);
        if (answer == JOptionPane.YES_OPTION) {
            return saveDisk();
        }
        return answer == JOptionPane.NO_OPTION;
    }

    private void requestClose() {
        if (keepDiskChanges()) {
            frame.dispose();
        }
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
            if (m.getDebugger().isPaused()) {
                sleep(20);                          // held by the debugger
                next = System.nanoTime();
                continue;
            }
            boolean turbo = fullSpeed || driveWarp && m.getDrive() != null && m.getDrive().isMotorOn();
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
        org.jemu.micro.c1541.Drive1541 drv = m.getDrive();
        if (drv != null && drv.isMotorOn()) {
            sb.append(" - 1541 track ").append(drv.track() == 0 ? "-" : Integer.toString(drv.track()))
                    .append(driveWarp ? " (fast)" : "");
        } else if (drv != null && disk != null && !disk.isModified()) {
            synchronized (m) {
                m.flushDisk();
            }
        }
        if (joystickPort > 0) {
            sb.append(" - joystick in port ").append(joystickPort)
                    .append(joystickKeys == 0 ? " (keypad)" : " (Q W E / A S D / Y X C)");
            if (!joystickActive) {
                sb.append(" off - Cmd/Ctrl+J");
            }
        }
        Cartridge cart = m.getCartridge();
        if (cart != null) {
            sb.append(" - cartridge");
            if (cart.getBanks() > 1) {
                sb.append(" bank ").append(cart.getBank());
            }
        }
        D64 d = disk;
        if (d != null) {
            sb.append(" - disk: ").append(diskFile != null ? diskFile.getName()
                    : new String(d.getDiskName(), java.nio.charset.StandardCharsets.ISO_8859_1).trim());
            if (d.isModified()) {
                sb.append(" (changed)");
            }
        }
        if (!programName.isEmpty()) {
            sb.append(" - ").append(programName);
        }
        if (paused) {
            sb.append(" - paused (Cmd/Ctrl+P)");
        }
        if (m.getDebugger().isPaused()) {
            sb.append(" - stopped in the debugger (F5 there runs on)");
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
    private static final Map<Integer, Integer> JOYSTICK_KEYPAD = Map.of(
            KeyEvent.VK_NUMPAD8, 0x01, KeyEvent.VK_NUMPAD2, 0x02, KeyEvent.VK_NUMPAD4, 0x04,
            KeyEvent.VK_NUMPAD6, 0x08, KeyEvent.VK_NUMPAD7, 0x05, KeyEvent.VK_NUMPAD9, 0x09,
            KeyEvent.VK_NUMPAD1, 0x06, KeyEvent.VK_NUMPAD3, 0x0A, KeyEvent.VK_NUMPAD0, 0x10,
            KeyEvent.VK_NUMPAD5, 0x10);

    /**
     * The letter block for laptops: Q W E / A S D / Y X C (Z on an English
     * keyboard), S and Space fire.
     */
    private static final Map<Integer, Integer> JOYSTICK_LETTERS = Map.ofEntries(
            Map.entry(KeyEvent.VK_Q, 0x05), Map.entry(KeyEvent.VK_W, 0x01), Map.entry(KeyEvent.VK_E, 0x09),
            Map.entry(KeyEvent.VK_A, 0x04), Map.entry(KeyEvent.VK_S, 0x10), Map.entry(KeyEvent.VK_D, 0x08),
            Map.entry(KeyEvent.VK_Y, 0x06), Map.entry(KeyEvent.VK_Z, 0x06), Map.entry(KeyEvent.VK_X, 0x02),
            Map.entry(KeyEvent.VK_C, 0x0A), Map.entry(KeyEvent.VK_SPACE, 0x10));

    private void releaseJoystick() {
        joystickDown.clear();
        c64.setJoystick(1, 0x1F);
        c64.setJoystick(2, 0x1F);
    }

    /** The joystick from all joystick keys held now (0 = pressed, as on the port). */
    private void applyJoystick() {
        Map<Integer, Integer> map = joystickKeys == 0 ? JOYSTICK_KEYPAD : JOYSTICK_LETTERS;
        int bits = 0;
        for (int k : joystickDown) {
            bits |= map.getOrDefault(k, 0);
        }
        c64.setJoystick(joystickPort, 0x1F & ~bits);
    }

    private boolean dispatchKey(KeyEvent e) {
        if (!frame.isActive() || e.isMetaDown() || (e.isControlDown() && e.getKeyCode() != KeyEvent.VK_CONTROL)) {
            return false;
        }
        int code = e.getKeyCode();
        Map<Integer, Integer> joyMap = joystickKeys == 0 ? JOYSTICK_KEYPAD : JOYSTICK_LETTERS;
        if (joystickPort > 0 && joystickActive && joyMap.containsKey(code)) {
            if (e.getID() == KeyEvent.KEY_PRESSED) {
                joystickDown.add(code);
            } else if (e.getID() == KeyEvent.KEY_RELEASED) {
                joystickDown.remove(code);
            }
            applyJoystick();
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
        releaseJoystick();
        applyKeys();
    }

    private void close() {
        closed = true;
        if (debuggerWindow != null) {
            debuggerWindow.dispose();
        }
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
                v.open(new File(args[0]));
            }
        });
    }
}
