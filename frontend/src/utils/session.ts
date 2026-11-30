const TOKEN_KEY = 'logiflow.token'
const USERNAME_KEY = 'logiflow.username'

export function getToken(): string {
  return localStorage.getItem(TOKEN_KEY) ?? ''
}

export function getUsername(): string {
  return localStorage.getItem(USERNAME_KEY) ?? ''
}

export function saveSession(token: string, username: string): void {
  localStorage.setItem(TOKEN_KEY, token)
  localStorage.setItem(USERNAME_KEY, username)
}

export function clearSession(): void {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USERNAME_KEY)
}
