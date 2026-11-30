import { clearSession, getToken } from '@/utils/session'

export interface StreamChatOptions {
  conversationId: string
  message: string
  signal?: AbortSignal
  onChunk: (text: string) => void
}

/**
 * 解析 SSE 事件：事件之间以空行分隔，每个 data: 行是一段文本。
 * 服务端按 token 逐段推送，同一事件内可能有多行 data，需要拼回换行。
 */
function extractEvents(buffer: string, onData: (data: string) => void): string {
  let start = 0
  let index = buffer.indexOf('\n\n', start)
  while (index !== -1) {
    const raw = buffer.slice(start, index)
    const data = raw
      .split('\n')
      .filter((line) => line.startsWith('data:'))
      .map((line) => line.slice(5).replace(/^ /, ''))
      .join('\n')
    if (data.length > 0) {
      onData(data)
    }
    start = index + 2
    index = buffer.indexOf('\n\n', start)
  }
  return buffer.slice(start)
}

export async function streamChat(options: StreamChatOptions): Promise<void> {
  const { conversationId, message, signal, onChunk } = options
  const params = new URLSearchParams({ conversationId, message })
  const token = getToken()

  const response = await fetch(`/api/ai/chat/stream?${params.toString()}`, {
    headers: token ? { Authorization: `Bearer ${token}` } : {},
    signal,
  })

  if (response.status === 401) {
    clearSession()
    window.location.assign('/login')
    throw new Error('登录已过期，请重新登录')
  }
  if (!response.ok || !response.body) {
    throw new Error(`对话请求失败（HTTP ${response.status}）`)
  }

  const reader = response.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''

  while (true) {
    const { done, value } = await reader.read()
    if (done) {
      break
    }
    buffer = (buffer + decoder.decode(value, { stream: true })).replace(/\r\n/g, '\n')
    buffer = extractEvents(buffer, onChunk)
  }

  buffer = (buffer + decoder.decode()).replace(/\r\n/g, '\n')
  // 补一个结束空行，处理服务端最后一段没有空行结尾的情况
  extractEvents(`${buffer}\n\n`, onChunk)
}
