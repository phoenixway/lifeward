#!/bin/sh
set -eu
umask 077

if [ ! -e .signing ]; then
    temporary=$(mktemp -d .signing.tmp.XXXXXX)
    trap 'rm -rf -- "$temporary"' EXIT
    trap 'exit 1' HUP INT TERM

    password=$(openssl rand -hex 32)
    printf '%s\n' "$password" > "$temporary/password"
    keytool -genkeypair -noprompt \
        -keystore "$temporary/john-app.p12" -storetype PKCS12 \
        -storepass:file "$temporary/password" -alias john-app \
        -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=John App'
    mv -T -n -- "$temporary" .signing
fi

if [ ! -s .signing/john-app.p12 ] || [ ! -s .signing/password ]; then
    printf '%s\n' 'У .signing бракує ключа або пароля для підпису release APK.' >&2
    exit 1
fi
