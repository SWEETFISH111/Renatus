package io.github.seel110.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.seel110.Renatus;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import org.lwjgl.glfw.GLFW;

/**
 * Renatusのキー操作。キーは「設定 → 操作設定」から変えられる。
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class RenatusKeys {

    public static final String CATEGORY = "key.categories.renatus";

    /** スキルツリー画面を開く（初期設定：K） */
    public static final KeyMapping OPEN_SKILL_TREE = new KeyMapping(
            "key.renatus.open_skill_tree", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, CATEGORY);

    private RenatusKeys() {
    }

    @SubscribeEvent
    public static void onRegisterKeys(RegisterKeyMappingsEvent event) {
        event.register(OPEN_SKILL_TREE);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        while (OPEN_SKILL_TREE.consumeClick()) {
            if (minecraft.player != null && minecraft.screen == null) {
                minecraft.setScreen(new SkillTreeScreen());
            }
        }
    }
}
