package ca.psiphon;

/**
 * Blackdey replacement for the anonymous NetworkChangeListener in PsiphonTunnel (2.0.39).
 * The original body is only `Psi.networkChanged()`. When Psiphon runs behind our own
 * loopback upstream proxy (WARP), our TUN appearing is reported as a network change and
 * Psiphon terminates a freshly connected tunnel (log 2026-12-10 01:41:51). The app's own
 * network watcher handles real network changes in that mode, so the call is gated.
 */
class PsiphonTunnel$1 implements PsiphonTunnel.NetworkMonitor.NetworkChangeListener {
    final PsiphonTunnel this$0;

    PsiphonTunnel$1(PsiphonTunnel outer) {
        this.this$0 = outer;
    }

    @Override
    public void onChanged() {
        if (NetworkChangeGate.suppress) return;
        psi.Psi.networkChanged();
    }
}
