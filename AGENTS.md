# Project Gee verification

Preserve repository Actions on GeeBackendService. Keep dev-web.yml and dev-workers.yml active
with their private-repository guards. Keep public-contract.yml active for the public Markdown copy.
Keep the four legacy workflows manually disabled and Actions off in other Gee repositories.
Edit outputs/Gee-Operating-Contract.md on main through the usual review process. Its public copy
in GeeTechnicalDocumentation is generated. Keep the publishing key in the main-only environment.
Never toggle Actions for a push. Avoid skip-CI directives on DEV changes. Test locally first.
Keep CodeBuild off both DEV paths. Limit AWS work to the Canada Central DEV web app and four synthetic workers.
Do not deploy Alpha, Gamma, public sites or production through these workflows.
