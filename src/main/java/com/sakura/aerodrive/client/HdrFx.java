package com.sakura.aerodrive.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.sakura.aerodrive.AeroDrive;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/**
 * HDR light for the emissive effects (exhaust plume, OD++ meteor, sparks).
 * <p>
 * Minecraft's world image is 8-bit: additive light clips to flat white. Emissive particles are drawn instead into a
 * half-float (RGBA16F) buffer with real radiance values (the plume's black-body T⁴ brightness spans two orders of
 * magnitude), occluded against the scene depth in the shader. That buffer is then bloomed (a 13-tap downsample chain
 * and tent-filter upsample, as in Jimenez, "Next Generation Post Processing in Call of Duty", 2014), tone mapped
 * ({@code 1 − e^(−exposure·L)}), gamma encoded and screen-blended onto the world, so bright cores keep their gradient
 * and glow into their surroundings. With a shader pack (Iris) or without OpenGL 3 float targets the effects are drawn
 * straight into the world image as before.
 */
final class HdrFx {
    private static final int MIPS = 6;
    private static int width = -1, height = -1, fbo, tex;
    private static final int[] mipFbo = new int[MIPS], mipTex = new int[MIPS], mipW = new int[MIPS], mipH = new int[MIPS];
    private static int vao, downProg, upProg, compProg;
    private static boolean failed;
    /** bloom: the upsample chain sums all MIPS levels, so this is divided by their number */
    static float exposure = 1.0f, bloom = 0.3f / MIPS;

    static boolean available() {
        if (failed || !AeroClientConfig.HDR_EFFECTS.get()) return false;
        return !shaderPackInUse();
    }

    private static Boolean irisPresent;

    private static boolean shaderPackInUse() {
        try {
            if (irisPresent == null) irisPresent = net.neoforged.fml.ModList.get().isLoaded("iris");
            if (!irisPresent) return false;
            Object api = Class.forName("net.irisshaders.iris.api.v0.IrisApi").getMethod("getInstance").invoke(null);
            return (Boolean) api.getClass().getMethod("isShaderPackInUse").invoke(api);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    /** Bind the HDR buffer (cleared) for the emissive batches. False if it can't be used this frame. */
    static boolean begin() {
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        try {
            ensure(main.width, main.height);
        } catch (RuntimeException e) {
            fail(e);
            return false;
        }
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        RenderSystem.viewport(0, 0, width, height);
        RenderSystem.clearColor(0, 0, 0, 0);
        RenderSystem.clear(GL11.GL_COLOR_BUFFER_BIT, Minecraft.ON_OSX);
        return true;
    }

    static int sceneDepth() {
        return Minecraft.getInstance().getMainRenderTarget().getDepthTextureId();
    }

    /** Bloom, tone map and composite the HDR buffer onto the world image; leaves the world target bound. */
    static void end() {
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        GlStateManager._glBindVertexArray(vao);
        // downsample chain
        GlStateManager._glUseProgram(downProg);
        GL20.glUniform1i(GL20.glGetUniformLocation(downProg, "Src"), 0);
        blend(false, 0, 0);
        int src = tex, sw = width, sh = height;
        for (int i = 0; i < MIPS; i++) {
            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, mipFbo[i]);
            RenderSystem.viewport(0, 0, mipW[i], mipH[i]);
            bindTex(0, src);
            GL20.glUniform2f(GL20.glGetUniformLocation(downProg, "Texel"), 1f / sw, 1f / sh);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            src = mipTex[i]; sw = mipW[i]; sh = mipH[i];
        }
        // upsample, adding each level onto the next larger one
        GlStateManager._glUseProgram(upProg);
        GL20.glUniform1i(GL20.glGetUniformLocation(upProg, "Src"), 0);
        blend(true, GL11.GL_ONE, GL11.GL_ONE);
        for (int i = MIPS - 1; i > 0; i--) {
            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, mipFbo[i - 1]);
            RenderSystem.viewport(0, 0, mipW[i - 1], mipH[i - 1]);
            bindTex(0, mipTex[i]);
            GL20.glUniform2f(GL20.glGetUniformLocation(upProg, "Texel"), 1f / mipW[i], 1f / mipH[i]);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        }
        // composite: screen blend of the tone-mapped light over the world
        main.bindWrite(true);
        GlStateManager._glUseProgram(compProg);
        GL20.glUniform1i(GL20.glGetUniformLocation(compProg, "Hdr"), 0);
        GL20.glUniform1i(GL20.glGetUniformLocation(compProg, "Bloom"), 1);
        GL20.glUniform1f(GL20.glGetUniformLocation(compProg, "Exposure"), exposure);
        GL20.glUniform1f(GL20.glGetUniformLocation(compProg, "BloomStrength"), bloom);
        bindTex(0, tex);
        bindTex(1, mipTex[0]);
        blend(true, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_COLOR);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        // hand the GL state back to Minecraft's caches
        bindTex(1, 0);
        bindTex(0, 0);
        GlStateManager._glUseProgram(0);
        GlStateManager._glBindVertexArray(0);
        BufferUploader.invalidate();
        net.minecraft.client.renderer.ShaderInstance current = RenderSystem.getShader();
        if (current != null) current.clear();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableBlend();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
    }

