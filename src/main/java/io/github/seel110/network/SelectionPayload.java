package io.github.seel110.network;

import io.github.seel110.Renatus;
import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.Profiles;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.stats.Mana;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.Optional;

/**
 * クライアント → サーバー：選択画面で選んだ種族と職業。
 * サーバー側で必ず検証する（選べる状態か、存在する種族・職業か）。
 *
 * @param race 選んだ種族
 * @param job  選んだ職業。すでに職業を持っている（転生時）なら空
 */
public record SelectionPayload(ResourceLocation race, Optional<ResourceLocation> job) implements CustomPacketPayload {

    public static final Type<SelectionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "selection"));

    public static final StreamCodec<ByteBuf, SelectionPayload> STREAM_CODEC = StreamCodec.composite(
            ResourceLocation.STREAM_CODEC, SelectionPayload::race,
            ByteBufCodecs.optional(ResourceLocation.STREAM_CODEC), SelectionPayload::job,
            SelectionPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** サーバーで受け取ったとき */
    public static void handleOnServer(SelectionPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) {
            return;
        }
        PlayerProfile profile = Profiles.get(player);

        // 種族を選べるのは、種族が未選択のとき（初回・転生直後）だけ
        if (profile.body().race().isPresent()) {
            return;
        }
        boolean selectable = player.registryAccess().registryOrThrow(RenatusRegistries.RACE)
                .getOptional(payload.race()).map(race -> race.selectable()).orElse(false);
        if (!selectable) {
            player.sendSystemMessage(Component.literal("[Renatus] その種族は選べません"));
            return;
        }

        // 職業を選べるのは、職業が未選択のときだけ（職業は魂側なので転生しても残る）
        boolean needsJob = profile.soul().job().isEmpty();
        if (needsJob) {
            if (payload.job().isEmpty()
                    || !player.registryAccess().registryOrThrow(RenatusRegistries.JOB).getOptional(payload.job().get())
                    .map(job -> job.selectable() && !job.isProduction()).orElse(false)) {
                player.sendSystemMessage(Component.literal("[Renatus] 職業を選んでください"));
                return;
            }
        }

        // 新しい人生：進化まわりの肉体のデータを空にする
        player.setData(io.github.seel110.profile.RenatusAttachments.EVO_BODY, io.github.seel110.race.EvoBody.EMPTY);
        Profiles.update(player, p -> {
            PlayerProfile updated = p.withBody(p.body().withRace(payload.race()));
            if (needsJob) {
                updated = updated.withSoul(updated.soul().withJob(payload.job().get()));
            }
            return updated;
        });
        // 生まれたときの姿の技能と、選ぶもの（獣の血・使い魔など）
        io.github.seel110.race.RaceMechanics.onBorn(player, payload.race());
        player.setHealth(player.getMaxHealth());
        Mana.fill(player);
    }
}
