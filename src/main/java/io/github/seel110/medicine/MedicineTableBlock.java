package io.github.seel110.medicine;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * 調合台（design/renatus-medicine.md「すり鉢と調合台」）。
 * - 薬草を4つまで混ぜられる。溶かすもので薬の形が変わる（水→飲み薬、蜂蜜→軟膏、アルコール→強い薬）
 * - 下に火のついたたき火があると煮詰められる（強さ+1、ただし毒に変わりやすい）
 * - 強さ3まで作れる
 * - 医者の村人の作業場所にもなる（段階2で作る）
 */
public class MedicineTableBlock extends Block {

    public MedicineTableBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!level.isClientSide()) {
            player.openMenu(new SimpleMenuProvider((id, inventory, p) ->
                    new MedicineTableMenu(id, inventory, ContainerLevelAccess.create(level, pos)),
                    Component.translatable("block.renatus.medicine_table")));
        }
        return InteractionResult.sidedSuccess(level.isClientSide());
    }
}
