# Local copy of minivpn

Upstream: https://github.com/ooni/minivpn, tag `v0.0.7` (commit
`5254d6892315db9d6c9b325d2575f1d7700828ee`), GPL-3.0 (see `LICENSE`, authors in `AUTHORS`).

Only the packages the OpenVPN core links are kept (`pkg/config`, `pkg/tunnel` and the
`internal/*` packages they import), without tests, examples, `cmd/`, `extras/` or `obfs4/`.
`../go.mod` points the module path at this directory with a `replace` line. `go.mod` here
lists only what these packages import.

Changes against the tag, each marked "patched" in the source:

1. `internal/tlssession/tlshandshake.go`: the server's certificate chain beyond the leaf is
   offered to the verifier as intermediates. Without it a server whose profile pins a public
   root (VPN Gate servers pin ISRG Root X1 and present leaf + Let's Encrypt intermediate) fails
   with "certificate signed by unknown authority".
2. `internal/datachannel/*`, `internal/model/*`, `internal/session/manager.go`,
   `internal/tlssession/controlmsg.go`: the data channel uses `P_DATA_V1` when the server pushed
   no `peer-id`, as the reference client does. Against VPN Gate (SoftEther's OpenVPN mode, which
   pushes no peer-id) the tunnel came up with `P_DATA_V2` and carried nothing; with `P_DATA_V1`
   it carried traffic.
3. `internal/datachannel/service.go`: the server's keepalive ping is answered with the same
   payload instead of being hex-dumped to stdout, so a quiet tunnel is not ended by the server's
   `ping-restart` and stdout carries only the core's event lines.

To update: copy the same package list from the new upstream tag, re-apply the three changes,
then `go mod tidy` here and in `..`, and `go test ./...` in `..`.
