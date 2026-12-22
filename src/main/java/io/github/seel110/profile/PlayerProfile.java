package io.github.seel110.profile;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * プレイヤー1人分のRenatusのデータ。肉体・魂・スキルをまとめて持つ。
 * record なので中身は書き換えられない。変えるときは with〜 で新しいものを作り、
 * Profiles.update(entity, p -> p.with〜(...)) で差し替える。
 *
 * @param body     肉体（転生でリセット）
 * @param soul     魂（転生しても残る）
 * @param skills   所持スキルのIDリスト。肉体に付くか魂に付くかはスキルの定義側に持たせる（設計メモ 2章）
 * @param skillBar スキルバーの割り当て（"0"〜"3" → スキルID）。空いている枠は入っていない
 * @param ailments かかっている不調（不調ID → 状態）。肉体側の不調は死ぬと治り、魂の病気は転生しても残る
 */
public record PlayerProfile(BodyData body, SoulData soul, List<ResourceLocation> skills,
                            Map<String, ResourceLocation> skillBar,
                            Map<ResourceLocation, io.github.seel110.ailment.AilmentInstance> ailments) {

    /** スキルバーの枠の数（Z・X・C・Vキー） */
    public static final int SKILL_BAR_SIZE = 4;

    public static final PlayerProfile EMPTY = new PlayerProfile(BodyData.EMPTY, SoulData.EMPTY, List.of(), Map.of(), Map.of());

    public static final Codec<PlayerProfile> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BodyData.CODEC.optionalFieldOf("body", BodyData.EMPTY).forGetter(PlayerProfile::body),
            SoulData.CODEC.optionalFieldOf("soul", SoulData.EMPTY).forGetter(PlayerProfile::soul),
            ResourceLocation.CODEC.listOf().optionalFieldOf("skills", List.of()).forGetter(PlayerProfile::skills),
            Codec.unboundedMap(Codec.STRING, ResourceLocation.CODEC)
                    .optionalFieldOf("skill_bar", Map.of()).forGetter(PlayerProfile::skillBar),
            Codec.unboundedMap(ResourceLocation.CODEC, io.github.seel110.ailment.AilmentInstance.CODEC)
                    .optionalFieldOf("ailments", Map.of()).forGetter(PlayerProfile::ailments)
    ).apply(instance, PlayerProfile::new));

    public PlayerProfile withBody(BodyData newBody) {
        return new PlayerProfile(newBody, soul, skills, skillBar, ailments);
    }

    public PlayerProfile withSoul(SoulData newSoul) {
        return new PlayerProfile(body, newSoul, skills, skillBar, ailments);
    }

    public PlayerProfile withSkill(ResourceLocation skillId) {
        if (skills.contains(skillId)) {
            return this;
        }
        List<ResourceLocation> list = new ArrayList<>(skills);
        list.add(skillId);
        return new PlayerProfile(body, soul, List.copyOf(list), skillBar, ailments);
    }

    /** スキルを手放す（スキルバーからも外す） */
    public PlayerProfile withoutSkill(ResourceLocation skillId) {
        if (!skills.contains(skillId)) {
            return this;
        }
        List<ResourceLocation> list = new ArrayList<>(skills);
        list.remove(skillId);
        Map<String, ResourceLocation> bar = new HashMap<>(skillBar);
        bar.values().removeIf(skillId::equals);
        return new PlayerProfile(body, soul, List.copyOf(list), Map.copyOf(bar), ailments);
    }

    public PlayerProfile withAilments(Map<ResourceLocation, io.github.seel110.ailment.AilmentInstance> newAilments) {
        return new PlayerProfile(body, soul, skills, skillBar, Map.copyOf(newAilments));
    }

    /** スキルバーの slot 番目に入っているスキル */
    public Optional<ResourceLocation> skillInSlot(int slot) {
        return Optional.ofNullable(skillBar.get(String.valueOf(slot)));
    }

    /** スキルバーの slot 番目にスキルを入れる（空なら外す）。同じスキルが別の枠にあれば、そちらは外す */
    public PlayerProfile withSlot(int slot, Optional<ResourceLocation> skillId) {
        if (slot < 0 || slot >= SKILL_BAR_SIZE) {
            return this;
        }
        Map<String, ResourceLocation> map = new HashMap<>(skillBar);
        skillId.ifPresent(id -> map.values().removeIf(id::equals));
        if (skillId.isPresent()) {
            map.put(String.valueOf(slot), skillId.get());
        } else {
            map.remove(String.valueOf(slot));
        }
        return new PlayerProfile(body, soul, skills, Map.copyOf(map), ailments);
    }

    /**
     * 転生：肉体をまっさらにし、魂の転生回数を1増やす。
     * 職業のスキルツリーで覚えたスキルは魂に付く扱い。転生しても、職業を変えても使える（ちびちゃんの決定）。
     * スキルバーの割り当ても残す。
     */
    public PlayerProfile reincarnate() {
        // 肉体に付くスキルは転生で消える。魂に付くスキル（職業・ユニーク・アルティメット）は残る
        List<ResourceLocation> kept = skills.stream()
                .filter(id -> io.github.seel110.skill.Skills.get(id)
                        .map(skill -> skill.binding() == io.github.seel110.skill.Skill.Binding.SOUL)
                        .orElse(true))
                .toList();
        Map<String, ResourceLocation> bar = new HashMap<>(skillBar);
        bar.values().removeIf(id -> !kept.contains(id));
        // 不調：肉体側のものは肉体と一緒に消える。魂の病気は残る（ちびちゃんの決定）
        return new PlayerProfile(BodyData.EMPTY, soul.withOneMoreReincarnation(), kept, Map.copyOf(bar),
                io.github.seel110.ailment.Ailments.soulOnly(ailments));
    }
}
