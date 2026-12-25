package com.snowless.visual.render;

import com.snowless.visual.config.ParticleProfile;

import com.mojang.blaze3d.systems.RenderSystem;
import com.snowless.visual.SnowlessClient;
import com.snowless.visual.util.AnimTime;
import com.snowless.visual.ui.GlassUi;
import com.snowless.visual.ui.Lang;
import net.minecraft.client.gui.DrawContext;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.ShaderProgramKeys;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.Fog;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ChargedProjectilesComponent;
import net.minecraft.component.type.FireworksComponent;
import net.minecraft.component.type.ItemEnchantmentsComponent;
import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.item.BowItem;
import net.minecraft.item.CrossbowItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Предикты лука, арбалета (мультивыстрел, фейерверк), взрывных зелий, дым за стрелами
 * и помощники для FunTime-предметов. Физика — {@link TrajectoryFx}.
 */
public final class ProjectileHelperRenderer {
    private static final Random RANDOM = new Random();

    private static final class SmokePuff {
        double x, y, z, vx, vy, vz;
        float baseSize;
        int age, maxAge;
    }

    private static final List<SmokePuff> SMOKE_PUFFS = new ArrayList<>();
    private static Map<Integer, Vec3d> LAST_ARROW_POS = new HashMap<>();
    private static Map<Integer, Vec3d> SEEN = new HashMap<>();
    private static Object lastWorldRef = null;

    private ProjectileHelperRenderer() {}

    // ================================================================ дым

    public static void tick(MinecraftClient client) {
        if (SnowlessClient.CONFIG == null || !SnowlessClient.CONFIG.arrowSmokeTrail
                || client.world == null || client.player == null) {
            if (lastWorldRef == null) return;
            lastWorldRef = null;
            SEEN.clear();
            SMOKE_PUFFS.clear();
            LAST_ARROW_POS.clear();
            return;
        }
        if (lastWorldRef != client.world) {
            lastWorldRef = client.world;
            SMOKE_PUFFS.clear();
            LAST_ARROW_POS.clear();
        }

        Iterator<SmokePuff> it = SMOKE_PUFFS.iterator();
        while (it.hasNext()) {
            SmokePuff p = it.next();
            if (++p.age >= p.maxAge) { it.remove(); continue; }
            p.x += p.vx; p.y += p.vy; p.z += p.vz;
            p.vx *= 0.90; p.vz *= 0.90; p.vy *= 0.96;
        }

        SEEN.clear();
        for (PersistentProjectileEntity proj : com.snowless.visual.util.ClientProjectiles.arrows()) {
            Vec3d cur = proj.getPos();
            Vec3d prev = LAST_ARROW_POS.get(proj.getId());
            SEEN.put(proj.getId(), cur);
            if (prev == null) continue;
            double d2 = prev.squaredDistanceTo(cur);
            if (d2 < 0.0009 || d2 > 64.0) continue; // воткнулась / телепорт

            // Плотность от пройденного пути — дым сплошной и при 3 блоках за тик
            int steps = MathHelper.clamp((int) Math.ceil(Math.sqrt(d2) / 0.32), 1, 10);
            if (ParticleStudio.custom(ParticleProfile.ARROW)) {
                for (int i=0;i<steps;i++) ParticleStudio.emit(ParticleProfile.ARROW,prev.lerp(cur,(i+.5)/steps),1);
                continue;
            }
            for (int s = 0; s < steps; s++) {
                double f = (s + RANDOM.nextDouble()) / steps;
                SmokePuff puff = new SmokePuff();
                puff.x = MathHelper.lerp(f, prev.x, cur.x) + (RANDOM.nextDouble() - 0.5) * 0.05;
                puff.y = MathHelper.lerp(f, prev.y, cur.y) + (RANDOM.nextDouble() - 0.5) * 0.05;
                puff.z = MathHelper.lerp(f, prev.z, cur.z) + (RANDOM.nextDouble() - 0.5) * 0.05;
                puff.vx = (RANDOM.nextDouble() - 0.5) * 0.012;
                puff.vy = 0.004 + RANDOM.nextDouble() * 0.006;
                puff.vz = (RANDOM.nextDouble() - 0.5) * 0.012;
                puff.baseSize = 0.07f + RANDOM.nextFloat() * 0.05f;
                puff.maxAge = 18 + RANDOM.nextInt(10);
                SMOKE_PUFFS.add(puff);
            }
        }
        var previous = LAST_ARROW_POS;
        LAST_ARROW_POS = SEEN;
        SEEN = previous;

        int over = SMOKE_PUFFS.size() - 420;
        if (over > 0) SMOKE_PUFFS.subList(0, over).clear();
    }

