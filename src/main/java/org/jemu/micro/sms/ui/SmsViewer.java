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
package org.jemu.micro.sms.ui;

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
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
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
import org.jemu.micro.sms.MasterSystem;
import org.jemu.micro.sms.MasterSystem.Button;
import org.jemu.micro.sms.Sn76489;
import org.jemu.micro.sms.SmsVdp;
import org.jemu.micro.z80.tools.Z80Asm;
import org.jemu.micro.z80.tools.Z80View;

/**
 * Window of the Sega Master System: the TV picture, two joypads on the
 * keyboard, cartridges (.sms) and programs in Z80 assembler. The console
 * starts the cartridge directly, as the export consoles without a built-in
 * game do; no Sega ROM is needed.
 */
public class SmsViewer {

    private static final String PREF_DIR = "smsDirectory";
    private static final String PREF_FULL = "smsFullSpeed";
    private static final String PREF_SOUND = "smsSound";
    private static final String PREF_PAL = "smsPal";
    private static final String EXAMPLE = "jemu.asm";
    private static final SymbolTable MACHINE_SYMBOLS = Z80Asm.machineSymbols("sms");

    private final Preferences prefs = Preferences.userNodeForPackage(SmsViewer.class);
    private final JFrame frame = new JFrame("JEmu - Sega Master System");
    private final Screen screen = new Screen();
    private final JLabel status = new JLabel(" ");
    private final BufferedImage image = new BufferedImage(SmsVdp.WIDTH, SmsVdp.HEIGHT, BufferedImage.TYPE_INT_RGB);
    private final Timer timer;
    private final Thread worker;
    private volatile MasterSystem sms;
    private volatile boolean closed;
    private volatile boolean paused;
    private volatile boolean fullSpeed;
    private volatile boolean soundOn;
    private SourceDataLine audio;
    private final short[] samples = new short[8192];
    private final byte[] audioBytes = new byte[2 * 8192];
    private final SymbolTable programSymbols = SymbolTable.over(MACHINE_SYMBOLS);
    private byte[] cartridge;
    private byte[] assembled;
    private File lastSource;
    private String cartridgeName = "";
    private long framesRun;
    private long framesAt = System.nanoTime();
    private double fps;
    private final KeyboardFocusManager focus = KeyboardFocusManager.getCurrentKeyboardFocusManager();
    private final java.awt.KeyEventDispatcher dispatcher = this::key;

