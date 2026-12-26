package io.github.seel110.artifice;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.items.IItemHandler;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Curios（アクセサリーの枠を増やすMod）との連携。Curiosはなくても動く（入っていれば、その枠の魔道具も数える）。
 *
 * ビルドの環境から Curios の API を取ってこられなかったので、コンパイル時には頼らず、入っているときだけ
 * リフレクションで CuriosApi.getCuriosInventory(entity) → getEquippedCurios() を読む（Curios 9.x・1.21.1 の API）。
 * API をコンパイルに入れられるようになったら、ここだけを
 * {@code CuriosApi.getCuriosInventory(entity).map(h -> h.getEquippedCurios())} に置き換えればよい。
 *
 * 枠：data/renatus/curios/entities/renatus_player.json（首飾り・お守り・頭・ベルト）、
 * 品の割り当て：data/curios/tags/item/{necklace,charm,head,belt}.json
 */
public final class CuriosCompat {

    private static Boolean loaded;
    private static Method getInventory;
    private static Method getEquipped;
    private static boolean broken;

    private CuriosCompat() {
    }

    public static boolean loaded() {
        if (loaded == null) {
            loaded = ModList.get() != null && ModList.get().isLoaded("curios");
        }
        return loaded;
    }

    /** Curios の枠に着けている品（Curios がなければ空） */
    public static List<ItemStack> equipped(LivingEntity entity) {
        if (!loaded() || broken) {
            return List.of();
        }
        try {
            if (getInventory == null) {
                Class<?> api = Class.forName("top.theillusivec4.curios.api.CuriosApi");
                getInventory = api.getMethod("getCuriosInventory", LivingEntity.class);
            }
            Object opt = getInventory.invoke(null, entity);
            if (!(opt instanceof Optional<?> o) || o.isEmpty()) {
                return List.of();
            }
            Object handler = o.get();
            if (getEquipped == null) {
                getEquipped = handler.getClass().getMethod("getEquippedCurios");
            }
            Object items = getEquipped.invoke(handler);
            if (!(items instanceof IItemHandler h)) {
                return List.of();
            }
            List<ItemStack> list = new ArrayList<>();
            for (int i = 0; i < h.getSlots(); i++) {
                ItemStack s = h.getStackInSlot(i);
                if (!s.isEmpty()) {
                    list.add(s);
                }
            }
            return list;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            broken = true;
            io.github.seel110.Renatus.LOGGER.warn("Curios integration disabled: {}", e.toString());
            return List.of();
        }
    }
}
