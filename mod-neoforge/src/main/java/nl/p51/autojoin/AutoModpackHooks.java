package nl.p51.autojoin;

import com.mojang.logging.LogUtils;
import java.lang.reflect.Field;
import org.slf4j.Logger;
import pl.skidam.automodpack_core.GlobalVariables;
import pl.skidam.automodpack_core.config.Jsons;
import pl.skidam.automodpack_loader_core.client.ModpackUpdater;

/** Everything that touches AutoModpack 4.0.6. Only loaded when AutoModpack is installed. */
public final class AutoModpackHooks {
    private static final Logger LOG = LogUtils.getLogger();

    private AutoModpackHooks() {}

    /** Whether AutoModpack has installed any modpack on this client, i.e. has ever written a server's files. */
    static boolean hasSyncedModpack() {
        Jsons.ClientConfigFieldsV2 config = GlobalVariables.clientConfig;
        return config != null && config.installedModpacks != null && !config.installedModpacks.isEmpty();
    }

    /** Whether the trust file pins this certificate fingerprint, so AutoModpack needn't ask the player to check it. */
    public static boolean pins(String fingerprint) {
        Settings settings = Settings.current;
        boolean pinned = settings != null && !settings.fingerprint().isEmpty()
                && settings.fingerprint().equalsIgnoreCase(fingerprint.trim());
        if (pinned) LOG.info("[p51autojoin] Trusting the pinned AutoModpack certificate {}", settings.fingerprint());
        return pinned;
    }

    /**
     * True when the trust file asks to skip the warning and the player's AutoModpack known hosts pin the host
     * this update downloads from to the trust file's fingerprint. AutoModpack only downloads from a host whose
     * certificate matches that pin, so the files come from whoever holds that server's key.
     */
    public static boolean skipWarningFor(ModpackUpdater updater) {
        Settings settings = Settings.current;
        if (settings == null || !settings.skipWarning() || settings.fingerprint().isEmpty()) return false;
        String host;
        try {
            host = hostAddress(updater).hostAddress.getHostString();
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.warn("[p51autojoin] Can't tell which server this modpack comes from, keeping AutoModpack's warning", e);
            return false;
        }
        Jsons.KnownHostsFields known = GlobalVariables.knownHosts;
        boolean pinned = known != null && known.hosts != null && settings.fingerprint().equals(known.hosts.get(host));
        if (pinned) LOG.info("[p51autojoin] Skipping AutoModpack's unverified JAR warning for {}", host);
        return pinned;
    }

    // AutoModpack keeps the addresses private, and the class lives outside the game layer, where a mixin
    // accessor can't reach it.
    private static Jsons.ModpackAddresses hostAddress(ModpackUpdater updater) throws ReflectiveOperationException {
        Field field = ModpackUpdater.class.getDeclaredField("modpackAddresses");
        field.setAccessible(true);
        return (Jsons.ModpackAddresses) field.get(updater);
    }
}
