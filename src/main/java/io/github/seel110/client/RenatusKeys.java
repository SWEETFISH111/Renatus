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
import io.github.seel110.network.SkillPayloads;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.network.PacketDistributor;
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

    /** ステータス画面（レベル・振り分け・進化）を開く（初期設定：J） */
    public static final KeyMapping OPEN_STATUS = new KeyMapping(
            "key.renatus.open_status", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, CATEGORY);

    /** スキルバーの1〜4枠目を使う（初期設定：Z・X・C・V） */
    public static final KeyMapping[] SKILL_SLOTS = {
            new KeyMapping("key.renatus.skill_1", KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_Z, CATEGORY),
            new KeyMapping("key.renatus.skill_2", KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_X, CATEGORY),
            new KeyMapping("key.renatus.skill_3", KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_C, CATEGORY),
            new KeyMapping("key.renatus.skill_4", KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_V, CATEGORY),
    };

    private RenatusKeys() {
    }

    @SubscribeEvent
    public static void onRegisterKeys(RegisterKeyMappingsEvent event) {
        event.register(OPEN_SKILL_TREE);
        event.register(OPEN_STATUS);
        for (KeyMapping key : SKILL_SLOTS) {
            event.register(key);
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        while (OPEN_SKILL_TREE.consumeClick()) {
            if (minecraft.player != null && minecraft.screen == null) {
                minecraft.setScreen(new SkillTreeScreen());
            }
        }
        while (OPEN_STATUS.consumeClick()) {
            if (minecraft.player != null && minecraft.screen == null) {
                minecraft.setScreen(new StatusScreen());
            }
        }
        for (int i = 0; i < SKILL_SLOTS.length; i++) {
            while (SKILL_SLOTS[i].consumeClick()) {
                if (minecraft.player != null && minecraft.screen == null) {
                    PacketDistributor.sendToServer(new SkillPayloads.UseSkill(i));
                }
            }
        }
    }
}
