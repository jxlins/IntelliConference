// Local fixtures only. The first write loses its response, as does the next read.
export function createFieldFixture() {
  let mode = ''
  const writes = []
  let offline = false
  let state = 'OPEN'
  return (req,res,path) => {
    const send = data => res.end(JSON.stringify({code:'0',data}))
    function interruptResponse() {
      // Deliver part of the response so Chrome cannot transparently replay a stale connection.
      res.writeHead(200,{'Content-Type':'application/json','Content-Length':100})
      res.write('{"code":',()=>res.destroy())
    }
    if (path.startsWith('/demo-field/')) {
      if (path.endsWith('/reconnect')) {
        offline = false
        return send(writes)
      }
      mode = path.split('/').pop()
      return send(writes)
    }
    const base = {conference:'现场论坛',conferenceId:9,venue:'青竹厅',team:'会务组',zone:'Asia/Shanghai',
      start:'2027-05-01T09:00:00',end:'2027-05-01T11:00:00',startsAt:Date.now()-10000,endsAt:Date.now()+3600000}
    if (path === '/api/onsite/mine') {
      if (!mode || mode === 'revoked') return send([])
      return send([
        {...base,state:'UPCOMING',position:'ROOM',startsAt:Date.now()+500000,id:12,instructions:'未来班次保密'},
        {...base,state:'ACTIVE',position:mode==='expiry'?'ROOM':mode,id:11,instructions:'检查扩音设备',
          endsAt:mode==='expiry'?Date.now()+1800:base.endsAt},
      ])
    }
    if (!path.startsWith('/api/conferences/9/shifts/11/field')) return false
    if (req.method === 'POST') {
      let body = ''
      req.setEncoding('utf8')
      req.on('data', part=>{ body += part })
      req.on('end',()=>{
        const form = JSON.parse(body)
        writes.push(form)
        if (writes.length === 1) {
          offline = true
          interruptResponse()
          return
        }
        if (form.action === 'CLAIM') state = 'HANDLING'
        if (form.action === 'RESOLVE') state = 'RESOLVED'
        send(null)
      })
      return true
    }
    if (offline) {
      interruptResponse()
      return true
    }
    return send({
      moves:[{number:'S1',fromRoom:'原会场',fromStart:base.start,toRoom:base.venue,toStart:base.start,toEnd:base.end}],
      events:[{id:70,source:11,kind:'FAULT',subject:'音响',note:'无声',state,created:base.start},
        {id:80,source:7,target:11,kind:'HANDOFF',subject:'交接设备',state:'PENDING',created:base.start}],
      slots:[{number:'S1',title:'主题报告',start:base.start,end:base.end,revision:3,outcome:'PLANNED',started:true}],
      targets:[{id:12,position:'ROOM',start:base.start,end:base.end}],
    })
  }
}

