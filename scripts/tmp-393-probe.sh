#!/usr/bin/env bash
# TEMPORARY (M2-393): does a new connection wait 500 ms in the phone emulator's Wi-Fi? Removed before review.
set -u
lscpu | grep "Model name"
cat > "$RUNNER_TEMP/conn.sh" <<'G'
for i in 1 2 3 4 5 6 7 8 9 10 11 12; do
  a=$(date +%s%N); printf 'GET / HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n' | nc -w 5 "$1" "$2" >/dev/null; b=$(date +%s%N)
  echo -n "$(( (b - a) / 1000000 )) "
done; echo
G
adb push "$RUNNER_TEMP/conn.sh" /data/local/tmp/conn.sh >/dev/null
conn() { echo "$1 $2:$3 ms per connection: $(adb shell sh /data/local/tmp/conn.sh "$2" "$3")"; }
tests() {
  local a b; a=$(date +%s%N)
  adb shell am instrument -w -r -e class "$FIRST,$SECOND" dk.bjarkebjarke.tally.data.test/androidx.test.runner.AndroidJUnitRunner | grep -E "^OK|FAILURES|Failures"
  b=$(date +%s%N); echo "$1 pair of tests: $(( (b - a) / 1000000 )) ms"
}
both() { adb shell ip route get 10.0.2.2 | head -1; conn "$1" 10.0.2.2 8080; conn "$1" 10.0.2.2 9099; tests "$1"; }
both wifi-on
adb shell svc wifi disable; sleep 8; both wifi-off
adb shell svc wifi enable; sleep 15; both wifi-on-again
adb reverse tcp:8080 tcp:8080; conn reverse 127.0.0.1 8080
exit 0
