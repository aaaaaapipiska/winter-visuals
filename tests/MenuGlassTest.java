package com.snowless.visual.ui;

import org.lwjgl.opengl.GL;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL32C.*;

/** Standalone check with LWJGL 3.3.3, no running Minecraft or player required. */
public class MenuGlassTest {
    private static void check(boolean ok, String context) {
        if (!ok) throw new AssertionError(context);
    }

    private static void geometry() {
        for (int[] screen : new int[][]{{854,480},{1366,768},{1920,1080},{2560,1440},{640,800}}) {
            for (int scale = 1; scale <= 5; scale++) {
                int w = (screen[0]+scale-1)/scale, h = (screen[1]+scale-1)/scale;
                for (boolean camera : new boolean[]{true,false}) {
                    MenuLayout m = MenuLayout.fit(w,h,scale,camera);
                    check(m.left() >= 0 && (m.left()+MenuLayout.WIDTH)*m.scale() <= w,"horizontal fit");
                    check(m.top() >= 0 && (m.top()+MenuLayout.HEIGHT)*m.scale() <= h,"vertical fit");
                    if (m.preview()) check(m.left()*m.scale() > w*.25,"player space");
                    else check(Math.abs((m.left()*2+MenuLayout.WIDTH)*m.scale()-w)<.01,"center");
                }
            }
        }
        check(MenuLayout.navTop(13)+MenuLayout.NAV_HEIGHT <= MenuLayout.HEIGHT-30,"profile clearance");
        float content=MenuLayout.WIDTH-MenuLayout.SIDEBAR-2*MenuLayout.INSET;
        check(Math.abs(3*MenuLayout.columnWidth(content)+2*MenuLayout.GAP-content)<.001f,"three columns");
        float[] mesh = MenuMesh.VERTICES;
        double area = 0;
        int n = MenuMesh.STRIDE;
        for (int i=MenuMesh.WHOLE*n; i<mesh.length; i+=3*n) {
            double triangle = (mesh[i+n]-mesh[i])*(mesh[i+2*n+1]-mesh[i+1])
                    - (mesh[i+n+1]-mesh[i+1])*(mesh[i+2*n]-mesh[i]);
            check(triangle >= -1e-6,"winding");
            area += triangle / 2;
        }
        check(Math.abs(area-1)<.00001,"complete image");
        System.out.println("Layout and mesh OK, area "+area);
    }

    private static int pixel(int x, int y) {
        int[] p = new int[1];
        glReadPixels(x,y,1,1,GL_RGBA,GL_UNSIGNED_BYTE,p);
        return p[0];
    }

    private static void render() {
        try (MenuGlass glass = new MenuGlass()) {
            glClearColor(1,0,0,1);
            glClear(GL_COLOR_BUFFER_BIT);
            glEnable(GL_DEPTH_TEST);
            glEnable(GL_CULL_FACE);
            glEnable(GL_SCISSOR_TEST);
            glScissor(0,0,1,1);
            glDisable(GL_BLEND);
            glActiveTexture(GL_TEXTURE2);
            check(glass.draw(.25f,.25f,.5f,.5f,.04f,.5f,.5f,1,0,0,false),"glass");
            check(glIsEnabled(GL_SCISSOR_TEST) && glIsEnabled(GL_CULL_FACE) && glIsEnabled(GL_DEPTH_TEST)
                    && !glIsEnabled(GL_BLEND) && glGetInteger(GL_ACTIVE_TEXTURE)==GL_TEXTURE2,"GL state");
            check(glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING)==0 && glGetInteger(GL_READ_FRAMEBUFFER_BINDING)==0,"FBO state");
            check((pixel(0,0)&0xffffff)==255,"background");
            int center = pixel(300,200);
            check((center & 255)>0 && (center & 255)==((center>>8)&255) && (center&255)==((center>>16)&255),"monochrome glass");
            check(glass.draw(.2f,.2f,.6f,.6f,.04f,0,0,1,0,0,false),"resize");
            check(glass.draw(.2f,.2f,.6f,.6f,.04f,0,0,1,0,0,true) && glass.frozen(),"capture");
            glDisable(GL_SCISSOR_TEST);
            glClearColor(0,0,0,1);
            int last = Integer.MAX_VALUE;
            for (float progress : new float[]{.01f,.3f,.6f,.99f}) {
                glClear(GL_COLOR_BUFFER_BIT);
                check(glass.draw(.2f,.2f,.6f,.6f,.04f,0,0,1,0,progress,false),"shatter");
                int[] pixels = new int[600*400];
                glReadPixels(0,0,600,400,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
                int filled = 0;
                for (int p : pixels) if ((p&255)>3) filled++;
                System.out.println(progress+" -> "+filled+" visible pixels");
                check(filled < last && (progress>.9f || filled>1000),"fragment fade");
                last=filled;
            }
            check(glGetError()==GL_NO_ERROR,"GL errors");
        }
    }

    // Same offscreen image and viewport in both runs. These are isolated pass costs, not game FPS.
    private static void benchmark() {
        int fbo = glGenFramebuffers(), texture = glGenTextures();
        try (MenuGlass glass = new MenuGlass()) {
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D,texture);
            glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,1366,768,0,GL_RGBA,GL_UNSIGNED_BYTE,0L);
            glBindTexture(GL_TEXTURE_2D,0);
            glBindFramebuffer(GL_FRAMEBUFFER,fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,texture,0);
            check(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"benchmark target");
            glViewport(0,0,1366,768);
            glClearColor(.48f,.7f,.94f,1);
            MenuLayout m = MenuLayout.fit(1366,768,1,true);
            for (boolean enabled : new boolean[]{false,true}) {
                long[] samples = new long[21];
                for (int i=-5;i<samples.length;i++) {
                    long start = System.nanoTime();
                    glClear(GL_COLOR_BUFFER_BIT);
                    if (enabled) check(glass.draw(m.left()*m.scale()/1366,m.top()*m.scale()/768,
                            MenuLayout.WIDTH*m.scale()/1366,MenuLayout.HEIGHT*m.scale()/768,
                            12f/MenuLayout.HEIGHT,.8f,.3f,1,0,0,false),"pass");
                    glFinish();
                    if (i>=0) samples[i]=System.nanoTime()-start;
                }
                java.util.Arrays.sort(samples);
                System.out.printf("1366x768, glass=%s median %.3f ms%n",enabled,samples[10]/1e6);
            }
            check(glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING)==fbo && glGetError()==GL_NO_ERROR,"offscreen state");
        } finally {
            glDeleteFramebuffers(fbo);
            glDeleteTextures(texture);
        }
    }

    public static void main(String[] args) {
        geometry();
        check(glfwInit(),"GLFW");
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR,3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR,2);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        long win = glfwCreateWindow(600,400,"MenuGlass test",0,0);
        try {
            check(win!=0,"OpenGL context");
            glfwMakeContextCurrent(win);
            GL.createCapabilities();
            System.out.println(glGetString(GL_RENDERER));
            render();
            benchmark();
        } finally {
            if (win!=0) glfwDestroyWindow(win);
            glfwTerminate();
        }
    }
}
