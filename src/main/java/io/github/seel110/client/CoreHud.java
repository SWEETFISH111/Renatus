package io.github.seel110.client;

import io.github.seel110.Renatus;
import io.github.seel110.network.CorePayloads;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.tree.Perks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import org.joml.Matrix4f;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 職業の芯の仕組みの表示（クライアント）。
 *
 * - 照準の右下に、コンボ・流れ・根・照準などを小さな点で出す（邪魔にならないことを一番に）
 * - 拍子：攻撃のゲージが溜まった瞬間（ちょうどいい間が開いた瞬間）に、小さく柔らかい音と、照準の横の小さな光
 *   （ちびちゃんの決定：音はなるべく小さく。戦っていないときは鳴らさない）
 * - 崩し：相手の頭の上に、崩れ具合の小さなゲージ
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class CoreHud {

    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "core_hud");

    private record State(int value, int max) {
    }

    private record Gauge(float value, int brokenTicks, long at) {
    }

    private static final Map<String, State> STATES = new LinkedHashMap<>();
    private static final Map<Integer, Gauge> GAUGES = new HashMap<>();

    /** 表示名と色 */
    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("combo", "拍"), Map.entry("flow", "流"), Map.entry("root", "根"), Map.entry("aim", "照"), Map.entry("deposit", "預"),
            Map.entry("charge", "溜"), Map.entry("field", "場"), Map.entry("field_wood", "木"), Map.entry("field_water", "水"),
            Map.entry("field_wind", "風"), Map.entry("field_earth", "土"), Map.entry("field_fire", "火"), Map.entry("heat", "熱"), Map.entry("residue", "澱"), Map.entry("scar", "痕"), Map.entry("shade", "影"), Map.entry("bloom", "花"));
    private static final Map<String, Integer> COLORS = Map.ofEntries(
            Map.entry("combo", 0xFFE8D27A), Map.entry("flow", 0xFF8FD3F0), Map.entry("root", 0xFFB58A5C), Map.entry("aim", 0xFFF07A7A),
            Map.entry("deposit", 0xFFC49AF0), Map.entry("charge", 0xFFF0A050), Map.entry("field", 0xFFD0F0C0), Map.entry("field_wood", 0xFF5FD35A),
            Map.entry("field_water", 0xFF4A9AF5), Map.entry("field_wind", 0xFFC8F5E4), Map.entry("field_earth", 0xFFB98A4E),
            Map.entry("field_fire", 0xFFFF6A30), Map.entry("heat", 0xFFFF7AA8), Map.entry("residue", 0xFFB8A8E8), Map.entry("scar", 0xFFD02040), Map.entry("shade", 0xFF8070A0), Map.entry("bloom", 0xFFFFB0C8));

    private static long lastAttack = -1000;
    private static float lastStrength = 1f;
    private static int flashTicks;

    private CoreHud() {
    }

    public static void set(CorePayloads.CoreState payload) {
        if (payload.value() <= 0) {
            STATES.remove(payload.key());
        } else {
            STATES.put(payload.key(), new State(payload.value(), payload.max()));
        }
    }

    public static void gauge(CorePayloads.Gauge payload) {
        Minecraft minecraft = Minecraft.getInstance();
        long now = minecraft.level == null ? 0 : minecraft.level.getGameTime();
        if (payload.value() <= 0 && payload.brokenTicks() <= 0) {
            GAUGES.remove(payload.entity());
        } else {
            GAUGES.put(payload.entity(), new Gauge(payload.value(), payload.brokenTicks(), now));
        }
    }

    @SubscribeEvent
    public static void onRegisterLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.CROSSHAIR, ID, CoreHud::render);
    }

    private static boolean learned(String node) {
        var player = Minecraft.getInstance().player;
        return player != null && player.getData(RenatusAttachments.PROFILE).soul().learnedIn(Perks.SWORDSMAN).contains(node);
    }

    /** 拍子の「ちょうどいい間」の長さ（tick） */
    private static int rhythmWindow() {
        return 4 + (learned("keen_eye") ? 1 : 0) + (learned("clarity") ? 1 : 0);
    }

    @SubscribeEvent
    public static void onAttack(AttackEntityEvent event) {
        if (event.getEntity().level().isClientSide() && event.getEntity() == Minecraft.getInstance().player) {
            lastAttack = event.getEntity().level().getGameTime();
        }
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null) {
            STATES.clear();
            GAUGES.clear();
            return;
        }
        if (flashTicks > 0) {
            flashTicks--;
        }
        float strength = minecraft.player.getAttackStrengthScale(0f);
        long now = minecraft.level.getGameTime();
        if (lastStrength < 1f && strength >= 1f && now - lastAttack < 60 && learned("rhythm")) {
            flashTicks = rhythmWindow();
            // 柔らかく、とても小さな音（高すぎない）
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.AMETHYST_BLOCK_CHIME, 0.9f, 0.12f));
        }
        lastStrength = strength;
        GAUGES.entrySet().removeIf(e -> now - e.getValue().at() > 200);
    }

    private static void render(GuiGraphics graphics, net.minecraft.client.DeltaTracker delta) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.options.hideGui) {
            return;
        }
        int cx = graphics.guiWidth() / 2;
        int cy = graphics.guiHeight() / 2;
        if (flashTicks > 0) {
            int a = 0x60 + flashTicks * 0x18;
            int color = (Math.min(0xC0, a) << 24) | 0xFFF2C0;
            graphics.fill(cx + 7, cy - 1, cx + 9, cy + 1, color);
        }
        Font font = minecraft.font;
        int y = cy + 6;
        for (Map.Entry<String, State> entry : STATES.entrySet()) {
            boolean field = entry.getKey().startsWith("field");
            HudSettings.Element kind = field ? HudSettings.Element.FIELD
                    : entry.getKey().equals("residue") ? HudSettings.Element.RESIDUE : HudSettings.Element.CORE;
            if (!HudSettings.shows(kind)) {
                continue;
            }
            State state = entry.getValue();
            int color = COLORS.getOrDefault(entry.getKey(), 0xFFE0E0E0);
            String label = LABELS.getOrDefault(entry.getKey(), entry.getKey());
            var pose = graphics.pose();
            pose.pushPose();
            pose.translate(cx + 8, y, 0);
            pose.scale(0.75f, 0.75f, 1f);
            graphics.drawString(font, label, 0, 0, (color & 0x00FFFFFF) | 0xC0000000, false);
            int max = Math.max(state.max(), state.value());
            if (max <= 10) {
                for (int i = 0; i < max; i++) {
                    int px = 11 + i * 5;
                    int c = i < state.value() ? color : 0x50FFFFFF;
                    graphics.fill(px, 2, px + 3, 5, c);
                }
            } else {
                graphics.drawString(font, String.valueOf(state.value()), 11, 0, color, false);
            }
            pose.popPose();
            y += 7;
        }
    }

    /** 崩しのゲージ（相手の頭の上） */
    @SubscribeEvent
    public static void onRenderLiving(RenderLivingEvent.Post<?, ?> event) {
        Entity entity = event.getEntity();
        Gauge gauge = GAUGES.get(entity.getId());
        if (gauge == null || !HudSettings.shows(HudSettings.Element.BREAK)) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        Font font = minecraft.font;
        boolean broken = gauge.brokenTicks() > 0 && minecraft.level != null
                && minecraft.level.getGameTime() - gauge.at() < gauge.brokenTicks();
        int filled = Math.round(gauge.value() * 10);
        String text = broken ? "《崩れ》" : "▮".repeat(Math.max(0, filled)) + "▯".repeat(Math.max(0, 10 - filled));
        int color = broken ? 0xFFFF8040 : 0xFFE0C060;
        var pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(0, entity.getBbHeight() + 0.75, 0);
        pose.mulPose(minecraft.getEntityRenderDispatcher().cameraOrientation());
        pose.scale(0.02f, -0.02f, 0.02f);
        Matrix4f matrix = pose.last().pose();
        font.drawInBatch(Component.literal(text), -font.width(text) / 2f, 0, color, false, matrix,
                event.getMultiBufferSource(), Font.DisplayMode.NORMAL, 0x30000000, event.getPackedLight());
        pose.popPose();
    }
}
