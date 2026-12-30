package io.github.seel110.smith;

import io.github.seel110.Renatus;
import io.github.seel110.network.SmithPayloads;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 鍛冶師の技能（鉱石の目・鉱脈読み・一掘り・研ぎ）と、採掘の技（良い掘り方・珍鉱の目・一掘り） */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SmithSkills {

    /** 一掘りで一度に掘る鉱石の上限 */
    public static final int VEIN_CAP = 32;

    private static final Map<UUID, Long> VEIN_UNTIL = new HashMap<>();
    private static boolean veinMining;

    private SmithSkills() {
    }

    public static void init() {
    }

    static void say(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text), true);
    }

    public static boolean isOre(BlockState state) {
        return state.is(Tags.Blocks.ORES);
    }

    /** 同じ鉱石か（深層岩の鉱石も同じ種類とみなす） */
    static boolean sameOre(BlockState a, BlockState b) {
        if (a.getBlock() == b.getBlock()) {
            return true;
        }
        String pa = BuiltInRegistries.BLOCK.getKey(a.getBlock()).getPath().replace("deepslate_", "");
        String pb = BuiltInRegistries.BLOCK.getKey(b.getBlock()).getPath().replace("deepslate_", "");
        return pa.equals(pb);
    }

    /** つながった同じ鉱石（26方向）を、近い順に集める */
    static List<BlockPos> vein(ServerLevel level, BlockPos start, int cap) {
        BlockState origin = level.getBlockState(start);
        List<BlockPos> found = new ArrayList<>();
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        queue.add(start);
        seen.add(start);
        while (!queue.isEmpty() && found.size() < cap) {
            BlockPos pos = queue.poll();
            if (!sameOre(origin, level.getBlockState(pos))) {
                continue;
            }
            found.add(pos);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        BlockPos next = pos.offset(dx, dy, dz);
                        if (seen.add(next) && next.distManhattan(start) <= 16) {
                            queue.add(next);
                        }
                    }
                }
            }
        }
        return found;
    }

    /** 鉱石の目：12ブロック以内の鉱石が10秒、淡く光って見える（壁越しにも少し） */
    public static final Skill ORE_SIGHT = Skills.registerSkill(new Skill(Skills.id("ore_sight"), 5, 400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            BlockPos center = player.blockPosition();
            List<BlockPos> ores = new ArrayList<>();
            int r = 12;
            for (BlockPos pos : BlockPos.betweenClosed(center.offset(-r, -r, -r), center.offset(r, r, r))) {
                if (isOre(level.getBlockState(pos))) {
                    ores.add(pos.immutable());
                    if (ores.size() >= 256) {
                        break;
                    }
                }
            }
            PacketDistributor.sendToPlayer(player, new SmithPayloads.Ores(ores, 0xFFD27A, 200));
            level.playSound(null, center, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8f, 0.7f);
            say(player, ores.isEmpty() ? "近くに鉱石の気配はない" : "鉱石の気配：" + ores.size() + "か所");
            return true;
        }
    });

    /** 鉱脈読み：見ている鉱石とつながった鉱脈が8秒、まとめて光る */
    public static final Skill VEIN_READING = Skills.registerSkill(new Skill(Skills.id("vein_reading"), 3, 100, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            HitResult hit = player.pick(6, 0, false);
            if (!(hit instanceof BlockHitResult block) || hit.getType() != HitResult.Type.BLOCK
                    || !isOre(player.level().getBlockState(block.getBlockPos()))) {
                say(player, "鉱石を見てください");
                return false;
            }
            List<BlockPos> vein = vein(player.serverLevel(), block.getBlockPos(), 64);
            PacketDistributor.sendToPlayer(player, new SmithPayloads.Ores(vein, 0x7AF0FF, 160));
            say(player, "鉱脈：" + vein.size() + "つながり");
            return true;
        }
    });

    /** 一掘り：30秒のあいだ、鉱石を掘るとつながった鉱脈を一度にまとめて掘る（32まで） */
    public static final Skill VEIN_MINE = Skills.registerSkill(new Skill(Skills.id("vein_mine"), 10, 1200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            VEIN_UNTIL.put(player.getUUID(), player.serverLevel().getGameTime() + 600);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ANVIL_PLACE, SoundSource.PLAYERS, 0.5f, 1.4f);
            say(player, "一掘り（30秒）：鉱石を掘ると、つながった鉱脈をまとめて掘る");
            return true;
        }
    });

    /** 研ぎ：利き手の武器を研ぐ。20回当てるまで、切れ味（ダメージ+1.5）が上がる */
    public static final Skill SHARPEN = Skills.registerSkill(new Skill(Skills.id("sharpen"), 5, 1200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ItemStack weapon = player.getMainHandItem();
            if (!bladed(weapon)) {
                say(player, "利き手に刃物（剣・大剣・刀・槍・斧・ナイフ・三叉槍など）を持ってください");
                return false;
            }
            weapon.set(SmithItems.SHARPENED.get(), 20);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.GRINDSTONE_USE, SoundSource.PLAYERS, 0.8f, 1.2f);
            player.displayClientMessage(Component.literal("刃を研いだ（20回）").withStyle(ChatFormatting.AQUA), true);
            return true;
        }
    });

    /**
     * 意思の目覚め（2026-12-27 ちびちゃん：生きた武具）：利き手の武器に意思を宿し、使う人を持ち主として覚えさせる。
     * 持ち主がしゃがんで使うと、手放す儀式（持ち主がいなくなり、次に手に取った人が持ち主になる）
     */
    public static final Skill WILL_AWAKEN = Skills.registerSkill(new Skill(Skills.id("will_awaken"), 20, 1200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ItemStack weapon = player.getMainHandItem();
            if (Forging.kind(weapon) != Forging.Kind.WEAPON) {
                say(player, "利き手に武器を持ってください");
                return false;
            }
            var will = LivingWeapons.will(weapon);
            if (player.isShiftKeyDown()) {
                if (will.isEmpty() || will.get().owner().filter(player.getUUID()::equals).isEmpty()) {
                    say(player, "自分を持ち主に選んだ武器に使う");
                    return false;
                }
                LivingWeapons.release(weapon);
                player.displayClientMessage(Component.literal("武器の意思を解き放った。次に手に取った人が、新しい持ち主になる").withStyle(ChatFormatting.GRAY), false);
                return true;
            }
            if (will.isPresent() && will.get().owner().isPresent() && !will.get().owner().get().equals(player.getUUID())) {
                say(player, "この武器は、もう" + will.get().name() + "を持ち主に選んでいる");
                return false;
            }
            if (will.isPresent() && will.get().owner().isPresent()) {
                say(player, "この武器は、もうあなたを持ち主に選んでいる");
                return false;
            }
            LivingWeapons.bind(player, weapon);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ANVIL_USE, SoundSource.PLAYERS, 0.6f, 1.6f);
            player.serverLevel().sendParticles(net.minecraft.core.particles.ParticleTypes.ENCHANT, player.getX(), player.getY() + 1.2, player.getZ(),
                    20, 0.4, 0.4, 0.4, 0.2);
            player.displayClientMessage(Component.literal("").append(weapon.getHoverName()).append("に意思が目覚めた。あなただけに従う")
                    .withStyle(ChatFormatting.GOLD), false);
            return true;
        }
    });

    /** 砥石で研いだときの回数（技能の20回より長い。2026-12-27） */
    static final int GRINDSTONE_SHARPEN = 30;

    /**
     * バニラの砥石を広げる（2026-12-27 ちびちゃん）：研ぎの技能を持つ人が、刃物を持ってしゃがんで砥石を右クリックすると研ぐ。
     * 魔素も再使用の待ちも要らない（拠点で研ぐ）。ふつうの右クリックは今までどおりバニラの画面
     */
    @SubscribeEvent
    public static void onGrindstone(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !player.isShiftKeyDown()
                || event.getHand() != net.minecraft.world.InteractionHand.MAIN_HAND
                || !player.serverLevel().getBlockState(event.getPos()).is(net.minecraft.world.level.block.Blocks.GRINDSTONE)) {
            return;
        }
        ItemStack weapon = player.getMainHandItem();
        if (!bladed(weapon) || !io.github.seel110.profile.Profiles.get(player).skills().contains(SHARPEN.id())) {
            return;
        }
        event.setCanceled(true);
        Integer now = weapon.get(SmithItems.SHARPENED.get());
        if (now != null && now >= GRINDSTONE_SHARPEN) {
            say(player, "もう十分に研いである（" + now + "回）");
            return;
        }
        weapon.set(SmithItems.SHARPENED.get(), GRINDSTONE_SHARPEN);
        player.serverLevel().playSound(null, event.getPos(), SoundEvents.GRINDSTONE_USE, SoundSource.BLOCKS, 0.9f, 1.0f);
        player.serverLevel().sendParticles(net.minecraft.core.particles.ParticleTypes.CRIT, event.getPos().getX() + 0.5, event.getPos().getY() + 1.0,
                event.getPos().getZ() + 0.5, 8, 0.2, 0.1, 0.2, 0.05);
        player.displayClientMessage(Component.literal("砥石で刃を研いだ（" + GRINDSTONE_SHARPEN + "回）").withStyle(ChatFormatting.AQUA), true);
    }

    /** 研げる刃物 */
    static boolean bladed(ItemStack stack) {
        GearTypes.Weapon w = GearTypes.weapon(stack);
        if (w != null && w != GearTypes.Weapon.WARHAMMER) {
            // 鍛冶師の武器（大剣・刀・短剣・槍・鎖鎌・鉄扇。2026-12-30）
            return true;
        }
        return stack.is(net.minecraft.tags.ItemTags.SWORDS) || stack.is(net.minecraft.tags.ItemTags.AXES)
                || stack.is(io.github.seel110.hunter.HunterSkills.KNIVES) || stack.is(net.minecraft.world.item.Items.TRIDENT);
    }

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (veinMining || !(event.getPlayer() instanceof ServerPlayer player) || !isOre(event.getState())) {
            return;
        }
        Long until = VEIN_UNTIL.get(player.getUUID());
        if (until == null || until < player.serverLevel().getGameTime()) {
            return;
        }
        List<BlockPos> vein = vein(player.serverLevel(), event.getPos(), VEIN_CAP + 1);
        veinMining = true;
        try {
            for (BlockPos pos : vein) {
                if (pos.equals(event.getPos())) {
                    continue;
                }
                ItemStack tool = player.getMainHandItem();
                if (tool.isDamageableItem() && tool.getDamageValue() >= tool.getMaxDamage() - 2) {
                    break;
                }
                player.gameMode.destroyBlock(pos);
            }
        } finally {
            veinMining = false;
        }
    }

    /** 鉱石から採れたもの：まれに多く（良い掘り方）、まれに良質（誰でも1%、珍鉱の目で8%） */
    @SubscribeEvent
    public static void onDrops(BlockDropsEvent event) {
        if (!(event.getBreaker() instanceof ServerPlayer player) || !isOre(event.getState())) {
            return;
        }
        var random = player.getRandom();
        boolean goodDigging = Perks.smith(player, "good_digging");
        float rare = Perks.smith(player, "rare_ore_eye") ? 0.08f : 0.01f;
        List<ItemEntity> extra = new ArrayList<>();
        for (ItemEntity entity : event.getDrops()) {
            ItemStack stack = entity.getItem();
            if (stack.isEmpty() || stack.getItem() instanceof BlockItem && Block.byItem(stack.getItem()) == event.getState().getBlock()) {
                continue;
            }
            if (goodDigging && random.nextFloat() < 0.15f) {
                stack.grow(1);
            }
            if (random.nextFloat() < rare) {
                ItemStack good = stack.split(1);
                good.set(SmithItems.ORE_QUALITY.get(), 1);
                extra.add(new ItemEntity(event.getLevel(), entity.getX(), entity.getY(), entity.getZ(), good));
                player.displayClientMessage(Component.literal("良質な素材が採れた").withStyle(ChatFormatting.GOLD), true);
            }
        }
        event.getDrops().removeIf(e -> e.getItem().isEmpty());
        event.getDrops().addAll(extra);
    }
}
