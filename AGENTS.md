# Project Gee verification

Preserve repository Actions on GeeBackendService. Keep dev-web.yml and dev-workers.yml active
with their private-repository guards. Keep public-contract.yml active for the public Markdown copy.
Keep the four legacy workflows manually disabled and Actions off in other Gee repositories.
Use website-release.yml only for owner dispatches of reviewed main. Blank approval checks
Alpha, Gamma and production without publishing. Never give the DEV roles website access.
Edit outputs/Gee-Operating-Contract.md through the usual review process. Leave its two version
labels and ci/public-contract/edition.json to the workflow on main. Pull the numbering commit.
Use node ci/public-contract/number.cjs --preview for the post-bump checksum before a reviewed
AI release. See README.md under Public AI contract. Never edit the generated copy directly.
Keep the documentation key in the main-only environment, separate from source numbering.
Never toggle Actions for a push. Avoid skip-CI directives on DEV changes. Test locally first.
Keep CodeBuild off both DEV paths. Limit DEV work to the Canada Central DEV web app and four synthetic workers.
Do not deploy Alpha, Gamma, public sites or production through these workflows.
