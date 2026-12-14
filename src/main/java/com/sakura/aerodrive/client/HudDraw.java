package com.sakura.aerodrive.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;

import java.util.HashMap;
import java.util.Map;

/**
 * Vector primitives for the HUD. Everything is built from GUI quads with a one-screen-pixel alpha fringe on every
 * edge, which is what makes lines, rings and glyphs look smooth instead of stair-stepped (the GUI has no MSAA).
 * Text comes from an external TrueType font ({@link HudFont}); if no font file can be loaded, a built-in vector
 * stroke font is used instead. Anything neither can draw (e.g. Chinese) falls back to the vanilla font.
 */
final class HudDraw {
    /** one physical screen pixel in current HUD canvas units; set by the HUD before drawing */
    static float px = 0.5f;

    static int argb(int rgb, float a) {
        int al = (int) (Math.max(0f, Math.min(1f, a)) * 255);
        return (al << 24) | (rgb & 0xFFFFFF);
    }

    // ------------------------------------------------------------------ raw quads

    static void quad(GuiGraphics g, float x1, float y1, float x2, float y2, float x3, float y3, float x4, float y4, int argb) {
        quadC(g, x1, y1, argb, x2, y2, argb, x3, y3, argb, x4, y4, argb);
    }

    /** Quad with a colour per vertex (alpha gradients make the anti-aliasing fringes). */
    static void quadC(GuiGraphics g, float x1, float y1, int c1, float x2, float y2, int c2, float x3, float y3, int c3,
                      float x4, float y4, int c4) {
        if (((c1 | c2 | c3 | c4) >>> 24) == 0) return;
        Matrix4f m = g.pose().last().pose();
        VertexConsumer vc = g.bufferSource().getBuffer(RenderType.gui());
        // the GUI render type back-face culls: keep the same winding as GuiGraphics#fill (negative shoelace area)
        float area = (x1 * y2 - x2 * y1) + (x2 * y3 - x3 * y2) + (x3 * y4 - x4 * y3) + (x4 * y1 - x1 * y4);
        if (area > 0) {
            float tx = x2, ty = y2; x2 = x4; y2 = y4; x4 = tx; y4 = ty;
            int tc = c2; c2 = c4; c4 = tc;
        }
        vertex(vc, m, x1, y1, c1);
        vertex(vc, m, x2, y2, c2);
        vertex(vc, m, x3, y3, c3);
        vertex(vc, m, x4, y4, c4);
    }

    private static void vertex(VertexConsumer vc, Matrix4f m, float x, float y, int c) {
        vc.addVertex(m, x, y, 0).setColor((c >> 16) & 255, (c >> 8) & 255, c & 255, c >>> 24);
    }

    // ------------------------------------------------------------------ anti-aliased shapes

