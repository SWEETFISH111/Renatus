package io.github.seel110.artifice;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.magic.MagicElement;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.skill.Skill;
import io.github.seel110.smith.ForgeData;
import io.github.seel110.smith.SmithItems;
import io.github.seel110.spirit.Spirit;
import io.github.seel110.stats.Mana;
import io.github.seel110.tree.Perks;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TieredItem;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
import net.minecraft.resources.ResourceKey;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.event.ItemAttributeModifierEvent;
import net.neoforged.neoforge.event.VanillaGameEvent;
import net.neoforged.neoforge.event.enchanting.GetEnchantmentLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.living.LivingEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 刻印（design/renatus-engravings.md。18種は {@link EngravingKind}）。
 *
 * 枠（2026-12-27）：
 * - 品の枠の最大＝グレード。鍛冶師が打った品は質（粗・並1／良・上2／特3／極4）＋素材（ダイヤ+1・ネザライト+2）
 *   ＋刻印の器（鍛冶師のマス）+1。打っていない品は素材だけ（ダイヤ・トライデント2、ネザライト3、ほか1）。5まで
 * - 刻める数＝魔道具師の腕：1＋細い線・二重の刻印・深い彫り・封魔の刻印のマスごとに+1（5まで）。
 *   刻める数より多くは刻めない（ほかの人が刻んだ分も数える）。同じ刻印は刻み直し、擦り減ったものは上書きできる
 *
 * 強さ（ちびちゃん：武器＝刻んだ人の攻撃点、防具＝刻んだ人の耐性）：
 * - 強さ＝刻んだ人のその刻印の元（{@link EngravingKind#makerStat}）。ただし魔石が上限
 *   （屑1・小2・並3・大4、染めた属性と同じなら+1。核の石は上限なし）。いちばん低くても1
 * - 魔弱め（すべての魔法）は属性を選ばない分、1弱い
 * - 壁の向こうの人（攻撃点・耐性が4以上）が刻むと、壁の向こうの強さの刻印になる（持ち主の壁には縛られない）
 *
 * 強さ比べ（いつも）：
 * - 守り：入ってくる魔法の強さ（撃った人の攻撃点と、魔力×2の高い方）との差で軽くなる割合が決まる
 * - 鋭さ・属性の刃：相手の耐性との差（DamageCalculator.tierMultiplier）で上乗せが減る。壁の向こうの耐性には届かない
 * - 吸魔：相手の精神の耐性との差で戻る量が減る
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Engravings {

    public static final String ALL_MAGIC = "magic";
    public static final String DISPEL = "dispel";
    /** 刻める属性（「すべての魔法」と断魔のほか） */
    public static final List<String> ELEMENTS = List.of("fire", "water", "wind", "earth", "space", "lightning", "holy", "dark");
    public static final int MAX_SLOTS = 5;

    public static final TagKey<EntityType<?>> MAGICAL_BEINGS = TagKey.create(Registries.ENTITY_TYPE,
            ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "magical_beings"));

    private Engravings() {
    }

    public static List<Engraving> list(ItemStack stack) {
        List<Engraving> list = stack.get(ArtificeItems.ENGRAVINGS.get());
        return list == null ? List.of() : list;
    }

    public static void set(ItemStack stack, List<Engraving> list) {
        if (list.isEmpty()) {
            stack.remove(ArtificeItems.ENGRAVINGS.get());
        } else {
            stack.set(ArtificeItems.ENGRAVINGS.get(), List.copyOf(list));
        }
    }

    public static String label(String id) {
        if (ALL_MAGIC.equals(id)) {
            return "魔弱め（すべての魔法）";
        }
        return EngravingKind.label(id);
    }

    public static boolean isShield(ItemStack stack) {
        return stack.canPerformAction(ItemAbilities.SHIELD_BLOCK);
    }

    public static boolean isArmor(ItemStack stack) {
        return stack.getItem() instanceof ArmorItem;
    }

    /** 武器か（攻撃力を上げる品） */
    public static boolean isWeapon(ItemStack stack) {
        if (stack.isEmpty() || isArmor(stack) || isShield(stack)) {
            return false;
        }
        ItemAttributeModifiers mods = stack.getAttributeModifiers();
        return mods.modifiers().stream().anyMatch(e -> e.attribute().is(Attributes.ATTACK_DAMAGE));
    }

    // =====================================================================
    // 枠
    // =====================================================================

    /** 素材の段（1 ふつう・2 ダイヤ／トライデント・3 ネザライト） */
    public static int materialRank(ItemStack stack) {
        if (stack.getItem() instanceof TieredItem t) {
            if (t.getTier() == Tiers.NETHERITE) {
                return 3;
            }
            return t.getTier() == Tiers.DIAMOND ? 2 : 1;
        }
        if (stack.getItem() instanceof ArmorItem a) {
            if (a.getMaterial().is(ArmorMaterials.NETHERITE)) {
                return 3;
            }
            return a.getMaterial().is(ArmorMaterials.DIAMOND) ? 2 : 1;
        }
        return stack.getItem() instanceof TridentItem ? 2 : 1;
    }

    /** 品の刻印の枠の最大（グレード） */
    public static int maxSlots(ItemStack stack) {
        ForgeData data = stack.get(SmithItems.FORGED.get());
        int rank = materialRank(stack);
        if (data == null) {
            return rank;
        }
        int q = data.quality();
        int fromQuality = q <= 1 ? 1 : q <= 3 ? 2 : q == 4 ? 3 : 4;
        // 刻印の器（鍛冶師）：打ったときの枠が質より大きい
        int vessel = data.engraving() > data.quality() ? 1 : 0;
        return Math.min(MAX_SLOTS, fromQuality + (rank - 1) + vessel);
    }

    /** 魔道具師の腕で刻める数 */
    public static int skillSlots(LivingEntity maker) {
        int n = 1;
        for (String node : List.of("fine_lines", "double_engraving", "deep_carving", "sealing_engraving")) {
            if (Perks.artificer(maker, node)) {
                n++;
            }
        }
        return Math.min(MAX_SLOTS, n);
    }

    /** この人がこの品に刻める数 */
    public static int allowed(LivingEntity maker, ItemStack stack) {
        return Math.min(maxSlots(stack), skillSlots(maker));
    }

    /** 読み解きで消せる強さ：魔力×2（細い線で+1）。1〜5 */
    public static int reach(LivingEntity maker) {
        int r = (int) Math.round(Skill.magicPower(maker) * 2);
        if (Perks.artificer(maker, "fine_lines")) {
            r++;
        }
        return Math.max(1, Math.min(5, r));
    }

    /** 陣の強さの壁（Formulae が使う）：3。封魔の刻印のマスで4 */
    public static int wall(LivingEntity maker) {
        return DamageCalculator.WALL_COMMON + (Perks.artificer(maker, "sealing_engraving") ? 1 : 0);
    }

    // =====================================================================
    // 強さ
    // =====================================================================

    /** 魔石の上限：屑1・小2・並3・大4（染めた属性と同じなら+1）、核の石は上限なし */
    public static int stoneCap(StoneData stone, Optional<MagicElement> element) {
        if (stone.tier() >= StoneData.CORE_TIER) {
            return DamageCalculator.WALL_TOP;
        }
        boolean dyed = element.isPresent() && stone.element().map(element.get().id::equals).orElse(false);
        return stone.tier() + (dyed ? 1 : 0);
    }

    /** 刻むときの強さ */
    public static int strength(LivingEntity maker, ItemStack target, StoneData stone, String id) {
        Optional<EngravingKind> kind = EngravingKind.of(id);
        if (kind.isEmpty()) {
            return 1;
        }
        if (kind.get() == EngravingKind.BOUND) {
            // 系統縛りの強さは、刻んだ人の魂の格（魔石は関係ない）
            return Math.max(0, io.github.seel110.growth.Rank.of(maker));
        }
        Optional<MagicElement> element = EngravingKind.element(id);
        int s = Math.min(kind.get().makerStat(maker, target, element), stoneCap(stone, element));
        if (ALL_MAGIC.equals(id)) {
            s--;
        }
        return Math.max(1, s);
    }

    /** 品にある、擦り減っていないその刻印のうち一番強いもの */
    public static Optional<Engraving> find(ItemStack stack, String id) {
        Engraving best = null;
        for (Engraving e : list(stack)) {
            if (!e.worn() && e.element().equals(id) && (best == null || e.strength() > best.strength())) {
                best = e;
            }
        }
        return Optional.ofNullable(best);
    }

    public static int strengthOf(ItemStack stack, String id) {
        return find(stack, id).map(Engraving::strength).orElse(0);
    }

    /** 擦り減らす（その ID の一番強いもの） */
    public static void wear(ItemStack stack, String id, int amount) {
        List<Engraving> list = new ArrayList<>(list(stack));
        int best = -1;
        for (int i = 0; i < list.size(); i++) {
            Engraving e = list.get(i);
            if (!e.worn() && e.element().equals(id) && (best < 0 || e.strength() > list.get(best).strength())) {
                best = i;
            }
        }
        if (best >= 0) {
            Engraving e = list.get(best);
            list.set(best, pay(e, Math.max(1, e.deep() ? (amount + 1) / 2 : amount)));
            set(stack, list);
        }
    }

    private static void wear(ItemStack stack, int index, int amount, Engraving e) {
        List<Engraving> list = new ArrayList<>(list(stack));
        if (index >= list.size()) {
            return;
        }
        list.set(index, pay(e, amount));
        set(stack, list);
    }

    /** いま刻印を動かしている持ち主（2027-01-02：蓄えが尽きたら、持ち主の魔素を少し食って動き続ける） */
    static LivingEntity holder;

    /** 蓄え → 足りなければ持ち主の魔素。払えなければ蓄えは0になって止まる（持ち主の魔素が戻れば、また動く） */
    private static Engraving pay(Engraving e, int amount) {
        if (e.mana() > amount) {
            return e.withMana(e.mana() - amount);
        }
        int rest = amount - (e.mana() - 1);
        if (holder != null && Mana.current(holder) >= rest && Mana.consume(holder, rest)) {
            return e.withMana(1);
        }
        return e.withMana(0);
    }

    /** 魔素を削る（割合。精神の耐性と比べるが最低3割は通る。相手の「結び」で軽くなる）。削った量 */
    public static double drainMana(LivingEntity target, double pct, int strength) {
        double max = Mana.max(target);
        if (max <= 0 || !target.hasData(io.github.seel110.profile.RenatusAttachments.PROFILE)) {
            return 0;
        }
        double factor = Math.max(0.3, against(target, ResistanceType.SPIRIT, strength));
        int bind = 0;
        for (ItemStack armor : target.getArmorSlots()) {
            bind += strengthOf(armor, EngravingKind.BIND.id);
        }
        double amount = Math.min(Mana.current(target), max * pct * factor * (1 - Math.min(0.5, 0.1 * bind)));
        if (amount > 0) {
            Mana.set(target, Mana.current(target) - amount);
        }
        return amount;
    }

    // =====================================================================
    // 封魔：壁を越える（極の一振り・不壊の鎧と同じ。物理の壁を7へ）
    // =====================================================================

    /** 封魔の刻印で武器が壁を越えるか：利き手の武器に、壁より強い封魔の刻印 */
    public static boolean sealedWeapon(LivingEntity entity) {
        return entity != null && strengthOf(entity.getMainHandItem(), EngravingKind.SEAL.id) > DamageCalculator.WALL_COMMON;
    }

    /** 封魔の刻印で守りが壁を越えるか：壁より強い封魔の刻印の防具を2つ以上 */
    public static boolean sealedArmor(LivingEntity entity) {
        if (entity == null) {
            return false;
        }
        int n = 0;
        for (ItemStack armor : entity.getArmorSlots()) {
            if (strengthOf(armor, EngravingKind.SEAL.id) > DamageCalculator.WALL_COMMON) {
                n++;
            }
        }
        return n >= 2;
    }

    // =====================================================================
    // 魔法を軽くする
    // =====================================================================

    /** 魔法のダメージなら、その属性のID（fire_magic → fire）。魔法でなければ空 */
    public static Optional<String> magicElement(DamageSource source) {
        return source.typeHolder().unwrapKey().map(k -> k.location()).filter(l -> l.getNamespace().equals(Renatus.MODID)
                && l.getPath().endsWith("_magic")).map(l -> l.getPath().substring(0, l.getPath().length() - "_magic".length()));
    }

    /** 入ってくる魔法の強さ */
    public static int incomingStrength(DamageSource source, String element) {
        if (!(source.getEntity() instanceof LivingEntity attacker)) {
            return 1;
        }
        int fromPower = (int) Math.round(Skill.magicPower(attacker) * 2);
        int ap = MagicElement.byId(element).map(e -> DamageCalculator.attackPoint(attacker, e.resistance)).orElse(0);
        return Math.max(1, Math.max(ap, Math.min(fromPower, DamageCalculator.WALL_COMMON + 1)));
    }

    /** 強さの差による軽くなる割合 */
    public static float reduction(int engraving, int magic) {
        int g = engraving - magic;
        if (g <= -1) {
            return 0f;
        }
        return switch (g) {
            case 0 -> 0.30f;
            case 1 -> 0.55f;
            case 2 -> 0.80f;
            default -> 0.95f;
        };
    }

    /** 相手の耐性と刻印の強さを比べた、効き目の割合（DamageCalculator と同じ表） */
    public static float against(LivingEntity target, ResistanceType type, int strength) {
        return DamageCalculator.tierMultiplier(DamageCalculator.effectiveResistance(target, type), strength);
    }

    private record Candidate(ItemStack stack, int index, float cut) {
    }

    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        if (!(target.level() instanceof ServerLevel level)) {
            return;
        }
        DamageSource source = event.getSource();
        if (source.getEntity() instanceof LivingEntity attacker && source.getDirectEntity() == attacker && attacker != target) {
            holder = attacker;
            try {
                onHit(event, level, attacker, target);
            } finally {
                holder = null;
            }
        }
        holder = target;
        // 魔返し（盾）：構えて魔法を受けると、撃った人の魔素を削る
        if (target.isBlocking() && io.github.seel110.magic.Aim.isMagic(source) && source.getEntity() instanceof LivingEntity caster) {
            ItemStack shield = target.getUseItem();
            int s = BoundRelics.allowed(target, shield) ? strengthOf(shield, EngravingKind.MANA_RETURN.id) : 0;
            if (s > 0 && drainMana(caster, 0.02 * s, s) > 0) {
                wear(shield, EngravingKind.MANA_RETURN.id, 3);
                level.sendParticles(ParticleTypes.WITCH, caster.getX(), caster.getY(0.5), caster.getZ(), 10, 0.3, 0.4, 0.3, 0.05);
            }
        }
        // 跳ね：落下のダメージが、強さ1つにつき15%減る（75%まで）
        if (source.is(DamageTypeTags.IS_FALL)) {
            ItemStack boots = target.getItemBySlot(EquipmentSlot.FEET);
            int s = BoundRelics.allowed(target, boots) ? strengthOf(boots, EngravingKind.SPRING.id) : 0;
            if (s > 0) {
                event.setAmount(event.getAmount() * (1f - Math.min(0.75f, 0.15f * s)));
                wear(boots, EngravingKind.SPRING.id, Math.max(1, Math.round(event.getAmount())));
            }
            return;
        }

        Optional<String> magic = magicElement(source);
        if (magic.isEmpty() || event.getAmount() <= 0) {
            return;
        }
        String element = magic.get();
        int incoming = incomingStrength(source, element);
        Candidate best = null;
        List<ItemStack> pieces = new ArrayList<>();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (slot.isArmor()) {
                pieces.add(target.getItemBySlot(slot));
            }
        }
        // 盾：構えていて、正面から受けたときだけ
        ItemStack shield = ItemStack.EMPTY;
        Vec3 from = source.getSourcePosition();
        if (target.isBlocking() && from != null) {
            Vec3 look = target.getViewVector(1f).multiply(1, 0, 1).normalize();
            Vec3 to = from.subtract(target.position()).multiply(1, 0, 1).normalize();
            if (look.dot(to) > 0.2) {
                shield = target.getUseItem();
                pieces.add(shield);
            }
        }
        for (ItemStack piece : pieces) {
            if (!BoundRelics.allowed(target, piece)) {
                continue; // 系統縛りで拒まれた品は、刻印が効かない
            }
            List<Engraving> list = list(piece);
            for (int i = 0; i < list.size(); i++) {
                Engraving e = list.get(i);
                boolean matches = e.element().equals(element) || e.element().equals(ALL_MAGIC)
                        || (piece == shield && e.element().equals(EngravingKind.WARD.id));
                if (e.worn() || !matches) {
                    continue;
                }
                float cut = reduction(e.strength(), incoming);
                if (cut > 0 && (best == null || cut > best.cut())) {
                    best = new Candidate(piece, i, cut);
                }
            }
        }
        if (best == null) {
            return;
        }
        float reduced = event.getAmount() * best.cut();
        event.setAmount(event.getAmount() - reduced);
        Engraving e = list(best.stack()).get(best.index());
        wear(best.stack(), best.index(), io.github.seel110.job.JobBonus.spend(target, Math.max(1, Math.round(reduced * (e.deep() ? 1 : 2)))), e);
        level.sendParticles(ParticleTypes.ENCHANT, target.getX(), target.getY(0.6), target.getZ(), 12, 0.4, 0.5, 0.4, 0.4);
        if (list(best.stack()).get(best.index()).worn()) {
            level.playSound(null, target.blockPosition(), SoundEvents.AMETHYST_BLOCK_BREAK, SoundSource.PLAYERS, 0.8f, 1.2f);
            if (target instanceof ServerPlayer player) {
                player.displayClientMessage(net.minecraft.network.chat.Component.literal("刻印（" + label(e.element()) + "）が擦り減って効かなくなった"), true);
            }
        }
    }

    /** 武器の刻印（断魔・鋭さ・属性の刃・吸魔） */
    private static void onHit(LivingIncomingDamageEvent event, ServerLevel level, LivingEntity attacker, LivingEntity target) {
        ItemStack weapon = attacker.getMainHandItem();
        List<Engraving> list = list(weapon);
        if (list.isEmpty() || !BoundRelics.allowed(attacker, weapon)) {
            return;
        }
        float amount = event.getAmount();
        float bonus = 0;
        boolean shown = false;
        for (int i = 0; i < list.size(); i++) {
            Engraving e = list(weapon).get(i);
            if (e.worn()) {
                continue;
            }
            String id = e.element();
            Optional<EngravingKind> kind = EngravingKind.of(id);
            if (kind.isEmpty()) {
                continue;
            }
            int s = e.strength();
            switch (kind.get()) {
                case DISPEL -> {
                    if (target instanceof Spirit || target.getType().is(MAGICAL_BEINGS)) {
                        amount *= 1.4f + 0.1f * s;
                        wear(weapon, i, io.github.seel110.job.JobBonus.spend(attacker, 2), e);
                        shown = true;
                    }
                }
                // 鋭さ：強さ1つにつき+1。相手の物理の耐性と比べる
                case SHARP -> {
                    float add = s * against(target, ResistanceType.PHYSICAL, s);
                    if (add > 0) {
                        bonus += add;
                        wear(weapon, i, io.github.seel110.job.JobBonus.spend(attacker, 1), e);
                    }
                }
                // 属性の刃：強さ1つにつき+1.5の属性の上乗せ。相手のその属性の耐性と比べる
                case ELEMENT_BLADE -> {
                    Optional<MagicElement> el = EngravingKind.element(id);
                    if (el.isPresent()) {
                        float add = 1.5f * s * against(target, el.get().resistance, s);
                        if (add > 0) {
                            bonus += add;
                            wear(weapon, i, io.github.seel110.job.JobBonus.spend(attacker, 1), e);
                            level.sendParticles(new net.minecraft.core.particles.DustParticleOptions(
                                            Vec3.fromRGB24(el.get().color).toVector3f(), 1.2f),
                                    target.getX(), target.getY(0.5), target.getZ(), 10, 0.3, 0.4, 0.3, 0.05);
                        }
                    }
                }
                // 吸魔（2027-01-02 作り直し）：相手の最大魔素の1%×強さを奪い、武器の蓄えに入れる
                case DRAIN -> {
                    double took = drainMana(target, 0.01 * s, s);
                    if (took > 0) {
                        List<Engraving> now = new ArrayList<>(list(weapon));
                        if (i < now.size()) {
                            Engraving cur = now.get(i);
                            now.set(i, cur.withMana(cur.mana() + (int) Math.round(took)));
                            set(weapon, now);
                        }
                        shown = true;
                    }
                }
                // 崩魔：溜め9割以上の一撃で、相手の最大魔素の2%×強さを消す
                case CRUMBLE -> {
                    if (!(attacker instanceof Player p) || io.github.seel110.dance.BladeClash.charge(p) >= 0.9f) {
                        if (drainMana(target, 0.02 * s, s) > 0) {
                            wear(weapon, i, 3, e);
                            shown = true;
                        }
                    }
                }
                // 傷喰い：ケガになるほどの一撃（最大体力の15%以上）で、相手の最大魔素の4%×強さを消す
                case WOUND_EAT -> {
                    if (event.getAmount() >= target.getMaxHealth() * 0.15f && drainMana(target, 0.04 * s, s) > 0) {
                        wear(weapon, i, 3, e);
                        shown = true;
                    }
                }
                // 術喰い：詠唱中の相手に当てると詠唱を途切れさせ、その魔法の消費の半分を相手の魔素から消す
                case SPELL_EAT -> {
                    if (target instanceof net.minecraft.server.level.ServerPlayer tp && io.github.seel110.skill.SkillActions.isCasting(tp)) {
                        double cost = io.github.seel110.skill.SkillActions.castingSkill(tp).map(sk -> sk.cost(tp)).orElse(0.0);
                        io.github.seel110.skill.SkillActions.interrupt(tp, "術を喰われた");
                        double max = Mana.max(tp);
                        if (max > 0) {
                            drainMana(tp, cost * 0.5 / max / Math.max(0.3, against(tp, ResistanceType.SPIRIT, s)), s);
                        }
                        wear(weapon, i, 3, e);
                        shown = true;
                    }
                }
                default -> {
                }
            }
        }
        if (bonus > 0) {
            shown = true;
        }
        event.setAmount(amount + bonus);
        if (shown) {
            level.sendParticles(ParticleTypes.ENCHANTED_HIT, target.getX(), target.getY(0.5), target.getZ(), 8, 0.3, 0.4, 0.3, 0.1);
        }
    }

    // =====================================================================
    // 身に着けているあいだの刻印（堅さ・速さ・湧魔）
    // =====================================================================

    private static ResourceLocation id(String name) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "engraving_" + name);
    }

    private static void add(ItemAttributeModifierEvent event, Holder<Attribute> attribute, String name, double value,
                            AttributeModifier.Operation op, EquipmentSlotGroup slot) {
        if (Math.abs(value) < 1e-6) {
            return;
        }
        event.addModifier(attribute, new AttributeModifier(id(name + "_" + slot.getSerializedName()), value, op), slot);
    }

    @SubscribeEvent
    public static void onModifiers(ItemAttributeModifierEvent event) {
        ItemStack stack = event.getItemStack();
        if (!(stack.getItem() instanceof ArmorItem armor) || !stack.has(ArtificeItems.ENGRAVINGS.get())) {
            return;
        }
        EquipmentSlotGroup slot = EquipmentSlotGroup.bySlot(armor.getEquipmentSlot());
        int hard = strengthOf(stack, EngravingKind.HARD.id);
        add(event, Attributes.ARMOR, "hard", 0.5 * hard, AttributeModifier.Operation.ADD_VALUE, slot);
        add(event, Attributes.ARMOR_TOUGHNESS, "hard_t", 0.25 * hard, AttributeModifier.Operation.ADD_VALUE, slot);
        add(event, Attributes.MOVEMENT_SPEED, "speed", 0.03 * Math.min(5, strengthOf(stack, EngravingKind.SPEED.id)),
                AttributeModifier.Operation.ADD_MULTIPLIED_BASE, slot);
        add(event, RenatusAttributes.MANA_REGEN, "mana_spring", 0.2 * strengthOf(stack, EngravingKind.MANA_SPRING.id),
                AttributeModifier.Operation.ADD_VALUE, slot);
    }

    // =====================================================================
    // 長持ち（耐久力）・帰り（忠誠）：エンチャントの段として数える（もとのエンチャントより高いときだけ）
    // =====================================================================

    @SubscribeEvent
    public static void onEnchantLevel(GetEnchantmentLevelEvent event) {
        ItemStack stack = event.getStack();
        if (!stack.has(ArtificeItems.ENGRAVINGS.get())) {
            return;
        }
        raise(event, Enchantments.UNBREAKING, Math.min(3, strengthOf(stack, EngravingKind.DURABLE.id)));
        raise(event, Enchantments.LOYALTY, Math.min(3, strengthOf(stack, EngravingKind.RETURN.id)));
    }

    private static void raise(GetEnchantmentLevelEvent event, ResourceKey<Enchantment> key, int level) {
        if (level <= 0 || !event.isTargetting(key)) {
            return;
        }
        event.getHolder(key).ifPresent(holder -> {
            if (event.getEnchantments().getLevel(holder) < level) {
                event.getEnchantments().set(holder, level);
            }
        });
    }

    // =====================================================================
    // 静けさ：足音（振動）を出さず、見つかりにくい
    // =====================================================================

    /** 静けさの強さ（靴・脚・胸のうち一番強いもの） */
    public static int quiet(LivingEntity entity) {
        int s = 0;
        for (EquipmentSlot slot : List.of(EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST)) {
            s = Math.max(s, strengthOf(entity.getItemBySlot(slot), EngravingKind.SILENT.id));
        }
        return s + io.github.seel110.smith.GearEffects.quietBonus(entity);
    }

    @SubscribeEvent
    public static void onGameEvent(VanillaGameEvent event) {
        if (!(event.getCause() instanceof LivingEntity living)) {
            return;
        }
        Holder<GameEvent> ge = event.getVanillaEvent();
        if ((ge.is(GameEvent.STEP) || ge.is(GameEvent.HIT_GROUND) || ge.is(GameEvent.SWIM)) && quiet(living) > 0) {
            event.setCanceled(true);
        }
    }

    /** 見張り・モンスターから見えにくい：強さ1つにつき8%（40%まで）。見る側の魔力が届く強さより弱ければ効かない */
    @SubscribeEvent
    public static void onVisibility(LivingEvent.LivingVisibilityEvent event) {
        int s = quiet(event.getEntity());
        if (s <= 0) {
            return;
        }
        if (event.getLookingEntity() instanceof LivingEntity looker && reach(looker) > s
                && looker instanceof Player) {
            return;
        }
        event.modifyVisibility(1.0 - Math.min(0.4, 0.08 * s));
    }

    // =====================================================================
    // 灯り（兜）・癒し（胸当て）と、身に着けている刻印の擦り減り
    // =====================================================================

    /** 兜の灯り（StaffLight が見る）：明るさ6＋強さ（15まで） */
    public static int headLight(LivingEntity entity) {
        int s = strengthOf(entity.getItemBySlot(EquipmentSlot.HEAD), EngravingKind.LIGHT.id);
        return s <= 0 ? 0 : Math.min(15, 6 + s);
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !player.isAlive()) {
            return;
        }
        long t = player.level().getGameTime();
        holder = player;
        try {
            tickEngravings(player, t);
        } finally {
            holder = null;
        }
    }

    private static void tickEngravings(ServerPlayer player, long t) {
        // 蓄えが空で止まった刻印は、持ち主の魔素が戻れば、また動き出す（1秒ごと）
        if (t % 20 == 0 && Mana.current(player) >= 1) {
            List<ItemStack> gear = new ArrayList<>();
            gear.add(player.getMainHandItem());
            gear.add(player.getOffhandItem());
            player.getArmorSlots().forEach(gear::add);
            for (ItemStack stack : gear) {
                List<Engraving> list = list(stack);
                boolean changed = false;
                List<Engraving> next = new ArrayList<>(list);
                for (int i = 0; i < next.size(); i++) {
                    Engraving e = next.get(i);
                    if (!e.off() && e.mana() <= 0 && Mana.consume(player, 1)) {
                        next.set(i, e.withMana(1));
                        changed = true;
                    }
                }
                if (changed) {
                    set(stack, next);
                }
            }
        }
        // 癒し：5秒ごとに強さ×0.5回復（5まで）
        if (t % 100 == 0) {
            ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
            int s = BoundRelics.allowed(player, chest) ? strengthOf(chest, EngravingKind.HEAL.id) : 0;
            if (s > 0 && player.getHealth() < player.getMaxHealth() && !io.github.seel110.death.Downed.isDowned(player)) {
                player.heal(0.5f * Math.min(5, s));
                wear(chest, EngravingKind.HEAL.id, 1);
            }
        }
        // 身に着けているあいだ効く刻印は、1分に魔素1ずつ擦り減る
        if (t % 1200 == 0) {
            for (ItemStack armor : player.getArmorSlots()) {
                for (EngravingKind k : List.of(EngravingKind.HARD, EngravingKind.SPEED, EngravingKind.MANA_SPRING,
                        EngravingKind.SILENT, EngravingKind.LIGHT)) {
                    if (strengthOf(armor, k.id) > 0) {
                        wear(armor, k.id, 1);
                    }
                }
            }
        }
    }

    // =====================================================================
    // 魂留め：死んでも、その品だけは手元に残る（刻印の魔素を最大の半分使う。足りなければ効かない）
    // =====================================================================

    private static final Map<UUID, List<ItemStack>> KEPT = new HashMap<>();

    /** 魂留めで残せるか。残せるなら魔素を使って true */
    static boolean bindSoul(ItemStack stack) {
        Optional<Engraving> e = find(stack, EngravingKind.SOUL_BIND.id);
        if (e.isEmpty()) {
            return false;
        }
        int cost = Math.max(1, e.get().max() / 2);
        if (e.get().mana() < cost) {
            return false;
        }
        holder = null;
        wear(stack, EngravingKind.SOUL_BIND.id, cost);
        return true;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDrops(LivingDropsEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        List<ItemStack> kept = new ArrayList<>();
        event.getDrops().removeIf(drop -> {
            ItemStack stack = drop.getItem();
            if (stack.has(ArtificeItems.ENGRAVINGS.get()) && bindSoul(stack)) {
                kept.add(stack.copy());
                return true;
            }
            return false;
        });
        if (!kept.isEmpty()) {
            KEPT.computeIfAbsent(player.getUUID(), k -> new ArrayList<>()).addAll(kept);
        }
    }

    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        if (!event.isWasDeath()) {
            return;
        }
        List<ItemStack> kept = KEPT.remove(event.getEntity().getUUID());
        if (kept == null) {
            return;
        }
        for (ItemStack stack : kept) {
            if (!event.getEntity().getInventory().add(stack)) {
                event.getEntity().drop(stack, false);
            }
        }
        event.getEntity().displayClientMessage(net.minecraft.network.chat.Component.literal("魂留めの刻印の品が、手元に戻った"), true);
    }
}
