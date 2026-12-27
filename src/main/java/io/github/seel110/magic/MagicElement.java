package io.github.seel110.magic;

import io.github.seel110.Renatus;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import org.joml.Vector3f;

import java.util.Optional;

/**
 * 魔法の素材になる属性（design/renatus-skilltrees.md「属性と形は別々の仕組みにする」）。
 *
 * - 魔術師が得るのは火・風・土・水・空間の5つ
 * - 派生属性（雷・爆発・氷雪・重力）は森羅術師、聖・魔は複合職（黒魔道士・白魔道士）のもの。まだ得る手段はないが、
 *   すべての形の魔法がここにある属性を素材として受け取れるように、最初から表に入れておく
 * - 属性ごとの「形での効き方」は MagicEffects の表に書く。属性が増えたら、ここと表に足すだけですべての形で使える
 */
public enum MagicElement {
    FIRE("fire", "火", 0xFF6A30, ResistanceType.FIRE, "fire_magic", null),
    WIND("wind", "風", 0x9AF0C8, ResistanceType.WIND, "wind_magic", null),
    EARTH("earth", "土", 0xB98A4E, ResistanceType.EARTH, "earth_magic", null),
    WATER("water", "水", 0x4A9AF5, ResistanceType.WATER, "water_magic", null),
    SPACE("space", "空間", 0xC48AF5, ResistanceType.SPACE, "space_magic", null),
    LIGHTNING("lightning", "雷", 0xF5E54A, ResistanceType.LIGHTNING, "lightning_magic", WIND),
    EXPLOSION("explosion", "爆炎", 0xFF8A20, ResistanceType.FIRE, "fire_magic", FIRE),
    ICE("ice", "氷雪", 0xB0E8FF, ResistanceType.WATER, "water_magic", WATER),
    GRAVITY("gravity", "重力", 0x7A5A80, ResistanceType.EARTH, "earth_magic", EARTH),
    HOLY("holy", "聖", 0xFFF2B8, ResistanceType.HOLY, "holy_magic", null),
    DARK("dark", "魔", 0x8A30B0, ResistanceType.DEMONIC, "dark_magic", null),
    // ===== 虹色の魔導士の混ぜた属性（1.0.43。design/renatus-rainbow-mage.md）。順番は保存に使うので、必ず末尾に足す =====
    /** 鋼：土の強化。土と物理に半分ずつ。防具を貫く */
    STEEL("steel", "鋼", 0xA8B4C0, ResistanceType.EARTH, "steel_magic", EARTH),
    /** 熔岩：火＋土。地面を焼く */
    MAGMA("magma", "熔岩", 0xE0501A, ResistanceType.FIRE, "magma_magic", FIRE),
    /** 泥沼：土＋水。足を取る沼 */
    MIRE("mire", "泥沼", 0x6E5A3A, ResistanceType.EARTH, "mire_magic", EARTH),
    /** 嵐：水＋風。叩きつけて吹き飛ばす */
    STORM("storm", "嵐", 0x5A8AB8, ResistanceType.WIND, "storm_magic", WIND),
    /** 炎の渦：風＋火。巻き込んで焼き続ける */
    VORTEX("vortex", "炎の渦", 0xFF9A50, ResistanceType.WIND, "vortex_magic", WIND),
    /** 蒸気：火＋水（風が運んで混ぜる）。視界を奪う */
    STEAM("steam", "蒸気", 0xDDE6EA, ResistanceType.WATER, "steam_magic", WATER),
    /** 砂塵：土＋風（水が固めて運ぶ）。狙いを狂わせる */
    DUST("dust", "砂塵", 0xC8B078, ResistanceType.EARTH, "dust_magic", EARTH),
    /** 噴火：熔岩＋風。遅れて地面から吹き上がる */
    ERUPTION("eruption", "噴火", 0xC8321A, ResistanceType.FIRE, "eruption_magic", FIRE),
    /** 吹雪：嵐＋氷。広く凍てつかせる */
    BLIZZARD("blizzard", "吹雪", 0xE0F4FF, ResistanceType.WATER, "blizzard_magic", WATER),
    /** 雷霆：嵐＋雷。大きく連なる雷 */
    THUNDER("thunder", "雷霆", 0xFFF07A, ResistanceType.LIGHTNING, "thunder_magic", WIND),
    /** 白熱：爆炎＋鋼。灼けた鋼の一閃。防具を貫く */
    INCANDESCENCE("incandescence", "白熱", 0xFFE6C0, ResistanceType.FIRE, "incandescence_magic", FIRE);

