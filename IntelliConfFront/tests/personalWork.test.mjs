import test from 'node:test'
import assert from 'node:assert/strict'
import { personalRows } from '../src/core/workflow/personalWork.ts'

const now = Date.parse('2026-12-17T16:30:00Z')
const item = { taskId: 1, personalState: 'ASSIGNED', plannedEndTime: '2026-12-18 02:00:00' }
const rows = (...items) => personalRows(items, now, 'Asia/Shanghai')

test('private list excludes unrelated, completed and cancelled work', () => {
  assert.deepEqual(rows({}, ...['COMPLETED','CANCELLED'].map(taskStatus => ({...item, taskStatus}))), [])
})
test('honors start, inclusive deadline, timezone and missing dates', () => {
  assert.deepEqual(rows({...item, plannedEndTime:'2026-12-18 00:30:00'})[0].tags, ['all','ready','due'])
  assert.ok(rows({...item, plannedStartTime:'2026-12-18 01:00:00'})[0].upcoming)
  assert.ok(rows({...item, plannedEndTime:undefined})[0].tags.includes('ready'))
  const later = {...item, plannedEndTime:'2026-12-18 16:00:00'}
  assert.ok(rows(later)[0].dueToday)
  assert.ok(!personalRows([later], now, 'America/New_York')[0].dueToday)
})
test('review, return and waiting are distinct and overdue rows occur once', () => {
  const result = rows(...['WAIT_DEPENDENCY','WAIT_REVIEW','REVIEW'].map(personalState => ({...item, personalState})),
    {...item, taskStatus:'REJECTED', plannedEndTime:'2026-12-18 00:29:59'})
  assert.equal(result.length, 4)
  assert.deepEqual(result.map(r => r.tags), [['all','ready','due','overdue','returned'],['all','ready','due','review'],['all','due','waiting'],['all','due','waiting']])
})

test('actionable work comes first even when blocked tasks are overdue', () => {
  const result = rows(
    {...item, taskId:2, personalState:'WAIT_REVIEW', plannedEndTime:'2026-12-17 00:00:00'},
    {...item, taskId:3, taskStatus:'REJECTED', plannedEndTime:'2026-12-22 01:00:00'},
    {...item, taskId:4, personalState:'REVIEW', plannedEndTime:'2026-12-19 01:00:00'},
    item,
  )
  assert.deepEqual(result.map(row => row.task.taskId), [1,3,4,2])
  assert.deepEqual(result.map(row => row.action), ['去处理','修改提交','去审核','查看详情'])
  assert.deepEqual(result.filter(row=>row.actionable).map(row=>row.task.taskId),[1,3,4])
  assert.ok(!result[3].tags.includes('ready'))
})

test('upcoming and blocked tasks can be due today without being actionable', () => {
  const result = rows({...item,personalState:'WAIT_DEPENDENCY'}, {...item,plannedStartTime:'2026-12-18 01:00:00'})
  assert.ok(result.every(row => !row.actionable && row.tags.includes('due') && row.action === '查看详情'))
})
