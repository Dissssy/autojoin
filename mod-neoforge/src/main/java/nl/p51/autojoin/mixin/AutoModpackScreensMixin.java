package nl.p51.autojoin.mixin;

import java.util.Set;
import net.minecraft.Util;
import nl.p51.autojoin.AutoModpackHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.skidam.automodpack_core.config.Jsons;
import pl.skidam.automodpack_loader_core.client.ModpackUpdater;

@Mixin(targets = "pl.skidam.automodpack.client.ScreenImpl$Screens", remap = false)
public abstract class AutoModpackScreensMixin {
    /**
     * AutoModpack shows its "unverified JAR files" warning before every update that brings a jar it can't
     * find on Modrinth or CurseForge. For the server the trust file pins, start the download the way the
     * warning's confirm button does instead.
     */
    @Inject(method = "danger", at = @At("HEAD"), cancellable = true)
    @SuppressWarnings("unchecked")
    private static void p51autojoin$skipForTrustedServer(Object parent, Object updater, Object files, CallbackInfo ci) {
        if (updater instanceof ModpackUpdater modpackUpdater && AutoModpackHooks.skipWarningFor(modpackUpdater)) {
            ci.cancel();
            Set<Jsons.ModpackContentFields.ModpackContentItem> toUpdate =
                    (Set<Jsons.ModpackContentFields.ModpackContentItem>) files;
            Util.backgroundExecutor().execute(() -> modpackUpdater.startUpdate(toUpdate));
        }
    }
}
