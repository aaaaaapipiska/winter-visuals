package com.snowless.visual.util;

import com.snowless.visual.SnowlessClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.item.ItemRenderState;
import net.minecraft.client.render.model.json.Transformation;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ModelTransformationMode;
import net.minecraft.util.Arm;
import net.minecraft.util.math.MathHelper;
import com.snowless.visual.mixin.ItemRenderStateAccessor;
import com.snowless.visual.mixin.LayerRenderStateAccessor;
import net.minecraft.client.render.model.BakedModel;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector4f;
import org.joml.Vector3f;

/**
 * Позы удара для любого предмета в руке (мечи, топоры, кирки, еда, блоки…).
 * <p>
 * Вызывается вместо ванильного swingArm, сразу после applyEquipOffset, то есть в «пространстве руки»:
 * оси совпадают с экраном (X вправо, Y вверх, Z на игрока). Чтобы движение выглядело одинаково
 * для разных предметов и обеих рук, здесь читается firstperson-трансформ модели предмета и по нему
 * находится, где предмет на самом деле лежит: для плоских предметов — угол спрайта в кулаке
 * (точка хвата) и противоположный угол (кончик), для объёмных — центр модели.
 * <p>
 * Амплитуды и смещения подобраны численной моделью проекции (FOV руки 70°, 16:9 и 4:3, обе руки,
 * меч, генерируемый предмет, блок, булава, удочка): ни в одной фазе предмет не уходит за край кадра
 * дальше, чем он стоит в ванильной позе покоя.
 */
public final class ItemSwingPoses {
    private static final float DEG = (float) (Math.PI / 180.0);
    private static final float TAU = (float) (Math.PI * 2.0);

    /** Углы спрайта 16×16 (в пикселях), по которым ищется хват и кончик плоского предмета. */
    private static final float[][] CORNERS = {{1.5f, 1.5f}, {14.5f, 1.5f}, {1.5f, 14.5f}, {14.5f, 14.5f}};

    /** Рука при ViewModel по умолчанию — к ней привязан размер и место вращения Mode 3. */
    private static final float DEF_OX = 0.56f + 0.28f * 0.24f;
    private static final float DEF_OY = -0.52f - 0.28f * 0.14f;
    private static final float DEF_OZ = -0.72f - 0.28f * 0.72f;
    private static final float DEF_S = 0.80f;
    private static final float DEF_APPARENT = DEF_S / -DEF_OZ;

    private static final ItemRenderState STATE = new ItemRenderState();
    private static final Quaternionf ROT = new Quaternionf();
    private static final Vector3f PIVOT = new Vector3f();
    private static final Vector3f TIP = new Vector3f();
    private static final Vector3f CENTER = new Vector3f();
    private static final Vector3f[] CORNER_POS = {new Vector3f(), new Vector3f(), new Vector3f(), new Vector3f()};
    private static boolean flat;
    private static int STATE_MODEL_ID = 0;
    private static final Vector3f SCALE = new Vector3f(1.0f);
    private static float itemScale = 1.0f;

    private ItemSwingPoses() {}

    /** Накладывает позу выбранного стиля. Пустую руку сюда не передают — она бьёт ванильно. */
    public static void apply(MatrixStack m, ItemStack stack, Arm arm, int style, LivingEntity player) {
        int side = arm == Arm.RIGHT ? 1 : -1;
        float u = ItemSwingAnimator.cycle(arm);
        // В покое Default/Mode 1/Mode 2 — ванильная поза; у Mode 3 своя (предмет вертикально к камере)
        if (style != 3 && u <= 0.0f) return;
        if (!resolve(stack, arm, player)) return;

        float k = flat ? 1.0f : 0.65f;
        // Размах и усадка подбираются под реальные габариты модели и текущие ViewModel-настройки
        fitFor(stack, arm, side, style, k);
        AMP = FIT_AMP[arm == Arm.LEFT ? 1 : 0];
        SHRINK = FIT_SHRINK[arm == Arm.LEFT ? 1 : 0];
        pose(m, side, style, u, k);
        AMP = 1.0f;
        SHRINK = 1.0f;
    }

    private static void pose(MatrixStack m, int side, int style, float u, float k) {
        switch (style) {
            case 1 -> mode1(m, side, u, k);
            case 2 -> mode2(m, side, u, k);
            case 3 -> mode3(m, side, u);
            default -> modeDefault(m, side, u, k);
        }
    }

    // ---------------------------------------------------------------- авто-подгонка в кадр

