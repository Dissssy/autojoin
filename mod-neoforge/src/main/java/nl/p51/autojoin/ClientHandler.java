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
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import org.slf4j.Logger;

/**
 * Joins once per launch after the title screen loads. Prism's own join-on-launch fires before a big pack has
 * finished loading and times out. The first connection of a session sometimes stalls in login (the client
 * never answers the server's encryption request), so an auto-started attempt that is still on the connecting
 * screen after STALL_TICKS is cancelled and retried, up to MAX_ATTEMPTS in total.
 */
public final class ClientHandler {
    private static final Logger LOG = LogUtils.getLogger();
    private static final int FIRST_DELAY_TICKS = 40;   // 2 s after the title screen
    private static final int RETRY_DELAY_TICKS = 40;   // 2 s after cancelling a stalled attempt
    private static final int STALL_TICKS = 200;        // 10 s on the connecting screen = stalled
    private static final int MAX_ATTEMPTS = 3;

    static Settings settings;

    private static boolean triggered = false;   // title screen seen this session
    private static boolean active = false;      // an auto-started attempt is in progress
    private static int attempts = 0;
    private static int countdown = -1;          // ticks until the next attempt
    private static int connectingTicks = 0;

    private ClientHandler() {}

    @SubscribeEvent
    public static void onScreenInit(ScreenEvent.Init.Post event) {
        if (!triggered && event.getScreen() instanceof TitleScreen && !settings.address().isEmpty()) {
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
    public static void onClientTick(ClientTickEvent.Post event) {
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

        attempts++;
        active = true;
        connectingTicks = 0;
        LOG.info("[p51autojoin] Joining {} ({}), attempt {}", settings.name(), settings.address(), attempts);
        ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString(settings.address()),
                new ServerData(settings.name(), settings.address(), ServerData.Type.OTHER), false, null);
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
}
