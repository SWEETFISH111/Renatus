package io.github.seel110.crown;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.seel110.Renatus;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 図鑑の一文（フレーバー。2026-12-28 ちびちゃん：フレーバーにワクワクするものを）。
 * {@code data/renatus/renatus/codex_flavor.json}：キーは race:&lt;id&gt; / job:&lt;id&gt; / gift:&lt;技能id&gt; / crown:&lt;冠id&gt;。
 * 翻訳 codex.renatus.&lt;キーの : を . に&gt; があれば、そちらが先。どちらもなければ空（図鑑は説明で代える）
 */
public final class CodexFlavor {

    private static Map<String, String> map;

    private CodexFlavor() {
    }

    private static Map<String, String> load() {
        if (map != null) {
            return map;
        }
        map = new HashMap<>();
        try (InputStream in = CodexFlavor.class.getResourceAsStream("/data/renatus/renatus/codex_flavor.json")) {
            if (in != null) {
                JsonObject o = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                o.entrySet().forEach(e -> {
                    if (!e.getKey().startsWith("_") && e.getValue().isJsonPrimitive()) {
                        map.put(e.getKey(), e.getValue().getAsString());
                    }
                });
            }
        } catch (Exception e) {
            Renatus.LOGGER.error("図鑑の一文（codex_flavor.json）を読めなかった", e);
        }
        return map;
    }

    public static Optional<String> get(String key) {
        return Optional.ofNullable(load().get(key));
    }
}
