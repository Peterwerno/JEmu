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

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.Timer;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableColumn;

import org.jemu.micro.SyntaxErrorException;
import org.jemu.micro.busicom.Busicom141PF;
import org.jemu.micro.i4004.Intel4004;
import org.jemu.micro.i4004.Intel4004Debugger;
import org.jemu.micro.i4004.MCS4;

/**
 * Debugger for the Busicom 141-PF, built like the UC-2000 debugger:
 * disassembly with names and notes (resource busicom-141pf.sym), breakpoints
 * (click the BP column), run/pause (F5), step (F7), step over (F8), step out
 * (Shift+F8), run to cursor (F4); registers, RAM and ROM can be edited
 * (type into the cells; an instruction typed into the disassembly is
 * assembled). Also shows the shifters, the drum and the printer signals.
 *
 * @author peter
 */
public final class BusicomDebuggerWindow extends JFrame {

    private static final long serialVersionUID = 1L;

    private static final Font MONO = new Font(Font.MONOSPACED, Font.PLAIN, 13);
    private static final Color PC_ROW = new Color(0xFF, 0xF0, 0x9A);
    private static final Color BREAK_ROW = new Color(0xFF, 0xD0, 0xD0);
    private static final Color DATA_TEXT = new Color(0x40, 0x60, 0xA0);
    private static final Color OPERAND_TEXT = new Color(0xA0, 0xA0, 0xA0);
    private static final Color ERROR_RED = new Color(0xB0, 0x00, 0x00);
    private static final int ROWS = MCS4.ROM_SIZE;

    /** Names of the RAM registers in the Busicom program (RAM0 R0..R3, RAM1 R0..R3). */
    private static final String[] RAM_NAMES = {"KR keys", "WR work", "DR div", "RR result",
        "CR const", "SR subtot", "TR total", "MR memory"};

    private final transient Busicom141PF calc;
    private final transient Intel4004 cpu;
    private final transient MCS4 mcs4;
    private final transient Intel4004Debugger assembler = new Intel4004Debugger();

    private final CodeModel codeModel = new CodeModel();
    private final JTable codeTable = new JTable(this.codeModel);
    private final CpuModel cpuModel = new CpuModel();
    private final RegisterModel registerModel = new RegisterModel();
    private final RamModel ramModel = new RamModel();
    private final JLabel stackLabel = new JLabel();
    private final JLabel hardwareLabel = new JLabel();
    private final JLabel message = new JLabel(" ");
    private final JTextField gotoField = new JTextField(10);
    private final JCheckBox followPc = new JCheckBox("Follow PC", true);
    private final JButton runButton = new JButton();
    private final transient Timer refresher;

    // symbols: names, notes, data bytes; instruction starts from a linear sweep
    private final transient Map<Integer, String> names = new HashMap<>();
    private final transient Map<String, Integer> addresses = new HashMap<>();
    private final transient Map<Integer, String> notes = new HashMap<>();
    private final boolean[] data = new boolean[ROWS];
    private final boolean[] start = new boolean[ROWS];
    private int lastPc = -1;

    public BusicomDebuggerWindow(Busicom141PF calc) {
        super("JEmu - Busicom 141-PF Debugger (Intel 4004)");
        this.calc = calc;
        this.cpu = calc.getCpu();
        this.mcs4 = calc.getMcs4();
        setDefaultCloseOperation(JFrame.HIDE_ON_CLOSE);
        loadSymbols();
        sweep();

        add(toolbar(), BorderLayout.NORTH);
        JSplitPane right = new JSplitPane(JSplitPane.VERTICAL_SPLIT, registers(), ramView());
        right.setResizeWeight(0.5);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, codeView(), right);
        split.setResizeWeight(0.45);
        split.setDividerLocation(590);
        add(split, BorderLayout.CENTER);
        this.message.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
        add(this.message, BorderLayout.SOUTH);

