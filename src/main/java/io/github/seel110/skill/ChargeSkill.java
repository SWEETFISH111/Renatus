package io.github.seel110.skill;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/**
 * 溜めるスキル（剛の溜め斬りなど）。キーを押しているあいだ溜め、離したときに release が呼ばれる。
 * 魔素は離したときに払う。ちょうどいい溜め（optimalTicks）を越えて、さらに graceTicks より長く溜めると「溜めすぎ」。
 */
public abstract class ChargeSkill extends Skill {

    protected ChargeSkill(ResourceLocation id, double manaCost, int cooldownTicks) {
        super(id, manaCost, cooldownTicks, false);
    }

    /** ちょうどいい溜めまでの時間 */
    public abstract int optimalTicks(LivingEntity caster);

    /** ちょうどいい溜めのあと、溜めすぎにならずに持っていられる時間 */
    public abstract int graceTicks(LivingEntity caster);

    /** 離した。held は溜めていた時間。発動したら true */
    public abstract boolean release(ServerPlayer player, int held);
}
