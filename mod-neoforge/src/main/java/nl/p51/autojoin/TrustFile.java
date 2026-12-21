package nl.p51.autojoin;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;

/**
 * Reads {@code automodpack/.private/p51autojoin.txt}, next to AutoModpack's own known hosts file.
 *
 * <p>The file only ever comes from the package the player installed, never from the server: AutoModpack
 * writes the files a server sends with a plain truncate-and-write, which fails on a read-only file. So the
 * mod locks the file the first time it reads it, which is before the first sync because a sync needs a
 * join. A file that is still writable after AutoModpack has synced a modpack may have come from a server,
 * so it is ignored. The file is read once per launch; nothing changes it while the game runs.
 */
final class TrustFile {
    static final Path PATH = Path.of("automodpack", ".private", "p51autojoin.txt");

    private static final Logger LOG = LogUtils.getLogger();

    private TrustFile() {}

    static Optional<Settings> load() {
        Path file = FMLPaths.GAMEDIR.get().resolve(PATH);
        if (!Files.isRegularFile(file)) {
            LOG.info("[p51autojoin] No {}, doing nothing", PATH);
            return Optional.empty();
        }
        if (Files.isWritable(file)) {
            if (autoModpackHasSynced()) {
                LOG.error("[p51autojoin] Ignoring {}: it is writable and AutoModpack has already synced a modpack, so a "
                        + "server may have written it. If you edited it yourself, make it read-only again.", PATH);
                return Optional.empty();
            }
            if (!file.toFile().setWritable(false, false) || Files.isWritable(file)) {
                LOG.error("[p51autojoin] Ignoring {}: could not make it read-only", PATH);
                return Optional.empty();
            }
            LOG.info("[p51autojoin] Made {} read-only", PATH);
        }
        Settings settings;
        try {
            settings = parse(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            LOG.error("[p51autojoin] Could not read {}", PATH, e);
            return Optional.empty();
        }
        Settings.current = settings;
        LOG.info("[p51autojoin] Server {} ({}), skip unverified JAR warning: {}",
                settings.name(), settings.address(), settings.skipWarning() && !settings.fingerprint().isEmpty());
        return Optional.of(settings);
    }

    /** {@code key=value} lines; {@code #} starts a comment line. */
    static Settings parse(String text) {
        String name = "", address = "", fingerprint = "";
        boolean skip = false;
        for (String raw : text.split("\\R")) {
            String line = raw.trim();
            int eq = line.indexOf('=');
            if (line.isEmpty() || line.startsWith("#") || eq < 0) continue;
            String key = line.substring(0, eq).trim();
            String value = line.substring(eq + 1).trim();
            switch (key) {
                case "name" -> name = value;
                case "address" -> address = value;
                case "fingerprint" -> fingerprint = value.toLowerCase(Locale.ROOT);
                case "skip_unverified_jar_warning" -> skip = Boolean.parseBoolean(value);
                default -> LOG.warn("[p51autojoin] Unknown key '{}' in {}", key, PATH);
            }
        }
        return new Settings(name.isEmpty() ? address : name, address, fingerprint, skip);
    }

    private static boolean autoModpackHasSynced() {
        return ModList.get().isLoaded("automodpack_mod") && AutoModpackHooks.hasSyncedModpack();
    }
}
