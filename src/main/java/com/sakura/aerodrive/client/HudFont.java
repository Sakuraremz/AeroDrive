package com.sakura.aerodrive.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.sakura.aerodrive.AeroDrive;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.stb.STBTTFontinfo;
import org.lwjgl.stb.STBTTPackContext;
import org.lwjgl.stb.STBTTPackedchar;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.lwjgl.stb.STBTruetype.*;

/**
 * HUD text from an external TrueType / OpenType font file, rendered smooth at any size.
 * <p>
 * The font is rasterised once with stb_truetype (bundled with Minecraft via LWJGL) into a 1024x512 glyph atlas at a
 * large size; the atlas gets a full mip chain and trilinear filtering, so glyphs scale down without the pixel-font
 * look. Lookup order: the {@code hudFont} client config path, {@code config/aerodrive/hud_font.ttf} (or .otf), then the
 * bundled Orbitron (SIL Open Font License 1.1, see assets/aerodrive/hud/OFL-Orbitron.txt), then system fonts.
 * If none can be loaded the HUD keeps its built-in vector font.
 * <p>
 * Glyph quads are collected during the HUD pass (already transformed by the GUI pose) and drawn in one call at the end.
 */
final class HudFont {
    private static final ResourceLocation TEXTURE = AeroDrive.id("hud_font_atlas");
    private static final int W = 1024, H = 512;
    private static final float BAKE_PX = 56f;

    private record Glyph(float u0, float v0, float u1, float v1, float xoff, float yoff, float xoff2, float yoff2, float advance) {}

    private static final Map<Integer, Glyph> GLYPHS = new HashMap<>();
    private static boolean tried, ready;
    private static float capPx = 40f;
    static String loadedFrom = "none";

    // queued quads: x,y (4 corners), u,v, colour
    private static final List<float[]> QUADS = new ArrayList<>();

    static boolean ready() {
        if (!tried) {
            tried = true;
            try {
                load();
            } catch (Throwable t) {
                AeroDrive.LOG.warn("[AeroDrive] HUD font unavailable, using the built-in vector font: {}", t.toString());
                ready = false;
            }
        }
        return ready;
    }

