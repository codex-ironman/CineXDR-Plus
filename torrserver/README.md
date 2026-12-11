TorrServer as CineXDR carries it (GPL-3.0, as the original): it plays torrents with peers on Android, Mac, Windows and
Linux. Built by `tools/torrserver.sh` into `desktopApp/native/<system>` and `.deps/torrserver/torrserver.aar` (neither
in git).

It is [YouROK/TorrServer](https://github.com/YouROK/TorrServer) as SkyStream Dev changed it (its
`packages/flutter_torrent_server/go_src`, public tag `v2.9.0-dev.20261201`): a server on this device only (127.0.0.1),
every call asked with a key made at each start (`web/auth.go`), started by the app (`cmd/torrserver`, and `bindings`
for Android). CineXDR keeps it here and no longer takes it from there.

The libraries it uses are those `go.mod` and `go.sum` pin (anacrolix/torrent as tsynik's fork, MPL-2.0, and the
rest), fetched by Go at build time and checked against `go.sum`; nothing of them is changed. Go itself is the version
`tools/torrserver.sh` names.
