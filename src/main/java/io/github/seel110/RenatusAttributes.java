package io.github.seel110;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.ai.attributes.RangedAttribute;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import net.minecraft.world.entity.ai.attributes.Attribute;
import io.github.seel110.resistance.ResistanceType;
import java.util.EnumMap;
import java.util.Map;

public class RenatusAttributes {
    public static final DeferredRegister<Attribute> ATTRIBUTES = DeferredRegister.create(Registries.ATTRIBUTE, Renatus.MODID);

    // 最大魔素量
    public static final DeferredHolder<Attribute, Attribute> MAX_MANA =
            ATTRIBUTES.register("max_mana", () -> new RangedAttribute(
                    "attribute.renatus.max_mana", // 翻訳キー
                    20.0,                        // 初期値
                    0.0,                          // 最小値
                    1_000_000_000.0                   // 最大値（実質上限なし）
            ).setSyncable(true));                 // クライアントにも自動で送る

    //魔力
    public static final DeferredHolder<Attribute, Attribute>MAGIC_POWER =
            ATTRIBUTES.register("magic_power", () -> new RangedAttribute(
                    "attribute.renatus.magic_power",
                    1.0,
                    0.0,
                    1_000_000_000.0
            ).setSyncable(true));
    // 魔素のリジェネ量（1秒あたりの回復量）
    public static final DeferredHolder<Attribute, Attribute> MANA_REGEN =
            ATTRIBUTES.register("mana_regen", () -> new RangedAttribute(
                    "attribute.renatus.mana_regen",
                    1.0,
                    0.0,
                    1_000_000_000.0
            ).setSyncable(true));

    // 薬学の腕：作った薬を使うときの強さの上乗せ（壁で頭打ち）
    public static final DeferredHolder<Attribute, Attribute> MEDICINE_POWER =
            ATTRIBUTES.register("medicine_power", () -> new RangedAttribute(
                    "attribute.renatus.medicine_power", 0.0, 0.0, 10.0).setSyncable(true));

    // 外科の腕：包帯・添え木などの手当ての点数の上乗せ（壁で頭打ち）
    public static final DeferredHolder<Attribute, Attribute> SURGERY_POWER =
            ATTRIBUTES.register("surgery_power", () -> new RangedAttribute(
                    "attribute.renatus.surgery_power", 0.0, 0.0, 10.0).setSyncable(true));

    // 魔素譲渡の効率：渡した魔素のうち、相手に届く割合（そのままだと半分。技能で上がる）
    public static final DeferredHolder<Attribute, Attribute> MANA_TRANSFER =
            ATTRIBUTES.register("mana_transfer_efficiency", () -> new RangedAttribute(
                    "attribute.renatus.mana_transfer_efficiency", 0.5, 0.0, 1.0).setSyncable(true));

    // 耐性：種類ごとのAttributeをまとめて持つ表
    public static final Map<ResistanceType, DeferredHolder<Attribute, Attribute>> RESISTANCES =
            new EnumMap<>(ResistanceType.class);

    static {
        for (ResistanceType type : ResistanceType.values()) {
            String name = type.attributeName();
            RESISTANCES.put(type, ATTRIBUTES.register(name, () -> new RangedAttribute(
                    "attribute.renatus." + name,
                    0.0,   // 初期値：耐性なし
                    -3.0,  // 最小値：弱点 −3
                    10.0   // 最大値：無効の段階
            ).setSyncable(true)));
        }
    }

    // 攻撃点：ダメージ系の属性ごとに、本人が出せる攻撃点（0〜10）。
    // ダメージの種類の攻撃点と比べて高い方が使われ、壁（関連技能による上限）で頭打ちになる。
    // 職業のノード・種族・装備（アイテムのattribute modifier）から上げられる。
    public static final Map<ResistanceType, DeferredHolder<Attribute, Attribute>> ATTACK_POINTS =
            new EnumMap<>(ResistanceType.class);

    static {
        for (ResistanceType type : ResistanceType.values()) {
            if (!type.hasAttackPoint()) {
                continue;
            }
            String name = type.attackAttributeName();
            ATTACK_POINTS.put(type, ATTRIBUTES.register(name, () -> new RangedAttribute(
                    "attribute.renatus." + name,
                    0.0,
                    0.0,
                    10.0
            ).setSyncable(true)));
        }
    }
}