    // ================================================================ кадр

    public static void render(WorldRenderContext context) {
        if (SnowlessClient.CONFIG == null) return;
        var cfg = SnowlessClient.CONFIG;
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        MatrixStack matrices = context.matrixStack();
        if (player == null || client.world == null || matrices == null) return;

        ItemStack main = player.getMainHandStack();
        ItemStack off = player.getOffHandStack();
        boolean smoke = cfg.arrowSmokeTrail && !SMOKE_PUFFS.isEmpty();
        boolean bow = cfg.bowTrajectory && (isRanged(main) || isRanged(off));
        boolean potion = cfg.potionTrajectory && (isThrowablePotion(main) || isThrowablePotion(off));
        boolean fun = cfg.funtimeHelpers && (funType(main) != null || funType(off) != null);
        if (!smoke && !bow && !potion && !fun) return;

        float tickDelta = context.tickCounter().getTickDelta(false);
        Vec3d cam = context.camera().getPos();
        Matrix4f m = matrices.peek().getPositionMatrix();
        float time = AnimTime.sec();

        Fog prevFog = RenderSystem.getShaderFog();
        BufferBuilder buf = Tessellator.getInstance().begin(VertexFormat.DrawMode.TRIANGLES, VertexFormats.POSITION_COLOR);
        try {
            RenderSystem.setShaderFog(Fog.DUMMY);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(ShaderProgramKeys.POSITION_COLOR);

            if (smoke) renderArrowSmoke(buf, m, context, cam, tickDelta);

            if (bow) {
                if (isRanged(main)) renderRanged(client, player, buf, m, cam, tickDelta, main);
                else renderRanged(client, player, buf, m, cam, tickDelta, off);
            }
            if (potion) {
                renderPotion(client, player, buf, m, cam, tickDelta, isThrowablePotion(main) ? main : off, time);
            }
            if (fun && !renderFunTime(client, player, buf, m, cam, tickDelta, main, time)) {
                renderFunTime(client, player, buf, m, cam, tickDelta, off, time);
            }

            BuiltBuffer built = buf.endNullable();
            if (built != null) BufferRenderer.drawWithGlobalProgram(built);
        } finally {
            RenderSystem.setShaderFog(prevFog);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    /**
     * Дым в цвете из меню (шаблон темы задаёт arrowSmokeColor), вместе с его прозрачностью.
     * Цвет берётся живым, а не запоминается на момент спавна — смена темы сразу видна.
     * Двухслойный: цветной ореол + светлое ядро; к концу жизни уходит в конечный цвет палитры темы.
     */
    private static void renderArrowSmoke(BufferBuilder buf, Matrix4f m, WorldRenderContext context, Vec3d cam, float tickDelta) {
        var cfg = SnowlessClient.CONFIG;
        Quaternionf camRot = context.camera().getRotation();
        Vector3f right = new Vector3f(1f, 0f, 0f).rotate(camRot);
        Vector3f up = new Vector3f(0f, 1f, 0f).rotate(camRot);
        Vec3d look = Vec3d.fromPolar(context.camera().getPitch(), context.camera().getYaw());
        boolean cullBehind = cfg.frustumCulling;
        boolean cullFog = cfg.fogCulling && cfg.customFog;
        double fogCut = cfg.getFogCutoffDistance();
        double fogCutSq = fogCut * fogCut;

        int argb = cfg.arrowSmokeColor;
        int ca = argb >>> 24;
        float opacity = ca == 0 ? 1f : ca / 255f;
        int c0 = argb & 0xFFFFFF, c1 = cfg.getPaletteEnd();

        for (SmokePuff p : SMOKE_PUFFS) {
            float life = (p.age + tickDelta) / (float) p.maxAge;
            if (life >= 1f) continue;
            double rx = p.x + p.vx * tickDelta - cam.x;
            double ry = p.y + p.vy * tickDelta - cam.y;
            double rz = p.z + p.vz * tickDelta - cam.z;
            if (cullBehind && rx * look.x + ry * look.y + rz * look.z < -0.5) continue;
            if (cullFog && rx * rx + ry * ry + rz * rz > fogCutSq) continue;

            float fade = life < 0.12f ? life / 0.12f : (float) Math.pow(1f - (life - 0.12f) / 0.88f, 1.4);
            float radius = p.baseSize * (0.8f + 1.9f * life);
            int col = mix(c0, c1, life * 0.35f);
            int r = (col >> 16) & 0xFF, g = (col >> 8) & 0xFF, b = col & 0xFF;
            float a = fade * opacity;
            smokeDisc(buf, m, right, up, (float) rx, (float) ry, (float) rz, radius, r, g, b, Math.round(120f * a));
            smokeDisc(buf, m, right, up, (float) rx, (float) ry, (float) rz, radius * 0.45f,
                    lighten(r), lighten(g), lighten(b), Math.round(95f * a * (1f - life)));
        }
    }

    // ================================================================ лук / арбалет

    private static boolean isRanged(ItemStack s) {
        return s.isOf(Items.BOW) || s.isOf(Items.CROSSBOW);
    }

    private static int multishotLevel(ItemStack stack) {
        ItemEnchantmentsComponent ench = stack.getOrDefault(DataComponentTypes.ENCHANTMENTS, ItemEnchantmentsComponent.DEFAULT);
        for (Object2IntMap.Entry<RegistryEntry<Enchantment>> e : ench.getEnchantmentEntries()) {
            if (e.getKey().matchesKey(Enchantments.MULTISHOT)) return e.getIntValue();
        }
        return 0;
    }

    /** Смещения рыскания при мультивыстреле, как в RangedWeaponItem.shootAll: 0, -10, +10, -20, +20… */
    private static float spreadYaw(int index, int count) {
        if (count <= 1) return 0f;
        float step = 10f; // разброс мультивыстрела
        float base = ((count - 1) % 2) * step / 2f;
        float sign = (index % 2 == 0) ? 1f : -1f;
        return base + sign * ((index + 1) / 2) * step;
    }

    private static void renderRanged(MinecraftClient client, ClientPlayerEntity player, BufferBuilder buf, Matrix4f m,
                                     Vec3d cam, float tickDelta, ItemStack stack) {
        int col = SnowlessClient.CONFIG.getArrowSmokeColor();
        float pitch = player.getPitch(tickDelta), yaw = player.getYaw(tickDelta);
        Vec3d eye = player.getCameraPosVec(tickDelta);
        boolean using = player.isUsingItem() && player.getActiveItem() == stack;

        if (stack.isOf(Items.BOW)) {
            float speed, alpha = 1f;
            if (using) {
                int used = stack.getMaxUseTime(player) - player.getItemUseTimeLeft();
                float pull = BowItem.getPullProgress(used);
                if (pull < 0.1f) return;
                speed = pull * 3f;
                alpha = 0.55f + 0.45f * pull;
            } else {
                speed = 3f;
                alpha = 0.38f;
            }
            int lvl = multishotLevel(stack);
            int count = lvl > 0 ? 1 + 2 * lvl : 1;
            Vec3d start = eye.add(0, -0.1, 0);
            for (int i = 0; i < count; i++) {
                // Лук: setVelocity(shooter, pitch, yaw + k, 0, speed) — со скоростью стрелка
                Vec3d vel = TrajectoryFx.launch(player, pitch, yaw + spreadYaw(i, count), 0f, speed, true);
                drawSim(client, player, buf, m, cam, start, vel, 0.05, 0.99, 0.6, TrajectoryFx.Order.ARROW, 160,
                        col, i == 0 ? alpha : alpha * 0.7f);
            }
            return;
        }

        // Арбалет
        ChargedProjectilesComponent charged = stack.get(DataComponentTypes.CHARGED_PROJECTILES);
        List<ItemStack> projectiles;
        float alpha = 1f;
        if (charged != null && !charged.isEmpty()) {
            projectiles = charged.getProjectiles();
        } else if (using) {
            // Заряжается — бледный предпросмотр того, что будет
            int lvl = multishotLevel(stack);
            int n = lvl > 0 ? 1 + 2 * lvl : 1;
            projectiles = new ArrayList<>(n);
            boolean rocket = player.getOffHandStack().isOf(Items.FIREWORK_ROCKET);
            for (int i = 0; i < n; i++) projectiles.add(rocket ? player.getOffHandStack() : new ItemStack(Items.ARROW));
            alpha = 0.4f;
        } else {
            return;
        }

        boolean anyRocket = false;
        for (ItemStack p : projectiles) if (p.isOf(Items.FIREWORK_ROCKET)) { anyRocket = true; break; }
        float speed = anyRocket ? 1.6f : 3.15f;
        int count = projectiles.size();

        // Арбалет: направление взгляда, повёрнутое вокруг локальной оси «вверх» — без скорости стрелка
        Vector3f axis = player.getOppositeRotationVector(tickDelta).toVector3f();
        Vector3f look = player.getRotationVec(tickDelta).toVector3f();
        for (int i = 0; i < count; i++) {
            float k = spreadYaw(i, count);
            Vector3f d = new Vector3f(look).rotate(new Quaternionf().setAngleAxis(k * MathHelper.RADIANS_PER_DEGREE, axis.x, axis.y, axis.z));
            Vec3d vel = new Vec3d(d.x, d.y, d.z).normalize().multiply(speed);
            float a = i == 0 ? alpha : alpha * 0.7f;
            ItemStack proj = projectiles.get(i);
            if (proj.isOf(Items.FIREWORK_ROCKET)) {
                FireworksComponent fw = proj.get(DataComponentTypes.FIREWORKS);
                int flight = fw != null ? fw.flightDuration() : 0;
                int life = 10 * (1 + flight) + 5; // среднее от 10*(1+n) + rand(6) + rand(7)
                Vec3d start = eye.add(0, -0.15, 0); // ракета спавнится на eyeY - 0.15
                drawSim(client, player, buf, m, cam, start, vel, 0.0, 1.0, 1.0, TrajectoryFx.Order.ARROW, life,
                        0xFF8A3D, a);
            } else {
                drawSim(client, player, buf, m, cam, eye.add(0, -0.1, 0), vel, 0.05, 0.99, 0.6, TrajectoryFx.Order.ARROW, 160,
                        col, a);
            }
        }
    }

    private static void drawSim(MinecraftClient client, ClientPlayerEntity player, BufferBuilder buf, Matrix4f m, Vec3d cam,
                                Vec3d start, Vec3d vel, double g, double drag, double waterDrag, TrajectoryFx.Order order,
                                int steps, int col, float alpha) {
        TrajectoryFx.Sim sim = TrajectoryFx.simulate(client.world, player, start, vel, g, drag, waterDrag, order, steps);
        if (sim.points.size() < 2) return;
        int c = sim.entity != null ? 0xFF3F5E : col;
        TrajectoryFx.drawPath(buf, m, cam, sim.points, c, alpha, 1.65f);
        if (sim.entity != null) TrajectoryFx.drawEntityHit(buf, m, cam, sim.entity, sim.impact, c, alpha);
        else if (sim.impact != null) TrajectoryFx.drawImpact(buf, m, cam, sim.impact, sim.face, c, alpha, 0.32f);
    }

    // ================================================================ зелья

    private static boolean isThrowablePotion(ItemStack s) {
        return s.isOf(Items.SPLASH_POTION) || s.isOf(Items.LINGERING_POTION);
    }

    private static void renderPotion(MinecraftClient client, ClientPlayerEntity player, BufferBuilder buf, Matrix4f m,
                                     Vec3d cam, float tickDelta, ItemStack stack, float time) {
        Vec3d start = player.getCameraPosVec(tickDelta).add(0, -0.1, 0);
        // ThrowablePotionItem: setVelocity(user, pitch, yaw, -20, 0.5, 1) — крен -20 только в высоту
        Vec3d vel = TrajectoryFx.launch(player, player.getPitch(tickDelta), player.getYaw(tickDelta), -20f, 0.5f, true);
        TrajectoryFx.Sim sim = TrajectoryFx.simulate(client.world, player, start, vel, 0.05, 0.99, 0.8, TrajectoryFx.Order.THROWN, 140);
        if (sim.points.size() < 2) return;

        int color = 0xB466FF;
        PotionContentsComponent contents = stack.get(DataComponentTypes.POTION_CONTENTS);
        if (contents != null) color = contents.getColor() & 0xFFFFFF;
        TrajectoryFx.drawPath(buf, m, cam, sim.points, color, 0.95f, 1.65f);
        if (sim.impact != null) {
            float radius = stack.isOf(Items.LINGERING_POTION) ? 3f : 4f;
            Vec3d c = sim.entity != null ? new Vec3d(sim.entity.getX(), sim.entity.getY(), sim.entity.getZ()) : sim.impact;
            TrajectoryFx.drawZone(buf, m, (float) (c.x - cam.x), (float) (c.y - cam.y) + 0.03f, (float) (c.z - cam.z),
                    radius, color, 0.95f, time);
        }
    }

    // ================================================================ FunTime

    private enum Fun { FREEZE, TRAPKA, PLAST, DISORIENT, DUST, TORNADO }

    private static ItemStack funRefA, funRefB;
    private static Fun funA, funB;
    private static boolean funFlip;

    /** Кэш по ссылке на стак: разбор имени не каждый кадр. */
    private static Fun funType(ItemStack stack) {
        if (stack == funRefA) return funA;
        if (stack == funRefB) return funB;
        Fun f = detect(stack);
        if (funFlip) { funRefB = stack; funB = f; } else { funRefA = stack; funA = f; }
        funFlip = !funFlip;
        return f;
    }

    /**
     * Строго: нужен и тип предмета, и переименование, и ключевое слово отдельным словом
     * в правильной форме. Раньше хватало подстроки — «пластина», «осколок …» и обычная
     * сушёная ламинария считались пластом и рисовали стену на весь экран.
     */
    private static Fun detect(ItemStack stack) {
        if (stack.isEmpty()) return null;
        String name = stack.getName().getString();
        if (name.equals(stack.getItem().getName().getString())) return null; // не переименован
        String n = name.toLowerCase(Locale.ROOT).replace('ё', 'е');
        for (String bad : new String[]{"осколок", "осколк", "фрагмент", "кусок", "кусоч", "частиц", "пластин"}) {
            if (n.contains(bad)) return null;
        }
        String[] words = n.split("[^\\p{L}]+");
        if (stack.isOf(Items.SNOWBALL) && hasWord(words, "замороз", "ка", "ки", "ку", "кой", "очка", "очку")) return Fun.FREEZE;
        if (stack.isOf(Items.SNOWBALL) && hasWord(words, "снеж", "ок", "ка", "ку")) return Fun.FREEZE;
        if (stack.isOf(Items.NETHERITE_SCRAP) && hasWord(words, "трап", "ка", "ку", "ки", "кой")) return Fun.TRAPKA;
        if (stack.isOf(Items.DRIED_KELP) && hasWord(words, "пласт", "", "а", "ы", "у", "ом")) return Fun.PLAST;
        if (stack.isOf(Items.ENDER_EYE) && hasWord(words, "дезориент", "ация", "ацию", "ации")) return Fun.DISORIENT;
        if (stack.isOf(Items.SUGAR) && (hasWord(words, "явн", "ая", "ую", "ой") || hasWord(words, "пыл", "ь", "и", "ью"))) return Fun.DUST;
        if (stack.isOf(Items.FIRE_CHARGE) && hasWord(words, "смерч", "", "а", "и", "ем")) return Fun.TORNADO;
        return null;
    }

    private static boolean hasWord(String[] words, String stem, String... endings) {
        for (String w : words) {
            if (!w.startsWith(stem)) continue;
            String rest = w.substring(stem.length());
            for (String e : endings) if (rest.equals(e)) return true;
        }
        return false;
    }

    private static PlacementPreview preview(ClientPlayerEntity player, Fun item) {
        return PlacementPreview.of(item == Fun.TRAPKA, player.getPitch(), player.getYaw(),
                SnowlessClient.CONFIG.getFuntimePitch());
    }

    public static void drawPlacementHint(DrawContext ctx, MinecraftClient client, float tickDelta) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.currentScreen != null || player.isSpectator()) return;
        ItemStack stack = player.getMainHandStack();
        Fun type = funType(stack);
        if (type == null) {
            stack = player.getOffHandStack();
            type = funType(stack);
        }
        if (type != Fun.PLAST && type != Fun.TRAPKA) return;
        PlacementPreview shape = preview(player, type);
        String label = type == Fun.PLAST ? Lang.tr("Пласт", "Wall") : Lang.tr("Трапка", "Trap");
        String dir = shape.vertical() > 0 ? Lang.tr("верх", "up")
                : shape.vertical() < 0 ? Lang.tr("низ", "down")
                : type == Fun.PLAST ? Lang.tr("стена", "wall") : Lang.tr("центр", "center");
        float remaining = player.getItemCooldownManager().getCooldownProgress(stack, tickDelta);
        String status = remaining > 0 ? Lang.tr("КД ", "CD ") + (int)Math.ceil(100 * remaining) + "%"
                : "~" + shape.seconds() + Lang.tr("с", "s");
        String line = label + " ×" + stack.getCount() + "  ·  " + dir + "  ·  " + status;
        float width = GlassUi.getTextWidth(client.textRenderer, line, 0.64f) + 12f;
        float x = (ctx.getScaledWindowWidth() - width) / 2f, y = ctx.getScaledWindowHeight() / 2f + 19f;
        GlassUi.drawRoundedRect(ctx, x, y, width, 15f, 6f, 0xC3141822);
        GlassUi.drawText(ctx, client.textRenderer, line, x + 6f, y + 4.5f,
                remaining > 0 ? 0xFFFFCF93 : 0xFFE7EEF9, 0.64f);
        if (remaining > 0) GlassUi.drawRoundedRect(ctx, x + 6f, y + 13f,
                (width - 12f) * remaining, 1f, 0.5f, 0xDCF5BD84);
    }

