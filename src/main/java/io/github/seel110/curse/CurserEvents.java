package io.github.seel110.curse;

import io.github.seel110.Renatus;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.skill.ChannelSkill;
import io.github.seel110.skill.Skill;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Shearable;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerDestroyItemEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 呪印の働きと、呪詛師のパッシブ（design/renatus-curser.md）。数値はたたき台。
 * - 蝕み：受けるダメージ +5%／重ね。3つ以上で弱体化II（それまではI）
 * - 瘴気：回復が半分しか効かない
 * - 足枷：鈍足（重ねるほど強い）、跳べない
 * - 沈黙：魔法（詠唱のある魔法系技能・長押しの技能）を使えない
 * - 封印：封じられた技能が使えない。モンスターは爆発や弓が封じられる
 * - 金縛り：動けず、攻撃も技能も使えない
 * - 腐蝕：重ね×2だけ最大HPが減ったまま
 * - 羽化：呪った相手が倒れると、呪いが黒い蛾のように近くの敵（8ブロック）へ飛び移る
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class CurserEvents {

    private static final ResourceLocation ROT_ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "curse_rot");
    private static final ResourceLocation TOOL_ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "cursed_tool_sacrifice");
    private static final String TOOL_COUNTER = "cursed_tool_hp";

    /** 痛みの共有：見つめ始めた相手と時刻、つながった相手と切れる時刻 */
    private record Gaze(java.util.UUID target, long start) {
    }

    private record Link(java.util.UUID target, long until) {
    }

    static final int GAZE_TICKS = 60;
    static final int LINK_TICKS = 300;
    private static final Map<UUID, Gaze> GAZES = new HashMap<>();
    private static final Map<UUID, Link> LINKS = new HashMap<>();
    private static boolean REFLECTING = false;

    static void beginGaze(ServerPlayer player, LivingEntity target) {
        GAZES.put(player.getUUID(), new Gaze(target.getUUID(), player.serverLevel().getGameTime()));
    }

    static boolean isGazing(ServerPlayer player, LivingEntity target) {
        Gaze g = GAZES.get(player.getUUID());
        return g != null && g.target().equals(target.getUUID());
    }

    static void endGaze(ServerPlayer player) {
        GAZES.remove(player.getUUID());
    }

    static void link(ServerPlayer player, LivingEntity target) {
        LINKS.put(player.getUUID(), new Link(target.getUUID(), player.serverLevel().getGameTime() + LINK_TICKS));
    }

    private record Ready(long start, float taken) {
    }

    private static final Map<UUID, CurseItems.Bond> LAST_WOUNDED = new HashMap<>();
    private static final Map<UUID, Ready> READY = new HashMap<>();
    private static final Map<UUID, ResourceLocation> SEALED = new HashMap<>();
    private static final Map<String, Long> HAIR_CUT = new HashMap<>();

    private CurserEvents() {
    }

    // =====================================================================
    // 技能を使えるか（SkillActions.useSlot から）
    // =====================================================================

    /** 沈黙・封印・金縛りで、この技能を使えないなら true（本人に知らせる） */
    public static boolean blocks(ServerPlayer player, Skill skill) {
        if (!player.hasData(RenatusAttachments.CURSES)) {
            return false;
        }
        String why = null;
        if (CurseMarks.mark(player, CurserSkills.PARALYSIS).isPresent()) {
            why = "体が動かない";
        } else if (CurseMarks.mark(player, CurserSkills.SILENCE).isPresent() && (skill.isMagical() || skill instanceof ChannelSkill)) {
            why = "沈黙の呪いで、魔法を唱えられない";
        } else if (CurseMarks.mark(player, CurserSkills.SEAL).isPresent() && skill.id().equals(SEALED.get(player.getUUID()))) {
            why = "この技能は封じられている";
        }
        if (why != null) {
            player.displayClientMessage(Component.literal(why).withStyle(ChatFormatting.DARK_PURPLE), true);
            return true;
        }
        return false;
    }

    static void sealSkill(ServerPlayer player, ResourceLocation skill) {
        SEALED.put(player.getUUID(), skill);
    }

    // =====================================================================
    // 呪い返し
    // =====================================================================

    public static boolean isReady(ServerPlayer player) {
        Ready r = READY.get(player.getUUID());
        if (r != null && player.serverLevel().getGameTime() - r.start() > 100) {
            READY.remove(player.getUUID());
            player.displayClientMessage(Component.literal("呪い返しの構えが解けた").withStyle(ChatFormatting.GRAY), true);
            return false;
        }
        return r != null;
    }

    static void ready(ServerPlayer player) {
        READY.put(player.getUUID(), new Ready(player.serverLevel().getGameTime(), 0));
    }

    static float finish(ServerPlayer player) {
        Ready r = READY.remove(player.getUUID());
        return r == null ? 0 : r.taken();
    }

    // =====================================================================
    // 縁結び：自分が傷つけた相手の血
    // =====================================================================

    static Optional<CurseItems.Bond> lastWounded(ServerPlayer player) {
        CurseItems.Bond b = LAST_WOUNDED.get(player.getUUID());
        if (b == null || player.serverLevel().getGameTime() - b.at() > 600) {
            return Optional.empty();
        }
        return Optional.of(b);
    }

    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        LivingEntity victim = event.getEntity();
        if (event.getNewDamage() <= 0) {
            return;
        }
        if (event.getSource().getEntity() instanceof ServerPlayer attacker && event.getSource().getDirectEntity() == attacker
                && Perks.curser(attacker, "blood_tie") && !attacker.getMainHandItem().isEmpty()) {
            LAST_WOUNDED.put(attacker.getUUID(), new CurseItems.Bond(victim.getUUID(), victim.getName().getString(), attacker.serverLevel().getGameTime()));
        }
        // 痛みの共有：つながっている術者が受けたダメージを、相手にも入れる（返したダメージがまた返らないように）
        if (victim instanceof ServerPlayer player && !REFLECTING && LINKS.containsKey(player.getUUID())) {
            Link link = LINKS.get(player.getUUID());
            if (player.serverLevel().getGameTime() > link.until()) {
                LINKS.remove(player.getUUID());
            } else if (player.serverLevel().getEntity(link.target()) instanceof LivingEntity target && target.isAlive()
                    && target.level() == player.level() && target.distanceTo(player) <= 32) {
                float amount = event.getNewDamage() * (Perks.curser(player, "turbidity") ? 1.5f : 1f);
                REFLECTING = true;
                try {
                    CurserSkills.hurt(player, target, amount);
                } finally {
                    REFLECTING = false;
                }
                CurserSkills.ink(target, 6);
            }
        }
    }

    // =====================================================================
    // 毛髪：ハサミで取る（誰でも）
    // =====================================================================

    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !(event.getTarget() instanceof LivingEntity target)
                || !event.getItemStack().is(Items.SHEARS)) {
            return;
        }
        if (target instanceof Shearable s && s.readyForShearing()) {
            return; // 羊の毛刈りなどはそのまま
        }
        event.setCanceled(true);
        String key = player.getUUID() + "/" + target.getUUID();
        long now = player.serverLevel().getGameTime();
        Long last = HAIR_CUT.get(key);
        if (last != null && now - last < 1200) {
            player.displayClientMessage(Component.literal("もう切り取った"), true);
            return;
        }
        HAIR_CUT.put(key, now);
        ItemStack hair = new ItemStack(CurseItems.HAIR.get());
        CurseItems.setBond(hair, new CurseItems.Bond(target.getUUID(), target.getName().getString(), now));
        if (!player.getInventory().add(hair)) {
            player.drop(hair, false);
        }
        event.getItemStack().hurtAndBreak(1, player, event.getHand() == InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND);
        player.serverLevel().playSound(null, target.blockPosition(), SoundEvents.SHEEP_SHEAR, SoundSource.PLAYERS, 0.8f, 1.4f);
        if (target instanceof ServerPlayer other) {
            other.displayClientMessage(Component.literal("……髪を少し切り取られた気がする").withStyle(ChatFormatting.GRAY), true);
        }
    }

    // =====================================================================
    // 呪印の働き
    // =====================================================================

    @SubscribeEvent
    public static void onEntityTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof LivingEntity e) || e.level().isClientSide() || !e.hasData(RenatusAttachments.CURSES)) {
            return;
        }
        boolean paralyzed = CurseMarks.mark(e, CurserSkills.PARALYSIS).isPresent();
        if (paralyzed) {
            e.setDeltaMovement(0, Math.min(0, e.getDeltaMovement().y), 0);
            e.hurtMarked = true;
            if (e instanceof Mob mob) {
                mob.getNavigation().stop();
            }
        }
        if (e instanceof Creeper creeper && CurseMarks.mark(e, CurserSkills.SEAL).isPresent()) {
            creeper.setSwellDir(-1);
        }
        if (e.tickCount % 20 != 0) {
            return;
        }
        int erode = CurseMarks.stacks(e, CurserSkills.ERODE);
        if (erode > 0) {
            e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 30, erode >= 3 ? 1 : 0, true, true));
        }
        int bind = CurseMarks.stacks(e, CurserSkills.BIND);
        if (bind > 0 || paralyzed) {
            e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, paralyzed ? 9 : Math.min(3, bind), true, true));
            e.addEffect(new MobEffectInstance(MobEffects.JUMP, 30, 128, true, false));
        }
        if (CurseMarks.mark(e, CurserSkills.MIASMA).isPresent()) {
            ((ServerLevel) e.level()).sendParticles(ParticleTypes.LARGE_SMOKE, e.getX(), e.getY() + 0.5, e.getZ(), 4, 0.3, 0.6, 0.3, 0.01);
        }
        updateRot(e);
    }

    /** 腐蝕：重ね×2だけ最大HPを減らす（呪印が消えたら戻す） */
    static void updateRot(LivingEntity e) {
        AttributeInstance max = e.getAttribute(Attributes.MAX_HEALTH);
        if (max == null) {
            return;
        }
        int rot = CurseMarks.stacks(e, CurserSkills.ROT);
        AttributeModifier current = max.getModifier(ROT_ID);
        double want = -2.0 * rot;
        if (rot == 0) {
            if (current != null) {
                max.removeModifier(ROT_ID);
            }
        } else if (current == null || current.amount() != want) {
            max.addOrUpdateTransientModifier(new AttributeModifier(ROT_ID, want, AttributeModifier.Operation.ADD_VALUE));
            if (e.getHealth() > e.getMaxHealth()) {
                e.setHealth(e.getMaxHealth());
            }
        }
    }

    @SubscribeEvent
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        LivingEntity victim = event.getEntity();
        int erode = CurseMarks.stacks(victim, CurserSkills.ERODE);
        if (erode > 0) {
            // 重ねるほど急に重くなる：+5%×重ね＋1%×重ね²（3つで+24%、5つで+50%、8つで+104%）
            event.setAmount(event.getAmount() * (1 + 0.05f * erode + 0.01f * erode * erode));
        }
        // 呪具：本人が使うと、差し出したHPの半分だけ強い
        if (event.getSource().getEntity() instanceof ServerPlayer attacker && event.getSource().getDirectEntity() == attacker) {
            tool(attacker.getMainHandItem()).filter(t -> t.owner().equals(attacker.getUUID()))
                    .ifPresent(t -> event.setAmount(event.getAmount() + t.hp() / 2f));
        }
    }

    @SubscribeEvent
    public static void onHeal(LivingHealEvent event) {
        // 蝕みが8つ以上：体が戻らない
        if (CurseMarks.stacks(event.getEntity(), CurserSkills.ERODE) >= CurseMarks.DEATH_STACKS) {
            event.setCanceled(true);
            return;
        }
        if (CurseMarks.mark(event.getEntity(), CurserSkills.MIASMA).isPresent()) {
            event.setAmount(event.getAmount() * 0.5f);
        }
    }

    @SubscribeEvent
    public static void onAttack(AttackEntityEvent event) {
        if (CurseMarks.mark(event.getEntity(), CurserSkills.PARALYSIS).isPresent()) {
            event.setCanceled(true);
        }
    }

    /** 封印されたモンスターは弓などを撃てない */
    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        if (!event.getLevel().isClientSide() && event.getEntity() instanceof Projectile projectile
                && projectile.getOwner() instanceof Mob owner && CurseMarks.mark(owner, CurserSkills.SEAL).isPresent()) {
            event.setCanceled(true);
        }
    }

    /** 羽化：呪った相手が倒れると、呪いが近くの敵へ飛び移る */
    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        LivingEntity dead = event.getEntity();
        if (event.isCanceled() || !(dead.level() instanceof ServerLevel level) || !dead.hasData(RenatusAttachments.CURSES)) {
            return;
        }
        for (CurseMarks.Mark m : CurseMarks.marks(dead)) {
            Optional<ServerPlayer> caster = m.caster().map(id -> level.getServer().getPlayerList().getPlayer(id));
            if (caster.isPresent() && caster.get() != null && Perks.curser(caster.get(), "eclosion")) {
                ServerPlayer c = caster.get();
                level.sendParticles(ParticleTypes.ASH, dead.getX(), dead.getY() + 1, dead.getZ(), 30, 0.4, 0.6, 0.4, 0.05);
                level.sendParticles(ParticleTypes.SQUID_INK, dead.getX(), dead.getY() + 1.5, dead.getZ(), 12, 0.6, 0.4, 0.6, 0.05);
                int n = CurserSkills.spreadFrom(c, dead, 8, 2);
                if (n > 0) {
                    c.displayClientMessage(Component.literal("呪いが羽化して、飛び移った").withStyle(ChatFormatting.DARK_PURPLE), true);
                }
                break;
            }
        }
        dead.removeData(RenatusAttachments.CURSES);
    }

    // =====================================================================
    // 呪物・呪具
    // =====================================================================

    public record Tool(UUID owner, int hp) {
    }

    public static Optional<Tool> tool(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return Optional.empty();
        }
        CompoundTag tag = data.copyTag();
        if (!tag.hasUUID("renatus_cursed_tool")) {
            return Optional.empty();
        }
        UUID owner = tag.getUUID("renatus_cursed_tool");
        if (isStale(owner, tag.getInt("renatus_cursed_tool_gen"))) {
            return Optional.empty();
        }
        return Optional.of(new Tool(owner, tag.getInt("renatus_cursed_tool_hp")));
    }

    /** 遠隔で壊された代の呪具か（サーバー側だけで分かる） */
    private static boolean isStale(UUID owner, int gen) {
        net.minecraft.server.MinecraftServer server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        return server != null && gen < CurseLedger.get(server).toolGen(owner);
    }

    /** 遠隔で壊された呪具なら、その場で崩して true（差し出した分は壊したときに返してある） */
    static boolean crumbleIfStale(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null || stack.isEmpty()) {
            return false;
        }
        CompoundTag tag = data.copyTag();
        if (!tag.hasUUID("renatus_cursed_tool") || !isStale(tag.getUUID("renatus_cursed_tool"), tag.getInt("renatus_cursed_tool_gen"))) {
            return false;
        }
        stack.setCount(0);
        return true;
    }

    /**
     * 呪具の遠隔破壊（2026-12-27）：自分の呪具をすべて、どこにあっても崩す。差し出した最大HPはすぐ全部戻る。
     * 奪った人の手・箱の中・落ちているもの・いまいない人の持ち物も、次に目に触れたとき（持ち物を調べる・箱を開ける・読み込まれる）に崩れる
     */
    static int destroyAllTools(ServerPlayer owner) {
        int hp = (int) Profiles.get(owner).soul().counter(TOOL_COUNTER);
        CurseLedger.get(owner.server).bumpToolGen(owner.getUUID());
        if (hp > 0) {
            addSacrifice(owner, -hp);
            toolBacklash(owner, hp);
        }
        // いま読み込まれているものは、すぐ崩す
        for (ServerPlayer p : owner.server.getPlayerList().getPlayers()) {
            sweepInventory(p);
        }
        for (ServerLevel level : owner.server.getAllLevels()) {
            for (net.minecraft.world.entity.Entity e : level.getAllEntities()) {
                sweepEntity(e);
            }
        }
        return hp;
    }

    private static void sweepInventory(ServerPlayer p) {
        var inv = p.getInventory();
        boolean any = false;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (crumbleIfStale(inv.getItem(i))) {
                inv.setItem(i, ItemStack.EMPTY);
                any = true;
            }
        }
        if (any) {
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.ITEM_BREAK, SoundSource.PLAYERS, 0.8f, 0.6f);
            p.displayClientMessage(Component.literal("手にしていた呪具が、黒い灰になって崩れた").withStyle(ChatFormatting.DARK_GRAY), false);
            p.serverLevel().sendParticles(ParticleTypes.SQUID_INK, p.getX(), p.getY() + 1, p.getZ(), 12, 0.3, 0.4, 0.3, 0.02);
        }
    }

    private static void sweepEntity(net.minecraft.world.entity.Entity e) {
        if (e instanceof net.minecraft.world.entity.item.ItemEntity item) {
            if (crumbleIfStale(item.getItem())) {
                item.discard();
            }
        } else if (e instanceof LivingEntity living && !(e instanceof ServerPlayer)) {
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                if (crumbleIfStale(living.getItemBySlot(slot))) {
                    living.setItemSlot(slot, ItemStack.EMPTY);
                }
            }
        }
    }

    /** 読み込まれてきた落とし物・モブの持ち物 */
    @SubscribeEvent
    public static void onJoinSweep(EntityJoinLevelEvent event) {
        if (!event.getLevel().isClientSide() && !(event.getEntity() instanceof ServerPlayer)) {
            sweepEntity(event.getEntity());
        }
    }

    /** 箱などを開けたとき、中の崩れた呪具を消す */
    @SubscribeEvent
    public static void onOpenContainer(net.neoforged.neoforge.event.entity.player.PlayerContainerEvent.Open event) {
        if (event.getEntity() instanceof ServerPlayer) {
            for (net.minecraft.world.inventory.Slot slot : event.getContainer().slots) {
                if (crumbleIfStale(slot.getItem())) {
                    slot.set(ItemStack.EMPTY);
                }
            }
        }
    }

    static void forgeTool(ServerPlayer player, ItemStack item, int hp) {
        int before = tool(item).map(Tool::hp).orElse(0);
        CustomData.update(DataComponents.CUSTOM_DATA, item, tag -> {
            tag.putUUID("renatus_cursed_tool", player.getUUID());
            tag.putInt("renatus_cursed_tool_hp", hp);
            tag.putInt("renatus_cursed_tool_gen", CurseLedger.get(player.server).toolGen(player.getUUID()));
        });
        item.set(DataComponents.CUSTOM_NAME, Component.literal("呪具：").append(item.getItem().getName(item)).withStyle(ChatFormatting.DARK_RED));
        addSacrifice(player, hp - before);
    }

    static void releaseTool(ServerPlayer player, ItemStack item) {
        int hp = tool(item).map(Tool::hp).orElse(0);
        CustomData.update(DataComponents.CUSTOM_DATA, item, tag -> {
            tag.remove("renatus_cursed_tool");
            tag.remove("renatus_cursed_tool_hp");
        });
        item.remove(DataComponents.CUSTOM_NAME);
        addSacrifice(player, -hp);
    }

    private static void addSacrifice(ServerPlayer player, int hp) {
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(TOOL_COUNTER, Math.max(0, p.soul().counter(TOOL_COUNTER) + hp))));
        updateSacrifice(player);
    }

    /** 呪具に差し出した最大HP（武器があるあいだ戻らない） */
    static void updateSacrifice(ServerPlayer player) {
        AttributeInstance max = player.getAttribute(Attributes.MAX_HEALTH);
        if (max == null) {
            return;
        }
        double hp = Profiles.get(player).soul().counter(TOOL_COUNTER);
        AttributeModifier current = max.getModifier(TOOL_ID);
        if (hp <= 0) {
            if (current != null) {
                max.removeModifier(TOOL_ID);
            }
        } else if (current == null || current.amount() != -hp) {
            max.addOrUpdateTransientModifier(new AttributeModifier(TOOL_ID, -hp, AttributeModifier.Operation.ADD_VALUE));
            if (player.getHealth() > player.getMaxHealth()) {
                player.setHealth(player.getMaxHealth());
            }
        }
    }

    /**
     * 呪具がこの世から消えたら、差し出した最大HPを持ち主に返す（2026-12-27）。
     * 誰が持っていても、耐久で壊れたら返る。落ちた呪具が燃える・溶岩・奈落・サボテン・爆発・時間で消えたときも返る。
     * 持ち主がいなければ帳簿に残して、次に来たときに返す
     */
    static void toolVanished(net.minecraft.server.MinecraftServer server, ItemStack stack) {
        if (server == null) {
            return;
        }
        tool(stack).filter(t -> t.hp() > 0).ifPresent(t -> {
            ServerPlayer owner = server.getPlayerList().getPlayer(t.owner());
            if (owner != null) {
                addSacrifice(owner, -t.hp());
                owner.displayClientMessage(Component.literal("呪具が失われた。差し出した体が戻ってくる（最大HP+" + t.hp() + "）").withStyle(ChatFormatting.GRAY), false);
                toolBacklash(owner, t.hp());
            } else {
                CurseLedger.get(server).addRefund(t.owner(), t.hp());
            }
        });
    }

    /**
     * 呪具の反動（2026-12-27）：手に持って手放す儀式以外で呪具を失うと、差し出した強さに応じた呪いが返ってくる。
     * 強さ 1＋差し出した最大HP÷4、重ね 1＋差し出した÷6（5まで）、噛み返す量（12）を超えていたら執着（解きにくい）。
     * 術者のいない呪いなので、自分の「呪い解き」では解けない（神官の解呪か、魂の格で）。返った体の半分のダメージも受ける
     */
    static void toolBacklash(ServerPlayer owner, int hp) {
        if (hp <= 0 || !owner.isAlive()) {
            return;
        }
        int power = 1 + hp / 4;
        int stacks = Math.min(5, 1 + hp / 6);
        boolean tenacious = hp > CurserSkills.TOOL_SAFE;
        for (int i = 0; i < stacks; i++) {
            CurseMarks.apply(owner, CurserSkills.ERODE, null, power, 20 * 60, 5, tenacious);
        }
        owner.invulnerableTime = 0;
        owner.hurt(owner.damageSources().magic(), hp * 0.5f);
        owner.serverLevel().playSound(null, owner.blockPosition(), SoundEvents.WITHER_HURT, SoundSource.PLAYERS, 0.6f, 0.5f);
        owner.serverLevel().sendParticles(ParticleTypes.SQUID_INK, owner.getX(), owner.getY() + 1, owner.getZ(), 16, 0.3, 0.5, 0.3, 0.02);
        owner.displayClientMessage(Component.literal("断ち切られた呪具の呪いが、持ち主に返ってきた（強さ" + power + "・重ね" + stacks + (tenacious ? "・執着" : "") + "）")
                .withStyle(ChatFormatting.DARK_RED), false);
    }

    @SubscribeEvent
    public static void onBreak(PlayerDestroyItemEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            toolVanished(player.server, event.getOriginal());
        }
    }

    /** 落ちている呪具が消えた（拾われた・ホッパーに吸われたときは中身が空なので数えない。チャンクの読み込み外しも数えない） */
    @SubscribeEvent
    public static void onItemGone(net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent event) {
        if (!(event.getEntity() instanceof net.minecraft.world.entity.item.ItemEntity item) || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        var reason = item.getRemovalReason();
        if (reason == null || !reason.shouldDestroy()) {
            return;
        }
        ItemStack stack = item.getItem();
        if (!stack.isEmpty()) {
            toolVanished(level.getServer(), stack);
        }
    }

    /** 来たとき：いないあいだに消えた呪具の分を返す。「すべて解く」で解かれた呪いを解く */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        CurseLedger ledger = CurseLedger.get(player.server);
        int hp = ledger.takeRefund(player.getUUID());
        if (hp > 0) {
            addSacrifice(player, -hp);
            player.displayClientMessage(Component.literal("失われた呪具に差し出していた体が戻ってきた（最大HP+" + hp + "）").withStyle(ChatFormatting.GRAY), false);
            toolBacklash(player, hp);
        }
        int lifted = 0;
        for (UUID caster : ledger.takeReleases(player.getUUID())) {
            lifted += CurseMarks.releaseFrom(player, caster);
        }
        if (lifted > 0) {
            player.displayClientMessage(Component.literal("あなたにかかっていた呪いが、術者の手で解かれていた").withStyle(ChatFormatting.GRAY), false);
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 20 != 0 || !player.isAlive()) {
            return;
        }
        if (player.tickCount % 100 == 0) {
            updateSacrifice(player);
        }
        sweepInventory(player);
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack stack = player.getItemBySlot(slot);
            if (stack.isEmpty()) {
                continue;
            }
            holderCurse(player, stack, slot.isArmor() || slot == EquipmentSlot.MAINHAND || slot == EquipmentSlot.OFFHAND);
        }
    }

    /** 他人の呪物・呪具を持った人・身につけた人を蝕む（作った本人は平気） */
    static void holderCurse(ServerPlayer holder, ItemStack stack, boolean held) {
        if (!held) {
            return;
        }
        Optional<Tool> tool = tool(stack);
        // パーティの仲間は、呪具をふつうの武器として扱える（呪いはかからない。攻撃の上乗せは持ち主だけ）
        if (tool.isPresent() && !tool.get().owner().equals(holder.getUUID())
                && !io.github.seel110.party.Party.sameParty(tool.get().owner(), holder.getUUID())) {
            // 呪具：強烈な呪い（毎秒）
            CurseMarks.apply(holder, CurserSkills.ERODE, null, 5, 200, 5, true);
            holder.addEffect(new MobEffectInstance(MobEffects.WITHER, 40, 1));
            holder.invulnerableTime = 0;
            holder.hurt(holder.damageSources().magic(), 1);
            if (holder.tickCount % 100 == 0) {
                holder.displayClientMessage(Component.literal("この武器は、持ち主でない者を拒んでいる").withStyle(ChatFormatting.DARK_RED), true);
            }
            return;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null || holder.tickCount % 100 != 0) {
            return;
        }
        CompoundTag tag = data.copyTag();
        if (tag.contains("renatus_cursed_object") && tag.hasUUID("renatus_cursed_owner") && !tag.getUUID("renatus_cursed_owner").equals(holder.getUUID())) {
            // 害の呪物：5秒ごとに蝕みの呪印
            CurseMarks.apply(holder, CurserSkills.ERODE, null, tag.getInt("renatus_cursed_object"), 300, 3, false);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        READY.remove(id);
        GAZES.remove(id);
        LINKS.remove(id);
        LAST_WOUNDED.remove(id);
    }
}
