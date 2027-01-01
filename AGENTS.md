# Project Gee verification

The migration pause has ended. Preserve repository Actions and the two automatic DEV workflows on
private GeeBackendService. Keep dev-web.yml and dev-workers.yml active. Keep all four other workflows
manually disabled and all other Gee repositories disabled, including retired GeePrivateBackend.
Never toggle Actions for a push. Avoid skip-CI directives on DEV changes. Test locally first.
Keep CodeBuild off both paths. Only the Canada Central DEV web app and four synthetic workers are in scope.
Do not deploy Alpha, Gamma, public sites or production through these workflows.
