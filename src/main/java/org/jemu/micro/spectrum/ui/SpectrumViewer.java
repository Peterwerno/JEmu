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
package org.jemu.micro.spectrum.ui;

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
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
import javax.swing.JPanel;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.filechooser.FileNameExtensionFilter;

import org.jemu.micro.asm.AsmResult;
import org.jemu.micro.debug.CpuDebugger;
import org.jemu.micro.debug.SymbolTable;
import org.jemu.micro.debug.ui.CpuDebuggerWindow;
import org.jemu.micro.spectrum.SpectrumSnapshot;
import org.jemu.micro.spectrum.SpectrumTape;
import org.jemu.micro.spectrum.Tzx;
import org.jemu.micro.spectrum.ZXSpectrum;
import org.jemu.micro.spectrum.ZXSpectrum.Key;
import org.jemu.micro.z80.tools.Z80Asm;
import org.jemu.micro.z80.tools.Z80View;

/**
 * Window of the Sinclair ZX Spectrum 48K: TV picture with border, beeper,
 * keyboard on the PC keys (and as a clickable picture), tapes (.tap) and
 * snapshots (.z80, .sna), Kempston joystick on the cursor keys.
 * <p>
 * The 48K ROM comes with JEmu: Amstrad have kindly given their permission
 * for the redistribution of their copyrighted material but retain that
 * copyright.
 */
public class SpectrumViewer {

    private static final String PREF_DIR = "spectrumDirectory";
    private static final String PREF_FULL = "spectrumFullSpeed";
    private static final String PREF_SOUND = "spectrumSound";
    private static final String PREF_FAST_LOAD = "spectrumFastLoad";
    private static final String PREF_KEMPSTON = "spectrumKempston";
    private static final String PREF_KEYBOARD = "spectrumKeyboard";
    private static final String PREF_MODEL = "spectrumModel";
    /** Frames after the last block of a SAVE before JEmu asks where to store the tape. */
    private static final int SAVE_QUIET_FRAMES = 150;

    private final Preferences prefs = Preferences.userNodeForPackage(SpectrumViewer.class);
    private final JFrame frame = new JFrame();
    private final JLabel status = new JLabel(" ");
    private final BufferedImage image = new BufferedImage(ZXSpectrum.SCREEN_WIDTH, ZXSpectrum.SCREEN_HEIGHT,
            BufferedImage.TYPE_INT_RGB);
    private final Screen screen = new Screen();
    private final Map<Integer, Key[]> heldKeys = new HashMap<>();
    private final Set<Integer> symbolKeys = new HashSet<>();
    private final Set<Integer> joystickKeys = new HashSet<>();
    private Set<Key> mouseKeys = EnumSet.noneOf(Key.class);
    private final SpectrumKeyboard keyboard = new SpectrumKeyboard(keys -> {
        mouseKeys = keys;
        applyKeys();
    });
    private final Timer repaintTimer;
    private final Thread worker;
    private final KeyEventDispatcher keyDispatcher = this::dispatchKey;
    private final short[] samples = new short[4096];
    private final byte[] audioBytes = new byte[8192];

    private final byte[] rom;
    private volatile ZXSpectrum zx;
    /** Keys typed by JEmu itself (LOAD ""), one chord per entry; an empty chord waits. */
    private final Deque<Key[]> script = new ArrayDeque<>();
    private int scriptFrames;
    private volatile boolean paused;
    private volatile boolean fullSpeed;
    private volatile boolean soundOn;
    private volatile boolean kempston;
    private volatile boolean closed;
    private volatile String tapeName = "";
    private SourceDataLine audio;
    private long shownFrame = -1;
    private int savedSeen;
    private long lastSaveFrame;

    public SpectrumViewer(byte[] rom) {
        this.rom = rom;
        ZXSpectrum.Model model = ZXSpectrum.Model.SPECTRUM_48K;
        if ("SPECTRUM_128K".equals(prefs.get(PREF_MODEL, "")) && ZXSpectrum.rom128() != null) {
            model = ZXSpectrum.Model.SPECTRUM_128K;
        }
        zx = newMachine(model);
        updateTitle();
        fullSpeed = prefs.getBoolean(PREF_FULL, false);
        soundOn = prefs.getBoolean(PREF_SOUND, true);
        kempston = prefs.getBoolean(PREF_KEMPSTON, true);
        zx.setFastLoad(prefs.getBoolean(PREF_FAST_LOAD, true));
        zx.setKempstonEnabled(kempston);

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
        worker = new Thread(this::work, "ZX Spectrum");
        worker.setDaemon(true);
        worker.start();

        frame.pack();
        frame.setLocationByPlatform(true);
        frame.setVisible(true);
    }

    private ZXSpectrum newMachine(ZXSpectrum.Model model) {
        return model == ZXSpectrum.Model.SPECTRUM_48K ? new ZXSpectrum(rom) : ZXSpectrum.create(model);
    }

