/**
 * T029 B11(단지 상세 몫): 단지 상세 화면의 요청(상세, 실거래, 더 보기, 추가, 빼기, 실거래 추이)의 늦은 응답, 401, 403(research R11, 002 research R14).
 * 공개 표면: `/complexes/:complexId`를 열면 `GET /api/v1/complexes/{id}`를 보내고, areas가 비어 있지 않으면 첫(가장 작은) 면적으로
 * `GET /api/v1/complexes/{id}/trades?area=59.98&limit=20`을 보낸다. "더 보기"는 같은 주소에 `cursor=<앞 응답의 nextCursor>`를 더한다.
 * 면적 선택은 접근성 이름 "면적"인 `<select>`(option value는 `String(면적)`), 버튼은 "임장 후보로 추가" 또는 "관심 단지에서 빼기", "더 보기",
 * 절 제목(heading) "최근 실거래". 거래 한 줄은 한 요소의 글자 전체("2026-09-05 7층 59.98m2 68,000"). 추가는 `PUT`, 빼기는 `DELETE`
 * `/api/v1/household/interest-complexes/{id}`이고 204를 받으면 단지 상세를 다시 읽으며, 응답이 오기 전에는 그 버튼이 비활성이다.
 * 006 B7(006 FR-013, FR-017, US3-3): 실거래와 함께 같은 면적의 추이 `GET /api/v1/complexes/{id}/trade-trend?area=59.98`을 보내고, 받은 추이는
 * `.trend` 안의 대체 글이 있는 그림 하나와 거래마다 점 하나다. 추이도 아래 규칙 1~4와 같다.
 * 단지 상세는 첫 화면(`/`)의 관심 단지 목록에서 단지를 눌러 연다. 그래서 브라우저 뒤로 가기(history.back)로 첫 화면에 돌아가 "화면을 떠난" 상태를 만든다.
 * 이 파일이 보는 규칙(interest-list-security.test.tsx 머리 주석의 규칙 1~4를 단지 상세의 요청마다):
 * 1. 401 UNAUTHENTICATED는 어느 화면에서 받든, 그 화면을 떠난 뒤에 와도 로그인 화면이다.
 * 2. 403 NO_HOUSEHOLD는 목록(`GET /api/v1/household`)을 다시 읽는 신호다. 받은 것만으로 가구 없음 화면으로 바꾸지 않는다.
 * 3. 그 밖의 응답은 화면을 떠난 뒤에 오면 버린다. 면적을 바꾸면 이전 면적의 실거래, 더 보기, 추이 응답을 버린다.
 * 4. 로그인 화면으로 바뀐 뒤(로그아웃) 온 응답은 앱 상태를 바꾸지 않고 목록도 다시 읽지 않는다.
 * 흉내 서버는 요청을 받은 순간 상태를 정한다. 위험 구간 다음 단계의 응답(다시 읽기, 바꾼 면적의 실거래)도 붙잡아 최종 화면이 곧 복구되어
 * 결함이 가려지지 않게 한다. api-mock의 holdNext는 질의를 보지 않으므로 이 파일의 holdWhen으로 질의까지 보고 붙잡는다.
 */
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { App } from '../../src/App'
import {
  type ApiCall,
  areaSelect,
  bodyText,
  button,
  callsOf,
  emptyTrend,
  householdReads,
  is,
  leaveToHome,
  me,
  members,
  mockApi,
  noContent,
  noHousehold,
  once,
  press,
  type Reply,
  serverError,
  settle,
  unauthenticated,
  watchNavigation,
} from './api-mock'

const LOGIN = 'Google 계정으로 로그인'
const LOGOUT = '로그아웃'
const NO_HOUSEHOLD = '아직 가구가 없습니다.'
const CREATE = '가구 만들기'
const HOME = '관심 단지'
const RETRY = '잠시 후 다시 시도해 주세요.'
const ADD = '임장 후보로 추가'
const REMOVE = '관심 단지에서 빼기'
const MORE = '더 보기'
const TRADES = '최근 실거래'
const HOUSEHOLD_PATH = '/api/v1/household'
const LIST_PATH = '/api/v1/household/interest-complexes'

