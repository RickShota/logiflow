import { http } from '@/api/http'
import { toQueryString } from '@/utils/query'

export interface MaterialVO {
  id: number
  materialCode: string
  materialName: string
  category: string | null
  stock: number
  createTime: string | null
}

export interface PageResult<T> {
  records: T[]
  total: number
  size: number
  current: number
  pages: number
}

export interface PageQuery {
  pageNum: number
  pageSize: number
}

export interface MaterialQuery extends PageQuery {
  keyword?: string
  category?: string
}

export interface MaterialCreatePayload {
  materialCode: string
  materialName: string
  category?: string
  stock: number
}

export interface MaterialUpdatePayload {
  id: number
  materialName: string
  category?: string
  stock: number
}

export function getMaterialPage(query: MaterialQuery): Promise<PageResult<MaterialVO>> {
  return http.get<PageResult<MaterialVO>>(`/api/materials/page?${toQueryString(query)}`)
}

export function getMaterialDetail(id: number): Promise<MaterialVO> {
  return http.get<MaterialVO>(`/api/materials/${id}`)
}

export function createMaterial(payload: MaterialCreatePayload): Promise<number> {
  return http.post<number>('/api/materials/add', payload)
}

export function updateMaterial(payload: MaterialUpdatePayload): Promise<void> {
  return http.put<void>('/api/materials/edit', payload)
}

export function deleteMaterial(id: number): Promise<void> {
  return http.remove<void>(`/api/materials/${id}`)
}