    /** Множитель размаха (0..1) и усадка предмета во время анимации (≤1) для текущего расчёта позы. */
    private static float AMP = 1.0f, SHRINK = 1.0f;
    private static final float[] FIT_AMP = {1.0f, 1.0f}, FIT_SHRINK = {1.0f, 1.0f};
    private static final Object[] FIT_KEY = {null, null};
    private static final java.util.Map<BakedModel, float[]> BOUNDS = new java.util.WeakHashMap<>();
    private static float[] modelBounds = {0, 0, 0, 1, 1, 1};
    private static final float TAN_HALF_FOV = (float) Math.tan(Math.toRadians(35.0));

    /**
     * Перебирает весь цикл анимации при текущих настройках руки и окне и находит наибольший размах,
     * при котором 8 углов настоящей модели предмета не выходят за кадр (дальше, чем в покое)
     * и не заходят за камеру. Если не хватает даже малого размаха — предмет во время удара ужимается.
     * Результат кэшируется, пока не поменяются предмет, стиль, настройки руки или размер окна.
     */
    private static void fitFor(ItemStack stack, Arm arm, int side, int style, float k) {
        MinecraftClient mc = MinecraftClient.getInstance();
        float aspect = mc.getWindow().getFramebufferHeight() > 0
                ? mc.getWindow().getFramebufferWidth() / (float) mc.getWindow().getFramebufferHeight() : 16.0f / 9.0f;
        boolean vm = SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.viewModel;
        float d = vm ? SnowlessClient.CONFIG.getHandDistance() : 0.0f;
        float hs = vm ? SnowlessClient.CONFIG.getHandScale() : 1.0f;
        java.util.List<Object> key = java.util.List.of(stack.getItem(), String.valueOf(STATE_MODEL_ID), style, vm,
                Math.round(d * 1000), Math.round(hs * 1000), Math.round(aspect * 100), modelBounds[0], modelBounds[4]);
        int ai = arm == Arm.LEFT ? 1 : 0;
        if (key.equals(FIT_KEY[ai])) return;
        FIT_KEY[ai] = key;

        Matrix4f base = new Matrix4f().translate(side * 0.56f, -0.52f, -0.72f);
        if (vm) base.translate(side * d * 0.24f, -d * 0.14f, -d * 0.72f).scale(hs);
        Matrix4f disp = new Matrix4f().translate(CENTER).rotate(ROT).scale(SCALE).translate(-0.5f, -0.5f, -0.5f);

        // Допустимая область — экран (с запасом) плюс то, что модель и так занимает в покое
        AMP = 1.0f;
        SHRINK = 1.0f;
        float[] lim = {-0.97f, 0.97f, -0.97f, 0.97f};
        Matrix4f rest = poseMatrix(base, side, style, 0.0f, k).mul(disp);
        Vector4f v = new Vector4f();
        for (int c = 0; c < 8; c++) {
            if (!project(rest, c, aspect, v)) continue;
            lim[0] = Math.min(lim[0], v.x); lim[1] = Math.max(lim[1], v.x);
            lim[2] = Math.min(lim[2], v.y); lim[3] = Math.max(lim[3], v.y);
        }

        float amp = 1.0f, shrink = 1.0f;
        if (!cycleFits(base, disp, side, style, k, aspect, lim, 1.0f, 1.0f)) {
            float lo = 0.0f, hi = 1.0f;
            for (int it = 0; it < 7; it++) {
                float mid = (lo + hi) * 0.5f;
                if (cycleFits(base, disp, side, style, k, aspect, lim, mid, 1.0f)) lo = mid; else hi = mid;
            }
            amp = Math.max(lo, style == 3 ? 1.0f : 0.35f);
            if (!cycleFits(base, disp, side, style, k, aspect, lim, amp, 1.0f)) {
                float slo = 0.25f, shi = 1.0f;
                for (int it = 0; it < 7; it++) {
                    float mid = (slo + shi) * 0.5f;
                    if (cycleFits(base, disp, side, style, k, aspect, lim, amp, mid)) slo = mid; else shi = mid;
                }
                shrink = slo;
            }
        }
        FIT_AMP[ai] = amp;
        FIT_SHRINK[ai] = shrink;
        AMP = 1.0f;
        SHRINK = 1.0f;
    }

