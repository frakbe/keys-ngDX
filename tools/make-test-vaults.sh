#!/usr/bin/env bash
# Generates Keys NG test vaults to check, on a device, that Keys NG DX accepts
# a correct vault and rejects tampered ones.
#
# Usage:
#   tools/make-test-vaults.sh RECIPIENT_PUBLIC_KEY.asc OUTPUT_DIR
#
# RECIPIENT_PUBLIC_KEY.asc is the public key of the PGPony key that will decrypt
# the vaults (export it from PGPony). Requires gpg (2.2+) and python3.
#
# The script creates two throw-away signing keys in a temporary GnuPG home:
#   - "trusted":  listed in trusted_signers of every vault
#   - "attacker": never trusted
# Import OUTPUT_DIR/keys/trusted-public.asc and attacker-public.asc into PGPony
# (public keys only), then copy the vault folders to the phone.
#
# Expected results:
#   01-ok                    opens; banner "Firme verificate"
#   02-not-encrypted         rejected: catalog is a signed but NOT encrypted message
#   03-unsigned              rejected: catalog encrypted but not signed
#   04-untrusted-signer      rejected: catalog signed by the attacker key
#   05-record-swapped        vault opens; the entry "Banca" is rejected (hash mismatch)
#   06-record-attacker       vault opens; the entry "Banca" is rejected: its record is signed
#                            by the attacker (the catalog hash matches, so only the
#                            signature check can catch it)
#   07-unsigned-relaxed      opens with the warning "Il vault non richiede firme"
#                            (only on a device that never pinned this folder)
#   08-weakened-policy       copy its files OVER an already opened 01-ok folder:
#                            the app must ask to approve "Verifica delle firme disattivata"
#   09-signed-policy-update  copy its files OVER an already opened 01-ok folder:
#                            a new trusted signer is added with a newer vault.json.sig
#                            signed by the trusted key -> accepted without asking
#   10-tree-startup-view     rejected: vault.json contains an unknown key (as on desktop)
set -euo pipefail

