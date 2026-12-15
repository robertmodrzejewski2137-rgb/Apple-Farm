package com.applefarm.modules;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.item.AxeItem;
import net.minecraft.item.HoeItem;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.*;

/**
 * Farma jablek "jak czlowiek":
 *  - jedna akcja naraz, w losowych odstepach
 *  - plynny obrot glowy (nie snap), z losowym punktem celowania i szumem
 *  - obroty zaokraglone do GCD czulosci myszy (jak prawdziwa mysz)
 *  - dziala tylko na bloki w zasiegu i w linii wzroku, akcja dopiero gdy celownik naprawde trafia w blok
 *  - losowe przerwy i rozgladanie sie
 */
public class AppleFarmer extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgHuman = settings.createGroup("Human");

    // ---- general ----
    private final Setting<Double> reach = sgGeneral.add(new DoubleSetting.Builder()
        .name("reach").description("Zasieg (bloki). Trzymaj <= 4.5.")
        .defaultValue(4.0).min(1).sliderMax(4.5).build());
    private final Setting<Boolean> plant = sgGeneral.add(new BoolSetting.Builder()
        .name("plant").description("Sadz sadzonki debu.").defaultValue(true).build());
    private final Setting<Boolean> boneMeal = sgGeneral.add(new BoolSetting.Builder()
        .name("bone-meal").description("Uzywaj bone meala na sadzonkach.").defaultValue(true).build());
    private final Setting<Boolean> breakLeaves = sgGeneral.add(new BoolSetting.Builder()
        .name("break-leaves").description("Niszcz liscie debu.").defaultValue(true).build());
    private final Setting<Boolean> breakLogs = sgGeneral.add(new BoolSetting.Builder()
        .name("break-logs").description("Scinaj pnie.").defaultValue(true).build());
    private final Setting<Integer> spacing = sgGeneral.add(new IntSetting.Builder()
        .name("plant-spacing").description("Odstep sadzonek (siatka).")
        .defaultValue(4).min(2).sliderMax(8).build());

    // ---- human ----
    private final Setting<Integer> minDelay = sgHuman.add(new IntSetting.Builder()
        .name("min-delay").description("Min. przerwa miedzy akcjami (ticki).")
        .defaultValue(2).min(0).sliderMax(20).build());
    private final Setting<Integer> maxDelay = sgHuman.add(new IntSetting.Builder()
        .name("max-delay").description("Max. przerwa miedzy akcjami (ticki).")
        .defaultValue(7).min(1).sliderMax(30).build());
    private final Setting<Double> rotMin = sgHuman.add(new DoubleSetting.Builder()
        .name("rot-speed-min").description("Min. predkosc obrotu (stopnie/tick).")
        .defaultValue(8).min(1).sliderMax(60).build());
    private final Setting<Double> rotMax = sgHuman.add(new DoubleSetting.Builder()
        .name("rot-speed-max").description("Max. predkosc obrotu (stopnie/tick).")
        .defaultValue(26).min(2).sliderMax(90).build());
    private final Setting<Double> aimTolerance = sgHuman.add(new DoubleSetting.Builder()
        .name("aim-tolerance").description("Dokladnosc celowania przed akcja (stopnie).")
        .defaultValue(3.5).min(0.5).sliderMax(10).build());
    private final Setting<Integer> pauseChance = sgHuman.add(new IntSetting.Builder()
        .name("pause-chance").description("Szansa (%) na dluzsza przerwe po akcji.")
        .defaultValue(4).min(0).max(50).sliderMax(20).build());
    private final Setting<Integer> pauseMin = sgHuman.add(new IntSetting.Builder()
        .name("pause-min").description("Min. dlugosc przerwy (ticki).")
        .defaultValue(20).min(1).sliderMax(200).build());
    private final Setting<Integer> pauseMax = sgHuman.add(new IntSetting.Builder()
        .name("pause-max").description("Max. dlugosc przerwy (ticki).")
        .defaultValue(90).min(2).sliderMax(400).build());
    private final Setting<Boolean> lookAround = sgHuman.add(new BoolSetting.Builder()
        .name("look-around").description("Czasem rozgladaj sie, gdy nie ma celu.").defaultValue(true).build());

    private enum Kind { BONE, PLANT, LEAVES, LOGS }
    private record Target(BlockPos pos, BlockPos aimBlock, Kind kind, Vec3d aim) {}

    private final Random rng = new Random();
    private Target target;
    private int timer;
    private int aimFail;
    private Float idleYaw, idlePitch;

    public AppleFarmer() {
        super(Categories.World, "apple-farmer",
            "Farmi jablka: sadzi debu, bone meal, niszczy liscie. Ludzkie opoznienia i obrot glowy.");
    }

    @Override
    public void onActivate() {
        target = null;
        timer = rand(2, 6);
        aimFail = 0;
        idleYaw = idlePitch = null;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) return;
        if (mc.currentScreen != null) return; // nie dzialaj gdy otwarty ekwipunek/czat

        if (timer > 0) {
            timer--;
            return;
        }

        // 1) wybierz cel
        if (target == null) {
            target = findTarget();
            aimFail = 0;
            if (target == null) {
                idleLook();
                return;
            }
            idleYaw = idlePitch = null;
        }

        // 2) cel nadal wazny?
        if (!stillValid(target)) {
            target = null;
            timer = cooldown();
            return;
        }

        // 3) plynnie celuj
        Vec3d eye = mc.player.getEyePos();
        float[] rot = anglesTo(eye, target.aim());
        if (!rotateToward(rot[0], rot[1])) return;

        // 4) sprawdz czy celownik naprawde trafia w blok
        Vec3d look = mc.player.getRotationVec(1f);
        BlockHitResult hit = mc.world.raycast(new RaycastContext(
            eye, eye.add(look.multiply(reach.get())),
            RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, mc.player));
        boolean ok = hit.getType() == HitResult.Type.BLOCK
            && hit.getBlockPos().equals(target.aimBlock())
            && (target.kind() != Kind.PLANT || hit.getSide() == Direction.UP);
        if (!ok) {
            if (++aimFail > 25) { target = null; timer = cooldown(); }
            return;
        }

        // 5) odpowiedni przedmiot w rece
        if (!ensureItem(target.kind())) {
            timer = rand(1, 3); // chwila na "przelaczenie"
            return;
        }

        // 6) akcja
        switch (target.kind()) {
            case BONE -> {
                mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
                mc.player.swingHand(Hand.MAIN_HAND);
                timer = cooldown();
            }
            case PLANT -> {
                mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND, hit);
                mc.player.swingHand(Hand.MAIN_HAND);
                target = null;
                timer = cooldown();
            }
            case LEAVES, LOGS -> {
                mc.interactionManager.updateBlockBreakingProgress(hit.getBlockPos(), hit.getSide());
                mc.player.swingHand(Hand.MAIN_HAND);
                // jak blok pekl, validacja w nastepnym ticku zakonczy cel i da cooldown
            }
        }
    }

    // ---------- wybor celu ----------

    private Target findTarget() {
        Vec3d eye = mc.player.getEyePos();
        BlockPos c = mc.player.getBlockPos();
        int r = (int) Math.ceil(reach.get());

        boolean hasBone = InvUtils.findInHotbar(Items.BONE_MEAL).found();
        boolean hasSapling = InvUtils.findInHotbar(Items.OAK_SAPLING).found();

        EnumMap<Kind, List<Target>> map = new EnumMap<>(Kind.class);

        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r + 1; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos pos = c.add(dx, dy, dz);
                    BlockState st = mc.world.getBlockState(pos);
                    Kind kind = null;
                    BlockPos aimBlock = pos;

                    if (st.isOf(Blocks.OAK_SAPLING) && boneMeal.get() && hasBone) kind = Kind.BONE;
                    else if (st.isOf(Blocks.OAK_LEAVES) && breakLeaves.get()) kind = Kind.LEAVES;
                    else if (st.isOf(Blocks.OAK_LOG) && breakLogs.get()) kind = Kind.LOGS;
                    else if (st.isAir() && plant.get() && hasSapling
                        && Math.floorMod(pos.getX(), spacing.get()) == 0
                        && Math.floorMod(pos.getZ(), spacing.get()) == 0
                        && mc.world.getBlockState(pos.down()).isIn(BlockTags.DIRT)) {
                        kind = Kind.PLANT;
                        aimBlock = pos.down();
                    }
                    if (kind == null) continue;

                    Vec3d aim = randomAim(pos, kind);
                    if (eye.distanceTo(aim) > reach.get()) continue;
                    if (!hasLos(eye, aim, aimBlock, kind)) continue;

                    map.computeIfAbsent(kind, k -> new ArrayList<>()).add(new Target(pos, aimBlock, kind, aim));
                }
            }
        }

        // priorytet: bone meal > sadzenie > liscie > pnie
        for (Kind k : new Kind[]{Kind.BONE, Kind.PLANT, Kind.LEAVES, Kind.LOGS}) {
            List<Target> list = map.get(k);
            if (list == null || list.isEmpty()) continue;
            list.sort(Comparator.comparingDouble(t -> eye.squaredDistanceTo(t.aim())));
            // losuj z 3 najblizszych, zeby nie bylo idealnie "najblizszy po kolei"
            return list.get(rng.nextInt(Math.min(3, list.size())));
        }
        return null;
    }

    private Vec3d randomAim(BlockPos pos, Kind kind) {
        double j = kind == Kind.BONE ? 0.2 : 0.28;
        if (kind == Kind.PLANT) {
            // gorna sciana bloku pod sadzonka
            return new Vec3d(pos.getX() + 0.5 + rnd(-j, j), pos.getY() - 0.01, pos.getZ() + 0.5 + rnd(-j, j));
        }
        return new Vec3d(pos.getX() + 0.5 + rnd(-j, j), pos.getY() + 0.5 + rnd(-j, j), pos.getZ() + 0.5 + rnd(-j, j));
    }

    private boolean hasLos(Vec3d eye, Vec3d aim, BlockPos aimBlock, Kind kind) {
        BlockHitResult hr = mc.world.raycast(new RaycastContext(
            eye, aim, RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, mc.player));
        if (hr.getType() != HitResult.Type.BLOCK || !hr.getBlockPos().equals(aimBlock)) return false;
        return kind != Kind.PLANT || hr.getSide() == Direction.UP;
    }

    private boolean stillValid(Target t) {
        BlockState st = mc.world.getBlockState(t.pos());
        return switch (t.kind()) {
            case BONE -> st.isOf(Blocks.OAK_SAPLING) && InvUtils.findInHotbar(Items.BONE_MEAL).found();
            case PLANT -> st.isAir() && InvUtils.findInHotbar(Items.OAK_SAPLING).found();
            case LEAVES -> st.isOf(Blocks.OAK_LEAVES);
            case LOGS -> st.isOf(Blocks.OAK_LOG);
        };
    }

    // ---------- przedmioty ----------

    /** @return true jesli odpowiedni przedmiot jest juz w rece; jesli nie, przelacza i zwraca false (czekamy tick). */
    private boolean ensureItem(Kind kind) {
        FindItemResult r = switch (kind) {
            case BONE -> InvUtils.findInHotbar(Items.BONE_MEAL);
            case PLANT -> InvUtils.findInHotbar(Items.OAK_SAPLING);
            case LEAVES -> InvUtils.findInHotbar(s -> s.getItem() instanceof HoeItem);
            case LOGS -> InvUtils.findInHotbar(s -> s.getItem() instanceof AxeItem);
        };
        if (!r.found() || r.isMainHand()) return true; // brak narzedzia = uzyj tego co w rece
        InvUtils.swap(r.slot(), false);
        return false;
    }

    // ---------- rotacja ----------

    private float[] anglesTo(Vec3d from, Vec3d to) {
        double dx = to.x - from.x, dy = to.y - from.y, dz = to.z - from.z;
        double h = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, h));
        return new float[]{yaw, MathHelper.clamp(pitch, -90f, 90f)};
    }

    /** Jeden krok obrotu. Zwraca true gdy celownik jest w tolerancji. */
    private boolean rotateToward(float ty, float tp) {
        float dyaw = MathHelper.wrapDegrees(ty - mc.player.getYaw());
        float dpitch = tp - mc.player.getPitch();
        double tol = aimTolerance.get();

        if (Math.abs(dyaw) < tol && Math.abs(dpitch) < tol) return true;

        double lo = Math.min(rotMin.get(), rotMax.get());
        double hi = Math.max(rotMin.get(), rotMax.get());
        float speed = (float) (lo + rng.nextDouble() * (hi - lo));
        float ease = 0.3f + rng.nextFloat() * 0.35f; // zwalnia przy celu

        float stepYaw = MathHelper.clamp(dyaw * ease, -speed, speed) + (float) rnd(-0.25, 0.25);
        float stepPitch = MathHelper.clamp(dpitch * ease, -speed * 0.7f, speed * 0.7f) + (float) rnd(-0.2, 0.2);

        stepYaw = snapToMouse(stepYaw);
        stepPitch = snapToMouse(stepPitch);

        mc.player.setYaw(mc.player.getYaw() + stepYaw);
        mc.player.setPitch(MathHelper.clamp(mc.player.getPitch() + stepPitch, -90f, 90f));

        float ny = MathHelper.wrapDegrees(ty - mc.player.getYaw());
        float np = tp - mc.player.getPitch();
        return Math.abs(ny) < tol && Math.abs(np) < tol;
    }

    /** Zaokragla obrot do wielokrotnosci GCD czulosci myszy, jak prawdziwa mysz. */
    private float snapToMouse(float delta) {
        double f = mc.options.getMouseSensitivity().getValue() * 0.6 + 0.2;
        double gcd = f * f * f * 8.0 * 0.15;
        return (float) (Math.round(delta / gcd) * gcd);
    }

    private void idleLook() {
        if (!lookAround.get()) return;
        if (idleYaw == null) {
            if (rng.nextInt(80) == 0) {
                idleYaw = mc.player.getYaw() + (float) rnd(-50, 50);
                idlePitch = (float) MathHelper.clamp(rnd(-10, 45), -90, 90);
            }
            return;
        }
        if (rotateToward(idleYaw, idlePitch)) {
            idleYaw = idlePitch = null;
            timer = rand(10, 40);
        }
    }

    // ---------- pomocnicze ----------

    private int cooldown() {
        int lo = Math.min(minDelay.get(), maxDelay.get());
        int hi = Math.max(minDelay.get(), maxDelay.get());
        int t = rand(lo, hi);
        if (rng.nextInt(100) < pauseChance.get()) {
            int plo = Math.min(pauseMin.get(), pauseMax.get());
            int phi = Math.max(pauseMin.get(), pauseMax.get());
            t += rand(plo, phi);
        }
        return t;
    }

    private int rand(int lo, int hi) {
        return lo + rng.nextInt(Math.max(1, hi - lo + 1));
    }

    private double rnd(double lo, double hi) {
        return lo + rng.nextDouble() * (hi - lo);
    }
}
