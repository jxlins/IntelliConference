interface MeetingDates {
  startTime?: string
  endTime?: string
  currentState?: string
}

const day = 86400000
// ConferencePageRespDTO serializes date-only fields in GMT+8.
export function portalDay(now: number) {
  return Math.floor((now + 8 * 3600000) / day)
}

function dayNumber(value?: string) {
  if (!value || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return NaN
  const time = Date.parse(value + 'T00:00:00Z')
  return Number.isFinite(time) && new Date(time).toISOString().startsWith(value) ? time / day : NaN
}

export function meetingStatus(meeting: MeetingDates, today: number) {
  if (meeting.currentState === 'ARCHIVED') return '已归档'
  const start = dayNumber(meeting.startTime)
  const end = dayNumber(meeting.endTime)
  if (!Number.isFinite(start) || (meeting.endTime && !(end >= start))) return '日期待确认'
  if (start > today) return `距开幕 ${start - today} 天`
  if (start === today) return '今日开幕'
  if (!Number.isFinite(end)) return '结束日期待确认'
  return today <= end ? '会期中' : '会期已结束'
}

export function featuredMeeting<T extends MeetingDates>(meetings: T[], today: number) {
  let best: T | undefined
  let score = Infinity
  for (const item of meetings) {
    const start = dayNumber(item.startTime)
    const end = dayNumber(item.endTime)
    if (item.currentState === 'ARCHIVED' || !Number.isFinite(start)
      || (item.endTime && !(end >= start)) || (start < today && !(end >= today))) continue
    const distance = Math.max(start - today, 0)
    if (distance < score) {
      score = distance
      best = item
    }
  }
  return best
}
