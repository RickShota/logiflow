<script setup lang="ts">
import { computed, h, onMounted, reactive, ref } from 'vue'
import {
  NButton,
  NCard,
  NDataTable,
  NForm,
  NFormItem,
  NInput,
  NInputNumber,
  NModal,
  NPagination,
  NPopconfirm,
  NSpace,
  NTag,
  useMessage,
} from 'naive-ui'
import type { DataTableColumns, FormInst, FormRules } from 'naive-ui'
import { createMaterial, deleteMaterial, getMaterialPage, updateMaterial } from '@/api/material'
import type { MaterialVO } from '@/api/material'
import { formatDateTime } from '@/utils/format'

const message = useMessage()

const loading = ref(false)
const materials = ref<MaterialVO[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)

const filters = reactive({ keyword: '', category: '' })

const modalVisible = ref(false)
const saving = ref(false)
const formRef = ref<FormInst | null>(null)
const form = reactive({
  id: null as number | null,
  materialCode: '',
  materialName: '',
  category: '',
  // 默认 0：NInputNumber 在失焦时才提交 v-model，给空值会让新建表单容易卡在校验上
  stock: 0 as number | null,
})

const editing = computed(() => form.id !== null)

const rules: FormRules = {
  materialCode: { required: true, message: '请输入物资编码', trigger: ['blur', 'input'] },
  materialName: { required: true, message: '请输入物资名称', trigger: ['blur', 'input'] },
  stock: { required: true, type: 'number', message: '请输入库存数量', trigger: ['blur', 'change'] },
}

const columns: DataTableColumns<MaterialVO> = [
  {
    title: '物资编码',
    key: 'materialCode',
    width: 160,
    render: (row) =>
      h(
        'span',
        { style: 'font-family: ui-monospace, SFMono-Regular, Menlo, monospace; color: #475569' },
        row.materialCode,
      ),
  },
  { title: '物资名称', key: 'materialName', minWidth: 180 },
  { title: '分类', key: 'category', width: 130, render: (row) => row.category || '—' },
  {
    title: '库存',
    key: 'stock',
    width: 100,
    render: (row) =>
      h(
        NTag,
        { size: 'small', bordered: false, type: row.stock > 0 ? 'success' : 'error' },
        { default: () => String(row.stock) },
      ),
  },
  { title: '创建时间', key: 'createTime', width: 170, render: (row) => formatDateTime(row.createTime) },
  {
    title: '操作',
    key: 'actions',
    width: 140,
    align: 'right',
    render: (row) =>
      h(
        NSpace,
        { size: 4, justify: 'end' },
        {
          default: () => [
            h(
              NButton,
              { size: 'small', quaternary: true, type: 'primary', onClick: () => openEdit(row) },
              { default: () => '编辑' },
            ),
            h(
              NPopconfirm,
              { onPositiveClick: () => void remove(row) },
              {
                trigger: () =>
                  h(
                    NButton,
                    { size: 'small', quaternary: true, type: 'error' },
                    { default: () => '删除' },
                  ),
                default: () => `确认删除「${row.materialName}」？`,
              },
            ),
          ],
        },
      ),
  },
]

async function loadMaterials(): Promise<void> {
  loading.value = true
  try {
    const page = await getMaterialPage({
      pageNum: pageNum.value,
      pageSize: pageSize.value,
      keyword: filters.keyword.trim(),
      category: filters.category.trim(),
    })
    materials.value = page.records
    total.value = page.total
  } catch (error) {
    message.error(error instanceof Error ? error.message : '加载物资失败')
  } finally {
    loading.value = false
  }
}

function search(): void {
  pageNum.value = 1
  void loadMaterials()
}

function resetFilters(): void {
  filters.keyword = ''
  filters.category = ''
  pageNum.value = 1
  void loadMaterials()
}

function handlePageChange(page: number): void {
  pageNum.value = page
  void loadMaterials()
}

function handlePageSizeChange(size: number): void {
  pageSize.value = size
  pageNum.value = 1
  void loadMaterials()
}

