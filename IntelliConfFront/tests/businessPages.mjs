// Browser checks use the same loopback server and isolated session as navigation.smoke.mjs.
export async function checkBusinessPages({frame,get,wait,input,button,doc,click}) {
  const visit = async (path, selector, text) => {
    const previous = doc()
    frame.src = path
    await wait(() => previous !== doc() && get(selector)?.innerText.includes(text), path + ' ' + text)
  }
  for (const [page,record] of [
    ['program','主题报告'], ['operations','开幕会场'], ['registration','测试参会者'],
    ['papers','模拟论文'], ['conference-committee-init','测试委员'], ['conference-users','程序委员会主席'],
  ]) {
    await visit('/'+page+'?confId=A&fromTask=42','.business-page',record)
    if (!get('.head-actions a')?.href.includes('resumeTask=42')) throw Error(page+' task link')
    if (get('.content').scrollWidth > get('.content').clientWidth+1) throw Error(page+' page overflow')
    input('.record-filters input','nomatch')
    await wait(() => get('.record-filters [role=status]')?.innerText.includes('显示 0 /'),page+' filter')
    await click('重置筛选')
    await wait(() => get('.business-page')?.innerText.includes(record),page+' reset')
    if (page === 'papers') {
      get('.results summary').click()
      await wait(() => button('确认签收')?.disabled,'signature requires receipt')
      input('.results form input[placeholder="新回执编号"]','demo-receipt')
      input('.results form input[placeholder="核对依据或外部通知凭据"]','verified')
      await click('确认签收')
      await wait(() => get('.results')?.innerText.includes('签收回执 demo-receipt'),'signed result version')
      await click('例外待审 1')
      get('.el-table .el-button').click()
      await wait(()=>get('.exceptions .mark summary'),'approval available')
      get('.exceptions .mark summary').click()
      await wait(()=>button('批准例外')?.disabled,'approval note required')
      input('.exceptions .mark textarea','approved')
      await click('批准例外')
      await wait(()=>!get('.progress-detail') && button('缺终稿 1') && !button('缺授权 1') && !button('例外待审 1'),'approved rights only')
      await click('缺终稿 1')
      await wait(() => get('.gap-list [aria-pressed=true]'), 'paper gap selection')
      input('.record-filters input','actual@example.invalid')
      await wait(() => get('.record-filters [role=status]')?.innerText.includes('1 / 1'),'actual presenter search')
      get('.el-table .el-button').click()
      await wait(() => get('.progress-detail')?.innerText.includes('代讲') && button('登记终稿'),'paper details')
      await click('登记终稿')
      await wait(() => button('保存记录')?.disabled,'missing reference')
      input('.progress-detail input','test-receipt')
      await wait(() => !button('保存记录')?.disabled,'receipt entered')
      await click('保存记录')
      await wait(() => !get('.progress-detail') && get('.el-table .el-button') && !button('缺终稿 1'),'refresh paper progress')
      get('.el-table .el-button').click()
      await wait(() => get('.progress-detail')?.innerText.includes('test-receipt') && button('撤回确认'),'saved paper reference')
      get('.withdraw summary').click()
      await wait(() => button('确认撤稿')?.disabled,'withdrawal needs confirmation')
      await click('核对撤稿影响')
      await wait(()=>get('.withdraw .impact')?.innerText.includes('保留 1 条现场结果'),'impact preview')
      input('.withdraw input[placeholder^="撤稿依据"]','author request')
      input('.withdraw input[placeholder^="再次输入"]','wrong')
      if (!button('确认撤稿').disabled) throw Error('wrong paper number')
      input('.withdraw input[placeholder^="再次输入"]','P-01')
      await click('确认撤稿')
      await wait(() => !get('.progress-detail') && get('.results')?.innerText.includes('第 2 版')
        && get('.results').innerText.includes('待签收') && !get('.gap-list'),'withdrawal invalidates signature')
      await click('撤稿记录')
      await wait(() => get('.progress-detail')?.innerText.includes('test-receipt'),'withdrawn history retained')
      if (button('撤回确认') || get('.withdraw')) throw Error('withdrawn paper editable')
    }
    if (page === 'program') {
      input('.record-filters input','P-01 主持人')
      await wait(() => get('.record-filters [role=status]')?.innerText.includes('1 / 2'),'program multi-keyword')
      get('.record-filters .el-select__wrapper').click()
      const option = () => [...doc().querySelectorAll('.el-select-dropdown__item')].find(item => item.innerText === '缺席' && item.offsetWidth)
      await wait(option,'outcome choices')
      option().click()
      await wait(() => get('.record-filters [role=status]')?.innerText.includes('0 / 2'),'combined outcome and keyword')
      await click('重置筛选')
      await wait(() => get('.record-filters [role=status]')?.innerText.includes('2 / 2'),'reset combined filters')
      get('#tab-checks').click()
      await wait(()=>button('确认报告人') && get('.preparation')?.innerText.includes('待补齐班次'),'schedule gaps')
      if (!button('安排场次')?.disabled) throw Error('unconfirmed presenter')
      await click('确认报告人')
      await wait(()=>button('保存报告人')?.disabled,'presenter evidence')
      input('.speaker-form input[placeholder="确认回执编号"]','speaker-proof')
      await click('保存报告人')
      await wait(()=>get('.preparation')?.innerText.includes('speaker-proof'),'confirmed presenter')
      await click('安排场次')
      await wait(()=>button('保存场次'),'slot editor')
      const fields=Array.from(doc().querySelectorAll('.el-drawer input'),item=>item.value)
      if (!['P-03','自动填入标题','demo@example.invalid'].every(value=>fields.includes(value))) throw Error('paper to slot')
    }
    if (page === 'operations' && get('.business-page').innerText.includes('其他分类的记录')) throw Error('ledger category')
    if (page === 'operations') {
      await wait(()=>get('.receipts')?.innerText.includes('FIELD-12'),'onsite follow-up')
      get('.receipts button').click()
      await wait(()=>button('新增现场遗留'),'field receipt action')
      if (get('.receipts').innerText.includes('保密')) throw Error('unrelated receipt visible')
    }
    if (page === 'conference-committee-init') {
      await click('重新发送')
      await wait(() => doc().body.innerText.includes('核对收件人和岗位'), 'recipient confirmation')
      await click('返回检查')
    }
    if (page === 'conference-users') {
      get('#tab-participants').click()
      await wait(() => get('.user-tabs')?.innerText.includes('测试参会者'), 'participant table')
    }
  }
  await visit('/program?confId=B','.business-page','无权查看会议议程')
  if (get('.el-table') || button('新增场次')) throw Error('restricted agenda')
  await visit('/papers?confId=B','.business-page','无权执行此操作')
  if (get('.import-panel') || get('.el-table')) throw Error('restricted paper ledger')
  await visit('/conference-committee-init?confId=B','.business-page','仅限未归档会议')
  if (button('保存草稿') || get('.summary-grid')) throw Error('restricted committee')
  await visit('/registration?confId=ARCHIVE','.business-page','已归档')
  if (button('登记报名') || button('签到') || button('编辑')) throw Error('registration archive')
  await visit('/committee-invite?token=expired','.invite-page','邀请已过期')
  if (button('同意并加入委员会') || get('#meeting-nav')) throw Error('expired invitation')
  await visit('/committee-invite?token=valid','.invite-page','测试委员')
  if (!button('同意并加入委员会')) throw Error('valid invitation')
}

