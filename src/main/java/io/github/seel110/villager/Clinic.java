package io.github.seel110.villager;

import io.github.seel110.ailment.Ailment;
import io.github.seel110.ailment.AilmentCategory;
import io.github.seel110.ailment.AilmentInstance;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.medicine.Element;
import io.github.seel110.medicine.HerbProfile;
import io.github.seel110.medicine.HerbTable;
import io.github.seel110.medicine.Knowledge;
import io.github.seel110.medicine.Knowledges;
import io.github.seel110.medicine.MedProperty;
import io.github.seel110.medicine.MedicineItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerData;
import net.minecraft.world.entity.npc.VillagerTrades;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 診療所（村人の医者）の中身。
 * 1. エメラルドで**診察**：病名が分かる（手帳にも書き込まれる）。ここでやめて自分で治してもいい
 * 2. 診察のあと、**治療の選択肢**が並ぶ。医者の腕（村人のレベル）で選べるものが変わる
 *    - 応急処置：エメラルドだけ。速いが、強い薬で抑え込むので副作用（薬物中毒）が出ることがある。ケガは道具を使って手当てする
 *    - 治療：このワールドでその病気に効く**薬草**とエメラルド。副作用なし。どの草が効くのかが手帳に残る
 *    - 器の修復（達人だけ）：魔漏症の後遺症（壊れた器）を治す
 * 3. 頼むほど医者の腕が上がる
 */
public final class Clinic {

    private Clinic() {
    }

    /** 診察を済ませたプレイヤー → 医者（5分有効） */
    private record Diagnosed(UUID villager, long until) {
    }

    private static final Map<UUID, Diagnosed> DIAGNOSED = new HashMap<>();

    public static int diagnoseCost(int level) {
        return 1;
    }

    // ===== 画面を開く =====

    public static void open(ServerPlayer player, Villager doctor) {
        PacketDistributor.sendToPlayer(player, build(player, doctor));
    }

    private static boolean isDiagnosed(ServerPlayer player, Villager doctor) {
        Diagnosed d = DIAGNOSED.get(player.getUUID());
        return d != null && d.villager().equals(doctor.getUUID()) && player.serverLevel().getGameTime() < d.until();
    }

    private static ClinicPayloads.Open build(ServerPlayer player, Villager doctor) {
        int level = doctor.getVillagerData().getLevel();
        boolean diagnosed = isDiagnosed(player, doctor);
        List<ClinicPayloads.Entry> entries = new ArrayList<>();
        if (diagnosed) {
            for (var entry : Ailments.of(player).entrySet()) {
                Ailments.definition(player, entry.getKey()).ifPresent(def ->
                        entries.add(new ClinicPayloads.Entry(entry.getKey(), options(player, level, entry.getKey(), def, entry.getValue()))));
            }
            if (io.github.seel110.profile.Profiles.get(player).body().cracks() > 0) {
                entries.add(new ClinicPayloads.Entry(VESSEL_CRACK, crackOptions(player, level)));
            }
        }
        return new ClinicPayloads.Open(doctor.getId(), level, diagnosed, diagnoseCost(level),
                count(player.getInventory(), Items.EMERALD) >= diagnoseCost(level), entries);
    }

    // ===== 治療の選択肢 =====

    /** 器のひび（デスペナルティ）。不調の一覧には入らないが、診療所では治せる（達人だけ。1回でひび1つ） */
    public static final ResourceLocation VESSEL_CRACK = ResourceLocation.fromNamespaceAndPath("renatus", "vessel_crack");

    private static List<ClinicPayloads.Option> crackOptions(ServerPlayer player, int level) {
        return List.of(option(player, "restore", 20, List.of(new ItemStack(Items.DIAMOND), new ItemStack(Items.AMETHYST_SHARD, 2)), level >= 5));
    }

