export interface Impact {
  slots:string[]; shifts:string[]; reviews:string[]; collaboration:string[]; sending:string[]
  mailReview:string[]; reassign:string[]; changedDates:string[]; expiredExceptions:number; withdrawnTasks:number
}

export function blockers(impact?:Impact) {
  if (!impact) return []
  return [
    [impact.slots,'场次超出新会期，请先调整或取消场次'],
    [impact.shifts,'班次超出新会期，请先调班或撤班'],
    [impact.reviews,'待取消任务正在审核，请先办结或退回'],
    [impact.collaboration,'待取消任务仍有协作子任务，请先处理'],
    [impact.sending,'任务邮件正在发送，请等待结束后再核对'],
  ].flatMap(([list,hint])=>Array.isArray(list) && list.length ? [hint+' · '+list.join('、')] : [])
}

interface Profile {
  revision:number
  settings:{mode:string; language:string; zone:string; features:string[]; dates:Record<string,string>}
}

// Only acknowledge a lost response when the server has exactly the proposed next revision and contents.
export function applied(current:Profile, sent:Profile) {
  const a=current?.settings, b=sent.settings
  return current?.revision===sent.revision+1 && !!a && a.mode===b.mode && a.zone===b.zone &&
    a.language===b.language && a.features.length===b.features.length && b.features.every(f=>a.features.includes(f)) &&
    Object.keys(a.dates).length===Object.keys(b.dates).length && Object.keys(b.dates).every(k=>a.dates[k]===b.dates[k])
}
