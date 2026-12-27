export interface Paper { number:string; title:string; decision:string; authors:string[] }
export const items = { FINAL:'终稿', RIGHTS:'版权授权', DELIVERY:'出版交付' } as const
export type Kind = keyof typeof items
export const exceptionKinds = { REGISTRATION:'作者注册', FINAL:'终稿', RIGHTS:'版权授权', DELIVERY:'不纳入出版交付' } as const
export type ExceptionKind = keyof typeof exceptionKinds
export interface ExceptionEntry {
  id:string|number; kind:ExceptionKind; version:number; decision:'PENDING'|'APPROVED'|'REJECTED'
  applicant?:string; basis?:string; reviewer?:string; reviewNote?:string; closeNote?:string; mayReview:boolean
}
export interface ProgressRow {
  exceptions?:ExceptionEntry[]
  paper:Paper
  covered:boolean
  registrations:{email:string; state:string; checkedIn:boolean}[]
  slots:{number:string; room:string; speaker:string; presenter:string; outcome:string
    speakerCheckedIn?:boolean|null; presenterCheckedIn?:boolean|null}[]
  marks:Partial<Record<Kind,{confirmed:boolean; revision:number; evidence?:string|null}>>
}
export interface Progress {
  batches:{version:number; source:string; actor:string; time:string; total:number; accepted:number; pending:number
    changes:{number:string; previous?:string; decision:string}[]; receipt?:string; signedBy?:string; signedAt?:string}[]
  canSign:boolean; canWithdraw:boolean; exceptionsEnabled?:boolean
  owner:boolean; editable:boolean; publication:'ENABLED'|'DISABLED'|'UNKNOWN'; rows:ProgressRow[]
}
export const gapNames = {
  AUTHOR:'缺作者', REGISTRATION:'缺注册', PROGRAM:'未排期', REPORT:'待核对报告',
  FINAL:'缺终稿', RIGHTS:'缺授权', DELIVERY:'待交付',
}
export type Gap = keyof typeof gapNames
export const kinds = Object.keys(items) as Kind[]

export function gaps(row:ProgressRow, publication:Progress['publication']):Gap[] {
  if (row.paper.decision !== 'ACCEPTED') return []
  const missing:Gap[] = []
  if (!row.paper.authors.length) missing.push('AUTHOR')
  if (!row.covered) missing.push('REGISTRATION')
  if (!row.slots.length) missing.push('PROGRAM')
  else if (row.slots.some(s => s.outcome !== 'PRESENTED')) missing.push('REPORT')
  if (publication === 'ENABLED') {
    for (const kind of kinds) if (!row.marks[kind]?.confirmed) missing.push(kind)
  }
  return missing.filter(kind => !row.exceptions?.some(entry =>
    entry.kind===kind && entry.decision==='APPROVED' && !entry.closeNote))
}
