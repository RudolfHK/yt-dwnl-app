#!/usr/bin/env bash
# Does an installed version update itself? Runs on an emulator with root (update-test.yml), with
# Android's own background jobs and package installer.
#
#   scripts/update_test.sh <older.apk> <newer version> <scenario>...
#
# With NEW_APK, api.github.com on the emulator is fake_github.py, which offers that APK. Without it,
# the older release asks the real GitHub.
set -euo pipefail

app=io.github.rudolfhk.audiosaver
apk=$1 new=$2
shift 2
here=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d)
trap 'kill $(jobs -p) 2> /dev/null || true' EXIT

on_phone() { adb shell "$@" | tr -d '\r'; }
installed() { on_phone dumpsys package "$app" | sed -n 's/^ *versionName=//p' | head -n 1; }

# api.github.com becomes this computer: a certificate the emulator trusts, and its hosts file. Up to
# Android 13, where the trusted certificates are plain files.
fake_github() {
  openssl req -x509 -newkey rsa:2048 -nodes -days 30 -subj "/CN=Update test" -addext "basicConstraints=critical,CA:TRUE" \
    -keyout "$tmp/ca.key" -out "$tmp/ca.pem" 2> /dev/null
  openssl req -newkey rsa:2048 -nodes -subj "/CN=api.github.com" -keyout "$tmp/server.key" -out "$tmp/server.csr" 2> /dev/null
  openssl x509 -req -in "$tmp/server.csr" -CA "$tmp/ca.pem" -CAkey "$tmp/ca.key" -CAcreateserial -days 30 \
    -extfile <(echo "subjectAltName=DNS:api.github.com") -out "$tmp/server.pem" 2> /dev/null
  cat "$tmp/server.key" >> "$tmp/server.pem"
  python3 "$here/fake_github.py" 8443 "$tmp/server.pem" "$NEW_APK" "$new" "$tmp/published" 2> "$tmp/requests.log" &

  local certs=/system/etc/security/cacerts copy=/data/local/tmp/certs
  local name
  name="$(openssl x509 -subject_hash_old -noout -in "$tmp/ca.pem").0"
  printf '127.0.0.1 localhost\n127.0.0.1 api.github.com\n' > "$tmp/hosts"
  adb shell "rm -rf $copy && cp -r $certs $copy"
  adb push "$tmp/ca.pem" "$copy/$name" > /dev/null
  adb push "$tmp/hosts" /data/local/tmp/hosts > /dev/null
  adb shell "mount -t tmpfs tmpfs $certs && cp $copy/* $certs/ && chown root:root $certs/* && chmod 755 $certs && chmod 644 $certs/* && chcon u:object_r:system_file:s0 $certs $certs/*"
  adb shell "chmod 644 /data/local/tmp/hosts && chcon u:object_r:system_file:s0 /data/local/tmp/hosts && mount --bind /data/local/tmp/hosts /system/etc/hosts"
  adb reverse tcp:443 tcp:8443 > /dev/null
}

# Writes one of the app's settings files, as the app itself would have left it.
settings() {
  local dir="/data/data/$app/shared_prefs" owner
  owner=$(on_phone stat -c %u "/data/data/$app")
  printf "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>%s</map>\n" "$2" |
    adb shell "mkdir -p $dir && cat > $dir/$1.xml && chown $owner:$owner $dir $dir/$1.xml && chmod 771 $dir && chmod 660 $dir/$1.xml && restorecon -R $dir" 2> /dev/null
}

# The older version, freshly installed, automatic updates on. $1: "Install unknown apps" for Media
# Keep, allow or default (not allowed).
phone() {
  adb uninstall "$app" > /dev/null 2>&1 || true
  adb install "$apk" > /dev/null
  adb shell pm grant "$app" android.permission.POST_NOTIFICATIONS 2> /dev/null || true # Android 13 and newer
  adb shell appops set "$app" REQUEST_INSTALL_PACKAGES "$1"
  settings advanced '<int name="schema" value="3" /><boolean name="auto_install" value="true" />'
  adb logcat -c
  echo "installed: $(installed)"
}

open_app() {
  adb shell am start -W -n "$app/.MainActivity" | grep -E "Error" || true
  sleep 8
}

close_app() {
  adb shell input keyevent KEYCODE_HOME
  sleep 4
}

# A phone lying on the table: the app isn't running, only its background jobs are left. $1: hours
# since it last asked GitHub, and knew of nothing newer then.
put_aside() {
  close_app
  adb shell "am kill $app; sleep 1; kill -9 \$(pidof $app) 2> /dev/null" || true
  settings updates "<long name=\"last_check\" value=\"$((($(on_phone date +%s) - $1 * 3600) * 1000))\" /><long name=\"answered_at\" value=\"1\" />"
}

# Android's next regular run, now.
run_job() { echo "regular run: $(on_phone cmd jobscheduler run -f "$app" 1)"; }

# Waits up to $1 seconds for the new version.
updated() {
  local start=$SECONDS
  while [ $((SECONDS - start)) -lt "$1" ]; do
    if [ "$(installed)" = "$new" ]; then echo "updated to $new after $((SECONDS - start)) s"; return 0; fi
    sleep 3
  done
  echo "still $(installed) after $1 s"
  return 1
}

notifications() { on_phone dumpsys notification --noredact | sed -n 's/^ *android.\(title\|text\)=[A-Za-z]* (\(.*\))$/notification: \2/p' | grep -iE "Media Keep|Updated to|install" | sort -u || true; }

details() {
  on_phone dumpsys jobscheduler "$app" | grep -E "JOB #|Required|Unsatisfied|Satisfied|Backoff|Run time" | head -n 24 || true
  on_phone "cat /data/data/$app/shared_prefs/updates.xml /data/data/$app/shared_prefs/auto_updates.xml" | grep "name=" || true
  if [ -s "$tmp/requests.log" ]; then tail -n 12 "$tmp/requests.log"; fi
  adb logcat -d | grep -iE "PackageInstaller|AndroidRuntime|$app" | grep -viE "ActivityTaskManager|InputMethod|WindowManager" | tail -n 30 || true
}

scenario() {
  case "$1" in
    # The regular run does everything alone. It last asked more than a day ago.
    background) phone allow; open_app; put_aside 25; run_job; updated 120 ;;

    # Only with NEW_APK: the release comes out two hours after the app last asked.
    released-later)
      rm -f "$tmp/published"; phone allow; open_app; put_aside 2; touch "$tmp/published"; run_job; updated 120 ;;

    # Only with NEW_APK: found while the app is open. Nothing is forced from here on.
    after-closing) touch "$tmp/published"; phone allow; open_app; close_app; updated 1200 ;;

    # Only with NEW_APK: without the permission there is a notification, and with it the update goes through.
    permission-later)
      touch "$tmp/published"; phone default; open_app; put_aside 25; run_job
      if updated 40; then echo "it must not install without the permission"; return 1; fi
      notifications
      adb shell appops set "$app" REQUEST_INSTALL_PACKAGES allow
      run_job; updated 120 ;;
    *) echo "unknown scenario: $1"; return 1 ;;
  esac
}

adb root > /dev/null
sleep 3
adb wait-for-device
if [ -n "${NEW_APK:-}" ]; then fake_github; fi

failed=0
for name in "$@"; do
  echo "::group::$name"
  if scenario "$name"; then result=ok; else result=FAILED; failed=1; details; fi
  notifications
  echo "::endgroup::"
  echo "RESULT $name: $result, installed: $(installed)"
done
exit "$failed"
