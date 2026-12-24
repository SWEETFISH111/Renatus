package io.github.seel110.gift;

import io.github.seel110.profile.Profiles;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 異能（2026-12-24 の作り直し。design/renatus-abilities.md・design/renatus-ability-list.md）。
 * 異能は「自分が世界に適応して、内側から目覚める力」。いくつでも持てる。
 * 目覚める条件は data/renatus/renatus/skill_acquisition/gift_〇〇.json（経験の記録やバニラの統計）。
 * 効果は GiftEffects（属性・ステータスの上乗せと、小さなフック）。技能の id は renatus:gift_〇〇。
 */
public final class Gifts {

    /** 異能の id（renatus:gift_ を除いた部分） */
    public static final String[] IDS = {"fireproof","coldproof","conductor","poisonproof","strongbone","breakfall","longbreath","hardskin","blastproof","curseproof","holyproof","demonproof","glareproof","nosick","quickmend","indomitable","deathline","hungerproof","sleepless","lastbreath","mendvessel","hare","nerve","duelist","throng","backsense","arrowdodge","huntereye","wrath","rooted","firststrike","rearguard","unarmed","heavyblade","shieldwall","longreach","quickswap","deepwell","manaflow","steadyflow","fastchant","sharemana","sealleak","stain_fire","stain_water","stain_wind","stain_earth","stain_space","calmburst","hiddenmana","steelheart","fearless","solitude","fellowship","thicksoul","echo","noposs","dreamheal","polymath","nighteye","earthsense","traveler","swimmer","snowstep","heatproof","spacebalance","forestwalk","cliffwalk","rainfriend","starreader","beastfriend","facegood","worldly","stealth","silentstep","farsight","deft","appraiser","hearthkeeper","patience","greenthumb","veinsense","angler"};

    private static final Map<String, Skill> GIFTS = new LinkedHashMap<>();

    private Gifts() {
    }

    public static void init() {
        if (!GIFTS.isEmpty()) {
            return;
        }
        for (String id : IDS) {
            Skill skill = new Skill(Skills.id("gift_" + id), 0, 0, true) {
            }.rarity(Skill.Rarity.GIFT);
            // 壁を一つ越える異能
            switch (id) {
                case "fireproof" -> skill.related(ResistanceType.FIRE);
                case "poisonproof" -> skill.related(ResistanceType.POISON);
                default -> {
                }
            }
            GIFTS.put(id, Skills.registerSkill(skill));
        }
    }

    public static ResourceLocation id(String gift) {
        return Skills.id("gift_" + gift);
    }

    /** その異能を持っているか */
    public static boolean has(LivingEntity entity, String gift) {
        return Profiles.get(entity).skills().contains(id(gift));
    }

    public static boolean isGift(ResourceLocation id) {
        return id.getNamespace().equals("renatus") && id.getPath().startsWith("gift_");
    }
}
