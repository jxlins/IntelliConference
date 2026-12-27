import test from 'node:test'
import assert from 'node:assert/strict'
import { applied, blockers } from '../src/core/workflow/planImpact.ts'

test('only exact server revision and settings recover an interrupted application',()=>{
  const settings={mode:'ONLINE',language:'中文',zone:'Asia/Shanghai',features:['mail','certificate'],dates:{start:'2027-01-01'}}
  const sent={revision:2,settings}
  assert.equal(applied({revision:3,settings:{...settings,features:['certificate','mail']}},sent),true)
  for (const current of [null,sent,{revision:4,settings},{revision:3,settings:{...settings,dates:{start:'2027-02-01'}}}])
    assert.equal(applied(current,sent),false)
})
test('preflight distinguishes blocking conditions and advisory changes',()=>{
  const impact={slots:[],shifts:[],reviews:[],collaboration:[],sending:[],reassign:['speaker'],expiredExceptions:2}
  assert.deepEqual(blockers(impact),[])
  for (const key of ['slots','shifts','reviews','collaboration','sending'])
    assert.match(blockers({...impact,[key]:['S-01']})[0],/S-01/)
})
