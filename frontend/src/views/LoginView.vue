<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { NButton, NCard, NForm, NFormItem, NInput, useMessage } from 'naive-ui'
import type { FormInst, FormRules } from 'naive-ui'
import { login } from '@/api/auth'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const message = useMessage()

const formRef = ref<FormInst | null>(null)
const loading = ref(false)
const form = reactive({
  username: 'admin',
  password: '',
})

const rules: FormRules = {
  username: { required: true, message: '请输入账号', trigger: ['blur', 'input'] },
  password: { required: true, message: '请输入密码', trigger: ['blur', 'input'] },
}

async function submit(): Promise<void> {
  try {
    await formRef.value?.validate()
  } catch {
    return
  }
  loading.value = true
  try {
    const result = await login(form)
    auth.setSession(result.token, form.username)
    message.success('登录成功')
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : '/materials'
    await router.replace(redirect)
  } catch (error) {
    message.error(error instanceof Error ? error.message : '登录失败')
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="login-page">
    <section class="brand-panel">
      <div class="brand-top">
        <span class="brand-mark">LF</span>
        <span class="brand-name">LogiFlow</span>
      </div>

      <div class="brand-copy">
        <p class="eyebrow">LOGISTICS · FLOW</p>
        <h1>让每一份物资<br />清晰流转、有据可查</h1>
        <p class="desc">
          申领下单、异步扣库存、权限校验与 AI 知识库助手，串成一条可观察的业务闭环。
        </p>
      </div>

      <ul class="highlights">
        <li><span>01</span> RabbitMQ 异步扣库存 + 双重幂等</li>
        <li><span>02</span> JWT 无状态认证与 RBAC 权限</li>
        <li><span>03</span> Ollama 本地向量检索增强问答</li>
      </ul>
    </section>

    <section class="form-panel">
      <n-card class="login-card" :bordered="false">
        <h2>登录控制台</h2>
        <p class="card-desc">使用系统账号登录，开始管理物资与申领订单。</p>

        <n-form ref="formRef" :model="form" :rules="rules" label-placement="top" size="large" @keyup.enter="submit">
          <n-form-item label="账号" path="username">
            <n-input v-model:value="form.username" placeholder="请输入账号" clearable />
          </n-form-item>
          <n-form-item label="密码" path="password">
            <n-input
              v-model:value="form.password"
              type="password"
              show-password-on="click"
              placeholder="请输入密码"
            />
          </n-form-item>
          <n-button type="primary" size="large" block :loading="loading" @click="submit">登 录</n-button>
        </n-form>

        <p class="hint">本地测试账号见 README（admin / 123456）</p>
      </n-card>
    </section>
  </div>
</template>

<style scoped>
.login-page {
  display: grid;
  grid-template-columns: 1.05fr 1fr;
  min-height: 100vh;
}

.brand-panel {
  position: relative;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  padding: 48px 56px;
  background:
    linear-gradient(rgba(255, 255, 255, 0.035) 1px, transparent 1px),
    linear-gradient(90deg, rgba(255, 255, 255, 0.035) 1px, transparent 1px),
    radial-gradient(circle at 15% 12%, rgba(234, 88, 12, 0.22), transparent 42%),
    linear-gradient(150deg, #0b0f14, #1f2937 62%, #111827);
  background-size: 32px 32px, 32px 32px, auto, auto;
  color: #e2e8f0;
  overflow: hidden;
}

.brand-panel::after {
  content: '';
  position: absolute;
  right: -120px;
  bottom: -160px;
  width: 420px;
  height: 420px;
  border: 1px solid rgba(148, 163, 184, 0.16);
  transform: rotate(12deg);
}

.brand-top {
  display: flex;
  align-items: center;
  gap: 10px;
  font-weight: 600;
  letter-spacing: 0.04em;
}

.brand-mark {
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  border-radius: 3px;
  background: #ea580c;
  color: #0b0f14;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  font-weight: 700;
}

.brand-name {
  font-size: 17px;
}

.brand-copy {
  max-width: 460px;
}

.eyebrow {
  margin: 0 0 18px;
  font-size: 12px;
  letter-spacing: 0.28em;
  color: #fb923c;
}

.brand-copy h1 {
  margin: 0;
  font-size: 40px;
  line-height: 1.25;
  font-weight: 600;
  letter-spacing: -0.01em;
}

.desc {
  margin: 20px 0 0;
  max-width: 400px;
  color: #94a3b8;
  line-height: 1.8;
}

.highlights {
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin: 0;
  padding: 0;
  list-style: none;
  font-size: 13px;
  color: #cbd5e1;
}

.highlights li {
  display: flex;
  align-items: center;
  gap: 12px;
}

.highlights span {
  color: #fb923c;
  font-variant-numeric: tabular-nums;
  font-size: 12px;
  letter-spacing: 0.08em;
}

.form-panel {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 32px;
  background: #f4f6f8;
}

.login-card {
  width: 100%;
  max-width: 400px;
  padding: 12px 8px;
  border: 1px solid #e4e9ef;
  box-shadow: 0 18px 40px rgba(15, 23, 42, 0.06);
}

.login-card h2 {
  margin: 0 0 6px;
  font-size: 22px;
  color: #0f172a;
}

.card-desc {
  margin: 0 0 26px;
  font-size: 13px;
  color: #4b5563;
}

.hint {
  margin: 18px 0 0;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 10px;
  letter-spacing: 0.06em;
  color: #94a3b8;
  text-align: center;
}

@media (max-width: 960px) {
  .login-page {
    grid-template-columns: 1fr;
  }

  .brand-panel {
    display: none;
  }
}
</style>
