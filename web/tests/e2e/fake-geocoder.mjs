// e2e와 손 확인(quickstart)이 함께 쓰는 가짜 지오코더. 응답은 specs/005-map-location/research.md R9의 표와 같다.
import { createServer } from 'node:http'

const PORT = 9091
const LATE_MS = 5000 // 앱의 읽기 시간 제한(3초)보다 길다

const NOT_FOUND = { status: 'NOT_FOUND' }
const ERROR = { status: 'ERROR', error: { code: 'SYSTEM_ERROR', text: '가짜 지오코더의 오류' } }
const found = (address) => ({
  status: 'OK',
  refined: { text: `가상시 가상구 ${address}` },
  result: { point: { x: '127.0', y: '37.5' } },
})

function answer(address, type) {
  if (address.includes('없는')) return NOT_FOUND
  if (address.includes('오류')) return ERROR
  if (address.includes('늦은')) return found(address)
  if (address.startsWith('예시로') && type === 'PARCEL') return NOT_FOUND
  return found(address)
}

createServer((request, response) => {
  const { pathname, searchParams } = new URL(request.url, `http://localhost:${PORT}`)
  if (pathname !== '/req/address') {
    response.writeHead(404).end()
    return
  }
  const address = searchParams.get('address') ?? ''
  const result = answer(address, searchParams.get('type'))
  const late = result.status === 'OK' && address.includes('늦은')
  setTimeout(() => {
    response.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' })
    response.end(JSON.stringify({ response: result }))
  }, late ? LATE_MS : 0)
}).listen(PORT)
