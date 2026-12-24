package io.github.seel110.unique;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 台帳の一行：ユニーク個体ひとりぶん。実体（エンティティ）が読み込まれていなくても、ここに残って育ち続ける。
 */
public final class UniqueRecord {

    /** 台帳の上の名前（個体ごと。倒されて次の個体が生まれると新しくなる） */
    public UUID id;
    public ResourceLocation type;
    public ResourceLocation job;
    /** true＝模倣、false＝異形 */
    public boolean mimic;
    public String name;
    /** 縄張りの中心 */
    public BlockPos center;
    /** 1〜4（第1段階＝通常の個体からの目覚め、2＝上位、3＝特殊、4＝災厄級・魔王級の入口） */
    public int stage = 1;
    /** 蓄えたEP（狩った相手のEPの一部＋読み込まれていない間の成長） */
    public double ep;
    /** 習得したマス（その職業のツリー） */
    public final List<String> learned = new ArrayList<>();
    /** 今いる実体のUUID（まだ一度も出ていなければ null） */
    public UUID entity;
    /** 生きているか（倒されると false。復活の時刻を過ぎたら次の個体が生まれる） */
    public boolean alive = true;
    /** 倒されたあと、次の個体が生まれる時刻（世界の時間） */
    public long respawnAt;
    /** 最後に台帳で成長させた世界の日 */
    public long lastDay;
    /** 区画の鍵（同じ区画に一体だけ） */
    public long region;

    public int radius() {
        return 16 + 12 * (stage - 1) + (int) Math.min(24, Math.sqrt(ep) / 6);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("type", type.toString());
        tag.putString("job", job.toString());
        tag.putBoolean("mimic", mimic);
        tag.putString("name", name);
        tag.putLong("center", center.asLong());
        tag.putInt("stage", stage);
        tag.putDouble("ep", ep);
        ListTag list = new ListTag();
        for (String s : learned) {
            list.add(StringTag.valueOf(s));
        }
        tag.put("learned", list);
        if (entity != null) {
            tag.putUUID("entity", entity);
        }
        tag.putBoolean("alive", alive);
        tag.putLong("respawnAt", respawnAt);
        tag.putLong("lastDay", lastDay);
        tag.putLong("region", region);
        return tag;
    }

    public static UniqueRecord load(CompoundTag tag) {
        UniqueRecord r = new UniqueRecord();
        r.id = tag.getUUID("id");
        r.type = ResourceLocation.parse(tag.getString("type"));
        r.job = ResourceLocation.parse(tag.getString("job"));
        r.mimic = tag.getBoolean("mimic");
        r.name = tag.getString("name");
        r.center = BlockPos.of(tag.getLong("center"));
        r.stage = Math.max(1, tag.getInt("stage"));
        r.ep = tag.getDouble("ep");
        for (Tag t : tag.getList("learned", Tag.TAG_STRING)) {
            r.learned.add(t.getAsString());
        }
        if (tag.hasUUID("entity")) {
            r.entity = tag.getUUID("entity");
        }
        r.alive = tag.getBoolean("alive");
        r.respawnAt = tag.getLong("respawnAt");
        r.lastDay = tag.getLong("lastDay");
        r.region = tag.getLong("region");
        return r;
    }
}