function resetForm(): void {
  form.id = null
  form.materialCode = ''
  form.materialName = ''
  form.category = ''
  form.stock = 0
}

function openCreate(): void {
  resetForm()
  modalVisible.value = true
}

function openEdit(row: MaterialVO): void {
  form.id = row.id
  form.materialCode = row.materialCode
  form.materialName = row.materialName
  form.category = row.category ?? ''
  form.stock = row.stock
  modalVisible.value = true
}

async function save(): Promise<void> {
  try {
    await formRef.value?.validate()
  } catch {
    return
  }
  saving.value = true
  try {
    const common = {
      materialName: form.materialName.trim(),
      category: form.category.trim() || undefined,
      stock: form.stock ?? 0,
    }
    if (form.id === null) {
      await createMaterial({ materialCode: form.materialCode.trim(), ...common })
      message.success('新增物资成功')
    } else {
      await updateMaterial({ id: form.id, ...common })
      message.success('修改物资成功')
    }
    modalVisible.value = false
    await loadMaterials()
  } catch (error) {
    message.error(error instanceof Error ? error.message : '保存失败')
  } finally {
    saving.value = false
  }
}

async function remove(row: MaterialVO): Promise<void> {
  try {
    await deleteMaterial(row.id)
    message.success('已删除')
    if (materials.value.length === 1 && pageNum.value > 1) {
      pageNum.value -= 1
    }
    await loadMaterials()
  } catch (error) {
    message.error(error instanceof Error ? error.message : '删除失败')
  }
}

onMounted(loadMaterials)
</script>

<template>
  <div class="page">
    <n-card :bordered="false" class="panel">
      <n-form inline :show-feedback="false" class="filters" @submit.prevent>
        <n-form-item label="关键词">
          <n-input
            v-model:value="filters.keyword"
            placeholder="名称或编码"
            clearable
            style="width: 200px"
            @keyup.enter="search"
          />
        </n-form-item>
        <n-form-item label="分类">
          <n-input
            v-model:value="filters.category"
            placeholder="如：办公用品"
            clearable
            style="width: 160px"
            @keyup.enter="search"
          />
        </n-form-item>
        <n-form-item>
          <n-space>
            <n-button type="primary" @click="search">查询</n-button>
            <n-button @click="resetFilters">重置</n-button>
          </n-space>
        </n-form-item>
      </n-form>
    </n-card>

    <n-card :bordered="false" class="panel">
      <template #header>
        <span class="panel-title">物资列表</span>
        <span class="panel-sub">共 {{ total }} 条</span>
      </template>
      <template #header-extra>
        <n-button type="primary" secondary size="small" @click="openCreate">新增物资</n-button>
      </template>
      <n-data-table
        :columns="columns"
        :data="materials"
        :loading="loading"
        :row-key="(row: MaterialVO) => row.id"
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

    <n-modal
      v-model:show="modalVisible"
      preset="card"
      :title="editing ? '编辑物资' : '新增物资'"
      :mask-closable="false"
      style="width: 480px"
    >
      <n-form ref="formRef" :model="form" :rules="rules" label-placement="top">
        <n-form-item label="物资编码" path="materialCode">
          <n-input
            v-model:value="form.materialCode"
            :disabled="editing"
            placeholder="如 MAT-001，创建后不可修改"
          />
        </n-form-item>
        <n-form-item label="物资名称" path="materialName">
          <n-input v-model:value="form.materialName" placeholder="请输入物资名称" />
        </n-form-item>
        <n-form-item label="分类" path="category">
          <n-input v-model:value="form.category" placeholder="如：办公用品（可空）" />
        </n-form-item>
        <n-form-item label="库存" path="stock">
          <n-input-number v-model:value="form.stock" :min="0" :precision="0" style="width: 100%" />
        </n-form-item>
      </n-form>
      <template #footer>
        <n-space justify="end">
          <n-button @click="modalVisible = false">取消</n-button>
          <n-button type="primary" :loading="saving" @click="save">保存</n-button>
        </n-space>
      </template>
    </n-modal>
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

.filters {
  flex-wrap: wrap;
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

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}
</style>
