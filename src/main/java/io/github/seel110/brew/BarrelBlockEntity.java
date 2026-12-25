package io.github.seel110.brew;

import io.github.seel110.cook.Tastes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** 酒樽の中身：仕込んだ元の材料・杯数・味付け・仕込んだ時刻 */
public class BarrelBlockEntity extends BlockEntity {

    /** ale／fruit／mead／spirits（蒸留酒）／steep（できた酒）。空なら "" */
    String base = "";
    int count;
    int[] taste = new int[5];
    int flavours;
    boolean fruitAdded;
    long start;

    public BarrelBlockEntity(BlockPos pos, BlockState state) {
        super(BrewItems.BARREL_BE.get(), pos, state);
    }

    boolean dwarf() {
        return getBlockState().getBlock() instanceof BarrelBlock b && b.dwarf;
    }

    double days() {
        if (level == null || base.isEmpty()) {
            return 0;
        }
        return (level.getGameTime() - start) / 24000.0 * (dwarf() ? 2.0 : 1.0);
    }

    /** できあがる酒の種類（作れなければ ""） */
    String kind() {
        return switch (base) {
            case "ale", "fruit", "mead" -> base;
            case "spirits" -> fruitAdded ? "liqueur" : dwarf() ? "fire" : "";
            case "steep" -> fruitAdded ? "liqueur" : "";
            default -> "";
        };
    }

    Tastes tastes() {
        return Tastes.of(taste);
    }

    void clear() {
        base = "";
        count = 0;
        taste = new int[5];
        flavours = 0;
        fruitAdded = false;
        start = 0;
        setChanged();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putString("base", base);
        tag.putInt("count", count);
        tag.putIntArray("taste", taste);
        tag.putInt("flavours", flavours);
        tag.putBoolean("fruit", fruitAdded);
        tag.putLong("start", start);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        base = tag.getString("base");
        count = tag.getInt("count");
        int[] t = tag.getIntArray("taste");
        taste = t.length == 5 ? t : new int[5];
        flavours = tag.getInt("flavours");
        fruitAdded = tag.getBoolean("fruit");
        start = tag.getLong("start");
    }
}
