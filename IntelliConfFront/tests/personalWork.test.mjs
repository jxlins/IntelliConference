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
  assert.deepEqual(rows({...item, plannedEndTime:'2026-12-18 00:30:00'})[0].tags, ['all','today'])
  assert.ok(rows({...item, plannedStartTime:'2026-12-18 01:00:00'})[0].upcoming)
  assert.ok(rows({...item, plannedEndTime:undefined})[0].tags.includes('today'))
  const later = {...item, plannedEndTime:'2026-12-18 16:00:00'}
  assert.ok(rows(later)[0].dueToday)
  assert.ok(!personalRows([later], now, 'America/New_York')[0].dueToday)
})
test('review, return and waiting are distinct and overdue rows occur once', () => {
  const result = rows(...['WAIT_DEPENDENCY','WAIT_REVIEW','REVIEW'].map(personalState => ({...item, personalState})),
    {...item, taskStatus:'REJECTED', plannedEndTime:'2026-12-18 00:29:59'})
  assert.equal(result.length, 4)
  assert.deepEqual(result.map(r => r.tags), [['all','overdue','returned'],['all','review'],['all','waiting'],['all','waiting']])
})
