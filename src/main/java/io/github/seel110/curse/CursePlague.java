package io.github.seel110.curse;

import io.github.seel110.Renatus;
import io.github.seel110.ailment.Ailment;
import io.github.seel110.ailment.Ailments;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

import java.util.Optional;

/**
 * 呪病（design/renatus-curse-disease.md。2026-12-27 ちびちゃんの案）。
 *
 * - 呪詛師の技能「呪病」で、相手に呪印「plague」を刻み、ふつうの病気の不調に化けさせる
 * - 化けた病気は、手帳・左上・ふつうの診察ではその病気に見え、症状と効果もその病気そのもの
 * - 薬・手当て・眠り・ひとりでに治る、のどれでも治らない（Ailments.cure で止める）。手帳には「効かなかった」と残る
 * - 呪印が解けると（神官の解呪・魂の格が術者を上回る・死ぬ）、化けた病気も消える
 * - 見抜ける：医師の「解毒の知識」のマス、診療所の達人（レベル5）の医者、見透の異能、神官の脈診
 * - 重ねるほど化けた病気が重くなる（感染症は重い感染症へ、ほかは困難さが上がる）。呪い耐性で軽くなる
 * 化けている病気の id は、相手の持続データ "renatus_plague" に持つ
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class CursePlague {

    public static final String KIND = "plague";
    private static final String DATA = "renatus_plague";
    private static final ResourceLocation COLD = id("cold");
    private static final ResourceLocation FOOD = id("food_poisoning");
    private static final ResourceLocation WOUND = id("wound_infection");
    private static final ResourceLocation SEVERE = id("severe_infection");

    /** 呪いが解けて化けた病気を消すあいだだけ、Ailments.cure を通す */
    private static boolean lifting;

    private CursePlague() {
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, path);
    }

    /** 化けている病気（なければ空） */
    public static Optional<ResourceLocation> disguise(LivingEntity entity) {
        String s = entity.getPersistentData().getString(DATA);
        return s.isEmpty() ? Optional.empty() : Optional.ofNullable(ResourceLocation.tryParse(s));
    }

    /** その不調が、呪病の化けた姿として呪いに繋ぎ止められているか（治療・自然治癒を止める） */
    public static boolean holds(LivingEntity entity, ResourceLocation ailment) {
        return !lifting && disguise(entity).map(ailment::equals).orElse(false) && CurseMarks.stacks(entity, KIND) > 0;
    }

    /** 呪病をかける。呪い耐性で無効になれば false */
    public static boolean apply(ServerPlayer caster, LivingEntity target) {
        int power = CurserSkills.cursePower(caster);
        float factor = CurseMarks.curseFactor(target, power);
        if (factor <= 0) {
            caster.displayClientMessage(Component.literal("呪病は、相手の呪い耐性にはじかれた").withStyle(ChatFormatting.GRAY), true);
            return false;
        }
        CurserSkills.curse(caster, target, KIND, 1200, 5);
        int stacks = Math.max(1, CurseMarks.stacks(target, KIND));
        ResourceLocation base = disguise(target).map(d -> d.equals(SEVERE) ? WOUND : d)
                .orElse(power <= 2 ? COLD : power <= 4 ? FOOD : WOUND);
        ResourceLocation now = base.equals(WOUND) && stacks >= 2 ? SEVERE : base;
        disguise(target).filter(old -> !old.equals(now)).ifPresent(old -> lift(target, old));
        target.getPersistentData().putString(DATA, now.toString());
        Optional<Ailment> def = Ailments.definition(target, now);
        int difficulty = def.map(Ailment::difficulty).orElse(1) + (stacks - 1) - (factor < 0.5f ? 1 : 0);
        Ailments.inflict(target, now, Math.max(1, difficulty), true);
        return true;
    }

    private static void lift(LivingEntity entity, ResourceLocation ailment) {
        lifting = true;
        try {
            Ailments.cure(entity, ailment);
        } finally {
            lifting = false;
        }
    }

    /** 見抜いたときの一行（呪病でなければ空） */
    public static Optional<Component> reveal(LivingEntity entity) {
        if (CurseMarks.stacks(entity, KIND) <= 0) {
            return Optional.empty();
        }
        return disguise(entity).map(d -> Component.literal("  ・呪病（").append(Ailments.name(d)).append("に化けている）")
                .withStyle(ChatFormatting.DARK_PURPLE));
    }

    /** 死ぬと呪印は消える：化けた病気もいっしょに消す */
    @SubscribeEvent
    public static void onDeath(net.neoforged.neoforge.event.entity.living.LivingDeathEvent event) {
        LivingEntity e = event.getEntity();
        if (!e.level().isClientSide() && !event.isCanceled()) {
            disguise(e).ifPresent(d -> {
                lift(e, d);
                e.getPersistentData().remove(DATA);
            });
        }
    }

    /** 1秒ごと：呪印が解けたら化けた病気を消す。呪印があるのに病気が消えていたら（何かで消されたら）またかける */
    @SubscribeEvent
    public static void onTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof LivingEntity living) || living.level().isClientSide() || living.tickCount % 20 != 0) {
            return;
        }
        Optional<ResourceLocation> d = disguise(living);
        if (d.isEmpty()) {
            return;
        }
        if (CurseMarks.stacks(living, KIND) <= 0) {
            lift(living, d.get());
            living.getPersistentData().remove(DATA);
            if (living instanceof ServerPlayer p) {
                p.displayClientMessage(Component.literal("呪いが解け、病が引いていく").withStyle(ChatFormatting.GRAY), true);
            }
            return;
        }
        if (!Ailments.has(living, d.get()) && living.isAlive()) {
            Ailments.inflict(living, d.get(), Ailments.definition(living, d.get()).map(Ailment::difficulty).orElse(1), true);
        }
    }
}
