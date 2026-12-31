import { lstatSync, readFileSync } from 'node:fs'
import { join } from 'node:path'

const css = readFileSync(new URL('./preview.css', import.meta.url), 'utf8')

// Keep the fixture repository untouched. If its gate or disclosures change,
// stop packaging until the new browser contract has been reviewed.
function localBridge(source) {
  const changes = [
    ["referrerPolicy:'no-referrer',mode:'cors'", "referrerPolicy:'origin',mode:'same-origin'"],
    ["location.protocol==='https:'&&['guide.example.invalid','www.guide.example.invalid'].includes(location.host)",
     "['http:','https:'].includes(location.protocol)&&['127.0.0.1','localhost','[::1]'].includes(location.hostname)"],
    ['Choose a question or type your own. You can review a general question before asking AI. No one monitors this chat.',
     'Simulator ready. Choose the review hearing question to try a verified test reply.'],
    ['Ask Gee AI about your rights', 'Review simulated request'],
    ['Only this general question, your choice and public sources go to Amazon Bedrock in Canada or the United States. Your original words stay here. AI can make mistakes.',
     'The simulator receives only codes for the choices above. Your original words stay in this tab. No model runs.'],
    ['Send this question to AI', 'Send to simulator'],
    ['Gee AI · Your rights in B.C.', 'Simulated reply'],
    ['AI answer unavailable', 'Simulated reply unavailable'],
    ['General information only. AI can miss important details. Check with a rights advisor or lawyer about your situation.',
     'This is a fixed response for testing. Do not use it as advice.']
  ]
  for (const [before, after] of changes) {
    if (source.split(before).length !== 2) throw new Error('Review changed web/fixtures/bridge.js before using the simulator.')
    source = source.replace(before, after)
  }
  return source
}

function layout(title, search, content, script) {
  if (/<\/script/i.test(script)) throw new Error('Unexpected end tag in a fixture script')
  return `<!doctype html>
<html lang="en-CA">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="referrer" content="no-referrer">
<meta name="robots" content="noindex,nofollow">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; img-src data:; base-uri 'none'; form-action 'none'">
<link rel="icon" href="data:,">
<title>${title} · Project Gee developer preview</title>
<style>${css}</style>
</head>
<body>
<a class="skip" href="#content">Skip to content</a>
<header>
  <div class="bar">
    <a class="brand" href="/">Project Gee</a>
    <span class="badge">Developer preview</span>
    <nav aria-label="Preview">
      <a href="/" ${search ? '' : 'aria-current="page"'}>Ask Gee</a>
      <a href="/rights/data-sources" ${search ? 'aria-current="page"' : ''}>Sources</a>
    </nav>
  </div>
</header>
<main id="content">
  <p class="notice"><strong>Synthetic data only.</strong> Use fictional examples. This preview offers no live advice, calls or services.</p>
  <h1>${title}</h1>
  ${content}
  <noscript>Enable JavaScript to run this preview.</noscript>
</main>
<script>${script}</script>
</body>
</html>`
}

const chat = `<article id="questions" aria-label="Ask Gee">
  <div class="chat-stream">
    <div class="chat-hello">
      <p>Choose the review hearing question, then open <b>Review simulated request</b> to try a test reply.</p>
    </div>
    <div class="chat-prompts" role="group" aria-label="Sample questions"></div>
    <button class="chat-back" hidden>Questions</button>
    <div class="chat-log"></div>
  </div>
  <section class="composer" aria-label="Question box">
    <label for="question">Your test question</label>
    <textarea id="question" rows="2" maxlength="500" autocomplete="off" spellcheck="false"
      aria-describedby="hint" placeholder="How do I ask for a review hearing in BC?"></textarea>
    <div class="controls">
      <button class="send-question" disabled>Ask Gee</button>
      <button class="erase" hidden>Clear chat</button>
    </div>
    <p class="draft-status" role="status"></p>
    <p class="ask-hint" id="hint">Press Ctrl or ⌘ and Enter to ask. Keep personal details out of your examples.</p>
  </section>
  <details class="chat-about">
    <summary>About the simulator</summary>
    <p class="about-chat">Prepared replies work even when the simulator is unavailable.</p>
    <p>The preview checks availability when it opens. Only an explicit send submits a selection. Unsupported requests demonstrate the fallback.</p>
  </details>
</article>
<dialog aria-labelledby="phrase"><p id="phrase"></p><button autofocus>Done</button></dialog>`

