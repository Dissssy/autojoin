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

    /**
     * AutoModpack asks the player to confirm a server's certificate fingerprint the first time it meets the
     * server, keyed by whatever host name the connection ends up with. When the certificate is the one the
     * trust file pins, confirm it the way the screen's Verify button does; AutoModpack then saves it to its
     * known hosts itself, under its own key.
     */
    @Inject(method = "validation", at = @At("HEAD"), cancellable = true)
    private static void p51autojoin$trustPinnedCertificate(Object parent, Object fingerprint, Object validated, Object canceled, CallbackInfo ci) {
        if (fingerprint instanceof String print && validated instanceof Runnable confirm && AutoModpackHooks.pins(print)) {
            ci.cancel();
            confirm.run();
        }
    }
}
