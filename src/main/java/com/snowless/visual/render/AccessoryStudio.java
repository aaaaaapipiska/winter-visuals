package com.snowless.visual.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig.Accessory;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.RotationAxis;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryStack;
import static org.lwjgl.opengl.GL32C.*;

public final class AccessoryStudio {
    public static final String[] MATERIALS={"Оригинал","Стекло","Металл","Голограмма","Магма","Космос"};
    private static final String VERT="""
        #version 150
        in vec3 position;
        in vec2 uv;
        in vec4 color;
        uniform mat4 mvp,local;
        uniform int kind;
        out vec3 p;
        out vec2 st;
        out vec4 paint;
        flat out int groupId;
        void main(){
            gl_Position=mvp*vec4(position,1.);
            p=(local*vec4(position,1.)).xyz;
            st=uv;
            paint=kind==2?vec4(1.):color;
            groupId=int(color.r+.5);
        }
        """;
    private static final String FRAG="""
        #version 150
        in vec3 p;
        in vec2 st;
        in vec4 paint;
        flat in int groupId;
        uniform int kind,slot,part,material,hasMap;
        uniform sampler2D skin;
        uniform vec4 c0,c1,c2;
        uniform vec3 tint;
        uniform float time,power;
        out vec4 outColor;
        float hash(vec2 p){return fract(sin(dot(p,vec2(43.7,91.3)))*41653.7);}
        float noise(vec2 p){
            vec2 i=floor(p),f=fract(p); f=f*f*(3.-2.*f);
            return mix(mix(hash(i),hash(i+vec2(1,0)),f.x),
                       mix(hash(i+vec2(0,1)),hash(i+1.),f.x),f.y);
        }
        void main(){
            float band=slot==1?(.76-p.y)*2.:slot==2?-p.y:abs(p.x)*.58;
            int k=kind==2?groupId:kind==1?part:int(clamp(floor(band*3.),0.,2.));
            vec4 tone=k==0?c0:k==1?c1:c2;
            vec2 coord=kind!=0?st:slot==1?p.xz*1.35+.5:vec2(.5+p.x*1.7,-p.y);
            vec4 texel=hasMap==1?texture(skin,coord):vec4(1.);
            float a=paint.a*texel.a;
            if(a<.012) discard;
            vec3 base=paint.rgb*tint*texel.rgb;
            if(kind==0 && hasMap==1) base=texel.rgb*(.55+.45*max(paint.r,max(paint.g,paint.b)));
            base=mix(base,tone.rgb*(.4+.6*max(base.r,max(base.g,base.b))),tone.a);
            vec3 col=base;
            vec3 n=normalize(cross(dFdx(p),dFdy(p))+vec3(.000001));
            float rim=pow(1.-abs(n.z),2.);
            float shine=pow(.5+.5*sin(p.y*14.+p.x*5.+time*1.6+n.y*3.),9.);
            if(material==1){
                col=base*.52+vec3(.21,.32,.38)+.46*rim+.54*shine;
                a*=mix(1.,.32+.35*rim+.2*shine,power);
            } else if(material==2){
                col=base*(.24+.68*abs(n.y)) + vec3(.83,.88,1.)*(.09+.78*shine+.19*rim);
            } else if(material==3){
                float scan=.5+.5*sin(p.y*164.+time*6.);
                col=base*.25+vec3(.12,.79,1.)*(.4+rim+.4*scan);
                a*=mix(1.,.36+.36*scan,power);
            } else if(material==4){
                vec2 q=(p.xy+p.z*vec2(.61,.47))*6.;
                float f=noise(q+noise(q*1.8-time*.17)+vec2(0,time*.25));
                float cracks=1.-smoothstep(.015,.116,abs(f-.5));
                col=mix(vec3(.073,.035,.04),vec3(1.,.19,.012),cracks)+vec3(.6,.68,.21)*pow(cracks,5.);
            } else if(material==5){
                vec2 q=p.xy+p.z*.39;
                float cloud=noise(q*3.4+time*.07)*noise(q*8.-time*.12);
                vec2 grid=q*48.;
                float star=step(.94,hash(floor(grid)))*(1.-smoothstep(.0,.21,length(fract(grid)-.5)));
                col=vec3(.016,.018,.074)+vec3(.49,.24,.92)*cloud+star*(.68+.32*sin(time*2.+q.x*70.));
            }
            outColor=vec4(mix(base,col,power),a);
        }
        """;

    private static int program,vao,vbo;
    private static boolean failed;
    private static final Matrix4f frame=new Matrix4f(),mvp=new Matrix4f(),identity=new Matrix4f();
    private static Accessory current;
    private static int slot;
    private static final String[] NAMES={"mvp","local","kind","slot","part","material","hasMap","c0","c1","c2","tint","time","power"};
    private static final int[] loc=new int[NAMES.length];

    public static String label(String name) { return WardrobeFiles.label(name); }
    public static void reload() { WardrobeFiles.clear(); }

    private static void attach(int type,String src) {
        int shader=glCreateShader(type);
        try {
            glShaderSource(shader,src);
            glCompileShader(shader);
            if(glGetShaderi(shader,GL_COMPILE_STATUS)==0) throw new IllegalStateException(glGetShaderInfoLog(shader));
            glAttachShader(program,shader);
        } finally { glDeleteShader(shader); }
    }
    private static boolean ready() {
        if(failed) return false;
        if(program!=0) return true;
        try {
            program=glCreateProgram();
            attach(GL_VERTEX_SHADER,VERT);
            attach(GL_FRAGMENT_SHADER,FRAG);
            glBindAttribLocation(program,0,"position");
            glBindAttribLocation(program,1,"uv");
            glBindAttribLocation(program,2,"color");
            glLinkProgram(program);
            if(glGetProgrami(program,GL_LINK_STATUS)==0) throw new IllegalStateException(glGetProgramInfoLog(program));
            for(int i=0;i<loc.length;i++) loc[i]=glGetUniformLocation(program,NAMES[i]);
            vao=glGenVertexArrays();
            vbo=glGenBuffers();
            return true;
        } catch(RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(AccessoryStudio.class).warn("Using default cosmetic materials",e);
            close(); failed=true; return false;
        }
    }

