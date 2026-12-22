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
    const target = button(label)
    if (!target) throw Error('button disappeared ' + label)
    target.click()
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
  await click('创建会议')
  await wait(() => get('.el-dialog input[placeholder*="未来教育"]'), 'create form')
  await wait(() => get('.el-dialog .el-radio-button'), 'mode choice')
  const online = [...doc().querySelectorAll('.el-radio-button')].find(b => b.textContent.trim() === '线上')
  online.click()
  await wait(() => !get('[placeholder="会议举办城市"]'), 'online location')
  input('.el-dialog input[placeholder*="未来教育"]','测试线上论坛')
  input('.el-dialog input[placeholder*="FEF"]','DEMO')
  const start = get('.el-dialog .el-date-editor input')
  start.focus()
  start.click()
  await wait(() => get('.el-date-table td.today span'), 'calendar')
  get('.el-date-table td.today span').click()
  await wait(() => start.value && doc().querySelectorAll('.el-dialog .el-date-editor input')[1]?.value === start.value,'one day meeting')
  await click('创建并选择服务 →')
  await wait(() => get('.wizard .features'), 'setup')
  if (get('.wizard input[value="hotel"]') || get('.wizard input[value="food"]')) throw Error('online services')
  await click('下一步 · 安排日期 →')
  await click('预览阶段和任务 →')
  await wait(() => get('#date-registration small'), 'incomplete dates')
  await click('补齐建议日期')
  await click('保存草稿')
  await click('← 修改服务')
  await click('下一步 · 安排日期 →')
  await click('预览阶段和任务 →')
  await wait(() => get('.wizard')?.innerText.includes('核对音响') && get('.wizard').innerText.includes('会议秘书'), 'task preview')
  if (get('.wizard').scrollWidth > get('.wizard').clientWidth || get('.content').scrollWidth > get('.content').clientWidth)
    throw Error('wizard overflow')
  await click('确认并应用方案')
  await click('返回检查')
  frame.src = '/conference-setup?confId=B'
  await wait(() => get('.wizard .el-alert')?.textContent.includes('不能调整'), 'restricted setup')
  if (button('恢复草稿') || get('.wizard .features')) throw Error('restricted meeting')
  frame.src = '/conference-setup?confId=DEMO'
  await click('恢复草稿')
  await click('恢复填写内容')
  await wait(() => doc().body.innerText.includes('已恢复本标签页的草稿'), 'draft restored')
  await click('下一步 · 安排日期 →')
  await click('预览阶段和任务 →')
  await click('确认并应用方案')
  await click('应用方案')
  await wait(() => get('.console-header'), 'applied')
  frame.src = '/portal'
  await wait(() => get('.conference-card:not(.featured) .enter'), 'back to portal')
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
    if (path.endsWith('/conference/DEMO')) {
      return res.end(JSON.stringify({code:'0', data:{title:'测试线上论坛',shortName:'DEMO',id:'3',
        createTime:'2027-01-01 12:00:00',startTime:'2028-06-01',endTime:'2028-06-01',staffManager:true}}))
    }
    if (path.endsWith('/plan')) return res.end(JSON.stringify({code:'0',data:{revision:0}}))
    if (path.endsWith('/plan/preview') || path.endsWith('/plan/apply') || path.endsWith('/v1/conference')) {
      let raw = ''
      req.setEncoding('utf8')
      req.on('data', part => { raw += part })
      req.on('end', () => {
        const body = JSON.parse(raw)
        const valid = body.settings
          ? body.settings.mode === 'ONLINE' && Object.keys(body.settings.dates).length === 5
          : body.shortName === 'DEMO' && !body.city && !body.country
        const times = {start:'2028-06-01T01:00:00Z',end:'2028-06-01T02:00:00Z'}
        res.end(JSON.stringify({code:valid ? '0' : '1',data:{
          items:[{...times,code:'CHECK',name:'核对音响',stage:'LIVE',role:'SECRETARY',review:1}],
          stages:[{...times,code:'LIVE',name:'会议执行'}],removed:[],skipped:[],
          warnings:[],missingRoles:['SECRETARY'],added:1,retained:0}}))
      })
      return
    }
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
