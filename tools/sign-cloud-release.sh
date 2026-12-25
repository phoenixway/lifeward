#!/bin/sh
set -eu

if [ ! -s .signing/john-app.p12 ] || [ ! -s .signing/password ]; then
    echo 'Потрібні початкові .signing/john-app.p12 і .signing/password з ПК першої збірки.' >&2
    exit 1
fi

if [ -z "${1:-}" ]; then
    echo 'Вкажіть номер запуску GitHub Actions, наприклад make sign-cloud-release RUN_ID=123456' >&2
    exit 1
fi

signer=${APKSIGNER:-apksigner}
if ! command -v "$signer" >/dev/null 2>&1; then
    echo 'Укажіть шлях до apksigner з Android SDK Build Tools у змінній APKSIGNER.' >&2
    exit 1
fi

run_commit=$(gh run view "$1" --json headSha --jq .headSha)
if [ "$run_commit" != "$(git rev-parse HEAD)" ]; then
    echo 'Виберіть збірку поточного коміту.' >&2
    exit 1
fi

output=app/build/cloud
mkdir -p "$output"
temporary=$(mktemp -d "$output/sign.XXXXXX")
trap 'rm -rf -- "$temporary"' EXIT
gh run download "$1" --name john-app-release-unsigned --dir "$temporary"
"$signer" sign --ks .signing/john-app.p12 --ks-key-alias john-app \
    --ks-pass file:.signing/password --key-pass file:.signing/password \
    --out "$temporary/app-release.apk" "$temporary/app-release-unsigned.apk"
"$signer" verify --print-certs "$temporary/app-release.apk"
mv "$temporary/app-release.apk" "$output/john-app-$1.apk"
echo "Підписано $output/john-app-$1.apk"
