package com.example.chaosmod;

import java.util.List;

/** Состояние HUD на клиенте (последний полученный пакет). Без клиентских импортов. */
public final class HudState {

    public static int ticksLeft;
    public static boolean paused;
    public static List<HudPacket.Entry> entries = List.of();
    public static long receivedMs = 0;

    private HudState() {
    }

    public static void update(HudPacket packet) {
        ticksLeft = packet.ticksLeft();
        paused = packet.paused();
        entries = packet.entries();
        receivedMs = System.currentTimeMillis();
    }

    /** Сколько тиков прошло с момента последнего пакета (для плавного отсчёта). */
    public static int elapsedTicks() {
        return (int) ((System.currentTimeMillis() - receivedMs) / 50);
    }
}
