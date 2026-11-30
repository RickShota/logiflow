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
            <n-avatar round size="small" class="avatar">{{ avatarText }}</n-avatar>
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
  min-height: 100vh;
}

.sider {
  background: #fff;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 22px 20px 18px;
}

.brand-mark {
  display: grid;
  place-items: center;
  width: 36px;
  height: 36px;
  border-radius: 10px;
  background: linear-gradient(135deg, #2563eb, #0ea5e9);
  color: #fff;
  font-size: 13px;
  font-weight: 700;
  letter-spacing: 0.5px;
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
  font-size: 12px;
  color: #94a3b8;
}

.sider-footer {
  position: absolute;
  bottom: 18px;
  left: 20px;
  font-size: 12px;
  color: #cbd5e1;
}

.main {
  background: #f5f7fa;
}

.header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 72px;
  padding: 0 28px;
  background: #fff;
}

.eyebrow {
  font-size: 12px;
  color: #94a3b8;
  letter-spacing: 0.12em;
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
  gap: 8px;
  font-size: 14px;
}

.avatar {
  background: linear-gradient(135deg, #2563eb, #0ea5e9);
  color: #fff;
}

.content {
  padding: 24px 28px 32px;
}
</style>
