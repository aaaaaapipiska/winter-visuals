package com.snowless.visual.util;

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
 * Вызывается вместо ванильного swingArm, сразу после applyEquipOffset (уже с ViewModel-сдвигом
 * и масштабом), в «пространстве руки»: X вправо, Y вверх, Z на игрока. Каждая поза — жёсткий поворот
 * предмета вокруг точки хвата плюс небольшой сдвиг. Всё это делается после масштаба руки, поэтому
 * при любой дальности/размере руки движение одинаковое — просто крупнее или мельче, как и сам предмет.
 * <p>
 * Ключевые позы заданы для меча в правой руке как «наклон в плоскости экрана / наклон кончика от камеры /
 * поворот вокруг лезвия» и переводятся в поворот относительно ванильной позы покоя — так один и тот же
 * поворот подходит и мечам, и инструментам, и еде (у них одинаковый firstperson-трансформ).
 * Левая рука — зеркальное отражение. Подобрано на численной модели проекции (FOV руки 70°)
 * для дальности 0…0.65 и размера 0.5…1.
 */
public final class ItemSwingPoses {
    private static final float DEG = (float) (Math.PI / 180.0);
    private static final float TAU = (float) (Math.PI * 2.0);

    /** Углы спрайта 16×16 (в пикселях), по которым ищется хват плоского предмета. */
    private static final float[][] CORNERS = {{2.5f, 2.5f}, {13.5f, 2.5f}, {2.5f, 13.5f}, {13.5f, 13.5f}};

    /** Ванильный firstperson-поворот ручного предмета (правая рука), обращённый. */
    private static final Quaternionf REST_INV = new Quaternionf()
            .rotationY(-90.0f * DEG).rotateZ(25.0f * DEG).conjugate();

    private record Key(Quaternionf q, Vector3f o) {}

    /**
     * phi — наклон в плоскости экрана (+ к центру экрана), tau — кончик от камеры (+),
     * psi — поворот вокруг лезвия (0 — плоскостью к камере, −90 — как в ванилле); o — сдвиг хвата.
     */
    private static Key key(float phi, float tau, float psi, float ox, float oy, float oz) {
        Quaternionf q = new Quaternionf()
                .rotationZ(phi * DEG).rotateX(-tau * DEG).rotateY(psi * DEG).rotateZ(45.0f * DEG)
                .mul(REST_INV);
        return new Key(q.normalize(), new Vector3f(ox, oy, oz));
    }

    private static final Key REST = new Key(new Quaternionf(), new Vector3f());
    // Mode 1: меч поднимается вертикально (плоскостью к камере, чуть завален вправо),
    // затем заваливается к центру экрана, проворачиваясь через ребро
    private static final Key M1A = key(-12.0f, -5.0f, -60.0f, 0.01f, 0.14f, 0.0f);
    private static final Key M1B = key(24.0f, 8.0f, -150.0f, -0.05f, 0.12f, 0.0f);
    // Mode 2: меч ложится поперёк экрана, кончиком к центру, и качается
    private static final Key M2A = key(58.0f, 10.0f, -25.0f, 0.0f, 0.24f, 0.0f);
    private static final Key M2B = key(80.0f, 14.0f, -12.0f, -0.03f, 0.28f, 0.06f);
    // Mode 3: плоскостью к камере, диагональю как на иконке; вращается вокруг центра
    private static final Key M3 = key(-45.0f, 0.0f, 0.0f, -0.08f, 0.24f, 0.0f);

    private static final ItemRenderState STATE = new ItemRenderState();
    private static final Quaternionf ROT = new Quaternionf();
    private static final Vector3f PIVOT = new Vector3f();
    private static final Vector3f CENTER = new Vector3f();
    private static final Vector3f[] CORNER_POS = {new Vector3f(), new Vector3f(), new Vector3f(), new Vector3f()};
    private static boolean flat;

    /**
     * Кэш геометрии предмета по рукам: раньше модель предмета пересобиралась каждый кадр
     * (а после смены меча — ещё и с новым скином). Пересчёт только когда сменился предмет,
     * его модель или выбранный скин.
     */
    private record GeoKey(net.minecraft.item.Item item, Object model, int sword, int apple, int armor) {}
    private static final GeoKey[] GEO_KEY = new GeoKey[2];
    private static final boolean[] GEO_OK = new boolean[2], GEO_FLAT = new boolean[2];
    private static final Vector3f[] GEO_PIVOT = {new Vector3f(), new Vector3f()}, GEO_CENTER = {new Vector3f(), new Vector3f()};

