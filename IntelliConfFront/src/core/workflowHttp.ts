import type { AxiosRequestConfig, AxiosResponse } from 'axios'
import http from '../utils/http'

function checked(response: AxiosResponse) {
  const body = response.data
  if ((body?.code != null && String(body.code) !== '0') || body?.success === false) {
    throw Object.assign(new Error(body.message || '操作未成功，请刷新后重试'), { response })
  }
  return response
}

export default {
  get: (url: string, config?: AxiosRequestConfig) => http.get(url, config).then(checked),
  post: (url: string, data?: unknown, config?: AxiosRequestConfig) => http.post(url, data, config).then(checked),
  put: (url: string, data?: unknown, config?: AxiosRequestConfig) => http.put(url, data, config).then(checked),
  delete: (url: string, config?: AxiosRequestConfig) => http.delete(url, config).then(checked),
}
