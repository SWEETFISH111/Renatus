package io.github.seel110.gift;

import io.github.seel110.profile.Profiles;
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
    public static final String[] IDS = {"fireproof","coldproof","conductor","poisonproof","strongbone","breakfall","longbreath","hardskin","blastproof","curseproof","holyproof","demonproof","glareproof","nosick","quickmend","indomitable","deathline","hungerproof","sleepless","lastbreath","mendvessel","hare","nerve","duelist","throng","backsense","arrowdodge","huntereye","wrath","rooted","firststrike","rearguard","unarmed","heavyblade","shieldwall","longreach","quickswap","deepwell","manaflow","steadyflow","fastchant","sharemana","sealleak","stain_fire","stain_water","stain_wind","stain_earth","stain_space","calmburst","hiddenmana","steelheart","fearless","solitude","fellowship","thicksoul","echo","noposs","dreamheal","polymath","nighteye","earthsense","traveler","swimmer","snowstep","heatproof","spacebalance","forestwalk","cliffwalk","rainfriend","starreader","beastfriend","facegood","worldly","stealth","silentstep","farsight","deft","appraiser","hearthkeeper","patience","greenthumb","veinsense","angler","storemana","seethrough"};

    /**
     * 育った異能（2026-12-25。design/renatus-abilities-v2.md「異能が育つ」）。同じ向きの異能が重なると、一つ上の異能に育つ。
     * 育ち方（条件と、内に取り込む異能）は data/renatus/renatus/skill_acquisition/gift_〇〇.json の "absorbs"。
     * 取り込まれた異能は一覧から消えるが、効果は育った異能の中で生き続ける（has() が true を返す）
     */
    public static final String[] GROWN = {"flamecloak","frostheart","thunderbody","steelbody","bedrock","allpoison","unbowed","deathground","manaspring","heatwind","ironfist","ironcleave","unfallen","resonance","lonewolf","earthvein"};

    /**
     * 境越えの異能（2026-12-27。1.0.4 では魂の異能だったものを、通常の異能に移した）。
     * 魂の格1以上で、その攻撃点（攻め）・耐性（守り）がすでに3以上だと目覚める。その壁だけを3から7へ開く。魂の属性はない（8から数える）
     */
    public static final String[] WALL_ATK = {"physical","fire","water","wind","lightning","earth","holy","demonic","spirit","light","dark","space","curse"};
    public static final String[] WALL_DEF = {"physical","fire","water","wind","lightning","earth","holy","demonic","spirit","light","dark","space","poison","corrosion","paralysis","debility","blindness","pain","disease","curse"};

    private static final Map<String, Skill> GIFTS = new LinkedHashMap<>();

    private Gifts() {
    }

    public static void init() {
        if (!GIFTS.isEmpty()) {
            return;
        }
        java.util.List<String> all = new java.util.ArrayList<>(java.util.List.of(IDS));
        all.addAll(java.util.List.of(GROWN));
        for (String id : all) {
            Skill skill = new Skill(Skills.id("gift_" + id), 0, 0, true) {
            }.rarity(Skill.Rarity.GIFT);
            // 異能は壁を越えない（2026-12-25 の作り直し。壁を開く鍵は魂の異能・冠など）
            GIFTS.put(id, Skills.registerSkill(skill));
        }
        for (String t : WALL_ATK) {
            resType(t).ifPresent(type -> GIFTS.put("wall_atk_" + t, Skills.registerSkill(new Skill(Skills.id("gift_wall_atk_" + t), 0, 0, true) {
            }.rarity(Skill.Rarity.GIFT).openWall(7).attackWalls(type))));
        }
        for (String t : WALL_DEF) {
            resType(t).ifPresent(type -> GIFTS.put("wall_def_" + t, Skills.registerSkill(new Skill(Skills.id("gift_wall_def_" + t), 0, 0, true) {
            }.rarity(Skill.Rarity.GIFT).openWall(7).defenseWalls(type))));
        }
    }

    private static java.util.Optional<io.github.seel110.resistance.ResistanceType> resType(String id) {
        return java.util.Arrays.stream(io.github.seel110.resistance.ResistanceType.values()).filter(x -> x.id().equals(id)).findFirst();
    }

    /**
     * 1.0.4 で魂の異能として持っていた境越えを、通常の異能に置き換える（灯しも外す）
     */
    public static void migrateWallGifts(net.minecraft.server.level.ServerPlayer player) {
        var skills = Profiles.get(player).skills();
        for (String kind : new String[]{"atk", "def"}) {
            for (String t : kind.equals("atk") ? WALL_ATK : WALL_DEF) {
                ResourceLocation old = Skills.id("soulgift_wall_" + kind + "_" + t);
                if (skills.contains(old)) {
                    ResourceLocation now = Skills.id("gift_wall_" + kind + "_" + t);
                    String litKey = "soul_lit.wall_" + kind + "_" + t;
                    Profiles.update(player, p -> p.withoutSkill(old).withSkill(now).withSoul(p.soul().withCounter(litKey, 0)));
                }
            }
        }
    }

    public static ResourceLocation id(String gift) {
        return Skills.id("gift_" + gift);
    }

    /** その異能を持っているか（育った異能の内に取り込まれていても、持っている扱い） */
    public static boolean has(LivingEntity entity, String gift) {
        var profile = Profiles.get(entity);
        // 自分で止めている異能は働かない（持っているのはそのまま。2026-12-27）
        if (io.github.seel110.stats.StatLimits.giftOff(entity, id(gift))) {
            return false;
        }
        return profile.skills().contains(id(gift)) || profile.soul().counter("absorbed.gift_" + gift) > 0;
    }

    public static int total() {
        return IDS.length + GROWN.length + WALL_ATK.length + WALL_DEF.length;
    }

    /**
     * 異能を、育った先の力（child：技能の id の path）の内に取り込む。一覧からは消え、効果は残る。
     * 持っていなければ何もしない（false）
     */
    public static boolean absorb(net.minecraft.server.level.ServerPlayer player, String gift, String child) {
        if (!Profiles.get(player).skills().contains(id(gift))) {
            return false;
        }
        Profiles.update(player, p -> p.withoutSkill(id(gift)).withSoul(p.soul()
                .withCounter("absorbed.gift_" + gift, 1)
                .withCounter("gift_parent." + child + "." + gift, 1)));
        return true;
    }

    /** 育った力（child：技能の id の path）が内に取り込んだ異能 */
    public static java.util.List<String> parents(LivingEntity entity, String child) {
        String prefix = "gift_parent." + child + ".";
        java.util.List<String> out = new java.util.ArrayList<>();
        Profiles.get(entity).soul().counters().forEach((k, v) -> {
            if (k.startsWith(prefix) && v > 0) {
                out.add(k.substring(prefix.length()));
            }
        });
        return out;
    }

    public static boolean isGift(ResourceLocation id) {
        return id.getNamespace().equals("renatus") && id.getPath().startsWith("gift_");
    }
}
