#!/usr/bin/env bash
# Does an installed release update itself? Runs on an emulator with root (update-test.yml): the real
# APKs, the real GitHub and Android's own installer.
#
#   scripts/update_test.sh <older.apk> <version it should become> <scenario>...
set -euo pipefail

app=io.github.rudolfhk.audiosaver
apk=$1 new=$2
shift 2

adb root
sleep 3
adb wait-for-device

on_phone() { adb shell "$@" | tr -d '\r'; }
installed() { on_phone dumpsys package "$app" | sed -n 's/^ *versionName=//p' | head -n 1; }

# Writes one of the app's settings files, as the app itself would have left it.
settings() {
  local dir="/data/data/$app/shared_prefs" owner
  owner=$(on_phone stat -c %u "/data/data/$app")
  printf "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>%s</map>\n" "$2" |
    adb shell "mkdir -p $dir && cat > $dir/$1.xml && chown $owner:$owner $dir $dir/$1.xml && chmod 771 $dir && chmod 660 $dir/$1.xml && restorecon -R $dir"
}

asked() { settings updates "<long name=\"last_check\" value=\"$((($(on_phone date +%s) - $1 * 3600) * 1000))\" />"; }

# A phone with the older release and automatic updates on, used once and put aside: the app isn't
# running, only its background job is left. $1: hours since the app last asked GitHub (it knew of
# nothing newer then). $2: "Install unknown apps" for Media Keep, allow or default.
phone() {
  adb uninstall "$app" > /dev/null 2>&1 || true
  adb install "$apk" > /dev/null
  adb shell pm grant "$app" android.permission.POST_NOTIFICATIONS 2> /dev/null || true # Android 13 and newer
  adb shell appops set "$app" REQUEST_INSTALL_PACKAGES "$2"
  settings advanced '<int name="schema" value="3" /><boolean name="auto_install" value="true" />'
  asked 0
  adb logcat -c
  adb shell am start -W -n "$app/.MainActivity" | grep -E "Status|Error" || true
  sleep 6
  adb shell input keyevent KEYCODE_HOME
  sleep 4
  adb shell "am kill $app; sleep 1; kill -9 \$(pidof $app) 2> /dev/null" || true
  asked "$1"
  echo "installed: $(installed), app process: $(on_phone pidof "$app" || echo none)"
}

run_job() { echo "job: $(on_phone cmd jobscheduler run -f "$app" 1)"; }

# Waits up to $1 seconds for the new version.
wait_for_update() {
  local start=$SECONDS
  while [ $((SECONDS - start)) -lt "$1" ]; do
    if [ "$(installed)" = "$new" ]; then echo "updated to $new after $((SECONDS - start)) s"; return 0; fi
    sleep 3
  done
  echo "still $(installed) after $1 s"
  return 1
}

notification() { on_phone dumpsys notification --noredact | grep -E "android.(title|text)=" | grep -iE "Media Keep|Updated to|install" | sort -u | sed 's/^ */notification: /' || true; }
memory() { on_phone cat "/data/data/$app/shared_prefs/$1.xml" 2> /dev/null | grep -E "name=" | sed "s/^ */$1: /" || true; }
details() {
  memory updates; memory auto_updates
  adb logcat -d | grep -iE "PackageInstaller|InstallPackage|AndroidRuntime|$app" | grep -viE "ActivityTaskManager|InputMethod|WindowManager|chatty" | tail -n 25 || true
}

failed=0
for scenario in "$@"; do
  echo "::group::$scenario"
  case "$scenario" in
    asked-12h-ago) phone 12 allow; run_job; wait_for_update 60 || true; memory updates ;;
    asked-25h-ago) phone 25 allow; run_job; wait_for_update 120 || { failed=1; details; }; notification ;;
    no-permission)
      phone 25 default; run_job; wait_for_update 40 || true; notification; memory auto_updates
      echo "now the user allows it"
      adb shell appops set "$app" REQUEST_INSTALL_PACKAGES allow
      run_job; wait_for_update 60 || true ;;
    by-itself) # nothing forced: how long does Android take?
      phone 25 allow
      on_phone dumpsys jobscheduler "$app" | grep -E "JOB #|Required|Satisfied|Unsatisfied|Run time|Backoff|Enqueue" | head -n 14
      wait_for_update 1500 || { failed=1; details; } ;;
  esac
  echo "RESULT $scenario: $(installed)"
  echo "::endgroup::"
done
exit "$failed"
