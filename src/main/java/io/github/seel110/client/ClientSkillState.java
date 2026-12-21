package io.github.seel110.client;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.Map;

/**
 * クライアント側で覚えておく、スキルのクールダウン（HUDの表示用）。
 * 本当に使えるかどうかはサーバーが判定する。
 */
public final class ClientSkillState {

    private static final Map<ResourceLocation, long[]> COOLDOWNS = new HashMap<>();

    /** ストックしている魔法（魔法保存）。なければ null */
    private static ResourceLocation stock;

    private ClientSkillState() {
    }

    public static void setStock(ResourceLocation skill) {
        stock = skill;
    }

    public static ResourceLocation stock() {
        return stock;
    }

    private static long now() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.level == null ? 0 : minecraft.level.getGameTime();
    }

    public static void startCooldown(ResourceLocation skill, int ticks) {
        // [使えるようになる時刻, クールダウンの長さ]
        COOLDOWNS.put(skill, new long[]{now() + ticks, ticks});
    }

    /** 残りの割合（1.0＝使ったばかり、0＝使える） */
    public static float cooldownProgress(ResourceLocation skill) {
        long[] entry = COOLDOWNS.get(skill);
        if (entry == null || entry[1] <= 0) {
            return 0;
        }
        long remaining = entry[0] - now();
        return remaining <= 0 ? 0 : Math.min(1f, remaining / (float) entry[1]);
    }
}
