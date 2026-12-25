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
package org.jemu.micro.nes.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.KeyboardFocusManager;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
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
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.filechooser.FileNameExtensionFilter;

import org.jemu.micro.mos6502.M6502Debugger;
import org.jemu.micro.mos6502.M6502Symbols;
import org.jemu.micro.mos6502.MOS6502;
import org.jemu.micro.mos6502.tools.M6502Asm;
import org.jemu.micro.mos6502.ui.AsmDialogs;
import org.jemu.micro.mos6502.ui.M6502DebuggerWindow;
import org.jemu.micro.nes.Cartridge;
import org.jemu.micro.nes.Nes;
import org.jemu.micro.nes.Nes.Button;
import org.jemu.micro.nes.NesApu;
import org.jemu.micro.nes.NesPpu;

/**
 * Window of the NES: the TV picture, two joypads on the keyboard,
 * cartridges (.nes) and programs in 6502 assembler. Battery-backed
 * cartridge RAM is kept in a .sav file next to the .nes file.
 */
public class NesViewer {

    private static final String PREF_DIR = "nesDirectory";
    private static final String PREF_FULL = "nesFullSpeed";
    private static final String PREF_SOUND = "nesSound";
    private static final String PREF_PAL = "nesPal";
    private static final String PREF_OVERSCAN = "nesHideOverscan";
    private static final String EXAMPLE = "jemu.asm";
    private static final String EXAMPLE_RESOURCE = "/nes-examples/" + EXAMPLE;
    private static final M6502Symbols MACHINE_SYMBOLS = M6502Symbols.resource("/mos6502/nes.sym");

    private final Preferences prefs = Preferences.userNodeForPackage(NesViewer.class);
    private final JFrame frame = new JFrame("JEmu - NES");
    private final Screen screen = new Screen();
    private final JLabel status = new JLabel(" ");
    private final BufferedImage image = new BufferedImage(NesPpu.WIDTH, NesPpu.HEIGHT, BufferedImage.TYPE_INT_RGB);
    private final Timer timer;
    private volatile Nes nes;
    private volatile boolean closed;
    private volatile boolean paused;
    private volatile boolean fullSpeed;
    private volatile boolean soundOn;
    private volatile boolean hideOverscan;
    private SourceDataLine audio;
    private final short[] samples = new short[8192];
    private final byte[] audioBytes = new byte[2 * 8192];
    private final M6502Symbols programSymbols = M6502Symbols.over(MACHINE_SYMBOLS);
    private byte[] cartridgeImage;
    private byte[] assembled;
    private File cartridgeFile;
    private File lastSource;
    private String cartridgeName = "";
    private long framesRun;
    private long framesAt = System.nanoTime();
    private double fps;
    private final KeyboardFocusManager focus = KeyboardFocusManager.getCurrentKeyboardFocusManager();
    private final java.awt.KeyEventDispatcher dispatcher = this::key;

