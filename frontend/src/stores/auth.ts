import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { clearSession, getToken, getUsername, saveSession } from '@/utils/session'

export const useAuthStore = defineStore('auth', () => {
  const token = ref(getToken())
  const username = ref(getUsername())

  const isLoggedIn = computed(() => token.value.length > 0)

  function setSession(nextToken: string, nextUsername: string): void {
    token.value = nextToken
    username.value = nextUsername
    saveSession(nextToken, nextUsername)
  }

  function logout(): void {
    token.value = ''
    username.value = ''
    clearSession()
  }

  return { token, username, isLoggedIn, setSession, logout }
})
