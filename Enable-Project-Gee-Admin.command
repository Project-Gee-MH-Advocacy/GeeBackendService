#!/bin/bash
# Opt-in, user-scoped launcher for the existing Project Gee Mac owner service.
# Run with --remove to stop this launcher and turn off sign-in startup.
set -euo pipefail
umask 077
export PATH=/usr/bin:/bin:/usr/sbin:/sbin
label=local.projectgee.owner-admin
domain="gui/$(id -u)"
agents="$HOME/Library/LaunchAgents"
job="$agents/$label.plist"
app="${PROJECT_GEE_HOME:-$HOME/Documents/Codex/2026-12-30/n-2/outputs}"
launcher="$app/Start Project G.command"
address='http://127.0.0.1:46921/admin'
fail(){ printf '%s\n' "$*" >&2; exit 1; }
[[ "$(uname -s)" == Darwin && "$EUID" != 0 ]] || fail 'Run this from the owner’s macOS account without sudo.'
[[ ! -L "$job" ]] || fail 'The launch agent path is a symbolic link. No changes made.'
if [[ -e "$job" ]]; then
  [[ -f "$job" && -O "$job" ]] || fail 'Existing launch agent is not owned by this account.'
  [[ "$(plutil -extract Label raw "$job")" == "$label" &&
     "$(plutil -extract ProgramArguments.0 raw "$job")" == /bin/zsh &&
     "$(plutil -extract ProgramArguments.1 raw "$job")" == "$launcher" ]] ||
    fail 'A different job uses this name. No changes made.'
fi
uninstall(){
  if [[ -f "$job" ]]; then
    if launchctl print "$domain/$label" >/dev/null 2>&1; then
      launchctl bootout "$domain/$label" || fail 'Could not unload this job.'
    fi
    rm "$job"
  fi
}
case "${1:-}" in
  --remove) uninstall; echo 'Automatic startup is off.'; exit 0 ;;
  ''|--check) ;;
  *) fail 'Use --check to verify setup or --remove to disable automatic startup.' ;;
esac
[[ "$app" == /* && -d "$app" && -O "$app" && -O "$launcher" &&
   -f "$launcher" && -f "$app/server.mjs" && -O "$app/server.mjs" &&
   -f "$app/private/g.sqlite" && -O "$app/private/g.sqlite" ]] ||
  fail 'Existing owner app or database not found. Set PROJECT_GEE_HOME to the existing outputs directory.'
grep -Fq ".listen(port,'127.0.0.1'" "$app/server.mjs" &&
  grep -Fq '46921' "$app/server.mjs" || fail 'Review the local binding before starting.'
[[ -x /Applications/ChatGPT.app/Contents/Resources/node ]] || fail 'The local Node runtime is missing.'
temp="$(mktemp -d)"
trap 'rm -f "$temp/agent.plist"; rmdir "$temp"' EXIT
plist="$temp/agent.plist"
plutil -create xml1 "$plist"
plutil -insert Label -string "$label" "$plist"
plutil -insert ProgramArguments -array "$plist"
plutil -insert ProgramArguments.0 -string /bin/zsh "$plist"
plutil -insert ProgramArguments.1 -string "$launcher" "$plist"
plutil -insert WorkingDirectory -string "$app" "$plist"
plutil -insert RunAtLoad -bool true "$plist"
plutil -insert LimitLoadToSessionType -string Aqua "$plist"
plutil -lint -s "$plist"
if [[ "${1:-}" == --check ]]; then
  echo 'Local app, loopback binding and launch configuration verified. No installation performed.'
  exit 0
fi
[[ -w "$app/private" && -w "$app/private/g.sqlite" ]] ||
  fail 'Run this on the owner’s Mac from Terminal with access to the existing project folder.'
ready(){
  local html
  html="$(curl --disable --noproxy '*' --fail --silent --max-time 2 "$address")" || return 1
  [[ "$html" == *'<title>Project Gee</title>'* && "$html" == *'app.js'* ]]
}
if lsof -nP -iTCP:46921 -sTCP:LISTEN -t >/dev/null 2>&1 && ! ready; then
  fail 'Another service is listening on port 46921. It was left untouched.'
fi
created=0
if [[ ! -f "$job" ]]; then
  mkdir -p "$agents"
  cp -n "$plist" "$job"
  created=1
fi
if ! ready; then
  if launchctl print "$domain/$label" >/dev/null 2>&1; then
    launchctl kickstart "$domain/$label" || fail 'Could not start the installed Project Gee job.'
  elif ! launchctl bootstrap "$domain" "$job"; then
    if [[ "$created" == 1 ]]; then rm "$job"; fi
    fail 'Could not register the agent. Open Start Project G.command in the owner app folder.'
  fi
fi
for attempt in {1..20}; do
  if ready; then
    echo 'Project Gee Admin is available on this Mac and will start at sign-in.'
    echo "$address#prod-telemetry"
    printf 'To disable automatic startup, run %q --remove\n' "$0"
    exit 0
  fi
  sleep 0.5
done
if [[ "$created" == 1 ]]; then uninstall; fi
echo 'Background startup was unavailable. Starting the existing app in this Terminal window instead.'
echo 'Keep this window open while using Admin Login. Press Control-C to stop.'
/bin/zsh "$launcher"
