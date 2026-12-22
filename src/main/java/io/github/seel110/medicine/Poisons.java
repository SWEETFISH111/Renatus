package io.github.seel110.medicine;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.Renatus;
import io.github.seel110.ailment.Ailments;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

import java.util.function.Supplier;

/**
 * 毒（design/renatus-medicine.md「毒と呪い」）。治療と同じ仕組みの裏返し。
 * - 毒性のある軟膏を、しゃがんで反対の手の武器に塗る → 刃に毒が乗る（8回まで）
 * - 毒の乗った武器で当てると、相手は「毒」（病気）になる。毒の強さ＝軟膏の毒性（壁で3まで）。毒の耐性でかかりにくい
 * - 毒は解毒の薬で治せる（ほかの病気と同じ）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Poisons {

    public record Coat(int strength, int hits) {
        public static final Codec<Coat> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.fieldOf("strength").forGetter(Coat::strength),
                Codec.INT.fieldOf("hits").forGetter(Coat::hits)
        ).apply(instance, Coat::new));
        public static final StreamCodec<io.netty.buffer.ByteBuf, Coat> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Coat::strength, ByteBufCodecs.VAR_INT, Coat::hits, Coat::new);
    }

    public static final Supplier<DataComponentType<Coat>> POISON_COAT = MedicineItems.COMPONENTS.registerComponentType(
            "poison_coat", builder -> builder.persistent(Coat.CODEC).networkSynchronized(Coat.STREAM_CODEC));

    public static final ResourceLocation TOXIN = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "toxin");
    public static final int HITS = 8;

    private Poisons() {
    }

    public static void init() {
    }

    /** 攻撃力の上がる道具（剣・斧・ナイフなど） */
    public static boolean isWeapon(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        var modifiers = stack.get(DataComponents.ATTRIBUTE_MODIFIERS);
        return modifiers != null && modifiers.modifiers().stream()
                .anyMatch(e -> e.attribute().is(Attributes.ATTACK_DAMAGE) && e.modifier().amount() > 0);
    }

    /** 軟膏を武器に塗る。毒が乗れば true（軟膏を使う） */
    public static boolean coat(Player player, ItemStack weapon, MedicineData data) {
        MedicineEffect effect = MedicineEffect.evaluate(player.level(), data, MedicineForm.OINTMENT, 0);
        // 毒の知識：刃に塗った毒が強くなる
        int strength = effect.toxicity() <= 0 ? 0
                : Math.min(MedicineEffect.WALL, effect.toxicity() + (io.github.seel110.tree.Perks.doctor(player, "poison_lore") ? 1 : 0));
        if (strength <= 0) {
            player.displayClientMessage(Component.literal("この軟膏に毒はない"), true);
            return false;
        }
        weapon.set(POISON_COAT.get(), new Coat(strength, HITS));
        player.level().playSound(null, player.blockPosition(), SoundEvents.HONEY_BLOCK_SLIDE, SoundSource.PLAYERS, 1f, 0.8f);
        player.displayClientMessage(Component.literal("刃に毒を塗った").withStyle(ChatFormatting.DARK_GREEN), true);
        return true;
    }

    @SubscribeEvent
    public static void onHit(LivingDamageEvent.Post event) {
        if (!(event.getSource().getDirectEntity() instanceof LivingEntity attacker) || event.getNewDamage() <= 0
                || attacker.level().isClientSide()) {
            return;
        }
        ItemStack weapon = attacker.getItemBySlot(EquipmentSlot.MAINHAND);
        Coat coat = weapon.get(POISON_COAT.get());
        if (coat == null) {
            return;
        }
        Ailments.inflict(event.getEntity(), TOXIN, coat.strength());
        if (coat.hits() <= 1) {
            weapon.remove(POISON_COAT.get());
            if (attacker instanceof ServerPlayer player) {
                player.displayClientMessage(Component.literal("刃の毒が落ちた").withStyle(ChatFormatting.GRAY), true);
            }
        } else {
            weapon.set(POISON_COAT.get(), new Coat(coat.strength(), coat.hits() - 1));
        }
    }

    @SubscribeEvent
    public static void onTooltip(ItemTooltipEvent event) {
        Coat coat = event.getItemStack().get(POISON_COAT.get());
        if (coat != null) {
            event.getToolTip().add(Component.literal("毒が塗られている（あと" + coat.hits() + "回）").withStyle(ChatFormatting.DARK_GREEN));
        }
    }
}
