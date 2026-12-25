#!/usr/bin/env bash
# Creates Media Keep's permanent release key on your own computer and, when the GitHub CLI is
# signed in, stores it as the four secrets the Release workflow signs with. Run it once:
#
#   scripts/create-release-key.sh [where/to/put/mediakeep-release.p12]
#
# Keep the key file and its password safe (a password manager plus a backup). Every future
# version must be signed with this key, or Android won't install it over the old one.
# The key never leaves your computer except as encrypted GitHub secrets.
set -euo pipefail

repo="RudolfHK/yt-dwnl-app"
alias_name="mediakeep"
out="${1:-$HOME/mediakeep-release.p12}"

if [ -e "$out" ]; then
  echo "$out exists already. A second key would break updates, so nothing was changed." >&2
  exit 1
fi
# keytool comes with every JDK. Android Studio brings one, so look in its usual places too
# (Windows in Git Bash, macOS, Linux).
if ! command -v keytool >/dev/null 2>&1; then
  for dir in "/c/Program Files/Android/Android Studio/jbr/bin" \
    "/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin" \
    "$HOME/android-studio/jbr/bin" "/opt/android-studio/jbr/bin" "/snap/android-studio/current/jbr/bin"; do
    if [ -e "$dir/keytool" ] || [ -e "$dir/keytool.exe" ]; then
      PATH="$dir:$PATH"
      break
    fi
  done
fi
if ! command -v keytool >/dev/null 2>&1; then
  echo "keytool not found. It is in Android Studio's folder, under jbr/bin. Add that folder first, for example:" >&2
  # shellcheck disable=SC2016 # printed as is, for copying
  echo '  export PATH="/c/Program Files/Android/Android Studio/jbr/bin:$PATH"' >&2
  exit 1
fi

read -r -s -p "Password for the new key (12 characters or more): " password; echo
if [ "${#password}" -lt 12 ]; then
  echo "Too short." >&2
  exit 1
fi
read -r -s -p "The same password again: " again; echo
if [ "$password" != "$again" ]; then
  echo "The passwords differ." >&2
  exit 1
fi
export MK_KEY_PASSWORD="$password"

# PKCS12 uses one password for the file and the key. RSA 4096, valid for 100 years.
keytool -genkeypair -keystore "$out" -storetype PKCS12 -alias "$alias_name" \
  -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=Media Keep" \
  -storepass:env MK_KEY_PASSWORD -keypass:env MK_KEY_PASSWORD >/dev/null
chmod 600 "$out"
# Without carriage returns, which keytool on Windows may print.
fingerprint=$(keytool -list -v -keystore "$out" -storepass:env MK_KEY_PASSWORD -alias "$alias_name" \
  | tr -d '\r' | sed -n 's/^[[:space:]]*SHA256:[[:space:]]*//p' | head -n 1)

echo
echo "Key created: $out"
echo "Certificate SHA-256: $fingerprint"
echo "Back up this file and the password now. Without them no update can be installed over this version."
echo

stored=no
if command -v gh >/dev/null 2>&1 && gh auth status >/dev/null 2>&1; then
  read -r -p "Store it as GitHub secrets of $repo now? [y/N] " answer
  if [ "$answer" = "y" ] || [ "$answer" = "Y" ]; then
    base64 < "$out" | tr -d '\n' | gh secret set AUDIOSAVER_KEYSTORE_BASE64 --repo "$repo"
    printf '%s' "$password" | gh secret set AUDIOSAVER_KEYSTORE_PASSWORD --repo "$repo"
    printf '%s' "$alias_name" | gh secret set AUDIOSAVER_KEY_ALIAS --repo "$repo"
    printf '%s' "$password" | gh secret set AUDIOSAVER_KEY_PASSWORD --repo "$repo"
    printf '%s' "$fingerprint" | gh variable set RELEASE_CERT_SHA256 --repo "$repo"
    stored=yes
    echo "Stored the four secrets and the variable RELEASE_CERT_SHA256."
  fi
fi

if [ "$stored" = "no" ]; then
  base64 < "$out" | tr -d '\n' > "$out.base64.txt"
  chmod 600 "$out.base64.txt"
  cat <<STEPS
Add these on GitHub: $repo > Settings > Secrets and variables > Actions.
Secrets (New repository secret):
  AUDIOSAVER_KEYSTORE_BASE64   the text in $out.base64.txt (delete that file afterwards)
  AUDIOSAVER_KEYSTORE_PASSWORD your password
  AUDIOSAVER_KEY_ALIAS         $alias_name
  AUDIOSAVER_KEY_PASSWORD      your password again
Variable (Variables tab, optional but recommended, makes a release with any other key fail):
  RELEASE_CERT_SHA256          $fingerprint
STEPS
fi
echo
echo "Then publish the first release: Actions > Release > Run workflow, version 1.0.0."