// 계약(specs/004-interest-listings/contracts/openapi.yaml)의 형식을 따른 가짜 값
const ID = 11
const NAME = '예시마을 1단지'
const PAGE = `/complexes/${ID}`
const DETAIL_PATH = `/api/v1/complexes/${ID}`
const TRADES_PATH = `/api/v1/complexes/${ID}/trades`
const TREND_PATH = `/api/v1/complexes/${ID}/trade-trend`
const INTEREST_PATH = `/api/v1/household/interest-complexes/${ID}`
const CURSOR = 'MjAyNi0wOS0wNV8xMDE'
const ROW_59 = '2026-09-05 7층 59.98m2 68,000'
const ROW_59_MORE = '2026-07-01 3층 59.98m2 65,000'
const ROW_84 = '2026-08-02 12층 84.97m2 92,000'
const ALL_ROWS = [ROW_59, ROW_59_MORE, ROW_84]

const interestList: Reply = {
  status: 200,
  body: { interestComplexes: [{ complexId: ID, name: NAME, listingCount: 0, latestTrade: null }] },
}
const detailOf = (interest: boolean): Reply => ({
  status: 200,
  body: {
    complexId: ID,
    name: NAME,
    address: '예시동 123-4',
    areas: [59.98, 84.97],
    interest,
    listings: interest ? [] : null,
    remainingListingCount: 0,
    remainingVisitLogCount: 0,
  },
})
const trade = (tradeId: number, dealDate: string, floor: number, exclusiveArea: number, amount: number) => ({
  tradeId,
  dealDate,
  floor,
  exclusiveArea,
  amount,
  canceled: false,
  sameKeyCount: 1,
})
const page59: Reply = { status: 200, body: { items: [trade(101, '2026-09-05', 7, 59.98, 68000)], nextCursor: CURSOR } }
const page59More: Reply = { status: 200, body: { items: [trade(102, '2026-07-01', 3, 59.98, 65000)], nextCursor: null } }
const page84: Reply = { status: 200, body: { items: [trade(201, '2026-08-02', 12, 84.97, 92000)], nextCursor: null } }

// 계약(specs/006-asking-price-compare/contracts/openapi.yaml)의 TradeTrend. 면적마다 다른 거래 하나이고 대체 글로 면적을 가린다
const trendOf = (amount: number): Reply => ({
  status: 200,
  body: { from: '2021-12-25', to: '2026-12-25', items: [{ dealDate: '2026-08-02', amount, sameKeyCount: 1 }] },
})
const trend59 = trendOf(68000)
const trend84 = trendOf(92000)
const TREND_84 = '84.97m2 실거래 추이. 거래 1건, 가장 낮은 금액 92,000, 가장 높은 금액 92,000'

type Outcome = ReturnType<Parameters<typeof mockApi>[0]>
type Target = 'detail' | 'trades' | 'more' | 'add' | 'remove' | 'trend'

/** 요청이 어느 대상인지. 실거래는 cursor가 있으면 더 보기다. */
function kindOf(method: string, path: string, search: string): Target | undefined {
  if (method === 'GET' && path === DETAIL_PATH) return 'detail'
  if (method === 'GET' && path === TRADES_PATH) return new URLSearchParams(search).has('cursor') ? 'more' : 'trades'
  if (method === 'PUT' && path === INTEREST_PATH) return 'add'
  if (method === 'DELETE' && path === INTEREST_PATH) return 'remove'
  if (method === 'GET' && path === TREND_PATH) return 'trend'
  return undefined
}

let navigation: ReturnType<typeof watchNavigation>
let api: ReturnType<typeof mockApi>

