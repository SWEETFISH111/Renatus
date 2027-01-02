package io.github.seel110.smith;

import io.github.seel110.Renatus;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 鍛冶：育つ品（2027-01-02。design/renatus-smith-growing-gear.md）
 * - 鍛冶師の品は、使い込んだ経験が 300・900・2000・4000 に届くたびに、運で性質が一つ付く（4段）
 * - 出やすさは素材で寄る（寄った系統が2倍。ほかも必ず出る）。品の種類（武器・防具・盾）で候補が変わる
 * - 同じ性質が重なると強くなる（2つ目×0.85、3つ目×0.7、4つ目×0.6 を足す）。質が高いほど強い
 * - 最後の焼き入れ：鍛冶師（目覚めのマス）が、その段の性質を一度だけ引き直す（素材を使う）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class GrowingGear {

    public static final int[] STAGES = {300, 900, 2000, 4000};
    private static final double[] STACK = {1.0, 0.85, 0.7, 0.6};
    private static final String TAG = "renatus_traits";

    public enum Slot { WEAPON, ARMOR, ANY }

    /** 性質：id・名前・どこに付くか・寄る系統・説明 */
    public record Trait(String id, String name, Slot slot, String group, String desc) {
    }

    public static final List<Trait> TRAITS = List.of(
            // 武器
            new Trait("wound_dig", "傷えぐり", Slot.WEAPON, "heavy", "体力が減っている相手に+12%"),
            new Trait("thirst", "渇き", Slot.WEAPON, "life", "与えたダメージの1%を回復"),
            new Trait("heavy", "鈍重", Slot.WEAPON, "attack", "攻撃速度−10%、攻撃力+12%"),
            new Trait("echo", "余韻", Slot.WEAPON, "return", "3発に1回、30%の追い打ち"),
            new Trait("first", "先手", Slot.WEAPON, "attack", "相手の体力が満タンなら+25%"),
            new Trait("corner", "追い詰め", Slot.WEAPON, "attack", "相手の体力3割以下で+20%"),
            new Trait("chain", "連なり", Slot.WEAPON, "attack", "同じ相手に当て続けると+3%ずつ（最大+15%）"),
            new Trait("mana_eat", "魔喰い", Slot.WEAPON, "mana", "当てると相手の最大魔素の1.5%を奪う"),
            new Trait("mana_tear", "魔素裂き", Slot.WEAPON, "mana", "15%で魔素の傷（5秒、毎秒最大魔素の0.5%が漏れる）"),
            new Trait("seal", "封じ", Slot.WEAPON, "mana", "当てると3秒、相手の技能の魔素+10%"),
            new Trait("light", "軽やか", Slot.WEAPON, "life", "攻撃速度+8%"),
            new Trait("hunt", "狩り", Slot.WEAPON, "attack", "モンスターに+10%（プレイヤーには効かない）"),
            new Trait("duel", "一騎", Slot.WEAPON, "heavy", "近くの敵が1体だけなら+15%"),
            new Trait("prime", "呼び水", Slot.WEAPON, "mana", "当てたあと3秒、魔法+10%"),
            new Trait("sear", "焼き付け", Slot.WEAPON, "heavy", "10%で火をつける（3秒）"),
            new Trait("keen", "鋭さ", Slot.WEAPON, "attack", "近接の一撃+1"),
            // 防具
            new Trait("tough", "しぶとさ", Slot.ARMOR, "guard", "体力3割以下で、受けるダメージ−10%"),
            new Trait("reflect", "照り返し", Slot.ARMOR, "return", "受けたダメージの5%を返す"),
            new Trait("root", "根", Slot.ARMOR, "guard", "しゃがんでいると、受けるダメージ−5%・吹き飛ばされにくい"),
            new Trait("nimble", "軽装", Slot.ARMOR, "life", "移動速度+3%"),
            new Trait("mend", "癒え", Slot.ARMOR, "life", "戦っていないとき、5秒ごとに体力+0.5"),
            new Trait("spring", "魔素の泉", Slot.ARMOR, "mana", "魔素の戻り+0.1"),
            new Trait("parry", "受け流し", Slot.ARMOR, "guard", "5%で、受ける一撃が半分になる"),
            new Trait("ember", "余熱", Slot.ARMOR, "return", "攻撃を受けると2秒、与えるダメージ+5%"),
            new Trait("mana_guard", "魔素の守り", Slot.ARMOR, "mana", "削られる魔素−20%"),
            new Trait("hard", "堅さ", Slot.ARMOR, "guard", "受ける物理のダメージ−3%"),
            // どれにも
            new Trait("familiar", "馴染み", Slot.ANY, "life", "経験が溜まりやすい（+25%）")
    );

    private static final Map<String, Trait> BY_ID = new HashMap<>();

    static {
        TRAITS.forEach(t -> BY_ID.put(t.id(), t));
    }

    private GrowingGear() {
    }

    /** 最後の焼き入れ（技能）：利き手の品の、一番新しい性質を引き直す。その段で一度。素材を使う */
    public static final io.github.seel110.skill.Skill QUENCH = io.github.seel110.skill.Skills.registerSkill(
            new io.github.seel110.skill.Skill(io.github.seel110.skill.Skills.id("last_quench"), 0, 100, false) {
                @Override
                public boolean activate(ServerPlayer player) {
                    ItemStack stack = player.getMainHandItem();
                    net.minecraft.world.item.Item mat = material(stack);
                    int need = mat == net.minecraft.world.item.Items.NETHERITE_INGOT ? 1 : 4;
                    if (player.getInventory().countItem(mat) < need && !player.isCreative()) {
                        player.displayClientMessage(Component.literal("素材が足りない（" + mat.getDescription().getString() + "×" + need + "）"), true);
                        return false;
                    }
                    if (!quench(player, stack)) {
                        return false;
                    }
                    if (!player.isCreative()) {
                        int left = need;
                        for (int i = 0; i < player.getInventory().getContainerSize() && left > 0; i++) {
                            ItemStack it = player.getInventory().getItem(i);
                            if (it.is(mat)) {
                                int take = Math.min(left, it.getCount());
                                it.shrink(take);
                                left -= take;
                            }
                        }
                    }
                    return true;
                }
            });

    static net.minecraft.world.item.Item material(ItemStack stack) {
        String path = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        if (path.contains("netherite")) return net.minecraft.world.item.Items.NETHERITE_INGOT;
        if (path.contains("diamond")) return net.minecraft.world.item.Items.DIAMOND;
        if (path.contains("gold")) return net.minecraft.world.item.Items.GOLD_INGOT;
        if (path.contains("leather")) return net.minecraft.world.item.Items.LEATHER;
        if (path.contains("copper")) return net.minecraft.world.item.Items.COPPER_INGOT;
        return net.minecraft.world.item.Items.IRON_INGOT;
    }

    // ===== データ =====

    public static List<String> traits(ItemStack stack) {
        CustomData cd = stack.get(DataComponents.CUSTOM_DATA);
        List<String> out = new ArrayList<>();
        if (cd != null) {
            ListTag list = cd.copyTag().getCompound(TAG).getList("t", Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) {
                out.add(list.getString(i));
            }
        }
        return out;
    }

    static CompoundTag data(ItemStack stack) {
        CustomData cd = stack.get(DataComponents.CUSTOM_DATA);
        return cd == null ? new CompoundTag() : cd.copyTag().getCompound(TAG);
    }

    static void setTraits(ItemStack stack, List<String> traits, CompoundTag extra) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, root -> {
            CompoundTag t = extra == null ? root.getCompound(TAG) : extra;
            ListTag list = new ListTag();
            traits.forEach(s -> list.add(StringTag.valueOf(s)));
            t.put("t", list);
            root.put(TAG, t);
        });
    }

    /** その品のその性質の強さ（重なり・質を入れた倍率。0＝ない） */
    public static double power(ItemStack stack, String id) {
        if (stack.isEmpty()) {
            return 0;
        }
        int n = 0;
        for (String t : traits(stack)) {
            if (t.equals(id)) {
                n++;
            }
        }
        if (n == 0) {
            return 0;
        }
        double sum = 0;
        for (int i = 0; i < Math.min(n, STACK.length); i++) {
            sum += STACK[i];
        }
        int q = Forging.data(stack).map(ForgeData::quality).orElse(1);
        return sum * (0.8 + 0.1 * q);
    }

    /** 身に着けている防具の合計 */
    static double armor(LivingEntity e, String id) {
        double s = 0;
        for (ItemStack a : e.getArmorSlots()) {
            s += power(a, id);
        }
        return s;
    }

    static Slot slotOf(ItemStack stack) {
        if (stack.getItem() instanceof ArmorItem) {
            return Slot.ARMOR;
        }
        if (stack.getItem() instanceof ShieldItem) {
            return Slot.ANY;
        }
        return Slot.WEAPON;
    }

    /** 素材で寄る系統 */
    static String bias(ItemStack stack) {
        String path = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        if (path.contains("gold")) return "mana";
        if (path.contains("diamond")) return "attack";
        if (path.contains("netherite")) return "heavy";
        if (path.contains("leather")) return "life";
        if (path.contains("copper")) return "return";
        if (path.contains("turtle") || path.contains("scale") || path.contains("chain")) return "guard";
        return "";
    }

    static Trait roll(ItemStack stack, RandomSource random) {
        Slot slot = slotOf(stack);
        String bias = bias(stack);
        List<Trait> pool = new ArrayList<>();
        double total = 0;
        for (Trait t : TRAITS) {
            if (t.slot() == slot || t.slot() == Slot.ANY || slot == Slot.ANY) {
                pool.add(t);
                total += t.group().equals(bias) ? 2 : 1;
            }
        }
        double r = random.nextDouble() * total;
        for (Trait t : pool) {
            r -= t.group().equals(bias) ? 2 : 1;
            if (r <= 0) {
                return t;
            }
        }
        return pool.get(pool.size() - 1);
    }

    // ===== 育つ =====

    public static void grow(Player player, ItemStack stack) {
        ForgeData d = stack.get(SmithItems.FORGED.get());
        if (d == null || d.maker().isEmpty()) {
            return;
        }
        List<String> have = traits(stack);
        int reached = 0;
        for (int need : STAGES) {
            if (d.experience() >= need) {
                reached++;
            }
        }
        if (reached <= have.size()) {
            return;
        }
        RandomSource random = player == null ? RandomSource.create() : player.getRandom();
        while (have.size() < reached) {
            Trait t = roll(stack, random);
            have.add(t.id());
            if (player != null) {
                player.displayClientMessage(Component.literal("《" + stack.getHoverName().getString() + "が育った：性質「" + t.name() + "」が宿った》")
                        .withStyle(ChatFormatting.GOLD), false);
                player.level().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1f, 0.8f);
            }
        }
        setTraits(stack, have, null);
    }

    /** 最後の焼き入れ：一番新しい性質を引き直す（その段で一度だけ）。成功で true */
    public static boolean quench(ServerPlayer player, ItemStack stack) {
        List<String> have = traits(stack);
        if (have.isEmpty()) {
            player.displayClientMessage(Component.literal("まだ性質が宿っていない"), true);
            return false;
        }
        CompoundTag t = data(stack);
        int stage = have.size();
        if (t.getInt("quenched") >= stage) {
            player.displayClientMessage(Component.literal("この段の焼き入れは済んでいる"), true);
            return false;
        }
        Trait next = roll(stack, player.getRandom());
        String old = have.get(have.size() - 1);
        have.set(have.size() - 1, next.id());
        t.putInt("quenched", stage);
        setTraits(stack, have, t);
        player.displayClientMessage(Component.literal("焼き入れ：「" + BY_ID.get(old).name() + "」→「" + next.name() + "」"), false);
        player.level().playSound(null, player.blockPosition(), SoundEvents.LAVA_EXTINGUISH, SoundSource.PLAYERS, 1f, 1.2f);
        return true;
    }

    // ===== 効き目 =====

    private static final Map<UUID, int[]> CHAIN = new HashMap<>();
    private static final Map<UUID, UUID> CHAIN_TARGET = new HashMap<>();
    private static final Map<UUID, Long> EMBER = new HashMap<>();
    private static final Map<UUID, int[]> ECHO = new HashMap<>();
    private static final Map<UUID, Long> PRIME = new HashMap<>();
    private static final Map<UUID, long[]> TEAR = new HashMap<>();
    private static final Map<UUID, Long> SEALED = new HashMap<>();

    /** 封じられているか（技能の魔素+10%×強さ） */
    public static double sealFactor(LivingEntity e) {
        Long until = SEALED.get(e.getUUID());
        return until != null && until > e.level().getGameTime() ? 1.1 : 1.0;
    }

    /** 呼び水（魔法+10%） */
    public static double primeFactor(LivingEntity e) {
        Long until = PRIME.get(e.getUUID());
        return until != null && until > e.level().getGameTime() ? 1.1 : 1.0;
    }

    @SubscribeEvent(priority = EventPriority.NORMAL)
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        if (!(target.level() instanceof ServerLevel level)) {
            return;
        }
        long now = level.getGameTime();
        float amount = event.getAmount();
        // 受ける側（防具）
        double tough = armor(target, "tough");
        if (tough > 0 && target.getHealth() <= target.getMaxHealth() * 0.3f) {
            amount *= (float) Math.max(0.5, 1 - 0.1 * tough);
        }
        double root = armor(target, "root");
        if (root > 0 && target.isShiftKeyDown()) {
            amount *= (float) Math.max(0.7, 1 - 0.05 * root);
        }
        double parry = armor(target, "parry");
        if (parry > 0 && target.getRandom().nextDouble() < 0.05 * parry) {
            amount *= 0.5f;
        }
        double hard = armor(target, "hard");
        if (hard > 0 && !io.github.seel110.magic.Aim.isMagic(event.getSource())) {
            amount *= (float) Math.max(0.7, 1 - 0.03 * hard);
        }
        if (armor(target, "ember") > 0) {
            EMBER.put(target.getUUID(), now + 40);
        }
        double reflect = armor(target, "reflect");
        if (reflect > 0 && event.getSource().getEntity() instanceof LivingEntity hitter && hitter != target
                && event.getSource().getDirectEntity() == hitter) {
            hitter.hurt(target.damageSources().thorns(target), (float) (amount * 0.05 * reflect));
        }
        // 当てる側（武器）
        if (event.getSource().getEntity() instanceof LivingEntity attacker && attacker != target
                && event.getSource().getDirectEntity() == attacker) {
            ItemStack w = attacker.getMainHandItem();
            if (!traits(w).isEmpty()) {
                double p;
                if ((p = power(w, "keen")) > 0) amount += (float) p;
                if ((p = power(w, "wound_dig")) > 0 && target.getHealth() < target.getMaxHealth()) amount *= (float) (1 + 0.12 * p);
                if ((p = power(w, "first")) > 0 && target.getHealth() >= target.getMaxHealth()) amount *= (float) (1 + 0.25 * p);
                if ((p = power(w, "corner")) > 0 && target.getHealth() <= target.getMaxHealth() * 0.3f) amount *= (float) (1 + 0.2 * p);
                if ((p = power(w, "hunt")) > 0 && target instanceof Enemy && !(target instanceof Player)) amount *= (float) (1 + 0.1 * p);
                if ((p = power(w, "duel")) > 0 && level.getEntitiesOfClass(LivingEntity.class, attacker.getBoundingBox().inflate(8),
                        e -> e != attacker && e instanceof Enemy && e.isAlive()).size() <= 1) amount *= (float) (1 + 0.15 * p);
                if ((p = power(w, "chain")) > 0) {
                    int[] c = CHAIN.computeIfAbsent(attacker.getUUID(), k -> new int[]{0});
                    if (!target.getUUID().equals(CHAIN_TARGET.put(attacker.getUUID(), target.getUUID()))) {
                        c[0] = 0;
                    }
                    amount *= (float) (1 + Math.min(0.15 * p, 0.03 * c[0] * p));
                    c[0]++;
                }
                if ((p = power(w, "echo")) > 0) {
                    int[] c = ECHO.computeIfAbsent(attacker.getUUID(), k -> new int[]{0});
                    if (++c[0] % 3 == 0) {
                        float extra = (float) (amount * 0.3 * p);
                        level.getServer().execute(() -> {
                            if (target.isAlive()) {
                                target.invulnerableTime = 0;
                                target.hurt(attacker.damageSources().magic(), extra);
                            }
                        });
                    }
                }
                if ((p = power(w, "sear")) > 0 && target.getRandom().nextDouble() < 0.1 * p) target.igniteForSeconds(3);
                if ((p = power(w, "mana_eat")) > 0) {
                    double took = io.github.seel110.artifice.Engravings.drainMana(target, 0.015 * p * guard(target), 1);
                    if (took > 0) Mana.set(attacker, Mana.current(attacker) + took);
                }
                if ((p = power(w, "mana_tear")) > 0 && target.getRandom().nextDouble() < Math.min(0.9, 0.15 * p)) {
                    TEAR.put(target.getUUID(), new long[]{now + 100});
                }
                if ((p = power(w, "seal")) > 0) SEALED.put(target.getUUID(), now + 60);
                if ((p = power(w, "prime")) > 0) PRIME.put(attacker.getUUID(), now + 60);
                if ((p = power(w, "thirst")) > 0) attacker.heal((float) (amount * 0.01 * p));
            }
            if (io.github.seel110.magic.Aim.isMagic(event.getSource())) {
                amount *= (float) primeFactor(attacker);
            }
            Long ember = EMBER.get(attacker.getUUID());
            if (ember != null && ember > now) {
                amount *= (float) (1 + 0.05 * armor(attacker, "ember"));
            }
        }
        if (event.getSource().getEntity() instanceof LivingEntity caster && caster != target && event.getSource().getDirectEntity() != caster
                && io.github.seel110.magic.Aim.isMagic(event.getSource())) {
            amount *= (float) primeFactor(caster); // 呼び水：遅れて当たる魔法にも
        }
        event.setAmount(amount);
    }

    /** 魔素の守り（削られる量−20%×強さ、最大60%） */
    static double guard(LivingEntity target) {
        return 1 - Math.min(0.6, 0.2 * armor(target, "mana_guard"));
    }

    private static final ResourceLocation SPEED = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "trait_speed");
    private static final ResourceLocation ATK_SPEED = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "trait_attack_speed");
    private static final ResourceLocation ATK = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "trait_attack");
    private static final ResourceLocation REGEN = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "trait_mana_regen");

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || p.tickCount % 20 != 0) {
            return;
        }
        ItemStack w = p.getMainHandItem();
        // 鍛冶師（目覚めのマス）は、最後の焼き入れを自然に覚える
        if (p.tickCount % 200 == 0 && io.github.seel110.tree.Perks.smith(p, "awakening")
                && !io.github.seel110.profile.Profiles.get(p).skills().contains(QUENCH.id())) {
            io.github.seel110.profile.Profiles.update(p, x -> x.withSkill(QUENCH.id()));
            p.displayClientMessage(Component.literal("技能「最後の焼き入れ」を覚えた"), false);
        }
        set(p, Attributes.MOVEMENT_SPEED, SPEED, 0.03 * armor(p, "nimble"), AttributeModifier.Operation.ADD_MULTIPLIED_BASE);
        set(p, Attributes.ATTACK_SPEED, ATK_SPEED, 0.08 * power(w, "light") - 0.1 * power(w, "heavy"), AttributeModifier.Operation.ADD_MULTIPLIED_BASE);
        set(p, Attributes.ATTACK_DAMAGE, ATK, 0.12 * power(w, "heavy"), AttributeModifier.Operation.ADD_MULTIPLIED_BASE);
        set(p, io.github.seel110.RenatusAttributes.MANA_REGEN, REGEN, 0.1 * armor(p, "spring"), AttributeModifier.Operation.ADD_VALUE);
        if (p.tickCount % 100 == 0 && !Mana.inCombat(p) && armor(p, "mend") > 0 && p.getHealth() < p.getMaxHealth()) {
            p.heal((float) (0.5 * armor(p, "mend")));
        }
        // 魔素の傷
        long[] tear = TEAR.get(p.getUUID());
        if (tear != null) {
            if (tear[0] < p.level().getGameTime()) {
                TEAR.remove(p.getUUID());
            } else {
                Mana.set(p, Mana.current(p) - Mana.max(p) * 0.005);
            }
        }
    }

    private static void set(LivingEntity e, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attr, ResourceLocation id,
                            double value, AttributeModifier.Operation op) {
        var inst = e.getAttribute(attr);
        if (inst == null) {
            return;
        }
        var old = inst.getModifier(id);
        if (old != null && Math.abs(old.amount() - value) < 1e-6) {
            return;
        }
        if (old != null) {
            inst.removeModifier(id);
        }
        if (Math.abs(value) > 1e-6) {
            inst.addTransientModifier(new AttributeModifier(id, value, op));
        }
    }

    @SubscribeEvent
    public static void onTooltip(ItemTooltipEvent event) {
        List<String> have = traits(event.getItemStack());
        ForgeData d = event.getItemStack().get(SmithItems.FORGED.get());
        if (d == null || d.maker().isEmpty()) {
            return;
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        have.forEach(t -> counts.merge(t, 1, Integer::sum));
        counts.forEach((id, n) -> {
            Trait t = BY_ID.get(id);
            if (t != null) {
                event.getToolTip().add(Component.literal("性質：" + t.name() + (n > 1 ? "×" + n : "") + "（" + t.desc() + "）").withStyle(ChatFormatting.GOLD));
            }
        });
        if (have.size() < STAGES.length) {
            event.getToolTip().add(Component.literal("次の性質まで：経験 " + d.experience() + "/" + STAGES[have.size()]).withStyle(ChatFormatting.DARK_GRAY));
        }
    }
}
