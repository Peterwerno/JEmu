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
package org.jemu.micro.mos6502.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

import org.jemu.micro.mos6502.M6502Debugger;
import org.jemu.micro.mos6502.M6502Opcodes;
import org.jemu.micro.mos6502.M6502Opcodes.Mode;
import org.jemu.micro.mos6502.M6502Symbols;
import org.jemu.micro.mos6502.MOS6502;

/**
 * Debugger for 6502 machines (C64, KIM-1): disassembly with names from a
 * symbol file and breakpoints, the registers (editable), the stack, a
 * memory dump (editable) and the state of the machine's chips.
 * <p>
 * Keys as in JEmu's other debuggers: F5 run/pause, F7 step, F8 step over,
 * Shift+F8 step out, F4 run to the selected line, F9 or a click in the
 * first column sets a breakpoint.
 */
public final class M6502DebuggerWindow extends JFrame {

    private static final long serialVersionUID = 1L;

    /** The machine as the debugger sees it. */
    public interface Target {
        /** The lock the emulation thread holds while it runs. */
        Object lock();

        MOS6502 cpu();

        M6502Debugger debugger();

        /** What the CPU would read, without side effects. */
        int peek(int address);

        void poke(int address, int value);

        /** Executes one instruction (also while the debugger holds the machine). */
        void step();

        long cycles();

        /** The machine's chips, as text (several lines). */
        String state();
    }

    private static final Font MONO = new Font(Font.MONOSPACED, Font.PLAIN, 13);
    private static final Color PC_ROW = new Color(0xFF, 0xF0, 0x9A);
    private static final Color BREAK_ROW = new Color(0xFF, 0xD0, 0xD0);
    private static final Color LABEL_TEXT = new Color(0x20, 0x50, 0xA0);
    private static final Color NOTE_TEXT = new Color(0x70, 0x70, 0x70);
    private static final int CODE_ROWS = 300;
    private static final int MEM_ROWS = 64;

    private final transient Target target;
    private final transient M6502Debugger debugger;
    private final transient M6502Symbols symbols;

    private final CodeModel codeModel = new CodeModel();
    private final JTable codeTable = new JTable(codeModel);
    private final MemoryModel memoryModel = new MemoryModel();
    private final JTable memoryTable = new JTable(memoryModel);
    private final JTextField[] regFields = new JTextField[6];
    private final JLabel flagsLabel = new JLabel();
    private final JLabel cyclesLabel = new JLabel();
    private final JTextArea stackArea = new JTextArea(4, 30);
    private final JTextArea stateArea = new JTextArea(12, 50);
    private final JTextField gotoField = new JTextField(12);
    private final JTextField memoryField = new JTextField(8);
    private final JCheckBox followPc = new JCheckBox("Follow PC", true);
    private final JButton runButton = new JButton();
    private final JLabel message = new JLabel(" ");
    private final Timer refresher;

    /** Instruction addresses shown in the code view. */
    private final List<Integer> rows = new ArrayList<>();
    private int memoryBase;
    private boolean wasPaused;

    public M6502DebuggerWindow(String title, Target target, M6502Symbols symbols) {
        super(title);
        this.target = target;
        this.debugger = target.debugger();
        this.symbols = symbols;
        setDefaultCloseOperation(JFrame.HIDE_ON_CLOSE);

        add(toolbar(), BorderLayout.NORTH);
        JSplitPane right = new JSplitPane(JSplitPane.VERTICAL_SPLIT, registers(), memoryView());
        right.setResizeWeight(0.3);
        JSplitPane rightAll = new JSplitPane(JSplitPane.VERTICAL_SPLIT, right, stateView());
        rightAll.setResizeWeight(0.65);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, codeView(), rightAll);
        split.setResizeWeight(0.5);
        split.setDividerLocation(620);
        add(split, BorderLayout.CENTER);
        message.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
        add(message, BorderLayout.SOUTH);
        keys();

