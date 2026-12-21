package io.github.seel110.villager;

import io.github.seel110.Renatus;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.List;

/** 診療所の画面のやりとり */
public final class ClinicPayloads {

    private ClinicPayloads() {
    }

    /**
     * 治療の選択肢
     * @param kind      first_aid（応急処置）／treat（治療）／restore（器の修復）
     * @param emeralds  エメラルドの数
     * @param materials 求められる素材
     * @param problem   選べない理由（空なら選べる）：skill／materials
     */
    public record Option(String kind, int emeralds, List<ItemStack> materials, String problem) {
        public static final StreamCodec<RegistryFriendlyByteBuf, Option> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Option::kind,
                ByteBufCodecs.VAR_INT, Option::emeralds,
                ItemStack.STREAM_CODEC.apply(ByteBufCodecs.list()), Option::materials,
                ByteBufCodecs.STRING_UTF8, Option::problem,
                Option::new);
    }

    public record Entry(ResourceLocation ailment, List<Option> options) {
        public static final StreamCodec<RegistryFriendlyByteBuf, Entry> STREAM_CODEC = StreamCodec.composite(
                ResourceLocation.STREAM_CODEC, Entry::ailment,
                Option.STREAM_CODEC.apply(ByteBufCodecs.list()), Entry::options,
                Entry::new);
    }

    /** サーバー → クライアント：診療所の画面を開く（開いていれば中身を差し替える） */
    public record Open(int villager, int level, boolean diagnosed, int diagnoseCost, boolean emeraldsOk,
                       List<Entry> entries) implements CustomPacketPayload {
        public static final Type<Open> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "clinic_open"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Open> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Open::villager,
                ByteBufCodecs.VAR_INT, Open::level,
                ByteBufCodecs.BOOL, Open::diagnosed,
                ByteBufCodecs.VAR_INT, Open::diagnoseCost,
                ByteBufCodecs.BOOL, Open::emeraldsOk,
                Entry.STREAM_CODEC.apply(ByteBufCodecs.list()), Open::entries,
                Open::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** クライアント → サーバー：診察を頼む（ailment 空）／治療を頼む */
    public record Action(int villager, String ailment, int option) implements CustomPacketPayload {
        public static final Type<Action> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "clinic_action"));
        public static final StreamCodec<ByteBuf, Action> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Action::villager,
                ByteBufCodecs.STRING_UTF8, Action::ailment,
                ByteBufCodecs.VAR_INT, Action::option,
                Action::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handleOnServer(Action payload, IPayloadContext context) {
            context.enqueueWork(() -> {
                if (context.player() instanceof ServerPlayer player) {
                    Clinic.handle(player, payload);
                }
            });
        }
    }
}
