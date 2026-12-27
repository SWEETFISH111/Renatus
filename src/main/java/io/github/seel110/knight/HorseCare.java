package io.github.seel110.knight;

import io.github.seel110.Renatus;
import io.github.seel110.ailment.AilmentCategory;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.skill.ChannelSkill;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.registries.DeferredItem;

import java.util.List;
import java.util.Map;

/**
 * 騎士：馬の世話（2026-12-27 ちびちゃん：人馬一体で乗り手が馬の傷を引き受けるので、馬をいたわる手段が要る）。
 * - 手当て（技能・長押し）：自分の馬を見て（乗っていれば乗っている馬）押し続けると、体力がゆっくり戻り、ケガが4秒ごとに一つずつふさがる
 * - 飼い葉の心得：自分の馬に餌をやると、しばらく回復し続け、少し速くなる（上等な餌ほど強い）
 * - 毛並みの手入れ：馬ぐし（道具）で手入れすると、馬の不調を一つ取る。馬に何もなければ、人馬一体で乗り手が引き受けた不調を一つ取る
 * - 休ませる：降りて自分の馬のそば（4ブロック）にいて、しばらく傷を受けていなければ、馬も自分もゆっくり回復する
 * - 絆：世話をするほど貯まる（馬に残る。0〜50、深い絆で100まで）。人馬一体の肩代わりが軽くなり、踏破が少し伸びる
 * 世話の熟練度は騎士にだけ入る（手当ての技能を使ったのと同じ扱い）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class HorseCare {

    private static final String BOND = "renatus_care_bond";
    private static final String BOND_OWNER = "renatus_care_bond_owner";
    private static final String FODDER_UNTIL = "renatus_fodder_until";
    private static final String FODDER_SPEED = "renatus_fodder_speed";
    private static final String BOND_FEED_AT = "renatus_bond_feed_at";
    /** 人馬一体で乗り手が引き受けた不調（毛並みの手入れで取れる） */
    static final String BORNE = "renatus_horse_borne";
    private static final ResourceLocation FODDER_MOD = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "fodder_speed");

    private HorseCare() {
    }

    public static void init() {
    }

    // =====================================================================
    // 絆
    // =====================================================================

    public static double bond(AbstractHorse horse) {
        return horse.getPersistentData().getDouble(BOND);
    }

    static double bondCap(ServerPlayer player) {
        return Perks.knight(player, "deep_bond") ? 100 : 50;
    }

    /** 絆を足す（主人が変わっていたら、0から） */
    static void addBond(ServerPlayer player, AbstractHorse horse, double amount) {
        CompoundTag tag = horse.getPersistentData();
        if (!tag.hasUUID(BOND_OWNER) || !tag.getUUID(BOND_OWNER).equals(player.getUUID())) {
            tag.putUUID(BOND_OWNER, player.getUUID());
            tag.putDouble(BOND, 0);
        }
        double cap = bondCap(player);
        double before = tag.getDouble(BOND);
        if (amount >= 0.25) {
            HorseBond.noteCare(horse); // 世話をした日（放っておいたかの判定）
        }
        double after = Math.min(cap, before + amount);
        if (after > before) {
            tag.putDouble(BOND, after);
            if ((int) (after / 10) > (int) (before / 10)) {
                player.displayClientMessage(Component.literal("《愛馬との絆が深まった ― " + (int) after + "/" + (int) cap + "》")
                        .withStyle(ChatFormatting.GOLD), true);
            }
        }
    }

    /** その乗り手にとっての絆（主人が違えば0） */
    public static double bondFor(ServerPlayer player, AbstractHorse horse) {
        CompoundTag tag = horse.getPersistentData();
        return tag.hasUUID(BOND_OWNER) && tag.getUUID(BOND_OWNER).equals(player.getUUID()) ? tag.getDouble(BOND) : 0;
    }

    /** 人馬一体の肩代わりの割合（素は0.7。なつき度100で0.49。分かち合う傷でさらに×0.85） */
    public static float absorbFactor(ServerPlayer rider, AbstractHorse horse) {
        double f = 0.7 * (1 - 0.3 * Math.min(100, bondFor(rider, horse)) / 100.0);
        if (Perks.knight(rider, "shared_burden")) {
            f *= 0.85;
        }
        return (float) f;
    }

    /** 踏破に足すマスの数（絆50ごとに1。最大2） */
    public static double traverseBonus(ServerPlayer rider, AbstractHorse horse) {
        return Math.min(100, bondFor(rider, horse)) / 50.0;
    }

    static void careProficiency(ServerPlayer player) {
        io.github.seel110.job.ProficiencyEvents.onSkill(player, TEND.id());
    }

    // =====================================================================
    // 手当て（長押し）
    // =====================================================================

    static AbstractHorse ownHorseInView(ServerPlayer player) {
        if (player.getVehicle() instanceof AbstractHorse riding && KnightHorses.isOwn(player, riding)) {
            return riding;
        }
        return Skills.lookedAt(player, 6.0).filter(e -> e instanceof AbstractHorse h && KnightHorses.isOwn(player, h))
                .map(e -> (AbstractHorse) e).orElse(null);
    }

    public static final Skill TEND = Skills.registerSkill(new ChannelSkill(Skills.id("horse_tend"), 1, 40) {
        @Override
        public boolean start(ServerPlayer player) {
            if (ownHorseInView(player) == null) {
                player.displayClientMessage(Component.literal("手当てできる自分の馬がいない（見るか、乗る）"), true);
                return false;
            }
            return true;
        }

        @Override
        public boolean tick(ServerPlayer player, int ticks) {
            AbstractHorse horse = ownHorseInView(player);
            if (horse == null) {
                return false;
            }
            double mult = (1 + bondFor(player, horse) / 100.0) * (Perks.knight(player, "gentle_hands") ? 1.5 : 1.0);
            boolean hurt = horse.getHealth() < horse.getMaxHealth();
            if (hurt) {
                horse.heal((float) (0.05 * mult)); // 毎秒 1HP（絆で2HPまで）
            }
            ServerLevel level = player.serverLevel();
            // 薬湯：病気も4秒ごとに一つずつ癒える
            if (ticks > 0 && ticks % 80 == 40 && Perks.knight(player, "herb_care")) {
                for (var e : Map.copyOf(Ailments.of(horse)).entrySet()) {
                    var def = Ailments.definition(horse, e.getKey());
                    if (def.isPresent() && def.get().category() == AilmentCategory.DISEASE) {
                        Ailments.cure(horse, e.getKey());
                        player.displayClientMessage(Component.literal("《愛馬の").append(Ailments.name(e.getKey())).append("が癒えた》")
                                .withStyle(ChatFormatting.GREEN), true);
                        break;
                    }
                }
            }
            if (ticks > 0 && ticks % (Perks.knight(player, "gentle_hands") ? 50 : 80) == 0) {
                for (var e : Map.copyOf(Ailments.of(horse)).entrySet()) {
                    var def = Ailments.definition(horse, e.getKey());
                    if (def.isPresent() && def.get().category() == AilmentCategory.INJURY) {
                        Ailments.cure(horse, e.getKey());
                        player.displayClientMessage(Component.literal("《愛馬の").append(Ailments.name(e.getKey())).append("がふさがった》")
                                .withStyle(ChatFormatting.GREEN), true);
                        hurt = true;
                        break;
                    }
                }
            }
            if (ticks % 20 == 0) {
                level.sendParticles(ParticleTypes.HAPPY_VILLAGER, horse.getX(), horse.getY() + 1.2, horse.getZ(), 3, 0.5, 0.4, 0.5, 0.02);
                if (hurt || !Ailments.of(horse).isEmpty()) {
                    addBond(player, horse, 0.25);
                    careProficiency(player);
                }
            }
            return true;
        }
    });

    // =====================================================================
    // 飼い葉・毛並みの手入れ（右クリック）
    // =====================================================================

    /** 餌ごとの強さ：回復（再生の強さ0/1）、回復の秒、速さ（割合）、速さの秒 */
    private record Feed(int regen, int regenSeconds, double speed, int speedSeconds) {
    }

    private static Feed feed(ItemStack stack) {
        if (stack.is(Items.CARROT)) return new Feed(0, 10, 0.05, 60);
        if (stack.is(Items.APPLE)) return new Feed(0, 15, 0.05, 60);
        if (stack.is(Items.WHEAT)) return new Feed(0, 6, 0.03, 30);
        if (stack.is(Items.HAY_BLOCK)) return new Feed(0, 30, 0.06, 120);
        if (stack.is(Items.GOLDEN_CARROT)) return new Feed(1, 20, 0.10, 120);
        if (stack.is(Items.GOLDEN_APPLE)) return new Feed(1, 30, 0.12, 180);
        if (stack.is(Items.ENCHANTED_GOLDEN_APPLE)) return new Feed(1, 60, 0.15, 300);
        return null;
    }

    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !(event.getTarget() instanceof AbstractHorse horse)
                || !KnightHorses.isOwn(player, horse) || event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        ItemStack stack = player.getMainHandItem();
        if (stack.is(KnightItems.HORSE_COMB.get())) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.SUCCESS);
            groom(player, horse, stack);
            return;
        }
        Feed feed = feed(stack);
        if (feed == null || !Perks.knight(player, "fodder") || player.isShiftKeyDown()) {
            return;
        }
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
        // なつき度60から、飼い葉の効きが1.5倍
        double longer = bondFor(player, horse) >= 60 ? 1.5 : 1.0;
        feed = new Feed(feed.regen(), (int) (feed.regenSeconds() * longer), feed.speed(), (int) (feed.speedSeconds() * longer));
        horse.addEffect(new MobEffectInstance(MobEffects.REGENERATION, feed.regenSeconds() * 20, feed.regen()));
        horse.heal(1);
        CompoundTag tag = horse.getPersistentData();
        long now = horse.level().getGameTime();
        double prevSpeed = now < tag.getLong(FODDER_UNTIL) ? tag.getDouble(FODDER_SPEED) : 0;
        tag.putLong(FODDER_UNTIL, Math.max(tag.getLong(FODDER_UNTIL), now + feed.speedSeconds() * 20L));
        tag.putDouble(FODDER_SPEED, Math.max(prevSpeed, feed.speed()));
        fodderSpeed(horse);
        if (!player.getAbilities().instabuild) {
            stack.shrink(1);
        }
        ServerLevel level = player.serverLevel();
        level.sendParticles(ParticleTypes.HEART, horse.getX(), horse.getY() + 1.6, horse.getZ(), 2, 0.3, 0.2, 0.3, 0);
        level.playSound(null, horse.blockPosition(), SoundEvents.HORSE_EAT, SoundSource.NEUTRAL, 1f, 1f);
        // 絆と熟練度は20秒に一度だけ（餌を連打しても伸びない）
        if (!tag.contains(BOND_FEED_AT) || now - tag.getLong(BOND_FEED_AT) >= 400) {
            tag.putLong(BOND_FEED_AT, now);
            addBond(player, horse, feed.regen() > 0 ? 3 : 1.5);
            careProficiency(player);
        }
        io.github.seel110.playlog.PlayLog.count(player, "knight_care", "feed", 1);
        player.displayClientMessage(Component.literal("《愛馬が餌を食べた ― 絆 " + (int) bondFor(player, horse) + "》"), true);
    }

    /** 飼い葉の速さ（期限が切れていれば外す） */
    static void fodderSpeed(AbstractHorse horse) {
        AttributeInstance inst = horse.getAttribute(Attributes.MOVEMENT_SPEED);
        if (inst == null) {
            return;
        }
        CompoundTag tag = horse.getPersistentData();
        boolean on = horse.level().getGameTime() < tag.getLong(FODDER_UNTIL);
        double amount = on ? tag.getDouble(FODDER_SPEED) : 0;
        AttributeModifier now = inst.getModifier(FODDER_MOD);
        if (amount <= 0) {
            if (now != null) {
                inst.removeModifier(FODDER_MOD);
            }
            return;
        }
        if (now == null || Math.abs(now.amount() - amount) > 1e-6) {
            inst.removeModifier(FODDER_MOD);
            inst.addTransientModifier(new AttributeModifier(FODDER_MOD, amount, AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
        }
    }

    /** 毛並みの手入れ：馬の不調を一つ。なければ、乗り手が引き受けた不調を一つ。それもなければ、馬の悪い効果を一つ */
    static void groom(ServerPlayer player, AbstractHorse horse, ItemStack comb) {
        if (!Perks.knight(player, "grooming")) {
            player.displayClientMessage(Component.literal("手入れの仕方を知らない（騎士の「毛並みの手入れ」）"), true);
            return;
        }
        if (player.getCooldowns().isOnCooldown(comb.getItem())) {
            return;
        }
        player.getCooldowns().addCooldown(comb.getItem(), 40);
        Component done = null;
        int canCure = Perks.knight(player, "herb_care") ? 2 : 1; // 薬湯：手入れで二つまで
        for (var id : List.copyOf(Ailments.of(horse).keySet())) {
            Ailments.cure(horse, id);
            done = Component.literal("《愛馬の").append(Ailments.name(id)).append("が取れた》");
            if (--canCure <= 0) {
                break;
            }
        }
        if (done == null) {
            ListTag borne = player.getPersistentData().getList(BORNE, 8);
            while (!borne.isEmpty() && done == null) {
                ResourceLocation id = ResourceLocation.tryParse(borne.getString(borne.size() - 1));
                borne.remove(borne.size() - 1);
                if (id != null && Ailments.has(player, id)) {
                    Ailments.cure(player, id);
                    done = Component.literal("《愛馬から引き受けていた").append(Ailments.name(id)).append("が軽くなって、消えた》");
                }
            }
            player.getPersistentData().put(BORNE, borne);
        }
        if (done == null) {
            for (MobEffectInstance effect : List.copyOf(horse.getActiveEffects())) {
                if (effect.getEffect().value().getCategory() == MobEffectCategory.HARMFUL) {
                    horse.removeEffect(effect.getEffect());
                    done = Component.literal("《愛馬の具合が良くなった》");
                    break;
                }
            }
        }
        ServerLevel level = player.serverLevel();
        level.sendParticles(ParticleTypes.WAX_OFF, horse.getX(), horse.getY() + 1.0, horse.getZ(), 8, 0.5, 0.4, 0.5, 0.05);
        level.playSound(null, horse.blockPosition(), SoundEvents.BRUSH_GENERIC, SoundSource.PLAYERS, 1f, 1f);
        comb.hurtAndBreak(1, player, net.minecraft.world.entity.EquipmentSlot.MAINHAND);
        // 何も取れなかった手入れは、1分に一度だけ絆と熟練度になる（連打で稼げないように）
        CompoundTag htag = horse.getPersistentData();
        long now = horse.level().getGameTime();
        if (done != null) {
            addBond(player, horse, 2);
            careProficiency(player);
        } else if (!htag.contains("renatus_bond_groom_at") || now - htag.getLong("renatus_bond_groom_at") >= 1200) {
            htag.putLong("renatus_bond_groom_at", now);
            addBond(player, horse, 0.5);
            careProficiency(player);
        }
        io.github.seel110.playlog.PlayLog.count(player, "knight_care", "groom", 1);
        player.displayClientMessage(done != null ? done.copy().withStyle(ChatFormatting.GREEN)
                : Component.literal("《毛並みを整えた ― 絆 " + (int) bondFor(player, horse) + "》"), true);
    }

    /** 人馬一体で乗り手が引き受けた不調を覚える（KnightEvents から） */
    static void noteBorne(ServerPlayer rider, ResourceLocation id) {
        ListTag list = rider.getPersistentData().getList(BORNE, 8);
        String s = id.toString();
        for (int i = 0; i < list.size(); i++) {
            if (list.getString(i).equals(s)) {
                return;
            }
        }
        list.add(StringTag.valueOf(s));
        while (list.size() > 16) {
            list.remove(0);
        }
        rider.getPersistentData().put(BORNE, list);
    }

    // =====================================================================
    // 休ませる（毎秒）
    // =====================================================================

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 20 != 7) {
            return;
        }
        if (player.getVehicle() instanceof AbstractHorse riding) {
            fodderSpeed(riding);
            return;
        }
        if (!Perks.knight(player, "horse_rest") || player.tickCount - player.getLastHurtByMobTimestamp() < 100) {
            return;
        }
        for (AbstractHorse horse : player.level().getEntitiesOfClass(AbstractHorse.class, player.getBoundingBox().inflate(4),
                h -> h.isAlive() && KnightHorses.isOwn(player, h) && h.getPassengers().isEmpty())) {
            if (horse.tickCount - horse.getLastHurtByMobTimestamp() < 100) {
                continue;
            }
            boolean any = false;
            if (horse.getHealth() < horse.getMaxHealth()) {
                horse.heal(1);
                any = true;
            }
            if (player.getHealth() < player.getMaxHealth()) {
                player.heal(0.5f);
                any = true;
            }
            if (any) {
                addBond(player, horse, 0.05);
                io.github.seel110.playlog.PlayLog.count(player, "knight_care", "rest_seconds", 1);
                if (player.tickCount % 100 == 7) {
                    ((ServerLevel) player.level()).sendParticles(ParticleTypes.HEART, horse.getX(), horse.getY() + 1.6, horse.getZ(), 1, 0.2, 0.2, 0.2, 0);
                }
            }
            break;
        }
    }

    // =====================================================================
    // 馬ぐし（道具）
    // =====================================================================

    public static final class CombItem extends Item {
        public CombItem(Properties properties) {
            super(properties);
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(Component.literal("自分の馬に使うと毛並みを整える（騎士の「毛並みの手入れ」）").withStyle(ChatFormatting.GRAY));
            tooltip.add(Component.literal("馬の不調を一つ取る。なければ、人馬一体で引き受けた不調を一つ取る").withStyle(ChatFormatting.DARK_GRAY));
        }

        @Override
        public InteractionResult interactLivingEntity(ItemStack stack, Player player, LivingEntity target, InteractionHand hand) {
            return target instanceof AbstractHorse ? InteractionResult.sidedSuccess(player.level().isClientSide) : InteractionResult.PASS;
        }
    }
}
