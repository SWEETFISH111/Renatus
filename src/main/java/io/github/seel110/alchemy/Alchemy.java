package io.github.seel110.alchemy;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import io.github.seel110.Renatus;
import io.github.seel110.artifice.StoneData;
import io.github.seel110.artifice.Stones;
import io.github.seel110.job.JobBonus;
import io.github.seel110.job.ProficiencyEvents;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.smith.ForgeMaterial;
import io.github.seel110.smith.SmithItems;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 錬金術の中身（design/renatus-alchemist.md）。
 *
 * - 本質：物ごとに混ざっている量（データマップ＋タグから大まかに）。品の「本質」の数がそのまま量
 * - 分解：錬金台で物を1つ分解し、本質を取り出す（基本6割、無駄のない分解で8割、触媒で＋2割）
 * - 抽出：欲しい本質1つだけを1.5倍で取り出す（ほかは失われる）。反対の手の本質の種類で選ぶ。なければいちばん多いもの
 * - 灰化：どこでも、手の物を灰にして2割5分だけ取り出す
 * - 変成：作り方（transmutation）どおりに本質を使って物を作る。上の格ほど損（格1つごとに＋25%）。確かな配合で損×0.7、変成の心得で×0.6、触媒で×0.5
 * - 錬金術師のボーナス：作業のたびに、決まった確率で材料が戻る
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Alchemy {

    private record TableRef(ResourceKey<Level> level, BlockPos pos) {
    }

    private static final Map<UUID, TableRef> LAST_TABLE = new HashMap<>();
    public static final int PURE_COST = 16;

    private Alchemy() {
    }

    static void say(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text), true);
    }

    // =====================================================================
    // 本質
    // =====================================================================

    /** 物に混ざっている本質（1つあたり） */
    public static Essences essencesOf(ItemStack stack) {
        if (stack.isEmpty() || stack.getItem() instanceof EssenceItem) {
            return Essences.EMPTY;
        }
        Essences mapped = stack.getItemHolder().getData(AlchemyItems.ESSENCE);
        if (mapped != null) {
            return mapped;
        }
        if (stack.is(ItemTags.LOGS)) {
            return Essences.of(Essence.PLANT, 3);
        }
        if (stack.is(ItemTags.PLANKS)) {
            return Essences.of(Essence.PLANT, 1);
        }
        if (stack.is(ItemTags.SAPLINGS)) {
            return Essences.of(Essence.PLANT, 2, Essence.LIFE, 1);
        }
        if (stack.is(ItemTags.LEAVES) || stack.is(ItemTags.FLOWERS) || stack.is(Tags.Items.SEEDS)) {
            return Essences.of(Essence.PLANT, 1, Essence.LIFE, 1);
        }
        if (stack.is(Tags.Items.CROPS)) {
            return Essences.of(Essence.PLANT, 2);
        }
        if (stack.is(Tags.Items.ORES)) {
            return Essences.of(Essence.METAL, 3, Essence.STONE, 2);
        }
        if (stack.is(Tags.Items.RAW_MATERIALS)) {
            return Essences.of(Essence.METAL, 3);
        }
        if (stack.is(Tags.Items.INGOTS)) {
            return Essences.of(Essence.METAL, 4);
        }
        if (stack.is(Tags.Items.GEMS)) {
            return Essences.of(Essence.STONE, 3, Essence.MANA, 1);
        }
        if (stack.is(Tags.Items.DUSTS)) {
            return Essences.of(Essence.MANA, 1, Essence.STONE, 1);
        }
        if (stack.is(Tags.Items.STONES) || stack.is(Tags.Items.COBBLESTONES) || stack.is(Tags.Items.SANDS)
                || stack.is(Tags.Items.GRAVELS) || stack.is(ItemTags.DIRT)) {
            return Essences.of(Essence.STONE, 1);
        }
        if (stack.is(Tags.Items.BONES)) {
            return Essences.of(Essence.LIFE, 1, Essence.STONE, 1);
        }
        if (stack.is(Tags.Items.LEATHERS) || stack.is(Tags.Items.STRINGS) || stack.is(Tags.Items.FEATHERS)) {
            return Essences.of(Essence.LIFE, 1);
        }
        if (stack.is(Tags.Items.DYES)) {
            return Essences.of(Essence.PLANT, 1);
        }
        if (stack.has(net.minecraft.core.component.DataComponents.FOOD)) {
            return Essences.of(Essence.LIFE, 1, Essence.PLANT, 1);
        }
        return Essences.EMPTY;
    }

    public static boolean seesRare(ServerPlayer player) {
        return Perks.alchemist(player, "hidden_essence");
    }

    public static ItemStack essenceStack(Essence kind, int count) {
        ItemStack stack = new ItemStack(AlchemyItems.ESSENCE_ITEM.get(), count);
        stack.set(AlchemyItems.ESSENCE_KIND.get(), kind.id);
        return stack;
    }

    public static ItemStack pureStack(Essence kind) {
        ItemStack stack = new ItemStack(AlchemyItems.PURE_ESSENCE.get());
        stack.set(AlchemyItems.ESSENCE_KIND.get(), kind.id);
        return stack;
    }

    private static boolean isEssence(ItemStack stack, Essence kind, boolean pure) {
        return stack.getItem() instanceof EssenceItem item && item.isPure() == pure && EssenceItem.kind(stack) == kind;
    }

    /** 持ち物にある本質の量 */
    public static int count(ServerPlayer player, Essence kind) {
        return count(player, kind, false);
    }

    public static int count(ServerPlayer player, Essence kind, boolean pure) {
        int n = 0;
        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (isEssence(s, kind, pure)) {
                n += s.getCount();
            }
        }
        return n;
    }

    public static EnumMap<Essence, Integer> held(ServerPlayer player) {
        EnumMap<Essence, Integer> map = new EnumMap<>(Essence.class);
        for (Essence e : Essence.values()) {
            int n = count(player, e);
            if (n > 0) {
                map.put(e, n);
            }
        }
        return map;
    }

    /** 本質を n だけ使う（足りなければ何もせず false） */
    public static boolean take(ServerPlayer player, Essence kind, int n, boolean pure) {
        if (player.getAbilities().instabuild) {
            return true;
        }
        if (count(player, kind, pure) < n) {
            return false;
        }
        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize() && n > 0; i++) {
            ItemStack s = inv.getItem(i);
            if (isEssence(s, kind, pure)) {
                int used = Math.min(n, s.getCount());
                s.shrink(used);
                n -= used;
            }
        }
        return true;
    }

    public static void give(ServerPlayer player, ItemStack stack) {
        if (stack.isEmpty()) {
            return;
        }
        if (!player.getInventory().add(stack)) {
            player.drop(stack, false);
        }
    }

    public static void giveEssence(ServerPlayer player, Essence kind, int amount) {
        while (amount > 0) {
            int n = Math.min(64, amount);
            give(player, essenceStack(kind, n));
            amount -= n;
        }
    }

    /** 小数を、端数の確率で切り上げる */
    private static int roll(ServerPlayer player, double value) {
        int base = (int) Math.floor(value);
        return base + (player.getRandom().nextDouble() < value - base ? 1 : 0);
    }

    /** 錬金術師のボーナス：材料が戻る */
    static boolean returns(ServerPlayer player) {
        return player.getRandom().nextDouble() < JobBonus.value(player, JobBonus.Bonus.MATERIAL_RETURN);
    }

    /** 反対の手の触媒を1つ使う（あれば true） */
    static boolean useCatalyst(ServerPlayer player) {
        ItemStack off = player.getOffhandItem();
        if (!off.is(AlchemyItems.CATALYST.get())) {
            return false;
        }
        if (!player.getAbilities().instabuild) {
            off.shrink(1);
        }
        return true;
    }

    // =====================================================================
    // 錬金台
    // =====================================================================

    static void lastTable(ServerPlayer player, BlockPos pos) {
        LAST_TABLE.put(player.getUUID(), new TableRef(player.level().dimension(), pos.immutable()));
    }

    /** 錬金台のそばにいるか（見ている、または最後に触った錬金台から6ブロック以内） */
    public static boolean atTable(ServerPlayer player) {
        HitResult hit = player.pick(5, 0, false);
        if (hit instanceof BlockHitResult bh && player.level().getBlockState(bh.getBlockPos()).is(AlchemyItems.ALCHEMY_TABLE.get())) {
            lastTable(player, bh.getBlockPos());
            return true;
        }
        TableRef ref = LAST_TABLE.get(player.getUUID());
        return ref != null && ref.level() == player.level().dimension()
                && ref.pos().distToCenterSqr(player.position()) <= 36
                && player.level().getBlockState(ref.pos()).is(AlchemyItems.ALCHEMY_TABLE.get());
    }

    private static void effect(ServerPlayer player, int color) {
        var level = player.serverLevel();
        TableRef ref = LAST_TABLE.get(player.getUUID());
        var at = ref != null && ref.level() == level.dimension() ? ref.pos().getCenter().add(0, 0.6, 0) : player.position().add(0, 1, 0);
        level.sendParticles(ParticleTypes.WITCH, at.x, at.y, at.z, 10, 0.3, 0.2, 0.3, 0.02);
        level.sendParticles(new net.minecraft.core.particles.DustParticleOptions(new org.joml.Vector3f(
                ((color >> 16) & 255) / 255f, ((color >> 8) & 255) / 255f, (color & 255) / 255f), 1.2f), at.x, at.y, at.z, 14, 0.35, 0.25, 0.35, 0);
        level.playSound(null, player.blockPosition(), SoundEvents.BREWING_STAND_BREW, SoundSource.PLAYERS, 0.6f, 1.3f);
    }

    // =====================================================================
    // 分解・抽出・灰化
    // =====================================================================

    /**
     * 分解：手の物を1つ、本質に変える。
     *
     * @param factor 取り出せる割合の倍率（灰化は 0.25 / 0.6）
     * @param table  錬金台での分解か（マスと触媒を使う）
     */
    public static boolean decompose(ServerPlayer player, ItemStack stack, double factor, boolean table) {
        if (table && !Perks.alchemist(player, "decompose")) {
            say(player, "錬金術師の「分解」を覚えると、ここで物を本質に分けられます");
            return false;
        }
        Essences ess = essencesOf(stack);
        boolean seeRare = seesRare(player);
        EnumMap<Essence, Integer> kinds = ess.byKind();
        if (!seeRare) {
            kinds.keySet().removeIf(e -> e.rare);
        }
        if (kinds.isEmpty()) {
            say(player, "この物からは本質を取り出せない");
            return false;
        }
        double rate = factor;
        boolean catalyst = false;
        if (table) {
            rate = Perks.alchemist(player, "efficient_decompose") ? 0.8 : 0.6;
            catalyst = useCatalyst(player);
            if (catalyst) {
                rate += 0.2;
            }
        }
        Map<Essence, Integer> got = new LinkedHashMap<>();
        for (var e : kinds.entrySet()) {
            int n = roll(player, e.getValue() * rate);
            if (n > 0) {
                got.merge(e.getKey(), n, Integer::sum);
            }
        }
        // 隠れた本質：ありふれた物からも、まれに珍しい本質（5%）
        if (table && seeRare && player.getRandom().nextFloat() < 0.05f) {
            got.merge(player.getRandom().nextBoolean() ? Essence.LIGHT : Essence.SHADOW, 1, Integer::sum);
        }
        boolean kept = returns(player);
        if (!kept && !player.getAbilities().instabuild) {
            stack.shrink(1);
        }
        got.forEach((k, v) -> giveEssence(player, k, v));
        StringBuilder sb = new StringBuilder();
        got.forEach((k, v) -> sb.append(sb.isEmpty() ? "" : "・").append(k.label).append(v));
        say(player, (table ? "分解" : "灰化") + "：" + (sb.isEmpty() ? "何も残らなかった" : sb) + (catalyst ? "（触媒）" : "") + (kept ? "（材料が戻った）" : ""));
        effect(player, got.keySet().stream().findFirst().map(e -> e.color).orElse(0xFFFFFF));
        if (!got.isEmpty()) {
            ProficiencyEvents.onWork(player, "alchemy.decompose", essenceStack(got.keySet().iterator().next(), 1), table ? 0.6 : 0.5);
        }
        return true;
    }

    /** 抽出：欲しい本質1つだけを濃く（1.5倍） */
    public static boolean extract(ServerPlayer player, ItemStack stack) {
        if (!Perks.alchemist(player, "extract")) {
            say(player, "錬金術師の「抽出」を覚えると、しゃがみながらで欲しい本質だけを取り出せます");
            return false;
        }
        Essences ess = essencesOf(stack);
        boolean seeRare = seesRare(player);
        ItemStack off = player.getOffhandItem();
        Optional<Essence> want = off.getItem() instanceof EssenceItem ? Optional.of(EssenceItem.kind(off)) : ess.dominant(seeRare);
        int base = want.map(w -> ess.byKind().getOrDefault(w, 0)).orElse(0);
        if (base <= 0 || (want.get().rare && !seeRare)) {
            say(player, want.map(w -> "この物には「" + w.label + "」の本質が混ざっていない").orElse("この物からは本質を取り出せない"));
            return false;
        }
        double rate = 1.5 * (Perks.alchemist(player, "efficient_decompose") ? 1.15 : 1.0);
        boolean catalyst = useCatalyst(player);
        if (catalyst) {
            rate += 0.3;
        }
        int n = Math.max(1, roll(player, base * rate));
        boolean kept = returns(player);
        if (!kept && !player.getAbilities().instabuild) {
            stack.shrink(1);
        }
        giveEssence(player, want.get(), n);
        say(player, "抽出：" + want.get().label + n + (catalyst ? "（触媒）" : "") + (kept ? "（材料が戻った）" : ""));
        effect(player, want.get().color);
        ProficiencyEvents.onWork(player, "alchemy.extract", essenceStack(want.get(), 1), 0.8);
        return true;
    }

    // =====================================================================
    // 触媒・純粋な本質・質の転化
    // =====================================================================

    /** 触媒作り：水2・魔素2 → 触媒1 */
    public static boolean makeCatalyst(ServerPlayer player) {
        if (!Perks.alchemist(player, "catalyst")) {
            say(player, "「触媒作り」のマスがいる");
            return false;
        }
        if (!atTable(player)) {
            say(player, "錬金台のそばで作る");
            return false;
        }
        if (count(player, Essence.WATER) < 2 || count(player, Essence.MANA) < 2) {
            say(player, "水の本質2・魔素の本質2がいる");
            return false;
        }
        if (!returns(player)) {
            take(player, Essence.WATER, 2, false);
            take(player, Essence.MANA, 2, false);
        }
        ItemStack made = new ItemStack(AlchemyItems.CATALYST.get());
        give(player, made.copy());
        say(player, "触媒を作った（反対の手に持って分解・変成すると、失う分が減る）");
        effect(player, Essence.WATER.color);
        ProficiencyEvents.onWork(player, "alchemy.catalyst", made, 1.2);
        return true;
    }

    /** 純粋な本質：同じ本質16 → 結晶1 */
    public static boolean purify(ServerPlayer player, Essence kind) {
        if (!Perks.alchemist(player, "pure_essence")) {
            say(player, "「純粋な本質」のマスがいる");
            return false;
        }
        if (!atTable(player)) {
            say(player, "錬金台のそばで作る");
            return false;
        }
        if (kind.rare && !seesRare(player)) {
            say(player, "その本質は見えていない");
            return false;
        }
        if (!take(player, kind, PURE_COST, false)) {
            say(player, kind.label + "の本質が" + PURE_COST + "いる");
            return false;
        }
        ItemStack made = pureStack(kind);
        give(player, made.copy());
        say(player, "純粋な" + kind.label + "の本質ができた");
        effect(player, kind.color);
        ProficiencyEvents.onWork(player, "alchemy.purify", made, 1.5);
        return true;
    }

    /** 質の転化：手の素材（インゴット・原石・宝石）を良質にする。1つにつき、その素材の本質2（金属か石） */
    public static boolean refine(ServerPlayer player) {
        if (!Perks.alchemist(player, "quality_shift")) {
            say(player, "「質の転化」のマスがいる");
            return false;
        }
        if (!atTable(player)) {
            say(player, "錬金台のそばで使う");
            return false;
        }
        ItemStack main = player.getMainHandItem();
        if (ForgeMaterial.ofMaterial(player.registryAccess(), main).isEmpty()) {
            say(player, "鍛冶の素材（インゴット・原石・宝石など）を利き手に持ってください");
            return false;
        }
        Integer q = main.get(SmithItems.ORE_QUALITY.get());
        if (q != null && q >= 1) {
            say(player, "もう良質です");
            return false;
        }
        Essence kind = essencesOf(main).dominant(false).filter(e -> e == Essence.STONE).orElse(Essence.METAL);
        int need = 2 * main.getCount();
        int have = count(player, kind);
        int n = Math.min(main.getCount(), have / 2);
        if (n <= 0) {
            say(player, kind.label + "の本質がいる（1つにつき2。" + need + "で手の全部）");
            return false;
        }
        if (!returns(player)) {
            take(player, kind, n * 2, false);
        }
        ItemStack good = main.split(n);
        good.set(SmithItems.ORE_QUALITY.get(), 1);
        give(player, good.copy());
        say(player, "質の転化：" + good.getHoverName().getString() + "×" + n + "を良質にした");
        effect(player, kind.color);
        ProficiencyEvents.onWork(player, "alchemy.refine", good, 1.5);
        return true;
    }

    // =====================================================================
    // 変成
    // =====================================================================

    public static Map<ResourceLocation, Transmutation> recipes(ServerPlayer player) {
        Map<ResourceLocation, Transmutation> map = new LinkedHashMap<>();
        player.registryAccess().registry(RenatusRegistries.TRANSMUTATION).ifPresent(reg ->
                reg.entrySet().stream().sorted((a, b) -> {
                    int c = Boolean.compare(a.getValue().isMaterial(), b.getValue().isMaterial());
                    if (c == 0) {
                        c = Integer.compare(a.getValue().tier(), b.getValue().tier());
                    }
                    return c != 0 ? c : a.getKey().location().compareTo(b.getKey().location());
                }).forEach(e -> map.put(e.getKey().location(), e.getValue())));
        return map;
    }

    /** 損の割合（格1つごとに +25%） */
    static double loss(ServerPlayer player, Transmutation recipe, boolean catalyst) {
        double extra = 0.25 * (recipe.tier() - 1);
        if (Perks.alchemist(player, "sure_mix")) {
            extra *= 0.7;
        }
        if (Perks.alchemist(player, "transmute_mastery")) {
            extra *= 0.6;
        }
        if (catalyst) {
            extra *= 0.5;
        }
        return extra;
    }

    /** 1回分に要る本質 */
    public static Map<Essence, Integer> cost(ServerPlayer player, Transmutation recipe, boolean catalyst) {
        double extra = loss(player, recipe, catalyst);
        Map<Essence, Integer> map = new LinkedHashMap<>();
        recipe.essences().forEach((k, v) -> Essence.byId(k).ifPresent(e -> map.put(e, (int) Math.ceil(v * (1 + extra)))));
        return map;
    }

    public static boolean canSee(ServerPlayer player, Transmutation recipe) {
        if (!Perks.alchemist(player, recipe.requiredNode())) {
            return false;
        }
        if (!seesRare(player)) {
            for (String k : recipe.essences().keySet()) {
                if (Essence.byId(k).map(e -> e.rare).orElse(false)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean recorded(ServerPlayer player, ResourceLocation id) {
        return player.getData(AlchemyItems.RECORD).contains(id.toString());
    }

    private static void record(ServerPlayer player, ResourceLocation id) {
        List<String> list = new ArrayList<>(player.getData(AlchemyItems.RECORD));
        if (!list.contains(id.toString())) {
            list.add(id.toString());
            player.setData(AlchemyItems.RECORD, List.copyOf(list));
        }
    }

    /** 変成：作り方どおりに本質を使って、物を作る（times 回。連なる変成で8回まとめて） */
    public static boolean transmute(ServerPlayer player, ResourceLocation id, int times) {
        Transmutation recipe = recipes(player).get(id);
        if (recipe == null) {
            say(player, "その作り方はない");
            return false;
        }
        if (!canSee(player, recipe)) {
            say(player, "まだ作れない（マスがいる）");
            return false;
        }
        boolean anywhere = recipe.isMaterial() && Perks.alchemist(player, "material_record") && recorded(player, id);
        if (!atTable(player) && !anywhere) {
            say(player, recipe.isMaterial() && Perks.alchemist(player, "material_record")
                    ? "一度錬金台で作ると、素材帳に残ってどこでも作れる" : "錬金台のそばで作る");
            return false;
        }
        if (times > 1 && !Perks.alchemist(player, "chain_transmute")) {
            times = 1;
        }
        Optional<Item> result = BuiltInRegistries.ITEM.getOptional(recipe.result());
        if (result.isEmpty()) {
            say(player, "できる物が見つからない：" + recipe.result());
            return false;
        }
        boolean catalyst = player.getOffhandItem().is(AlchemyItems.CATALYST.get());
        Map<Essence, Integer> one = cost(player, recipe, catalyst);
        int done = 0;
        int returned = 0;
        for (int t = 0; t < times; t++) {
            boolean enough = true;
            for (var e : one.entrySet()) {
                if (count(player, e.getKey()) < e.getValue()) {
                    enough = false;
                }
            }
            for (String p : recipe.pure()) {
                Essence pe = Essence.byIdOr(p, Essence.METAL);
                if (count(player, pe, true) < 1) {
                    enough = false;
                }
            }
            if (!enough && !player.getAbilities().instabuild) {
                break;
            }
            if (returns(player)) {
                returned++;
            } else {
                one.forEach((k, v) -> take(player, k, v, false));
                for (String p : recipe.pure()) {
                    take(player, Essence.byIdOr(p, Essence.METAL), 1, true);
                }
            }
            if (catalyst && t == 0) {
                useCatalyst(player);
            }
            give(player, make(player, recipe, result.get()));
            done++;
        }
        if (done == 0) {
            StringBuilder sb = new StringBuilder();
            one.forEach((k, v) -> sb.append(sb.isEmpty() ? "" : "・").append(k.label).append(v));
            recipe.pure().forEach(p -> sb.append("・純粋な").append(Essence.byIdOr(p, Essence.METAL).label));
            say(player, "本質が足りない（" + sb + "）");
            return false;
        }
        if (recipe.isMaterial()) {
            record(player, id);
        }
        ItemStack shown = new ItemStack(result.get(), recipe.count());
        say(player, "変成：" + shown.getHoverName().getString() + "×" + recipe.count() * done
                + (catalyst ? "（触媒）" : "") + (returned > 0 ? "（材料が" + returned + "回戻った）" : ""));
        effect(player, recipe.isMaterial() ? 0xC0A0FF : 0xE0D0A0);
        ProficiencyEvents.onWork(player, "alchemy.transmute", shown, Math.min(3.0, 0.6 + 0.4 * done) * (recipe.isMaterial() ? 1.3 : 1.0));
        io.github.seel110.gift.GiftCounters.add(player, "transmuted", times);
        return true;
    }

    /** できた物に、錬金術師の腕を乗せる */
    private static ItemStack make(ServerPlayer player, Transmutation recipe, Item item) {
        if (recipe.special().filter("artificial_stone"::equals).isPresent()) {
            // 錬成石：本物の魔石より上限が低い（小魔石。確かな手で並の魔石まで）
            ItemStack stone = Stones.make(Perks.alchemist(player, "sure_hand") ? 3 : 2);
            stone.setCount(recipe.count());
            return stone;
        }
        ItemStack stack = new ItemStack(item, recipe.count());
        if (recipe.isMaterial()) {
            if (Perks.alchemist(player, "clear_mix") && ForgeMaterial.ofMaterial(player.registryAccess(), stack).isPresent()) {
                stack.set(SmithItems.ORE_QUALITY.get(), 1);
            }
            if (Perks.alchemist(player, "sure_hand") && ForgeMaterial.ofMaterial(player.registryAccess(), stack).isPresent()) {
                stack.set(AlchemyItems.BOOST.get(), 1);
            }
        }
        return stack;
    }

    // =====================================================================
    // ボタン
    // =====================================================================

    /** 錬金台の画面へ送る項目（2027-01-02：チャットのボタンをやめて専用の画面に） */
    private static List<String> collect;
    private static String section = "道具";
    private static String lastLabel = "";

    /** 画面を開く：見出し（持っている本質）と、項目「区分|名前|コマンド|説明|色」 */
    public record Open(String header, List<String> entries) implements net.minecraft.network.protocol.common.custom.CustomPacketPayload {
        public static final Type<Open> TYPE = new Type<>(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "alchemy_open"));
        public static final net.minecraft.network.codec.StreamCodec<io.netty.buffer.ByteBuf, Open> STREAM_CODEC = net.minecraft.network.codec.StreamCodec.composite(
                net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8, Open::header,
                net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8.apply(net.minecraft.network.codec.ByteBufCodecs.list()), Open::entries, Open::new);

        @Override
        public Type<? extends net.minecraft.network.protocol.common.custom.CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private static MutableComponent button(String label, String command, int color, String hover) {
        if (collect != null) {
            String name = label.equals("×8") ? lastLabel + " ×8" : label;
            if (!label.equals("×8")) {
                lastLabel = label;
            }
            collect.add(section + "|" + name.replace("|", "/") + "|" + command.replaceFirst("^/", "") + "|" + hover.replace("|", "/") + "|" + color);
            return Component.literal("");
        }
        return Component.literal("［" + label + "］").withStyle(Style.EMPTY.withColor(color)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover))));
    }

    /** 錬金台の画面を開く（ボタンは画面に並べる） */
    public static void showMenu(ServerPlayer player) {
        if (!Perks.alchemist(player, "ashen")) {
            say(player, "錬金術師になると、ここで錬金術ができます");
            return;
        }
        collect = new ArrayList<>();
        section = "道具";
        try {
            buildMenu(player);
            EnumMap<Essence, Integer> held = held(player);
            StringBuilder have = new StringBuilder();
            held.forEach((k, v) -> have.append(have.isEmpty() ? "" : "・").append(k.label).append(v));
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, new Open(have.isEmpty() ? "なし" : have.toString(), collect));
        } finally {
            collect = null;
        }
    }

    private static void sendIfChat(ServerPlayer player, Component c) {
        if (collect == null) {
            player.sendSystemMessage(c);
        }
    }

    private static void buildMenu(ServerPlayer player) {
        EnumMap<Essence, Integer> held = held(player);
        StringBuilder have = new StringBuilder();
        held.forEach((k, v) -> have.append(have.isEmpty() ? "" : "・").append(k.label).append(v));
        sendIfChat(player, Component.literal("── 錬金台 ──　本質：" + (have.isEmpty() ? "なし" : have)).withStyle(ChatFormatting.LIGHT_PURPLE));
        sendIfChat(player, Component.literal("物を持って右クリックで分解" + (Perks.alchemist(player, "extract") ? "、しゃがみながらで抽出（反対の手の本質の種類だけ）" : ""))
                .withStyle(ChatFormatting.GRAY));
        MutableComponent tools = Component.literal("");
        boolean anyTool = false;
        if (Perks.alchemist(player, "catalyst")) {
            tools.append(button("触媒作り", "/renatus_alchemy catalyst", 0x80C0FF, "水の本質2・魔素の本質2 → 触媒1")).append(" ");
            anyTool = true;
        }
        if (Perks.alchemist(player, "quality_shift")) {
            tools.append(button("質の転化", "/renatus_alchemy refine", 0xE0C070, "利き手の鍛冶の素材を良質にする（1つにつき金属か石の本質2）")).append(" ");
            anyTool = true;
        }
        if (Perks.alchemist(player, "pure_essence")) {
            for (Essence e : Essence.values()) {
                if ((e.rare && !seesRare(player)) || held.getOrDefault(e, 0) < PURE_COST) {
                    continue;
                }
                tools.append(button("純粋な" + e.label, "/renatus_alchemy purify " + e.id, e.color, e.label + "の本質" + PURE_COST + " → 純粋な本質1")).append(" ");
                anyTool = true;
            }
        }
        if (anyTool) {
            sendIfChat(player, tools);
        }
        if (!Perks.alchemist(player, "transmute") && !Perks.alchemist(player, "fusion")) {
            return;
        }
        boolean catalyst = player.getOffhandItem().is(AlchemyItems.CATALYST.get());
        boolean chain = Perks.alchemist(player, "chain_transmute");
        MutableComponent basic = Component.literal("変成：").withStyle(ChatFormatting.GOLD);
        MutableComponent material = Component.literal("新素材：").withStyle(ChatFormatting.LIGHT_PURPLE);
        boolean anyBasic = false;
        boolean anyMaterial = false;
        for (var entry : recipes(player).entrySet()) {
            Transmutation r = entry.getValue();
            if (!canSee(player, r)) {
                continue;
            }
            Item item = BuiltInRegistries.ITEM.getOptional(r.result()).orElse(null);
            if (item == null) {
                continue;
            }
            Map<Essence, Integer> cost = cost(player, r, catalyst);
            boolean ok = true;
            StringBuilder hover = new StringBuilder();
            for (var c : cost.entrySet()) {
                hover.append(hover.isEmpty() ? "" : "・").append(c.getKey().label).append(c.getValue());
                if (held.getOrDefault(c.getKey(), 0) < c.getValue()) {
                    ok = false;
                }
            }
            for (String p : r.pure()) {
                Essence pe = Essence.byIdOr(p, Essence.METAL);
                hover.append("・純粋な").append(pe.label);
                if (count(player, pe, true) < 1) {
                    ok = false;
                }
            }
            String name = (r.special().filter("artificial_stone"::equals).isPresent() ? "錬成石" : new ItemStack(item).getHoverName().getString())
                    + (r.count() > 1 ? "×" + r.count() : "");
            String text = "使う：" + hover + "（格" + r.tier() + "、損+" + Math.round(loss(player, r, catalyst) * 100) + "%）"
                    + (recorded(player, entry.getKey()) ? "\n素材帳にある" : "");
            int color = ok ? (r.isMaterial() ? 0xD0A0FF : 0xF0D080) : 0x707070;
            section = r.isMaterial() ? "新素材" : "変成";
            MutableComponent b = button(name, "/renatus_alchemy make \"" + entry.getKey() + "\" 1", color, text);
            MutableComponent line = r.isMaterial() ? material : basic;
            line.append(b);
            if (chain && ok) {
                line.append(button("×8", "/renatus_alchemy make \"" + entry.getKey() + "\" 8", 0xA0A0A0, "連なる変成：8回まとめて（足りなくなったら止まる）"));
            }
            line.append(" ");
            if (r.isMaterial()) {
                anyMaterial = true;
            } else {
                anyBasic = true;
            }
        }
        if (anyBasic) {
            sendIfChat(player, basic);
        }
        if (anyMaterial) {
            sendIfChat(player, material);
        }
    }

    // =====================================================================
    // 本質の目：説明に本質を出す
    // =====================================================================

    @SubscribeEvent
    public static void onTooltip(ItemTooltipEvent event) {
        if (event.getEntity() == null || !Perks.alchemist(event.getEntity(), "essence_eye")) {
            return;
        }
        ItemStack stack = event.getItemStack();
        Essences ess = essencesOf(stack);
        if (!ess.isEmpty()) {
            event.getToolTip().add(Component.literal("本質：" + ess.describe(Perks.alchemist(event.getEntity(), "hidden_essence")))
                    .withStyle(ChatFormatting.DARK_PURPLE));
        }
        Integer boost = stack.get(AlchemyItems.BOOST.get());
        if (boost != null && boost > 0) {
            event.getToolTip().add(Component.literal("確かな手：鍛冶で打つと素材の性質が+" + boost).withStyle(ChatFormatting.LIGHT_PURPLE));
        }
    }

    // =====================================================================
    // コマンド（チャットのボタンから）
    // =====================================================================

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus_alchemy")
                .then(Commands.literal("menu").executes(ctx -> {
                    showMenu(ctx.getSource().getPlayerOrException());
                    return 1;
                }))
                .then(Commands.literal("make").then(Commands.argument("id", StringArgumentType.string())
                        .then(Commands.argument("times", IntegerArgumentType.integer(1, 8))
                                .executes(ctx -> {
                                    ResourceLocation id = ResourceLocation.tryParse(StringArgumentType.getString(ctx, "id"));
                                    return id != null && transmute(ctx.getSource().getPlayerOrException(), id,
                                            IntegerArgumentType.getInteger(ctx, "times")) ? 1 : 0;
                                }))))
                .then(Commands.literal("catalyst").executes(ctx -> makeCatalyst(ctx.getSource().getPlayerOrException()) ? 1 : 0))
                .then(Commands.literal("refine").executes(ctx -> refine(ctx.getSource().getPlayerOrException()) ? 1 : 0))
                .then(Commands.literal("purify").then(Commands.argument("kind", StringArgumentType.word())
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            return Essence.byId(StringArgumentType.getString(ctx, "kind")).map(k -> purify(player, k)).orElse(false) ? 1 : 0;
                        }))));
    }
}