    private static List<ClinicPayloads.Option> options(ServerPlayer player, int level, ResourceLocation id, Ailment def, AilmentInstance instance) {
        List<ClinicPayloads.Option> list = new ArrayList<>();
        int difficulty = Ailments.difficulty(def, instance);
        if (def.category() == AilmentCategory.SOUL) {
            return list; // この医者の手には負えない
        }
        String treatment = def.treatment().orElse("");
        if (treatment.equals("unique")) {
            // 壊れた器：達人だけが直せる
            list.add(option(player, "restore", 16, List.of(new ItemStack(Items.DIAMOND), new ItemStack(Items.AMETHYST_SHARD, 4)), level >= 5));
            return list;
        }
        boolean medicine = def.category() == AilmentCategory.DISEASE || treatment.startsWith("medicine:");
        if (medicine) {
            // 応急処置：見習いでも、困難さが腕を1つ上回るところまで
            list.add(option(player, "first_aid", 1 + difficulty, List.of(), level + 1 >= difficulty));
            List<ItemStack> herbs = herbsFor(player.serverLevel(), def);
            if (herbs != null) {
                list.add(option(player, "treat", 2 + difficulty, herbs, level >= difficulty));
            }
        } else {
            // ケガ：道具で手当てする
            ItemStack tool = switch (treatment) {
                case "bandage" -> new ItemStack(MedicineItems.BANDAGE.get());
                case "splint" -> new ItemStack(MedicineItems.SPLINT.get());
                case "poultice" -> new ItemStack(MedicineItems.POULTICE.get());
                case "ointment" -> new ItemStack(Items.HONEY_BOTTLE);
                case "warmth" -> new ItemStack(Items.COAL);
                default -> ItemStack.EMPTY;
            };
            list.add(option(player, "first_aid", difficulty, tool.isEmpty() ? List.of() : List.of(tool), level + 1 >= difficulty));
        }
        return list;
    }

    private static ClinicPayloads.Option option(ServerPlayer player, String kind, int emeralds, List<ItemStack> materials, boolean skilled) {
        String problem = "";
        if (!skilled) {
            problem = "skill";
        } else if (!affordable(player, emeralds, materials)) {
            problem = "materials";
        }
        return new ClinicPayloads.Option(kind, emeralds, materials, problem);
    }

    /**
     * 治療に使う薬草：病気に要る性質ごとに、このワールドでその性質が一番強い薬草を1つずつ。
     * 毒の強い草は避ける。見つからない性質があれば null（その治療は出さない）
     */
    private static List<ItemStack> herbsFor(ServerLevel level, Ailment def) {
        List<List<String>> requires = def.requires();
        if (requires.isEmpty() && def.treatment().orElse("").startsWith("medicine:")) {
            requires = List.of(List.of("prop:" + def.treatment().get().substring(9)));
        }
        if (requires.isEmpty()) {
            return null;
        }
        List<ItemStack> herbs = new ArrayList<>();
        for (List<String> group : requires) {
            Item best = null;
            int bestStrength = 0;
            for (Holder<Item> holder : BuiltInRegistries.ITEM.getTagOrEmpty(HerbTable.HERBS)) {
                HerbProfile profile = HerbTable.profile(level, holder.value());
                if (profile.properties().getOrDefault(MedProperty.TOXIC, 0) >= 2) {
                    continue;
                }
                for (String token : group) {
                    int s = strength(profile, token);
                    if (s > bestStrength) {
                        bestStrength = s;
                        best = holder.value();
                    }
                }
            }
            if (best == null) {
                return null;
            }
            Item found = best;
            if (herbs.stream().noneMatch(stack -> stack.is(found))) {
                herbs.add(new ItemStack(found));
            }
        }
        return herbs;
    }

    private static int strength(HerbProfile profile, String token) {
        if (token.startsWith("prop:")) {
            return MedProperty.byName(token.substring(5)).map(p -> profile.properties().getOrDefault(p, 0)).orElse(0);
        }
        if (token.startsWith("axis:") && token.length() > 6) {
            boolean up = token.endsWith("+");
            return Element.byName(token.substring(5, token.length() - 1)).map(e -> {
                int v = profile.axes().getOrDefault(e, 0);
                return up ? Math.max(0, v) : Math.max(0, -v);
            }).orElse(0);
        }
        return 0;
    }

    // ===== 支払い =====

    private static int count(Inventory inventory, Item item) {
        int n = 0;
        for (ItemStack stack : inventory.items) {
            if (stack.is(item)) {
                n += stack.getCount();
            }
        }
        for (ItemStack stack : inventory.offhand) {
            if (stack.is(item)) {
                n += stack.getCount();
            }
        }
        return n;
    }

    private static boolean affordable(ServerPlayer player, int emeralds, List<ItemStack> materials) {
        Map<Item, Integer> need = new HashMap<>();
        need.merge(Items.EMERALD, emeralds, Integer::sum);
        materials.forEach(stack -> need.merge(stack.getItem(), stack.getCount(), Integer::sum));
        return player.isCreative() || need.entrySet().stream().allMatch(e -> count(player.getInventory(), e.getKey()) >= e.getValue());
    }

