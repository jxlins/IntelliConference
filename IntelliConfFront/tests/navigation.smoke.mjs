// Run after npm run build. All API responses are fixtures on a loopback server.
import { createServer } from 'node:http'
import { readFileSync, mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { execFile } from 'node:child_process'
import { promisify } from 'node:util'
import assert from 'node:assert/strict'
import { checkBusinessPages, businessFixture } from './businessPages.mjs'
import { checkToolPages, toolFixture } from './toolPages.mjs'
import { checkLifecycle, createLifecycleFixture } from './lifecyclePages.mjs'
import { checkFieldPages, createFieldFixture } from './fieldPages.mjs'

const app = readFileSync('dist/index.html', 'utf8').replace('<head>', `<head><script>
  for (const type of ['error','unhandledrejection']) {
    addEventListener(type, event => {
      if (event.message === 'ResizeObserver loop completed with undelivered notifications.') {
        parent.layoutNotices.push(location.pathname)
        return
      }
      parent.testErrors.push(location.pathname + ' ' + (event.message || event.reason?.message || type))
    })
  }
</script>`)
const dateAfter = days => new Date(Date.now() + days * 86400000).toISOString().slice(0, 10)
const conferences = ['A', 'B'].map((shortName, i) => ({
  id: String(i + 1), title: i ? '城市设计研讨会' : '未来教育论坛', shortName, staffManager: !i,
  currentState:'PREPARING', meetingZone:'Asia/Shanghai',
  organizer: !i, setupStatus: 'TASK_GENERATED', startTime: dateAfter(i ? -12 : 7),
  endTime: dateAfter(i ? -10 : 9), city: i ? '苏州' : '杭州',
  dataAccess: { owner:!i, operations: i ? [] : ['VENUE','DELIVERY','FIELD_REVIEW'], programRead: !i, programWrite: !i, paperRead: !i },
}))
const tasks = [
  {taskName:'核对主旨报告人',personalState:'ASSIGNED',taskStatus:'REJECTED',reviewComment:'请补充报告题目',days:-1},
  {taskName:'审核嘉宾名单',personalState:'REVIEW',taskStatus:'PENDING_REVIEW',days:1},
  {taskName:'接收出版材料',personalState:'WAIT_DEPENDENCY',days:-2},
  {taskName:'检查分会场',days:3},
  {taskName:'预订会场',taskStatus:'COMPLETED',days:-6},
  {taskName:'取消的安排',taskStatus:'CANCELLED',days:-9},
].map((item,i) => ({
  taskId:i+1, taskCode:i ? 'OTHER' : 'CONFIRM_CONFERENCE_COMMITTEE', stageId:1, principalRole:'SECRETARY', taskStatus:'IN_PROGRESS',
  plannedEndTime:dateAfter(item.days)+' 12:00:00', principalUserId:i===3 ? null : 10,
  principalName:i===3 ? '' : '会务组', ...item,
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
  if (+frame.width <= 1100) {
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
  await wait(() => get('.personal .el-empty'), 'empty personal view')
  if (get('.console-main').innerText.includes('会议概览') || button('办会方案')) throw Error('manager controls leaked')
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
  if (!button('确认并应用方案').disabled || !get('.impact')?.innerText.includes('S-01')) throw Error('schedule impact missing')
  await click('重新核对影响')
  await wait(()=>button('确认并应用方案') && !button('确认并应用方案').disabled,'schedule recovery')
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
  await checkLifecycle({frame,get,wait,input,button,doc,click})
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
  await click('重新加载')
  await wait(() => get('.personal .first h3')?.innerText === '核对主旨报告人', 'first actionable task')
  const fits = () => get('.content').scrollWidth <= get('.content').clientWidth
  if (!fits() || get('.personal').innerText.includes('检查分会场') || !get('.personal').innerText.includes('请补充报告题目'))
    throw Error('personal scope or layout')
  await click('修改提交')
  await click('重新加载详情')
  await wait(() => button('重新提交审核') && get('#task-submission textarea'), 'resubmit')
  if (!button('重新提交审核').disabled || !get('.task-summary').innerText.includes('填写提交说明')) throw Error('missing description')
  input('#task-submission textarea','已补充报告题目')
  await wait(() => !button('重新提交审核')?.disabled && button('拆分子任务'), 'submission ready')
  get('.task-footer .drawer-actions button').click()
  await click('继续编辑')
  await wait(() => !button('放弃填写') && get('#task-submission textarea')?.value === '已补充报告题目', 'keep input')
  await click('拆分子任务')
  await wait(() => button('确认拆分子任务')?.disabled, 'empty subtask')
  await click('返回')
  await click('重新提交审核')
  await wait(() => !get('.task-drawer') && get('.el-message--success'), 'resubmitted')
  get('.choices .waiting').click()
  await wait(() => get('.personal article h3')?.innerText === '接收出版材料', 'dependency filter')
  if (get('.personal .first') || !button('查看详情')) throw Error('blocked task recommended')
  get('.choices .review').click()
  await wait(() => button('去审核'), 'review action')
  await click('去审核')
  await wait(() => get('#task-decision textarea') && button('审核通过'), 'reviewer')
  if (!button('审核通过').disabled || !get('#task-submission').textContent.includes('第 2 版')
      || get('.task-drawer').scrollWidth > get('.task-drawer').clientWidth) throw Error('version or layout')
  input('#task-decision textarea','请确认嘉宾姓名')
  await click('退回修改')
  await wait(() => doc().body.innerText.includes('模拟审核失败'), 'review failure')
  if (get('#task-decision textarea')?.value !== '请确认嘉宾姓名' || button('拆分子任务')) throw Error('review edit state')
  await click('退回修改')
  await wait(() => !get('.task-drawer') && doc().body.innerText.includes('已退回负责人'), 'review returned')
  get('.work-views .el-radio-button:last-child').click()
  await wait(() => get('.overview')?.innerText.includes('1 / 5'), 'progress excludes cancelled')
  if (!fits() || !get('.attention')?.innerText.includes('2 项逾期')) throw Error('overview risk or width')
  get('.attention').click()
  await wait(() => doc().querySelectorAll('.task-row').length === 2, 'overdue shortcut')
  get('.metric-card:nth-child(3)').click()
  await wait(() => button('指派') && doc().querySelectorAll('.task-row').length === 1, 'unassigned')
  get('.metric-card:last-child').click()
  await wait(() => get('.task-row')?.innerText.includes('审核嘉宾名单'), 'task review shortcut')
  get('.work-views .el-radio-button:first-child').click()
  await wait(() => button('去审核') && get('.choices .review').getAttribute('aria-pressed') === 'true', 'personal filter preserved')
  frame.src = '/dashboard?confId=A&resumeTask=3'
  await wait(() => get('.missing-papers')?.innerText.includes('P1、P2'), 'registration check shows only missing numbers')
  await wait(() => get('.system-check')?.innerText.includes('例外待审 · P1'), 'registration pending review')
  await click('重新检查')
  await wait(() => !get('.missing-papers') && get('.system-check')?.innerText.includes('均有有效注册'), 'refresh after registration')
  frame.src = '/dashboard?confId=ARCHIVE'
  await wait(() => get('.overview')?.innerText.includes('已归档'), 'archive')
  if (get('.personal') || button('办会方案') || button('指派') || get('.attention')) throw Error('archive controls')
  await click('查看详情')
  await wait(() => get('.task-summary')?.textContent.includes('已归档'), 'archive detail')
  if (button('提交审核') || button('上传文件') || button('审核通过') || get('#task-submission textarea')) throw Error('archive writes')
  frame.src = '/dashboard?confId=B'
  await wait(() => get('.personal .el-empty'), 'clear previous meeting')
  if (doc().body.innerText.includes('审核嘉宾名单')) throw Error('previous meeting tasks leaked')
  await checkBusinessPages({frame,get,wait,input,button,doc,click})
  await checkToolPages({frame,get,wait,input,button,doc,click})
  await checkFieldPages({frame,get,wait,input,button,doc,click})
  if (window.testErrors.length) throw Error(window.testErrors.join(' / '))
  document.body.textContent = 'PASS ' + window.layoutNotices.join(',')
}

let failList = true
let failPortal = true
let failLogin = true
let failTasks = true
let mismatch = true
let failReview = true
let missingRegistrations = true
let paperMark
let receipt, withdrawn
let rightsApproved
let speakerConfirmed
let field
let lifecycle
let pending
const server = createServer((req, res) => {
  const url = new URL(req.url, 'http://localhost')
  const path = url.pathname
  if (field(req,res,path)) return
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
    if (path === '/api/mail/basic-send') {
      const valid = req.headers['x-tool-intent'] === 'REQUEST' && req.headers['x-task-id'] === '42'
        && req.headers['x-review-ref'] === 'TEST-42' && !req.headers['x-approval-id']
      return res.end(JSON.stringify({code:valid ? '0' : '1',data:null}))
    }
    if (lifecycle(req,res,path)) return
    if (path === '/api/conferences/1/program/presenter' && req.method === 'POST') {
      let body=''
      req.on('data',chunk=>{body+=chunk})
      req.on('end',()=>{
        const input=JSON.parse(body)
        speakerConfirmed=input.number==='P-03' && input.email==='demo@example.invalid'
          && input.revision===0 && input.evidence==='speaker-proof'
        res.end(JSON.stringify({code:speakerConfirmed?'0':'1',data:null}))
      })
      return
    }
    if (path === '/api/conferences/1/papers/exceptions' && req.method==='POST') {
      let body=''
      req.on('data',chunk => { body += chunk })
      req.on('end',() => {
        const change=JSON.parse(body)
        rightsApproved=change.version===1 && change.number==='P-01' && change.kind==='RIGHTS'
          && change.requestId===7 && change.action==='APPROVE' && change.basis==='approved'
        res.end(JSON.stringify({code:rightsApproved?'0':'1',data:null}))
      })
      return
    }
    if (['/api/conferences/1/papers/sign','/api/conferences/1/papers/withdraw'].includes(path) && req.method==='POST') {
      let body = ''
      req.on('data',chunk => { body += chunk })
      req.on('end',() => {
        const input = JSON.parse(body)
        if (path.endsWith('/sign') && input.version===1 && input.memo==='verified') receipt = input.reference
        else if (receipt && input.version===1 && input.number==='P-01' && input.reason==='author request'
          && input.expectedImpact?.actualReports===1) withdrawn = true
        else return res.end(JSON.stringify({code:'1',message:'模拟版本冲突'}))
        res.end(JSON.stringify({code:'0',data:null}))
      })
      return
    }
    if (path === '/api/conferences/1/papers/progress' && req.method === 'POST') {
      let body = ''
      req.on('data',chunk => { body += chunk })
      req.on('end',() => {
        const update = JSON.parse(body)
        if (update.number !== 'P-01' || update.kind !== 'FINAL' || !update.confirmed || update.revision !== 0
          || update.evidence !== 'test-receipt' || paperMark) return res.end(JSON.stringify({code:'1',message:'模拟版本冲突'}))
        paperMark = {confirmed:true,revision:1,evidence:update.evidence}
        res.end(JSON.stringify({code:'0',data:null}))
      })
      return
    }
    const fixture = businessFixture(path) || toolFixture(path)
    if (path==='/api/conferences/1/program' && speakerConfirmed) {
      Object.assign(fixture.checks.papers[0],{email:'demo@example.invalid',revision:1,evidence:'speaker-proof',registered:true})
    }
    if (path === '/api/conferences/1/papers/progress' && paperMark) fixture.rows[0].marks.FINAL = paperMark
    if (path === '/api/conferences/1/papers/progress' && receipt) {
      fixture.batches[0].receipt = receipt
      fixture.exceptionsEnabled = !withdrawn
      fixture.rows[0].exceptions = [{id:7,kind:'RIGHTS',version:1,applicant:'test',basis:'demo',
        decision:rightsApproved?'APPROVED':'PENDING',mayReview:true,closeNote:withdrawn?'名单版本已更新':null}]
      if (withdrawn) {
        fixture.rows[0].paper.decision = 'WITHDRAWN'
        fixture.batches.unshift({version:2,accepted:0,total:1,pending:0,changes:[{number:'P-01',previous:'ACCEPTED',decision:'WITHDRAWN'}]})
      }
    }
    if (fixture) return res.end(JSON.stringify({code:'0',data:fixture}))
    if (path.endsWith('/1/tasks/3/system-check')) {
      const data = { canComplete:!missingRegistrations, missingPaperNumbers:missingRegistrations ? ['P1','P2'] : [],
        resultVersion:1,pendingExceptionNumbers:missingRegistrations ? ['P1'] : [],
        message:missingRegistrations ? '尚有两篇缺少有效注册' : '每篇录用稿均有有效注册' }
      missingRegistrations = false
      return res.end(JSON.stringify({code:'0',data}))
    }
    const detail = path.match(/^\/api\/conferences\/(\d+)\/tasks\/(\d+)$/)
    if (detail) {
      const id = Number(detail[2])
      const conferenceId = mismatch ? '999' : detail[1]
      mismatch = false
      if (id===3) return res.end(JSON.stringify({code:'0',data:{...tasks[2],conferenceId,
        taskCode:'TRACK_AUTHOR_REGISTRATION',completionType:'SYSTEM_CHECK',taskName:'核对作者注册'}}))
      return res.end(JSON.stringify({code:'0',data:{...tasks[id-1],conferenceId,
        taskCode:'CHECK',completionType:'MANUAL_CONFIRM',requiresSubmission:true,
        canReview:id===2,reviewVersion:2,completionDesc:id===2?'已核实名单':'',
      }}))
    }
    if (path.endsWith('/handoff')) return res.end(JSON.stringify({code:'0',data:{
      designated:7,candidates:[{id:7,name:'审核员'}],history:[],incoming:[],receipts:[],
    }}))
    if (path.endsWith('/review') || path.endsWith('/complete')) {
      if (path.endsWith('/review') && failReview) {
        failReview = false
        return res.end(JSON.stringify({code:'1',message:'模拟审核失败'}))
      }
      let body = ''
      req.setEncoding('utf8')
      req.on('data', chunk => { body += chunk })
      req.on('end', () => {
        const data = JSON.parse(body)
        const valid = path.endsWith('/review')
          ? data.revision===2 && data.approve===false && data.comment==='请确认嘉宾姓名'
          : data.completionDesc==='已补充报告题目'
        res.end(JSON.stringify({code:valid?'0':'1',data:{taskStatus:'PENDING_REVIEW'}}))
      })
      return
    }
    if (path.endsWith('/conference/ARCHIVE')) return res.end(JSON.stringify({code:'0',data:{
      ...conferences[0],currentState:'ARCHIVED',shortName:'ARCHIVE',id:'4',
    }}))
    if (path.endsWith('/4/tasks/generated')) return res.end(JSON.stringify({code:'0',data:[tasks[3]]}))
    if (path.endsWith('/1/tasks/generated')) {
      const response = failTasks ? {code:'1',message:'测试加载失败'} : {code:'0',data:tasks}
      failTasks = false
      return res.end(JSON.stringify(response))
    }
    if (path.endsWith('/subtasks')) return res.end(JSON.stringify({code:'0',data:{
      editable:url.searchParams.has('taskId') && path.startsWith('/api/conferences/1/'),
      items:[],transfers:[],people:[],
    }}))
    if (path.endsWith('/A/stages')) return res.end(JSON.stringify({code:'0',data:[
      {id:1,stageCode:'PREP',stageOrder:1,stageName:'会务准备',stageStatus:'IN_PROGRESS'},
    ]}))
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
  res.end(`<script>window.testErrors=[];window.layoutNotices=[]</script><img hidden src="/pending"><iframe width="${width}" height="810" src="/tools?confId=A&fromTask=42"></iframe>
    <script>${checkBusinessPages}
    ${checkToolPages}
    ${checkFieldPages}
    ${checkLifecycle}
    (${exercise})().catch(e=>document.body.textContent='FAIL '+e.message).finally(()=>fetch('/finish'))</script>`)
})

server.listen(0, '127.0.0.1')
await new Promise(resolve => server.once('listening', resolve))
try {
  for (const width of [1366, 390, 768, 320]) {
    lifecycle = createLifecycleFixture()
    field = createFieldFixture()
    failList = true
    failPortal = true
    failLogin = true
    failTasks = true
    mismatch = true
    failReview = true
    missingRegistrations = true
    paperMark = undefined
    receipt = undefined
    withdrawn = false
    rightsApproved = false
    speakerConfirmed = false
    const profile = mkdtempSync(join(tmpdir(), 'intelli-nav-'))
    try {
      const { stdout } = await promisify(execFile)(process.env.CHROME || 'chrome', [
        '--headless', '--no-first-run', '--disable-background-networking', '--user-data-dir=' + profile,
        '--dump-dom', 'http://127.0.0.1:' + server.address().port + '/run?width=' + width,
      ], { timeout: 65000, windowsHide: true })
      assert.match(stdout, /<body>PASS [^<]*<\/body>/)
      const notices = stdout.match(/<body>PASS ([^<]+)/)?.[1]
      if (notices) console.warn('ResizeObserver notifications deferred at',width,notices)
      console.log('Navigation passed at', width)
    } finally {
      rmSync(profile, { recursive: true, force: true, maxRetries: 5 })
    }
  }
} finally {
  server.close()
}
