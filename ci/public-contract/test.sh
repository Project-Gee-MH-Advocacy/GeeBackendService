#!/usr/bin/env bash
# Offline. All remotes and test pushes stay in a temporary directory.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cd "$tmp"
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1 GIT_ALLOW_PROTOCOL=file
export GIT_AUTHOR_NAME=Test GIT_AUTHOR_EMAIL=test@example.invalid
export GIT_COMMITTER_NAME=$GIT_AUTHOR_NAME GIT_COMMITTER_EMAIL=$GIT_AUTHOR_EMAIL
src=outputs/Gee-Operating-Contract.md
dst=contract/Gee-Operating-Contract.md
change() {
  git -C upstream add -A
  git -C upstream commit -qm 'Synthetic edit'
}
fixture() {
  printf '# Gee operating contract\n\nv 1.26\n\n%s\n\n**End of Gee operating contract · v 1.26**\n' "$1"
}
git init -q -b main upstream
git init -q -b main editor
mkdir upstream/outputs editor/contract
fixture 'Same version, new lines. $HOME and `date` stay literal.' > "upstream/$src"
echo unrelated > upstream/outputs/another.md
change
fixture 'Old lines' > "editor/$dst"
echo first > editor/README.md
git -C editor add -A
git -C editor commit -qm 'Initial docs'
git clone -q --bare editor published
git -C editor remote add origin "$tmp/published"
git clone -q --no-local --depth 1 upstream source
git clone -q --no-local --depth 1 published docs

bash "$here/sync.sh"
git -C published show "main:$dst" | cmp - "upstream/$src"
[[ $(git -C published diff --name-only main^ main) == "$dst" ]]
initial=$(git -C published rev-parse main)
echo unrelated-change > upstream/outputs/another.md
change
bash "$here/sync.sh"
[[ $(git -C published rev-parse main) == "$initial" ]]

# Force a competing docs push between the read and the first attempt to publish.
git -C editor pull -q --ff-only origin main
echo second > editor/README.md
git -C editor commit -qam 'Concurrent README'
cat > docs/.git/hooks/pre-push <<'HOOK'
#!/usr/bin/env bash
set -eu
rm -f "$0"
unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE GIT_PREFIX
git -C ../editor push -q origin main
HOOK
chmod +x docs/.git/hooks/pre-push
fixture 'Later edit, same label' > "upstream/$src"
change
bash "$here/sync.sh" > "$tmp/retry.log" 2>&1 || { cat "$tmp/retry.log"; exit 1; }
git -C published show "main:$dst" | cmp - "upstream/$src"
[[ $(git -C published show main:README.md) == second ]]
[[ $(git -C published diff --name-only main^ main) == "$dst" ]]
saved=$(git -C published rev-parse main)
reject() {
  change
  if bash "$here/sync.sh" > "$tmp/error.log" 2>&1; then echo 'Unsafe input accepted'; exit 1; fi
  [[ $(git -C published rev-parse main) == "$saved" ]]
}
echo 'Truncated text' > "upstream/$src"
reject
rm "upstream/$src"
reject
ln -s another.md "upstream/$src"
reject
echo 'Passed same-version edits, exact copy, no-op, concurrent push, truncation, deletion and symlink checks.'