if [[ $# -ne 2 ]]; then
    sed -n '2,12p' "$0" >&2
    exit 2
fi

RECIPIENT_KEY=$1
OUT=$2
mkdir -p "$OUT"
OUT=$(cd "$OUT" && pwd)

GNUPGHOME=$(mktemp -d)
export GNUPGHOME
trap 'gpgconf --kill all >/dev/null 2>&1 || true; rm -rf "$GNUPGHOME"' EXIT

gpg_() { gpg --batch --yes --quiet --no-tty "$@"; }

gpg_ --import "$RECIPIENT_KEY"
RECIPIENT=$(gpg --batch --with-colons --show-keys "$RECIPIENT_KEY" | awk -F: '/^fpr/ {print $10; exit}')
gpg_ --passphrase '' --quick-gen-key 'Keys NG DX test trusted <trusted@example.invalid>' ed25519 sign 0
gpg_ --passphrase '' --quick-gen-key 'Keys NG DX test attacker <attacker@example.invalid>' ed25519 sign 0
TRUSTED=$(gpg --batch --with-colons --list-keys trusted@example.invalid | awk -F: '/^fpr/ {print $10; exit}')
ATTACKER=$(gpg --batch --with-colons --list-keys attacker@example.invalid | awk -F: '/^fpr/ {print $10; exit}')
gpg_ --quick-set-ownertrust "$RECIPIENT" 6 2>/dev/null || echo "$RECIPIENT:6:" | gpg_ --import-ownertrust

mkdir -p "$OUT/keys"
gpg_ --armor --export "$TRUSTED" >"$OUT/keys/trusted-public.asc"
gpg_ --armor --export "$ATTACKER" >"$OUT/keys/attacker-public.asc"

encrypt_signed() { gpg_ --trust-model always --recipient "$RECIPIENT" --local-user "$2" --sign --encrypt --output "$3" "$1"; }
encrypt_only() { gpg_ --trust-model always --recipient "$RECIPIENT" --encrypt --output "$2" "$1"; }

ENTRY_ID=0b6f7d3e-8a43-4a51-9d0e-6d9f0b3a2c11
OTHER_ID=7c1e2d3f-4a5b-4c6d-8e7f-901a2b3c4d5e
FOLDER_ID=5d1c2b8e-1f4a-4c7e-9a2b-3c4d5e6f7a8b
WORK=$(mktemp -d)

# --- plaintext objects (canonical JSON as written by Keys NG) ---
python3 - "$WORK" "$ENTRY_ID" "$OTHER_ID" "$FOLDER_ID" <<'PY'
import json, sys
work, entry_id, other_id, folder_id = sys.argv[1:]
def dump(name, obj):
    with open(f"{work}/{name}", "w", encoding="utf-8") as f:
        f.write(json.dumps(obj, ensure_ascii=False, sort_keys=True, separators=(",", ":")))
common = {"schema": 1, "created_at": "2026-12-01T10:00:00Z", "updated_at": "2026-12-01T10:00:00Z"}
dump("entry.json", {**common, "id": entry_id, "title": "Banca", "kind": "account", "usernames": ["mario.rossi"],
    "password": "Corretto-Cavallo-Batteria-42", "notes": "Voce di prova.", "custom_fields": {"PIN": "1234"},
    "totp": [{"secret": "JBSWY3DPEHPK3PXP", "issuer": "Banca", "account_name": "mario", "algorithm": "SHA1", "digits": 6, "period": 30}],
    "actions": [{"type": "url", "url": "https://banca.example.com/login", "shell": False}],
    "tags": ["finanza"], "folder_id": folder_id, "revision": 1})
dump("entry-attacker.json", {**common, "id": entry_id, "title": "Banca", "kind": "account", "usernames": ["mario.rossi"],
    "password": "phished", "notes": "", "custom_fields": {}, "totp": [],
    "actions": [{"type": "url", "url": "https://banca-login.attacker.example", "shell": False}],
    "tags": [], "folder_id": folder_id, "revision": 1})
dump("other.json", {**common, "id": other_id, "title": "Wi-Fi casa", "kind": "account", "usernames": [],
    "password": "wifi-di-prova", "notes": "", "custom_fields": {}, "totp": [], "actions": [], "tags": [],
    "folder_id": None, "revision": 1})
dump("folders.json", {"schema": 1, "folders": [{"id": folder_id, "name": "Finanza", "parent_id": None,
    "created_at": "2026-12-01T10:00:00Z", "updated_at": "2026-12-01T10:00:00Z"}]})
PY

vault_json() { # $1=dir $2=require_signature $3=trusted list (json) $4=extra json or ""
    python3 - "$1/vault.json" "$RECIPIENT" "$TRUSTED" "$2" "$3" "${4:-}" <<'PY'
import json, sys
path, recipient, signer, require, trusted, extra = sys.argv[1:]
data = {"schema": 1, "recipients": [recipient], "signer": signer if require == "true" else None,
        "trusted_signers": json.loads(trusted), "require_signature": require == "true", "catalog_privacy": "full"}
if extra:
    data.update(json.loads(extra))
open(path, "w").write(json.dumps(data, indent=2, sort_keys=True) + "\n")
PY
}

catalog_json() { # $1=dir (records already written) -> $WORK/catalog-$name.json
    python3 - "$1" "$WORK" "$ENTRY_ID" "$OTHER_ID" "$FOLDER_ID" <<'PY'
import hashlib, json, sys
vault, work, entry_id, other_id, folder_id = sys.argv[1:]
def h(uuid):
    return hashlib.sha256(open(f"{vault}/records/{uuid}.gpg", "rb").read()).hexdigest()
folders = json.load(open(f"{work}/folders.json"))["folders"]
catalog = {"schema": 1, "folders": folders, "items": [
    {"id": entry_id, "title": "Banca", "kind": "account", "usernames": ["mario.rossi"], "tags": ["finanza"],
     "url_hosts": ["banca.example.com"], "capabilities": ["password", "totp", "url"], "revision": 1,
     "ciphertext_sha256": h(entry_id), "folder_id": folder_id},
    {"id": other_id, "title": "Wi-Fi casa", "kind": "account", "usernames": [], "tags": [], "url_hosts": [],
     "capabilities": ["password"], "revision": 1, "ciphertext_sha256": h(other_id), "folder_id": None}]}
open(f"{work}/catalog.json", "w").write(json.dumps(catalog, sort_keys=True, separators=(",", ":")))
PY
}

policy_statement() { # $1=dir $2=revision : signs a vault.json.sig with the trusted key
    python3 - "$1/vault.json" "$2" "$WORK/statement.json" <<'PY'
import hashlib, json, sys
path, revision, out = sys.argv[1:]
digest = hashlib.sha256(open(path, "rb").read()).hexdigest()
open(out, "w").write(json.dumps({"purpose": "keys-ng-vault-policy", "revision": int(revision), "schema": 1,
                                 "vault_json_sha256": digest}, sort_keys=True, separators=(",", ":")))
PY
    gpg_ --local-user "$TRUSTED" --sign --output "$1/vault.json.sig" "$WORK/statement.json"
}

make_vault() { # $1=name $2=require_signature $3=catalog mode (signed|unsigned|attacker|plain)
    local dir="$OUT/$1"
    rm -rf "$dir"
    mkdir -p "$dir/records"
    vault_json "$dir" "$2" "[\"$TRUSTED\"]"
    if [[ $2 == true ]]; then
        encrypt_signed "$WORK/entry.json" "$TRUSTED" "$dir/records/$ENTRY_ID.gpg"
        encrypt_signed "$WORK/other.json" "$TRUSTED" "$dir/records/$OTHER_ID.gpg"
        encrypt_signed "$WORK/folders.json" "$TRUSTED" "$dir/folders.gpg"
    else
        encrypt_only "$WORK/entry.json" "$dir/records/$ENTRY_ID.gpg"
        encrypt_only "$WORK/other.json" "$dir/records/$OTHER_ID.gpg"
        encrypt_only "$WORK/folders.json" "$dir/folders.gpg"
    fi
    catalog_json "$dir"
    case $3 in
        signed) encrypt_signed "$WORK/catalog.json" "$TRUSTED" "$dir/catalog.gpg" ;;
        unsigned) encrypt_only "$WORK/catalog.json" "$dir/catalog.gpg" ;;
        attacker) encrypt_signed "$WORK/catalog.json" "$ATTACKER" "$dir/catalog.gpg" ;;
        plain) gpg_ --local-user "$TRUSTED" --sign --output "$dir/catalog.gpg" "$WORK/catalog.json" ;;
    esac
    if [[ $2 == true ]]; then policy_statement "$dir" 1; fi
}

