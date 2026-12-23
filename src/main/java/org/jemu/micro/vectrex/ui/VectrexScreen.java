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
package org.jemu.micro.vectrex.ui;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.util.List;

import javax.swing.JComponent;

import org.jemu.micro.vectrex.Vectrex;
import org.jemu.micro.vectrex.Vectrex.Segment;

/**
 * The Vectrex's screen: the beam's path of the last frame, drawn as glowing
 * lines that fade out like the phosphor (P31, short persistence). The screen
 * is upright (about 4:5) and keeps its shape when the window is resized.
 */
public class VectrexScreen extends JComponent {

    private static final long serialVersionUID = 1L;

    /** How long a line stays visible, in cycles (a frame is 30000). */
    public static final long PERSISTENCE = 36_000;

    private static final Color PHOSPHOR = new Color(0xF2, 0xF6, 0xFF);
    private static final Color GLOW = new Color(0x9C, 0xB4, 0xFF);

    private transient List<Segment> segments = List.of();
    private long now;
    private String message;

    public VectrexScreen() {
        setBackground(Color.BLACK);
        setOpaque(true);
        setFocusable(true);
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(495, 615);
    }

    /** New picture: the segments with the time (cycles) they are seen at. */
    public void show(List<Segment> segs, long time) {
        segments = segs;
        now = time;
        repaint();
    }

    /** A text in the middle of the screen (e.g. "paused"), or null. */
    public void setMessage(String text) {
        message = text;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        int w = getWidth();
        int h = getHeight();
        g.setColor(Color.BLACK);
        g.fillRect(0, 0, w, h);
        // the largest 33:41 area in the middle
        double scale = Math.min(w / (2.0 * Vectrex.HALF_WIDTH), h / (2.0 * Vectrex.HALF_HEIGHT));
        double cx = w / 2.0;
        double cy = h / 2.0;
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        float thin = (float) Math.max(1.2, scale * 1.4 / 0.015);
        BasicStroke glowStroke = new BasicStroke(thin * 3.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
        BasicStroke lineStroke = new BasicStroke(thin, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
        Line2D.Double line = new Line2D.Double();
        Ellipse2D.Double dot = new Ellipse2D.Double();
        for (int pass = 0; pass < 2; pass++) {
            g.setStroke(pass == 0 ? glowStroke : lineStroke);
            g.setColor(pass == 0 ? GLOW : PHOSPHOR);
            for (Segment s : segments) {
                double age = Math.max(0, now - s.time());
                float fade = (float) Math.max(0, 1 - 0.6 * age / PERSISTENCE);
                double x0 = cx + s.x0() * scale;
                double y0 = cy - s.y0() * scale;
                double x1 = cx + s.x1() * scale;
                double y1 = cy - s.y1() * scale;
                double len = Math.hypot(x1 - x0, y1 - y0);
                float bright = Math.min(1f, s.brightness() * 1.8f);
                if (len < 0.8) {
                    // a dot: the longer the beam stays, the brighter
                    bright = Math.min(1f, bright * (0.35f + s.cycles() / 12f));
                }
                float alpha = bright * fade * (pass == 0 ? 0.18f : 1f);
                if (alpha <= 0.01f) {
                    continue;
                }
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, Math.min(1f, alpha)));
                if (len < 0.8) {
                    double r = (pass == 0 ? thin * 2.2 : thin * 0.9);
                    dot.setFrame(x0 - r, y0 - r, 2 * r, 2 * r);
                    g.fill(dot);
                } else {
                    line.setLine(x0, y0, x1, y1);
                    g.draw(line);
                }
            }
        }
        if (message != null) {
            g.setComposite(AlphaComposite.SrcOver);
            g.setColor(new Color(0x90, 0xA0, 0xC0));
            g.setFont(getFont().deriveFont(14f));
            int tw = g.getFontMetrics().stringWidth(message);
            g.drawString(message, (int) (cx - tw / 2.0), h - 20);
        }
        g.dispose();
    }
}
