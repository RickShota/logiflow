<script setup lang="ts">
import { RouterView } from 'vue-router'
import { NConfigProvider, NMessageProvider, dateZhCN, zhCN } from 'naive-ui'
import type { GlobalThemeOverrides } from 'naive-ui'

const themeOverrides: GlobalThemeOverrides = {
  common: {
    // 工业石墨主色，替换原来的品牌蓝
    primaryColor: '#1f2937',
    primaryColorHover: '#111827',
    primaryColorPressed: '#0f172a',
    primaryColorSuppl: '#374151',
    borderRadius: '4px',
  },
  Card: {
    borderRadius: '4px',
  },
}
</script>

<template>
  <n-config-provider :locale="zhCN" :date-locale="dateZhCN" :theme-overrides="themeOverrides">
    <n-message-provider>
      <RouterView />
    </n-message-provider>
  </n-config-provider>
</template>
