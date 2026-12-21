package nl.p51.autojoin;

/**
 * What the trust file says.
 *
 * @param name        server-list name shown while joining
 * @param address     address to join, {@code host[:port]}; blank means don't join
 * @param fingerprint the server's AutoModpack certificate fingerprint; blank means never skip the warning
 * @param skipWarning skip AutoModpack's unverified JAR warning for updates from the host pinned to {@code fingerprint}
 */
public record Settings(String name, String address, String fingerprint, boolean skipWarning) {
    /** The settings the warning bypass reads, set once at startup when the trust file is valid. */
    static volatile Settings current;
}
