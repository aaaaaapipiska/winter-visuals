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
import org.joml.Quaternionf;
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
        switch (style) {
            case 1 -> mode1(m, side, u, k);
            case 2 -> mode2(m, side, u, k);
            case 3 -> mode3(m, side, u);
            default -> modeDefault(m, side, u, k);
        }
    }

    // ---------------------------------------------------------------- стили

    /** Default: короткий рубящий удар вперёд-внутрь от хвата — быстрый выпад и мягкий возврат. */
    private static void modeDefault(MatrixStack m, int side, float u, float k) {
        float r = hitEnvelope(u);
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
        float r = rockEnvelope(u);
        float loop = r + 0.6f * MathHelper.sin(TAU * u) * MathHelper.sin(TAU * 0.5f * u);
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
        float r = rockEnvelope(u);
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

        float relX = -0.12f - 0.10f * q;
        float relY = 0.26f + 0.14f * h;
        float relZ = 0.0f;
        // Если рука крупнее стандартной — ставим вращение туда же на экране, где оно при стандартной
        float depth = oz / DEF_OZ;
        float anX = ((DEF_OX + DEF_S * relX) * depth - ox) / hs;
        float anY = ((DEF_OY + DEF_S * relY) * depth - oy) / hs;
        float anZ = ((DEF_OZ + DEF_S * relZ) * depth - oz) / hs;
        float w = MathHelper.clamp((apparent / DEF_APPARENT - 1.0f) / 0.15f, 0.0f, 1.0f);

        m.translate(side * MathHelper.lerp(w, relX, anX), MathHelper.lerp(w, relY, anY), MathHelper.lerp(w, relZ, anZ));
        m.multiply(new Quaternionf().rotationY(side * -15.0f * DEG));
        m.multiply(new Quaternionf().rotationZ(side * th * DEG));
        float s = (1.0f - 0.15f * h) * Math.min(1.0f, 0.72f / itemScale) * fit;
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