    public NesViewer() {
        fullSpeed = prefs.getBoolean(PREF_FULL, false);
        soundOn = prefs.getBoolean(PREF_SOUND, true);
        hideOverscan = prefs.getBoolean(PREF_OVERSCAN, true);
        nes = new Nes(prefs.getBoolean(PREF_PAL, false));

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
        Thread worker = new Thread(this::work, "NES");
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
        JMenuItem open = new JMenuItem("Insert cartridge or program (.nes, .asm)...");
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
        JMenuItem save = new JMenuItem("Save assembled program (.nes)...");
        save.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_S, menuKey));
        save.addActionListener(e -> saveAssembled());
        file.add(save);
        JMenuItem remove = new JMenuItem("Remove the cartridge");
        remove.addActionListener(e -> {
            lastSource = null;
            assembled = null;
            programSymbols.clear();
            insert(null, null, "");
        });
        file.add(remove);
        file.addSeparator();
        JMenu examples = new JMenu("Examples");
        JMenuItem jemu = new JMenuItem("JEMU NES - split screen, a sprite, a beep");
        jemu.addActionListener(e -> runExample());
        examples.add(jemu);
        examples.addSeparator();
        JMenuItem source = new JMenuItem("Save the source of JEMU NES (" + EXAMPLE + ")...");
        source.addActionListener(e -> AsmDialogs.saveResource(frame, EXAMPLE_RESOURCE, EXAMPLE,
                new File(prefs.get(PREF_DIR, System.getProperty("user.home")))));
        examples.add(source);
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
            Nes n = nes;
            synchronized (n) {
                n.reset();
            }
        });
        machine.add(reset);
        JMenuItem power = new JMenuItem("Switch off and on");
        power.addActionListener(e -> {
            Nes n = nes;
            synchronized (n) {
                n.powerOn();
            }
        });
        machine.add(power);
        JMenuItem hold = new JMenuItem("Hold the emulation / go on");
        hold.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0));
        hold.addActionListener(e -> paused = !paused);
        machine.add(hold);
        machine.addSeparator();
        ButtonGroup tv = new ButtonGroup();
        boolean pal = nes.isPal();
        JRadioButtonMenuItem ntsc = new JRadioButtonMenuItem("NTSC (60 Hz, USA/Japan)", !pal);
        ntsc.addActionListener(e -> setPal(false));
        JRadioButtonMenuItem palItem = new JRadioButtonMenuItem("PAL (50 Hz, Europe)", pal);
        palItem.addActionListener(e -> setPal(true));
        tv.add(ntsc);
        tv.add(palItem);
        machine.add(ntsc);
        machine.add(palItem);
        JCheckBoxMenuItem overscan = new JCheckBoxMenuItem("Hide the top and bottom 8 lines (as a TV did)", hideOverscan);
        overscan.addActionListener(e -> {
            hideOverscan = overscan.isSelected();
            prefs.putBoolean(PREF_OVERSCAN, hideOverscan);
            screen.repaint();
        });
        machine.add(overscan);
        machine.addSeparator();
        ButtonGroup speed = new ButtonGroup();
        JRadioButtonMenuItem real = new JRadioButtonMenuItem("Real speed", !fullSpeed);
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
        JMenuItem debuggerItem = new JMenuItem("Debugger (code, registers, memory, PPU, APU)");
        debuggerItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_D, menuKey));
        debuggerItem.addActionListener(e -> showDebugger());
        debug.add(debuggerItem);
        JMenuItem stop = new JMenuItem("Pause here and show the debugger");
        stop.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_B, menuKey));
        stop.addActionListener(e -> {
            Nes n = nes;
            synchronized (n) {
                n.getDebugger().pause();
            }
            showDebugger();
        });
        debug.add(stop);
        bar.add(debug);

        JMenu help = new JMenu("Help");
        JMenuItem controls = new JMenuItem("Joypads and programs");
        controls.addActionListener(e -> showHelp());
        help.add(controls);
        bar.add(help);
        return bar;
    }

    private void showHelp() {
        JTextArea text = new JTextArea("""
                Joypad 1:  arrow keys, X = A, Z (or Y) = B,
                           Enter = Start, Space or Shift = Select
                Joypad 2:  W A S D, G = A, F = B, T = Start, R = Select
                F12 = reset, F5 holds the emulation.

                Cartridges: .nes files (iNES and NES 2.0) with the mappers
                NROM, MMC1, UxROM, CNROM, MMC3, AxROM, Color Dreams and GxROM -
                most of the NES's games. Battery-backed RAM is kept in a
                .sav file next to the .nes file.

                Programs in 6502 assembler (.asm) start at * = $C000 (or $8000)
                and end with the vectors at $FFFA (NMI, RESET, IRQ); the
                registers PPUCTRL, PPUMASK, PPUSTATUS, OAMDMA, JOY1, SQ1_VOL ...
                are known by name. JEmu makes an NROM cartridge with 8 KB of
                CHR RAM from it: the program writes its own tiles. See JEMU
                NES under File > Examples; Cmd/Ctrl+R assembles again.""");
        text.setEditable(false);
        text.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 13));
        JOptionPane.showMessageDialog(frame, text, "NES", JOptionPane.INFORMATION_MESSAGE);
    }

    private void setFullSpeed(boolean full) {
        fullSpeed = full;
        prefs.putBoolean(PREF_FULL, full);
        nes.readSamples(samples, samples.length);
    }

    /** A different TV standard is a different console: the cartridge goes into the new one. */
    private void setPal(boolean pal) {
        prefs.putBoolean(PREF_PAL, pal);
        if (pal == nes.isPal()) {
            return;
        }
        saveBattery();
        if (debuggerWindow != null) {
            debuggerWindow.dispose();
            debuggerWindow = null;
        }
        Nes n = new Nes(pal);
        if (cartridgeImage != null) {
            n.insert(Cartridge.read(cartridgeImage));
            loadBattery(n);
        }
        nes = n;
    }

    // ------------------------------------------------------------------
    // joypads
    // ------------------------------------------------------------------

    private boolean key(KeyEvent e) {
        if (!frame.isActive() || e.isMetaDown() || e.isControlDown()
                || (e.getID() != KeyEvent.KEY_PRESSED && e.getID() != KeyEvent.KEY_RELEASED)) {
            return false;
        }
        boolean down = e.getID() == KeyEvent.KEY_PRESSED;
        int pad = 1;
        Button b;
        switch (e.getKeyCode()) {
            case KeyEvent.VK_UP -> b = Button.UP;
            case KeyEvent.VK_DOWN -> b = Button.DOWN;
            case KeyEvent.VK_LEFT -> b = Button.LEFT;
            case KeyEvent.VK_RIGHT -> b = Button.RIGHT;
            case KeyEvent.VK_X -> b = Button.A;
            case KeyEvent.VK_Z, KeyEvent.VK_Y -> b = Button.B;
            case KeyEvent.VK_ENTER -> b = Button.START;
            case KeyEvent.VK_SPACE, KeyEvent.VK_SHIFT -> b = Button.SELECT;
            default -> {
                pad = 2;
                b = switch (e.getKeyCode()) {
                    case KeyEvent.VK_W -> Button.UP;
                    case KeyEvent.VK_S -> Button.DOWN;
                    case KeyEvent.VK_A -> Button.LEFT;
                    case KeyEvent.VK_D -> Button.RIGHT;
                    case KeyEvent.VK_G -> Button.A;
                    case KeyEvent.VK_F -> Button.B;
                    case KeyEvent.VK_T -> Button.START;
                    case KeyEvent.VK_R -> Button.SELECT;
                    default -> null;
                };
            }
        }
        if (b == null) {
            return false;
        }
        nes.setButton(pad, b, down);
        return true;
    }

    // ------------------------------------------------------------------
    // cartridges and programs
    // ------------------------------------------------------------------

    private void chooseCartridge() {
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setFileFilter(new FileNameExtensionFilter("NES cartridges and programs (*.nes, *.asm)",
                "nes", "asm", "s", "a65", "src"));
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = chooser.getSelectedFile();
        prefs.put(PREF_DIR, f.getParent());
        loadFile(f);
    }

    private void loadFile(File f) {
        try {
            if (AsmDialogs.isSource(f)) {
                lastSource = f;
                assembleAndRun(Files.readString(f.toPath(), StandardCharsets.ISO_8859_1), f.getName());
            } else {
                lastSource = null;
                assembled = null;
                programSymbols.clear();
                insert(Files.readAllBytes(f.toPath()), f, f.getName());
            }
        } catch (IOException | RuntimeException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot load " + f.getName() + ":\n" + ex.getMessage(),
                    "NES", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void assembleAndRun(String source, String name) {
        M6502Asm.Result r = M6502Asm.assemble(source, name, MACHINE_SYMBOLS);
        if (!r.isOk()) {
            AsmDialogs.showProblems(frame, r, name);
            return;
        }
        if (r.getStart() < 0x8000 || r.get(0xFFFC) < 0) {
            JOptionPane.showMessageDialog(frame, "An NES program lies at $8000-$FFFF (or $C000-$FFFF) and ends\n"
                    + "with the vectors at $FFFA: .word NMI, RESET, IRQ (see the example JEMU NES).",
                    "Errors in " + name, JOptionPane.ERROR_MESSAGE);
            return;
        }
        programSymbols.clear();
        r.addTo(programSymbols);
        assembled = Cartridge.fromProgram(r::get, r.getStart());
        insert(assembled, null, name);
    }

    /** Puts a cartridge in (null = none) and switches the console on. */
    private void insert(byte[] image, File file, String name) {
        Cartridge cart = image == null ? null : Cartridge.read(image);
        saveBattery();
        Nes n = nes;
        synchronized (n) {
            n.insert(cart);
            n.releaseAll();
        }
        cartridgeImage = image;
        cartridgeFile = file;
        cartridgeName = name;
        loadBattery(n);
        paused = false;
        screen.requestFocusInWindow();
    }

    private File saveFile() {
        if (cartridgeFile == null) {
            return null;
        }
        String base = cartridgeFile.getName().replaceFirst("\\.[^.]*$", "");
        return new File(cartridgeFile.getParentFile(), base + ".sav");
    }

    /** Battery-backed RAM from the .sav file next to the cartridge. */
    private void loadBattery(Nes n) {
        File sav = saveFile();
        Cartridge c = n.getCartridge();
        if (sav == null || c == null || !c.hasBattery() || !sav.isFile()) {
            return;
        }
        try {
            byte[] data = Files.readAllBytes(sav.toPath());
            byte[] ram = c.getMapper().getPrgRam();
            System.arraycopy(data, 0, ram, 0, Math.min(data.length, ram.length));
        } catch (IOException ex) {
            status.setText("Cannot read " + sav.getName() + ": " + ex.getMessage());
        }
    }

    private void saveBattery() {
        File sav = saveFile();
        Cartridge c = nes.getCartridge();
        if (sav == null || c == null || !c.hasBattery() || !c.getMapper().isPrgRamUsed()) {
            return;
        }
        try {
            Files.write(sav.toPath(), c.getMapper().getPrgRam());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot save " + sav.getName() + ":\n" + ex.getMessage(),
                    "NES", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void saveAssembled() {
        if (assembled == null) {
            JOptionPane.showMessageDialog(frame, "Assemble a program first (File > Insert, or an example).",
                    "Save", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String base = cartridgeName.replaceFirst("\\.[^.]*$", "");
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), base + ".nes"));
        if (chooser.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = chooser.getSelectedFile();
        try {
            Files.write(f.toPath(), assembled);
            prefs.put(PREF_DIR, f.getParent());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot write " + f.getName() + ":\n" + ex.getMessage(),
                    "Save", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void runExample() {
        try {
            lastSource = null;
            assembleAndRun(AsmDialogs.resourceText(EXAMPLE_RESOURCE), EXAMPLE);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, ex.getMessage(), "Examples", JOptionPane.ERROR_MESSAGE);
        }
    }

    // ------------------------------------------------------------------
    // debugger
    // ------------------------------------------------------------------

    private M6502DebuggerWindow debuggerWindow;

    private void showDebugger() {
        if (debuggerWindow == null) {
            Nes n = nes;
            debuggerWindow = new M6502DebuggerWindow("JEmu - NES Debugger (2A03)", new M6502DebuggerWindow.Target() {
                @Override
                public Object lock() {
                    return n;
                }

                @Override
                public MOS6502 cpu() {
                    return n.getCpu();
                }

                @Override
                public M6502Debugger debugger() {
                    return n.getDebugger();
                }

                @Override
                public int peek(int address) {
                    return n.peek(address);
                }

                @Override
                public void poke(int address, int value) {
                    n.poke(address, value);
                }

                @Override
                public void step() {
                    n.debugStep();
                }

                @Override
                public long cycles() {
                    return n.getCycles();
                }

                @Override
                public String state() {
                    return n.debugState();
                }
            }, programSymbols);
        }
        debuggerWindow.setVisible(true);
        debuggerWindow.toFront();
    }

    // ------------------------------------------------------------------
    // running
    // ------------------------------------------------------------------

    private void openAudio() {
        try {
            AudioFormat format = new AudioFormat(NesApu.SAMPLE_RATE, 16, 1, true, false);
            SourceDataLine line = AudioSystem.getSourceDataLine(format);
            line.open(format, NesApu.SAMPLE_RATE * 2 / 5);
            line.start();
            audio = line;
        } catch (Exception | LinkageError ex) {
            audio = null;
        }
    }

    private void playAudio(Nes n) {
        int count = n.readSamples(samples, samples.length);
        SourceDataLine line = audio;
        if (line == null || !soundOn || fullSpeed || count == 0) {
            return;
        }
        for (int i = 0; i < count; i++) {
            audioBytes[2 * i] = (byte) samples[i];
            audioBytes[2 * i + 1] = (byte) (samples[i] >> 8);
        }
        int bytes = Math.min(2 * count, line.available() & ~1);
        if (bytes > 0) {
            line.write(audioBytes, 0, bytes);
        }
    }

    /** The emulation thread: one frame at a time, 60.1 or 50 a second (or as fast as possible). */
    private void work() {
        openAudio();
        long next = System.nanoTime();
        while (!closed) {
            Nes n = nes;
            if (paused || n.getDebugger().isPaused()) {
                sleep(10);
                next = System.nanoTime();
                continue;
            }
            synchronized (n) {
                n.runFrame();
            }
            synchronized (this) {
                framesRun++;
            }
            playAudio(n);
            if (fullSpeed) {
                Thread.yield();
                next = System.nanoTime();
            } else {
                next += (long) (1e9 / n.getFrameRate());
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

    private void refresh() {
        Nes n = nes;
        boolean held = n.getDebugger().isPaused();
        int[] pic = held ? n.getCurrentScreen() : n.getPicture();
        image.setRGB(0, 0, NesPpu.WIDTH, NesPpu.HEIGHT, pic, 0, NesPpu.WIDTH);
        screen.repaint();
        long t = System.nanoTime();
        if (t - framesAt > 500_000_000L) {
            synchronized (this) {
                fps = framesRun / ((t - framesAt) / 1e9);
                framesRun = 0;
            }
            framesAt = t;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(cartridgeName.isEmpty() ? "No cartridge" : cartridgeName);
        if (n.getCartridge() != null) {
            sb.append(" - ").append(n.getMapper().name());
        }
        sb.append(n.isPal() ? " - PAL" : " - NTSC");
        if (held) {
            sb.append(" - stopped in the debugger (F5 there runs on)");
        } else if (paused) {
            sb.append(" - held (F5 goes on)");
        } else {
            sb.append(String.format(Locale.ROOT, " - %.0f frames/s", fps));
        }
        status.setText(sb.toString());
    }

    private void close() {
        closed = true;
        saveBattery();
        focus.removeKeyEventDispatcher(dispatcher);
        if (debuggerWindow != null) {
            debuggerWindow.dispose();
        }
        timer.stop();
    }

    /** The TV picture, scaled to the window (8:7 pixels, as on a TV). */
    private class Screen extends JComponent {
        private static final long serialVersionUID = 1L;

        Screen() {
            setPreferredSize(new Dimension(NesPpu.WIDTH * 3 * 8 / 7, 224 * 3));
            setFocusable(true);
            setOpaque(true);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g;
            g2.setColor(Color.BLACK);
            g2.fillRect(0, 0, getWidth(), getHeight());
            int top = hideOverscan ? 8 : 0;
            int lines = NesPpu.HEIGHT - 2 * top;
            double pixelWidth = 8.0 / 7;
            double scale = Math.min(getWidth() / (NesPpu.WIDTH * pixelWidth), (double) getHeight() / lines);
            int w = (int) (NesPpu.WIDTH * pixelWidth * scale);
            int h = (int) (lines * scale);
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            int x = (getWidth() - w) / 2;
            int y = (getHeight() - h) / 2;
            g2.drawImage(image, x, y, x + w, y + h, 0, top, NesPpu.WIDTH, top + lines, null);
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            NesViewer v = new NesViewer();
            if (args.length > 0) {
                v.loadFile(new File(args[0]));
            } else {
                v.runExample();
            }
        });
    }
}
