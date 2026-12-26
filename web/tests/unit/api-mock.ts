// 화면 테스트 공용 준비: fetch 흉내와 문서 이동 감시, 화면을 열고 누르는 짧은 도우미. 실제 네트워크는 쓰지 않는다.
import { act, fireEvent, render, screen } from '@testing-library/react'
import { createElement } from 'react'
import { expect, vi } from 'vitest'
import { App } from '../../src/App'

export type ApiCall = {
  method: string
  path: string
  search: string
  credentials: RequestCredentials | undefined
  sameOrigin: boolean
  headers: Headers
  /** 문자열 본문(JSON.stringify한 값). Blob 본문이면 undefined다. */
  body: string | undefined
  /** Blob 본문(사진 업로드). 보낸 값을 그대로 둔다. */
  blob: Blob | undefined
}

export type Reply = { status: number; body?: unknown }

// 계약(specs/001-login/contracts/openapi.yaml)의 응답 예시
export const unauthenticated: Reply = {
  status: 401,
  body: {
    type: 'https://example.com/problems/unauthenticated',
    title: '로그인이 필요합니다',
    status: 401,
    detail: '다시 로그인해 주세요.',
    code: 'UNAUTHENTICATED',
  },
}

export const me: Reply = {
  status: 200,
  body: { displayName: '엄마', loginEmail: 'user1@example.com', emailVerified: true },
}

export const members: Reply = {
  status: 200,
  body: {
    members: [{ userId: 1, displayName: '엄마', role: 'owner', loginEmail: 'user1@example.com', emailVerified: true, me: true }],
  },
}

// 계약(specs/002-household-sharing/contracts/openapi.yaml)의 NoHousehold, HasHousehold 예시
export const noHousehold: Reply = {
  status: 403,
  body: {
    type: 'https://example.com/problems/no-household',
    title: '가구가 없습니다',
    status: 403,
    detail: '가구를 만들거나 초대 링크로 들어온 뒤 다시 시도해 주세요.',
    code: 'NO_HOUSEHOLD',
  },
}

export const hasHousehold: Reply = {
  status: 409,
  body: {
    type: 'https://example.com/problems/has-household',
    title: '이미 가구가 있습니다',
    status: 409,
    detail: '가구를 나가거나 삭제한 뒤 다시 시도해 주세요.',
    code: 'HAS_HOUSEHOLD',
  },
}

export const noContent: Reply = { status: 204 }

// 계약(specs/004-interest-listings/contracts/openapi.yaml)의 InterestComplexes. 빈 목록이다.
export const noInterestComplexes: Reply = { status: 200, body: { interestComplexes: [] } }

// 계약(specs/005-map-location/contracts/openapi.yaml)의 MapLocation. 지도 자리에 안내만 보이는 응답이다.
const unavailableLocation: Reply = {
  status: 200,
  body: { result: 'UNAVAILABLE', lat: null, lng: null, matchedAddress: null, mapKey: null, mapDomain: null },
}

// 계약(specs/006-asking-price-compare/contracts/openapi.yaml)의 TradeTrend. 거래가 없는 추이다.
export const emptyTrend: Reply = { status: 200, body: { from: '2021-12-25', to: '2026-12-25', items: [] } }

// 계약(specs/007-visit-log/contracts/openapi.yaml)의 임장 기록 목록. 빈 목록이다.
export const noVisitLogs: Reply = { status: 200, body: { visitLogs: [] } }

// 계약(specs/010-visit-alerts/contracts/openapi.yaml)의 NotificationSettings. 저장(PUT)의 응답은 noContent다.
// 부르는 화면이 하나뿐이라 mockApi의 기본 응답에 넣지 않는다. 다른 화면이 잘못 부르면 unmatched에 남는다.
export const SETTINGS_PATH = '/api/v1/me/notification-settings'
export const settingsReply = (tradeAlertOn = true, emailVerified = true, visitAlertOn = true, visitAlertLeadHours = 24): Reply => ({
  status: 200,
  body: { tradeAlertOn, visitAlertOn, visitAlertLeadHours, emailVerified },
})

export const originRejected: Reply = {
  status: 403,
  body: {
    type: 'https://example.com/problems/origin-rejected',
    title: '허용하지 않은 요청입니다',
    status: 403,
    detail: '서비스 화면에서 다시 시도해 주세요.',
    code: 'ORIGIN_REJECTED',
  },
}

