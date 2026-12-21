export const positions:Record<string,string> = {
  SUPERVISOR:'现场主管', ROOM:'会场工作人员', RECEPTION:'嘉宾接待', TECH:'技术支持', VOLUNTEER:'志愿者',
}
export const states:Record<string,string> = {
  UPCOMING:'待开始', ACTIVE:'值班中', ENDED:'已结束', REVOKED:'已撤销',
}
export interface Shift {
  id:number; conferenceId:number; conference:string; zone:string; username?:string
  team:string; position:string; venue:string; start:string; end:string
  startsAt:number; endsAt:number; state:string; instructions?:string; replaces?:number
}
export function shiftTime(value:string) { return value.replace('T',' ').slice(0,16) }
