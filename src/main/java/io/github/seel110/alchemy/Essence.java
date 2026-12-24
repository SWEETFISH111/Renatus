package io.github.seel110.alchemy;

import java.util.Optional;

/**
 * 本質の種類（design/renatus-alchemist.md「本質」）。どの物にも、いくつかの本質が混ざっている。
 * 光と影は珍しい本質：ふつうには見えず、「隠れた本質」のマスがあるときだけ取り出せる。
 */
public enum Essence {
    METAL("metal", "金属", 0xC0C8D0, false),
    STONE("stone", "石", 0x9A8F80, false),
    LIFE("life", "生命", 0xE07070, false),
    PLANT("plant", "植物", 0x6CC060, false),
    WATER("water", "水", 0x5AA0E8, false),
    FLAME("flame", "炎", 0xF08A30, false),
    MANA("mana", "魔素", 0xB070F0, false),
    LIGHT("light", "光", 0xFFF0A0, true),
    SHADOW("shadow", "影", 0x605070, true);

    public final String id;
    public final String label;
    public final int color;
    public final boolean rare;

    Essence(String id, String label, int color, boolean rare) {
        this.id = id;
        this.label = label;
        this.color = color;
        this.rare = rare;
    }

    public static Optional<Essence> byId(String id) {
        for (Essence e : values()) {
            if (e.id.equals(id)) {
                return Optional.of(e);
            }
        }
        return Optional.empty();
    }

    public static Essence byIdOr(String id, Essence fallback) {
        return byId(id).orElse(fallback);
    }
}
