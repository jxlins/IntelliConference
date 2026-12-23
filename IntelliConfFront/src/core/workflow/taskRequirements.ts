interface RequirementInput {
  task: { taskCode: string; completionType?: string; requiresSubmission?: boolean }
  files: { attachmentId: number; processType?: string; processStatus?: string; successCount?: number }[]
  check?: { canComplete: boolean; evidenceRequired?: boolean; evidenceId?: number; message?: string } | null
  description: string
  subtasks?: number
  future: boolean
  blocked: boolean
}

export function taskRequirements({task, files, check, description, subtasks, future, blocked}: RequirementInput) {
  const missing: { label: string; target?: string }[] = []
  if (future) missing.push({ label: '尚未到计划开始时间' })
  if (blocked) missing.push({ label: '请等待前置任务完成或等待期结束' })
  if (subtasks == null) missing.push({ label: '请核对子任务状态', target:'collaboration' })
  else if (subtasks > 0) missing.push({ label: `还有 ${subtasks} 项协作任务未结束`, target:'collaboration' })
  if (task.completionType === 'FILE_UPLOAD') {
    if (task.taskCode === 'IMPORT_POTENTIAL_AUTHOR_LIST') {
      if (!files.some(file => file.processType === 'POTENTIAL_AUTHOR_IMPORT'
        && ['SUCCESS','PARTIAL_SUCCESS'].includes(file.processStatus || '') && Number(file.successCount) > 0))
        missing.push({ label:'上传名单并成功导入至少一条记录', target:'materials' })
    } else if (!files.length) missing.push({ label:'上传任务材料', target:'materials' })
  }
  if (task.completionType === 'SYSTEM_CHECK') {
    if (check?.evidenceRequired && !files.some(file => file.attachmentId === check.evidenceId))
      missing.push({ label:'请核对当前版本的材料', target:'materials' })
    if (!check?.canComplete) missing.push({ label:'查看系统检查结果', target:'checks' })
  }
  if ((task.requiresSubmission || check?.evidenceRequired) && !description.trim())
    missing.push({ label:check?.evidenceRequired ? '填写人工核对结论' : '填写提交说明', target:'submission' })
  return missing
}

export function isMaterialLink(value?: string) {
  try {
    const url = new URL(value || '')
    return url.protocol === 'https:' && !url.username && !url.password
  } catch { return false }
}
