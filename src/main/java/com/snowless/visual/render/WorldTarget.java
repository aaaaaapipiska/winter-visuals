package com.snowless.visual.render;

import net.minecraft.client.gl.Framebuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** A shader pack may own the current draw target. Never replace its pass with the main FBO. */
final class WorldTarget {
    private WorldTarget() {}

    static boolean active(Framebuffer main) {
        return main!=null && main.fbo>0 &&
                GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)==main.fbo;
    }
}
