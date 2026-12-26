package io.github.seel110.skill;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/**
 * 押しているあいだ続く技能（神官の聖歌・神の息吹など）。
 * キーを押しているあいだ毎tick tick が呼ばれ、魔素が少しずつ減る。尽きるか、離すと止まり、そこから再使用の時間が始まる。
 * 押し始めには manaCost は払わない（drainPerSecond だけ）。
 */
public abstract class ChannelSkill extends Skill {

    private final double drainPerSecond;

    protected ChannelSkill(ResourceLocation id, double drainPerSecond, int cooldownTicks) {
        super(id, 0, cooldownTicks, false);
        this.drainPerSecond = drainPerSecond;
    }

    public double drainPerSecond(ServerPlayer player) {
        return drainPerSecond;
    }

    /** 素の毎秒の魔素（画面の説明用） */
    public double baseDrainPerSecond() {
        return drainPerSecond;
    }

    /** 押し始めた。始められなければ false */
    public boolean start(ServerPlayer player) {
        return true;
    }

    /** 押しているあいだ毎tick。続けられなければ false */
    public abstract boolean tick(ServerPlayer player, int ticks);

    /** 止まった（離した・魔素が尽きた・打ち消された） */
    public void stop(ServerPlayer player) {
    }

    @Override
    public boolean activate(ServerPlayer player) {
        return false;
    }
}
