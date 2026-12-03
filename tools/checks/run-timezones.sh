#!/bin/bash
# Runs the zone-sensitive checks in several zones (the JVM zone AND the TZ that SQLite's 'localtime' reads must both be set):
#   TimeZoneCheck (the time-zone behaviour itself), AnalyticsCoreCheck and OverviewPageCheck (analytics must hold in the owner's zone),
#   AttachmentsUiCheck (a file's upload time is shown in local time),
#   ApprovalsUiCheck (a request's time is shown in local time),
#   PurchaseScreensCheck (due dates and expected dates are the computer's local days),
#   LeaveServiceCheck, AttendanceServiceCheck, PeopleScreensCheck (leave days, 'today' and 'yesterday' are the computer's local days).
# usage: from the repo root, after tools/sandbox-verify.sh: bash tools/checks/run-timezones.sh   (or: ZONES="UTC Pacific/Kiritimati" bash tools/checks/run-timezones.sh)
cd "$(dirname "$0")/../.."
OUT=/tmp/kaziflow-verify/scratch/out
CP="$OUT:src/main/resources:/tmp/lib/sqlite-jdbc.jar:/usr/share/java/slf4j-api.jar:/usr/share/java/slf4j-nop.jar:$(cat /tmp/jfx/fullcp.txt)"
mkdir -p /tmp/all_t /tmp/work
for c in TimeZoneCheck AnalyticsCoreCheck OverviewPageCheck AttachmentsUiCheck ApprovalsUiCheck PurchaseScreensCheck LeaveServiceCheck AttendanceServiceCheck PeopleScreensCheck; do javac -proc:none -d /tmp/all_t -cp "$CP" tools/checks/$c.java 2>&1 | grep -v "^Note"; done
rc=0
# Pacific/Kiritimati (UTC+14) and Etc/GMT+12 (UTC-12): at ANY moment at least one of them has a different local date than UTC,
# so a query that compares with the UTC date cannot pass by coincidence.
ZONES="${ZONES:-Africa/Nairobi America/New_York Asia/Kolkata Pacific/Auckland Pacific/Kiritimati Etc/GMT+12 UTC}"   # ZONES="UTC Africa/Nairobi" runs just those (a tool call is limited to 300 s)
for z in $ZONES; do
  line="$z:"
  for c in TimeZoneCheck AnalyticsCoreCheck OverviewPageCheck AttachmentsUiCheck ApprovalsUiCheck PurchaseScreensCheck LeaveServiceCheck AttendanceServiceCheck PeopleScreensCheck; do
    rm -rf /tmp/rh_tz && mkdir /tmp/rh_tz
    log=/tmp/work/tz_$(echo $z | tr / _)_$c.log
    TZ=$z timeout 150 xvfb-run -a java -Duser.timezone=$z -Duser.home=/tmp/rh_tz -Djava.library.path=/tmp/jfx/x/usr/lib/x86_64-linux-gnu/jni -cp "/tmp/all_t:$CP" $c > $log 2>&1
    r=$?; rc=$((rc|r))
    line="$line  $c rc=$r $(grep -E 'passed,' $log | tail -1 | sed 's/ passed, / ok, /;s/ failed/ failed/')"
  done
  echo "$line"
done
exit $rc
