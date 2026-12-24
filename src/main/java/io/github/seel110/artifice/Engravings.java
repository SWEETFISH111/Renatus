package io.github.seel110.artifice;

import io.github.seel110.Renatus;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.magic.MagicElement;
import io.github.seel110.skill.Skill;
import io.github.seel110.smith.ForgeData;
import io.github.seel110.smith.SmithItems;
import io.github.seel110.spirit.Spirit;
import io.github.seel110.tree.Perks;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 刻印（design/renatus-artificer.md の「刻印」）。
 *
 * - 防具と盾に、属性を1つ選んで刻む。その属性の魔法を軽くする。「すべての魔法」を選ぶと強さが1下がる
 * - 刻印の強さ＝次の小さい方：魔石の強さ（染めた属性と同じなら+1）・刻んだ人の届く強さ（魔力×2、細い線で+1）・
 *   品の刻印の枠（鍛冶師が打った品はその枠、ほかの品は1）・壁（3。封魔の刻印で4）
 * - 強さで競う（ちびちゃん：大事に）：入ってくる魔法の強さ＝撃った人のその属性の攻撃点と、魔力×2の高い方（壁で頭打ち）
 *   差（刻印−魔法）が −1以下＝効かない、0＝30%軽く、1＝55%、2＝80%、3以上＝95%
 * - 擦り減り：軽くした量×2の魔素が刻印から減る（深い彫りで×1）。0になると効かない（刻み直しがいる）
 * - 防具の刻印はいつでも、盾の刻印は盾を構えて正面から受けたときだけ。一番よく効く1つだけが使われる
 * - 断魔の刻印（武器）：精霊や魔の存在（タグ renatus:magical_beings）へのダメージが1.5倍（強さ1つにつき+10%）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Engravings {

    public static final String ALL_MAGIC = "magic";
    public static final String DISPEL = "dispel";
    /** 刻める属性（「すべての魔法」と断魔のほか） */
    public static final List<String> ELEMENTS = List.of("fire", "water", "wind", "earth", "space", "lightning", "holy", "dark");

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

    public static String label(String element) {
        if (ALL_MAGIC.equals(element)) {
            return "すべての魔法";
        }
        if (DISPEL.equals(element)) {
            return "断魔";
        }
        return MagicElement.byId(element).map(e -> e.label).orElse(element);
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

    /** 品の刻印の枠（鍛冶師が打った盾・防具はその枠、ほかは1） */
    public static int capacity(ItemStack stack) {
        ForgeData data = stack.get(SmithItems.FORGED.get());
        if (data != null && data.engraving() > 0) {
            return data.engraving();
        }
        if (data != null && isWeapon(stack)) {
            return data.quality() + 1;
        }
        return 1;
    }

    public static int slots(ServerPlayer maker) {
        return Perks.artificer(maker, "double_engraving") ? 2 : 1;
    }

    /** 刻んだ人の届く強さ：魔力×2（細い線で+1）。1〜5 */
    public static int reach(LivingEntity maker) {
        int r = (int) Math.round(Skill.magicPower(maker) * 2);
        if (Perks.artificer(maker, "fine_lines")) {
            r++;
        }
        return Math.max(1, Math.min(5, r));
    }

    public static int wall(LivingEntity maker) {
        return DamageCalculator.WALL_COMMON + (Perks.artificer(maker, "sealing_engraving") ? 1 : 0);
    }

    /** 刻むときの強さ */
    public static int strength(ServerPlayer maker, ItemStack target, StoneData stone, String element) {
        int fromStone = stone.tier() + (stone.element().map(element::equals).orElse(false) ? 1 : 0);
        int s = Math.min(Math.min(fromStone, reach(maker)), Math.min(capacity(target), wall(maker)));
        if (ALL_MAGIC.equals(element)) {
            s--;
        }
        return Math.max(1, s);
    }

    // ===== 魔法を軽くする =====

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

    private record Candidate(ItemStack stack, int index, float cut) {
    }

    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        if (!(target.level() instanceof ServerLevel level)) {
            return;
        }
        DamageSource source = event.getSource();
        // 断魔の刻印：魔の存在へよく効く
        if (source.getEntity() instanceof LivingEntity attacker && source.getDirectEntity() == attacker
                && (target instanceof Spirit || target.getType().is(MAGICAL_BEINGS))) {
            ItemStack weapon = attacker.getMainHandItem();
            List<Engraving> list = list(weapon);
            for (int i = 0; i < list.size(); i++) {
                Engraving e = list.get(i);
                if (DISPEL.equals(e.element()) && !e.worn()) {
                    event.setAmount(event.getAmount() * (1.4f + 0.1f * e.strength()));
                    wear(weapon, i, io.github.seel110.job.JobBonus.spend(attacker, 2), e);
                    level.sendParticles(ParticleTypes.ENCHANTED_HIT, target.getX(), target.getY(0.5), target.getZ(), 8, 0.3, 0.4, 0.3, 0.1);
                    break;
                }
            }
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
        Vec3 from = source.getSourcePosition();
        if (target.isBlocking() && from != null) {
            Vec3 look = target.getViewVector(1f).multiply(1, 0, 1).normalize();
            Vec3 to = from.subtract(target.position()).multiply(1, 0, 1).normalize();
            if (look.dot(to) > 0.2) {
                pieces.add(target.getUseItem());
            }
        }
        for (ItemStack piece : pieces) {
            List<Engraving> list = list(piece);
            for (int i = 0; i < list.size(); i++) {
                Engraving e = list.get(i);
                if (e.worn() || !(e.element().equals(element) || e.element().equals(ALL_MAGIC))) {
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

    private static void wear(ItemStack stack, int index, int amount, Engraving e) {
        List<Engraving> list = new ArrayList<>(list(stack));
        if (index >= list.size()) {
            return;
        }
        list.set(index, e.withMana(e.mana() - amount));
        set(stack, list);
    }
}
