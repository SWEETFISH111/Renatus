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

    /** 手帳（知識）。普通の死亡ではそのまま残る（魂を失ったときの扱いは段階3で作る） */
    public static final Supplier<AttachmentType<io.github.seel110.medicine.Knowledge>> KNOWLEDGE =
            ATTACHMENT_TYPES.register("knowledge", () -> AttachmentType
                    .builder(() -> io.github.seel110.medicine.Knowledge.EMPTY)
                    .serialize(io.github.seel110.medicine.Knowledge.CODEC)
                    .copyOnDeath()
                    .build());
}
