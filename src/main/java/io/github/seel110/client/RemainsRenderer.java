package io.github.seel110.client;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import io.github.seel110.death.Remains;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.inventory.InventoryMenu;

/**
 * 亡骸の見た目：中身の生き物（プレイヤーならその人の姿）が横たわっている。
 */
public class RemainsRenderer extends EntityRenderer<Remains> {

    public RemainsRenderer(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = 0.4f;
    }

    private static Entity body(Remains remains) {
        if (remains.renderCache instanceof Entity entity) {
            return entity;
        }
        ClientLevel level = Minecraft.getInstance().level;
        Entity entity = null;
        if (level != null) {
            if (remains.isPlayer()) {
                entity = new RemotePlayer(level, new GameProfile(remains.owner().get(), remains.ownerName()));
            } else {
                entity = BuiltInRegistries.ENTITY_TYPE.getOptional(remains.kind()).map(type -> type.create(level)).orElse(null);
            }
        }
        if (entity != null) {
            entity.setYRot(0);
            entity.setXRot(0);
            if (entity instanceof LivingEntity living) {
                living.yBodyRot = 0;
                living.yBodyRotO = 0;
                living.yHeadRot = 0;
                living.yHeadRotO = 0;
            }
        }
        remains.renderCache = entity;
        return entity;
    }

    @Override
    public void render(Remains remains, float yaw, float partialTick, PoseStack poseStack, MultiBufferSource buffer, int light) {
        Entity body = body(remains);
        if (body != null) {
            poseStack.pushPose();
            poseStack.mulPose(Axis.YP.rotationDegrees(-remains.getYRot()));
            // 横たわらせる
            poseStack.translate(0, 0.15, 0);
            poseStack.mulPose(Axis.ZP.rotationDegrees(90));
            poseStack.translate(-body.getBbHeight() / 2.0, -body.getBbWidth() / 2.0, 0);
            Minecraft.getInstance().getEntityRenderDispatcher().render(body, 0, 0, 0, 0, 0, poseStack, buffer, light);
            poseStack.popPose();
        }
        super.render(remains, yaw, partialTick, poseStack, buffer, light);
    }

    @Override
    public ResourceLocation getTextureLocation(Remains remains) {
        return InventoryMenu.BLOCK_ATLAS;
    }
}
