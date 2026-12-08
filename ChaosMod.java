package com.example.chaosmod;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

@Mod("chaosmod")
public class ChaosMod {

    private static final Random RNG = new Random();
    private static final int SEC = 20;

    @FunctionalInterface
    private interface ChaosEvent {
        void run(ServerPlayer player, ServerLevel level);
    }

    /** title - название для HUD, hudSeconds - сколько секунд событие висит в HUD, global - не привязано к игроку. */
    private record EventDef(String title, int hudSeconds, boolean global, ChaosEvent action) {
    }

    private record HudEntry(String label, long until) {
    }

    private final Map<String, EventDef> events = new LinkedHashMap<>();
    private final List<HudEntry> hud = new ArrayList<>();
    private final Map<UUID, Long> noBreakUntil = new HashMap<>();
    private final Map<UUID, ItemStack> craftAssigned = new HashMap<>();
    private List<Item> allItems;

    private long now = 0; // свой счётчик тиков сервера
    private boolean dropsOn = false;
    private long dropsUntil = 0;
    private boolean craftsOn = false;
    private long craftsUntil = 0;

    private int minDelay = 30 * SEC; // интервал между событиями
    private int maxDelay = 60 * SEC;
    private boolean paused = false;
    private int ticksLeft = nextDelay();

    public ChaosMod() {
        ChaosNetwork.register();
        registerEvents();
        MinecraftForge.EVENT_BUS.register(this);
    }

    private int nextDelay() {
        return minDelay + RNG.nextInt(maxDelay - minDelay + 1);
    }

    // ---------------------------------------------------------------- запуск событий и HUD

    private void runEvent(EventDef def, ServerPlayer p) {
        def.action().run(p, p.serverLevel());

        String label = def.global() ? def.title() : def.title() + " - " + p.getGameProfile().getName();
        hud.removeIf(e -> e.label().equals(label));
        hud.add(0, new HudEntry(label, now + (long) def.hudSeconds() * SEC));
        while (hud.size() > 6) {
            hud.remove(hud.size() - 1);
        }
        syncHud();
    }

    private void syncHud() {
        List<HudPacket.Entry> list = new ArrayList<>();
        for (HudEntry e : hud) {
            list.add(new HudPacket.Entry(e.label(), (int) Math.max(0, e.until() - now)));
        }
        ChaosNetwork.CHANNEL.send(PacketDistributor.ALL.noArg(), new HudPacket(ticksLeft, paused, list));
    }

    // ---------------------------------------------------------------- блоки

    @SubscribeEvent
    public void onBlockBreak(BlockEvent.BreakEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        var player = event.getPlayer();
        if (player.isCreative()) {
            return;
        }

        // временное событие "нельзя ломать блоки"
        Long until = noBreakUntil.get(player.getUUID());
        if (until != null) {
            if (now < until) {
                event.setCanceled(true);
                return;
            }
            noBreakUntil.remove(player.getUUID());
        }

        // режим случайных дропов (60 секунд)
        if (!dropsOn) {
            return;
        }
        BlockPos pos = event.getPos();
        event.setCanceled(true);
        level.destroyBlock(pos, false); // ломаем без обычного дропа
        Block.popResource(level, pos, randomStack());
        player.getMainHandItem().hurtAndBreak(1, player, p -> p.broadcastBreakEvent(InteractionHand.MAIN_HAND));
    }

    // ---------------------------------------------------------------- тик

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        now++;
        MinecraftServer server = event.getServer();
        List<ServerPlayer> players = server.getPlayerList().getPlayers();

        if (dropsOn && now >= dropsUntil) {
            dropsOn = false;
            broadcast(server, "Режим случайных дропов закончился.");
        }
        if (craftsOn && now >= craftsUntil) {
            craftsOn = false;
            broadcast(server, "Режим случайных крафтов закончился.");
            for (ServerPlayer p : players) {
                resetCraftResult(p);
            }
        }
        if (craftsOn) {
            for (ServerPlayer p : players) {
                randomizeCraftResult(p);
            }
        }

        hud.removeIf(e -> now >= e.until());

