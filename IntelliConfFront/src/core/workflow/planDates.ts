type Dates = Record<string, string>
const day = 86400000

// Arithmetic on the meeting's wall-clock fields. The plan service resolves DST.
function wallTime(value?: string) {
  return value ? Date.parse(value.replace(' ', 'T') + 'Z') : NaN
}

function format(time: number) {
  return new Date(Math.floor(time / 60000) * 60000).toISOString().slice(0, 19).replace('T', ' ')
}

export function suggestDates(dates: Dates, fields: string[]) {
  const launch = wallTime(dates.launch)
  const start = wallTime(dates.start)
  const end = wallTime(dates.end)
  if (!(launch < start && start <= end)) return {}
  const result: Dates = {}
  function fill(id: string, time: number) {
    if (fields.includes(id) && !dates[id] && Number.isFinite(time)) result[id] = format(time)
    return wallTime(dates[id] || result[id])
  }
  const registration = fill('registration', start - Math.min(day, (start - launch) / 10))
  const submission = fill('submission', launch + (registration - launch) * 0.45)
  const notice = fill('notice', submission + (registration - submission) / 2)
  const from = fields.includes('notice') ? notice : launch
  fill('early', from + (registration - from) / 3)
  fill('author', from + (registration - from) / 2)
  fill('final', from + (start - from) / 2)
  fill('rights', from + (start - from) * 0.6)
  const close = fill('close', end + 14 * day)
  fill('delivery', end + (close - end) / 2)
  return result
}

export function dateIssue(d: Dates) {
  if (d.launch! >= d.start!) return ['launch','筹备启动必须早于会议开始']
  if (d.end! < d.start!) return ['end','会议结束不能早于会议开始']
  if (d.close! <= d.end!) return ['close','预计结项应在会议结束之后']
  if (d.registration! < d.launch! || d.registration! > d.start!) return ['registration','常规注册截止应在筹备启动和会议开始之间']
  if (d.submission && d.submission < d.launch!) return ['submission','投稿截止不能早于筹备启动']
  if (d.notice && (d.notice <= d.submission! || d.notice >= d.start!)) return ['notice','录用通知应晚于投稿截止、早于会议开始']
  const intervals = [
    ['author','作者注册截止','notice','registration','录用通知与常规注册截止'],
    ['early','早鸟截止',d.notice ? 'notice' : 'launch','registration',d.notice ? '录用通知与常规注册截止' : '筹备启动与常规注册截止'],
    ['final','终稿截止','notice','start','录用通知与会议开始'],
    ['rights','授权截止','notice','start','录用通知与会议开始'],
    ['delivery','出版交付','end','close','会议结束与预计结项'],
  ] as const
  for (const [id,label,first,last,range] of intervals) {
    const value = d[id]
    if (value && (value < d[first]! || value > d[last]!)) return [id, label + '应在' + range + '之间']
  }
}
