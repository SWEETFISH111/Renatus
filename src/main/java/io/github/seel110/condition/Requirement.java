package io.github.seel110.condition;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.growth.Growth;
import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.RenatusAttachments;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;

import java.util.List;
import java.util.Optional;

/**
 * 「〇〇を満たしていること」という条件1つ。種族の進化の条件に使う（将来は上位職の条件にも使う）。
 *
 * <pre>
 * { "type": "level", "min": 10 }                                       レベル10以上
 * { "type": "rank", "min": 2 }                                         格2以上
 * { "type": "reincarnations", "min": 1 }                               1回以上転生している
 * { "type": "skill", "skill": "renatus:slash" }                        その技能を持っている
 * { "type": "attribute", "attribute": "renatus:magic_power", "min": 1.5 }  ステータスが一定以上
 * { "type": "job_nodes", "job": "renatus:swordsman", "min": 3 }        その職業のツリーで3マス以上習得
 * { "type": "counter", "key": "damage_taken.physical", "min": 500 }    魂に刻まれた経験の記録が一定以上（Counters）
 * { "type": "job_node", "job": "renatus:swordsman", "key": "rhythm" }  その職業の、そのマスを習得している（1.0.39）
 * </pre>
 */
public record Requirement(Type type,
                          Optional<Double> min,
                          Optional<ResourceLocation> skill,
                          Optional<ResourceLocation> attribute,
                          Optional<ResourceLocation> job,
                          Optional<String> key) {

    public static final Codec<Requirement> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Type.CODEC.fieldOf("type").forGetter(Requirement::type),
            Codec.DOUBLE.optionalFieldOf("min").forGetter(Requirement::min),
            ResourceLocation.CODEC.optionalFieldOf("skill").forGetter(Requirement::skill),
            ResourceLocation.CODEC.optionalFieldOf("attribute").forGetter(Requirement::attribute),
            ResourceLocation.CODEC.optionalFieldOf("job").forGetter(Requirement::job),
            Codec.STRING.optionalFieldOf("key").forGetter(Requirement::key)
    ).apply(instance, Requirement::new));

    public enum Type implements StringRepresentable {
        LEVEL("level"),
        RANK("rank"),
        REINCARNATIONS("reincarnations"),
        SKILL("skill"),
        ATTRIBUTE("attribute"),
        JOB_NODES("job_nodes"),
        COUNTER("counter"),
        /** バニラの統計（Stats.CUSTOM）。key に "minecraft:walk_one_cm" など。サーバーでだけ判定できる */
        STAT("stat"),
        /** 技能を1つ以上習得した職業の数 */
        JOBS_LEARNED("jobs_learned"),
        /** 体の選び（key に "blood=wolf" など。獣人の血で分かれる進化先。満たさなければ進化先に出ない） */
        BODY_META("body_meta"),
        /** その属性の攻撃点（key に属性の id。壁で頭打ちにする前の値）。2026-12-27 */
        ATTACK_POINT("attack_point"),
        /** その属性の耐性（key に属性の id。壁で頭打ちにする前の値）。2026-12-27 */
        RESISTANCE("resistance"),
        /** その職業の、そのマスを習得している（job と key＝マスID。1.0.39） */
        JOB_NODE("job_node");

        public static final Codec<Type> CODEC = StringRepresentable.fromEnum(Type::values);

        private final String name;

        Type(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    /** 生きた時間の条件なら、残りの分（満たしていれば・ほかの条件なら -1。2026-12-27：残り時間を見せる） */
    public double minutesLeft(net.minecraft.world.entity.player.Player player) {
        if (type != Type.COUNTER || key.filter("life.minutes"::equals).isEmpty()) {
            return -1;
        }
        double now = io.github.seel110.profile.Profiles.get(player).soul().counter("life.minutes");
        double left = minValue() - now;
        return left > 0 ? left : -1;
    }

    private double minValue() {
        return min.orElse(0.0);
    }

    /** 条件を満たしているか（クライアントでも同期されたデータで判定できる） */
    public boolean test(LivingEntity entity) {
        PlayerProfile profile = entity.getData(RenatusAttachments.PROFILE);
        return switch (type) {
            case LEVEL -> Growth.level(entity) >= minValue();
            case RANK -> io.github.seel110.growth.Rank.of(entity) >= minValue();
            case REINCARNATIONS -> profile.soul().reincarnations() >= minValue();
            case SKILL -> skill.map(profile.skills()::contains).orElse(false);
            case ATTRIBUTE -> attribute.flatMap(BuiltInRegistries.ATTRIBUTE::getHolder).map(holder -> {
                AttributeInstance instance = entity.getAttribute(holder);
                return instance != null && instance.getValue() >= minValue();
            }).orElse(false);
            case JOB_NODES -> job.map(id -> profile.soul().learnedIn(id).size() >= minValue()).orElse(false);
            case COUNTER -> key.map(k -> profile.soul().counter(k) >= minValue()).orElse(false);
            case STAT -> entity instanceof net.minecraft.server.level.ServerPlayer player && key.map(k -> {
                ResourceLocation statId = ResourceLocation.tryParse(k);
                if (statId == null || !BuiltInRegistries.CUSTOM_STAT.containsKey(statId)) {
                    return false;
                }
                return player.getStats().getValue(net.minecraft.stats.Stats.CUSTOM.get(BuiltInRegistries.CUSTOM_STAT.get(statId))) >= minValue();
            }).orElse(false);
            case JOBS_LEARNED -> profile.soul().learned().values().stream().filter(set -> !set.isEmpty()).count() >= minValue();
            case BODY_META -> key.map(k -> {
                int eq = k.indexOf('=');
                return eq > 0 && io.github.seel110.race.Evo.body(entity).meta(k.substring(0, eq)).equals(k.substring(eq + 1));
            }).orElse(false);
            case ATTACK_POINT, RESISTANCE -> rawPoint(entity) >= minValue();
            case JOB_NODE -> job.isPresent() && key.isPresent() && profile.soul().learnedIn(job.get()).contains(key.get());
        };
    }

    /** 画面に出す説明 */
    public Component describe() {
        String number = minValue() == Math.floor(minValue()) ? String.valueOf((long) minValue()) : String.valueOf(minValue());
        return switch (type) {
            case LEVEL -> Component.literal("レベル " + number + " 以上");
            case RANK -> Component.literal("格 " + number + " 以上");
            case REINCARNATIONS -> Component.literal("転生 " + number + " 回以上");
            case SKILL -> Component.literal("技能「").append(skill.map(id ->
                    (Component) Component.translatable("skill." + id.getNamespace() + "." + id.getPath()))
                    .orElse(Component.literal("?"))).append("」を持っている");
            case ATTRIBUTE -> attribute.flatMap(BuiltInRegistries.ATTRIBUTE::getHolder)
                    .map(holder -> Component.translatable(holder.value().getDescriptionId())
                            .append(" " + number + " 以上"))
                    .orElse(Component.literal("?"));
            case JOB_NODES -> Component.literal("職業「").append(job.map(id ->
                    (Component) Component.translatable("job." + id.getNamespace() + "." + id.getPath()))
                    .orElse(Component.literal("?"))).append("」の技能を " + number + " 個以上習得");
            case COUNTER -> Component.translatable("counter.renatus." + key.orElse("?"))
                    .append(" " + number + " 以上");
            case STAT -> Component.literal(key.orElse("?") + " " + number + " 以上");
            case JOBS_LEARNED -> Component.literal("職業を " + number + " つ以上学んでいる");
            case BODY_META -> Component.literal("体の選び：" + key.orElse("?"));
            case ATTACK_POINT, RESISTANCE -> pointName().append(" " + number + " 以上");
            case JOB_NODE -> Component.literal("職業「").append(jobName()).append("」の「").append(nodeName()).append("」を習得");
        };
    }

    /**
     * まだ満たしていない条件の「ぼんやりした手がかり」。数は出さず、何をすればいいかだけ分かる（2026-12-26 ちびちゃん）。
     * 出さないほうがいいもの（体の選び）は null
     */
    public Component hint() {
        return switch (type) {
            case LEVEL -> Component.literal("もっと育つ（レベルを上げる）");
            case RANK -> Component.literal("魂の格を上げる");
            case REINCARNATIONS -> Component.literal("転生を重ねる");
            case SKILL -> Component.literal("技能「").append(skill.map(id ->
                    (Component) Component.translatable("skill." + id.getNamespace() + "." + id.getPath()))
                    .orElse(Component.literal("?"))).append("」を身につける");
            case ATTRIBUTE -> attribute.flatMap(BuiltInRegistries.ATTRIBUTE::getHolder)
                    .map(holder -> (Component) Component.translatable(holder.value().getDescriptionId()).copy().append("を伸ばす"))
                    .orElse(Component.literal("体を鍛える"));
            case JOB_NODES -> Component.literal("職業「").append(job.map(id ->
                    (Component) Component.translatable("job." + id.getNamespace() + "." + id.getPath()))
                    .orElse(Component.literal("?"))).append("」を深める");
            case COUNTER -> Component.literal("「").append(Component.translatable("counter.renatus." + key.orElse("?"))).append("」がまだ足りない");
            case STAT -> Component.literal("「").append(Component.translatable("stat." + key.orElse("?").replace(':', '.'))).append("」がまだ足りない");
            case JOBS_LEARNED -> Component.literal("いろいろな職業を学ぶ");
            case BODY_META -> null;
            case ATTACK_POINT, RESISTANCE -> pointName().append("を伸ばす");
            case JOB_NODE -> Component.literal("職業「").append(jobName()).append("」の「").append(nodeName()).append("」を身につける");
        };
    }

    /**
     * まだ見ぬ道（「？？？」の上位職・進化）での見せ方を一つにそろえる（2026-12-29 ちびちゃん）：
     * 満たした条件は数ごと見える。満たしていない条件は「何をすればいいか」だけ見えて、どれだけ要るかは見えない
     */
    public Component shownWhileHidden(LivingEntity entity) {
        if (test(entity)) {
            return describe();
        }
        Component h = hintWithProgress(entity);
        return h != null ? h : Component.literal("？？？");
    }

    /**
     * 手がかり＋「今いくつか」。ゴールの数は見せないが、自分がどこまで来たかは見える（着実に進んでいる安心感。2026-12-30 ちびちゃん）
     */
    public Component hintWithProgress(LivingEntity entity) {
        Component h = hint();
        if (h == null) {
            return null;
        }
        double now = current(entity);
        if (Double.isNaN(now)) {
            return h;
        }
        String n = now == Math.floor(now) ? String.valueOf((long) now) : String.format("%.1f", now);
        return h.copy().append(Component.literal("（今 " + n + "）").withStyle(net.minecraft.ChatFormatting.AQUA));
    }

    /** 数で測れる条件の、今の値（測れないものは NaN） */
    public double current(LivingEntity entity) {
        PlayerProfile profile = entity.getData(RenatusAttachments.PROFILE);
        return switch (type) {
            case LEVEL -> Growth.level(entity);
            case RANK -> io.github.seel110.growth.Rank.of(entity);
            case REINCARNATIONS -> profile.soul().reincarnations();
            case ATTRIBUTE -> attribute.flatMap(BuiltInRegistries.ATTRIBUTE::getHolder).map(holder -> {
                AttributeInstance instance = entity.getAttribute(holder);
                return instance == null ? Double.NaN : Math.floor(instance.getValue() * 10) / 10.0;
            }).orElse(Double.NaN);
            case JOB_NODES -> job.map(id -> (double) profile.soul().learnedIn(id).size()).orElse(Double.NaN);
            case COUNTER -> key.map(k -> Math.floor(profile.soul().counter(k))).orElse(Double.NaN);
            case JOBS_LEARNED -> profile.soul().learned().values().stream().filter(set -> !set.isEmpty()).count();
            case ATTACK_POINT, RESISTANCE -> rawPoint(entity);
            default -> Double.NaN;
        };
    }

    private Component jobName() {
        return job.map(id -> (Component) Component.translatable("job." + id.getNamespace() + "." + id.getPath())).orElse(Component.literal("?"));
    }

    private Component nodeName() {
        return job.map(id -> (Component) Component.translatable("job." + id.getNamespace() + "." + id.getPath() + ".node." + key.orElse("?")))
                .orElse(Component.literal("?"));
    }

    private java.util.Optional<io.github.seel110.resistance.ResistanceType> resType() {
        return key.flatMap(k -> java.util.Arrays.stream(io.github.seel110.resistance.ResistanceType.values()).filter(t -> t.id().equals(k)).findFirst());
    }

    private net.minecraft.network.chat.MutableComponent pointName() {
        return resType().map(t -> Component.translatable("attribute.renatus." + (type == Type.ATTACK_POINT ? t.attackAttributeName() : t.attributeName())))
                .orElse(Component.literal("?"));
    }

    /** 壁で頭打ちにする前の攻撃点・耐性（Attribute の値） */
    private double rawPoint(LivingEntity entity) {
        return resType().map(t -> {
            var holder = type == Type.ATTACK_POINT
                    ? (t.hasAttackPoint() ? io.github.seel110.RenatusAttributes.ATTACK_POINTS.get(t) : null)
                    : io.github.seel110.RenatusAttributes.RESISTANCES.get(t);
            AttributeInstance instance = holder == null ? null : entity.getAttribute(holder);
            return instance == null ? 0.0 : Math.floor(instance.getValue());
        }).orElse(0.0);
    }

    public static boolean testAll(List<Requirement> requirements, LivingEntity entity) {
        return requirements.stream().allMatch(r -> r.test(entity));
    }
}
