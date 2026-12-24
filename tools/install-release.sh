#!/bin/sh
set -eu

apk=$1
shift

select_wifi_transport() (
    canonical=$(printf '%s\n' "$phones" | awk '
        !/^adb-.+\._adb-tls-connect\._tcp$/ { exit 1 }
        {
            sub(/ \([0-9]+\)\._adb-tls-connect\._tcp$/, "._adb-tls-connect._tcp")
            if (NR == 1) first = $0
            else if ($0 != first) exit 1
        }
        END { print first }
    ') || return 1

    preferred=
    serial_number=
    while IFS= read -r transport; do
        reported=$("$@" -s "$transport" shell getprop ro.serialno 2>/dev/null) || return 1
        reported=$(printf '%s' "$reported" | tr -d '\r')
        case "$reported" in
            ''|[Uu][Nn][Kk][Nn][Oo][Ww][Nn]|*[![:alnum:]._-]*) return 1 ;;
        esac
        if [ -n "$serial_number" ] && [ "$reported" != "$serial_number" ]; then
            return 1
        fi
        serial_number=$reported
        if [ -z "$preferred" ] || [ "$transport" = "$canonical" ]; then
            preferred=$transport
        fi
    done <<EOF
$phones
EOF
    printf '%s\n' "$preferred"
)

devices=$("$@" devices)
ready=$(printf '%s\n' "$devices" | awk -F '\t' '$2 == "device" { print $1 }')
if [ -n "${SERIAL:-}" ]; then
    serial=$(printf '%s\n' "$ready" | awk '$0 == ENVIRON["SERIAL"]')
    if [ -z "$serial" ]; then
        printf 'Пристрій %s недоступний для ADB.\n' "$SERIAL" >&2
        exit 1
    fi
else
    phones=$(printf '%s\n' "$ready" | awk 'NF && $0 !~ /^emulator-/')
    count=$(printf '%s\n' "$phones" | awk 'NF { count++ } END { print count + 0 }')
    case "$count" in
        0)
            printf '%s\n' 'ADB не бачить авторизованого телефона. Перевірте adb devices -l.' >&2
            exit 1
            ;;
        1) serial=$phones ;;
        *)
            if ! serial=$(select_wifi_transport "$@"); then
                printf '%s\n' 'ADB бачить кілька підключень. Укажіть SERIAL:' "$phones" >&2
                exit 1
            fi
            ;;
    esac
fi
"$@" -s "$serial" install -r "$apk"
