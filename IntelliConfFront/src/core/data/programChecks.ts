export interface PlannedPaper {
  number:string; title:string; authors:string[]; email:string|null; revision:number; evidence:string|null
  slot:string|null; matches:boolean; registered:boolean; exception:boolean
}
export interface Checks {
  submissions:boolean; signed:boolean; staffRequired:boolean; venueRequired:boolean; slots:number
  papers:PlannedPaper[]; rooms:string[]; unconfirmed:string[]; unstaffed:string[]; conflicts:string[]
}

export function issues(p:PlannedPaper) {
  const missing:('speaker'|'schedule'|'mismatch'|'registration')[]=[]
  if (!p.email) missing.push('speaker')
  if (!p.slot) missing.push('schedule')
  else if (p.email && !p.matches) missing.push('mismatch')
  if (p.email && !p.registered && !p.exception) missing.push('registration')
  return missing
}
