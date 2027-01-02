package io.github.seel110.artifice;

import com.mojang.brigadier.arguments.StringArgumentType;
import io.github.seel110.Renatus;
import io.github.seel110.job.ProficiencyEvents;
import io.github.seel110.magic.Elements;
import io.github.seel110.magic.MagicElement;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.stats.Mana;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 魔道具師の技能と、チャットのボタンから呼ぶコマンド（/renatus_artifice …、/renatus_crystal …）。
 * 中身は design/renatus-artificer.md。数値はたたき台
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class ArtificeSkills {

    private ArtificeSkills() {
    }

    public static void init() {
    }

    static void say(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text), true);
    }

    private static ItemStack marker() {
        return new ItemStack(io.github.seel110.hunter.HunterItems.MANA_STONE.get());
    }

    /** 手の品が2つ以上重なっていたら1つだけ切り離して返す（もとの手には残りが残る） */
    private static ItemStack takeOne(ServerPlayer player, ItemStack stack) {
        if (stack.getCount() <= 1) {
            return stack;
        }
        ItemStack one = stack.split(1);
        return one;
    }

    private static void give(ServerPlayer player, ItemStack stack) {
        if (!player.getInventory().add(stack)) {
            player.drop(stack, false);
        }
    }

    private static boolean checkStone(ServerPlayer player, ItemStack stone, int minMana) {
        if (stone.isEmpty()) {
            say(player, "反対の手に魔石を持ってください");
            return false;
        }
        StoneData data = Stones.get(stone);
        if (!Stones.canUse(player, data)) {
            say(player, "核の石を扱うには「核の石」のマスがいる");
            return false;
        }
        if (data.mana() < minMana) {
            say(player, "魔石の魔素が足りない（" + data.mana() + "/" + minMana + "）。魔素込めで満たせる");
            return false;
        }
        return true;
    }

    private static MutableComponent button(String label, String command, int color, String hover) {
        return Component.literal("［" + label + "］").withStyle(Style.EMPTY.withColor(color)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover))));
    }

    // =====================================================================
    // 根本：魔素の筆
    // =====================================================================

    /** 魔素の筆：見ている面に光る印を残す（10分）。しゃがんで使うと周りの自分の印を消す */
    public static final Skill MANA_BRUSH = Skills.registerSkill(new Skill(Skills.id("mana_brush"), 1, 4, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (player.isShiftKeyDown()) {
                say(player, "印を" + Marks.clearNear(player) + "つ消した");
                return true;
            }
            HitResult hit = player.pick(8, 0, false);
            if (!(hit instanceof BlockHitResult bh) || hit.getType() != HitResult.Type.BLOCK) {
                say(player, "印を描く面が見えません");
                return false;
            }
            Vec3 at = bh.getLocation().add(Vec3.atLowerCornerOf(bh.getDirection().getNormal()).scale(0.05));
            int color = Elements.owned(player).isEmpty() ? 0xC0E8FF : Elements.current(player).color;
            Marks.add(player, at, color);
            return true;
        }
    });

    // =====================================================================
    // 刻印
    // =====================================================================

    /** 刻印：利き手の品に、反対の手の魔石で刻印を刻む。刻める刻印はチャットのボタンで選ぶ（品と魔道具師のマスで変わる） */
    public static final Skill ENGRAVE = Skills.registerSkill(new Skill(Skills.id("engrave"), 5, 40, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ItemStack target = player.getMainHandItem();
            List<String> ids = engravable(player, target);
            if (ids.isEmpty()) {
                say(player, "利き手に、刻印を刻める品（武器・防具・盾・道具）を持ってください");
                return false;
            }
            if (!checkStone(player, Stones.offhandStone(player), 1)) {
                return false;
            }
            StoneData stone = Stones.get(Stones.offhandStone(player));
            int have = Engravings.list(target).size();
            MutableComponent text = Component.literal("《刻む刻印を選ぶ》枠 " + have + "/" + Engravings.maxSlots(target)
                    + "（腕で刻めるのは" + Engravings.skillSlots(player) + "つまで） ").withStyle(ChatFormatting.AQUA);
            for (String id : ids) {
                int s = Engravings.strength(player, target, stone, id);
                int color = EngravingKind.element(id).map(m -> m.color).orElse(0xE0E0E0);
                text.append(button(Engravings.label(id), "/renatus_artifice engrave " + id, color, "強さ" + s + "で刻む")).append(" ");
            }
            player.sendSystemMessage(text);
            return true;
        }
    });

    /** この人がこの品に刻める刻印の ID */
    static List<String> engravable(ServerPlayer player, ItemStack target) {
        List<String> ids = new ArrayList<>();
        for (EngravingKind k : EngravingKind.values()) {
            if (!k.fits(target) || !Perks.artificer(player, k.node) || k.moved()) {
                continue;
            }
            if (k == EngravingKind.ELEMENT_GUARD) {
                ids.addAll(Engravings.ELEMENTS);
            } else if (k == EngravingKind.ELEMENT_BLADE) {
                Engravings.ELEMENTS.forEach(e -> ids.add(k.id + e));
            } else if (k == EngravingKind.BOUND) {
                // 系統縛り：刻む人の今の系統で縛る
                String lineage = BoundRelics.lineage(player);
                if (!lineage.isEmpty()) {
                    ids.add(k.id + lineage);
                }
            } else if ((k == EngravingKind.HOLY_RELIC && Engravings.find(target, EngravingKind.DEMON_RELIC.id).isPresent())
                    || (k == EngravingKind.DEMON_RELIC && Engravings.find(target, EngravingKind.HOLY_RELIC.id).isPresent())) {
                // 聖具と魔具は一つの品に一緒に刻めない
                continue;
            } else {
                ids.add(k.id);
            }
        }
        return ids;
    }

    /** 断魔の刻印：利き手の武器に刻む */
    public static final Skill DISPEL_ENGRAVING = Skills.registerSkill(new Skill(Skills.id("dispel_engraving"), 5, 40, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ItemStack target = player.getMainHandItem();
            if (!Engravings.isWeapon(target)) {
                say(player, "利き手に武器を持ってください");
                return false;
            }
            return engrave(player, Engravings.DISPEL);
        }
    });

    /** 刻む（コマンドからも呼ぶ） */
    static boolean engrave(ServerPlayer player, String id) {
        ItemStack target = player.getMainHandItem();
        Optional<EngravingKind> kind = EngravingKind.of(id);
        if (kind.isEmpty()) {
            return false;
        }
        if (!kind.get().fits(target)) {
            say(player, "その刻印は、この品には刻めない");
            return false;
        }
        if (!Perks.artificer(player, kind.get().node)) {
            say(player, "その刻印を刻むマスがまだない");
            return false;
        }
        ItemStack stoneStack = Stones.offhandStone(player);
        if (!checkStone(player, stoneStack, 1)) {
            return false;
        }
        if ((kind.get() == EngravingKind.HOLY_RELIC && Engravings.list(target).stream().anyMatch(o -> o.element().equals(EngravingKind.DEMON_RELIC.id)))
                || (kind.get() == EngravingKind.DEMON_RELIC && Engravings.list(target).stream().anyMatch(o -> o.element().equals(EngravingKind.HOLY_RELIC.id)))) {
            say(player, "聖具と魔具は、一つの品に一緒に刻めない");
            return false;
        }
        if (kind.get() == EngravingKind.BOUND && !id.equals(EngravingKind.BOUND.id + BoundRelics.lineage(player))) {
            say(player, "系統縛りは、自分の今の系統でしか刻めない");
            return false;
        }
        List<Engraving> list = new ArrayList<>(Engravings.list(target));
        list.removeIf(old -> old.element().equals(id) || (kind.get() == EngravingKind.BOUND && old.element().startsWith(EngravingKind.BOUND.id)));
        int allowed = Engravings.allowed(player, target);
        if (list.size() >= allowed) {
            // いっぱい：擦り減ったものだけ上書きできる（ほかの人の刻印をむやみに消さない）
            Optional<Engraving> worn = list.stream().filter(x -> x.mana() <= 0 && !x.off()).findFirst();
            if (worn.isEmpty()) {
                say(player, "これ以上は刻めない（品の枠" + Engravings.maxSlots(target) + "・腕で" + Engravings.skillSlots(player)
                        + "つまで）。読み解き（しゃがむ）で消せる");
                return false;
            }
            list.remove(worn.get());
        }
        StoneData stone = Stones.get(stoneStack);
        int strength = Engravings.strength(player, target, stone, id);
        int cap = id.equals(EngravingKind.STORE.id) ? stone.mana() * 4 : stone.mana(); // 蓄魔は蓄えが4倍
        Engraving e = new Engraving(id, strength, cap, cap, player.getName().getString(), player.getUUID(),
                Perks.artificer(player, "deep_carving"));
        boolean split = target.getCount() > 1;
        if (split) {
            target = takeOne(player, target);
            List<Engraving> rest = new ArrayList<>(Engravings.list(target));
            rest.removeIf(old -> old.element().equals(id));
            list = rest;
        }
        list.add(e);
        Engravings.set(target, list);
        if (split) {
            give(player, target);
        }
        stoneStack.shrink(1);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.SMITHING_TABLE_USE, SoundSource.PLAYERS, 0.8f, 1.6f);
        player.serverLevel().sendParticles(net.minecraft.core.particles.ParticleTypes.ENCHANT, player.getX(), player.getY() + 1.2, player.getZ(), 30, 0.4, 0.4, 0.4, 0.6);
        say(player, "刻印（" + Engravings.label(id) + "・強さ" + strength + "・魔素" + stone.mana() + "）を刻んだ");
        ProficiencyEvents.onWork(player, "artifice.engrave", marker(), 1.0 + 0.5 * strength);
        return true;
    }

    /** 読み解き：見ている陣、見ている相手の防具、利き手の品の刻印の種類と強さが分かる。しゃがむと自分より弱いものを消す */
    public static final Skill DECIPHER = Skills.registerSkill(new Skill(Skills.id("decipher"), 4, 40, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            boolean erase = player.isShiftKeyDown();
            int reach = Engravings.reach(player);
            Optional<Formulae.Circle> circle = Formulae.looked(player);
            if (circle.isPresent()) {
                Formulae.Circle c = circle.get();
                int s = c.strength + (c.guard ? 1 : 0);
                player.sendSystemMessage(Component.literal("《" + c.type.label + "》描いた人：" + c.ownerName + "　強さ" + s
                        + "　魔素" + (int) Math.ceil(c.type == Formulae.Type.GATHER && !c.stone.isEmpty() ? Stones.get(c.stone).mana() : c.mana))
                        .withStyle(ChatFormatting.AQUA));
                if (c.type == Formulae.Type.BARRIER) {
                    player.sendSystemMessage(Component.literal("　" + Barriers.describe(c)).withStyle(ChatFormatting.AQUA));
                }
                if (erase && !c.owner.equals(player.getUUID())) {
                    if (s < reach) {
                        Formulae.remove(player.serverLevel(), c);
                        say(player, "陣を消した");
                    } else {
                        say(player, "この陣は、自分の力では消せない");
                    }
                }
                return true;
            }
            HitResult hit = net.minecraft.world.entity.projectile.ProjectileUtil.getHitResultOnViewVector(player,
                    e -> e instanceof LivingEntity && e != player, 8);
            List<ItemStack> items = new ArrayList<>();
            String whose = "手の品";
            if (hit instanceof EntityHitResult eh && eh.getEntity() instanceof LivingEntity other) {
                whose = other.getDisplayName().getString();
                for (EquipmentSlot slot : EquipmentSlot.values()) {
                    items.add(other.getItemBySlot(slot));
                }
                erase = false;
            } else {
                items.add(player.getMainHandItem());
            }
            int found = 0;
            for (ItemStack stack : items) {
                List<Engraving> list = new ArrayList<>(Engravings.list(stack));
                for (Engraving e : List.copyOf(list)) {
                    found++;
                    player.sendSystemMessage(Component.literal("《" + whose + "》" + stack.getHoverName().getString() + "：刻印（"
                            + Engravings.label(e.element()) + "）強さ" + e.strength() + "・魔素" + e.mana() + "/" + e.max() + "・刻んだ人 " + e.maker())
                            .withStyle(ChatFormatting.AQUA));
                    if (erase && (e.makerId().equals(player.getUUID()) || e.strength() < reach)) {
                        list.remove(e);
                        say(player, "刻印を消した");
                    }
                }
                if (erase) {
                    Engravings.set(stack, list);
                }
            }
            if (found == 0) {
                say(player, "刻印も陣も見つからない");
            }
            return true;
        }
    });

    // =====================================================================
    // 魔石
    // =====================================================================

    /** 魔石磨き：利き手の魔石を磨く（入る魔素が1.5倍。澄んだ石のマスでさらに1.5倍） */
    public static final Skill POLISH_STONE = Skills.registerSkill(new Skill(Skills.id("polish_stone"), 3, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ItemStack stack = player.getMainHandItem();
            if (!Stones.is(stack)) {
                say(player, "利き手に魔石を持ってください");
                return false;
            }
            StoneData data = Stones.get(stack);
            boolean clear = Perks.artificer(player, "clear_stone");
            if (data.polished() && (data.clear() || !clear)) {
                say(player, "もう磨いてある");
                return false;
            }
            ItemStack one = takeOne(player, stack);
            Stones.set(one, data.polish(clear));
            if (one != stack) {
                give(player, one);
            }
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.GRINDSTONE_USE, SoundSource.PLAYERS, 0.7f, 1.4f);
            say(player, "魔石を磨いた（入る魔素 " + data.polish(clear).capacity() + "）");
            ProficiencyEvents.onWork(player, "artifice.polish", marker(), 0.8 + 0.3 * data.tier());
            return true;
        }
    });

    /** 魔素込め：自分の魔素を利き手の魔石に込める（1回30まで）。属性の染めのマスがあれば、しゃがんで使うと今の属性に染める */
    public static final Skill INFUSE_STONE = Skills.registerSkill(new Skill(Skills.id("infuse_stone"), 0, 10, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ItemStack stack = player.getMainHandItem();
            if (!Stones.is(stack)) {
                say(player, "利き手に魔石を持ってください");
                return false;
            }
            StoneData data = Stones.get(stack);
            if (!Stones.canUse(player, data)) {
                say(player, "核の石を扱うには「核の石」のマスがいる");
                return false;
            }
            ItemStack one = takeOne(player, stack);
            if (player.isShiftKeyDown() && Perks.artificer(player, "dye_stone")) {
                if (Elements.owned(player).isEmpty() || !Mana.consume(player, 10)) {
                    say(player, "染めるには、属性と魔素10がいる");
                    if (one != stack) {
                        stack.grow(1);
                    }
                    return false;
                }
                MagicElement e = Elements.current(player);
                Stones.set(one, data.withElement(e.id));
                say(player, "魔石を「" + e.label + "」に染めた");
            } else {
                int room = data.capacity() - data.mana();
                int put = (int) Math.min(Math.min(30, room), Math.floor(Mana.current(player)));
                if (put <= 0) {
                    say(player, room <= 0 ? "魔石はいっぱい" : "魔素が足りません");
                    if (one != stack) {
                        stack.grow(1);
                    }
                    return false;
                }
                Mana.consume(player, put);
                Stones.set(one, data.withMana(data.mana() + put));
                say(player, "魔石に魔素を込めた（" + (data.mana() + put) + "/" + data.capacity() + "）");
                ProficiencyEvents.onWork(player, "artifice.charge", marker(), 0.3 + put / 30.0);
            }
            if (one != stack) {
                give(player, one);
            }
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8f, 1.0f);
            return true;
        }
    });

    /** 石合わせ：同じ強さの魔石を4つ合わせて、一段強い魔石を1つにする（魔素は失われる）。大魔石まで */
    public static final Skill MERGE_STONES = Skills.registerSkill(new Skill(Skills.id("merge_stones"), 8, 40, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ItemStack held = player.getMainHandItem();
            if (!Stones.is(held)) {
                say(player, "利き手に魔石を持ってください");
                return false;
            }
            int tier = Stones.get(held).tier();
            if (tier == 4) {
                say(player, "大魔石より上（核の石）は、大物からしか採れない");
                return false;
            }
            if (tier >= StoneData.MAX_TIER) {
                say(player, "大核の石より上の石はない");
                return false;
            }
            // 核の石4つ → 大核の石（2026-12-27）。重い：核の石のマスと、自分の魔素100が要る（合わせた石は空になる）
            boolean grand = tier == StoneData.CORE_TIER;
            if (grand && !Perks.artificer(player, "core_stone")) {
                say(player, "核の石を合わせるには「核の石」のマスが要る");
                return false;
            }
            if (grand && io.github.seel110.stats.Mana.current(player) < 100) {
                say(player, "核の石を合わせるには、自分の魔素が100要る");
                return false;
            }
            int have = 0;
            for (ItemStack s : player.getInventory().items) {
                if (Stones.is(s) && Stones.get(s).tier() == tier) {
                    have += s.getCount();
                }
            }
            if (have < 4) {
                say(player, "同じ強さの魔石が4つ要る（今" + have + "つ）");
                return false;
            }
            int need = 4;
            for (ItemStack s : player.getInventory().items) {
                if (need > 0 && Stones.is(s) && Stones.get(s).tier() == tier) {
                    int take = Math.min(need, s.getCount());
                    s.shrink(take);
                    need -= take;
                }
            }
            if (grand) {
                io.github.seel110.stats.Mana.consume(player, 100);
            }
            give(player, Stones.make(tier + 1));
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_CLUSTER_PLACE, SoundSource.PLAYERS, 1f, 0.8f);
            say(player, "魔石を合わせて「" + StoneData.of(tier + 1).tierName() + "」にした");
            ProficiencyEvents.onWork(player, "artifice.combine", marker(), 1.0 + 0.5 * tier);
            return true;
        }
    });

    // =====================================================================
    // 魔道具
    // =====================================================================

    public static List<Map.Entry<ResourceLocation, DeviceRecipe>> recipes(ServerPlayer player) {
        return player.registryAccess().registry(RenatusRegistries.ARTIFICE_DEVICE)
                .map(reg -> reg.entrySet().stream().map(e -> Map.entry(e.getKey().location(), e.getValue()))
                        .filter(e -> Perks.artificer(player, e.getValue().node()))
                        .sorted(Comparator.comparingInt(e -> e.getValue().order())).toList())
                .orElse(List.of());
    }

    private static void showRecipes(ServerPlayer player, String onlyNode) {
        MutableComponent text = Component.literal("《作る魔道具を選ぶ》 ").withStyle(ChatFormatting.AQUA);
        int n = 0;
        for (var e : recipes(player)) {
            if (onlyNode != null && !onlyNode.equals(e.getValue().node())) {
                continue;
            }
            DeviceRecipe r = e.getValue();
            Item item = BuiltInRegistries.ITEM.get(r.result());
            StringBuilder hover = new StringBuilder("材料：");
            r.ingredients().forEach((id, count) -> hover.append(BuiltInRegistries.ITEM.get(ResourceLocation.parse(id)).getDescription().getString())
                    .append("×").append(count).append(" "));
            hover.append("\n魔石：強さ").append(r.minTier()).append("以上・魔素").append(manaCost(player, r));
            text.append(button(item.getDescription().getString(), "/renatus_artifice make " + e.getKey(), 0xC48AF5, hover.toString())).append(" ");
            n++;
        }
        if (n == 0) {
            say(player, "作れる魔道具がない");
            return;
        }
        player.sendSystemMessage(text);
    }

    private static int manaCost(ServerPlayer player, DeviceRecipe r) {
        return (int) Math.ceil(r.mana() * (Perks.artificer(player, "lean_circuit") ? 0.6 : 1.0));
    }

    /** 魔道具作り：作れる魔道具の一覧を出す */
    public static final Skill DEVICE_MAKING = Skills.registerSkill(new Skill(Skills.id("device_making"), 0, 10, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            showRecipes(player, null);
            return true;
        }
    });

    public static final Skill MANA_FLASK_SKILL = Skills.registerSkill(new Skill(Skills.id("mana_flask"), 0, 10, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            showRecipes(player, "mana_flask");
            return true;
        }
    });

    public static final Skill SCROLL_SKILL = Skills.registerSkill(new Skill(Skills.id("scroll"), 0, 10, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            showRecipes(player, "scroll");
            return true;
        }
    });

    public static final Skill GREAT_DEVICE = Skills.registerSkill(new Skill(Skills.id("great_device"), 0, 10, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            showRecipes(player, "great_device");
            return true;
        }
    });

    /** 魔道具を作る（コマンドから） */
    static boolean make(ServerPlayer player, ResourceLocation id) {
        var reg = player.registryAccess().registry(RenatusRegistries.ARTIFICE_DEVICE);
        if (reg.isEmpty()) {
            return false;
        }
        DeviceRecipe r = reg.get().get(id);
        if (r == null || !Perks.artificer(player, r.node())) {
            say(player, "その魔道具は作れない");
            return false;
        }
        int cost = manaCost(player, r);
        // 魔石：反対の手を先に、なければ持ち物から（強さと魔素が足りる、一番強いもの）
        ItemStack stone = ItemStack.EMPTY;
        List<ItemStack> candidates = new ArrayList<>();
        candidates.add(player.getOffhandItem());
        candidates.addAll(player.getInventory().items);
        for (ItemStack s : candidates) {
            if (Stones.is(s)) {
                StoneData d = Stones.get(s);
                if (d.tier() >= r.minTier() && d.mana() >= cost && Stones.canUse(player, d)
                        && (stone.isEmpty() || d.tier() > Stones.get(stone).tier())) {
                    stone = s;
                    if (s == player.getOffhandItem()) {
                        break;
                    }
                }
            }
        }
        if (stone.isEmpty()) {
            say(player, "魔石が足りない（強さ" + r.minTier() + "以上・魔素" + cost + "）");
            return false;
        }
        // 材料
        for (var ing : r.ingredients().entrySet()) {
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(ing.getKey()));
            if (player.getInventory().countItem(item) < ing.getValue()) {
                say(player, "材料が足りない：" + item.getDescription().getString() + "×" + ing.getValue());
                return false;
            }
        }
        for (var ing : r.ingredients().entrySet()) {
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(ing.getKey()));
            int need = ing.getValue();
            for (ItemStack s : player.getInventory().items) {
                if (need > 0 && s.is(item)) {
                    int take = Math.min(need, s.getCount());
                    s.shrink(take);
                    need -= take;
                }
            }
        }
        StoneData sd = Stones.get(stone);
        int tier = sd.tier();
        if (stone.getCount() > 1) {
            ItemStack one = stone.split(1);
            Stones.set(one, sd.withMana(sd.mana() - cost));
            give(player, one);
        } else {
            Stones.set(stone, sd.withMana(sd.mana() - cost));
        }
        double mult = (Perks.artificer(player, "deft_hands") ? 1.5 : 1.0) * (Perks.artificer(player, "named_goods") ? 1.25 : 1.0);
        int charges = (int) Math.round(r.charges() * tier * mult);
        Optional<String> maker = Perks.artificer(player, "named_goods") ? Optional.of(player.getName().getString()) : Optional.empty();
        Item result = BuiltInRegistries.ITEM.get(r.result());
        ItemStack made = new ItemStack(result);
        made.set(ArtificeItems.DEVICE.get(), new DeviceData(tier, charges, charges, maker, false, 0));
        if (result == ArtificeItems.SCROLL_ITEM.get()) {
            made.remove(ArtificeItems.DEVICE.get());
            made.set(ArtificeItems.SCROLL.get(), new ScrollData(tier, Optional.empty(), Optional.empty(), 1.0, ""));
        }
        if (result == ArtificeItems.MANA_FLASK.get()) {
            made.set(ArtificeItems.DEVICE.get(), new DeviceData(tier, 0, 0, maker, false, 0));
        }
        if (result == ArtificeItems.PAIR_CRYSTAL.get() || result == ArtificeItems.TALK_STONE.get()) {
            UUID pair = UUID.randomUUID();
            made.set(ArtificeItems.PAIR.get(), pair);
            ItemStack twin = made.copy();
            give(player, twin);
        }
        give(player, made);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 1f, 1.2f);
        say(player, result.getDescription().getString() + "を作った");
        io.github.seel110.gift.GiftCounters.add(player, "devices_made", 1);
        ProficiencyEvents.onWork(player, "artifice.device", made, 1.5 + 0.5 * tier);
        return true;
    }

    // =====================================================================
    // 術式
    // =====================================================================

    /** 陣を描く場所：見ている面の上（6ブロック以内）。見えなければ足元 */
    private static BlockPos spot(ServerPlayer player) {
        HitResult hit = player.pick(6, 0, false);
        if (hit instanceof BlockHitResult bh && hit.getType() == HitResult.Type.BLOCK) {
            BlockPos above = bh.getBlockPos().above();
            if (player.serverLevel().getBlockState(above).canBeReplaced()) {
                return above;
            }
            return bh.getBlockPos().relative(bh.getDirection());
        }
        return player.blockPosition();
    }

    /** 陣描き：描く陣をチャットのボタンで選ぶ（灯りの陣・育ちの陣） */
    public static final Skill DRAW_CIRCLE = Skills.registerSkill(new Skill(Skills.id("draw_circle"), 4, 20, false) {
        @Override
        public double cost(LivingEntity caster) {
            return caster.isShiftKeyDown() ? 0 : super.cost(caster);
        }

        @Override
        public boolean activate(ServerPlayer player) {
            // しゃがんで使う：自分の陣の一覧（固定する・外す。2026-12-30）
            if (player.isShiftKeyDown()) {
                listCircles(player);
                return false;
            }
            if (!checkStone(player, Stones.offhandStone(player), 5)) {
                return false;
            }
            MutableComponent text = Component.literal("《描く陣を選ぶ》 ").withStyle(ChatFormatting.AQUA);
            text.append(button("灯りの陣", "/renatus_artifice circle light", Formulae.Type.LIGHT.color, "真ん中が明るくなる。魔素を20秒に1使う")).append(" ");
            text.append(button("育ちの陣", "/renatus_artifice circle growth", Formulae.Type.GROWTH.color, "周りの作物が早く育つ。魔素を10秒に1使う"));
            player.sendSystemMessage(text);
            return true;
        }
    });

    public static final Skill GATHERING_CIRCLE = Skills.registerSkill(new Skill(Skills.id("gathering_circle"), 8, 40, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            return circle(player, Formulae.Type.GATHER);
        }
    });

    public static final Skill TELEPORT_CIRCLE = Skills.registerSkill(new Skill(Skills.id("teleport_circle"), 15, 100, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            return circle(player, Formulae.Type.TELEPORT);
        }
    });

    public static final Skill GREAT_BARRIER = Skills.registerSkill(new Skill(Skills.id("great_barrier"), 40, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            // 見ている結界があれば：壊れていれば直す、自分のものなら力を選ぶ（2026-12-27 その2）
            Optional<Formulae.Circle> looked = Formulae.looked(player).filter(c -> c.type == Formulae.Type.BARRIER);
            if (looked.isPresent()) {
                Formulae.Circle c = looked.get();
                if (c.damage >= 2) {
                    return Barriers.repair(player, c);
                }
                if (c.owner.equals(player.getUUID())) {
                    if (c.damage == 1) {
                        Barriers.repair(player, c);
                    }
                    Barriers.menu(player, c);
                    return true;
                }
            }
            return circle(player, Formulae.Type.BARRIER);
        }
    });

    /**
     * 境目見（2026-12-27）：大結界のマスを覚えると、ただでついてくる。
     * 近く（64ブロック）の自分の結界と、手に持った通行証の波長の結界の境目を、10秒、自分にだけ見せる
     */
    public static final Skill BARRIER_SIGHT = Skills.registerSkill(new Skill(Skills.id("barrier_sight"), 0, 40, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ItemStack pass = Barriers.heldPass(player);
            var pd = pass.isEmpty() ? null : Barriers.passData(pass);
            String passKey = pd == null ? null : pd.getString("key");
            int shown = 0;
            for (Formulae.Circle c : Formulae.all(player.serverLevel())) {
                if (c.type != Formulae.Type.BARRIER || Barriers.core(c).distanceTo(player.position()) > c.radius + 64) {
                    continue;
                }
                if (c.owner.equals(player.getUUID()) || (passKey != null && passKey.equals(c.key))) {
                    Barriers.showRange(player, c, 10);
                    shown++;
                }
            }
            int wedges = io.github.seel110.space.SpaceMage.reveal(player);
            say(player, shown == 0 && wedges == 0 ? "近くに、見える結界はない" : "結界の境目を10秒見せる（" + shown + "つ・自分にだけ）"
                    + (wedges > 0 ? "。空間に打たれた楔が" + wedges + "つ見える" : ""));
            return shown > 0 || wedges > 0;
        }
    });

    /** 大結界のマスを持っていれば、境目見を持たせる（マスを覚えたとき・入ったとき） */
    public static void grantSight(ServerPlayer player) {
        boolean has = Perks.artificer(player, "great_barrier");
        var profile = io.github.seel110.profile.Profiles.get(player);
        boolean owns = profile.skills().contains(BARRIER_SIGHT.id());
        if (has && !owns) {
            io.github.seel110.profile.Profiles.update(player, p -> p.withSkill(BARRIER_SIGHT.id()));
            player.sendSystemMessage(Component.literal("《技能「境目見」を覚えた――結界の境目が見える》").withStyle(ChatFormatting.AQUA));
        } else if (!has && owns) {
            io.github.seel110.profile.Profiles.update(player, p -> p.withoutSkill(BARRIER_SIGHT.id()));
        }
    }

    @SubscribeEvent
    public static void onLoginSight(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            grantSight(player);
        }
    }

    /** 陣を描く（反対の手の魔石を陣に使う） */
    static boolean circle(ServerPlayer player, Formulae.Type type) {
        String node = switch (type) {
            case LIGHT, GROWTH -> "draw_circle";
            case GATHER -> "gathering_circle";
            case TELEPORT -> "teleport_circle";
            case BARRIER -> "great_barrier";
        };
        if (!Perks.artificer(player, node)) {
            return false;
        }
        if (Formulae.full(player)) {
            say(player, "固定した陣でいっぱい（陣描きをしゃがんで使うと、固定を外せる）");
            return false;
        }
        ItemStack stoneStack = Stones.offhandStone(player);
        if (!checkStone(player, stoneStack, type == Formulae.Type.GATHER ? 0 : 5)) {
            return false;
        }
        StoneData stone = Stones.get(stoneStack);
        ItemStack placed = ItemStack.EMPTY;
        if (type == Formulae.Type.GATHER) {
            placed = stoneStack.split(1);
        } else {
            stoneStack.shrink(1);
        }
        // 大結界は立っている場所に核（ブロック）を置き、そこを真ん中にする（2026-12-27）
        BlockPos at = type == Formulae.Type.BARRIER ? Barriers.feet(player) : spot(player);
        Formulae.Circle made = Formulae.create(player, type, at, stone, placed);
        if (type == Formulae.Type.BARRIER && made != null) {
            Barriers.setCoreBlock(player.serverLevel(), made);
            Barriers.showRange(player, made, 10);
            say(player, "足もとに結界の核を置いた。右クリックで魔素・力・半径、しゃがんで叩くと拾える");
        }
        if (type != Formulae.Type.TELEPORT) {
            say(player, type.label + "を描いた");
        }
        ProficiencyEvents.onWork(player, "artifice.circle", marker(), 2.0 + 0.3 * stone.tier());
        return true;
    }

    /** 自分の陣の一覧と、固定のボタン（チャット） */
    static void listCircles(ServerPlayer player) {
        var list = Formulae.mine(player);
        MutableComponent text = Component.literal("《自分の陣》 " + list.size() + "/" + Formulae.MAX_PER_PLAYER
                + "　固定した陣は、描きすぎても古い順に消えない").withStyle(ChatFormatting.AQUA);
        if (list.isEmpty()) {
            text.append(Component.literal("\n　この世界には、まだ陣がない").withStyle(ChatFormatting.GRAY));
        }
        for (Formulae.Circle c : list) {
            int dist = (int) Math.round(Math.sqrt(c.center.distToCenterSqr(player.position())));
            text.append(Component.literal("\n　" + (c.pinned ? "■ " : "・") + c.type.label + "（" + c.center.getX() + ", " + c.center.getY() + ", "
                    + c.center.getZ() + "　" + dist + "ブロック）　").withStyle(c.pinned ? ChatFormatting.YELLOW : ChatFormatting.WHITE));
            text.append(button(c.pinned ? "固定を外す" : "固定する", "/renatus_artifice pin " + c.id, c.pinned ? 0xFFA0A0 : 0xA0FFA0,
                    c.pinned ? "古い順に消える陣に戻す" : "陣が多すぎても消えないようにする"));
        }
        player.sendSystemMessage(text);
    }

    static boolean togglePin(ServerPlayer player, java.util.UUID id) {
        for (Formulae.Circle c : Formulae.mine(player)) {
            if (c.id.equals(id)) {
                c.pinned = !c.pinned;
                Formulae.setDirty(player);
                listCircles(player);
                return true;
            }
        }
        return false;
    }

    // =====================================================================
    // コマンド
    // =====================================================================

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus_artifice")
                .then(Commands.literal("engrave").then(Commands.argument("element", StringArgumentType.word())
                        .executes(ctx -> engrave(ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "element")) ? 1 : 0)))
                .then(Commands.literal("talk").then(Commands.argument("message", StringArgumentType.greedyString())
                        .executes(ctx -> CarriedDevices.talk(ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "message")) ? 1 : 0)))
                .then(Commands.literal("pouch").executes(ctx -> CarriedDevices.openAnyPouch(ctx.getSource().getPlayerOrException()) ? 1 : 0))
                .then(Commands.literal("make").then(Commands.argument("id", StringArgumentType.greedyString())
                        .executes(ctx -> {
                            ResourceLocation id = ResourceLocation.tryParse(StringArgumentType.getString(ctx, "id").trim());
                            return id != null && make(ctx.getSource().getPlayerOrException(), id) ? 1 : 0;
                        })))
                .then(Commands.literal("barrier").then(Commands.argument("id", StringArgumentType.word())
                        .then(Commands.argument("power", StringArgumentType.word()).executes(ctx -> {
                            try {
                                return Barriers.toggle(ctx.getSource().getPlayerOrException(), java.util.UUID.fromString(StringArgumentType.getString(ctx, "id")),
                                        StringArgumentType.getString(ctx, "power")) ? 1 : 0;
                            } catch (IllegalArgumentException e) {
                                return 0;
                            }
                        }))))
                .then(Commands.literal("barrier_key").then(Commands.argument("id", StringArgumentType.word())
                        .then(Commands.argument("key", StringArgumentType.greedyString()).executes(ctx -> {
                            try {
                                return Barriers.setKey(ctx.getSource().getPlayerOrException(), java.util.UUID.fromString(StringArgumentType.getString(ctx, "id")),
                                        StringArgumentType.getString(ctx, "key")) ? 1 : 0;
                            } catch (IllegalArgumentException e) {
                                return 0;
                            }
                        }))))
                .then(Commands.literal("pin").then(Commands.argument("id", StringArgumentType.word()).executes(ctx -> {
                    try {
                        return togglePin(ctx.getSource().getPlayerOrException(), java.util.UUID.fromString(StringArgumentType.getString(ctx, "id"))) ? 1 : 0;
                    } catch (IllegalArgumentException e) {
                        return 0;
                    }
                })))
                .then(Commands.literal("circle").then(Commands.argument("type", StringArgumentType.word())
                        .executes(ctx -> {
                            String t = StringArgumentType.getString(ctx, "type");
                            Formulae.Type type = t.equals("growth") ? Formulae.Type.GROWTH : t.equals("light") ? Formulae.Type.LIGHT : null;
                            return type != null && circle(ctx.getSource().getPlayerOrException(), type) ? 1 : 0;
                        }))));
        event.getDispatcher().register(Commands.literal("renatus_crystal")
                .then(Commands.argument("message", StringArgumentType.greedyString())
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            ItemStack crystal = player.getMainHandItem().is(ArtificeItems.PAIR_CRYSTAL.get()) ? player.getMainHandItem()
                                    : player.getOffhandItem().is(ArtificeItems.PAIR_CRYSTAL.get()) ? player.getOffhandItem() : ItemStack.EMPTY;
                            if (crystal.isEmpty()) {
                                say(player, "対の水晶を手に持ってください");
                                return 0;
                            }
                            DeviceData d = DeviceItem.data(crystal);
                            if (d.charges() <= 0) {
                                say(player, "水晶の魔素が尽きている");
                                return 0;
                            }
                            if (DeviceItem.call(player, crystal, StringArgumentType.getString(ctx, "message"))) {
                                DeviceItem.setData(crystal, d.withCharges(d.charges() - 1));
                                return 1;
                            }
                            return 0;
                        })));
    }
}
