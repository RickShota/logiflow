import { clearSession, getToken } from '@/utils/session'

/** 后端统一响应体，对应 common/api/Result<T> */
export interface ApiResult<T> {
  code: number
  msg: string
  data: T
}

export class ApiError extends Error {
  readonly code: number

  constructor(message: string, code: number) {
    super(message)
    this.name = 'ApiError'
    this.code = code
  }
}

function redirectToLogin(): void {
  clearSession()
  if (window.location.pathname.startsWith('/login')) {
    return
  }
  const redirect = encodeURIComponent(window.location.pathname + window.location.search)
  window.location.assign(`/login?redirect=${redirect}`)
}

async function request<T>(path: string, options: RequestInit = {}): Promise<T> {
  const headers = new Headers(options.headers)
  if (options.body !== undefined && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json')
  }
  const token = getToken()
  if (token) {
    headers.set('Authorization', `Bearer ${token}`)
  }

  let response: Response
  try {
    response = await fetch(path, { ...options, headers })
  } catch {
    throw new ApiError('无法连接服务器，请确认后端已启动', 0)
  }

  if (response.status === 401) {
    redirectToLogin()
    throw new ApiError('登录已过期，请重新登录', 401)
  }

  const text = await response.text()
  let payload: ApiResult<T> | null = null
  if (text) {
    try {
      payload = JSON.parse(text) as ApiResult<T>
    } catch {
      payload = null
    }
  }

  if (!response.ok) {
    throw new ApiError(payload?.msg || `请求失败（HTTP ${response.status}）`, payload?.code ?? response.status)
  }
  if (!payload) {
    throw new ApiError('服务端返回内容为空', response.status)
  }
  if (payload.code !== 200) {
    throw new ApiError(payload.msg || '操作失败', payload.code)
  }
  return payload.data
}

export const http = {
  get<T>(path: string): Promise<T> {
    return request<T>(path)
  },
  post<T>(path: string, body?: unknown): Promise<T> {
    return request<T>(path, {
      method: 'POST',
      body: body === undefined ? undefined : JSON.stringify(body),
    })
  },
  put<T>(path: string, body?: unknown): Promise<T> {
    return request<T>(path, {
      method: 'PUT',
      body: body === undefined ? undefined : JSON.stringify(body),
    })
  },
  remove<T>(path: string): Promise<T> {
    return request<T>(path, { method: 'DELETE' })
  },
}
