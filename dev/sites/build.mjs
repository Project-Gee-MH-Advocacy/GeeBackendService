// Optional adapter for a trusted checkout with the two original site builders.
// Only their public outputs are used. There is no filesystem-backed HTTP route.
import { execFileSync } from 'node:child_process'
import { mkdtempSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join, resolve } from 'node:path'
import { inflateSync } from 'node:zlib'

function bundles(root) {
  const dir = mkdtempSync(join(tmpdir(), 'gee-public-'))
  const page = join(dir, 'assembled', 'gee-com.html')
  const zip = join(dir, 'assembled', 'public.zip')
  const options = {
    cwd: dir, env: { PATH: process.env.PATH, HOME: dir, LANG: 'en_US.UTF-8' },
    encoding: 'utf8', maxBuffer: 16 * 1024 * 1024, timeout: 120000,
    stdio: ['ignore', 'pipe', 'pipe']
  }
  try {
    execFileSync('bash', [resolve(root, 'AWS/gee-com/build.sh'), 'sites', join(dir, 'assembled')], options)
    const member = file => execFileSync('unzip', ['-p', zip, file], options)
    return {
      patient: readFileSync(page, 'utf8'), founder: member('index.html'),
      css: member('style.css'), logo: member('Project-G.svg')
    }
  } catch (error) {
    throw new Error('Cannot assemble both sites. Check the source checkout, JDK 21, unzip and the source integrity checks.', { cause: error })
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }
}

function section(html, start, end) {
  const a = html.indexOf(start)
  const b = html.indexOf(end, a + start.length)
  if (a < 0 || b < 0) throw new Error('Unrecognized public page structure at ' + start)
  return html.slice(a, b + end.length)
}

function preview(html, other) {
  const bar = '<div role="note" style="text-align:center;background:#fff3c9;color:#142e40;font:15px/1.5 system-ui;padding:8px">' +
    '<strong>Local development</strong> · Simulated answers · Use fictional details only. ' +
    '<a style="color:#005d59;text-decoration:underline" href="' + other.url + '">' + other.label + '</a></div>'
  const out = html.replace(/<body[^>]*>/, tag => tag + bar)
    .replace(/<a class="mac-admin"[^>]*>.*?<\/a>/gs, '')
    .replace(/<a class="hosting"[^>]*>.*?<\/a>/gs, '<span class="hosting"><span class="securityText"><span>Development</span><strong>Simulator</strong></span></span>')
    .replace(/ nonce="(?:BOOK|ENTRY|GEE)_NONCE"/g, '')
    .replace(/<code>v[0-9a-f]{7}<\/code>/g, '<code>local</code>')
    .replace(/<p>Gee Agent uses the latest frontier AI models available through Amazon Bedrock[^<]*<\/p>/g, '')
    .replaceAll('Not yet connected to Amazon Bedrock', 'Simulated chat · No live AI')
    .replaceAll('Preview not connected to', 'Prepared replies')
    .replace('The guide uses a cookie to keep you signed in for up to one hour.', 'The test sign-in cookie expires after 15 minutes or when you sign out.')
    .replace('class="remember-name" checked>', 'class="remember-name">')
    .replace('You don’t need to use your real name.', 'Use a fictional nickname such as River.')
    .replace('I have read and agree to the liability waiver above.', 'Simulate agreement for this test session.')
    .replaceAll('VISITORS', '')
  if (!out.includes(bar) || out.includes('127.0.0.1:46921') || out.includes('class="mac-admin"')) {
    throw new Error('Unexpected development page or owner link')
  }
  return out
}

// Inspect the data without rewriting the public bridge's compressed JSON or executing it.
function readCatalog(html) {
  const raw = html.match(/const catalog=(\{.*\})\r?\n/)?.[1]
  if (!raw) throw new Error('Missing public question catalogue')
  const { version, ...data } = JSON.parse(raw)
  if (!/^[a-f0-9]{16}$/.test(version)) throw new Error('Invalid question catalogue version')
  let catalog = data
  if (Object.hasOwn(data, 'packed')) {
    if (Object.keys(data).length !== 1 || typeof data.packed !== 'string' || data.packed.length > 900000) {
      throw new Error('Unexpected packed question catalogue')
    }
    const bytes = Buffer.from(data.packed, 'base64')
    if (bytes.toString('base64') !== data.packed) throw new Error('Invalid question catalogue encoding')
    const json = inflateSync(bytes, { maxOutputLength: 500000 })
    catalog = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(json))
  }
  if (!Array.isArray(catalog?.terms) || Object.hasOwn(catalog, 'version')) {
    throw new Error('Invalid public question catalogue')
  }
  return { raw, version, catalog }
}

