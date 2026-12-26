package io.github.seel110.resistance;

import com.mojang.serialization.Codec;
import net.minecraft.util.StringRepresentable;

/**
 * Renatusの耐性の種類。
 * 耐性を増やしたいときは、ここに1行足すだけでAttributeの登録まで自動で行われる。
 */
public enum ResistanceType implements StringRepresentable {
    // ===== ダメージ系 =====
    PHYSICAL("physical", 0),   // 物理（ブロックへの埋まりによる窒息も含む）
    FIRE("fire", 0),           // 火
    WATER("water", 0),         // 水（氷・冷気を含む）
    WIND("wind", 0),           // 風
    LIGHTNING("lightning", 0), // 電流
    EARTH("earth", 0),         // 土
    HOLY("holy", 0),           // 聖
    DEMONIC("demonic", 0),     // 魔（邪）
    SPIRIT("spirit", 0),       // 精神（混乱・魅了・恐怖・睡眠もここを参照）
    LIGHT("light", 4),         // 光：もとの属性。生き物になじまない（道の果てにだけ手が届く。2026-12-25）
    DARK("dark", 4),           // 闇：もとの属性。生き物になじまない
    SPACE("space", 4),         // 空間：ユニークの領域から
    SOUL("soul", 8),           // 魂：アルティメットの領域から

    // ===== 状態異常系 =====
    POISON("poison", 0),       // 毒
    CORROSION("corrosion", 0), // 腐食
    PARALYSIS("paralysis", 0), // 麻痺
    DEBILITY("debility", 0),   // 衰弱（バニラの weakness と名前が被らないように debility）
    BLINDNESS("blindness", 0), // 盲目
    PAIN("pain", 0),           // 痛覚（のけぞり・ノックバック）
    DISEASE("disease", 0),     // 病気（病気の不調にかかりにくい。2026-12-27）
    CURSE("curse", 0);         // 呪い（呪印が重なりにくく、呪いのダメージが軽くなる。2026-12-27）

    /** JSONで "fire" のように書けるようにするためのCodec */
    public static final Codec<ResistanceType> CODEC = StringRepresentable.fromEnum(ResistanceType::values);

    private final String id;
    private final int minTier;

    ResistanceType(String id, int minTier) {
        this.id = id;
        this.minTier = minTier;
    }

    /** JSONなどで使う短い名前（例：fire） */
    public String id() {
        return id;
    }

    /** この耐性が取りうる最低の段階（空間は4、魂は8）。判定ロジックで使う */
    public int minTier() {
        return minTier;
    }

    /** ダメージ系の属性か（状態異常系でなければ true）。攻撃点を持つのはダメージ系だけ */
    public boolean isDamageType() {
        return ordinal() <= SOUL.ordinal();
    }

    /** 攻撃点を持つか（ダメージ系と、呪い。呪いの攻撃点は呪いのかかりやすさに使う。2026-12-27） */
    public boolean hasAttackPoint() {
        return isDamageType() || this == CURSE;
    }

    /** 攻撃点のAttributeとして登録するときの名前（例：attack_point_fire） */
    public String attackAttributeName() {
        return "attack_point_" + id;
    }

    /** Attributeとして登録するときの名前（例：resistance_fire） */
    public String attributeName() {
        return "resistance_" + id;
    }

    @Override
    public String getSerializedName() {
        return id;
    }
}