    static Accessory settings(int id,int style) {
        return SnowlessClient.CONFIG.accessory(id,style);
    }

    static void transform(MatrixStack stack,int id,int style) {
        slot=id;
        current=settings(id,style);
        var a=current;
        stack.translate(a.x,a.y,a.z);
        stack.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(a.yaw));
        stack.multiply(RotationAxis.POSITIVE_X.rotationDegrees(a.pitch));
        stack.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(a.roll));
        stack.scale(a.scale,a.scale,a.scale);
        frame.set(stack.peek().getPositionMatrix()).invert();
    }

    static boolean imported(MatrixStack matrices) {
        if(current.model.isEmpty()) return false;
        var model=WardrobeFiles.get(current.model);
        if(model==null || model.count==0 || !ready()) return false;
        matrices.push();
        try {
            if(slot==1) { matrices.translate(0,.55,0); matrices.scale(.7f,.7f,.7f); }
            else if(slot!=0) matrices.translate(0,-.4,.24);
            draw(matrices.peek().getPositionMatrix(),null,null,model,0,1,1,1);
        } finally { matrices.pop(); }
        return true;
    }

    private static boolean edited() {
        return current!=null && (current.material!=0 || current.first!=0 || current.second!=0 ||
                current.third!=0 || !current.texture.isEmpty());
    }
    static void mesh(BuiltBuffer built) {
        if(!edited() || !ready()) { BufferRenderer.drawWithGlobalProgram(built); return; }
        try(built) { draw(identity,built,null,null,0,1,1,1); }
    }
    static boolean wing(Matrix4f transform,WingModels.Part part,float r,float g,float b) {
        if(!edited() || !ready()) return false;
        draw(transform,null,part,null,part.seg,r,g,b);
        return true;
    }
    private static void color(int index,int argb) {
        glUniform4f(loc[index],(argb>>16&255)/255f,(argb>>8&255)/255f,(argb&255)/255f,(argb>>>24)/255f);
    }

    private static void draw(Matrix4f transform,BuiltBuffer built,WingModels.Part wing,
                             WardrobeFiles.Entry obj,int part,float r,float g,float b) {
        var a=current;
        var custom=WardrobeFiles.get(a.texture);
        int tex=custom!=null && custom.texture!=null?custom.texture.getGlId():
                wing==null?0:MinecraftClient.getInstance().getTextureManager().getTexture(wing.texture).getGlId();
        int old=glGetInteger(GL_CURRENT_PROGRAM),array=glGetInteger(GL_ARRAY_BUFFER_BINDING);
        int prevVao=glGetInteger(GL_VERTEX_ARRAY_BINDING),unit=glGetInteger(GL_ACTIVE_TEXTURE);
        glActiveTexture(GL_TEXTURE0);
        int previous=glGetInteger(GL_TEXTURE_BINDING_2D);
        try(MemoryStack stack=MemoryStack.stackPush()) {
            glUseProgram(program);
            glBindTexture(GL_TEXTURE_2D,tex);
            mvp.set(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix()).mul(transform);
            glUniformMatrix4fv(loc[0],false,mvp.get(stack.mallocFloat(16)));
            glUniformMatrix4fv(loc[1],false,(built!=null?frame:identity).get(stack.mallocFloat(16)));
            glUniform1i(loc[2],obj!=null?2:wing!=null?1:0);
            glUniform1i(loc[3],slot);
            glUniform1i(loc[4],part);
            glUniform1i(loc[5],a.material);
            glUniform1i(loc[6],tex==0?0:1);
            color(7,a.first); color(8,a.second); color(9,a.third);
            glUniform3f(loc[10],r,g,b);
            glUniform1f(loc[11],com.snowless.visual.util.AnimTime.sec());
            glUniform1f(loc[12],a.intensity);
            if(wing!=null) wing.vb.draw();
            else if(obj!=null) {
                glBindVertexArray(obj.vao);
                glDrawArrays(GL_TRIANGLES,0,obj.count);
            } else {
                glBindVertexArray(vao);
                glBindBuffer(GL_ARRAY_BUFFER,vbo);
                var bytes=built.getBuffer();
                glBufferData(GL_ARRAY_BUFFER,bytes,GL_STREAM_DRAW);
                glEnableVertexAttribArray(0);
                glEnableVertexAttribArray(2);
                glVertexAttribPointer(0,3,GL_FLOAT,false,16,0L);
                glVertexAttribPointer(2,4,GL_UNSIGNED_BYTE,true,16,12L);
                glDrawArrays(GL_TRIANGLES,0,bytes.remaining()/16);
            }
        } finally {
            glBindVertexArray(prevVao);
            glBindBuffer(GL_ARRAY_BUFFER,array);
            glBindTexture(GL_TEXTURE_2D,previous);
            glActiveTexture(unit);
            glUseProgram(old);
        }
    }

    public static void close() {
        WardrobeFiles.clear();
        if(program!=0) glDeleteProgram(program);
        if(vao!=0) glDeleteVertexArrays(vao);
        if(vbo!=0) glDeleteBuffers(vbo);
        program=vao=vbo=0;
        failed=false;
    }
}
