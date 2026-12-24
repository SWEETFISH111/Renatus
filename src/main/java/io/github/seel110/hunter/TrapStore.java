package io.github.seel110.hunter;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 狩人が置いた罠の記録（世界ごとに保存。サーバーを再起動しても残る）。
 * くくり罠・古い鳴子のブロック・偽物のブロックはブロックそのものが世界に残り、ここには置いた順番と持ち主を記録する。
 * 鳴子の糸（始点と終点のあいだ）はブロックを使わないので、ここにだけある。
 */
public class TrapStore extends SavedData {

    public enum Type { SNARE, ALARM_BLOCK, FAKE, LINE }

    public static final class Entry {
        public final Type type;
        public final UUID owner;
        public final long seq;
        public final BlockPos pos;
        public final Vec3 a;
        public final Vec3 b;
        /** 鳴子の糸：この時刻（世界の時間）まで仕掛け直し中 */
        public long rearmAt;

        Entry(Type type, UUID owner, long seq, BlockPos pos, Vec3 a, Vec3 b, long rearmAt) {
            this.type = type;
            this.owner = owner;
            this.seq = seq;
            this.pos = pos;
            this.a = a;
            this.b = b;
            this.rearmAt = rearmAt;
        }
    }

    private static final String NAME = "renatus_hunter_traps";
    private static long lastSeq;

    public final List<Entry> entries = new ArrayList<>();

    public static TrapStore get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(new SavedData.Factory<>(TrapStore::new, TrapStore::load, null), NAME);
    }

    /** 置いた順番（古いものから消すため。世界をまたいでも比べられるように時計から） */
    static synchronized long nextSeq() {
        lastSeq = Math.max(System.currentTimeMillis(), lastSeq + 1);
        return lastSeq;
    }

    Entry addBlock(Type type, UUID owner, BlockPos pos) {
        entries.removeIf(e -> e.pos != null && e.pos.equals(pos));
        Entry e = new Entry(type, owner, nextSeq(), pos.immutable(), null, null, 0);
        entries.add(e);
        setDirty();
        return e;
    }

    Entry addLine(UUID owner, Vec3 a, Vec3 b) {
        Entry e = new Entry(Type.LINE, owner, nextSeq(), null, a, b, 0);
        entries.add(e);
        setDirty();
        return e;
    }

    void remove(Entry e) {
        if (entries.remove(e)) {
            setDirty();
        }
    }

    void removeAt(BlockPos pos) {
        if (entries.removeIf(e -> e.pos != null && e.pos.equals(pos))) {
            setDirty();
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (Entry e : entries) {
            CompoundTag t = new CompoundTag();
            t.putString("type", e.type.name());
            if (e.owner != null) {
                t.putUUID("owner", e.owner);
            }
            t.putLong("seq", e.seq);
            if (e.pos != null) {
                t.putLong("pos", e.pos.asLong());
            }
            if (e.a != null) {
                putVec(t, "a", e.a);
                putVec(t, "b", e.b);
                t.putLong("rearm", e.rearmAt);
            }
            list.add(t);
        }
        tag.put("traps", list);
        return tag;
    }

    static TrapStore load(CompoundTag tag, HolderLookup.Provider registries) {
        TrapStore store = new TrapStore();
        for (Tag raw : tag.getList("traps", Tag.TAG_COMPOUND)) {
            CompoundTag t = (CompoundTag) raw;
            Type type;
            try {
                type = Type.valueOf(t.getString("type"));
            } catch (IllegalArgumentException ex) {
                continue;
            }
            UUID owner = t.hasUUID("owner") ? t.getUUID("owner") : null;
            long seq = t.getLong("seq");
            lastSeq = Math.max(lastSeq, seq);
            BlockPos pos = t.contains("pos") ? BlockPos.of(t.getLong("pos")) : null;
            Vec3 a = t.contains("ax") ? getVec(t, "a") : null;
            Vec3 b = t.contains("bx") ? getVec(t, "b") : null;
            if (type == Type.LINE ? a == null || b == null : pos == null) {
                continue;
            }
            store.entries.add(new Entry(type, owner, seq, pos, a, b, t.getLong("rearm")));
        }
        return store;
    }

    private static void putVec(CompoundTag t, String k, Vec3 v) {
        t.putDouble(k + "x", v.x);
        t.putDouble(k + "y", v.y);
        t.putDouble(k + "z", v.z);
    }

    private static Vec3 getVec(CompoundTag t, String k) {
        return new Vec3(t.getDouble(k + "x"), t.getDouble(k + "y"), t.getDouble(k + "z"));
    }
}
