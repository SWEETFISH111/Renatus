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
 * プレイヤー1人分のRenatusのデータ。肉体・魂・技能をまとめて持つ。
 * record なので中身は書き換えられない。変えるときは with〜 で新しいものを作り、
 * Profiles.update(entity, p -> p.with〜(...)) で差し替える。
 *
 * @param body     肉体（転生でリセット）
 * @param soul     魂（転生しても残る）
 * @param skills   所持技能のIDリスト。肉体に付くか魂に付くかは技能の定義側に持たせる（設計メモ 2章）
 * @param skillBar 技能バーの割り当て（"0"〜"3" → 技能ID）。空いている枠は入っていない
 * @param ailments かかっている不調（不調ID → 状態）。肉体側の不調は死ぬと治り、魂の病気は転生しても残る
 */
public record PlayerProfile(BodyData body, SoulData soul, List<ResourceLocation> skills,
                            Map<String, ResourceLocation> skillBar,
                            Map<ResourceLocation, io.github.seel110.ailment.AilmentInstance> ailments) {

    /** 技能バーの枠の数（Z・X・C・Vキー）。1ページ分 */
    public static final int SKILL_BAR_SIZE = 4;
    /**
     * 技能バーのページ（プリセット）の数（2026-12-25。仮）。保存は skill_bar の "ページ×4＋枠" 番目。
     * 1ページ目は前と同じ "0"〜"3" なので、前のセーブはそのまま1ページ目になる
     */
    public static final int SKILL_BAR_PAGES = 7; // 2026-12-30 ちびちゃん：4→7
    /** 技能バーの枠の数（全ページ） */
    public static final int SKILL_BAR_TOTAL = SKILL_BAR_SIZE * SKILL_BAR_PAGES;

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

    /** 技能を手放す（技能バーからも外す） */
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

    private static int parseSlot(String key) {
        try {
            return Integer.parseInt(key);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** 技能バーの slot 番目（ページ×4＋枠）に入っている技能 */
    public Optional<ResourceLocation> skillInSlot(int slot) {
        return Optional.ofNullable(skillBar.get(String.valueOf(slot)));
    }

    /**
     * 技能バーの slot 番目（ページ×4＋枠）に技能を入れる（空なら外す）。
     * 同じページの別の枠に同じ技能があれば、そちらは外す（ほかのページには同じ技能を置ける）
     */
    public PlayerProfile withSlot(int slot, Optional<ResourceLocation> skillId) {
        if (slot < 0 || slot >= SKILL_BAR_TOTAL) {
            return this;
        }
        Map<String, ResourceLocation> map = new HashMap<>(skillBar);
        int page = slot / SKILL_BAR_SIZE;
        skillId.ifPresent(id -> map.entrySet().removeIf(e -> id.equals(e.getValue())
                && parseSlot(e.getKey()) / SKILL_BAR_SIZE == page));
        if (skillId.isPresent()) {
            map.put(String.valueOf(slot), skillId.get());
        } else {
            map.remove(String.valueOf(slot));
        }
        return new PlayerProfile(body, soul, skills, Map.copyOf(map), ailments);
    }

    /**
     * 転生：肉体をまっさらにし、魂の転生回数を1増やす。
     * 職業の技能ツリーで覚えた技能は魂に付く扱い。転生しても、職業を変えても使える（ちびちゃんの決定）。
     * 技能バーの割り当ても残す。
     */
    public PlayerProfile reincarnate() {
        // 肉体に付く技能は転生で消える。魂に付く技能（職業・ユニーク・アルティメット）は残る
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
