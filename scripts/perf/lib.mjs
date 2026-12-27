// sessions.mjs, two-servers.mjs, screen.mjs가 함께 쓰는 요청과 로그인. 직접 실행하지 않는다. 만드는 것과 지우는 것: 없음
import { Agent, request as httpRequest } from 'node:http'
import { fileURLToPath } from 'node:url'

export const ROOT = fileURLToPath(new URL('../../', import.meta.url))
export const STATE = `${ROOT}build/perf`
export const ORIGIN = 'http://localhost:8081'
export const SESSION = '__Host-Http-session'
const LOGIN = '__Host-Http-login'
const agent = new Agent({ keepAlive: true })

// server를 주면(a, b) 프록시가 그 서버로 보낸다. 앱 한 대면 무시된다.
export function request(method, url, { session, server, cookies = {}, body, type } = {}) {
  const cookie = Object.entries({ ...cookies, ...(session && { [SESSION]: session }) }).map(([k, v]) => `${k}=${v}`).join('; ')
  const headers = {
    ...(cookie && { Cookie: cookie }),
    ...(server && { 'x-perf-server': server }),
    ...(method !== 'GET' && { Origin: ORIGIN }),
    ...(body !== undefined && { 'Content-Type': type ?? 'application/json', 'Content-Length': Buffer.byteLength(body) }),
  }
  return new Promise((resolve, reject) => {
    const sent = httpRequest(new URL(url, ORIGIN), { method, headers, agent }, async (response) => {
      try {
        const chunks = []
        for await (const chunk of response) chunks.push(chunk)
        const raw = Buffer.concat(chunks)
        const json = /json/.test(response.headers['content-type'] ?? '') && raw.length > 0
        resolve({
          status: response.statusCode, headers: response.headers, server: response.headers['x-perf-server'],
          raw, body: json ? JSON.parse(raw) : null,
        })
      } catch (error) {
        reject(error)
      }
    })
    sent.on('error', reject)
    sent.end(body)
  })
}

export async function expectStatus(expected, method, path, options) {
  const response = await request(method, path, options)
  if (response.status !== expected) throw new Error(`${method} ${path}: ${expected}가 아니라 ${response.status} ${response.raw.toString().slice(0, 200)}`)
  return response
}

// 값이 있는 쿠키만. 삭제하는 Set-Cookie는 값이 비어 있다
const setCookies = (response) => Object.fromEntries((response.headers['set-cookie'] ?? [])
  .map((line) => /^([^=]+)=([^;]*)/.exec(line).slice(1)).filter(([, value]) => value !== ''))

// 가짜 구글로 로그인한다. start와 callback은 각각 로그인 시작과 콜백을 받을 서버이고, reauth에 세션을 주면 재인증이다.
// 화면의 구글 로그인처럼 콜백에는 임시 쿠키만 싣는다(세션 쿠키는 Strict라 실리지 않는다).
export async function login(id, { start, callback, reauth } = {}) {
  const query = reauth ? '?purpose=reauth' : ''
  const begun = await expectStatus(302, 'GET', `/oauth2/authorization/google${query}`, { server: start, session: reauth })
  const email = `${id}@example.com`
  const form = new URLSearchParams({ username: id, claims: JSON.stringify({ email, email_verified: true, name: '예시 사용자' }) })
  const authorized = await expectStatus(302, 'POST', begun.headers.location, { body: form.toString(), type: 'application/x-www-form-urlencoded' })
  const back = await expectStatus(302, 'GET', authorized.headers.location,
    { server: callback, cookies: { [LOGIN]: setCookies(begun)[LOGIN] } })
  // Tomcat은 상대 경로의 리디렉션을 절대 주소로 바꿔 보낸다
  const to = new URL(back.headers.location, ORIGIN)
  return { location: to.pathname + to.search, session: setCookies(back)[SESSION], servers: [begun.server, back.server] }
}

// 결과 화면이 실패면 던진다
export async function loginOrThrow(id, options) {
  const result = await login(id, options)
  if (!result.session) throw new Error(`로그인 실패: ${id}, ${result.location}`)
  return result.session
}

export const today = () => new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Seoul' }).format(new Date())

export const listingBody = (complexId, exclusiveArea) => JSON.stringify({
  complexId, dong: '101', ho: '101', exclusiveArea, address: '예시로 1', visitAt: null,
  askingPrice: 90000, priceSource: '기타', checkedOn: today(),
})

export async function createVisitLog(listingId, session, server) {
  const body = JSON.stringify({ visitedOn: today(), checkedItemIds: [], memo: null, score: 3 })
  return (await expectStatus(201, 'POST', `/api/v1/household/listings/${listingId}/visit-logs`, { session, server, body })).body.visitLogId
}

export const uploadPhoto = async (visitLogId, session, jpeg, server) =>
  (await expectStatus(201, 'POST', `/api/v1/household/visit-logs/${visitLogId}/photos`,
    { session, server, body: jpeg, type: 'image/jpeg' })).body.visitPhotoId