function adaptChat(html, port) {
  // Intent 7 + topic 18 must still denote a review-hearing request backed by A25.
  // Only this scenario returns content. Other topics may be added independently.
  const { raw, version, catalog } = readCatalog(html)
  if (catalog.terms[18]?.[0] !== 'review hearings' || !catalog.terms[18][2].includes('A25') ||
      catalog.intents[7] !== 'How can someone ask for' ||
      catalog.sources.A25?.[1] !== 'https://www.bclaws.gov.bc.ca/civix/document/id/complete/statreg/96288_01#section25' ||
      catalog.sources.A25?.[2] !== 'December 15, 2026' || !catalog.styles.next) {
    throw new Error('Review the changed question catalogue against the simulator before running both sites')
  }
  const gate = "const production=location.protocol==='https:'&&['projectgee.com','www.projectgee.com'].includes(location.host)"
  if (!html.includes(gate) || !version) throw new Error('Unrecognized answer bridge')
  // Only the topic-code bridge belongs in the local simulator. Keep free text local.
  const info = 'This development build uses prepared replies. Sending a selection tests the simulator with public topic and style codes. Use fictional questions only.'
  const out = html.replace(gate, "const production=location.origin==='http://127.0.0.1:" + port + "'")
    .replace('chat:production?chat:null', 'chat:null')
    .replace("referrerPolicy:'no-referrer',mode:'cors'", "referrerPolicy:'origin',mode:'same-origin'")
    .replace(raw, () => raw.replace('"version":"' + version + '"', '"version":"0000000000000001"'))
    .replace(/<p>(?:Gee looks for relevant public information|When AI is available|What you type stays on this device)[^<]*<\/p>/g, '<p>' + info + '</p>')
    .replace(/<p>Your words stay in this page\.[^<]*<\/p>/g, '<p>Close the chat to clear the draft. No one monitors the simulator.</p>')
    .replace(/<article id="privacy"><h2>.*?<\/article>/s, '<article id="privacy"><h2>Development privacy</h2><p>' + info + '</p><p>Live analytics are disabled. External links open real websites.</p></article>')
    .replace(/<details><summary>Telemetry<\/summary>.*?<\/details>/s, '<details><summary>Telemetry</summary><p>Live analytics are disabled.</p></details>')
    .replace('For an AI answer, the same AI model checks the draft against the sources it cites.', 'The simulator uses a fixed test reply.')
    .replace('Gee automatically counts each reply.', 'Live analytics are disabled.')
    .replace('Ask about your rights in B.C. Review the general question before sending it to Gee AI.', 'Simulated chat. Use fictional questions only.')
    .replace('Ask Gee AI about your rights', 'Review your test question')
    .replace('Gee uses these topics and your choices to ask a general question with public sources. Amazon Bedrock processes it in Canada or the United States. Your words stay on this device. AI can make mistakes.', info)
    .replace(/Only this general question, your choice and public sources go to Amazon Bedrock[^']+/, info)
    .replace(/<p>(?:Opening the chat checks whether AI is available|Your device turns supported questions into general topics)\.[^<]*<\/p>/g, '<p>' + info + '</p>')
    .replace('AI can make mistakes. No one monitors this chat. I can’t contact anyone for you.', info)
    .replaceAll('Send this question to AI', 'Send to simulator')
    .replace("node('h3','Gee’s answer','answer-label')", "node('h3','Simulated reply · Development only','answer-label')")
    .replace('General information only. AI can miss important details. Check with a rights advisor or lawyer about your situation.', 'This fixed answer tests the simulator. Do not use it as advice.')
    .replace('Also count the type of question and answer style. Optional.', 'Test the optional counting flag. No live analytics.')
  if (!out.includes('"version":"0000000000000001"') || !out.includes('Send to simulator') ||
      /go to Amazon Bedrock|send it to Amazon Bedrock|Amazon Bedrock (?:may )?process|Send this question to AI|I use Nova|Send uses Amazon Nova/.test(out)) {
    throw new Error('Review the changed simulator disclosure')
  }
  return out
}

function patientPages(html, ports) {
  const other = { url: 'http://127.0.0.1:' + ports.founder + '/landing', label: 'Founder site' }
  // The production handler serves /favicon.ico. Use the same public shield already in the header.
  const shield = html.match(/<a class="brand"[^>]*><img src="(data:image\/svg\+xml;base64,[A-Za-z0-9+/=]+)"/)?.[1]
  if (shield) html = html.replaceAll('href="/favicon.ico"', 'href="' + shield + '"')
  const [frame, essay] = html.split('<!--GEE_ESSAY-->')
  const [before, home, guide, sources, after] = frame.split('<!--GEE_PAGE-->')
  if (!essay || !home || !guide || !sources || !after) throw new Error('Unrecognized patient site bundle')
  const page = (body, title) => preview(adaptChat((title ?
    before.replace('Project Gee | Help for involuntary patients in B.C.', title + ' | Project Gee') :
    before) + body + after, ports.patient), other)
  const landing = page(home)
  const pages = new Map([
    ['/', landing], ['/landing', landing], ['/get-help', landing],
    ['/rights/privacy', landing], ['/rights/why-gee', landing], ['/rights/how-it-works', landing],
    ['/rights', page(guide, 'Know your rights')], ['/rights/data-sources', page(sources, 'Data Sources (KB)')],
    ['/my-story', preview(adaptChat(essay, ports.patient), other)]
  ])
  pages.topicCount = readCatalog(landing).catalog.terms.length
  return pages
}

// Direct access to a public information panel should not include the guest-only chapters.
function publicPanel(guide, name) {
  const style = section(guide, '<style ', '</style>').replace(/url\(data:image\/jpeg;base64,[^)]+\)/g, 'none')
  const nav = section(guide, '<nav class="gee-links"', '</nav>')
  const size = section(guide, '<div class="book-line">', '</select></label>') + '</div>'
  let body = name === 'geeStory' ? section(guide, '<div id="geeStory" hidden>', '</article></div>') :
    section(guide, '<section hidden id="' + name + '"', '</section>')
  if (name === 'geeSources') {
    // Preserve the citation group, title and form description used by the search index.
    for (const part of guide.split(/(<details[^>]*>.*?<\/details>)/gs)) {
      const links = part.match(/<dt><a data-source=.*?<\/dd>|<a data-source=.*?<\/a>/gs)
      if (!links) continue
      const summary = part.match(/<summary>.*?<\/summary>/s)?.[0]
      body += summary ? '<details hidden>' + summary + links.join('') + '</details>' :
        '<div hidden>' + links.join('') + '</div>'
    }
  }
  if (body.includes('class="rights-warning"') || body.includes('class="law-example"')) throw new Error('Unexpected guest material')
  return style + '<section class="advocacy guest-home book">' + nav + size + body +
    '<button hidden id="bookToggle"></button></section>' + section(guide, '<script ', '</script>')
}

function founderPages({ founder, css, logo }, ports) {
  const other = { url: 'http://127.0.0.1:' + ports.patient + '/#gee', label: 'Patient chat' }
  const extract = name => {
    const tag = '<template id="' + name + '">'
    const block = section(founder, tag, '</template>')
    founder = founder.replace(block, '')
    return block.slice(tag.length, -'</template>'.length)
  }
  let story = extract('storyPage')
  const guide = extract('rightsGuide')
  let reflection = section(founder, '<article class="reflection"', '</article>')
  // One legacy builder includes both reader functions on the story route.
  // Put the reflection controls on their own page without changing the checkout.
  const controls = story.match(/function prepareReflection\(\)\{[\s\S]*?\n\}/)?.[0]
  if (controls) {
    story = story.replace(controls, '')
    reflection += '<script>' + controls + '\nprepareReflection()</script>'
  }
  const start = founder.slice(0, founder.indexOf('<!--entry-->'))
  const footer = founder.slice(founder.indexOf('<footer>'))
  const frame = start.split('<main class="publicHome">')[0].replace('class="signedout"', 'class="guest"')
  const page = (html, title) => preview(title ? html.replace('<title>Project Gee</title>', '<title>' + title + ' | Project Gee</title>') : html, other)
  const article = (content, title) => page(start + content + '</section></main>' + footer, title)
  const book = content => page(frame + '<main>' + content + '</main>' + footer, 'Patient Rights')
  const landing = page(founder.replace(reflection.split('<script>')[0], ''))
  // The shared sign-in form already includes the official guide and privacy links.
  const roles = section(landing, '<fieldset class="roleboxes">', '</fieldset>')
  const layout = section(landing, '<template id="patient-layout">', '</template>')
  const direct = landing.replace(roles, '<input type="hidden" name="role" value="3">')
    .replace(layout, '')
    .replace(section(landing, '<p class="unavailable"', '</p>'), '')
    .replace(section(landing, '<!--entry-->', '<form id="auth"'), '<h1>Patient sign-in</h1><form id="auth"')
    .replace('>Continue</button>', '>Open the rights guide</button>')
  if (!landing.includes('name="waiver" value="2026-12-30.1"') || !frame.includes('<nav id=nav></nav>')) {
    throw new Error('Review changes to guest sign-in and sign-out')
  }
  const signed = book(guide).replace('<nav id=nav></nav>', '<nav id=nav><form method="post" action="/rights"><button id=logout name=action value=logout>Sign out</button></form></nav>')
  return new Map([
    ['/', landing], ['/landing', landing], ['/landing/', landing], ['/get-help', direct], ['/get-help/', direct],
    ['/rights', landing], ['POST /rights', signed], ['/style.css', css], ['/Project-G.svg', logo],
    ['/my-story', article(story, 'My Story. My Mission.')], ['/reflection', article(reflection, 'The Things We Remember')],
    ['/rights/why-gee', book(publicPanel(guide, 'geeStory'))],
    ['/rights/operating-contract', book(publicPanel(guide, 'geeContract'))],
    ['/rights/data-sources', book(publicPanel(guide, 'geeSources'))],
    ['/rights/privacy', book(publicPanel(guide, 'geePrivacy'))]
  ])
}

export function buildSites(root, ports = { patient: 4173, founder: 4174 }) {
  if (![ports.patient, ports.founder].every(port => Number.isInteger(port) && port > 0 && port <= 65535) ||
      ports.patient === ports.founder) throw new Error('Expected two distinct local ports')
  const source = bundles(root)
  return { patient: patientPages(source.patient, ports), founder: founderPages(source, ports) }
}
