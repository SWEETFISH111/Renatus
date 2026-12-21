package io.github.seel110.client;

import io.github.seel110.ailment.Ailments;
import io.github.seel110.medicine.Knowledges;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.villager.ClinicPayloads;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 診療所の画面（村人の医者を右クリック）。
 * 上：医者の腕と「診察を受ける」。診察のあとは、かかっている不調ごとに治療の選択肢が並ぶ。
 */
public class ClinicScreen extends Screen {

    private ClinicPayloads.Open data;
    private int scroll;

    private static final int ROW = 46;

    public ClinicScreen(ClinicPayloads.Open data) {
        super(Component.literal("診療所"));
        this.data = data;
    }

    public void update(ClinicPayloads.Open data) {
        this.data = data;
        rebuildWidgets();
    }

    private int left() {
        return width / 2 - 150;
    }

    private int listTop() {
        return 70;
    }

    private int visibleRows() {
        return Math.max(1, (height - listTop() - 30) / ROW);
    }

    private static Component kindName(String kind) {
        return Component.literal(switch (kind) {
            case "first_aid" -> "応急処置";
            case "treat" -> "治療";
            case "restore" -> "器の修復";
            default -> kind;
        });
    }

    private static Component kindNote(String kind) {
        return Component.literal(switch (kind) {
            case "first_aid" -> "手早く済ませる。病気には強い薬で抑え込むので、副作用が出ることがある";
            case "treat" -> "薬草から薬を煎じる。副作用はない。どの草が効くのか教えてもらえる";
            case "restore" -> "壊れた器を元に戻す。達人の医者にしかできない";
            default -> "";
        });
    }

    @Override
    protected void init() {
        int x = left();
        addRenderableWidget(Button.builder(Component.literal("閉じる"), b -> onClose()).bounds(x + 230, height - 26, 70, 20).build());
        if (!data.diagnosed()) {
            Button diagnose = Button.builder(Component.literal("診察を受ける（エメラルド " + data.diagnoseCost() + "）"),
                    b -> PacketDistributor.sendToServer(new ClinicPayloads.Action(data.villager(), "", 0)))
                    .bounds(x, 44, 200, 20).build();
            diagnose.active = data.emeraldsOk();
            if (!data.emeraldsOk()) {
                diagnose.setTooltip(Tooltip.create(Component.literal("エメラルドが足りない")));
            }
            addRenderableWidget(diagnose);
            return;
        }
        int y = listTop();
        int end = Math.min(data.entries().size(), scroll + visibleRows());
        for (int i = scroll; i < end; i++) {
            ClinicPayloads.Entry entry = data.entries().get(i);
            int bx = x + 10;
            for (int o = 0; o < entry.options().size(); o++) {
                ClinicPayloads.Option option = entry.options().get(o);
                int index = o;
                MutableComponent label = kindName(option.kind()).copy().append("  ◆" + option.emeralds());
                Button button = Button.builder(label, b -> PacketDistributor.sendToServer(
                        new ClinicPayloads.Action(data.villager(), entry.ailment().toString(), index)))
                        .bounds(bx, y + 14, 92, 20).build();
                button.active = option.problem().isEmpty();
                MutableComponent tip = kindName(option.kind()).copy().withStyle(ChatFormatting.GOLD).append("\n")
                        .append(kindNote(option.kind()).copy().withStyle(ChatFormatting.GRAY)).append("\n\n")
                        .append("エメラルド " + option.emeralds());
                for (ItemStack stack : option.materials()) {
                    tip.append("\n").append(stack.getHoverName()).append(" ×" + stack.getCount());
                }
                if (option.problem().equals("skill")) {
                    tip.append(Component.literal("\n\nこの医者の腕では難しいようだ").withStyle(ChatFormatting.RED));
                } else if (option.problem().equals("materials")) {
                    tip.append(Component.literal("\n\nエメラルドか素材が足りない").withStyle(ChatFormatting.RED));
                }
                button.setTooltip(Tooltip.create(tip));
                addRenderableWidget(button);
                bx += 96;
            }
            y += ROW;
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int max = Math.max(0, data.entries().size() - visibleRows());
        int next = Math.max(0, Math.min(max, scroll - (int) Math.signum(scrollY)));
        if (next != scroll) {
            scroll = next;
            rebuildWidgets();
        }
        return true;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        int x = left();
        graphics.fill(x - 8, 8, x + 308, height - 32, 0xC0182018);
        graphics.drawString(font, Component.literal("診療所　医者（").append(Component.translatable("merchant.level." + data.level()))
                .append("）"), x, 16, 0xFFE8D8B0);
        if (!data.diagnosed()) {
            graphics.drawString(font, Component.literal("まずは診てもらおう。病名が分かり、手帳にも書き込まれる"), x, 30, 0xFFB0B0B0);
            return;
        }
        graphics.drawString(font, Component.literal("診察の結果　（ボタンに触れると中身が見える）"), x, 30, 0xFFB0B0B0);
        if (data.entries().isEmpty()) {
            graphics.drawString(font, Component.literal("「どこも悪くないようだね」"), x, listTop(), 0xFFA0A0A0);
            return;
        }
        var registry = minecraft.player.registryAccess().registry(RenatusRegistries.AILMENT);
        var knowledge = Knowledges.get(minecraft.player);
        int y = listTop();
        int end = Math.min(data.entries().size(), scroll + visibleRows());
        for (int i = scroll; i < end; i++) {
            ClinicPayloads.Entry entry = data.entries().get(i);
            var def = registry.flatMap(r -> r.getOptional(entry.ailment()));
            if (def.isPresent()) {
                graphics.drawString(font, Component.literal("・").append(Ailments.display(knowledge, entry.ailment(), def.get())),
                        x, y, def.get().category().color);
            }
            if (entry.options().isEmpty()) {
                graphics.drawString(font, Component.literal("「これは私の手には負えない……」"), x + 10, y + 18, 0xFF909090);
            }
            y += ROW;
        }
        if (data.entries().size() > visibleRows()) {
            graphics.drawString(font, Component.literal("ホイールでスクロール"), x, height - 24, 0xFF808080);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