        debugger.setBreakListener(pc -> SwingUtilities.invokeLater(() -> {
            followPc.setSelected(true);
            setVisible(true);
            toFront();
            info(String.format("Stopped at %04X%s", pc, nameAt(pc)));
            refresh(true);
        }));
        setSize(1320, 880);
        setLocationByPlatform(true);
        refresher = new Timer(200, e -> {
            if (isVisible()) {
                refresh(false);
            }
        });
        refresher.start();
        refresh(true);
    }

    @Override
    public void dispose() {
        refresher.stop();
        debugger.setBreakListener(null);
        super.dispose();
    }

    private String nameAt(int pc) {
        String n = symbols.name(pc);
        return n == null ? "" : " (" + n + ")";
    }

    // ------------------------------------------------------------------
    // layout
    // ------------------------------------------------------------------

    private JComponent toolbar() {
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        runButton.addActionListener(e -> runOrPause());
        bar.add(runButton);
        bar.add(button("Step (F7)", e -> step()));
        bar.add(button("Step over (F8)", e -> stepOver()));
        bar.add(button("Step out (Shift+F8)", e -> stepOut()));
        bar.add(button("Run to cursor (F4)", e -> runToCursor()));
        bar.add(Box.createHorizontalStrut(12));
        bar.add(new JLabel("Address/name:"));
        gotoField.setFont(MONO);
        gotoField.addActionListener(e -> gotoAddress());
        bar.add(gotoField);
        bar.add(button("Go to", e -> gotoAddress()));
        bar.add(button("PC", e -> show(target.cpu().getPC(), true)));
        bar.add(followPc);
        bar.add(Box.createHorizontalStrut(12));
        bar.add(button("Clear breakpoints", e -> {
            debugger.clearBreakpoints();
            codeTable.repaint();
        }));
        return bar;
    }

    private static JButton button(String label, java.awt.event.ActionListener action) {
        JButton b = new JButton(label);
        b.addActionListener(action);
        return b;
    }

    private JComponent codeView() {
        JTable t = codeTable;
        t.setFont(MONO);
        t.setRowHeight(18);
        t.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        t.setDefaultRenderer(Object.class, new CodeRenderer());
        int[] widths = {24, 50, 90, 80, 170, 260};
        for (int i = 0; i < widths.length; i++) {
            t.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }
        t.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int row = t.rowAtPoint(e.getPoint());
                if (row >= 0 && (t.columnAtPoint(e.getPoint()) == 0 || e.getClickCount() == 2)) {
                    toggleBreakpoint(rows.get(row));
                }
            }
        });
        t.getSelectionModel().addListSelectionListener(e -> {
            int row = t.getSelectedRow();
            if (!e.getValueIsAdjusting() && row >= 0 && row < rows.size()) {
                asmAddress.setText(String.format("%04X", rows.get(row)));
            }
        });
        JScrollPane sp = new JScrollPane(t);
        JPanel p = new JPanel(new BorderLayout());
        p.setBorder(BorderFactory.createTitledBorder("Code (click the first column: breakpoint)"));
        p.add(sp, BorderLayout.CENTER);
        JPanel asm = new JPanel(new BorderLayout(4, 0));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        left.add(new JLabel("Assemble at"));
        asmAddress.setFont(MONO);
        left.add(asmAddress);
        asm.add(left, BorderLayout.WEST);
        asmField.setFont(MONO);
        asmField.setToolTipText("e.g. LDA #$01 or JSR CHROUT - Enter writes it and goes to the next address");
        asmField.addActionListener(e -> assembleLine());
        asm.add(asmField, BorderLayout.CENTER);
        asm.setBorder(BorderFactory.createEmptyBorder(3, 0, 2, 0));
        p.add(asm, BorderLayout.SOUTH);
        return p;
    }

    private final JTextField asmAddress = new JTextField(5);
    private final JTextField asmField = new JTextField();

    /** The line assembler: one instruction at the address, then on to the next. */
    private void assembleLine() {
        String text = asmField.getText().strip();
        if (text.isEmpty()) {
            return;
        }
        int address = parseAddress(asmAddress.getText());
        if (address < 0) {
            error("Assemble at: unknown address " + asmAddress.getText());
            return;
        }
        byte[] code;
        try {
            code = org.jemu.micro.mos6502.tools.M6502Asm.assembleInstruction(text, address, symbols::address);
        } catch (IllegalArgumentException ex) {
            error(ex.getMessage());
            return;
        }
        StringBuilder hex = new StringBuilder();
        synchronized (target.lock()) {
            for (int i = 0; i < code.length; i++) {
                target.poke((address + i) & 0xFFFF, code[i] & 0xFF);
                hex.append(String.format(" %02X", code[i] & 0xFF));
            }
        }
        int next = (address + code.length) & 0xFFFF;
        info(String.format("%04X:%s  %s", address, hex, text.toUpperCase(java.util.Locale.ROOT)));
        followPc.setSelected(false);
        rows.clear();                   // the instruction lengths may have changed
        show(address, false);
        asmAddress.setText(String.format("%04X", next));
        asmField.setText("");
        memoryModel.fireTableDataChanged();
    }

    private JComponent registers() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBorder(BorderFactory.createTitledBorder("CPU (edit and Enter)"));
        JPanel regs = new JPanel(new GridLayout(2, 6, 6, 2));
        String[] names = {"A", "X", "Y", "S", "P", "PC"};
        for (String n : names) {
            JLabel l = new JLabel(n);
            l.setFont(MONO.deriveFont(Font.BOLD));
            regs.add(l);
        }
        for (int i = 0; i < 6; i++) {
            int reg = i;
            regFields[i] = new JTextField(i == 5 ? 4 : 2);
            regFields[i].setFont(MONO);
            regFields[i].addActionListener(e -> setRegister(reg, regFields[reg].getText()));
            regs.add(regFields[i]);
        }
        p.add(regs, BorderLayout.NORTH);
        JPanel info = new JPanel(new GridLayout(2, 1));
        flagsLabel.setFont(MONO);
        cyclesLabel.setFont(MONO);
        info.add(flagsLabel);
        info.add(cyclesLabel);
        p.add(info, BorderLayout.CENTER);
        stackArea.setFont(MONO);
        stackArea.setEditable(false);
        JScrollPane sp = new JScrollPane(stackArea);
        sp.setBorder(BorderFactory.createTitledBorder("Stack (top first)"));
        p.add(sp, BorderLayout.SOUTH);
        return p;
    }

    private JComponent memoryView() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBorder(BorderFactory.createTitledBorder("Memory as the CPU sees it (double-click to change)"));
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        top.add(new JLabel("Address/name:"));
        memoryField.setFont(MONO);
        memoryField.addActionListener(e -> gotoMemory());
        top.add(memoryField);
        top.add(button("Show", e -> gotoMemory()));
        top.add(button("Stack", e -> showMemory(0x0100)));
        top.add(button("Page up", e -> showMemory(memoryBase - MEM_ROWS * 16)));
        top.add(button("Page down", e -> showMemory(memoryBase + MEM_ROWS * 16)));
        p.add(top, BorderLayout.NORTH);
        memoryTable.setFont(MONO);
        memoryTable.setRowHeight(17);
        memoryTable.getColumnModel().getColumn(0).setPreferredWidth(50);
        for (int i = 1; i <= 16; i++) {
            memoryTable.getColumnModel().getColumn(i).setPreferredWidth(24);
        }
        memoryTable.getColumnModel().getColumn(17).setPreferredWidth(140);
        memoryTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        p.add(new JScrollPane(memoryTable), BorderLayout.CENTER);
        return p;
    }

    private JComponent stateView() {
        stateArea.setFont(MONO.deriveFont(12f));
        stateArea.setEditable(false);
        JScrollPane sp = new JScrollPane(stateArea);
        sp.setBorder(BorderFactory.createTitledBorder("Machine"));
        sp.setPreferredSize(new Dimension(500, 260));
        return sp;
    }

    private void keys() {
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0), "run", this::runOrPause);
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_F7, 0), "step", this::step);
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_F8, 0), "over", this::stepOver);
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_F8, KeyEvent.SHIFT_DOWN_MASK), "out", this::stepOut);
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_F4, 0), "to", this::runToCursor);
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_F9, 0), "bp", () -> {
            int row = codeTable.getSelectedRow();
            if (row >= 0) {
                toggleBreakpoint(rows.get(row));
            }
        });
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_W, java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()),
                "close", () -> setVisible(false));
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
    // actions
    // ------------------------------------------------------------------

    private void runOrPause() {
        synchronized (target.lock()) {
            if (debugger.isPaused()) {
                debugger.resume();
                info("Running");
            } else {
                debugger.pause();
                info(String.format("Paused at %04X%s", target.cpu().getPC(), nameAt(target.cpu().getPC())));
            }
        }
        refresh(true);
    }

    private void step() {
        followPc.setSelected(true);
        synchronized (target.lock()) {
            if (!debugger.isPaused()) {
                debugger.pause();
            }
            target.step();
        }
        message.setText(" ");
        refresh(true);
    }

    private void stepOver() {
        followPc.setSelected(true);
        boolean runs;
        synchronized (target.lock()) {
            if (!debugger.isPaused()) {
                debugger.pause();
            }
            runs = debugger.stepOver(target.peek(target.cpu().getPC()));
            if (!runs) {
                target.step();
            }
        }
        if (runs) {
            info("Running the subroutine ...");
        }
        refresh(true);
    }

    private void stepOut() {
        followPc.setSelected(true);
        synchronized (target.lock()) {
            debugger.stepOut();
        }
        info("Running until the subroutine returns ...");
        refresh(true);
    }

    private void runToCursor() {
        int row = codeTable.getSelectedRow();
        if (row < 0) {
            error("Select a line first.");
            return;
        }
        synchronized (target.lock()) {
            debugger.runTo(rows.get(row));
        }
        info(String.format("Running to %04X ...", rows.get(row)));
        refresh(true);
    }

    private void toggleBreakpoint(int address) {
        synchronized (target.lock()) {
            debugger.toggleBreakpoint(address);
        }
        codeTable.repaint();
        info(debugger.isBreakpoint(address) ? String.format("Breakpoint at %04X%s", address, nameAt(address))
                : String.format("Breakpoint at %04X removed", address));
    }

    /** A hex number, $hex, or a name from the symbols. */
    private int parseAddress(String text) {
        String t = text.trim();
        if (t.isEmpty()) {
            return -1;
        }
        int named = symbols.address(t);
        if (named >= 0) {
            return named;
        }
        try {
            return Integer.parseInt(t.startsWith("$") ? t.substring(1) : t, 16) & 0xFFFF;
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private void gotoAddress() {
        int a = parseAddress(gotoField.getText());
        if (a < 0) {
            error("Unknown address or name: " + gotoField.getText());
            return;
        }
        followPc.setSelected(false);
        show(a, true);
    }

    private void gotoMemory() {
        int a = parseAddress(memoryField.getText());
        if (a < 0) {
            error("Unknown address or name: " + memoryField.getText());
            return;
        }
        showMemory(a);
    }

    private void showMemory(int address) {
        memoryBase = address & 0xFFF0;
        memoryModel.fireTableDataChanged();
        memoryTable.scrollRectToVisible(memoryTable.getCellRect(0, 0, true));
    }

    private void setRegister(int reg, String text) {
        try {
            int v = Integer.parseInt(text.trim().replace("$", ""), 16);
            synchronized (target.lock()) {
                if (!debugger.isPaused()) {
                    error("Pause the machine first (F5).");
                    return;
                }
                MOS6502 cpu = target.cpu();
                switch (reg) {
                    case 0 -> cpu.setA(v);
                    case 1 -> cpu.setX(v);
                    case 2 -> cpu.setY(v);
                    case 3 -> cpu.setS(v);
                    case 4 -> cpu.setP(v);
                    default -> cpu.setPC(v);
                }
            }
            info("Register changed");
            refresh(true);
        } catch (NumberFormatException ex) {
            error("Not a hex number: " + text);
        }
    }

    private void info(String text) {
        message.setForeground(Color.DARK_GRAY);
        message.setText(text);
    }

    private void error(String text) {
        message.setForeground(new Color(0xB0, 0, 0));
        message.setText(text);
    }

    // ------------------------------------------------------------------
    // display
    // ------------------------------------------------------------------

    /** Updates the views; follow: show the PC in the code. */
    private void refresh(boolean follow) {
        boolean paused = debugger.isPaused();
        runButton.setText(paused ? "Run (F5)" : "Pause (F5)");
        MOS6502 cpu = target.cpu();
        int pc;
        String state;
        int[] stack = new int[12];
        synchronized (target.lock()) {
            pc = cpu.getPC();
            int[] r = {cpu.getA(), cpu.getX(), cpu.getY(), cpu.getS(), cpu.getP(), pc};
            for (int i = 0; i < 6; i++) {
                if (!regFields[i].isFocusOwner() || follow) {
                    regFields[i].setText(String.format(i == 5 ? "%04X" : "%02X", r[i]));
                }
            }
            int p = cpu.getP();
            StringBuilder f = new StringBuilder("Flags ");
            String letters = "NV-BDIZC";
            for (int b = 7; b >= 0; b--) {
                f.append((p & (1 << b)) != 0 ? letters.charAt(7 - b) : '.');
            }
            f.append(cpu.isIrqLine() ? "   IRQ line active" : "");
            flagsLabel.setText(f.toString());
            cyclesLabel.setText(String.format("Cycles %,d   %s", target.cycles(), paused ? "PAUSED" : "running"));
            for (int i = 0; i < stack.length; i++) {
                stack[i] = target.peek(0x100 | ((cpu.getS() + 1 + i) & 0xFF));
            }
            state = target.state();
        }
        StringBuilder st = new StringBuilder();
        for (int i = 0; i < stack.length; i++) {
            st.append(String.format("%02X ", stack[i]));
        }
        int ret = (stack[0] | (stack[1] << 8)) + 1;
        st.append(String.format("%n(as return address: %04X%s)", ret & 0xFFFF, nameAt(ret & 0xFFFF)));
        stackArea.setText(st.toString());
        if (!stateArea.getText().equals(state)) {
            int caret = stateArea.getCaretPosition();
            stateArea.setText(state);
            stateArea.setCaretPosition(Math.min(caret, state.length()));
        }
        memoryModel.fireTableRowsUpdated(0, MEM_ROWS - 1);
        boolean justStopped = paused && !wasPaused;
        wasPaused = paused;
        if ((follow || justStopped) && followPc.isSelected() && paused) {
            show(pc, false);
        } else {
            codeTable.repaint();
        }
    }

    /** Shows the address in the code view (rebuilt around it if needed). */
    private void show(int address, boolean select) {
        int row = rows.indexOf(address);
        if (row < 0 || row > rows.size() - 20) {
            rebuild(syncStart(address));
            row = rows.indexOf(address);
        }
        codeModel.fireTableDataChanged();
        if (row >= 0) {
            int target = row;
            if (select) {
                codeTable.getSelectionModel().setSelectionInterval(row, row);
            }
            // after the layout: the line in the upper third of the view
            SwingUtilities.invokeLater(() -> {
                java.awt.Rectangle cell = codeTable.getCellRect(target, 0, true);
                java.awt.Rectangle view = codeTable.getVisibleRect();
                int y = Math.max(0, cell.y - view.height / 3);
                codeTable.scrollRectToVisible(new java.awt.Rectangle(0, y, 1, view.height));
            });
        }
    }

    /**
     * A start address a little before the target from which the
     * disassembly lands exactly on it (so there is context above).
     */
    private int syncStart(int address) {
        for (int back = 40; back > 0; back--) {
            int a = (address - back) & 0xFFFF;
            int guard = 0;
            while (a != address && guard++ < 60) {
                int next = (a + M6502Opcodes.MODE[target.peek(a)].length) & 0xFFFF;
                if (((address - a) & 0xFFFF) < ((next - a) & 0xFFFF)) {
                    break;                      // jumped over the target
                }
                a = next;
            }
            if (a == address) {
                return (address - back) & 0xFFFF;
            }
        }
        return address;
    }

    private void rebuild(int start) {
        rows.clear();
        int a = start;
        for (int i = 0; i < CODE_ROWS; i++) {
            rows.add(a);
            a = (a + M6502Opcodes.MODE[target.peek(a)].length) & 0xFFFF;
        }
    }

    /** The instruction text with names for addresses, and a comment. */
    private String[] instruction(int address) {
        int op = target.peek(address);
        int b1 = target.peek((address + 1) & 0xFFFF);
        int b2 = target.peek((address + 2) & 0xFFFF);
        Mode mode = M6502Opcodes.MODE[op];
        String text = M6502Opcodes.disassemble(address, op, b1, b2);
        int operand = switch (mode) {
            case ABS, ABX, ABY, IND -> b1 | (b2 << 8);
            case ZP, ZPX, ZPY, IZX, IZY -> b1;
            case REL -> (address + 2 + (byte) b1) & 0xFFFF;
            default -> -1;
        };
        String comment = symbols.note(address);
        if (operand >= 0) {
            String name = symbols.name(operand);
            if (name != null) {
                String hex = mode == Mode.ZP || mode == Mode.ZPX || mode == Mode.ZPY || mode == Mode.IZX
                        || mode == Mode.IZY ? String.format("$%02X", operand) : String.format("$%04X", operand);
                text = text.replace(hex, name);
                String note = symbols.note(operand);
                if (comment == null && note != null) {
                    comment = name + ": " + note;
                }
            }
        }
        if (!M6502Opcodes.isDocumented(op)) {
            comment = (comment == null ? "" : comment + "  ") + "(undocumented)";
        }
        StringBuilder bytes = new StringBuilder();
        for (int i = 0; i < mode.length; i++) {
            bytes.append(String.format("%02X ", target.peek((address + i) & 0xFFFF)));
        }
        return new String[] {bytes.toString().trim(), text, comment == null ? "" : comment};
    }

    private final class CodeModel extends AbstractTableModel {
        private static final long serialVersionUID = 1L;
        private final String[] columns = {"", "Address", "Label", "Bytes", "Instruction", "Comment"};

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return columns.length;
        }

        @Override
        public String getColumnName(int c) {
            return columns[c];
        }

        @Override
        public Object getValueAt(int row, int col) {
            int a = rows.get(row);
            switch (col) {
                case 0:
                    return debugger.isBreakpoint(a) ? "●" : "";
                case 1:
                    return String.format("%04X", a);
                case 2: {
                    String n = symbols.name(a);
                    return n == null ? "" : n;
                }
                default:
                    return instruction(a)[col - 3];
            }
        }
    }

    private final class CodeRenderer extends DefaultTableCellRenderer {
        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                boolean focus, int row, int col) {
            Component c = super.getTableCellRendererComponent(table, value, selected, focus, row, col);
            int a = rows.get(row);
            if (!selected) {
                if (a == target.cpu().getPC() && debugger.isPaused()) {
                    c.setBackground(PC_ROW);
                } else if (debugger.isBreakpoint(a)) {
                    c.setBackground(BREAK_ROW);
                } else {
                    c.setBackground(Color.WHITE);
                }
                c.setForeground(col == 0 ? new Color(0xC0, 0, 0) : col == 2 ? LABEL_TEXT
                        : col == 5 ? NOTE_TEXT : Color.BLACK);
            }
            return c;
        }
    }

    private final class MemoryModel extends AbstractTableModel {
        private static final long serialVersionUID = 1L;

        @Override
        public int getRowCount() {
            return MEM_ROWS;
        }

        @Override
        public int getColumnCount() {
            return 18;
        }

        @Override
        public String getColumnName(int c) {
            return c == 0 ? "Addr" : c == 17 ? "Text" : String.format("%X", c - 1);
        }

        @Override
        public boolean isCellEditable(int row, int col) {
            return col >= 1 && col <= 16;
        }

        @Override
        public Object getValueAt(int row, int col) {
            int a = (memoryBase + row * 16) & 0xFFFF;
            if (col == 0) {
                return String.format("%04X", a);
            }
            if (col <= 16) {
                return String.format("%02X", target.peek((a + col - 1) & 0xFFFF));
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 16; i++) {
                int v = target.peek((a + i) & 0xFFFF) & 0x7F;
                sb.append(v >= 32 && v < 127 ? (char) v : '.');
            }
            return sb.toString();
        }

        @Override
        public void setValueAt(Object value, int row, int col) {
            try {
                int v = Integer.parseInt(value.toString().trim().replace("$", ""), 16);
                int a = (memoryBase + row * 16 + col - 1) & 0xFFFF;
                synchronized (target.lock()) {
                    target.poke(a, v & 0xFF);
                }
                info(String.format("%04X = %02X", a, v & 0xFF));
                if (!rows.isEmpty()) {
                    int first = rows.get(0);
                    int top = codeTable.rowAtPoint(codeTable.getVisibleRect().getLocation());
                    int keep = top >= 0 && top < rows.size() ? rows.get(top) : first;
                    rebuild(first);
                    codeModel.fireTableDataChanged();
                    int keepRow = rows.indexOf(keep);
                    if (keepRow >= 0) {
                        codeTable.scrollRectToVisible(codeTable.getCellRect(keepRow, 0, true));
                    }
                }
            } catch (NumberFormatException ex) {
                error("Not a hex number: " + value);
            }
        }
    }
}
