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
package org.jemu.micro.busicom.ui;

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
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import org.jemu.micro.busicom.Busicom141PF;
import org.jemu.micro.busicom.Busicom141PF.Key;
import org.jemu.micro.busicom.Busicom141PF.PrintedLine;
import org.jemu.micro.busicom.Busicom141PF.Rounding;
import org.jemu.micro.busicom.PrinterSound;
import org.jemu.micro.i4004.tools.I4004Asm;
import org.jemu.micro.i4004.tools.I4004Symbols;

/**
 * The Busicom 141-PF on the screen: paper tape at the top, below it the
 * lamps, the two switches and the keyboard (the arrangement of the keys
 * follows the groups of the original, not its exact layout).
 * <p>
 * Mouse: press the keys, click the switch positions. Keyboard: digits,
 * {@code . , + - * / = Enter}, Backspace = CE, Esc/Delete = C,
 * D = diamond (subtotal), S = sign, X = EX, Q = square root, % ,
 * M = M+, N = M-, R = RM, K = CM, F = paper feed.
 *
 * @author peter
 */
public class BusicomViewer {

    private static final int FPS = 50;
    private static final String KEY_HELP =
            "Keys: 0-9 . + - * / = Enter, Backspace CE, Esc C, D \u25C7, S sign, X EX, Q \u221A, M M+, N M-, R RM, K CM, F feed";

    private static final Color CASE = new Color(196, 190, 176);
    private static final Color CASE_DARK = new Color(120, 116, 106);
    private static final Color PAPER = new Color(250, 248, 238);
    private static final Color INK = new Color(30, 30, 40);
    private static final Color RED_INK = new Color(196, 30, 30);
    private static final Color KEY_DIGIT = new Color(238, 234, 222);
    private static final Color KEY_FUNCTION = new Color(92, 98, 108);
    private static final Color KEY_CLEAR = new Color(178, 58, 46);
    private static final Color KEY_OPERATION = new Color(56, 60, 70);

    private final Busicom141PF calc;
    private final PrinterSound sound = new PrinterSound();
    private final java.util.prefs.Preferences prefs = java.util.prefs.Preferences.userNodeForPackage(BusicomViewer.class);
    private javax.sound.sampled.SourceDataLine audio;
    private boolean soundOn = prefs.getBoolean("busicomSound", true);
    private final short[] samples = new short[PrinterSound.SAMPLE_RATE / 2];
    private final byte[] audioBytes = new byte[PrinterSound.SAMPLE_RATE];
    private final JFrame frame = new JFrame("JEmu - Busicom 141-PF");
    private final Panel panel = new Panel();
    private final JLabel status = new JLabel(" ");
    private final Timer timer;
    private final KeyEventDispatcher keys = new Keys();
    private long lastNanos;
    private double targetCycles;
    private int scroll;                         // lines scrolled back on the paper

    /** Key rectangles on the panel. */
    private final Map<Key, Rectangle> keyRects = new EnumMap<>(Key.class);
    private final Map<Key, Color> keyColors = new EnumMap<>(Key.class);
    private final Map<Rectangle, Integer> pointRects = new HashMap<>();
    private final Map<Rectangle, Rounding> roundRects = new HashMap<>();
    private Rectangle feedRect;
    private Key mouseKey;
    private BusicomDebuggerWindow debugger;
    private I4004Symbols symbols = I4004Symbols.busicom();
    private java.io.File lastDirectory;

    public BusicomViewer(Busicom141PF calc) {
        this.calc = calc;
        calc.setPrintListener(line -> {
            this.scroll = 0;
            this.panel.repaint();
        });
        layoutKeys();
        this.timer = new Timer(1000 / FPS, e -> tick());
    }

    public static void main(String[] args) throws IOException {
        Busicom141PF calc = new Busicom141PF();
        SwingUtilities.invokeLater(() -> new BusicomViewer(calc).show());
    }

