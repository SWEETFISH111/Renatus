package io.github.seel110.network;

import io.github.seel110.Renatus;
import io.github.seel110.profile.RenatusAttachments;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * サーバー → 本人のクライアント：現在の魔素量だけを送る小さいパケット。
 * 魔素は毎秒のように変わるので、データ全体（ProfileSyncPayload）ではなくこれを使う。
 */
public record ManaSyncPayload(double current) implements CustomPacketPayload {

    public static final Type<ManaSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "mana_sync"));

    public static final StreamCodec<ByteBuf, ManaSyncPayload> STREAM_CODEC =
            ByteBufCodecs.DOUBLE.map(ManaSyncPayload::new, ManaSyncPayload::current);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleOnClient(ManaSyncPayload payload, IPayloadContext context) {
        Player player = context.player();
        var profile = player.getData(RenatusAttachments.PROFILE);
        player.setData(RenatusAttachments.PROFILE, profile.withBody(profile.body().withCurrentMana(payload.current())));
    }
}