    private ItemSwingPoses() {}

    /** Накладывает позу выбранного стиля. Пустую руку сюда не передают — она бьёт ванильно. */
    public static void apply(MatrixStack m, ItemStack stack, Arm arm, int style, LivingEntity player) {
        int side = arm == Arm.RIGHT ? 1 : -1;
        float u = ItemSwingAnimator.cycle(arm);
        float hw = ItemSwingAnimator.holdWeight(arm);
        if (u <= 0.0f && (style == 0 || hw <= 0.001f)) return;
        if (!resolve(stack, arm, player)) return;

        switch (style) {
            case 1 -> rocking(m, side, u, hw, M1A, M1B);
            case 2 -> rocking(m, side, u, hw, M2A, M2B);
            case 3 -> mode3(m, side, u, hw);
            default -> modeDefault(m, side, u);
        }
    }

    // ---------------------------------------------------------------- стили

    /** Default: короткий рубящий удар вперёд-внутрь от хвата — быстрый выпад и мягкий возврат. */
    private static void modeDefault(MatrixStack m, int side, float u) {
        float r = hitEnvelope(u);
        float k = flat ? 1.0f : 0.65f;
        if (flat) m.translate(side * -0.02f * r, 0.035f * r, 0.0f);
        else m.translate(side * -0.10f * r, 0.12f * r, -0.06f * r);
        m.translate(side * -0.03f * r, 0.02f * r, -0.05f * r);
        rotateAround(m, PIVOT, new Quaternionf()
                .rotationZ(side * 22.0f * k * r * DEG)
                .rotateX(-38.0f * k * r * DEG));
    }

    /**
     * Mode 1 и Mode 2: покой → поза A → поза B → обратно по гладкой кривой (Безье по поворотам),
     * без остановок на промежуточных позах. При зажатой ЛКМ предмет не возвращается в покой,
     * а непрерывно качается между A и B; переход в это качание и обратно — плавный.
     */
    private static void rocking(MatrixStack m, int side, float u, float hw, Key ka, Key kb) {
        float r = rockEnvelope(u);
        float a = (1.0f - hw) * r + hw * (0.5f + 0.5f * r);
        Quaternionf q = new Quaternionf();
        Vector3f o = new Vector3f();
        bezier(REST, ka, kb, a, q, o);
        Vector3f piv = PIVOT;
        if (!flat) {
            // Объёмные предметы (блоки, 3D-модели) двигаются так же, но мягче и вокруг центра
            new Quaternionf().slerp(q, 0.6f, q);
            o.mul(0.6f);
            piv = CENTER;
        }
        mirror(q, o, side);
        m.translate(piv.x + o.x, piv.y + o.y, piv.z + o.z);
        m.multiply(q);
        m.translate(-piv.x, -piv.y, -piv.z);
    }

    /**
     * Mode 3: предмет разворачивается плоскостью к камере и делает полный оборот вокруг своего центра
     * (плавный разгон и торможение), затем возвращается. При зажатой ЛКМ: оборот — пауза — оборот,
     * а между оборотами предмет остаётся развёрнутым к камере.
     */
    private static void mode3(MatrixStack m, int side, float u, float hw) {
        float th = 0.0f, e = 0.0f;
        float sp = ItemSwingAnimator.SPIN_PART;
        if (u > 0.0f && u < sp) {
            float v = u / sp;
            th = 360.0f * smoother(v);
            e = smoothstep(0.0f, 0.22f, v) * (1.0f - smoothstep(0.78f, 1.0f, v));
        }
        e = (1.0f - hw) * e + hw;

        if (!flat) {
            // Блоки и объёмные модели крутятся вокруг вертикали, как на витрине
            m.translate(CENTER.x, CENTER.y + 0.05f * e, CENTER.z);
            m.multiply(new Quaternionf().rotationY(side * th * DEG));
            m.translate(-CENTER.x, -CENTER.y, -CENTER.z);
            return;
        }

        Quaternionf q = new Quaternionf().slerp(M3.q, e);
        Vector3f o = new Vector3f(M3.o).mul(e);
        mirror(q, o, side);
        float s = 1.0f - 0.2f * e;
        m.translate(CENTER.x + o.x, CENTER.y + o.y, CENTER.z + o.z);
        m.multiply(new Quaternionf().rotationZ(side * th * DEG));
        m.scale(s, s, s);
        m.multiply(q);
        m.translate(-CENTER.x, -CENTER.y, -CENTER.z);
    }

