package io.github.seel110.race;

import io.github.seel110.Renatus;
import io.github.seel110.job.Job;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.DataPackRegistryEvent;

/**
 * JSONで定義するもの（データパックレジストリ）の登録。
 * 種族は data/&lt;名前空間&gt;/renatus/race/、職業は data/&lt;名前空間&gt;/renatus/job/ にJSONを置く。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public class RenatusRegistries {

    public static final ResourceKey<Registry<Race>> RACE =
            ResourceKey.createRegistryKey(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "race"));

    public static final ResourceKey<Registry<Job>> JOB =
            ResourceKey.createRegistryKey(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "job"));

    @SubscribeEvent
    public static void onNewDataPackRegistries(DataPackRegistryEvent.NewRegistry event) {
        // 2つ目の引数はクライアントへの同期用。種族選択画面で一覧を出すために同期しておく
        event.dataPackRegistry(RACE, Race.CODEC, Race.CODEC);
        event.dataPackRegistry(JOB, Job.CODEC, Job.CODEC);
    }
}
