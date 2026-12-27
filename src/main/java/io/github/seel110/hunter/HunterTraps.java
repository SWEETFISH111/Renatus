package io.github.seel110.hunter;

import io.github.seel110.party.Party;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 罠の働き。数値はたたき台。
 * - くくり罠：かかった相手は3秒動けない（狩り場の中なら4.5秒）。10秒で仕掛け直る
 * - 鳴子：始点と終点のあいだに糸を張る（16ブロックまで。あいだにブロックがないこと）。糸を横切ると音が鳴り、置いた狩人に場所が届く。
 *   触れた相手は10秒光る（狩り場の中なら20秒）。5秒で仕掛け直る。糸は置いた本人と仲間にだけ見える
 * - 置いた罠は世界ごとに保存する（TrapStore）。サーバーを再起動しても残る
 * - 返しの棘：くくり罠にかかった相手に、出血（1秒ごとに1、5秒）
 * - 置ける数：くくり罠・鳴子それぞれ3つ（罠の心得で6つ）、偽物のブロック16個。超えたら古いものから消える
 */
public final class HunterTraps {

    /** 偽物のブロックの上限 */
    public static final int FAKE_LIMIT = 16;
    /** 鳴子の糸の長さの上限 */
    public static final double LINE_MAX = 16;

    private HunterTraps() {
    }

    public static int rearmTicks(TrapBlock.Kind kind) {
        return kind == TrapBlock.Kind.SNARE ? 200 : 100;
    }

    public static int limit(ServerPlayer player) {
        return Perks.hunter(player, "trap_craft") ? 6 : 3;
    }

    /** 置いた本人か、その仲間か */
    public static boolean isFriend(ServerLevel level, UUID owner, LivingEntity entity) {
        if (owner == null) {
            return false;
        }
        if (entity.getUUID().equals(owner)) {
            return true;
        }
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(owner);
        return player != null && Party.isAlly(player, entity);
    }

    /** くくり罠を置く（数を超えたら古いものを消す） */
    public static void place(ServerPlayer player, BlockPos pos, Block block) {
        ServerLevel level = player.serverLevel();
        level.setBlock(pos, TrapBlock.armed(block), 3);
        if (level.getBlockEntity(pos) instanceof TrapBlockEntity trap) {
            trap.owner = player.getUUID();
            trap.setChanged();
        }
        TrapStore.Type type = block == HunterItems.ALARM_TRAP.get() ? TrapStore.Type.ALARM_BLOCK : TrapStore.Type.SNARE;
        TrapStore.get(level).addBlock(type, player.getUUID(), pos);
        enforce(player, type == TrapStore.Type.SNARE ? Group.SNARE : Group.ALARM, limit(player));
    }

    /** 偽物のブロックを記録する（16個を超えたら古いものから崩れる） */
    public static void addFake(ServerPlayer player, BlockPos pos) {
        TrapStore.get(player.serverLevel()).addBlock(TrapStore.Type.FAKE, player.getUUID(), pos);
        enforce(player, Group.FAKE, FAKE_LIMIT);
    }

    /** 鳴子の糸を張る */
    public static void placeLine(ServerPlayer player, Vec3 a, Vec3 b) {
        TrapStore.get(player.serverLevel()).addLine(player.getUUID(), a, b);
        enforce(player, Group.ALARM, limit(player));
    }

    private enum Group { SNARE, ALARM, FAKE }

    private static Group group(TrapStore.Type t) {
        return switch (t) {
            case SNARE -> Group.SNARE;
            case ALARM_BLOCK, LINE -> Group.ALARM;
            case FAKE -> Group.FAKE;
        };
    }

    /** まだ世界にあるか（読み込まれていない場所はあるものとして数える） */
    private static boolean valid(ServerLevel level, TrapStore.Entry e) {
        if (e.type == TrapStore.Type.LINE || !level.isLoaded(e.pos)) {
            return true;
        }
        BlockState state = level.getBlockState(e.pos);
        return switch (e.type) {
            case SNARE -> state.is(HunterItems.SNARE_TRAP.get());
            case ALARM_BLOCK -> state.is(HunterItems.ALARM_TRAP.get());
            case FAKE -> state.is(HunterItems.FAKE_BLOCK.get());
            default -> true;
        };
    }

