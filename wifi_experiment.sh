#!/usr/bin/env bash
# Temporary (M2-393.1), reverted before review: the startup sets with the phone's Wi-Fi as booted, off, on and off again.
out="$RUNNER_TEMP/startup"
say() {
  echo "EXP $1 route: $(adb shell 'ip route get 10.0.2.2' | tr -d '\r' | head -1)"
  ms=""
  for _ in 1 2 3 4 5 6; do
    ms="$ms $(adb shell 'a=$(date +%s%N); printf "GET / HTTP/1.0\r\n\r\n" | nc -w 5 10.0.2.2 8080 >/dev/null; b=$(date +%s%N); echo $(((b-a)/1000000))' | tr -d '\r')"
  done
  echo "EXP $1 new connection, ms:$ms"
}
measure() {
  say "$1 before"
  python3 -I scripts/startup_measure.py --apk "$out/head.apk" --sets P,O,P-RTT --proxy-auth-port 19099 --proxy-firestore-port 18080 \
    --tc 'sudo -n tc' --out "$out/$1.json" --table "$out/$1.md"
  echo "EXP $1 exit $?"
  say "$1 after"
}
wifi_on() {
  adb shell svc wifi enable
  for _ in $(seq 60); do
    adb shell 'ip route get 10.0.2.2' | grep -q 'dev wlan0' && break
    sleep 1
  done
}
measure booted
python3 -I scripts/emulator_wifi_off.py
measure off1
wifi_on
measure on2
python3 -I scripts/emulator_wifi_off.py
measure off2
