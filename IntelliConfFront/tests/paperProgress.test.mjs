import test from 'node:test'
import assert from 'node:assert/strict'
import { gaps } from '../src/core/data/paperProgress.ts'

const row = {paper:{decision:'ACCEPTED',authors:['demo@example.invalid']},covered:false,slots:[],marks:{}}
test('only accepted papers contribute gaps and publication follows the plan', () => {
  for (const decision of ['REJECTED','PENDING','WITHDRAWN']) {
    assert.deepEqual(gaps({...row,paper:{decision}},'ENABLED'),[])
  }
  assert.deepEqual(gaps(row,'ENABLED'),['REGISTRATION','PROGRAM','FINAL','RIGHTS','DELIVERY'])
  for (const mode of ['UNKNOWN','DISABLED']) assert.deepEqual(gaps(row,mode),['REGISTRATION','PROGRAM'])
})
test('actual reports, missing authors and retracted evidence remain distinct', () => {
  const complete = {...row,covered:true,slots:[{outcome:'PRESENTED'}],
    marks:{FINAL:{confirmed:true},RIGHTS:{confirmed:true},DELIVERY:{confirmed:true}}}
  assert.deepEqual(gaps(complete,'ENABLED'),[])
  for (const outcome of ['SUBSTITUTE','ABSENT','PLANNED']) {
    assert.deepEqual(gaps({...complete,slots:[{outcome}]},'ENABLED'),['REPORT'])
  }
  assert.deepEqual(gaps({...complete,paper:{decision:'ACCEPTED',authors:[]},
    marks:{...complete.marks,FINAL:{confirmed:false}}},'ENABLED'),['AUTHOR','FINAL'])
})
