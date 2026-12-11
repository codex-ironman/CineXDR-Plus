# What tools/linux.sh packs CineXDR for Linux with: Ubuntu 22.04 (so the result runs on it and anything newer),
# Java 21 with its modules, a slim mpv of our own (only what CineXDR uses), and the AppImage tools.
FROM ubuntu:22.04
ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates curl file patchelf binutils xz-utils \
      build-essential pkg-config nasm meson ninja-build python3 \
      zlib1g-dev libssl-dev libdav1d-dev libass-dev libuchardet-dev libpulse-dev libasound2-dev \
    && rm -rf /var/lib/apt/lists/*
# FFmpeg (LGPL): every decoder, demuxer and filter it has by itself; nothing that draws or records.
RUN mkdir -p /tmp/b && cd /tmp/b && curl -fsSL https://ffmpeg.org/releases/ffmpeg-6.0.1.tar.xz | tar xJ && cd ffmpeg-6.0.1 \
    && ./configure --prefix=/opt/mpv --enable-shared --disable-static --disable-programs --disable-doc --disable-avdevice --disable-postproc \
       --disable-autodetect --enable-zlib --enable-openssl --enable-version3 --enable-libdav1d --enable-pthreads \
       --disable-encoders --enable-encoder=png,mjpeg --disable-muxers --disable-indevs --disable-outdevs --disable-debug \
    && make -j"$(nproc)" && make install && rm -rf /tmp/b
# mpv (LGPL) as a library only, drawing into the app (its software renderer) and playing sound through PulseAudio or ALSA.
ENV PKG_CONFIG_PATH=/opt/mpv/lib/pkgconfig LD_LIBRARY_PATH=/opt/mpv/lib
RUN apt-get update && apt-get install -y --no-install-recommends python3-pip && pip3 install --no-cache-dir meson==1.4.1 && rm -rf /var/lib/apt/lists/*
RUN mkdir -p /tmp/b && cd /tmp/b && curl -fsSL https://github.com/mpv-player/mpv/archive/refs/tags/v0.36.0.tar.gz | tar xz && cd mpv-0.36.0 \
    && meson setup build --prefix=/opt/mpv --libdir=lib --buildtype=release -Dlibmpv=true -Dcplayer=false -Dgpl=false --auto-features=disabled \
       -Diconv=enabled -Dzlib=enabled -Duchardet=enabled -Dpulse=enabled -Dalsa=enabled -Dgl=disabled -Dvulkan=disabled \
    && ninja -C build && ninja -C build install && rm -rf /tmp/b
RUN A=$(uname -m); J=$([ "$A" = aarch64 ] && echo aarch64 || echo x64) \
    && mkdir -p /opt/jdk && curl -fsSL "https://api.adoptium.net/v3/binary/latest/21/ga/linux/$J/jdk/hotspot/normal/eclipse" | tar xz -C /opt/jdk --strip-components=1 \
    && mkdir -p /opt/tools && cd /opt/tools \
    && curl -fsSL -o ld "https://github.com/linuxdeploy/linuxdeploy/releases/download/continuous/linuxdeploy-$A.AppImage" \
    && curl -fsSL -o at "https://github.com/AppImage/appimagetool/releases/download/continuous/appimagetool-$A.AppImage" \
    && curl -fsSL -o runtime "https://github.com/AppImage/type2-runtime/releases/download/continuous/runtime-$A" \
    && for t in ld at; do printf '\0\0\0' | dd of=$t bs=1 seek=8 count=3 conv=notrunc 2>/dev/null; chmod +x $t; ./$t --appimage-extract >/dev/null; mv squashfs-root $t.d; rm $t; done \
    && ln -s /opt/tools/ld.d/AppRun /usr/local/bin/linuxdeploy && ln -s /opt/tools/at.d/AppRun /usr/local/bin/appimagetool
ENV JAVA_HOME=/opt/jdk
