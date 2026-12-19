package io.github.seel110.profile;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * プレイヤー1人分のRenatusのデータ。肉体・魂・スキルをまとめて持つ。
 * record なので中身は書き換えられない。変えるときは with〜 で新しいものを作り、
 * player.setData(RenatusAttachments.PROFILE, 新しいprofile) で差し替える。
 *
 * @param body   肉体（転生でリセット）
 * @param soul   魂（転生しても残る）
 * @param skills 所持スキルのIDリスト。肉体に付くか魂に付くかはスキルの定義側に持たせる（設計メモ 2章）
 */
public record PlayerProfile(BodyData body, SoulData soul, List<ResourceLocation> skills) {

    public static final PlayerProfile EMPTY = new PlayerProfile(BodyData.EMPTY, SoulData.EMPTY, List.of());

    public static final Codec<PlayerProfile> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BodyData.CODEC.optionalFieldOf("body", BodyData.EMPTY).forGetter(PlayerProfile::body),
            SoulData.CODEC.optionalFieldOf("soul", SoulData.EMPTY).forGetter(PlayerProfile::soul),
            ResourceLocation.CODEC.listOf().optionalFieldOf("skills", List.of()).forGetter(PlayerProfile::skills)
    ).apply(instance, PlayerProfile::new));

    public PlayerProfile withBody(BodyData newBody) {
        return new PlayerProfile(newBody, soul, skills);
    }

    public PlayerProfile withSoul(SoulData newSoul) {
        return new PlayerProfile(body, newSoul, skills);
    }

    public PlayerProfile withSkill(ResourceLocation skillId) {
        if (skills.contains(skillId)) {
            return this;
        }
        List<ResourceLocation> list = new ArrayList<>(skills);
        list.add(skillId);
        return new PlayerProfile(body, soul, List.copyOf(list));
    }

    /**
     * 転生：肉体をまっさらにし、魂の転生回数を1増やす。
     * スキルは、スキルの定義ができるまでは「全部残す」。定義ができたら、肉体に付くスキルだけを外す処理をここに足す。
     * 職業のスキルツリーで覚えたスキルは魂に付く扱い。転生しても、職業を変えても使える（ちびちゃんの決定）。
     */
    public PlayerProfile reincarnate() {
        return new PlayerProfile(BodyData.EMPTY, soul.withOneMoreReincarnation(), skills);
    }
}
