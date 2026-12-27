package io.github.seel110.tree;

import io.github.seel110.Renatus;
import io.github.seel110.profile.Profiles;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * マスの効果（パーク）。マスを習得しているかを見て、コードで効かせる。
 * 習得したマスは職業ごとに魂に残るので、別の職業に移っても効く（技能と同じ扱い）。
 */
public final class Perks {

    public static final ResourceLocation SWORDSMAN = id("swordsman");
    public static final ResourceLocation MAGE = id("mage");
    public static final ResourceLocation DOCTOR = id("doctor");
    /** 神官（IDは前の仮の職業の cleric のまま） */
    public static final ResourceLocation PRIEST = id("cleric");
    public static final ResourceLocation CURSER = id("curser");
    public static final ResourceLocation HUNTER = id("hunter");
    public static final ResourceLocation KNIGHT = id("knight");
    public static final ResourceLocation SPIRITIST = id("spiritist");
    public static final ResourceLocation DANCER = id("dancer");
    public static final ResourceLocation BLACKSMITH = id("blacksmith");
    public static final ResourceLocation ARTIFICER = id("artificer");
    public static final ResourceLocation COOK = id("cook");
    public static final ResourceLocation ALCHEMIST = id("alchemist");
    /** 剣舞姫（1.0.39：踊り子＋剣士の上位職） */
    public static final ResourceLocation BLADE_DANCER = id("blade_dancer");
    /** 影舞（1.0.41：踊り子＋狩人の上位職） */
    public static final ResourceLocation SHADOW_DANCER = id("shadow_dancer");
    /** 虹色の魔導士（1.0.59） */
    public static final ResourceLocation RAINBOW_MAGE = id("rainbow_mage");
    /** 小界の術師（1.0.43） */
    public static final ResourceLocation SPACE_MAGE = id("space_mage");

    private Perks() {
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, path);
    }

    public static boolean has(Entity entity, ResourceLocation job, String node) {
        if (!(entity instanceof LivingEntity living) || !living.hasData(io.github.seel110.profile.RenatusAttachments.PROFILE)) {
            return false;
        }
        return Profiles.get(living).soul().learnedIn(job).contains(node);
    }

    public static boolean sword(Entity entity, String node) {
        return has(entity, SWORDSMAN, node);
    }

    public static boolean mage(Entity entity, String node) {
        return has(entity, MAGE, node);
    }

    public static boolean doctor(Entity entity, String node) {
        return has(entity, DOCTOR, node);
    }

    public static boolean priest(Entity entity, String node) {
        return has(entity, PRIEST, node);
    }

    public static boolean curser(Entity entity, String node) {
        return has(entity, CURSER, node);
    }

    public static boolean hunter(Entity entity, String node) {
        return has(entity, HUNTER, node);
    }

    public static boolean knight(Entity entity, String node) {
        return has(entity, KNIGHT, node);
    }

    public static boolean spirit(Entity entity, String node) {
        return has(entity, SPIRITIST, node);
    }

    public static boolean dancer(Entity entity, String node) {
        return has(entity, DANCER, node);
    }

    public static boolean smith(Entity entity, String node) {
        return has(entity, BLACKSMITH, node);
    }

    public static boolean cook(Entity entity, String node) {
        return has(entity, COOK, node);
    }

    public static boolean alchemist(Entity entity, String node) {
        return has(entity, ALCHEMIST, node);
    }

    public static boolean bladeDancer(Entity entity, String node) {
        return has(entity, BLADE_DANCER, node);
    }

    public static boolean shadowDancer(Entity entity, String node) {
        return has(entity, SHADOW_DANCER, node);
    }

    public static boolean artificer(Entity entity, String node) {
        return has(entity, ARTIFICER, node);
    }
}
