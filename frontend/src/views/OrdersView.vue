<script setup lang="ts">
import { h, onMounted, reactive, ref } from 'vue'
import {
  NAlert,
  NButton,
  NCard,
  NDataTable,
  NForm,
  NFormItem,
  NInput,
  NInputNumber,
  NPagination,
  NSelect,
  NSpace,
  NTag,
  useMessage,
} from 'naive-ui'
import type { DataTableColumns, FormInst, FormRules, SelectOption } from 'naive-ui'
import { getMaterialPage } from '@/api/material'
import { createOrder, getOrderPage } from '@/api/order'
import type { OrderVO } from '@/api/order'
import { formatDateTime } from '@/utils/format'

type TagType = 'default' | 'primary' | 'info' | 'success' | 'warning' | 'error'

const message = useMessage()

const loading = ref(false)
const orders = ref<OrderVO[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)

const filters = reactive({
  orderNo: '',
  status: null as number | null,
})

const statusOptions = [
  { label: '排队处理中', value: 0 },
  { label: '已完成', value: 1 },
  { label: '库存不足失败', value: 2 },
  { label: '超时关闭', value: 3 },
]

const statusMeta: Record<number, { label: string; type: TagType }> = {
  0: { label: '排队处理中', type: 'info' },
  1: { label: '已完成', type: 'success' },
  2: { label: '库存不足', type: 'error' },
  3: { label: '超时关闭', type: 'warning' },
}

const submitting = ref(false)
const createFormRef = ref<FormInst | null>(null)
const materialOptions = ref<SelectOption[]>([])
const createdOrderNo = ref('')
const createForm = reactive({
  materialId: null as number | null,
  quantity: null as number | null,
  remark: '',
})

const createRules: FormRules = {
  materialId: { required: true, type: 'number', message: '请选择申领物资', trigger: ['blur', 'change'] },
  quantity: {
    required: true,
    type: 'number',
    min: 1,
    message: '申领数量至少为 1',
    trigger: ['blur', 'change'],
  },
}

const columns: DataTableColumns<OrderVO> = [
  {
    title: '订单号',
    key: 'orderNo',
    width: 220,
    render: (row) =>
      h(
        'span',
        { style: 'font-family: ui-monospace, SFMono-Regular, Menlo, monospace; color: #475569' },
        row.orderNo,
      ),
  },
  { title: '物资', key: 'materialName', minWidth: 160 },
  { title: '数量', key: 'quantity', width: 90 },
  {
    title: '状态',
    key: 'status',
    width: 130,
    render: (row) => {
      const meta = statusMeta[row.status] ?? { label: '未知状态', type: 'default' as TagType }
      return h(NTag, { size: 'small', bordered: false, type: meta.type }, { default: () => meta.label })
    },
  },
  {
    title: '备注',
    key: 'remark',
    minWidth: 160,
    ellipsis: { tooltip: true },
    render: (row) => row.remark || '—',
  },
  { title: '提交时间', key: 'createTime', width: 170, render: (row) => formatDateTime(row.createTime) },
]

async function loadOrders(): Promise<void> {
  loading.value = true
  try {
    const page = await getOrderPage({
      pageNum: pageNum.value,
      pageSize: pageSize.value,
      orderNo: filters.orderNo.trim(),
      status: filters.status ?? undefined,
    })
    orders.value = page.records
    total.value = page.total
  } catch (error) {
    message.error(error instanceof Error ? error.message : '加载订单失败')
  } finally {
    loading.value = false
  }
}

async function loadMaterialOptions(): Promise<void> {
  try {
    const page = await getMaterialPage({ pageNum: 1, pageSize: 200 })
    materialOptions.value = page.records.map((item) => ({
      label: `${item.materialName}（${item.materialCode}）· 库存 ${item.stock}`,
      value: item.id,
    }))
  } catch (error) {
    message.error(error instanceof Error ? error.message : '加载物资列表失败')
  }
}

function search(): void {
  pageNum.value = 1
  void loadOrders()
}

function resetFilters(): void {
  filters.orderNo = ''
  filters.status = null
  pageNum.value = 1
  void loadOrders()
}

function handlePageChange(page: number): void {
  pageNum.value = page
  void loadOrders()
}

