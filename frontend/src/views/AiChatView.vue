<script setup lang="ts">
/**
 * AI 对话页。
 *
 * 数据流：用户输入 → 请求 /api/ai/chat/stream → 逐段读取 SSE → 追加到助手气泡。
 * 这里不用原生 EventSource，因为它无法携带 Authorization 头，
 * 所以改用 fetch + ReadableStream 手动解析 SSE（解析细节在 api/ai.ts）。
 *
 * 视觉方向：工业控制台 / 实验室仪表。白色主题 + 工程网格 + 石墨结构线 +
 * 安全橙强调色，标签统一使用等宽字体，避免常见的蓝紫渐变 AI 风格。
 */
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import { NButton, NInput, useMessage } from 'naive-ui'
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
  /** 深度思考过程（仅 assistant，后端按增量推送） */
  reasoning?: string
  /** 思考过程面板是否展开；开始输出正文后自动折叠 */
  reasoningOpen?: boolean
  /** 服务端推送的错误信息 */
  error?: string
}

const message = useMessage()

/** 空状态能力卡：分别对应知识库检索、订单状态和工具调用能力 */
const suggestions = [
  { code: '01', title: '库存盘点', desc: '盘点差异与上报阈值', prompt: '盘点差异超过多少需要上报？' },
  { code: '02', title: '订单追踪', desc: '库存不足时的订单状态', prompt: '库存不足的订单会变成什么状态？' },
  { code: '03', title: '流程时效', desc: '异步扣库存的完成时间', prompt: '申领单提交后多久能完成扣库存？' },
]

/** 与后端保持一致：会话 ID 只允许字母、数字、下划线和短横线，最长 64 */
const CONVERSATION_ID_PATTERN = /^[A-Za-z0-9_-]{1,64}$/

const messages = ref<ChatMessage[]>([])
const input = ref('')
/** 深度思考开关：默认开启，与 DeepSeek 的默认行为保持一致 */
const thinking = ref(true)
/** 请求进行中：用于按钮 loading、禁止并发发送和输入 */
const sending = ref(false)
/** 消息滚动容器，流式输出时需要自动贴底 */
const messagesEl = ref<HTMLElement | null>(null)
/** 会话 ID 存在 sessionStorage，刷新页面后仍能接上后端的多轮记忆 */
const conversationId = ref(loadConversationId())
/** 输入字符数，显示在控制台状态行 */
const charCount = computed(() => String(input.value.length).padStart(3, '0'))

let seed = 0
/** 当前请求的中止控制器，点“停止生成”或组件卸载时使用 */
let controller: AbortController | null = null
/** requestAnimationFrame 句柄，用于给高频滚动做节流 */
let scrollFrame = 0

