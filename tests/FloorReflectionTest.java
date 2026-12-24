import java.nio.file.Files;
import java.nio.file.Path;
import org.lwjgl.opengl.GL;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL32C.*;

// Run from the project root with LWJGL 3.3.3 core, glfw, opengl and their natives.
public final class FloorReflectionTest {
    private static final int SIZE=128;
    private static int program(String file,String vs,String fs) throws Exception {
        String java=Files.readString(Path.of("src/main/java/com/snowless/visual/render/"+file+".java"));
        if (file.equals("ShaderSky"))
            java+=Files.readString(Path.of("src/main/java/com/snowless/visual/render/CustomSkyRenderer.java"));
        int program=glCreateProgram();
        for (String name:new String[]{vs,fs}) {
            int start=java.indexOf("String "+name+" = ");
            if(start<0) throw new AssertionError(name);
            int i=java.indexOf("\"\"\"",start)+3;
            String source=java.substring(i,java.indexOf("\"\"\"",i)).strip();
            int shader=glCreateShader(name.equals(vs)?GL_VERTEX_SHADER:GL_FRAGMENT_SHADER);
            glShaderSource(shader,source);
            glCompileShader(shader);
            if(glGetShaderi(shader,GL_COMPILE_STATUS)==0) throw new AssertionError(glGetShaderInfoLog(shader));
            glAttachShader(program,shader);
            glDeleteShader(shader);
        }
        glLinkProgram(program);
        if(glGetProgrami(program,GL_LINK_STATUS)==0) throw new AssertionError(glGetProgramInfoLog(program));
        return program;
    }

    private static void scene(int p) {
        // A flat floor one unit below the camera and a red stripe on a wall four units away.
        float[] depth=new float[SIZE*SIZE], red=new float[SIZE*SIZE];
        float a=100f/99.9f, b=.1f*a;
        for(int i=0;i<depth.length;i++) {
            float y=2*((i/SIZE+.5f)/SIZE)-1;
            float distance=y<-.25f ? -1/y : 4;
            depth[i]=a-b/distance;
            if(Math.abs(y)<.21f) red[i]=1;
        }
        for(int unit=0;unit<2;unit++) {
            glActiveTexture(GL_TEXTURE0+unit);
            glBindTexture(GL_TEXTURE_2D,glGenTextures());
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
            glTexImage2D(GL_TEXTURE_2D,0,GL_R32F,SIZE,SIZE,0,GL_RED,GL_FLOAT,unit==0?red:depth);
        }
        glUseProgram(p);
        glUniform1i(glGetUniformLocation(p,"uMode"),1);
        glUniform1i(glGetUniformLocation(p,"uDepth"),1);
        glUniform1f(glGetUniformLocation(p,"uGloss"),1);
        glUniform2f(glGetUniformLocation(p,"uScreen"),SIZE,SIZE);
        float c=1-2*a,d=-2*b;
        glUniformMatrix4fv(glGetUniformLocation(p,"uMV"),false,
                new float[]{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1});
        glUniformMatrix4fv(glGetUniformLocation(p,"uProj"),false,
                new float[]{1,0,0,0,0,1,0,0,0,0,c,-1,0,0,d,0});
        glUniformMatrix4fv(glGetUniformLocation(p,"uInvProj"),false,
                new float[]{1,0,0,0,0,1,0,0,0,0,0,1/d,0,0,-1,c/d});
        glViewport(0,0,SIZE,SIZE);
        glBindVertexArray(glGenVertexArrays());
        float reference=-1;
        for(int steps:new int[]{18,12,8,6,8,12,18}) {
            glUniform1i(glGetUniformLocation(p,"uSteps"),steps);
            glClear(GL_COLOR_BUFFER_BIT);
            glDrawArrays(GL_TRIANGLES,0,3);
            float[] rgb=new float[3];
            glReadPixels(64,32,1,1,GL_RGB,GL_FLOAT,rgb);
            int error=glGetError();
            System.out.printf("%d steps: reflected red %.3f, GL %d%n",steps,rgb[0],error);
            if(reference<0) reference=rgb[0];
            if(Math.abs(rgb[0]-reference)>.025f) throw new AssertionError("Reflection brightness changed");
            if(error!=0 || !(rgb[0]>.04f)) throw new AssertionError("Missing wall reflection");
        }
    }