    private static void pay(ServerPlayer player, int emeralds, List<ItemStack> materials) {
        if (player.isCreative()) {
            return;
        }
        take(player.getInventory(), Items.EMERALD, emeralds);
        materials.forEach(stack -> take(player.getInventory(), stack.getItem(), stack.getCount()));
    }

    private static void take(Inventory inventory, Item item, int amount) {
        for (List<ItemStack> list : List.of(inventory.items, inventory.offhand)) {
            for (ItemStack stack : list) {
                if (amount <= 0) {
                    return;
                }
                if (stack.is(item)) {
                    int n = Math.min(amount, stack.getCount());
                    stack.shrink(n);
                    amount -= n;
                }
            }
        }
    }

    // ===== 頼まれたことをする =====

    public static void handle(ServerPlayer player, ClinicPayloads.Action action) {
        Entity entity = player.serverLevel().getEntity(action.villager());
        if (!(entity instanceof Villager doctor) || !RenatusVillagers.isDoctor(doctor) || doctor.distanceTo(player) > 8
                || !doctor.isAlive()) {
            return;
        }
        if (action.ailment().isEmpty()) {
            diagnose(player, doctor);
        } else {
            treat(player, doctor, ResourceLocation.tryParse(action.ailment()), action.option());
        }
        open(player, doctor);
    }

    private static void diagnose(ServerPlayer player, Villager doctor) {
        int cost = diagnoseCost(doctor.getVillagerData().getLevel());
        if (!affordable(player, cost, List.of())) {
            return;
        }
        pay(player, cost, List.of());
        DIAGNOSED.put(player.getUUID(), new Diagnosed(doctor.getUUID(), player.serverLevel().getGameTime() + 6000));
        var ailments = Ailments.of(player);
        player.sendSystemMessage(Component.literal("── ").append(doctor.getDisplayName()).append(" の診察 ──").withStyle(ChatFormatting.GOLD));
        if (ailments.isEmpty()) {
            player.sendSystemMessage(Component.literal("  「どこも悪くないようだね」").withStyle(ChatFormatting.GRAY));
        }
        for (ResourceLocation id : ailments.keySet()) {
            Ailments.definition(player, id).ifPresent(def -> {
                Knowledges.update(player, k -> k.withSymptoms(id, def.symptoms(), true).withNamed(id));
                player.sendSystemMessage(Component.literal("  ・").append(Ailments.name(id).copy().withColor(def.category().color))
                        .append(Component.literal("（").append(Ailments.symptoms(def)).append("）").withStyle(ChatFormatting.GRAY)));
            });
        }
        // 達人の医者（レベル5）は、呪病を見抜く
        if (doctor.getVillagerData().getLevel() >= 5) {
            io.github.seel110.curse.CursePlague.reveal(player).ifPresent(line -> {
                player.sendSystemMessage(line);
                player.sendSystemMessage(Component.literal("  「これは病ではない。呪いだ。神官に診てもらいなさい」").withStyle(ChatFormatting.GRAY));
            });
        }
        reward(doctor, 2);
        player.serverLevel().playSound(null, doctor.blockPosition(), SoundEvents.VILLAGER_WORK_CLERIC, SoundSource.NEUTRAL, 1f, 1f);
    }

