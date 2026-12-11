# What tools/linux-flatpak.sh makes CineXDR's Flatpak with, and tries it in: Flatpak itself, the Freedesktop runtime
# the app runs on (from Flathub) and a screen of its own (Xvfb) for the app's own check.
FROM ubuntu:24.04
ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update && apt-get install -y --no-install-recommends flatpak ca-certificates xvfb xauth dbus-x11 \
    && rm -rf /var/lib/apt/lists/*
ARG RUNTIME=25.08
RUN flatpak remote-add --if-not-exists flathub https://dl.flathub.org/repo/flathub.flatpakrepo \
    && flatpak install -y --noninteractive flathub "org.freedesktop.Platform//$RUNTIME"
