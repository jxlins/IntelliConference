import test from 'node:test'
import assert from 'node:assert/strict'
import { visibleShifts, remaining, waitingForShift, transportFailure } from '../src/core/data/shifts.ts'

test('shift expiry is exclusive, active work precedes upcoming shifts', () => {
  const rows = [
    {id:1,state:'UPCOMING',startsAt:200,endsAt:300},
    {id:2,state:'ACTIVE',endsAt:180},
    {id:3,state:'ACTIVE',endsAt:100},
    {id:4,state:'REVOKED',endsAt:170},
    {id:5,state:'ACTIVE',endsAt:120},
  ]
  assert.deepEqual(visibleShifts(rows,100).map(r=>r.id),[5,2,1])
  assert.equal(visibleShifts(rows,300).length,0)
})

test('show only short countdowns and round up the remaining minute', () => {
  assert.equal(remaining(1,0),'1 分钟')
  assert.equal(remaining(3600001,0),'1 小时 1 分钟')
  assert.equal(remaining(86400000,0),'')
})

test('only the target shift follows a pending handoff, with lossless IDs', () => {
  const row = {state:'PENDING',target:'9223372036854775806'}
  assert.ok(waitingForShift(row,row.target))
  assert.ok(!waitingForShift(row,'9223372036854775807'))
  assert.ok(!waitingForShift({...row,state:'EXPIRED'},row.target))
  assert.ok(waitingForShift({state:'HANDLING'},row.target))
})

test('authorization and application errors do not retain drafts', () => {
  assert.ok(transportFailure({code:'ERR_NETWORK'}))
  assert.ok(transportFailure({code:'ECONNABORTED'}))
  assert.ok(!transportFailure({response:{status:403}}))
  assert.ok(!transportFailure({response:{status:200}}))
})
