import test from 'node:test'
import assert from 'node:assert/strict'
import { taskRequirements, isMaterialLink } from '../src/core/workflow/taskRequirements.ts'

const base = {task:{taskCode:'CHECK'},files:[],description:'',subtasks:0,future:false,blocked:false}
test('block unknown or pending collaboration, future work and dependencies', () => {
  assert.deepEqual(taskRequirements(base),[])
  for (const patch of [{subtasks:undefined},{subtasks:1},{future:true},{blocked:true}])
    assert.equal(taskRequirements({...base,...patch}).length,1)
})
test('report all missing submission inputs, including failed imports', () => {
  const request = {...base, task:{taskCode:'IMPORT_POTENTIAL_AUTHOR_LIST',requiresSubmission:true,completionType:'FILE_UPLOAD'}}
  const file = {processType:'POTENTIAL_AUTHOR_IMPORT',processStatus:'PARTIAL_SUCCESS',successCount:1}
  assert.deepEqual(taskRequirements({...request,files:[{...file,successCount:0}]}).map(x=>x.target),['materials','submission'])
  assert.deepEqual(taskRequirements({...request,files:[file],description:'已导入'}),[])
})
test('only the current evidence can satisfy the check', () => {
  const req = {...base,task:{taskCode:'FINAL',completionType:'SYSTEM_CHECK'},
    check:{canComplete:true,evidenceRequired:true,evidenceId:'123'},description:'已核对'}
  assert.equal(taskRequirements({...req,files:[{attachmentId:'122'}]})[0].target,'materials')
  assert.deepEqual(taskRequirements({...req,files:[{attachmentId:'123'}]}),[])
  assert.equal(taskRequirements({...req,check:null})[0].target,'checks')
})
test('only HTTPS links without embedded credentials open directly', () => {
  assert.ok(isMaterialLink('https://example.invalid/result'))
  for (const link of ['javascript:void(0)','http://example.invalid','https://demo@example.invalid',''])
    assert.ok(!isMaterialLink(link))
})
