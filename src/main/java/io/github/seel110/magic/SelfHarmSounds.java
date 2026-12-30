package io.github.seel110.magic;

import io.github.seel110.Renatus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;

/** 自傷のあいだ、ほかの仕組み（ほかのModなど）が鳴らす「傷を受けた音」も止める（2026-12-31） */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SelfHarmSounds {

    private SelfHarmSounds() {
    }

    static boolean hurtSound(PlayLevelSoundEvent event) {
        return MageSkills.SELF_HARM_QUIET && event.getSound() != null
                && event.getSound().value().getLocation().getPath().contains("hurt");
    }

    @SubscribeEvent
    public static void onAtEntity(PlayLevelSoundEvent.AtEntity event) {
        if (hurtSound(event) || (event.getSound() != null && event.getSound().value().getLocation().getPath().contains("hurt")
                && io.github.seel110.damage.QuietHurt.is(event.getEntity()))) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onAtPosition(PlayLevelSoundEvent.AtPosition event) {
        if (hurtSound(event)) {
            event.setCanceled(true);
        }
    }
}
