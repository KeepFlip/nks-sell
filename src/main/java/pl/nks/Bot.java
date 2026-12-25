package pl.nks;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

public class Bot {
    public static final String VERSION = "v2.1";

    private enum State { CHECK, LOOK, WAIT_CHEST, SELL }

    public static boolean running = false;
    private static State state = State.CHECK;
    private static int cooldown = 0;
    private static int timeout = 0;
    private static int takeClicks = 0;
    private static int attempts = 0;
    private static String lastResult = "-";

    // ustawienia zapamietane na czas dzialania w tle (zminimalizowane okno)
    private static boolean savedPause = true;
    private static boolean bgMode = false;
    private static boolean savedVsync = true;
    private static int savedFps = 120;

    public static void start(MinecraftClient mc) {
        Config c = Config.INSTANCE;
        if (item() == Items.AIR) {
            msg(mc, "§cNie wybrano przedmiotu. Użyj /nks-sell");
            return;
        }
        running = true;
        state = State.CHECK;
        cooldown = 0;
        attempts = 0;
        savedPause = mc.options.pauseOnLostFocus;
        mc.options.pauseOnLostFocus = false;
        msg(mc, "§aBot " + VERSION + " uruchomiony: " + c.amount + "x " + c.item + " za " + c.price
                + " (możesz zminimalizować Minecrafta)");
        Webhook.send("▶️ Bot uruchomiony: " + c.amount + "x " + c.item + " za " + c.price);
    }

    public static void stop(MinecraftClient mc, String reason) {
        if (!running) {
            msg(mc, "§eBot nie był uruchomiony.");
            return;
        }
        cleanup(mc);
        if (mc.player != null && mc.currentScreen instanceof HandledScreen<?> hs
                && hs.getScreenHandler() != mc.player.playerScreenHandler) {
            mc.player.closeHandledScreen();
        }
        msg(mc, "§cBot zatrzymany. " + reason);
        Webhook.send("⏹️ Bot zatrzymany. " + reason);
    }

    private static void cleanup(MinecraftClient mc) {
        running = false;
        mc.options.pauseOnLostFocus = savedPause;
        if (bgMode) restoreBackground(mc);
    }

    public static Item item() {
        Identifier id = Identifier.tryParse(Config.INSTANCE.item);
        return id == null ? Items.AIR : Registries.ITEM.get(id);
    }

    private static void msg(MinecraftClient mc, String s) {
        if (mc.player != null) mc.player.sendMessage(Text.literal("§6[NKS] §r" + s), false);
    }

    /** Wypisuje na czacie, co robi bot (do diagnozy). */
    public static void status(MinecraftClient mc) {
        if (mc.player == null) return;
        Config c = Config.INSTANCE;
        msg(mc, "Wersja: " + VERSION + ", działa: " + running + ", stan: " + state + ", przerwa: " + cooldown);
        msg(mc, "Przedmiot: " + c.item + ", w ekwipunku: " + count(mc.player, item()) + "/" + c.amount);
        msg(mc, "Komenda: /" + c.sellCommand + " " + c.amount + " " + c.price);
        if (c.hasChest) {
            BlockPos bp = new BlockPos(c.chestX, c.chestY, c.chestZ);
            msg(mc, "Skrzynia: " + bp.toShortString() + ", odległość: "
                    + String.format("%.1f", mc.player.getEyePos().distanceTo(Vec3d.ofCenter(bp)))
                    + ", blok: " + mc.world.getBlockState(bp).getBlock().getName().getString());
        } else {
            msg(mc, "Skrzynia: nie ustawiona (/nks-skrzynia)");
        }
        msg(mc, "Ostatni wynik kliknięcia w skrzynię: " + lastResult);
        msg(mc, "Otwarte okno: " + (mc.currentScreen == null ? "brak" : mc.currentScreen.getClass().getSimpleName()));
    }

