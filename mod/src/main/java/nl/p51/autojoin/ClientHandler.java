package nl.p51.autojoin;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.CommonComponents;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Joins once per launch after the title screen loads. The first connection of a session sometimes stalls
 * in login (the client never answers the server's encryption request), so an auto-started attempt that is
 * still on the connecting screen after STALL_TICKS is cancelled and retried, up to MAX_ATTEMPTS in total.
 */
public final class ClientHandler {
    private static final Logger LOG = LogUtils.getLogger();
    private static final String DEFAULT_NAME = "Society: Sunlit Valley";
    private static final String DEFAULT_ADDRESS = "society-sv.p51.nl:25572";
    private static final int FIRST_DELAY_TICKS = 40;   // 2 s after the title screen
    private static final int RETRY_DELAY_TICKS = 40;   // 2 s after cancelling a stalled attempt
    private static final int STALL_TICKS = 200;        // 10 s on the connecting screen = stalled
    private static final int MAX_ATTEMPTS = 3;

    private static boolean triggered = false;   // title screen seen this session
    private static boolean active = false;      // an auto-started attempt is in progress
    private static int attempts = 0;
    private static int countdown = -1;          // ticks until the next attempt
    private static int connectingTicks = 0;

    private ClientHandler() {}

    @SubscribeEvent
    public static void onScreenInit(ScreenEvent.Init.Post event) {
        if (!triggered && event.getScreen() instanceof TitleScreen) {
            triggered = true;
            countdown = FIRST_DELAY_TICKS;
        }
    }

    @SubscribeEvent
    public static void onLoggedIn(ClientPlayerNetworkEvent.LoggingIn event) {
        if (active) LOG.info("[p51autojoin] Joined after {} attempt(s)", attempts);
        active = false;
        countdown = -1;
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();

        if (active && countdown < 0) {
            if (mc.screen instanceof ConnectScreen) {
                if (++connectingTicks >= STALL_TICKS) {
                    if (attempts < MAX_ATTEMPTS) {
                        LOG.warn("[p51autojoin] Attempt {} stalled while connecting; cancelling and retrying", attempts);
                        pressCancel(mc.screen);
                        countdown = RETRY_DELAY_TICKS;
                    } else {
                        LOG.warn("[p51autojoin] Attempt {} stalled; giving up", attempts);
                        active = false;
                    }
                }
            } else {
                // Left the connecting screen some other way (AutoModpack's download, an error, the player).
                active = false;
            }
            return;
        }

        if (countdown < 0) return;
        if (--countdown > 0) return;
        countdown = -1;

        Screen screen = mc.screen;
        boolean idle = screen instanceof TitleScreen || screen instanceof DisconnectedScreen || screen instanceof ConnectScreen;
        if (!idle || mc.level != null) { active = false; return; }

        String[] cfg = readConfig(mc.gameDirectory.toPath().resolve("config").resolve("p51autojoin.txt"));
        if (cfg == null) { active = false; return; }
        attempts++;
        active = true;
        connectingTicks = 0;
        LOG.info("[p51autojoin] Joining {} ({}), attempt {}", cfg[0], cfg[1], attempts);
        ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString(cfg[1]), new ServerData(cfg[0], cfg[1], false), false);
    }

    private static void pressCancel(Screen screen) {
        for (GuiEventListener child : screen.children()) {
            if (child instanceof Button button && button.getMessage().equals(CommonComponents.GUI_CANCEL)) {
                button.onPress();
                return;
            }
        }
        Minecraft.getInstance().setScreen(new TitleScreen());
    }

    /** Returns {name, address}, or null when disabled. Writes the default file when it is missing. */
    private static String[] readConfig(Path file) {
        String name = DEFAULT_NAME, address = DEFAULT_ADDRESS;
        boolean enabled = true;
        try {
            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, "# Auto-join a server once per launch, after the title screen loads.\n"
                        + "enabled=true\nname=" + DEFAULT_NAME + "\naddress=" + DEFAULT_ADDRESS + "\n", StandardCharsets.UTF_8);
            }
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (String raw : lines) {
                String line = raw.trim();
                if (line.isEmpty() || line.startsWith("#") || !line.contains("=")) continue;
                String key = line.substring(0, line.indexOf('=')).trim();
                String value = line.substring(line.indexOf('=') + 1).trim();
                switch (key) {
                    case "enabled" -> enabled = Boolean.parseBoolean(value);
                    case "name" -> name = value;
                    case "address" -> address = value;
                    default -> {}
                }
            }
        } catch (IOException e) {
            LOG.warn("[p51autojoin] Could not read {}, using defaults", file, e);
        }
        if (!enabled || address.isEmpty()) return null;
        return new String[]{name, address};
    }
}