// The evidence checker compares exact fixture addresses on every recheck.
// Keep those strings intact and intercept test actions before navigation.
function connectChat() {
  const page = document.getElementById('questions')
  const dialog = document.querySelector('dialog')
  window.showPhrase = text => {
    document.getElementById('phrase').textContent = text
    dialog.showModal()
  }
  dialog.querySelector('button').onclick = () => dialog.close()

  const routes = {
    '/get-help': 'support', '/get-help#review-hearing': 'clas', '/rights#stay': 'notice',
    '/rights#explain': 'law', '/rights#opinion': 'form11'
  }
  const follow = event => {
    const link = event.target.closest('a')
    if (!link) return
    event.preventDefault()
    if (event.type !== 'click') return
    const href = link.getAttribute('href')
    if (Object.hasOwn(routes, href)) location.assign('/rights/data-sources#' + routes[href])
    else if (href === '/#practice' || href === '/#words') page.askTopic('practice')
    else window.showPhrase('This test uses placeholder links and phone numbers. External actions are disabled.')
  }
  for (const event of ['click', 'auxclick', 'dragstart', 'contextmenu']) page.addEventListener(event, follow)
  startQuestions(page, () => {}, () => {})
  window.addEventListener('pagehide', () => { dialog.close(); page.endSession() })
}

function escapeText(text) {
  return String(text).replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('"', '&quot;')
}

function searchPage(records, script) {
  const items = records.map(({ title, dataset }) => {
    const attributes = ['key', 'tags', 'form', 'section', 'keywords']
      .filter(key => Object.hasOwn(dataset, key)).map(key => `data-${key}="${escapeText(dataset[key])}"`).join(' ')
    const label = dataset.form ? 'Form ' + dataset.form : dataset.section ? 'Section ' + dataset.section : 'Service'
    return `<li ${attributes}><span>${escapeText(label)}</span><h2>${escapeText(title)}</h2></li>`
  })
  return layout('Search sources', true, `<section class="knowledge" aria-label="Test catalogue">
    <div class="find" hidden>
      <label for="search">Search the sample catalogue</label>
      <div class="controls">
        <input type="search" id="search" placeholder="Try Form 7 and section 25" autocomplete="off" spellcheck="false" maxlength="250">
        <button id="clear-search" hidden>Clear all</button>
      </div>
      <div class="filters" role="group" aria-label="Filter by topic"></div>
    </div>
    <div class="result-bar" hidden><p class="source-count" role="status"></p></div>
    <p id="no-matches" hidden></p>
    <p class="source-help" hidden><a href="/">Open Ask Gee</a> with an empty question box.</p>
    <ul id="results">${items.join('\n')}</ul>
  </section>`, `${script}
sources()
window.addEventListener('hashchange', () => window.filterSourcesByHash(location.hash))`)
}

export function buildFixtures(repo) {
  const dir = join(repo, 'web', 'fixtures')
  for (const path of [join(repo, 'web'), dir]) {
    if (!lstatSync(path).isDirectory()) throw new Error('Expected a regular web/fixtures directory')
  }
  const read = file => {
    const path = join(dir, file)
    if (!lstatSync(path).isFile()) throw new Error('Expected a regular fixture file ' + file)
    return readFileSync(path, 'utf8')
  }
  const data = file => JSON.parse(read(file + '.json'))
  const fixture = { evidence: data('evidence'), reviewed: data('reviewed'), catalog: data('catalog') }
  const { catalog } = fixture
  if (catalog.terms.length !== 69 || catalog.terms[18][0] !== 'review hearings' ||
    !catalog.terms[18][2].includes('A25') || catalog.version !== '0000000000000001') {
    throw Error('Review the changed fixture catalogue before starting the simulator.')
  }
  const code = [
    'const fixture = ' + JSON.stringify(fixture).replaceAll('<', '\\u003c'),
    read('check-evidence.js'), localBridge(read('bridge.js')), read('ask.js'),
    `(${connectChat.toString()})()`
  ].join('\n;\n')
  const search = searchPage(data('sources'), read('sources.js'))
  return new Map([
    ['/', layout('Ask Gee', false, chat, code)],
    ['/rights/data-sources', search],
    ['/rights', search]
  ])
}