beforeEach(() => {
  navigation = watchNavigation()
  sessionStorage.clear()
  localStorage.clear()
})

afterEach(async () => {
  cleanup()
  await navigation.stop()
  vi.unstubAllGlobals()
  sessionStorage.clear()
  localStorage.clear()
  expect(navigation.attempts).toEqual([])
  expect(api.unmatched).toEqual([])
})

const callsTo = (target: Target) => api.calls.filter((c) => kindOf(c.method, c.path, c.search) === target)
const tradesOf = (area: string, cursor?: string) => (method: string, url: URL) =>
  method === 'GET' &&
  url.pathname === TRADES_PATH &&
  url.searchParams.get('area') === area &&
  url.searchParams.get('cursor') === (cursor ?? null)
const trendAt = (area: string) => (method: string, url: URL) =>
  method === 'GET' && url.pathname === TREND_PATH && url.searchParams.get('area') === area

/**
 * api-mock의 holdNext와 같되 질의까지 보는 match로 고른다. 이 함수를 부른 뒤 처음 맞는 요청의 응답을 붙잡아 두었다가 release()로 푼다.
 * 응답은 요청을 받은 순간의 서버 상태로 정하고, 풀기 전에 그 요청의 signal이 중단되었으면 AbortError로 거부한다. mockApi 뒤에 부른다.
 */
