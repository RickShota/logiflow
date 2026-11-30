/**
 * 把查询对象转成 URL 查询串，自动跳过空值。
 * 参数用 object 而不是 Record<string, ...>，避免接口类型因缺少索引签名无法传入。
 */
export function toQueryString(query: object): string {
  const params = new URLSearchParams()
  for (const [key, value] of Object.entries(query)) {
    if (value !== undefined && value !== null && value !== '') {
      params.set(key, String(value))
    }
  }
  return params.toString()
}
