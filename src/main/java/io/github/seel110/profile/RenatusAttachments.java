package io.github.seel110.profile;

import io.github.seel110.Renatus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.util.function.Supplier;

/**
 * プレイヤーなどに持たせるデータ（Data Attachment）の登録。
 */
public class RenatusAttachments {

    public static final DeferredRegister<AttachmentType<?>> ATTACHMENT_TYPES =
            DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, Renatus.MODID);

    /**
     * プレイヤーのRenatusデータ。
     * copyOnDeath()：普通の死亡ではすべて引き継ぐ。転生のときだけ PlayerProfile#reincarnate で肉体を消す。
     */
    public static final Supplier<AttachmentType<PlayerProfile>> PROFILE =
            ATTACHMENT_TYPES.register("profile", () -> AttachmentType
                    .builder(() -> PlayerProfile.EMPTY)
                    .serialize(PlayerProfile.CODEC)
                    .copyOnDeath()
                    .build());

    /** 進化まわりの肉体側のデータ（持ち越したステータス・選んだもの。転生で消える。race/EvoBody） */
    public static final Supplier<AttachmentType<io.github.seel110.race.EvoBody>> EVO_BODY =
            ATTACHMENT_TYPES.register("evo_body", () -> AttachmentType
                    .builder(() -> io.github.seel110.race.EvoBody.EMPTY)
                    .serialize(io.github.seel110.race.EvoBody.CODEC)
                    .copyOnDeath()
                    .build());

    /** 手帳（知識）。普通の死亡ではそのまま残る（魂を失ったときの扱いは段階3で作る） */
    public static final Supplier<AttachmentType<io.github.seel110.medicine.Knowledge>> KNOWLEDGE =
            ATTACHMENT_TYPES.register("knowledge", () -> AttachmentType
                    .builder(() -> io.github.seel110.medicine.Knowledge.EMPTY)
                    .serialize(io.github.seel110.medicine.Knowledge.CODEC)
                    .copyOnDeath()
                    .build());

    /** 死にまつわる状態（転生の予約・魂を失ったか）。普通の死亡では引き継ぐ */
    public static final Supplier<AttachmentType<io.github.seel110.death.DeathState>> DEATH_STATE =
            ATTACHMENT_TYPES.register("death_state", () -> AttachmentType
                    .builder(() -> io.github.seel110.death.DeathState.EMPTY)
                    .serialize(io.github.seel110.death.DeathState.CODEC)
                    .copyOnDeath()
                    .build());

    /** 呪印（呪詛師の呪い。死ぬと消える。curse/CurseMarks） */
    public static final Supplier<AttachmentType<java.util.List<io.github.seel110.curse.CurseMarks.Mark>>> CURSES =
            ATTACHMENT_TYPES.register("curses", () -> AttachmentType
                    .<java.util.List<io.github.seel110.curse.CurseMarks.Mark>>builder(() -> java.util.List.of())
                    .serialize(io.github.seel110.curse.CurseMarks.LIST_CODEC)
                    .build());

    /** 増強薬による体への負担（数値は見せない。時間とともに抜けていく。死ぬと消える） */
    public static final Supplier<AttachmentType<Double>> BURDEN =
            ATTACHMENT_TYPES.register("burden", () -> AttachmentType
                    .builder(() -> 0.0)
                    .serialize(com.mojang.serialization.Codec.DOUBLE)
                    .build());

    /** 契約した精霊（精霊術師。魂に残るので、死んでも転生しても残る。spirit/SpiritPacts） */
    public static final Supplier<AttachmentType<java.util.List<io.github.seel110.spirit.SpiritPacts.Pact>>> SPIRIT_PACTS =
            ATTACHMENT_TYPES.register("spirit_pacts", () -> AttachmentType
                    .<java.util.List<io.github.seel110.spirit.SpiritPacts.Pact>>builder(() -> java.util.List.of())
                    .serialize(io.github.seel110.spirit.SpiritPacts.LIST_CODEC)
                    .copyOnDeath()
                    .build());

    /** 能力の上限の割合（自分で選ぶ。0＝素の値、1＝いちばんの値。魂に残る。stats/StatLimits） */
    public static final Supplier<AttachmentType<java.util.Map<String, Double>>> LIMITS =
            ATTACHMENT_TYPES.register("limits", () -> AttachmentType
                    .<java.util.Map<String, Double>>builder(() -> java.util.Map.of())
                    .serialize(io.github.seel110.stats.StatLimits.CODEC)
                    .copyOnDeath()
                    .build());
}
