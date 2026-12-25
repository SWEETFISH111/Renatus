package io.github.seel110.race;

import io.github.seel110.network.HunterPayloads;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Parrot;
import net.minecraft.world.entity.monster.Enemy;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;

/**
 * 魔女の使い魔（黒猫・カラス・フクロウ）。味方のモブ（Minions）として連れて歩く。
 * 倒れても死なない：使い魔は魔女の一部なので、一夜明けると（倒れた次の夜明け。ベッドで夜を越せばすぐ）ただで戻ってくる。
 */
public final class Familiars {
    public static final String KIND = "familiar";
    private static final int FOREVER = Integer.MAX_VALUE / 4;

    private Familiars() {
    }

    static int wanted(ServerPlayer player) {
        return RaceMechanics.race(player).filter(r -> r.has("familiar")).map(r -> (int) r.param("familiars", 1)).orElse(0);
    }

    public static List<Mob> of(ServerPlayer player) {
        return Minions.of(player, KIND);
    }

    static void ensure(ServerPlayer player) {
        String type = Evo.body(player).meta("familiar");
        if (type.isEmpty()) {
            return;
        }
        // 倒れた使い魔は、夜が明けるまで戻らない（使い魔は魔女の一部。魔素で無理に呼び戻さない）
        if (Evo.body(player).num("familiar_lost") > 0) {
            return;
        }
        int missing = wanted(player) - of(player).size();
        for (int i = 0; i < missing; i++) {
            summon(player, type);
        }
    }

    private static void summon(ServerPlayer player, String type) {
        String name = switch (type) {
            case "crow" -> "カラス";
            case "owl" -> "フクロウ";
            default -> "黒猫";
        };
        Mob mob = type.equals("cat") ? Minions.summon(player, EntityType.CAT, KIND, name, FOREVER, 1.0)
                : Minions.summon(player, EntityType.PARROT, KIND, name, FOREVER, 1.0);
        if (mob instanceof net.minecraft.world.entity.animal.Cat cat) {
            cat.setVariant(player.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.CAT_VARIANT)
                    .getHolderOrThrow(net.minecraft.world.entity.animal.CatVariant.ALL_BLACK));
            cat.tame(player);
        }
        if (mob instanceof Parrot parrot) {
            parrot.setVariant(type.equals("owl") ? Parrot.Variant.YELLOW_BLUE : Parrot.Variant.GRAY);
            parrot.tame(player);
        }
        if (mob != null) {
            float boost = (float) RaceMechanics.param(player, "familiar_hp", 0);
            if (boost > 0) {
                var hp = mob.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH);
                if (hp != null) {
                    hp.setBaseValue(hp.getBaseValue() + boost);
                    mob.setHealth(mob.getMaxHealth());
                }
            }
        }
    }

    /** ゲームの何日目か（夜を越えると増える。ベッドで夜を飛ばしても増える） */
    private static long day(ServerPlayer player) {
        return Math.floorDiv(player.serverLevel().getDayTime(), 24000L);
    }

    /** 昼か（夜明けから日暮れまで） */
    private static boolean daytime(ServerPlayer player) {
        return Math.floorMod(player.serverLevel().getDayTime(), 24000L) < 12000L;
    }

    /**
     * 毎秒：倒れた使い魔は、一夜明けたら（倒れた次の夜明け。ベッドで夜を越したらすぐ）ただで戻る（2026-12-25）。
     * 倒れていないのに足りない（ログインし直したときなど）ときは、すぐ呼ぶ。結びの魔女は、使い魔の見たものがいつも分かる
     */
    static void everySecond(ServerPlayer player, Race race) {
        if (!race.has("familiar") || player.tickCount % 20 != 0) {
            return;
        }
        EvoBody body = Evo.body(player);
        if (body.num("familiar_lost") > 0) {
            if (day(player) > (long) body.num("familiar_lost_day") && daytime(player)) {
                Evo.update(player, b -> b.withNum("familiar_lost", 0));
                ensure(player);
                player.displayClientMessage(Component.literal("夜が明けた。使い魔が戻ってきた").withStyle(ChatFormatting.LIGHT_PURPLE), false);
            }
        } else if (player.tickCount % 100 == 0 && of(player).size() < wanted(player)) {
            ensure(player);
        }
        if (race.has("familiar_link") && player.tickCount % 100 == 0) {
            sight(player, 100);
        }
    }

    /** 使い魔の目：使い魔のまわりの敵が、自分にだけ光って見える */
    public static int sight(ServerPlayer player, int ticks) {
        int found = 0;
        for (Mob familiar : of(player)) {
            for (LivingEntity e : familiar.level().getEntitiesOfClass(LivingEntity.class, familiar.getBoundingBox().inflate(20),
                    e -> e instanceof Enemy || e instanceof ServerPlayer p && p != player && !io.github.seel110.party.Party.isAlly(player, p))) {
                PacketDistributor.sendToPlayer(player, new HunterPayloads.Highlight(e.getId(), ChatFormatting.LIGHT_PURPLE.getId(), ticks));
                found++;
            }
        }
        return found;
    }

    /** 使い魔が倒れたとき：結びつきの深い魔女は魔素を失う */
    static void onFamiliarDeath(Mob familiar) {
        if (!(familiar.level().getPlayerByUUID(Minions.ownerOf(familiar)) instanceof ServerPlayer owner)) {
            return;
        }
        long lostDay = day(owner);
        Evo.update(owner, b -> b.withNum("familiar_lost_at", owner.serverLevel().getGameTime())
                .withNum("familiar_lost", 1).withNum("familiar_lost_day", lostDay));
        double pain = RaceMechanics.param(owner, "familiar_pain", 5);
        Mana.set(owner, Math.max(0, Mana.current(owner) - pain));
        owner.displayClientMessage(Component.literal("使い魔が倒れた。夜が明ければ、また戻ってくる").withStyle(ChatFormatting.GRAY), false);
    }
}
