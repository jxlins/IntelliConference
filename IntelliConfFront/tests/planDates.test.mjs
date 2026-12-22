import test from 'node:test'
import assert from 'node:assert/strict'
import { suggestDates, dateIssue } from '../src/core/workflow/planDates.ts'

const base = { launch:'2027-03-01 09:00:00', start:'2027-06-01 09:00:00', end:'2027-06-01 17:00:00' }
const simple = ['registration','close']
const full = [...simple,'submission','notice','author','early','final','rights','delivery']

test('free event needs no paper, payment or publishing deadlines', () => {
  const extras = suggestDates(base,simple)
  assert.deepEqual(extras,{registration:'2027-05-31 09:00:00',close:'2027-06-15 17:00:00'})
  assert.equal(dateIssue({...base,...extras}),undefined)
})

test('preserve custom dates and order optional milestones', () => {
  const custom = {...base,notice:'2027-05-11 12:00:00',registration:'2027-05-28 14:00:00'}
  const extras = suggestDates(custom,full)
  assert.equal(extras.notice,undefined)
  assert.equal(extras.registration,undefined)
  assert.equal(dateIssue({...custom,...extras}),undefined)
})

test('reject reversed dates and locate invalid dependencies', () => {
  const valid = {...base,...suggestDates(base,full)}
  assert.deepEqual(suggestDates({...base,end:base.launch},full),{})
  for (const [field,value] of Object.entries({
    launch:base.start,end:base.launch,close:base.end,registration:base.end,submission:valid.close,
    early:base.launch,author:base.launch,final:base.end,rights:base.end,delivery:base.start,
  })) {
    assert.equal(dateIssue({...valid,[field]:value})?.[0],field==='submission'?'notice':field)
  }
})
