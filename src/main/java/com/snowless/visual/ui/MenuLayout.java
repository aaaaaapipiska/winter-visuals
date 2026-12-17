package com.snowless.visual.ui;

/** Geometry in design units. Render and pointer events use the same positions. */
record MenuLayout(float scale, float left, float top, boolean preview) {
    static final float WIDTH = 456f, HEIGHT = 304f;
    static final float SIDEBAR = 116f, HEADER = 32f, GAP = 4f, INSET = 8f;
    static final float NAV_HEIGHT = 16f, NAV_STEP = 17f;
    static final int CLIENT_START = 8;

    static MenuLayout fit(int width, int height, double guiScale, boolean camera) {
        float aspect = (float) width / Math.max(1,height);
        boolean preview = camera && aspect >= 1.24f;
        float density = (float) Math.max(1.0, guiScale);
        float ideal = Math.max(1.84f / density, height * .54f / HEIGHT);
        float scale = Math.min(ideal, Math.min(height * .82f / HEIGHT, width * (preview ? .68f : .94f) / WIDTH));
        scale = Math.max(.01f,scale);
        float free = width / scale - WIDTH;
        return new MenuLayout(scale, free * (preview ? .84f : .50f), (height / scale - HEIGHT) * .5f, preview);
    }

    static float navTop(int index) {
        return HEADER + 24f + index * NAV_STEP + (index >= CLIENT_START ? 20f : 0f);
    }

    static float columnWidth(float width) { return (width - GAP) * .5f; }
}
