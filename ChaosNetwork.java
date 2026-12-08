package com.example.chaosmod;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

public final class ChaosNetwork {

    private static final String PROTOCOL = "1";

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("chaosmod", "main"),
            () -> PROTOCOL,
            PROTOCOL::equals,
            PROTOCOL::equals);

    private ChaosNetwork() {
    }

    public static void register() {
        CHANNEL.registerMessage(0, HudPacket.class, HudPacket::encode, HudPacket::decode, HudPacket::handle);
    }
}
