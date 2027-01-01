#!/usr/bin/env bash
# Transfer only Git history. No checkouts, deployment, force pushes or source ref updates.
# Requires Git and GitHub CLI signed in to the Project Gee account.
set -euo pipefail
umask 077
export LC_ALL=C GH_HOST=github.com GIT_TERMINAL_PROMPT=0
owner=Project-Gee-MH-Advocacy
source_repo=$owner/GeePrivateBackend
target_repo=$owner/GeeBackendService
source_url=https://github.com/$source_repo.git
target_url=https://github.com/$target_repo.git

stop() { printf '%s\n' "$*" >&2; exit 1; }
api() { gh api --hostname github.com "$@"; }
git_hub() {
  git -c credential.helper= -c 'credential.https://github.com.helper=!gh auth git-credential' "$@"
}
verify_private() {
  local state
  state=$(api "repos/$1" --jq '[.full_name,.visibility,.permissions.admin,.archived,.fork] | @tsv')
  [[ "$state" == "$1"$'\tprivate\ttrue\tfalse\tfalse' ]] || stop "Check ownership, visibility and admin access for $1"
}
verify_paused() {
  [[ $(api "repos/$1/actions/permissions" --jq '.enabled') == false ]] || stop "Actions pause unverified for $1"
}
pause_actions() {
  local flag
  flag=$(api "repos/$1/actions/permissions" --jq '.enabled')
  if [[ "$flag" == true ]]; then
    api --method PUT "repos/$1/actions/permissions" -F enabled=false >/dev/null
  fi
  verify_paused "$1"
}
snapshot() {
  git_hub ls-remote --refs "$1" 'refs/heads/*' 'refs/tags/*' | sort > "$2"
}

[[ $# == 1 && ${1:-} == --copy ]] || stop 'Usage: bash copy-backend.sh --copy'
command -v gh >/dev/null || stop 'Install GitHub CLI and run gh auth login first.'
command -v git >/dev/null || stop 'Git is required.'
[[ $(api user --jq '.login') == "$owner" ]] || stop "Sign in to GitHub CLI as $owner"
verify_private "$source_repo"
[[ $(api "repos/$source_repo" --jq '.id') == 1519397221 ]] || stop 'Source identity changed.'
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
cd "$tmp"
tmp=$PWD
snapshot "$source_url" source.refs
grep -q $'\trefs/heads/main$' source.refs || stop 'Missing main branch.'
grep -q $'\trefs/heads/production$' source.refs || stop 'Missing production branch.'
git_hub clone --bare --quiet "$source_url" snapshot.git
git -C snapshot.git for-each-ref --format='%(objectname)%09%(refname)' refs/heads refs/tags | sort > local.refs
cmp -s source.refs local.refs || stop 'Source changed during clone. Retry.'
git -C snapshot.git fsck --connectivity-only
# Refuse to leave file contents behind if Git LFS was ever used.
git -C snapshot.git rev-list --objects --all --no-object-names | git -C snapshot.git cat-file --batch-check='%(objectname) %(objecttype) %(objectsize)' |
  awk '$2 == "blob" && $3 < 1024 { print $1 }' |
  git -C snapshot.git cat-file --batch |
  awk '/^version https:\/\/git-lfs.github.com\/spec\/v1/ {found=1} END {if (found) print "LFS"}' > lfs
[[ ! -s lfs ]] || stop 'Git LFS content detected. Transfer LFS objects before migration.'

if ! api "repos/$target_repo" --silent 2>/dev/null; then
  gh repo create "$target_repo" --private --description 'Private application and answer service for Project Gee.'
fi
verify_private "$target_repo"
target_id=$(api "repos/$target_repo" --jq '.id')
[[ "$target_id" =~ ^[0-9]+$ && "$target_id" != 1519397221 ]] || stop 'Unexpected target identity.'
snapshot "$target_url" previous.refs
if [[ -s previous.refs ]]; then
  cmp -s source.refs previous.refs || stop 'Destination contains other history. No refs were changed.'
fi
pause_actions "$source_repo"
pause_actions "$target_repo"
verify_private "$target_repo"
[[ $(api "repos/$target_repo" --jq '.id') == "$target_id" ]] || stop 'Target changed.'
if [[ ! -s previous.refs ]]; then
  git_hub -C snapshot.git push --atomic "$target_url" 'refs/heads/*:refs/heads/*' 'refs/tags/*:refs/tags/*'
fi
if [[ $(api "repos/$target_repo" --jq '.default_branch') != main ]]; then
  api --method PATCH "repos/$target_repo" -f default_branch=main --silent
fi
snapshot "$target_url" copied.refs
snapshot "$source_url" final.refs
cmp -s source.refs copied.refs && cmp -s source.refs final.refs || stop 'Refs differ. Keep the original backend active.'
verify_private "$source_repo"
verify_private "$target_repo"
verify_paused "$source_repo"
verify_paused "$target_repo"
[[ $(api "repos/$target_repo" --jq '.default_branch') == main ]] || stop 'Check default branch.'
awk '/refs\/heads\// {branches++} /refs\/tags\// {tags++} END {printf "Verified %d branches and %d tags. Both repositories are private and Actions is disabled.\n", branches, tags}' copied.refs
printf 'No live environment or source refs were changed. Apply the reviewed README updates separately.\n'