    static void line(GuiGraphics g, float x1, float y1, float x2, float y2, float width, int rgb, float alpha) {
        float dx = x2 - x1, dy = y2 - y1;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 1e-3f || alpha <= 0.004f) return;
        float ux = dx / len, uy = dy / len;
        float nx = -uy, ny = ux;
        // a line thinner than a pixel is drawn one pixel wide but fainter
        float a = alpha * Math.min(1f, width / px);
        float core = Math.max(0f, width - px) / 2f, outer = core + px;
        // extend the ends by half a pixel so the caps get a fringe too
        float ex = ux * px * 0.5f, ey = uy * px * 0.5f;
        float ax = x1 - ex, ay = y1 - ey, bx = x2 + ex, by = y2 + ey;
        int on = argb(rgb, a), off = rgb & 0xFFFFFF;
        if (core > 0) quad(g, ax + nx * core, ay + ny * core, ax - nx * core, ay - ny * core, bx - nx * core, by - ny * core, bx + nx * core, by + ny * core, on);
        quadC(g, ax + nx * core, ay + ny * core, on, ax + nx * outer, ay + ny * outer, off, bx + nx * outer, by + ny * outer, off, bx + nx * core, by + ny * core, on);
        quadC(g, ax - nx * core, ay - ny * core, on, ax - nx * outer, ay - ny * outer, off, bx - nx * outer, by - ny * outer, off, bx - nx * core, by - ny * core, on);
    }

    /** Line with a soft wide halo underneath: the "holographic" look. */
    static void glowLine(GuiGraphics g, float x1, float y1, float x2, float y2, float width, int rgb, float alpha) {
        line(g, x1, y1, x2, y2, width * 3.5f, rgb, alpha * 0.16f);
        line(g, x1, y1, x2, y2, width, rgb, alpha);
    }

    /** Arc from a0 to a1 degrees (0 = right, clockwise on screen). */
    static void arc(GuiGraphics g, float cx, float cy, float r, float a0, float a1, float width, int rgb, float alpha) {
        if (alpha <= 0.004f) return;
        float a = alpha * Math.min(1f, width / px);
        float core = Math.max(0f, width - px) / 2f;
        float rin = r - core, rout = r + core, rin2 = rin - px, rout2 = rout + px;
        int seg = Math.max(2, (int) (Math.abs(a1 - a0) / 3 * Math.max(1f, r / 30f)));
        int on = argb(rgb, a), off = rgb & 0xFFFFFF;
        for (int i = 0; i < seg; i++) {
            double t0 = Math.toRadians(a0 + (a1 - a0) * i / seg), t1 = Math.toRadians(a0 + (a1 - a0) * (i + 1) / seg);
            float c0 = (float) Math.cos(t0), s0 = (float) Math.sin(t0), c1 = (float) Math.cos(t1), s1 = (float) Math.sin(t1);
            if (core > 0)
                quad(g, cx + c0 * rout, cy + s0 * rout, cx + c0 * rin, cy + s0 * rin, cx + c1 * rin, cy + s1 * rin, cx + c1 * rout, cy + s1 * rout, on);
            quadC(g, cx + c0 * rout2, cy + s0 * rout2, off, cx + c0 * rout, cy + s0 * rout, on, cx + c1 * rout, cy + s1 * rout, on, cx + c1 * rout2, cy + s1 * rout2, off);
            quadC(g, cx + c0 * rin, cy + s0 * rin, on, cx + c0 * rin2, cy + s0 * rin2, off, cx + c1 * rin2, cy + s1 * rin2, off, cx + c1 * rin, cy + s1 * rin, on);
        }
    }

    static void glowArc(GuiGraphics g, float cx, float cy, float r, float a0, float a1, float width, int rgb, float alpha) {
        arc(g, cx, cy, r, a0, a1, width * 3.5f, rgb, alpha * 0.14f);
        arc(g, cx, cy, r, a0, a1, width, rgb, alpha);
    }

    /** Radial tick on a circle. */
    static void tick(GuiGraphics g, float cx, float cy, float r0, float r1, float angDeg, float width, int rgb, float alpha) {
        double t = Math.toRadians(angDeg);
        float c = (float) Math.cos(t), s = (float) Math.sin(t);
        line(g, cx + c * r0, cy + s * r0, cx + c * r1, cy + s * r1, width, rgb, alpha);
    }

    static void triangle(GuiGraphics g, float x, float y, float size, float angDeg, int rgb, float alpha) {
        if (alpha <= 0.004f) return;
        double t = Math.toRadians(angDeg);
        float c = (float) Math.cos(t), s = (float) Math.sin(t);
        // tip points along angDeg
        float[] xs = {x + c * size, x - c * size * 0.6f - s * size * 0.7f, x - c * size * 0.6f + s * size * 0.7f};
        float[] ys = {y + s * size, y - s * size * 0.6f + c * size * 0.7f, y - s * size * 0.6f - c * size * 0.7f};
        int on = argb(rgb, alpha), off = rgb & 0xFFFFFF;
        quad(g, xs[0], ys[0], xs[1], ys[1], x, y, xs[2], ys[2], on);
        quad(g, xs[1], ys[1], xs[2], ys[2], x, y, x, y, on);
        // soft outer edges
        float mx = (xs[0] + xs[1] + xs[2]) / 3, my = (ys[0] + ys[1] + ys[2]) / 3;
        for (int i = 0; i < 3; i++) {
            float ax = xs[i], ay = ys[i], bx = xs[(i + 1) % 3], by = ys[(i + 1) % 3];
            float ex = bx - ax, ey = by - ay, l = (float) Math.sqrt(ex * ex + ey * ey);
            float nx = -ey / l * px, ny = ex / l * px;
            if ((ax + nx - mx) * nx + (ay + ny - my) * ny < 0) { nx = -nx; ny = -ny; }
            quadC(g, ax, ay, on, ax + nx, ay + ny, off, bx + nx, by + ny, off, bx, by, on);
        }
    }

    /** Status capsule: translucent body, chamfered outline. */
    static void pill(GuiGraphics g, int x, int y, int w, int h, int rgb, float alpha) {
        if (alpha <= 0.01f) return;
        float c = 3;
        float x2 = x + w, y2 = y + h;
        int body = argb(0x02060A, 0.4f * alpha), tint = argb(rgb, 0.1f * alpha);
        for (int col : new int[]{body, tint}) {
            quad(g, x + c, y, x, y + c, x2, y + c, x2 - c, y, col);
            quad(g, x, y + c, x, y2 - c, x2, y2 - c, x2, y + c, col);
            quad(g, x, y2 - c, x + c, y2, x2 - c, y2, x2, y2 - c, col);
        }
        float a = 0.85f * alpha;
        line(g, x + c, y, x2 - c, y, 1, rgb, a);
        line(g, x + c, y2, x2 - c, y2, 1, rgb, a);
        line(g, x, y + c, x, y2 - c, 1, rgb, a);
        line(g, x2, y + c, x2, y2 - c, 1, rgb, a);
        line(g, x, y + c, x + c, y, 1, rgb, a);
        line(g, x2 - c, y, x2, y + c, 1, rgb, a);
        line(g, x, y2 - c, x + c, y2, 1, rgb, a);
        line(g, x2 - c, y2, x2, y2 - c, 1, rgb, a);
    }

    // ------------------------------------------------------------------ stroke font

    private record Glyph(float advance, float[][] strokes) {}

    private static final Map<Character, Glyph> GLYPHS = new HashMap<>();
    /** glyph grid: x 0..4, y 0 (cap top) .. 6 (baseline) */
    private static final float GRID_H = 6f;
    /** vanilla-sized text: 7 canvas units cap height */
    static final float TEXT_SIZE = 7f;

    private static void glyph(char ch, float advance, String def) {
        String[] parts = def.isEmpty() ? new String[0] : def.split("\\|");
        float[][] strokes = new float[parts.length][];
        for (int i = 0; i < parts.length; i++) {
            String[] pts = parts[i].trim().split("\\s+");
            float[] f = new float[pts.length * 2];
            for (int j = 0; j < pts.length; j++) {
                String[] xy = pts[j].split(",");
                f[j * 2] = Float.parseFloat(xy[0]);
                f[j * 2 + 1] = Float.parseFloat(xy[1]);
            }
            strokes[i] = f;
        }
        GLYPHS.put(ch, new Glyph(advance, strokes));
    }

    static {
        String o = "1,0 3,0 4,1 4,5 3,6 1,6 0,5 0,1 1,0";
        glyph('0', 5, o + "|3,1.5 1,4.5");
        glyph('1', 5, "1,1.2 2.2,0 2.2,6|1,6 3.4,6");
        glyph('2', 5, "0,1 1,0 3,0 4,1 4,2.2 0,6 4,6");
        glyph('3', 5, "0,0 4,0 1.8,2.6 3,2.6 4,3.6 4,5 3,6 1,6 0,5");
        glyph('4', 5, "3,6 3,0 0,4 4,4");
        glyph('5', 5, "4,0 0,0 0,2.6 3,2.6 4,3.6 4,5 3,6 0,6");
        glyph('6', 5, "3.5,0 1,0 0,1 0,5 1,6 3,6 4,5 4,3.6 3,2.6 0,2.6");
        glyph('7', 5, "0,0 4,0 4,1 1.6,6");
        glyph('8', 5, "1,0 3,0 4,1 4,2 3,3 1,3 0,2 0,1 1,0|1,3 0,4 0,5 1,6 3,6 4,5 4,4 3,3");
        glyph('9', 5, "4,3.4 1,3.4 0,2.4 0,1 1,0 3,0 4,1 4,5 3,6 0.5,6");
        glyph('A', 5, "0,6 0,1 1,0 3,0 4,1 4,6|0,3.5 4,3.5");
        glyph('B', 5, "0,3 0,0 3,0 4,1 4,2 3,3 0,3 0,6 3,6 4,5 4,4 3,3");
        glyph('C', 5, "4,0 1,0 0,1 0,5 1,6 4,6");
        glyph('D', 5, "0,0 3,0 4,1 4,5 3,6 0,6 0,0");
        glyph('E', 5, "4,0 0,0 0,6 4,6|0,3 3,3");
        glyph('F', 5, "4,0 0,0 0,6|0,3 3,3");
        glyph('G', 5, "4,1 3,0 1,0 0,1 0,5 1,6 3,6 4,5 4,3.5 2.2,3.5");
        glyph('H', 5, "0,0 0,6|4,0 4,6|0,3 4,3");
        glyph('I', 4, "0.5,0 2.5,0|1.5,0 1.5,6|0.5,6 2.5,6");
        glyph('J', 5, "4,0 4,5 3,6 1,6 0,5");
        glyph('K', 5, "0,0 0,6|4,0 0,3.6|1.3,2.6 4,6");
        glyph('L', 5, "0,0 0,6 4,6");
        glyph('M', 6, "0,6 0,0 2.5,3 5,0 5,6");
        glyph('N', 5, "0,6 0,0 4,6 4,0");
        glyph('O', 5, o);
        glyph('P', 5, "0,6 0,0 3,0 4,1 4,2.5 3,3.5 0,3.5");
        glyph('Q', 5, o + "|2.5,4.5 4,6");
        glyph('R', 5, "0,6 0,0 3,0 4,1 4,2.5 3,3.5 0,3.5|2,3.5 4,6");
        glyph('S', 5, "4,1 3,0 1,0 0,1 0,2 1,3 3,3 4,4 4,5 3,6 1,6 0,5");
        glyph('T', 5, "0,0 4,0|2,0 2,6");
        glyph('U', 5, "0,0 0,5 1,6 3,6 4,5 4,0");
        glyph('V', 5, "0,0 2,6 4,0");
        glyph('W', 6, "0,0 1.2,6 2.5,2.5 3.8,6 5,0");
        glyph('X', 5, "0,0 4,6|4,0 0,6");
        glyph('Y', 5, "0,0 2,3 4,0|2,3 2,6");
        glyph('Z', 5, "0,0 4,0 0,6 4,6");
        glyph('%', 5, "0,6 4,0|0.3,0.3 1.3,0.3 1.3,1.3 0.3,1.3 0.3,0.3|2.7,4.7 3.7,4.7 3.7,5.7 2.7,5.7 2.7,4.7");
        glyph('/', 4.5f, "0.3,6 3.5,0");
        glyph('.', 2, "0.4,5.4 0.4,6 1,6 1,5.4 0.4,5.4");
        glyph(',', 2, "0.8,5.4 0.8,6.2 0.2,7");
        glyph(':', 2, "0.4,1.6 1,1.6 1,2.2 0.4,2.2 0.4,1.6|0.4,4.6 1,4.6 1,5.2 0.4,5.2 0.4,4.6");
        glyph('-', 5, "0.5,3 3.5,3");
        glyph('+', 5, "0.5,3 3.5,3|2,1.5 2,4.5");
        glyph('°', 3, "0.3,0 1.5,0 1.5,1.2 0.3,1.2 0.3,0");
        glyph('[', 3, "2,0 0.5,0 0.5,6 2,6");
        glyph(']', 3, "0,0 1.5,0 1.5,6 0,6");
        glyph('(', 3, "2,0 0.7,1.2 0.7,4.8 2,6");
        glyph(')', 3, "0,0 1.3,1.2 1.3,4.8 0,6");
        glyph('_', 5, "0,6 4,6");
        glyph('<', 4, "3,0.8 0.3,3 3,5.2");
        glyph('>', 4, "0.3,0.8 3,3 0.3,5.2");
        glyph('◆', 5, "2,1 3.5,3 2,5 0.5,3 2,1");
        glyph(' ', 3, "");
    }

    private static boolean strokable(String s) {
        for (int i = 0; i < s.length(); i++) if (!GLYPHS.containsKey(Character.toUpperCase(s.charAt(i)))) return false;
        return true;
    }

    /** Width of {@code s} drawn at cap height {@code size}. */
    static float strokeWidth(String s, float size) {
        float u = size / GRID_H, w = 0;
        for (int i = 0; i < s.length(); i++) w += GLYPHS.get(Character.toUpperCase(s.charAt(i))).advance();
        return Math.max(0, w - 1) * u;
    }

    /** Width of {@code s} as the HUD draws it at normal size (stroke font, or vanilla when it has to fall back). */
    static float tw(Font font, String s) {
        if (HudFont.ready() && HudFont.supports(s)) return HudFont.width(s, TEXT_SIZE);
        return strokable(s) ? strokeWidth(s, TEXT_SIZE) : font.width(s);
    }

    private static void strokeText(GuiGraphics g, String s, float x, float y, float size, int rgb, float alpha) {
        float u = size / GRID_H;
        float w = Math.max(px * 1.2f, size * 0.13f);
        // dark under-stroke keeps the glyphs readable over bright sky
        for (int pass = 0; pass < 2; pass++) {
            boolean shadow = pass == 0;
            float ox = shadow ? w * 0.45f : 0, oy = shadow ? w * 0.45f : 0;
            float sw = shadow ? w * 2.0f : w;
            int col = shadow ? 0x000000 : rgb;
            float a = shadow ? alpha * 0.4f : alpha;
            float cx = x;
            for (int i = 0; i < s.length(); i++) {
                Glyph gl = GLYPHS.get(Character.toUpperCase(s.charAt(i)));
                for (float[] st : gl.strokes()) {
                    for (int j = 0; j + 3 < st.length; j += 2)
                        line(g, cx + st[j] * u + ox, y + st[j + 1] * u + oy, cx + st[j + 2] * u + ox, y + st[j + 3] * u + oy, sw, col, a);
                }
                cx += gl.advance() * u;
            }
        }
    }

    static void text(GuiGraphics g, Font font, String s, float x, float y, int rgb, float alpha) {
        if (alpha < 0.05f) return; // Font treats alpha < 4/255 as opaque
        if (HudFont.ready() && HudFont.supports(s)) { HudFont.draw(g, s, x, y, TEXT_SIZE, rgb, alpha); return; }
        if (strokable(s)) { strokeText(g, s, x, y, TEXT_SIZE, rgb, alpha); return; }
        g.drawString(font, s, Math.round(x), Math.round(y), argb(rgb, alpha), true);
    }

    static void textCentered(GuiGraphics g, Font font, String s, float x, float y, int rgb, float alpha) {
        text(g, font, s, x - tw(font, s) / 2f, y, rgb, alpha);
    }

    static void textRight(GuiGraphics g, Font font, String s, float x, float y, int rgb, float alpha) {
        text(g, font, s, x - tw(font, s), y, rgb, alpha);
    }

    static void bigText(GuiGraphics g, Font font, String s, float x, float y, float scale, int rgb, float alpha, boolean centered) {
        if (alpha < 0.05f) return;
        if (HudFont.ready() && HudFont.supports(s)) {
            float w = HudFont.width(s, TEXT_SIZE * scale);
            HudFont.draw(g, s, centered ? x - w / 2 : x, y, TEXT_SIZE * scale, rgb, alpha);
            return;
        }
        if (strokable(s)) {
            float w = strokeWidth(s, TEXT_SIZE * scale);
            strokeText(g, s, centered ? x - w / 2 : x, y, TEXT_SIZE * scale, rgb, alpha);
            return;
        }
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1);
        g.drawString(font, s, centered ? -font.width(s) / 2 : 0, 0, argb(rgb, alpha), true);
        g.pose().popPose();
    }

    private HudDraw() {}
}
