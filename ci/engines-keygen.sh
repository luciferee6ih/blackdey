#!/usr/bin/env bash
# Makes the Ed25519 key pair that signs engines.json (in-app engine downloads).
#
#   ci/engines-keygen.sh [private-key-file]     (default: ./engines-signing-key.pem)
#
# Writes the PRIVATE key to the file (mode 600; it refuses to overwrite) and prints the PUBLIC key.
#   * Private key: keep it offline and put its full PEM text in the repository secret
#     ENGINES_SIGNING_KEY. Never commit it. Whoever has it can sign engines the app will load.
#   * Public key (one base64 line): build the app with it, as the ENGINES_PUBKEY secret / environment
#     variable or -PenginesPubkey=<key>. Without it the app keeps in-app downloads off.
# Losing the private key means a new pair and an app update carrying the new public key.
set -euo pipefail

out="${1:-engines-signing-key.pem}"
if [ -e "$out" ]; then
  echo "$out already exists; not overwriting it." >&2
  exit 1
fi
command -v openssl >/dev/null || { echo "openssl is required" >&2; exit 1; }
umask 077
openssl genpkey -algorithm ed25519 -out "$out"
chmod 600 "$out"
pub="$(openssl pkey -in "$out" -pubout -outform DER | tail -c 32 | base64 | tr -d '\n')"
echo "Private key written to: $out  (keep it secret; store it as ENGINES_SIGNING_KEY)"
echo "Public key (ENGINES_PUBKEY):"
echo "$pub"