    private static boolean cycleFits(Matrix4f base, Matrix4f disp, int side, int style, float k, float aspect,
                                     float[] lim, float amp, float shrink) {
        AMP = amp;
        SHRINK = shrink;
        Vector4f v = new Vector4f();
        for (int i = 1; i < 32; i++) {
            Matrix4f mm = poseMatrix(base, side, style, i / 32.0f, k).mul(disp);
            for (int c = 0; c < 8; c++) {
                if (!project(mm, c, aspect, v)) return false;
                if (v.x < lim[0] - 1.0e-3f || v.x > lim[1] + 1.0e-3f || v.y < lim[2] - 1.0e-3f || v.y > lim[3] + 1.0e-3f) {
                    return false;
                }
            }
        }
        return true;
    }

    private static Matrix4f poseMatrix(Matrix4f base, int side, int style, float u, float k) {
        MatrixStack tmp = new MatrixStack();
        tmp.peek().getPositionMatrix().set(base);
        pose(tmp, side, style, u, k);
        return new Matrix4f(tmp.peek().getPositionMatrix());
    }

    /** Угол c (0..7) габаритов модели → экранные координаты; false — точка у самой камеры или за ней. */
    private static boolean project(Matrix4f mm, int c, float aspect, Vector4f out) {
        float x = (c & 1) == 0 ? modelBounds[0] : modelBounds[3];
        float y = (c & 2) == 0 ? modelBounds[1] : modelBounds[4];
        float z = (c & 4) == 0 ? modelBounds[2] : modelBounds[5];
        out.set(x, y, z, 1.0f);
        mm.transform(out);
        if (out.z > -0.08f) return false;
        out.x = out.x / (-out.z * TAN_HALF_FOV * aspect);
        out.y = out.y / (-out.z * TAN_HALF_FOV);
        return true;
    }

    /** Габариты запечённой модели (по вершинам всех квадов), в координатах модели 0..1. */
    private static float[] boundsOf(BakedModel model) {
        if (model == null) return new float[]{0, 0, 0, 1, 1, 1};
        return BOUNDS.computeIfAbsent(model, mdl -> {
            float[] b = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
            net.minecraft.util.math.random.Random rnd = net.minecraft.util.math.random.Random.create(42L);
            boolean any = false;
            for (int f = 0; f <= 6; f++) {
                net.minecraft.util.math.Direction dir = f < 6 ? net.minecraft.util.math.Direction.values()[f] : null;
                for (net.minecraft.client.render.model.BakedQuad q : mdl.getQuads(null, dir, rnd)) {
                    int[] data = q.getVertexData();
                    int stride = data.length / 4;
                    for (int vtx = 0; vtx < 4; vtx++) {
                        for (int a = 0; a < 3; a++) {
                            float val = Float.intBitsToFloat(data[vtx * stride + a]);
                            b[a] = Math.min(b[a], val);
                            b[a + 3] = Math.max(b[a + 3], val);
                        }
                    }
                    any = true;
                }
            }
            return any ? b : new float[]{0, 0, 0, 1, 1, 1};
        });
    }

    // ---------------------------------------------------------------- стили

    /** Default: короткий рубящий удар вперёд-внутрь от хвата — быстрый выпад и мягкий возврат. */
    private static void modeDefault(MatrixStack m, int side, float u, float k) {
        float r = hitEnvelope(u) * AMP;
        shrinkAround(m, hitEnvelope(u));
        lift(m, side, r);
        m.translate(side * -0.03f * r, 0.02f * r, -0.05f * r);
        rotateAround(m, PIVOT, new Quaternionf()
                .rotationZ(side * 22.0f * k * r * DEG)
                .rotateX(-38.0f * k * r * DEG));
    }

    /**
     * Mode 1: «росчерк». Кончик описывает петлю — внутрь и вперёд, назад с подъёмом, — а сам
     * предмет за цикл делает полный оборот вокруг своей длинной оси. Удар — один росчерк,
     * зажатая ЛКМ — росчерки один за другим.
     */
    private static void mode1(MatrixStack m, int side, float u, float k) {
        float r = rockEnvelope(u) * AMP;
        float loop = (rockEnvelope(u) + 0.6f * MathHelper.sin(TAU * u) * MathHelper.sin(TAU * 0.5f * u)) * AMP;
        shrinkAround(m, MathHelper.sin(TAU * 0.5f * u));
        float roll = 360.0f * smoother(u);

        lift(m, side, r);
        if (flat) m.translate(side * -0.08f * r, 0.06f * r, -0.04f * r);
        else m.translate(side * -0.06f * r, 0.14f * r, -0.06f * r);
        rotateAround(m, PIVOT, new Quaternionf()
                .rotationZ(side * 28.0f * k * r * DEG)
                .rotateX(-24.0f * k * loop * DEG));

        if (flat) {
            Vector3f axis = new Vector3f(TIP).sub(PIVOT);
            if (axis.lengthSquared() > 1.0e-6f) {
                axis.normalize();
                rotateAround(m, PIVOT, new Quaternionf().rotationAxis(side * roll * DEG, axis.x, axis.y, axis.z));
            }
        } else {
            rotateAround(m, CENTER, new Quaternionf().rotationY(side * roll * DEG));
        }
    }