    private static void treat(ServerPlayer player, Villager doctor, ResourceLocation id, int index) {
        if (id == null || !isDiagnosed(player, doctor)) {
            return;
        }
        if (id.equals(VESSEL_CRACK)) {
            int cracks = io.github.seel110.profile.Profiles.get(player).body().cracks();
            List<ClinicPayloads.Option> options = crackOptions(player, doctor.getVillagerData().getLevel());
            if (cracks <= 0 || index != 0 || !options.get(0).problem().isEmpty()) {
                return;
            }
            pay(player, options.get(0).emeralds(), options.get(0).materials());
            io.github.seel110.profile.Profiles.update(player, p -> p.withBody(p.body().withCracks(cracks - 1)));
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8f, 1.2f);
            player.sendSystemMessage(Component.literal("《器のひびをひとつ繕ってもらった》").withStyle(ChatFormatting.GOLD));
            reward(doctor, 25);
            return;
        }
        AilmentInstance instance = Ailments.of(player).get(id);
        Optional<Ailment> definition = Ailments.definition(player, id);
        if (instance == null || definition.isEmpty()) {
            return;
        }
        Ailment def = definition.get();
        List<ClinicPayloads.Option> options = options(player, doctor.getVillagerData().getLevel(), id, def, instance);
        if (index < 0 || index >= options.size() || !options.get(index).problem().isEmpty()) {
            return;
        }
        ClinicPayloads.Option option = options.get(index);
        pay(player, option.emeralds(), option.materials());
        Ailments.cure(player, id);
        if (option.kind().equals("restore")) {
            // 器の修復：漏れた分ごと消す
            Ailments.cure(player, id);
        }
        ServerLevel level = player.serverLevel();
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, player.getX(), player.getY() + 1, player.getZ(), 10, 0.4, 0.5, 0.4, 0.05);
        level.playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8f, 1.2f);
        player.sendSystemMessage(Component.literal("《").append(doctor.getDisplayName()).append("に").append(Ailments.name(id))
                .append("を治してもらった》").withColor(def.category().color));
        switch (option.kind()) {
            case "first_aid" -> {
                boolean medicine = def.category() == AilmentCategory.DISEASE || def.treatment().orElse("").startsWith("medicine:");
                if (medicine) {
                    Knowledges.update(player, k -> k.withWorked(id, new Knowledge.Treat(List.of(), "clinic_first_aid")));
                    // 強い薬で抑え込んだ副作用
                    if (player.getRandom().nextFloat() < 0.4f) {
                        Ailments.inflict(player, Ailments.DRUG_POISONING, 1);
                    }
                } else {
                    Knowledges.update(player, k -> k.withWorked(id, new Knowledge.Treat(List.of(), def.treatment().orElse("clinic_first_aid"))));
                }
            }
            case "treat" -> {
                List<ResourceLocation> herbs = option.materials().stream().map(s -> BuiltInRegistries.ITEM.getKey(s.getItem())).toList();
                Knowledges.update(player, k -> {
                    Knowledge next = k.withWorked(id, new Knowledge.Treat(herbs, "drink"));
                    // どの草がどの性質で効いたのかも書き残す
                    List<List<String>> requires = def.requires().isEmpty() && def.treatment().orElse("").startsWith("medicine:")
                            ? List.of(List.of("prop:" + def.treatment().get().substring(9))) : def.requires();
                    for (ResourceLocation herb : herbs) {
                        HerbProfile profile = HerbTable.profile(level, BuiltInRegistries.ITEM.get(herb));
                        for (List<String> group : requires) {
                            for (String token : group) {
                                if (strength(profile, token) > 0) {
                                    next = next.withHerbKey(herb, token);
                                }
                            }
                        }
                    }
                    return next;
                });
                player.sendSystemMessage(Component.literal("  「").append(joinNames(option.materials()))
                        .append("を煎じたものだよ。覚えておくといい」").withStyle(ChatFormatting.GRAY));
            }
            default -> {
            }
        }
        reward(doctor, 3 + option.emeralds());
    }

    private static Component joinNames(List<ItemStack> stacks) {
        var text = Component.empty();
        for (int i = 0; i < stacks.size(); i++) {
            text.append(i > 0 ? "と" : "").append(stacks.get(i).getHoverName());
        }
        return text;
    }

    // ===== 医者の腕が上がる =====

    /** 経験を与える。バニラのレベルの区切りを越えたら、レベルを上げて新しい取引を足す */
    private static void reward(Villager doctor, int xp) {
        doctor.setVillagerXp(doctor.getVillagerXp() + xp);
        VillagerData data = doctor.getVillagerData();
        int level = data.getLevel();
        if (!VillagerData.canLevelUp(level) || doctor.getVillagerXp() < VillagerData.getMaxXpPerLevel(level)) {
            return;
        }
        doctor.setVillagerData(data.setLevel(level + 1));
        var listings = VillagerTrades.TRADES.get(data.getProfession());
        if (listings != null && listings.get(level + 1) != null) {
            for (VillagerTrades.ItemListing listing : listings.get(level + 1)) {
                MerchantOffer offer = listing.getOffer(doctor, doctor.getRandom());
                if (offer != null) {
                    doctor.getOffers().add(offer);
                }
            }
        }
        doctor.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 200, 0));
        if (doctor.level() instanceof ServerLevel level2) {
            level2.sendParticles(ParticleTypes.HAPPY_VILLAGER, doctor.getX(), doctor.getY() + 1.5, doctor.getZ(), 15, 0.5, 0.5, 0.5, 0.1);
        }
    }
}
