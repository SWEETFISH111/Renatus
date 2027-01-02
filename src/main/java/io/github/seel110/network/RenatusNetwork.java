package io.github.seel110.network;

import io.github.seel110.Renatus;
import io.github.seel110.client.ClientPayloadHandler;
import io.github.seel110.profile.ProfileSyncPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**
 * Renatusのパケットの登録。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class RenatusNetwork {

    private RenatusNetwork() {
    }

    @SubscribeEvent
    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToClient(ProfileSyncPayload.TYPE, ProfileSyncPayload.STREAM_CODEC,
                ProfileSyncPayload::handleOnClient);
        registrar.playToClient(io.github.seel110.gift.SoulMarks.Inscriptions.TYPE, io.github.seel110.gift.SoulMarks.Inscriptions.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> io.github.seel110.gift.SoulMarks.Inscriptions.handle(payload)));
        registrar.playToClient(io.github.seel110.crown.WorldCrowns.Sync.TYPE, io.github.seel110.crown.WorldCrowns.Sync.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> io.github.seel110.crown.WorldCrowns.Sync.handle(payload)));
        registrar.playToServer(io.github.seel110.crown.WorldCrowns.Request.TYPE, io.github.seel110.crown.WorldCrowns.Request.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        io.github.seel110.crown.WorldCrowns.sync(sp);
                    }
                }));
        registrar.playToClient(io.github.seel110.gift.Titles.Shown.TYPE, io.github.seel110.gift.Titles.Shown.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientPayloadHandler.titleShown(payload)));
        registrar.playToClient(HunterPayloads.Preview.TYPE, HunterPayloads.Preview.STREAM_CODEC,
                (payload, context) -> ClientPayloadHandler.preview(payload));
        registrar.playToClient(HunterPayloads.Highlight.TYPE, HunterPayloads.Highlight.STREAM_CODEC,
                (payload, context) -> ClientPayloadHandler.highlight(payload));
        registrar.playToClient(io.github.seel110.alchemy.Alchemy.Open.TYPE, io.github.seel110.alchemy.Alchemy.Open.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> io.github.seel110.client.AlchemyScreen.open(payload)));
        registrar.playToClient(io.github.seel110.artifice.EngravingControls.Open.TYPE, io.github.seel110.artifice.EngravingControls.Open.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> io.github.seel110.client.EngraveScreen.open(payload)));
        registrar.playToClient(io.github.seel110.item.StaffMemory.Open.TYPE, io.github.seel110.item.StaffMemory.Open.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> io.github.seel110.client.StaffInscribeScreen.open(payload)));
        registrar.playToClient(HunterPayloads.QuietHurt.TYPE, HunterPayloads.QuietHurt.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> io.github.seel110.client.QuietHurtClient.arm(payload.ticks())));
        registrar.playToClient(HunterPayloads.Dash.TYPE, HunterPayloads.Dash.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientPayloadHandler.dash(payload)));
        registrar.playToClient(HunterPayloads.OpenSelfHarm.TYPE, HunterPayloads.OpenSelfHarm.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientPayloadHandler.openSelfHarm(payload)));
        registrar.playToClient(HunterPayloads.UniqueGlow.TYPE, HunterPayloads.UniqueGlow.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientPayloadHandler.uniqueGlow(payload)));
        registrar.playToClient(PossessionPayloads.Morph.TYPE, PossessionPayloads.Morph.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientPayloadHandler.morph(payload)));
        registrar.playToClient(PossessionPayloads.DragonParts.TYPE, PossessionPayloads.DragonParts.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientPayloadHandler.dragonParts(payload)));
        registrar.playToClient(PossessionPayloads.Body.TYPE, PossessionPayloads.Body.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientPayloadHandler.body(payload)));
        registrar.playToClient(FamiliarPayloads.Control.TYPE, FamiliarPayloads.Control.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientPayloadHandler.familiarControl(payload)));
        registrar.playToServer(FamiliarPayloads.Input.TYPE, FamiliarPayloads.Input.STREAM_CODEC,
                io.github.seel110.race.FamiliarControl::handleInput);
        registrar.playToClient(PossessionPayloads.BodyStats.TYPE, PossessionPayloads.BodyStats.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientPayloadHandler.bodyStats(payload)));
        registrar.playToClient(WedgePayloads.Open.TYPE, WedgePayloads.Open.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientPayloadHandler.wedgeList(payload)));
        registrar.playToServer(WedgePayloads.Choose.TYPE, WedgePayloads.Choose.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        io.github.seel110.space.SpaceMageSkills.choose(player, payload);
                    }
                }));
        registrar.playToClient(SmithPayloads.Open.TYPE, SmithPayloads.Open.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientPayloadHandler.openForge(payload)));
        registrar.playToClient(SmithPayloads.Ores.TYPE, SmithPayloads.Ores.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientPayloadHandler.ores(payload)));
        registrar.playToServer(SmithPayloads.Action.TYPE, SmithPayloads.Action.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        io.github.seel110.smith.Forging.handle(player, payload);
                    }
                }));
        registrar.playToClient(CorePayloads.CoreState.TYPE, CorePayloads.CoreState.STREAM_CODEC,
                (payload, context) -> ClientPayloadHandler.coreState(payload));
        registrar.playToClient(CorePayloads.Gauge.TYPE, CorePayloads.Gauge.STREAM_CODEC,
                (payload, context) -> ClientPayloadHandler.gauge(payload));
        registrar.playToServer(CorePayloads.RingChoice.TYPE, CorePayloads.RingChoice.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        io.github.seel110.magic.Elements.onRingChoice(player, payload.passage(), payload.index());
                    }
                }));
        registrar.playToClient(ManaSyncPayload.TYPE, ManaSyncPayload.STREAM_CODEC,
                ManaSyncPayload::handleOnClient);
        // 画面を開く処理はクライアント専用のクラスに分けている（専用サーバーで画面のクラスを読み込まないため）
        registrar.playToClient(OpenSelectionPayload.TYPE, OpenSelectionPayload.STREAM_CODEC,
                (payload, context) -> ClientPayloadHandler.openSelection());
        registrar.playToClient(io.github.seel110.villager.ClinicPayloads.Open.TYPE, io.github.seel110.villager.ClinicPayloads.Open.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientPayloadHandler.openClinic(payload)));
        registrar.playToServer(io.github.seel110.villager.ClinicPayloads.Action.TYPE, io.github.seel110.villager.ClinicPayloads.Action.STREAM_CODEC,
                io.github.seel110.villager.ClinicPayloads.Action::handleOnServer);
        registrar.playToClient(io.github.seel110.death.DeathPayloads.DownedState.TYPE, io.github.seel110.death.DeathPayloads.DownedState.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientPayloadHandler.downed(payload)));
        registrar.playToClient(io.github.seel110.death.DeathPayloads.CloseSelection.TYPE, io.github.seel110.death.DeathPayloads.CloseSelection.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(ClientPayloadHandler::closeSelection));
        registrar.playToServer(io.github.seel110.death.DeathPayloads.GiveUp.TYPE, io.github.seel110.death.DeathPayloads.GiveUp.STREAM_CODEC,
                io.github.seel110.death.DeathPayloads.GiveUp::handleOnServer);
        registrar.playToServer(SelectionPayload.TYPE, SelectionPayload.STREAM_CODEC,
                SelectionPayload::handleOnServer);
        registrar.playToServer(LearnNodePayload.TYPE, LearnNodePayload.STREAM_CODEC,
                LearnNodePayload::handleOnServer);
        registrar.playToClient(SkillCooldownPayload.TYPE, SkillCooldownPayload.STREAM_CODEC,
                (payload, context) -> ClientPayloadHandler.skillCooldown(payload));
        registrar.playToClient(CastPayload.TYPE, CastPayload.STREAM_CODEC,
                (payload, context) -> ClientPayloadHandler.cast(payload));
        registrar.playToServer(SkillPayloads.UseSkill.TYPE, SkillPayloads.UseSkill.STREAM_CODEC,
                SkillPayloads.UseSkill::handleOnServer);
        registrar.playToServer(SkillPayloads.ReleaseSkill.TYPE, SkillPayloads.ReleaseSkill.STREAM_CODEC,
                SkillPayloads.ReleaseSkill::handleOnServer);
        registrar.playToServer(SkillPayloads.ClientAim.TYPE, SkillPayloads.ClientAim.STREAM_CODEC,
                SkillPayloads.ClientAim::handleOnServer);
        registrar.playToServer(SkillPayloads.StockKey.TYPE, SkillPayloads.StockKey.STREAM_CODEC,
                SkillPayloads.StockKey::handleOnServer);
        registrar.playToClient(StockPayload.TYPE, StockPayload.STREAM_CODEC,
                (payload, context) -> ClientPayloadHandler.stock(payload));
        registrar.playToServer(SkillPayloads.AssignSkill.TYPE, SkillPayloads.AssignSkill.STREAM_CODEC,
                SkillPayloads.AssignSkill::handleOnServer);
        registrar.playToServer(ChangeJobPayload.TYPE, ChangeJobPayload.STREAM_CODEC,
                ChangeJobPayload::handleOnServer);
        registrar.playToServer(GrowthPayloads.Allocate.TYPE, GrowthPayloads.Allocate.STREAM_CODEC,
                GrowthPayloads.Allocate::handleOnServer);
        registrar.playToServer(GrowthPayloads.Evolve.TYPE, GrowthPayloads.Evolve.STREAM_CODEC,
                GrowthPayloads.Evolve::handleOnServer);
        registrar.playToClient(io.github.seel110.medicine.Knowledges.SyncPayload.TYPE,
                io.github.seel110.medicine.Knowledges.SyncPayload.STREAM_CODEC,
                io.github.seel110.medicine.Knowledges.SyncPayload::handleOnClient);
    }

    /** 選択画面を開かせる */
    public static void closeSelection(ServerPlayer player) {
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, io.github.seel110.death.DeathPayloads.CloseSelection.INSTANCE);
    }

    public static void openSelection(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, OpenSelectionPayload.INSTANCE);
    }
}