    /** Mode 2: чистое покачивание — предмет плавно наклоняется к центру экрана от хвата и обратно. */
    private static void mode2(MatrixStack m, int side, float u, float k) {
        float r = rockEnvelope(u) * AMP;
        shrinkAround(m, rockEnvelope(u));
        lift(m, side, r);
        rotateAround(m, PIVOT, new Quaternionf()
                .rotationZ(side * 45.0f * k * r * DEG)
                .rotateX(-14.0f * k * r * DEG));
    }

    /**
     * Mode 3: предмет стоит вертикально плоскостью к камере; удар — полный оборот с плавным
     * разгоном и торможением. Пока оборот идёт, предмет чуть приподнимается, уходит к центру
     * и уменьшается, чтобы и рукоять, и кончик всё время оставались в кадре.
     * При зажатой ЛКМ: оборот — короткая пауза — оборот.
     */
    private static void mode3(MatrixStack m, int side, float u) {
        float th = u > 0.0f && u < ItemSwingAnimator.SPIN_PART
                ? 360.0f * smoother(u / ItemSwingAnimator.SPIN_PART) : 0.0f;
        float h = (1.0f - MathHelper.cos(th * DEG)) * 0.5f;
        float sn = MathHelper.sin(th * DEG);
        float q = sn * sn;

        if (!flat) {
            // Блоки и объёмные модели крутятся вокруг вертикали, как на витрине
            m.translate(CENTER.x, CENTER.y + 0.03f * h, CENTER.z);
            m.multiply(new Quaternionf().rotationY(side * th * DEG));
            float sh = MathHelper.lerp(MathHelper.sin(th * 0.5f * DEG), 1.0f, SHRINK);
            m.scale(sh, sh, sh);
            m.translate(-CENTER.x, -CENTER.y, -CENTER.z);
            return;
        }

        // Где сейчас рука и насколько крупно она рисуется (ViewModel может её приблизить/увеличить)
        float hs, ox, oy, oz;
        if (SnowlessClient.CONFIG != null && SnowlessClient.CONFIG.viewModel) {
            float d = SnowlessClient.CONFIG.getHandDistance();
            hs = SnowlessClient.CONFIG.getHandScale();
            ox = 0.56f + d * 0.24f;
            oy = -0.52f - d * 0.14f;
            oz = -0.72f - d * 0.72f;
        } else {
            hs = 1.0f;
            ox = 0.56f;
            oy = -0.52f;
            oz = -0.72f;
        }
        hs = Math.max(0.05f, hs);
        float apparent = hs / -oz;
        float fit = Math.min(1.0f, DEF_APPARENT / apparent);

        // Поза задаётся относительно руки и плавно ужимается, если рука крупнее стандартной:
        // никаких переключений между режимами — при любой дальности/размере движение одинаковое
        float relX = (-0.12f - 0.10f * q) * fit;
        float relY = (0.26f + 0.14f * h) * fit + (1.0f - fit) * 0.10f;
        m.translate(side * relX, relY, 0.0f);
        m.multiply(new Quaternionf().rotationY(side * -15.0f * DEG));
        m.multiply(new Quaternionf().rotationZ(side * th * DEG));
        float s = (1.0f - 0.15f * h) * Math.min(1.0f, 0.72f / itemScale) * fit * MathHelper.lerp(h, 1.0f, SHRINK);
        m.scale(s, s, s);
        // Отменяем поворот firstperson-трансформа: спрайт ложится лицом к камере, диагональю вверх
        m.multiply(new Quaternionf().rotationZ(45.0f * DEG));
        m.multiply(new Quaternionf(ROT).conjugate());
        m.translate(-CENTER.x, -CENTER.y, -CENTER.z);
    }

    // ---------------------------------------------------------------- геометрия предмета

