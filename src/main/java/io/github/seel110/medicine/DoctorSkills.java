package io.github.seel110.medicine;

import io.github.seel110.ailment.Ailment;
import io.github.seel110.ailment.AilmentCategory;
import io.github.seel110.ailment.AilmentInstance;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.death.Downed;
import io.github.seel110.death.Remains;
import io.github.seel110.party.Party;
import io.github.seel110.profile.Profiles;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.stats.Mana;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * 医師と神官の技能（design/renatus-doctor-v2.md・design/renatus-priest.md）。数値はたたき台。
 * 脈・祈り・聖別・霊脈視・聖油・疫払いは神官のツリーから使う（ここに置いたまま）。
 * 祈りの手（今の「ヒール」）と薬草学（今の「鑑定」）は今ある技能を使う。
 * ほかのプレイヤーにも許しなしで効く（Treatments.direct。癒しで傷つくアンデッドだけは受け入れが要る）。
 */
public final class DoctorSkills {

    private DoctorSkills() {
    }

    public static void init() {
    }

    /** 見ている相手（いなければ自分） */
    private static LivingEntity patient(ServerPlayer player, double range) {
        return Skills.lookedAt(player, range).orElse(player);
    }

    private static void treat(ServerPlayer player, LivingEntity patient, String what, Consumer<ServerPlayer> action) {
        Treatments.direct(player, patient, Component.literal(what), action);
    }

    private static void say(ServerPlayer doctor, LivingEntity patient, Component text) {
        doctor.sendSystemMessage(text);
        if (patient instanceof ServerPlayer other && other != doctor) {
            other.sendSystemMessage(text);
        }
    }

    private static boolean isElementImbalance(ResourceLocation id) {
        return id.getPath().endsWith("_excess") || id.getPath().endsWith("_deficiency");
    }

    private static boolean isManaAilment(ResourceLocation id) {
        return isElementImbalance(id) || id.equals(Ailments.MANA_LEAK) || id.equals(Ailments.MANA_SCAR)
                || id.equals(Ailments.VESSEL_DAMAGE) || id.getPath().equals("vessel_crack");
    }

    private static void sparkle(LivingEntity target, net.minecraft.core.particles.ParticleOptions particle) {
        ((ServerLevel) target.level()).sendParticles(particle, target.getX(), target.getY() + 1, target.getZ(), 12, 0.4, 0.5, 0.4, 0.05);
    }

    // =====================================================================
    // 根本：診察
    // =====================================================================