    /** 同じ種類の罠が上限を超えたら、どの世界のものでも古い順に消す */
    private static void enforce(ServerPlayer player, Group g, int limit) {
        List<Map.Entry<ServerLevel, TrapStore.Entry>> mine = new ArrayList<>();
        for (ServerLevel level : player.server.getAllLevels()) {
            TrapStore store = TrapStore.get(level);
            for (TrapStore.Entry e : new ArrayList<>(store.entries)) {
                if (!player.getUUID().equals(e.owner) || group(e.type) != g) {
                    continue;
                }
                if (!valid(level, e)) {
                    store.remove(e);
                    continue;
                }
                mine.add(Map.entry(level, e));
            }
        }
        mine.sort(Comparator.comparingLong(m -> m.getValue().seq));
        for (int i = 0; i < mine.size() - limit; i++) {
            ServerLevel level = mine.get(i).getKey();
            TrapStore.Entry e = mine.get(i).getValue();
            TrapStore.get(level).remove(e);
            if (e.type == TrapStore.Type.FAKE) {
                if (level.getBlockEntity(e.pos) instanceof FakeBlockEntity f) {
                    FakeBlock.crumble(level, e.pos, f.mimic);
                }
            } else if (e.type != TrapStore.Type.LINE) {
                level.destroyBlock(e.pos, false);
            }
        }
    }

    /** ブロックの罠・偽物のブロックが壊れたとき */
    public static void forget(Level level, BlockPos pos) {
        if (level instanceof ServerLevel server) {
            TrapStore.get(server).removeAt(pos);
        }
    }

    /** 罠を置いた位置（誘い餌でモンスターを寄せる）。持ち主 → 位置 */
    public static List<Map.Entry<UUID, GlobalPos>> lurePoints(MinecraftServer server) {
        List<Map.Entry<UUID, GlobalPos>> out = new ArrayList<>();
        for (ServerLevel level : server.getAllLevels()) {
            for (TrapStore.Entry e : TrapStore.get(level).entries) {
                if (e.owner == null || e.type == TrapStore.Type.FAKE) {
                    continue;
                }
                BlockPos p = e.type == TrapStore.Type.LINE ? BlockPos.containing(e.a.add(e.b).scale(0.5)) : e.pos;
                out.add(Map.entry(e.owner, GlobalPos.of(level.dimension(), p)));
            }
        }
        return out;
    }

    // ===== 鳴子の糸 =====