    private void show() {
        this.frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        this.frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                BusicomViewer.this.timer.stop();
                closeAudio();
                if (BusicomViewer.this.debugger != null) {
                    BusicomViewer.this.debugger.dispose();
                }
                KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(BusicomViewer.this.keys);
            }
        });
        this.frame.setJMenuBar(menu());
        this.frame.getContentPane().setBackground(CASE_DARK);
        this.frame.add(this.panel, BorderLayout.CENTER);
        this.status.setBorder(BorderFactory.createEmptyBorder(3, 8, 4, 8));
        this.status.setForeground(Color.WHITE);
        this.status.setText(KEY_HELP);
        this.status.setFont(this.status.getFont().deriveFont(11f));
        this.frame.add(this.status, BorderLayout.SOUTH);
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(this.keys);
        this.frame.pack();
        this.frame.setLocationRelativeTo(null);
        this.frame.setVisible(true);
        this.calc.setPrinterSound(this.sound);
        openAudio();
        this.lastNanos = System.nanoTime();
        this.targetCycles = this.calc.getCycles();
        this.timer.start();
    }

    /** Java Sound, 16-bit mono; without a sound device the printer stays silent. */
    private void openAudio() {
        try {
            javax.sound.sampled.AudioFormat format = new javax.sound.sampled.AudioFormat(PrinterSound.SAMPLE_RATE,
                    16, 1, true, false);
            javax.sound.sampled.SourceDataLine line = javax.sound.sampled.AudioSystem.getSourceDataLine(format);
            line.open(format, PrinterSound.SAMPLE_RATE * 2 / 5);
            line.start();
            byte[] silence = new byte[PrinterSound.SAMPLE_RATE * 2 / 20];   // 50 ms ahead against the timer's jitter
            line.write(silence, 0, silence.length);
            this.audio = line;
        }
        catch (Exception | LinkageError ex) {
            this.audio = null;
        }
        this.sound.render(this.calc.getCycles());
        this.sound.readSamples(this.samples, this.samples.length);
    }

    private void closeAudio() {
        javax.sound.sampled.SourceDataLine line = this.audio;
        this.audio = null;
        if (line != null) {
            line.stop();
            line.close();
        }
    }

    /** The printer's sound up to now to the sound card, without blocking. */
    private void playAudio() {
        this.sound.render(this.calc.getCycles());
        int n = this.sound.readSamples(this.samples, this.samples.length);
        javax.sound.sampled.SourceDataLine line = this.audio;
        if (line == null || !this.soundOn || n == 0) {
            return;
        }
        for (int i = 0; i < n; i++) {
            this.audioBytes[2 * i] = (byte)this.samples[i];
            this.audioBytes[2 * i + 1] = (byte)(this.samples[i] >> 8);
        }
        int bytes = Math.min(2 * n, line.available() & ~1);
        if (bytes > 0) {
            line.write(this.audioBytes, 0, bytes);
        }
    }

    private JMenuBar menu() {
        JMenu file = new JMenu("File");
        JMenuItem close = new JMenuItem("Close");
        close.setAccelerator(javax.swing.KeyStroke.getKeyStroke(KeyEvent.VK_W,
                Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
        close.addActionListener(e -> this.frame.dispose());
        file.add(close);
        JMenu paper = new JMenu("Paper");
        JMenuItem copy = new JMenuItem("Copy text");
        copy.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(this.calc.toString()), null));
        paper.add(copy);
        JMenuItem tear = new JMenuItem("Tear off");
        tear.addActionListener(e -> {
            this.calc.getPaper().clear();
            this.scroll = 0;
            this.panel.repaint();
        });
        paper.add(tear);
        paper.addSeparator();
        javax.swing.JCheckBoxMenuItem soundItem = new javax.swing.JCheckBoxMenuItem("Printer sound", this.soundOn);
        soundItem.addActionListener(e -> {
            this.soundOn = soundItem.isSelected();
            this.prefs.putBoolean("busicomSound", this.soundOn);
        });
        paper.add(soundItem);
        JMenu program = new JMenu("Program");
        JMenuItem load = new JMenuItem("Load program (.asm or .bin)...");
        load.setAccelerator(javax.swing.KeyStroke.getKeyStroke(KeyEvent.VK_O,
                Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
        load.addActionListener(e -> loadProgramFile());
        program.add(load);
        JMenuItem example = new JMenuItem("Example: Zahlenraten (guess a number 0-99)");
        example.addActionListener(e -> loadExample("/i4004/zahlenraten.asm", "Zahlenraten"));
        program.add(example);
        JMenuItem mastermind = new JMenuItem("Example: Mastermind (4 digits 1-6, 10 tries)");
        mastermind.addActionListener(e -> loadExample("/i4004/mastermind.asm", "Mastermind"));
        program.add(mastermind);
        program.addSeparator();
        JMenuItem original = new JMenuItem("Busicom 141-PF (original program)");
        original.addActionListener(e -> {
            try {
                load(Busicom141PF.loadRom(), I4004Symbols.busicom(), "Busicom 141-PF");
            }
            catch (IOException ex) {
                JOptionPane.showMessageDialog(this.frame, ex.getMessage(), "JEmu", JOptionPane.ERROR_MESSAGE);
            }
        });
        program.add(original);
        JMenu debug = new JMenu("Debug");
        JMenuItem debuggerItem = new JMenuItem("Debugger...");
        debuggerItem.setAccelerator(javax.swing.KeyStroke.getKeyStroke(KeyEvent.VK_D,
                Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
        debuggerItem.addActionListener(e -> showDebugger());
        debug.add(debuggerItem);
        JMenuItem pause = new JMenuItem("Pause / continue");
        pause.addActionListener(e -> {
            if (this.calc.isPaused()) {
                this.calc.resume();
            }
            else {
                this.calc.pause();
            }
        });
        debug.add(pause);
        JMenu help = new JMenu("Help");
        JMenuItem about = new JMenuItem("About the Busicom 141-PF");
        about.addActionListener(e -> JOptionPane.showMessageDialog(this.frame,
                "Busicom 141-PF (1971): the calculator the Intel 4004 was made for.\n"
                + "The emulated 4004 runs the original program (1280 bytes in five 4001 ROMs),\n"
                + "recovered by Tim McNerney and Fred Huettig with the Computer History Museum;\n"
                + "analysis by Barry and Brian Silverman, Tim McNerney and Lajos Kintli (4004.com).\n\n"
                + "Printing takes a turn of the drum per line (13 rows of 28 ms) - as in 1971.\n"
                + "Negative results are printed in red. After an overflow only C and CE work.\n"
                + "Reset everything: CM, C, EX.",
                "Busicom 141-PF", JOptionPane.INFORMATION_MESSAGE));
        help.add(about);
        JMenuBar bar = new JMenuBar();
        bar.add(file);
        bar.add(paper);
        bar.add(program);
        bar.add(debug);
        bar.add(help);
        return bar;
    }

    /** Runs the calculator up to the real time and repaints. */
    private void tick() {
        long now = System.nanoTime();
        double elapsed = Math.min((now - this.lastNanos) / 1e9, 0.25);
        this.lastNanos = now;
        if (this.calc.isPaused()) {
            this.targetCycles = this.calc.getCycles();          // no catching up after a pause
        }
        else {
            this.targetCycles = Math.max(this.targetCycles, this.calc.getCycles())
                    + elapsed * Busicom141PF.CYCLES_PER_SECOND;
            this.calc.runCycles((long)this.targetCycles - this.calc.getCycles());
        }
        playAudio();
        this.status.setText(this.calc.isPaused()
                ? String.format("PAUSED at 0x%03X (Debug menu / debugger window: F5 continues)", this.calc.getCpu().getPC())
                : KEY_HELP);
        this.panel.repaint();
    }

    /** A 4004 source (assembled) or a ROM image from a file. */
    private void loadProgramFile() {
        javax.swing.JFileChooser chooser = new javax.swing.JFileChooser(this.lastDirectory);
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(
                "4004 programs (*.asm, *.bin)", "asm", "a04", "src", "bin"));
        if (chooser.showOpenDialog(this.frame) != javax.swing.JFileChooser.APPROVE_OPTION) {
            return;
        }
        java.io.File file = chooser.getSelectedFile();
        this.lastDirectory = file.getParentFile();
        try {
            if (file.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".bin")) {
                byte[] image = java.nio.file.Files.readAllBytes(file.toPath());
                if (image.length > 4096) {
                    throw new IOException("more than 4096 bytes");
                }
                load(image, I4004Symbols.empty(), file.getName());
            }
            else {
                assembleAndLoad(java.nio.file.Files.readString(file.toPath()), file.getName());
            }
        }
        catch (IOException ex) {
            JOptionPane.showMessageDialog(this.frame, file + ":\n" + ex.getMessage(), "JEmu", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void loadExample(String resource, String name) {
        try (java.io.InputStream in = BusicomViewer.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException(resource + " not found");
            }
            assembleAndLoad(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8), name);
        }
        catch (IOException ex) {
            JOptionPane.showMessageDialog(this.frame, ex.getMessage(), "JEmu", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void assembleAndLoad(String source, String name) {
        I4004Asm.Result r = I4004Asm.assemble(source, name);
        if (!r.isOk()) {
            StringBuilder sb = new StringBuilder();
            r.getErrors().stream().limit(20).forEach(m -> sb.append(m).append('\n'));
            if (r.getErrors().size() > 20) {
                sb.append("... ").append(r.getErrors().size() - 20).append(" more\n");
            }
            javax.swing.JTextArea text = new javax.swing.JTextArea(sb.toString(), 12, 70);
            text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
            text.setEditable(false);
            JOptionPane.showMessageDialog(this.frame, new javax.swing.JScrollPane(text),
                    "Assembler errors - " + name, JOptionPane.ERROR_MESSAGE);
            return;
        }
        load(r.getImage(), r.toSymbols(), name);
    }

    /** New program: the calculator is switched off and on. */
    private void load(byte[] image, I4004Symbols programSymbols, String name) {
        this.calc.releaseAll();
        this.calc.loadProgram(image);
        this.targetCycles = this.calc.getCycles();
        this.symbols = programSymbols;
        if (this.debugger != null) {
            this.debugger.setSymbols(programSymbols);
        }
        this.frame.setTitle("JEmu - Busicom 141-PF" + (name.equals("Busicom 141-PF") ? "" : " - " + name));
        this.panel.repaint();
    }

    private void showDebugger() {
        if (this.debugger == null) {
            this.debugger = new BusicomDebuggerWindow(this.calc);
            this.debugger.setSymbols(this.symbols);
        }
        this.debugger.setVisible(true);
        this.debugger.toFront();
    }

    // ------------------------------------------------------------------
    // Layout
    // ------------------------------------------------------------------

    private static final int PAPER_HEIGHT = 300;
    private static final int KW = 58, KH = 44, GAP = 8;
    private static final int KEYS_TOP = PAPER_HEIGHT + 120;
    private static final int LEFT = 28;

    private void layoutKeys() {
        Object[][] grid = {
            // column 0-1: memory and functions, 2-4: digits, 5: operations, 6: =
            {Key.CM, Key.RM, Key.C, Key.CE, Key.TRIPLE_ZERO, Key.DIAMOND, null},
            {Key.M_MINUS, Key.M_PLUS, Key.D7, Key.D8, Key.D9, Key.DIVIDE, null},
            {Key.M_EQUALS_MINUS, Key.M_EQUALS_PLUS, Key.D4, Key.D5, Key.D6, Key.MULTIPLY, Key.EQUALS},
            {Key.SQRT, Key.PERCENT, Key.D1, Key.D2, Key.D3, Key.MINUS, null},
            {Key.SIGN, Key.EX, Key.D0, Key.DOUBLE_ZERO, Key.POINT, Key.PLUS, null},
        };
        for (int r = 0; r < grid.length; r++) {
            for (int c = 0; c < grid[r].length; c++) {
                Key key = (Key)grid[r][c];
                if (key == null) {
                    continue;
                }
                int x = LEFT + c * (KW + GAP) + (c >= 2 ? 18 : 0) + (c >= 5 ? 18 : 0);
                int y = KEYS_TOP + r * (KH + GAP);
                int h = key == Key.EQUALS ? 3 * KH + 2 * GAP : key == Key.PLUS ? KH : KH;
                this.keyRects.put(key, new Rectangle(x, y, KW, h));
                Color color = key.name().startsWith("D") && key.name().length() == 2 || key == Key.DOUBLE_ZERO
                        || key == Key.TRIPLE_ZERO || key == Key.POINT ? KEY_DIGIT
                        : key == Key.C || key == Key.CE ? KEY_CLEAR
                        : key.column() >= 2 && key.column() <= 3 ? KEY_OPERATION : KEY_FUNCTION;
                this.keyColors.put(key, color);
            }
        }
        // the second diamond key of the matrix has no own place: same function as the first
        int sx = LEFT + 6 * (KW + GAP) + 36;
        this.feedRect = new Rectangle(sx, KEYS_TOP, KW, KH);
        int[] points = {0, 1, 2, 3, 4, 5, 6, 8};
        for (int i = 0; i < points.length; i++) {
            this.pointRects.put(new Rectangle(LEFT + 70 + i * 30, PAPER_HEIGHT + 54, 26, 22), points[i]);
        }
        Rounding[] rounds = Rounding.values();
        for (int i = 0; i < rounds.length; i++) {
            this.roundRects.put(new Rectangle(LEFT + 400 + i * 44, PAPER_HEIGHT + 54, 40, 22), rounds[i]);
        }
    }

    private static String roundingLabel(Rounding r) {
        return switch (r) {
            case FLOATING -> "F";
            case ROUND -> "5/4";
            case TRUNCATE -> "↓";
        };
    }

    // ------------------------------------------------------------------
    // Drawing and mouse
    // ------------------------------------------------------------------

    private final class Panel extends JComponent {
        private static final long serialVersionUID = 1L;

        Panel() {
            MouseAdapter mouse = new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    press(e.getX(), e.getY());
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (BusicomViewer.this.mouseKey != null) {
                        BusicomViewer.this.calc.releaseKey(BusicomViewer.this.mouseKey);
                        BusicomViewer.this.mouseKey = null;
                    }
                    BusicomViewer.this.calc.setFeedButton(false);
                }

                @Override
                public void mouseWheelMoved(MouseWheelEvent e) {
                    if (e.getY() < PAPER_HEIGHT) {
                        int lines = BusicomViewer.this.calc.getPaper().size();
                        BusicomViewer.this.scroll = Math.max(0, Math.min(lines,
                                BusicomViewer.this.scroll - e.getWheelRotation()));
                        repaint();
                    }
                }
            };
            addMouseListener(mouse);
            addMouseWheelListener(mouse);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(LEFT * 2 + 7 * (KW + GAP) + 36 + 30, KEYS_TOP + 5 * (KH + GAP) + 24);
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D)g0;
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w = getWidth();
            g.setColor(CASE_DARK);
            g.fillRect(0, 0, w, getHeight());
            paintPaper(g, w);
            g.setPaint(new GradientPaint(0, PAPER_HEIGHT, CASE, 0, getHeight(), CASE.darker()));
            g.fillRoundRect(8, PAPER_HEIGHT - 4, w - 16, getHeight() - PAPER_HEIGHT - 4, 18, 18);
            paintPanelRow(g);
            for (Map.Entry<Key, Rectangle> e : BusicomViewer.this.keyRects.entrySet()) {
                paintKey(g, e.getValue(), e.getKey().label(), BusicomViewer.this.keyColors.get(e.getKey()),
                        BusicomViewer.this.calc.isPressed(e.getKey()));
            }
            paintKey(g, BusicomViewer.this.feedRect, "FEED", KEY_FUNCTION, false);
        }

        private void paintPaper(Graphics2D g, int w) {
            int paperWidth = 300;
            int px = (w - paperWidth) / 2;
            g.setColor(PAPER);
            g.fillRect(px, 0, paperWidth, PAPER_HEIGHT);
            g.setColor(PAPER.darker());
            g.drawLine(px, 0, px, PAPER_HEIGHT);
            g.drawLine(px + paperWidth, 0, px + paperWidth, PAPER_HEIGHT);
            Font font = new Font(Font.MONOSPACED, Font.BOLD, 15);
            g.setFont(font);
            FontMetrics fm = g.getFontMetrics();
            int cw = fm.charWidth('0');
            int lh = 20;
            List<PrintedLine> paper = new ArrayList<>(BusicomViewer.this.calc.getPaper());
            int y = PAPER_HEIGHT - 26;                     // last line just above the printer
            for (int i = paper.size() - 1 - BusicomViewer.this.scroll; i >= 0 && y > 0; i--, y -= lh) {
                PrintedLine line = paper.get(i);
                int x0 = px + (paperWidth - 18 * cw - 30) / 2;
                for (int col = 0; col < 18; col++) {
                    String s = line.cells()[col];
                    if (s == null) {
                        continue;
                    }
                    g.setColor(line.red()[col] ? RED_INK : INK);
                    int x = x0 + col * cw + (col >= 16 ? (col - 16) * 18 + 6 : 0);
                    g.drawString(s, x, y);
                }
            }
            // printer opening
            g.setColor(CASE_DARK.darker());
            g.fillRect(px - 20, PAPER_HEIGHT - 12, paperWidth + 40, 10);
        }

        private void paintPanelRow(Graphics2D g) {
            int y = PAPER_HEIGHT + 20;
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
            g.setColor(new Color(60, 58, 52));
            g.drawString("BUSICOM 141-PF", LEFT, y + 8);
            // lamps
            String[] names = {"MEMORY", "OVERFLOW", "MINUS"};
            boolean[] on = {BusicomViewer.this.calc.isMemoryLamp(), BusicomViewer.this.calc.isOverflowLamp(),
                BusicomViewer.this.calc.isMinusLamp()};
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));
            for (int i = 0; i < 3; i++) {
                int x = LEFT + 180 + i * 100;
                g.setColor(on[i] ? new Color(255, 70, 40) : new Color(110, 60, 50));
                g.fillOval(x, y - 6, 14, 14);
                g.setColor(Color.DARK_GRAY);
                g.drawOval(x, y - 6, 14, 14);
                g.drawString(names[i], x + 20, y + 5);
            }
            // switches
            int sy = PAPER_HEIGHT + 54;
            g.setColor(new Color(60, 58, 52));
            g.drawString("DECIMAL", LEFT, sy + 15);
            g.drawString("ROUND", LEFT + 350, sy + 15);
            for (Map.Entry<Rectangle, Integer> e : BusicomViewer.this.pointRects.entrySet()) {
                paintSwitch(g, e.getKey(), String.valueOf(e.getValue()),
                        e.getValue() == BusicomViewer.this.calc.getDigitPoint());
            }
            for (Map.Entry<Rectangle, Rounding> e : BusicomViewer.this.roundRects.entrySet()) {
                paintSwitch(g, e.getKey(), roundingLabel(e.getValue()),
                        e.getValue() == BusicomViewer.this.calc.getRounding());
            }
        }

        private void paintSwitch(Graphics2D g, Rectangle r, String label, boolean selected) {
            g.setColor(selected ? new Color(40, 44, 52) : new Color(222, 218, 206));
            g.fillRoundRect(r.x, r.y, r.width, r.height, 6, 6);
            g.setColor(Color.DARK_GRAY);
            g.drawRoundRect(r.x, r.y, r.width, r.height, 6, 6);
            g.setColor(selected ? Color.WHITE : Color.DARK_GRAY);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
            FontMetrics fm = g.getFontMetrics();
            g.drawString(label, r.x + (r.width - fm.stringWidth(label)) / 2, r.y + 16);
        }

        private void paintKey(Graphics2D g, Rectangle r, String label, Color color, boolean down) {
            int d = down ? 2 : 0;
            g.setColor(new Color(0, 0, 0, 70));
            g.fillRoundRect(r.x + 2, r.y + 3, r.width, r.height, 10, 10);
            g.setColor(down ? color.darker() : color);
            g.fillRoundRect(r.x + d, r.y + d, r.width, r.height, 10, 10);
            g.setColor(color.darker().darker());
            g.setStroke(new BasicStroke(1f));
            g.drawRoundRect(r.x + d, r.y + d, r.width, r.height, 10, 10);
            boolean light = color.getRed() + color.getGreen() + color.getBlue() > 450;
            g.setColor(light ? new Color(30, 30, 30) : Color.WHITE);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, label.length() > 2 ? 13 : 17));
            FontMetrics fm = g.getFontMetrics();
            g.drawString(label, r.x + d + (r.width - fm.stringWidth(label)) / 2,
                    r.y + d + (r.height + fm.getAscent() - fm.getDescent()) / 2);
        }
    }

    private void press(int x, int y) {
        for (Map.Entry<Key, Rectangle> e : this.keyRects.entrySet()) {
            if (e.getValue().contains(x, y)) {
                this.mouseKey = e.getKey();
                this.calc.pressKey(e.getKey());
                return;
            }
        }
        if (this.feedRect.contains(x, y)) {
            this.calc.setFeedButton(true);
            return;
        }
        for (Map.Entry<Rectangle, Integer> e : this.pointRects.entrySet()) {
            if (e.getKey().contains(x, y)) {
                this.calc.setDigitPoint(e.getValue());
            }
        }
        for (Map.Entry<Rectangle, Rounding> e : this.roundRects.entrySet()) {
            if (e.getKey().contains(x, y)) {
                this.calc.setRounding(e.getValue());
            }
        }
        this.panel.repaint();
    }

    /** The PC keyboard: held keys stay pressed on the calculator (no auto-repeat). */
    private final class Keys implements KeyEventDispatcher {
        private final Map<Integer, Key> down = new HashMap<>();

        @Override
        public boolean dispatchKeyEvent(KeyEvent e) {
            if (!BusicomViewer.this.frame.isFocused()) {
                return false;
            }
            if (e.getID() == KeyEvent.KEY_PRESSED && (e.isControlDown() || e.isMetaDown() || e.isAltDown())) {
                return false;           // menu shortcuts (Ctrl/Cmd+D)
            }
            if (e.getID() == KeyEvent.KEY_PRESSED) {
                if (e.getKeyCode() == KeyEvent.VK_F) {
                    BusicomViewer.this.calc.setFeedButton(true);
                    return true;
                }
                Key key = map(e);
                if (key != null && !this.down.containsKey(e.getKeyCode())) {
                    this.down.put(e.getKeyCode(), key);
                    BusicomViewer.this.calc.pressKey(key);
                }
                return key != null;
            }
            if (e.getID() == KeyEvent.KEY_RELEASED) {
                if (e.getKeyCode() == KeyEvent.VK_F) {
                    BusicomViewer.this.calc.setFeedButton(false);
                    return true;
                }
                Key key = this.down.remove(e.getKeyCode());
                if (key != null) {
                    BusicomViewer.this.calc.releaseKey(key);
                    return true;
                }
            }
            return false;
        }

        private Key map(KeyEvent e) {
            char ch = e.getKeyChar();
            if (ch >= '0' && ch <= '9') {
                return Key.digit(ch - '0');
            }
            switch (ch) {
                case '.': case ',': return Key.POINT;
                case '+': return Key.PLUS;
                case '-': return Key.MINUS;
                case '*': return Key.MULTIPLY;
                case '/': return Key.DIVIDE;
                case '=': return Key.EQUALS;
                case '%': return Key.PERCENT;
                default: break;
            }
            switch (e.getKeyCode()) {
                case KeyEvent.VK_ENTER: return Key.EQUALS;
                case KeyEvent.VK_BACK_SPACE: return Key.CE;
                case KeyEvent.VK_ESCAPE: case KeyEvent.VK_DELETE: return Key.C;
                case KeyEvent.VK_D: return Key.DIAMOND;
                case KeyEvent.VK_S: return Key.SIGN;
                case KeyEvent.VK_X: return Key.EX;
                case KeyEvent.VK_Q: return Key.SQRT;
                case KeyEvent.VK_M: return Key.M_PLUS;
                case KeyEvent.VK_N: return Key.M_MINUS;
                case KeyEvent.VK_R: return Key.RM;
                case KeyEvent.VK_K: return Key.CM;
                default: return null;
            }
        }
    }
}
