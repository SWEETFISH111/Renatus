package io.github.seel110.death;

import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.SoulData;
import io.github.seel110.race.PastForms;
import io.github.seel110.race.Race;
import io.github.seel110.race.RenatusRegistries;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Registry;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 器が砕けたとき、その姿を失う（1.0.51。design/renatus-1.0.51-notes.md）。
 *
 * 魂の数え値に持つ：
 * - "lostform.&lt;種族ID&gt;" = 1：失った姿。転生で選べない
 * - "lostfrom.&lt;種族ID&gt;|&lt;進化元ID&gt;" = 1：失ったときにどの姿から来ていたか。その進化元からは、もう進化できない
 *
 * 取り戻し方：
 * - 刻印（魂がその姿にたどり着いた記録＝PastForms の "form.&lt;種族ID&gt;"）を、別の姿からの進化で刻み直す。失ったときの進化元とは別の進化元からなら進化でき、Lv1から取り戻す
 * - 刻み直す余地がない（1段目の姿・進化元が一つしかない姿）なら、「還魂の灯」の儀式で一つ取り戻す
 * - 選べる姿をすべて失ったら、魂まで失う転生（ハードコアと同じ）
 */
public final class FormLoss {

    public static final String LOST = "lostform.";
    public static final String LOST_FROM = "lostfrom.";

    private FormLoss() {
    }

    public static boolean isLost(SoulData soul, ResourceLocation id) {
        return soul.counter(LOST + id) > 0;
    }

    public static boolean isLost(LivingEntity entity, ResourceLocation id) {
        return isLost(Profiles.get(entity).soul(), id);
    }

    /** その進化元からは、この姿へもう進化できないか */
    public static boolean blockedFrom(SoulData soul, ResourceLocation target, ResourceLocation parent) {
        return isLost(soul, target) && parent != null && soul.counter(LOST_FROM + target + "|" + parent) > 0;
    }

    /** 失った姿（名前順） */
    public static List<ResourceLocation> lost(SoulData soul) {
        List<ResourceLocation> out = new ArrayList<>();
        soul.counters().forEach((k, v) -> {
            if (k.startsWith(LOST) && v > 0) {
                ResourceLocation id = ResourceLocation.tryParse(k.substring(LOST.length()));
                if (id != null) {
                    out.add(id);
                }
            }
        });
        out.sort(java.util.Comparator.comparing(ResourceLocation::toString));
        return out;
    }

    /** 刻み直す余地があるか：失ったときの進化元とは別の進化元が、種族の表にある */
    public static boolean reclaimableByMark(Registry<Race> registry, SoulData soul, ResourceLocation target) {
        for (var e : registry.entrySet()) {
            ResourceLocation parent = e.getKey().location();
            if (e.getValue().evolutions().stream().anyMatch(ev -> ev.target().equals(target))
                    && soul.counter(LOST_FROM + target + "|" + parent) <= 0) {
                return true;
            }
        }
        return false;
    }

    public static SoulData withRestored(SoulData soul, ResourceLocation id) {
        soul = soul.withCounter(LOST + id, 0);
        String prefix = LOST_FROM + id + "|";
        for (String key : List.copyOf(soul.counters().keySet())) {
            if (key.startsWith(prefix)) {
                soul = soul.withCounter(key, 0);
            }
        }
        return soul;
    }

    /** 進化で失った姿にたどり着き直した：刻印が刻み直され、選べるように戻る（Lv1から） */
    public static void onReached(ServerPlayer player, ResourceLocation id) {
        if (!isLost(player, id)) {
            return;
        }
        Profiles.update(player, p -> p.withSoul(withRestored(p.soul(), id)));
        player.sendSystemMessage(Component.literal("《失った姿の刻印が、別の道から刻み直された。「").withStyle(ChatFormatting.LIGHT_PURPLE)
                .append(name(id)).append("」をまた選べる》"));
    }

    /** 儀式（還魂の灯）で取り戻す */
    public static boolean restore(ServerPlayer player, ResourceLocation id) {
        if (!isLost(player, id)) {
            return false;
        }
        Profiles.update(player, p -> p.withSoul(withRestored(p.soul(), id)));
        return true;
    }