    /** 混ぜた属性（虹色の魔導士）。2つ混ぜ */
    public static final MagicElement[] MIXES = {MAGMA, MIRE, STORM, VORTEX, STEAM, DUST};
    /** 3つ混ぜ（奥） */
    public static final MagicElement[] DEEP = {ERUPTION, BLIZZARD, THUNDER, INCANDESCENCE};

    /** 魔術師が得る5つ */
    public static final MagicElement[] BASIC = {FIRE, WIND, EARTH, WATER, SPACE};

    public final String id;
    public final String label;
    public final int color;
    public final ResistanceType resistance;
    private final String damageType;
    private final MagicElement base;

    MagicElement(String id, String label, int color, ResistanceType resistance, String damageType, MagicElement base) {
        this.id = id;
        this.label = label;
        this.color = color;
        this.resistance = resistance;
        this.damageType = damageType;
        this.base = base;
    }

    /** 混ぜた属性か（2つ・3つ混ぜ。1.0.43） */
    public boolean isMix() {
        for (MagicElement e : MIXES) {
            if (e == this) {
                return true;
            }
        }
        return isDeep();
    }

    public boolean isDeep() {
        for (MagicElement e : DEEP) {
            if (e == this) {
                return true;
            }
        }
        return false;
    }

    /** 派生属性なら元の属性（雷なら風）。そうでなければ自分 */
    public MagicElement family() {
        return base == null ? this : base;
    }

    public boolean isDerived() {
        return base != null;
    }

    public static Optional<MagicElement> byId(String id) {
        for (MagicElement e : values()) {
            if (e.id.equals(id)) {
                return Optional.of(e);
            }
        }
        return Optional.empty();
    }

    public DamageSource damage(ServerPlayer caster, Entity direct) {
        var holder = caster.serverLevel().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, damageType)));
        return new DamageSource(holder, direct == null ? caster : direct, caster);
    }

    /** 持ち主のいない属性ダメージ（自傷用） */
    public DamageSource ownerless(net.minecraft.server.level.ServerLevel level) {
        return new DamageSource(level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(damageKey()));
    }

    public ResourceKey<DamageType> damageKey() {
        return ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, damageType));
    }

    /** 属性の色の粒子 */
    public ParticleOptions dust(float scale) {
        return new DustParticleOptions(new Vector3f(((color >> 16) & 0xFF) / 255f, ((color >> 8) & 0xFF) / 255f, (color & 0xFF) / 255f), scale);
    }

    /** その属性らしい粒子 */
    public ParticleOptions particle() {
        return switch (this) {
            case FIRE, EXPLOSION -> ParticleTypes.FLAME;
            case MAGMA, ERUPTION -> ParticleTypes.LAVA;
            case VORTEX -> ParticleTypes.SMALL_FLAME;
            case INCANDESCENCE -> ParticleTypes.WAX_OFF;
            case STEEL -> ParticleTypes.CRIT;
            case MIRE -> ParticleTypes.FALLING_DRIPSTONE_WATER;
            case STORM -> ParticleTypes.GUST;
            case STEAM -> ParticleTypes.POOF;
            case DUST -> ParticleTypes.WHITE_ASH;
            case BLIZZARD -> ParticleTypes.SNOWFLAKE;
            case THUNDER -> ParticleTypes.ELECTRIC_SPARK;
            case WIND -> ParticleTypes.CLOUD;
            case EARTH, GRAVITY -> ParticleTypes.ASH;
            case WATER -> ParticleTypes.SPLASH;
            case ICE -> ParticleTypes.SNOWFLAKE;
            case SPACE -> ParticleTypes.PORTAL;
            case LIGHTNING -> ParticleTypes.ELECTRIC_SPARK;
            case HOLY -> ParticleTypes.END_ROD;
            case DARK -> ParticleTypes.SQUID_INK;
        };
    }
}
