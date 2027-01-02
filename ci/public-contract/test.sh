#!/usr/bin/env bash
# Offline. All remotes and test pushes stay in a temporary directory.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cd "$tmp"
unset GITHUB_EVENT_NAME GITHUB_EVENT_PATH
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1 GIT_ALLOW_PROTOCOL=file
export GIT_AUTHOR_NAME=Test GIT_AUTHOR_EMAIL=test@example.invalid
export GIT_COMMITTER_NAME=$GIT_AUTHOR_NAME GIT_COMMITTER_EMAIL=$GIT_AUTHOR_EMAIL
src=outputs/Gee-Operating-Contract.md
dst=contract/Gee-Operating-Contract.md
receipt=ci/public-contract/edition.json
fixture() {
  printf '# Gee Operating Contract v%s\n\n%s\n\n**End of Gee operating contract · v %s**\n' "$1" "$2" "$1"
}
commit() {
  git -C upstream add -A
  git -C upstream commit -qm 'Synthetic edit'
}
change() {
  commit
  git -C upstream push -q origin main
}
number() {
  (cd numbering && node "$here/test-number.cjs" "$@") || return 1
  git -C upstream pull -q --ff-only origin main
}
publish() {
  number
  bash "$here/sync.sh"
  git -C published show "main:$dst" | cmp - "upstream/$src"
  [[ $(sed -n '1p' "upstream/$src") == "# Gee Operating Contract v$1" ]]
  [[ $(tail -n 1 "upstream/$src") == "**End of Gee operating contract · v $1**" ]]
}
git init -q -b main upstream
git init -q -b main editor
mkdir -p upstream/outputs upstream/ci/public-contract editor/contract
# Begin with a real legacy layout so the first edit must read an old receipt.
printf '# Gee operating contract\n\nv 1.27\n\nOld lines\n\n**End of Gee operating contract · v 1.27**\n' > "upstream/$src"
cp "upstream/$src" "editor/$dst"
node -e 'const text=require("node:fs").readFileSync(process.argv[1]);console.log(JSON.stringify({version:"1.27",sha256:require("node:crypto").createHash("sha256").update(text).digest("hex")},null,2))' "upstream/$src" > "upstream/$receipt"
echo unrelated > upstream/outputs/another.md
commit
git clone -q --bare upstream canonical
git -C upstream remote add origin "$tmp/canonical"
git clone -q --no-local canonical numbering
git clone -q --no-local --depth 1 canonical source
echo first > editor/README.md
git -C editor add -A
git -C editor commit -qm 'Initial docs'
git clone -q --bare editor published
git -C editor remote add origin "$tmp/published"
git clone -q --no-local --depth 1 published docs
number no-writes
bash "$here/sync.sh" | grep -F 'Verified v 1.27 at docs'

fixture 1.27 'New lines. $HOME stays literal.' > "upstream/$src"
change
if bash "$here/sync.sh" >before.log 2>&1; then echo 'Unnumbered change leaked'; exit 1; fi
unverified=$(git -C canonical rev-parse main)
for fault in tree head commit parent status denied; do
  number "$fault"
  [[ $(git -C canonical rev-parse main) == "$unverified" ]]
done
publish 1.28
[[ $(git -C published log -1 --format=%s) == 'Sync Gee operating contract v 1.28' ]]
[[ $(git -C canonical diff --name-only main^ main) == "$(printf '%s\n%s' "$receipt" "$src")" ]]
[[ $(git -C published diff --name-only main^ main) == "$dst" ]]
initial=$(git -C published rev-parse main)
numbered=$(git -C canonical rev-parse main)
publish 1.28
[[ $(git -C canonical rev-parse main) == "$numbered" ]]
echo unrelated-change > upstream/outputs/another.md
change
publish 1.28
[[ $(git -C published rev-parse main) == "$initial" ]]

# A concurrent move must survive the first push, and the retry must use the new path.
git -C editor pull -q --ff-only origin main
git -C editor mv "$dst" GEE-OPERATING-CONTRACT.md
dst=GEE-OPERATING-CONTRACT.md
echo second > editor/README.md
git -C editor commit -qam 'Move the guide and update its README'
cat > docs/.git/hooks/pre-push <<'HOOK'
#!/usr/bin/env bash
set -eu
mv "$0" "$0.done"
unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE GIT_PREFIX
git -C ../editor push -q origin main
HOOK
chmod +x docs/.git/hooks/pre-push
fixture 1.29 'Manually numbered' > "upstream/$src"
change
number
bash "$here/sync.sh" > retry.log 2>&1 || { cat retry.log; exit 1; }
[[ $(git -C published show main:README.md) == second ]]
[[ -z $(git -C published ls-tree main -- contract) ]]
[[ $(git -C published diff --name-only main^ main) == "$dst" ]]
publish 1.29

# Several edits in one push get one number. Replaying that event is idempotent.
before=$(git -C upstream rev-parse HEAD)
fixture 1.29 'First commit' > "upstream/$src"
commit
fixture 1.29 'Second commit' > "upstream/$src"
change
printf '{"before":"%s","after":"%s"}\n' "$before" "$(git -C upstream rev-parse HEAD)" > push.json
export GITHUB_EVENT_NAME=push GITHUB_EVENT_PATH="$tmp/push.json"
publish 1.30
publish 1.30
unset GITHUB_EVENT_NAME GITHUB_EVENT_PATH

# Recover two queued edits with stale labels and a failure after numbering.
fixture 1.27 'Changed again' > "upstream/$src"
change
fixture 1.27 'One more' > "upstream/$src"
change
number
publish 1.32
fixture 1.99 'New edition' > "upstream/$src"
change
publish 1.99
fixture 1.99 'Another edit' > "upstream/$src"
change
publish 1.100

saved=$(git -C published rev-parse main)
reject() {
  change
  if number > error.log 2>&1; then echo 'Unsafe input accepted'; exit 1; fi
  [[ $(git -C published rev-parse main) == "$saved" ]]
}
fixture 1.100 'Mismatched labels' | sed '1s/v1.100/v1.101/' > "upstream/$src"
reject
fixture 1.100 'Invalid version' | sed '1s/v1.100/v01.100/' > "upstream/$src"
reject
echo 'Truncated text' > "upstream/$src"
reject
rm "upstream/$src"
reject
ln -s another.md "upstream/$src"
reject
rm "upstream/$src"
fixture 1.100 'Valid repair' > "upstream/$src"
change
number race
[[ $(git -C canonical log -1 --format=%s main^) == 'Concurrent change' ]]
publish 1.101

# A missing, duplicate or linked destination must stop publication.
reject_destination() {
  git -C editor add -A
  git -C editor commit -qm 'Invalid contract destination'
  git -C editor push -q origin main
  if bash "$here/sync.sh" > destination.log 2>&1; then echo 'Unsafe destination accepted'; exit 1; fi
  grep -Fq "$1" destination.log
  [[ $(git -C published rev-parse main) == "$(git -C editor rev-parse HEAD)" ]]
}
git -C editor pull -q --ff-only origin main
mkdir -p editor/contract
cp "editor/$dst" editor/contract/Gee-Operating-Contract.md
reject_destination 'Expected exactly one public contract'
rm editor/contract/Gee-Operating-Contract.md "editor/$dst"
reject_destination 'Expected exactly one public contract'
ln -s README.md "editor/$dst"
reject_destination 'Expected a regular file'
echo 'Passed numbering, retries, multiple commits, queued pushes, exact copy, concurrent moves, invalid inputs and recovery.'
