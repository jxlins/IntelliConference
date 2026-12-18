import http from '../utils/http'

/** Router confId is the conference short name. Domain APIs use the database ID. */
export interface DataAccess {
  owner: boolean
  operations: string[]
  paperRead: boolean
  paperWrite: boolean
  programRead: boolean
  programWrite: boolean
}

export async function resolveConferenceId(shortName: string): Promise<number> {
  return (await resolveConference(shortName)).id
}

export async function resolveConference(shortName: string) {
  if (!shortName) throw new Error('缺少会议简称')
  const { data } = await http.get('/api/intelli-conf/v1/conference/' + encodeURIComponent(shortName))
  const id = Number(data.data?.id)
  if (data.code !== '0' || !Number.isSafeInteger(id) || id < 1) {
    throw new Error(data.message || '无法识别会议')
  }
  return { id, staffManager: data.data.staffManager === true, access: data.data.dataAccess as DataAccess | undefined, archived: data.data.currentState === 'ARCHIVED' }
}