    private static int count(ClientPlayerEntity p, Item item) {
        int c = 0;
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getStack(i);
            if (s.isOf(item)) c += s.getCount();
        }
        return c;
    }

    /** Wklada najwiekszy stack przedmiotu do reki. */
    private static boolean ensureHeld(MinecraftClient mc, ClientPlayerEntity p, Item item) {
        PlayerInventory inv = p.getInventory();
        int best = -1, bestCount = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getStack(i);
            if (s.isOf(item) && s.getCount() > bestCount) {
                best = i;
                bestCount = s.getCount();
            }
        }
        if (best < 0) return false;
        if (best < 9) {
            inv.selectedSlot = best;
        } else {
            mc.interactionManager.clickSlot(0, best, inv.selectedSlot, SlotActionType.SWAP, p);
        }
        return true;
    }

    private static void applyBackground(MinecraftClient mc) {
        bgMode = true;
        savedVsync = mc.options.getEnableVsync().getValue();
        savedFps = mc.options.getMaxFps().getValue();
        mc.options.getEnableVsync().setValue(false); // vsync potrafi zamrozic gre po zminimalizowaniu
        mc.options.getMaxFps().setValue(30);
    }

    private static void restoreBackground(MinecraftClient mc) {
        bgMode = false;
        mc.options.getEnableVsync().setValue(savedVsync);
        mc.options.getMaxFps().setValue(savedFps);
    }

    private static void lookAt(ClientPlayerEntity p, Vec3d target) {
        Vec3d d = target.subtract(p.getEyePos());
        double hd = Math.sqrt(d.x * d.x + d.z * d.z);
        p.setYaw((float) (Math.toDegrees(Math.atan2(d.z, d.x)) - 90.0));
        p.setPitch((float) -Math.toDegrees(Math.atan2(d.y, hd)));
    }

    /**
     * Robi prawdziwy raycast z oczu gracza w kilka punktow skrzyni i zwraca trafienie, ktore
     * faktycznie laduje na skrzyni w zasiegu 4.5 bloku (tak jak klikniecie gracza). Null = nie da sie.
     */
    private static BlockHitResult findHit(MinecraftClient mc, ClientPlayerEntity p, BlockPos pos) {
        Vec3d eye = p.getEyePos();
        Vec3d c = Vec3d.ofCenter(pos);
        double[][] offsets = {
                {0, 0, 0}, {0.4, 0, 0}, {-0.4, 0, 0}, {0, 0.4, 0}, {0, -0.4, 0}, {0, 0, 0.4}, {0, 0, -0.4}
        };
        for (double[] o : offsets) {
            Vec3d target = c.add(o[0], o[1], o[2]);
            Vec3d end = eye.add(target.subtract(eye).normalize().multiply(6.0));
            BlockHitResult h = mc.world.raycast(new RaycastContext(eye, end,
                    RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, p));
            if (h.getType() == HitResult.Type.BLOCK && h.getBlockPos().equals(pos)
                    && eye.distanceTo(h.getPos()) <= 4.5) {
                return h;
            }
        }
        return null;
    }

    public static void tick(MinecraftClient mc) {
        if (!running) return;
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.interactionManager == null || mc.world == null) {
            cleanup(mc);
            return;
        }

        // --- praca w tle (zminimalizowane / nieaktywne okno) ---
        mc.options.pauseOnLostFocus = false;
        boolean focused = mc.isWindowFocused();
        if (!focused) {
            if (!bgMode) applyBackground(mc);
            if (mc.currentScreen instanceof GameMenuScreen) mc.setScreen(null);
        } else if (bgMode) {
            restoreBackground(mc);
        }

        if (cooldown > 0) {
            cooldown--;
            return;
        }

        Config cfg = Config.INSTANCE;
        Item item = item();

        switch (state) {
            case CHECK -> {
                if (mc.currentScreen != null) return; // czekamy az okno zostanie zamkniete
                if (count(p, item) >= cfg.amount) {
                    if (ensureHeld(mc, p, item)) {
                        state = State.SELL;
                        cooldown = 4;
                    }
                    return;
                }
                // brak przedmiotow w ekwipunku -> skrzynia
                if (!cfg.hasChest) {
                    stop(mc, "Brak przedmiotów i nie ustawiono skrzyni (/nks-skrzynia).");
                    return;
                }
                BlockPos pos = new BlockPos(cfg.chestX, cfg.chestY, cfg.chestZ);
                if (p.isSneaking()) {
                    msg(mc, "§eNie trzymaj Shifta - skrzynka może się nie otworzyć.");
                }
                BlockHitResult hit = findHit(mc, p, pos);
                if (hit == null) {
                    attempts++;
                    double dist = p.getEyePos().distanceTo(Vec3d.ofCenter(pos));
                    String block = mc.world.getBlockState(pos).getBlock().getName().getString();
                    msg(mc, "§cNie mogę dosięgnąć skrzyni (odległość " + String.format("%.1f", dist)
                            + ", max 4.5; blok: " + block + "). Podejdź bliżej / sprawdź /nks-skrzynia.");
                    if (attempts >= 3) stop(mc, "Skrzynia poza zasięgiem lub zasłonięta.");
                    else cooldown = 40;
                    return;
                }
                msg(mc, "Otwieram skrzynię " + pos.toShortString() + "...");
                lookAt(p, hit.getPos());
                state = State.LOOK;
                cooldown = 3; // rotacja musi dojsc do serwera przed klikniem
            }
            case LOOK -> {
                BlockPos pos = new BlockPos(cfg.chestX, cfg.chestY, cfg.chestZ);
                BlockHitResult hit = findHit(mc, p, pos);
                if (hit == null) {
                    state = State.CHECK;
                    cooldown = 5;
                    return;
                }
                lookAt(p, hit.getPos());
                ActionResult r = mc.interactionManager.interactBlock(p, Hand.MAIN_HAND, hit);
                lastResult = r.toString();
                state = State.WAIT_CHEST;
                timeout = 40;
                takeClicks = 0;
            }
            case WAIT_CHEST -> {
                if (!(mc.currentScreen instanceof HandledScreen<?> screen)
                        || screen.getScreenHandler() == p.playerScreenHandler) {
                    if (--timeout <= 0) {
                        attempts++;
                        msg(mc, "§cSkrzynka się nie otworzyła (wynik: " + lastResult + "), próba " + attempts + "/3.");
                        if (attempts >= 3) {
                            stop(mc, "Serwer nie otworzył skrzynki. Sprawdź, czy otwiera się ręcznie i czy nie trzymasz Shifta.");
                        } else {
                            state = State.CHECK;
                            cooldown = 10;
                        }
                    }
                    return;
                }
                attempts = 0;
                ScreenHandler handler = screen.getScreenHandler();
                int size = handler.slots.size() - 36; // sloty skrzyni (bez ekwipunku gracza)
                int need = cfg.amount - count(p, item);

                int found = -1;
                if (need > 0) {
                    // szukamy w calej skrzyni - takze ze srodka
                    for (int i = 0; i < size; i++) {
                        if (handler.getSlot(i).getStack().isOf(item)) {
                            found = i;
                            break;
                        }
                    }
                }

                if (found >= 0 && takeClicks < 80) {
                    mc.interactionManager.clickSlot(handler.syncId, found, 0, SlotActionType.QUICK_MOVE, p);
                    takeClicks++;
                    cooldown = 1;
                    return;
                }

                p.closeHandledScreen();
                int have = count(p, item);
                msg(mc, "Skrzynia: wzięto przedmioty, w ekwipunku " + have + "/" + cfg.amount);
                if (have < cfg.amount) {
                    Webhook.send("⚠️ Skończyły się przedmioty w skrzyni (" + cfg.item + ").");
                    stop(mc, "Brak wystarczającej ilości przedmiotów w skrzyni.");
                    return;
                }
                state = State.CHECK;
                cooldown = 10;
            }
            case SELL -> {
                String cmd = cfg.sellCommand + " " + cfg.amount + " " + cfg.price;
                msg(mc, "Wysyłam: /" + cmd);
                p.networkHandler.sendChatCommand(cmd);
                Webhook.send("💰 Wystawiono " + cfg.amount + "x " + cfg.item + " za " + cfg.price);
                state = State.CHECK;
                cooldown = Math.max(5, cfg.delayTicks);
            }
        }
    }
}
