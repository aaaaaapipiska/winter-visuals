package com.snowless.visual.ui;

import com.snowless.visual.SnowlessClient;
import com.snowless.visual.config.SnowlessConfig;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

public class ClickGuiScreen extends Screen {

    private enum Category {
        VISUALS("Визуалы"),
        RENDER("Рендер"),
        WORLD("Мир"),
        HUD("Интерфейс"),
        MENU("Меню");

        final String title;
        Category(String title) { this.title = title; }
    }

    private enum ItemType { TOGGLE, COLOR_ROW, PALETTE, MODE, SLIDER }

    private static class ModuleItem {
        final String name;
        final Category category;
        final ItemType type;

        BooleanSupplier boolGetter;
        Consumer<Boolean> boolSetter;
        Runnable onCycle;
        Supplier<String> valueLabel;

        int[] swatchColors;
        IntSupplier indexGetter;
        IntConsumer indexSetter;

        IntSupplier colorA;
        IntSupplier colorB;

        DoubleSupplier sliderGetter;
        DoubleConsumer sliderSetter;

        float toggleAnim;
        float hoverAnim;
        float lastX, lastW;

        static ModuleItem toggle(String name, Category cat, BooleanSupplier g, Consumer<Boolean> s) {
            ModuleItem m = new ModuleItem(name, cat, ItemType.TOGGLE);
            m.boolGetter = g;
            m.boolSetter = s;
            m.toggleAnim = g.getAsBoolean() ? 1f : 0f;
            return m;
        }

        static ModuleItem colorRow(String name, Category cat, int[] swatches,
                                   IntSupplier idxGet, IntConsumer idxSet, Supplier<String> label) {
            ModuleItem m = new ModuleItem(name, cat, ItemType.COLOR_ROW);
            m.swatchColors = swatches;
            m.indexGetter = idxGet;
            m.indexSetter = idxSet;
            m.valueLabel = label;
            return m;
        }

        static ModuleItem palette(String name, Category cat, Runnable onCycle,
                                  Supplier<String> label, IntSupplier colA, IntSupplier colB) {
            ModuleItem m = new ModuleItem(name, cat, ItemType.PALETTE);
            m.onCycle = onCycle;
            m.valueLabel = label;
            m.colorA = colA;
            m.colorB = colB;
            return m;
        }

        static ModuleItem mode(String name, Category cat, Runnable onCycle, Supplier<String> label) {
            ModuleItem m = new ModuleItem(name, cat, ItemType.MODE);
            m.onCycle = onCycle;
            m.valueLabel = label;
            return m;
        }

        static ModuleItem slider(String name, Category cat, DoubleSupplier getter, DoubleConsumer setter, Supplier<String> label) {
            ModuleItem m = new ModuleItem(name, cat, ItemType.SLIDER);
            m.sliderGetter = getter;
            m.sliderSetter = setter;
            m.valueLabel = label;
            return m;
        }

        private ModuleItem(String name, Category category, ItemType type) {
            this.name = name;
            this.category = category;
            this.type = type;
        }

        float getHeight() {
            return (type == ItemType.SLIDER || type == ItemType.COLOR_ROW) ? 34f : 24f;
        }
    }

    private final List<ModuleItem> modules = new ArrayList<>();
    private Category selectedCategory = Category.VISUALS;
    private ModuleItem draggingSlider = null;
    private String searchQuery = "";
    private boolean searchFocused = false;
    private float openAnim = 0f;
    private float scrollY = 0f;
    private float targetScrollY = 0f;
    private long lastFrameNanos = System.nanoTime();

    public ClickGuiScreen() {
        super(Text.literal(SnowlessClient.NAME));
        initModules();
    }

