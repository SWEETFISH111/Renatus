package io.github.seel110.cook;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import io.github.seel110.Renatus;
import io.github.seel110.job.JobBonus;
import io.github.seel110.job.ProficiencyEvents;
import io.github.seel110.medicine.DoctorPerks;
import io.github.seel110.party.Party;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.SkillStates;
import io.github.seel110.skill.Skills;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.ItemFishedEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 料理人の技能・マスの効果・チャットのボタンから呼ぶコマンド（/renatus_cook …）。
 * 中身は design/renatus-cook.md。数値はたたき台
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class CookSkills {

    private static final Map<UUID, BlockPos> LAST_TABLE = new HashMap<>();
    private static final Map<UUID, List<Cookbook.Part>> LAST_COOKED = new HashMap<>();
    private static final Map<UUID, BlockPos> SOIL_TARGET = new HashMap<>();
    private static final Map<UUID, Float> EXHAUSTION = new HashMap<>();

    private CookSkills() {
    }

    public static void init() {
    }

    static void say(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text), true);
    }

    private static void give(ServerPlayer player, ItemStack stack) {
        if (!player.getInventory().add(stack)) {
            player.drop(stack, false);
        }
    }

    private static MutableComponent button(String label, String command, String hover) {
        return Component.literal("[" + label + "]").withStyle(Style.EMPTY.withColor(ChatFormatting.GOLD)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover))));
    }

    private static void particlesRing(ServerLevel level, Vec3 center, double radius, ParticleOptions particle, int points) {
        for (int i = 0; i < points; i++) {
            double a = Math.PI * 2 * i / points;
            level.sendParticles(particle, center.x + Math.cos(a) * radius, center.y + 0.15, center.z + Math.sin(a) * radius, 1, 0, 0.02, 0, 0);
        }
    }

    // =====================================================================
    // 調理台
    // =====================================================================

    static void SOIL_TARGET_PUT(ServerPlayer player, BlockPos pos) {
        SOIL_TARGET.put(player.getUUID(), pos);
    }

    static void lastTable(ServerPlayer player, BlockPos pos) {
        LAST_TABLE.put(player.getUUID(), pos.immutable());
    }

    static void showTable(ServerPlayer player, CookingTableBlockEntity table) {
        if (table.items.isEmpty()) {
            say(player, "調理台：何も並んでいません");
            return;
        }
        StringBuilder sb = new StringBuilder("調理台（" + table.items.size() + "/" + Cooking.MAX_INGREDIENTS + "）：");
        for (int i = 0; i < table.items.size(); i++) {
            ItemStack s = table.items.get(i);
            if (i > 0) {
                sb.append("、");
            }
            String prep = s.get(CookItems.PREP.get());
            if (prep != null) {
                sb.append(Cooking.prepName(prep));
            }
            sb.append(s.getHoverName().getString());
        }
        say(player, sb.toString());
    }

    static void cookAt(ServerPlayer player, CookingTableBlockEntity table) {
        boolean hidden = SkillStates.active(player, "hidden_flavor");
        boolean supreme = SkillStates.active(player, "supreme_dish");
        Cooking.Result result = Cooking.cook(player, table.items, hidden, supreme);
        if (result.dish().isEmpty()) {
            say(player, result.reason());
            return;
        }
        if (hidden) {
            SkillStates.end(player, "hidden_flavor");
        }
        if (supreme) {
            SkillStates.end(player, "supreme_dish");
        }
        LAST_COOKED.put(player.getUUID(), Cooking.parts(table.items));
        table.items.clear();
        table.setChanged();
        finishDish(player, result.dish().get(), table.getBlockPos());
    }

    private static void finishDish(ServerPlayer player, ItemStack dish, BlockPos at) {
        MealData meal = dish.get(CookItems.MEAL.get());
        ServerLevel level = player.serverLevel();
        level.playSound(null, at, SoundEvents.FURNACE_FIRE_CRACKLE, SoundSource.BLOCKS, 1f, 1f);
        level.playSound(null, at, SoundEvents.GENERIC_EAT, SoundSource.BLOCKS, 0.6f, 1.3f);
        level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, at.getX() + 0.5, at.getY() + 1.1, at.getZ() + 0.5, 4, 0.2, 0.1, 0.2, 0.01);
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, at.getX() + 0.5, at.getY() + 1.2, at.getZ() + 0.5, 3 + meal.quality() * 2, 0.3, 0.2, 0.3, 0);
        give(player, dish);
        ProficiencyEvents.onWork(player, "cook.dish", dish, 0.8 + 0.5 * meal.quality());
        MutableComponent msg = Component.literal("《" + meal.name() + "》ができた（質：" + meal.qualityName() + "・強さ" + meal.strength() + "） ")
                .withStyle(meal.strength() >= 4 ? ChatFormatting.GOLD : ChatFormatting.YELLOW);
        if (Perks.cook(player, "dish_naming")) {
            msg.append(Component.literal("[名前を付けて料理帳に残す]").withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/renatus_cook name "))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("名前を打ち込んで送る")))));
        }
        player.sendSystemMessage(msg);
    }

    static void showCookbook(ServerPlayer player) {
        Cookbook book = player.getData(CookItems.COOKBOOK.get());
        if (book.entries().isEmpty()) {
            say(player, Perks.cook(player, "dish_naming") ? "料理帳はまだ空です" : "調理台に食材を並べてから、素手で右クリック");
            return;
        }
        MutableComponent msg = Component.literal("料理帳：").withStyle(ChatFormatting.YELLOW);
        for (int i = 0; i < book.entries().size(); i++) {
            Cookbook.Entry e = book.entries().get(i);
            StringBuilder parts = new StringBuilder();
            for (Cookbook.Part p : e.parts()) {
                if (!parts.isEmpty()) {
                    parts.append("、");
                }
                p.prep().ifPresent(pr -> parts.append(Cooking.prepName(pr)));
                parts.append(BuiltInRegistries.ITEM.get(p.item()).getDescription().getString());
            }
            msg.append(" ").append(button(e.name(), "/renatus_cook make " + i, parts.toString()));
        }
        player.sendSystemMessage(msg);
    }

    static boolean nameLast(ServerPlayer player, String name) {
        List<Cookbook.Part> parts = LAST_COOKED.get(player.getUUID());
        if (parts == null || !Perks.cook(player, "dish_naming")) {
            say(player, "名前を付ける料理がありません");
            return false;
        }
        name = name.trim();
        if (name.isEmpty() || name.length() > 24) {
            say(player, "名前は1〜24文字");
            return false;
        }
        Cookbook book = player.getData(CookItems.COOKBOOK.get());
        List<Cookbook.Entry> list = new ArrayList<>(book.entries());
        list.removeIf(e -> e.parts().equals(parts));
        list.add(new Cookbook.Entry(name, parts));
        while (list.size() > 27) {
            list.remove(0);
        }
        player.setData(CookItems.COOKBOOK.get(), new Cookbook(list));
        // 手元の、いま作った料理の名前も変える
        for (ItemStack s : player.getInventory().items) {
            MealData m = s.get(CookItems.MEAL.get());
            if (m != null && m.maker().equals(player.getUUID()) && s == findNewest(player)) {
                s.set(CookItems.MEAL.get(), m.named(name));
            }
        }
        say(player, "料理帳に「" + name + "」を残した");
        return true;
    }

    private static ItemStack findNewest(ServerPlayer player) {
        ItemStack found = ItemStack.EMPTY;
        for (ItemStack s : player.getInventory().items) {
            if (s.has(CookItems.MEAL.get())) {
                found = s;
            }
        }
        return found;
    }

    /** 料理帳から作る：持ち物から同じ食材を集めて、近くの調理台で作る */
    static boolean makeFromBook(ServerPlayer player, int index) {
        Cookbook book = player.getData(CookItems.COOKBOOK.get());
        BlockPos at = LAST_TABLE.get(player.getUUID());
        if (index < 0 || index >= book.entries().size() || at == null || at.distSqr(player.blockPosition()) > 36
                || !(player.level().getBlockEntity(at) instanceof CookingTableBlockEntity table)) {
            say(player, "調理台のそばで使ってください");
            return false;
        }
        Cookbook.Entry entry = book.entries().get(index);
        List<int[]> taken = new ArrayList<>();
        List<ItemStack> found = new ArrayList<>();
        var items = player.getInventory().items;
        int[] used = new int[items.size()];
        for (Cookbook.Part p : entry.parts()) {
            boolean ok = false;
            for (int i = 0; i < items.size(); i++) {
                ItemStack s = items.get(i);
                if (s.getCount() - used[i] > 0 && BuiltInRegistries.ITEM.getKey(s.getItem()).equals(p.item())
                        && Optional.ofNullable(s.get(CookItems.PREP.get())).equals(p.prep())) {
                    used[i]++;
                    found.add(s.copyWithCount(1));
                    ok = true;
                    break;
                }
            }
            if (!ok) {
                say(player, "食材が足りません：" + BuiltInRegistries.ITEM.get(p.item()).getDescription().getString());
                return false;
            }
        }
        for (int i = 0; i < items.size(); i++) {
            if (used[i] > 0) {
                items.get(i).shrink(used[i]);
            }
        }
        table.items.clear();
        table.items.addAll(found);
        cookAt(player, table);
        // 料理帳の名前をそのまま付ける
        ItemStack newest = findNewest(player);
        MealData m = newest.get(CookItems.MEAL.get());
        if (m != null) {
            newest.set(CookItems.MEAL.get(), m.named(entry.name()));
        }
        return true;
    }

    // =====================================================================
    // 根本：味見
    // =====================================================================

    public static final Skill TASTE_TEST = Skills.registerSkill(new Skill(Skills.id("taste_test"), 1, 10, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ItemStack stack = player.getMainHandItem().isEmpty() ? player.getOffhandItem() : player.getMainHandItem();
            if (stack.isEmpty() || !(stack.has(DataComponents.FOOD) || Cooking.isIngredient(stack))) {
                say(player, "手に食べ物を持ってください");
                return false;
            }
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.GENERIC_EAT, SoundSource.PLAYERS, 0.4f, 1.6f);
            MutableComponent msg = Component.literal("味見：" + stack.getHoverName().getString() + "　").withStyle(ChatFormatting.YELLOW);
            msg.append(Component.literal(Cooking.taste(stack).describe()).withStyle(ChatFormatting.WHITE));
            MealData meal = stack.get(CookItems.MEAL.get());
            if (meal != null) {
                msg.append(Component.literal("　質：" + meal.qualityName() + "・強さ" + meal.strength() + "・" + meal.minutes() + "分　"
                        + meal.type().label + (meal.second().map(t -> "＋" + t.label).orElse(""))).withStyle(ChatFormatting.GOLD));
            }
            if (stack.has(CookItems.FINE.get())) {
                msg.append(Component.literal("　良質").withStyle(ChatFormatting.GREEN));
            }
            player.sendSystemMessage(msg);
            int laced = DoctorPerks.lacedStrength(stack);
            if (laced > 0) {
                player.sendSystemMessage(Component.literal("……舌がしびれる。毒が仕込まれている（強さ" + laced + "）").withStyle(ChatFormatting.RED));
            }
            return true;
        }
    });

    // =====================================================================
    // 調理
    // =====================================================================

    /** 調理：見ている調理台で料理を作る（右クリックと同じ） */
    public static final Skill COOKING = Skills.registerSkill(new Skill(Skills.id("cooking"), 0, 10, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            HitResult hit = player.pick(5, 0, false);
            if (hit instanceof BlockHitResult bh && player.level().getBlockEntity(bh.getBlockPos()) instanceof CookingTableBlockEntity table) {
                lastTable(player, bh.getBlockPos());
                if (table.items.isEmpty()) {
                    showCookbook(player);
                } else {
                    cookAt(player, table);
                }
                return true;
            }
            say(player, "調理台を見て使ってください");
            return false;
        }
    });

    /** 下ごしらえ：利き手の食材を、干す・漬ける・燻す。チャットのボタンで選ぶ */
    public static final Skill PREP = Skills.registerSkill(new Skill(Skills.id("prep"), 2, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ItemStack stack = player.getMainHandItem();
            if (!Cooking.isIngredient(stack)) {
                say(player, "利き手に食材を持ってください");
                return false;
            }
            if (stack.has(CookItems.PREP.get())) {
                say(player, "もう下ごしらえしてあります");
                return false;
            }
            player.sendSystemMessage(Component.literal("下ごしらえ：").withStyle(ChatFormatting.YELLOW)
                    .append(button("干す", "/renatus_cook prep dried", "旨+2 甘+1 酸−1"))
                    .append(" ").append(button("漬ける", "/renatus_cook prep pickled", "酸+3 旨+1 甘−1"))
                    .append(" ").append(button("燻す", "/renatus_cook prep smoked", "旨+2 苦+1 辛+1")));
            return true;
        }
    });

    static boolean applyPrep(ServerPlayer player, String prep) {
        ItemStack stack = player.getMainHandItem();
        if (!Perks.cook(player, "prep") || !Cooking.isIngredient(stack) || stack.is(net.minecraft.world.item.Items.BOWL) || stack.has(CookItems.PREP.get())) {
            say(player, "利き手に、まだ下ごしらえしていない食材を持ってください");
            return false;
        }
        stack.set(CookItems.PREP.get(), prep);
        ServerLevel level = player.serverLevel();
        ParticleOptions p = switch (prep) {
            case "smoked" -> ParticleTypes.CAMPFIRE_COSY_SMOKE;
            case "pickled" -> ParticleTypes.SPLASH;
            default -> ParticleTypes.WHITE_ASH;
        };
        level.sendParticles(p, player.getX(), player.getEyeY() - 0.3, player.getZ(), 8, 0.3, 0.2, 0.3, 0.01);
        say(player, Cooking.prepName(prep) + stack.getHoverName().getString() + "（" + Cooking.taste(stack).describe() + "）");
        ProficiencyEvents.onWork(player, "cook.prep." + prep, stack, 0.5);
        return true;
    }

    /** 隠し味：60秒のあいだ、次の調理で隠し味になる食材（砂糖・はちみつ・カカオ・ベリー類・ネザーウォートなど）を一つだけ別に効かせる */
    public static final Skill HIDDEN_FLAVOR = Skills.registerSkill(new Skill(Skills.id("hidden_flavor"), 4, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            SkillStates.start(player, "hidden_flavor", 1200);
            say(player, "次の調理で、隠し味を一つ効かせる（60秒）");
            return true;
        }
    });

    /** 至高の一皿：60秒のあいだ、次の調理で全力を尽くす。質が極で、霊果か主の魚を使えば強さ4（壁を一つ越える） */
    public static final Skill SUPREME_DISH = Skills.registerSkill(new Skill(Skills.id("supreme_dish"), 20, 6000, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            SkillStates.start(player, "supreme_dish", 1200);
            player.serverLevel().sendParticles(ParticleTypes.END_ROD, player.getX(), player.getY() + 1, player.getZ(), 20, 0.4, 0.6, 0.4, 0.02);
            say(player, "全身全霊で、次の一皿を作る（60秒）");
            return true;
        }
    });

    // =====================================================================
    // 宴
    // =====================================================================

    /** 大皿：利き手の料理（同じものを重ねて最大8つ）を、見ている場所に大皿にして置く。1つにつき一人前 */
    public static final Skill PLATTER = Skills.registerSkill(new Skill(Skills.id("platter"), 3, 40, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ItemStack stack = player.getMainHandItem();
            MealData meal = stack.get(CookItems.MEAL.get());
            if (meal == null) {
                say(player, "利き手に料理を持ってください");
                return false;
            }
            HitResult hit = player.pick(5, 0, false);
            if (!(hit instanceof BlockHitResult bh) || hit.getType() != HitResult.Type.BLOCK) {
                say(player, "置く場所が見えません");
                return false;
            }
            BlockPos pos = bh.getBlockPos().relative(bh.getDirection());
            if (bh.getDirection() != Direction.UP || !player.level().getBlockState(pos).canBeReplaced()) {
                say(player, "上の面に置いてください");
                return false;
            }
            int n = Math.min(8, stack.getCount());
            player.level().setBlock(pos, CookItems.PLATTER.get().defaultBlockState(), 3);
            if (player.level().getBlockEntity(pos) instanceof PlatterBlockEntity platter) {
                platter.meal = meal;
                platter.servings = n;
                FoodProperties food = stack.get(DataComponents.FOOD);
                if (food != null) {
                    platter.nutrition = food.nutrition();
                    platter.saturation = food.saturation() / Math.max(1, food.nutrition()) / 2f;
                }
                platter.setChanged();
            }
            stack.shrink(n);
            player.serverLevel().playSound(null, pos, SoundEvents.WOOD_PLACE, SoundSource.BLOCKS, 1f, 1.2f);
            say(player, "《" + meal.name() + "》の大皿（" + n + "人前）");
            return true;
        }
    });

    static void eatFromPlatter(ServerPlayer player, PlatterBlockEntity platter) {
        if (platter.meal == null || platter.servings <= 0) {
            player.level().removeBlock(platter.getBlockPos(), false);
            return;
        }
        MealData meal = platter.meal;
        long now = player.serverLevel().getGameTime();
        platter.eaters.put(player.getUUID(), now);
        platter.eaters.values().removeIf(t -> now - t > 2400);
        boolean shared = meal.has(MealData.SHARED_TABLE);
        double table = shared ? Math.min(1.4, 1 + 0.1 * (platter.eaters.size() - 1)) : 1.0;
        player.getFoodData().eat(platter.nutrition, platter.saturation);
        long pos = platter.getBlockPos().asLong();
        Meals.eat(player, meal, Meals.hospitality(player, meal) * table, feastDuration(player, meal, true), Optional.of(platter.getBlockPos()));
        if (shared && platter.eaters.size() > 1) {
            for (UUID id : platter.eaters.keySet()) {
                ServerPlayer other = player.server.getPlayerList().getPlayer(id);
                if (other != null && other != player) {
                    Meals.rescalePlatter(other, pos, Meals.hospitality(other, meal) * table);
                }
            }
            say(player, "囲む食卓：" + platter.eaters.size() + "人（効き目×" + String.format("%.1f", table) + "）");
        }
        player.serverLevel().playSound(null, platter.getBlockPos(), SoundEvents.GENERIC_EAT, SoundSource.PLAYERS, 0.8f, 1f);
        platter.servings--;
        platter.setChanged();
        if (platter.servings <= 0) {
            player.level().removeBlock(platter.getBlockPos(), false);
        }
    }

    /** 振る舞い：利き手の料理を1つ使って、その効果を周り（8ブロック）の仲間みんなと自分に配る */
    public static final Skill SERVE = Skills.registerSkill(new Skill(Skills.id("serve"), 6, 400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ItemStack stack = player.getMainHandItem();
            MealData meal = stack.get(CookItems.MEAL.get());
            if (meal == null) {
                say(player, "利き手に料理を持ってください");
                return false;
            }
            int n = 0;
            for (ServerPlayer p : Party.onlineMembers(player)) {
                if (p.level() == player.level() && p.distanceTo(player) <= 8) {
                    Meals.eat(p, meal, Meals.hospitality(p, meal), feastDuration(p, meal, p != player), Optional.empty());
                    p.serverLevel().sendParticles(ParticleTypes.HAPPY_VILLAGER, p.getX(), p.getY() + 1, p.getZ(), 6, 0.3, 0.4, 0.3, 0);
                    n++;
                }
            }
            if (n == 0) {
                Meals.eat(player, meal, 1.0, feastDuration(player, meal, false), Optional.empty());
                n = 1;
            }
            stack.shrink(1);
            say(player, "《" + meal.name() + "》を" + n + "人に振る舞った");
            io.github.seel110.gift.GiftCounters.add(player, "meals_served", n);
            return true;
        }
    });

    /** 宴の場（祝い膳・大宴）。再起動で消える */
    private record Feast(ResourceKey<Level> dim, Vec3 center, double radius, long until, UUID owner, boolean grand) {
    }

    private static final List<Feast> FEASTS = new ArrayList<>();

    /** 祝い膳：3分のあいだ、周り（半径8）を宴の場にする。そこで食べた料理の効果が1.5倍長く続く */
    public static final Skill FEAST = Skills.registerSkill(new Skill(Skills.id("feast"), 10, 1200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            FEASTS.add(new Feast(player.level().dimension(), player.position(), 8, player.serverLevel().getGameTime() + 3600, player.getUUID(), false));
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.PLAYERS, 1f, 1.2f);
            say(player, "祝い膳：ここは宴の場（3分）");
            return true;
        }
    });

    /** 大宴：5分のあいだ、周り（半径10）を大宴の場にする。中にいた人は30分のあいだ、食事の効果を二つ持てる（一つだけ、の唯一の例外） */
    public static final Skill GRAND_FEAST = Skills.registerSkill(new Skill(Skills.id("grand_feast"), 30, 12000, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            FEASTS.add(new Feast(player.level().dimension(), player.position(), 10, player.serverLevel().getGameTime() + 6000, player.getUUID(), true));
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 1f, 0.8f);
            player.serverLevel().sendParticles(ParticleTypes.TOTEM_OF_UNDYING, player.getX(), player.getY() + 1, player.getZ(), 40, 1.5, 1, 1.5, 0.2);
            say(player, "大宴：ここにいる皆が、食事の効果を二つ持てる（5分）");
            return true;
        }
    });

    /**
     * 長さの倍率：宴の場で食べると×1.5（大宴も）。振る舞い・大皿・宴で配られた料理は、作り手が腹持ちを持っていれば×1.3。
     * 自分で作った料理を食べると、料理人のボーナス（自分の食事の効果の長さ）が掛かる
     */
    public static double feastDuration(ServerPlayer eater, MealData meal, boolean shared) {
        double mult = 1;
        long now = eater.serverLevel().getGameTime();
        boolean inFeast = false;
        for (Feast f : FEASTS) {
            if (f.until > now && f.dim == eater.level().dimension() && f.center.distanceTo(eater.position()) <= f.radius) {
                inFeast = true;
            }
        }
        if (inFeast) {
            mult *= 1.5;
            shared = true;
        }
        if (shared) {
            if (meal.has(MealData.LASTING)) {
                mult *= 1.3;
            }
        }
        if (meal.maker().equals(eater.getUUID())) {
            mult *= JobBonus.boost(eater, JobBonus.Bonus.MEAL_DURATION);
        }
        return mult;
    }

    // =====================================================================
    // 畑
    // =====================================================================

    private record Tending(ResourceKey<Level> dim, BlockPos center, long until, UUID owner) {
    }

    private static final List<Tending> TENDINGS = new ArrayList<>();

    private static boolean isCrop(BlockState state) {
        Block b = state.getBlock();
        return b instanceof CropBlock || b instanceof StemBlock || state.is(BlockTags.CROPS)
                || (b instanceof BonemealableBlock && state.isRandomlyTicking() && state.is(BlockTags.MAINTAINS_FARMLAND));
    }

    /** 畑の手入れ：60秒のあいだ、周り（半径5）の作物の育ちが速くなる（根を張る畑があれば、その耕地を覚える） */
    public static final Skill TEND_FIELD = Skills.registerSkill(new Skill(Skills.id("tend_field"), 4, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            TENDINGS.add(new Tending(player.level().dimension(), player.blockPosition(), player.serverLevel().getGameTime() + 1200, player.getUUID()));
            if (Perks.cook(player, "deep_roots")) {
                FarmData data = FarmData.get(player.serverLevel());
                for (BlockPos p : BlockPos.betweenClosed(player.blockPosition().offset(-5, -2, -5), player.blockPosition().offset(5, 2, 5))) {
                    if (player.level().getBlockState(p).getBlock() instanceof FarmBlock) {
                        data.tended.add(p.asLong());
                    }
                }
                data.setDirty();
            }
            say(player, "畑の手入れ（60秒）");
            return true;
        }
    });

    /** 土づくり：見ている耕地のまわり（3×3）に混ぜ物をして、育つ作物の味を変える。骨粉を1つ使う。味はチャットのボタンで選ぶ */
    public static final Skill AMEND_SOIL = Skills.registerSkill(new Skill(Skills.id("amend_soil"), 3, 40, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            HitResult hit = player.pick(5, 0, false);
            if (!(hit instanceof BlockHitResult bh) || hit.getType() != HitResult.Type.BLOCK) {
                say(player, "耕地を見てください");
                return false;
            }
            BlockPos pos = bh.getBlockPos();
            if (!(player.level().getBlockState(pos).getBlock() instanceof FarmBlock)) {
                pos = pos.below();
            }
            if (!(player.level().getBlockState(pos).getBlock() instanceof FarmBlock)) {
                say(player, "耕地を見てください");
                return false;
            }
            SOIL_TARGET.put(player.getUUID(), pos.immutable());
            MutableComponent msg = Component.literal("土づくり（骨粉1つ）：").withStyle(ChatFormatting.YELLOW);
            for (int i = 0; i < 5; i++) {
                msg.append(" ").append(button(Tastes.NAMES[i] + "い土".replace("旨い土", "旨みの土").replace("酸い土", "酸っぱい土"),
                        "/renatus_cook soil " + i, "ここで育つ作物の" + Tastes.NAMES[i] + "が+3"));
            }
            player.sendSystemMessage(msg);
            return true;
        }
    });

    static boolean amend(ServerPlayer player, int taste) {
        BlockPos pos = SOIL_TARGET.remove(player.getUUID());
        if (pos == null || taste < 0 || taste > 4 || !Perks.cook(player, "amend_soil") || pos.distSqr(player.blockPosition()) > 64) {
            say(player, "もう一度、耕地を見て土づくりを使ってください");
            return false;
        }
        if (!player.getAbilities().instabuild) {
            int slot = player.getInventory().findSlotMatchingItem(new ItemStack(Items.BONE_MEAL));
            if (slot < 0) {
                say(player, "骨粉がいります");
                return false;
            }
            player.getInventory().getItem(slot).shrink(1);
        }
        FarmData data = FarmData.get(player.serverLevel());
        int n = 0;
        for (BlockPos p : BlockPos.betweenClosed(pos.offset(-1, 0, -1), pos.offset(1, 0, 1))) {
            if (player.level().getBlockState(p).getBlock() instanceof FarmBlock) {
                data.amended.put(p.asLong(), taste);
                if (Perks.cook(player, "deep_roots")) {
                    data.tended.add(p.asLong());
                }
                n++;
                player.serverLevel().sendParticles(ParticleTypes.COMPOSTER, p.getX() + 0.5, p.getY() + 1.05, p.getZ() + 0.5, 4, 0.3, 0.05, 0.3, 0);
            }
        }
        data.setDirty();
        say(player, n + "マスの耕地を「" + Tastes.NAMES[taste] + "」の土にした");
        return true;
    }

    /** 種の選り分け：利き手の良質な実から、良質な種を取る（小麦・ビートルート・スイカ・カボチャ。ニンジンやジャガイモは良質な実をそのまま植えればよい） */
    public static final Skill SELECT_SEEDS = Skills.registerSkill(new Skill(Skills.id("select_seeds"), 2, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ItemStack stack = player.getMainHandItem();
            if (!stack.has(CookItems.FINE.get())) {
                say(player, "利き手に良質な実を持ってください");
                return false;
            }
            Item seed = stack.is(Items.WHEAT) ? Items.WHEAT_SEEDS : stack.is(Items.BEETROOT) ? Items.BEETROOT_SEEDS
                    : stack.is(Items.MELON_SLICE) ? Items.MELON_SEEDS : stack.is(Items.PUMPKIN) ? Items.PUMPKIN_SEEDS : null;
            if (seed == null) {
                say(player, "この実は、そのまま植えると良質に育ちやすい");
                return false;
            }
            stack.shrink(1);
            ItemStack seeds = new ItemStack(seed, 2);
            seeds.set(CookItems.FINE.get(), 1);
            give(player, seeds);
            say(player, "良質な種を2つ取った");
            return true;
        }
    });

    /** 奇跡の実り：利き手の良質な実か種と、反対の手の魔石から、霊果の種を2つ作る */
    public static final Skill MIRACLE_CROP = Skills.registerSkill(new Skill(Skills.id("miracle_crop"), 15, 1200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ItemStack main = player.getMainHandItem();
            ItemStack off = player.getOffhandItem();
            if (!main.has(CookItems.FINE.get()) || !off.is(io.github.seel110.hunter.HunterItems.MANA_STONE.get())) {
                say(player, "利き手に良質な実か種、反対の手に魔石を持ってください");
                return false;
            }
            main.shrink(1);
            off.shrink(1);
            give(player, new ItemStack(CookItems.SPIRIT_FRUIT_SEEDS.get(), 2));
            player.serverLevel().sendParticles(ParticleTypes.ENCHANT, player.getX(), player.getY() + 1.2, player.getZ(), 30, 0.4, 0.4, 0.4, 0.5);
            say(player, "霊果の種が実った");
            return true;
        }
    });

    @SubscribeEvent
    public static void onCropDrops(BlockDropsEvent event) {
        if (!(event.getBreaker() instanceof ServerPlayer player)) {
            return;
        }
        BlockState state = event.getState();
        if (!(state.getBlock() instanceof CropBlock crop) || !crop.isMaxAge(state)) {
            return;
        }
        ServerLevel level = event.getLevel();
        FarmData data = FarmData.get(level);
        Integer taste = data.amended.get(event.getPos().below().asLong());
        boolean fineCrop = data.fineCrops.remove(event.getPos().asLong());
        if (fineCrop) {
            data.setDirty();
        }
        boolean rich = Perks.cook(player, "rich_harvest");
        boolean eye = Perks.cook(player, "fine_produce");
        List<ItemEntity> extra = new ArrayList<>();
        for (ItemEntity drop : event.getDrops()) {
            ItemStack s = drop.getItem();
            boolean produce = s.has(DataComponents.FOOD) || s.is(Items.WHEAT) || s.is(Items.BEETROOT) || s.is(CookItems.SPIRIT_FRUIT.get());
            if (!produce || s.is(ItemTags.VILLAGER_PLANTABLE_SEEDS) && !s.has(DataComponents.FOOD)) {
                continue;
            }
            if (taste != null) {
                s.set(CookItems.TASTE_BONUS.get(), Tastes.single(taste, 3));
            }
            if ((eye && player.getRandom().nextDouble() < 0.12) || (fineCrop && player.getRandom().nextDouble() < 0.5)) {
                if (s.getCount() > 1) {
                    ItemStack fine = s.split(1);
                    fine.set(CookItems.FINE.get(), 1);
                    extra.add(new ItemEntity(level, drop.getX(), drop.getY(), drop.getZ(), fine));
                } else {
                    s.set(CookItems.FINE.get(), 1);
                }
            }
            if (rich && player.getRandom().nextDouble() < 0.5) {
                ItemStack more = s.copyWithCount(1);
                more.remove(CookItems.FINE.get());
                extra.add(new ItemEntity(level, drop.getX(), drop.getY(), drop.getZ(), more));
            }
        }
        event.getDrops().addAll(extra);
        ProficiencyEvents.onGather(player, state);
        io.github.seel110.growth.WorkEp.onWork(player, "cook.crop", ItemStack.EMPTY, 0.15);
    }

    /** 良質な種（や良質な実）を植えると、その作物は良質に実りやすい */
    @SubscribeEvent
    public static void onPlant(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !(event.getPlacedBlock().getBlock() instanceof CropBlock)
                || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        if (player.getMainHandItem().has(CookItems.FINE.get()) || player.getOffhandItem().has(CookItems.FINE.get())) {
            FarmData data = FarmData.get(level);
            data.fineCrops.add(event.getPos().asLong());
            data.setDirty();
        }
    }

    /** 根を張る畑：手入れした耕地は踏み荒らされない */
    @SubscribeEvent
    public static void onTrample(BlockEvent.FarmlandTrampleEvent event) {
        if (event.getLevel() instanceof ServerLevel level && FarmData.get(level).tended.contains(event.getPos().asLong())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        long now = level.getGameTime();
        // 畑の手入れ：1秒ごとに、範囲の作物を少しずつ育てる
        if (now % 20 == 0) {
            Iterator<Tending> it = TENDINGS.iterator();
            while (it.hasNext()) {
                Tending t = it.next();
                if (t.until < now) {
                    it.remove();
                    continue;
                }
                if (t.dim != level.dimension()) {
                    continue;
                }
                for (BlockPos p : BlockPos.betweenClosed(t.center.offset(-5, -2, -5), t.center.offset(5, 2, 5))) {
                    BlockState s = level.getBlockState(p);
                    if (isCrop(s) && level.random.nextFloat() < 0.35f) {
                        s.randomTick(level, p.immutable(), level.random);
                        if (level.random.nextFloat() < 0.3f) {
                            level.sendParticles(ParticleTypes.HAPPY_VILLAGER, p.getX() + 0.5, p.getY() + 0.6, p.getZ() + 0.5, 1, 0.2, 0.2, 0.2, 0);
                        }
                    }
                }
                particlesRing(level, Vec3.atBottomCenterOf(t.center), 5.5, ParticleTypes.COMPOSTER, 28);
            }
            // 宴の場のふち
            Iterator<Feast> fi = FEASTS.iterator();
            while (fi.hasNext()) {
                Feast f = fi.next();
                if (f.until < now) {
                    fi.remove();
                    continue;
                }
                if (f.dim != level.dimension()) {
                    continue;
                }
                particlesRing(level, f.center, f.radius, f.grand ? ParticleTypes.TOTEM_OF_UNDYING : ParticleTypes.NOTE, f.grand ? 48 : 32);
                if (f.grand) {
                    for (ServerPlayer p : level.players()) {
                        if (p.position().distanceTo(f.center) <= f.radius) {
                            Meals.grantSecondSlot(p, now + 36000);
                        }
                    }
                }
            }
        }
        // 根を張る畑：手入れした耕地を、ときどき湿らせる（読み込まれている所だけ）
        if (now % 200 == 0) {
            FarmData data = FarmData.get(level);
            int n = 0;
            for (long l : data.tended) {
                if (++n > 2000) {
                    break;
                }
                BlockPos p = BlockPos.of(l);
                if (!level.isLoaded(p)) {
                    continue;
                }
                BlockState s = level.getBlockState(p);
                if (s.getBlock() instanceof FarmBlock && s.getValue(FarmBlock.MOISTURE) < 7) {
                    level.setBlock(p, s.setValue(FarmBlock.MOISTURE, 7), 2);
                }
            }
        }
    }

    // =====================================================================
    // 釣り
    // =====================================================================

    private record School(ResourceKey<Level> dim, List<BlockPos> spots, long until) {
    }

    private static final Map<UUID, School> SCHOOLS = new HashMap<>();
    private static final Map<UUID, Long> READING = new HashMap<>();
    private static final Map<UUID, Long> LORD_WINDOW = new HashMap<>();

    /** 主との駆け引き：3秒のうち、しゃがんで踏ん張っていた時間で決まる */
    private record Struggle(long until, int[] held, Vec3 at) {
    }

    private static final Map<UUID, Struggle> STRUGGLES = new HashMap<>();

    /** 魚の気配：30秒のあいだ、近く（20ブロック）の水の中の魚の群れが見える。群れのそばに浮きを落とすと、当たりが早い */
    public static final Skill FISH_SENSE = Skills.registerSkill(new Skill(Skills.id("fish_sense"), 3, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            List<BlockPos> spots = new ArrayList<>();
            for (int i = 0; i < 600 && spots.size() < 5; i++) {
                BlockPos p = player.blockPosition().offset(level.random.nextInt(41) - 20, level.random.nextInt(13) - 8, level.random.nextInt(41) - 20);
                if (level.getFluidState(p).is(FluidTags.WATER) && level.getFluidState(p.below()).is(FluidTags.WATER)) {
                    boolean far = true;
                    for (BlockPos q : spots) {
                        if (q.distSqr(p) < 36) {
                            far = false;
                        }
                    }
                    if (far) {
                        spots.add(p.immutable());
                    }
                }
            }
            if (spots.isEmpty()) {
                say(player, "近くに魚の気配はない");
                return true;
            }
            SCHOOLS.put(player.getUUID(), new School(level.dimension(), spots, level.getGameTime() + 600));
            say(player, "魚の群れの気配：" + spots.size() + "か所");
            return true;
        }
    });

    /** 網打ち：見ている水（10ブロック）へ網を投げて、魚を2〜4匹獲る（宝やゴミはかからない） */
    public static final Skill CAST_NET = Skills.registerSkill(new Skill(Skills.id("cast_net"), 5, 1200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            Vec3 eye = player.getEyePosition();
            BlockHitResult hit = level.clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(10)), ClipContext.Block.OUTLINE, ClipContext.Fluid.WATER, player));
            if (hit.getType() != HitResult.Type.BLOCK || !level.getFluidState(hit.getBlockPos()).is(FluidTags.WATER)) {
                say(player, "水面を見て投げてください");
                return false;
            }
            BlockPos at = hit.getBlockPos();
            LootTable table = level.getServer().reloadableRegistries().getLootTable(BuiltInLootTables.FISHING_FISH);
            int n = 2 + level.random.nextInt(3);
            List<ItemStack> got = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                LootParams params = new LootParams.Builder(level).withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(at))
                        .withParameter(LootContextParams.TOOL, new ItemStack(Items.FISHING_ROD)).withParameter(LootContextParams.THIS_ENTITY, player)
                        .withLuck(player.getLuck()).create(LootContextParamSets.FISHING);
                got.addAll(table.getRandomItems(params));
            }
            got = processCatch(player, level, at, got);
            for (ItemStack s : got) {
                give(player, s);
                ProficiencyEvents.onWork(player, "cook.fish", s, 0.6);
            }
            level.sendParticles(ParticleTypes.SPLASH, at.getX() + 0.5, at.getY() + 1, at.getZ() + 0.5, 40, 1.2, 0.1, 1.2, 0.1);
            level.playSound(null, at, SoundEvents.FISHING_BOBBER_SPLASH, SoundSource.PLAYERS, 1f, 0.8f);
            say(player, "網に" + got.size() + "匹かかった");
            return true;
        }
    });

    /** 水場読み：今いる水場の魚が分かる。5分のあいだ、その場所でしか釣れない魚がかかりやすくなる（マスを持っていれば、いつも少しはかかる） */
    public static final Skill READ_WATERS = Skills.registerSkill(new Skill(Skills.id("read_waters"), 3, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Item local = localFish(player.serverLevel(), player.blockPosition());
            READING.put(player.getUUID(), player.serverLevel().getGameTime() + 6000);
            say(player, local == null ? "この水場に、ここだけの魚はいないようだ" : "この水場には「" + local.getDescription().getString() + "」がいる（5分）");
            return true;
        }
    });

    /** 主釣り：3分のあいだ、釣り上げるたびに30%で水場の主がかかる。かかったら3秒しゃがんで踏ん張る */
    public static final Skill LORD_FISHING = Skills.registerSkill(new Skill(Skills.id("lord_fishing"), 15, 6000, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LORD_WINDOW.put(player.getUUID(), player.serverLevel().getGameTime() + 3600);
            say(player, "水場の主を狙う（3分）");
            return true;
        }
    });

    /** その場所でしか釣れない魚（なければ null） */
    static Item localFish(ServerLevel level, BlockPos pos) {
        if (pos.getY() < 40 && !level.canSeeSky(pos)) {
            return CookItems.CAVE_BLINDFISH.get();
        }
        var biome = level.getBiome(pos);
        if (biome.is(Biomes.FROZEN_RIVER) || biome.is(Biomes.FROZEN_OCEAN) || biome.is(Biomes.DEEP_FROZEN_OCEAN)) {
            return CookItems.ICE_FISH.get();
        }
        if (biome.is(Biomes.SWAMP) || biome.is(Biomes.MANGROVE_SWAMP)) {
            return CookItems.SWAMP_CATFISH.get();
        }
        if (biome.is(BiomeTags.IS_OCEAN)) {
            return CookItems.SILVER_SCALE.get();
        }
        return null;
    }

    /** 釣れた（網でも）魚に、水場読み・魚の見分け・〆の技を効かせる */
    static List<ItemStack> processCatch(ServerPlayer player, ServerLevel level, BlockPos at, List<ItemStack> catches) {
        List<ItemStack> out = new ArrayList<>();
        Item local = Perks.cook(player, "read_waters") ? localFish(level, at) : null;
        double localChance = READING.getOrDefault(player.getUUID(), 0L) > level.getGameTime() ? 0.5 : 0.25;
        for (ItemStack s : catches) {
            if (s.is(ItemTags.FISHES) || s.is(CookItems.SILVER_SCALE.get())) {
                if (local != null && level.random.nextDouble() < localChance) {
                    s = new ItemStack(local, s.getCount());
                }
                if (Perks.cook(player, "fine_fish") && level.random.nextDouble() < 0.15) {
                    s.set(CookItems.FINE.get(), 1);
                }
                if (Perks.cook(player, "ikejime")) {
                    s.set(CookItems.TASTE_BONUS.get(), new Tastes(0, 0, 0, 0, 2));
                }
            }
            out.add(s);
        }
        return out;
    }

    private static Field timeUntilLured;

    private static void hurry(FishingHook hook, int extra) {
        try {
            if (timeUntilLured == null) {
                timeUntilLured = FishingHook.class.getDeclaredField("timeUntilLured");
                timeUntilLured.setAccessible(true);
            }
            int t = timeUntilLured.getInt(hook);
            if (t > extra + 1) {
                timeUntilLured.setInt(hook, t - extra);
            }
        } catch (ReflectiveOperationException ignored) {
        }
    }

    @SubscribeEvent
    public static void onFished(ItemFishedEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !(player.level() instanceof ServerLevel level)) {
            return;
        }
        FishingHook hook = event.getHookEntity();
        BlockPos at = hook.blockPosition();
        long now = level.getGameTime();
        // 主釣り
        if (LORD_WINDOW.getOrDefault(player.getUUID(), 0L) > now && Perks.cook(player, "lord_fishing") && level.random.nextDouble() < 0.3) {
            event.setCanceled(true);
            STRUGGLES.put(player.getUUID(), new Struggle(now + 60, new int[1], hook.position()));
            level.playSound(null, at, SoundEvents.FISHING_BOBBER_SPLASH, SoundSource.PLAYERS, 1.5f, 0.5f);
            level.sendParticles(ParticleTypes.SPLASH, hook.getX(), hook.getY() + 0.3, hook.getZ(), 60, 0.8, 0.2, 0.8, 0.2);
            player.displayClientMessage(Component.literal("主がかかった！ しゃがんで踏ん張れ！").withStyle(ChatFormatting.GOLD), true);
            return;
        }
        boolean any = false;
        for (ItemStack s : event.getDrops()) {
            if (s.is(ItemTags.FISHES)) {
                any = true;
            }
        }
        if (!any) {
            return;
        }
        List<ItemStack> processed = processCatch(player, level, at, new ArrayList<>(event.getDrops()));
        boolean replaced = false;
        for (int i = 0; i < processed.size(); i++) {
            if (processed.get(i) != event.getDrops().get(i)) {
                replaced = true;
            }
        }
        for (ItemStack s : processed) {
            if (s.is(ItemTags.FISHES) || s.is(CookItems.SILVER_SCALE.get()) || s.is(CookItems.SWAMP_CATFISH.get())
                    || s.is(CookItems.ICE_FISH.get()) || s.is(CookItems.CAVE_BLINDFISH.get())) {
                ProficiencyEvents.onWork(player, "cook.fish", s, s.has(CookItems.FINE.get()) ? 1.2 : 0.8);
            }
        }
        if (replaced) {
            // 品が入れ替わったときは、ふつうの落とし方の代わりに、こちらで同じように飛ばす
            event.setCanceled(true);
            for (ItemStack s : processed) {
                ItemEntity item = new ItemEntity(level, hook.getX(), hook.getY(), hook.getZ(), s);
                double dx = player.getX() - hook.getX();
                double dy = player.getY() - hook.getY();
                double dz = player.getZ() - hook.getZ();
                item.setDeltaMovement(dx * 0.1, dy * 0.1 + Math.sqrt(Math.sqrt(dx * dx + dy * dy + dz * dz)) * 0.08, dz * 0.1);
                level.addFreshEntity(item);
                level.addFreshEntity(new ExperienceOrb(level, player.getX(), player.getY() + 0.5, player.getZ() + 0.5, level.random.nextInt(6) + 1));
            }
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        long now = level.getGameTime();
        // 早い当たり・魚の群れ
        FishingHook hook = player.fishing;
        if (hook != null && hook.isInWater()) {
            int extra = Perks.cook(player, "quick_bite") ? 1 : 0;
            School school = SCHOOLS.get(player.getUUID());
            if (school != null && school.until > now) {
                for (BlockPos p : school.spots) {
                    if (p.distSqr(hook.blockPosition()) <= 16) {
                        extra += 1;
                    }
                }
            }
            if (extra > 0) {
                hurry(hook, extra);
            }
        }
        // 魚の群れの粒（見つけた本人だけに見える）
        if (player.tickCount % 10 == 0) {
            School school = SCHOOLS.get(player.getUUID());
            if (school != null) {
                if (school.until < now) {
                    SCHOOLS.remove(player.getUUID());
                } else if (school.dim == level.dimension()) {
                    for (BlockPos p : school.spots) {
                        level.sendParticles(player, ParticleTypes.BUBBLE, true, p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5, 6, 0.8, 0.3, 0.8, 0.02);
                        level.sendParticles(player, ParticleTypes.FISHING, true, p.getX() + 0.5, p.getY() + 1.0, p.getZ() + 0.5, 3, 0.8, 0, 0.8, 0);
                    }
                }
            }
        }
        // 主との駆け引き
        Struggle st = STRUGGLES.get(player.getUUID());
        if (st != null) {
            if (player.isShiftKeyDown()) {
                st.held[0]++;
            }
            if (player.tickCount % 5 == 0) {
                level.sendParticles(ParticleTypes.SPLASH, st.at.x, st.at.y + 0.2, st.at.z, 20, 0.6, 0.1, 0.6, 0.2);
                int pct = (int) (100 * st.held[0] / 60.0);
                player.displayClientMessage(Component.literal("踏ん張れ！ " + pct + "%").withStyle(ChatFormatting.GOLD), true);
            }
            if (now >= st.until) {
                STRUGGLES.remove(player.getUUID());
                if (st.held[0] >= 36) {
                    ItemStack lord = new ItemStack(CookItems.LORD_FISH.get());
                    lord.set(CookItems.FINE.get(), 1);
                    give(player, lord);
                    ProficiencyEvents.onWork(player, "cook.fish", lord, 3.0);
                    level.addFreshEntity(new ExperienceOrb(level, player.getX(), player.getY() + 0.5, player.getZ() + 0.5, 20));
                    player.displayClientMessage(Component.literal("水場の主を釣り上げた！").withStyle(ChatFormatting.GOLD), true);
                    level.playSound(null, player.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 1f, 1.2f);
                } else {
                    player.displayClientMessage(Component.literal("主に逃げられた……").withStyle(ChatFormatting.GRAY), true);
                }
            }
        }
        // 料理人のボーナス：満腹度の減り（疲れの溜まり方を減らす）
        double v = JobBonus.value(player, JobBonus.Bonus.HUNGER);
        FoodData food = player.getFoodData();
        float ex = food.getExhaustionLevel();
        Float last = EXHAUSTION.get(player.getUUID());
        if (v > 0 && last != null && ex > last) {
            ex = (float) (last + (ex - last) * (1 - v));
            food.setExhaustion(ex);
        }
        EXHAUSTION.put(player.getUUID(), ex);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        LAST_TABLE.remove(id);
        SOIL_TARGET.remove(id);
        SCHOOLS.remove(id);
        STRUGGLES.remove(id);
        EXHAUSTION.remove(id);
    }

    // =====================================================================
    // コマンド（チャットのボタン）
    // =====================================================================

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus_cook")
                .then(Commands.literal("prep").then(Commands.argument("kind", StringArgumentType.word())
                        .executes(ctx -> applyPrep(ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "kind")) ? 1 : 0)))
                .then(Commands.literal("name").then(Commands.argument("name", StringArgumentType.greedyString())
                        .executes(ctx -> nameLast(ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "name")) ? 1 : 0)))
                .then(Commands.literal("make").then(Commands.argument("index", IntegerArgumentType.integer(0))
                        .executes(ctx -> makeFromBook(ctx.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(ctx, "index")) ? 1 : 0)))
                .then(Commands.literal("soil").then(Commands.argument("taste", IntegerArgumentType.integer(0, 4))
                        .executes(ctx -> amend(ctx.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(ctx, "taste")) ? 1 : 0))));
    }
}
