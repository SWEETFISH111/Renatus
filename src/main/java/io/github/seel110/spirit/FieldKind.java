package io.github.seel110.spirit;

import io.github.seel110.magic.MagicElement;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import org.joml.Vector3f;

/**
 * 場の力の種類（design/renatus-spiritist.md「芯の仕組み：場の力」）。
 * 森＝木、水辺＝水、高い山＝風、洞窟や岩場＝土、溶岩やネザー＝火。
 * ダメージの属性は魔術師の属性の表をそのまま使う（木は土の属性で、見た目だけ緑）。
 */
public enum FieldKind {
    WOOD("wood", "木", 0x5FD35A, MagicElement.EARTH),
    WATER("water", "水", 0x4A9AF5, MagicElement.WATER),
    WIND("wind", "風", 0xC8F5E4, MagicElement.WIND),
    EARTH("earth", "土", 0xB98A4E, MagicElement.EARTH),
    FIRE("fire", "火", 0xFF6A30, MagicElement.FIRE);

    public final String id;
    public final String label;
    public final int color;
    public final MagicElement element;

    FieldKind(String id, String label, int color, MagicElement element) {
        this.id = id;
        this.label = label;
        this.color = color;
        this.element = element;
    }

    public ParticleOptions particle() {
        return switch (this) {
            case WOOD -> ParticleTypes.HAPPY_VILLAGER;
            case WATER -> ParticleTypes.SPLASH;
            case WIND -> ParticleTypes.CLOUD;
            case EARTH -> new DustParticleOptions(new Vector3f(0.6f, 0.45f, 0.25f), 1.2f);
            case FIRE -> ParticleTypes.FLAME;
        };
    }

    public FieldKind next() {
        return values()[(ordinal() + 1) % values().length];
    }

    public static FieldKind byIndex(int index) {
        FieldKind[] all = values();
        return all[Math.floorMod(index, all.length)];
    }
}
