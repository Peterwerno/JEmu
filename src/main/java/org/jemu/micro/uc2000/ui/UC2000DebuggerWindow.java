/*
 * Copyright (C) 2026 Peter Werno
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
package org.jemu.micro.uc2000.ui;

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
import java.util.HashMap;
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
import org.jemu.micro.uc2000.UC2000Cpu;
import org.jemu.micro.uc2000.UC2000Memory;
import org.jemu.micro.uc2000.UC2000Watch;
import org.jemu.micro.uc2000.tools.UC2000Assembler;
import org.jemu.micro.uc2000.tools.UC2000Disassembler;
import org.jemu.micro.uc2000.tools.UC2000Symbols;

/**
 * Debugger window for the Seiko UC-2000 ({@link UC2000Watch}).
 *
 * <ul>
 * <li>Disassembly of the whole program memory (4096 words: ROM 0x000-0xBFF,
 *     application RAM 0xC00-0xFFF). A click in the first column switches a
 *     breakpoint; the instruction column is an inline assembler: type the
 *     mnemonic (e.g. "ldi RA2, 7") and press Enter to store it at that
 *     address; the opcode column takes a hex word.</li>
 * <li>Registers: PC, banks, flags, SA, LA and stack; the general registers
 *     of all four banks (editable), the status registers SR0-SR15.</li>
 * <li>Data memory (external RAM, SA addresses 0x000-0x7FF) as hex dump,
 *     editable.</li>
 * <li>Run (F5), Pause (F6), Step (F7), Step over (F8), Step out (Shift+F8),
 *     Run to cursor (F4).</li>
 * </ul>
 *
 * The window works on the EDT like the viewer that drives the emulation.
 *
 * @author Peter Werno
 */
public final class UC2000DebuggerWindow extends JFrame {

    private static final long serialVersionUID = 1L;

    private static final Font MONO = new Font(Font.MONOSPACED, Font.PLAIN, 13);
    private static final Color PC_ROW = new Color(0xFF, 0xF0, 0x9A);
    private static final Color BREAK_ROW = new Color(0xFF, 0xD0, 0xD0);
    private static final Color ROM_TEXT = new Color(0x50, 0x50, 0x50);
    private static final Color ERROR_RED = new Color(0xB0, 0x00, 0x00);
    private static final Color CURRENT_BANK = new Color(0xE4, 0xEE, 0xFF);

    private final transient UC2000Watch watch;
    private final transient UC2000Cpu cpu;
    private final transient UC2000Memory memory;

    private final CodeModel codeModel = new CodeModel();
    private final JTable codeTable = new JTable(this.codeModel);
    private final SpecialModel specialModel = new SpecialModel();
    private final RegisterModel registerModel = new RegisterModel();
    private final StatusModel statusModel = new StatusModel();
    private final MemoryModel memoryModel = new MemoryModel();
    private final JLabel stackLabel = new JLabel();
    private final JLabel message = new JLabel(" ");
    private final JTextField gotoField = new JTextField(6);
    private final JCheckBox followPc = new JCheckBox("Follow PC", true);
    private final JButton runButton = new JButton();
    private transient Map<String, Integer> labels = Map.of();
    private final transient UC2000Symbols firmware = UC2000Symbols.firmware();
    private transient Map<Integer, String> labelAt = Map.of();

    private int lastPc = -1;
    private final transient Timer refresher;

    public UC2000DebuggerWindow(UC2000Watch watch) {
        super("JEmu - UC-2000 Debugger");
        this.watch = watch;
        this.cpu = watch.getCpu();
        this.memory = watch.getMemory();
        setDefaultCloseOperation(JFrame.HIDE_ON_CLOSE);

        add(toolbar(), BorderLayout.NORTH);

        JSplitPane right = new JSplitPane(JSplitPane.VERTICAL_SPLIT, registers(), memoryView());
        right.setResizeWeight(0.66);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, codeView(), right);
        split.setResizeWeight(0.45);
        add(split, BorderLayout.CENTER);

        this.message.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
        add(this.message, BorderLayout.SOUTH);

        keys();
        watch.setBreakListener(pc -> {
            setVisible(true);
            toFront();
            info(String.format("Breakpoint at 0x%03X", pc));
            refresh(true);
        });

