package io.github.seel110.network;

import io.github.seel110.Renatus;
import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.Profiles;
import io.github.seel110.skill.SkillActions;
import io.github.seel110.skill.Skills;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.Optional;

/**
 * スキルバーまわりのクライアント → サーバーのパケット。
 */
public final class SkillPayloads {

    private SkillPayloads() {
    }

    /** スキルバーの slot 番目のキーを押した（詠唱のないスキルは発動、あるスキルは詠唱開始） */
    public record UseSkill(int slot) implements CustomPacketPayload {

        public static final Type<UseSkill> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "use_skill"));

        public static final StreamCodec<ByteBuf, UseSkill> STREAM_CODEC =
                ByteBufCodecs.VAR_INT.map(UseSkill::new, UseSkill::slot);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handleOnServer(UseSkill payload, IPayloadContext context) {
            if (context.player() instanceof ServerPlayer player) {
                SkillActions.useSlot(player, payload.slot());
            }
        }
    }

    /** スキルバーの slot 番目のキーを離した（詠唱スキルの発射・やり直し） */
    public record ReleaseSkill(int slot) implements CustomPacketPayload {

        public static final Type<ReleaseSkill> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "release_skill"));

        public static final StreamCodec<ByteBuf, ReleaseSkill> STREAM_CODEC =
                ByteBufCodecs.VAR_INT.map(ReleaseSkill::new, ReleaseSkill::slot);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handleOnServer(ReleaseSkill payload, IPayloadContext context) {
            if (context.player() instanceof ServerPlayer player) {
                SkillActions.releaseSlot(player, payload.slot());
            }
        }
    }

    /** ストックキーを押した（魔法保存） */
    public record StockKey() implements CustomPacketPayload {

        public static final StockKey INSTANCE = new StockKey();

        public static final Type<StockKey> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "stock_key"));

        public static final StreamCodec<ByteBuf, StockKey> STREAM_CODEC = StreamCodec.unit(INSTANCE);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handleOnServer(StockKey payload, IPayloadContext context) {
            if (context.player() instanceof ServerPlayer player) {
                SkillActions.stockKey(player);
            }
        }
    }

    /** スキルバーの slot 番目にスキルを入れる／外す（スキルツリー画面で操作） */
    public record AssignSkill(int slot, Optional<ResourceLocation> skill) implements CustomPacketPayload {

        public static final Type<AssignSkill> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "assign_skill"));

        public static final StreamCodec<ByteBuf, AssignSkill> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, AssignSkill::slot,
                ByteBufCodecs.optional(ResourceLocation.STREAM_CODEC), AssignSkill::skill,
                AssignSkill::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handleOnServer(AssignSkill payload, IPayloadContext context) {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            if (payload.slot() < 0 || payload.slot() >= PlayerProfile.SKILL_BAR_SIZE) {
                return;
            }
            if (payload.skill().isPresent()) {
                ResourceLocation id = payload.skill().get();
                // 持っているアクティブスキルだけ入れられる
                boolean owned = Profiles.get(player).skills().contains(id);
                boolean active = Skills.get(id).map(s -> !s.isPassive()).orElse(false);
                if (!owned || !active) {
                    return;
                }
            }
            Profiles.update(player, p -> p.withSlot(payload.slot(), payload.skill()));
        }
    }
}