    private void initModules() {
        SnowlessConfig c = SnowlessClient.CONFIG;

        // 1. Визуалы (игрок, ESP, шляпа, тропа, пёрлы)
        modules.add(ModuleItem.toggle("Target ESP", Category.VISUALS,
                () -> c.targetEsp, v -> { c.targetEsp = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Цвет Target ESP", Category.VISUALS, SnowlessConfig.PARTICLE_COLORS,
                () -> Math.floorMod(c.targetEspColorIndex, SnowlessConfig.PARTICLE_COLORS.length),
                idx -> { c.targetEspColorIndex = idx; c.save(); },
                c::getTargetEspColorName));
        modules.add(ModuleItem.toggle("China Hat", Category.VISUALS,
                () -> c.chinaHat, v -> { c.chinaHat = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Цвет шляпы", Category.VISUALS, SnowlessConfig.HAT_COLORS,
                () -> Math.floorMod(c.hatColorIndex, SnowlessConfig.HAT_COLORS.length),
                idx -> { c.hatColorIndex = idx; c.save(); },
                c::getHatColorName));
        modules.add(ModuleItem.slider("Плотность шляпы", Category.VISUALS,
                () -> (c.getHatOpacity() - 0.15f) / 0.85f,
                t -> c.hatOpacity = 0.15f + (float) t * 0.85f,
                () -> Math.round(c.getHatOpacity() * 100f) + "%"));
        modules.add(ModuleItem.toggle("Тропа из спины", Category.VISUALS,
                () -> c.playerTrail, v -> { c.playerTrail = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Цвет тропы", Category.VISUALS, SnowlessConfig.TRAIL_COLORS,
                () -> Math.floorMod(c.trailColorIndex, SnowlessConfig.TRAIL_COLORS.length),
                idx -> { c.trailColorIndex = idx; c.save(); },
                c::getTrailColorName));
        modules.add(ModuleItem.toggle("Траектория перла", Category.VISUALS,
                () -> c.pearlTrajectory, v -> { c.pearlTrajectory = v; c.save(); }));
        modules.add(ModuleItem.toggle("След чужих перлов", Category.VISUALS,
                () -> c.pearlTrails, v -> { c.pearlTrails = v; c.save(); }));
        modules.add(ModuleItem.slider("Гемы при ударе", Category.VISUALS,
                () -> c.getHitCrystalCount() / 20.0,
                t -> c.hitCrystalCount = (int) Math.round(t * 20.0),
                () -> c.getHitCrystalCount() == 0 ? "Выкл" : c.getHitCrystalCount() + " шт"));
        modules.add(ModuleItem.toggle("Автобег", Category.VISUALS,
                () -> c.autoSprint, v -> { c.autoSprint = v; c.save(); }));

        // 2. Рендер (руки, взмах мечом, 4:3, огонь, блоки, цвет удара)
        modules.add(ModuleItem.toggle("Анимация меча", Category.RENDER,
                () -> c.customSwing, v -> { c.customSwing = v; c.save(); }));
        modules.add(ModuleItem.toggle("ViewModel (Руки)", Category.RENDER,
                () -> c.viewModel, v -> { c.viewModel = v; c.save(); }));
        modules.add(ModuleItem.slider("Отдаление рук", Category.RENDER,
                () -> c.getHandDistance() / 0.65f,
                t -> c.handDistance = (float) t * 0.65f,
                () -> String.format(Locale.US, "%.2f", c.getHandDistance())));
        modules.add(ModuleItem.slider("Размер предметов", Category.RENDER,
                () -> (c.getHandScale() - 0.50f) / 0.50f,
                t -> c.handScale = 0.50f + (float) t * 0.50f,
                () -> Math.round(c.getHandScale() * 100f) + "%"));
        modules.add(ModuleItem.toggle("Режим 4:3", Category.RENDER,
                () -> c.aspect43, v -> { c.aspect43 = v; c.save(); }));
        modules.add(ModuleItem.toggle("Скрыть огонь", Category.RENDER,
                () -> c.noFireOverlay, v -> { c.noFireOverlay = v; c.save(); }));
        modules.add(ModuleItem.toggle("Подсветка блока", Category.RENDER,
                () -> c.blockOverlay, v -> { c.blockOverlay = v; c.save(); }));
        modules.add(ModuleItem.palette("Палитра блока", Category.RENDER,
                () -> { c.blockPaletteIndex = (c.blockPaletteIndex + 1) % SnowlessConfig.PALETTE_NAMES.length; c.save(); },
                c::getPaletteName, c::getPaletteStart, c::getPaletteEnd));
        modules.add(ModuleItem.toggle("Цвет при ударе", Category.RENDER,
                () -> c.hitColor, v -> { c.hitColor = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Оттенок удара", Category.RENDER, SnowlessConfig.HIT_COLORS,
                () -> Math.floorMod(c.hitColorIndex, SnowlessConfig.HIT_COLORS.length),
                idx -> { c.hitColorIndex = idx; c.save(); },
                c::getHitColorName));

        // 3. Мир (небо, туман, буря, время, 7 форм частиц, снег)
        modules.add(ModuleItem.toggle("Частицы на карте", Category.WORLD,
                () -> c.whiteCrystals, v -> { c.whiteCrystals = v; c.save(); }));
        modules.add(ModuleItem.mode("Форма частиц", Category.WORLD,
                () -> { c.particleStyle = (c.particleStyle + 1) % SnowlessConfig.PARTICLE_STYLE_NAMES.length; c.save(); },
                c::getParticleStyleName));
        modules.add(ModuleItem.colorRow("Цвет частиц", Category.WORLD, SnowlessConfig.PARTICLE_COLORS,
                () -> Math.floorMod(c.particleColorIndex, SnowlessConfig.PARTICLE_COLORS.length),
                idx -> { c.particleColorIndex = idx; c.save(); },
                c::getParticleColorName));
        modules.add(ModuleItem.toggle("Зимнее небо", Category.WORLD,
                () -> c.customSky, v -> { c.customSky = v; c.save(); }));
        modules.add(ModuleItem.toggle("Густой туман", Category.WORLD,
                () -> c.customFog, v -> { c.customFog = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Цвет тумана", Category.WORLD, SnowlessConfig.FOG_COLORS,
                () -> Math.floorMod(c.fogColorIndex, SnowlessConfig.FOG_COLORS.length),
                idx -> { c.fogColorIndex = idx; c.save(); },
                c::getFogColorName));
        modules.add(ModuleItem.toggle("Буревой свет", Category.WORLD,
                () -> c.stormMood, v -> { c.stormMood = v; c.save(); }));
        modules.add(ModuleItem.mode("Время суток", Category.WORLD,
                () -> { c.timeMode = (c.timeMode + 1) % SnowlessConfig.TIME_MODE_NAMES.length; c.save(); },
                c::getTimeModeName));
        modules.add(ModuleItem.toggle("Хруст снега", Category.WORLD,
                () -> c.snowSteps, v -> { c.snowSteps = v; c.save(); }));

        // 4. Интерфейс (HUD, прицел, инвентарь)
        modules.add(ModuleItem.toggle("HUD и Target HUD", Category.HUD,
                () -> c.hud, v -> { c.hud = v; c.save(); }));
        modules.add(ModuleItem.toggle("Кастом прицел", Category.HUD,
                () -> c.customCrosshair, v -> { c.customCrosshair = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Цвет прицела", Category.HUD, SnowlessConfig.CROSSHAIR_COLORS,
                () -> Math.floorMod(c.crosshairColorIndex, SnowlessConfig.CROSSHAIR_COLORS.length),
                idx -> { c.crosshairColorIndex = idx; c.save(); },
                c::getCrosshairColorName));
        modules.add(ModuleItem.toggle("Кастом инвентарь", Category.HUD,
                () -> c.customInventory, v -> { c.customInventory = v; c.save(); }));
        modules.add(ModuleItem.colorRow("Цвет инвентаря", Category.HUD, SnowlessConfig.INV_COLORS,
                () -> Math.floorMod(c.inventoryColorIndex, SnowlessConfig.INV_COLORS.length),
                idx -> { c.inventoryColorIndex = idx; c.save(); },
                c::getInventoryColorName));

        // 5. Отдельное меню кастома самого меню и экрана
        modules.add(ModuleItem.colorRow("Цвет интерфейса", Category.MENU, SnowlessConfig.UI_ACCENT_COLORS,
                () -> Math.floorMod(c.uiAccentIndex, SnowlessConfig.UI_ACCENT_COLORS.length),
                idx -> { c.uiAccentIndex = idx; c.save(); },
                c::getUiAccentName));
        modules.add(ModuleItem.mode("Формат экрана", Category.MENU,
                () -> { c.aspect43 = !c.aspect43; c.save(); },
                () -> c.aspect43 ? "4:3" : "16:9"));
        modules.add(ModuleItem.colorRow("Цвет инвентаря", Category.MENU, SnowlessConfig.INV_COLORS,
                () -> Math.floorMod(c.inventoryColorIndex, SnowlessConfig.INV_COLORS.length),
                idx -> { c.inventoryColorIndex = idx; c.save(); },
                c::getInventoryColorName));
        modules.add(ModuleItem.colorRow("Цвет прицела", Category.MENU, SnowlessConfig.CROSSHAIR_COLORS,
                () -> Math.floorMod(c.crosshairColorIndex, SnowlessConfig.CROSSHAIR_COLORS.length),
                idx -> { c.crosshairColorIndex = idx; c.save(); },
                c::getCrosshairColorName));
    }

    private List<ModuleItem> getVisibleModules() {
        String q = searchQuery.trim().toLowerCase(Locale.ROOT);
        List<ModuleItem> list = new ArrayList<>();
        for (ModuleItem m : modules) {
            if (!q.isEmpty()) {
                if (m.name.toLowerCase(Locale.ROOT).contains(q)) list.add(m);
            } else if (m.category == selectedCategory) {
                list.add(m);
            }
        }
        return list;
    }

    // Разбиваем видимые модули на 2 компактные колонки как на 1-м видео
    private float computeColumnHeight(List<ModuleItem> items, int colIndex, float gap) {
        float h = 0f;
        for (int i = colIndex; i < items.size(); i += 2) {
            if (h > 0f) h += gap;
            h += items.get(i).getHeight();
        }
        return h;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - lastFrameNanos) / 1_000_000_000f);
        lastFrameNanos = now;

        openAnim = Math.min(1f, openAnim + dt * 8.0f);
        float ease = 1f - (float) Math.pow(1f - openAnim, 3);
        float scale = 0.95f + 0.05f * ease;

        int accent = SnowlessClient.CONFIG.getUiAccent() & 0x00FFFFFF;

        // Компактное минималистичное окно ровно в пропорциях 1-го видео
        float panelW = Math.min(404f, this.width - 20f);
        float panelH = Math.min(234f, this.height - 20f);
        float px = (this.width - panelW) * 0.5f;
        float py = (this.height - panelH) * 0.5f;

        float sideW = 92f;
        float headerH = 26f;
        float contentX = px + sideW + 8f;
        float contentW = panelW - sideW - 16f;
        float cardsStartY = py + headerH + 6f;
        float viewportH = panelH - headerH - 12f;

        float searchW = 92f;
        float searchH = 16f;
        float searchX = px + panelW - searchW - 8f;
        float searchY = py + 5f;

        List<ModuleItem> visible = getVisibleModules();
        float gap = 5f;
        float colW = (contentW - gap) * 0.5f;

        float maxColH = Math.max(computeColumnHeight(visible, 0, gap), computeColumnHeight(visible, 1, gap));
        float maxScroll = Math.max(0f, maxColH + 6f - viewportH);
        targetScrollY = Math.max(0f, Math.min(maxScroll, targetScrollY));
        scrollY += (targetScrollY - scrollY) * Math.min(1f, dt * 16f);

        context.getMatrices().push();
        context.getMatrices().translate(px + panelW * 0.5f, py + panelH * 0.5f, 0f);
        context.getMatrices().scale(scale, scale, 1f);
        context.getMatrices().translate(-(px + panelW * 0.5f), -(py + panelH * 0.5f), 0f);

        // Тёмный полупрозрачный чёрный фон меню (как на 1-м видео)
        GlassUi.drawRoundedGradient(context, px, py, panelW, panelH, 9f,
                GlassUi.applyAlpha(0xCC111319, ease),
                GlassUi.applyAlpha(0xD60C0E13, ease));
        GlassUi.drawRoundedOutline(context, px, py, panelW, panelH, 9f, 0.9f,
                GlassUi.applyAlpha(0x28FFFFFF, ease));

        // Тонкие разделители (вертикальный у сайдбара и горизонтальный под шапкой)
        GlassUi.drawRoundedRect(context, px + sideW, py + 6f, 0.8f, panelH - 12f, 0f, GlassUi.applyAlpha(0x1EFFFFFF, ease));
        GlassUi.drawRoundedRect(context, px + sideW + 6f, py + headerH, contentW + 4f, 0.8f, 0f, GlassUi.applyAlpha(0x1EFFFFFF, ease));

        // Логотип слева сверху
        GlassUi.drawText(context, this.textRenderer, "Snowless", px + 11f, py + 9f,
                GlassUi.applyAlpha(0xFFF2F5FA, ease), 0.92f);
        GlassUi.drawCircle(context, px + sideW - 11f, py + 13f, 2.5f, GlassUi.applyAlpha(0xFF000000 | accent, ease));

        // Категории слева
        float catY = py + 34f;
        for (Category cat : Category.values()) {
            boolean active = (cat == selectedCategory && searchQuery.isEmpty());
            boolean hovered = isInside(mouseX, mouseY, px + 6f, catY, sideW - 12f, 21f);
            if (active) {
                GlassUi.drawRoundedRect(context, px + 6f, catY, sideW - 12f, 21f, 5f,
                        GlassUi.applyAlpha(0x24000000 | accent, ease));
                GlassUi.drawRoundedRect(context, px + 6f, catY + 4f, 2.2f, 13f, 1.1f,
                        GlassUi.applyAlpha(0xFF000000 | accent, ease));
            } else if (hovered) {
                GlassUi.drawRoundedRect(context, px + 6f, catY, sideW - 12f, 21f, 5f,
                        GlassUi.applyAlpha(0x16FFFFFF, ease));
            }
            int colText = active ? 0xFFFFFFFF : 0xFF9EA8B8;
            GlassUi.drawText(context, this.textRenderer, cat.title, px + 14f, catY + 6.5f,
                    GlassUi.applyAlpha(colText, ease), 0.80f);
            catY += 24f;
        }

        // Нижняя компактная плашка с ником игрока (как на 1-м видео)
        float footY = py + panelH - 25f;
        GlassUi.drawRoundedRect(context, px + 6f, footY, sideW - 12f, 19f, 5f, GlassUi.applyAlpha(0x661C2029, ease));
        GlassUi.drawCircle(context, px + 14f, footY + 9.5f, 3.0f, GlassUi.applyAlpha(0xFF000000 | accent, ease));
        MinecraftClient mc = MinecraftClient.getInstance();
        String nick = (mc != null && mc.getSession() != null) ? mc.getSession().getUsername() : "User";
        if (nick.length() > 10) nick = nick.substring(0, 10);
        GlassUi.drawText(context, this.textRenderer, nick, px + 21f, footY + 6f,
                GlassUi.applyAlpha(0xFFD6DCE6, ease), 0.72f);

        // Шапка раздела + мини-поиск
        String bread = searchQuery.isEmpty() ? ("Modules  •  " + selectedCategory.title) : "Поиск модулей";
        GlassUi.drawText(context, this.textRenderer, bread, contentX + 1f, py + 9f,
                GlassUi.applyAlpha(0xFFC8D0DC, ease), 0.78f);

        int searchBg = searchFocused ? 0x9920242E : 0x70191C24;
        int searchOutline = searchFocused ? (0xAA000000 | accent) : 0x22FFFFFF;
        GlassUi.drawRoundedRect(context, searchX, searchY, searchW, searchH, 4.5f, GlassUi.applyAlpha(searchBg, ease));
        GlassUi.drawRoundedOutline(context, searchX, searchY, searchW, searchH, 4.5f, 0.8f, GlassUi.applyAlpha(searchOutline, ease));

        boolean blink = searchFocused && ((System.currentTimeMillis() / 500L) % 2L == 0L);
        String searchText = searchQuery.isEmpty() && !searchFocused ? "Поиск..." : searchQuery + (blink ? "|" : "");
        GlassUi.drawText(context, this.textRenderer, searchText, searchX + 6f, searchY + 4.5f,
                GlassUi.applyAlpha(searchQuery.isEmpty() && !searchFocused ? 0xFF7D8696 : 0xFFEBF0F7, ease), 0.72f);

        context.getMatrices().pop();

        // ================= КОМПАКТНЫЕ СТРОКИ В 2 КОЛОНКИ =================
        boolean inViewport = isInside(mouseX, mouseY, contentX - 2f, cardsStartY - 2f, contentW + 4f, viewportH + 4f);
        context.enableScissor(
                (int) (contentX - 3f),
                (int) (cardsStartY - 2f),
                (int) (px + panelW - 5f),
                (int) (py + panelH - 5f)
        );

        float[] colY = { cardsStartY - scrollY, cardsStartY - scrollY };

        for (int i = 0; i < visible.size(); i++) {
            ModuleItem m = visible.get(i);
            int col = i % 2;
            float cx = contentX + col * (colW + gap);
            float cy = colY[col];
            float ch = m.getHeight();
            colY[col] += ch + gap;

            m.lastX = cx;
            m.lastW = colW;
            if (cy + ch < cardsStartY - 4f || cy > py + panelH) continue;

            boolean enabled = m.type != ItemType.TOGGLE || m.boolGetter.getAsBoolean();
            boolean hovered = (draggingSlider == m) || (inViewport && isInside(mouseX, mouseY, cx, cy, colW, ch));

            float targetToggle = enabled ? 1f : 0f;
            m.toggleAnim += (targetToggle - m.toggleAnim) * Math.min(1f, dt * 15f);
            float targetHover = hovered ? 1f : 0f;
            m.hoverAnim += (targetHover - m.hoverAnim) * Math.min(1f, dt * 13f);

            int rowBg = GlassUi.lerpColor(0x881A1D24, 0xAA232732, m.hoverAnim);
            int rowBorder = m.type == ItemType.TOGGLE && enabled
                    ? GlassUi.lerpColor(0x20FFFFFF, 0x66000000 | accent, m.toggleAnim)
                    : GlassUi.lerpColor(0x18FFFFFF, 0x3AFFFFFF, m.hoverAnim);

            GlassUi.drawRoundedRect(context, cx, cy, colW, ch, 5.5f, GlassUi.applyAlpha(rowBg, ease));
            GlassUi.drawRoundedOutline(context, cx, cy, colW, ch, 5.5f, 0.75f, GlassUi.applyAlpha(rowBorder, ease));

            int titleCol = (m.type == ItemType.TOGGLE && !enabled) ? 0xFFB0B8C6 : 0xFFF2F5FA;
            GlassUi.drawText(context, this.textRenderer, m.name, cx + 8f, cy + (ch > 28f ? 6f : 8f),
                    GlassUi.applyAlpha(titleCol, ease), 0.76f);

            if (m.type == ItemType.TOGGLE) {
                float swW = 22f, swH = 11f;
                float swX = cx + colW - swW - 7f;
                float swY = cy + (ch - swH) * 0.5f;

                int trackCol = GlassUi.lerpColor(0xFF2B2F3B, 0xFF000000 | accent, m.toggleAnim);
                GlassUi.drawRoundedRect(context, swX, swY, swW, swH, swH * 0.5f, GlassUi.applyAlpha(trackCol, ease));

                float knobR = 3.8f;
                float knobX = swX + 5.5f + (swW - 11f) * m.toggleAnim;
                float knobY = swY + swH * 0.5f;
                GlassUi.drawCircle(context, knobX, knobY, knobR, GlassUi.applyAlpha(0xFFF6F9FF, ease));
            } else if (m.type == ItemType.MODE) {
                String lbl = m.valueLabel.get();
                float tw = GlassUi.getTextWidth(this.textRenderer, lbl, 0.70f);
                float pillW = Math.max(36f, tw + 12f);
                float pillH = 14f;
                float pillX = cx + colW - pillW - 6f;
                float pillY = cy + (ch - pillH) * 0.5f;
                GlassUi.drawRoundedRect(context, pillX, pillY, pillW, pillH, 4f,
                        GlassUi.applyAlpha(0x36000000 | accent, ease));
                GlassUi.drawRoundedOutline(context, pillX, pillY, pillW, pillH, 4f, 0.7f,
                        GlassUi.applyAlpha(0x88000000 | accent, ease));
                GlassUi.drawText(context, this.textRenderer, lbl, pillX + (pillW - tw) * 0.5f, pillY + 3.8f,
                        GlassUi.applyAlpha(0xFFFFFFFF, ease), 0.70f);
            } else if (m.type == ItemType.PALETTE) {
                int rgbA = m.colorA.getAsInt() & 0x00FFFFFF;
                int rgbB = m.colorB.getAsInt() & 0x00FFFFFF;
                float yd = cy + ch * 0.5f;
                GlassUi.drawCircle(context, cx + colW - 19f, yd, 4.6f, GlassUi.applyAlpha(0xFF000000 | rgbA, ease));
                GlassUi.drawCircle(context, cx + colW - 11f, yd, 4.6f, GlassUi.applyAlpha(0xFF000000 | rgbB, ease));
            } else if (m.type == ItemType.COLOR_ROW) {
                String val = m.valueLabel.get();
                float tw = GlassUi.getTextWidth(this.textRenderer, val, 0.68f);
                GlassUi.drawText(context, this.textRenderer, val, cx + colW - tw - 7f, cy + 6.5f,
                        GlassUi.applyAlpha(0xFF9EA8B8, ease), 0.68f);

                int count = m.swatchColors.length;
                int selIdx = m.indexGetter.getAsInt();
                float startX = cx + 11f;
                float spacing = Math.min(14.5f, (colW - 22f) / Math.max(1, count - 1));
                float dotY = cy + 23.5f;
                for (int s = 0; s < count; s++) {
                    float dx = startX + s * spacing;
                    int rgb = m.swatchColors[s] & 0x00FFFFFF;
                    boolean sel = (s == selIdx);
                    if (sel) {
                        GlassUi.drawRoundedOutline(context, dx - 5.2f, dotY - 5.2f, 10.4f, 10.4f, 5.2f, 1.0f,
                                GlassUi.applyAlpha(0xFFFFFFFF, ease));
                    }
                    GlassUi.drawCircle(context, dx, dotY, sel ? 3.5f : 3.2f, GlassUi.applyAlpha(0xFF000000 | rgb, ease));
                }
            } else if (m.type == ItemType.SLIDER) {
                String val = m.valueLabel.get();
                float tw = GlassUi.getTextWidth(this.textRenderer, val, 0.68f);
                GlassUi.drawText(context, this.textRenderer, val, cx + colW - tw - 7f, cy + 6.5f,
                        GlassUi.applyAlpha(0xFFB8C2D4, ease), 0.68f);

                float trackX = cx + 8f;
                float trackW = colW - 16f;
                float trackY = cy + 23f;
                float trackH = 3.2f;
                float t = (float) Math.max(0.0, Math.min(1.0, m.sliderGetter.getAsDouble()));

                GlassUi.drawRoundedRect(context, trackX, trackY, trackW, trackH, 1.6f, GlassUi.applyAlpha(0xFF2B2F3B, ease));
                if (t > 0.005f) {
                    GlassUi.drawRoundedRect(context, trackX, trackY, Math.max(trackH, trackW * t), trackH, 1.6f,
                            GlassUi.applyAlpha(0xFF000000 | accent, ease));
                }
                GlassUi.drawCircle(context, trackX + trackW * t, trackY + trackH * 0.5f, 3.6f,
                        GlassUi.applyAlpha(0xFFFFFFFF, ease));
            }
        }

        context.disableScissor();
    }

    private void updateSliderFromMouse(ModuleItem slider, double mouseX) {
        float trackX = slider.lastX + 8f;
        float trackW = Math.max(1f, slider.lastW - 16f);
        double t = Math.max(0.0, Math.min(1.0, (mouseX - trackX) / trackW));
        slider.sliderSetter.accept(t);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        targetScrollY -= (float) (verticalAmount * 22.0);
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) return super.mouseClicked(mouseX, mouseY, button);

        float panelW = Math.min(404f, this.width - 20f);
        float panelH = Math.min(234f, this.height - 20f);
        float px = (this.width - panelW) * 0.5f;
        float py = (this.height - panelH) * 0.5f;

        float sideW = 92f;
        float headerH = 26f;
        float contentX = px + sideW + 8f;
        float contentW = panelW - sideW - 16f;
        float cardsStartY = py + headerH + 6f;
        float viewportH = panelH - headerH - 12f;

        float searchW = 92f, searchH = 16f;
        float searchX = px + panelW - searchW - 8f;
        float searchY = py + 5f;

        if (isInside(mouseX, mouseY, searchX, searchY, searchW, searchH)) {
            searchFocused = true;
            return true;
        } else {
            searchFocused = false;
        }

        // Клик по категориям слева
        float catY = py + 34f;
        for (Category cat : Category.values()) {
            if (isInside(mouseX, mouseY, px + 6f, catY, sideW - 12f, 21f)) {
                selectedCategory = cat;
                searchQuery = "";
                targetScrollY = 0f;
                scrollY = 0f;
                return true;
            }
            catY += 24f;
        }

        if (!isInside(mouseX, mouseY, contentX - 2f, cardsStartY - 2f, contentW + 4f, viewportH + 4f)) {
            return super.mouseClicked(mouseX, mouseY, button);
        }

        List<ModuleItem> visible = getVisibleModules();
        float gap = 5f;
        float colW = (contentW - gap) * 0.5f;
        float[] colY = { cardsStartY - scrollY, cardsStartY - scrollY };

        for (int i = 0; i < visible.size(); i++) {
            ModuleItem m = visible.get(i);
            int col = i % 2;
            float cx = contentX + col * (colW + gap);
            float cy = colY[col];
            float ch = m.getHeight();
            colY[col] += ch + gap;

            if (isInside(mouseX, mouseY, cx, cy, colW, ch)) {
                if (m.type == ItemType.TOGGLE) {
                    m.boolSetter.accept(!m.boolGetter.getAsBoolean());
                } else if (m.type == ItemType.SLIDER) {
                    m.lastX = cx;
                    m.lastW = colW;
                    draggingSlider = m;
                    updateSliderFromMouse(m, mouseX);
                } else if (m.type == ItemType.COLOR_ROW) {
                    int count = m.swatchColors.length;
                    float startX = cx + 11f;
                    float spacing = Math.min(14.5f, (colW - 22f) / Math.max(1, count - 1));
                    float dotY = cy + 23.5f;
                    boolean hitDot = false;
                    for (int s = 0; s < count; s++) {
                        float dx = startX + s * spacing;
                        if (Math.hypot(mouseX - dx, mouseY - dotY) <= 7.0) {
                            m.indexSetter.accept(s);
                            hitDot = true;
                            break;
                        }
                    }
                    if (!hitDot) {
                        m.indexSetter.accept((m.indexGetter.getAsInt() + 1) % count);
                    }
                } else if (m.onCycle != null) {
                    m.onCycle.run();
                }
                return true;
            }
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (draggingSlider != null && button == 0) {
            updateSliderFromMouse(draggingSlider, mouseX);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (draggingSlider != null && button == 0) {
            draggingSlider = null;
            SnowlessClient.CONFIG.save();
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean charTyped(char chr, int modifiers) {
        if (searchFocused && !Character.isISOControl(chr) && searchQuery.length() < 16) {
            searchQuery += chr;
            targetScrollY = 0f;
            scrollY = 0f;
            return true;
        }
        return super.charTyped(chr, modifiers);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (searchFocused) {
            if (keyCode == GLFW.GLFW_KEY_BACKSPACE && !searchQuery.isEmpty()) {
                searchQuery = searchQuery.substring(0, searchQuery.length() - 1);
                targetScrollY = 0f;
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                searchFocused = false;
                if (!searchQuery.isEmpty()) {
                    searchQuery = "";
                    return true;
                }
            }
            if (keyCode == GLFW.GLFW_KEY_ENTER) {
                searchFocused = false;
                return true;
            }
            if (keyCode != GLFW.GLFW_KEY_RIGHT_SHIFT) return true;
        }

        if (keyCode == GLFW.GLFW_KEY_RIGHT_SHIFT || keyCode == GLFW.GLFW_KEY_ESCAPE) {
            this.close();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private static boolean isInside(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }
}