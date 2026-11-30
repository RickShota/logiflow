<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref } from 'vue'
import { NButton, NInput, NTag, useMessage } from 'naive-ui'
import DOMPurify from 'dompurify'
import { marked } from 'marked'
import { streamChat } from '@/api/ai'

interface ChatMessage {
  id: number
  role: 'user' | 'assistant'
  content: string
  streaming?: boolean
}

const message = useMessage()

const suggestions = [
  '盘点差异超过多少需要上报？',
  '库存不足的订单会变成什么状态？',
  '申领单提交后多久能完成扣库存？',
]

const messages = ref<ChatMessage[]>([])
const input = ref('')
const sending = ref(false)
const messagesEl = ref<HTMLElement | null>(null)
const conversationId = ref(loadConversationId())

let seed = 0
let controller: AbortController | null = null
let scrollFrame = 0

function loadConversationId(): string {
  const existing = sessionStorage.getItem('logiflow.ai.conversation')
  if (existing) {
    return existing
  }
  return createConversationId()
}

function createConversationId(): string {
  const id = `web-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
  sessionStorage.setItem('logiflow.ai.conversation', id)
  return id
}

function scheduleScroll(): void {
  if (scrollFrame !== 0) {
    return
  }
  scrollFrame = requestAnimationFrame(() => {
    scrollFrame = 0
    const el = messagesEl.value
    if (el) {
      el.scrollTop = el.scrollHeight
    }
  })
}

function updateAssistant(index: number, delta: string): void {
  const target = messages.value[index]
  if (target && target.role === 'assistant') {
    target.content += delta
  }
}

async function send(preset?: string): Promise<void> {
  if (sending.value) {
    return
  }
  const text = (preset ?? input.value).trim()
  if (!text) {
    return
  }

  input.value = ''
  messages.value.push({ id: ++seed, role: 'user', content: text })
  messages.value.push({ id: ++seed, role: 'assistant', content: '', streaming: true })
  const assistantIndex = messages.value.length - 1
  sending.value = true
  controller = new AbortController()

  await nextTick()
  scheduleScroll()

  try {
    await streamChat({
      conversationId: conversationId.value,
      message: text,
      signal: controller.signal,
      onChunk: (chunk) => {
        updateAssistant(assistantIndex, chunk)
        scheduleScroll()
      },
    })
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      const target = messages.value[assistantIndex]
      if (target) {
        target.content += target.content ? '\n\n[已停止生成]' : '[已停止生成]'
      }
    } else {
      const text = error instanceof Error ? error.message : '对话失败'
      updateAssistant(assistantIndex, `[出错] ${text}`)
      message.error(text)
    }
  } finally {
    const target = messages.value[assistantIndex]
    if (target) {
      target.streaming = false
    }
    sending.value = false
    controller = null
    scheduleScroll()
  }
}

function stop(): void {
  controller?.abort()
}

function newConversation(): void {
  if (sending.value) {
    return
  }
  messages.value = []
  conversationId.value = createConversationId()
  input.value = ''
}

function handleKeydown(event: KeyboardEvent): void {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault()
    void send()
  }
}

/**
 * 模型输出按 Markdown 渲染。marked 生成的 HTML 先经过 DOMPurify 消毒，
 * 再交给 v-html，避免模型输出中被注入脚本。
 */
function renderMessage(text: string): string {
  return DOMPurify.sanitize(marked.parse(text, { async: false, gfm: true, breaks: true }))
}

onBeforeUnmount(() => {
  controller?.abort()
  if (scrollFrame !== 0) {
    cancelAnimationFrame(scrollFrame)
  }
})
</script>

<template>
  <div class="chat-page">
    <section class="chat-panel">
      <header class="chat-header">
        <div>
          <h2>LogiFlow 智能助手</h2>
          <p>实时库存工具调用 · 制度知识库检索</p>
        </div>
        <div class="header-actions">
          <n-tag size="small" :bordered="false" type="info">DeepSeek</n-tag>
          <n-tag size="small" :bordered="false" type="success">bge-m3</n-tag>
          <n-button size="small" quaternary :disabled="sending" @click="newConversation">新会话</n-button>
        </div>
      </header>

      <div ref="messagesEl" class="messages">
        <div v-if="messages.length === 0" class="empty">
          <div class="empty-mark">LF</div>
          <h3>有什么可以帮你？</h3>
          <p>可以查询实时库存、追踪申领单状态，也可以回答仓储制度相关问题。</p>
          <div class="suggestions">
            <n-button
              v-for="item in suggestions"
              :key="item"
              size="small"
              secondary
              @click="send(item)"
            >
              {{ item }}
            </n-button>
          </div>
        </div>

        <div v-for="item in messages" :key="item.id" class="row" :class="item.role">
          <div class="bubble">
            <span v-if="item.role === 'assistant' && item.streaming && !item.content" class="typing">
              正在思考…
            </span>
            <span v-else v-html="renderMessage(item.content)"></span>
          </div>
        </div>
      </div>

      <footer class="composer">
        <n-input
          v-model:value="input"
          type="textarea"
          placeholder="输入问题，Enter 发送，Shift + Enter 换行"
          :autosize="{ minRows: 2, maxRows: 5 }"
          :disabled="sending"
          @keydown="handleKeydown"
        />
        <div class="composer-actions">
          <n-button v-if="sending" @click="stop">停止生成</n-button>
          <n-button type="primary" :loading="sending" :disabled="!input.trim()" @click="send()">
            发送
          </n-button>
        </div>
      </footer>
    </section>
  </div>
</template>

<style scoped>
.chat-page {
  height: calc(100vh - 128px);
  min-height: 520px;
}

.chat-panel {
  display: flex;
  flex-direction: column;
  height: 100%;
  background: #fff;
  border-radius: 12px;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
  overflow: hidden;
}

.chat-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 18px 22px;
  border-bottom: 1px solid #eef2f7;
}

.chat-header h2 {
  margin: 0;
  font-size: 16px;
  color: #0f172a;
}

.chat-header p {
  margin: 4px 0 0;
  font-size: 12px;
  color: #94a3b8;
}

.header-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.messages {
  flex: 1;
  overflow-y: auto;
  padding: 24px 22px;
  background: #fbfcfe;
}

.empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  height: 100%;
  text-align: center;
  padding: 24px;
}

.empty-mark {
  display: grid;
  place-items: center;
  width: 44px;
  height: 44px;
  border-radius: 14px;
  background: linear-gradient(135deg, #2563eb, #0ea5e9);
  color: #fff;
  font-size: 14px;
  font-weight: 700;
  margin-bottom: 16px;
}

.empty h3 {
  margin: 0 0 8px;
  font-size: 18px;
  color: #0f172a;
}

.empty p {
  margin: 0 0 20px;
  max-width: 460px;
  font-size: 13px;
  color: #64748b;
}

.suggestions {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 8px;
}

.row {
  display: flex;
  margin-bottom: 16px;
}

.row.user {
  justify-content: flex-end;
}

.bubble {
  max-width: 78%;
  padding: 10px 14px;
  border-radius: 12px;
  background: #f1f5f9;
  color: #0f172a;
  font-size: 14px;
  line-height: 1.7;
  overflow-x: auto;
  word-break: break-word;
}

.row.user .bubble {
  background: #2563eb;
  color: #fff;
  border-bottom-right-radius: 4px;
}

.row.assistant .bubble {
  border-bottom-left-radius: 4px;
}

.bubble :deep(p) {
  margin: 0 0 8px;
}

.bubble :deep(p:last-child) {
  margin-bottom: 0;
}

.bubble :deep(ul),
.bubble :deep(ol) {
  margin: 6px 0;
  padding-left: 20px;
}

.bubble :deep(strong) {
  font-weight: 600;
}

.bubble :deep(code) {
  padding: 1px 5px;
  border-radius: 4px;
  background: rgba(15, 23, 42, 0.06);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 13px;
}

.bubble :deep(pre) {
  margin: 8px 0;
  padding: 10px 12px;
  border-radius: 8px;
  background: #0f172a;
  color: #e2e8f0;
  overflow-x: auto;
}

.bubble :deep(pre code) {
  padding: 0;
  background: transparent;
  color: inherit;
}

.bubble :deep(table) {
  margin: 8px 0;
  border-collapse: collapse;
  font-size: 13px;
}

.bubble :deep(th),
.bubble :deep(td) {
  padding: 4px 10px;
  border: 1px solid #e2e8f0;
  text-align: left;
}

.bubble :deep(th) {
  background: #f8fafc;
  font-weight: 600;
}

.row.user .bubble :deep(code) {
  background: rgba(255, 255, 255, 0.18);
}

.row.user .bubble :deep(th),
.row.user .bubble :deep(td) {
  border-color: rgba(255, 255, 255, 0.35);
}

.row.user .bubble :deep(th) {
  background: rgba(255, 255, 255, 0.12);
}

.typing {
  color: #94a3b8;
}

.composer {
  display: flex;
  align-items: flex-end;
  gap: 12px;
  padding: 16px 22px 18px;
  border-top: 1px solid #eef2f7;
  background: #fff;
}

.composer :deep(.n-input) {
  flex: 1;
}

.composer-actions {
  display: flex;
  gap: 8px;
}
</style>