    /** 始点から終点まで、あいだにブロックがないか */
    public static boolean clear(Level level, Vec3 a, Vec3 b) {
        HitResult hit = level.clip(new ClipContext(a, b, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        return hit.getType() == HitResult.Type.MISS || hit.getLocation().distanceToSqr(b) < 0.01;
    }

    /** 毎tick（HunterEvents）：糸に触れたものがいないか。5秒ごとに糸が切れていないか、1秒ごとに見える人へ糸を描く */
    public static void tickLines(ServerLevel level) {
        TrapStore store = TrapStore.get(level);
        if (store.entries.isEmpty()) {
            return;
        }
        long now = level.getGameTime();
        for (TrapStore.Entry e : new ArrayList<>(store.entries)) {
            if (e.type != TrapStore.Type.LINE || !level.isLoaded(BlockPos.containing(e.a)) || !level.isLoaded(BlockPos.containing(e.b))) {
                continue;
            }
            if (now % 100 == 0 && !clear(level, e.a, e.b)) {
                store.remove(e);
                ServerPlayer owner = e.owner == null ? null : level.getServer().getPlayerList().getPlayer(e.owner);
                if (owner != null) {
                    owner.displayClientMessage(Component.literal("鳴子の糸が切れた（あいだがふさがった）").withStyle(ChatFormatting.GRAY), false);
                }
                continue;
            }
            boolean armed = now >= e.rearmAt;
            if (armed) {
                AABB box = new AABB(e.a, e.b).inflate(0.5);
                for (LivingEntity victim : level.getEntitiesOfClass(LivingEntity.class, box, LivingEntity::isAlive)) {
                    AABB bb = victim.getBoundingBox();
                    if (!bb.contains(e.a) && !bb.contains(e.b) && bb.clip(e.a, e.b).isEmpty()) {
                        continue;
                    }
                    if (trigger(level, victim.blockPosition(), TrapBlock.Kind.ALARM, e.owner, victim)) {
                        e.rearmAt = now + rearmTicks(TrapBlock.Kind.ALARM);
                        store.setDirty();
                        armed = false;
                        break;
                    }
                }
            }
            if (now % 20 == 0) {
                drawLine(level, e, armed);
            }
        }
    }

    /** 糸を、置いた本人と仲間の画面にだけ、細かい粒で描く（仕掛け直し中は薄く） */
    static void drawLine(ServerLevel level, TrapStore.Entry e, boolean armed) {
        DustParticleOptions dust = new DustParticleOptions(armed ? new Vector3f(0.95f, 0.92f, 0.8f) : new Vector3f(0.45f, 0.45f, 0.45f), 0.4f);
        double len = e.a.distanceTo(e.b);
        int n = Math.max(2, (int) Math.ceil(len / 0.5));
        Vec3 mid = e.a.add(e.b).scale(0.5);
        for (ServerPlayer viewer : level.players()) {
            if (!isFriend(level, e.owner, viewer) || viewer.position().distanceToSqr(mid) > 48 * 48) {
                continue;
            }
            for (int i = 0; i <= n; i++) {
                Vec3 p = e.a.lerp(e.b, i / (double) n);
                level.sendParticles(viewer, dust, false, p.x, p.y, p.z, 1, 0, 0, 0, 0);
            }
        }
    }

    /** @return 発動したら true */
    public static boolean trigger(ServerLevel level, BlockPos pos, TrapBlock.Kind kind, UUID owner, LivingEntity victim) {
        if (isFriend(level, owner, victim) || victim.isSpectator()) {
            return false;
        }
        ServerPlayer hunter = owner == null ? null : level.getServer().getPlayerList().getPlayer(owner);
        boolean ground = hunter != null && HuntingGround.contains(hunter, level, pos);
        if (kind == TrapBlock.Kind.SNARE) {
            int ticks = ground ? 90 : 60;
            victim.setDeltaMovement(0, Math.min(0, victim.getDeltaMovement().y), 0);
            victim.hurtMarked = true;
            HunterEvents.root(victim, ticks);
            level.playSound(null, pos, SoundEvents.CHAIN_PLACE, SoundSource.BLOCKS, 1f, 0.6f);
            level.sendParticles(ParticleTypes.CRIT, victim.getX(), victim.getY() + 0.2, victim.getZ(), 10, 0.3, 0.1, 0.3, 0.05);
            if (hunter != null && Perks.hunter(hunter, "barbs")) {
                // 返しの出血も狩人の攻撃力で伸びる（攻撃力×0.15、1以上。2026-12-27）
                HunterEvents.bleed(victim, hunter, 5, Math.max(1f, (float) hunter.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE) * 0.15f));
            }
        } else {
            int ticks = ground ? 400 : 200;
            victim.addEffect(new MobEffectInstance(MobEffects.GLOWING, ticks, 0, false, false, true));
            level.playSound(null, pos, SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.BLOCKS, 2f, 1.4f);
            level.playSound(null, pos, SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.BLOCKS, 2f, 1.0f);
            if (hunter != null) {
                hunter.displayClientMessage(Component.literal("鳴子が鳴った：" + victim.getDisplayName().getString()
                        + "（" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + "）").withStyle(ChatFormatting.YELLOW), false);
            }
        }
        if (victim instanceof ServerPlayer p) {
            p.displayClientMessage(Component.literal(kind == TrapBlock.Kind.SNARE ? "罠に足を取られた！" : "糸に触れた…").withStyle(ChatFormatting.RED), true);
        }
        // 罠にかけた・見つけたのは狩人の貢献
        if (hunter != null) {
            io.github.seel110.growth.Contribution.debuff(victim, hunter, kind == TrapBlock.Kind.SNARE ? 8 : 4);
        }
        return true;
    }
}
