package io.github.seel110.medicine;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.ailment.Ailment;
import io.github.seel110.ailment.AilmentCategory;
import io.github.seel110.ailment.AilmentInstance;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.job.ProficiencyEvents;
import io.github.seel110.profile.Profiles;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * 治療の窓口（design/renatus-medicine.md「判定の流れ」）。
 *
 * - 病気：**前判定**（薬が必要な性質を持っているか＝知識）→ **強さの判定**（強さが治療の困難さに届くか＝腕前・素材）
 * - ケガ：前判定なしの点数制。手当ての種類（包帯・添え木など）が合っていて、点数が困難さに届けば治る
 * - 強さの壁：ユニーク以上の技能がない限り、強さは3まで。困難さ4以上には届かない
 * - 結果は治療した人の手帳に記録される（効いた／効き目が弱かった／効かなかった）。病気は治すと名前が分かる
 * - 他のプレイヤーを治療するときは、相手が受け入れたときだけ（PvPでの悪用を防ぐ）
 */
public final class Treatments {

    /** 医師の技能ツリー */
    public static final ResourceLocation DOCTOR = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "doctor");

    /** 治療の申し出（患者 → 申し出） */
    private static final Map<UUID, Pending> PENDING = new HashMap<>();

    private record Pending(UUID treater, Consumer<ServerPlayer> action, long expireAt) {
    }

    private Treatments() {
    }

    /** 医師のツリーでその技能を習得しているか */
    public static boolean hasDoctorNode(LivingEntity entity, String node) {
        return Profiles.get(entity).soul().learnedIn(DOCTOR).contains(node);
    }

    private static int attribute(LivingEntity entity, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute) {
        var instance = entity.getAttribute(attribute);
        return instance == null ? 0 : (int) Math.floor(instance.getValue());
    }

    /** 医師のボーナス：自分への薬・手当てが、確率で1強く効く（就いている間だけ。壁は越えない） */
    private static int selfBonus(LivingEntity treater, LivingEntity patient) {
        if (treater != patient) {
            return 0;
        }
        double v = io.github.seel110.job.JobBonus.value(treater, io.github.seel110.job.JobBonus.Bonus.SELF_TREAT);
        return v > 0 && treater.getRandom().nextDouble() < v ? 1 : 0;
    }

    // ===== 薬 =====

    /**
     * 薬を使う（飲む・塗る）。何か治ったら true。
     *
     * @param treater 薬を使った人（手帳に記録される・薬学の腕が乗る）
     * @param patient 薬を使われた人
     */
    public static boolean applyMedicine(LivingEntity treater, LivingEntity patient, MedicineData data, MedicineForm form) {
        io.github.seel110.ailment.Ailments.markCurer(treater, patient, "medicine");
        if (treater instanceof ServerPlayer sp && patient != treater) {
            io.github.seel110.growth.Contribution.support(patient, sp, 200); // 手当てした仲間の戦いは、手当てした人の貢献にもなる
        }
        int bonus = attribute(treater, RenatusAttributes.MEDICINE_POWER) + DoctorPerks.medicineBonus(treater) + selfBonus(treater, patient);
        MedicineEffect effect = MedicineEffect.evaluate(patient.level(), data, form, bonus);
        DoctorPerks.onMedicineApplied(patient, effect);
        // 解毒の知識：毒の不調には、薬が1強く効く
        MedicineEffect antidote = io.github.seel110.tree.Perks.doctor(treater, "antidote_lore")
                ? MedicineEffect.evaluate(patient.level(), data, form, bonus + 1) : effect;
        Knowledge.Treat treat = new Knowledge.Treat(data.herbs(), form.id);
        boolean cured = false;
        boolean anyEffect = false;
        for (var entry : Map.copyOf(Ailments.of(patient)).entrySet()) {
            ResourceLocation id = entry.getKey();
            Optional<Ailment> ailment = Ailments.definition(patient, id);
            if (ailment.isEmpty()) {
                continue;
            }
            Ailment def = ailment.get();
            int difficulty = Ailments.difficulty(def, entry.getValue());
            boolean poison = def.resistance().map(r -> r == io.github.seel110.resistance.ResistanceType.POISON).orElse(false);
            Result result = judge(def, difficulty, poison ? antidote : effect, form);
            // 呪病の化けた病気には、どんな薬も効かない（手帳には「効かなかった」と残る）
            if (io.github.seel110.curse.CursePlague.holds(patient, id)) {
                result = Result.FAILED;
                notify(treater, patient, Component.literal("《まったく効かない……》").withStyle(ChatFormatting.DARK_GRAY));
            }
            if (result == Result.NONE) {
                continue;
            }
            anyEffect = true;
            switch (result) {
                case CURED -> {
                    cured = true;
                    Ailments.cure(patient, id);
                    DoctorPerks.onCured(treater, patient, id, def);
                    Knowledges.update(treater, k -> k.withWorked(id, treat).withNamed(id));
                    notify(treater, patient, Component.literal("《").append(Ailments.name(id)).append("が治った》")
                            .withColor(def.category().color));
                }
                case WEAK -> {
                    Knowledges.update(treater, k -> k.withWeak(id, treat));
                    notify(treater, patient, Component.literal("《効いている気はするが、足りないようだ》").withStyle(ChatFormatting.GRAY));
                }
                case FAILED -> Knowledges.update(treater, k -> k.withFailed(id, treat));
                default -> {
                }
            }
        }
        // 増強の性質
        if (form != MedicineForm.OINTMENT && Enhancement.apply(patient, effect, form,
                io.github.seel110.tree.Perks.doctor(treater, "dosage_eye") ? 0.5 : 1.0, data.has("pill") ? 1.5 : 1.0)) {
            anyEffect = true;
        }
        if (!anyEffect) {
            notify(treater, patient, Component.literal("《何も変わらない》").withStyle(ChatFormatting.DARK_GRAY));
        }
        // 薬も過ぎれば毒。強い薬は二日酔いになることがある
        // 毒の薬を飲めば、避けようなく毒が回る（医師のボーナスや無病の異能では避けられない。毒の耐性だけが効く。2026-12-27 直し）
        if (effect.toxicity() >= 2) {
            boolean poisoned = Ailments.inflict(patient, Ailments.DRUG_POISONING, Math.min(MedicineEffect.WALL, effect.toxicity() - 1), true);
            if (!poisoned && !Ailments.has(patient, Ailments.DRUG_POISONING)) {
                notify(treater, patient, Component.literal("《毒が回りかけたが、体がこらえた（毒の耐性）》").withStyle(ChatFormatting.GRAY));
            }
        } else if (data.has("serum") && data.herbs().stream().anyMatch(h -> h.getPath().equals("venom"))) {
            notify(treater, patient, Component.literal("《血清として作られた薬なので、毒にはならない》").withStyle(ChatFormatting.GRAY));
        }
        // 血清：毒の不調を治し、しばらくその毒にかからない
        if (data.has("serum")) {
            for (ResourceLocation id : java.util.List.copyOf(Ailments.of(patient).keySet())) {
                if (Ailments.definition(patient, id).flatMap(Ailment::resistance)
                        .map(r -> r == io.github.seel110.resistance.ResistanceType.POISON).orElse(false)) {
                    Ailments.cure(patient, id);
                }
            }
            for (ResourceLocation id : java.util.List.of(Poisons.TOXIN, ResourceLocation.fromNamespaceAndPath("renatus", "food_poisoning"))) {
                DoctorPerks.immunize(patient, id, 12000);
            }
        }
        // 匙加減で作った薬は、副作用（二日酔い）が出ない
        if (form == MedicineForm.STRONG && !data.has("rite") && patient.getRandom().nextFloat() < 0.3f) {
            Ailments.inflict(patient, Ailments.HANGOVER);
        }
        if (cured) {
            succeeded(treater, patient);
        }
        return cured;
    }

    private enum Result { CURED, WEAK, FAILED, NONE }

    /** その薬がその不調に効くか */
    private static Result judge(Ailment def, int difficulty, MedicineEffect effect, MedicineForm form) {
        if (def.category() == AilmentCategory.SOUL) {
            return Result.NONE; // 魂の病気はユニーク以上の治療でしか届かない
        }
        if (def.category() == AilmentCategory.DISEASE) {
            if (form == MedicineForm.OINTMENT || def.requires().isEmpty()) {
                return Result.NONE;
            }
            boolean allEnough = true;
            boolean allPresent = true;
            for (List<String> group : def.requires()) {
                int best = 0;
                for (String token : group) {
                    best = Math.max(best, effect.strengthOf(token));
                }
                if (best <= 0) {
                    allPresent = false;
                }
                if (best < difficulty) {
                    allEnough = false;
                }
            }
            if (!allPresent) {
                return Result.FAILED; // 前判定で外れ
            }
            return allEnough && difficulty <= effect.wall() ? Result.CURED : Result.WEAK;
        }
        // ケガ
        String treatment = def.treatment().orElse("");
        if (treatment.startsWith("medicine:") && form != MedicineForm.OINTMENT) {
            int strength = effect.strengthOf("prop:" + treatment.substring(9));
            if (strength <= 0) {
                return Result.FAILED;
            }
            return strength >= difficulty && difficulty <= effect.wall() ? Result.CURED : Result.WEAK;
        }
        if (treatment.equals("ointment") && form == MedicineForm.OINTMENT) {
            int points = Math.max(1, effect.maxStrength());
            return points >= difficulty && difficulty <= effect.wall() ? Result.CURED : Result.WEAK;
        }
        return Result.NONE;
    }

    // ===== 道具（包帯・添え木・湿布） =====

    /** その道具がその不調に合うか。骨の針と糸（縫合）は切り傷に、回路縫合があれば魔漏症にも */
    private static boolean toolMatches(LivingEntity treater, String tool, ResourceLocation id, Ailment ailment) {
        String treatment = ailment.treatment().orElse("");
        if (tool.equals("suture")) {
            return treatment.equals("bandage") || (id.equals(Ailments.MANA_LEAK) && io.github.seel110.tree.Perks.doctor(treater, "circuit_suture"));
        }
        return treatment.equals(tool);
    }

    /** 手当ての道具を使う。合うケガがあれば true（道具を消費する） */
    public static boolean applyTool(LivingEntity treater, LivingEntity patient, String tool) {
        io.github.seel110.ailment.Ailments.markCurer(treater, patient, tool);
        if (treater instanceof ServerPlayer sp && patient != treater) {
            io.github.seel110.growth.Contribution.support(patient, sp, 200); // 手当てした仲間の戦いは、手当てした人の貢献にもなる
        }
        if (tool.equals("suture") && !io.github.seel110.tree.Perks.doctor(treater, "suture")) {
            notify(treater, patient, Component.literal("《縫い方を知らない（医師の技能「縫合」が要る）》").withStyle(ChatFormatting.DARK_GRAY));
            return false;
        }
        int wall = DoctorPerks.toolWall(treater);
        int points = Math.min(wall, 2 + attribute(treater, RenatusAttributes.SURGERY_POWER) + DoctorPerks.toolBonus(treater, patient, tool)
                + selfBonus(treater, patient));
        boolean matched = false;
        boolean cured = false;
        for (var entry : Map.copyOf(Ailments.of(patient)).entrySet()) {
            ResourceLocation id = entry.getKey();
            Optional<Ailment> ailment = Ailments.definition(patient, id);
            if (ailment.isEmpty() || !toolMatches(treater, tool, id, ailment.get())) {
                continue;
            }
            matched = true;
            int difficulty = Ailments.difficulty(ailment.get(), entry.getValue());
            Knowledge.Treat treat = new Knowledge.Treat(List.of(), tool);
            if (points >= difficulty && difficulty <= wall) {
                cured = true;
                Ailments.cure(patient, id);
                DoctorPerks.onCured(treater, patient, id, ailment.get());
                Knowledges.update(treater, k -> k.withWorked(id, treat));
                notify(treater, patient, Component.literal("《").append(Ailments.name(id)).append("の手当てが済んだ》")
                        .withColor(ailment.get().category().color));
            } else {
                Knowledges.update(treater, k -> k.withWeak(id, treat));
                notify(treater, patient, Component.literal("《手当てしきれない。もっと腕が要りそうだ》").withStyle(ChatFormatting.GRAY));
            }
        }
        // 大手術：骨の針と糸で、器のひびを一つ繕える（ほかに縫うケガがないとき。村の診療所と並ぶ道）
        if (!matched && tool.equals("suture") && io.github.seel110.tree.Perks.doctor(treater, "major_surgery")
                && io.github.seel110.profile.Profiles.get(patient).body().cracks() > 0) {
            io.github.seel110.profile.Profiles.update(patient, p -> p.withBody(p.body().withCracks(p.body().cracks() - 1)));
            io.github.seel110.death.DeathPenalty.applyStats(patient);
            notify(treater, patient, Component.literal("《大手術：器のひびを一つ繕った》").withStyle(ChatFormatting.LIGHT_PURPLE));
            matched = true;
            cured = true;
        }
        if (!matched) {
            notify(treater, patient, Component.literal("《この手当てが合うケガはない》").withStyle(ChatFormatting.DARK_GRAY));
        }
        if (cured) {
            succeeded(treater, patient);
        }
        return matched;
    }

    // ===== 回復魔法 =====

    /** ヒール：ケガを魔法で治す（治療点 2×威力、壁で3まで）。病気には効かない（薬の知識が要る） */
    public static void healMagic(LivingEntity treater, LivingEntity patient, double power) {
        healMagic(treater, patient, power, Integer.MAX_VALUE);
    }

    /** limit：一度にふさぐケガの数の上限（祈りの手の長押しは1つずつ） */
    public static void healMagic(LivingEntity treater, LivingEntity patient, double power, int limit) {
        if (treater instanceof ServerPlayer sp && patient != treater) {
            io.github.seel110.growth.Contribution.support(patient, sp, 200); // 手当てした仲間の戦いは、手当てした人の貢献にもなる
        }
        int points = (int) Math.max(1, Math.min(MedicineEffect.WALL, Math.round(2 * power) + DoctorPerks.medicineBonus(treater)));
        boolean cured = false;
        for (var entry : Map.copyOf(Ailments.of(patient)).entrySet()) {
            ResourceLocation id = entry.getKey();
            Optional<Ailment> ailment = Ailments.definition(patient, id);
            if (ailment.isEmpty() || ailment.get().category() != AilmentCategory.INJURY) {
                continue;
            }
            String treatment = ailment.get().treatment().orElse("");
            if (treatment.startsWith("medicine:") || treatment.equals("unique")) {
                continue;
            }
            if (limit <= 0) {
                break;
            }
            if (points >= Ailments.difficulty(ailment.get(), entry.getValue())) {
                limit--;
                cured = true;
                Ailments.cure(patient, id);
                Knowledges.update(treater, k -> k.withWorked(id, new Knowledge.Treat(List.of(), "heal")));
                notify(treater, patient, Component.literal("《").append(Ailments.name(id)).append("がふさがった》")
                        .withColor(ailment.get().category().color));
            }
        }
        if (cured) {
            succeeded(treater, patient);
        }
    }

    // ===== 診察 =====

    /** 相手を診察する：不調を一覧で見せ、症状を手帳に記録する。医師の技能「診断」があれば病名も分かる */
    public static void diagnose(ServerPlayer doctor, LivingEntity patient) {
        // 見透の異能の目覚め：診察・見立てを重ねた数（2026-12-27）
        io.github.seel110.gift.GiftCounters.add(doctor, "examinations", 1);
        Map<ResourceLocation, AilmentInstance> ailments = Ailments.of(patient);
        // 医師の根本のマス「診察」があれば、病名まで分かる
        boolean diagnosis = hasDoctorNode(doctor, "examination");
        doctor.sendSystemMessage(Component.literal("── 診察：").append(patient.getDisplayName()).append(" ──")
                .withStyle(ChatFormatting.GOLD));
        if (ailments.isEmpty()) {
            doctor.sendSystemMessage(Component.literal("  悪いところは見つからない").withStyle(ChatFormatting.GRAY));
            return;
        }
        for (var e : ailments.entrySet()) {
            ResourceLocation id = e.getKey();
            AilmentInstance inst = e.getValue();
            Ailments.definition(patient, id).ifPresent(def -> {
                boolean injury = def.category() == AilmentCategory.INJURY;
                Knowledges.update(doctor, k -> {
                    Knowledge next = k.withSymptoms(id, def.symptoms(), injury);
                    return diagnosis ? next.withNamed(id) : next;
                });
                // 重さ（治すのに要る強さ）も分かる（2026-12-27 ちびちゃん）
                int d = Ailments.difficulty(def, inst);
                String weight = d <= 1 ? "軽い" : d == 2 ? "やや重い" : d == 3 ? "重い" : "とても重い";
                doctor.sendSystemMessage(Component.literal("  ・").append(
                        Ailments.display(Knowledges.get(doctor), id, def).withColor(def.category().color))
                        .append(Component.literal("　重さ" + d + "（" + weight + "）").withStyle(d >= 3 ? ChatFormatting.RED : ChatFormatting.GRAY)));
            });
        }
        // 医師の「解毒の知識」のマスがあれば、呪病を見抜ける
        if (hasDoctorNode(doctor, "antidote_lore")) {
            io.github.seel110.curse.CursePlague.reveal(patient).ifPresent(doctor::sendSystemMessage);
        }
    }

    // ===== 共通 =====

    private static void succeeded(LivingEntity treater, LivingEntity patient) {
        if (patient.level() instanceof ServerLevel level) {
            level.sendParticles(ParticleTypes.HAPPY_VILLAGER, patient.getX(), patient.getY() + 1.0, patient.getZ(), 10, 0.4, 0.5, 0.4, 0.05);
            level.playSound(null, patient.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8f, 1.2f);
        }
        if (treater instanceof ServerPlayer player) {
            ProficiencyEvents.onTreat(player);
            // 手当ても営み：他人を治すと糧が多め、自分を治すと少し
            io.github.seel110.growth.WorkEp.onWork(player, patient == treater ? "medicine.treat_self" : "medicine.treat",
                    net.minecraft.world.item.ItemStack.EMPTY, patient == treater ? 0.4 : 1.5);
            io.github.seel110.profile.Profiles.update(player, p -> p.withSoul(p.soul().withCounterAdded("treatments", 1)));
            io.github.seel110.villager.VillagerPatients.onTreated(player, patient);
        }
    }

    private static void notify(LivingEntity treater, LivingEntity patient, Component message) {
        if (treater instanceof ServerPlayer player) {
            player.sendSystemMessage(message);
        }
        if (patient != treater && patient instanceof ServerPlayer player) {
            player.sendSystemMessage(message);
        }
    }

    // ===== 他のプレイヤーへの治療（相手が受け入れたときだけ） =====

    /**
     * 診察と手当て（道具・技能）は、相手の許しなしにすぐ行う（2026-12-25 ちびちゃん：許しが要るのは薬だけ）。
     * 相手には、だれに何をされたかを知らせる。
     * ただし、癒しで傷つく体（アンデッド）の相手には、悪用されないよう今までどおり受け入れてもらう。
     */
    public static void direct(ServerPlayer treater, LivingEntity patient, Component what, Consumer<ServerPlayer> action) {
        io.github.seel110.ailment.Ailments.markCurer(treater, patient, "skill");
        if (patient instanceof ServerPlayer target && target != treater) {
            if (io.github.seel110.race.RaceMechanics.has(target, "undead_body")) {
                withConsent(treater, patient, what, action);
                return;
            }
            action.accept(treater);
            target.sendSystemMessage(Component.empty().append(treater.getDisplayName())
                    .append(" があなたに「").append(what).append("」をした").withStyle(ChatFormatting.GRAY));
            return;
        }
        action.accept(treater);
    }

    /**
     * 治療（診察を含む）を行う。相手がほかのプレイヤーなら、受け入れてもらってから行う。
     * 村人やモブ・自分自身にはすぐに行う。
     */
    public static void withConsent(ServerPlayer treater, LivingEntity patient, Component what, Consumer<ServerPlayer> action) {
        if (!(patient instanceof ServerPlayer target) || target == treater) {
            action.accept(treater);
            return;
        }
        PENDING.put(target.getUUID(), new Pending(treater.getUUID(), action, target.serverLevel().getGameTime() + 600));
        MutableComponent accept = Component.literal("[受け入れる]").withStyle(Style.EMPTY.withColor(ChatFormatting.GREEN)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/renatus_accept"))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("クリックで受け入れる"))));
        target.sendSystemMessage(Component.empty().append(treater.getDisplayName())
                .append(" があなたに「").append(what).append("」をしようとしています ").append(accept));
        treater.displayClientMessage(Component.literal("相手の返事を待っています……"), true);
    }

    /** 申し出を受け入れる（/renatus_accept） */
    public static boolean accept(ServerPlayer patient) {
        Pending pending = PENDING.remove(patient.getUUID());
        if (pending == null || patient.serverLevel().getGameTime() > pending.expireAt()) {
            patient.sendSystemMessage(Component.literal("受け入れられる治療の申し出はありません").withStyle(ChatFormatting.GRAY));
            return false;
        }
        Player treater = patient.serverLevel().getPlayerByUUID(pending.treater());
        if (!(treater instanceof ServerPlayer serverTreater) || treater.distanceTo(patient) > 8) {
            patient.sendSystemMessage(Component.literal("相手が近くにいません").withStyle(ChatFormatting.GRAY));
            return false;
        }
        pending.action().accept(serverTreater);
        return true;
    }
}
