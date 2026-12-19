package io.github.seel110.client;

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
}