export function businessFixture(path) {
  const person = {name:'测试参会者',email:'demo@example.invalid',papers:['P-01'],amount:0,currency:'CNY',state:'FREE',role:'AUTHOR'}
  if (path.endsWith('/papers/withdraw-impact')) return {version:1,slots:[],registrations:1,actualReports:1,exceptions:1,publicationReceipts:0,delivered:false}
  if (path.endsWith('/papers/progress')) return {owner:true,editable:true,publication:'ENABLED',canSign:true,canWithdraw:true,
    batches:[{version:1,source:'Sample',total:1,accepted:1,pending:0,changes:[{number:'P-01',decision:'ACCEPTED'}]}],rows:[{
    paper:{number:'P-01',title:'模拟论文',authors:[person.email],decision:'ACCEPTED'},covered:true,
    registrations:[{email:person.email,state:'FREE',checkedIn:true}],marks:{},
    slots:[{number:'S1',room:'A',speaker:person.email,outcome:'SUBSTITUTE',presenter:'actual@example.invalid'}],
  }]}
  const role = {roleDefId:1,roleCode:'PROGRAM_CHAIR',roleName:'程序委员会主席',committeeName:'程序委员会',isRequired:1}
  if (path.endsWith('/program')) return {
    checks:{submissions:true,signed:true,staffRequired:true,venueRequired:true,slots:2,rooms:['会场0'],
      unconfirmed:['会场1'],unstaffed:['S0'],conflicts:[],papers:[{number:'P-03',title:'自动填入标题',
        authors:[person.email],revision:0,email:null,slot:null,registered:false,exception:false,matches:false}]},
    zone:'Asia/Shanghai', attendance:[],changes:[],slots:['主题报告','圆桌讨论'].map((title,i)=>({
      title,number:'S'+i,room:'会场'+i,paper:'P-0'+(i+1),chair:'主持人',speaker:'报告人',
      start:'2027-06-01T09:00:00',end:'2027-06-01T10:00:00',outcome:'PLANNED',
    })),
  }
  if (path.endsWith('/registration')) return {rows:[person],gaps:[],archived:path.includes('/4/')}
  if (path.endsWith('/operations/delivery')) return [
    {kind:'FIELD_REVIEW',label:'现场遗留',confirmed:0,pending:0,problems:['补录 FIELD-12']},
    {kind:'FINANCE_CLOSE',label:'保密',confirmed:1,pending:0,problems:[]},
  ]
  if (path.endsWith('/operations')) return [
    {kind:'VENUE',ref:'A01',label:'开幕会场',state:'OPEN'},
    {kind:'BUDGET',ref:'A02',label:'其他分类的记录',state:'OPEN'},
  ]
  if (path.endsWith('/papers')) return [{number:'P-01',title:'模拟论文',authors:[person.email],decision:'ACCEPTED'}]
  if (path.endsWith('/participant/list')) return {records:[person],total:1,pages:1}
  if (path.endsWith('/committee/roles')) return [role]
  if (path.endsWith('/committee/invitations')) return [{...role,invitationId:7,invitationStatus:'SENT',inviteeName:'测试委员',inviteeEmail:person.email}]
  if (path.endsWith('/committee/setup-summary')) return {missingRequiredRoles:[role],requiredRoleCount:1,totalInvitationCount:1,sentCount:1}
  if (path.endsWith('/token/expired') || path.endsWith('/token/valid')) return {
    conferenceName:'模拟邀请',roleName:'测试委员',invitationStatus:'SENT',expired:path.endsWith('/expired'),inviteeEmail:person.email,
  }
}
