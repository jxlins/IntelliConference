export function toolFixture(path) {
  if (path.endsWith('/conference/WORKER')) return {id:'8',organizer:false,title:'任务会议',shortName:'WORKER',dataAccess:{owner:false,operations:[]}}
  const tools = ['MAIL','SEAL','INVITATION','DISCOVERY'].map((code,i) => ({
    code, name:['单次发信','电子印章','邀请函','作者发现'][i],input:'示例输入',output:'示例结果',
  }))
  if (path.endsWith('/tools')) return path.includes('/2/') ? [] : tools
  if (path.endsWith('/tools/runs')) return [
    {id:7,taskId:42,actor:'测试成员',summary:'材料 TEST-7',state:'PENDING_APPROVAL',code:'MAIL'},
    {id:8,taskId:42,actor:'测试成员',summary:'材料 TEST-8',state:'FAILED',code:'SEAL'},
  ]
  if (path.endsWith('/task-mail-plans')) return [{
    taskId:42,planId:12,stageCode:'REGISTRATION',taskName:'注册提醒',subject:'报名须知',
    contentBody:'模拟正文',plannedSendTime:'2027-05-01 10:00:00',status:'PENDING_REVIEW',
    recipientCount:1,recipients:[{email:'demo@example.invalid'}],
  }]
  if (path.endsWith('/invitation-config')) return {}
}

export async function checkToolPages({frame,get,wait,input,button,doc,click}) {
  const visit = async (path,selector) => {
    const old = doc()
    frame.src = path
    await wait(() => doc() !== old && get(selector),path)
    if (path.includes('fromTask') && !get('.head-actions a')?.href.includes('resumeTask=42'))
      throw Error('lost task context ' + path)
    if (get('.content') && get('.content').scrollWidth > get('.content').clientWidth+1)
      throw Error('tool overflow ' + path)
  }
  await visit('/tools?confId=A','.history article')
  input('.lookup input','印章')
  await wait(() => doc().querySelectorAll('.catalog article').length === 1,'tool name filter')
  input('.history .record-filters input','TEST-7')
  await wait(() => doc().querySelectorAll('.history article').length === 1,'approval filter')
  await click('批准一次')
  await wait(() => get('.el-message-box')?.innerText.includes('TEST-7'),'approval reference')
  await click('取消')
  await visit('/mail-workflow?confId=A&filter=WAITING_REVIEW','.mail-table tbody tr')
  get('.mail-table tbody tr').click()
  await click('审核通过并加入发送队列')
  await wait(() => get('.el-message-box')?.innerText.includes('demo@example.invalid'),'approval addresses')
  await click('返回修改')
  await visit('/mail-compose?confId=A&fromTask=42','.el-table tbody .el-checkbox')
  input('[placeholder="请输入邮件主题"]','模拟主题')
  input('[placeholder^="请输入邮件内容"]','测试邮件，不外发')
  get('.el-table tbody .el-checkbox').click()
  await click('发送邮件')
  await wait(() => get('.el-message-box')?.innerText.includes('demo@example.invalid'),'mail addresses')
  await click('返回修改')
  if (get('[placeholder="请输入邮件主题"]').value !== '模拟主题') throw Error('mail draft lost')
  await visit('/electronic-seal','.choose-meeting')
  if (get('.seal-grid')) throw Error('unscoped seal')
  await visit('/electronic-seal?confId=A&fromTask=42','.seal-form')
  input('.seal-form input','演示印章')
  const transfer = new DataTransfer()
  transfer.items.add(new File(['fixture'], 'sample.pdf', {type:'application/pdf'}))
  const pdf = get('.pdf-drop input')
  pdf.files = transfer.files
  pdf.dispatchEvent(new Event('change',{bubbles:true}))
  await click('生成盖章 PDF')
  await wait(() => get('.el-message-box')?.innerText.includes('最后一页'),'seal page')
  await click('返回修改')
  await visit('/invitation-gateway?confId=A&fromTask=42','.content-grid')
  await visit('/author-discovery?confId=A&fromTask=42','.search-panel')
  await visit('/conference-mail-account?confId=A','.mail-account-page form')
  await visit('/mail-compose?confId=WORKER&fromTask=42','.approval .el-input input')
  await wait(() => get('.approval')?.innerText.includes('TEST-7'),'worker request context')
  input('[placeholder="请输入邮件主题"]','申请核对')
  input('[placeholder^="请输入邮件内容"]','测试申请')
  input('[placeholder^="按行填写"]','demo@example.invalid')
  input('[placeholder^="材料编号"]','TEST-42')
  await click('提交发信申请')
  await click('提交申请')
  await wait(() => doc().body.innerText.includes('发信申请已提交，尚未发送'),'request only')
  if (get('.template-row') || get('.mail-compose-page .el-table')) throw Error('worker sees owner data')
  await visit('/mail-compose?confId=B','.tool-list')
  if (get('.mail-compose-page') || button('批准一次')) throw Error('unauthorized mail')
  await visit('/invitation-letter?confId=B','.author-service .el-alert')
  if (get('.author-service iframe')) throw Error('wrong conference service')
  for (const path of ['/certificate-download','/proceedings','/invitation-letter-download']) {
    await visit(path,'.author-service iframe')
    if (get('#meeting-nav')) throw Error('standalone page')
  }
}
