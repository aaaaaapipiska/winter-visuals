package com.snowless.visual.render;

import com.mojang.blaze3d.platform.GlStateManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;

/** One reusable depth snapshot. The mist and first-person passes run at different times. */
final class SceneDepth {
    private static int depthCopy, copyWidth, copyHeight;

    private SceneDepth() {}

    static void capture(int w, int h) {
        // The main depth attachment is still attached for drawing. Sample a separate snapshot.
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        if (depthCopy == 0) {
            depthCopy = GL11.glGenTextures();
            GlStateManager._bindTexture(depthCopy);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        } else GlStateManager._bindTexture(depthCopy);
        if (w != copyWidth || h != copyHeight) {
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL14.GL_DEPTH_COMPONENT24, w, h, 0,
                    GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT, 0L);
            copyWidth = w;
            copyHeight = h;
        }
        GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, w, h);
    }

    static void shutdown() {
        if (depthCopy != 0) GlStateManager._deleteTexture(depthCopy);
        depthCopy = copyWidth = copyHeight = 0;
    }
}
