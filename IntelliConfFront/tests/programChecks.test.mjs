import test from 'node:test'
import assert from 'node:assert/strict'
import { issues } from '../src/core/data/programChecks.ts'

test('reporter confirmation and scheduling are independent',()=>{
  assert.deepEqual(issues({email:null,slot:null}),['speaker','schedule'])
  assert.deepEqual(issues({email:'a@example.invalid',registered:true,slot:null}),['schedule'])
})
test('registration exception does not conceal a changed presenter',()=>{
  const row={email:'a@example.invalid',registered:false,slot:'S1',matches:false}
  assert.deepEqual(issues(row),['mismatch','registration'])
  assert.deepEqual(issues({...row,exception:true}),['mismatch'])
  assert.deepEqual(issues({...row,matches:true,registered:true}),[])
})
