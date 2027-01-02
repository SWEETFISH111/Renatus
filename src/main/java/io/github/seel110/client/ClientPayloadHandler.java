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

    /** 診療所の画面を開く。開いていれば中身だけ差し替える */
    public static void openClinic(io.github.seel110.villager.ClinicPayloads.Open payload) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen instanceof ClinicScreen screen) {
            screen.update(payload);
        } else {
            minecraft.setScreen(new ClinicScreen(payload));
        }
    }

    /** 瀕死の人の見た目（這う姿勢）と、自分なら瀕死の表示 */
    public static void downed(io.github.seel110.death.DeathPayloads.DownedState payload) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return;
        }
        var entity = minecraft.level.getEntity(payload.entity());
        if (entity instanceof net.minecraft.world.entity.player.Player player) {
            player.setForcedPose(payload.ticks() > 0 ? net.minecraft.world.entity.Pose.SWIMMING : null);
        }
        if (minecraft.player != null && payload.entity() == minecraft.player.getId()) {
            DownedHud.setTicks(payload.ticks());
        }
    }

    public static void closeSelection() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen instanceof SelectionScreen) {
            minecraft.setScreen(null);
        }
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

    public static void coreState(io.github.seel110.network.CorePayloads.CoreState payload) {
        CoreHud.set(payload);
    }

    public static void gauge(io.github.seel110.network.CorePayloads.Gauge payload) {
        CoreHud.gauge(payload);
    }

    public static void preview(io.github.seel110.network.HunterPayloads.Preview payload) {
        HunterHud.preview(payload);
    }

    public static void morph(io.github.seel110.network.PossessionPayloads.Morph payload) {
        PossessionClient.morph(payload);
    }

    public static void dragonParts(io.github.seel110.network.PossessionPayloads.DragonParts payload) {
        DragonPartsLayer.set(payload.player(), payload.stage(), payload.color());
    }

    public static void body(io.github.seel110.network.PossessionPayloads.Body payload) {
        PossessionClient.body(payload);
    }

    public static void familiarControl(io.github.seel110.network.FamiliarPayloads.Control payload) {
        FamiliarControlClient.control(payload.entity(), payload.maxDistance(), payload.manaPerSecond());
    }

    public static void bodyStats(io.github.seel110.network.PossessionPayloads.BodyStats payload) {
        PossessionClient.bodyStats(payload.stats());
    }

    public static void uniqueGlow(io.github.seel110.network.HunterPayloads.UniqueGlow payload) {
        UniqueGlowClient.set(payload.entity(), payload.stage());
    }

    public static void openSelfHarm(io.github.seel110.network.HunterPayloads.OpenSelfHarm payload) {
        net.minecraft.client.Minecraft.getInstance().setScreen(new SelfHarmScreen(payload.mult()));
    }

    public static void dash(io.github.seel110.network.HunterPayloads.Dash payload) {
        MountDashClient.start(payload);
    }

    public static void highlight(io.github.seel110.network.HunterPayloads.Highlight payload) {
        HunterHud.highlight(payload);
    }

    public static void wedgeList(io.github.seel110.network.WedgePayloads.Open payload) {
        if (payload.mode() == io.github.seel110.network.WedgePayloads.DRIVE) {
            net.minecraft.client.Minecraft.getInstance().setScreen(new FarDriveScreen());
            return;
        }
        net.minecraft.client.Minecraft.getInstance().setScreen(new WedgeListScreen(payload));
    }

    public static void openForge(io.github.seel110.network.SmithPayloads.Open payload) {
        net.minecraft.client.Minecraft.getInstance().setScreen(new ForgeScreen(payload));
    }

    public static void ores(io.github.seel110.network.SmithPayloads.Ores payload) {
        OreHighlightRenderer.show(payload);
    }

    /** 称号：ほかの人が掲げた称号を受け取ったら、その人の名前を作り直す */
    public static void titleShown(io.github.seel110.gift.Titles.Shown payload) {
        if (payload.label().isEmpty()) {
            io.github.seel110.gift.Titles.CLIENT.remove(payload.player());
        } else {
            io.github.seel110.gift.Titles.CLIENT.put(payload.player(), payload.label());
        }
        var level = net.minecraft.client.Minecraft.getInstance().level;
        if (level != null) {
            var p = level.getPlayerByUUID(payload.player());
            if (p != null) {
                p.refreshDisplayName();
            }
        }
    }
}
