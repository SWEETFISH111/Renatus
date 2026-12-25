package io.github.seel110.party;

import io.github.seel110.Renatus;
import io.github.seel110.ailment.AilmentCategory;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.death.Downed;
import io.github.seel110.stats.Mana;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** パーティの画面と仲間の様子の表示のためのパケット */
@EventBusSubscriber(modid = Renatus.MODID)
public final class PartyPayloads {

    private PartyPayloads() {
    }

    /**
     * 仲間一人の様子。不在なら online=false で、ほかは0。
     * injuries はケガの名前の翻訳キー（体を見れば分かる）、diseases は病気の数（名前は本人も知らないことがある）。
     */
    public record Member(UUID id, String name, boolean online, float health, float maxHealth, float mana, float maxMana,
                         int downedTicks, List<String> injuries, int diseases, String dimension, double x, double y, double z) {
        public static final StreamCodec<ByteBuf, Member> CODEC = new StreamCodec<>() {
            @Override
            public Member decode(ByteBuf buf) {
                UUID id = UUIDUtil.STREAM_CODEC.decode(buf);
                String name = ByteBufCodecs.STRING_UTF8.decode(buf);
                boolean online = buf.readBoolean();
                float health = buf.readFloat();
                float maxHealth = buf.readFloat();
                float mana = buf.readFloat();
                float maxMana = buf.readFloat();
                int downed = buf.readInt();
                int n = buf.readByte();
                List<String> injuries = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    injuries.add(ByteBufCodecs.STRING_UTF8.decode(buf));
                }
                int diseases = buf.readByte();
                String dimension = ByteBufCodecs.STRING_UTF8.decode(buf);
                return new Member(id, name, online, health, maxHealth, mana, maxMana, downed, injuries, diseases, dimension,
                        buf.readDouble(), buf.readDouble(), buf.readDouble());
            }

            @Override
            public void encode(ByteBuf buf, Member m) {
                UUIDUtil.STREAM_CODEC.encode(buf, m.id());
                ByteBufCodecs.STRING_UTF8.encode(buf, m.name());
                buf.writeBoolean(m.online());
                buf.writeFloat(m.health());
                buf.writeFloat(m.maxHealth());
                buf.writeFloat(m.mana());
                buf.writeFloat(m.maxMana());
                buf.writeInt(m.downedTicks());
                int n = Math.min(4, m.injuries().size());
                buf.writeByte(n);
                for (int i = 0; i < n; i++) {
                    ByteBufCodecs.STRING_UTF8.encode(buf, m.injuries().get(i));
                }
                buf.writeByte(Math.min(127, m.diseases()));
                ByteBufCodecs.STRING_UTF8.encode(buf, m.dimension());
                buf.writeDouble(m.x());
                buf.writeDouble(m.y());
                buf.writeDouble(m.z());
            }
        };
    }

    /** 誘える人（オンラインで、同じパーティでない人） */
    public record Candidate(UUID id, String name) {
        public static final StreamCodec<ByteBuf, Candidate> CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, Candidate::id, ByteBufCodecs.STRING_UTF8, Candidate::name, Candidate::new);
    }

    /** 自分のパーティの様子（members が空ならパーティに入っていない） */
    public record State(List<Member> members, UUID leader, boolean friendlyFire, Optional<Candidate> invite,
                        List<Candidate> candidates) implements CustomPacketPayload {
        public static final Type<State> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "party_state"));
        public static final StreamCodec<RegistryFriendlyByteBuf, State> STREAM_CODEC = StreamCodec.composite(
                Member.CODEC.apply(ByteBufCodecs.list()), State::members,
                UUIDUtil.STREAM_CODEC, State::leader,
                ByteBufCodecs.BOOL, State::friendlyFire,
                ByteBufCodecs.optional(Candidate.CODEC), State::invite,
                Candidate.CODEC.apply(ByteBufCodecs.list()), State::candidates,
                State::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 画面のボタン。action：invite / accept / decline / leave / kick / ff_on / ff_off */
    public record Action(String action, UUID target) implements CustomPacketPayload {
        public static final Type<Action> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "party_action"));
        public static final StreamCodec<ByteBuf, Action> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Action::action, UUIDUtil.STREAM_CODEC, Action::target, Action::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        static void handle(Action payload, IPayloadContext context) {
            context.enqueueWork(() -> {
                if (!(context.player() instanceof ServerPlayer player) || player.getServer() == null) {
                    return;
                }
                ServerPlayer target = player.getServer().getPlayerList().getPlayer(payload.target());
                switch (payload.action()) {
                    case "invite" -> {
                        if (target != null) {
                            Party.invite(player, target);
                        }
                    }
                    case "accept" -> Party.accept(player);
                    case "decline" -> Party.decline(player);
                    case "leave" -> Party.leave(player);
                    case "kick" -> Party.kick(player, payload.target());
                    case "ff_on" -> Party.setFriendlyFire(player, true);
                    case "ff_off" -> Party.setFriendlyFire(player, false);
                    default -> {
                    }
                }
                sendState(player);
            });
        }
    }

    @SubscribeEvent
    public static void onRegister(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToClient(State.TYPE, State.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> io.github.seel110.client.PartyClient.receive(payload)));
        registrar.playToServer(Action.TYPE, Action.STREAM_CODEC, Action::handle);
    }

    static Member member(MinecraftServer server, UUID id) {
        ServerPlayer p = server.getPlayerList().getPlayer(id);
        if (p == null) {
            return new Member(id, Party.nameOf(id), false, 0, 0, 0, 0, 0, List.of(), 0, "", 0, 0, 0);
        }
        List<String> injuries = new ArrayList<>();
        int diseases = 0;
        for (ResourceLocation ailment : Ailments.of(p).keySet()) {
            var def = Ailments.definition(p, ailment);
            if (def.isPresent() && def.get().category() == AilmentCategory.INJURY) {
                injuries.add("ailment." + ailment.getNamespace() + "." + ailment.getPath());
            } else {
                diseases++;
            }
        }
        return new Member(id, p.getGameProfile().getName(), true, p.getHealth(), p.getMaxHealth(),
                (float) Mana.current(p), (float) Mana.max(p), Downed.ticksLeft(p), injuries, diseases,
                p.level().dimension().location().toString(), p.getX(), p.getY(), p.getZ());
    }

    /** その人に、その人のパーティの様子を送る */
    public static void sendState(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        List<Member> members = new ArrayList<>();
        UUID leader = player.getUUID();
        boolean ff = false;
        Optional<Party.Group> group = Party.group(player.getUUID());
        if (group.isPresent()) {
            leader = group.get().leader();
            ff = group.get().friendlyFire();
            for (UUID id : group.get().members()) {
                members.add(member(server, id));
            }
        }
        Optional<Candidate> invite = Party.inviter(player.getUUID()).map(id -> new Candidate(id, Party.nameOf(id)));
        List<Candidate> candidates = new ArrayList<>();
        for (ServerPlayer other : server.getPlayerList().getPlayers()) {
            if (!Party.sameParty(player.getUUID(), other.getUUID())) {
                candidates.add(new Candidate(other.getUUID(), other.getGameProfile().getName()));
            }
        }
        PacketDistributor.sendToPlayer(player, new State(members, leader, ff, invite, candidates));
    }
}