// 계약이 500 본문 형식을 정하지 않아 본문 없이 보낸다.
export const serverError: Reply = { status: 500 }

/** 네트워크 끊김. handler가 이것을 돌려주면 fetch가 TypeError로 거부된다. */
export const networkError = 'network-error' as const

const isLocationRequest = (call: ApiCall) =>
  (call.method === 'GET' && /^\/api\/v1\/household\/listings\/\d+\/location$/.test(call.path)) ||
  (call.method === 'POST' && call.path === '/api/v1/household/listings/location')

const isTrendRequest = (call: ApiCall) =>
  call.method === 'GET' && /^\/api\/v1\/complexes\/\d+\/trade-trend$/.test(call.path)

const isVisitLogsRequest = (call: ApiCall) =>
  call.method === 'GET' && /^\/api\/v1\/household\/listings\/\d+\/visit-logs$/.test(call.path)

/**
 * 전역 fetch를 흉내 낸다. handler가 networkError를 돌려주면 네트워크 오류로 끝난다.
 * undefined를 돌려주면(흉내 내지 않은 요청) 역시 네트워크 오류로 끝나고 unmatched에 남는다.
 * 관심 단지 목록 조회, 두 위치 요청, 실거래 추이 조회, 임장 기록 목록 조회만은 handler가 undefined를 돌려주면 기본 응답(빈 목록, UNAVAILABLE, 빈 추이, 빈 기록 목록)으로 답한다.
 */
export function mockApi(handler: (call: ApiCall) => Reply | typeof networkError | undefined) {
  const calls: ApiCall[] = []
  const unmatched: ApiCall[] = []
  const fetch = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const request = input instanceof Request ? input : undefined
    const url = new URL(request ? request.url : String(input), window.location.href)
    const call: ApiCall = {
      method: (init?.method ?? request?.method ?? 'GET').toUpperCase(),
      path: url.pathname,
      search: url.search,
      credentials: init?.credentials ?? request?.credentials,
      sameOrigin: url.origin === window.location.origin,
      headers: new Headers(init?.headers ?? request?.headers),
      body: typeof init?.body === 'string' ? init.body : undefined,
      blob: init?.body instanceof Blob ? init.body : undefined,
    }
    calls.push(call)
    const reply =
      handler(call) ??
      (call.method === 'GET' && call.path === '/api/v1/household/interest-complexes' ? noInterestComplexes : undefined) ??
      (isLocationRequest(call) ? unavailableLocation : undefined) ??
      (isTrendRequest(call) ? emptyTrend : undefined) ??
      (isVisitLogsRequest(call) ? noVisitLogs : undefined)
    if (reply === networkError) throw new TypeError('Failed to fetch')
    if (!reply) {
      unmatched.push(call)
      throw new TypeError(`흉내 내지 않은 요청: ${call.method} ${url.href}`)
    }
    const json = reply.body !== undefined
    return new Response(json ? JSON.stringify(reply.body) : null, {
      status: reply.status,
      headers: json ? { 'Content-Type': reply.status >= 400 ? 'application/problem+json' : 'application/json' } : {},
    })
  })
  vi.stubGlobal('fetch', fetch)
  return { calls, unmatched }
}

/** 남은 비동기 작업(응답 처리, effect, 다음 작업으로 미룬 이동)이 끝나도록 여러 작업 단계를 기다린다. */
export async function settle() {
  for (let i = 0; i < 10; i++) await new Promise((resolve) => setTimeout(resolve, 5))
}

type VirtualConsole = {
  on(event: 'jsdomError', listener: (error: Error) => void): void
  off(event: 'jsdomError', listener: (error: Error) => void): void
}

/**
 * jsdom이 구현하지 않은 동작의 호출을 모은다. 문서 이동(location.href 대입, location.assign/replace, 링크 클릭)은
 * "Not implemented: navigation to another Document", 폼 제출은 "HTMLFormElement's submit()/requestSubmit() method",
 * window.open은 "Window's open() method"로 virtualConsole에 jsdomError를 낸다. 셋을 모두 잡으려고 "Not implemented"
 * 전체를 센다(그래서 window.scrollTo 같은 다른 미구현 호출도 걸린다).
 * jsdom은 다른 문서로 이동하지 못해 location이 그대로 남으므로 href 비교로는 이 이동을 잡을 수 없다.
 * window.jsdom은 Vitest jsdom 환경이 노출하는 JSDOM 인스턴스다. 링크 클릭은 다음 작업에서 이동하므로 stop()이 settle()로 기다린다.
 */