function handlePageSizeChange(size: number): void {
  pageSize.value = size
  pageNum.value = 1
  void loadOrders()
}

async function submitOrder(): Promise<void> {
  try {
    await createFormRef.value?.validate()
  } catch {
    return
  }
  if (createForm.materialId === null || createForm.quantity === null) {
    return
  }
  submitting.value = true
  try {
    createdOrderNo.value = await createOrder({
      materialId: createForm.materialId,
      quantity: createForm.quantity,
      remark: createForm.remark.trim() || undefined,
    })
    message.success('申领单已提交，正在排队扣减库存')
    createForm.quantity = null
    createForm.remark = ''
    pageNum.value = 1
    await loadOrders()
    void loadMaterialOptions()
  } catch (error) {
    message.error(error instanceof Error ? error.message : '提交失败')
  } finally {
    submitting.value = false
  }
}

onMounted(() => {
  void loadOrders()
  void loadMaterialOptions()
})
</script>

<template>
  <div class="page">
    <n-card :bordered="false" class="panel">
      <template #header>
        <span class="panel-title">提交申领单</span>
        <span class="panel-sub">订单先落库，再由消息队列异步扣减库存</span>
      </template>

      <n-form ref="createFormRef" :model="createForm" :rules="createRules" inline :show-feedback="false">
        <n-form-item label="物资" path="materialId">
          <n-select
            v-model:value="createForm.materialId"
            :options="materialOptions"
            filterable
            placeholder="选择申领物资"
            style="width: 320px"
          />
        </n-form-item>
        <n-form-item label="数量" path="quantity">
          <n-input-number
            v-model:value="createForm.quantity"
            :min="1"
            :precision="0"
            placeholder="数量"
            style="width: 120px"
          />
        </n-form-item>
        <n-form-item label="备注">
          <n-input
            v-model:value="createForm.remark"
            placeholder="用途、领用人等（可空）"
            style="width: 240px"
          />
        </n-form-item>
        <n-form-item>
          <n-button type="primary" :loading="submitting" @click="submitOrder">提交申领</n-button>
        </n-form-item>
      </n-form>

      <n-alert v-if="createdOrderNo" class="created" type="success" closable @close="createdOrderNo = ''">
        申领单已创建，订单号：<strong>{{ createdOrderNo }}</strong>。可在下方列表刷新查看处理状态。
      </n-alert>
    </n-card>

    <n-card :bordered="false" class="panel">
      <template #header>
        <span class="panel-title">我的申领单</span>
        <span class="panel-sub">共 {{ total }} 条</span>
      </template>
      <template #header-extra>
        <n-button size="small" :loading="loading" @click="loadOrders">刷新状态</n-button>
      </template>

      <n-form inline :show-feedback="false" class="filters" @submit.prevent>
        <n-form-item label="订单号">
          <n-input
            v-model:value="filters.orderNo"
            placeholder="输入订单号查询"
            clearable
            style="width: 220px"
            @keyup.enter="search"
          />
        </n-form-item>
        <n-form-item label="状态">
          <n-select
            v-model:value="filters.status"
            :options="statusOptions"
            placeholder="全部状态"
            clearable
            style="width: 160px"
          />
        </n-form-item>
        <n-form-item>
          <n-space>
            <n-button type="primary" @click="search">查询</n-button>
            <n-button @click="resetFilters">重置</n-button>
          </n-space>
        </n-form-item>
      </n-form>

      <n-data-table
        :columns="columns"
        :data="orders"
        :loading="loading"
        :row-key="(row: OrderVO) => row.orderNo"
        :bordered="false"
      />
      <div class="pager">
        <n-pagination
          :page="pageNum"
          :page-size="pageSize"
          :item-count="total"
          :page-sizes="[10, 20, 50]"
          show-size-picker
          @update:page="handlePageChange"
          @update:page-size="handlePageSizeChange"
        />
      </div>
    </n-card>
  </div>
</template>

<style scoped>
.page {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.panel {
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
}

.panel-title {
  font-size: 15px;
  font-weight: 600;
  color: #0f172a;
}

.panel-sub {
  margin-left: 10px;
  font-size: 12px;
  color: #94a3b8;
}

.created {
  margin-top: 16px;
}

.filters {
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}
</style>
