#!/usr/bin/env bash
set -euo pipefail

# Generates a 4096-bit RSA PKCS12 signing keystore using OpenSSL (no Android Studio or JDK required)
# for signing Lyra release APKs locally or via GitHub Actions secrets.

OUT_DIR="${1:-./keystore-private}"
KEYSTORE_FILE="$OUT_DIR/lyra-release.p12"
KEY_ALIAS="${KEY_ALIAS:-lyra}"
STORE_PASS="${STORE_PASS:-$(openssl rand -base64 24 | tr -dc 'A-Za-z0-9' | head -c 24)}"

mkdir -p "$OUT_DIR"
chmod 700 "$OUT_DIR"

TMP_KEY="$OUT_DIR/tmp_key.pem"
TMP_CERT="$OUT_DIR/tmp_cert.pem"

openssl req -x509 -newkey rsa:4096 -sha256 -days 10000 -nodes \
  -keyout "$TMP_KEY" \
  -out "$TMP_CERT" \
  -subj "/CN=Lyra/O=mesflit/C=TR"

openssl pkcs12 -export \
  -in "$TMP_CERT" \
  -inkey "$TMP_KEY" \
  -out "$KEYSTORE_FILE" \
  -name "$KEY_ALIAS" \
  -passout "pass:$STORE_PASS"

rm -f "$TMP_KEY" "$TMP_CERT"
chmod 600 "$KEYSTORE_FILE"

B64_FILE="$OUT_DIR/keystore_base64.txt"
base64 -w 0 "$KEYSTORE_FILE" > "$B64_FILE"
chmod 600 "$B64_FILE"

cat > "$OUT_DIR/credentials.txt" <<EOF
ANDROID_KEY_ALIAS=$KEY_ALIAS
ANDROID_KEYSTORE_PASSWORD=$STORE_PASS
ANDROID_KEY_PASSWORD=$STORE_PASS
KEYSTORE_PATH=$KEYSTORE_FILE
EOF
chmod 600 "$OUT_DIR/credentials.txt"

echo "Keystore generated at: $KEYSTORE_FILE"
echo "Credentials saved at:  $OUT_DIR/credentials.txt (KEEP THIS PRIVATE AND BACKED UP!)"