        keys();
        calc.setBreakListener(pc -> {
            setVisible(true);
            toFront();
            info(String.format("Breakpoint at 0x%03X", pc));
            refresh(true);
        });
        setSize(1290, 860);
        setLocationByPlatform(true);
        this.refresher = new Timer(200, e -> {
            if (isVisible()) {
                refresh(false);
            }
        });
        this.refresher.start();
        refresh(true);
    }

    @Override
    public void dispose() {
        this.refresher.stop();
        super.dispose();
    }

    // ------------------------------------------------------------------
    // Symbols and instruction boundaries
    // ------------------------------------------------------------------

    private void loadSymbols() {
        try (InputStream in = BusicomDebuggerWindow.class.getResourceAsStream("/busicom-141pf.sym")) {
            if (in == null) {
                return;
            }
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                String note = null;
                int semi = line.indexOf(';');
                if (semi >= 0) {
                    note = line.substring(semi + 1).trim();
                    line = line.substring(0, semi);
                }
                String[] f = line.trim().split("\\s+");
                if (f.length < 2 || !f[0].startsWith("0x")) {
                    continue;
                }
                String[] range = f[0].split("-");
                int from = Integer.decode(range[0]);
                int to = range.length > 1 ? Integer.decode(range[1]) : from;
                int i = 1;
                if (f[i].equals("DATA")) {
                    for (int a = from; a <= to; a++) {
                        this.data[a] = true;
                    }
                    i++;
                }
                if (i < f.length && !f[i].equals("-")) {
                    this.names.put(from, f[i]);
                    this.addresses.put(f[i].toUpperCase(Locale.ROOT), from);
                }
                if (note != null && !note.isEmpty()) {
                    this.notes.put(from, note);
                }
            }
        }
        catch (IOException | RuntimeException ex) {
            // without symbols the debugger still works
        }
    }

    /** Which bytes start an instruction (linear from 0, the DATA ranges are skipped). */
    private void sweep() {
        java.util.Arrays.fill(this.start, false);
        int a = 0;
        while (a < ROWS) {
            if (this.data[a]) {
                a++;
                continue;
            }
            this.start[a] = true;
            a += Intel4004Debugger.instructionLength(this.mcs4.readRom(a));
        }
    }

    private boolean isOperand(int row) {
        return !this.start[row] && !this.data[row] && row != this.cpu.getPC();
    }

    // ------------------------------------------------------------------
    // Layout
    // ------------------------------------------------------------------

    private JComponent toolbar() {
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        this.runButton.addActionListener(e -> runOrPause());
        bar.add(this.runButton);
        bar.add(button("Step (F7)", e -> step()));
        bar.add(button("Step over (F8)", e -> stepOver()));
        bar.add(button("Step out (Shift+F8)", e -> stepOut()));
        bar.add(button("Run to cursor (F4)", e -> runToCursor()));
        bar.add(Box.createHorizontalStrut(12));
        bar.add(new JLabel("Address/name:"));
        this.gotoField.setFont(MONO);
        this.gotoField.addActionListener(e -> gotoAddress());
        bar.add(this.gotoField);
        bar.add(button("Go to", e -> gotoAddress()));
        bar.add(button("PC", e -> showRow(this.cpu.getPC(), true)));
        bar.add(this.followPc);
        bar.add(Box.createHorizontalStrut(12));
        bar.add(button("Clear breakpoints", e -> {
            this.calc.clearBreakpoints();
            this.codeTable.repaint();
        }));
        return bar;
    }

    private static JButton button(String label, java.awt.event.ActionListener action) {
        JButton b = new JButton(label);
        b.addActionListener(action);
        return b;
    }

    private JComponent codeView() {
        JTable t = this.codeTable;
        t.setFont(MONO);
        t.setRowHeight(18);
        t.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        t.setDefaultRenderer(Object.class, new CodeRenderer());
        t.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        t.setSurrendersFocusOnKeystroke(true);
        int[] widths = {22, 50, 34, 150, 290};
        for (int i = 0; i < widths.length; i++) {
            TableColumn c = t.getColumnModel().getColumn(i);
            c.setPreferredWidth(widths[i]);
            if (i < 3) {
                c.setMaxWidth(widths[i] + 30);
            }
        }
        t.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int row = t.rowAtPoint(e.getPoint());
                if (row >= 0 && t.columnAtPoint(e.getPoint()) == 0) {
                    BusicomDebuggerWindow.this.calc.toggleBreakpoint(row);
                    t.repaint();
                }
            }

            @Override
            public void mousePressed(MouseEvent e) {
                popup(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                popup(e);
            }

            private void popup(MouseEvent e) {
                if (!e.isPopupTrigger()) {
                    return;
                }
                int row = t.rowAtPoint(e.getPoint());
                if (row < 0) {
                    return;
                }
                t.setRowSelectionInterval(row, row);
                JPopupMenu menu = new JPopupMenu();
                JMenuItem bp = new JMenuItem("Toggle breakpoint");
                bp.addActionListener(a -> {
                    BusicomDebuggerWindow.this.calc.toggleBreakpoint(row);
                    t.repaint();
                });
                menu.add(bp);
                JMenuItem to = new JMenuItem("Run to here");
                to.addActionListener(a -> runToCursor());
                menu.add(to);
                JMenuItem pc = new JMenuItem("Set PC here");
                pc.addActionListener(a -> {
                    BusicomDebuggerWindow.this.cpu.setPC(row);
                    refresh(false);
                });
                menu.add(pc);
                menu.show(t, e.getX(), e.getY());
            }
        });
        JScrollPane scroll = new JScrollPane(t);
        scroll.setPreferredSize(new Dimension(600, 600));
        return scroll;
    }

    private JComponent registers() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));

        JTable cpuTable = smallTable(this.cpuModel);
        panel.add(titled("CPU (values hex, editable)", cpuTable, 2));

        this.stackLabel.setFont(MONO);
        this.stackLabel.setBorder(BorderFactory.createEmptyBorder(2, 6, 6, 6));
        JPanel stack = new JPanel(new BorderLayout());
        stack.add(this.stackLabel);
        stack.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.add(stack);

        JTable regs = smallTable(this.registerModel);
        regs.setDefaultRenderer(Object.class, centered());
        panel.add(titled("Index registers R0..R15 (pairs P0..P7 = R0R1 .. R14R15)", regs, 2));

        this.hardwareLabel.setFont(MONO.deriveFont(12f));
        this.hardwareLabel.setVerticalAlignment(SwingConstants.TOP);
        JPanel hw = new JPanel(new BorderLayout());
        hw.add(this.hardwareLabel);
        hw.setBorder(BorderFactory.createTitledBorder("Calculator hardware"));
        hw.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.add(hw);
        return new JScrollPane(panel);
    }

    private static DefaultTableCellRenderer centered() {
        return new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                    boolean focus, int row, int column) {
                Component c = super.getTableCellRendererComponent(table, value, selected, focus, row, column);
                setHorizontalAlignment(column == 0 ? SwingConstants.LEFT : SwingConstants.CENTER);
                return c;
            }
        };
    }

    private JComponent ramView() {
        JTable t = smallTable(this.ramModel);
        t.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        t.setDefaultRenderer(Object.class, centered());
        t.getColumnModel().getColumn(0).setPreferredWidth(150);
        for (int i = 1; i < this.ramModel.getColumnCount(); i++) {
            t.getColumnModel().getColumn(i).setPreferredWidth(i > 16 ? 30 : 24);
        }
        JScrollPane scroll = new JScrollPane(t);
        scroll.setBorder(BorderFactory.createTitledBorder(
                "RAM 4002 (CM-RAM0): characters 0..F (numbers: 0 = lowest digit), status S0..S3 (S0 sign, S1 point) - editable"));
        return scroll;
    }

    private static JTable smallTable(AbstractTableModel model) {
        JTable t = new JTable(model);
        t.setFont(MONO);
        t.setRowHeight(18);
        t.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        t.setSurrendersFocusOnKeystroke(true);
        t.getTableHeader().setFont(MONO.deriveFont(11f));
        return t;
    }

    private static JComponent titled(String title, JTable table, int rows) {
        JPanel p = new JPanel(new BorderLayout());
        p.add(table.getTableHeader(), BorderLayout.NORTH);
        p.add(table, BorderLayout.CENTER);
        p.setBorder(BorderFactory.createTitledBorder(title));
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, rows * 18 + 50));
        return p;
    }

    private void keys() {
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0), "run", this::runOrPause);
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_F6, 0), "pause", this::pause);
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_F7, 0), "step", this::step);
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_F8, 0), "over", this::stepOver);
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_F8, InputEvent.SHIFT_DOWN_MASK), "out", this::stepOut);
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_F4, 0), "cursor", this::runToCursor);
    }

    private void bind(KeyStroke key, String name, Runnable action) {
        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(key, name);
        getRootPane().getActionMap().put(name, new AbstractAction() {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(ActionEvent e) {
                action.run();
            }
        });
    }

    // ------------------------------------------------------------------
    // Actions
    // ------------------------------------------------------------------

    private void runOrPause() {
        if (this.calc.isPaused()) {
            this.calc.resume();
            info("Running");
            refresh(false);
        }
        else {
            pause();
        }
    }

    private void pause() {
        this.calc.pause();
        info(String.format("Paused at 0x%03X", this.cpu.getPC()));
        refresh(true);
    }

    private void step() {
        if (!this.calc.isPaused()) {
            pause();
            return;
        }
        try {
            this.calc.step();
            info(" ");
        }
        catch (IllegalStateException ex) {
            error(ex.getCause() != null ? ex.getCause().getMessage() : ex.getMessage());
        }
        refresh(true);
    }

    private void stepOver() {
        if (!this.calc.isPaused()) {
            pause();
            return;
        }
        if (this.calc.stepOver()) {
            info("Running to the instruction after the JMS ...");
        }
        refresh(true);
    }

    private void stepOut() {
        if (!this.calc.isPaused()) {
            pause();
            return;
        }
        this.calc.stepOut();
        info(String.format("Running to the return address 0x%03X ...", this.cpu.getStack(0)));
        refresh(true);
    }

    private void runToCursor() {
        int row = this.codeTable.getSelectedRow();
        if (row < 0) {
            error("Select the target line first");
            return;
        }
        this.calc.runTo(row);
        info(String.format("Running to 0x%03X ...", row));
        refresh(false);
    }

    private void gotoAddress() {
        String text = this.gotoField.getText().trim();
        Integer a = this.addresses.get(text.toUpperCase(Locale.ROOT));
        try {
            if (a == null) {
                a = parseHex(text, ROWS - 1);
            }
            showRow(a, true);
            info(" ");
        }
        catch (SyntaxErrorException ex) {
            error("Unknown name or address: " + text);
        }
    }

    private void showRow(int row, boolean select) {
        this.codeTable.scrollRectToVisible(this.codeTable.getCellRect(Math.min(row + 8, ROWS - 1), 0, true));
        this.codeTable.scrollRectToVisible(this.codeTable.getCellRect(Math.max(row - 8, 0), 0, true));
        if (select) {
            this.codeTable.setRowSelectionInterval(row, row);
        }
    }

    private void info(String text) {
        this.message.setForeground(Color.BLACK);
        this.message.setText(text);
    }

    private void error(String text) {
        this.message.setForeground(ERROR_RED);
        this.message.setText(text);
        Toolkit.getDefaultToolkit().beep();
    }

    private void refresh(boolean follow) {
        this.runButton.setText(this.calc.isPaused() ? "Run (F5)" : "Pause (F5)");
        int pc = this.cpu.getPC();
        if (follow && this.followPc.isSelected() && pc != this.lastPc && !this.codeTable.isEditing()) {
            showRow(pc, false);
        }
        this.lastPc = pc;
        this.codeTable.repaint();
        repaintTable(this.cpuModel);
        repaintTable(this.registerModel);
        repaintTable(this.ramModel);
        this.stackLabel.setText(String.format(
                "Stack: 0x%03X  0x%03X  0x%03X   (newest first, a ring of 3)",
                this.cpu.getStack(0), this.cpu.getStack(1), this.cpu.getStack(2)));
        this.hardwareLabel.setText(hardware());
    }

    private String hardware() {
        Busicom141PF c = this.calc;
        int ctl = c.getPrinterControl();
        int keys = c.getKeyShifter();
        int column = Integer.numberOfTrailingZeros(~keys & 0x3FF);
        return "<html>"
                + String.format("Drum row %2d %s &nbsp; TEST %d (%s) &nbsp; cycles %,d<br>", c.getDrumRow(),
                        c.isDrumIndex() ? "INDEX" : "&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;", this.cpu.getTestPin() ? 1 : 0,
                        this.cpu.getTestPin() ? "between rows" : "row under the hammers", this.cpu.getCycles())
                + String.format("Keyboard shifter %s &nbsp; column %s<br>", bits(keys, 10),
                        column < 10 ? String.valueOf(column) : "-")
                + String.format("Hammer shifter %s<br>", bits(c.getHammerShifter(), 20))
                + String.format("RAM0 port (printer) %s: %s%s%s<br>", bits(ctl, 4),
                        (ctl & 1) != 0 ? "red " : "", (ctl & 2) != 0 ? "FIRE " : "", (ctl & 8) != 0 ? "ADVANCE" : "")
                + String.format("RAM1 port (lamps) %s: %s%s%s<br>", bits(c.getLamps(), 4),
                        c.isMemoryLamp() ? "memory " : "", c.isOverflowLamp() ? "overflow " : "",
                        c.isMinusLamp() ? "minus" : "")
                + String.format("ROM0 port %s &nbsp; (bit 0 key clock, 1 data, 2 hammer clock)", bits(this.mcs4.getRomPort(0), 4))
                + "</html>";
    }

    private static String bits(int value, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = n - 1; i >= 0; i--) {
            sb.append((value >> i) & 1);
        }
        return sb.toString();
    }

    private static void repaintTable(AbstractTableModel model) {
        model.fireTableRowsUpdated(0, Math.max(0, model.getRowCount() - 1));
    }

    private static int parseHex(Object value, int max) throws SyntaxErrorException {
        String t = String.valueOf(value).trim();
        if (t.startsWith("$")) {
            t = t.substring(1);
        }
        else if (t.toLowerCase(Locale.ROOT).startsWith("0x")) {
            t = t.substring(2);
        }
        int v;
        try {
            v = Integer.parseInt(t, 16);
        }
        catch (NumberFormatException ex) {
            throw new SyntaxErrorException(t + " is not a hex number");
        }
        if (v < 0 || v > max) {
            throw new SyntaxErrorException(String.format("value 0..0x%X expected", max));
        }
        return v;
    }

    // ------------------------------------------------------------------
    // Disassembly
    // ------------------------------------------------------------------

    private final class CodeModel extends AbstractTableModel {
        private static final long serialVersionUID = 1L;
        private final String[] columns = {"BP", "Addr", "Byte", "Instruction (type to assemble)", "Note"};

        @Override
        public int getRowCount() {
            return ROWS;
        }

        @Override
        public int getColumnCount() {
            return this.columns.length;
        }

        @Override
        public String getColumnName(int column) {
            return this.columns[column];
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return column == 2 || column == 3;
        }

        @Override
        public Object getValueAt(int row, int column) {
            BusicomDebuggerWindow w = BusicomDebuggerWindow.this;
            int op = w.mcs4.readRom(row);
            switch (column) {
                case 0:
                    return w.calc.isBreakpoint(row) ? "●" : "";
                case 1:
                    return String.format("%03X", row);
                case 2:
                    return String.format("%02X", op);
                case 3:
                    if (w.data[row]) {
                        return String.format("DB $%02X", op);
                    }
                    if (w.isOperand(row)) {
                        return "";
                    }
                    return Intel4004Debugger.disassemble(row, op, w.mcs4.readRom(row + 1));
                default:
                    StringBuilder note = new StringBuilder();
                    String name = w.names.get(row);
                    if (name != null) {
                        note.append(name).append(':');
                    }
                    String n = w.notes.get(row);
                    if (n != null) {
                        note.append(note.length() > 0 ? "  " : "").append(n);
                    }
                    if (note.length() == 0 && !w.data[row] && w.start[row]) {
                        note.append(target(row, op));
                    }
                    return note.toString();
            }
        }

        /** For jumps and calls: the name of the target. */
        private String target(int row, int op) {
            int hi = op >> 4;
            int t;
            if (hi == 4 || hi == 5) {
                t = (op & 0xF) << 8 | BusicomDebuggerWindow.this.mcs4.readRom(row + 1);
            }
            else if (hi == 1 || hi == 7) {
                t = ((row + 2) & 0xF00) | BusicomDebuggerWindow.this.mcs4.readRom(row + 1);
            }
            else {
                return "";
            }
            String name = BusicomDebuggerWindow.this.names.get(t);
            return name == null ? "" : "→ " + name;
        }

        @Override
        public void setValueAt(Object value, int row, int column) {
            BusicomDebuggerWindow w = BusicomDebuggerWindow.this;
            try {
                byte[] code;
                if (column == 2) {
                    code = new byte[] {(byte)parseHex(value, 0xFF)};
                }
                else {
                    code = w.assembler.translate(String.valueOf(value));
                }
                for (int i = 0; i < code.length; i++) {
                    w.mcs4.writeRom(row + i, code[i] & 0xFF);
                }
                w.sweep();
                info(String.format("0x%03X: %s   (ROM patched - only in the emulator, until the next start)",
                        row, Intel4004Debugger.disassemble(row, code[0] & 0xFF, w.mcs4.readRom(row + 1))));
                fireTableRowsUpdated(row, Math.min(row + 2, ROWS - 1));
                if (row + code.length < ROWS) {
                    w.codeTable.changeSelection(row + code.length, column, false, false);
                }
            }
            catch (SyntaxErrorException ex) {
                error(String.format("0x%03X: %s", row, ex.getMessage()));
            }
        }
    }

    private final class CodeRenderer extends DefaultTableCellRenderer {
        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                boolean focus, int row, int column) {
            Component c = super.getTableCellRendererComponent(table, value, selected, focus, row, column);
            BusicomDebuggerWindow w = BusicomDebuggerWindow.this;
            boolean isPc = row == w.cpu.getPC();
            if (!selected) {
                c.setBackground(isPc ? PC_ROW : w.calc.isBreakpoint(row) ? BREAK_ROW : Color.WHITE);
                Color fg = w.data[row] ? DATA_TEXT : w.isOperand(row) ? OPERAND_TEXT : Color.BLACK;
                c.setForeground(column == 0 ? ERROR_RED : fg);
            }
            c.setFont(isPc ? MONO.deriveFont(Font.BOLD) : MONO);
            setHorizontalAlignment(column == 0 ? SwingConstants.CENTER : SwingConstants.LEFT);
            if (column == 1 && isPc) {
                setText("▶" + value);
            }
            return c;
        }
    }

    // ------------------------------------------------------------------
    // Registers
    // ------------------------------------------------------------------

    private final class CpuModel extends AbstractTableModel {
        private static final long serialVersionUID = 1L;
        private final String[] regs = {"PC", "A", "C", "SRC", "DCL", "TEST"};

        @Override
        public int getRowCount() {
            return 2;
        }

        @Override
        public int getColumnCount() {
            return 6;
        }

        @Override
        public String getColumnName(int column) {
            return column % 2 == 0 ? "Reg" : "Value";
        }

        private int index(int row, int column) {
            return row * 3 + column / 2;
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return column % 2 == 1 && index(row, column) != 5;
        }

        @Override
        public Object getValueAt(int row, int column) {
            int i = index(row, column);
            if (column % 2 == 0) {
                return this.regs[i];
            }
            Intel4004 c = BusicomDebuggerWindow.this.cpu;
            switch (i) {
                case 0: return String.format("%03X", c.getPC());
                case 1: return String.format("%X", c.getAcc());
                case 2: return String.valueOf(c.getCarry());
                case 3: return String.format("%02X", c.getSRC());
                case 4: return String.valueOf(c.getDCL());
                default: return c.getTestPin() ? "1" : "0";
            }
        }

        @Override
        public void setValueAt(Object value, int row, int column) {
            Intel4004 c = BusicomDebuggerWindow.this.cpu;
            try {
                switch (index(row, column)) {
                    case 0: c.setPC(parseHex(value, 0xFFF)); break;
                    case 1: c.setAcc(parseHex(value, 0xF)); break;
                    case 2: c.setCarry(parseHex(value, 1)); break;
                    case 3: c.setSRC(parseHex(value, 0xFF)); break;
                    case 4: c.setDCL(parseHex(value, 7)); break;
                    default: break;
                }
                refresh(true);
            }
            catch (SyntaxErrorException ex) {
                error(ex.getMessage());
            }
        }
    }

    private final class RegisterModel extends AbstractTableModel {
        private static final long serialVersionUID = 1L;

        @Override
        public int getRowCount() {
            return 2;
        }

        @Override
        public int getColumnCount() {
            return 9;
        }

        @Override
        public String getColumnName(int column) {
            return column == 0 ? "" : "+" + (column - 1);
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return column > 0;
        }

        @Override
        public Object getValueAt(int row, int column) {
            if (column == 0) {
                return row == 0 ? "R0-R7" : "R8-R15";
            }
            return String.format("%X", BusicomDebuggerWindow.this.cpu.getReg(row * 8 + column - 1));
        }

        @Override
        public void setValueAt(Object value, int row, int column) {
            try {
                BusicomDebuggerWindow.this.cpu.setReg(row * 8 + column - 1, parseHex(value, 0xF));
            }
            catch (SyntaxErrorException ex) {
                error(ex.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------
    // RAM
    // ------------------------------------------------------------------

    private final class RamModel extends AbstractTableModel {
        private static final long serialVersionUID = 1L;

        @Override
        public int getRowCount() {
            return 8;                   // two chips with four registers on CM-RAM0
        }

        @Override
        public int getColumnCount() {
            return 1 + 16 + 4;
        }

        @Override
        public String getColumnName(int column) {
            if (column == 0) {
                return "Register";
            }
            return column <= 16 ? String.format("%X", column - 1) : "S" + (column - 17);
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return column > 0;
        }

        @Override
        public Object getValueAt(int row, int column) {
            MCS4 m = BusicomDebuggerWindow.this.mcs4;
            if (column == 0) {
                return String.format("RAM%d R%d %s", row / 4, row % 4, RAM_NAMES[row]);
            }
            if (column <= 16) {
                return String.format("%X", m.getRam(0, row / 4, row % 4, column - 1));
            }
            return String.format("%X", m.getStatus(0, row / 4, row % 4, column - 17));
        }

        @Override
        public void setValueAt(Object value, int row, int column) {
            try {
                int v = parseHex(value, 0xF);
                if (column <= 16) {
                    BusicomDebuggerWindow.this.mcs4.setRam(0, row / 4, row % 4, column - 1, v);
                }
                else {
                    BusicomDebuggerWindow.this.mcs4.setStatus(0, row / 4, row % 4, column - 17, v);
                }
            }
            catch (SyntaxErrorException ex) {
                error(ex.getMessage());
            }
        }
    }
}