    /**
     * 今の姿を失う。その姿のレベル・伸び・振り分けポイント・器の型を消し、失った姿として覚える。ひびは消える。
     * 進化の途中の姿なら、その姿だけ（前の段の姿はそのまま）。
     * @return 失った姿（姿がなければ空）
     */
    public static Optional<ResourceLocation> loseCurrent(ServerPlayer player) {
        Optional<ResourceLocation> current = Profiles.get(player).body().race();
        if (current.isEmpty()) {
            return Optional.empty();
        }
        ResourceLocation id = current.get();
        Optional<Race> race = io.github.seel110.race.Evo.race(player, id);
        // 念のため今のレベルまで刻んでから消す（刻み忘れの分まで消すため）
        io.github.seel110.growth.Trained.bank(player, id, io.github.seel110.growth.Growth.level(player));
        final boolean[] refunded = {false};
        Profiles.update(player, p -> {
            SoulData soul = p.soul();
            int banked = (int) soul.counter(PastForms.LEVEL_PREFIX + id);
            if (race.isPresent() && banked > 0) {
                soul = soul.withCounterAdded("points.earned", -(double) race.get().freePointsPerLevel() * banked);
            }
            if (soul.counter("points.earned") < 0) {
                soul = soul.withCounter("points.earned", 0);
            }
            // この姿の伸びを全部消す（刻み直せば、Lv1からまた伸びる）
            String prefix = io.github.seel110.growth.Trained.FORM_PREFIX + id + "|";
            for (String key : List.copyOf(soul.counters().keySet())) {
                if (key.startsWith(prefix)) {
                    soul = soul.withCounter(key, 0);
                }
            }
            soul = soul.withCounter(PastForms.LEVEL_PREFIX + id, 0);
            // 使ったポイントがもらったポイントを超えたら、割り振りをすべて払い戻す（ポイントが負にならないように）
            if (soul.counter("points.spent") > soul.counter("points.earned")) {
                for (String k : List.copyOf(soul.counters().keySet())) {
                    if (k.startsWith("alloc.") || k.startsWith("allocfx.")) {
                        soul = soul.withCounter(k, 0);
                    }
                }
                soul = soul.withCounter("points.spent", 0);
                refunded[0] = true;
            }
            soul = io.github.seel110.job.FormTypes.cleared(soul, id);
            // 失った姿として覚える。どこから来ていたかも
            soul = soul.withCounter(LOST + id, 1);
            String pathPrefix = io.github.seel110.growth.Trained.PATH_PREFIX + id + "|";
            for (String key : List.copyOf(soul.counters().keySet())) {
                if (key.startsWith(pathPrefix) && soul.counter(key) > 0) {
                    soul = soul.withCounter(LOST_FROM + id + "|" + key.substring(pathPrefix.length()), 1);
                }
            }
            soul = soul.withCounterAdded("forms.lost", 1);
            return p.withSoul(soul).withBody(p.body().withCracks(0));
        });
        io.github.seel110.playlog.PlayLog.count(player, "death", "forms_lost", 1);
        player.sendSystemMessage(Component.literal("《器が砕け散った。「").withStyle(ChatFormatting.DARK_RED)
                .append(name(id)).append("」の姿が、魂からこぼれ落ちていく……》"));
        if (refunded[0]) {
            player.sendSystemMessage(Component.literal("《支えを失った割り振りが、手元に戻ってきた》").withStyle(ChatFormatting.GRAY));
        }
        return current;
    }

    /** まだ選べる姿が残っているか（選べる1段目の種族と、かつての姿のうち、失っていないもの） */
    public static boolean anySelectable(ServerPlayer player) {
        Registry<Race> registry = player.registryAccess().registryOrThrow(RenatusRegistries.RACE);
        SoulData soul = Profiles.get(player).soul();
        for (var e : registry.entrySet()) {
            ResourceLocation id = e.getKey().location();
            if (isLost(soul, id)) {
                continue;
            }
            if (e.getValue().selectable() || PastForms.has(soul, id)) {
                return true;
            }
        }
        return false;
    }

    public static Component name(ResourceLocation id) {
        return Component.translatable("race." + id.getNamespace() + "." + id.getPath());
    }
}