    private static boolean renderFunTime(MinecraftClient client, ClientPlayerEntity player, BufferBuilder buf, Matrix4f m,
                                         Vec3d cam, float tickDelta, ItemStack stack, float time) {
        Fun f = funType(stack);
        if (f == null) return false;

        double px = MathHelper.lerp(tickDelta, player.prevX, player.getX());
        double py = MathHelper.lerp(tickDelta, player.prevY, player.getY());
        double pz = MathHelper.lerp(tickDelta, player.prevZ, player.getZ());
        BlockPos bp = player.getBlockPos();

        switch (f) {
            case FREEZE -> {
                int ice = 0x5CE0FF;
                Vec3d start = player.getCameraPosVec(tickDelta).add(0, -0.1, 0);
                Vec3d vel = TrajectoryFx.launch(player, player.getPitch(tickDelta), player.getYaw(tickDelta), 0f, 1.5f, true);
                TrajectoryFx.Sim sim = TrajectoryFx.simulate(client.world, player, start, vel, 0.03, 0.99, 0.8, TrajectoryFx.Order.THROWN, 140);
                if (sim.points.size() >= 2) TrajectoryFx.drawPath(buf, m, cam, sim.points, ice, 0.95f, 1.65f);
                if (sim.impact != null) {
                    TrajectoryFx.drawZone(buf, m, (float) (sim.impact.x - cam.x), (float) (sim.impact.y - cam.y) + 0.03f,
                            (float) (sim.impact.z - cam.z), 5f, ice, 0.9f, time);
                }
            }
            case TRAPKA, PLAST -> {
                PlacementPreview shape = preview(player, f);
                float x = (float) (bp.getX() + shape.x() - cam.x);
                float y = (float) (bp.getY() + shape.y() - cam.y);
                float z = (float) (bp.getZ() + shape.z() - cam.z);
                boolean cooling = player.getItemCooldownManager().getCooldownProgress(stack, tickDelta) > 0f;
                int color = cooling ? 0x929BAD : f == Fun.TRAPKA ? 0xB499F5 : 0x54DEC3;
                // Выносим контур чуть за грань, чтобы сетка не мерцала на уровне пола.
                float pad = 0.003f;
                TrajectoryFx.drawVolume(buf, m, x - pad, y - pad, z - pad,
                        x + shape.width() + pad, y + shape.height() + pad, z + shape.depth() + pad,
                        color, cooling ? 0.55f : 0.92f, SnowlessClient.CONFIG.funtimeGrid);
            }
            case DISORIENT -> TrajectoryFx.drawZone(buf, m, (float) (px - cam.x), (float) (py - cam.y) + 0.05f, (float) (pz - cam.z), 10f, 0xFF3878, 0.9f, time);
            case DUST -> TrajectoryFx.drawZone(buf, m, (float) (px - cam.x), (float) (py - cam.y) + 0.05f, (float) (pz - cam.z), 10f, 0xFFE266, 0.9f, time);
            case TORNADO -> TrajectoryFx.drawZone(buf, m, (float) (px - cam.x), (float) (py - cam.y) + 0.05f, (float) (pz - cam.z), 10f, 0xFF6B2B, 0.9f, time);
        }
        return true;
    }

