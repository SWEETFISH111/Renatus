package io.github.seel110.job;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.SoulData;
import io.github.seel110.race.RenatusRegistries;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 職業のボーナス（2026-12-24、ちびちゃんの決定）。
 * - その職業に**就いている間だけ**効く。戦闘職の枠と生産職の枠のそれぞれで効くので、同時に2つ
 * - **少しずつ強くなる**：強さ＝最大 ×（0.2 ＋ 0.8 × その職業のツリーで習得したマスの割合）
 * - 最大なら、それだけでその職業を選ぶ理由になる強さ
 * - 剣士は剣だけ（ナイフは含めない）
 * 数値はたたき台。料理人・錬金術師の分は、その職業ができたときにつなぐ（今は表に載っているだけ）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class JobBonus {

    private static ResourceLocation job(String path) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, path);
    }

    /** 表示の形 */
    enum Style { UP, DOWN, CHANCE, ADD }

    /** ボーナスの一覧（max は最大のときの値。割合なら 0.3 = 30%） */
    public enum Bonus {
        SWORD_DAMAGE("swordsman", 0.30, "剣の攻撃力", Style.UP, true),
        MAX_MANA("mage", 0.40, "最大魔素", Style.UP, true),
        MANA_REGEN("mage", 0.50, "魔素の自然回復", Style.UP, true),
        UNHOLY_GUARD("cleric", 0.30, "アンデッドと魔から受けるダメージ", Style.DOWN, true),
        HEAL_GIVEN("cleric", 0.30, "かけた癒し（再生・吸収）の長さ", Style.UP, true),
        FIELD_DEPLETION("spiritist", 0.40, "場の力の薄れ方", Style.DOWN, true),
        FIELD_RECOVERY("spiritist", 0.60, "場の力の戻り", Style.UP, true),
        CURSE_DURATION("curser", 0.40, "かけた呪いの長さ", Style.UP, true),
        CURSE_RESIST("curser", 0.40, "受ける呪いの長さ", Style.DOWN, true),
        KNOCKBACK("knight", 0.60, "ノックバック耐性", Style.ADD, true),
        SHIELD_WEAR("knight", 0.60, "盾の傷み", Style.DOWN, true),
        BOW_DRAW("hunter", 0.30, "弓を引く速さ", Style.UP, true),
        ANIMAL_LOOT("hunter", 0.60, "動物の素材が1つ増える確率", Style.CHANCE, true),
        HEAT_COOLING("dancer", 0.50, "熱気の冷め方", Style.DOWN, true),
        DODGE("dancer", 0.12, "攻撃をかわす確率", Style.CHANCE, true),
        ILLNESS_RESIST("doctor", 0.50, "病気にかかる確率", Style.DOWN, true),
        SELF_TREAT("doctor", 1.00, "自分への薬・手当てが1強く効く確率", Style.CHANCE, true),
        GEAR_WEAR("blacksmith", 0.50, "道具と防具の傷み", Style.DOWN, true),
        ARTIFICE_DRAIN("artificer", 0.40, "魔道具の回数・刻印と術式の魔素の減り", Style.DOWN, true),
        HUNGER("cook", 0.40, "満腹度の減り", Style.DOWN, false),
        MEAL_DURATION("cook", 0.50, "自分の食事の効果の長さ", Style.UP, false),
        MATERIAL_RETURN("alchemist", 0.25, "作業で材料が戻る確率", Style.CHANCE, false);

        public final ResourceLocation job;
        public final double max;
        public final String label;
        final Style style;
        /** コードにつながっているか（料理人・錬金術師はまだ職業がない） */
        public final boolean wired;

        Bonus(String job, double max, String label, Style style, boolean wired) {
            this.job = JobBonus.job(job);
            this.max = max;
            this.label = label;
            this.style = style;
            this.wired = wired;
        }
    }

    private static final ResourceLocation MODIFIER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "job_bonus");
    private static final ResourceKey<DamageType> DARK_MAGIC = ResourceKey.create(Registries.DAMAGE_TYPE, job("dark_magic"));
    private static final TagKey<Item> KNIVES = TagKey.create(Registries.ITEM, job("knives"));

    private JobBonus() {
    }

    // =====================================================================
    // 強さ
    // =====================================================================

    /** その職業のツリーで習得したマスの割合（0〜1） */
    public static double progress(LivingEntity entity, ResourceLocation jobId) {
        if (!entity.hasData(io.github.seel110.profile.RenatusAttachments.PROFILE)) {
            return 0;
        }
        Optional<Job> job = entity.registryAccess().registry(RenatusRegistries.JOB).flatMap(r -> r.getOptional(jobId));
        if (job.isEmpty() || job.get().nodes().isEmpty()) {
            return 0;
        }
        int learned = (int) Profiles.get(entity).soul().learnedIn(jobId).stream().filter(job.get().nodes()::containsKey).count();
        return Math.min(1.0, (double) learned / job.get().nodes().size());
    }

    /** 今その職業に就いているか（戦闘職・生産職どちらかの枠） */
    public static boolean active(LivingEntity entity, ResourceLocation jobId) {
        if (!entity.hasData(io.github.seel110.profile.RenatusAttachments.PROFILE)) {
            return false;
        }
        SoulData soul = Profiles.get(entity).soul();
        return soul.isActive(jobId) && !PathLocks.isDormant(entity, jobId);
    }

    /** 倍率（0.2〜1.0）。就いていなければ 0 */
    public static double scale(LivingEntity entity, ResourceLocation jobId) {
        return active(entity, jobId) ? 0.2 + 0.8 * progress(entity, jobId) : 0;
    }

    /** 今のボーナスの値（就いていなければ 0） */
    public static double value(LivingEntity entity, Bonus bonus) {
        return entity == null ? 0 : bonus.max * scale(entity, bonus.job);
    }

    /** 減らす系の倍率（1 − 値）。例：傷み −50% なら 0.5 */
    public static double reduce(LivingEntity entity, Bonus bonus) {
        return 1 - value(entity, bonus);
    }

    /** 増やす系の倍率（1 ＋ 値） */
    public static double boost(LivingEntity entity, Bonus bonus) {
        return 1 + value(entity, bonus);
    }

    /** 魔道具師のつなぎ口：減る量 amount を、1つずつ「減らない」確率で減らした数（魔道具の回数・刻印・術式の魔素） */
    public static int spend(LivingEntity entity, int amount) {
        double v = value(entity, Bonus.ARTIFICE_DRAIN);
        if (v <= 0 || amount <= 0) {
            return amount;
        }
        int out = 0;
        for (int i = 0; i < amount; i++) {
            if (entity.getRandom().nextDouble() >= v) {
                out++;
            }
        }
        return out;
    }

    /** 魔道具師のつなぎ口（小数の減り）：術式の魔素など */
    public static double drainFactor(LivingEntity entity) {
        return reduce(entity, Bonus.ARTIFICE_DRAIN);
    }

    // =====================================================================
    // 表示
    // =====================================================================

    /** その職業のボーナスの説明（ツリー画面の見出し・ステータス画面） */
    public static List<Component> describe(LivingEntity entity, ResourceLocation jobId) {
        List<Component> lines = new ArrayList<>();
        boolean on = active(entity, jobId);
        double s = 0.2 + 0.8 * progress(entity, jobId);
        for (Bonus b : Bonus.values()) {
            if (!b.job.equals(jobId)) {
                continue;
            }
            String now = format(b, b.max * s);
            String max = format(b, b.max);
            String text = b.label + " " + now + "（最大 " + max + "）" + (b.wired ? "" : "（まだ効かない）");
            lines.add(Component.literal(text).withStyle(on ? ChatFormatting.GREEN : ChatFormatting.GRAY));
        }
        if (!lines.isEmpty()) {
            lines.add(0, Component.literal(on ? "就いている間のボーナス" : "就いている間のボーナス（今は就いていないので効いていない）")
                    .withStyle(ChatFormatting.GOLD));
            lines.add(Component.literal(String.format("マスを取るほど強くなる（今 %d%%）", Math.round(s * 100))).withStyle(ChatFormatting.DARK_GRAY));
        }
        return lines;
    }

    private static String format(Bonus b, double v) {
        return switch (b.style) {
            case UP -> String.format("+%d%%", Math.round(v * 100));
            case DOWN -> String.format("−%d%%", Math.round(v * 100));
            case CHANCE -> String.format("%d%%", Math.round(v * 100));
            case ADD -> String.format("+%.2f", v);
        };
    }

    // =====================================================================
    // ステータス（最大魔素・魔素の回復・ノックバック耐性）
    // =====================================================================

    /** 職業のボーナスのステータスを付け直す（RenatusStats.apply と、1秒ごと） */
    public static void applyAttributes(LivingEntity entity) {
        set(entity, RenatusAttributes.MAX_MANA, value(entity, Bonus.MAX_MANA), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        set(entity, RenatusAttributes.MANA_REGEN, value(entity, Bonus.MANA_REGEN), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        set(entity, Attributes.KNOCKBACK_RESISTANCE, value(entity, Bonus.KNOCKBACK), AttributeModifier.Operation.ADD_VALUE);
    }

    private static void set(LivingEntity entity, Holder<Attribute> attribute, double amount, AttributeModifier.Operation op) {
        AttributeInstance instance = entity.getAttribute(attribute);
        if (instance == null) {
            return;
        }
        AttributeModifier current = instance.getModifier(MODIFIER);
        if (amount <= 0) {
            if (current != null) {
                instance.removeModifier(MODIFIER);
            }
            return;
        }
        if (current != null && Math.abs(current.amount() - amount) < 1e-6 && current.operation() == op) {
            return;
        }
        instance.addOrUpdateTransientModifier(new AttributeModifier(MODIFIER, amount, op));
    }

    // =====================================================================
    // 効き目
    // =====================================================================

    /** 剣士の剣・神官の守り */
    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        if (event.getEntity().level().isClientSide()) {
            return;
        }
        var source = event.getSource();
        // 剣士：剣で殴ったとき（ナイフは含めない）
        if (source.getEntity() instanceof Player attacker && source.getDirectEntity() == attacker) {
            ItemStack weapon = attacker.getMainHandItem();
            if (weapon.is(ItemTags.SWORDS) && !weapon.is(KNIVES)) {
                double v = value(attacker, Bonus.SWORD_DAMAGE);
                if (v > 0) {
                    event.setAmount((float) (event.getAmount() * (1 + v)));
                }
            }
        }
        // 神官：アンデッドからの攻撃と、魔（闇）の魔法
        if (event.getEntity() instanceof Player victim) {
            boolean unholy = source.is(DARK_MAGIC)
                    || (source.getEntity() instanceof LivingEntity attacker && attacker.getType().is(EntityTypeTags.UNDEAD));
            if (unholy) {
                double v = value(victim, Bonus.UNHOLY_GUARD);
                if (v > 0) {
                    event.setAmount((float) (event.getAmount() * (1 - v)));
                }
            }
        }
    }

    /** 騎士：盾の傷み */
    @SubscribeEvent
    public static void onShield(LivingShieldBlockEvent event) {
        double v = value(event.getEntity(), Bonus.SHIELD_WEAR);
        if (v > 0 && event.getBlocked()) {
            event.setShieldDamage((float) (event.shieldDamage() * (1 - v)));
        }
    }

    /** 狩人：弓を引く速さ（サーバーと手元の画面の両方で同じ計算をするので、引き絞りの見た目と威力が合う） */
    @SubscribeEvent
    public static void onUseTick(LivingEntityUseItemEvent.Tick event) {
        if (!(event.getItem().getItem() instanceof BowItem)) {
            return;
        }
        double v = value(event.getEntity(), Bonus.BOW_DRAW);
        if (v <= 0) {
            return;
        }
        int elapsed = event.getItem().getUseDuration(event.getEntity()) - event.getDuration();
        if (elapsed >= 0 && elapsed < 40 && Math.floor((elapsed + 1) * v) > Math.floor(elapsed * v)) {
            event.setDuration(event.getDuration() - 1);
        }
    }

    /** 狩人：動物の素材 */
    @SubscribeEvent
    public static void onDrops(LivingDropsEvent event) {
        if (!(event.getEntity() instanceof Animal) || !(event.getSource().getEntity() instanceof ServerPlayer hunter)
                || event.getDrops().isEmpty()) {
            return;
        }
        double v = value(hunter, Bonus.ANIMAL_LOOT);
        if (v > 0 && hunter.getRandom().nextDouble() < v) {
            List<ItemEntity> drops = new ArrayList<>(event.getDrops());
            ItemEntity pick = drops.get(hunter.getRandom().nextInt(drops.size()));
            ItemStack stack = pick.getItem().copy();
            if (stack.getCount() < stack.getMaxStackSize()) {
                stack.grow(1);
                pick.setItem(stack);
            }
        }
    }

    // ===== 鍛冶師：道具と防具の傷み（減った分を、確率で戻す） =====

    private static final EquipmentSlot[] SLOTS = {EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND,
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    private record Seen(Item item, int max, int damage) {
    }

    private static final Map<UUID, Seen[]> SEEN = new HashMap<>();

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (player.tickCount % 20 == 0) {
            applyAttributes(player);
        }
        double v = value(player, Bonus.GEAR_WEAR);
        if (v <= 0) {
            SEEN.remove(player.getUUID());
            return;
        }
        Seen[] seen = SEEN.computeIfAbsent(player.getUUID(), k -> new Seen[SLOTS.length]);
        for (int i = 0; i < SLOTS.length; i++) {
            ItemStack stack = player.getItemBySlot(SLOTS[i]);
            if (stack.isEmpty() || !stack.isDamageableItem()) {
                seen[i] = null;
                continue;
            }
            Seen before = seen[i];
            int damage = stack.getDamageValue();
            if (before != null && before.item() == stack.getItem() && before.max() == stack.getMaxDamage() && damage > before.damage()) {
                int back = 0;
                for (int n = 0; n < damage - before.damage(); n++) {
                    if (player.getRandom().nextDouble() < v) {
                        back++;
                    }
                }
                if (back > 0) {
                    damage -= back;
                    stack.setDamageValue(damage);
                }
            }
            seen[i] = new Seen(stack.getItem(), stack.getMaxDamage(), damage);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        SEEN.remove(event.getEntity().getUUID());
    }
}
