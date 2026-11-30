import { http } from '@/api/http'

export interface LoginPayload {
  username: string
  password: string
}

export interface LoginResult {
  token: string
  tokenHead: string
}

export function login(payload: LoginPayload): Promise<LoginResult> {
  return http.post<LoginResult>('/api/auth/login', payload)
}
