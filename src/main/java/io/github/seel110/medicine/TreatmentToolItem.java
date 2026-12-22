package io.github.seel110.medicine;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * ケガの手当ての道具（包帯・添え木・湿布）。右クリックで自分に、相手を右クリックで相手に使う。
 * 合うケガがあったときだけ消費する。
 */
public class TreatmentToolItem extends Item {

    private final String tool;

    public TreatmentToolItem(String tool, Properties properties) {
        super(properties);
        this.tool = tool;
    }

    /** 手当ての種類（bandage・splint・poultice・suture） */
    public String tool() {
        return tool;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide() && Treatments.applyTool(player, player, tool)) {
            stack.consume(1, player);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public InteractionResult interactLivingEntity(ItemStack stack, Player player, LivingEntity target, InteractionHand hand) {
        if (player.level().isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            Item item = stack.getItem();
            Treatments.withConsent(serverPlayer, target, getDescription(), treater -> {
                ItemStack held = treater.getItemInHand(hand);
                if (held.is(item) && Treatments.applyTool(treater, target, tool)) {
                    held.consume(1, treater);
                }
            });
        }
        return InteractionResult.CONSUME;
    }
}