    static boolean supports(String s) {
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            if (!GLYPHS.containsKey(cp)) return false;
            i += Character.charCount(cp);
        }
        return true;
    }

    /** Width of {@code s} when its capital letters are {@code size} units tall. */
    static float width(String s, float size) {
        float k = size / capPx, w = 0;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            Glyph g = GLYPHS.get(cp);
            if (g != null) w += g.advance();
            i += Character.charCount(cp);
        }
        return w * k;
    }

    /** Queue {@code s} with its cap-top at (x, y) and capital letters {@code size} units tall. */
    static void draw(GuiGraphics gfx, String s, float x, float y, float size, int rgb, float alpha) {
        Matrix4f m = gfx.pose().last().pose();
        float k = size / capPx;
        float baseline = y + size;
        // soft dark shadow first, then the glyph
        float sh = Math.max(HudDraw.px, size * 0.07f);
        queue(m, s, x + sh, baseline + sh, k, 0x000000, alpha * 0.45f);
        queue(m, s, x, baseline, k, rgb, alpha);
    }

    private static void queue(Matrix4f m, String s, float x, float baseline, float k, int rgb, float alpha) {
        float r = ((rgb >> 16) & 255) / 255f, g = ((rgb >> 8) & 255) / 255f, b = (rgb & 255) / 255f;
        float cx = x;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            Glyph gl = GLYPHS.get(cp);
            if (gl == null) continue;
            if (gl.u1() > gl.u0()) {
                float x0 = cx + gl.xoff() * k, y0 = baseline + gl.yoff() * k, x1 = cx + gl.xoff2() * k, y1 = baseline + gl.yoff2() * k;
                Vector4f p00 = m.transform(new Vector4f(x0, y0, 0, 1)), p01 = m.transform(new Vector4f(x0, y1, 0, 1));
                Vector4f p11 = m.transform(new Vector4f(x1, y1, 0, 1)), p10 = m.transform(new Vector4f(x1, y0, 0, 1));
                QUADS.add(new float[]{p00.x, p00.y, p01.x, p01.y, p11.x, p11.y, p10.x, p10.y, gl.u0(), gl.v0(), gl.u1(), gl.v1(), r, g, b, alpha});
            }
            cx += gl.advance() * k;
        }
    }

    /** Draw everything queued this frame (call once, at the end of the HUD layer). */
    static void flush(GuiGraphics gfx) {
        if (QUADS.isEmpty()) return;
        gfx.flush(); // the HUD's shapes underneath must be drawn first
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, TEXTURE);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        BufferBuilder buf = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        for (float[] q : QUADS) {
            buf.addVertex(q[0], q[1], 0).setUv(q[8], q[9]).setColor(q[12], q[13], q[14], q[15]);
            buf.addVertex(q[2], q[3], 0).setUv(q[8], q[11]).setColor(q[12], q[13], q[14], q[15]);
            buf.addVertex(q[4], q[5], 0).setUv(q[10], q[11]).setColor(q[12], q[13], q[14], q[15]);
            buf.addVertex(q[6], q[7], 0).setUv(q[10], q[9]).setColor(q[12], q[13], q[14], q[15]);
        }
        QUADS.clear();
        MeshData mesh = buf.build();
        if (mesh != null) BufferUploader.drawWithShader(mesh);
        RenderSystem.enableDepthTest();
        RenderSystem.disableBlend();
    }

    // ------------------------------------------------------------------ loading

    private static final String BUNDLED = "/assets/aerodrive/hud/orbitron.ttf";

    /** Font bytes and a description of where they came from. */
    private record Source(byte[] bytes, String name) {}

    private static Source findFont() throws java.io.IOException {
        Minecraft mc = Minecraft.getInstance();
        List<Path> candidates = new ArrayList<>();
        String configured = AeroClientConfig.HUD_FONT.get().trim();
        if (!configured.isEmpty()) candidates.add(Path.of(configured));
        Path dir = mc.gameDirectory.toPath().resolve("config").resolve("aerodrive");
        candidates.add(dir.resolve("hud_font.ttf"));
        candidates.add(dir.resolve("hud_font.otf"));
        for (Path p : candidates) if (Files.isRegularFile(p)) return new Source(Files.readAllBytes(p), p.toString());
        candidates.clear();
        try (var in = HudFont.class.getResourceAsStream(BUNDLED)) {
            if (in != null) return new Source(in.readAllBytes(), "bundled Orbitron");
        }
        String win = System.getenv("WINDIR");
        if (win != null) {
            candidates.add(Path.of(win, "Fonts", "bahnschrift.ttf"));
            candidates.add(Path.of(win, "Fonts", "segoeui.ttf"));
        }
        candidates.add(Path.of("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"));
        candidates.add(Path.of("/usr/share/fonts/TTF/DejaVuSans.ttf"));
        candidates.add(Path.of("/System/Library/Fonts/Helvetica.ttc"));
        for (Path p : candidates) if (Files.isRegularFile(p)) return new Source(Files.readAllBytes(p), p.toString());
        return null;
    }

    private static void load() throws Exception {
        Source file = findFont();
        if (file == null) throw new IllegalStateException("no font file found");
        byte[] bytes = file.bytes();
        ByteBuffer ttf = MemoryUtil.memAlloc(bytes.length).put(bytes).flip();
        ByteBuffer bitmap = MemoryUtil.memAlloc(W * H);
        try (STBTTFontinfo info = STBTTFontinfo.malloc(); STBTTPackContext pc = STBTTPackContext.malloc()) {
            if (!stbtt_InitFont(info, ttf, stbtt_GetFontOffsetForIndex(ttf, 0))) throw new IllegalStateException("bad font " + file.name());
            if (!stbtt_PackBegin(pc, bitmap, W, H, 0, 2, MemoryUtil.NULL)) throw new IllegalStateException("pack failed");
            stbtt_PackSetOversampling(pc, 1, 1);
            int[] extra = {0x00B0 /* ° */, 0x25C6 /* ◆ */, 0x00B7 /* · */};
            try (STBTTPackedchar.Buffer ascii = STBTTPackedchar.malloc(95)) {
                stbtt_PackFontRange(pc, ttf, 0, BAKE_PX, 32, ascii);
                for (int i = 0; i < 95; i++) put(32 + i, ascii.get(i));
            }
            for (int cp : extra) {
                if (stbtt_FindGlyphIndex(info, cp) == 0) continue;
                try (STBTTPackedchar.Buffer one = STBTTPackedchar.malloc(1)) {
                    stbtt_PackFontRange(pc, ttf, 0, BAKE_PX, cp, one);
                    put(cp, one.get(0));
                }
            }
            stbtt_PackEnd(pc);
        } finally {
            MemoryUtil.memFree(ttf);
        }
        Glyph h = GLYPHS.get((int) 'H');
        if (h != null && h.yoff() < 0) capPx = -h.yoff();

        // RGBA atlas: white, coverage in alpha, plus a full box-filtered mip chain
        int levels = 0;
        while ((W >> (levels + 1)) >= 8 && (H >> (levels + 1)) >= 8) levels++;
        NativeImage[] mips = new NativeImage[levels + 1];
        mips[0] = new NativeImage(W, H, false);
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++) mips[0].setPixelRGBA(x, y, ((bitmap.get(y * W + x) & 255) << 24) | 0xFFFFFF);
        MemoryUtil.memFree(bitmap);
        for (int l = 1; l <= levels; l++) {
            NativeImage src = mips[l - 1];
            int w = src.getWidth() / 2, hh = src.getHeight() / 2;
            NativeImage dst = new NativeImage(w, hh, false);
            for (int y = 0; y < hh; y++)
                for (int x = 0; x < w; x++) {
                    int a = ((src.getPixelRGBA(2 * x, 2 * y) >>> 24) + (src.getPixelRGBA(2 * x + 1, 2 * y) >>> 24)
                            + (src.getPixelRGBA(2 * x, 2 * y + 1) >>> 24) + (src.getPixelRGBA(2 * x + 1, 2 * y + 1) >>> 24) + 2) / 4;
                    dst.setPixelRGBA(x, y, (a << 24) | 0xFFFFFF);
                }
            mips[l] = dst;
        }
        Atlas atlas = new Atlas(mips);
        Minecraft.getInstance().getTextureManager().register(TEXTURE, atlas);
        loadedFrom = file.name();
        ready = true;
        AeroDrive.LOG.info("[AeroDrive] HUD font loaded from {} ({} glyphs)", file.name(), GLYPHS.size());
    }

    private static void put(int cp, STBTTPackedchar c) {
        GLYPHS.put(cp, new Glyph(c.x0() / (float) W, c.y0() / (float) H, c.x1() / (float) W, c.y1() / (float) H,
                c.xoff(), c.yoff(), c.xoff2(), c.yoff2(), c.xadvance()));
    }

    /** GL texture holding the glyph atlas and its mip levels, with trilinear filtering. */
    private static final class Atlas extends AbstractTexture {
        private NativeImage[] mips;

        Atlas(NativeImage[] mips) { this.mips = mips; }

        @Override
        public void load(ResourceManager rm) {
            if (mips == null) return; // already uploaded (resource reload)
            TextureUtil.prepareImage(getId(), mips.length - 1, mips[0].getWidth(), mips[0].getHeight());
            for (int l = 0; l < mips.length; l++) {
                mips[l].upload(l, 0, 0, false);
                mips[l].close();
            }
            mips = null;
            setFilter(true, true);
            GlStateManager._texParameter(3553, 10242, 33071); // clamp to edge
            GlStateManager._texParameter(3553, 10243, 33071);
        }
    }

    private HudFont() {}
}
