package io.github.seel110.artifice;

import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.magic.MagicElement;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TridentItem;

import java.util.Optional;

/**
 * 刻印の種類（design/renatus-engravings.md の18種）。刻印の ID は {@link Engraving#element()} にそのまま入る
 * （前からある「属性の守り」は属性の ID、「すべての魔法」は magic、断魔は dispel のまま。古いセーブはそのまま読める）。
 * 属性の刃は blade_属性。
 *
 * 強さの出どころ（ちびちゃん：武器＝刻んだ人の攻撃点、防具＝刻んだ人の耐性）：
 * - ATTACK：刻んだ人の攻撃点（type が null なら、いちばん高い魔法の属性の攻撃点）
 * - RESIST：刻んだ人の耐性（type が null なら、いちばん高い魔法の属性の耐性）
 * - EITHER：武器なら物理の攻撃点、防具・盾なら物理の耐性、ほかの品は高いほう
 */
public enum EngravingKind {
    SHARP("sharp", "鋭さ", Target.WEAPON, Source.ATTACK, ResistanceType.PHYSICAL, "engrave"),
    HARD("hard", "堅さ", Target.ARMOR, Source.RESIST, ResistanceType.PHYSICAL, "engrave"),
    /** 魔弱め：前からある「すべての魔法」の刻印（ID は magic のまま） */
    MAGIC_WARD(Engravings.ALL_MAGIC, "魔弱め", Target.GUARD, Source.RESIST, null, "engrave"),
    DURABLE("durable", "長持ち", Target.ANY, Source.EITHER, ResistanceType.PHYSICAL, "engrave"),
    /** 属性の守り（前からあるもの。ID は属性の ID） */
    ELEMENT_GUARD("", "守り", Target.GUARD, Source.RESIST, null, "engrave"),
    MANA_SPRING("mana_spring", "湧魔", Target.ARMOR, Source.RESIST, null, "double_engraving"),
    ELEMENT_BLADE("blade_", "刃", Target.WEAPON, Source.ATTACK, null, "dispel_engraving"),
    DISPEL(Engravings.DISPEL, "断魔", Target.WEAPON, Source.ATTACK, null, "dispel_engraving"),
    SPEED("speed", "速さ", Target.FEET, Source.RESIST, ResistanceType.PHYSICAL, "fine_lines"),
    SPRING("spring", "跳ね", Target.FEET, Source.RESIST, ResistanceType.PHYSICAL, "fine_lines"),
    DRAIN("drain", "吸魔", Target.WEAPON, Source.ATTACK, null, "dispel_engraving"),
    WARD("ward", "守り（盾）", Target.SHIELD, Source.RESIST, null, "dispel_engraving"),
    SEAL("seal", "封魔", Target.GEAR, Source.EITHER, ResistanceType.PHYSICAL, "sealing_engraving"),
    SILENT("silent", "静けさ", Target.QUIET, Source.RESIST, ResistanceType.PHYSICAL, "fine_lines"),
    LIGHT("light", "灯り", Target.HEAD, Source.RESIST, null, "fine_lines"),
    RETURN("return", "帰り", Target.THROWN, Source.ATTACK, ResistanceType.PHYSICAL, "double_engraving"),
    HEAL("heal", "癒し", Target.CHEST, Source.RESIST, ResistanceType.PHYSICAL, "double_engraving"),
    SOUL_BIND("soul_bind", "魂留め", Target.ANY, Source.EITHER, ResistanceType.PHYSICAL, "deep_carving"),
    /**
     * 聖具・魔具・系統縛り（2026-12-27 ちびちゃん。design/renatus-engravings-bound.md）。
     * 聖具・魔具：刻んだ人の聖（魔）の攻撃点。持つ人の聖（魔）の攻撃点と耐性の高いほうが届かないと、持っているだけで傷つく。
     * 系統縛り：bound_〈系統〉。強さは刻んだ人の魂の格（格で比べる）
     */
    HOLY_RELIC("holy_relic", "聖具", Target.GEAR, Source.ATTACK, ResistanceType.HOLY, "dispel_engraving"),
    DEMON_RELIC("demon_relic", "魔具", Target.GEAR, Source.ATTACK, ResistanceType.DEMONIC, "dispel_engraving"),
    BOUND("bound_", "系統縛り", Target.GEAR, Source.EITHER, ResistanceType.PHYSICAL, "deep_carving"),
    // 2027-01-02：魔素の仕掛け（design/renatus-engravings-v2.md）
    CRUMBLE("crumble", "崩魔", Target.WEAPON, Source.ATTACK, null, "dispel_engraving"),
    WOUND_EAT("wound_eat", "傷喰い", Target.WEAPON, Source.ATTACK, null, "dispel_engraving"),
    SPELL_EAT("spell_eat", "術喰い", Target.WEAPON, Source.ATTACK, null, "dispel_engraving"),
    MANA_RETURN("mana_return", "魔返し", Target.SHIELD, Source.RESIST, null, "dispel_engraving"),
    BIND("bind", "結び", Target.ARMOR, Source.RESIST, null, "double_engraving"),
    STORE("store", "蓄魔", Target.GEAR, Source.EITHER, null, "engrave");

    /** 鍛冶の性質へ移った（体の延長）。新しくは刻めない。前に刻んだものは効き続ける */
    public boolean moved() {
        return this == SHARP || this == HARD || this == DURABLE || this == SPEED || this == SPRING || this == HEAL || this == RETURN;
    }

