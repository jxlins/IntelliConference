// A short browser journey with two synthetic roles. Real workflow rules are tested by LifecycleMysqlIT.
export function createLifecycleFixture() {
  let meeting
  let applied = false
  let previewed = false
  let submitted = false
  let reviewed = false
  let archived = false
  const first = { taskId:31, conferenceId:3, taskCode:'CHECK', taskName:'核对音响', stageId:1,
    principalRole:'SECRETARY', principalUserId:11, principalName:'模拟秘书', completionType:'MANUAL_CONFIRM',
    requiresSubmission:true, reviewVersion:1 }
  const closing = { taskId:32, conferenceId:3, taskCode:'CLOSE_CONFERENCE_PROJECT', taskName:'会议结项',
    stageId:2, principalUserId:12, principalName:'模拟主席', completionType:'SYSTEM_CHECK' }
  return (req,res,path) => {
    const chair = req.headers.username === 'chair'
    const reply = data => res.end(JSON.stringify({code:'0',data}))
    const reject = () => res.end(JSON.stringify({code:'1', message:'模拟会议状态或人员不符'}))
    const receive = callback => {
      let raw = ''
      req.setEncoding('utf8')
      req.on('data', chunk => { raw += chunk })
      req.on('end', () => callback(JSON.parse(raw)))
      return true
    }
    if (path.endsWith('/v1/conference') && req.method === 'POST') return receive(body => {
      if (body.shortName !== 'DEMO' || body.city || body.country) return reject()
      meeting = { ...body, id:'3', createTime:'2020-01-01 12:00:00',staffManager:true }
      reply(null)
    })
    if (!meeting) return false
    if (path.endsWith('/conference/DEMO')) return reply({...meeting, currentUserId:chair ? 12 : 11,
      currentState:archived?'ARCHIVED':'PREPARING',setupStatus:applied?'TASK_GENERATED':'BASIC_CREATED'})
    if (path.endsWith('/conference/DEMO/stages')) return reply([])
    if (!path.startsWith('/api/conferences/3/')) return false
    if (path.endsWith('/plan')) return reply({revision:0})
    if (path.endsWith('/plan/preview') || path.endsWith('/plan/apply')) return receive(({settings,expectedImpact})=>{
      if (settings.mode!=='ONLINE' || Object.keys(settings.dates).length!==5 ||
          !settings.dates.start.startsWith(meeting.startTime) || applied) return reject()
      if (path.endsWith('/apply')) {
        if (!expectedImpact || expectedImpact.slots.length) return reject()
        applied=true
      }
      const impact={slots:previewed?[]:['S-01'],shifts:[],reviews:[],collaboration:[],sending:[],
        reassign:[],mailReview:[],changedDates:[],withdrawnTasks:0,expiredExceptions:0}
      previewed=true
      const {start,end} = settings.dates
      reply({impact,items:[first,closing].map(t=>({code:t.taskCode,name:t.taskName,stage:'LIVE',role:'SECRETARY',start,end})),
        stages:[{code:'LIVE',name:'会议执行',start,end}],removed:[],skipped:[],warnings:[],missingRoles:[],added:2,retained:0})
    })
    if (!applied) return false
    const work = {...first,taskStatus:reviewed?'COMPLETED':submitted?'PENDING_REVIEW':'IN_PROGRESS',
      personalState:chair?'REVIEW':submitted?'WAIT_REVIEW':'ASSIGNED',canReview:submitted && chair && !reviewed,
      completedBy:submitted?11:null,completionDesc:submitted?'已核对设备':''}
    const final = {...closing, taskStatus:archived?'COMPLETED':'IN_PROGRESS',
      personalState:chair && reviewed?'ASSIGNED':undefined}
    if (path.endsWith('/tasks/generated')) return reply([work,final])
    if (path.endsWith('/tasks/31')) return reply(work)
    if (path.endsWith('/tasks/32')) return reply(final)
    if (path.endsWith('/31/complete')) return receive(body=>{
      if (chair || submitted || body.completionDesc!=='已核对设备') return reject()
      submitted=true
      reply({taskStatus:'PENDING_REVIEW'})
    })
    if (path.endsWith('/31/review')) return receive(body=>{
      if (!chair || !submitted || reviewed || body.revision!==1 || !body.approve || !body.comment) return reject()
      reviewed=true
      reply({taskStatus:'COMPLETED'})
    })
    if (path.endsWith('/32/attachments')) return reply([{attachmentId:72,fileName:'归档清单.txt'}])
    if (path.endsWith('/32/system-check')) return reply({canComplete:reviewed,evidenceRequired:true,evidenceId:72})
    if (path.endsWith('/32/complete')) return receive(body=>{
      if (!chair || !reviewed || archived || body.evidenceId!==72 || !body.completionDesc) return reject()
      archived=true
      reply({taskStatus:'COMPLETED'})
    })
    return false
  }
}

export async function checkLifecycle({frame,get,wait,input,button,doc,click}) {
  await click('去处理')
  await wait(()=>get('#task-submission textarea'),'secretary submission')
  input('#task-submission textarea','已核对设备')
  await wait(()=>button('提交审核') && !button('提交审核').disabled,'ready for review')
  await click('提交审核')
  await wait(()=>!get('.task-drawer') && get('.personal')?.innerText.includes('等待其他审核人'),'wait for chair')
  if (button('去审核')) throw Error('self review')
  const user = localStorage.username
  localStorage.username='chair'
  frame.src='/dashboard?confId=DEMO&resumeTask=31'
  await wait(()=>get('#task-decision textarea') && get('#task-submission').innerText.includes('已核对设备'),'review deep link')
  input('#task-decision textarea','已核对')
  await click('审核通过')
  await wait(()=>!get('.task-drawer') && get('.first h3')?.innerText==='会议结项','ready to close')
  await click('去处理')
  await wait(()=>get('#task-submission textarea') && get('#task-materials')?.innerText.includes('归档清单'),'archive evidence')
  input('#task-submission textarea','已核对交付清单')
  await wait(()=>button('标记为已完成') && !button('标记为已完成').disabled,'ready to archive')
  await click('标记为已完成')
  await wait(()=>!get('.task-drawer') && get('.overview')?.innerText.includes('已归档'),'archive transition')
  if (doc().querySelectorAll('.task-row').length!==2 || get('a[href^="/conference-setup"]') || button('办会方案'))
    throw Error('archive transition did not reset filters and permissions')
  localStorage.username=user
}
