package ca.psiphon;

/** Set by Blackdey (same process as PsiphonTunnel): true while Psiphon uses a loopback upstream proxy. */
public final class NetworkChangeGate {
    public static volatile boolean suppress = false;

    private NetworkChangeGate() {}
}
