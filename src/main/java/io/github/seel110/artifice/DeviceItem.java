package io.github.seel110.artifice;

import io.github.seel110.magic.MagicElement;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.SkillActions;
import io.github.seel110.skill.Skills;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 魔道具（design/renatus-artificer.md の「魔道具」）。強さは動力の魔石だけで決まる。
 *
 * - 灯り：右クリックで灯す／消す。手に持っているあいだ周りが明るい（明るさ9＋魔石の強さ）。30秒ごとに目盛りが1減る
 * - 着火具：火打ち石と同じ。1回で1減る
 * - 湧き水の瓶：見ている面に水を湧かせる（ネザーでは消える）。1回で1減る
 * - 魔素の水筒：しゃがんで使うと自分の魔素を10入れる。ふつうに使うと飲んで、中の魔素で魔素を戻す
 * - 巻物：白紙を反対の手に持って魔法を唱えると、放たずに込める。込めた巻物は誰でも一度だけ放てる
 * - 対の水晶：右クリックで、対になる水晶を持つ人に呼びかける（方角と距離が届く）。/renatus_crystal 〈ことば〉で話しかける
 * - 回数のある魔道具は、反対の手に魔素の入った魔石を持ってしゃがんで使うと、魔素5で1回分戻る
 */
public class DeviceItem extends Item {

    public enum Kind {
        LAMP, IGNITER, WATER, FLASK, SCROLL, CRYSTAL,
        // 携帯する魔道具（design/renatus-artificer-content.md。2026-12-27）
        COMPASS, PENDULUM, FLOAT_BOARD, BREATH_ORB, GOGGLES, POUCH, TALK_STONE, SIGNAL, ANTIDOTE, THERMAL, BELL, DOLL,
        SHACKLE, SMOKE, WARD_CHARM;

        /** 携帯する魔道具（CarriedDevices が動かす） */
        public boolean carried() {
            return ordinal() >= COMPASS.ordinal();
        }
    }

    private final Kind kind;

