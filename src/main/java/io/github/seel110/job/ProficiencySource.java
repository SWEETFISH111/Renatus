package io.github.seel110.job;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryCodecs;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

import java.util.Optional;

/**
 * 職業の熟練度が上がる行動の定義。職業のJSONの "proficiency" に並べる。
 *
 * <pre>
 * { "action": "attack", "items": "#minecraft:swords", "amount": 1 }        剣で攻撃を当てる
 * { "action": "kill", "entities": "#renatus:animals", "amount": 5 }        動物を倒す
 * { "action": "break", "blocks": "#minecraft:logs", "amount": 2 }          原木を壊す
 * { "action": "use", "items": ["minecraft:goat_horn"], "amount": 1 }       アイテムを使う（右クリック）
 * { "action": "infuse", "items": "#renatus:staves", "amount": 1 }          杖に魔素を1注ぐ（魔法を覚えた後は半分のペース）
 * { "action": "cast", "amount": 5 }                                       魔法系技能を発動する
 * { "action": "treat", "amount": 5 }                                      治療が成功した（自分でも他人でも同じ）
 * { "action": "craft", "items": ["renatus:medicine"], "amount": 3 }       生産職：品物を作った（items は作ったもの）
 * { "action": "gather", "amount": 1 }                                     生産職：材料を採った（blocks は採ったもの）
 * { "action": "craft", "stations": ["alchemy"], "amount": 4 }             生産職：その作業場・営みでの仕事（stations は前方一致。下の一覧）
 * { "action": "skill", "amount": 2 }                                      技能を使った（魔法でないものも含む）
 * { "action": "block", "amount": 2 }                                      盾で攻撃を防いだ
 *
 * stations（作業の名前）：alchemy.decompose / extract / catalyst / purify / refine / transmute / golem / field、
 * smith.forge / reforge / sharpen / repair / smelt、artifice.polish / charge / engrave / device / circle / scroll、
 * cook.dish / fish / crop / smoke / dry / feast、brew.barrel / steep / distill、medicine.table / mortar
 * 仕事の大きさ（品質など）で amount が増える（1〜3倍ほど）。
 * </pre>
 *
 * items / entities / blocks は省略でき、省略したものは「何でもよい」として扱う。
 * "#" で始めるとタグ、そうでなければアイテムやブロックのIDのリスト（["minecraft:bow", ...]）。
 *
 * @param action   行動の種類
 * @param items    そのとき手に持っているアイテム（攻撃・撃破・使用）
 * @param entities 相手の種類（攻撃・撃破）
 * @param blocks   壊したブロック（破壊）
 * @param amount   1回あたりに上がる熟練度
 */
public record ProficiencySource(Action action,
                                Optional<HolderSet<Item>> items,
                                Optional<HolderSet<EntityType<?>>> entities,
                                Optional<HolderSet<Block>> blocks,
                                int amount,
                                Optional<java.util.List<String>> stations) {

    public static final Codec<ProficiencySource> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Action.CODEC.fieldOf("action").forGetter(ProficiencySource::action),
            RegistryCodecs.homogeneousList(Registries.ITEM).optionalFieldOf("items").forGetter(ProficiencySource::items),
            RegistryCodecs.homogeneousList(Registries.ENTITY_TYPE).optionalFieldOf("entities").forGetter(ProficiencySource::entities),
            RegistryCodecs.homogeneousList(Registries.BLOCK).optionalFieldOf("blocks").forGetter(ProficiencySource::blocks),
            Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("amount", 1).forGetter(ProficiencySource::amount),
            Codec.STRING.listOf().optionalFieldOf("stations").forGetter(ProficiencySource::stations)
    ).apply(instance, ProficiencySource::new));

    public enum Action implements StringRepresentable {
        ATTACK("attack"),
        KILL("kill"),
        BREAK("break"),
        USE("use"),
        CAST("cast"),
        /** 杖に魔素を注いだ（StaffItem。右クリック長押し） */
        INFUSE("infuse"),
        /** 治療が成功した（薬・包帯などの手当て・回復魔法。自分を治しても他人を治しても同じ） */
        TREAT("treat"),
        /** 生産職：作業台で品物を作った（調合台で薬を作る、など）。items は作ったもの */
        CRAFT("craft"),
        /** 生産職：材料を採った（薬草を摘む、など）。blocks は採ったもの */
        GATHER("gather"),
        /** 技能を使った（魔法でないものも含めて、すべての技能） */
        SKILL("skill"),
        /** 盾で攻撃を防いだ */
        BLOCK("block");

        public static final Codec<Action> CODEC = StringRepresentable.fromEnum(Action::values);

        private final String name;

        Action(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    /** 持っているアイテムと相手の種類が条件に合うか（攻撃・撃破・使用） */
    public boolean matches(ItemStack held, Optional<Holder<EntityType<?>>> target) {
        if (items.isPresent() && !items.get().contains(held.getItemHolder())) {
            return false;
        }
        if (entities.isPresent() && (target.isEmpty() || !entities.get().contains(target.get()))) {
            return false;
        }
        return true;
    }

    /**
     * 生産の仕事が条件に合うか。
     * stations があれば、作業の名前がどれかで始まること。items があれば、作ったものが含まれること。
     * どちらもなければ何でもよい（ただし、作業の名前つきの仕事は stations を書いた定義にだけ数える。
     * 昔からの「作ったもの」だけの定義では、作ったものが items に入っているときだけ数える）
     */
    public boolean matchesWork(String station, ItemStack made) {
        if (stations.isPresent()) {
            boolean ok = false;
            for (String prefix : stations.get()) {
                if (station.equals(prefix) || station.startsWith(prefix + ".")) {
                    ok = true;
                    break;
                }
            }
            if (!ok) {
                return false;
            }
            return items.isEmpty() || (!made.isEmpty() && items.get().contains(made.getItemHolder()));
        }
        if (items.isPresent()) {
            return !made.isEmpty() && items.get().contains(made.getItemHolder());
        }
        // 作業の名前も作ったものも指定のない定義（医師の「作る」など）は、作業の名前のない仕事だけ
        return station.isEmpty();
    }

    /** 壊したブロックが条件に合うか（破壊） */
    public boolean matchesBlock(ItemStack held, Holder<Block> block) {
        if (items.isPresent() && !items.get().contains(held.getItemHolder())) {
            return false;
        }
        return blocks.isEmpty() || blocks.get().contains(block);
    }
}
