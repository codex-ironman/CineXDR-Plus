# What the installers carry, and where its source is

CineXDR is under the GNU General Public License v3.0 ([LICENSE](LICENSE)). Everything in this repository is its source.
A few parts of the installers are built elsewhere and put in as they are. Each one, its licence, and the exact source
it was built from:

| Part | In | Licence | Source |
|---|---|---|---|
| **CloudStream's `library`** (what CloudStream extensions are built against), in `engine-android/m2`, with its source beside it (`-sources.jar`) | every system | GPL-3.0 | [recloudstream/cloudstream at `d77c856`](https://github.com/recloudstream/cloudstream/tree/d77c8564653346b1dc70339e8758a0fc76dd2819/library), with the patch in [`tools/cloudstream-library`](tools/cloudstream-library); built by [`tools/cloudstream-library.sh`](tools/cloudstream-library.sh) |
| **TorrServer** (plays torrents with peers) | Android, Mac, Windows, Linux | GPL-3.0 | [`torrserver/`](torrserver/README.md) in this repository (SkyStream Dev's changes to [YouROK/TorrServer](https://github.com/YouROK/TorrServer), kept here), built by [`tools/torrserver.sh`](tools/torrserver.sh) with Go 1.27.4 |
| anacrolix/torrent (tsynik's fork) and the other Go libraries inside TorrServer | as above | MPL-2.0 and others, each in its own module | The versions [`torrserver/go.mod`](torrserver/go.mod) names, as [`go.sum`](torrserver/go.sum) pins them (unchanged; each module's source on [proxy.golang.org](https://proxy.golang.org)) |
| **The iPhone's Java runtime** (OpenJDK, for CloudStream extensions) | iPhone | GPL-2.0 with the Classpath Exception | [openjdk/mobile at `fc10224`](https://github.com/openjdk/mobile/tree/fc10224720ee1c109b1207daeba8878822bb5363), with the patches in [`tools/openjdk-ios/patches`](tools/openjdk-ios/patches) (three from [Mangatan at `8b51660`](https://github.com/1Selxo/Mangatan/tree/8b516608909295b9f9fddc667a88a96c2ebf146c/tool/openjdk), one SkyStream's); built by [`tools/openjdk-ios`](tools/openjdk-ios/README.md). Its Java classes (`lib/modules`): [Mangatan's release `embedded-openjdk-ios13-v16`](https://github.com/1Selxo/Mangatan/releases/tag/embedded-openjdk-ios13-v16), from the same OpenJDK commit |
| `symbol_keeper.cpp`, compiled into that runtime | iPhone | **AGPL-3.0** | [`tools/openjdk-ios/symbol_keeper.cpp`](tools/openjdk-ios/symbol_keeper.cpp), as it is in [openjdk-mobile/ios-tools at `f8524c9`](https://github.com/openjdk-mobile/ios-tools/blob/f8524c91c012040e40e7f8af34e7a0f11af0da83/openjdk-ext/src/hotspot/symbol_keeper.cpp) |
| libffi, in that runtime | iPhone | MIT | [openjdk-mobile/ios-tools, release `libffi-build`](https://github.com/openjdk-mobile/ios-tools/releases/tag/libffi-build) |
| **mpv** and FFmpeg, from MPVKit 1.0.0 (the player) | iPhone | LGPL-3.0 | [mpvkit/MPVKit `1.0.0`](https://github.com/mpvkit/MPVKit/tree/1.0.0) |
| **mpv** 0.36.0 and FFmpeg, media-kit's builds (the player) | Mac, Windows | LGPL | Windows: [media-kit/libmpv-win32-video-build, release `2023-09-24`](https://github.com/media-kit/libmpv-win32-video-build/releases/tag/2023-09-24). Mac: [media-kit/libmpv-darwin-build](https://github.com/media-kit/libmpv-darwin-build). mpv's own source: [mpv-player/mpv `v0.36.0`](https://github.com/mpv-player/mpv/tree/v0.36.0) |
| cheerio 1.0.0, htmlparser2 9.1.0, dayjs 1.11.13, @noble/ciphers 1.2.1 and what they use (what LNReader's plugins require), bundled into `files/lnreader.js` | every system | MIT | Their npm releases, at the versions in [`tools/lnreader/package-lock.json`](tools/lnreader/package-lock.json); bundled with CineXDR's own [`tools/lnreader/entry.js`](tools/lnreader/entry.js) by [`tools/lnreader/build.sh`](tools/lnreader/build.sh) |
| **Hugeicons**' free set, Stroke Rounded (the app's icons), their paths copied into `Icons` (`Theme.kt`) and `MusicIcons` | every system | MIT ([`MIT-Hugeicons.txt`](MIT-Hugeicons.txt)) | [`@hugeicons/core-free-icons` 4.4.0](https://www.npmjs.com/package/@hugeicons/core-free-icons/v/4.4.0) ([hugeicons/hugeicons](https://github.com/hugeicons/hugeicons)) |
| **Material Symbols**, Rounded, filled (the player's buttons), their paths copied into `PlayerIcons` | every system | Apache-2.0 ([`Apache-Material-Symbols.txt`](Apache-Material-Symbols.txt)) | [`@material-symbols/svg-400` 0.50.0](https://www.npmjs.com/package/@material-symbols/svg-400/v/0.50.0) ([google/material-design-icons](https://github.com/google/material-design-icons)) |
| **mpv** 0.36.0 and FFmpeg 6.0.1 (the player) | Linux | LGPL | Built from their released source by [`tools/linux/Dockerfile`](tools/linux/Dockerfile) in this repository: [mpv `v0.36.0`](https://github.com/mpv-player/mpv/tree/v0.36.0), [FFmpeg 6.0.1](https://ffmpeg.org/releases/ffmpeg-6.0.1.tar.xz) |

**The CloudStream engines are in this repository**: Android's in `engine-android`, and that of Mac, Windows, Linux and
iPhone in [`engine-desktop/engine`](engine-desktop/README.md), built by `tools/engine.sh` into `engine-desktop/lib`
with the libraries it runs with (each its own project's release, as Gradle fetches it). Both came from SkyStream Dev's
`packages/cs3_engine` (GPL-3.0; the computers' and iPhone's at its public tag
[`v2.9.0-dev.20261201`](https://github.com/codex-ironman/skystream-dev/tree/v2.9.0-dev.20261201/packages/cs3_engine/engine))
and are CineXDR's own from there, as are TorrServer and the iPhone runtime's build: nothing is taken from SkyStream
Dev any more.

**How they fit together.** GPL-3.0 section 13 lets a GPL-3.0 program be combined with a part under the GNU Affero
GPL v3, as the iPhone build is with `symbol_keeper.cpp`: CineXDR stays under the GPL-3.0, and that part keeps the
AGPL-3.0's terms. TorrServer is GPL-3.0, as CineXDR is. The LGPL and MPL parts are kept as their own files, and their
sources are above.

**Asking for a source.** Each link above is the source of that part as it is in the installers. If one stops working,
ask on [Issues](https://github.com/codex-ironman/cinexdr/issues) and it will be sent.