    public DeviceItem(Properties properties, Kind kind) {
        super(properties);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    public static DeviceData data(ItemStack stack) {
        DeviceData data = stack.get(ArtificeItems.DEVICE.get());
        return data == null ? DeviceData.EMPTY : data;
    }

    public static void setData(ItemStack stack, DeviceData data) {
        stack.set(ArtificeItems.DEVICE.get(), data);
    }

    private static void say(Player player, String text) {
        player.displayClientMessage(Component.literal(text), true);
    }

    /** 灯りの明るさ（StaffLight が見る）。灯していなければ0 */
    public static int brightness(ItemStack stack) {
        if (!(stack.getItem() instanceof DeviceItem item) || item.kind != Kind.LAMP) {
            return 0;
        }
        DeviceData d = data(stack);
        return d.lit() && d.charges() > 0 ? Math.min(15, 9 + d.tier()) : 0;
    }

    // ===== 使う =====

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide() || !(player instanceof ServerPlayer server)) {
            return kind == Kind.FLASK && !player.isShiftKeyDown() && data(stack).stored() > 0
                    ? startDrinking(player, hand, stack) : InteractionResultHolder.success(stack);
        }
        if (player.isShiftKeyDown() && kind != Kind.FLASK && kind != Kind.SCROLL && hand == InteractionHand.MAIN_HAND
                && data(stack).max() > 0) {
            recharge(server, stack);
            return InteractionResultHolder.success(stack);
        }
        DeviceData d = data(stack);
        switch (kind) {
            case LAMP -> {
                if (d.charges() <= 0) {
                    say(player, "灯りの魔素が尽きている（魔石で戻せる）");
                } else {
                    setData(stack, d.withLit(!d.lit()));
                    level.playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.6f, d.lit() ? 0.7f : 1.4f);
                }
            }
            case FLASK -> {
                if (player.isShiftKeyDown()) {
                    int room = d.flaskCapacity() - d.stored();
                    int put = (int) Math.min(Math.min(10, room), Math.floor(Mana.current(player)));
                    if (put <= 0) {
                        say(player, room <= 0 ? "水筒はいっぱい" : "魔素が足りません");
                    } else {
                        Mana.consume(player, put);
                        setData(stack, d.withStored(d.stored() + put));
                        say(player, "水筒に魔素を入れた（" + (d.stored() + put) + "/" + d.flaskCapacity() + "）");
                        level.playSound(null, player.blockPosition(), SoundEvents.BOTTLE_FILL, SoundSource.PLAYERS, 0.6f, 1.3f);
                    }
                } else if (d.stored() > 0) {
                    return startDrinking(player, hand, stack);
                } else {
                    say(player, "水筒は空（しゃがんで使うと魔素を入れられる）");
                }
            }
            case SCROLL -> {
                ScrollData scroll = stack.get(ArtificeItems.SCROLL.get());
                if (scroll == null || scroll.skill().isEmpty()) {
                    say(player, "白紙の巻物（反対の手に持って魔法を唱えると込められる）");
                    break;
                }
                Optional<Skill> skill = Skills.get(scroll.skill().get());
                if (skill.isEmpty()) {
                    break;
                }
                double mult = scroll.power() / Math.max(0.1, Skill.magicPower(player));
                Optional<MagicElement> element = scroll.element().flatMap(MagicElement::byId);
                if (SkillActions.fireScroll(server, skill.get(), mult, element)) {
                    stack.shrink(1);
                    level.playSound(null, player.blockPosition(), SoundEvents.BOOK_PAGE_TURN, SoundSource.PLAYERS, 1f, 0.8f);
                }
            }
            case CRYSTAL -> {
                if (d.charges() <= 0) {
                    say(player, "水晶の魔素が尽きている（魔石で戻せる）");
                } else if (call(server, stack, null)) {
                    setData(stack, d.withCharges(d.charges() - io.github.seel110.job.JobBonus.spend(player, 1)));
                }
            }
            default -> {
                if (kind.carried()) {
                    CarriedDevices.use(server, stack, kind, hand);
                }
            }
        }
        return InteractionResultHolder.success(stack);
    }

    private InteractionResultHolder<ItemStack> startDrinking(Player player, InteractionHand hand, ItemStack stack) {
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return kind == Kind.FLASK ? UseAnim.DRINK : UseAnim.NONE;
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return kind == Kind.FLASK ? 24 : 0;
    }

    @Override
    public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
        if (kind == Kind.FLASK && !level.isClientSide()) {
            DeviceData d = data(stack);
            int missing = (int) Math.ceil(Mana.max(entity) - Mana.current(entity));
            int take = Math.min(d.stored(), Math.max(0, missing));
            if (take > 0) {
                Mana.set(entity, Mana.current(entity) + take);
                setData(stack, d.withStored(d.stored() - take));
            }
            level.playSound(null, entity.blockPosition(), SoundEvents.GENERIC_DRINK, SoundSource.PLAYERS, 0.8f, 1.2f);
        }
        return stack;
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        ItemStack stack = context.getItemInHand();
        if (player == null || player.isShiftKeyDown() || (kind != Kind.IGNITER && kind != Kind.WATER)) {
            return InteractionResult.PASS;
        }
        DeviceData d = data(stack);
        if (d.charges() <= 0) {
            if (!context.getLevel().isClientSide()) {
                say(player, "魔素が尽きている（魔石で戻せる）");
            }
            return InteractionResult.FAIL;
        }
        if (kind == Kind.IGNITER) {
            // 火打ち石と同じ動き（この品には耐久がないので、回数はここで減らす）
            InteractionResult result = Items.FLINT_AND_STEEL.useOn(context);
            if (result.consumesAction() && !context.getLevel().isClientSide()) {
                setData(stack, d.withCharges(d.charges() - io.github.seel110.job.JobBonus.spend(context.getPlayer(), 1)));
            }
            return result;
        }
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos().relative(context.getClickedFace());
        BlockState state = level.getBlockState(pos);
        if (!state.canBeReplaced()) {
            return InteractionResult.FAIL;
        }
        if (!level.isClientSide()) {
            if (level.dimensionType().ultraWarm()) {
                level.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.5f, 2.6f);
            } else {
                level.setBlock(pos, Blocks.WATER.defaultBlockState(), 11);
                level.playSound(null, pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 1f, 1f);
            }
            setData(stack, d.withCharges(d.charges() - io.github.seel110.job.JobBonus.spend(context.getPlayer(), 1)));
        }
        return InteractionResult.sidedSuccess(level.isClientSide());
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, net.minecraft.world.entity.Entity entity, int slot, boolean selected) {
        if (kind != Kind.LAMP || level.isClientSide() || !(entity instanceof Player player) || level.getGameTime() % 600 != 0) {
            return;
        }
        DeviceData d = data(stack);
        boolean held = player.getMainHandItem() == stack || player.getOffhandItem() == stack;
        if (d.lit() && held) {
            DeviceData next = d.withCharges(d.charges() - io.github.seel110.job.JobBonus.spend(player, 1));
            setData(stack, next.charges() <= 0 ? next.withLit(false) : next);
        }
    }

    /** 反対の手の魔石の魔素で、回数を戻す（1回分＝魔素5） */
    private void recharge(ServerPlayer player, ItemStack stack) {
        ItemStack stoneStack = Stones.offhandStone(player);
        DeviceData d = data(stack);
        if (stoneStack.isEmpty()) {
            say(player, "反対の手に魔石を持つと、魔素で回数を戻せる");
            return;
        }
        StoneData stone = Stones.get(stoneStack);
        int need = d.max() - d.charges();
        int can = Math.min(need, stone.mana() / 5);
        if (need <= 0) {
            say(player, "回数はいっぱい");
            return;
        }
        if (can <= 0) {
            say(player, "魔石の魔素が足りない（1回分に5）");
            return;
        }
        Stones.set(stoneStack, stone.withMana(stone.mana() - can * 5));
        setData(stack, d.withCharges(d.charges() + can));
        say(player, "回数を戻した（" + (d.charges() + can) + "/" + d.max() + "）");
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 0.6f, 1.4f);
    }

    // ===== 巻物に込める =====

    /** 反対の手に白紙の巻物があれば、その魔法を込める（SkillActions から呼ぶ）。込めたら true */
    public static boolean captureIntoScroll(ServerPlayer player, Skill skill, double multiplier) {
        ItemStack off = player.getOffhandItem();
        if (!off.is(ArtificeItems.SCROLL_ITEM.get())) {
            return false;
        }
        ScrollData blank = off.get(ArtificeItems.SCROLL.get());
        if (blank != null && blank.skill().isPresent()) {
            return false;
        }
        int tier = blank == null ? 1 : blank.tier();
        double power = Math.min(Skill.magicPower(player) * multiplier, ScrollData.powerCap(tier));
        ItemStack written = off.split(1);
        written.set(ArtificeItems.SCROLL.get(), new ScrollData(tier, Optional.of(skill.id()),
                Optional.of(io.github.seel110.magic.Elements.current(player).id), power, player.getName().getString()));
        if (!player.getInventory().add(written)) {
            player.drop(written, false);
        }
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ENCHANTMENT_TABLE_USE, SoundSource.PLAYERS, 1f, 1.2f);
        say(player, "巻物に魔法を込めた");
        return true;
    }

    // ===== 対の水晶 =====

    /** 対の水晶を持つ相手に呼びかける。message が null なら呼び出しだけ */
    public static boolean call(ServerPlayer from, ItemStack crystal, String message) {
        UUID pair = crystal.get(ArtificeItems.PAIR.get());
        if (pair == null) {
            say(from, "この水晶には対がない");
            return false;
        }
        for (ServerPlayer other : from.server.getPlayerList().getPlayers()) {
            if (other == from || !holdsPair(other, pair)) {
                continue;
            }
            String where;
            if (other.level() == from.level()) {
                double dx = from.getX() - other.getX();
                double dz = from.getZ() - other.getZ();
                where = io.github.seel110.hunter.HunterSkills.direction(other, from.position()) + "・" + (int) Math.sqrt(dx * dx + dz * dz) + "ブロック";
            } else {
                where = "別の世界";
            }
            Component text = Component.literal("《対の水晶》" + from.getName().getString() + "（" + where + "）")
                    .withStyle(ChatFormatting.AQUA);
            if (message != null) {
                text = text.copy().append(Component.literal("：" + message).withStyle(ChatFormatting.WHITE));
            }
            other.sendSystemMessage(text);
            ((ServerLevel) other.level()).playSound(null, other.blockPosition(), SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 1f, 1.6f);
            say(from, "水晶が震えた（" + other.getName().getString() + "に届いた）");
            return true;
        }
        say(from, "対の水晶を持つ人が見つからない");
        return false;
    }

    private static boolean holdsPair(ServerPlayer player, UUID pair) {
        for (ItemStack stack : player.getInventory().items) {
            if (pair.equals(stack.get(ArtificeItems.PAIR.get()))) {
                return true;
            }
        }
        return pair.equals(player.getOffhandItem().get(ArtificeItems.PAIR.get()));
    }

    // ===== 見た目 =====

    @Override
    public boolean isBarVisible(ItemStack stack) {
        DeviceData d = data(stack);
        return (kind == Kind.FLASK && d.flaskCapacity() > 0) || d.max() > 0;
    }

    @Override
    public int getBarWidth(ItemStack stack) {
        DeviceData d = data(stack);
        if (kind == Kind.FLASK) {
            return Math.round(13f * d.stored() / Math.max(1, d.flaskCapacity()));
        }
        return Math.round(13f * d.charges() / Math.max(1, d.max()));
    }

    @Override
    public int getBarColor(ItemStack stack) {
        return kind == Kind.FLASK ? 0x5AA0FF : 0xC48AF5;
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return (kind == Kind.LAMP && data(stack).lit())
                || (kind == Kind.SCROLL && stack.has(ArtificeItems.SCROLL.get()) && stack.get(ArtificeItems.SCROLL.get()).skill().isPresent());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        DeviceData d = data(stack);
        ChatFormatting gray = ChatFormatting.GRAY;
        switch (kind) {
            case FLASK -> lines.add(Component.literal("魔素：" + d.stored() + " / " + d.flaskCapacity()).withStyle(ChatFormatting.BLUE));
            case SCROLL -> {
                ScrollData s = stack.get(ArtificeItems.SCROLL.get());
                if (s == null || s.skill().isEmpty()) {
                    lines.add(Component.literal("白紙（反対の手に持って魔法を唱えると込められる）").withStyle(gray));
                    lines.add(Component.literal("込められる威力：×" + String.format("%.1f", ScrollData.powerCap(s == null ? 1 : s.tier()))).withStyle(gray));
                } else {
                    String name = Component.translatable("skill." + s.skill().get().getNamespace() + "." + s.skill().get().getPath()).getString();
                    String el = s.element().flatMap(MagicElement::byId).map(e -> "（" + e.label + "）").orElse("");
                    lines.add(Component.literal("込めた魔法：" + name + el).withStyle(ChatFormatting.LIGHT_PURPLE));
                    lines.add(Component.literal("威力：×" + String.format("%.2f", s.power()) + "　込めた人：" + s.by()).withStyle(gray));
                    lines.add(Component.literal("右クリックで一度だけ放つ").withStyle(gray));
                }
            }
            default -> {
                if (d.max() > 0) {
                    lines.add(Component.literal("回数：" + d.charges() + " / " + d.max() + "　動力：強さ" + d.tier()).withStyle(gray));
                }
                if (kind == Kind.CRYSTAL && stack.has(ArtificeItems.PAIR.get())) {
                    lines.add(Component.literal("対の印：" + stack.get(ArtificeItems.PAIR.get()).toString().substring(0, 8)).withStyle(ChatFormatting.AQUA));
                }
                if (kind == Kind.LAMP) {
                    lines.add(Component.literal(d.lit() ? "灯している" : "消している").withStyle(gray));
                }
                if (kind.carried()) {
                    if (d.max() <= 0) {
                        lines.add(Component.literal("動力：強さ" + d.tier()).withStyle(gray));
                    }
                    lines.add(Component.translatable("item.renatus." + net.minecraft.core.registries.BuiltInRegistries.ITEM
                            .getKey(this).getPath() + ".desc").withStyle(ChatFormatting.DARK_AQUA));
                }
            }
        }
        d.maker().ifPresent(m -> lines.add(Component.literal("銘：" + m).withStyle(ChatFormatting.GOLD)));
    }
}
