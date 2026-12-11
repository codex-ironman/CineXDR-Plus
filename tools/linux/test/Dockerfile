# A plain desktop Linux (what most people have) to try the AppImage on: tools/linux/check.sh.
FROM ubuntu:24.04
ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update && apt-get install -y --no-install-recommends xvfb xauth ca-certificates libxtst6 libxi6 libxrender1 libgl1 libegl1 \
      libfontconfig1 libfreetype6 libharfbuzz0b libfribidi0 libasound2t64 libpulse0 locales && rm -rf /var/lib/apt/lists/* \
    && locale-gen en_US.UTF-8
