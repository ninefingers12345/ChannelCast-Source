#!/usr/bin/env bash
set -euo pipefail
umask 077
: "${VERSION_NAME:?}" "${VERSION_CODE:?}" "${DISTRIBUTION_REPO:?}" "${KEYSTORE_BASE64:?}"
: "${CHANNELCAST_STORE_PASSWORD:?}" "${CHANNELCAST_KEY_ALIAS:?}" "${CHANNELCAST_KEY_PASSWORD:?}"
[[ "${EXPECTED_CERT,,}" =~ ^[a-f0-9]{64}$ ]]
export CHANNELCAST_KEYSTORE
CHANNELCAST_KEYSTORE="$(mktemp "$RUNNER_TEMP/jellycast.XXXXXXXX")"
trap 'rm -f "$CHANNELCAST_KEYSTORE"' EXIT
printf '%s' "$KEYSTORE_BASE64" | base64 --decode > "$CHANNELCAST_KEYSTORE"
unset KEYSTORE_BASE64
gradle --no-daemon -p tv :app:assembleRelease \
  "-PjellycastVersionName=$VERSION_NAME" "-PjellycastVersionCode=$VERSION_CODE" \
  "-PjellycastDistributionRepo=$DISTRIBUTION_REPO" "-PjellycastTrendingOrigin=${JELLYCAST_TRENDING_ORIGIN:-}"
mkdir -p out
cp tv/app/build/outputs/apk/release/app-release.apk out/ChannelCast-TV.apk
tools="${ANDROID_HOME:?}/build-tools/35.0.0"
cert="$("$tools/apksigner" verify --verbose --print-certs out/ChannelCast-TV.apk | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')"
[[ "$cert" == "${EXPECTED_CERT,,}" ]]
badging="$("$tools/aapt" dump badging out/ChannelCast-TV.apk)"
[[ "$badging" == *"package: name='local.channelcast.tv' versionCode='$VERSION_CODE' versionName='$VERSION_NAME'"* ]]
[[ "$badging" == *"leanback-launchable-activity:"* ]]
(
  cd out
  sha256sum ChannelCast-TV.apk > ChannelCast-TV.apk.sha256
  sha="$(cut -d ' ' -f 1 ChannelCast-TV.apk.sha256)"
  jq -n --arg versionName "$VERSION_NAME" --argjson versionCode "$VERSION_CODE" \
    --arg sha256 "$sha" '{packageId: "local.channelcast.tv", $versionName, $versionCode, $sha256}' > channelcast-update.json
)
