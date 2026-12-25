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
package org.jemu;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.prefs.Preferences;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;

/**
 * Start of JEmu: a window to choose the emulator, or directly with an
 * argument ({@code java org.jemu.JEmu uc2000}, {@code busicom},
 * {@code altair}, {@code zx81}, {@code spectrum}, {@code kim1}, {@code c64}, {@code vectrex}, {@code sms}, {@code nes}, {@code cpm}); further arguments go to the emulator.
 * {@code --list} prints the emulators.
 * <p>
 * A new emulator is one more line in {@link #EMULATORS}; entries whose
 * class does not exist (yet) are shown greyed out.
 * <p>
 * The window stays open while emulators run, so further emulators can be
 * started from it; closing it ends JEmu together with all emulators.
 *
 * @author peter
 */
public final class JEmu {

    /** One emulator: id for the command line, title, description, class with main(). */
    public record Emulator(String id, String title, String description, String mainClass) {

        public boolean isAvailable() {
            try {
                Class.forName(this.mainClass, false, JEmu.class.getClassLoader());
                return true;
            }
            catch (ClassNotFoundException ex) {
                return false;
            }
        }
    }

    public static final List<Emulator> EMULATORS = List.of(
        new Emulator("uc2000", "Seiko UC-2000",
                "Wrist computer (1984) with its original firmware and 19 games (firmware not included)",
                "org.jemu.micro.uc2000.ui.UC2000Viewer"),
        new Emulator("busicom", "Busicom 141-PF",
                "Printing calculator (1971) - the first microprocessor program, on an Intel 4004",
                "org.jemu.micro.busicom.ui.BusicomViewer"),
        new Emulator("altair", "MITS Altair 8800",
                "The first personal computer (1975) - Intel 8080, front panel with lamps and switches, terminal",
                "org.jemu.micro.altair.ui.AltairViewer"),
        new Emulator("zx81", "Sinclair ZX81",
                "Home computer (1981) - BASIC in 1 or 16 KB, loads and saves .P programs (ROM not included)",
                "org.jemu.micro.zx81.ui.ZX81Viewer"),
        new Emulator("spectrum", "Sinclair ZX Spectrum 48K / 128K",
                "Home computer (1982/1985) - beeper and AY sound, .tap/.tzx tapes, .z80/.sna snapshots, Kempston",
                "org.jemu.micro.spectrum.ui.SpectrumViewer"),
        new Emulator("kim1", "MOS KIM-1",
                "6502 single-board computer (1976) - LED display, hex keypad, monitor in ROM (ROMs not included)",
                "org.jemu.micro.kim1.ui.KIM1Viewer"),
        new Emulator("c64", "Commodore 64",
                "Home computer (1982) - VIC-II, SID, two CIAs, .prg and .d64, 6502 assembler (ROMs not included)",
                "org.jemu.micro.c64.ui.C64Viewer"),
        new Emulator("vectrex", "Vectrex",
                "Vector game console (1982) - Motorola 6809, glowing vector screen, Mine Storm (ROM not included)",
                "org.jemu.micro.vectrex.ui.VectrexViewer"),
        new Emulator("sms", "Sega Master System",
                "Game console (1986) - Z80, VDP with scrolling and sprites, SN76489 sound, .sms cartridges",
                "org.jemu.micro.sms.ui.SmsViewer"),
        new Emulator("nes", "Nintendo Entertainment System",
                "Game console (1983/1985) - 2A03, PPU dot by dot, APU, .nes cartridges with the common mappers",
                "org.jemu.micro.nes.ui.NesViewer"),
        new Emulator("cpm", "CP/M machine",
                "Z80 with 64 KB RAM and a terminal - runs CP/M console programs such as ZEXALL",
                "org.jemu.micro.z80.cpm.ui.CpmViewer"));

    private static final String PREF_LAST = "lastEmulator";

