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

import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;

import org.jemu.micro.mos6502.tools.M6502Asm;

/** Dialogs the C64 and KIM-1 windows share for the 6502 assembler. */
public final class AsmDialogs {

    /** File extensions of assembler sources. */
    public static final String[] SOURCE_EXTENSIONS = {"asm", "s", "a65", "src"};

    private AsmDialogs() {
    }

    public static boolean isSource(File f) {
        String n = f.getName().toLowerCase(java.util.Locale.ROOT);
        for (String e : SOURCE_EXTENSIONS) {
            if (n.endsWith("." + e)) {
                return true;
            }
        }
        return false;
    }

    /** Shows the errors of a failed assembly (with line numbers). */
    public static void showProblems(Component parent, M6502Asm.Result r, String name) {
        JTextArea text = new JTextArea(r.describeProblems());
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        text.setEditable(false);
        text.setCaretPosition(0);
        JScrollPane sp = new JScrollPane(text);
        sp.setPreferredSize(new Dimension(640, Math.min(400, 60 + 18 * r.getErrors().size()
                + 18 * r.getWarnings().size())));
        JOptionPane.showMessageDialog(parent, sp, name + ": " + r.getErrors().size() + " error(s)",
                JOptionPane.ERROR_MESSAGE);
    }

    /** Lets the user save a source from the class path, to change it in an editor. */
    public static File saveResource(Component parent, String resource, String fileName, File directory) {
        JFileChooser chooser = new JFileChooser(directory);
        chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), fileName));
        if (chooser.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return null;
        }
        File f = chooser.getSelectedFile();
        try (InputStream in = AsmDialogs.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException(resource + " not found");
            }
            Files.write(f.toPath(), in.readAllBytes());
            return f;
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(parent, "Cannot save " + f.getName() + ":\n" + ex.getMessage(),
                    "Save", JOptionPane.ERROR_MESSAGE);
            return null;
        }
    }

    /** A source from the class path as text. */
    public static String resourceText(String resource) throws IOException {
        try (InputStream in = AsmDialogs.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException(resource + " not found");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
