import test from 'node:test'
import assert from 'node:assert/strict'
import { featuredMeeting, meetingStatus, portalDay } from '../src/core/portal.ts'

const today = portalDay(Date.parse('2027-06-11T16:00:00Z'))
const live = { startTime: '2027-06-11', endTime: '2027-06-12' }
const soon = { startTime: '2027-06-13' }
const archived = { ...live, currentState: 'ARCHIVED' }

test('date change follows GMT+8 including first and last meeting days', () => {
  assert.equal(portalDay(Date.parse('2027-06-11T15:59:59Z')), today - 1)
  assert.equal(meetingStatus(live, today - 1), '今日开幕')
  assert.equal(meetingStatus(live, today), '会期中')
  assert.equal(meetingStatus(live, today + 1), '会期已结束')
  assert.equal(meetingStatus(soon, today), '距开幕 1 天')
  assert.equal(meetingStatus(archived, today), '已归档')
})

test('prioritize active then nearest upcoming, without changing the page', () => {
  const list = [archived, {startTime:'2027-12-01'}, soon, live]
  assert.equal(featuredMeeting(list, today), live)
  assert.equal(featuredMeeting(list, today + 1), soon)
  assert.equal(list[0], archived)
  assert.equal(featuredMeeting([], today), undefined)
})

test('no invented countdown for unavailable, invalid or archived dates', () => {
  const bad = [{}, {startTime:'2027-02-30'}, {...soon, endTime:'2027-06-11'}]
  for (const item of bad) assert.equal(meetingStatus(item, today), '日期待确认')
  assert.equal(featuredMeeting([...bad, archived, {startTime:'2027-06-10'}], today), undefined)
})
