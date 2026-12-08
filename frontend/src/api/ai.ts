import { clearSession, getToken } from '@/utils/session'

export interface StreamChatOptions {
  conversationId: string
  message: string
  /** 是否开启 DeepSeek 深度思考 */
  thinking: boolean
  signal?: AbortSignal
  /** 思考过程增量（后端已做差分） */
  onReasoning: (text: string) => void
  /** 正文增量 */
  onContent: (text: string) => void
  /** 服务端推送的错误事件 */
  onError?: (text: string) => void
}

/** 一个完整的 SSE 事件：event 缺省按 message 处理 */
interface SseEvent {
  event: string
  data: string
}

/**
 * 解析一个 SSE 事件块。
 * 块内可能有多行 data，需要拼回换行；event 行区分思考、正文和错误。
 */
function parseEventBlock(raw: string): SseEvent | null {
  let event = 'message'
  const dataLines: string[] = []
  for (const line of raw.split('\n')) {
    if (line.startsWith(':')) {
      continue // 注释行 / 心跳，忽略
    }
    if (line.startsWith('event:')) {
      event = line.slice(6).trim()
    } else if (line.startsWith('data:')) {
      dataLines.push(line.slice(5).replace(/^ /, ''))
    }
  }
  if (dataLines.length === 0) {
    return null
  }
  return { event, data: dataLines.join('\n') }
}

/**
 * 从缓冲区中切出完整事件，回调给调用方，返回剩余未完成的半截数据。
 * 事件之间以空行分隔，因此按 \n\n 切分。
 */
function extractEvents(buffer: string, onEvent: (event: SseEvent) => void): string {
  let start = 0
  let index = buffer.indexOf('\n\n', start)
  while (index !== -1) {
    const parsed = parseEventBlock(buffer.slice(start, index))
    if (parsed) {
      onEvent(parsed)
    }
    start = index + 2
    index = buffer.indexOf('\n\n', start)
  }
  return buffer.slice(start)
}

export async function streamChat(options: StreamChatOptions): Promise<void> {
  const { conversationId, message, thinking, signal, onReasoning, onContent, onError } = options
  const params = new URLSearchParams({
    conversationId,
    message,
    thinking: String(thinking),
  })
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

  /** 按事件名分发给调用方 */
  const dispatch = (event: SseEvent): void => {
    if (event.event === 'reasoning') {
      onReasoning(event.data)
    } else if (event.event === 'error') {
      onError?.(event.data)
    } else {
      onContent(event.data)
    }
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
    buffer = extractEvents(buffer, dispatch)
  }

  buffer = (buffer + decoder.decode()).replace(/\r\n/g, '\n')
  // 补一个结束空行，处理服务端最后一段没有空行结尾的情况
  extractEvents(`${buffer}\n\n`, dispatch)
}
