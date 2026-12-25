package io.github.seel110.client;

import io.github.seel110.medicine.Knowledge;
import io.github.seel110.medicine.Knowledges;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/** 薬の説明で、性質の名前を出してよいか（手帳で、どれかの薬草がその性質を持つと分かっているか） */
public final class MedicineTooltips {

    private MedicineTooltips() {
    }

    public static boolean knows(List<ResourceLocation> herbs, String token) {
        var player = Minecraft.getInstance().player;
        if (player == null) {
            return false;
        }
        Knowledge knowledge = Knowledges.get(player);
        for (ResourceLocation herb : herbs) {
            if (knowledge.knowsHerbKey(herb, token)) {
                return true;
            }
        }
        return false;
    }
}
