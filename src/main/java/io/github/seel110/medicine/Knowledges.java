package io.github.seel110.medicine;

import io.github.seel110.Renatus;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * 手帳（知識）の保存と同期の窓口。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Knowledges {

    /** 知識（登録は RenatusAttachments） */
    public static final Supplier<AttachmentType<Knowledge>> KNOWLEDGE = io.github.seel110.profile.RenatusAttachments.KNOWLEDGE;

    private Knowledges() {
    }

    public static Knowledge get(Player player) {
        return player.getData(KNOWLEDGE);
    }

    /** 書き換えて、クライアントに送る。プレイヤー以外には何もしない */
    public static void update(LivingEntity entity, UnaryOperator<Knowledge> change) {
        if (entity instanceof ServerPlayer player) {
            Knowledge before = player.getData(KNOWLEDGE);
            Knowledge after = change.apply(before);
            if (!after.equals(before)) {
                player.setData(KNOWLEDGE, after);
                sync(player);
            }
        }
    }

    public static void sync(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new SyncPayload(player.getData(KNOWLEDGE)));
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            sync(player);
        }
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            sync(player);
        }
    }

    @SubscribeEvent
    public static void onDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            sync(player);
        }
    }

    /** 知識をクライアントに送るパケット */
    public record SyncPayload(Knowledge knowledge) implements CustomPacketPayload {
        public static final Type<SyncPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "knowledge_sync"));
        public static final StreamCodec<ByteBuf, SyncPayload> STREAM_CODEC =
                ByteBufCodecs.fromCodec(Knowledge.CODEC).map(SyncPayload::new, SyncPayload::knowledge);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handleOnClient(SyncPayload payload, IPayloadContext context) {
            context.enqueueWork(() -> {
                Player player = context.player();
                if (player != null) {
                    player.setData(KNOWLEDGE, payload.knowledge());
                }
            });
        }
    }
}