function holdWhen(match: (method: string, url: URL) => boolean) {
  const mocked = globalThis.fetch
  const hold = { held: false, release: () => {} }
  vi.stubGlobal('fetch', async (input: RequestInfo | URL, init?: RequestInit) => {
    const request = input instanceof Request ? input : undefined
    const url = new URL(request ? request.url : String(input), window.location.href)
    const method = (init?.method ?? request?.method ?? 'GET').toUpperCase()
    if (hold.held || !match(method, url)) return mocked(input, init)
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

const holdTarget = (target: Target) => holdWhen((method, url) => kindOf(method, url.pathname, url.search) === target)
const holdHouseholdRead = () => holdWhen((method, url) => method === 'GET' && url.pathname === HOUSEHOLD_PATH)

type State = { session: boolean; household: Reply; interest: boolean }

/**
 * 로그인, 가구, 관심 단지 여부를 갖는 서버 흉내. routes(대상별)가 기본 응답보다 먼저다. 로그아웃 뒤에는 모든 요청이 401이고,
 * 가구가 없으면 가구가 필요한 요청이 403 NO_HOUSEHOLD다. 추가와 빼기는 요청을 받은 순간 관심 단지 여부를 바꾼다.
 * 추이가 대상(routes)이 아니면 가구가 없어도 추이는 빈 추이로 답해, 보려는 요청의 403만 남긴다.
 */
function server(initial: { interest: boolean }, routes: Partial<Record<Target, (s: State) => Outcome>> = {}) {
  const state: State = { session: true, household: members, interest: initial.interest }
  const handler = (call: ApiCall): Outcome => {
    if (is(call, 'POST', '/api/v1/logout')) {
      state.session = false
      return noContent
    }
    if (!state.session) return unauthenticated
    if (is(call, 'GET', '/api/v1/me')) return me
    if (is(call, 'GET', HOUSEHOLD_PATH)) return state.household
    const kind = kindOf(call.method, call.path, call.search)
    if (state.household === noHousehold) return kind === 'trend' && !routes.trend ? emptyTrend : noHousehold
    const route = kind && routes[kind]
    const routed = route ? route(state) : undefined
    if (routed !== undefined) return routed
    if (is(call, 'GET', LIST_PATH)) return interestList
    switch (kind) {
      case 'detail':
        return detailOf(state.interest)
      case 'trades':
        return new URLSearchParams(call.search).get('area') === '84.97' ? page84 : page59
      case 'more':
        return page59More
      case 'trend':
        return new URLSearchParams(call.search).get('area') === '84.97' ? trend84 : trend59
      case 'add':
        state.interest = true
        return noContent
      case 'remove':
        state.interest = false
        return noContent
      default:
        return undefined
    }
  }
  return { state, handler }
}

/** 첫 화면의 관심 단지 목록에서 단지를 눌러 단지 상세를 연다. */
async function openDetail() {
  window.history.replaceState(null, '', '/')
  render(<App />)
  fireEvent.click(await screen.findByText(NAME))
  await waitFor(() => expect(window.location.pathname).toBe(PAGE))
}

/** 대상 요청이 나가 붙잡힐 때까지 진행한다. 더 보기, 추가, 빼기는 첫 실거래가 그려진 뒤 누른다. */
async function reach(target: Target) {
  const hold = holdTarget(target)
  await openDetail()
  if (target === 'more' || target === 'add' || target === 'remove') {
    await screen.findByText(ROW_59)
    await settle()
    press(target === 'more' ? MORE : target === 'add' ? ADD : REMOVE)
  }
  await waitFor(() => expect(hold.held).toBe(true))
  return hold
}

/** 단지 상세의 내용(절 제목, 추이, 거래 줄, 추가와 빼기, 더 보기)이 없다. */
function expectNoDetail() {
  expect(document.querySelector('.trend')).toBeNull()
  expect(screen.queryByRole('heading', { name: TRADES })).toBeNull()
  for (const name of [ADD, REMOVE, MORE]) expect(screen.queryByRole('button', { name })).toBeNull()
  for (const row of ALL_ROWS) expect(bodyText()).not.toContain(row)
}

/** 로그인 화면뿐이다. 가구 없음 화면, 관심 단지 목록, 단지 상세, 이메일이 없다. */
async function expectOnlyLoginScreen() {
  await settle()
  screen.getByRole('link', { name: LOGIN })
  expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()
  expect(screen.queryByRole('button', { name: CREATE })).toBeNull()
  expect(screen.queryByRole('heading', { name: HOME })).toBeNull()
  expectNoDetail()
  for (const text of [NAME, 'user1@example.com']) expect(bodyText()).not.toContain(text)
}

const interestAt = (target: Target) => ({ interest: target === 'remove' })

const targets = [
  { label: '단지 상세', target: 'detail' as const },
  { label: '실거래 첫 페이지', target: 'trades' as const },
  { label: '더 보기', target: 'more' as const },
  { label: '관심 단지 추가', target: 'add' as const },
  { label: '관심 단지 빼기', target: 'remove' as const },
  { label: '실거래 추이', target: 'trend' as const },
]

describe('면적을 바꾼 뒤 온 이전 면적의 응답(규칙 3)', () => {
  it.each([
    { label: '이전 면적 응답이 먼저', staleFirst: true },
    { label: '바꾼 면적 응답이 먼저', staleFirst: false },
  ])('첫 면적의 실거래 응답이 면적을 바꾼 뒤 오면 버린다($label)', async ({ staleFirst }) => {
    api = mockApi(server({ interest: false }).handler)
    const stale = holdWhen(tradesOf('59.98'))
    await openDetail()
    await waitFor(() => expect(stale.held).toBe(true))
    expect(areaSelect().value).toBe('59.98')
    const fresh = holdWhen(tradesOf('84.97'))
    fireEvent.change(areaSelect(), { target: { value: '84.97' } })
    await waitFor(() => expect(fresh.held).toBe(true))
    expect(new URLSearchParams(callsTo('trades').at(-1)?.search).get('limit')).toBe('20')

    if (staleFirst) {
      act(() => stale.release())
      await settle()
      expect(bodyText()).not.toContain(ROW_59)
      act(() => fresh.release())
      await screen.findByText(ROW_84)
    } else {
      act(() => fresh.release())
      await screen.findByText(ROW_84)
      act(() => stale.release())
    }
    await settle()
    screen.getByText(ROW_84)
    expect(bodyText()).not.toContain(ROW_59)
    expect(areaSelect().value).toBe('84.97')
  })

  it.each([
    { label: '더 보기 응답이 먼저', staleFirst: true },
    { label: '바꾼 면적 응답이 먼저', staleFirst: false },
  ])('더 보기 응답이 면적을 바꾼 뒤 오면 이어 붙이지 않는다($label)', async ({ staleFirst }) => {
    api = mockApi(server({ interest: false }).handler)
    await openDetail()
    await screen.findByText(ROW_59)
    await settle()
    const stale = holdWhen(tradesOf('59.98', CURSOR))
    press(MORE)
    await waitFor(() => expect(stale.held).toBe(true))
    const more = new URLSearchParams(callsTo('more')[0].search)
    expect([more.get('area'), more.get('limit'), more.get('cursor')]).toEqual(['59.98', '20', CURSOR])
    const fresh = holdWhen(tradesOf('84.97'))
    fireEvent.change(areaSelect(), { target: { value: '84.97' } })
    await waitFor(() => expect(fresh.held).toBe(true))

    if (staleFirst) {
      act(() => stale.release())
      await settle()
      expect(bodyText()).not.toContain(ROW_59_MORE)
      act(() => fresh.release())
      await screen.findByText(ROW_84)
    } else {
      act(() => fresh.release())
      await screen.findByText(ROW_84)
      act(() => stale.release())
    }
    await settle()
    screen.getByText(ROW_84)
    // 면적을 바꾸면 처음 20건부터라 앞 면적의 줄이 남지 않는다
    expect(bodyText()).not.toContain(ROW_59_MORE)
    expect(bodyText()).not.toContain(ROW_59)
  })
})

describe('면적을 바꾼 뒤 온 이전 면적의 추이(규칙 3)', () => {
  /** 첫 면적의 추이를 붙잡은 채 84.97을 고르고 그 추이도 붙잡는다. */
  async function holdBoth(routes: Parameters<typeof server>[1] = {}) {
    api = mockApi(server({ interest: false }, routes).handler)
    const stale = holdWhen(trendAt('59.98'))
    await openDetail()
    await waitFor(() => expect(stale.held).toBe(true))
    const fresh = holdWhen(trendAt('84.97'))
    fireEvent.change(areaSelect(), { target: { value: '84.97' } })
    await waitFor(() => expect(fresh.held).toBe(true))
    return { stale, fresh }
  }

  /** 추이 자리에 84.97의 그래프 하나만 있다. */
  function expectOnlyTrend84() {
    expect(Array.from(document.querySelectorAll('.trend > *'), (e) => e.getAttribute('aria-label'))).toEqual([TREND_84])
    expect(document.querySelectorAll('.trend circle')).toHaveLength(1)
    expect(areaSelect().value).toBe('84.97')
  }

  it('006/FR-013, 006/US3-3: 앞 면적의 추이가 새 면적의 추이보다 먼저 와도 추이 자리는 비어 있고 새 면적의 추이만 보인다', async () => {
    const { stale, fresh } = await holdBoth()
    act(() => stale.release())
    await settle()
    expect(document.querySelectorAll('.trend')).toHaveLength(1)
    expect(document.querySelectorAll('.trend > *')).toHaveLength(0)

    act(() => fresh.release())
    await screen.findByRole('img', { name: TREND_84 })
    await settle()
    expectOnlyTrend84()
  })

  it('006/FR-013, 006/US3-3: 앞 면적의 추이가 새 면적의 추이 뒤에 와도 새 면적의 추이만 보인다', async () => {
    const { stale, fresh } = await holdBoth()
    act(() => fresh.release())
    await screen.findByRole('img', { name: TREND_84 })
    act(() => stale.release())
    await settle()
    expectOnlyTrend84()
  })

  it('006/FR-013, 006/US3-3: 앞 면적의 추이 실패(500)가 새 면적의 추이 뒤에 와도 새 면적의 추이만 보이고 안내가 없다', async () => {
    const { stale, fresh } = await holdBoth({ trend: once(serverError) })
    act(() => fresh.release())
    await screen.findByRole('img', { name: TREND_84 })
    act(() => stale.release())
    await settle()
    expectOnlyTrend84()
    expect(screen.queryByText(RETRY)).toBeNull()
  })
})

describe('추가와 빼기의 응답이 오기 전 버튼', () => {
  it.each([
    { label: '추가', interest: false, before: ADD, after: REMOVE, target: 'add' as const },
    { label: '빼기', interest: true, before: REMOVE, after: ADD, target: 'remove' as const },
  ])('$label 응답이 오기 전에는 버튼이 비활성이라 다시 눌러도 요청이 하나다', async ({ interest, before, after, target }) => {
    api = mockApi(server({ interest }).handler)
    const hold = holdTarget(target)
    await openDetail()
    await screen.findByText(ROW_59)
    await settle()
    expect(button(before).disabled).toBe(false)

    press(before)
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    expect(button(before).disabled).toBe(true)
    press(before)
    await settle()
    expect(callsTo(target)).toHaveLength(1)

    const detailReads = callsTo('detail').length
    const reread = holdTarget('detail')
    act(() => hold.release())
    // 204 뒤에 단지 상세를 다시 읽는다
    await waitFor(() => expect(reread.held).toBe(true))
    expect(callsTo('detail')).toHaveLength(detailReads + 1)
    act(() => reread.release())
    await waitFor(() => expect(button(after).disabled).toBe(false))
    expect(screen.queryByRole('button', { name: before })).toBeNull()
    expect(callsTo(target)).toHaveLength(1)
  })
})

describe('401 UNAUTHENTICATED(규칙 1)', () => {
  it.each(targets)('004/FR-023, 006/FR-017: $label 의 401이면 로그인 화면이다', async ({ target }) => {
    api = mockApi(server(interestAt(target), { [target]: () => unauthenticated }).handler)
    const hold = await reach(target)
    act(() => hold.release())
    await screen.findByRole('link', { name: LOGIN })
    await expectOnlyLoginScreen()
  })

  it.each(targets)('004/FR-023, 006/FR-017: $label 의 401이 첫 화면으로 돌아간 뒤 와도 로그인 화면이다', async ({ target }) => {
    api = mockApi(server(interestAt(target), { [target]: () => unauthenticated }).handler)
    const hold = await reach(target)
    await leaveToHome()

    act(() => hold.release())
    await screen.findByRole('link', { name: LOGIN })
    await expectOnlyLoginScreen()
    expect(callsTo(target)).toHaveLength(1)
  })
})

describe('403 NO_HOUSEHOLD는 다시 읽기 신호(규칙 2)', () => {
  it.each(targets)('004/FR-023, 006/FR-017: $label 의 403 뒤 다시 읽은 목록이 가구 있음이면 가구 없음 화면이 되지 않는다', async ({ target }) => {
    // 그 요청을 받은 순간에는 가구가 없었고, 다시 읽기 전에 다른 탭에서 가구를 다시 만든 경우다
    api = mockApi(server(interestAt(target), { [target]: once(noHousehold) }).handler)
    const hold = await reach(target)
    await settle()
    const reads = householdReads(api).length
    const reread = holdHouseholdRead()
    act(() => hold.release())

    // 다시 읽는 요청이 나가고, 그 응답이 오기 전에는 가구 없음 화면이 아니다
    await waitFor(() => expect(reread.held).toBe(true))
    await settle()
    expect(householdReads(api)).toHaveLength(reads + 1)
    expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()
    expect(screen.queryByRole('button', { name: CREATE })).toBeNull()

    act(() => reread.release())
    await settle()
    expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()
    expect(screen.queryByRole('button', { name: CREATE })).toBeNull()
    expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()
    // 403은 goHome 신호라 /household가 아닌 화면에서는 첫 화면을 연다(research R11, 002 research R14)
    expect(window.location.pathname).toBe('/')
    screen.getByRole('heading', { name: HOME })
  })

  it.each(targets)('004/FR-023, 006/FR-017: $label 의 403 뒤 다시 읽은 목록도 403이면 가구 없음 화면이다', async ({ target }) => {
    // 다른 탭에서 가구가 삭제되었다. 그 요청을 받은 순간부터 목록도 403이다
    api = mockApi(
      server(interestAt(target), {
        [target]: once((s: State) => {
          s.household = noHousehold
          return noHousehold
        }),
      }).handler,
    )
    const hold = await reach(target)
    const at = api.calls.length
    act(() => hold.release())
    await screen.findByText(NO_HOUSEHOLD)
    await settle()
    // 가구 없음 화면은 403을 받은 뒤 다시 읽은 목록이 정한 것이다
    expect(api.calls.slice(at).some((c) => is(c, 'GET', HOUSEHOLD_PATH))).toBe(true)
    expectNoDetail()
    expect(screen.queryByRole('heading', { name: HOME })).toBeNull()
  })

  it.each(targets)('004/FR-023, 006/FR-017: $label 의 403이 첫 화면으로 돌아간 뒤 오면 목록을 다시 읽고 첫 화면을 내리지 않는다', async ({ target }) => {
    api = mockApi(server(interestAt(target), { [target]: once(noHousehold) }).handler)
    const hold = await reach(target)
    await leaveToHome()
    const reads = householdReads(api).length
    const reread = holdHouseholdRead()

    act(() => hold.release())
    await waitFor(() => expect(reread.held).toBe(true))
    await settle()
    expect(householdReads(api)).toHaveLength(reads + 1)
    expect(window.location.pathname).toBe('/')
    expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()

    act(() => reread.release())
    await settle()
    expect(window.location.pathname).toBe('/')
    screen.getByRole('heading', { name: HOME })
    expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()
    expectNoDetail()
  })
})

describe('화면을 떠난 뒤 온 응답(규칙 3)', () => {
  it.each(targets)('006/FR-017: $label 의 성공 응답이 첫 화면으로 돌아간 뒤 오면 첫 화면 그대로다', async ({ target }) => {
    api = mockApi(server(interestAt(target)).handler)
    const hold = await reach(target)
    await leaveToHome()
    const detailReads = callsTo('detail').length
    const tradeReads = callsTo('trades').length
    const trendReads = callsTo('trend').length

    act(() => hold.release())
    await settle()
    expect(window.location.pathname).toBe('/')
    screen.getByRole('heading', { name: HOME })
    expectNoDetail()
    expect(screen.queryByText(RETRY)).toBeNull()
    expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()
    // 떠난 화면의 후속 요청(추가와 빼기 뒤의 다시 읽기, 상세 뒤의 실거래와 추이)이 나가지 않는다
    expect(callsTo('detail')).toHaveLength(detailReads)
    expect(callsTo('trades')).toHaveLength(tradeReads)
    expect(callsTo('trend')).toHaveLength(trendReads)
  })
})

describe('로그인 화면으로 바뀐 뒤 온 응답(규칙 4)', () => {
  it.each(targets)('004/FR-023, 006/FR-017: 로그아웃 뒤 늦게 온 $label 403은 로그인 화면을 바꾸지 않고 목록도 다시 읽지 않는다', async ({ target }) => {
    api = mockApi(server(interestAt(target), { [target]: () => noHousehold }).handler)
    const hold = await reach(target)
    await leaveToHome()
    press(LOGOUT)
    await screen.findByRole('link', { name: LOGIN })
    await settle()
    const reads = householdReads(api).length

    act(() => hold.release())
    await expectOnlyLoginScreen()
    expect(householdReads(api)).toHaveLength(reads)
    expect(callsOf(api, 'POST', '/api/v1/logout')).toHaveLength(1)
  })
})
