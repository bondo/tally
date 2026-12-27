#!/usr/bin/env bash
# TEMPORARY (M2-393): what a new connection from the phone emulator costs on this runner. Removed before review.
set -u
echo "== host"; lscpu | grep -E "Model name|Hypervisor|^CPU\(s\)"; cat /sys/devices/system/clocksource/clocksource0/current_clocksource
grep -H . /sys/module/kvm/parameters/halt_poll_ns
echo "== the last repeat: SDK connection lines"
adb logcat -d -v threadtime -s Firestore:D TallySteps:I | grep -E "round|GrpcCallProvider|WebChannel|Stream|connect|backoff|Connectivity|OnlineState" | cut -c1-230 | tail -n 260
echo "== guest"; adb shell cat /sys/devices/system/clocksource/clocksource0/current_clocksource; adb shell ip route; adb shell ip -br addr
syn() { adb shell cat /proc/net/netstat | awk '/^TcpExt:/ { if (!h) { split($0, k); h = 1 } else for (i = 2; i <= NF; i++) if (k[i] ~ /SynRetrans|TCPTimeouts|TCPSpurious/) printf "%s=%s ", k[i], $i } END { print "" }'; }
c() { echo "-- $1"; syn; for _ in $(seq 20); do adb shell "curl -s -o /dev/null --max-time 8 -w '%{time_connect}/%{time_total} ' http://$1/"; done; echo; syn; }
c 10.0.2.2:8080; c 10.0.2.2:9099
adb reverse tcp:8080 tcp:8080; adb reverse tcp:9099 tcp:9099
c 127.0.0.1:8080; c 127.0.0.1:9099
exit 0
