package com.snowless.visual.ui;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import org.lwjgl.system.MemoryStack;
import org.slf4j.LoggerFactory;

import static org.lwjgl.opengl.GL32C.*;

/** ClickGUI and HUD pass. The caller flushes DrawContext before accessing the draw framebuffer.
 * Coordinates are fractions of the viewport, measured from its top left. */
final class MenuGlass implements AutoCloseable {
    private static final String VERT = """
            #version 150
            in vec2 point;
            in vec2 origin;
            in float spin;
            uniform vec4 rect;
            uniform mat2 turn;
            uniform float progress;
            out vec2 uv;
            void main() {
                uv = point;
                vec2 pos = point;
                if (progress > 0.) {
                    float t = progress;
                    vec2 dir = origin - .5;
                    vec2 d = (point - origin) * vec2(1.5, 1.);
                    float r = spin * t * (.1 + .26*t);
                    d = mat2(cos(r),sin(r),-sin(r),cos(r)) * d;
                    d.x *= 1. - t*t * (.15 + abs(spin)*.45);
                    pos = origin + d / vec2(1.5, 1.) * (1.-.1*t);
                    pos += dir * t * (.45 + .22*t) + vec2(.036*spin*t, -.12*t*t);
                }
                gl_Position = vec4((rect.xy + .5*rect.zw + turn*((pos-.5)*rect.zw))*2. - 1., 0., 1.);
            }
            """;

    private static final String FRAG = """
            #version 150
            uniform sampler2D scene;
            uniform vec4 sampleRect;
            uniform mat2 turn;
            uniform vec4 optics;
            uniform vec4 leftTone, midTone, rightTone;
            uniform float stopAt;
            uniform vec2 size;
            uniform vec2 pointer;
            uniform float radius;
            uniform float progress;
            uniform float opacity;
            uniform float tint;
            in vec2 uv;
            out vec4 color;
            void main() {
                vec2 p = (uv - .5) * size;
                vec2 q = abs(p) - size*.5 + radius;
                float dist = length(max(q,0.)) + min(max(q.x,q.y),0.) - radius;
                float aa = max(fwidth(dist),.6);
                float mask = 1. - smoothstep(-aa,0.,dist);
                if (progress > 0.) {
                    color = vec4(texture(scene,uv).rgb, mask * (1.-smoothstep(.09,1.,progress)));
                    return;
                }
                vec2 n = normalize(max(q,0.) + vec2(.0001)) * sign(p);
                float edge = 1.-smoothstep(0.,radius,-dist);
                vec2 at = uv - n * (edge*edge*radius*.58*optics.y)/size;
                vec2 dx = vec2(5.,0.)/size;
                vec2 dy = vec2(0.,5.)/size;
                at = sampleRect.xy + .5*sampleRect.zw + turn*((at-.5)*sampleRect.zw);
                dx *= sampleRect.zw*optics.x;
                dy *= sampleRect.zw*optics.x;
                vec3 rgb = texture(scene,at).rgb*4.;
                rgb += (texture(scene,at+dx).rgb + texture(scene,at-dx).rgb
                      + texture(scene,at+dy).rgb + texture(scene,at-dy).rgb)*2.;
                rgb += texture(scene,at+dx+dy).rgb + texture(scene,at-dx-dy).rgb
                     + texture(scene,at+dx-dy).rgb + texture(scene,at-dx+dy).rgb;
                float luma = dot(rgb,vec3(.2126,.7152,.0722))/16.;
                float light = .12 + .88*abs(dot(n,normalize(vec2(-.52,.85))));
                float glint = exp(-length((pointer-uv)*size)/132.);
                float base = mix(.016,.117,uv.y*.75+(1.-uv.x)*.25) + tint;
                base += .20*luma + optics.z*(.036*glint + .055*edge*edge*light);
                base += optics.z*min(1.,optics.w)*(.12+.36*light+.28*glint)*(1.-smoothstep(0.,aa*max(.1,optics.w),-dist));
                vec3 glass = vec3(base);
                if (sampleRect.z < 1. || sampleRect.w < 1.) {
                    vec3 sceneColor = rgb/16.;
                    glass += .16*(sceneColor-vec3(luma)) + vec3(.0,.006,.015);
                }
                if (stopAt > 0.) {
                    vec4 tone = uv.x < stopAt ? mix(leftTone,midTone,smoothstep(0.,stopAt,uv.x))
                        : mix(midTone,rightTone,smoothstep(stopAt,1.,uv.x));
                    glass = mix(glass,glass*.6+tone.rgb*.37,tone.a);
                }
                color = vec4(glass,mask*opacity);
            }
            """;

