package io.github.seel110.item;

import io.github.seel110.RenatusAttributes;
import io.github.seel110.job.ProficiencyEvents;
import io.github.seel110.profile.Profiles;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.SkillActions;
import io.github.seel110.skill.Skills;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * 杖：手に持っている間、魔力・魔素のリジェネ・最大魔素量が上がる。殴る武器としては弱い。
 *
 * 右クリック長押しで魔素を注ぐと、杖が光る（職業に関係なく誰でも使える）。
 * - 注いだ魔素のぶんだけ光る時間が延びる。どちらの手に持っていても周りを照らす（StaffLight）
 * - 魔素を注ぐことが魔術師の修行になる：注いだ魔素1につき熟練度が入る。
 *   連打ではなく魔素の量で決まるので、魔素の回復の速さが自然な上限になる
 * - 魔法を覚えた後は熟練度のペースが半分になる（魔法を使うほうが鍛えられるように）
 * - 魔素枯渇（耐性の低下）にならないよう、少し残して止まる
 */
public class StaffItem extends Item {

    // ===== 魔素を注ぐ（数値は仮） =====
    /** 魔素を注ぐ間隔（tick）。10tick＝0.5秒 */
    private static final int INFUSE_INTERVAL = 10;
    /** 1回に注ぐ魔素 */
    private static final double INFUSE_MANA = 1.0;
    /** 1回注ぐごとに延びる光の時間（tick）。400tick＝20秒 */
    private static final int LIT_TICKS_PER_INFUSE = 400;
    /** これだけ魔素がないと注ぎ始められない */
    private static final double START_MANA = 4.0;
    /** 注いでも残しておく魔素（0になると魔素枯渇になるため） */
    private static final double RESERVE_MANA = 1.0;
    /** 光が消える前に暗くなる時間（tick） */
    private static final int DIM_TICKS = 200;

    private final int lightLevel;
    private final int maxLitTicks;

    private static final ResourceLocation MAGIC_POWER_ID = ResourceLocation.fromNamespaceAndPath("renatus", "staff_magic_power");
    private static final ResourceLocation MANA_REGEN_ID = ResourceLocation.fromNamespaceAndPath("renatus", "staff_mana_regen");
    private static final ResourceLocation MAX_MANA_ID = ResourceLocation.fromNamespaceAndPath("renatus", "staff_max_mana");

    /**
     * @param magicPower 魔力の上乗せ
     * @param manaRegen  魔素のリジェネの上乗せ（1秒あたり）
     * @param maxMana    最大魔素量の上乗せ
     * @param lightLevel 光ったときの明るさ（1〜15。松明は14）
     * @param maxLitSeconds 光を溜めておける最長の時間（秒）
     */
    public StaffItem(double magicPower, double manaRegen, double maxMana, int lightLevel, int maxLitSeconds, Properties properties) {
        super(properties.stacksTo(1).attributes(modifiers(magicPower, manaRegen, maxMana)));
        this.lightLevel = lightLevel;
        this.maxLitTicks = maxLitSeconds * 20;
    }

    // ===== 光 =====

    /** 光が消えるまでの残り（tick）。光っていなければ0 */
    public static long remainingLight(ItemStack stack, Level level) {
        Long until = stack.get(RenatusItems.LIT_UNTIL.get());
        return until == null ? 0 : Math.max(0, until - level.getGameTime());
    }

    public static boolean isLit(ItemStack stack, Level level) {
        return remainingLight(stack, level) > 0;
    }

    /** 今の明るさ。消える直前は暗くなって知らせる */
    public static int brightness(ItemStack stack, Level level) {
        if (!(stack.getItem() instanceof StaffItem staff)) {
            return 0;
        }
        long remaining = remainingLight(stack, level);
        if (remaining <= 0) {
            return 0;
        }
        return remaining <= DIM_TICKS ? Math.max(1, staff.lightLevel / 2) : staff.lightLevel;
    }

