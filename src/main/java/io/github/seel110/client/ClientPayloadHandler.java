package io.github.seel110.client;

import io.github.seel110.network.CastPayload;
import io.github.seel110.network.SkillCooldownPayload;
import io.github.seel110.network.StockPayload;
import net.minecraft.client.Minecraft;

/**
 * クライアントでだけ実行されるパケット処理。
 * このクラスは画面（Screen）を参照するので、サーバー側のコードから直接 new したりしない。
 */
public final class ClientPayloadHandler {

    private ClientPayloadHandler() {
    }

    public static void openSelection() {
        Minecraft.getInstance().setScreen(new SelectionScreen());
    }

    public static void cast(CastPayload payload) {
        CastHud.onCast(payload.skill(), payload.ticks(), payload.bonus());
    }

    public static void stock(StockPayload payload) {
        ClientSkillState.setStock(payload.skill().orElse(null));
    }

    public static void skillCooldown(SkillCooldownPayload payload) {
        ClientSkillState.startCooldown(payload.skill(), payload.ticks());
    }
}
