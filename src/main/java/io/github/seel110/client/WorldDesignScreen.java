package io.github.seel110.client;

import io.github.seel110.magic.MagicElement;
import io.github.seel110.space.WorldDesign;
import io.github.seel110.stats.StatLimits;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;

/**
 * 小世界の設え（space/WorldDesign）。世界を授ける冠・異能を持つ人が、自分の世界を形づくる画面。
 * 染め・法・終幕・舞台・広さ・漂う粒・仲間を連れるかを選び、「決める」で一つずつサーバーへ送る（サーバーが確かめて保存する）。
 */
public class WorldDesignScreen extends Screen {

    private final CompoundTag data;
    private final List<Integer> dyeable = new ArrayList<>();
    private int dye;
    private int laws;
    private int ending;
    private int theme;
    private int size;
    private int particle;
    private boolean allies;
    private boolean allyBuild;

    public static void open(CompoundTag data) {
        Minecraft.getInstance().setScreen(new WorldDesignScreen(data));
    }

    WorldDesignScreen(CompoundTag data) {
        super(Component.literal("小世界の設え"));
        this.data = data;
        for (int i : data.getIntArray("dyeable")) {
            dyeable.add(i);
        }
        dye = data.getInt("dye");
        laws = data.getInt("laws");
        ending = data.getInt("ending");
        theme = data.getInt("theme");
        size = data.getInt("size");
        particle = data.getInt("particle");
        allies = data.getBoolean("allies");
        allyBuild = data.getBoolean("ally_build");
    }

    private int lawCap() {
        return data.getInt("law_cap");
    }

    private int sizeCap() {
        return data.getInt("size_cap");
    }

    private String dyeName() {
        return dye < 0 || dye >= MagicElement.values().length ? "染めない" : MagicElement.values()[dye].label;
    }

    @Override
    protected void init() {
        clearWidgets();
        int x = width / 2 - 100;
        int y = 46;
        int w = 200;
        if (data.getBoolean("can_dye")) {
            addRenderableWidget(Button.builder(Component.literal("染め：" + dyeName()), b -> {
                List<Integer> cycle = new ArrayList<>(dyeable);
                cycle.add(-1);
                int i = cycle.indexOf(dye);
                dye = cycle.get((i + 1) % cycle.size());
                init();
            }).bounds(x, y, w, 20).build());
            y += 24;
        }
        for (int i = 0; i < 4; i++) {
            final int bit = 1 << i;
            boolean on = (laws & bit) != 0;
            addRenderableWidget(Button.builder(Component.literal((on ? "■ " : "□ ") + WorldDesign.LAW_NAMES[i]), b -> {
                if ((laws & bit) != 0) {
                    laws &= ~bit;
                } else if (Integer.bitCount(laws) < lawCap()) {
                    laws |= bit;
                }
                init();
            }).bounds(x + (i % 2) * 102, y + (i / 2) * 22, 98, 20).build());
        }
        y += 48;
        addRenderableWidget(Button.builder(Component.literal("既定の終幕：" + WorldDesign.ENDING_NAMES[ending]), b -> {
            ending = 1 - ending;
            init();
        }).bounds(x, y, w, 20).build());
        y += 24;
        addRenderableWidget(Button.builder(Component.literal("空気：" + WorldDesign.THEMES.get(Math.floorMod(theme, WorldDesign.THEMES.size())).name()), b -> {
            theme = (theme + 1) % WorldDesign.THEMES.size();
            init();
        }).bounds(x, y, w, 20).build());
        y += 24;
        addRenderableWidget(Button.builder(Component.literal("漂う粒：" + WorldDesign.AMBIENTS.get(Math.floorMod(particle, WorldDesign.AMBIENTS.size())).name()), b -> {
            particle = (particle + 1) % WorldDesign.AMBIENTS.size();
            init();
        }).bounds(x, y, w, 20).build());
        y += 24;
        addRenderableWidget(Button.builder(Component.literal("仲間も連れて行く：" + (allies ? "はい" : "いいえ")), b -> {
            allies = !allies;
            init();
        }).bounds(x, y, w, 20).build());
        y += 24;
        addRenderableWidget(Button.builder(Component.literal("仲間も手を入れられる：" + (allyBuild ? "はい" : "いいえ")), b -> {
            allyBuild = !allyBuild;
            init();
        }).bounds(x, y, w, 20).build());
        y += 30;
        addRenderableWidget(Button.builder(Component.literal("決める"), b -> {
            send(WorldDesign.DYE, dye);
            send(WorldDesign.LAWS, laws);
            send(WorldDesign.ENDING, ending);
            send(WorldDesign.THEME, theme);
            send(WorldDesign.PARTICLE, particle);
            send(WorldDesign.ALLIES, allies ? 1 : 0);
            send(WorldDesign.ALLY_BUILD, allyBuild ? 1 : 0);
            onClose();
        }).bounds(x, y, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("やめる"), b -> onClose()).bounds(x + 102, y, 98, 20).build());
    }

    private static void send(String key, double v) {
        PacketDistributor.sendToServer(new StatLimits.SetLimit(key, v));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, Component.literal("小世界の設え ― " + data.getString("name")), width / 2, 14, 0xE8D8FF);
        List<String> laws = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            if ((this.laws & (1 << i)) != 0) {
                laws.add(WorldDesign.LAW_NAMES[i]);
            }
        }
        String preview = "広さ" + (sizeCap() * 2) + "四方の世界。" + WorldDesign.THEMES.get(Math.floorMod(theme, WorldDesign.THEMES.size())).name()
                + (data.getBoolean("can_dye") ? "、開けば「" + dyeName() + "」に染まり" : "")
                + "、法は" + (laws.isEmpty() ? "なし" : String.join("・", laws)) + "（" + Integer.bitCount(this.laws) + "/" + lawCap() + "）";
        g.drawCenteredString(font, Component.literal(preview), width / 2, 28, 0xBBBBBB);
        g.drawCenteredString(font, Component.literal("終わりは「" + WorldDesign.ENDING_NAMES[ending] + "」。しゃがんで閉じると、もう一方になる"),
                width / 2, height - 14, 0x888888);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