export function watchNavigation() {
  const attempts: string[] = []
  const virtualConsole = (window as unknown as { jsdom: { virtualConsole: VirtualConsole } }).jsdom.virtualConsole
  const listener = (error: Error) => {
    if (/Not implemented/.test(error.message)) attempts.push(error.message)
  }
  virtualConsole.on('jsdomError', listener)
  return {
    attempts,
    async stop() {
      await settle()
      virtualConsole.off('jsdomError', listener)
    },
  }
}

/**
 * mockApi 위에 fetch를 한 겹 더 씌워, 이 함수를 부른 뒤 처음 오는 method path 요청의 응답을 붙잡아 두었다가 release()로 푼다.
 * 요청은 mockApi에 그대로 기록되고, 응답은 요청을 받은 순간의 서버 상태로 정해진다.
 * 브라우저처럼 그 요청의 signal이 풀기 전에 중단되었으면 AbortError로 거부한다. 반드시 mockApi 뒤에 부른다.
 */
export function holdNext(method: string, path: string) {
  const mocked = globalThis.fetch
  const hold = { held: false, release: () => {} }
  vi.stubGlobal('fetch', async (input: RequestInfo | URL, init?: RequestInit) => {
    const request = input instanceof Request ? input : undefined
    const url = new URL(request ? request.url : String(input), window.location.href)
    const requestMethod = (init?.method ?? request?.method ?? 'GET').toUpperCase()
    if (hold.held || requestMethod !== method || url.pathname !== path) return mocked(input, init)
    hold.held = true
    const answer = await mocked(input, init)
    await new Promise<void>((resolve) => {
      hold.release = resolve
    })
    if ((init?.signal ?? request?.signal)?.aborted) throw new DOMException('The operation was aborted.', 'AbortError')
    return answer
  })
  return hold
}

/** 처음 한 번만 reply, 그 뒤는 undefined(기본 응답) */
export function once<S>(reply: Reply | ((s: S) => Reply)) {
  let used = false
  return (s: S): Reply | undefined => {
    if (used) return undefined
    used = true
    return typeof reply === 'function' ? reply(s) : reply
  }
}

/** 브라우저 뒤로 가기로 steps칸 돌아가 그 화면의 제목과 주소를 확인한다. */
export async function backTo(heading: string, path: string, steps = 1) {
  act(() => window.history.go(-steps))
  await screen.findByRole('heading', { name: heading })
  await settle()
  expect(window.location.pathname).toBe(path)
}

/** 브라우저 뒤로 가기로 첫 화면(관심 단지 목록)에 돌아간다. */
export const leaveToHome = (steps = 1) => backTo('관심 단지', '/', steps)

/** 기록을 남기지 않고 path를 연다(첫 화면 다음 기록이 없다). */
export function openPage(path: string) {
  window.history.replaceState(null, '', path)
  render(createElement(App))
}

export const is = (call: ApiCall, method: string, path: string) => call.method === method && call.path === path
export const callsOf = (api: { calls: ApiCall[] }, method: string, path: string) => api.calls.filter((c) => is(c, method, path))
/** method path 요청들이 보낸 JSON 본문 */
export const bodiesOf = (api: { calls: ApiCall[] }, method: string, path: string) =>
  callsOf(api, method, path).map((call) => JSON.parse(call.body ?? '') as unknown)
export const householdReads = (api: { calls: ApiCall[] }) => callsOf(api, 'GET', '/api/v1/household')
export const bodyText = () => document.body.textContent ?? ''
export const press = (name: string) => fireEvent.click(screen.getByRole('button', { name }))
export const button = (name: string) => screen.getByRole('button', { name }) as HTMLButtonElement
export const areaSelect = () => screen.getByRole('combobox', { name: '면적' }) as HTMLSelectElement
/** 문서에 이 순서로 있다. */
export function expectInOrder(...elements: Element[]) {
  for (const [index, element] of elements.slice(1).entries()) {
    expect(elements[index].compareDocumentPosition(element) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
  }
}