    /** Читает firstperson-трансформ модели и находит хват, кончик и центр предмета в пространстве руки. */
    private static boolean resolve(ItemStack stack, Arm arm, LivingEntity player) {
        MinecraftClient mc = MinecraftClient.getInstance();
        boolean left = arm == Arm.LEFT;
        mc.getItemModelManager().updateForLivingEntity(STATE, stack,
                left ? ModelTransformationMode.FIRST_PERSON_LEFT_HAND : ModelTransformationMode.FIRST_PERSON_RIGHT_HAND,
                left, player);
        if (STATE.isEmpty()) return false;
        Transformation tr = STATE.getTransformation();
        BakedModel model = null;
        ItemRenderStateAccessor acc = (ItemRenderStateAccessor) STATE;
        if (acc.snowless$getLayerCount() > 0) {
            model = ((LayerRenderStateAccessor) acc.snowless$getLayers()[0]).snowless$getModel();
        }
        modelBounds = boundsOf(model);
        STATE_MODEL_ID = model == null ? 0 : System.identityHashCode(model);
        SCALE.set(tr.scale);
        STATE.clear();

        // Как в Transformation.apply: для левой руки y/z поворота и x сдвига зеркалятся
        float rx = tr.rotation.x(), ry = tr.rotation.y(), rz = tr.rotation.z();
        if (left) {
            ry = -ry;
            rz = -rz;
        }
        CENTER.set(left ? -tr.translation.x() : tr.translation.x(), tr.translation.y(), tr.translation.z());
        ROT.rotationXYZ(rx * DEG, ry * DEG, rz * DEG);
        float sx = tr.scale.x(), sy = tr.scale.y();
        itemScale = Math.max(1.0e-3f, Math.max(Math.abs(sx), Math.abs(sy)));

        // Плоский (спрайтовый) предмет стоит ребром к камере: нормаль спрайта смотрит вбок
        Vector3f normal = ROT.transform(new Vector3f(0.0f, 0.0f, 1.0f));
        flat = Math.abs(normal.x) > 0.9f;
        if (!flat) {
            PIVOT.set(CENTER);
            TIP.set(CENTER);
            return true;
        }

        int grip = 0;
        for (int i = 0; i < 4; i++) {
            Vector3f v = CORNER_POS[i].set((CORNERS[i][0] / 16.0f - 0.5f) * sx, (CORNERS[i][1] / 16.0f - 0.5f) * sy, 0.0f);
            ROT.transform(v);
            v.add(CENTER);
            if (v.y < CORNER_POS[grip].y || i == 0) grip = i;
        }
        // Хват — нижний угол спрайта (у генерируемых предметов в левой руке это другой угол), кончик — напротив
        PIVOT.set(CORNER_POS[grip]);
        TIP.set(CORNER_POS[3 - grip]);
        return true;
    }

    // ---------------------------------------------------------------- вспомогательное

    /** Небольшой подъём/сдвиг, компенсирующий наклон: нижний край предмета не уходит под экран. */
    private static void lift(MatrixStack m, int side, float r) {
        if (flat) m.translate(side * -0.02f * r, 0.035f * r, 0.0f);
        else m.translate(side * -0.10f * r, 0.12f * r, -0.06f * r);
    }

    /** Усадка предмета вокруг хвата на время удара (env 0..1), если иначе он не влезает в кадр. */
    private static void shrinkAround(MatrixStack m, float env) {
        if (SHRINK >= 0.999f || env <= 0.0f) return;
        float s = MathHelper.lerp(MathHelper.clamp(env, 0.0f, 1.0f), 1.0f, SHRINK);
        m.translate(PIVOT.x, PIVOT.y, PIVOT.z);
        m.scale(s, s, s);
        m.translate(-PIVOT.x, -PIVOT.y, -PIVOT.z);
    }

    private static void rotateAround(MatrixStack m, Vector3f p, Quaternionf q) {
        m.translate(p.x, p.y, p.z);
        m.multiply(q);
        m.translate(-p.x, -p.y, -p.z);
    }

    /** Огибающая удара: пик на 40% цикла, нулевая скорость в начале и в конце. */
    private static float hitEnvelope(float u) {
        float v = 1.0f - u;
        return 28.935f * u * u * v * v * v;
    }

    /** Огибающая покачивания: синусоида 0 → 1 → 0, без пауз на стыке циклов. */
    private static float rockEnvelope(float u) {
        return (1.0f - MathHelper.cos(TAU * u)) * 0.5f;
    }

    private static float smoother(float x) {
        x = MathHelper.clamp(x, 0.0f, 1.0f);
        return x * x * x * (x * (6.0f * x - 15.0f) + 10.0f);
    }
}