    /** 診察：自分や見ている相手の症状を見る。病名も分かる（今の「診断」をここにまとめた） */
    public static final Skill EXAMINE = Skills.registerSkill(new Skill(Skills.id("examine"), 0, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity target = patient(player, 6);
            treat(player, target, "診察", doctor -> Treatments.diagnose(doctor, target));
            return true;
        }
    });

    // =====================================================================
    // 脈学
    // =====================================================================

    /** 脈診：相手に触れて脈を読み、魔素の病の名前と、属性の偏りが分かる */
    public static final Skill PULSE = Skills.registerSkill(new Skill(Skills.id("pulse"), 2, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity target = patient(player, 4);
            treat(player, target, "脈診", doctor -> {
                doctor.sendSystemMessage(Component.literal("── 脈：").append(target.getDisplayName()).append(" ──").withStyle(ChatFormatting.AQUA));
                if (Mana.max(target) > 0) {
                    doctor.sendSystemMessage(Component.literal(String.format("  魔素 %.0f / %.0f", Mana.current(target), Mana.max(target)))
                            .withStyle(ChatFormatting.GRAY));
                }
                boolean any = false;
                for (ResourceLocation id : Ailments.of(target).keySet()) {
                    if (!isManaAilment(id)) {
                        continue;
                    }
                    any = true;
                    Knowledges.update(doctor, k -> k.withNamed(id));
                    String note = id.getPath().endsWith("_excess") ? "（多すぎる）" : id.getPath().endsWith("_deficiency") ? "（足りない）" : "";
                    doctor.sendSystemMessage(Component.literal("  ・").append(Ailments.name(id)).append(note).withStyle(ChatFormatting.AQUA));
                }
                if (io.github.seel110.curse.CursePlague.reveal(target).isPresent()) {
                    any = true;
                    io.github.seel110.curse.CursePlague.reveal(target).ifPresent(doctor::sendSystemMessage);
                }
                if (Profiles.get(target).body().cracks() > 0) {
                    any = true;
                    doctor.sendSystemMessage(Component.literal("  ・器にひびが " + Profiles.get(target).body().cracks() + " つ").withStyle(ChatFormatting.LIGHT_PURPLE));
                }
                if (!any) {
                    doctor.sendSystemMessage(Component.literal("  魔素の流れに乱れはない").withStyle(ChatFormatting.GRAY));
                }
            });
            return true;
        }
    });

    /** 整脈：手を当てて魔素の流れを整え、属性の過剰症・欠乏症を薬なしで治す。自分の魔素を使う */
    public static final Skill PULSE_TUNING = Skills.registerSkill(new Skill(Skills.id("pulse_tuning"), 20, 100, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity target = patient(player, 4);
            treat(player, target, "整脈", doctor -> {
                int points = 3 + DoctorPerks.medicineBonus(doctor);
                boolean cured = false;
                for (var entry : Map.copyOf(Ailments.of(target)).entrySet()) {
                    Optional<Ailment> def = Ailments.definition(target, entry.getKey());
                    if (def.isEmpty() || !isElementImbalance(entry.getKey())) {
                        continue;
                    }
                    if (points >= Ailments.difficulty(def.get(), entry.getValue())) {
                        Ailments.cure(target, entry.getKey());
                        DoctorPerks.onCured(doctor, target, entry.getKey(), def.get());
                        say(doctor, target, Component.literal("《").append(Ailments.name(entry.getKey())).append("が整った》").withStyle(ChatFormatting.AQUA));
                        cured = true;
                    }
                }
                // 止漏（神官）：整脈で魔漏症の漏れも止まり、魔素回路の損傷もその場で治る
                if (Perks.priest(doctor, "leak_stop")) {
                    if (Ailments.has(target, Ailments.MANA_LEAK)) {
                        DoctorPerks.stopLeak(target, 12000);
                        say(doctor, target, Component.literal("《魔素の漏れを止めた（しばらくのあいだ）》").withStyle(ChatFormatting.AQUA));
                        cured = true;
                    }
                    if (Ailments.has(target, Ailments.MANA_SCAR)) {
                        Ailments.cure(target, Ailments.MANA_SCAR);
                        say(doctor, target, Component.literal("《").append(Ailments.name(Ailments.MANA_SCAR)).append("がふさがった》").withStyle(ChatFormatting.AQUA));
                        cured = true;
                    }
                }
                if (!cured) {
                    say(doctor, target, Component.literal("《整えるような偏りはない》").withStyle(ChatFormatting.GRAY));
                }
                sparkle(target, ParticleTypes.ENCHANT);
            });
            return true;
        }
    });

    /** 止漏：魔漏症の漏れをしばらく（10分）止める。魔素回路の損傷はその場で治せる。根本から治すには薬や手術が要る */
    public static final Skill LEAK_STOP = Skills.registerSkill(new Skill(Skills.id("leak_stop"), 15, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity target = patient(player, 4);
            treat(player, target, "止漏", doctor -> {
                boolean any = false;
                if (Ailments.has(target, Ailments.MANA_LEAK)) {
                    DoctorPerks.stopLeak(target, 12000);
                    say(doctor, target, Component.literal("《魔素の漏れを止めた（しばらくのあいだ）》").withStyle(ChatFormatting.AQUA));
                    any = true;
                }
                if (Ailments.has(target, Ailments.MANA_SCAR)) {
                    Ailments.cure(target, Ailments.MANA_SCAR);
                    say(doctor, target, Component.literal("《").append(Ailments.name(Ailments.MANA_SCAR)).append("がふさがった》").withStyle(ChatFormatting.AQUA));
                    any = true;
                }
                if (!any) {
                    say(doctor, target, Component.literal("《魔素の漏れはない》").withStyle(ChatFormatting.GRAY));
                }
                sparkle(target, ParticleTypes.SOUL_FIRE_FLAME);
            });
            return true;
        }
    });

    /** 器の繕い：壊れた器と器のひびを直す（脈学の到達点） */
    public static final Skill VESSEL_MENDING = Skills.registerSkill(new Skill(Skills.id("vessel_mending"), 60, 6000, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity target = patient(player, 4);
            treat(player, target, "器の繕い", doctor -> {
                if (Ailments.has(target, Ailments.VESSEL_DAMAGE)) {
                    Ailments.cure(target, Ailments.VESSEL_DAMAGE);
                    say(doctor, target, Component.literal("《壊れた器を繕った》").withStyle(ChatFormatting.LIGHT_PURPLE));
                } else if (Profiles.get(target).body().cracks() > 0) {
                    Profiles.update(target, p -> p.withBody(p.body().withCracks(p.body().cracks() - 1)));
                    say(doctor, target, Component.literal("《器のひびを1つ繕った》").withStyle(ChatFormatting.LIGHT_PURPLE));
                } else {
                    say(doctor, target, Component.literal("《器に傷はない》").withStyle(ChatFormatting.GRAY));
                    return;
                }
                sparkle(target, ParticleTypes.END_ROD);
                doctor.serverLevel().playSound(null, target.blockPosition(), SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 1f, 0.8f);
            });
            return true;
        }
    });

    // =====================================================================
    // 信仰と儀式
    // =====================================================================

    /** 聖別：持っている水の入った瓶（4本まで）を聖水に変える */
    public static final Skill CONSECRATE = Skills.registerSkill(new Skill(Skills.id("consecrate"), 10, 60, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            int converted = 0;
            var inventory = player.getInventory();
            for (int i = 0; i < inventory.getContainerSize() && converted < 4; i++) {
                ItemStack stack = inventory.getItem(i);
                PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
                if (stack.is(Items.POTION) && contents != null && contents.is(Potions.WATER)) {
                    int n = Math.min(stack.getCount(), 4 - converted);
                    stack.shrink(n);
                    converted += n;
                }
            }
            if (converted == 0) {
                player.displayClientMessage(Component.literal("水の入った瓶がありません"), true);
                return false;
            }
            ItemStack holy = new ItemStack(MedicineItems.HOLY_WATER.get(), converted);
            if (!inventory.add(holy)) {
                player.drop(holy, false);
            }
            sparkle(player, ParticleTypes.END_ROD);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BEACON_POWER_SELECT, SoundSource.PLAYERS, 0.6f, 1.6f);
            return true;
        }
    });

    /** 祈る（二人とも動けない）。終わったら action。調息の祈りがあれば、そのあいだ周りの仲間の魔素が戻る */
    private static void pray(ServerPlayer doctor, LivingEntity target, int baseTicks, Runnable action) {
        // 深い祈り（神官）：祈りが短い時間で済む
        int ticks = Perks.priest(doctor, "deep_prayer") ? baseTicks / 2 : baseTicks;
        for (LivingEntity e : List.of(doctor, target)) {
            e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, ticks, 9, false, false));
            e.addEffect(new MobEffectInstance(MobEffects.JUMP, ticks, 128, false, false));
        }
        int[] age = {0};
        Scheduler.every(() -> {
            if (!doctor.isAlive() || !target.isAlive() || doctor.distanceTo(target) > 6) {
                doctor.displayClientMessage(Component.literal("祈りが途切れた").withStyle(ChatFormatting.GRAY), true);
                return false;
            }
            if (age[0] % 10 == 0) {
                ((ServerLevel) doctor.level()).sendParticles(ParticleTypes.END_ROD, target.getX(), target.getY() + 2, target.getZ(), 3, 0.3, 0.2, 0.3, 0.01);
            }
            if (age[0] % 20 == 0) {
                DoctorPerks.breathPrayer(doctor);
            }
            if (++age[0] >= ticks) {
                action.run();
                return false;
            }
            return true;
        });
    }

    /** 祈祷：患者のそばで数秒祈る（二人とも動けない）。祈りのあと、その患者の病の困難さが1下がる */
    public static final Skill INVOCATION = Skills.registerSkill(new Skill(Skills.id("invocation"), 20, 400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity target = patient(player, 4);
            treat(player, target, "祈祷", doctor -> pray(doctor, target, 60, () -> {
                int lowered = 0;
                for (var entry : Map.copyOf(Ailments.of(target)).entrySet()) {
                    Optional<Ailment> def = Ailments.definition(target, entry.getKey());
                    if (def.isPresent() && def.get().category() != AilmentCategory.SOUL && Ailments.lowerDifficulty(target, entry.getKey())) {
                        lowered++;
                    }
                }
                say(doctor, target, Component.literal(lowered > 0 ? "《祈りが届いた。病が少し軽くなった》" : "《祈りは静かに終わった》")
                        .withStyle(ChatFormatting.YELLOW));
            }));
            return true;
        }
    });

    /** 看取り：亡骸に祈ると、亡骸が消えるまでの時間が延びる（5分 → 15分） */
    public static final Skill DEATHWATCH = Skills.registerSkill(new Skill(Skills.id("deathwatch"), 10, 200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<Remains> remains = lookedRemains(player, 5);
            // 延命（神官）：看取りが瀕死の人にも届く。祈ると、瀕死の残り時間が延びる（+30秒）
            if (remains.isEmpty() && Perks.priest(player, "life_extension")) {
                for (Player other : player.serverLevel().getEntitiesOfClass(Player.class, player.getBoundingBox().inflate(5),
                        p -> p != player && Downed.isDowned(p))) {
                    if (other instanceof ServerPlayer target && Downed.extend(target, 600)) {
                        sparkle(target, ParticleTypes.HEART);
                        DoctorPerks.breathPrayer(player);
                        say(player, target, Component.literal("《命をつないだ。あと少し持ちこたえられる》").withStyle(ChatFormatting.GREEN));
                        return true;
                    }
                }
            }
            if (remains.isEmpty()) {
                player.displayClientMessage(Component.literal("祈る亡骸が見当たりません"), true);
                return false;
            }
            remains.get().extendTo(20 * 60 * 15);
            ((ServerLevel) player.level()).sendParticles(ParticleTypes.SOUL, remains.get().getX(), remains.get().getY() + 0.5, remains.get().getZ(),
                    16, 0.4, 0.3, 0.4, 0.02);
            DoctorPerks.breathPrayer(player);
            player.displayClientMessage(Component.literal("亡骸を看取った。しばらくは魂がとどまる").withStyle(ChatFormatting.YELLOW), true);
            return true;
        }
    });

    private static Optional<Remains> lookedRemains(ServerPlayer player, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        Remains best = null;
        double bestDot = 0.9;
        for (Remains r : player.level().getEntitiesOfClass(Remains.class, player.getBoundingBox().inflate(range))) {
            Vec3 to = r.position().add(0, 0.3, 0).subtract(eye);
            double dot = to.normalize().dot(look);
            if (to.length() <= range + 1 && dot > bestDot) {
                bestDot = dot;
                best = r;
            }
        }
        return Optional.ofNullable(best);
    }

    /** 魂への祈り：魂の病の害を和らげる（20分。治すことはできない） */
    public static final Skill SOUL_PRAYER = Skills.registerSkill(new Skill(Skills.id("soul_prayer"), 30, 1200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity target = patient(player, 4);
            treat(player, target, "魂への祈り", doctor -> pray(doctor, target, 60, () -> {
                DoctorPerks.easeSoul(target, Perks.priest(doctor, "deep_prayer") ? 48000 : 24000);
                say(doctor, target, Component.literal("《魂の痛みが和らいだ（治ったわけではない）》").withStyle(ChatFormatting.LIGHT_PURPLE));
            }));
            return true;
        }
    });

    // =====================================================================
    // 合わせ技
    // =====================================================================

    /** 点穴：相手の脈の急所を突いて、数秒しびれさせる（戦えない医者の、身を守る手段） */
    public static final Skill PRESSURE_POINT = Skills.registerSkill(new Skill(Skills.id("pressure_point"), 8, 300, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<LivingEntity> target = Skills.lookedAt(player, 3.5);
            if (target.isEmpty()) {
                player.displayClientMessage(Component.literal("手の届くところに相手がいません"), true);
                return false;
            }
            LivingEntity e = target.get();
            e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 6));
            e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 60, 2));
            e.addEffect(new MobEffectInstance(MobEffects.DIG_SLOWDOWN, 60, 2));
            if (e instanceof net.minecraft.world.entity.Mob mob) {
                mob.getNavigation().stop();
            }
            sparkle(e, ParticleTypes.ELECTRIC_SPARK);
            player.serverLevel().playSound(null, e.blockPosition(), SoundEvents.PLAYER_ATTACK_KNOCKBACK, SoundSource.PLAYERS, 0.8f, 1.6f);
            return true;
        }
    });

    /** 霊脈視：亡骸や相手の魂の状態が見える。呪いがかかっているかも分かる */
    public static final Skill SPIRIT_SIGHT = Skills.registerSkill(new Skill(Skills.id("spirit_sight"), 5, 40, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Optional<Remains> remains = lookedRemains(player, 6);
            if (remains.isPresent() && Skills.lookedAt(player, 6).isEmpty()) {
                Remains r = remains.get();
                player.sendSystemMessage(Component.literal("── 亡骸：" + (r.isPlayer() ? r.ownerName() : "生き物") + " ──").withStyle(ChatFormatting.LIGHT_PURPLE));
                player.sendSystemMessage(Component.literal(String.format("  魂はあと %d 秒ほど、ここにとどまる", r.ticksLeft() / 20)).withStyle(ChatFormatting.GRAY));
                return true;
            }
            LivingEntity target = patient(player, 8);
            player.sendSystemMessage(Component.literal("── 魂：").append(target.getDisplayName()).append(" ──").withStyle(ChatFormatting.LIGHT_PURPLE));
            boolean any = false;
            for (var entry : Ailments.of(target).entrySet()) {
                Optional<Ailment> def = Ailments.definition(target, entry.getKey());
                if (def.isPresent() && def.get().category() == AilmentCategory.SOUL) {
                    any = true;
                    Knowledges.update(player, k -> k.withNamed(entry.getKey()));
                    player.sendSystemMessage(Component.literal("  ・").append(Ailments.name(entry.getKey()))
                            .append(DoctorPerks.soulEased(target) ? "（和らいでいる）" : "").withStyle(ChatFormatting.LIGHT_PURPLE));
                }
            }
            // 呪印（呪詛師の呪い）と、呪った人の方角
            for (io.github.seel110.curse.CurseMarks.Mark m : io.github.seel110.curse.CurseMarks.marks(target)) {
                any = true;
                Component line = Component.literal("  ・呪印：" + curseName(m.kind()) + " ×" + m.stacks() + "（強さ " + m.resistance() + "）")
                        .withStyle(ChatFormatting.DARK_PURPLE);
                player.sendSystemMessage(line);
                m.caster().map(id -> player.serverLevel().getEntity(id)).filter(c -> c != player).ifPresent(c -> {
                    Vec3 d = c.position().subtract(target.position());
                    player.sendSystemMessage(Component.literal("    呪った者の気配：" + direction(d)).withStyle(ChatFormatting.GRAY));
                });
            }
            if (!any) {
                player.sendSystemMessage(Component.literal("  魂は澄んでいる。呪いはない").withStyle(ChatFormatting.GRAY));
            }
            return true;
        }
    });

    private static String curseName(String kind) {
        return switch (kind) {
            case "word" -> "呪言";
            case "erode" -> "蝕み";
            case "miasma" -> "瘴気";
            case "plague" -> "呪病";
            case "rot" -> "腐蝕";
            case "bind" -> "足枷";
            case "silence" -> "沈黙";
            case "seal" -> "封印";
            case "paralysis" -> "金縛り";
            case "soul" -> "魂の呪い";
            default -> kind;
        };
    }

    /** 方角（東西南北の8方位） */
    private static String direction(Vec3 d) {
        String[] names = {"南", "南西", "西", "北西", "北", "北東", "東", "南東"};
        double deg = Math.toDegrees(Math.atan2(-d.x, d.z));
        int i = (int) Math.floorMod(Math.round(deg / 45.0), 8);
        return names[i] + "（およそ " + (int) d.length() + " ブロック）";
    }

    /** 聖油作り：聖水1つと薬草1つから聖油を作る */
    public static final Skill ANOINT = Skills.registerSkill(new Skill(Skills.id("anoint"), 5, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            var inventory = player.getInventory();
            int water = -1;
            int herb = -1;
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                ItemStack stack = inventory.getItem(i);
                if (water < 0 && stack.is(MedicineItems.HOLY_WATER.get())) {
                    water = i;
                } else if (herb < 0 && HerbTable.isHerb(stack)) {
                    herb = i;
                }
            }
            if (water < 0 || herb < 0) {
                player.displayClientMessage(Component.literal("聖水と薬草が1つずつ要ります"), true);
                return false;
            }
            inventory.getItem(water).shrink(1);
            inventory.getItem(herb).shrink(1);
            ItemStack oil = new ItemStack(MedicineItems.HOLY_OIL.get());
            if (!inventory.add(oil)) {
                player.drop(oil, false);
            }
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BREWING_STAND_BREW, SoundSource.PLAYERS, 0.8f, 1.2f);
            return true;
        }
    });

    // =====================================================================
    // 奥のマス
    // =====================================================================

    private static int cureAll(ServerPlayer doctor, LivingEntity target, int points, boolean diseasesOnly) {
        int cured = 0;
        for (Map.Entry<ResourceLocation, AilmentInstance> entry : Map.copyOf(Ailments.of(target)).entrySet()) {
            Optional<Ailment> def = Ailments.definition(target, entry.getKey());
            if (def.isEmpty() || def.get().category() == AilmentCategory.SOUL || "unique".equals(def.get().treatment().orElse(""))) {
                continue;
            }
            if (diseasesOnly && def.get().category() != AilmentCategory.DISEASE) {
                continue;
            }
            if (points >= Ailments.difficulty(def.get(), entry.getValue())) {
                Ailments.cure(target, entry.getKey());
                DoctorPerks.onCured(doctor, target, entry.getKey(), def.get());
                cured++;
            }
        }
        return cured;
    }

    /** 全身治療：1回の治療で、体のケガと病をまとめて治す（困難さ3まで。儀式の場で4まで） */
    public static final Skill FULL_TREATMENT = Skills.registerSkill(new Skill(Skills.id("full_treatment"), 50, 2400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity target = patient(player, 4);
            treat(player, target, "全身治療", doctor -> {
                int cured = cureAll(doctor, target, 3 + DoctorPerks.medicineBonus(doctor), false);
                say(doctor, target, Component.literal(cured > 0 ? "《体の不調をまとめて治した（" + cured + "つ）》" : "《治せる不調はなかった》")
                        .withStyle(cured > 0 ? ChatFormatting.GREEN : ChatFormatting.GRAY));
                sparkle(target, ParticleTypes.HAPPY_VILLAGER);
            });
            return true;
        }
    });

    /** 延命：瀕死の仲間の残り時間を延ばす（+30秒） */
    public static final Skill LIFE_EXTENSION = Skills.registerSkill(new Skill(Skills.id("life_extension"), 20, 400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            for (Player other : player.serverLevel().getEntitiesOfClass(Player.class, player.getBoundingBox().inflate(5),
                    p -> p != player && Downed.isDowned(p))) {
                if (other instanceof ServerPlayer target && Downed.extend(target, 600)) {
                    sparkle(target, ParticleTypes.HEART);
                    say(player, target, Component.literal("《命をつないだ。あと少し持ちこたえられる》").withStyle(ChatFormatting.GREEN));
                    return true;
                }
            }
            player.displayClientMessage(Component.literal("近くに瀕死の人がいません"), true);
            return false;
        }
    });

    /** 疫払い：周りの村人や仲間の軽い病（困難さ2まで）を、まとめて祓う */
    public static final Skill PLAGUE_WARD = Skills.registerSkill(new Skill(Skills.id("plague_ward"), 40, 3600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            int total = 0;
            for (LivingEntity e : player.serverLevel().getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(8),
                    e -> e instanceof AbstractVillager || (e instanceof Player && Party.isAlly(player, e)))) {
                total += cureAll(player, e, 2, true);
                sparkle(e, ParticleTypes.HAPPY_VILLAGER);
            }
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BELL_RESONATE, SoundSource.PLAYERS, 0.8f, 1.2f);
            player.displayClientMessage(Component.literal("疫を祓った（" + total + "つの病）").withStyle(ChatFormatting.GREEN), true);
            return true;
        }
    });

    static boolean hasThreshold(LivingEntity entity) {
        return Perks.doctor(entity, "threshold");
    }
    // =====================================================================
    // 医師（生産職）：薬草学
    // =====================================================================

    /** 薬草の気配：しばらくのあいだ、周りの薬草が淡く光って見える（自分にだけ）。魔素を帯びた薬草も探しやすい */
    public static final Skill HERB_SENSE = Skills.registerSkill(new Skill(Skills.id("herb_sense"), 6, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            java.util.List<net.minecraft.core.BlockPos> found = new java.util.ArrayList<>();
            net.minecraft.core.BlockPos center = player.blockPosition();
            for (net.minecraft.core.BlockPos pos : net.minecraft.core.BlockPos.betweenClosed(center.offset(-16, -6, -16), center.offset(16, 6, 16))) {
                var state = level.getBlockState(pos);
                if (!state.isAir() && HerbTable.isHerb(new ItemStack(state.getBlock().asItem()))) {
                    found.add(pos.immutable());
                    if (found.size() >= 200) {
                        break;
                    }
                }
            }
            if (found.isEmpty()) {
                player.displayClientMessage(Component.literal("近くに薬草の気配はない"), true);
                return true;
            }
            int[] age = {0};
            Scheduler.every(() -> {
                if (!player.isAlive() || player.level() != level || age[0]++ > 600) {
                    return false;
                }
                if (age[0] % 10 == 0) {
                    for (net.minecraft.core.BlockPos pos : found) {
                        level.sendParticles(player, ParticleTypes.HAPPY_VILLAGER, true, pos.getX() + 0.5, pos.getY() + 0.7, pos.getZ() + 0.5,
                                1, 0.15, 0.15, 0.15, 0);
                    }
                }
                return true;
            });
            player.displayClientMessage(Component.literal("薬草の気配を " + found.size() + " か所に感じる").withStyle(ChatFormatting.GREEN), true);
            return true;
        }
    });
}