export async function checkFieldPages({frame,get,wait,input,button,doc,click}) {
  const mode = async value => (await (await fetch('/demo-field/'+value)).json()).data
  async function enter(position) {
    await mode(position)
    const before = doc()
    frame.src = '/portal?fixture='+position
    await wait(()=>doc()!==before && button('进入现场工作'),'active shift')
    if (get('.my-shifts').innerText.includes('未来班次保密') || doc().querySelectorAll('.my-shifts .enter').length!==1)
      throw Error('upcoming shift')
    await click('进入现场工作')
    await wait(()=>button('设备正常'),'field actions')
    if (get('.field').scrollWidth > get('.field').clientWidth+1) throw Error('field layout')
  }
  await enter('VOLUNTEER')
  if (button('接手异常') || button('已报告') || button('接待签到') || button('代讲')) throw Error('volunteer permissions')
  await click('异常上报')
  await wait(()=>button('确认提交')?.disabled,'required note')
  input('.sheet input','投影仪')
  input('.sheet textarea','信号中断')
  await wait(()=>!button('确认提交').disabled,'ready')
  const submit = button('确认提交')
  submit.click()
  submit.click()
  await wait(()=>get('.field')?.innerText.includes('连接中断'),'transport failure')
  await mode('reconnect')
  await wait(()=>!get('.field .line button')?.disabled,'refresh ready')
  get('.field .line button').click()
  await wait(()=>get('.sheet textarea')?.value==='信号中断','draft retained')
  await click('核对后重试')
  await wait(()=>button('异常上报') && !get('.sheet'),'retry complete')
  const writes = await mode('VOLUNTEER')
  if (writes.length!==2 || !writes[0].requestId || writes[0].requestId!==writes[1].requestId) throw Error('retry identity')
  await click('签收交班')
  await wait(()=>get('.sheet textarea'),'ack form')
  input('.sheet textarea','已清点')
  await click('确认提交')
  await wait(()=>!get('.sheet'),'acknowledged')
  await enter('ROOM')
  await click('已报告')
  await wait(()=>get('.sheet textarea'),'report form')
  input('.sheet textarea','主持人确认')
  await click('下一步核对')
  await click('确认登记')
  await wait(()=>!get('.sheet'),'report result')
  await enter('SUPERVISOR')
  await click('接手异常')
  await click('确认提交')
  await click('登记处理结果')
  await wait(()=>get('.sheet textarea'),'resolve form')
  input('.sheet textarea','设备已恢复')
  await click('确认提交')
  await wait(()=>get('.field')?.innerText.includes('已解决'),'resolved')
  await click('填写交班')
  await wait(()=>get('.sheet textarea'),'handoff form')
  input('.sheet .el-input input','投影仪交班')
  input('.sheet textarea','备用线在讲台')
  get('.sheet .el-select__wrapper').click()
  const option = () => [...doc().querySelectorAll('.el-select-dropdown__item')].find(item=>item.innerText.includes('#12') && item.offsetWidth)
  await wait(option,'successor shift')
  option().click()
  await click('下一步核对')
  await wait(()=>get('.sheet')?.innerText.includes('#12'),'check handoff target')
  await click('确认交班')
  await wait(()=>!get('.sheet'),'handoff done')
  await enter('RECEPTION')
  await click('接待签到')
  await wait(()=>button('下一步核对')?.disabled,'required identity')
  input('.sheet input[placeholder="与报名姓名一致"]','测试甲')
  input('.sheet input[type=email]','desk@example.invalid')
  await click('下一步核对')
  await wait(()=>get('.sheet')?.innerText.includes('desk@example.invalid'),'check-in preview')
  await click('确认登记')
  await wait(()=>button('接待签到') && !get('.sheet'),'check-in complete')
  if (get('.field').innerText.includes('测试甲')) throw Error('identity left on screen')
  await enter('ROOM')
  if (!get('.moves')?.innerText.includes('原会场')) throw Error('move details')
  await click('代讲')
  await wait(()=>get('.sheet textarea'),'substitute form')
  input('.sheet textarea','主持人已核对')
  if (!button('下一步核对').disabled) throw Error('missing actual presenter')
  input('.sheet input[type=email]','alt@example.invalid')
  await click('下一步核对')
  await click('确认登记')
  await wait(()=>!get('.sheet'),'substitute confirmed')
  const all = await mode('revoked')
  if (all[7]?.kind!=='CHECK_IN' || all[8]?.kind!=='SUBSTITUTE' || all[8].email!=='alt@example.invalid')
    throw Error('check-in or substitute payload')
  if (all[2]?.action!=='ACK' || all[3]?.revision!==3 || all[4]?.action!=='CLAIM' || all[5]?.action!=='RESOLVE' || all[6]?.target!==12)
    throw Error('field payloads')
  await click('刷新班次')
  await wait(()=>!get('.field') && !get('.my-shifts'),'revoked shift')
  await enter('expiry')
  await wait(()=>!get('.field') && !button('进入现场工作'),'expired shift closes')
  frame.src='/registration?confId=A'
  await click('待签到 1 人 →')
  await click('签到')
  await wait(()=>get('.el-message-box')?.innerText.includes('demo@example.invalid'),'attendance identity')
  await click('返回名单')
}
