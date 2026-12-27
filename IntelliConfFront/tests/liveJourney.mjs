// Runs inside headless Chrome against the isolated Spring app. All identities and addresses are fictional.
const v1='/api/intelli-conf/v1'
const users={}
let step='startup', requests=0, approvals=0, files=0
const assert=(ok,message)=>{if (!ok) throw Error(message)}
async function api(user,path,body,denied=false) {
  requests++
  const headers=user ? {username:user,token:users[user]} : {}
  const options={headers,method:body===undefined?'GET':'POST'}
  if (body instanceof FormData) options.body=body
  else if (body!==undefined) {headers['Content-Type']='application/json';options.body=JSON.stringify(body)}
  const response=await fetch(path,options)
  const result=await response.json()
  const success=response.ok && String(result.code)==='0'
  const route=path.includes('/token/')?'invitation acceptance':path
  if (denied) {
    assert(!success && response.status<500 && result.code!=null,'expected denial '+route)
    return
  }
  assert(success,route+' '+response.status+' '+String(result.message || result.code).slice(0,140))
  return result.data
}
const email=user=>user+'@example.org'
const owner='lowner', chair='lchair', secretary='lsecretary', program='lprogram', outsider='lother'
const frame=document.createElement('iframe')
frame.width='1366';frame.height='880'
const find=selector=>frame.contentDocument?.querySelector(selector)
async function wait(test,label) {
  for(let n=0;n<200;n++) {
    if(test()) return
    await new Promise(resolve=>setTimeout(resolve,50))
  }
  throw Error(label+' '+frame.contentDocument?.body.innerText.slice(-190))
}
function input(selector,value) {
  const field=find(selector)
  field.value=value
  field.dispatchEvent(new Event('input',{bubbles:true}))
}
async function click(label) {
  const button=()=>[...frame.contentDocument.querySelectorAll('button')].find(b=>
    b.offsetWidth && !b.disabled && b.textContent.trim()===label)
  await wait(button,'button '+label)
  button().click()
}
async function page(user,path,selector,expected) {
  localStorage.setItem('username',user)
  localStorage.setItem('token',users[user])
  const old=frame.contentDocument
  frame.src=path
  if (!frame.isConnected) document.body.append(frame)
  for (let n=0;n<180;n++) {
    const doc=frame.contentDocument
    if (doc && doc!==old && doc.querySelector(selector)?.innerText.includes(expected)) return
    await new Promise(resolve=>setTimeout(resolve,50))
  }
  throw Error('page '+path+' missing '+expected+' '+frame.contentDocument?.body.innerText.slice(-150))
}
async function run(){
  step='registration and login'
  for (const user of [owner,chair,secretary,program,outsider]) {
    const password=crypto.randomUUID()
    await api(null,v1+'/user',{username:user,password,email:email(user),realName:user})
    users[user]=(await api(null,v1+'/user/login',{username:user,password})).token
    assert(users[user],'missing login token')
  }
  const settings={mode:'ONLINE',zone:'Asia/Shanghai',language:'中文',features:['papers','publication','certificate','paid'],
    dates:{launch:'2024-01-01T08:00',submission:'2024-03-01T12:00',notice:'2024-04-01T12:00',
      final:'2024-05-01T12:00',rights:'2024-05-02T12:00',author:'2024-05-15T12:00',registration:'2024-05-25T12:00',
      start:'2024-06-01T08:00',end:'2024-06-03T17:00',delivery:'2024-07-01T12:00',close:'2024-08-01T12:00'}}
  const create=async(user,key)=>{
    await api(user,v1+'/conference',{title:'L10 '+key,shortName:key,description:'Demo',host:'Test',
      startTime:'2024-06-01',endTime:'2024-06-03',contactEmail:email(user),country:'China',city:'Demo'})
    return (await api(user,v1+'/conference/'+key)).id
  }
  step='create two conferences'
  const id=await create(owner,'LIVEA'), other=await create(outsider,'LIVEB')
  const base='/api/conferences/'+id, foreign='/api/conferences/'+other
  const call=(actor,path,body,denied)=>api(actor,base+path,body,denied)
  step='seven-stage plan'
  const draft={revision:0,settings}
  const plan=await call(owner,'/plan/preview',draft)
  assert(plan.stages.length===7,'not seven stages')
  const apply={...draft,expectedImpact:plan.impact}
  await call(owner,'/plan/apply',apply)
  await call(owner,'/plan/apply',apply,true)
  await call(outsider,'/tasks/generated',undefined,true)
  const tasks=await call(owner,'/tasks/generated')
  assert(tasks.length>30,'missing tasks')
  const task=code=>tasks.find(t=>t.taskCode===code)
  const roles=await call(owner,'/committee/roles')
  const actors={SECRETARY:secretary,GENERAL_CHAIR:chair,PROGRAM_CHAIR:program}
  const ids={}
  for(const [role,user] of Object.entries(actors)){
    step='invite '+role
    const invite=await call(owner,'/committee/invitations',{roleDefId:roles.find(r=>r.roleCode===role).roleDefId,
      sourceTaskId:task('CONFIRM_CONFERENCE_COMMITTEE').taskId,inviteeName:user,inviteeEmail:email(user)})
    await call(owner,'/committee/invitations/'+invite.invitationId+'/send',{})
    const token=await (await fetch('/invite-'+invite.invitationId,{headers:{'x-inbox':location.pathname.slice(1)}})).text()
    await api(outsider,'/api/committee-invitations/token/'+encodeURIComponent(token)+'/accept',{},true)
    await api(user,'/api/committee-invitations/token/'+encodeURIComponent(token)+'/accept',{})
    ids[user]=(await api(user,v1+'/conference/LIVEA')).currentUserId
    assert(ids[user],'member not logged in')
  }
  step='assign by role'
  for (const t of tasks) {
    const lead=actors[t.principalRole]
    if (lead) await call(owner,'/tasks/'+t.taskId+'/assign',{assigneeUserId:ids[lead]})
  }
  const author='speaker@example.org'
  const row={number:'P01',title:'Live paper',decision:'ACCEPTED',authors:[author]}
  const importPaper=async(user,conf,prefix,paper)=>{
    await api(user,v1+'/participant/add',{confId:conf,name:'Speaker',email:author,institution:'Example',role:'AUTHOR'})
    const body={rows:[paper],source:'L10',version:0}
    await api(user,prefix+'/papers/preview',body)
    await api(user,prefix+'/papers/confirm',body)
  }
  step='import same number across conferences'
  await importPaper(outsider,other,foreign,{...row,title:'Other',decision:'REJECTED'})
  await importPaper(owner,id,base,row)
  await call(outsider,'/papers/progress',undefined,true)
  assert((await api(outsider,foreign+'/papers'))[0].decision==='REJECTED','cross conference overwrite')
  await page(program,'/papers?confId=LIVEA','.business-page','Live paper')
  step='results handoff and registration'
  await page(secretary,'/papers?confId=LIVEA','.results','签收当前完整名单')
  find('.results summary').click()
  input('.results input[placeholder="新回执编号"]','sign1')
  input('.results input[placeholder="核对依据或外部通知凭据"]','Test results')
  await click('确认签收')
  await wait(()=>find('.results')?.innerText.includes('签收回执 sign1'),'version receipt')
  const payment={email:author,name:'Speaker',state:'PAID',currency:'USD',amount:10,receipt:'TEST',papers:['P01'],revision:0}
  await call(program,'/registration',payment,true)
  await call(owner,'/registration',payment)
  await page(owner,'/registration?confId=LIVEA','.reg',author)
  await click('签到')
  await click('确认签到')
  await wait(()=>find('.waiting')?.innerText.includes('待签到 0'),'registration updated')
  for(const kind of ['FINAL','RIGHTS','DELIVERY']) await call(owner,'/papers/progress',
    {number:'P01',kind,confirmed:true,evidence:'demo-'+kind,revision:0})
  step='presenter and program'
  await page(program,'/program?confId=LIVEA&panel=checks','.preparation','Live paper')
  await click('确认报告人')
  await wait(()=>find('.speaker-form input[placeholder="确认回执编号"]'),'confirmation editor')
  input('.speaker-form input[placeholder="确认回执编号"]','reply')
  await click('保存报告人')
  await wait(()=>find('.preparation')?.innerText.includes('reply'),'presenter saved')
  const slot={number:'S1',room:'Room1',title:'Live talk',speaker:author,chair:email(chair),paper:'P01',
    start:'2024-06-02T10:00:00',end:'2024-06-02T10:30:00',audience:[],outcome:'PLANNED',presenter:'',memo:'',revision:0}
  await call(program,'/program',slot)
  await page(program,'/program?confId=LIVEA','.business-page','Live talk')
  await call(program,'/program',{...slot,room:'Room2',revision:1})
  await call(program,'/program',{...slot,outcome:'ABSENT',memo:'stale',revision:1},true)
  await call(program,'/program',{...slot,room:'Room2',revision:2,outcome:'SUBSTITUTE',presenter:'actual@example.org',memo:'chair'})
  const view=await call(owner,'/papers/progress')
  assert(view.rows[0].slots[0].presenter==='actual@example.org' && view.rows[0].registrations[0].checkedIn,'field data mismatch')
  step='receipts'
  for(const kind of ['BUDGET','GUEST','FINANCE_CLOSE','CERTIFICATE','PUBLICATION','DELIVERY'])
    await call(owner,'/operations',{kind,ref:kind,label:'Demo',state:'CONFIRMED',contact:'',room:'',start:null,end:null,
      currency:'CNY',amount:0,memo:'test receipt',revision:0})
  await page(owner,'/operations?confId=LIVEA','.receipts','财务结算')
  step='prevent early closing'
  const close=task('CLOSE_CONFERENCE_PROJECT')
  await call(chair,'/tasks/'+close.taskId+'/complete',{completionDesc:'early'},true)
  const sorted=[...tasks.filter(t=>t!==close),close]
  for (const t of sorted){
    step='task '+t.taskCode
    const lead=actors[t.principalRole] || owner
    const url='/tasks/'+t.taskId
    const detail=await call(lead,url)
    const command={completionDesc:'Reviewed '+t.taskCode}
    const check=detail.completionType==='SYSTEM_CHECK'?await call(lead,url+'/system-check'):null
    if (detail.completionType==='FILE_UPLOAD'||check?.evidenceRequired) {
      const body=new FormData()
      body.append('file',new Blob(['L10 synthetic evidence'],{type:'text/plain'}),'demo.txt')
      const uploader=['FINAL_READINESS_CHECK','CLOSE_CONFERENCE_PROJECT'].includes(t.taskCode)?owner:lead
      const file=await call(uploader,url+'/attachments',body)
      command.evidenceId=file.attachmentId
      files++
    }
    if (check) {
      const refreshed=await call(lead,url+'/system-check')
      assert(refreshed.canComplete,refreshed.message)
    }
    if(t===close) {
      await call(owner,url+'/complete',command,true)
      await page(chair,'/dashboard?confId=LIVEA&resumeTask='+t.taskId,'#task-materials','demo.txt')
      await wait(()=>find('#task-submission textarea'),'close task evidence')
      input('#task-submission textarea','核对签收、例外和归档材料完毕')
      await click('标记为已完成')
      await wait(()=>find('.overview')?.innerText.includes('已归档'),'read-only after close')
      continue
    }
    const done=await call(lead,url+'/complete',command)
    if(done.taskStatus==='PENDING_REVIEW'){
      const reviewer=lead===chair?owner:chair
      await call(reviewer,url+'/review',{revision:1,approve:true,comment:'independent review'})
      approvals++
    } else assert(done.taskStatus==='COMPLETED','task not completed')
  }
  step='read-only archive'
  const final=await api(owner,v1+'/conference/LIVEA')
  assert(final.currentState==='ARCHIVED','not archived: '+final.currentState)
  const stages=await api(owner,v1+'/conference/LIVEA/stages')
  assert(stages.length===7 && stages.every(s=>s.stageStatus==='COMPLETED'),'unfinished stages')
  assert((await call(owner,'/tasks/generated')).every(t=>t.taskStatus==='COMPLETED'),'unfinished tasks')
  await call(owner,'/registration',payment,true)
  await call(owner,'/plan/apply',{revision:1,settings},true)
  await call(owner,'/program',{...slot,revision:3},true)
  await page(owner,'/dashboard?confId=LIVEA','.overview','已归档')
  return 'L10 PASS stages=7 tasks='+tasks.length+' approvals='+approvals+' files='+files+' requests='+requests
}
try {document.body.textContent=await run()}
catch(e){document.body.textContent='L10 FAIL '+step+' '+e.message}
finally {await fetch('/finish')}
