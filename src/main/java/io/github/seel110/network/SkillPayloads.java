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
 * 技能バーまわりのクライアント → サーバーのパケット。
 */
public final class SkillPayloads {

    private SkillPayloads() {
    }

    /** 技能バーの slot 番目のキーを押した（詠唱のない技能は発動、ある技能は詠唱開始） */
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

    /** 技能バーの slot 番目のキーを離した（詠唱技能の発射・やり直し） */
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

    /**
     * 技能キーを押した・離した瞬間に、クライアントの画面で狙っていた相手（なければ -1）。
     * 動きの速い相手でも、見えたとおりに当たるように使う（サーバーで確かめてから。Missiles.hitscan）
     */
    public record ClientAim(int entityId) implements CustomPacketPayload {

        public static final Type<ClientAim> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "client_aim"));

        public static final StreamCodec<ByteBuf, ClientAim> STREAM_CODEC =
                ByteBufCodecs.VAR_INT.map(ClientAim::new, ClientAim::entityId);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handleOnServer(ClientAim payload, IPayloadContext context) {
            if (context.player() instanceof ServerPlayer player) {
                io.github.seel110.magic.Missiles.reportAim(player, payload.entityId());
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

    /** 技能バーの slot 番目に技能を入れる／外す（技能ツリー画面で操作） */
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
            if (payload.slot() < 0 || payload.slot() >= PlayerProfile.SKILL_BAR_TOTAL) {
                return;
            }
            if (payload.skill().isPresent()) {
                ResourceLocation id = payload.skill().get();
                // 持っているアクティブ技能だけ入れられる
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
