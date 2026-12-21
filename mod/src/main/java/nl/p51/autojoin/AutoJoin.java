package nl.p51.autojoin;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLEnvironment;

/** Joins one server once per game session, after the title screen has finished loading. Client only. */
@Mod(AutoJoin.MODID)
public final class AutoJoin {
    public static final String MODID = "p51autojoin";

    public AutoJoin() {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            MinecraftForge.EVENT_BUS.register(ClientHandler.class);
        }
    }
}
