package nl.p51.autojoin;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Joins the server named in the trust file once per launch, and skips AutoModpack's unverified JAR warning
 * for that server when the file asks for it. Client only: on a dedicated server the mod is never constructed.
 */
@Mod(value = AutoJoin.MODID, dist = Dist.CLIENT)
public final class AutoJoin {
    public static final String MODID = "p51autojoin";

    public AutoJoin() {
        TrustFile.load().ifPresent(settings -> {
            ClientHandler.settings = settings;
            NeoForge.EVENT_BUS.register(ClientHandler.class);
        });
    }
}
