#!/usr/bin/env bash
# Measures the installed app on your own TV and adds a line to performance/history.csv. Takes about a minute, and restarts the app.
# Run scripts/deploy.sh first. Compare lines from the same device, with the same video and settings.
#   scripts/measure.sh "what is new"
set -euo pipefail
cd "$(dirname "$0")/.."
prop() { sed -n "s/^$1=//p" local.properties | tail -n 1 | tr -d '\r'; }
tv=${HEARTH_TV:-$(prop tv.address)}; [[ $tv == *:* ]] || tv=$tv:5555
app=io.github.huleboer.hearth
sh() { timeout 30 "$(prop sdk.dir)/platform-tools/adb" -s "$tv" shell "$@" | tr -d '\r'; }
median() { sort -n | awk '{v[NR]=$1} END {print v[int((NR+1)/2)]}'; }
ticks() { sh "cat /proc/$1/stat" | awk '{print $14+$15}'; }
pss() { sh dumpsys meminfo "$1" | awk '/TOTAL PSS:/{print int($3/1024); exit}'; }

start=$(for _ in 1 2 3 4 5; do
  sh am force-stop $app
  sleep 1
  sh am start -W -n $app/.MainActivity | sed -n 's/^TotalTime: //p'
done | median)
sleep 15 # let the video get going
sh dumpsys gfxinfo $app reset > /dev/null
pid=$(sh pidof $app)
page=$(sh ps -A -o PID,NAME | awk '/webview.*sandboxed_process/{p=$1} END {print p}')
[ -n "$page" ] || page=$(sh pidof com.google.android.youtube.tv) # with the YouTube app as the player
a=$(( $(ticks "$pid") + $(ticks "$page") )); from=$(date +%s%N)
memory=$(for _ in 1 2 3; do sleep 5; echo $(( $(pss "$pid") + $(pss "$page") )); done | median)
b=$(( $(ticks "$pid") + $(ticks "$page") )); to=$(date +%s%N)
cpu=$(( (b - a) * 1000000000 / (to - from) )) # 100 ticks a second, so this is percent of one core
janky=$(sh dumpsys gfxinfo $app | sed -nE 's/^Janky frames: .*\(([0-9.]+)%\).*/\1/p' | head -1)
free=$(sh cat /proc/meminfo | awk '/MemAvailable/{print int($2/1024)}')
apk=$(sh "stat -c %s \$(pm path $app | cut -d: -f2)" | awk '{printf "%.2f", $1/1048576}')
version=$(sh dumpsys package $app | sed -n 's/.*versionName=//p' | head -1)
commit=$(git rev-parse --short HEAD)$(git diff --quiet HEAD || echo +)
device="$(sh getprop ro.product.model), Android $(sh getprop ro.build.version.release)"

file=performance/history.csv
[ -f $file ] || echo "date,version,commit,device,apk_mb,start_ms,memory_mb,free_mb,cpu_percent,janky_percent,note" > $file
echo "$(date +%F),$version,$commit,\"$device\",$apk,$start,$memory,$free,$cpu,${janky:-},\"${1:-}\"" >> $file
python3 - <<'PY'
import csv
rows = list(csv.DictReader(open("performance/history.csv")))
columns = {"apk_mb": "APK, MB", "start_ms": "Start, ms", "memory_mb": "Memory, MB", "free_mb": "Free on device, MB", "cpu_percent": "CPU, % of a core", "janky_percent": "Late frames, %"}
def cell(i, key):
    value = rows[i][key]
    before = next((r[key] for r in reversed(rows[:i]) if r["device"] == rows[i]["device"] and r[key]), None)
    if not value or not before or not float(before) or key == "janky_percent": return value
    change = round(100 * (float(value) / float(before) - 1))
    return f"{value} ({change:+d}%)" if change else value
lines = ["# Performance over time", "", "Made by `scripts/measure.sh` from [history.csv](history.csv). Newest first; the percentages compare with the measurement before it on the same device.",
         "Start is the median of five cold starts. Memory and CPU are the app and its video page, or the YouTube app, together. The video, its quality and the network play a part too, so small changes mean little.", "",
         "| Date | Version | Device | " + " | ".join(columns.values()) + " | Note |", "|---|---|---|" + "---:|" * len(columns) + "---|"]
for i in reversed(range(len(rows))):
    r = rows[i]
    lines.append(f"| {r['date']} | {r['version']} ({r['commit']}) | {r['device']} | " + " | ".join(cell(i, k) for k in columns) + f" | {r['note']} |")
open("performance/README.md", "w").write("\n".join(lines) + "\n")
PY
tail -1 $file