    public SmsViewer() {
        fullSpeed = prefs.getBoolean(PREF_FULL, false);
        soundOn = prefs.getBoolean(PREF_SOUND, true);
        sms = new MasterSystem(prefs.getBoolean(PREF_PAL, false));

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
        worker = new Thread(this::work, "Master System");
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
        JMenuItem open = new JMenuItem("Insert cartridge or program (.sms, .bin, .asm)...");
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
        JMenuItem save = new JMenuItem("Save assembled program (.sms)...");
        save.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_S, menuKey));
        save.addActionListener(e -> saveAssembled());
        file.add(save);
        JMenuItem remove = new JMenuItem("Remove the cartridge");
        remove.addActionListener(e -> {
            lastSource = null;
            assembled = null;
            programSymbols.clear();
            insert(null, "");
        });
        file.add(remove);
        file.addSeparator();
        JMenu examples = new JMenu("Examples");
        JMenuItem jemu = new JMenuItem("JEMU MASTER SYSTEM - scrolling, a sprite, a beep");
        jemu.addActionListener(e -> runExample());
        examples.add(jemu);
        examples.addSeparator();
        JMenuItem source = new JMenuItem("Save the source of JEMU MASTER SYSTEM (" + EXAMPLE + ")...");
        source.addActionListener(e -> saveSource());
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
            MasterSystem m = sms;
            synchronized (m) {
                m.reset();
            }
        });
        machine.add(reset);
        JMenuItem pauseButton = new JMenuItem("Pause button of the console (P)");
        pauseButton.addActionListener(e -> pressPause());
        machine.add(pauseButton);
        JMenuItem hold = new JMenuItem("Hold the emulation / go on");
        hold.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0));
        hold.addActionListener(e -> paused = !paused);
        machine.add(hold);
        machine.addSeparator();
        ButtonGroup tv = new ButtonGroup();
        boolean pal = sms.isPal();
        JRadioButtonMenuItem ntsc = new JRadioButtonMenuItem("NTSC (60 Hz, USA/Japan)", !pal);
        ntsc.addActionListener(e -> setPal(false));
        JRadioButtonMenuItem palItem = new JRadioButtonMenuItem("PAL (50 Hz, Europe)", pal);
        palItem.addActionListener(e -> setPal(true));
        tv.add(ntsc);
        tv.add(palItem);
        machine.add(ntsc);
        machine.add(palItem);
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
        JMenuItem debuggerItem = new JMenuItem("Debugger (code, registers, memory, VDP)");
        debuggerItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_D, menuKey));
        debuggerItem.addActionListener(e -> showDebugger());
        debug.add(debuggerItem);
        JMenuItem stop = new JMenuItem("Pause here and show the debugger");
        stop.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_B, menuKey));
        stop.addActionListener(e -> {
            MasterSystem m = sms;
            synchronized (m) {
                m.getDebugger().pause();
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
                Joypad 1:  arrow keys, Z or Y = button 1, X = button 2
                Joypad 2:  W A S D, F = button 1, G = button 2
                Console:   P or Enter = pause button, F12 = reset
                F5 holds the emulation.

                Cartridges: .sms or .bin images (Sega mapper, Codemasters
                mapper detected by its header). JEmu has no BIOS: the
                cartridge starts at once, as on the export consoles.

                Programs in Z80 assembler (.asm) start at ORG 0 (DI, IM 1,
                the interrupt handler at 38H, the pause button's NMI at 66H)
                and may end with the "TMR SEGA" header at 7FF0; File > Save
                assembled program fills in its checksum. The names RAM and
                MAPPER_SLOT0..2 are known. See JEMU MASTER SYSTEM under
                File > Examples; Cmd/Ctrl+R assembles again.""");
        text.setEditable(false);
        text.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 13));
        JOptionPane.showMessageDialog(frame, text, "Master System", JOptionPane.INFORMATION_MESSAGE);
    }

    private void setFullSpeed(boolean full) {
        fullSpeed = full;
        prefs.putBoolean(PREF_FULL, full);
        sms.readSamples(samples, samples.length);
    }

    /** A different TV standard is a different console: the cartridge goes into the new one. */
    private void setPal(boolean pal) {
        prefs.putBoolean(PREF_PAL, pal);
        if (pal == sms.isPal()) {
            return;
        }
        if (debuggerWindow != null) {
            debuggerWindow.dispose();
            debuggerWindow = null;
        }
        MasterSystem m = new MasterSystem(pal);
        if (cartridge != null) {
            m.insert(cartridge);
            m.reset();
        }
        sms = m;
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
            case KeyEvent.VK_Z, KeyEvent.VK_Y -> b = Button.BUTTON_1;
            case KeyEvent.VK_X -> b = Button.BUTTON_2;
            case KeyEvent.VK_W -> {
                pad = 2;
                b = Button.UP;
            }
            case KeyEvent.VK_S -> {
                pad = 2;
                b = Button.DOWN;
            }
            case KeyEvent.VK_A -> {
                pad = 2;
                b = Button.LEFT;
            }
            case KeyEvent.VK_D -> {
                pad = 2;
                b = Button.RIGHT;
            }
            case KeyEvent.VK_F -> {
                pad = 2;
                b = Button.BUTTON_1;
            }
            case KeyEvent.VK_G -> {
                pad = 2;
                b = Button.BUTTON_2;
            }
            case KeyEvent.VK_P, KeyEvent.VK_ENTER -> {
                if (down) {
                    pressPause();
                }
                return true;
            }
            default -> {
                return false;
            }
        }
        sms.setButton(pad, b, down);
        return true;
    }

    private void pressPause() {
        MasterSystem m = sms;
        synchronized (m) {
            m.pause();
        }
    }

    // ------------------------------------------------------------------
    // cartridges and programs
    // ------------------------------------------------------------------

    private void chooseCartridge() {
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setFileFilter(new FileNameExtensionFilter("Master System cartridges and programs (*.sms, *.bin, *.asm)",
                "sms", "bin", "asm", "s", "z80"));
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
            if (name.endsWith(".asm") || name.endsWith(".s") || name.endsWith(".z80")) {
                lastSource = f;
                assembleAndRun(Files.readString(f.toPath(), StandardCharsets.ISO_8859_1), f.getName());
            } else {
                lastSource = null;
                assembled = null;
                programSymbols.clear();
                insert(Files.readAllBytes(f.toPath()), f.getName());
            }
        } catch (IOException | RuntimeException ex) {
            JOptionPane.showMessageDialog(frame, "Cannot load " + f.getName() + ":\n" + ex.getMessage(),
                    "Master System", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void assembleAndRun(String source, String name) {
        AsmResult r = Z80Asm.assemble(source, name, MACHINE_SYMBOLS);
        if (r.isOk() && r.getStart() != 0) {
            JOptionPane.showMessageDialog(frame, "A Master System cartridge starts at address 0: use ORG 0\n"
                    + "(see the example JEMU MASTER SYSTEM).", "Errors in " + name, JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (!r.isOk()) {
            JTextArea text = new JTextArea(r.describeProblems(), 12, 60);
            text.setEditable(false);
            JOptionPane.showMessageDialog(frame, new JScrollPane(text), "Errors in " + name,
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        byte[] bytes = r.getBytes();
        MasterSystem.fixChecksum(bytes);
        programSymbols.clear();
        for (Map.Entry<String, Integer> e : r.getAddressLabels().entrySet()) {
            programSymbols.put(e.getValue(), e.getKey(), null);
        }
        assembled = bytes;
        insert(bytes, name);
    }

    /** Puts a cartridge in (null = none) and resets the console. */
    private void insert(byte[] data, String name) {
        MasterSystem m = sms;
        synchronized (m) {
            m.insert(data == null ? new byte[] {(byte) 0xFF} : data);
            m.releaseAll();
            m.reset();
        }
        cartridge = data;
        cartridgeName = name;
        paused = false;
        screen.requestFocusInWindow();
    }

    private void saveAssembled() {
        if (assembled == null) {
            JOptionPane.showMessageDialog(frame, "Assemble a program first (File > Insert, or an example).",
                    "Save", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String base = cartridgeName.replaceFirst("\\.[^.]*$", "");
        JFileChooser chooser = new JFileChooser(prefs.get(PREF_DIR, System.getProperty("user.home")));
        chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), base + ".sms"));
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
        try (InputStream in = SmsViewer.class.getResourceAsStream("/sms-examples/" + EXAMPLE)) {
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
        try (InputStream in = SmsViewer.class.getResourceAsStream("/sms-examples/" + EXAMPLE)) {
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
            MasterSystem m = sms;
            debuggerWindow = new CpuDebuggerWindow("JEmu - Master System Debugger (Z80)", new CpuDebuggerWindow.Target() {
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
                    m.debugStep();
                }

                @Override
                public long cycles() {
                    return m.getCpu().getTStates();
                }

                @Override
                public String state() {
                    return m.debugState();
                }
            }, new Z80View(m.getCpu()), programSymbols);
        }
        debuggerWindow.setVisible(true);
        debuggerWindow.toFront();
    }

    // ------------------------------------------------------------------
    // running
    // ------------------------------------------------------------------

    private void openAudio() {
        try {
            AudioFormat format = new AudioFormat(Sn76489.SAMPLE_RATE, 16, 1, true, false);
            SourceDataLine line = AudioSystem.getSourceDataLine(format);
            line.open(format, Sn76489.SAMPLE_RATE * 2 / 5);
            line.start();
            audio = line;
        } catch (Exception | LinkageError ex) {
            audio = null;
        }
    }

    private void playAudio(MasterSystem m) {
        int n = m.readSamples(samples, samples.length);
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

    /** The emulation thread: one frame at a time, 60 or 50 a second (or as fast as possible). */
    private void work() {
        openAudio();
        long next = System.nanoTime();
        while (!closed) {
            MasterSystem m = sms;
            if (paused || m.getDebugger().isPaused()) {
                sleep(10);
                next = System.nanoTime();
                continue;
            }
            synchronized (m) {
                m.runFrame();
            }
            synchronized (this) {
                framesRun++;
            }
            playAudio(m);
            if (fullSpeed) {
                Thread.yield();
                next = System.nanoTime();
            } else {
                next += 1_000_000_000L * m.getLinesPerFrame() * MasterSystem.CYCLES_PER_LINE / m.getClock();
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

    /** Picture and status line (EDT). */
    private void refresh() {
        MasterSystem m = sms;
        boolean held = m.getDebugger().isPaused();
        int[] pic = held ? m.getCurrentScreen() : m.getPicture();
        image.setRGB(0, 0, SmsVdp.WIDTH, SmsVdp.HEIGHT, pic, 0, SmsVdp.WIDTH);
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
        sb.append(m.isPal() ? " - PAL" : " - NTSC");
        if (held) {
            sb.append(" - stopped in the debugger (F5 there runs on)");
        } else if (paused) {
            sb.append(" - held (F5 goes on)");
        } else {
            sb.append(String.format(" - %.0f frames/s", fps));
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

    /** The TV picture, scaled to the window. */
    private class Screen extends JComponent {
        private static final long serialVersionUID = 1L;

        Screen() {
            setPreferredSize(new Dimension(SmsVdp.WIDTH * 3, SmsVdp.HEIGHT * 3));
            setFocusable(true);
            setOpaque(true);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g;
            g2.setColor(Color.BLACK);
            g2.fillRect(0, 0, getWidth(), getHeight());
            double scale = Math.min((double) getWidth() / SmsVdp.WIDTH, (double) getHeight() / SmsVdp.HEIGHT);
            int w = (int) (SmsVdp.WIDTH * scale);
            int h = (int) (SmsVdp.HEIGHT * scale);
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g2.drawImage(image, (getWidth() - w) / 2, (getHeight() - h) / 2, w, h, null);
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            SmsViewer v = new SmsViewer();
            if (args.length > 0) {
                v.loadFile(new File(args[0]));
            } else {
                v.runExample();
            }
        });
    }
}
