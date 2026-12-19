package io.github.seel110.profile;

import io.github.seel110.Renatus;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * サーバー → 本人のクライアントへ、Renatusのデータを丸ごと送るパケット。
 * クライアント側でも種族などを知っている必要がある処理（空気の泡の表示、今後のHUDや選択画面）のために使う。
 */
public record ProfileSyncPayload(PlayerProfile profile) implements CustomPacketPayload {

    public static final Type<ProfileSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "profile_sync"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ProfileSyncPayload> STREAM_CODEC =
            ByteBufCodecs.fromCodecWithRegistries(PlayerProfile.CODEC)
                    .map(ProfileSyncPayload::new, ProfileSyncPayload::profile);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** クライアントで受け取ったとき：自分のプレイヤーにデータをセットする（メインスレッドで実行される） */
    public static void handleOnClient(ProfileSyncPayload payload, IPayloadContext context) {
        context.player().setData(RenatusAttachments.PROFILE, payload.profile());
    }
}
