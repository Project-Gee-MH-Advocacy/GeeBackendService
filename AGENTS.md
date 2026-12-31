# Project Gee verification

Keep only the DEV web build and deploy workflow enabled in GeePrivateBackend. The other four backend
workflows and the other eleven repositories stay disabled. Do not restart CodeBuild for DEV web.
Run local checks first. The DEV web job may update only the IAM-protected project-g-dev web application.
A DEV change never authorizes worker, Alpha, Gamma or production releases.
