#!/bin/bash
set -euo pipefail
umask 077
dir="$HOME/.config/fluppy"
mkdir -p "$dir"
chmod 700 "$dir"
cd "$dir"
[ -e .gitignore ] || printf '*\n' > .gitignore
if [ ! -e messages.key ]; then
    if [ -e issued ]; then
        echo 'Нет messages.key. Нужен прежний ключ Fluppy.' >&2
        exit 1
    fi
    ( set -C; openssl rand 32 > messages.key )
fi
test "$(wc -c < messages.key)" -eq 32 || { echo 'Неверная длина messages.key' >&2; exit 1; }
chmod 600 messages.key
touch issued

if [ ! -f https.p12 ] || [ ! -f https.crt ] || [ ! -f https.pass ] || ! openssl x509 -in https.crt -noout -checkend 0 >/dev/null; then
    tmp=$(mktemp -d "$dir/.tls.XXXXXX")
    trap 'rm -f "$tmp/tls.key" "$tmp/https.crt" "$tmp/https.pass" "$tmp/https.p12" "$tmp/cert.cnf"; rmdir "$tmp"' EXIT
    cat > "$tmp/cert.cnf" <<'CONF'
[req]
prompt = no
distinguished_name = subject
x509_extensions = extensions
[subject]
CN = Fluppy Local
[extensions]
subjectAltName = IP:127.0.0.1
basicConstraints = critical,CA:false
keyUsage = critical,digitalSignature,keyEncipherment
extendedKeyUsage = serverAuth
CONF
    openssl rand -hex 32 > "$tmp/https.pass"
    openssl req -new -x509 -nodes -newkey rsa:3072 -sha256 -days 180 \
        -config "$tmp/cert.cnf" -keyout "$tmp/tls.key" -out "$tmp/https.crt" 2>"$tmp/openssl.log" || {
            cat "$tmp/openssl.log" >&2; rm -f "$tmp/openssl.log"; exit 1;
        }
    rm -f "$tmp/openssl.log"
    openssl pkcs12 -export -in "$tmp/https.crt" -inkey "$tmp/tls.key" \
        -out "$tmp/https.p12" -name fluppy -passout "file:$tmp/https.pass"
    mv "$tmp/https.pass" "$tmp/https.p12" "$tmp/https.crt" "$dir/"
fi
chmod 600 https.pass https.p12
