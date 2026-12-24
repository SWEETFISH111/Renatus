package io.github.seel110.guide;

import io.github.seel110.Renatus;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.registries.DeferredItem;

/**
 * 手引き（2026-12-24）。遊び方の本。初めて入ったときに一度だけもらえる。本＋鉱石で作れる。
 * 中身は assets/renatus/guide/*.json（章ごと。足せば増える）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class GuideItems {

    /** もらったかどうか（死んでも消えない PlayerPersisted に書く） */
    private static final String GIVEN = "renatus_guide_given";

    public static final DeferredItem<GuideItem> GUIDE = Renatus.ITEMS.register("guide",
            () -> new GuideItem(new Item.Properties().stacksTo(1).rarity(Rarity.UNCOMMON)));

    private GuideItems() {
    }

    public static void init() {
        // クラスを読み込ませて、登録を済ませる
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        CompoundTag root = player.getPersistentData();
        CompoundTag persisted = root.getCompound(Player.PERSISTED_NBT_TAG);
        if (persisted.getBoolean(GIVEN)) {
            return;
        }
        persisted.putBoolean(GIVEN, true);
        root.put(Player.PERSISTED_NBT_TAG, persisted);
        ItemStack stack = new ItemStack(GUIDE.get());
        if (!player.getInventory().add(stack)) {
            player.drop(stack, false);
        }
        player.sendSystemMessage(Component.literal("《手引きを受け取った。右クリックで開ける》").withStyle(ChatFormatting.GOLD));
    }
}
