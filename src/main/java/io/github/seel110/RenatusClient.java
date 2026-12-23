package io.github.seel110;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

// This class will not load on dedicated servers. Accessing client side code from here is safe.
@Mod(value = Renatus.MODID, dist = Dist.CLIENT)
// You can use EventBusSubscriber to automatically register all static methods in the class annotated with @SubscribeEvent
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public class RenatusClient {
    public RenatusClient(ModContainer container) {
        // Allows NeoForge to create a config screen for this mod's configs.
        // The config screen is accessed by going to the Mods screen > clicking on your mod > clicking on config.
        // Do not forget to add translations for your config options to the en_us.json file.
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
    }

    @SubscribeEvent
    static void onClientSetup(FMLClientSetupEvent event) {
        // Some client setup code
        Renatus.LOGGER.info("HELLO FROM CLIENT SETUP");
        Renatus.LOGGER.info("MINECRAFT NAME >> {}", Minecraft.getInstance().getUser().getName());
    }

    /** 杖が光っているかどうかで見た目を変える（モデルの "renatus:lit"） */
    @SubscribeEvent
    static void onRegisterItemProperties(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            for (var staff : java.util.List.of(io.github.seel110.item.RenatusItems.WOODEN_STAFF,
                    io.github.seel110.item.RenatusItems.AMETHYST_STAFF)) {
                net.minecraft.client.renderer.item.ItemProperties.register(staff.get(),
                        net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "lit"),
                        (stack, level, entity, seed) -> {
                            var current = level != null ? level : Minecraft.getInstance().level;
                            return current != null && io.github.seel110.item.StaffItem.isLit(stack, current) ? 1.0f : 0.0f;
                        });
            }
        });
    }

    @SubscribeEvent
    static void onRegisterScreens(net.neoforged.neoforge.client.event.RegisterMenuScreensEvent event) {
        event.register(io.github.seel110.medicine.MedicineItems.MEDICINE_TABLE_MENU.get(),
                io.github.seel110.client.MedicineTableScreen::new);
    }

    @SubscribeEvent
    static void onRegisterRenderers(net.neoforged.neoforge.client.event.EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(io.github.seel110.death.DeathItems.REMAINS.get(), io.github.seel110.client.RemainsRenderer::new);
        event.registerEntityRenderer(io.github.seel110.spirit.SpiritItems.SPIRIT.get(), io.github.seel110.client.SpiritRenderer::new);
        event.registerBlockEntityRenderer(io.github.seel110.hunter.HunterItems.FAKE_BE.get(), io.github.seel110.client.FakeBlockRenderer::new);
    }
}
