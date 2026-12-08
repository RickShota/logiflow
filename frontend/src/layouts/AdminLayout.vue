<script setup lang="ts">
import { computed } from 'vue'
import { RouterView, useRoute, useRouter } from 'vue-router'
import {
  NAvatar,
  NButton,
  NDropdown,
  NLayout,
  NLayoutContent,
  NLayoutHeader,
  NLayoutSider,
  NMenu,
  useMessage,
} from 'naive-ui'
import type { MenuOption } from 'naive-ui'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const message = useMessage()

const menuOptions: MenuOption[] = [
  { label: '物资管理', key: '/materials' },
  { label: '申领订单', key: '/orders' },
  { label: 'AI 助手', key: '/ai' },
]

const userOptions = [{ label: '退出登录', key: 'logout' }]

const activeKey = computed(() => route.path)
const pageTitle = computed(() => (typeof route.meta.title === 'string' ? route.meta.title : 'LogiFlow'))
const avatarText = computed(() => (auth.username || 'U').slice(0, 1).toUpperCase())

function handleMenuSelect(key: string): void {
  if (key !== route.path) {
    void router.push(key)
  }
}

function handleUserSelect(key: string): void {
  if (key === 'logout') {
    auth.logout()
    message.success('已退出登录')
    void router.replace('/login')
  }
}
</script>

<template>
  <n-layout has-sider class="shell">
    <n-layout-sider bordered :width="228" :native-scrollbar="false" class="sider">
      <div class="brand">
        <span class="brand-mark">LF</span>
        <div class="brand-text">
          <strong>LogiFlow</strong>
          <small>物资与订单流转</small>
        </div>
      </div>
      <div class="nav-label">MODULES / 01</div>
      <n-menu :value="activeKey" :options="menuOptions" @update:value="handleMenuSelect" />
      <div class="sider-footer">Spring Boot 4 · Spring AI</div>
    </n-layout-sider>

    <n-layout class="main">
      <n-layout-header bordered class="header">
        <div>
          <div class="eyebrow">工作台</div>
          <h1 class="title">{{ pageTitle }}</h1>
        </div>
        <n-dropdown :options="userOptions" trigger="click" @select="handleUserSelect">
          <n-button quaternary class="user-button">
            <n-avatar size="small" class="avatar">{{ avatarText }}</n-avatar>
            <span>{{ auth.username || '未登录' }}</span>
          </n-button>
        </n-dropdown>
      </n-layout-header>

      <n-layout-content class="content">
        <RouterView />
      </n-layout-content>
    </n-layout>
  </n-layout>
</template>

<style scoped>
.shell {
  height: 100vh;
  overflow: hidden;
}

/* Naive UI 的滚动容器默认按内容高度撑开，显式撑满视口，
   侧边栏才不会随右侧内容区一起变高 */
.shell > :deep(.n-layout-scroll-container) {
  height: 100%;
  overflow: hidden;
}

.sider {
  height: 100%;
  overflow: hidden;
  background: #fff;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 20px 20px 16px;
}

.brand-mark {
  position: relative;
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  background: #1f2937;
  color: #fff;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.08em;
}

.brand-mark::after {
  content: '';
  position: absolute;
  right: 0;
  bottom: 0;
  width: 8px;
  height: 8px;
  background: #ea580c;
}

.brand-text {
  display: flex;
  flex-direction: column;
  line-height: 1.25;
}

.brand-text strong {
  font-size: 16px;
  color: #0f172a;
}

.brand-text small {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 9px;
  letter-spacing: 0.08em;
  color: #94a3b8;
}

.nav-label {
  padding: 0 20px 8px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 9px;
  letter-spacing: 0.14em;
  color: #94a3b8;
}

/* 选中项左侧的安全橙指示条。
   注意必须用 ::after：Naive UI 用 ::before 绘制选中背景，占用它会丢失选中高亮 */
.sider :deep(.n-menu-item-content) {
  position: relative;
}

.sider :deep(.n-menu-item-content--selected)::after {
  content: '';
  position: absolute;
  top: 8px;
  bottom: 8px;
  left: 0;
  z-index: 1;
  width: 2px;
  background: #ea580c;
}

.sider-footer {
  position: absolute;
  right: 20px;
  bottom: 16px;
  left: 20px;
  padding-top: 12px;
  border-top: 1px solid #e4e9ef;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 9px;
  letter-spacing: 0.08em;
  color: #94a3b8;
}

.main {
  height: 100%;
  overflow: hidden;
  background: #f4f6f8;
}

/* 右侧改成固定头部 + 内容区独立滚动 */
.main > :deep(.n-layout-scroll-container) {
  display: flex;
  flex-direction: column;
  height: 100%;
  overflow: hidden;
}

.header {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: space-between;
  height: 72px;
  padding: 0 28px;
  background: #fff;
}

.eyebrow {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 10px;
  color: #6b7280;
  letter-spacing: 0.14em;
}

.title {
  margin: 2px 0 0;
  font-size: 20px;
  font-weight: 600;
  color: #0f172a;
}

.user-button {
  display: flex;
  align-items: center;
  font-size: 13px;
}

/* 头像和用户名在 Naive UI 的内容容器里，gap 必须加在这一层 */
.user-button :deep(.n-button__content) {
  display: flex;
  align-items: center;
  gap: 8px;
}

.avatar {
  border-radius: 3px;
  background: #1f2937;
  color: #fff;
}

.content {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 24px 28px 32px;
}
</style>