make_vault 01-ok true signed
make_vault 02-not-encrypted true plain
make_vault 03-unsigned true unsigned
make_vault 04-untrusted-signer true attacker

make_vault 05-record-swapped true signed
# Replace the record with another valid, trusted ciphertext: the catalog hash no longer matches.
encrypt_signed "$WORK/entry.json" "$TRUSTED" "$OUT/05-record-swapped/records/$ENTRY_ID.gpg"

make_vault 06-record-attacker true signed
encrypt_signed "$WORK/entry-attacker.json" "$ATTACKER" "$OUT/06-record-attacker/records/$ENTRY_ID.gpg"
catalog_json "$OUT/06-record-attacker"
encrypt_signed "$WORK/catalog.json" "$TRUSTED" "$OUT/06-record-attacker/catalog.gpg"

make_vault 07-unsigned-relaxed false unsigned

# 08: same objects as 01-ok, but vault.json disables signatures; no valid statement.
rm -rf "$OUT/08-weakened-policy"
cp -r "$OUT/01-ok" "$OUT/08-weakened-policy"
vault_json "$OUT/08-weakened-policy" false "[\"$TRUSTED\"]"
rm -f "$OUT/08-weakened-policy/vault.json.sig"

# 09: adds the attacker key as trusted signer, authenticated by a newer statement signed by the trusted key.
rm -rf "$OUT/09-signed-policy-update"
cp -r "$OUT/01-ok" "$OUT/09-signed-policy-update"
vault_json "$OUT/09-signed-policy-update" true "[\"$TRUSTED\", \"$ATTACKER\"]"
policy_statement "$OUT/09-signed-policy-update" 2

rm -rf "$OUT/10-tree-startup-view"
cp -r "$OUT/01-ok" "$OUT/10-tree-startup-view"
vault_json "$OUT/10-tree-startup-view" true "[\"$TRUSTED\"]" '{"tree_startup_view": "compact"}'
rm -f "$OUT/10-tree-startup-view/vault.json.sig"

rm -rf "$WORK"
echo "Vault di test creati in $OUT"
echo "Firmatario attendibile: $TRUSTED"
echo "Firmatario non attendibile: $ATTACKER"
echo "Importa in PGPony: $OUT/keys/trusted-public.asc e $OUT/keys/attacker-public.asc"