    private void updateTitle() {
        frame.setTitle("JEmu - Sinclair ZX Spectrum " + (zx.is128k() ? "128K" : "48K"));
    }

    /**
     * Switches to the other model: a new machine (switched on), the tape and
     * the settings move over.
     */
    private void setModel(ZXSpectrum.Model model) {
        ZXSpectrum old = zx;
        if (old.getModel() == model) {
            return;
        }
        ZXSpectrum m = newMachine(model);
        synchronized (old) {
            script.clear();
            m.setFastLoad(old.isFastLoad());
            m.setKempstonEnabled(kempston);
            m.getTape().insertBlocks(old.getTape().getBlocks());
        }
        zx = m;
        prefs.put(PREF_MODEL, model.name());
        updateTitle();
        frame.setJMenuBar(createMenu());
        frame.validate();
        if (debuggerWindow != null) {
            boolean visible = debuggerWindow.isVisible();
            debuggerWindow.dispose();
            debuggerWindow = null;
            if (visible) {
                SwingUtilities.invokeLater(this::showDebugger);
            }
        }
        shownFrame = -1;
    }

    /**
     * The start of a script after a reset: wait for the ROM's start-up; on
     * the 128K choose "Tape Loader" (the first entry of the menu) or "48
     * BASIC" (the fourth).
     */
    private void bootScript(boolean tapeLoader) {
        for (int i = 0; i < 12; i++) {
            script.add(new Key[0]);                  // the ROM tests the RAM first
        }
        if (zx.is128k()) {
            if (!tapeLoader) {
                for (int i = 0; i < 3; i++) {
                    script.add(new Key[] {Key.CAPS_SHIFT, Key.K6});      // cursor down
                }
            }
            script.add(new Key[] {Key.ENTER});
            if (!tapeLoader) {
                for (int i = 0; i < 20; i++) {
                    script.add(new Key[0]);          // 48 BASIC tests the RAM again
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // menus
    // ------------------------------------------------------------------

    private JMenuBar createMenu() {
        int menuKey = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        JMenuBar bar = new JMenuBar();

        JMenu file = new JMenu("File");
        JMenuItem open = new JMenuItem("Open tape or snapshot (.tap, .tzx, .z80, .sna)...");
        open.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, menuKey));
        open.addActionListener(e -> chooseFile(true));
        file.add(open);
        JMenuItem insert = new JMenuItem("Insert tape without loading...");
        insert.addActionListener(e -> chooseFile(false));
        file.add(insert);
        file.addSeparator();
        JMenuItem saveTape = new JMenuItem("Save recorded tape (.tap)...");
        saveTape.addActionListener(e -> saveRecorded(false));
        file.add(saveTape);
        JMenuItem saveSnap = new JMenuItem("Save snapshot (.z80, .sna)...");
        saveSnap.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_S, menuKey));
        saveSnap.addActionListener(e -> saveSnapshot());
        file.add(saveSnap);
        file.addSeparator();
        JMenuItem asm = new JMenuItem("Load and run machine code (.asm)...");
        asm.addActionListener(e -> chooseSource());
        file.add(asm);
        JMenuItem again = new JMenuItem("Assemble again and run");
        again.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_R, menuKey));
        again.addActionListener(e -> {
            if (lastSource == null) {
                chooseSource();
            } else {
                runSource(lastSource);
            }
        });
        file.add(again);
        JMenu examples = new JMenu("Examples");
        JMenuItem rainbow = new JMenuItem("RAINBOW - machine code that prints in colour");
        rainbow.addActionListener(e -> runExample("rainbow.asm"));
        examples.add(rainbow);
        JMenuItem rainbowSource = new JMenuItem("Save the source of RAINBOW...");
        rainbowSource.addActionListener(e -> saveExample("rainbow.asm"));
        examples.add(rainbowSource);
        file.add(examples);
        file.addSeparator();
        JMenuItem close = new JMenuItem("Close");
        close.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_W, menuKey));
        close.addActionListener(e -> frame.dispose());
        file.add(close);
        bar.add(file);

        JMenu machine = new JMenu("Machine");
        ButtonGroup models = new ButtonGroup();
        JRadioButtonMenuItem m48 = new JRadioButtonMenuItem("ZX Spectrum 48K", !zx.is128k());
        m48.addActionListener(e -> setModel(ZXSpectrum.Model.SPECTRUM_48K));
        JRadioButtonMenuItem m128 = new JRadioButtonMenuItem("ZX Spectrum 128K (AY sound, 128 KB)", zx.is128k());
        m128.setEnabled(ZXSpectrum.rom128() != null);
        m128.addActionListener(e -> setModel(ZXSpectrum.Model.SPECTRUM_128K));
        models.add(m48);
        models.add(m128);
        machine.add(m48);
        machine.add(m128);
        machine.addSeparator();
        JMenuItem reset = new JMenuItem("Reset (power off and on)");
        reset.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F12, 0));
        reset.addActionListener(e -> reset());
        machine.add(reset);
        JMenuItem pause = new JMenuItem("Pause / continue");
        pause.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0));
        pause.addActionListener(e -> paused = !paused);
        machine.add(pause);
        machine.addSeparator();
        ButtonGroup speed = new ButtonGroup();
        JRadioButtonMenuItem real = new JRadioButtonMenuItem("Real speed (3.5 MHz)", !fullSpeed);
        real.addActionListener(e -> setFullSpeed(false));
        JRadioButtonMenuItem full = new JRadioButtonMenuItem("Full speed", fullSpeed);
        full.addActionListener(e -> setFullSpeed(true));
        speed.add(real);
        speed.add(full);
        machine.add(real);
        machine.add(full);
        machine.addSeparator();
        JCheckBoxMenuItem sound = new JCheckBoxMenuItem("Sound", soundOn);
        sound.addActionListener(e -> {
            soundOn = sound.isSelected();
            prefs.putBoolean(PREF_SOUND, soundOn);
        });
        machine.add(sound);
        JCheckBoxMenuItem joystick = new JCheckBoxMenuItem("Kempston joystick (cursor keys, Alt = fire)", kempston);
        joystick.addActionListener(e -> {
            kempston = joystick.isSelected();
            prefs.putBoolean(PREF_KEMPSTON, kempston);
            zx.setKempstonEnabled(kempston);
            releaseKeys();
        });
        machine.add(joystick);
        bar.add(machine);

        JMenu tape = new JMenu("Tape");
        JMenuItem play = new JMenuItem("Play / stop");
        play.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F8, 0));
        play.addActionListener(e -> {
            synchronized (zx) {
                SpectrumTape t = zx.getTape();
                if (t.isPlaying()) {
                    t.stop();
                } else {
                    t.play();
                }
            }
        });
        tape.add(play);
        JMenuItem rewind = new JMenuItem("Rewind");
        rewind.addActionListener(e -> {
            synchronized (zx) {
                zx.getTape().rewind();
            }
        });
        tape.add(rewind);
        JMenuItem eject = new JMenuItem("Eject");
        eject.addActionListener(e -> {
            synchronized (zx) {
                zx.getTape().eject();
            }
            tapeName = "";
        });
        tape.add(eject);
        tape.addSeparator();
        JCheckBoxMenuItem fast = new JCheckBoxMenuItem("Fast load (skip the loading noise)", zx.isFastLoad());
        fast.addActionListener(e -> {
            synchronized (zx) {
                zx.setFastLoad(fast.isSelected());
            }
            prefs.putBoolean(PREF_FAST_LOAD, fast.isSelected());
        });
        tape.add(fast);
        bar.add(tape);

        JMenu view = new JMenu("View");
        JCheckBoxMenuItem showKeyboard = new JCheckBoxMenuItem("Spectrum keyboard", keyboard.isVisible());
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
            synchronized (zx) {
                zx.getDebugger().pause();
            }
            showDebugger();
        });
        debug.add(stop);
        bar.add(debug);

        JMenu help = new JMenu("Help");
        JMenuItem keys = new JMenuItem("Keyboard");
        keys.addActionListener(e -> JOptionPane.showMessageDialog(frame,
                "The Spectrum enters BASIC keywords with single keys: at the start of a\n"
                + "line (cursor K) every letter key gives the command printed on it,\n"
                + "e.g. P = PRINT, J = LOAD, S = SAVE, R = RUN, L = LET, G = GO TO.\n"
                + "SYMBOL SHIFT + key gives the red symbol, e.g. SYMBOL SHIFT + P = \".\n"
                + "CAPS SHIFT + SYMBOL SHIFT switches to extended mode (cursor E) for\n"
                + "the green words above and the red words below the keys.\n\n"
                + "To load a game: File > Open and choose a .tap or .tzx file - JEmu\n"
                + "types LOAD \"\" for you (on the 128K it chooses Tape Loader).\n"
                + "Snapshots (.z80, .sna) start at once, on the model they come from.\n"
                + "Loaders with their own tape routines (turbo, .tzx) start the tape\n"
                + "themselves; F8 plays and stops it by hand.\n\n"
                + "PC keys:\n"
                + "  Letters, digits, Enter, Space as on the Spectrum\n"
                + "  Shift = CAPS SHIFT, Ctrl = SYMBOL SHIFT, Tab = extended mode\n"
                + "  Symbols as on your keyboard: \" $ ( ) + - * / = < > : ; ? , . ! @ # % & ' _\n"
                + "  Backspace = DELETE (CAPS SHIFT + 0), Esc = BREAK (CAPS SHIFT + SPACE)\n"
                + "  Cursor keys = CAPS SHIFT + 5..8, or the Kempston joystick\n"
                + "    (Machine menu; fire = Alt)\n"
                + "  F5 pause, F8 tape play/stop, F12 reset\n\n"
                + "View > Spectrum keyboard (Cmd/Ctrl+K) shows the original keyboard;\n"
                + "its keys can be clicked (the shift keys stay down until the next key).",
                "ZX Spectrum keyboard", JOptionPane.INFORMATION_MESSAGE));
        help.add(keys);
        JMenuItem about = new JMenuItem("About the ROM");
        about.addActionListener(e -> JOptionPane.showMessageDialog(frame,
                "The Sinclair ZX Spectrum 48K and 128K ROMs are \u00a9 Amstrad.\n"
                + "Amstrad have kindly given their permission for the redistribution\n"
                + "of their copyrighted material but retain that copyright.",
                "ZX Spectrum ROM", JOptionPane.INFORMATION_MESSAGE));
        help.add(about);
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

    private void reset() {
        synchronized (zx) {
            script.clear();
            zx.getTape().stop();
            zx.reset();
        }
        shownFrame = -1;
    }

    // ------------------------------------------------------------------
    // files
    // ------------------------------------------------------------------

    private void chooseFile(boolean start) {
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setFileFilter(start
                ? new FileNameExtensionFilter("Spectrum tapes and snapshots (*.tap, *.tzx, *.z80, *.sna)",
                        "tap", "tzx", "z80", "sna")
                : new FileNameExtensionFilter("Spectrum tapes (*.tap, *.tzx)", "tap", "tzx"));
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = chooser.getSelectedFile();
        prefs.put(PREF_DIR, f.getParent());
        try {
            open(f, start);
        } catch (IOException | RuntimeException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot open " + f.getName() + ":\n" + ex.getMessage(),
                    "Open", JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * Opens a file: a snapshot replaces the machine; a tape is inserted and,
     * if start is true, the machine is reset and JEmu types LOAD "".
     */
    void open(File f, boolean start) throws IOException {
        byte[] data = Files.readAllBytes(f.toPath());
        String name = f.getName().toLowerCase(Locale.ROOT);
        if (name.endsWith(".z80") || name.endsWith(".sna")) {
            boolean big = SpectrumSnapshot.needs128k(data, name);
            if (big && ZXSpectrum.rom128() == null) {
                throw new IOException("this snapshot is from a 128K Spectrum, and the 128K ROMs are missing");
            }
            setModel(big ? ZXSpectrum.Model.SPECTRUM_128K : ZXSpectrum.Model.SPECTRUM_48K);
            ZXSpectrum m = zx;
            synchronized (m) {
                script.clear();
                SpectrumSnapshot.load(m, data, name);
            }
            shownFrame = -1;
            return;
        }
        List<SpectrumTape.Block> blocks;
        String warning = null;
        if (Tzx.isTzx(data)) {
            Tzx tzx = Tzx.parse(data);
            blocks = tzx.getBlocks();
            if (!tzx.getSkipped().isEmpty()) {
                warning = "JEmu does not follow these parts of the tape and plays straight on:\n"
                        + String.join(", ", new java.util.LinkedHashSet<>(tzx.getSkipped()));
            }
        } else {
            blocks = new java.util.ArrayList<>();
            for (byte[] b : SpectrumTape.parseTap(data)) {
                blocks.add(SpectrumTape.Block.standard(b, 1000));
            }
        }
        if (blocks.isEmpty()) {
            throw new IOException("no blocks on this tape");
        }
        ZXSpectrum m = zx;
        synchronized (m) {
            m.getTape().insertBlocks(blocks);
            tapeName = f.getName();
            if (start) {
                script.clear();
                m.reset();
                bootScript(true);
                if (!m.is128k()) {
                    script.add(new Key[] {Key.J});                                  // LOAD
                    script.add(new Key[] {Key.SYMBOL_SHIFT, Key.P});                // "
                    script.add(new Key[] {Key.SYMBOL_SHIFT, Key.P});                // "
                    script.add(new Key[] {Key.ENTER});
                }
                scriptFrames = 0;
            }
        }
        shownFrame = -1;
        if (warning != null) {
            JOptionPane.showMessageDialog(frame, warning, f.getName(), JOptionPane.WARNING_MESSAGE);
        }
    }

    private void saveSnapshot() {
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setFileFilter(new FileNameExtensionFilter("Snapshots (*.z80, *.sna)", "z80", "sna"));
        String base = tapeName.isEmpty() ? "snapshot" : tapeName.replaceFirst("\\.[^.]*$", "");
        chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), base + ".z80"));
        if (chooser.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = chooser.getSelectedFile();
        String n = f.getName().toLowerCase(Locale.ROOT);
        if (!n.endsWith(".z80") && !n.endsWith(".sna")) {
            f = new File(f.getParentFile(), f.getName() + ".z80");
        }
        byte[] data;
        synchronized (zx) {
            data = f.getName().toLowerCase(Locale.ROOT).endsWith(".sna")
                    ? SpectrumSnapshot.saveSna(zx) : SpectrumSnapshot.saveZ80(zx);
        }
        write(f, data);
    }

    /** Stores what SAVE wrote as a .tap file (asked = after a SAVE, by JEmu). */
    private void saveRecorded(boolean asked) {
        List<byte[]> blocks;
        synchronized (zx) {
            blocks = new ArrayList<>(zx.getSaved());
        }
        if (blocks.isEmpty()) {
            JOptionPane.showMessageDialog(frame,
                    "Nothing recorded yet. Type SAVE \"name\" on the Spectrum\n"
                    + "(SAVE is the S key, \" is SYMBOL SHIFT + P, Ctrl+P on the PC).",
                    "Save recorded tape", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String name = "tape";
        for (byte[] b : blocks) {
            if (b.length == 19 && b[0] == 0) {
                name = new String(b, 2, 10, java.nio.charset.StandardCharsets.ISO_8859_1).trim().toLowerCase(Locale.ROOT);
                break;
            }
        }
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setFileFilter(new FileNameExtensionFilter("Spectrum tapes (*.tap)", "tap"));
        chooser.setSelectedFile(new File(chooser.getCurrentDirectory(),
                (name.isEmpty() ? "tape" : name) + ".tap"));
        chooser.setDialogTitle(asked ? "The Spectrum saved " + blocks.size() + " blocks - store them as"
                : "Save recorded tape");
        if (chooser.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = chooser.getSelectedFile();
        if (!f.getName().toLowerCase(Locale.ROOT).endsWith(".tap")) {
            f = new File(f.getParentFile(), f.getName() + ".tap");
        }
        if (write(f, SpectrumTape.toTap(blocks))) {
            synchronized (zx) {
                zx.clearSaved();
                savedSeen = 0;
            }
        }
    }

    private boolean write(File f, byte[] data) {
        try {
            Files.write(f.toPath(), data);
            prefs.put(PREF_DIR, f.getParent());
            return true;
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot write " + f.getName() + ":\n" + ex.getMessage(),
                    "Save", JOptionPane.ERROR_MESSAGE);
            return false;
        }
    }

    // ------------------------------------------------------------------
    // running
    // ------------------------------------------------------------------

    /** Java Sound: 16-bit mono, about 0.2 s of buffer. Without a sound device JEmu stays silent. */
    private void openAudio() {
        try {
            AudioFormat format = new AudioFormat(ZXSpectrum.SAMPLE_RATE, 16, 1, true, false);
            SourceDataLine line = AudioSystem.getSourceDataLine(format);
            line.open(format, ZXSpectrum.SAMPLE_RATE * 2 / 5);
            line.start();
            audio = line;
        } catch (Exception | LinkageError ex) {
            audio = null;
        }
    }

    /** Passes the samples of the last frame to the sound card, without ever blocking. */
    private void playAudio(boolean turbo) {
        int n = zx.readSamples(samples, samples.length);
        SourceDataLine line = audio;
        if (line == null || !soundOn || turbo || n == 0) {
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

    /** The emulation thread: 50.08 frames per second (or as fast as possible). */
    private void work() {
        openAudio();
        long next = System.nanoTime();
        while (!closed) {
            ZXSpectrum m = zx;
            if (paused || m.getDebugger().isPaused()) {
                sleep(20);
                next = System.nanoTime();
                continue;
            }
            boolean turbo;
            synchronized (m) {
                // the tape plays only where fast load can't help (turbo loaders): then at full speed too
                turbo = fullSpeed || !script.isEmpty() || m.getTape().isPlaying();
                int count = turbo ? 5 : 1;
                for (int i = 0; i < count; i++) {
                    runScript();
                    m.runFrame();
                }
                checkSaved();
            }
            playAudio(turbo);
            if (turbo) {
                next = System.nanoTime();
                Thread.yield();
            } else {
                next += 1_000_000_000L * m.getTPerFrame() / m.getClock();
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
            line.stop();
            line.close();
        }
    }

    /** Presses the next chord of the script: held for 4 frames, then 4 frames released. */
    /** In the script: run {@link #afterBoot} here (put machine code into memory). */
    private static final Key[] POKE = new Key[0];
    private Runnable afterBoot;
    private File lastSource;

    private void runScript() {
        if (script.isEmpty()) {
            return;
        }
        Key[] chord = script.peek();
        if (chord == POKE) {
            script.poll();
            Runnable r = afterBoot;
            afterBoot = null;
            if (r != null) {
                r.run();
            }
            return;
        }
        if (scriptFrames == 0) {
            zx.releaseAll();
            for (Key k : chord) {
                zx.press(k);
            }
        } else if (scriptFrames == 4) {
            zx.releaseAll();
        }
        if (++scriptFrames == 8) {
            scriptFrames = 0;
            script.poll();
        }
    }

    /** After a SAVE (no new block for 3 seconds): ask where to store the tape. */
    private void checkSaved() {
        int n = zx.getSaved().size();
        if (n == 0) {
            savedSeen = 0;
            return;
        }
        if (n != savedSeen) {
            savedSeen = n;
            lastSaveFrame = zx.getFrames();
        } else if (lastSaveFrame >= 0 && zx.getFrames() - lastSaveFrame > SAVE_QUIET_FRAMES) {
            lastSaveFrame = -1;                     // ask once per recording
            SwingUtilities.invokeLater(() -> saveRecorded(true));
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
        long f = zx.getFrames();
        boolean held = zx.getDebugger().isPaused();
        if (f != shownFrame || held) {
            shownFrame = f;
            int[] picture = zx.getPicture();
            image.setRGB(0, 0, ZXSpectrum.SCREEN_WIDTH, ZXSpectrum.SCREEN_HEIGHT, picture, 0, ZXSpectrum.SCREEN_WIDTH);
            screen.repaint();
        }
        if (keyboard.isVisible()) {
            keyboard.refresh();
        }
        StringBuilder sb = new StringBuilder(zx.is128k() ? "128K" : "48K");
        SpectrumTape t = zx.getTape();
        List<SpectrumTape.Block> blocks = t.getBlocks();
        if (!blocks.isEmpty()) {
            sb.append(" - tape ").append(tapeName.isEmpty() ? "" : tapeName + " ");
            int pos = Math.min(t.getPosition(), blocks.size());
            sb.append(pos).append('/').append(blocks.size());
            if (t.isPlaying()) {
                sb.append(" playing");
            } else if (pos < blocks.size()) {
                sb.append(", next: ").append(SpectrumTape.describe(blocks.get(pos)));
            }
            sb.append(zx.isFastLoad() ? " (fast load)" : "");
        }
        int recorded = zx.getSaved().size();
        if (recorded > 0) {
            sb.append(" - recorded ").append(recorded).append(recorded == 1 ? " block" : " blocks");
        }
        if (kempston) {
            sb.append(" - Kempston");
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
    // machine code
    // ------------------------------------------------------------------

    /** Names of the ROM routines and system variables. */
    private static final SymbolTable ROM_SYMBOLS = Z80Asm.machineSymbols("spectrum48");
    /** Labels of the assembled program over the ROM names. */
    private final SymbolTable programSymbols = SymbolTable.over(ROM_SYMBOLS);
    private CpuDebuggerWindow debuggerWindow;

    private void chooseSource() {
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setFileFilter(new FileNameExtensionFilter("Z80 assembly (*.asm, *.z80s, *.s)", "asm", "z80s", "s"));
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = chooser.getSelectedFile();
        prefs.put(PREF_DIR, f.getParent());
        lastSource = f;
        runSource(f);
    }

    private void runSource(File f) {
        try {
            assembleAndRun(Files.readString(f.toPath(), java.nio.charset.StandardCharsets.ISO_8859_1), f.getName());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot read " + f.getName() + ":\n" + ex.getMessage(),
                    "Machine code", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void runExample(String name) {
        try (java.io.InputStream in = SpectrumViewer.class.getResourceAsStream("/spectrum-examples/" + name)) {
            lastSource = null;
            assembleAndRun(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1), name);
        } catch (IOException | NullPointerException ex) {
            JOptionPane.showMessageDialog(frame, "The example " + name + " is missing.", "Examples",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    private void saveExample(String name) {
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), name));
        if (chooser.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        try (java.io.InputStream in = SpectrumViewer.class.getResourceAsStream("/spectrum-examples/" + name)) {
            write(chooser.getSelectedFile(), in.readAllBytes());
        } catch (IOException | NullPointerException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot save " + name, "Examples", JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * Assembles the source (ROM names known), resets the Spectrum, puts the
     * code into memory after the start-up and types RANDOMIZE USR entry.
     */
    private void assembleAndRun(String source, String name) {
        AsmResult r = Z80Asm.assemble(source, name, ROM_SYMBOLS);
        if (r.isOk() && r.getStart() >= 0 && r.getStart() < 0x5B00) {
            JOptionPane.showMessageDialog(frame, "The program starts at " + String.format("%04XH", r.getStart())
                    + ", in the ROM or the screen.\nPut ORG 8000H (or another RAM address) at the top.",
                    "Machine code", JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (!r.isOk()) {
            javax.swing.JTextArea text = new javax.swing.JTextArea(r.describeProblems(), 12, 60);
            text.setEditable(false);
            JOptionPane.showMessageDialog(frame, new javax.swing.JScrollPane(text), "Errors in " + name,
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        programSymbols.clear();
        for (Map.Entry<String, Integer> e : r.getAddressLabels().entrySet()) {
            programSymbols.put(e.getValue(), e.getKey(), null);
        }
        int entry = r.getEntry();
        synchronized (zx) {
            script.clear();
            zx.getTape().stop();
            zx.reset();
            bootScript(false);                          // the 128K goes into 48 BASIC
            script.add(POKE);
            afterBoot = () -> {
                for (int a = 0; a < 0x10000; a++) {
                    if (r.isUsed(a)) {
                        zx.poke(a, r.get(a));
                    }
                }
            };
            script.add(new Key[] {Key.T});                                  // RANDOMIZE
            script.add(new Key[] {Key.CAPS_SHIFT, Key.SYMBOL_SHIFT});       // extended mode
            script.add(new Key[] {Key.L});                                  // USR
            for (char ch : String.valueOf(entry).toCharArray()) {
                script.add(new Key[] {Key.valueOf("K" + ch)});
            }
            script.add(new Key[] {Key.ENTER});
            scriptFrames = 0;
        }
        tapeName = "";
        shownFrame = -1;
    }

    private void showDebugger() {
        if (debuggerWindow == null) {
            debuggerWindow = new CpuDebuggerWindow("JEmu - ZX Spectrum Debugger (Z80)", new CpuDebuggerWindow.Target() {
                @Override
                public Object lock() {
                    return zx;
                }

                @Override
                public CpuDebugger debugger() {
                    return zx.getDebugger();
                }

                @Override
                public int peek(int address) {
                    return zx.peek(address);
                }

                @Override
                public void poke(int address, int value) {
                    zx.poke(address, value);
                }

                @Override
                public void step() {
                    zx.debugStep();
                }

                @Override
                public long cycles() {
                    return zx.getCpu().getTStates();
                }

                @Override
                public String state() {
                    return zx.debugState();
                }
            }, new Z80View(zx.getCpu()), programSymbols);
        }
        debuggerWindow.setVisible(true);
        debuggerWindow.toFront();
    }

    // ------------------------------------------------------------------
    // keyboard
    // ------------------------------------------------------------------

    private static final Map<Integer, Key[]> KEYMAP = new HashMap<>();

    /** Characters typed on the PC that are SYMBOL SHIFT + a key on the Spectrum. */
    private static final Map<Character, Key> SYMBOLS = new HashMap<>();

    static {
        for (char c = 'A'; c <= 'Z'; c++) {
            KEYMAP.put(KeyEvent.VK_A + (c - 'A'), new Key[] {Key.valueOf(String.valueOf(c))});
        }
        for (int d = 0; d <= 9; d++) {
            KEYMAP.put(KeyEvent.VK_0 + d, new Key[] {Key.valueOf("K" + d)});
            KEYMAP.put(KeyEvent.VK_NUMPAD0 + d, new Key[] {Key.valueOf("K" + d)});
        }
        KEYMAP.put(KeyEvent.VK_ENTER, new Key[] {Key.ENTER});
        KEYMAP.put(KeyEvent.VK_SPACE, new Key[] {Key.SPACE});
        KEYMAP.put(KeyEvent.VK_SHIFT, new Key[] {Key.CAPS_SHIFT});
        KEYMAP.put(KeyEvent.VK_CONTROL, new Key[] {Key.SYMBOL_SHIFT});
        KEYMAP.put(KeyEvent.VK_TAB, new Key[] {Key.CAPS_SHIFT, Key.SYMBOL_SHIFT});
        KEYMAP.put(KeyEvent.VK_BACK_SPACE, new Key[] {Key.CAPS_SHIFT, Key.K0});
        KEYMAP.put(KeyEvent.VK_ESCAPE, new Key[] {Key.CAPS_SHIFT, Key.SPACE});
        KEYMAP.put(KeyEvent.VK_LEFT, new Key[] {Key.CAPS_SHIFT, Key.K5});
        KEYMAP.put(KeyEvent.VK_DOWN, new Key[] {Key.CAPS_SHIFT, Key.K6});
        KEYMAP.put(KeyEvent.VK_UP, new Key[] {Key.CAPS_SHIFT, Key.K7});
        KEYMAP.put(KeyEvent.VK_RIGHT, new Key[] {Key.CAPS_SHIFT, Key.K8});

        String symbols = "*?^-+=.,;\"</>\u00a3:!@#$%&'()_";
        Key[] keys = {Key.B, Key.C, Key.H, Key.J, Key.K, Key.L, Key.M, Key.N, Key.O, Key.P, Key.R,
            Key.V, Key.T, Key.X, Key.Z, Key.K1, Key.K2, Key.K3, Key.K4, Key.K5, Key.K6, Key.K7,
            Key.K8, Key.K9, Key.K0};
        for (int i = 0; i < keys.length; i++) {
            SYMBOLS.put(symbols.charAt(i), keys[i]);
        }
    }

    /** The Kempston bit of a PC key, or 0. */
    private static int joystickBit(int keyCode) {
        return switch (keyCode) {
            case KeyEvent.VK_LEFT -> ZXSpectrum.JOY_LEFT;
            case KeyEvent.VK_RIGHT -> ZXSpectrum.JOY_RIGHT;
            case KeyEvent.VK_UP -> ZXSpectrum.JOY_UP;
            case KeyEvent.VK_DOWN -> ZXSpectrum.JOY_DOWN;
            case KeyEvent.VK_ALT -> ZXSpectrum.JOY_FIRE;
            default -> 0;
        };
    }

    private boolean dispatchKey(KeyEvent e) {
        if (!frame.isActive() || e.isMetaDown()) {
            return false;
        }
        int code = e.getKeyCode();
        if (kempston && joystickBit(code) != 0) {
            if (e.getID() == KeyEvent.KEY_PRESSED) {
                joystickKeys.add(code);
            } else if (e.getID() == KeyEvent.KEY_RELEASED) {
                joystickKeys.remove(code);
            }
            applyKeys();
            return true;
        }
        Key[] keys = null;
        boolean symbol = false;
        if (e.getID() == KeyEvent.KEY_PRESSED && !e.isControlDown()) {
            Key k = SYMBOLS.get(e.getKeyChar());
            if (k != null) {
                keys = new Key[] {Key.SYMBOL_SHIFT, k};
                symbol = true;
            }
        } else if (e.getID() == KeyEvent.KEY_RELEASED) {
            keys = heldKeys.get(code);
        }
        if (keys == null) {
            keys = KEYMAP.get(code);
        }
        if (keys == null) {
            return e.getID() == KeyEvent.KEY_TYPED && SYMBOLS.containsKey(e.getKeyChar());
        }
        if (e.getID() == KeyEvent.KEY_PRESSED) {
            heldKeys.put(code, keys);
            if (symbol) {
                symbolKeys.add(code);
            } else {
                symbolKeys.remove(code);
            }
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
        synchronized (zx) {
            if (!script.isEmpty()) {
                return;                             // JEmu is typing
            }
            zx.releaseAll();
            for (Map.Entry<Integer, Key[]> held : heldKeys.entrySet()) {
                // a symbol typed with the PC's Shift (e.g. Shift+2 = ") must not add CAPS SHIFT
                if (held.getKey() == KeyEvent.VK_SHIFT && !symbolKeys.isEmpty()) {
                    continue;
                }
                for (Key k : held.getValue()) {
                    zx.press(k);
                }
            }
            for (Key k : mouseKeys) {
                zx.press(k);
            }
            int bits = 0;
            for (int code : joystickKeys) {
                bits |= joystickBit(code);
            }
            zx.setKempston(bits);
        }
    }

    private void releaseKeys() {
        heldKeys.clear();
        symbolKeys.clear();
        joystickKeys.clear();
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
            setPreferredSize(new Dimension(ZXSpectrum.SCREEN_WIDTH * 2, ZXSpectrum.SCREEN_HEIGHT * 2));
            setOpaque(true);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g;
            g2.setColor(Color.DARK_GRAY);
            g2.fillRect(0, 0, getWidth(), getHeight());
            double scale = Math.min((double) getWidth() / ZXSpectrum.SCREEN_WIDTH,
                    (double) getHeight() / ZXSpectrum.SCREEN_HEIGHT);
            int w = (int) (ZXSpectrum.SCREEN_WIDTH * scale);
            int h = (int) (ZXSpectrum.SCREEN_HEIGHT * scale);
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g2.drawImage(image, (getWidth() - w) / 2, (getHeight() - h) / 2, w, h, null);
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            byte[] rom = ZXSpectrum.standardRom();
            if (rom == null) {
                JOptionPane.showMessageDialog(null, "The Spectrum ROM (zxspectrum/spectrum48.bin) is missing.",
                        "ZX Spectrum", JOptionPane.ERROR_MESSAGE);
                return;
            }
            SpectrumViewer v = new SpectrumViewer(rom);
            if (args.length > 0) {
                try {
                    v.open(new File(args[0]), true);
                } catch (IOException ex) {
                    JOptionPane.showMessageDialog(null, "Cannot open " + args[0] + ":\n" + ex.getMessage(),
                            "ZX Spectrum", JOptionPane.ERROR_MESSAGE);
                }
            }
        });
    }
}