    // ===== 魔素を注ぐ（右クリック長押し） =====

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack staff = player.getItemInHand(hand);
        // 注ぐのは利き手だけ。反対の手の盾や、置こうとしているブロックの邪魔をしない
        if (hand != InteractionHand.MAIN_HAND || offhandComesFirst(player)) {
            return InteractionResultHolder.pass(staff);
        }
        if (player instanceof ServerPlayer serverPlayer && SkillActions.isCasting(serverPlayer)) {
            return InteractionResultHolder.pass(staff);
        }
        // 2026-12-31：しゃがむと蓄え（短く＝受け取る、長押し＝流し込む）。しゃがまず記憶があれば放つ
        if (player.isShiftKeyDown()) {
            player.startUsingItem(hand);
            return InteractionResultHolder.consume(staff);
        }
        if (StaffMemory.hasMemory(staff)) {
            if (player instanceof ServerPlayer serverPlayer) {
                StaffMemory.cast(serverPlayer, staff);
            }
            if (StaffMemory.isChannel(staff)) {
                player.startUsingItem(hand); // 押しているあいだ続く
                return InteractionResultHolder.consume(staff);
            }
            return InteractionResultHolder.success(staff);
        }
        if (Mana.current(player) < START_MANA) {
            if (player instanceof ServerPlayer serverPlayer) {
                serverPlayer.displayClientMessage(Component.literal("注げるほどの魔素が残っていない"), true);
            }
            return InteractionResultHolder.pass(staff);
        }
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(staff);
    }

    private static boolean offhandComesFirst(Player player) {
        ItemStack offhand = player.getOffhandItem();
        if (offhand.getUseAnimation() == UseAnim.BLOCK) {
            return true;
        }
        return offhand.getItem() instanceof BlockItem
                && player.pick(player.blockInteractionRange(), 0, false).getType() == HitResult.Type.BLOCK;
    }

    @Override
    public void onUseTick(Level level, LivingEntity entity, ItemStack stack, int remainingUseDuration) {
        if (!(entity instanceof ServerPlayer player)) {
            return;
        }
        int elapsed = getUseDuration(stack, entity) - remainingUseDuration;
        if (elapsed <= 0 || elapsed % INFUSE_INTERVAL != 0) {
            return;
        }
        if (player.isShiftKeyDown()) {
            if (!StaffMemory.pourIn(player, stack)) {
                player.stopUsingItem();
            }
            return;
        }
        if (StaffMemory.hasMemory(stack)) {
            return; // 押し続ける技のあいだは光を注がない
        }
        // 詠唱を始めたら注ぐのをやめる。魔素は少し残す
        if (SkillActions.isCasting(player) || Mana.current(player) < INFUSE_MANA + RESERVE_MANA
                || !Mana.consume(player, INFUSE_MANA)) {
            player.stopUsingItem();
            return;
        }

        long lit = Math.min(maxLitTicks, remainingLight(stack, level) + LIT_TICKS_PER_INFUSE);
        stack.set(RenatusItems.LIT_UNTIL.get(), level.getGameTime() + lit);

        if (!knowsMagic(player) || elapsed % (INFUSE_INTERVAL * 2) == 0) {
            ProficiencyEvents.onInfuse(player, stack);
        }

        Vec3 tip = player.getEyePosition().add(player.getLookAngle().scale(0.8));
        player.serverLevel().sendParticles(ParticleTypes.END_ROD, tip.x, tip.y, tip.z, 1, 0.12, 0.12, 0.12, 0.01);
        if (elapsed % (INFUSE_INTERVAL * 2) == 0) {
            // 溜まるほど音が高くなる
            level.playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS,
                    0.4f, 0.8f + 0.8f * lit / maxLitTicks);
        }
    }

    /** 魔法系技能を1つでも覚えているか */
    private static boolean knowsMagic(ServerPlayer player) {
        return Profiles.get(player).skills().stream().anyMatch(id -> Skills.get(id).map(Skill::isMagical).orElse(false));
    }

    /** しゃがんで短く押して離した：蓄えを受け取る */
    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity entity, int timeLeft) {
        if (entity instanceof ServerPlayer player && player.isShiftKeyDown() && getUseDuration(stack, entity) - timeLeft < INFUSE_INTERVAL) {
            StaffMemory.pourOut(player, stack);
        }
    }

    /** 離した・持ち替えた：杖から始めた押し続ける技を止める */
    @Override
    public void onStopUsing(ItemStack stack, LivingEntity entity, int count) {
        if (entity instanceof ServerPlayer player) {
            io.github.seel110.skill.Channels.releaseStaff(player);
        }
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return 72000;
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return UseAnim.BOW;
    }

    /** 光る時間が変わるたびに、持ち替えの動きが出ないようにする */
    @Override
    public boolean shouldCauseReequipAnimation(ItemStack oldStack, ItemStack newStack, boolean slotChanged) {
        return slotChanged || !ItemStack.isSameItem(oldStack, newStack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        StaffMemory.tooltip(stack, tooltip);
        tooltip.add(Component.translatable("item.renatus.staff.infuse").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("item.renatus.staff.training").withStyle(ChatFormatting.GRAY));
    }

    private static ItemAttributeModifiers modifiers(double magicPower, double manaRegen, double maxMana) {
        ItemAttributeModifiers.Builder builder = ItemAttributeModifiers.builder()
                .add(Attributes.ATTACK_DAMAGE, new AttributeModifier(BASE_ATTACK_DAMAGE_ID, 1.0,
                        AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                .add(Attributes.ATTACK_SPEED, new AttributeModifier(BASE_ATTACK_SPEED_ID, -2.6,
                        AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                .add(RenatusAttributes.MANA_REGEN, new AttributeModifier(MANA_REGEN_ID, manaRegen,
                        AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND);
        if (maxMana > 0) {
            builder.add(RenatusAttributes.MAX_MANA, new AttributeModifier(MAX_MANA_ID, maxMana,
                    AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND);
        }
        return builder.build();
    }
}
