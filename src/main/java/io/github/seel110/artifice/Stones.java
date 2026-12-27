package io.github.seel110.artifice;

import io.github.seel110.Renatus;
import io.github.seel110.hunter.HunterItems;
import io.github.seel110.monster.MobVariants;
import io.github.seel110.tree.Perks;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;

/**
 * 魔石の扱い。魔石は狩人の「魔石」（renatus:mana_stone）の品に、強さと魔素のデータを持たせたもの。
 *
 * 採れ方（仮）：
 * - モンスターを倒すと3%（狩人の部位の見極めで9%）。強さは倒した相手の最大HPで決まる（20以下＝屑、40以下＝小、100以下＝並、それより上＝大）
 * - 変異体・ボスは20%で「核の石」（狩人の大物の解体で確実）
 * - 狩人の珍しい部位で出る魔石も、相手の強さに合わせる
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Stones {

    private Stones() {
    }

    public static boolean is(ItemStack stack) {
        return stack.is(HunterItems.MANA_STONE.get());
    }

    public static StoneData get(ItemStack stack) {
        StoneData data = stack.get(ArtificeItems.MAGIC_STONE.get());
        return data == null ? StoneData.DEFAULT : data;
    }

    public static void set(ItemStack stack, StoneData data) {
        stack.set(ArtificeItems.MAGIC_STONE.get(), data);
    }

    public static ItemStack make(int tier) {
        ItemStack stack = new ItemStack(HunterItems.MANA_STONE.get());
        set(stack, StoneData.of(tier));
        return stack;
    }

    /** 落ちた魔石（倒した相手・狩人の部位・上位種の核・ユニーク）：はじめから魔素が満タン（2026-12-27 ちびちゃん） */
    public static ItemStack makeFull(int tier) {
        ItemStack stack = make(tier);
        StoneData d = get(stack);
        set(stack, d.withMana(d.capacity()));
        return stack;
    }

    /** 倒した相手の強さに合った魔石の強さ */
    public static int tierFor(LivingEntity creature) {
        if (MobVariants.of(creature).isPresent() || creature.getType().is(Tags.EntityTypes.BOSSES)
                || io.github.seel110.unique.Uniques.isUnique(creature)) {
            return 5;
        }
        float hp = creature.getMaxHealth();
        if (hp <= 20) {
            return 1;
        }
        if (hp <= 40) {
            return 2;
        }
        return hp <= 100 ? 3 : 4;
    }

    /** 狩人の珍しい部位で出る魔石 */
    public static ItemStack forCreature(LivingEntity creature) {
        return makeFull(Math.min(4, tierFor(creature)));
    }

    /** 魔石を使えるか：核の石は「核の石」のマスがいる */
    public static boolean canUse(ServerPlayer player, StoneData data) {
        return data.tier() < 5 || Perks.artificer(player, "core_stone");
    }

    /** 反対の手の魔石（なければ空） */
    public static ItemStack offhandStone(ServerPlayer player) {
        ItemStack off = player.getOffhandItem();
        return is(off) ? off : ItemStack.EMPTY;
    }

    @SubscribeEvent
    public static void onDrops(LivingDropsEvent event) {
        LivingEntity dead = event.getEntity();
        if (dead instanceof Player || !(dead instanceof Enemy) || !(event.getSource().getEntity() instanceof ServerPlayer player)) {
            return;
        }
        int tier = tierFor(dead);
        boolean drop;
        if (tier == 5) {
            drop = Perks.hunter(player, "big_game") || player.getRandom().nextFloat() < 0.2f;
        } else {
            drop = player.getRandom().nextFloat() < (Perks.hunter(player, "part_eye") ? 0.09f : 0.03f);
        }
        if (drop) {
            event.getDrops().add(new ItemEntity(dead.level(), dead.getX(), dead.getY(), dead.getZ(), make(tier)));
        }
    }
}
