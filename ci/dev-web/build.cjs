const fs = require('node:fs')
const {createHash} = require('node:crypto')
const {execFileSync} = require('node:child_process')
execFileSync(process.execPath, ['--test','ci/dev-web/check.cjs','ci/dev-web/deploy.test.cjs'], {stdio:'inherit'})
const text = JSON.parse(fs.readFileSync('outputs/AWS/Dev.json')).Resources.Web.Properties.Code.ZipFile
fs.writeFileSync(process.argv[2], text, {flag:'wx',mode:0o600})
const digest = createHash('sha256').update(text).digest('hex')
console.log('Built index.js',digest)
if (process.env.GITHUB_OUTPUT) fs.appendFileSync(process.env.GITHUB_OUTPUT,'digest='+digest+'\n')