/** 从 sessionStorage 恢复会话 ID，不存在或格式不合法则新建一个 */
function loadConversationId(): string {
  const existing = sessionStorage.getItem('logiflow.ai.conversation')
  if (existing && CONVERSATION_ID_PATTERN.test(existing)) {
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

/** 消息编号：USR-001 / SYS-002，仅用于界面标识 */
function messageCode(item: ChatMessage): string {
  const prefix = item.role === 'user' ? 'USR' : 'SYS'
  return `${prefix}-${String(item.id).padStart(3, '0')}`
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
 * 追加正文增量。
 *
 * 注意必须通过 messages.value[index] 拿到响应式代理再修改；
 * 如果直接持有 push 时的原始对象去改，不会触发 Vue 更新。
 * 收到第一段正文后自动折叠思考过程，把阅读焦点让给回答。
 */
function appendContent(index: number, delta: string): void {
  const target = messages.value[index]
  if (target && target.role === 'assistant') {
    // 只在第一段正文到达时自动折叠；之后不再干预用户的手动展开
    if (target.content === '' && target.reasoningOpen) {
      target.reasoningOpen = false
    }
    target.content += delta
  }
}

/** 追加思考增量；后端已按增量推送，这里直接拼接 */
function appendReasoning(index: number, delta: string): void {
  const target = messages.value[index]
  if (target && target.role === 'assistant') {
    target.reasoning = (target.reasoning ?? '') + delta
  }
}

/** 记录服务端错误事件的文案 */
function setError(index: number, text: string): void {
  const target = messages.value[index]
  if (target) {
    target.error = text
  }
}

/** details 展开/收起时同步状态，避免 Vue 重渲染把用户的手动操作覆盖掉 */
function handleReasoningToggle(index: number, event: Event): void {
  const target = messages.value[index]
  if (target) {
    target.reasoningOpen = (event.target as HTMLDetailsElement).open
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
  messages.value.push({
    id: ++seed,
    role: 'assistant',
    content: '',
    streaming: true,
    reasoning: '',
    reasoningOpen: true,
  })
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
      thinking: thinking.value,
      signal: controller.signal,
      onReasoning: (chunk) => {
        appendReasoning(assistantIndex, chunk)
        scheduleScroll()
      },
      onContent: (chunk) => {
        appendContent(assistantIndex, chunk)
        scheduleScroll()
      },
      onError: (text) => {
        setError(assistantIndex, text)
        message.error(text)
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
      // 网络或服务端异常：错误单独存储，不污染已经生成的正文
      const text = error instanceof Error ? error.message : '对话失败'
      setError(assistantIndex, text)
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
      <div class="panel-ruler" aria-hidden="true"></div>

      <header class="chat-header">
        <div class="brand">
          <span class="brand-mark" aria-hidden="true">LF</span>
          <div class="brand-copy">
            <h2>LogiFlow 智能助手</h2>
            <p class="brand-sub">MATERIAL INTELLIGENCE CONSOLE / 04</p>
          </div>
        </div>

        <div class="header-actions">
          <!-- 系统状态条：模型、向量库、传输方式 -->
          <div class="status-strip" aria-label="系统状态">
            <span class="status-item"><i class="status-dot" aria-hidden="true"></i>ONLINE</span>
            <span class="status-item">DEEPSEEK-FLASH</span>
            <span class="status-item">BGE-M3</span>
            <span class="status-item">SSE</span>
          </div>

          <!-- 深度思考开关：请求时作为 thinking 参数传给后端 -->
          <div class="thinking-toggle">
            <span class="toggle-label">深度思考</span>
            <n-switch
              v-model:value="thinking"
              size="small"
              :disabled="sending"
              aria-label="深度思考"
            />
          </div>

          <n-button class="new-session" size="small" :disabled="sending" @click="newConversation">
            新会话
          </n-button>
        </div>
      </header>

      <div ref="messagesEl" class="messages">
        <!-- 空状态：能力说明与可点击的引导指令 -->
        <div v-if="messages.length === 0" class="empty">
          <div class="empty-head">
            <span class="empty-code">AI-04</span>
            <div>
              <h3>有什么可以帮你？</h3>
              <p>实时库存 · 申领订单追踪 · 制度知识库检索</p>
            </div>
          </div>

          <div class="capability-grid">
            <button
              v-for="item in suggestions"
              :key="item.code"
              type="button"
              class="capability"
              @click="send(item.prompt)"
            >
              <span class="cap-code">{{ item.code }}</span>
              <strong>{{ item.title }}</strong>
              <span class="cap-desc">{{ item.desc }}</span>
              <span class="cap-arrow" aria-hidden="true">→</span>
            </button>
          </div>

          <p class="empty-hint">右上角可切换深度思考 · 回答基于实时业务数据与本地知识库</p>
        </div>

        <!-- 消息列表：编号 + 气泡，assistant 支持思考过程与流式状态 -->
        <div v-for="(item, index) in messages" :key="item.id" class="row" :class="item.role">
          <span class="row-meta">{{ messageCode(item) }}</span>

          <div class="bubble">
            <!-- 还没有任何输出时显示占位；有思考内容后由下方折叠面板接管 -->
            <div
              v-if="item.role === 'assistant' && item.streaming && !item.content && !item.reasoning"
              class="typing"
            >
              <span class="typing-dot" aria-hidden="true"></span>
              正在思考…
            </div>

            <!-- 思考过程：流式期间展开，开始输出正文后自动折叠 -->
            <details
              v-if="item.reasoning"
              class="reasoning"
              :open="item.reasoningOpen"
              @toggle="handleReasoningToggle(index, $event)"
            >
              <summary>
                <span class="reasoning-label">REASONING TRACE</span>
                <span class="reasoning-state">
                  {{ item.streaming && !item.content ? '运行中' : '完成' }}
                </span>
              </summary>
              <div class="reasoning-text">{{ item.reasoning }}</div>
            </details>

            <div v-if="item.content" class="answer" v-html="renderMessage(item.content)"></div>

            <div v-if="item.streaming && item.content" class="stream-state">
              <span class="stream-dot" aria-hidden="true"></span>
              STREAMING
            </div>

            <!-- 服务端错误：与正文分开，避免被 Markdown 渲染或污染回答 -->
            <div v-if="item.error" class="error-text">
              <span class="error-code">ERR</span>
              {{ item.error }}
            </div>
          </div>
        </div>
      </div>

      <!-- 输入区：命令行式外壳，流式期间禁用输入 -->
      <footer class="composer">
        <div class="composer-shell">
          <span class="prompt-mark" aria-hidden="true">&gt;</span>
          <n-input
            v-model:value="input"
            class="composer-input"
            type="textarea"
            placeholder="输入指令，Enter 发送，Shift + Enter 换行"
            :autosize="{ minRows: 1, maxRows: 5 }"
            :disabled="sending"
            @keydown="handleKeydown"
          />
        </div>

        <div class="composer-actions">
          <div class="composer-meta">
            <span class="composer-hint">ENTER 发送 · SHIFT + ENTER 换行</span>
            <span class="composer-count">CHAR {{ charCount }}</span>
          </div>
          <div class="composer-buttons">
            <n-button v-if="sending" class="stop-button" size="small" @click="stop">
              停止生成
            </n-button>
            <n-button
              class="send-button"
              size="small"
              type="primary"
              :loading="sending"
              :disabled="!input.trim()"
              @click="send()"
            >
              发送
            </n-button>
          </div>
        </div>
      </footer>
    </section>
  </div>
</template>

<style scoped>
/* ---------- 设计令牌：白色工业控制台 ---------- */
.chat-page {
  --lf-bg: #f4f6f8;
  --lf-panel: #ffffff;
  --lf-ink: #0f172a;
  --lf-ink-2: #374151;
  --lf-muted: #4b5563;
  --lf-faint: #6b7280;
  --lf-line: #e4e9ef;
  --lf-line-strong: #cbd5e1;
  --lf-graphite: #1f2937;
  --lf-accent: #c2410c;
  --lf-accent-bright: #ea580c;
  --lf-accent-soft: #fff7ed;
  --lf-ok: #0f766e;
  --lf-mono: ui-monospace, SFMono-Regular, 'SF Mono', Menlo, Consolas, 'Liberation Mono', monospace;

  height: calc(100vh - 128px);
  min-height: 520px;
  padding: 8px;
  background-color: var(--lf-bg);
  background-image:
    linear-gradient(rgba(15, 23, 42, 0.035) 1px, transparent 1px),
    linear-gradient(90deg, rgba(15, 23, 42, 0.035) 1px, transparent 1px);
  background-size: 28px 28px;
}

.chat-panel {
  position: relative;
  display: flex;
  flex-direction: column;
  height: 100%;
  border: 1px solid var(--lf-line-strong);
  border-radius: 4px;
  background: var(--lf-panel);
  box-shadow: 0 18px 40px rgba(15, 23, 42, 0.06);
  overflow: hidden;
}

/* 工业面板角标：左上 / 右下 */
.chat-panel::before,
.chat-panel::after {
  content: '';
  position: absolute;
  z-index: 3;
  width: 14px;
  height: 14px;
  border-color: var(--lf-graphite);
  border-style: solid;
  pointer-events: none;
}

.chat-panel::before {
  top: 0;
  left: 0;
  border-width: 2px 0 0 2px;
}

.chat-panel::after {
  right: 0;
  bottom: 0;
  border-width: 0 2px 2px 0;
}

/* 顶部刻度尺 */
.panel-ruler {
  flex: none;
  height: 6px;
  border-bottom: 1px solid var(--lf-line);
  background: repeating-linear-gradient(90deg, #cfd7e0 0 1px, transparent 1px 14px);
  opacity: 0.55;
}

/* ---------- 顶部信息栏 ---------- */
.chat-header {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: space-between;
  gap: 18px;
  padding: 14px 20px;
  border-bottom: 1px solid var(--lf-line);
  background: var(--lf-panel);
}

.brand {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.brand-mark {
  position: relative;
  display: grid;
  flex: none;
  place-items: center;
  width: 34px;
  height: 34px;
  background: var(--lf-graphite);
  color: #fff;
  font-family: var(--lf-mono);
  font-size: 11px;
  letter-spacing: 0.08em;
}

.brand-mark::after {
  content: '';
  position: absolute;
  right: 0;
  bottom: 0;
  width: 8px;
  height: 8px;
  background: var(--lf-accent-bright);
}

.brand-copy h2 {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
  letter-spacing: 0.01em;
  color: var(--lf-ink);
  white-space: nowrap;
}

.brand-sub {
  margin: 3px 0 0;
  font-family: var(--lf-mono);
  font-size: 10px;
  letter-spacing: 0.12em;
  color: var(--lf-faint);
}

.header-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 14px;
}

.status-strip {
  display: flex;
  align-items: center;
  gap: 14px;
  font-family: var(--lf-mono);
  font-size: 10px;
  letter-spacing: 0.1em;
  color: var(--lf-muted);
  white-space: nowrap;
}

.status-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.status-dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--lf-ok);
  box-shadow: 0 0 0 3px rgba(15, 118, 110, 0.12);
  animation: lf-pulse 2.4s ease-in-out infinite;
}

.thinking-toggle {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 14px;
  border-left: 1px solid var(--lf-line);
  border-right: 1px solid var(--lf-line);
}

.toggle-label {
  font-size: 11px;
  letter-spacing: 0.06em;
  color: var(--lf-ink-2);
  white-space: nowrap;
}

/* Naive UI 在 .n-switch 自身声明了主题变量，父级变量会被覆盖，
   这里直接命中轨道与按钮，做方形工业开关 */
.thinking-toggle :deep(.n-switch__rail) {
  border-radius: 3px;
  background-color: #e2e8f0;
}

.thinking-toggle :deep(.n-switch.n-switch--active .n-switch__rail) {
  background-color: #1f2937;
}

.thinking-toggle :deep(.n-switch__button) {
  border-radius: 2px;
}

.new-session {
  --n-color: #fff;
  --n-color-hover: #f8fafc;
  --n-color-pressed: #f1f5f9;
  --n-color-focus: #fff;
  --n-text-color: var(--lf-ink-2);
  --n-text-color-hover: var(--lf-ink);
  --n-text-color-pressed: var(--lf-ink);
  --n-text-color-focus: var(--lf-ink-2);
  --n-border: 1px solid var(--lf-line);
  --n-border-hover: 1px solid var(--lf-line-strong);
  --n-border-focus: 1px solid var(--lf-graphite);
  --n-border-pressed: 1px solid var(--lf-line-strong);
  --n-border-radius: 3px;
  font-family: var(--lf-mono);
  font-size: 10px;
  letter-spacing: 0.08em;
}

/* ---------- 消息区 ---------- */
.messages {
  position: relative;
  flex: 1;
  overflow-y: auto;
  padding: 24px 22px;
  background-color: #fbfcfd;
  background-image:
    linear-gradient(rgba(15, 23, 42, 0.022) 1px, transparent 1px),
    linear-gradient(90deg, rgba(15, 23, 42, 0.022) 1px, transparent 1px);
  background-size: 24px 24px;
  scrollbar-width: thin;
  scrollbar-color: #cbd5e1 transparent;
}

.messages::-webkit-scrollbar {
  width: 8px;
}

.messages::-webkit-scrollbar-track {
  background: transparent;
}

.messages::-webkit-scrollbar-thumb {
  border: 2px solid #fbfcfd;
  background: #d5dce5;
}

/* ---------- 空状态 ---------- */
.empty {
  display: flex;
  flex-direction: column;
  justify-content: center;
  min-height: 100%;
  max-width: 880px;
  margin: 0 auto;
  padding: 12px 4px;
}

.empty-head {
  display: flex;
  align-items: flex-start;
  gap: 16px;
  margin-bottom: 26px;
}

.empty-code {
  flex: none;
  padding: 4px 8px;
  border: 1px solid var(--lf-accent-bright);
  color: var(--lf-accent);
  font-family: var(--lf-mono);
  font-size: 10px;
  letter-spacing: 0.12em;
  line-height: 1.2;
}

.empty-head h3 {
  margin: 0 0 6px;
  font-size: 24px;
  font-weight: 600;
  letter-spacing: -0.01em;
  color: var(--lf-ink);
}

.empty-head p {
  margin: 0;
  font-family: var(--lf-mono);
  font-size: 10px;
  letter-spacing: 0.08em;
  color: var(--lf-muted);
}

.capability-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}

.capability {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 7px;
  padding: 16px;
  border: 1px solid var(--lf-line);
  border-radius: 4px;
  background: #fff;
  font: inherit;
  text-align: left;
  cursor: pointer;
  transition:
    border-color 0.16s ease,
    transform 0.16s ease,
    box-shadow 0.16s ease;
}

.capability:hover {
  border-color: var(--lf-accent-bright);
  transform: translateY(-2px);
  box-shadow: 0 10px 24px rgba(15, 23, 42, 0.07);
}

.capability:focus-visible {
  outline: 2px solid var(--lf-accent);
  outline-offset: 2px;
}

.cap-code {
  font-family: var(--lf-mono);
  font-size: 10px;
  letter-spacing: 0.14em;
  color: var(--lf-accent);
}

.capability strong {
  font-size: 15px;
  font-weight: 600;
  color: var(--lf-ink);
}

.cap-desc {
  font-size: 12px;
  color: var(--lf-muted);
}

.cap-arrow {
  position: absolute;
  top: 14px;
  right: 14px;
  color: var(--lf-line-strong);
  font-size: 14px;
  transition:
    color 0.16s ease,
    transform 0.16s ease;
}

.capability:hover .cap-arrow {
  color: var(--lf-accent);
  transform: translateX(3px);
}

.empty-hint {
  margin: 24px 0 0;
  font-family: var(--lf-mono);
  font-size: 10px;
  letter-spacing: 0.1em;
  color: var(--lf-faint);
}

/* ---------- 消息行与气泡 ---------- */
.row {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  margin-bottom: 18px;
  animation: lf-rise 0.18s ease-out both;
}

.row.user {
  flex-direction: row-reverse;
}

.row-meta {
  flex: none;
  min-width: 58px;
  padding-top: 12px;
  font-family: var(--lf-mono);
  font-size: 10px;
  letter-spacing: 0.06em;
  color: var(--lf-faint);
  user-select: none;
}

.row.user .row-meta {
  text-align: right;
}

.bubble {
  max-width: 76%;
  padding: 12px 16px;
  border: 1px solid var(--lf-line);
  border-radius: 6px;
  background: #fff;
  color: var(--lf-ink-2);
  font-size: 14px;
  line-height: 1.75;
  overflow-wrap: anywhere;
  box-shadow: 0 1px 0 rgba(15, 23, 42, 0.02);
}

.row.assistant .bubble {
  border-left: 2px solid var(--lf-accent-bright);
  border-radius: 0 6px 6px 6px;
}

.row.user .bubble {
  border-color: var(--lf-graphite);
  border-radius: 6px 0 6px 6px;
  background: var(--lf-graphite);
  color: #f8fafc;
}

/* ---------- Markdown 渲染内容：v-html 节点不带 scoped 属性，必须用 :deep 命中 ---------- */
.answer :deep(p) {
  margin: 0 0 8px;
}

.answer :deep(p:last-child) {
  margin-bottom: 0;
}

.answer :deep(ul),
.answer :deep(ol) {
  margin: 6px 0;
  padding-left: 20px;
}

.answer :deep(li) {
  margin: 2px 0;
}

.answer :deep(strong) {
  font-weight: 600;
  color: var(--lf-ink);
}

.answer :deep(a) {
  color: var(--lf-accent);
  text-decoration: underline;
  text-underline-offset: 2px;
}

.answer :deep(blockquote) {
  margin: 8px 0;
  padding: 4px 10px;
  border-left: 2px solid var(--lf-accent-bright);
  background: var(--lf-accent-soft);
  color: var(--lf-muted);
}

.answer :deep(code) {
  padding: 1px 5px;
  border-radius: 3px;
  background: rgba(15, 23, 42, 0.06);
  color: #9a3412;
  font-family: var(--lf-mono);
  font-size: 12px;
}

.answer :deep(pre) {
  margin: 8px 0;
  padding: 10px 12px;
  border: 1px solid #1f2937;
  border-radius: 3px;
  background: #111827;
  color: #e5e7eb;
  overflow-x: auto;
}

.answer :deep(pre code) {
  padding: 0;
  background: transparent;
  color: inherit;
}

.answer :deep(table) {
  margin: 8px 0;
  border-collapse: collapse;
  font-size: 12px;
}

.answer :deep(th),
.answer :deep(td) {
  padding: 4px 10px;
  border: 1px solid var(--lf-line);
  text-align: left;
}

.answer :deep(th) {
  background: #f8fafc;
  color: var(--lf-ink);
  font-weight: 600;
}

.answer :deep(hr) {
  margin: 10px 0;
  border: 0;
  border-top: 1px solid var(--lf-line);
}

/* 用户气泡内的 Markdown 反色 */
.row.user .answer :deep(strong) {
  color: #fff;
}

.row.user .answer :deep(a) {
  color: #fdba74;
}

.row.user .answer :deep(blockquote) {
  border-left-color: #fdba74;
  background: rgba(255, 255, 255, 0.06);
  color: #e5e7eb;
}

.row.user .answer :deep(code) {
  background: rgba(255, 255, 255, 0.14);
  color: #fde68a;
}

.row.user .answer :deep(pre) {
  border-color: #374151;
  background: #0f172a;
}

.row.user .answer :deep(th),
.row.user .answer :deep(td) {
  border-color: rgba(255, 255, 255, 0.28);
}

.row.user .answer :deep(th) {
  background: rgba(255, 255, 255, 0.1);
  color: #fff;
}

/* ---------- 思考中 / 思考过程 / 流式状态 ---------- */
.typing {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-family: var(--lf-mono);
  font-size: 11px;
  letter-spacing: 0.08em;
  color: var(--lf-muted);
}

.typing-dot {
  width: 5px;
  height: 5px;
  background: var(--lf-accent-bright);
  animation: lf-pulse 1.4s ease-in-out infinite;
}

.reasoning {
  margin: 0 0 12px;
  padding: 10px 12px;
  border: 1px solid var(--lf-line);
  border-left: 2px solid var(--lf-accent-bright);
  border-radius: 3px;
  background:
    linear-gradient(180deg, rgba(234, 88, 12, 0.045), transparent 46%),
    #fafbfc;
  color: var(--lf-muted);
  font-family: var(--lf-mono);
  font-size: 12px;
}

.reasoning summary {
  display: flex;
  align-items: center;
  gap: 8px;
  list-style: none;
  color: var(--lf-ink-2);
  cursor: pointer;
  user-select: none;
}

.reasoning summary::-webkit-details-marker {
  display: none;
}

.reasoning summary::before {
  content: '▸';
  color: var(--lf-accent-bright);
  font-size: 10px;
  transition: transform 0.15s ease;
}

.reasoning[open] summary::before {
  transform: rotate(90deg);
}

.reasoning-label {
  font-size: 10px;
  letter-spacing: 0.14em;
}

.reasoning-state {
  margin-left: auto;
  font-size: 10px;
  letter-spacing: 0.1em;
  color: var(--lf-accent);
}

.reasoning-text {
  max-height: 260px;
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px dashed var(--lf-line);
  overflow-y: auto;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  line-height: 1.7;
  scrollbar-width: thin;
}

.stream-state {
  display: flex;
  align-items: center;
  gap: 7px;
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px dashed var(--lf-line);
  font-family: var(--lf-mono);
  font-size: 10px;
  letter-spacing: 0.14em;
  color: var(--lf-faint);
}

.stream-dot {
  width: 5px;
  height: 5px;
  background: var(--lf-accent-bright);
  animation: lf-pulse 1s ease-in-out infinite;
}

/* ---------- 错误提示 ---------- */
.error-text {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin-top: 10px;
  padding: 8px 10px;
  border: 1px solid #fecaca;
  border-left: 2px solid #dc2626;
  border-radius: 3px;
  background: #fef2f2;
  color: #b91c1c;
  font-size: 12px;
  line-height: 1.6;
}

.error-code {
  flex: none;
  color: #dc2626;
  font-family: var(--lf-mono);
  font-size: 10px;
  letter-spacing: 0.12em;
}

/* ---------- 输入区 ---------- */
.composer {
  flex: none;
  padding: 14px 20px 16px;
  border-top: 1px solid var(--lf-line);
  background: #fff;
}

.composer-shell {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 10px 12px;
  border: 1px solid var(--lf-line);
  border-radius: 4px;
  background: #fbfcfd;
  transition:
    border-color 0.15s ease,
    box-shadow 0.15s ease;
}

.composer-shell:focus-within {
  border-color: var(--lf-ink-2);
  box-shadow: 0 0 0 3px rgba(31, 41, 55, 0.06);
}

.prompt-mark {
  flex: none;
  padding-top: 0;
  color: var(--lf-accent-bright);
  font-family: var(--lf-mono);
  font-size: 14px;
  line-height: 1.7;
  user-select: none;
}

.composer-input {
  flex: 1;
  min-width: 0;
}

.composer-input :deep(.n-input) {
  --n-color: transparent;
  --n-color-focus: transparent;
  --n-border: none;
  --n-border-hover: none;
  --n-border-focus: none;
  --n-box-shadow-focus: none;
  /* 与 textarea 的 line-height 保持一致，否则 placeholder 会偏上 */
  --n-line-height-textarea: 1.7;
  background: transparent;
}

.composer-input :deep(.n-input__border),
.composer-input :deep(.n-input__state-border) {
  display: none;
}

.composer-input :deep(.n-input-wrapper) {
  padding: 0;
}

.composer-input :deep(.n-input__textarea-el) {
  padding: 0;
  color: var(--lf-ink);
  caret-color: var(--lf-accent-bright);
  font-size: 14px;
  line-height: 1.7;
}

.composer-input :deep(.n-input__placeholder) {
  padding: 0;
  color: var(--lf-faint);
  font-size: 14px;
  line-height: 1.7;
}

.composer-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 10px;
}

.composer-meta {
  display: flex;
  align-items: center;
  gap: 14px;
  color: var(--lf-faint);
  font-family: var(--lf-mono);
  font-size: 10px;
  letter-spacing: 0.1em;
  white-space: nowrap;
}

.composer-count {
  padding-left: 14px;
  border-left: 1px solid var(--lf-line);
  color: var(--lf-muted);
}

.composer-buttons {
  display: flex;
  align-items: center;
  gap: 8px;
}

.send-button {
  border-radius: 3px;
  font-family: var(--lf-mono);
  font-size: 10px;
  letter-spacing: 0.08em;
}

.stop-button {
  border-color: #fecaca;
  border-radius: 3px;
  background: #fff;
  color: #b91c1c;
  font-family: var(--lf-mono);
  font-size: 10px;
  letter-spacing: 0.08em;
}

.stop-button:hover {
  border-color: #fca5a5;
  background: #fef2f2;
  color: #991b1b;
}

/* ---------- 动效 ---------- */
@keyframes lf-pulse {
  0%,
  100% {
    opacity: 1;
  }

  50% {
    opacity: 0.35;
  }
}

@keyframes lf-rise {
  from {
    opacity: 0;
    transform: translateY(4px);
  }

  to {
    opacity: 1;
    transform: translateY(0);
  }
}

/* ---------- 响应式 ---------- */
@media (max-width: 1180px) {
  .status-strip .status-item:nth-child(n + 3) {
    display: none;
  }
}

@media (max-width: 920px) {
  .status-strip {
    display: none;
  }

  .chat-header {
    flex-wrap: wrap;
  }

  .header-actions {
    width: 100%;
    justify-content: space-between;
  }

  .capability-grid {
    grid-template-columns: 1fr;
  }

  .bubble {
    max-width: 86%;
  }
}

@media (max-width: 640px) {
  .chat-page {
    height: calc(100dvh - 128px);
    padding: 0;
  }

  .chat-panel {
    border-right: none;
    border-left: none;
    border-radius: 0;
  }

  .chat-panel::before,
  .chat-panel::after {
    display: none;
  }

  .chat-header {
    gap: 12px;
    padding: 12px 14px;
  }

  .brand-sub {
    display: none;
  }

  .thinking-toggle {
    padding: 0 10px 0 0;
    border-right: none;
  }

  .messages {
    padding: 18px 14px;
  }

  .row {
    gap: 0;
  }

  .row-meta {
    display: none;
  }

  .bubble {
    max-width: 100%;
  }

  .composer {
    padding: 12px 14px 14px;
  }

  .composer-meta {
    display: none;
  }

  .composer-actions {
    justify-content: flex-end;
  }

  .empty-head {
    flex-direction: column;
    gap: 10px;
  }

  .empty-head h3 {
    font-size: 20px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .status-dot,
  .typing-dot,
  .stream-dot {
    animation: none;
  }

  .row {
    animation: none;
  }

  .capability,
  .cap-arrow,
  .reasoning summary::before {
    transition: none;
  }
}
</style>