    private int program, vao, vbo, texture, fbo, width, height;
    private int optics, leftTone, midTone, rightTone, stopAt;
    float rotation;
    private int turn, sampleRect, rect, size, pointer, progress, radius, opacity, tint;
    private boolean disabled, frozen;

    private boolean hud, captured;
    void beginHud() { hud=true; captured=false; }

    boolean frozen() { return frozen; }

    boolean draw(float x, float y, float w, float h, float round, float mx, float my,
                 float alpha, float shade, float phase, boolean snapshot) {
        if (disabled) return false;
        int target = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        int read = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
        int oldProgram = glGetInteger(GL_CURRENT_PROGRAM);
        int oldVao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        int buffer = glGetInteger(GL_ARRAY_BUFFER_BINDING);
        int unit = glGetInteger(GL_ACTIVE_TEXTURE);
        glActiveTexture(GL_TEXTURE0);
        int tex = glGetInteger(GL_TEXTURE_BINDING_2D);
        boolean depth = glIsEnabled(GL_DEPTH_TEST), scissor = glIsEnabled(GL_SCISSOR_TEST);
        boolean blend = glIsEnabled(GL_BLEND), cull = glIsEnabled(GL_CULL_FACE);
        int src = glGetInteger(GL_BLEND_SRC_RGB), dst = glGetInteger(GL_BLEND_DST_RGB);
        int srcA = glGetInteger(GL_BLEND_SRC_ALPHA), dstA = glGetInteger(GL_BLEND_DST_ALPHA);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer vp = stack.mallocInt(4);
            glGetIntegerv(GL_VIEWPORT, vp);
            int sw = vp.get(2), sh = vp.get(3);
            int left = Math.round(x*sw), bottom = Math.round((1-y-h)*sh);
            int pw = Math.round(w*sw), ph = Math.round(h*sh);
            if (pw < 2 || ph < 2 || (!hud && (left < 0 || bottom < 0 || left+pw > sw || bottom+ph > sh))) return false;
            glDisable(GL_SCISSOR_TEST);
            if (program == 0) init();
            glBindTexture(GL_TEXTURE_2D, texture);
            if (!frozen && !captured) {
                int divisor = !hud && com.snowless.visual.SnowlessClient.CONFIG.glassBlur==0 ? 1 : 4;
                int tw = snapshot ? pw : Math.max(1,(hud ? sw : pw)/divisor);
                int th = snapshot ? ph : Math.max(1,(hud ? sh : ph)/divisor);
                glBindFramebuffer(GL_READ_FRAMEBUFFER, target);
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, fbo);
                if (tw != width || th != height) {
                    glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,tw,th,0,GL_RGBA,GL_UNSIGNED_BYTE,(ByteBuffer)null);
                    glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,texture,0);
                    if (glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE)
                        throw new IllegalStateException("Incomplete menu framebuffer");
                    width = tw;
                    height = th;
                }
                int l = vp.get(0)+left, b = vp.get(1)+bottom;
                if (hud) {
                    glBlitFramebuffer(vp.get(0),vp.get(1),vp.get(0)+sw,vp.get(1)+sh,
                            0,0,tw,th,GL_COLOR_BUFFER_BIT,GL_LINEAR);
                    captured=true;
                } else glBlitFramebuffer(l,b,l+pw,b+ph,0,0,tw,th,GL_COLOR_BUFFER_BIT,snapshot ? GL_NEAREST : GL_LINEAR);
                if (snapshot) {
                    frozen = true;
                    return true;
                }
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER,target);
            }
            glDisable(GL_DEPTH_TEST);
            glDisable(GL_CULL_FACE);
            glEnable(GL_BLEND);
            glBlendFuncSeparate(GL_SRC_ALPHA,GL_ONE_MINUS_SRC_ALPHA,GL_ONE,GL_ONE_MINUS_SRC_ALPHA);
            glUseProgram(program);
            glBindVertexArray(vao);
            float cos=(float)Math.cos(rotation), sin=(float)Math.sin(rotation);
            glUniformMatrix2fv(turn,false,stack.floats(cos,-sin*sw/sh,sin*sh/sw,cos));
            glUniform4f(rect, (float)left/sw, (float)bottom/sh, (float)pw/sw, (float)ph/sh);
            if (hud) glUniform4f(sampleRect,(float)left/sw,(float)bottom/sh,(float)pw/sw,(float)ph/sh);
            else glUniform4f(sampleRect,0,0,1,1);
            var cfg=com.snowless.visual.SnowlessClient.CONFIG;
            glUniform4f(optics,cfg.glassBlur,cfg.glassRefraction,cfg.glassLight,cfg.glassBorder*3);
            glUniform1f(stopAt,cfg.glassGradient ? Math.clamp(cfg.glassStop,.05f,.95f) : -1f);
            if (cfg.glassGradient) {
                tone(leftTone,cfg.glassLeft);
                tone(midTone,cfg.glassCenter);
                tone(rightTone,cfg.glassRight);
            }
            glUniform2f(size,pw,ph);
            glUniform2f(pointer,mx,1-my);
            glUniform1f(progress,phase);
            glUniform1f(radius,round*ph);
            glUniform1f(opacity,alpha);
            glUniform1f(tint,shade);
            int start = frozen ? MenuMesh.WHOLE : 0;
            glDrawArrays(GL_TRIANGLES,start,frozen ? MenuMesh.VERTICES.length/MenuMesh.STRIDE-start : MenuMesh.WHOLE);
            return true;
        } catch (RuntimeException error) {
            disabled = true;
            LoggerFactory.getLogger(MenuGlass.class).warn("Using the flat menu fallback",error);
            return false;
        } finally {
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER,target);
            glBindFramebuffer(GL_READ_FRAMEBUFFER,read);
            glBindVertexArray(oldVao);
            glBindBuffer(GL_ARRAY_BUFFER,buffer);
            glUseProgram(oldProgram);
            glBindTexture(GL_TEXTURE_2D,tex);
            glActiveTexture(unit);
            glBlendFuncSeparate(src,dst,srcA,dstA);
            restore(GL_BLEND,blend);
            restore(GL_DEPTH_TEST,depth);
            restore(GL_CULL_FACE,cull);
            restore(GL_SCISSOR_TEST,scissor);
        }
    }

    private static void restore(int capability, boolean enabled) {
        if (enabled) glEnable(capability); else glDisable(capability);
    }

    private void attach(int type, String source) {
        int shader = glCreateShader(type);
        try {
            glShaderSource(shader,source);
            glCompileShader(shader);
            if (glGetShaderi(shader,GL_COMPILE_STATUS) == 0) throw new IllegalStateException(glGetShaderInfoLog(shader));
            glAttachShader(program,shader);
        } finally {
            glDeleteShader(shader);
        }
    }

    private static void tone(int location,int c) {
        glUniform4f(location,(c>>16&255)/255f,(c>>8&255)/255f,(c&255)/255f,(c>>>24)/255f);
    }

    private void init() {
        program = glCreateProgram();
        attach(GL_VERTEX_SHADER,VERT);
        attach(GL_FRAGMENT_SHADER,FRAG);
        glBindAttribLocation(program,0,"point");
        glBindAttribLocation(program,1,"origin");
        glBindAttribLocation(program,2,"spin");
        glLinkProgram(program);
        if (glGetProgrami(program,GL_LINK_STATUS) == 0) throw new IllegalStateException(glGetProgramInfoLog(program));
        optics=glGetUniformLocation(program,"optics");
        leftTone=glGetUniformLocation(program,"leftTone");
        midTone=glGetUniformLocation(program,"midTone");
        rightTone=glGetUniformLocation(program,"rightTone");
        stopAt=glGetUniformLocation(program,"stopAt");
        turn=glGetUniformLocation(program,"turn");
        sampleRect = glGetUniformLocation(program,"sampleRect");
        rect = glGetUniformLocation(program,"rect");
        size = glGetUniformLocation(program,"size");
        pointer = glGetUniformLocation(program,"pointer");
        progress = glGetUniformLocation(program,"progress");
        radius = glGetUniformLocation(program,"radius");
        opacity = glGetUniformLocation(program,"opacity");
        tint = glGetUniformLocation(program,"tint");
        vao = glGenVertexArrays();
        glBindVertexArray(vao);
        vbo = glGenBuffers();
        glBindBuffer(GL_ARRAY_BUFFER,vbo);
        glBufferData(GL_ARRAY_BUFFER,MenuMesh.VERTICES,GL_STATIC_DRAW);
        for (int i=0;i<3;i++) {
            glEnableVertexAttribArray(i);
            glVertexAttribPointer(i,i==2 ? 1 : 2,GL_FLOAT,false,MenuMesh.STRIDE*Float.BYTES,8L*i);
        }
        fbo = glGenFramebuffers();
        texture = glGenTextures();
        glBindTexture(GL_TEXTURE_2D,texture);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
    }

    @Override public void close() {
        if (texture != 0) glDeleteTextures(texture);
        if (fbo != 0) glDeleteFramebuffers(fbo);
        if (vbo != 0) glDeleteBuffers(vbo);
        if (vao != 0) glDeleteVertexArrays(vao);
        if (program != 0) glDeleteProgram(program);
        texture = fbo = vbo = vao = program = width = height = 0;
        frozen = false;
    }
}
