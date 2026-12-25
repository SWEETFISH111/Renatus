package io.github.seel110.smith;

import io.github.seel110.Renatus;
import io.github.seel110.hunter.HunterItems;
import io.github.seel110.job.ProficiencyEvents;
import io.github.seel110.network.SmithPayloads;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.TieredItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.Unbreakable;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 鍛冶の作業：量産（作業台で作ったときに腕が乗る）と、鍛冶台での一点打ち・打ち直し・鍛え直し・寸法合わせ。
 * 数値は仮（`design/renatus-jobs-impl.md` の鍛冶師の節）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Forging {

    public enum Kind {
        WEAPON, ARMOR, SHIELD, NONE
    }

    /** 一点打ちで叩く回数 */
    public static final int STRIKES = 5;
    /** 打ち直しで質を1つ上げるのに要る経験：150×(今の質＋1) */
    public static final int EXP_PER_STEP = 150;
    /** 目覚めに要る経験（解き放つ前の量） */
    public static final int AWAKEN_EXP = 600;
    /** 呪いの見極めで打ち払える呪いの強さ */
    public static final int DISPEL_STRENGTH = 3;

    private record Session(BlockPos pos, long openedAt) {
    }

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();

    private Forging() {
    }

    public static Kind kind(ItemStack stack) {
        if (stack.isEmpty()) {
            return Kind.NONE;
        }
        var item = stack.getItem();
        if (item instanceof ArmorItem) {
            return Kind.ARMOR;
        }
        if (item instanceof ShieldItem) {
            return Kind.SHIELD;
        }
        if (item instanceof TieredItem || item instanceof TridentItem || item instanceof MaceItem) {
            return Kind.WEAPON;
        }
        return Kind.NONE;
    }

    public static Optional<ForgeData> data(ItemStack stack) {
        return Optional.ofNullable(stack.get(SmithItems.FORGED.get()));
    }

    public static boolean good(ItemStack material) {
        Integer q = material.get(SmithItems.ORE_QUALITY.get());
        return (q != null && q >= 1) || material.is(HunterItems.TROPHY.get());
    }

    /** 品にデータを付け、耐久の上限を質と性質に合わせる */
    public static void apply(ItemStack stack, ForgeData data) {
        stack.set(SmithItems.FORGED.get(), data);
        int base = stack.getItem().getDefaultInstance().getMaxDamage();
        if (base > 0) {
            double mult = (0.8 + 0.15 * data.quality()) * (1 + 0.25 * data.property("hard"));
            if (data.has("layered")) {
                mult *= 1.25;
            }
            if (data.has("masterwork")) {
                mult *= 1.1;
            }
            if (data.awakened().filter("sturdy"::equals).isPresent()) {
                mult *= 1.2;
            }
            int max = Math.max(1, (int) Math.round(base * mult));
            stack.set(DataComponents.MAX_DAMAGE, max);
            if (stack.getDamageValue() >= max) {
                stack.setDamageValue(max - 1);
            }
        }
        if (data.has("beyond") && kind(stack) == Kind.ARMOR) {
            stack.set(DataComponents.UNBREAKABLE, new Unbreakable(true));
        }
    }

    // =====================================================================
    // 量産：作業台で作ったとき
    // =====================================================================

    @SubscribeEvent
    public static void onCrafted(PlayerEvent.ItemCraftedEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        ItemStack made = event.getCrafting();
        Kind kind = kind(made);
        String need = switch (kind) {
            case WEAPON -> "forging";
            case ARMOR -> "armor_forging";
            case SHIELD -> "shield_forging";
            case NONE -> null;
        };
        if (need == null || made.has(SmithItems.FORGED.get())) {
            return;
        }
        if (!Perks.smith(player, need)) {
            // 打つ技をまだ覚えていなくても、装備を作れば鍛冶の熟練度は入る（覚え始めの鍛冶師が詰まないように）
            ProficiencyEvents.onWork(player, "smith.forge", made, 0.6);
            return;
        }
        var access = player.registryAccess();
        Optional<ForgeMaterial> material = ForgeMaterial.ofGear(access, made);
        boolean good = false;
        var grid = event.getInventory();
        for (int i = 0; i < grid.getContainerSize(); i++) {
            ItemStack ingredient = grid.getItem(i);
            if (ingredient.isEmpty()) {
                continue;
            }
            if (material.isEmpty()) {
                material = ForgeMaterial.ofMaterial(access, ingredient);
            }
            good |= good(ingredient);
        }
        var random = player.getRandom();
        int quality = 1;
        if (Perks.smith(player, "steady_hand")) {
            if (random.nextFloat() < 0.35f) {
                quality = 2;
            }
        } else if (random.nextFloat() < 0.1f) {
            quality = 0;
        }
        if (good) {
            quality++;
        }
        // 名匠の道（ドワーフ）：作る物の質が上がる
        if (random.nextDouble() < io.github.seel110.race.RaceMechanics.param(player, "craft_quality", 0)) {
            quality++;
        }
        // 量産は「上」まで。「特」は一点物だけ（大匠は壁を一つ越える）
        quality = Math.min(3 + wall(player), quality);
        ForgeData data = ForgeData.of(quality).withProperties(material.map(ForgeMaterial::properties).orElse(Map.of()));
        // 刻む手：量産の品にも自分の印を刻む
        Optional<String> mark = io.github.seel110.race.RaceMechanics.has(player, "maker_mark")
                ? Optional.of(player.getName().getString()) : Optional.empty();
        data = new ForgeData(data.quality(), data.properties(), mark, Optional.of(player.getUUID()), false,
                data.flags(), Optional.empty(), Optional.empty(), 0, Map.of(), Optional.empty(), 0);
        data = withArmorFlags(player, kind, data);
        apply(made, data);
        ProficiencyEvents.onWork(player, "smith.forge", made, 0.7 + 0.3 * data.quality());
    }

    /** 大匠：質の壁を一つ越える（0か1） */
    static int wall(ServerPlayer player) {
        return (int) Math.max(0, Math.min(1, io.github.seel110.race.RaceMechanics.param(player, "quality_wall", 0)));
    }

    private static ForgeData withArmorFlags(ServerPlayer player, Kind kind, ForgeData data) {
        if (kind == Kind.ARMOR || kind == Kind.SHIELD) {
            data = data.withFlag("layered", Perks.smith(player, "layered_forging"))
                    .withEngraving(data.quality() + (Perks.smith(player, "engraving_vessel") ? 1 : 0));
        }
        if (kind == Kind.ARMOR) {
            data = data.withFlag("set", Perks.smith(player, "matched_set"));
        }
        return data;
    }

    // =====================================================================
    // 鍛冶台
    // =====================================================================

    private static boolean canOneOff(ServerPlayer player, Kind kind) {
        return switch (kind) {
            case WEAPON -> Perks.smith(player, "one_off");
            case ARMOR -> Perks.smith(player, "armor_forging");
            case SHIELD -> Perks.smith(player, "shield_forging");
            case NONE -> false;
        };
    }

    private static boolean isMaterial(ServerPlayer player, ItemStack stack) {
        return stack.is(HunterItems.TROPHY.get()) || ForgeMaterial.ofMaterial(player.registryAccess(), stack).isPresent();
    }

    public static void open(ServerPlayer player, BlockPos pos) {
        ItemStack main = player.getMainHandItem();
        ItemStack off = player.getOffhandItem();
        Kind kind = kind(main);
        Optional<ForgeData> data = data(main);
        boolean material = isMaterial(player, off);
        List<String> info = new ArrayList<>();
        int actions = 0;
        if (kind == Kind.NONE) {
            info.add("利き手に、打つ品（武器・道具・防具・盾）を持ってください");
        } else {
            info.add("打つ品：" + main.getHoverName().getString() + data.map(d -> "（" + d.qualityName() + "）").orElse(""));
        }
        if (!material) {
            info.add("反対の手に、素材（インゴット・宝石・原石など）を持ってください");
        } else {
            info.add("素材：" + off.getHoverName().getString() + (good(off) ? "（良質）" : ""));
        }
        if (kind != Kind.NONE && material) {
            if (canOneOff(player, kind)) {
                actions |= SmithPayloads.ONE_OFF;
            } else {
                info.add(switch (kind) {
                    case ARMOR -> "防具の一点打ちには「甲冑打ち」が要ります";
                    case SHIELD -> "盾の一点打ちには「盾打ち」が要ります";
                    default -> "一点打ちには「一点打ち」が要ります";
                });
            }
            if (data.isPresent()) {
                if (Perks.smith(player, "reforge")) {
                    actions |= SmithPayloads.REFORGE;
                }
                if (Perks.smith(player, "retemper")) {
                    actions |= SmithPayloads.RETEMPER;
                }
                if (kind == Kind.ARMOR && Perks.smith(player, "fitting")) {
                    actions |= SmithPayloads.FIT;
                }
            } else if (Perks.smith(player, "reforge") || Perks.smith(player, "retemper")) {
                info.add("打ち直し・鍛え直しは、鍛冶師が打った品（質のある品）にだけできます");
            }
        }
        List<SmithPayloads.Person> people = new ArrayList<>();
        for (Player other : player.level().players()) {
            if (other.distanceTo(player) <= 8) {
                people.add(new SmithPayloads.Person(other.getUUID(), other.getName().getString()));
            }
        }
        float window = Perks.smith(player, "fire_eye") ? 0.24f : 0.14f;
        SESSIONS.put(player.getUUID(), new Session(pos, player.serverLevel().getGameTime()));
        PacketDistributor.sendToPlayer(player, new SmithPayloads.Open(actions, window, people, info));
    }

    public static void handle(ServerPlayer player, SmithPayloads.Action action) {
        Session session = SESSIONS.remove(player.getUUID());
        if (session == null || player.distanceToSqr(session.pos().getCenter()) > 36
                || !player.level().getBlockState(session.pos()).is(SmithItems.FORGE.get())) {
            return;
        }
        ItemStack main = player.getMainHandItem();
        ItemStack off = player.getOffhandItem();
        Kind kind = kind(main);
        if (kind == Kind.NONE || !isMaterial(player, off)) {
            return;
        }
        long elapsed = player.serverLevel().getGameTime() - session.openedAt();
        String station = switch (action.action()) {
            case SmithPayloads.ONE_OFF -> "smith.one_off";
            case SmithPayloads.REFORGE -> "smith.reforge";
            case SmithPayloads.RETEMPER -> "smith.retemper";
            default -> "smith.fit";
        };
        double weight = switch (action.action()) {
            case SmithPayloads.ONE_OFF -> 2.0 + 0.3 * Math.max(0, Math.min(STRIKES, action.hits()));
            case SmithPayloads.REFORGE -> 1.5;
            case SmithPayloads.RETEMPER -> 2.0;
            default -> 1.0;
        };
        boolean done = switch (action.action()) {
            case SmithPayloads.ONE_OFF -> canOneOff(player, kind) && elapsed >= 30
                    && oneOff(player, main, off, kind, Math.max(0, Math.min(STRIKES, action.hits())));
            case SmithPayloads.REFORGE -> Perks.smith(player, "reforge") && reforge(player, main);
            case SmithPayloads.RETEMPER -> Perks.smith(player, "retemper") && retemper(player, main, off);
            case SmithPayloads.FIT -> kind == Kind.ARMOR && Perks.smith(player, "fitting") && fit(player, main, action.target());
            default -> false;
        };
        if (done) {
            off.shrink(1);
            var level = player.serverLevel();
            level.playSound(null, session.pos(), SoundEvents.ANVIL_USE, SoundSource.BLOCKS, 0.8f, 1.1f);
            level.sendParticles(ParticleTypes.LAVA, session.pos().getX() + 0.5, session.pos().getY() + 1.1, session.pos().getZ() + 0.5,
                    6, 0.2, 0.05, 0.2, 0);
            ProficiencyEvents.onWork(player, station, main, weight);
        }
    }

    private static Map<String, Integer> merge(Map<String, Integer> a, Map<String, Integer> b) {
        Map<String, Integer> map = new LinkedHashMap<>(a);
        b.forEach((k, v) -> map.merge(k, v, Math::max));
        return map;
    }

    static boolean oneOff(ServerPlayer player, ItemStack main, ItemStack off, Kind kind, int hits) {
        var access = player.registryAccess();
        boolean good = good(off);
        Map<String, Integer> gear = ForgeMaterial.ofGear(access, main).map(ForgeMaterial::properties).orElse(Map.of());
        Map<String, Integer> added = ForgeMaterial.ofMaterial(access, off).map(m -> ForgeMaterial.boosted(off, m.properties())).orElse(Map.of());
        Map<String, Integer> props;
        if (Perks.smith(player, "property_join")) {
            props = merge(gear, added);
        } else {
            props = added.isEmpty() ? gear : added;
        }
        int quality = hits == 0 ? 0 : 1 + hits / 2 + (good ? 1 : 0);
        if (hits > 0 && player.getRandom().nextDouble() < io.github.seel110.race.RaceMechanics.param(player, "craft_quality", 0)) {
            quality++;
        }
        ForgeData old = data(main).orElse(ForgeData.of(1));
        ForgeData data = new ForgeData(Math.min(ForgeData.MAX_QUALITY + wall(player), quality), Map.copyOf(props),
                Optional.of(player.getName().getString()), Optional.of(player.getUUID()), true, List.of(), old.fitted(),
                old.fittedName(), old.experience(), old.usage(), old.awakened(), 0);
        data = data.withFlag("masterwork", Perks.smith(player, "master_mark"));
        io.github.seel110.gift.GiftCounters.add(player, "masterworks", 1);
        data = withArmorFlags(player, kind, data);
        boolean beyond = hits == STRIKES && good && ((kind == Kind.WEAPON && Perks.smith(player, "ultimate_blade"))
                || (kind == Kind.ARMOR && Perks.smith(player, "unbreakable_armor")));
        data = data.withFlag("beyond", beyond);
        apply(main, data);
        String result = "一点打ち：" + hits + "/" + STRIKES + "回、ちょうどいい間合いで叩けた → 質「" + data.qualityName() + "」"
                + (beyond ? (kind == Kind.WEAPON ? "《極の一振り》" : "《不壊の鎧》") : "");
        player.displayClientMessage(Component.literal(result).withStyle(beyond ? ChatFormatting.GOLD : ChatFormatting.YELLOW), false);
        return true;
    }

    static boolean reforge(ServerPlayer player, ItemStack main) {
        ForgeData data = data(main).orElse(null);
        if (data == null) {
            return false;
        }
        boolean changed = false;
        // 呪いの見極め：打ち直しで呪いを打ち払う（強すぎる呪いには効かない）
        if (Perks.smith(player, "curse_sight")) {
            changed |= dispel(player, main);
        }
        // 目覚め（解き放つ前の経験で見る）
        if (Perks.smith(player, "awakening") && data.oneOff() && data.awakened().isEmpty() && data.experience() >= AWAKEN_EXP) {
            String awakened = chooseAwakening(data);
            data = data.withAwakened(awakened);
            player.displayClientMessage(Component.literal("《目覚め》この品に「" + SmithText.awakenedName(awakened) + "」が目覚めた")
                    .withStyle(ChatFormatting.LIGHT_PURPLE), false);
            changed = true;
        }
        double mult = Perks.smith(player, "exp_reading") ? 1.25 : 1.0;
        double exp = data.experience() * mult;
        int quality = data.quality();
        int cap = (data.oneOff() ? ForgeData.MAX_QUALITY : 3) + wall(player);
        int steps = 0;
        while (quality < cap && exp >= EXP_PER_STEP * (quality + 1)) {
            exp -= EXP_PER_STEP * (quality + 1);
            quality++;
            steps++;
        }
        if (steps > 0) {
            data = data.withQuality(quality).withExperience((int) Math.floor(exp / mult));
            player.displayClientMessage(Component.literal("打ち直し：溜まった経験を解き放ち、質が「" + data.qualityName() + "」になった")
                    .withStyle(ChatFormatting.YELLOW), false);
            changed = true;
        } else if (!changed) {
            int need = quality >= cap ? -1 : (int) Math.ceil((EXP_PER_STEP * (quality + 1) - exp) / mult);
            player.displayClientMessage(Component.literal(need < 0 ? "これ以上は打ち直しで上げられない"
                    : "経験が足りない（あと " + need + "）").withStyle(ChatFormatting.GRAY), true);
            return false;
        }
        apply(main, data);
        return true;
    }

    static String chooseAwakening(ForgeData data) {
        var usage = data.usage();
        if (usage.getOrDefault("crit", 0) >= 100) {
            return "sharp";
        }
        if (usage.getOrDefault("undead", 0) >= 40) {
            return "banish";
        }
        if (usage.getOrDefault("guard", 0) >= 100) {
            return "sturdy";
        }
        return "familiar";
    }

    /** 呪いの強さ：バニラの呪い1、呪詛師の呪物はその強さ、呪具は3＋差し出したHP÷4 */
    public static int curseStrength(ItemStack stack) {
        int strength = 0;
        for (var entry : stack.getEnchantments().entrySet()) {
            if (entry.getKey().is(EnchantmentTags.CURSE)) {
                strength = Math.max(strength, 1);
            }
        }
        CustomData custom = stack.get(DataComponents.CUSTOM_DATA);
        if (custom != null) {
            CompoundTag tag = custom.copyTag();
            if (tag.contains("renatus_cursed_object")) {
                strength = Math.max(strength, tag.getInt("renatus_cursed_object"));
            }
            if (tag.hasUUID("renatus_cursed_tool")) {
                strength = Math.max(strength, 3 + tag.getInt("renatus_cursed_tool_hp") / 4);
            }
        }
        return strength;
    }

    static boolean dispel(ServerPlayer player, ItemStack stack) {
        int strength = curseStrength(stack);
        if (strength <= 0) {
            return false;
        }
        if (strength > DISPEL_STRENGTH) {
            player.displayClientMessage(Component.literal("呪いが強すぎて打ち払えない（呪いの強さ " + strength + "）")
                    .withStyle(ChatFormatting.DARK_PURPLE), false);
            return false;
        }
        EnchantmentHelper.updateEnchantments(stack, mutable -> mutable.removeIf(holder -> holder.is(EnchantmentTags.CURSE)));
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.remove("renatus_cursed_object");
            tag.remove("renatus_cursed_owner");
        });
        player.displayClientMessage(Component.literal("呪いを打ち払った").withStyle(ChatFormatting.AQUA), false);
        return true;
    }

    static boolean retemper(ServerPlayer player, ItemStack main, ItemStack off) {
        ForgeData data = data(main).orElse(null);
        Optional<ForgeMaterial> material = ForgeMaterial.ofMaterial(player.registryAccess(), off);
        if (data == null || material.isEmpty() || material.get().properties().isEmpty()) {
            player.displayClientMessage(Component.literal("この素材には、移せる性質がない").withStyle(ChatFormatting.GRAY), true);
            return false;
        }
        apply(main, data.withProperties(ForgeMaterial.boosted(off, material.get().properties())));
        player.displayClientMessage(Component.literal("鍛え直し：性質を「" + SmithText.properties(ForgeMaterial.boosted(off, material.get().properties())) + "」に入れ替えた")
                .withStyle(ChatFormatting.YELLOW), false);
        return true;
    }

    static boolean fit(ServerPlayer player, ItemStack main, Optional<UUID> target) {
        ForgeData data = data(main).orElse(null);
        if (data == null || target.isEmpty()) {
            return false;
        }
        Player other = player.level().getPlayerByUUID(target.get());
        if (other == null || other.distanceTo(player) > 8) {
            return false;
        }
        apply(main, data.withFitted(other.getUUID(), other.getName().getString()));
        player.displayClientMessage(Component.literal("寸法合わせ：" + other.getName().getString() + "の体に合わせた")
                .withStyle(ChatFormatting.YELLOW), false);
        return true;
    }

    /** 手早い修理：金床で素材を使って直すとき、素材1つで耐久の半分が戻り（ふつうは4分の1）、経験値は素材の数だけ */
    @SubscribeEvent
    public static void onAnvil(net.neoforged.neoforge.event.AnvilUpdateEvent event) {
        ItemStack left = event.getLeft();
        ItemStack right = event.getRight();
        if (event.getPlayer() == null || !Perks.smith(event.getPlayer(), "quick_repair") || !left.isDamageableItem()
                || !left.isDamaged() || right.isEmpty() || !left.getItem().isValidRepairItem(left, right)) {
            return;
        }
        if (event.getName() != null && !event.getName().isBlank() && !event.getName().equals(left.getHoverName().getString())) {
            return;
        }
        int per = Math.max(1, left.getMaxDamage() / 2);
        int damage = left.getDamageValue();
        int used = 0;
        ItemStack out = left.copy();
        while (damage > 0 && used < right.getCount()) {
            damage = Math.max(0, damage - per);
            used++;
        }
        out.setDamageValue(damage);
        event.setOutput(out);
        event.setCost(Math.max(1, used));
        event.setMaterialCost(used);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        SESSIONS.remove(event.getEntity().getUUID());
    }
}