        setSize(1220, 900);
        setLocationByPlatform(true);
        this.refresher = new Timer(200, e -> {
            if (isVisible()) {
                refresh(false);
            }
        });
        this.refresher.start();
        refresh(true);
    }

    /** Stops the refresh timer too (the viewer disposes this window when it is closed). */
    @Override
    public void dispose() {
        this.refresher.stop();
        super.dispose();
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
        bar.add(new JLabel("Address:"));
        this.gotoField.setFont(MONO);
        this.gotoField.addActionListener(e -> gotoAddress());
        bar.add(this.gotoField);
        bar.add(button("Go to", e -> gotoAddress()));
        bar.add(button("PC", e -> showRow(this.cpu.getPC(), true)));
        bar.add(this.followPc);
        bar.add(Box.createHorizontalStrut(12));
        bar.add(button("Clear breakpoints", e -> {
            this.watch.clearBreakpoints();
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
        int[] widths = {22, 60, 60, 250, 60};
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
                    UC2000DebuggerWindow.this.watch.toggleBreakpoint(row);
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
                    UC2000DebuggerWindow.this.watch.toggleBreakpoint(row);
                    t.repaint();
                });
                menu.add(bp);
                JMenuItem to = new JMenuItem("Run to here");
                to.addActionListener(a -> runToCursor());
                menu.add(to);
                JMenuItem pc = new JMenuItem("Set PC here");
                pc.addActionListener(a -> {
                    UC2000DebuggerWindow.this.cpu.setPC(row);
                    refresh(false);
                });
                menu.add(pc);
                menu.show(t, e.getX(), e.getY());
            }
        });
        JScrollPane scroll = new JScrollPane(t);
        scroll.setPreferredSize(new Dimension(520, 600));
        return scroll;
    }

    private JComponent registers() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));

        JTable special = smallTable(this.specialModel);
        panel.add(titled("CPU", special, 2));

        this.stackLabel.setFont(MONO);
        this.stackLabel.setBorder(BorderFactory.createEmptyBorder(2, 6, 6, 6));
        this.stackLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel stack = new JPanel(new BorderLayout());
        stack.add(this.stackLabel);
        stack.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.add(stack);

        JTable regs = smallTable(this.registerModel);
        regs.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                    boolean focus, int row, int column) {
                Component c = super.getTableCellRendererComponent(table, value, selected, focus, row, column);
                setHorizontalAlignment(column == 0 ? SwingConstants.LEFT : SwingConstants.CENTER);
                boolean current = row / 4 == UC2000DebuggerWindow.this.cpu.getCB();
                if (!selected) {
                    c.setBackground(current ? CURRENT_BANK : Color.WHITE);
                }
                c.setFont(current ? MONO.deriveFont(Font.BOLD) : MONO);
                return c;
            }
        });
        regs.getColumnModel().getColumn(0).setPreferredWidth(80);
        for (int i = 1; i <= 8; i++) {
            regs.getColumnModel().getColumn(i).setPreferredWidth(36);
        }
        panel.add(titled("General registers (current bank CB highlighted, values hex)", regs, 16));

        JTable status = smallTable(this.statusModel);
        status.getColumnModel().getColumn(0).setPreferredWidth(80);
        for (int i = 1; i <= 8; i++) {
            status.getColumnModel().getColumn(i).setPreferredWidth(36);
        }
        panel.add(titled("Status registers (read only)", status, 2));
        return new JScrollPane(panel);
    }

    private JComponent memoryView() {
        JTable t = smallTable(this.memoryModel);
        t.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        t.getColumnModel().getColumn(0).setPreferredWidth(44);
        for (int i = 1; i <= 16; i++) {
            t.getColumnModel().getColumn(i).setPreferredWidth(28);
        }
        t.getColumnModel().getColumn(17).setPreferredWidth(150);
        t.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                    boolean focus, int row, int column) {
                Component c = super.getTableCellRendererComponent(table, value, selected, focus, row, column);
                int sa = UC2000DebuggerWindow.this.memory.getSA();
                boolean atSa = column >= 1 && column <= 16 && row * 16 + column - 1 == sa;
                if (!selected) {
                    c.setBackground(atSa ? PC_ROW : Color.WHITE);
                }
                return c;
            }
        });
        JScrollPane scroll = new JScrollPane(t);
        scroll.setBorder(BorderFactory.createTitledBorder(
                "Data memory (SA 0x000-0x7FF = bytes 0x1800-0x1FFF; SA highlighted, values hex)"));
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
        if (this.watch.isPaused()) {
            this.watch.resume();
            info("Running");
        }
        else {
            pause();
            return;
        }
        refresh(false);
    }

    private void pause() {
        this.watch.pause();
        info(String.format("Paused at 0x%03X", this.cpu.getPC()));
        refresh(true);
    }

    private void step() {
        if (!this.watch.isPaused()) {
            pause();
            return;
        }
        this.watch.stepInstruction();
        info(" ");
        refresh(true);
    }

    private void stepOver() {
        if (!this.watch.isPaused()) {
            pause();
            return;
        }
        if (this.watch.stepOver()) {
            info("Running to the instruction after the call ...");
        }
        refresh(true);
    }

    private void stepOut() {
        if (!this.watch.isPaused()) {
            pause();
            return;
        }
        if (this.watch.stepOut()) {
            info("Running until the subroutine returns ...");
        }
        else {
            error("No return address on the stack");
        }
        refresh(true);
    }

    private void runToCursor() {
        int row = this.codeTable.getSelectedRow();
        if (row < 0) {
            error("Select the target line first");
            return;
        }
        this.watch.runTo(row);
        info(String.format("Running to 0x%03X ...", row));
        refresh(false);
    }

    /**
     * Sets the labels of the application source (name to word address), as
     * {@link UC2000Asm.Result#getLabels()} delivers them: they are shown in
     * the column "Note" and can be entered in "Go to".
     */
    public void setLabels(Map<String, Integer> labels) {
        this.labels = labels == null ? Map.of() : Map.copyOf(labels);
        Map<Integer, String> at = new HashMap<>();
        for (Map.Entry<String, Integer> e : this.labels.entrySet()) {
            at.merge(e.getValue(), e.getKey(), (x, y) -> x.compareTo(y) <= 0 ? x + ", " + y : y + ", " + x);
        }
        this.labelAt = at;
        this.codeModel.fireTableDataChanged();
    }

    private void gotoAddress() {
        try {
            String text = this.gotoField.getText().trim();
            Integer label = this.labels.get(text);
            if (label == null) {
                label = this.firmware.getAddresses().get(text);
            }
            int a = label != null ? label : UC2000Assembler.evaluate(text, this.cpu.getPC());
            if (a < 0 || a > 0xFFF) {
                throw new SyntaxErrorException("address 0x000..0xFFF expected");
            }
            showRow(a, true);
            info(" ");
        }
        catch (SyntaxErrorException ex) {
            error(ex.getMessage());
        }
    }

    private void showRow(int row, boolean select) {
        this.codeTable.scrollRectToVisible(this.codeTable.getCellRect(Math.min(row + 8, 0xFFF), 0, true));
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

    /** Updates all views; follows the PC if asked (and allowed) and the PC has changed. */
    private void refresh(boolean follow) {
        boolean paused = this.watch.isPaused();
        this.runButton.setText(paused ? "Run (F5)" : "Pause (F5)");
        int pc = this.cpu.getPC();
        if (follow && this.followPc.isSelected() && pc != this.lastPc && !this.codeTable.isEditing()) {
            showRow(pc, false);
        }
        this.lastPc = pc;
        this.codeTable.repaint();
        repaintTable(this.specialModel);
        repaintTable(this.registerModel);
        repaintTable(this.statusModel);
        repaintTable(this.memoryModel);
        StringBuilder sb = new StringBuilder("Stack:");
        int depth = this.cpu.getStackDepth();
        if (depth == 0) {
            sb.append(" empty");
        }
        for (int i = depth - 1; i >= 0; i--) {
            sb.append(String.format("  0x%03X", (this.cpu.getStack(i) + 1) & 0xFFF));
        }
        sb.append("   (return addresses, newest first; max. 3)");
        this.stackLabel.setText(sb.toString());
    }

    /** Repaints the cells of a model without disturbing an edit in progress. */
    private static void repaintTable(AbstractTableModel model) {
        model.fireTableRowsUpdated(0, Math.max(0, model.getRowCount() - 1));
    }

    private static int parseHex(Object value, int max) throws SyntaxErrorException {
        String t = String.valueOf(value).trim();
        if (!t.toLowerCase().startsWith("0x") && !t.startsWith("$")) {
            t = "0x" + t;
        }
        int v = UC2000Assembler.evaluate(t, 0);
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
        private final String[] names = {"BP", "Addr", "Opcode", "Instruction (type to assemble)", "Note"};

        @Override
        public int getRowCount() {
            return 0x1000;
        }

        @Override
        public int getColumnCount() {
            return this.names.length;
        }

        @Override
        public String getColumnName(int column) {
            return this.names[column];
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return column == 2 || column == 3;
        }

        @Override
        public Object getValueAt(int row, int column) {
            int op = UC2000DebuggerWindow.this.memory.getOpcode(row);
            switch (column) {
                case 0:  return UC2000DebuggerWindow.this.watch.isBreakpoint(row) ? "●" : "";
                case 1:  return String.format("%03X", row);
                case 2:  return String.format("%04X", op);
                case 3:  return UC2000Disassembler.disassemble(op, row);
                default:
                    if (row < 0xC00) {
                        UC2000Symbols fw = UC2000DebuggerWindow.this.firmware;
                        String fname = fw.getNames().get(row);
                        String fcomment = fw.getComments().get(row);
                        StringBuilder note = new StringBuilder("ROM");
                        if (fname != null) {
                            note.append(' ').append(fname).append(':');
                        }
                        String c = UC2000Disassembler.comment(op);
                        if (!c.isEmpty()) {
                            note.append("  ").append(c);
                        }
                        if (fcomment != null) {
                            note.append("  ").append(fcomment);
                        }
                        return note.toString();
                    }
                    String name = UC2000DebuggerWindow.this.labelAt.get(row);
                    String comment = UC2000Disassembler.comment(op);
                    return name == null ? comment : name + ":   " + comment;
            }
        }

        @Override
        public void setValueAt(Object value, int row, int column) {
            try {
                int op = column == 2 ? parseHex(value, 0xFFFF) : UC2000Assembler.assemble(String.valueOf(value), row);
                UC2000DebuggerWindow.this.memory.writeByte(row * 2, op >> 8);
                UC2000DebuggerWindow.this.memory.writeByte(row * 2 + 1, op & 0xFF);
                info(String.format("0x%03X: %04X  %s%s", row, op, UC2000Disassembler.disassemble(op, row),
                        row < 0xC00 ? "   (ROM patched - only in the emulator, until the next start)" : ""));
                fireTableRowsUpdated(row, row);
                if (row < 0xFFF) {                         // continue with the next line
                    JTable t = UC2000DebuggerWindow.this.codeTable;
                    t.changeSelection(row + 1, column, false, false);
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
            UC2000DebuggerWindow w = UC2000DebuggerWindow.this;
            boolean isPc = row == w.cpu.getPC();
            if (!selected) {
                if (isPc) {
                    c.setBackground(PC_ROW);
                }
                else if (w.watch.isBreakpoint(row)) {
                    c.setBackground(BREAK_ROW);
                }
                else {
                    c.setBackground(Color.WHITE);
                }
                Color fg = row < 0xC00 ? ROM_TEXT : Color.BLACK;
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

    private final class SpecialModel extends AbstractTableModel {
        private static final long serialVersionUID = 1L;
        private final String[] names = {"PC", "CB", "AB", "C", "Z", "SA", "LA"};

        @Override
        public int getRowCount() {
            return 2;
        }

        @Override
        public int getColumnCount() {
            return 8;
        }

        @Override
        public String getColumnName(int column) {
            return column % 2 == 0 ? "Reg" : "Value";
        }

        private int index(int row, int column) {
            return row * 4 + column / 2;
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return column % 2 == 1 && index(row, column) < 6;
        }

        @Override
        public Object getValueAt(int row, int column) {
            int i = index(row, column);
            if (i >= this.names.length) {
                return "";
            }
            if (column % 2 == 0) {
                return this.names[i];
            }
            UC2000Cpu c = UC2000DebuggerWindow.this.cpu;
            switch (i) {
                case 0:  return String.format("%03X", c.getPC());
                case 1:  return "B" + c.getCB();
                case 2:  return "B" + c.getAB();
                case 3:  return String.valueOf(c.getFlagC());
                case 4:  return String.valueOf(c.getFlagZ());
                case 5:  return String.format("%03X", UC2000DebuggerWindow.this.memory.getSA());
                default: return String.format("%02X", UC2000DebuggerWindow.this.watch.getLcd().getLA());
            }
        }

        @Override
        public void setValueAt(Object value, int row, int column) {
            UC2000Cpu c = UC2000DebuggerWindow.this.cpu;
            try {
                String v = String.valueOf(value).trim().toUpperCase();
                if (v.startsWith("B") && v.length() == 2) {
                    v = v.substring(1);
                }
                switch (index(row, column)) {
                    case 0: c.setPC(parseHex(v, 0xFFF)); break;
                    case 1: c.setCB(parseHex(v, 3)); break;
                    case 2: c.setAB(parseHex(v, 3)); break;
                    case 3: c.setFlagC(parseHex(v, 1)); break;
                    case 4: c.setFlagZ(parseHex(v, 1)); break;
                    case 5: UC2000DebuggerWindow.this.memory.setSA(parseHex(v, 0x7FF)); break;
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
            return 16;
        }

        @Override
        public int getColumnCount() {
            return 9;
        }

        @Override
        public String getColumnName(int column) {
            return column == 0 ? "" : String.valueOf(column - 1);
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return column > 0;
        }

        @Override
        public Object getValueAt(int row, int column) {
            int bank = row / 4;
            int group = row % 4;
            if (column == 0) {
                return "B" + bank + " R" + (char)('A' + group);
            }
            return String.format("%X", UC2000DebuggerWindow.this.cpu.getGR(bank, group * 8 + column - 1));
        }

        @Override
        public void setValueAt(Object value, int row, int column) {
            try {
                UC2000DebuggerWindow.this.cpu.setGR(row / 4, (row % 4) * 8 + column - 1, parseHex(value, 15));
            }
            catch (SyntaxErrorException ex) {
                error(ex.getMessage());
            }
        }
    }

    private final class StatusModel extends AbstractTableModel {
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
        public Object getValueAt(int row, int column) {
            if (column == 0) {
                return row == 0 ? "SR0-7" : "SR8-15";
            }
            return String.format("%X", UC2000DebuggerWindow.this.cpu.getSR(row * 8 + column - 1) & 0xF);
        }
    }

    // ------------------------------------------------------------------
    // Data memory
    // ------------------------------------------------------------------

    private final class MemoryModel extends AbstractTableModel {
        private static final long serialVersionUID = 1L;

        @Override
        public int getRowCount() {
            return UC2000Memory.EXTERNAL_SIZE / 16;
        }

        @Override
        public int getColumnCount() {
            return 18;
        }

        @Override
        public String getColumnName(int column) {
            if (column == 0) {
                return "SA";
            }
            return column == 17 ? "Text" : String.format("%X", column - 1);
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return column >= 1 && column <= 16;
        }

        private int read(int sa) {
            return UC2000DebuggerWindow.this.memory.readByte(UC2000Memory.EXTERNAL_OFFSET + sa);
        }

        @Override
        public Object getValueAt(int row, int column) {
            if (column == 0) {
                return String.format("%03X", row * 16);
            }
            if (column == 17) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < 16; i++) {
                    int b = read(row * 16 + i);
                    sb.append(b >= 0x20 && b < 0x7F ? (char)b : '.');
                }
                return sb.toString();
            }
            return String.format("%02X", read(row * 16 + column - 1));
        }

        @Override
        public void setValueAt(Object value, int row, int column) {
            try {
                UC2000DebuggerWindow.this.memory.writeByte(UC2000Memory.EXTERNAL_OFFSET + row * 16 + column - 1,
                        parseHex(value, 0xFF));
                fireTableRowsUpdated(row, row);
                UC2000DebuggerWindow.this.codeTable.repaint();
            }
            catch (SyntaxErrorException ex) {
                error(ex.getMessage());
            }
        }
    }
}
