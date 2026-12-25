package com.snowless.visual.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.Random;

/** Procedural sky. See assets/snowless/sky/LICENSE.txt for credits. */
final class ShaderSky {
    private static final Matrix4f inverse=new Matrix4f(), view=new Matrix4f();
    private static int program,vao,noise,invLoc,lowLoc,midLoc,highLoc,paramsLoc,sunLoc;
    private static int discLoc,starLoc,cloudLoc,skyLoc,windLoc;
    private static double clock;
    private static long last;
    private static double phase;
    private static final String FRAGMENT = """
            #version 150
            in vec2 vNdc;
            out vec4 fragColor;
            uniform sampler2D uNoise;
            uniform vec4 uDisc,uStar,uCloud;
            uniform vec2 uWind;
            uniform int uImage;
            uniform mat4 uInvVP;
            uniform vec3 uLow,uMid,uHigh,uSun;
            uniform vec4 uParams; // phase, cloud cover, light, detail

            // shff/opengl_sky: project the cloud plane, fold octaves into one tiled noise lookup.
            float clouds(vec2 p) {
                mat2 rot=mat2(0.8,0.6,-0.6,0.8);
                vec2 flow=-uParams.x*uWind;
                float n=textureLod(uNoise,p+flow,0.0).r*0.56;
                p=rot*p*2.15;
                n+=textureLod(uNoise,p+flow*1.7,0.0).r*0.29;
                if (uParams.w>0.4) n+=textureLod(uNoise,rot*p*2.3+flow*3.1,0.0).r*0.15;
                else n+=0.075;
                return n;
            }

            // One jittered star per eligible cell, with a derivative-sized soft core.
            float stars(vec3 d) {
                vec2 p=88.0*d.xz/(1.0+d.y);
                vec2 cell=floor(p);
                vec3 seed=textureLod(uNoise,(cell+0.5)/128.0,0.0).rgb;
                vec2 delta=fract(p)-(0.24+seed.xy*0.52);
                float size=clamp(length(fwidth(p))*0.57,0.055,0.175)*uStar.x;
                float core=1.0-smoothstep(0.0,size,length(delta));
                float glow=0.07*max(0.0,1.0-16.0*dot(delta,delta));
                float flicker=1.-uStar.z*(.5+.5*sin(uStar.w*(1.+seed.x)+seed.y*42.));
                return (core+glow)*flicker*smoothstep(1.-max(.0001,uStar.y*.10),1.,seed.z)*step(.001,uStar.y);
            }

            void main() {
                vec4 pos=uInvVP*vec4(vNdc,1.0,1.0);
                vec3 d=normalize(pos.xyz);
                if(uImage!=0) {
                    vec2 st=vec2(.5+atan(d.z,d.x)/6.2831853+uParams.x,.5-asin(clamp(d.y,-1.,1.))/3.14159265);
                    fragColor=vec4(texture(uNoise,st).rgb*uParams.z,1.);
                    return;
                }
                float y=max(d.y,0.0);
                vec3 sky=mix(uLow,uMid,smoothstep(0.0,0.42,y));
                sky=mix(sky,uHigh,smoothstep(0.33,1.0,y));
                float light=clamp(uParams.z,0.0,1.0);
                float elevation=smoothstep(0.01,0.22,y);
                float facing=max(0.0,dot(d,uSun));
                float night=1.0-smoothstep(0.20,0.46,uMid.r+0.18*uMid.g);
                if (night>0.001)
                    sky+=stars(vec3(d.x,y,d.z))*night*elevation*vec3(0.68,0.77,0.98)*light;
                vec3 glow=uDisc.rgb;
                float angular=length(d-uSun);
                float disc=1.-smoothstep(.021*uDisc.w,.032*uDisc.w+.00001,angular);
                sky+=glow*(.16*pow(facing,14.)+.20*pow(facing,150.)+.58*disc)
                    *light*smoothstep(-.02,.08,d.y)*step(.001,uDisc.w);
                if (uParams.y>0.001 && y>0.01) {
                    vec2 uv=0.032*d.xz/(y+0.13);
                    float n=clouds(uv);
                    float threshold=0.89-0.64*uParams.y;
                    float a=smoothstep(threshold-0.10,threshold+0.19,n)*elevation;
                    vec3 shade=mix(mix(uMid,uLow,0.62),uCloud.rgb,uCloud.a)+glow*(0.07+0.19*facing)*light;
                    sky=mix(sky,shade*(0.79+0.34*n),a*min(0.85,uParams.y*4.0));
                }
                fragColor=vec4(clamp(sky,0.0,1.0),1.0);
            }
            """;

    private ShaderSky() {}
    static boolean isReady() { return program!=0 && vao!=0 && noise!=0; }

