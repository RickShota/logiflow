<script setup lang="ts">
/**
 * AI 对话页。
 *
 * 数据流：用户输入 → 请求 /api/ai/chat/stream → 逐段读取 SSE → 追加到助手气泡。
 * 这里不用原生 EventSource，因为它无法携带 Authorization 头，
 * 所以改用 fetch + ReadableStream 手动解析 SSE（解析细节在 api/ai.ts）。
 */
import { nextTick, onBeforeUnmount, ref } from 'vue'
import { NButton, NInput, NTag, useMessage } from 'naive-ui'
import DOMPurify from 'dompurify'
import { marked } from 'marked'
import { streamChat } from '@/api/ai'

interface ChatMessage {
  /** 前端自增 id，仅用于 v-for 的稳定 key */
  id: number
  role: 'user' | 'assistant'
  content: string
  /** true 表示该条回答仍在流式接收中，用于显示“正在思考”占位 */
  streaming?: boolean
}

const message = useMessage()

/** 空状态引导问题：分别对应知识库检索、订单状态和工具调用能力 */
const suggestions = [
  '盘点差异超过多少需要上报？',
  '库存不足的订单会变成什么状态？',
  '申领单提交后多久能完成扣库存？',
]

const messages = ref<ChatMessage[]>([])
const input = ref('')
/** 请求进行中：用于按钮 loading、禁止并发发送和输入 */
const sending = ref(false)
/** 消息滚动容器，流式输出时需要自动贴底 */
const messagesEl = ref<HTMLElement | null>(null)
/** 会话 ID 存在 sessionStorage，刷新页面后仍能接上后端的多轮记忆 */
const conversationId = ref(loadConversationId())

let seed = 0
/** 当前请求的中止控制器，点“停止生成”或组件卸载时使用 */
let controller: AbortController | null = null
/** requestAnimationFrame 句柄，用于给高频滚动做节流 */
let scrollFrame = 0

/** 从 sessionStorage 恢复会话 ID，没有则新建一个 */
function loadConversationId(): string {
  const existing = sessionStorage.getItem('logiflow.ai.conversation')
  if (existing) {
    return existing
  }
  return createConversationId()
}

/** 生成新的会话 ID 并写入 sessionStorage，“新会话”按钮也复用它 */
function createConversationId(): string {
  const id = `web-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
  sessionStorage.setItem('logiflow.ai.conversation', id)
  return id
}

/**
 * 流式输出时自动滚到底部。
 * chunk 可能一秒到达几十次，用 requestAnimationFrame 节流，保证每帧最多滚动一次。
 */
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

/**
 * 追加流式文本。
 *
 * 注意必须通过 messages.value[index] 拿到响应式代理再修改；
 * 如果直接持有 push 时的原始对象去改，不会触发 Vue 更新。
 */
function updateAssistant(index: number, delta: string): void {
  const target = messages.value[index]
  if (target && target.role === 'assistant') {
    target.content += delta
  }
}

/**
 * 发送一条消息并消费流式回答。
 * 先把用户消息和空的助手消息入列，再边读流边填充助手内容，
 * 这样界面能立刻显示“正在思考”和逐字输出。
 */
async function send(preset?: string): Promise<void> {
  if (sending.value) {
    return
  }
  const text = (preset ?? input.value).trim()
  if (!text) {
    return
  }

  input.value = ''
  // 用户消息和空的助手消息同时入列，assistantIndex 指向后者
  messages.value.push({ id: ++seed, role: 'user', content: text })
  messages.value.push({ id: ++seed, role: 'assistant', content: '', streaming: true })
  const assistantIndex = messages.value.length - 1
  sending.value = true
  // 每次请求创建独立的控制器，供“停止生成”和组件卸载使用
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
      // 用户主动停止：保留已经生成的部分，并在末尾标注中断
      const target = messages.value[assistantIndex]
      if (target) {
        target.content += target.content ? '\n\n[已停止生成]' : '[已停止生成]'
      }
    } else {
      // 网络或服务端异常：把错误写进气泡并提示，避免静默失败
      const text = error instanceof Error ? error.message : '对话失败'
      updateAssistant(assistantIndex, `[出错] ${text}`)
      message.error(text)
    }
  } finally {
    // 无论成功、失败还是中止都要复位状态，否则发送按钮会一直 loading
    const target = messages.value[assistantIndex]
    if (target) {
      target.streaming = false
    }
    sending.value = false
    controller = null
    scheduleScroll()
  }
}

/** 中止当前流式请求，fetch 会抛出 AbortError，由 send() 统一处理 */
function stop(): void {
  controller?.abort()
}

/** 清空当前页面消息并换一个新的后端会话 ID（旧会话的记忆仍留在后端内存） */
function newConversation(): void {
  if (sending.value) {
    return
  }
  messages.value = []
  conversationId.value = createConversationId()
  input.value = ''
}

/**
 * Enter 直接发送，Shift + Enter 换行。
 * isComposing 用来避开中文输入法候选词确认时触发的 Enter。
 */
function handleKeydown(event: KeyboardEvent): void {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault()
    void send()
  }
}

/**
 * 把模型返回的 Markdown 渲染成 HTML。
 *
 * 安全策略：marked 只负责转换，产物必须经过 DOMPurify 消毒后再交给 v-html；
 * 模型输出不可信，直接 v-html 会引入 XSS。
 * gfm 开启表格等扩展语法，breaks 把单个换行也当作换行，更符合对话阅读习惯。
 */
function renderMessage(text: string): string {
  return DOMPurify.sanitize(marked.parse(text, { async: false, gfm: true, breaks: true }))
}

// 离开页面时中断仍在进行的流式请求，并取消未执行的滚动帧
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
      <!-- 顶部信息栏：模型 / 知识库标识与新会话入口 -->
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
        <!-- 空状态：尚未产生消息时展示能力说明与引导问题 -->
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

        <!-- 消息列表：assistant 流式阶段且暂无内容时显示思考占位 -->
        <div v-for="item in messages" :key="item.id" class="row" :class="item.role">
          <div class="bubble">
            <span v-if="item.role === 'assistant' && item.streaming && !item.content" class="typing">
              正在思考…
            </span>
            <span v-else v-html="renderMessage(item.content)"></span>
          </div>
        </div>
      </div>

      <!-- 输入区：流式期间禁用输入，提供停止与发送按钮 -->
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
/* ---------- 页面整体：占满内容区高度，消息列表在内部滚动 ---------- */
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

/* ---------- 消息区与空状态 ---------- */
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

/* ---------- 消息气泡：用户靠右蓝底，助手靠左浅灰 ---------- */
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

/* ---------- Markdown 渲染内容：v-html 节点不带 scoped 属性，必须用 :deep 命中 ---------- */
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

/* ---------- 输入区 ---------- */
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
