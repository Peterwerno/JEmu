/*
 * Copyright (C) 2021, 2026 peter.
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
package org.jemu.micro.altair.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.geom.RoundRectangle2D;

import javax.swing.JComponent;

import org.jemu.micro.altair.Altair8800;

/**
 * The front panel of the Altair 8800, drawn: status, data and address lamps,
 * the 16 address/data switches (grouped in threes, as the octal-minded
 * engineers of 1975 laid them out) and the control switches. Switches are
 * worked with the mouse: a click flips a toggle switch, a control switch is
 * pushed up or down by clicking its upper or lower half.
 */
public class AltairPanel extends JComponent {

    private static final long serialVersionUID = 1L;

    /** What the control switches do: up and down action. */
    public enum Control {
        STOP_RUN("STOP", "RUN"),
        SINGLE_STEP("SINGLE STEP", ""),
        EXAMINE("EXAMINE", "EXAMINE NEXT"),
        DEPOSIT("DEPOSIT", "DEPOSIT NEXT"),
        RESET("RESET", "CLR"),
        PROTECT("PROTECT", "UNPROTECT"),
        AUX("AUX", "AUX");

        final String up;
        final String down;

        Control(String up, String down) {
            this.up = up;
            this.down = down;
        }
    }

    /** Receives the control switches and the power switch. */
    public interface Listener {
        void control(Control c, boolean up);

        void power(boolean on);

        void switchesChanged(int value);
    }

    static final int WIDTH = 1000;
    static final int HEIGHT = 470;
    private static final int X0 = 300;
    private static final int STEP = 38;
    private static final int GAP = 14;
    private static final int Y_TOP_LAMPS = 118;
    private static final int Y_ADDR_LAMPS = 205;
    private static final int Y_SWITCHES = 300;
    private static final int Y_CONTROLS = 400;

    private static final Color PANEL = new Color(0x1d, 0x1f, 0x24);
    private static final Color STRIPE = new Color(0x5a, 0x7c, 0xb0);
    private static final Color STRIPE_DARK = new Color(0x3d, 0x5a, 0x8a);
    private static final Color TEXT = new Color(0xe8, 0xe8, 0xe8);
    private static final Color LINE = new Color(0xc8, 0xc8, 0xc8);

    private static final String[] STATUS_NAMES = {"INTE", "PROT", "MEMR", "INP", "M1", "OUT", "HLTA", "STACK", "WO", "INT"};

    private final Font label = new Font(Font.SANS_SERIF, Font.BOLD, 10);
    private final Font small = new Font(Font.SANS_SERIF, Font.PLAIN, 9);
    private final Font logo = new Font(Font.SANS_SERIF, Font.BOLD, 26);

    private float[] lamps = new float[36];
    private int switches;
    private boolean power = true;
    private Control pressed;
    private boolean pressedUp;
    private Listener listener;
    private double scale = 1;

