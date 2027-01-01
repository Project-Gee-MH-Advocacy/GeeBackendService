# Project Gee verification

Keep only dev-web.yml and dev-workers.yml enabled here. Leave the other four workflows and the other eleven
repositories disabled. Run local checks first. Keep CodeBuild off both DEV paths. The web job targets only
the IAM-protected project-g-dev app. The worker job targets only the four synthetic project-g-synthetic-dev
consumers. Neither permits changes to Alpha, Gamma, public sites or production.
