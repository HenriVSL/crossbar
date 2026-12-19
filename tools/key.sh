#!/bin/bash
# Press Xperia Play buttons via raw evdev injection (exactly like the real buttons, incl. Circle=BACK+ALT).
# Usage: tools/key.sh right right cross        (names below; "hold:NAME:SECONDS" to hold)
# Names: up down left right cross circle square triangle l r start select menu home back search ps volup voldown
declare -A DEV=( [start]=/dev/input/event1 [select]=/dev/input/event1 [volup]=/dev/input/event1 [voldown]=/dev/input/event1 )
declare -A SC=( [up]=106 [left]=103 [right]=108 [down]=105 [triangle]=308 [circle]=305 [cross]=304 [square]=307
  [l]=310 [r]=311 [menu]=139 [home]=102 [back]=158 [search]=217 [ps]=226 [start]=28 [select]=314 [volup]=115 [voldown]=114 )
cmd=""
for a in "$@"; do
  hold=0.08
  if [[ $a == hold:* ]]; then IFS=: read -r _ a hold <<<"$a"; fi
  d=${DEV[$a]:-/dev/input/event3}; c=${SC[$a]:?unknown key $a}
  cmd+="sendevent $d 1 $c 1; sendevent $d 0 0 0; sleep $hold; sendevent $d 1 $c 0; sendevent $d 0 0 0; sleep 0.25; "
done
adb shell "$cmd"