    // ---------------------------------------------------------------- геометрия предмета

    /** Читает firstperson-трансформ модели и находит хват и центр предмета в пространстве руки. */
    private static boolean resolve(ItemStack stack, Arm arm, LivingEntity player) {
        int ai = arm == Arm.LEFT ? 1 : 0;
        var cfg = com.snowless.visual.SnowlessClient.CONFIG;
        GeoKey key = new GeoKey(stack.getItem(), stack.get(net.minecraft.component.DataComponentTypes.ITEM_MODEL),
                cfg != null ? cfg.getSwordStyle() : 0, cfg != null ? cfg.getAppleStyle() : 0,
                cfg != null ? cfg.getArmorStyle() : 0);
        if (key.equals(GEO_KEY[ai])) {
            if (!GEO_OK[ai]) return false;
            flat = GEO_FLAT[ai];
            PIVOT.set(GEO_PIVOT[ai]);
            CENTER.set(GEO_CENTER[ai]);
            return true;
        }
        boolean ok = resolveFresh(stack, arm, player);
        GEO_KEY[ai] = key;
        GEO_OK[ai] = ok;
        GEO_FLAT[ai] = flat;
        GEO_PIVOT[ai].set(PIVOT);
        GEO_CENTER[ai].set(CENTER);
        return ok;
    }

    private static boolean resolveFresh(ItemStack stack, Arm arm, LivingEntity player) {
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

        // Плоский (спрайтовый) предмет стоит ребром к камере: нормаль спрайта смотрит вбок
        Vector3f normal = ROT.transform(new Vector3f(0.0f, 0.0f, 1.0f));
        flat = Math.abs(normal.x) > 0.9f;
        if (!flat) {
            PIVOT.set(CENTER);
            return true;
        }

        int grip = 0;
        for (int i = 0; i < 4; i++) {
            Vector3f v = CORNER_POS[i].set((CORNERS[i][0] / 16.0f - 0.5f) * sx, (CORNERS[i][1] / 16.0f - 0.5f) * sy, 0.0f);
            ROT.transform(v);
            v.add(CENTER);
            if (i == 0 || v.y < CORNER_POS[grip].y) grip = i;
        }
        // Хват — нижний угол спрайта (у генерируемых предметов в левой руке это другой угол)
        PIVOT.set(CORNER_POS[grip]);
        return true;
    }

    // ---------------------------------------------------------------- вспомогательное

    /** Квадратичная кривая Безье по трём ключам (поворот — через slerp, сдвиг — линейно). */
    private static void bezier(Key k0, Key k1, Key k2, float a, Quaternionf q, Vector3f o) {
        Quaternionf qa = new Quaternionf(k0.q).slerp(k1.q, a);
        Quaternionf qb = new Quaternionf(k1.q).slerp(k2.q, a);
        qa.slerp(qb, a, q);
        float b = 1.0f - a;
        o.set(k0.o).mul(b * b)
                .add(new Vector3f(k1.o).mul(2.0f * a * b))
                .add(new Vector3f(k2.o).mul(a * a));
    }

    /** Ключи заданы для правой руки; для левой — зеркало по X. */
    private static void mirror(Quaternionf q, Vector3f o, int side) {
        if (side > 0) return;
        q.set(q.x, -q.y, -q.z, q.w);
        o.x = -o.x;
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

    private static float smoothstep(float a, float b, float x) {
        float t = MathHelper.clamp((x - a) / (b - a), 0.0f, 1.0f);
        return t * t * (3.0f - 2.0f * t);
    }

    private static float smoother(float x) {
        x = MathHelper.clamp(x, 0.0f, 1.0f);
        return x * x * x * (x * (6.0f * x - 15.0f) + 10.0f);
    }
}
