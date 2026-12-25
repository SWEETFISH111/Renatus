package io.github.seel110.brew;

import com.mojang.serialization.MapCodec;
import io.github.seel110.cook.Tastes;
import io.github.seel110.race.RaceMechanics;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * 酒樽（誰でも使える）とドワーフの酒樽（名匠の道のドワーフが、空の酒樽に鉄の延べ棒4つで箍を締め直して作る）。
 * - 元になる材料を持って右クリック：仕込む（8杯分まで。同じ種類だけ）
 * - 味付けの材料を持って右クリック：味付け（4つまで）
 * - ガラス瓶を持って右クリック：1杯くむ
 * - 素手で右クリック：中身を見る（ドワーフの酒樽は熟成の具合も見える）／しゃがんで素手：中身を捨てる
 */
public class BarrelBlock extends BaseEntityBlock {

    public static final MapCodec<BarrelBlock> CODEC = simpleCodec(p -> new BarrelBlock(p, false));

    final boolean dwarf;

    public BarrelBlock(Properties properties, boolean dwarf) {
        super(properties);
        this.dwarf = dwarf;
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new BarrelBlockEntity(pos, state);
    }

    private static void say(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text), true);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
                                              InteractionHand hand, BlockHitResult hit) {
        if (!(level.getBlockEntity(pos) instanceof BarrelBlockEntity barrel)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (level.isClientSide()) {
            return ItemInteractionResult.SUCCESS;
        }
        ServerPlayer sp = (ServerPlayer) player;
        boolean creative = player.getAbilities().instabuild;
        // 名匠の道：空の酒樽を、ドワーフの酒樽に締め直す
        if (stack.is(Items.IRON_INGOT) && !dwarf) {
            if (!RaceMechanics.has(sp, "master_craft")) {
                say(sp, "箍を締め直す腕がない（名匠の道のドワーフだけ）");
                return ItemInteractionResult.CONSUME;
            }
            if (!barrel.base.isEmpty()) {
                say(sp, "中身を空にしてから締め直す");
                return ItemInteractionResult.CONSUME;
            }
            if (stack.getCount() < 4 && !creative) {
                say(sp, "鉄の延べ棒が4つ要る");
                return ItemInteractionResult.CONSUME;
            }
            if (!creative) {
                stack.shrink(4);
            }
            level.setBlockAndUpdate(pos, BrewItems.DWARF_BARREL.get().defaultBlockState());
            level.playSound(null, pos, SoundEvents.ANVIL_USE, SoundSource.BLOCKS, 0.7f, 1.2f);
            sp.displayClientMessage(Component.literal("《ドワーフの酒樽》に締め直した").withStyle(ChatFormatting.GOLD), false);
            return ItemInteractionResult.CONSUME;
        }
        // くむ
        if (stack.is(Items.GLASS_BOTTLE)) {
            if (barrel.base.isEmpty() || barrel.count <= 0) {
                say(sp, "樽は空だ");
                return ItemInteractionResult.CONSUME;
            }
            String kind = barrel.kind();
            if (kind.isEmpty()) {
                say(sp, barrel.base.equals("spirits") ? "蒸留酒は、果物を漬けるか、ドワーフの酒樽で寝かせて火酒にする"
                        : "できた酒には果物を漬ける");
                return ItemInteractionResult.CONSUME;
            }
            double days = barrel.days();
            if (days < 0.25) {
                say(sp, "仕込んだばかりで、まだ酒になっていない");
                return ItemInteractionResult.CONSUME;
            }
            boolean d = barrel.dwarf();
            int stage = Brewing.stage(kind, days, d);
            Tastes t = barrel.tastes();
            if (stage == 3) {
                t = t.plus(Tastes.single(2, 3));
            }
            BrewData data = new BrewData(kind, Brewing.quality(kind, days, d), t, stage == 3);
            ItemStack drink = new ItemStack(BrewItems.BREW.get());
            drink.set(BrewItems.BREW_DATA.get(), data);
            if (!creative) {
                stack.shrink(1);
            }
            if (!player.getInventory().add(drink)) {
                player.drop(drink, false);
            }
            barrel.count--;
            if (barrel.count <= 0) {
                barrel.clear();
            }
            barrel.setChanged();
            level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 1f, 0.9f);
            say(sp, "《" + data.name() + "》をくんだ（残り" + barrel.count + "杯）");
            io.github.seel110.job.ProficiencyEvents.onWork(sp, "brew.barrel", drink, 0.6 + 0.4 * data.quality());
            return ItemInteractionResult.CONSUME;
        }
        // 仕込む
        String base = Brewing.baseKind(stack);
        boolean asFlavour = !barrel.base.isEmpty() && !base.equals(barrel.base) && Brewing.flavour(stack) != null;
        if (!base.isEmpty() && !asFlavour) {
            if (!barrel.base.isEmpty() && !barrel.base.equals(base)) {
                say(sp, "ちがう酒は混ぜられない");
                return ItemInteractionResult.CONSUME;
            }
            if (barrel.count >= Brewing.MAX_COUNT) {
                say(sp, "樽はいっぱいだ（" + Brewing.MAX_COUNT + "杯分まで）");
                return ItemInteractionResult.CONSUME;
            }
            if (barrel.base.isEmpty()) {
                barrel.base = base;
            }
            barrel.count++;
            barrel.start = level.getGameTime();
            if (base.equals("spirits") && stack.has(BrewItems.AROMA.get())) {
                int[] a = stack.get(BrewItems.AROMA.get()).array();
                for (int i = 0; i < 5; i++) {
                    barrel.taste[i] = Math.min(barrel.taste[i] + a[i], 8);
                }
            }
            if (base.equals("steep") && stack.has(BrewItems.BREW_DATA.get())) {
                int[] a = stack.get(BrewItems.BREW_DATA.get()).taste().array();
                for (int i = 0; i < 5; i++) {
                    barrel.taste[i] = Math.min(barrel.taste[i] + a[i] / 2, 8);
                }
            }
            if (!creative) {
                ItemStack rest = stack.is(Items.HONEY_BOTTLE) || stack.is(BrewItems.BREW.get()) || stack.is(io.github.seel110.medicine.MedicineItems.SPIRITS.get())
                        ? new ItemStack(Items.GLASS_BOTTLE) : ItemStack.EMPTY;
                stack.shrink(1);
                if (!rest.isEmpty() && !player.getInventory().add(rest)) {
                    player.drop(rest, false);
                }
            }
            barrel.setChanged();
            level.playSound(null, pos, SoundEvents.BREWING_STAND_BREW, SoundSource.BLOCKS, 0.6f, 0.8f);
            say(sp, BrewData.kindName(previewKind(barrel)) + "を仕込んだ（" + barrel.count + "杯分）");
            return ItemInteractionResult.CONSUME;
        }
        Tastes flavour = Brewing.flavour(stack);
        if (flavour != null) {
            if (barrel.base.isEmpty()) {
                say(sp, "先に元になる材料（小麦・果物・ハチミツ・蒸留酒）を仕込む");
                return ItemInteractionResult.CONSUME;
            }
            if (barrel.flavours >= Brewing.MAX_FLAVOURS) {
                say(sp, "味付けはもう十分だ（" + Brewing.MAX_FLAVOURS + "つまで）");
                return ItemInteractionResult.CONSUME;
            }
            int[] a = flavour.array();
            for (int i = 0; i < 5; i++) {
                barrel.taste[i] = Math.min(barrel.taste[i] + a[i], 8);
            }
            barrel.flavours++;
            if (Brewing.isFruit(stack)) {
                barrel.fruitAdded = true;
            }
            if (!creative) {
                stack.shrink(1);
            }
            barrel.setChanged();
            level.playSound(null, pos, SoundEvents.GENERIC_SPLASH, SoundSource.BLOCKS, 0.4f, 1.3f);
            say(sp, "味付けした（" + barrel.tastes().describe() + "）");
            return ItemInteractionResult.CONSUME;
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    private static String previewKind(BarrelBlockEntity barrel) {
        String k = barrel.kind();
        if (!k.isEmpty()) {
            return k;
        }
        return barrel.base.equals("spirits") ? "spirits" : "steep";
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (!(level.getBlockEntity(pos) instanceof BarrelBlockEntity barrel) || !(player instanceof ServerPlayer sp)) {
            return InteractionResult.PASS;
        }
        if (barrel.base.isEmpty()) {
            say(sp, dwarf ? "空のドワーフの酒樽" : "空の酒樽");
            return InteractionResult.CONSUME;
        }
        if (player.isShiftKeyDown()) {
            barrel.clear();
            level.playSound(null, pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 0.8f, 1f);
            say(sp, "中身を捨てた");
            return InteractionResult.CONSUME;
        }
        String kind = barrel.kind();
        double days = barrel.days();
        StringBuilder sb = new StringBuilder();
        sb.append(kind.isEmpty() ? (barrel.base.equals("spirits") ? "蒸留酒" : "酒") + "（果物を漬けるのを待っている）" : BrewData.kindName(kind))
                .append("・").append(barrel.count).append("杯分・寝かせて").append(String.format("%.1f", days / (barrel.dwarf() ? 2.0 : 1.0))).append("日")
                .append("・味：").append(barrel.tastes().describe());
        if (barrel.dwarf() && !kind.isEmpty()) {
            sb.append("・").append(Brewing.stageName(Brewing.stage(kind, days, true)));
        }
        sp.displayClientMessage(Component.literal(sb.toString()).withStyle(ChatFormatting.YELLOW), false);
        return InteractionResult.CONSUME;
    }
}
