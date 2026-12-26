export const positions:Record<string,string> = {
  SUPERVISOR:'现场主管', ROOM:'会场工作人员', RECEPTION:'嘉宾接待', TECH:'技术支持', VOLUNTEER:'志愿者',
}
export const states:Record<string,string> = {
  UPCOMING:'待开始', ACTIVE:'值班中', ENDED:'已结束', REVOKED:'已撤销',
}
export interface Shift {
  id:number; conferenceId:number; conference:string; zone:string; username?:string
  team:string; position:string; venue:string; start:string; end:string
  startsAt:number; endsAt:number; state:string; instructions?:string; replaces?:number
}
export function shiftTime(value:string) { return value.replace('T',' ').slice(0,16) }

export function visibleShifts(rows:Shift[], now:number) {
  return rows.filter(row => row.endsAt > now && ['ACTIVE','UPCOMING'].includes(row.state))
    .sort((a,b) => Number(b.state === 'ACTIVE') - Number(a.state === 'ACTIVE')
      || (a.state === 'ACTIVE' ? a.endsAt - b.endsAt : a.startsAt - b.startsAt))
}

export function remaining(end:number, now:number) {
  const minutes = Math.ceil((end - now) / 60000)
  if (minutes <= 0) return '已到时间'
  if (minutes >= 1440) return ''
  return [minutes >= 60 ? Math.floor(minutes / 60) + ' 小时' : '',minutes % 60 ? minutes % 60 + ' 分钟' : ''].filter(Boolean).join(' ')
}

export function waitingForShift(row:{ state:string; target?:number }, shiftId:number) {
  return ['OPEN','HANDLING'].includes(row.state) || (row.state === 'PENDING' && String(row.target) === String(shiftId))
}

export function transportFailure(error:{response?:unknown;code?:string}) {
  return !error.response && ['ERR_NETWORK','ECONNABORTED','ETIMEDOUT'].includes(error.code || '')
}