    public AltairPanel() {
        setPreferredSize(new Dimension(WIDTH, HEIGHT));
        setFocusable(true);
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                requestFocusInWindow();
                press(e.getX() / scale - offsetX(), e.getY() / scale);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (pressed != null) {
                    pressed = null;
                    repaint();
                }
            }
        };
        addMouseListener(mouse);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setLamps(float[] lamps) {
        this.lamps = lamps;
        repaint();
    }

    public int getSwitches() {
        return switches;
    }

    public void setSwitches(int value) {
        switches = value & 0xFFFF;
        repaint();
        if (listener != null) {
            listener.switchesChanged(switches);
        }
    }

    public void setPower(boolean on) {
        power = on;
        repaint();
    }

    /** Shows a control switch pushed (when worked from the keyboard). */
    public void showPressed(Control c, boolean up) {
        pressed = c;
        pressedUp = up;
        repaint();
    }

    public void release() {
        pressed = null;
        repaint();
    }

    // ------------------------------------------------------------------
    // geometry
    // ------------------------------------------------------------------

    /** x of the column of bit i (15 = left). */
    static int column(int bit) {
        int k = 15 - bit;
        return X0 + k * STEP + ((k + 2) / 3) * GAP;
    }

    private static int controlX(int i) {
        return column(15 - 2 * i - 1) - STEP / 2 + 2;
    }

    private double offsetX() {
        return Math.max(0, (getWidth() / scale - WIDTH) / 2);
    }

    private void press(double x, double y) {
        if (Math.abs(y - Y_SWITCHES) < 26) {
            for (int bit = 0; bit < 16; bit++) {
                if (Math.abs(x - column(bit)) < STEP / 2) {
                    setSwitches(switches ^ (1 << bit));
                    return;
                }
            }
        }
        if (Math.abs(y - Y_CONTROLS) < 26) {
            if (Math.abs(x - 60) < 20) {
                power = !power;
                repaint();
                if (listener != null) {
                    listener.power(power);
                }
                return;
            }
            for (Control c : Control.values()) {
                if (Math.abs(x - controlX(c.ordinal())) < STEP / 2 + 4) {
                    boolean up = y < Y_CONTROLS || c.down.isEmpty();
                    pressed = c;
                    pressedUp = up;
                    repaint();
                    if (listener != null && power) {
                        listener.control(c, up);
                    }
                    return;
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // drawing
    // ------------------------------------------------------------------

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        scale = Math.min(getWidth() / (double) WIDTH, getHeight() / (double) HEIGHT);
        g.setColor(PANEL);
        g.fillRect(0, 0, getWidth(), getHeight());
        g.scale(scale, scale);
        g.translate(offsetX(), 0);

        // top stripe with the name
        g.setPaint(new GradientPaint(0, 18, STRIPE, 0, 72, STRIPE_DARK));
        g.fillRect(0, 18, WIDTH, 54);
        g.setColor(TEXT);
        g.setFont(logo);
        g.drawString("ALTAIR 8800", 28, 55);
        g.setFont(small);
        g.drawString("COMPUTER", 30, 67);
        g.setFont(label);
        FontMetrics fm = g.getFontMetrics();
        String emu = "INTEL 8080 · EMULATED IN JEMU";
        g.drawString(emu, WIDTH - 28 - fm.stringWidth(emu), 50);

        // status lamps
        for (int i = 0; i < 10; i++) {
            int x = 40 + i * 58;
            lamp(g, x, Y_TOP_LAMPS, lamp(24 + i));
            centered(g, STATUS_NAMES[i], x, Y_TOP_LAMPS - 16);
        }
        g.setColor(LINE);
        g.drawLine(16, Y_TOP_LAMPS + 22, 600, Y_TOP_LAMPS + 22);
        centered(g, "STATUS", 300, Y_TOP_LAMPS + 36);

        // data lamps D7..D0 above A7..A0
        for (int bit = 0; bit < 8; bit++) {
            lamp(g, column(bit), Y_TOP_LAMPS, lamp(16 + bit));
            centered(g, "D" + bit, column(bit), Y_TOP_LAMPS - 16);
        }
        bracket(g, column(7), column(0), Y_TOP_LAMPS + 22, "DATA");

        // WAIT and HLDA, address lamps
        lamp(g, 40, Y_ADDR_LAMPS, lamp(34));
        centered(g, "WAIT", 40, Y_ADDR_LAMPS - 16);
        lamp(g, 98, Y_ADDR_LAMPS, lamp(35));
        centered(g, "HLDA", 98, Y_ADDR_LAMPS - 16);
        for (int bit = 0; bit < 16; bit++) {
            lamp(g, column(bit), Y_ADDR_LAMPS, lamp(bit));
            centered(g, "A" + bit, column(bit), Y_ADDR_LAMPS - 16);
        }
        bracket(g, column(15), column(0), Y_ADDR_LAMPS + 22, "ADDRESS");

        // address / data switches
        for (int bit = 0; bit < 16; bit++) {
            toggle(g, column(bit), Y_SWITCHES, (switches >> bit & 1) != 0);
            centered(g, String.valueOf(bit), column(bit), Y_SWITCHES + 40);
        }
        bracket(g, column(15), column(8), Y_SWITCHES + 50, "SENSE SW.");
        bracket(g, column(7), column(0), Y_SWITCHES + 50, "DATA");

        // power and control switches
        toggle(g, 60, Y_CONTROLS, power);
        centered(g, "ON", 60, Y_CONTROLS - 30);
        centered(g, "OFF", 60, Y_CONTROLS + 40);
        for (Control c : Control.values()) {
            int x = controlX(c.ordinal());
            boolean isPressed = pressed == c;
            control(g, x, Y_CONTROLS, isPressed ? (pressedUp ? 1 : -1) : 0);
            centered(g, c.up, x, Y_CONTROLS - 30);
            centered(g, c.down, x, Y_CONTROLS + 40);
        }
        g.dispose();
    }

    private float lamp(int i) {
        return power && i < lamps.length ? lamps[i] : 0;
    }

    private void centered(Graphics2D g, String text, int x, int y) {
        if (text.isEmpty()) {
            return;
        }
        g.setFont(label);
        g.setColor(TEXT);
        FontMetrics fm = g.getFontMetrics();
        g.drawString(text, x - fm.stringWidth(text) / 2, y);
    }

    private void bracket(Graphics2D g, int x1, int x2, int y, String text) {
        g.setColor(LINE);
        g.setStroke(new BasicStroke(1.2f));
        g.drawLine(x1 - 14, y - 5, x1 - 14, y);
        g.drawLine(x1 - 14, y, x2 + 14, y);
        g.drawLine(x2 + 14, y - 5, x2 + 14, y);
        g.setFont(label);
        FontMetrics fm = g.getFontMetrics();
        int cx = (x1 + x2) / 2;
        int w = fm.stringWidth(text) + 10;
        g.setColor(PANEL);
        g.fillRect(cx - w / 2, y - 6, w, 12);
        g.setColor(TEXT);
        g.drawString(text, cx - fm.stringWidth(text) / 2, y + 4);
    }

    /** A red LED; b = brightness 0..1. */
    private static void lamp(Graphics2D g, int x, int y, float b) {
        float v = (float) Math.sqrt(Math.max(0, Math.min(1, b)));
        if (v > 0.05f) {
            float r = 9 + 7 * v;
            g.setPaint(new RadialGradientPaint(new Point2D.Float(x, y), r,
                    new float[] {0f, 1f},
                    new Color[] {new Color(1f, 0.15f, 0.1f, 0.55f * v), new Color(1f, 0.1f, 0.1f, 0f)}));
            g.fillOval((int) (x - r), (int) (y - r), (int) (2 * r), (int) (2 * r));
        }
        int red = (int) (70 + 185 * v);
        int other = (int) (14 + 90 * v * v);
        g.setPaint(new RadialGradientPaint(new Point2D.Float(x - 2, y - 2), 7,
                new float[] {0f, 1f},
                new Color[] {new Color(Math.min(255, red + 40), Math.min(255, other + 40), Math.min(255, other + 30)),
                    new Color(red, other / 2, other / 2)}));
        g.fillOval(x - 6, y - 6, 12, 12);
        g.setColor(new Color(0, 0, 0, 120));
        g.drawOval(x - 6, y - 6, 12, 12);
    }

    /** A toggle switch, lever up or down. */
    private static void toggle(Graphics2D g, int x, int y, boolean up) {
        lever(g, x, y, up ? 1 : -1);
    }

    /** A control switch: lever in the middle, or pushed up (1) / down (-1). */
    private static void control(Graphics2D g, int x, int y, int state) {
        lever(g, x, y, state);
    }

    private static void lever(Graphics2D g, int x, int y, int state) {
        // the nut
        g.setPaint(new RadialGradientPaint(new Point2D.Float(x - 3, y - 3), 12,
                new float[] {0f, 1f}, new Color[] {new Color(0x8a, 0x8a, 0x90), new Color(0x30, 0x30, 0x34)}));
        g.fillOval(x - 9, y - 9, 18, 18);
        g.setColor(new Color(0x10, 0x10, 0x12));
        g.drawOval(x - 9, y - 9, 18, 18);
        g.setColor(new Color(0x18, 0x18, 0x1a));
        g.fillOval(x - 4, y - 4, 8, 8);
        // the lever (bat handle), seen from the front
        int len = state == 0 ? 6 : 22;
        AffineTransform old = g.getTransform();
        g.translate(x, y);
        if (state < 0) {
            g.scale(1, -1);
        }
        RoundRectangle2D shaft = new RoundRectangle2D.Float(-4, -len, 8, len, 6, 6);
        g.setPaint(new GradientPaint(-4, 0, new Color(0xcc, 0xcc, 0xd0), 4, 0, new Color(0x88, 0x88, 0x90)));
        g.fill(shaft);
        g.setPaint(new GradientPaint(-6, -len, new Color(0xff, 0xff, 0xff), 6, -len, new Color(0x99, 0x99, 0xa0)));
        g.fillOval(-6, -len - 5, 12, 10);
        g.setColor(new Color(0x50, 0x50, 0x58));
        g.drawOval(-6, -len - 5, 12, 10);
        g.setTransform(old);
    }
}
