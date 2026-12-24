package io.github.seel110.race;

import io.github.seel110.Renatus;
import io.github.seel110.damage.DamageProfile;
import io.github.seel110.job.Job;
import io.github.seel110.skill.SkillAcquisition;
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

    /** スキルの獲得条件。サーバーだけで判定するので同期しない */
    public static final ResourceKey<Registry<SkillAcquisition>> SKILL_ACQUISITION =
            ResourceKey.createRegistryKey(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "skill_acquisition"));

    /** ダメージの種類ごとの属性と攻撃点の配分。サーバーだけで使うので同期しない */
    public static final ResourceKey<Registry<DamageProfile>> DAMAGE_PROFILE =
            ResourceKey.createRegistryKey(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "damage_profile"));

    /** 不調（負傷・病気・魔素の乱れ・魂の病気）。画面に名前と種類を出すので同期する */
    public static final ResourceKey<Registry<io.github.seel110.ailment.Ailment>> AILMENT =
            ResourceKey.createRegistryKey(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "ailment"));

    /** モブの上位種。サーバーだけで使う */
    public static final ResourceKey<Registry<io.github.seel110.monster.MobVariant>> MOB_VARIANT =
            ResourceKey.createRegistryKey(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "mob_variant"));

    /** 鍛冶の素材と性質。道具の説明に出すので同期する */
    public static final ResourceKey<Registry<io.github.seel110.smith.ForgeMaterial>> FORGE_MATERIAL =
            ResourceKey.createRegistryKey(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "forge_material"));

    /** 魔道具の作り方。一覧を出すので同期する */
    public static final ResourceKey<Registry<io.github.seel110.artifice.DeviceRecipe>> ARTIFICE_DEVICE =
            ResourceKey.createRegistryKey(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "artifice_device"));

    /** 錬金術師の変成の作り方 */
    public static final ResourceKey<Registry<io.github.seel110.alchemy.Transmutation>> TRANSMUTATION =
            ResourceKey.createRegistryKey(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "transmutation"));

    @SubscribeEvent
    public static void onNewDataPackRegistries(DataPackRegistryEvent.NewRegistry event) {
        // 2つ目の引数はクライアントへの同期用。種族選択画面で一覧を出すために同期しておく
        event.dataPackRegistry(RACE, Race.CODEC, Race.CODEC);
        event.dataPackRegistry(JOB, Job.CODEC, Job.CODEC);
        event.dataPackRegistry(DAMAGE_PROFILE, DamageProfile.CODEC);
        event.dataPackRegistry(SKILL_ACQUISITION, SkillAcquisition.CODEC);
        event.dataPackRegistry(AILMENT, io.github.seel110.ailment.Ailment.CODEC, io.github.seel110.ailment.Ailment.CODEC);
        event.dataPackRegistry(MOB_VARIANT, io.github.seel110.monster.MobVariant.CODEC);
        event.dataPackRegistry(FORGE_MATERIAL, io.github.seel110.smith.ForgeMaterial.CODEC, io.github.seel110.smith.ForgeMaterial.CODEC);
        event.dataPackRegistry(ARTIFICE_DEVICE, io.github.seel110.artifice.DeviceRecipe.CODEC, io.github.seel110.artifice.DeviceRecipe.CODEC);
        event.dataPackRegistry(TRANSMUTATION, io.github.seel110.alchemy.Transmutation.CODEC);
    }
}
