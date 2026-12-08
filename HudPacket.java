package com.example.chaosmod;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Пакет сервер -> клиент: таймер до следующего события и список активных событий для HUD. */
public record HudPacket(int ticksLeft, boolean paused, List<Entry> entries) {

    public record Entry(String label, int ticks) {
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(ticksLeft);
        buf.writeBoolean(paused);
        buf.writeVarInt(entries.size());
        for (Entry e : entries) {
            buf.writeUtf(e.label());
            buf.writeVarInt(e.ticks());
        }
    }

    public static HudPacket decode(FriendlyByteBuf buf) {
        int ticksLeft = buf.readVarInt();
        boolean paused = buf.readBoolean();
        int size = buf.readVarInt();
        List<Entry> list = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            list.add(new Entry(buf.readUtf(), buf.readVarInt()));
        }
        return new HudPacket(ticksLeft, paused, list);
    }

    public static void handle(HudPacket msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> HudState.update(msg));
        ctx.get().setPacketHandled(true);
    }
}