    private static float blue() {
        float[] pixel=new float[3];
        glReadPixels(64,64,1,1,GL_RGB,GL_FLOAT,pixel);
        if (glGetError()!=0 || !(pixel[2]>.01f)) throw new AssertionError("Invalid shader sample");
        return pixel[2];
    }

    private static void skyAndWater(int sky,int floor) {
        float[] identity={1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
        glActiveTexture(GL_TEXTURE0);
        glUseProgram(sky);
        glUniformMatrix4fv(glGetUniformLocation(sky,"uInvVP"),false,identity);
        glUniform3f(glGetUniformLocation(sky,"uLow"),.2f,.4f,.7f);
        glUniform3f(glGetUniformLocation(sky,"uMid"),.1f,.2f,.5f);
        glUniform3f(glGetUniformLocation(sky,"uHigh"),.04f,.07f,.2f);
        glUniform4f(glGetUniformLocation(sky,"uParams"),0,.5f,1,1);
        glUniform3f(glGetUniformLocation(sky,"uSun"),0,1,0);
        glClear(GL_COLOR_BUFFER_BIT);
        glDrawArrays(GL_TRIANGLES,0,3);
        float horizon=blue();
        if(Math.abs(horizon-.7f)>.02f) throw new AssertionError("Unexpected horizon "+horizon);
        glUseProgram(floor);
        glBindBuffer(GL_ARRAY_BUFFER,glGenBuffers());
        glBufferData(GL_ARRAY_BUFFER,new float[]{-1,0,-1,3,0,-1,-1,0,3},GL_STATIC_DRAW);
        int pos=glGetAttribLocation(floor,"aPos");
        glEnableVertexAttribArray(pos);
        glVertexAttribPointer(pos,3,GL_FLOAT,false,12,0L);
        glUniformMatrix4fv(glGetUniformLocation(floor,"uProj"),false,
                new float[]{1,0,0,0,0,0,1,0,0,1,0,0,0,0,0,1});
        glUniformMatrix4fv(glGetUniformLocation(floor,"uMV"),false,identity);
        glUniform1i(glGetUniformLocation(floor,"uMode"),3);
        glUniform1f(glGetUniformLocation(floor,"uRadius"),22);
        glUniform1f(glGetUniformLocation(floor,"uEnvDim"),1);
        glUniform3f(glGetUniformLocation(floor,"uCam"),0,2,4);
        glUniform3f(glGetUniformLocation(floor,"uWaterTint"),.1f,.3f,.6f);
        glUniform4f(glGetUniformLocation(floor,"uWater"),.1f,0,0,0);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA,GL_ONE_MINUS_SRC_ALPHA);
        for(float alpha:new float[]{.25f,.75f}) {
            glClear(GL_COLOR_BUFFER_BIT);
            glUniform1f(glGetUniformLocation(floor,"uGloss"),alpha);
            glDrawArrays(GL_TRIANGLES,0,3);
            float result=blue();
            if(Math.abs(result-.6f*alpha)>.02f) throw new AssertionError("Bad water opacity "+result);
            System.out.printf("Sky %.3f, water alpha %.2f -> %.3f%n",horizon,alpha,result);
        }
    }

    public static void main(String[] args) throws Exception {
        if(!glfwInit()) throw new AssertionError("GLFW unavailable");
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR,3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR,2);
        glfwWindowHint(GLFW_OPENGL_PROFILE,GLFW_OPENGL_CORE_PROFILE);
        long win=glfwCreateWindow(SIZE,SIZE,"Floor test",0,0);
        if(win==0) throw new AssertionError("No OpenGL 3.2 context");
        try {
            glfwMakeContextCurrent(win);
            GL.createCapabilities();
            System.out.println(glGetString(GL_RENDERER));
            glDeleteProgram(program("VideoPostProcessor","VERT_SRC","FRAG_SRC"));
            int floor=program("WetFloorRenderer","VERT","FRAG");
            scene(floor);
            skyAndWater(program("ShaderSky","SKY_VERT","FRAGMENT"),floor);
        } finally {
            glfwDestroyWindow(win);
            glfwTerminate();
        }
    }
}
