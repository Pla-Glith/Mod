package com.example.chaosmod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.List;

/** HUD в левом верхнем углу: таймер до следующего события и список активных событий. */
@Mod.EventBusSubscriber(modid = "chaosmod", bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientHud {

    private ClientHud() {
    }

    @SubscribeEvent
    public static void onRegisterOverlays(RegisterGuiOverlaysEvent event) {
        event.registerAboveAll("chaos_hud",
                (gui, graphics, partialTick, width, height) -> render(gui.getMinecraft(), graphics));
    }

    private static String fmt(int ticks) {
        int sec = (ticks + 19) / 20;
        return String.format("%d:%02d", sec / 60, sec % 60);
    }

    private static void render(Minecraft mc, GuiGraphics g) {
        if (mc.options.hideGui || mc.player == null || HudState.receivedMs == 0) {
            return;
        }
        // нет свежих пакетов (вышли с сервера, пауза и т.п.) - ничего не показываем
        if (System.currentTimeMillis() - HudState.receivedMs > 3000) {
            return;
        }

        int elapsed = HudState.elapsedTicks();
        int left = HudState.paused ? HudState.ticksLeft : Math.max(0, HudState.ticksLeft - elapsed);

        List<String> lines = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();

        lines.add(HudState.paused
                ? "Таймер на паузе: " + fmt(left)
                : "Следующее событие: " + fmt(left));
        colors.add(0xFFFF55);

        for (HudPacket.Entry e : HudState.entries) {
            int rem = e.ticks() - elapsed;
            if (rem <= 0) {
                continue;
            }
            lines.add("- " + e.label() + " (" + fmt(rem) + ")");
            colors.add(0x55FFFF);
        }

        Font font = mc.font;
        int x = 6;
        int y = 6;
        int lineHeight = 11;
        int maxWidth = 0;
        for (String line : lines) {
            maxWidth = Math.max(maxWidth, font.width(line));
        }

        g.fill(x - 3, y - 3, x + maxWidth + 3, y + lines.size() * lineHeight + 1, 0x66000000);
        for (int i = 0; i < lines.size(); i++) {
            g.drawString(font, lines.get(i), x, y + i * lineHeight, colors.get(i), true);
        }
    }
}