    // ================================================================ мелочи

    private static int lighten(int c) { return Math.min(255, c + (255 - c) * 3 / 5); }

    private static int mix(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 0xFF) + (((b >> 16) & 0xFF) - ((a >> 16) & 0xFF)) * t);
        int g = Math.round(((a >> 8) & 0xFF) + (((b >> 8) & 0xFF) - ((a >> 8) & 0xFF)) * t);
        int bl = Math.round((a & 0xFF) + ((b & 0xFF) - (a & 0xFF)) * t);
        return (r << 16) | (g << 8) | bl;
    }

    private static void smokeDisc(BufferBuilder buf, Matrix4f m, Vector3f right, Vector3f up,
                                  float x, float y, float z, float radius, int r, int g, int b, int a) {
        if (a <= 1 || radius <= 0.005f) return;
        int segs = 12;
        for (int i = 0; i < segs; i++) {
            float a0 = (float) (2.0 * Math.PI * i / segs), a1 = (float) (2.0 * Math.PI * (i + 1) / segs);
            float c0 = MathHelper.cos(a0) * radius, s0 = MathHelper.sin(a0) * radius;
            float c1 = MathHelper.cos(a1) * radius, s1 = MathHelper.sin(a1) * radius;
            buf.vertex(m, x, y, z).color(r, g, b, a);
            buf.vertex(m, x + right.x * c0 + up.x * s0, y + right.y * c0 + up.y * s0, z + right.z * c0 + up.z * s0).color(r, g, b, 0);
            buf.vertex(m, x + right.x * c1 + up.x * s1, y + right.y * c1 + up.y * s1, z + right.z * c1 + up.z * s1).color(r, g, b, 0);
        }
    }
}
