package io.github.seel110.item;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import io.github.seel110.Renatus;
import io.github.seel110.profile.Profiles;
import io.github.seel110.skill.ChargeSkill;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.SkillActions;
import io.github.seel110.skill.Skills;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 杖の作り直し（2026-12-31 ちびちゃん。design/renatus-staff-v2.md）
 * - グレード1〜5：魔道具師がオフハンドに魔石を持って作ると、その魔石で決まる（屑1・小2・並3・大4・核5）。鍛冶師の杖は質から読み替え
 * - 蓄え：杖そのものが大きな予備の魔素（90・180・360・600・960）
 * - 記憶：魔法を記し、右クリックで詠唱なしに放つ（威力×0.8・過剰充填なし・杖の側に別の再使用時間）。しゃがみ＋ホイールで切り替え
 * - 記した魔法は杖に宿る：拾った人も放てる（威力は放つ人の強さ。覚えていない魔法は魔素×1.5）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class StaffMemory {

    public static final int[] CAPACITY = {90, 180, 360, 600, 960};
    public static final int[] SLOTS = {1, 2, 2, 3, 4};
    /** 魔力の伸び（%）。グレード1〜5 */
    public static final double[] MAGIC_PCT = {4, 10, 20, 35, 60};
    public static final double POWER = 0.8;
    public static final double UNKNOWN_COST = 1.5;
    private static final String TAG = "renatus_staff";

    public static final ResourceLocation INSCRIBE_ID = Skills.id("staff_inscribe");

    /** 杖に記す：魔法の技能を一つでも覚えたら自動で持つ */
    public static final Skill INSCRIBE = Skills.registerSkill(new Skill(INSCRIBE_ID, 0, 0, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            showMenu(player);
            return false;
        }
    });

    private static final Map<UUID, Map<String, Long>> COOLDOWNS = new HashMap<>();
    private static final Map<UUID, Long> LAST_POUR = new HashMap<>();

    private StaffMemory() {
    }

    /** 杖に記す画面を開く（枠の中身と、記せる魔法。どちらも「id|名前」） */
    public record Open(List<String> slots, List<String> spells, int grade) implements net.minecraft.network.protocol.common.custom.CustomPacketPayload {
        public static final Type<Open> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "staff_inscribe_open"));
        public static final net.minecraft.network.codec.StreamCodec<io.netty.buffer.ByteBuf, Open> STREAM_CODEC = net.minecraft.network.codec.StreamCodec.composite(
                net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8.apply(net.minecraft.network.codec.ByteBufCodecs.list()), Open::slots,
                net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8.apply(net.minecraft.network.codec.ByteBufCodecs.list()), Open::spells,
                net.minecraft.network.codec.ByteBufCodecs.VAR_INT, Open::grade, Open::new);

        @Override
        public Type<? extends net.minecraft.network.protocol.common.custom.CustomPacketPayload> type() {
            return TYPE;
        }
    }

    // ===== データ =====

    static CompoundTag data(ItemStack stack) {
        CustomData cd = stack.get(DataComponents.CUSTOM_DATA);
        return cd == null ? new CompoundTag() : cd.copyTag().getCompound(TAG);
    }

    static void write(ItemStack stack, CompoundTag tag) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, root -> root.put(TAG, tag));
    }

    /** グレード1〜5 */
    public static int grade(ItemStack stack) {
        int g = data(stack).getInt("grade");
        if (g > 0) {
            return Math.min(5, g);
        }
        return io.github.seel110.smith.Forging.data(stack).map(d -> Math.max(1, Math.min(5, d.quality()))).orElse(1);
    }

    public static int capacity(ItemStack stack) {
        return CAPACITY[grade(stack) - 1];
    }

    public static int slots(ItemStack stack) {
        return SLOTS[grade(stack) - 1];
    }

    public static double store(ItemStack stack) {
        return Math.min(capacity(stack), data(stack).getDouble("store"));
    }

    static void setStore(ItemStack stack, double v) {
        CompoundTag t = data(stack);
        t.putDouble("store", Math.max(0, Math.min(capacity(stack), v)));
        write(stack, t);
    }

    public static List<String> memories(ItemStack stack) {
        List<String> out = new ArrayList<>();
        ListTag list = data(stack).getList("mem", Tag.TAG_STRING);
        for (int i = 0; i < slots(stack); i++) {
            out.add(i < list.size() ? list.getString(i) : "");
        }
        return out;
    }

    static void setMemory(ItemStack stack, int slot, String id) {
        List<String> mem = memories(stack);
        mem.set(slot, id);
        CompoundTag t = data(stack);
        ListTag list = new ListTag();
        mem.forEach(s -> list.add(StringTag.valueOf(s)));
        t.put("mem", list);
        write(stack, t);
    }

    public static int selected(ItemStack stack) {
        return Math.floorMod(data(stack).getInt("sel"), Math.max(1, slots(stack)));
    }

    static Optional<Skill> selectedSkill(ItemStack stack) {
        String id = memories(stack).get(selected(stack));
        return id.isEmpty() ? Optional.empty() : Optional.ofNullable(ResourceLocation.tryParse(id)).flatMap(Skills::get);
    }

    static String name(Skill skill) {
        return Component.translatable("skill." + skill.id().getNamespace() + "." + skill.id().getPath()).getString();
    }

    // ===== 戦闘中か（与えた・受けたダメージから4秒） =====

    public static boolean inCombat(LivingEntity e) {
        return e.tickCount - e.getLastHurtByMobTimestamp() < 80 || e.tickCount - e.getLastHurtMobTimestamp() < 80;
    }

    // ===== 放つ =====

    /** 記憶を放つ。放てたら true */
    static boolean cast(ServerPlayer player, ItemStack staff) {
        Optional<Skill> sk = selectedSkill(staff);
        if (sk.isEmpty()) {
            return false;
        }
        Skill skill = sk.get();
        long now = player.serverLevel().getGameTime();
        Map<String, Long> cds = COOLDOWNS.computeIfAbsent(player.getUUID(), k -> new HashMap<>());
        long ready = cds.getOrDefault(skill.id().toString(), 0L);
        if (ready > now) {
            player.displayClientMessage(Component.literal("杖の" + name(skill) + "：あと" + String.format("%.1f", (ready - now) / 20.0) + "秒"), true);
            return true;
        }
        boolean known = Profiles.get(player).skills().contains(skill.id());
        double cost = skill.cost(player) * (known ? 1.0 : UNKNOWN_COST);
        double fromStore = Math.min(store(staff), cost);
        if (fromStore + Mana.current(player) < cost) {
            player.displayClientMessage(Component.literal("魔素が足りない（杖の蓄えと合わせて" + (int) Math.ceil(cost) + "）"), true);
            return true;
        }
        if (skill instanceof io.github.seel110.skill.ChannelSkill channel) {
            // 押し続ける技：右クリックを押しているあいだ続く。毎秒の魔素は持ち主から。離すと杖の側の再使用へ
            if (fromStore > 0) {
                setStore(staff, store(staff) - fromStore);
            }
            io.github.seel110.skill.Channels.startFromStaff(player, channel);
            return true;
        }
        boolean ok = SkillActions.fireScroll(player, skill, POWER, Optional.empty());
        if (!ok) {
            return true;
        }
        setStore(staff, store(staff) - fromStore);
        if (cost - fromStore > 0) {
            Mana.consume(player, cost - fromStore);
        }
        int cd = (int) Math.round(skill.cooldown(player) * io.github.seel110.race.RaceMechanics.cooldownMultiplier(player));
        if (cd > 0) {
            cds.put(skill.id().toString(), now + cd);
        }
        player.swing(InteractionHand.MAIN_HAND, true);
        return true;
    }

    /** 杖から始めた押し続ける技が終わった：杖の側の再使用 */
    public static void channelEnded(ServerPlayer player, Skill skill) {
        int cd = (int) Math.round(skill.cooldown(player) * io.github.seel110.race.RaceMechanics.cooldownMultiplier(player));
        if (cd > 0) {
            COOLDOWNS.computeIfAbsent(player.getUUID(), k -> new HashMap<>()).put(skill.id().toString(), player.serverLevel().getGameTime() + cd);
        }
    }

    public static boolean isChannel(ItemStack stack) {
        return selectedSkill(stack).filter(s -> s instanceof io.github.seel110.skill.ChannelSkill).isPresent();
    }

    // ===== 蓄え =====

    /** しゃがんで右クリック（短く）：蓄えの25%を自分へ（1秒に1回。0.5秒鈍る） */
    static void pourOut(ServerPlayer player, ItemStack staff) {
        long now = player.serverLevel().getGameTime();
        if (now - LAST_POUR.getOrDefault(player.getUUID(), -100L) < 20) {
            return;
        }
        double room = Mana.max(player) - Mana.current(player);
        double amount = Math.min(room, store(staff) * 0.25);
        if (amount < 0.5) {
            player.displayClientMessage(Component.literal(store(staff) < 1 ? "杖の蓄えが空だ" : "魔素はもう満ちている"), true);
            return;
        }
        LAST_POUR.put(player.getUUID(), now);
        setStore(staff, store(staff) - amount);
        Mana.set(player, Mana.current(player) + amount);
        player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 10, 1, false, false, false));
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 0.6f, 1.4f);
        player.displayClientMessage(Component.literal("杖から魔素を受け取った（+" + (int) amount + "。蓄え " + (int) store(staff) + "/" + capacity(staff) + "）"), true);
    }

    /** しゃがんで長押し（戦闘外）：自分の魔素を蓄えへ。毎秒 10×max(0.5, 魔力)。0.5秒ごとに呼ぶ */
    static boolean pourIn(ServerPlayer player, ItemStack staff) {
        if (inCombat(player)) {
            player.displayClientMessage(Component.literal("戦いのさなかでは、杖に魔素を流し込めない"), true);
            return false;
        }
        double room = capacity(staff) - store(staff);
        double rate = 10 * Math.max(0.5, player.getAttributeValue(io.github.seel110.RenatusAttributes.MAGIC_POWER)) / 2;
        double amount = Math.min(Math.min(room, rate), Mana.current(player) - 1);
        if (amount < 0.1) {
            player.displayClientMessage(Component.literal(room < 0.1 ? "杖の蓄えは満ちている" : "流し込める魔素がない"), true);
            return false;
        }
        Mana.consume(player, amount);
        setStore(staff, store(staff) + amount);
        player.displayClientMessage(Component.literal("杖に魔素を流し込んでいる（蓄え " + (int) store(staff) + "/" + capacity(staff) + "）"), true);
        return true;
    }

    // ===== 切り替え =====

    public static void cycle(ServerPlayer player, int delta) {
        ItemStack staff = player.getMainHandItem();
        if (!(staff.getItem() instanceof StaffItem) || slots(staff) <= 1) {
            return;
        }
        CompoundTag t = data(staff);
        t.putInt("sel", Math.floorMod(selected(staff) + delta, slots(staff)));
        write(staff, t);
        String id = memories(staff).get(selected(staff));
        String label = id.isEmpty() ? "（空き）" : selectedSkill(staff).map(StaffMemory::name).orElse(id);
        player.displayClientMessage(Component.literal("杖の記憶 " + (selected(staff) + 1) + "/" + slots(staff) + "：" + label), true);
    }

    // ===== 杖に記す =====

    static boolean eligible(Skill skill) {
        return skill.isMagical() && !skill.isPassive() && !(skill instanceof ChargeSkill) && skill != INSCRIBE; // 押し続ける技（聖光など）も記せる
    }

    static void showMenu(ServerPlayer player) {
        ItemStack staff = player.getMainHandItem();
        if (!(staff.getItem() instanceof StaffItem)) {
            player.displayClientMessage(Component.literal("杖を利き手に持って使う"), true);
            return;
        }
        if (inCombat(player)) {
            player.displayClientMessage(Component.literal("戦いのさなかでは、杖に記せない"), true);
            return;
        }
        List<String> slotsOut = new ArrayList<>();
        for (String id : memories(staff)) {
            slotsOut.add(id.isEmpty() ? "|" : id + "|" + Optional.ofNullable(ResourceLocation.tryParse(id)).flatMap(Skills::get).map(StaffMemory::name).orElse(id));
        }
        // 技能 → 職業（ツリーのマスが与える技能）
        Map<ResourceLocation, String> jobOf = new HashMap<>();
        player.registryAccess().registry(io.github.seel110.race.RenatusRegistries.JOB).ifPresent(reg -> reg.entrySet().forEach(e -> {
            String jobName = Component.translatable("job." + e.getKey().location().getNamespace() + "." + e.getKey().location().getPath()).getString();
            e.getValue().nodes().values().forEach(n -> n.skill().ifPresent(sid -> jobOf.putIfAbsent(sid, jobName)));
        }));
        List<String> spells = new ArrayList<>();
        for (ResourceLocation id : Profiles.get(player).skills()) {
            Skills.get(id).filter(StaffMemory::eligible).ifPresent(sk -> spells.add(id + "|" + name(sk) + "|" + jobOf.getOrDefault(id, "そのほか")));
        }
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, new Open(slotsOut, spells, grade(staff)));
    }

    static int firstEmpty(List<String> mem) {
        for (int i = 0; i < mem.size(); i++) {
            if (mem.get(i).isEmpty()) {
                return i;
            }
        }
        return mem.size() - 1;
    }

    static MutableComponent button(String text, String command, String hover, ChatFormatting color) {
        return Component.literal(text).withStyle(s -> s.withColor(color)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover))));
    }

    static int inscribe(ServerPlayer player, int slot, String idText) {
        ItemStack staff = player.getMainHandItem();
        if (!(staff.getItem() instanceof StaffItem) || inCombat(player)) {
            player.displayClientMessage(Component.literal("杖を持って、戦いの外で"), true);
            return 0;
        }
        if (!Profiles.get(player).skills().contains(INSCRIBE_ID)) {
            return 0;
        }
        if (slot < 1 || slot > slots(staff)) {
            player.displayClientMessage(Component.literal("この杖の枠は" + slots(staff) + "つ"), true);
            return 0;
        }
        ResourceLocation id = ResourceLocation.tryParse(idText);
        Optional<Skill> sk = id == null ? Optional.empty() : Skills.get(id);
        if (sk.isEmpty() || !eligible(sk.get()) || !Profiles.get(player).skills().contains(id)) {
            player.displayClientMessage(Component.literal("記せるのは、自分の覚えている魔法だけ（溜める技は記せない）"), true);
            return 0;
        }
        setMemory(staff, slot - 1, id.toString());
        player.displayClientMessage(Component.literal("枠" + slot + "に「" + name(sk.get()) + "」を記した"), true);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ENCHANTMENT_TABLE_USE, SoundSource.PLAYERS, 0.6f, 1.2f);
        showMenu(player);
        return 1;
    }

    static int clear(ServerPlayer player, int slot) {
        ItemStack staff = player.getMainHandItem();
        if (!(staff.getItem() instanceof StaffItem) || slot < 1 || slot > slots(staff)) {
            return 0;
        }
        setMemory(staff, slot - 1, "");
        player.displayClientMessage(Component.literal("枠" + slot + "を空けた"), true);
        showMenu(player);
        return 1;
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus_staff")
                .then(Commands.literal("inscribe").then(Commands.argument("slot", IntegerArgumentType.integer(1, 4))
                        .then(Commands.argument("skill", StringArgumentType.greedyString())
                                .executes(ctx -> inscribe(ctx.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(ctx, "slot"),
                                        StringArgumentType.getString(ctx, "skill").trim())))))
                .then(Commands.literal("clear").then(Commands.argument("slot", IntegerArgumentType.integer(1, 4))
                        .executes(ctx -> clear(ctx.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(ctx, "slot")))))
                .then(Commands.literal("cycle").then(Commands.argument("delta", IntegerArgumentType.integer(-1, 1))
                        .executes(ctx -> {
                            cycle(ctx.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(ctx, "delta"));
                            return 1;
                        }))));
    }

    // ===== 自動で持つ・魔力の伸び =====

    private static final ResourceLocation MAGIC_ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "staff_magic_scaling");

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 10 != 5) {
            return;
        }
        // 魔力の伸び：利き手か反対の手の杖。持ち主の魔力を割合で
        var inst = player.getAttribute(io.github.seel110.RenatusAttributes.MAGIC_POWER);
        if (inst != null) {
            ItemStack staff = io.github.seel110.smith.StaffPower.staff(player);
            var old = inst.getModifier(MAGIC_ID);
            double base = inst.getValue() - (old == null ? 0 : old.amount());
            double bonus = staff.isEmpty() ? 0 : base * MAGIC_PCT[grade(staff) - 1] / 100.0;
            if (old == null || Math.abs(old.amount() - bonus) > 0.001) {
                if (old != null) {
                    inst.removeModifier(MAGIC_ID);
                }
                if (bonus > 0.0001) {
                    inst.addTransientModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(MAGIC_ID, bonus,
                            net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE));
                }
            }
        }
        if (player.tickCount % 40 != 5) {
            return;
        }
        var profile = Profiles.get(player);
        boolean has = profile.skills().contains(INSCRIBE_ID);
        boolean knows = profile.skills().stream().anyMatch(id -> !id.equals(INSCRIBE_ID) && Skills.get(id).map(Skill::isMagical).orElse(false));
        if (knows && !has) {
            Profiles.update(player, x -> x.withSkill(INSCRIBE_ID));
            player.displayClientMessage(Component.literal("技能「杖に記す」を覚えた（杖に魔法を記し、右クリックで放てる）"), false);
        }
    }

    // ===== 魔道具師が作ると、オフハンドの魔石でグレードが決まる =====

    @SubscribeEvent
    public static void onCrafted(PlayerEvent.ItemCraftedEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !(event.getCrafting().getItem() instanceof StaffItem)) {
            return;
        }
        if (!Profiles.get(player).skills().contains(Skills.id("mana_brush"))) {
            return;
        }
        ItemStack off = player.getOffhandItem();
        if (!io.github.seel110.artifice.Stones.is(off)) {
            return;
        }
        int g = Math.max(1, Math.min(5, io.github.seel110.artifice.Stones.get(off).tier()));
        CompoundTag t = data(event.getCrafting());
        t.putInt("grade", g);
        write(event.getCrafting(), t);
        off.shrink(1);
        player.displayClientMessage(Component.literal("魔石を芯に、グレード" + g + "の杖を作った"), true);
    }

    // ===== 説明 =====

    public static void tooltip(ItemStack stack, List<Component> tooltip) {
        int g = grade(stack);
        tooltip.add(Component.literal("グレード" + g + "：魔力+" + (int) MAGIC_PCT[g - 1] + "%・詠唱×" + (g >= 5 ? "0.85" : "0.9"))
                .withStyle(ChatFormatting.LIGHT_PURPLE));
        tooltip.add(Component.literal("蓄え " + (int) store(stack) + "/" + capacity(stack)).withStyle(ChatFormatting.AQUA));
        List<String> mem = memories(stack);
        int sel = selected(stack);
        for (int i = 0; i < mem.size(); i++) {
            String id = mem.get(i);
            String label = id.isEmpty() ? "（空き）" : Optional.ofNullable(ResourceLocation.tryParse(id)).flatMap(Skills::get).map(StaffMemory::name).orElse(id);
            tooltip.add(Component.literal((i == sel ? "▶ " : "　") + "記憶" + (i + 1) + "：" + label).withStyle(i == sel ? ChatFormatting.WHITE : ChatFormatting.GRAY));
        }
        tooltip.add(Component.literal("右クリック：記憶を放つ（威力×0.8）／しゃがみ＋ホイール：切り替え").withStyle(ChatFormatting.DARK_GRAY));
        tooltip.add(Component.literal("しゃがみ右クリック：蓄えを受け取る／しゃがみ長押し（戦闘外）：流し込む").withStyle(ChatFormatting.DARK_GRAY));
    }

    static boolean hasMemory(ItemStack stack) {
        return selectedSkill(stack).isPresent();
    }

    static boolean isPlayer(LivingEntity e) {
        return e instanceof Player;
    }
}
