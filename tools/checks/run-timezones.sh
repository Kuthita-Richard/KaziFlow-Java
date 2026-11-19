#!/bin/bash
# Runs TimeZoneCheck in several zones (the JVM zone AND the TZ that SQLite's 'localtime' reads must both be set).
# usage: from the repo root, after tools/sandbox-verify.sh: bash tools/checks/run-timezones.sh
cd "$(dirname "$0")/../.."
OUT=/tmp/kaziflow-verify/scratch/out
CP="$OUT:src/main/resources:/tmp/lib/sqlite-jdbc.jar:/usr/share/java/slf4j-api.jar:/usr/share/java/slf4j-nop.jar:$(cat /tmp/jfx/fullcp.txt)"
mkdir -p /tmp/all_t /tmp/work
javac -proc:none -d /tmp/all_t -cp "$CP" tools/checks/TimeZoneCheck.java || exit 2
rc=0
# Pacific/Kiritimati (UTC+14) and Etc/GMT+12 (UTC-12): at ANY moment at least one of them has a different local date than UTC,
# so a query that compares with the UTC date cannot pass by coincidence.
for z in Africa/Nairobi America/New_York Asia/Kolkata Pacific/Auckland Pacific/Kiritimati Etc/GMT+12 UTC; do
  rm -rf /tmp/rh_tz && mkdir /tmp/rh_tz
  TZ=$z java -Duser.timezone=$z -Duser.home=/tmp/rh_tz -Djava.library.path=/tmp/jfx/x/usr/lib/x86_64-linux-gnu/jni -cp "/tmp/all_t:$CP" TimeZoneCheck > /tmp/work/tz_$(echo $z | tr / _).log 2>&1
  r=$?; rc=$((rc|r))
  echo "$z rc=$r $(grep -E 'passed,' /tmp/work/tz_$(echo $z | tr / _).log | tail -1) FAIL=$(grep -c '^FAIL' /tmp/work/tz_$(echo $z | tr / _).log)"
done
exit $rc