    static void load() {
        if (isReady()) return;
        int previous=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int row=GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH);
        int x=GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS), y=GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS);
        try {
            program=CustomSkyRenderer.linkSky(FRAGMENT);
            if (program==0) return;
            vao=GL30.glGenVertexArrays();
            invLoc=loc("uInvVP"); lowLoc=loc("uLow"); midLoc=loc("uMid"); highLoc=loc("uHigh");
            discLoc=loc("uDisc"); starLoc=loc("uStar"); cloudLoc=loc("uCloud");
            windLoc=loc("uWind"); skyLoc=loc("uImage");
            paramsLoc=loc("uParams"); sunLoc=loc("uSun");
            byte[] data=new byte[128*128*4];
            new Random(0x51C0FFEE).nextBytes(data);
            ByteBuffer pixels=org.lwjgl.BufferUtils.createByteBuffer(data.length);
            pixels.put(data).flip();
            noise=GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,noise);
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH,0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS,0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS,0);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,GL11.GL_RGBA8,128,128,0,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,pixels);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_LINEAR);
        } catch (RuntimeException | LinkageError e) {
            LoggerFactory.getLogger("snowless-sky").warn("Sky unavailable",e);
            close();
        } finally {
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH,row);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS,x);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS,y);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,previous);
        }
    }

    private static int loc(String name) { return GL20.glGetUniformLocation(program,name); }
    private static void color(int loc,int rgb) {
        GL20.glUniform3f(loc,((rgb>>16)&255)/255f,((rgb>>8)&255)/255f,(rgb&255)/255f);
    }

    static double lightAngle(int mode,float dayAngle) {
        double angle=switch (mode) {
            case SnowlessConfig.SKY_ALPINE -> 0.94;
            case SnowlessConfig.SKY_DUSK -> 1.49;
            case SnowlessConfig.SKY_NIGHT -> -0.75;
            default -> dayAngle*2*Math.PI;
        };
        if (Math.cos(angle)<0) angle+=Math.PI;
        return angle;
    }

    static boolean draw(int mode,CustomSkyRenderer.Palette colors,int weather,SnowlessConfig cfg,
                        boolean paused,float dayAngle) {
        view.set(RenderSystem.getModelViewMatrix()).m30(0).m31(0).m32(0);
        inverse.set(RenderSystem.getProjectionMatrix()).mul(view).invert();
        if (!inverse.isFinite()) return false;
        long now=System.nanoTime();
        if (!paused && last!=0) {
            double dt=Math.min(.1,(now-last)*1e-9);
            clock+=dt;
            phase+=dt*cfg.getSkyMotion()*.000043*(1+cfg.getWeatherWind());
        }
        last=now;
        double angle=lightAngle(mode,dayAngle);
        int prev=GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM), prevVao=GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int unit=GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        int texture=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        boolean blend=GL11.glIsEnabled(GL11.GL_BLEND), cull=GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean depth=GL11.glIsEnabled(GL11.GL_DEPTH_TEST), mask=GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        int depthFunc=GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
        try (MemoryStack stack=MemoryStack.stackPush()) {
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthFunc(GL11.GL_LEQUAL);
            GL11.glDepthMask(false);
            GL30.glBindVertexArray(vao);
            GL20.glUseProgram(program);
            int image=SkyImage.texture(cfg.panorama);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,image==0?noise:image);
            GL20.glUniform1i(skyLoc,image==0?0:1);
            boolean moon=mode==SnowlessConfig.SKY_NIGHT || mode==SnowlessConfig.SKY_WEATHER && Math.cos(dayAngle*Math.PI*2)<0;
            int body=cfg.celestialColors ? (moon?cfg.moonTint:cfg.sunTint) : (moon?0x9ecaFF:0xffba78);
            GL20.glUniform4f(discLoc,(body>>16&255)/255f,(body>>8&255)/255f,(body&255)/255f,moon?cfg.moonScale:cfg.sunScale);
            GL20.glUniform4f(starLoc,cfg.starSize,cfg.starDensity,cfg.twinkle,(float)clock);
            int cloud=cfg.cloudTint;
            GL20.glUniform4f(cloudLoc,(cloud>>16&255)/255f,(cloud>>8&255)/255f,(cloud&255)/255f,cfg.celestialColors?1:0);
            double dir=Math.toRadians(cfg.windAngle);
            GL20.glUniform2f(windLoc,(float)Math.cos(dir)*cfg.getWeatherWind(),(float)Math.sin(dir)*cfg.getWeatherWind());
            color(lowLoc,cfg.celestialColors?cfg.horizonTint:colors.bot()); color(midLoc,colors.mid()); color(highLoc,colors.top());
            GL20.glUniformMatrix4fv(invLoc,false,inverse.get(stack.mallocFloat(16)));
            float cover=Math.clamp(cfg.skyClouds,0f,1f);
            if (weather!=0) cover=Math.min(1f,cover*1.85f);
            GL20.glUniform4f(paramsLoc,(float)phase,cover,cfg.getSkyBrightness()*(weather!=0?.24f:1f),SnowlessClient.perfScale());
            GL20.glUniform3f(sunLoc,(float)-Math.sin(angle),(float)Math.cos(angle),0);
            GL11.glDrawArrays(GL11.GL_TRIANGLES,0,3);
            return true;
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,texture);
            GL13.glActiveTexture(unit);
            GL20.glUseProgram(prev);
            GL30.glBindVertexArray(prevVao);
            GL11.glDepthMask(mask);
            GL11.glDepthFunc(depthFunc);
            if (!depth) GL11.glDisable(GL11.GL_DEPTH_TEST);
            if (blend) GL11.glEnable(GL11.GL_BLEND);
            if (cull) GL11.glEnable(GL11.GL_CULL_FACE);
        }
    }

    static void close() {
        SkyImage.close();
        if (noise!=0) GL11.glDeleteTextures(noise);
        if (vao!=0) GL30.glDeleteVertexArrays(vao);
        if (program!=0) GL20.glDeleteProgram(program);
        noise=vao=program=0;
        last=0;
    }
}
