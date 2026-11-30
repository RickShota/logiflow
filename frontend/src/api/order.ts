import { http } from '@/api/http'
import type { PageQuery, PageResult } from '@/api/material'
import { toQueryString } from '@/utils/query'

export interface OrderVO {
  orderNo: string
  materialId: number
  materialName: string
  quantity: number
  /** 0-排队处理中，1-已完成，2-库存不足失败，3-超时关闭 */
  status: number
  remark: string | null
  createTime: string | null
}

export interface OrderQuery extends PageQuery {
  orderNo?: string
  status?: number
}

export interface OrderCreatePayload {
  materialId: number
  quantity: number
  remark?: string
}

export function createOrder(payload: OrderCreatePayload): Promise<string> {
  return http.post<string>('/api/orders', payload)
}

export function getOrderPage(query: OrderQuery): Promise<PageResult<OrderVO>> {
  return http.get<PageResult<OrderVO>>(`/api/orders/page?${toQueryString(query)}`)
}
