# Snowflake client (Tor Snowflake engine, engine 14)

`build-android.sh` builds the Tor Project's official Snowflake client
(https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/snowflake, tag v2.15.4,
commit 1c644981fb5628880eb7d66baa8099a02aad4052, BSD-3-Clause) from `./client`, unmodified, as
`app/src/main/jniLibs/<abi>/libsnowflake.so`. The binary is never committed; CI builds it.

The app runs it the way the Snowflake project's own `client/torrc` does: tor starts it as a
managed pluggable transport (`ClientTransportPlugin snowflake exec …/libsnowflake.so`), with the
two official bridge lines from that torrc (`engine/snowflake/SnowflakeTorrc.kt`). The broker is
reached by domain fronting; the WebRTC peer is a volunteer proxy the broker hands out.

Checked on desktop: `GOOS=android GOARCH=arm64 CGO_ENABLED=0` builds with
`-ldflags -checklinkname=0` (needed for wlynxg/anet, which the client uses to list interfaces on
Android).
