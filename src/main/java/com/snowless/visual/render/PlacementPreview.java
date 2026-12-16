package com.snowless.visual.render;

/** Границы в блоках относительно блока ног. Верхняя граница не включается. */
record PlacementPreview(int x, int y, int z, int width, int height, int depth, int vertical, int seconds) {
    static PlacementPreview of(boolean trap, float pitch, float yaw, int threshold) {
        int vertical = pitch <= -threshold ? 1 : pitch >= threshold ? -1 : 0;
        if (trap) return new PlacementPreview(-2, vertical - 1, -2, 5, 4, 5, vertical, 15);
        if (vertical != 0) return new PlacementPreview(-2, vertical > 0 ? 2 : -2, -2, 5, 2, 5, vertical, 60);
        return switch (Math.floorMod(Math.round(yaw / 90f), 4)) {
            case 1 -> new PlacementPreview(-3, 0, -2, 2, 5, 5, 0, 20);
            case 2 -> new PlacementPreview(-2, 0, -3, 5, 5, 2, 0, 20);
            case 3 -> new PlacementPreview(2, 0, -2, 2, 5, 5, 0, 20);
            default -> new PlacementPreview(-2, 0, 2, 5, 5, 2, 0, 20);
        };
    }
}
