package io.github.seel110.network;

import io.github.seel110.Renatus;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * サーバー → クライアント：技能を使ったので、クールダウンを表示してほしい。
 *
 * @param skill 技能ID
 * @param ticks 使えるようになるまでの時間
 */
public record SkillCooldownPayload(ResourceLocation skill, int ticks) implements CustomPacketPayload {

    public static final Type<SkillCooldownPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "skill_cooldown"));

    public static final StreamCodec<ByteBuf, SkillCooldownPayload> STREAM_CODEC = StreamCodec.composite(
            ResourceLocation.STREAM_CODEC, SkillCooldownPayload::skill,
            ByteBufCodecs.VAR_INT, SkillCooldownPayload::ticks,
            SkillCooldownPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