    public enum Target { WEAPON, ARMOR, GUARD, SHIELD, FEET, HEAD, CHEST, QUIET, THROWN, GEAR, ANY }

    public enum Source { ATTACK, RESIST, EITHER }

    public final String id;
    public final String label;
    public final Target target;
    public final Source source;
    /** 強さを測る種類（null＝いちばん高い魔法の属性、または属性つきの刻印ならその属性） */
    public final ResistanceType type;
    /** 刻むのに要る魔道具師のマス */
    public final String node;

    EngravingKind(String id, String label, Target target, Source source, ResistanceType type, String node) {
        this.id = id;
        this.label = label;
        this.target = target;
        this.source = source;
        this.type = type;
        this.node = node;
    }

    /** 刻印の ID から種類と属性を引く（属性つきでなければ属性は空） */
    public static Optional<EngravingKind> of(String id) {
        if (id.startsWith(ELEMENT_BLADE.id)) {
            return MagicElement.byId(id.substring(ELEMENT_BLADE.id.length())).isPresent() ? Optional.of(ELEMENT_BLADE) : Optional.empty();
        }
        if (id.startsWith(BOUND.id)) {
            return id.length() > BOUND.id.length() ? Optional.of(BOUND) : Optional.empty();
        }
        if (Engravings.ELEMENTS.contains(id)) {
            return Optional.of(ELEMENT_GUARD);
        }
        for (EngravingKind k : values()) {
            if (k != ELEMENT_GUARD && k != ELEMENT_BLADE && k != BOUND && k.id.equals(id)) {
                return Optional.of(k);
            }
        }
        return Optional.empty();
    }

    /** 属性つきの刻印の属性（blade_fire → fire、fire → fire） */
    public static Optional<MagicElement> element(String id) {
        if (id.startsWith(ELEMENT_BLADE.id)) {
            return MagicElement.byId(id.substring(ELEMENT_BLADE.id.length()));
        }
        return Engravings.ELEMENTS.contains(id) ? MagicElement.byId(id) : Optional.empty();
    }

    /** この品に刻めるか */
    public boolean fits(ItemStack stack) {
        if (stack.isEmpty() || stack.is(Items.BOOK) || Stones.is(stack)) {
            return false;
        }
        EquipmentSlot slot = stack.getItem() instanceof ArmorItem a ? a.getEquipmentSlot() : null;
        return switch (target) {
            case WEAPON -> Engravings.isWeapon(stack);
            case ARMOR -> Engravings.isArmor(stack);
            case GUARD -> Engravings.isArmor(stack) || Engravings.isShield(stack);
            case SHIELD -> Engravings.isShield(stack);
            case FEET -> slot == EquipmentSlot.FEET;
            case HEAD -> slot == EquipmentSlot.HEAD;
            case CHEST -> slot == EquipmentSlot.CHEST;
            case QUIET -> slot == EquipmentSlot.FEET || slot == EquipmentSlot.LEGS || slot == EquipmentSlot.CHEST;
            case THROWN -> stack.getItem() instanceof TridentItem;
            case GEAR -> Engravings.isWeapon(stack) || Engravings.isArmor(stack) || Engravings.isShield(stack);
            case ANY -> stack.isDamageableItem() || Engravings.isWeapon(stack) || Engravings.isArmor(stack);
        };
    }

    /** 刻む人の、この刻印の強さの元（攻撃点・耐性） */
    public int makerStat(LivingEntity maker, ItemStack stack, Optional<MagicElement> element) {
        ResistanceType t = element.map(e -> e.resistance).orElse(type);
        return switch (source) {
            case ATTACK -> t != null ? DamageCalculator.attackPoint(maker, t) : bestMagic(maker, true);
            case RESIST -> t != null ? Math.max(0, DamageCalculator.effectiveResistance(maker, t)) : bestMagic(maker, false);
            case EITHER -> {
                int atk = DamageCalculator.attackPoint(maker, ResistanceType.PHYSICAL);
                int res = Math.max(0, DamageCalculator.effectiveResistance(maker, ResistanceType.PHYSICAL));
                if (Engravings.isWeapon(stack)) {
                    yield atk;
                }
                if (Engravings.isArmor(stack) || Engravings.isShield(stack)) {
                    yield res;
                }
                yield Math.max(atk, res);
            }
        };
    }

    /** いちばん高い、魔法の属性の攻撃点（または耐性） */
    public static int bestMagic(LivingEntity e, boolean attack) {
        int best = 0;
        for (String id : Engravings.ELEMENTS) {
            Optional<MagicElement> m = MagicElement.byId(id);
            if (m.isEmpty()) {
                continue;
            }
            int v = attack ? DamageCalculator.attackPoint(e, m.get().resistance)
                    : DamageCalculator.effectiveResistance(e, m.get().resistance);
            best = Math.max(best, v);
        }
        return best;
    }

    /** 見た目の名前（属性つきは「火の守り」「火の刃」） */
    public static String label(String id) {
        Optional<EngravingKind> k = of(id);
        if (k.isEmpty()) {
            return id;
        }
        Optional<MagicElement> e = element(id);
        if (e.isPresent()) {
            return e.get().label + "の" + k.get().label;
        }
        if (k.get() == BOUND) {
            return BoundRelics.lineageLabel(id.substring(BOUND.id.length())) + "の系統縛り";
        }
        return k.get().label;
    }
}
