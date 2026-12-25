package io.github.seel110.alchemy;

import io.github.seel110.combat.Targets;
import io.github.seel110.network.HunterPayloads;
import io.github.seel110.job.ProficiencyEvents;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;
import java.util.Set;

/** 錬金術師の技能（design/renatus-alchemist.md）。数値は仮 */
public final class AlchemySkills {

    private AlchemySkills() {
    }

    public static void init() {
    }

    static void say(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text), true);
    }

    private static ResourceLocation rid(String path) {
        return ResourceLocation.fromNamespaceAndPath("renatus", path);
    }

    private static boolean needTable(ServerPlayer player) {
        if (Alchemy.atTable(player)) {
            return true;
        }
        say(player, "錬金台を見て（そばで）使ってください");
        return false;
    }

    // =====================================================================
    // 根本・分解
    // =====================================================================

    /** 灰化：手の物を、その場で灰にしてひとつまみの本質を取り出す（2割5分。錬金台はいらない） */
    public static final Skill ASHEN = Skills.registerSkill(new Skill(Skills.id("ashen"), 2, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ItemStack main = player.getMainHandItem();
            if (main.isEmpty()) {
                say(player, "灰にする物を利き手に持ってください");
                return false;
            }
            boolean ok = Alchemy.decompose(player, main, 0.25, false);
            if (ok) {
                player.serverLevel().sendParticles(ParticleTypes.ASH, player.getX(), player.getY() + 1.2, player.getZ(), 20, 0.3, 0.3, 0.3, 0.02);
                player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.FIRECHARGE_USE, SoundSource.PLAYERS, 0.4f, 1.6f);
            }
            return ok;
        }
    });

    /** 分解：錬金台で、手の物を本質に分ける（右クリックと同じ） */
    public static final Skill DECOMPOSE = Skills.registerSkill(new Skill(Skills.id("decompose"), 0, 4, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (!needTable(player)) {
                return false;
            }
            ItemStack main = player.getMainHandItem();
            if (main.isEmpty()) {
                Alchemy.showMenu(player);
                return true;
            }
            return Alchemy.decompose(player, main, 1.0, true);
        }
    });

    /** 抽出：欲しい本質1つだけ（しゃがみながら右クリックと同じ） */
    public static final Skill EXTRACT = Skills.registerSkill(new Skill(Skills.id("extract"), 0, 4, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (!needTable(player)) {
                return false;
            }
            ItemStack main = player.getMainHandItem();
            if (main.isEmpty()) {
                say(player, "抽出する物を利き手に持ってください（反対の手の本質で種類を選べる）");
                return false;
            }
            return Alchemy.extract(player, main);
        }
    });

    public static final Skill CATALYST = Skills.registerSkill(new Skill(Skills.id("catalyst"), 0, 10, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            return Alchemy.makeCatalyst(player);
        }
    });

    /** 純粋な本質：錬金台のボタンを出す */
    public static final Skill PURE = Skills.registerSkill(new Skill(Skills.id("pure_essence"), 0, 10, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (!needTable(player)) {
                return false;
            }
            Alchemy.showMenu(player);
            return true;
        }
    });

    // =====================================================================
    // 変成
    // =====================================================================

    private static Skill menuSkill(String id) {
        return Skills.registerSkill(new Skill(Skills.id(id), 0, 10, false) {
            @Override
            public boolean activate(ServerPlayer player) {
                if (!needTable(player)) {
                    return false;
                }
                Alchemy.showMenu(player);
                return true;
            }
        });
    }

    public static final Skill TRANSMUTE = menuSkill("transmute");
    public static final Skill SUPREME = menuSkill("supreme_transmute");
    public static final Skill FUSION = menuSkill("fusion");

    public static final Skill QUALITY_SHIFT = Skills.registerSkill(new Skill(Skills.id("quality_shift"), 0, 10, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            return Alchemy.refine(player);
        }
    });

    /** 場の変成で変えてよいブロック（自然の石や土のなかまだけ） */
    private static final Set<Block> FIELD_BLOCKS = Set.of(Blocks.STONE, Blocks.COBBLESTONE, Blocks.DIRT, Blocks.COARSE_DIRT,
            Blocks.SAND, Blocks.RED_SAND, Blocks.GRAVEL, Blocks.GLASS, Blocks.SANDSTONE, Blocks.CLAY, Blocks.MUD, Blocks.ANDESITE,
            Blocks.DIORITE, Blocks.GRANITE, Blocks.DEEPSLATE, Blocks.COBBLED_DEEPSLATE, Blocks.TUFF, Blocks.CALCITE, Blocks.NETHERRACK,
            Blocks.MOSS_BLOCK, Blocks.PACKED_MUD, Blocks.TERRACOTTA, Blocks.SMOOTH_STONE, Blocks.STONE_BRICKS);

    /**
     * 場の変成：見ているブロックと同じ種類の、周り（半径2）のブロックを、利き手に持ったブロックに変える。
     * 1つにつき石の本質1。自然の石や土のなかまどうしだけ。土地を守るModが止められるように、1つずつ「壊す」知らせを出す
     */
    public static final Skill FIELD = Skills.registerSkill(new Skill(Skills.id("field_transmute"), 6, 100, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            ItemStack main = player.getMainHandItem();
            if (!(main.getItem() instanceof BlockItem bi) || !FIELD_BLOCKS.contains(bi.getBlock())) {
                say(player, "変えたい先のブロック（石・土・砂・ガラスなど）を利き手に持ち、変えたいブロックを見て使う");
                return false;
            }
            Vec3 eye = player.getEyePosition();
            BlockHitResult hit = player.level().clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(8)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.BLOCK) {
                say(player, "変えたいブロックを見てください");
                return false;
            }
            ServerLevel level = player.serverLevel();
            BlockState from = level.getBlockState(hit.getBlockPos());
            Block to = bi.getBlock();
            if (!FIELD_BLOCKS.contains(from.getBlock()) || from.getBlock() == to) {
                say(player, "そのブロックは場の変成では変えられない");
                return false;
            }
            int radius = 2;
            int changed = 0;
            int budget = Alchemy.count(player, Essence.STONE);
            if (player.getAbilities().instabuild) {
                budget = Integer.MAX_VALUE;
            }
            for (BlockPos pos : BlockPos.betweenClosed(hit.getBlockPos().offset(-radius, -radius, -radius), hit.getBlockPos().offset(radius, radius, radius))) {
                if (changed >= budget) {
                    break;
                }
                BlockState state = level.getBlockState(pos);
                if (state.getBlock() != from.getBlock() || !level.mayInteract(player, pos)
                        || level.getServer().isUnderSpawnProtection(level, pos, player)) {
                    continue;
                }
                BlockEvent.BreakEvent event = new BlockEvent.BreakEvent(level, pos.immutable(), state, player);
                NeoForge.EVENT_BUS.post(event);
                if (event.isCanceled()) {
                    continue;
                }
                level.setBlock(pos, to.defaultBlockState(), Block.UPDATE_ALL);
                level.sendParticles(ParticleTypes.WITCH, pos.getX() + 0.5, pos.getY() + 0.8, pos.getZ() + 0.5, 2, 0.3, 0.2, 0.3, 0);
                changed++;
            }
            if (changed == 0) {
                say(player, budget <= 0 ? "石の本質がいる（1つにつき1）" : "変えられるブロックがなかった");
                return false;
            }
            if (!Alchemy.returns(player)) {
                Alchemy.take(player, Essence.STONE, Math.min(changed, Alchemy.count(player, Essence.STONE)), false);
            }
            level.playSound(null, hit.getBlockPos(), SoundEvents.ILLUSIONER_CAST_SPELL, SoundSource.PLAYERS, 0.7f, 1.4f);
            say(player, "場の変成：" + changed + "ブロックを変えた");
            ProficiencyEvents.onWork(player, "alchemy.field", new ItemStack(to, 1), Math.min(3.0, 0.8 + changed / 20.0));
            return true;
        }
    });

    // =====================================================================
    // 新素材
    // =====================================================================

    private static Skill recipeSkill(String id, String recipe) {
        return Skills.registerSkill(new Skill(Skills.id(id), 0, 10, false) {
            @Override
            public boolean activate(ServerPlayer player) {
                return Alchemy.transmute(player, rid(recipe), 1);
            }
        });
    }

    public static final Skill CLOTH = recipeSkill("alchemic_cloth", "alchemic_cloth");
    public static final Skill ARTIFICIAL_STONE = recipeSkill("artificial_stone", "artificial_stone");
    public static final Skill PHANTOM_METAL = recipeSkill("phantom_metal", "phantom_metal");

    // =====================================================================
    // 錬成生命
    // =====================================================================

    /** 利き手の素材から体の素材を決める（土くれ以外は「器の素材」がいる） */
    private static AlchemyGolem.Body bodyOf(ServerPlayer player, ItemStack stack) {
        if (stack.is(Items.CLAY_BALL)) {
            return AlchemyGolem.Body.CLAY;
        }
        if (!Perks.alchemist(player, "vessel_material")) {
            return null;
        }
        if (stack.is(Tags.Items.COBBLESTONES) || stack.is(Items.STONE)) {
            return AlchemyGolem.Body.STONE;
        }
        if (stack.is(Items.IRON_INGOT)) {
            return AlchemyGolem.Body.IRON;
        }
        if (stack.is(ItemTags.LOGS)) {
            return AlchemyGolem.Body.WOOD;
        }
        return null;
    }

    private static int materialCount(AlchemyGolem.Body body) {
        return switch (body) {
            case CLAY, WOOD -> 8;
            case STONE -> 16;
            case IRON -> 6;
        };
    }

    public static List<AlchemyGolem> golems(ServerPlayer player) {
        List<AlchemyGolem> list = new java.util.ArrayList<>();
        player.serverLevel().getEntities(AlchemyItems.GOLEM.get(), g -> g.isAlive() && player.getUUID().equals(g.getOwnerUUID()))
                .forEach(e -> list.add((AlchemyGolem) e));
        return list;
    }

    private static boolean create(ServerPlayer player, AlchemyGolem.Size size) {
        ItemStack main = player.getMainHandItem();
        AlchemyGolem.Body body = bodyOf(player, main);
        if (body == null) {
            say(player, Perks.alchemist(player, "vessel_material")
                    ? "体の素材を利き手に持つ（粘土玉・丸石・鉄インゴット・原木）"
                    : "体の素材として、粘土玉を利き手に持つ（器の素材のマスで、丸石・鉄・原木も使える）");
            return false;
        }
        int mult = switch (size) {
            case WORKER -> 1;
            case FIGHTER -> 2;
            case GREAT -> 4;
        };
        int need = materialCount(body) * mult;
        if (main.getCount() < need && !player.getAbilities().instabuild) {
            say(player, body.label + "の体には、" + main.getHoverName().getString() + "が" + need + "いる");
            return false;
        }
        int life = switch (size) {
            case WORKER -> 4;
            case FIGHTER -> 6;
            case GREAT -> 12;
        };
        int mana = switch (size) {
            case WORKER -> 0;
            case FIGHTER -> 2;
            case GREAT -> 4;
        };
        Essence pure = body == AlchemyGolem.Body.IRON ? Essence.METAL : Essence.STONE;
        if (Alchemy.count(player, Essence.LIFE) < life || Alchemy.count(player, Essence.MANA) < mana
                || (size == AlchemyGolem.Size.GREAT && Alchemy.count(player, pure, true) < 1 && !player.getAbilities().instabuild)) {
            if (!player.getAbilities().instabuild) {
                say(player, "生命の本質" + life + (mana > 0 ? "・魔素の本質" + mana : "")
                        + (size == AlchemyGolem.Size.GREAT ? "・純粋な" + pure.label + "の本質1" : "") + "がいる");
                return false;
            }
        }
        List<AlchemyGolem> mine = golems(player);
        long greats = mine.stream().filter(g -> g.size() == AlchemyGolem.Size.GREAT).count();
        long others = mine.size() - greats;
        int cap = Perks.alchemist(player, "sturdy_vessel") ? 3 : 2;
        if (size == AlchemyGolem.Size.GREAT ? greats >= 1 : others >= cap) {
            say(player, size == AlchemyGolem.Size.GREAT ? "大いなる器は1体まで" : "錬成生命は" + cap + "体まで（命じでしゃがむと、近くの1体を土に還せる）");
            return false;
        }
        if (!player.getAbilities().instabuild) {
            main.shrink(need);
            Alchemy.take(player, Essence.LIFE, life, false);
            Alchemy.take(player, Essence.MANA, mana, false);
            if (size == AlchemyGolem.Size.GREAT) {
                Alchemy.take(player, pure, 1, true);
            }
        }
        AlchemyGolem golem = AlchemyItems.GOLEM.get().create(player.serverLevel());
        if (golem == null) {
            return false;
        }
        Vec3 at = player.position().add(player.getLookAngle().multiply(1, 0, 1).normalize().scale(1.5));
        golem.moveTo(at.x, player.getY(), at.z, player.getYRot() + 180, 0);
        golem.setup(player, body, size);
        player.serverLevel().addFreshEntity(golem);
        player.serverLevel().sendParticles(ParticleTypes.WITCH, at.x, player.getY() + 0.8, at.z, 30, 0.4, 0.6, 0.4, 0.05);
        player.serverLevel().playSound(null, golem.blockPosition(), SoundEvents.IRON_GOLEM_REPAIR, SoundSource.PLAYERS, 0.8f, 1.2f);
        say(player, body.label + "の" + size.label + "が目を覚ました" + (Perks.alchemist(player, "sturdy_vessel") ? "" : "（20分で崩れる）"));
        ProficiencyEvents.onWork(player, "alchemy.golem", new ItemStack(AlchemyItems.CATALYST.get()), 1.5 + size.ordinal());
        return true;
    }

    public static final Skill CREATE_GOLEM = Skills.registerSkill(new Skill(Skills.id("create_golem"), 4, 100, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            return create(player, AlchemyGolem.Size.WORKER);
        }
    });

    public static final Skill BATTLE_GOLEM = Skills.registerSkill(new Skill(Skills.id("battle_golem"), 8, 400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            return create(player, AlchemyGolem.Size.FIGHTER);
        }
    });

    public static final Skill GREAT_GOLEM = Skills.registerSkill(new Skill(Skills.id("great_golem"), 20, 2400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            return create(player, AlchemyGolem.Size.GREAT);
        }
    });

    /** 見ている生き物（錬成生命を除く） */
    private static LivingEntity aimed(ServerPlayer player, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(range));
        BlockHitResult block = player.level().clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        double reach = block.getType() == HitResult.Type.MISS ? range : block.getLocation().distanceTo(eye);
        LivingEntity best = null;
        double bestD = Double.MAX_VALUE;
        AABB box = player.getBoundingBox().expandTowards(player.getLookAngle().scale(reach)).inflate(1);
        for (LivingEntity e : player.serverLevel().getEntitiesOfClass(LivingEntity.class, box, e -> e != player && e.isAlive() && !(e instanceof AlchemyGolem))) {
            var clip = e.getBoundingBox().inflate(0.3).clip(eye, eye.add(player.getLookAngle().scale(reach)));
            if (clip.isPresent()) {
                double d = clip.get().distanceTo(eye);
                if (d < bestD) {
                    bestD = d;
                    best = e;
                }
            }
        }
        return best;
    }

    /**
     * 命じ：見ている敵を攻めさせる／見ている箱に運ばせる／見ている畑で働かせる／見ている場所を守らせる。
     * しゃがんで使うと「ついてこい」。しゃがんで錬成生命を見て使うと、その1体を土に還す
     */
    public static final Skill COMMAND = Skills.registerSkill(new Skill(Skills.id("command_golems"), 0, 10, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            List<AlchemyGolem> list = golems(player);
            if (list.isEmpty()) {
                say(player, "錬成生命がいない");
                return false;
            }
            if (player.isShiftKeyDown()) {
                Vec3 eye = player.getEyePosition();
                AABB box = player.getBoundingBox().expandTowards(player.getLookAngle().scale(6)).inflate(1);
                for (AlchemyGolem g : list) {
                    if (g.getBoundingBox().intersects(box) && g.getBoundingBox().inflate(0.3).clip(eye, eye.add(player.getLookAngle().scale(6))).isPresent()) {
                        g.discard();
                        player.serverLevel().sendParticles(ParticleTypes.POOF, g.getX(), g.getY() + 0.5, g.getZ(), 20, 0.3, 0.4, 0.3, 0.02);
                        say(player, "錬成生命を土に還した");
                        return true;
                    }
                }
                list.forEach(g -> {
                    g.mode = AlchemyGolem.Mode.FOLLOW;
                    g.commandTarget = null;
                    g.setTarget(null);
                });
                say(player, "錬成生命に「ついてこい」");
                return true;
            }
            LivingEntity target = aimed(player, 24);
            if (target != null && Targets.isEnemy(player, target)) {
                list.forEach(g -> {
                    if (g.canFight()) {
                        g.mode = AlchemyGolem.Mode.ATTACK;
                        g.commandTarget = target.getUUID();
                    }
                });
                say(player, list.stream().anyMatch(AlchemyGolem::canFight) ? "錬成生命に「あの敵を攻めろ」" : "小さな手伝いは戦えない（戦う器がいる）");
                PacketDistributor.sendToPlayer(player, new HunterPayloads.Highlight(target.getId(), ChatFormatting.GRAY.getId(), 40));
                return true;
            }
            Vec3 eye = player.getEyePosition();
            BlockHitResult hit = player.level().clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(24)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.BLOCK) {
                say(player, "敵か場所を見て使う（しゃがむと「ついてこい」）");
                return false;
            }
            BlockPos pos = hit.getBlockPos();
            BlockState state = player.level().getBlockState(pos);
            if (player.level().getBlockEntity(pos) instanceof Container) {
                list.forEach(g -> g.chestPos = pos.immutable());
                say(player, "錬成生命に「拾った物はこの箱へ」");
                return true;
            }
            if (state.getBlock() instanceof CropBlock || player.level().getBlockState(pos.above()).getBlock() instanceof CropBlock) {
                BlockPos at = state.getBlock() instanceof CropBlock ? pos : pos.above();
                int n = 0;
                for (AlchemyGolem g : list) {
                    if (g.size() == AlchemyGolem.Size.WORKER) {
                        g.mode = AlchemyGolem.Mode.WORK;
                        g.workPos = at.immutable();
                        n++;
                    }
                }
                say(player, n > 0 ? "小さな手伝いに「この畑で収穫を」（箱を見て命じると、そこへ運ぶ）" : "畑で働けるのは小さな手伝いだけ");
                return n > 0;
            }
            BlockPos guard = pos.above();
            list.forEach(g -> {
                g.mode = AlchemyGolem.Mode.GUARD;
                g.guardPos = guard.immutable();
                g.commandTarget = null;
            });
            say(player, "錬成生命に「ここを守れ」");
            return true;
        }
    });
}
