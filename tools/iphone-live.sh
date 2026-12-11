#!/bin/sh
# CineXDR on the iPhone plugged into this Mac, built again, put on it and opened each time the code changes (as near to a live reload as
# Kotlin/Native allows: each round links the app again). For trying things by hand, never for a release: those stay unsigned (tools/iphone.sh device).
# Signs with this Mac's "Apple Development" certificate and a development profile (from Xcode) that names the phone and covers com.cinexdr.app.
#   tools/iphone-live.sh          watch and reinstall on every change
#   tools/iphone-live.sh once     build and install once; "install" puts the last build on again
# FAST=1 builds it optimised, as a release is (slower to link): a debug build scrolls less smoothly, so judge smoothness with FAST=1.
# DEVICE=<udid> picks a phone when more than one is plugged in; WATCH= the folders watched.
set -e
cd "$(dirname "$0")/.."
APP=iosApp/build/phone/CineXDR.app
ID=$(/usr/libexec/PlistBuddy -c "Print :CFBundleIdentifier" iosApp/Info.plist)
WATCH=${WATCH:-"shared/src/commonMain shared/src/iosMain shared/src/skikoMain shared/src/commonMain/composeResources iosApp/main.swift iosApp/Engine.m iosApp/Info.plist"}

# The phone: the one on a cable.
if [ -z "$DEVICE" ]; then
  xcrun devicectl list devices --json-output /tmp/streamlah-devices.json >/dev/null
  DEVICE=$(python3 -I -c "
import json; d = json.load(open('/tmp/streamlah-devices.json'))['result']['devices']
w = [x['hardwareProperties']['udid'] for x in d if x['connectionProperties'].get('transportType') == 'wired' and x['hardwareProperties'].get('reality') == 'physical']
print(w[0] if w else '')")
fi
[ -n "$DEVICE" ] || { echo "No iPhone on a cable (unlocked, trusting this Mac, Developer Mode on)."; exit 1; }

# A development profile naming this phone whose app id covers ours (its own, or the team's "*"), newest first.
PROFILE=""; TEAM=""
ls -t "$HOME/Library/Developer/Xcode/UserData/Provisioning Profiles/"*.mobileprovision "$HOME/Library/MobileDevice/Provisioning Profiles/"*.mobileprovision 2>/dev/null > /tmp/streamlah-profiles.txt || true
while IFS= read -r f; do
  security cms -D -i "$f" > /tmp/streamlah-profile.plist 2>/dev/null || continue
  grep -q "$DEVICE" /tmp/streamlah-profile.plist || continue
  T=$(/usr/libexec/PlistBuddy -c "Print :TeamIdentifier:0" /tmp/streamlah-profile.plist)
  A=$(/usr/libexec/PlistBuddy -c "Print :Entitlements:application-identifier" /tmp/streamlah-profile.plist)
  if [ "$A" = "$T.$ID" ] || [ "$A" = "$T.*" ]; then PROFILE=$f; TEAM=$T; break; fi
done < /tmp/streamlah-profiles.txt
[ -n "$PROFILE" ] || { echo "No development profile names this phone ($DEVICE) for $ID: make one in Xcode."; exit 1; }
# The certificate the profile was made for.
security cms -D -i "$PROFILE" > /tmp/streamlah-profile.plist
HAVE=$(security find-identity -p codesigning -v)
SIGN=""
for H in $(python3 -I -c "
import plistlib, hashlib
for c in plistlib.load(open('/tmp/streamlah-profile.plist', 'rb'))['DeveloperCertificates']: print(hashlib.sha1(c).hexdigest().upper())"); do
  case "$HAVE" in *"$H"*) SIGN=$H; break ;; esac
done
[ -n "$SIGN" ] || { echo "This Mac hasn't the certificate of $PROFILE."; exit 1; }
# The app id it is signed for: ours, or the one an install already there was signed for (Sideloadly's adds the team's at the end),
# so it is upgraded in place, keeping what the app has kept. Learnt from the phone's refusal, then remembered.
KNOWN=iosApp/build/phone-appid; APPID=$(cat $KNOWN 2>/dev/null || echo "$TEAM.$ID")
sign() {
  cat > /tmp/streamlah-ents.plist <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>application-identifier</key><string>$APPID</string>
  <key>com.apple.developer.team-identifier</key><string>$TEAM</string>
  <key>get-task-allow</key><true/>
</dict></plist>
EOF
  cp "$PROFILE" "$APP/embedded.mobileprovision"
  find "$APP/Frameworks" -name "*.dylib" -exec codesign --force -s "$SIGN" {} \; 2>/dev/null || true
  for fw in "$APP"/Frameworks/*.framework; do codesign --force -s "$SIGN" "$fw"; done
  codesign --force -s "$SIGN" --entitlements /tmp/streamlah-ents.plist "$APP"
}
put() { xcrun devicectl device install app --device "$DEVICE" "$APP" > /tmp/streamlah-install.txt 2>&1; }

# "install": the last build again, without building.
round() {
  if [ "$1" != install ]; then
    echo "── $(date +%H:%M:%S) building"
    sh tools/iphone.sh phone${FAST:+fast} || { echo "── build failed, waiting for the next change"; return 0; }
  fi
  sign
  echo "── $(date +%H:%M:%S) installing"
  if ! put; then
    WAS=$(sed -n "s/.*installed application's application-identifier string (\([^)]*\)).*/\1/p" /tmp/streamlah-install.txt | head -1)
    if [ -n "$WAS" ] && [ "$WAS" != "$APPID" ]; then APPID=$WAS; echo "$APPID" > $KNOWN; echo "── signed again as $APPID, as the app on the phone is"; sign; fi
    [ -n "$WAS" ] && put || { tail -12 /tmp/streamlah-install.txt; echo "── install failed (is the phone unlocked?)"; return 0; }
  fi
  xcrun devicectl device process launch --device "$DEVICE" --terminate-existing "$ID" >/dev/null 2>&1 || echo "── installed; open it on the phone (it may need unlocking)"
  echo "── $(date +%H:%M:%S) on the phone"
}

touch /tmp/streamlah-live.stamp
round "$1"
[ "$1" = once ] || [ "$1" = install ] && exit 0
echo "── watching for changes (Ctrl-C to stop)"
while :; do
  sleep 2
  # A change, then two quiet seconds (an editor saving several files at once is one round).
  if [ -n "$(find $WATCH -newer /tmp/streamlah-live.stamp -type f 2>/dev/null | head -1)" ]; then
    sleep 2; touch /tmp/streamlah-live.stamp; round
  fi
done
