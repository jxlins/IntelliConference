export interface PersonalTask {
  taskId: number
  taskName: string
  taskStatus?: string
  personalState?: 'ASSIGNED' | 'REVIEW' | 'WAIT_REVIEW' | 'WAIT_DEPENDENCY'
  plannedStartTime?: string
  plannedEndTime?: string
  reviewComment?: string
  completedByName?: string
}

export const filters = {
  all: '全部', ready: '可处理', due: '今日截止', overdue: '已逾期', review: '待我审核',
  returned: '被退回', waiting: '等待中', upcoming: '未开始',
}
export type Filter = keyof typeof filters

// The generated-task API serializes unqualified dates in GMT+8.
export function timestamp(value?: string) {
  if (!value) return NaN
  const raw = value.replace(' ', 'T')
  return new Date(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2})?$/.test(raw) ? raw + '+08:00' : raw).getTime()
}

export function personalRows<T extends PersonalTask>(tasks: T[], now: number, zone: string) {
  const calendar = new Intl.DateTimeFormat('sv-SE', { timeZone: zone, dateStyle: 'short' })
  const today = calendar.format(now)
  return tasks.flatMap(task => {
    const state = task.personalState
    if (!state || task.taskStatus === 'COMPLETED' || task.taskStatus === 'CANCELLED') return []
    const start = timestamp(task.plannedStartTime)
    const due = timestamp(task.plannedEndTime)
    const overdue = due < now
    const dueToday = Number.isFinite(due) && calendar.format(due) === today
    const returned = task.taskStatus === 'REJECTED'
    const waiting = state === 'WAIT_REVIEW' || state === 'WAIT_DEPENDENCY'
    const review = state === 'REVIEW'
    const upcoming = !review && !waiting && start > now
    const actionable = !waiting && !upcoming
    const tags: Filter[] = ['all']
    if (actionable) tags.push('ready')
    if (dueToday) tags.push('due')
    if (overdue) tags.push('overdue')
    if (returned) tags.push('returned')
    if (review) tags.push('review')
    else if (waiting) tags.push('waiting')
    else if (upcoming) tags.push('upcoming')
    const hint = state === 'WAIT_REVIEW' ? '已提交，等待其他审核人确认'
      : state === 'WAIT_DEPENDENCY' ? '等待前置任务完成或等待期结束'
      : review ? (task.completedByName || '负责人') + ' 已提交，待你审核'
      : upcoming ? '尚未到计划开始时间' : returned ? '请按审核意见修改' : '由我负责'
    const priority = waiting ? 5 : upcoming ? 6 : overdue ? 0 : dueToday ? 1 : returned ? 2 : review ? 3 : 4
    const action = !actionable ? '查看详情' : review ? '去审核' : returned ? '修改提交' : '去处理'
    return [{ task, tags, overdue, dueToday, returned, waiting, upcoming, review, hint, priority, actionable, action,
      sortTime: upcoming ? start : Number.isFinite(due) ? due : Infinity }]
  }).sort((a,b) => a.priority - b.priority || a.sortTime - b.sortTime || a.task.taskId - b.task.taskId)
}