    /**
     * Blend state set on the GL itself and in Minecraft's cache. The effect pass may have enabled blending per draw
     * buffer (glEnablei, for Iris), which the cache doesn't know about, so cached calls alone can silently do nothing.
     */
    static void blend(boolean on, int src, int dst) {
        GlStateManager._enableBlend();   // make the cache disagree with whatever it holds, so the next call reaches GL
        GlStateManager._disableBlend();
        if (!on) return;
        GlStateManager._enableBlend();
        GlStateManager._blendFuncSeparate(src, dst, src, dst);
        org.lwjgl.opengl.GL14.glBlendFuncSeparate(src, dst, src, dst);
    }

    private static void bindTex(int unit, int id) {
        GlStateManager._activeTexture(GL13.GL_TEXTURE0 + unit);
        GlStateManager._bindTexture(id);
    }

    // ------------------------------------------------------------------ resources

    private static void ensure(int w, int h) {
        if (vao == 0) {
            vao = GL30.glGenVertexArrays();
            downProg = program(DOWN);
            upProg = program(UP);
            compProg = program(COMPOSITE);
        }
        if (w == width && h == height) return;
        release();
        width = w; height = h;
        tex = floatTexture(w, h);
        fbo = framebuffer(tex);
        int mw = w, mh = h;
        for (int i = 0; i < MIPS; i++) {
            mw = Math.max(1, mw / 2); mh = Math.max(1, mh / 2);
            mipW[i] = mw; mipH[i] = mh;
            mipTex[i] = floatTexture(mw, mh);
            mipFbo[i] = framebuffer(mipTex[i]);
        }
        Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
    }