    private JEmu() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            if (args[0].equals("--list") || args[0].equals("-l")) {
                EMULATORS.forEach(e -> System.out.printf("%-8s %-20s %s%s%n", e.id(), e.title(),
                        e.description(), e.isAvailable() ? "" : " (not available)"));
                return;
            }
            Emulator emulator = find(args[0]);
            if (emulator == null) {
                System.err.println("Unknown emulator '" + args[0] + "' - known: "
                        + String.join(", ", EMULATORS.stream().map(Emulator::id).toList()));
                System.exit(2);
            }
            start(emulator, Arrays.copyOfRange(args, 1, args.length));
            return;
        }
        SwingUtilities.invokeLater(JEmu::showChooser);
    }

    /** The emulator with this id (or title), ignoring case. */
    public static Emulator find(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        for (Emulator e : EMULATORS) {
            if (e.id().equals(n) || e.title().toLowerCase(Locale.ROOT).equals(n)) {
                return e;
            }
        }
        return null;
    }

    /** Calls main() of the emulator. */
    public static void start(Emulator emulator, String[] args) throws Exception {
        if (!emulator.isAvailable()) {
            throw new IllegalStateException(emulator.title() + " is not available yet");
        }
        Method main = Class.forName(emulator.mainClass()).getMethod("main", String[].class);
        try {
            main.invoke(null, (Object)args);
        }
        catch (InvocationTargetException ex) {
            if (ex.getCause() instanceof Exception cause) {
                throw cause;
            }
            throw ex;
        }
    }

    // ------------------------------------------------------------------
    // The window
    // ------------------------------------------------------------------

    private static void showChooser() {
        Preferences prefs = Preferences.userNodeForPackage(JEmu.class);
        String version = JEmu.class.getPackage().getImplementationVersion();
        JFrame frame = new JFrame(version == null ? "JEmu" : "JEmu " + version);
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);     // ends all emulators too

        JList<Emulator> list = new JList<>(EMULATORS.toArray(new Emulator[0]));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new EmulatorRenderer());
        Emulator last = find(prefs.get(PREF_LAST, "uc2000"));
        list.setSelectedValue(last != null && last.isAvailable() ? last : EMULATORS.get(0), true);

        JButton startButton = new JButton("Start");
        Runnable launch = () -> {
            Emulator chosen = list.getSelectedValue();
            if (chosen == null || !chosen.isAvailable()) {
                return;
            }
            prefs.put(PREF_LAST, chosen.id());
            try {
                start(chosen, new String[0]);
            }
            catch (Exception ex) {
                JOptionPane.showMessageDialog(frame, chosen.title() + " could not be started:\n" + ex,
                        "JEmu", JOptionPane.ERROR_MESSAGE);
            }
        };
        startButton.addActionListener(e -> launch.run());
        list.addListSelectionListener(e -> startButton.setEnabled(
                list.getSelectedValue() != null && list.getSelectedValue().isAvailable()));
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    launch.run();
                }
            }
        });
        list.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "start");
        list.getActionMap().put("start", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                launch.run();
            }
        });

        JLabel heading = new JLabel("Which emulator?");
        heading.setFont(heading.getFont().deriveFont(Font.BOLD, 16f));
        heading.setBorder(BorderFactory.createEmptyBorder(0, 2, 10, 0));
        JLabel hint = new JLabel("Direct start: java org.jemu.JEmu <id>   (" +
                String.join(", ", EMULATORS.stream().map(Emulator::id).toList()) + ")");
        hint.setFont(hint.getFont().deriveFont(Font.PLAIN, 11f));
        hint.setForeground(Color.GRAY);

        JPanel bottom = new JPanel(new BorderLayout(10, 0));
        bottom.setBorder(BorderFactory.createEmptyBorder(10, 2, 0, 0));
        bottom.add(hint, BorderLayout.CENTER);
        bottom.add(startButton, BorderLayout.EAST);

        JPanel content = new JPanel(new BorderLayout());
        content.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));
        content.add(heading, BorderLayout.NORTH);
        content.add(list, BorderLayout.CENTER);
        content.add(bottom, BorderLayout.SOUTH);
        frame.setContentPane(content);
        frame.getRootPane().setDefaultButton(startButton);
        frame.pack();
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
        list.requestFocusInWindow();
    }

    /** Two lines per emulator: title (bold) and description; unavailable ones greyed out. */
    private static final class EmulatorRenderer extends DefaultListCellRenderer {
        private static final long serialVersionUID = 1L;

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                boolean selected, boolean focus) {
            Emulator e = (Emulator)value;
            String text = "<html><b>" + e.title() + "</b>" + (e.isAvailable() ? "" : " &nbsp;<i>(coming soon)</i>")
                    + "<br><span style='font-size:smaller'>" + e.description() + "</span></html>";
            JLabel label = (JLabel)super.getListCellRendererComponent(list, text, index,
                    selected && e.isAvailable(), focus);
            label.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
            label.setEnabled(e.isAvailable());
            return label;
        }
    }
}
