package io.github.seel110.client;

import io.github.seel110.Renatus;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;
import java.util.Properties;

/**
 * 画面の表示の出し方（クライアントだけの設定。config/renatus-hud.properties に保存）。
 *
 * ちびちゃんの決定：情報の表示は、見たいときだけ見えて、見たくないときは見えないように。
 * - 常に表示：いつも出す
 * - キーを押しているとき：「情報を見る」キー（初期設定：左Alt）を押しているあいだだけ出す。
 *   技能を使った直後など、ひと目見たい場面では少しのあいだ（peek）だけ出すこともある
 * - 表示しない：出さない
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class HudSettings {

    public enum Mode {
        ALWAYS("常に表示"), KEY("キーを押しているとき"), HIDDEN("表示しない");

        public final String label;

        Mode(String label) {
            this.label = label;
        }

        public Mode next() {
            return values()[(ordinal() + 1) % values().length];
        }
    }

    /** 表示の種類。初期設定は「使っている最中に要るもの＝常に表示」「調べるための情報＝キーを押しているとき」 */
    public enum Element {
        HEALTH("体力の数字（ハートの左）", Mode.ALWAYS),
        MANA("魔素のゲージ", Mode.ALWAYS),
        SKILL_BAR("技能バー", Mode.ALWAYS),
        CAST("詠唱バー・魔法保存", Mode.ALWAYS),
        AILMENT("不調", Mode.ALWAYS),
        CORE("職業の芯（拍・流れ・根・熱気など）", Mode.ALWAYS),
        BREAK("崩しのゲージ（相手の頭の上）", Mode.ALWAYS),
        FIELD("場の力（精霊術師）", Mode.KEY),
        HUNTER_SENSE("狩人の勘（ダメージの見込み）", Mode.KEY),
        RESIDUE("澱の量（見ている地面）", Mode.KEY),
        PARTY("仲間の様子（パーティ）", Mode.ALWAYS);

        public final String label;
        public final Mode defaultMode;

        Element(String label, Mode defaultMode) {
            this.label = label;
            this.defaultMode = defaultMode;
        }
    }

    private static final Map<Element, Mode> MODES = new EnumMap<>(Element.class);
    /** 仲間の様子を右に出すか（false なら左） */
    private static boolean partyRight = true;
    private static final Map<Element, Long> PEEK = new EnumMap<>(Element.class);
    private static long clientTicks;
    private static boolean loaded;

    private HudSettings() {
    }

    private static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve("renatus-hud.properties");
    }

    private static void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        for (Element e : Element.values()) {
            MODES.put(e, e.defaultMode);
        }
        Path file = file();
        if (!Files.exists(file)) {
            return;
        }
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            props.load(reader);
        } catch (IOException e) {
            Renatus.LOGGER.warn("Renatus: 表示の設定を読めなかった", e);
            return;
        }
        partyRight = !"left".equals(props.getProperty("party_side"));
        for (Element e : Element.values()) {
            String value = props.getProperty(e.name().toLowerCase());
            if (value == null) {
                continue;
            }
            try {
                MODES.put(e, Mode.valueOf(value.toUpperCase()));
            } catch (IllegalArgumentException ignored) {
                // 知らない値は初期設定のまま
            }
        }
    }

    private static void save() {
        Properties props = new Properties();
        for (Element e : Element.values()) {
            props.setProperty(e.name().toLowerCase(), mode(e).name().toLowerCase());
        }
        props.setProperty("party_side", partyRight ? "right" : "left");
        try {
            Files.createDirectories(file().getParent());
            try (Writer writer = Files.newBufferedWriter(file())) {
                props.store(writer, "Renatus HUD display: always / key / hidden");
            }
        } catch (IOException e) {
            Renatus.LOGGER.warn("Renatus: 表示の設定を保存できなかった", e);
        }
    }

    public static Mode mode(Element element) {
        ensureLoaded();
        return MODES.getOrDefault(element, element.defaultMode);
    }

    public static boolean partyRight() {
        ensureLoaded();
        return partyRight;
    }

    public static void setPartyRight(boolean right) {
        ensureLoaded();
        partyRight = right;
        save();
    }

    public static void setMode(Element element, Mode mode) {
        ensureLoaded();
        MODES.put(element, mode);
        save();
    }

    /** 「情報を見る」キーを押しているか（画面を開いているときは押していないものとする） */
    public static boolean infoKeyDown() {
        return Minecraft.getInstance().screen == null && RenatusKeys.INFO.isDown();
    }

    /** この表示を今出すか */
    public static boolean shows(Element element) {
        return switch (mode(element)) {
            case ALWAYS -> true;
            case HIDDEN -> false;
            case KEY -> infoKeyDown() || PEEK.getOrDefault(element, 0L) > clientTicks;
        };
    }

    /** 「キーを押しているとき」の表示を、少しのあいだだけ見せる（技能を使った直後など） */
    public static void peek(Element element, int ticks) {
        PEEK.merge(element, clientTicks + ticks, Math::max);
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        clientTicks++;
    }
}
