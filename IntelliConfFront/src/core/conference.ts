import http from '../utils/http'

/** Router confId is the conference short name. Domain APIs use the database ID. */
export async function resolveConferenceId(shortName: string): Promise<number> {
  if (!shortName) throw new Error('缺少会议简称')
  const { data } = await http.get('/api/intelli-conf/v1/conference/' + encodeURIComponent(shortName))
  const id = Number(data.data?.id)
  if (data.code !== '0' || !Number.isSafeInteger(id) || id < 1) {
    throw new Error(data.message || '无法识别会议')
  }
  return id
}