    private static int floatTexture(int w, int h) {
        int id = GlStateManager._genTexture();
        GlStateManager._bindTexture(id);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16F, w, h, 0, GL11.GL_RGBA, GL11.GL_FLOAT, (java.nio.ByteBuffer) null);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_EDGE);
        GlStateManager._bindTexture(0);
        return id;
    }

    private static int framebuffer(int texture) {
        int id = GlStateManager.glGenFramebuffers();
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, id);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
        int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
        if (status != GL30.GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException("HDR framebuffer incomplete: " + status);
        return id;
    }

    private static void release() {
        if (fbo != 0) GL30.glDeleteFramebuffers(fbo);
        if (tex != 0) GlStateManager._deleteTexture(tex);
        for (int i = 0; i < MIPS; i++) {
            if (mipFbo[i] != 0) GL30.glDeleteFramebuffers(mipFbo[i]);
            if (mipTex[i] != 0) GlStateManager._deleteTexture(mipTex[i]);
            mipFbo[i] = mipTex[i] = 0;
        }
        fbo = tex = 0;
        width = height = -1;
    }

    private static void fail(Exception e) {
        failed = true;
        AeroDrive.LOG.warn("[AeroDrive] HDR effects disabled, drawing straight into the world image instead", e);
        try { release(); } catch (RuntimeException ignored) {}
        Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
    }

    private static int program(String fragment) {
        int vs = shader(GL20.GL_VERTEX_SHADER, FULLSCREEN), fs = shader(GL20.GL_FRAGMENT_SHADER, fragment);
        int p = GL20.glCreateProgram();
        GL20.glAttachShader(p, vs);
        GL20.glAttachShader(p, fs);
        GL20.glLinkProgram(p);
        if (GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) == 0) throw new IllegalStateException("HDR program: " + GL20.glGetProgramInfoLog(p));
        GL20.glDeleteShader(vs);
        GL20.glDeleteShader(fs);
        return p;
    }

    private static int shader(int type, String src) {
        int s = GL20.glCreateShader(type);
        GL20.glShaderSource(s, src);
        GL20.glCompileShader(s);
        if (GL20.glGetShaderi(s, GL20.GL_COMPILE_STATUS) == 0) throw new IllegalStateException("HDR shader: " + GL20.glGetShaderInfoLog(s));
        return s;
    }

    private static final String FULLSCREEN = """
            #version 150
            out vec2 uv;
            void main() {
                vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                uv = p;
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }
            """;

    /** 13-tap downsample (Jimenez 2014): a box of boxes, weighted so no single bright texel flickers through. */
    private static final String DOWN = """
            #version 150
            uniform sampler2D Src;
            uniform vec2 Texel;
            in vec2 uv;
            out vec4 color;
            vec3 s(vec2 o) { return texture(Src, uv + o * Texel).rgb; }
            void main() {
                vec3 a = s(vec2(-2, 2)), b = s(vec2(0, 2)), c = s(vec2(2, 2));
                vec3 d = s(vec2(-2, 0)), e = s(vec2(0, 0)), f = s(vec2(2, 0));
                vec3 g = s(vec2(-2, -2)), h = s(vec2(0, -2)), i = s(vec2(2, -2));
                vec3 j = s(vec2(-1, 1)), k = s(vec2(1, 1)), l = s(vec2(-1, -1)), m = s(vec2(1, -1));
                vec3 r = e * 0.125 + (a + c + g + i) * 0.03125 + (b + d + f + h) * 0.0625 + (j + k + l + m) * 0.125;
                color = vec4(min(r, vec3(64.0)), 1.0);
            }
            """;

    /** 3x3 tent upsample, added onto the next larger level. */
    private static final String UP = """
            #version 150
            uniform sampler2D Src;
            uniform vec2 Texel;
            in vec2 uv;
            out vec4 color;
            vec3 s(vec2 o) { return texture(Src, uv + o * Texel).rgb; }
            void main() {
                vec3 r = s(vec2(0, 0)) * 4.0
                       + (s(vec2(-1, 0)) + s(vec2(1, 0)) + s(vec2(0, -1)) + s(vec2(0, 1))) * 2.0
                       + s(vec2(-1, -1)) + s(vec2(1, -1)) + s(vec2(-1, 1)) + s(vec2(1, 1));
                color = vec4(r / 16.0, 1.0);
            }
            """;

    /** Tone map (exponential), gamma encode; screen-blended over the world by the blend state. */
    private static final String COMPOSITE = """
            #version 150
            uniform sampler2D Hdr;
            uniform sampler2D Bloom;
            uniform float Exposure;
            uniform float BloomStrength;
            in vec2 uv;
            out vec4 color;
            void main() {
                vec3 l = texture(Hdr, uv).rgb + texture(Bloom, uv).rgb * BloomStrength;
                vec3 m = 1.0 - exp(-l * Exposure);
                color = vec4(pow(m, vec3(1.0 / 2.2)), 1.0);
            }
            """;

    private HdrFx() {}
}
