// Run after npm run build. All API responses are fixtures on a loopback server.
import { createServer } from 'node:http'
import { readFileSync, mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { execFile } from 'node:child_process'
import { promisify } from 'node:util'
import assert from 'node:assert/strict'

const app = readFileSync('dist/index.html', 'utf8')
const dateAfter = days => new Date(Date.now() + days * 86400000).toISOString().slice(0, 10)
const conferences = ['A', 'B'].map((shortName, i) => ({
  id: String(i + 1), title: i ? '城市设计研讨会' : '未来教育论坛', shortName, staffManager: !i,
  organizer: !i, setupStatus: 'TASK_GENERATED', startTime: dateAfter(i ? -12 : 7),
  endTime: dateAfter(i ? -10 : 9), city: i ? '苏州' : '杭州',
  dataAccess: { operations: [], programRead: !i, paperRead: !i },
}))

// Runs in the parent of the app frame, so a route change keeps the test alive.
async function exercise() {
  const frame = document.querySelector('iframe')
  const doc = () => frame.contentDocument
  const get = selector => doc().querySelector(selector)
  const wait = async (test, label) => {
    for (let i = 0; i < 150; i++) {
      if (test()) return
      await new Promise(resolve => setTimeout(resolve, 40))
    }
    throw Error(label)
  }
  const button = label => [...doc().querySelectorAll('button')].find(b =>
    b.offsetWidth && b.textContent.trim() === label)
  const click = async label => {
    await wait(() => button(label), label)
    button(label).click()
  }
  const link = path => get('#meeting-nav a[href^="/' + path + '?"]')
  const input = (selector, value) => {
    const field = get(selector)
    field.value = value
    field.dispatchEvent(new Event('input', { bubbles: true }))
  }
  await wait(() => get('[autocomplete=current-password]'), 'login redirect')
  if (doc().documentElement.scrollWidth > +frame.width) throw Error('login width')
  input('[autocomplete=username]', 'demo')
  input('[autocomplete=current-password]', 'fixture-only')
  await click('登录')
  await wait(() => get('.el-message--error'), 'failed login')
  await wait(() => !get('.submit-btn').disabled, 'login retry')
  await click('登录')
  await wait(() => link('program') && link('conference-setup'), 'manager access')
  if (frame.width === '390') {
    if (get('nav').offsetWidth) throw Error('menu initially expanded')
    get('.toggle').click()
    await wait(() => link('program').offsetWidth, 'mobile menu')
    get('.toggle').click()
  }
  await click('切换会议')
  await click('重试')
  await wait(() => get('.choice:disabled') && get('.choice:enabled'), 'conference choices')
  get('.choice:enabled').click()
  await click('留在当前会议')
  await wait(() => !get('.choice:enabled')?.offsetWidth && !button('确认切换'), 'cancel')
  if (!link('program') || !frame.contentWindow.location.search.includes('fromTask')) throw Error('cancel lost context')
  await click('切换会议')
  await wait(() => get('.choice:enabled')?.offsetWidth, 'reopen')
  get('.choice:enabled').click()
  await click('确认切换')
  await wait(() => get('.identity strong')?.textContent === '城市设计研讨会' && link('tools'), 'switch')
  if (frame.contentWindow.location.search !== '?confId=B' || link('program') || link('conference-setup')
      || link('papers') || get('.choice') || doc().documentElement.scrollWidth > +frame.width) throw Error('isolation or layout')
  frame.src = '/certificate-download?confId=B'
  await wait(() => frame.contentWindow.location.pathname === '/certificate-download' &&
    get('#app')?.hasAttribute('data-v-app') && !get('#meeting-nav'), 'standalone page')
  frame.src = '/portal'
  await click('重新加载')
  await wait(() => get('.featured .enter'), 'featured meeting')
  if (!get('.featured').textContent.includes('未来教育论坛') || get('.featured .el-button--danger') === null
      || get('.conference-card:not(.featured) .el-button--danger') || doc().documentElement.scrollWidth > +frame.width)
    throw Error('portal role, dates or width')
  get('.conference-card:not(.featured) .enter').click()
  await wait(() => get('.identity strong')?.textContent === '城市设计研讨会', 'portal meeting link')
  localStorage.clear()
  frame.src = '/auth?mode=register&token=sample'
  await wait(() => get('[autocomplete=email]')?.readOnly, 'invited email')
  input('#pane-register [autocomplete=username]', 'demo')
  const passwords = doc().querySelectorAll('[autocomplete=new-password]')
  passwords.forEach(field => {
    field.value = 'fixture-only'
    field.dispatchEvent(new Event('input', { bubbles: true }))
  })
  await click('注册')
  await wait(() => get('.identity strong')?.textContent === '未来教育论坛', 'invite acceptance')
  document.body.textContent = 'PASS'
}

let failList = true
let failPortal = true
let failLogin = true
let pending
const server = createServer((req, res) => {
  const url = new URL(req.url, 'http://localhost')
  const path = url.pathname
  // Keep Chrome's load event pending while Vue finishes real animation frames.
  if (path === '/pending') {
    pending = res
    return
  }
  if (path === '/finish') {
    pending?.end()
    return res.end()
  }
  if (/^\/assets\/[\w.-]+\.(js|css)$/.test(path)) {
    res.setHeader('Content-Type', path.endsWith('.js') ? 'text/javascript' : 'text/css')
    return res.end(readFileSync('dist' + path))
  }
  if (path.startsWith('/api/') || path.startsWith('/invitation/')) {
    res.setHeader('Content-Type', 'application/json')
    if (path.endsWith('/user/login')) {
      const body = failLogin ? { code: '1' } : { code: '0', data: { token: 'demo' } }
      failLogin = false
      return res.end(JSON.stringify(body))
    }
    if (path.startsWith('/api/committee-invitations/token/')) {
      return res.end(JSON.stringify({ code:'0', data:{ inviteeEmail:'demo@example.invalid', conferenceShortName:'A' } }))
    }
    if (path.endsWith('/conference/page')) {
      const portal = url.searchParams.get('size') === '10'
      if (portal ? failPortal : failList) {
        if (portal) failPortal = false
        failList = false
        return res.end(JSON.stringify({ code: '1' }))
      }
      return res.end(JSON.stringify({ code: '0', data: { records: conferences, total: 2 } }))
    }
    const meeting = conferences.find(c => path.endsWith('/conference/' + c.shortName))
    return res.end(JSON.stringify({ code: '0', data: meeting || [] }))
  }
  res.setHeader('Content-Type', 'text/html; charset=utf-8')
  if (path !== '/run') return res.end(app)
  const width = Number(url.searchParams.get('width'))
  res.end(`<img hidden src="/pending"><iframe width="${width}" height="810" src="/tools?confId=A&fromTask=42"></iframe>
    <script>(${exercise})().catch(e=>document.body.textContent='FAIL '+e.message).finally(()=>fetch('/finish'))</script>`)
})

server.listen(0, '127.0.0.1')
await new Promise(resolve => server.once('listening', resolve))
try {
  for (const width of [1366, 390]) {
    failList = true
    failPortal = true
    failLogin = true
    const profile = mkdtempSync(join(tmpdir(), 'intelli-nav-'))
    try {
      const { stdout } = await promisify(execFile)(process.env.CHROME || 'chrome', [
        '--headless', '--no-first-run', '--disable-background-networking', '--user-data-dir=' + profile,
        '--dump-dom', 'http://127.0.0.1:' + server.address().port + '/run?width=' + width,
      ], { timeout: 40000, windowsHide: true })
      assert.match(stdout, /<body>PASS<\/body>/)
      console.log('Navigation passed at', width)
    } finally {
      rmSync(profile, { recursive: true, force: true, maxRetries: 5 })
    }
  }
} finally {
  server.close()
}