        if (!paused) {
            if (--ticksLeft <= 0) {
                ticksLeft = nextDelay();
                if (!players.isEmpty()) {
                    ServerPlayer victim = players.get(RNG.nextInt(players.size()));
                    List<EventDef> list = new ArrayList<>(events.values());
                    runEvent(list.get(RNG.nextInt(list.size())), victim);
                }
            }
        }

        if (now % 10 == 0) {
            syncHud();
        }
    }

    @SubscribeEvent
    public void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        craftAssigned.remove(event.getEntity().getUUID());
        noBreakUntil.remove(event.getEntity().getUUID());
    }

    // ---------------------------------------------------------------- крафт

    private static boolean isCraftMenu(AbstractContainerMenu menu) {
        return menu instanceof CraftingMenu || menu instanceof InventoryMenu;
    }

    /** Подменяет результат крафта (верстак и крафт 2x2) на случайный предмет. */
    private void randomizeCraftResult(ServerPlayer p) {
        AbstractContainerMenu menu = p.containerMenu;
        UUID id = p.getUUID();
        if (!isCraftMenu(menu)) {
            craftAssigned.remove(id);
            return;
        }
        Slot slot = menu.getSlot(0);
        if (!(slot instanceof ResultSlot)) {
            return;
        }
        ItemStack current = slot.getItem();
        if (current.isEmpty()) {
            craftAssigned.remove(id);
            return;
        }
        if (current == craftAssigned.get(id)) {
            return; // уже подменили
        }
        ItemStack random = randomStack();
        craftAssigned.put(id, random);
        slot.set(random);
    }

    /** После окончания режима возвращаем настоящий результат рецепта. */
    private void resetCraftResult(ServerPlayer p) {
        ItemStack assigned = craftAssigned.remove(p.getUUID());
        AbstractContainerMenu menu = p.containerMenu;
        if (assigned == null || !isCraftMenu(menu)) {
            return;
        }
        Slot result = menu.getSlot(0);
        if (result.getItem() == assigned) {
            result.set(ItemStack.EMPTY);
            menu.slotsChanged(menu.getSlot(1).container);
        }
    }

    // ---------------------------------------------------------------- команда

    @SubscribeEvent
    public void onCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("chaos")
                .requires(src -> src.hasPermission(2))
                .executes(ctx -> {
                    ctx.getSource().sendSuccess(
                            () -> Component.literal("Команды: next <сек>, timer, interval <мин> <макс>, pause, resume. "
                                    + "События: random, " + String.join(", ", events.keySet())), false);
                    return 1;
                })
                // /chaos next <секунды> - следующее происшествие через N секунд
                .then(Commands.literal("next")
                        .then(Commands.argument("seconds", IntegerArgumentType.integer(1, 3600))
                                .executes(ctx -> {
                                    int sec = IntegerArgumentType.getInteger(ctx, "seconds");
                                    ticksLeft = sec * SEC;
                                    paused = false;
                                    syncHud();
                                    ctx.getSource().sendSuccess(
                                            () -> Component.literal("Следующее происшествие через " + sec + " сек."), true);
                                    return 1;
                                })))
                // /chaos timer - сколько осталось до следующего
                .then(Commands.literal("timer")
                        .executes(ctx -> {
                            int left = (ticksLeft + SEC - 1) / SEC;
                            String text = paused
                                    ? "Таймер на паузе (осталось " + left + " сек.)"
                                    : "До следующего происшествия: " + left + " сек.";
                            ctx.getSource().sendSuccess(() -> Component.literal(text), false);
                            return 1;
                        }))
                // /chaos interval <мин> <макс> - интервал между событиями в секундах
                .then(Commands.literal("interval")
                        .then(Commands.argument("min", IntegerArgumentType.integer(1, 3600))
                                .then(Commands.argument("max", IntegerArgumentType.integer(1, 3600))
                                        .executes(ctx -> {
                                            int min = IntegerArgumentType.getInteger(ctx, "min");
                                            int max = IntegerArgumentType.getInteger(ctx, "max");
                                            if (min > max) {
                                                ctx.getSource().sendFailure(Component.literal("min не может быть больше max"));
                                                return 0;
                                            }
                                            minDelay = min * SEC;
                                            maxDelay = max * SEC;
                                            ticksLeft = nextDelay();
                                            syncHud();
                                            ctx.getSource().sendSuccess(
                                                    () -> Component.literal("Интервал: " + min + "-" + max + " сек."), true);
                                            return 1;
                                        }))))
                // /chaos pause, /chaos resume
                .then(Commands.literal("pause")
                        .executes(ctx -> {
                            paused = true;
                            syncHud();
                            ctx.getSource().sendSuccess(() -> Component.literal("Таймер остановлен."), true);
                            return 1;
                        }))
                .then(Commands.literal("resume")
                        .executes(ctx -> {
                            paused = false;
                            syncHud();
                            ctx.getSource().sendSuccess(() -> Component.literal("Таймер запущен."), true);
                            return 1;
                        }))
                .then(Commands.argument("event", StringArgumentType.word())
                        .suggests((ctx, builder) -> {
                            List<String> names = new ArrayList<>(events.keySet());
                            names.add("random");
                            return SharedSuggestionProvider.suggest(names, builder);
                        })
                        .executes(ctx -> {
                            String name = StringArgumentType.getString(ctx, "event");
                            EventDef ev;
                            if (name.equals("random")) {
                                List<EventDef> list = new ArrayList<>(events.values());
                                ev = list.get(RNG.nextInt(list.size()));
                            } else {
                                ev = events.get(name);
                            }
                            if (ev == null) {
                                ctx.getSource().sendFailure(Component.literal("Нет такого события"));
                                return 0;
                            }
                            runEvent(ev, ctx.getSource().getPlayerOrException());
                            return 1;
                        })));
    }

    // ---------------------------------------------------------------- утилиты

    private ItemStack randomStack() {
        if (allItems == null) {
            allItems = new ArrayList<>();
            for (Item item : ForgeRegistries.ITEMS.getValues()) {
                if (item != Items.AIR) {
                    allItems.add(item);
                }
            }
        }
        Item item = allItems.get(RNG.nextInt(allItems.size()));
        return new ItemStack(item, 1 + RNG.nextInt(Math.min(4, item.getMaxStackSize())));
    }

    private static void say(ServerPlayer p, String msg) {
        p.displayClientMessage(Component.literal(msg), true);
    }

    private static void broadcast(MinecraftServer server, String msg) {
        server.getPlayerList().broadcastSystemMessage(Component.literal("[Chaos] " + msg), false);
    }

    private static void effect(ServerPlayer p, MobEffect effect, int seconds, int amplifier) {
        p.addEffect(new MobEffectInstance(effect, seconds * SEC, amplifier));
    }

    private void def(String id, String title, int hudSeconds, boolean global, ChaosEvent action) {
        events.put(id, new EventDef(title, hudSeconds, global, action));
    }

    // ---------------------------------------------------------------- события

    private void registerEvents() {
        // ===== глобальные режимы на 60 секунд =====
        def("drops", "Случайные дропы", 60, true, (p, w) -> {
            dropsOn = true;
            dropsUntil = now + 60L * SEC;
            broadcast(p.server, "60 секунд: все блоки дропают случайные предметы!");
        });

        def("crafts", "Случайные крафты", 60, true, (p, w) -> {
            craftsOn = true;
            craftsUntil = now + 60L * SEC;
            broadcast(p.server, "60 секунд: все крафты дают случайные предметы!");
        });

        // ===== временные эффекты (сами заканчиваются) =====
        def("speed", "Ускорение", 30, false, (p, w) -> {
            say(p, "Ускорение на 30 секунд!");
            effect(p, MobEffects.MOVEMENT_SPEED, 30, 2);
            effect(p, MobEffects.JUMP, 30, 1);
        });

        def("moon", "Лунная гравитация", 45, false, (p, w) -> {
            say(p, "Лунная гравитация на 45 секунд!");
            effect(p, MobEffects.JUMP, 45, 4);
            effect(p, MobEffects.SLOW_FALLING, 45, 0);
        });

        def("invisible", "Невидимость", 30, false, (p, w) -> {
            say(p, "Невидимость на 30 секунд!");
            effect(p, MobEffects.INVISIBILITY, 30, 0);
        });

        def("blind", "Ослепление", 10, false, (p, w) -> {
            say(p, "Ослепление на 10 секунд!");
            effect(p, MobEffects.BLINDNESS, 10, 0);
        });

        def("freeze", "Заморозка", 8, false, (p, w) -> {
            say(p, "Заморозка на 8 секунд!");
            effect(p, MobEffects.MOVEMENT_SLOWDOWN, 8, 6);
        });

        def("drunk", "Пьяный режим", 20, false, (p, w) -> {
            say(p, "Тебя штормит 20 секунд...");
            effect(p, MobEffects.CONFUSION, 20, 0);
            effect(p, MobEffects.MOVEMENT_SPEED, 20, 1);
        });

        // ===== временный запрет на ломание блоков =====
        def("nobreak", "Нельзя ломать блоки", 20, false, (p, w) -> {
            say(p, "Нельзя ломать блоки 20 секунд!");
            noBreakUntil.put(p.getUUID(), now + 20L * SEC);
        });

        // ===== мгновенные события (в HUD висят 8 секунд) =====
        def("fly", "Запуск в небо", 8, false, (p, w) -> {
            say(p, "ПОЛЕТЕЛИ!");
            p.setDeltaMovement(0, 2.5, 0);
            p.hurtMarked = true;
        });

        def("lightning", "Молния", 8, false, (p, w) -> {
            say(p, "Бах!");
            LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(w);
            if (bolt != null) {
                bolt.moveTo(p.position());
                bolt.setVisualOnly(true); // только эффект, без урона
                w.addFreshEntity(bolt);
            }
        });

        def("teleport", "Телепорт", 8, false, (p, w) -> {
            say(p, "Телепорт в никуда!");
            int x = p.getBlockX() + RNG.nextInt(81) - 40;
            int z = p.getBlockZ() + RNG.nextInt(81) - 40;
            int y = w.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
            p.teleportTo(x + 0.5, y, z + 0.5);
        });

        def("gift", "Подарок", 8, false, (p, w) -> {
            say(p, "Подарок!");
            ItemStack gift = randomStack();
            if (!p.getInventory().add(gift)) {
                p.drop(gift, false);
            }
        });

        def("chickens", "Куриный дождь", 8, false, (p, w) -> {
            say(p, "Куриный дождь!");
            for (int i = 0; i < 12; i++) {
                BlockPos pos = p.blockPosition().offset(RNG.nextInt(7) - 3, 8 + RNG.nextInt(4), RNG.nextInt(7) - 3);
                EntityType.CHICKEN.spawn(w, pos, MobSpawnType.EVENT);
            }
        });

        def("shuffle", "Перемешанный инвентарь", 8, false, (p, w) -> {
            say(p, "Инвентарь перемешан!");
            List<ItemStack> copy = new ArrayList<>(p.getInventory().items);
            Collections.shuffle(copy);
            for (int i = 0; i < copy.size(); i++) {
                p.getInventory().items.set(i, copy.get(i));
            }
        });

        def("hunger", "Голод", 8, false, (p, w) -> {
            say(p, "Ты проголодался...");
            p.getFoodData().setFoodLevel(3);
        });

        def("heal", "Лечение", 8, false, (p, w) -> {
            say(p, "Полное лечение и сытость!");
            p.setHealth(p.getMaxHealth());
            p.getFoodData().setFoodLevel(20);
        });

        def("night", "Внезапная ночь", 8, true, (p, w) -> {
            say(p, "Внезапная ночь!");
            w.setDayTime(18000);
        });

        def("creeper", "Крипер рядом", 8, false, (p, w) -> {
            say(p, "Сюрприз!");
            Creeper creeper = EntityType.CREEPER.spawn(w, p.blockPosition().offset(2, 0, 0), MobSpawnType.EVENT);
            if (creeper != null) {
                creeper.setCustomName(Component.literal("Привет"));
            }
        });
    }
}
