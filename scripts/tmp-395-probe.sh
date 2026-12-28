#!/usr/bin/env bash
# TEMPORARY (M2-395): the phone's route to the host after a boot, under build load, Wi-Fi on then off. Reverted after the run.
set -u
start=$(date +%s)
sample() { # label seconds
  local last="" cur end=$(($(date +%s) + $2))
  while [ "$(date +%s)" -lt "$end" ]; do
    cur=$(adb shell 'ip route get 10.0.2.2 2>&1 | head -1' | tr -d '\r')
    [ "$cur" = "$last" ] || { echo "$1 $(date -u +%T.%3N) +$(($(date +%s) - start))s $cur"; last=$cur; }
    sleep 0.3
  done
}
load() { ./gradlew --console=plain -q --rerun-tasks :app:assembleDebug >/dev/null 2>&1; echo "load ended +$(($(date +%s) - start))s"; }
adb logcat -G 16M
adb shell 'echo "phone uptime $(cat /proc/uptime)"'
load & sample wifi-on 300; wait
adb shell svc wifi disable
load & sample wifi-off 180; wait
echo "== logcat"
adb logcat -d -v threadtime | grep -E "ConnectivityService *: .*(NetworkAgentInfo|default|Switching|CONNECT|DISCONNECT|teardown|unvalidated|Unlinger|Linger)|wpa_supplicant: wlan0: CTRL-EVENT-(CONNECTED|DISCONNECTED|BEACON-LOSS)|ClientModeImpl.*(DISCONNECT|disconnect)|netsim.*(gone|lost)" | cut -c1-260 | head -200
exit 0
