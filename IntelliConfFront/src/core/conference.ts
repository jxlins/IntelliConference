import http from '../utils/http'
import type { InjectionKey } from 'vue'

export const refreshConferenceAccess: InjectionKey<() => void> = Symbol('refreshConferenceAccess')

/** Router confId is the conference short name. Domain APIs use the database ID. */
export interface DataAccess {
  owner: boolean
  operations: string[]
  paperRead: boolean
  paperWrite: boolean
  programRead: boolean
  programWrite: boolean
}

export async function resolveConferenceId(shortName: string): Promise<string> {
  return (await resolveConference(shortName)).id
}

export async function resolveConference(shortName: string) {
  if (!shortName) throw new Error('缺少会议简称')
  const { data } = await http.get('/api/intelli-conf/v1/conference/' + encodeURIComponent(shortName))
  const raw = data.data?.id
  const id = typeof raw === 'string' || Number.isSafeInteger(raw) ? String(raw) : ''
  if (data.code !== '0' || !/^[1-9][0-9]{0,18}$/.test(id) || (id.length === 19 && id > '9223372036854775807')) {
    throw new Error(data.message || '无法识别会议')
  }
  return {
    id,
    title: String(data.data.title || shortName),
    staffManager: data.data.staffManager === true,
    shiftManager: data.data.shiftManager === true,
    access: data.data.dataAccess as DataAccess | undefined,
    archived: data.data.currentState === 'ARCHIVED',
  }
}
