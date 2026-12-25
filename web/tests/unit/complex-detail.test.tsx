/**
 * T034 US2 단지 상세 화면 시나리오(spec US2-1~US2-9, US2-13, FR-005~FR-011, FR-027, research R11).
 * 공개 표면: `/complexes/:complexId`를 열면 `GET /api/v1/complexes/{id}`를 보내고, areas가 있으면 첫 면적으로
 * `GET /api/v1/complexes/{id}/trades?area=59.9&limit=20`을 보낸다. "더 보기"는 `cursor=<nextCursor>`를 더한다.
 * 면적은 접근성 이름 "면적"인 `<select>`, 거래 한 줄은 한 요소의 글자 전체다. 추가와 빼기는 204 뒤에 상세를 다시 읽는다.
 * 늦은 응답, 401, 403은 complex-detail-security.test.tsx가 본다. 매물 항목은 US3 몫이다.
 * 006 T033 US3 실거래 추이(006 spec US3-1, US3-2, US3-5~US3-8, FR-009, FR-012~FR-014, SC-006, research R4, R6). 실거래와 함께
 * `GET /api/v1/complexes/{id}/trade-trend?area=59.9`를 보내고, `.trend` 안에 거래마다 `<circle>` 하나인 그림이나 안내 하나를 둔다.
 * viewBox 0 0 320 160에서 점의 자리는 가로 60(from의 달)~312(to의 달), 세로 12(가장 높은 금액)~132(가장 낮은 금액)다.
 */
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { Profiler } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { App } from '../../src/App'
import {
  areaSelect,
  callsOf,
  holdNext,
  me,
  members,
  mockApi,
  networkError,
  noContent,
  noInterestComplexes,
  openPage,
  press,
  type Reply,
  serverError,
  settle,
  watchNavigation,
} from './api-mock'

const ADD = '임장 후보로 추가'
const REMOVE = '관심 단지에서 빼기'
const MORE = '더 보기'
const CREATE_LISTING = '매물 등록'
const BACK = '<'
const HOME = '관심 단지'
const TRADES = '최근 실거래'
const LISTINGS = '등록한 매물'
const NO_TRADES = '이 면적의 거래가 없습니다.'
const NO_LISTINGS = '등록한 매물이 없습니다.'
const REMOVED_NOTICE = '매물과 임장 기록은 남고, 다시 추가하면 보입니다.'
const REMAINING = /매물 \d+건(이|과 임장 기록 \d+개가) 남아 있습니다/
const RETRY = '잠시 후 다시 시도해 주세요.'
const TREND = '실거래 추이'
const NO_TREND = '추이에 표시할 거래가 없습니다.'
const AXIS_NOTE = '가로축 계약월, 세로축 거래 금액'
const EXCLUDED_NOTE = '해제된 거래는 제외했습니다.'

// 계약(specs/004-interest-listings/contracts/openapi.yaml)의 형식을 따른 가짜 값
const ID = 11
const NAME = '예시마을 1단지'
const PAGE = `/complexes/${ID}`
const DETAIL_PATH = `/api/v1/complexes/${ID}`
const TRADES_PATH = `/api/v1/complexes/${ID}/trades`
const TREND_PATH = `/api/v1/complexes/${ID}/trade-trend`
const INTEREST_PATH = `/api/v1/household/interest-complexes/${ID}`
const LIST_PATH = '/api/v1/household/interest-complexes'
// 화면은 커서를 해석하지 않고 그대로 보낸다. 질의 값 인코딩이 빠지면 달라지는 글자를 담는다
const CURSOR = 'next+1&a=b'
const CURSOR_2 = 'next 2#c'

type Trade = {
  tradeId: number
  dealDate: string
  floor: number
  exclusiveArea: number
  amount: number
  canceled: boolean
  sameKeyCount: number
}
const trade = (tradeId: number, over: Partial<Trade> = {}): Trade => ({
  tradeId,
  dealDate: '2026-08-02',
  floor: tradeId % 100,
  exclusiveArea: 59.9,
  amount: 68000,
  canceled: false,
  sameKeyCount: 1,
  ...over,
})
/** 층으로 줄을 가르는 거래 n건(층 from부터) */
const many = (from: number, n: number, area = 59.9) =>
  Array.from({ length: n }, (_, i) => trade(100 + from + i, { floor: from + i, exclusiveArea: area }))
const rowsOf = (from: number, n: number, area = '59.90') =>
  Array.from({ length: n }, (_, i) => `2026-08-02 ${from + i}층 ${area}m2 68,000`)
const pageOf = (items: Trade[], nextCursor: string | null = null): Reply => ({ status: 200, body: { items, nextCursor } })

// 계약(specs/006-asking-price-compare/contracts/openapi.yaml)의 TradeTrend
const deal = (dealDate: string, amount: number, sameKeyCount = 1) => ({ dealDate, amount, sameKeyCount })
const trendOf = (...items: ReturnType<typeof deal>[]): Reply => ({
  status: 200,
  body: { from: '2021-12-25', to: '2026-12-25', items },
})

type Detail = { areas: number[]; interest: boolean; remaining: number; remainingLogs: number }
const detailOf = ({ areas, interest, remaining, remainingLogs }: Detail): Reply => ({
  status: 200,
  body: {
    complexId: ID,
    name: NAME,
    address: '예시동 123-4',
    areas,
    interest,
    listings: interest ? [] : null,
    remainingListingCount: interest ? 0 : remaining,
    remainingVisitLogCount: interest ? 0 : remainingLogs,
  },
})

type Outcome = ReturnType<Parameters<typeof mockApi>[0]>
type TradesRoute = (area: string, cursor: string | null) => Outcome
type TrendRoute = (area: string) => Outcome

/** 첫 면적 59.9는 20건과 5건, 84.97은 20건 뒤가 더 있고, 114는 거래가 없다. */
const standardTrades: TradesRoute = (area, cursor) => {
  if (area === '59.9') return cursor === null ? pageOf(many(1, 20), CURSOR) : cursor === CURSOR ? pageOf(many(21, 5)) : undefined
  if (area === '84.97') return cursor === null ? pageOf(many(31, 20, 84.97), CURSOR_2) : undefined
  if (area === '114') return pageOf([])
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
  vi.useRealTimers()
  cleanup()
  await navigation.stop()
  vi.unstubAllGlobals()
  sessionStorage.clear()
  localStorage.clear()
  expect(navigation.attempts).toEqual([])
  expect(api.unmatched).toEqual([])
})

type Options = Partial<Detail> & { detail?: Outcome; trades?: TradesRoute; trend?: TrendRoute; list?: Reply }

/** 관심 단지 여부를 갖는 서버 흉내. 추가와 빼기는 요청을 받은 순간 상태를 바꾼다. trend가 없으면 추이는 mockApi의 기본 응답(빈 추이)이다. */
function server({ detail, trades = standardTrades, trend, list, ...initial }: Options = {}) {
  const state: Detail = { areas: [59.9, 84.97, 114], interest: false, remaining: 0, remainingLogs: 0, ...initial }
  api = mockApi((call) => {
    if (call.method === 'GET' && call.path === '/api/v1/me') return me
    if (call.method === 'GET' && call.path === '/api/v1/household') return members
    if (call.method === 'GET' && call.path === LIST_PATH) {
      return list ?? { status: 200, body: { interestComplexes: [{ complexId: ID, name: NAME, listingCount: 0, latestTrade: null }] } }
    }
    if (call.method === 'GET' && call.path === '/api/v1/complexes') {
      return { status: 200, body: { complexes: [{ complexId: ID, name: NAME, remainingListingCount: 0 }] } }
    }
    if (call.method === 'GET' && call.path === DETAIL_PATH) return detail ?? detailOf(state)
    if (call.method === 'GET' && call.path === TRADES_PATH) {
      const query = new URLSearchParams(call.search)
      return query.get('limit') === '20' ? trades(query.get('area') ?? '', query.get('cursor')) : undefined
    }
    if (call.method === 'GET' && call.path === TREND_PATH) return trend?.(new URLSearchParams(call.search).get('area') ?? '')
    if (call.method === 'PUT' && call.path === INTEREST_PATH) {
      state.interest = true
      return noContent
    }
    if (call.method === 'DELETE' && call.path === INTEREST_PATH) {
      state.interest = false
      return noContent
    }
    return undefined
  })
}

const tradeQueries = () => callsOf(api, 'GET', TRADES_PATH).map((c) => Object.fromEntries(new URLSearchParams(c.search)))
const absent = (name: string) => expect(screen.queryByRole('button', { name })).toBeNull()
const choose = (value: string) => fireEvent.change(areaSelect(), { target: { value } })
/** 화면의 거래 줄을 화면 순서대로 */
const shownRows = () => screen.queryAllByText(/^\d{4}-\d{2}-\d{2} -?\d+층 /).map((e) => e.textContent)

/** 단지 상세를 열고 첫 거래 줄이 보일 때까지 기다린다. */
async function openDetail(first = rowsOf(1, 1)[0]) {
  openPage(PAGE)
  await screen.findByText(first)
  await settle()
}

function expectNotInterestView() {
  screen.getByRole('button', { name: ADD })
  absent(REMOVE)
  absent(CREATE_LISTING)
  expect(screen.queryByRole('heading', { name: LISTINGS })).toBeNull()
  expect(screen.queryByText(NO_LISTINGS)).toBeNull()
}

function expectInterestView() {
  screen.getByRole('button', { name: REMOVE })
  screen.getByRole('button', { name: CREATE_LISTING })
  screen.getByRole('heading', { name: LISTINGS })
  screen.getByText(NO_LISTINGS)
  absent(ADD)
  expect(screen.queryByText(REMAINING)).toBeNull()
}

describe('면적과 실거래 목록(US2-1~US2-5)', () => {
  it('US2-1, FR-005: 제목은 단지 이름이고 면적은 소수 둘째 자리로 보이며 가장 작은 면적으로 20건을 요청한다', async () => {
    server()
    await openDetail()
    screen.getByRole('heading', { name: NAME })
    screen.getByRole('heading', { name: TRADES })
    expect(Array.from(areaSelect().options, (o) => [o.value, o.textContent])).toEqual([
      ['59.9', '59.90m2'],
      ['84.97', '84.97m2'],
      ['114', '114.00m2'],
    ])
    expect(areaSelect().value).toBe('59.9')
    expect(callsOf(api, 'GET', DETAIL_PATH)).toHaveLength(1)
    expect(tradeQueries()).toEqual([{ area: '59.9', limit: '20' }])
  })

  it('US2-2, FR-006, 004/SC-007: 20건과 더 보기가 보이고, 누르면 나머지 5건이 순서대로 이어 붙고 더 보기가 사라진다', async () => {
    server()
    await openDetail()
    expect(shownRows()).toEqual(rowsOf(1, 20))
    expect(tradeQueries()).toHaveLength(1)

    press(MORE)
    await screen.findByText(rowsOf(25, 1)[0])
    await settle()
    expect(shownRows()).toEqual(rowsOf(1, 25))
    absent(MORE)
    expect(tradeQueries()).toEqual([
      { area: '59.9', limit: '20' },
      { area: '59.9', limit: '20', cursor: CURSOR },
    ])
  })

  it('FR-006: 세 번째 페이지는 두 번째 응답의 커서로 요청한다', async () => {
    server({
      trades: (_, cursor) =>
        cursor === null
          ? pageOf(many(1, 1), CURSOR)
          : cursor === CURSOR
            ? pageOf(many(2, 1), CURSOR_2)
            : cursor === CURSOR_2
              ? pageOf(many(3, 1))
              : undefined,
    })
    await openDetail()
    press(MORE)
    await screen.findByText(rowsOf(2, 1)[0])
    await settle()
    press(MORE)
    await screen.findByText(rowsOf(3, 1)[0])
    expect(shownRows()).toEqual(rowsOf(1, 3))
    absent(MORE)
  })

  it('FR-006: 첫 페이지가 마지막이면 더 보기가 없다', async () => {
    server({ trades: () => pageOf(many(1, 20)) })
    await openDetail()
    expect(shownRows()).toEqual(rowsOf(1, 20))
    absent(MORE)
    expect(screen.queryByText(NO_TRADES)).toBeNull()
  })

  it('US2-3, FR-007, FR-027: 거래 줄은 계약일, 층, 면적, 금액이고 해제는 (해제), 건수 2 이상은 (N건)이 붙는다', async () => {
    server({
      trades: () =>
        pageOf([
          trade(1, { dealDate: '2026-08-02', floor: 12, exclusiveArea: 84.97, amount: 68000 }),
          trade(2, { dealDate: '2026-07-31', floor: 3, exclusiveArea: 59.9, amount: 125000, canceled: true }),
          trade(3, { dealDate: '2026-07-01', floor: 7, exclusiveArea: 60, amount: 9500, sameKeyCount: 2 }),
          trade(4, { dealDate: '2025-12-31', floor: 1, exclusiveArea: 59.9, amount: 1234567, canceled: true, sameKeyCount: 3 }),
        ]),
    })
    await openDetail('2026-08-02 12층 84.97m2 68,000')
    expect(shownRows()).toEqual([
      '2026-08-02 12층 84.97m2 68,000',
      '2026-07-31 3층 59.90m2 125,000 (해제)',
      '2026-07-01 7층 60.00m2 9,500 (2건)',
      '2025-12-31 1층 59.90m2 1,234,567 (해제) (3건)',
    ])
  })

  it('US2-4: 거래가 없는 면적을 고르면 안내가 보이고, 응답이 오기 전과 거래가 있는 면적에는 없다', async () => {
    server()
    await openDetail()
    expect(screen.queryByText(NO_TRADES)).toBeNull()
    const hold = holdNext('GET', TRADES_PATH)
    choose('114')
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    expect(screen.queryByText(NO_TRADES)).toBeNull()

    act(() => hold.release())
    await screen.findByText(NO_TRADES)
    expect(shownRows()).toEqual([])
    absent(MORE)

    choose('59.9')
    await screen.findByText(rowsOf(1, 1)[0])
    expect(screen.queryByText(NO_TRADES)).toBeNull()
  })

  it('US2-5: 더 보기로 늘린 뒤 면적을 바꾸면 그 면적의 처음 20건이고, 돌아와도 처음 20건부터다', async () => {
    server()
    await openDetail()
    press(MORE)
    await screen.findByText(rowsOf(25, 1)[0])
    await settle()

    choose('84.97')
    await screen.findByText(rowsOf(31, 1, '84.97')[0])
    await settle()
    expect(areaSelect().value).toBe('84.97')
    expect(shownRows()).toEqual(rowsOf(31, 20, '84.97'))
    expect(tradeQueries().at(-1)).toEqual({ area: '84.97', limit: '20' })

    choose('59.9')
    await screen.findByText(rowsOf(1, 1)[0])
    await settle()
    expect(shownRows()).toEqual(rowsOf(1, 20))
    screen.getByRole('button', { name: MORE })
    expect(tradeQueries().at(-1)).toEqual({ area: '59.9', limit: '20' })
  })

  it('US2-5: 면적을 바꾸면 새 면적의 응답이 오기 전에도 이전 면적의 거래 줄과 더 보기가 없다', async () => {
    server()
    await openDetail()
    expect(shownRows()).toEqual(rowsOf(1, 20))
    screen.getByRole('button', { name: MORE })

    const hold = holdNext('GET', TRADES_PATH)
    choose('84.97')
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    expect(shownRows()).toEqual([])
    absent(MORE)

    act(() => hold.release())
    await screen.findByText(rowsOf(31, 1, '84.97')[0])
  })

  it('FR-006: 더 보기의 응답이 오기 전에 다시 눌러도 요청은 한 번이고 같은 줄이 두 번 보이지 않는다', async () => {
    server()
    await openDetail()
    const hold = holdNext('GET', TRADES_PATH)
    press(MORE)
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    // 응답을 기다리는 동안 버튼을 숨기는 것도 되므로, 있으면 누른다
    const again = screen.queryByRole('button', { name: MORE })
    if (again) fireEvent.click(again)
    await settle()
    expect(tradeQueries()).toHaveLength(2)

    act(() => hold.release())
    await screen.findByText(rowsOf(25, 1)[0])
    await settle()
    expect(shownRows()).toEqual(rowsOf(1, 25))
    expect(tradeQueries()).toHaveLength(2)
  })

  it('면적 구분이 없는 단지는 제목이 보이고 실거래를 요청하지 않는다', async () => {
    server({ areas: [] })
    openPage(PAGE)
    await screen.findByRole('button', { name: ADD })
    await settle()
    screen.getByRole('heading', { name: NAME })
    absent(MORE)
    expect(callsOf(api, 'GET', TRADES_PATH)).toEqual([])
    expect(screen.queryByText(RETRY)).toBeNull()
  })
})

const trendQueries = () => callsOf(api, 'GET', TREND_PATH).map((c) => Object.fromEntries(new URLSearchParams(c.search)))
const trendBox = () => {
  const boxes = document.querySelectorAll<HTMLElement>('.trend')
  expect(boxes).toHaveLength(1)
  return boxes[0]
}
const trendLabel = (area: string, count: number, low: string, high: string) =>
  `${area}m2 실거래 추이. 거래 ${count}건, 가장 낮은 금액 ${low}, 가장 높은 금액 ${high}`
const findTrend = (label: string) => screen.findByRole('img', { name: label })
/** 점의 자리를 왼쪽부터, 같으면 위부터 */
const dots = () =>
  Array.from(document.querySelectorAll('.trend circle'), (c) => [Number(c.getAttribute('cx')), Number(c.getAttribute('cy'))]).sort(
    (a, b) => a[0] - b[0] || a[1] - b[1],
  )
function expectDots(expected: [number, number][]) {
  const shown = dots()
  expect(shown).toHaveLength(expected.length)
  expected.forEach(([cx, cy], i) => {
    expect(shown[i][0]).toBeCloseTo(cx)
    expect(shown[i][1]).toBeCloseTo(cy)
  })
}
const axisTexts = () => Array.from(document.querySelectorAll('.trend text'), (t) => t.textContent).sort()
const axisAt = (text: string, attr: 'x' | 'y') =>
  Number(Array.from(document.querySelectorAll('.trend text')).find((t) => t.textContent === text)?.getAttribute(attr))
/** 앞의 것이 문서에서 뒤의 것보다 먼저다. */
function expectInOrder(...elements: Element[]) {
  for (let i = 1; i < elements.length; i++) {
    expect(elements[i - 1].compareDocumentPosition(elements[i]) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
  }
}
function expectNoTrendGraph() {
  expect(document.querySelectorAll('.trend svg')).toHaveLength(0)
  expect(dots()).toEqual([])
}

describe('실거래 추이(006/US3)', () => {
  it('006/US3-1, 006/FR-012, 006/SC-006, 006/FR-009: 거래 행마다 점 하나가 겹쳐도 그대로 있고 축 글자, 축 설명, 제외 안내, 건수를 합한 대체 글이 보인다', async () => {
    server({
      trend: () => trendOf(deal('2024-06-03', 90500), deal('2024-06-20', 90500), deal('2025-02-11', 92000, 3), deal('2026-08-03', 88000)),
    })
    await openDetail()
    const graph = await findTrend(trendLabel('59.90', 6, '88,000', '92,000'))
    expect(trendBox().contains(graph)).toBe(true)
    expect(dots()).toHaveLength(4)
    expect(axisTexts()).toEqual(['2021-12', '2026-12', '88,000', '92,000'])
    expect(trendQueries()).toEqual([{ area: '59.9' }])
    // 와이어프레임의 순서: 면적 선택은 추이 절에 있고 최근 실거래 목록은 그 아래다
    expectInOrder(
      screen.getByRole('heading', { name: TREND }),
      areaSelect(),
      trendBox(),
      screen.getByText(AXIS_NOTE),
      screen.getByText(EXCLUDED_NOTE),
      screen.getByRole('heading', { name: TRADES }),
    )
  })

  it('006/US3-1, 006/FR-012: 처음 달과 마지막 달의 점은 가로의 양 끝에, 가장 높은 금액과 가장 낮은 금액의 점은 위와 아래 끝에 있고 사이 금액은 금액의 비율만큼의 높이에 있다', async () => {
    server({ trend: () => trendOf(deal('2021-12-28', 80000), deal('2024-06-15', 85000), deal('2026-12-01', 100000)) })
    await openDetail()
    await findTrend(trendLabel('59.90', 3, '80,000', '100,000'))
    expectDots([
      [60, 132],
      [186, 102],
      [312, 12],
    ])
    expect(axisAt('100,000', 'y')).toBeLessThan(axisAt('80,000', 'y'))
    expect(axisAt('2021-12', 'x')).toBeLessThan(axisAt('2026-12', 'x'))
  })

  it('006/FR-012: 거래가 처음 달과 마지막 달에 없어도 가로축은 5년 전 달부터 이번 달까지 그대로다', async () => {
    server({ trend: () => trendOf(deal('2022-12-10', 100000), deal('2025-12-10', 80000)) })
    await openDetail()
    await findTrend(trendLabel('59.90', 2, '80,000', '100,000'))
    // 60개월 가운데 12번째와 48번째 달
    expectDots([
      [110.4, 12],
      [261.6, 132],
    ])
    expect(axisTexts()).toEqual(['100,000', '2021-12', '2026-12', '80,000'])
  })

  it('006/US3-2, 006/FR-012, 006/FR-013: 면적을 바꾸면 새 면적의 응답 전에 추이 자리가 비고, 추이와 실거래를 모두 새 면적으로 요청해 새 그래프와 목록이 보인다', async () => {
    server({ trend: (area) => (area === '59.9' ? trendOf(deal('2024-06-03', 68000)) : trendOf(deal('2025-02-11', 92000, 2))) })
    await openDetail()
    await findTrend(trendLabel('59.90', 1, '68,000', '68,000'))

    const hold = holdNext('GET', TREND_PATH)
    choose('84.97')
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    expect(trendBox().childNodes).toHaveLength(0)
    screen.getByText(AXIS_NOTE)
    screen.getByText(EXCLUDED_NOTE)
    expect(trendQueries()).toEqual([{ area: '59.9' }, { area: '84.97' }])
    expect(tradeQueries()).toEqual([
      { area: '59.9', limit: '20' },
      { area: '84.97', limit: '20' },
    ])

    act(() => hold.release())
    await findTrend(trendLabel('84.97', 2, '92,000', '92,000'))
    expect(screen.getAllByRole('img')).toHaveLength(1)
    expect(shownRows()).toEqual(rowsOf(31, 20, '84.97'))
  })

  it('006/US3-2, 006/FR-013: 새 면적으로 처음 그린 화면부터 앞 면적의 그래프가 없다', async () => {
    server({ trend: (area) => (area === '59.9' ? trendOf(deal('2024-06-03', 68000)) : trendOf(deal('2025-02-11', 92000))) })
    const old = trendLabel('59.90', 1, '68,000', '68,000')
    const next = trendLabel('84.97', 1, '92,000', '92,000')
    // 커밋마다 그때의 화면을 남긴다. effect로 뒤늦게 비우면 새 면적과 앞 그래프가 함께 있는 기록이 생긴다
    const frames: { area: string | undefined; graph: string | null | undefined }[] = []
    const record = () =>
      frames.push({
        area: document.querySelector<HTMLSelectElement>('#area')?.value,
        graph: document.querySelector('.trend [role="img"]')?.getAttribute('aria-label'),
      })
    window.history.replaceState(null, '', PAGE)
    render(
      <Profiler id="page" onRender={record}>
        <App />
      </Profiler>,
    )
    await findTrend(old)
    await settle()
    expect(frames.at(-1)).toEqual({ area: '59.9', graph: old })

    choose('84.97')
    await findTrend(next)
    const after = frames.filter((f) => f.area === '84.97')
    expect(after.length).toBeGreaterThan(0)
    // 앞 그래프는 대체 글의 면적만 새 면적으로 바뀐 채 남을 수 있어, 새 면적의 대체 글이 아니면 모두 앞 그래프로 본다
    expect(after.filter((f) => f.graph !== undefined && f.graph !== next)).toEqual([])
  })

  it('006/US3-5, 006/FR-014: 유효한 거래가 없는 면적을 고르면 추이 자리에 안내만 보이고 축 설명과 제외 안내는 그대로다', async () => {
    server({ trend: (area) => (area === '59.9' ? trendOf(deal('2024-06-03', 68000)) : trendOf()) })
    await openDetail()
    await findTrend(trendLabel('59.90', 1, '68,000', '68,000'))
    expect(screen.queryByText(NO_TREND)).toBeNull()

    choose('84.97')
    await screen.findByText(NO_TREND)
    expect(trendBox().textContent).toBe(NO_TREND)
    expectNoTrendGraph()
    screen.getByText(AXIS_NOTE)
    screen.getByText(EXCLUDED_NOTE)
  })

  it('006/US3-6: 거래가 하나뿐이면 점이 가운데 높이에 있고 금액 글자가 하나다', async () => {
    server({ trend: () => trendOf(deal('2024-06-03', 90500)) })
    await openDetail()
    await findTrend(trendLabel('59.90', 1, '90,500', '90,500'))
    expectDots([[186, 72]])
    expect(axisTexts()).toEqual(['2021-12', '2026-12', '90,500'])
  })

  it('006/US3-6: 금액이 모두 같으면 점이 모두 가운데 높이에 있고 금액 글자가 하나다', async () => {
    server({ trend: () => trendOf(deal('2021-12-28', 90500), deal('2024-06-03', 90500), deal('2026-12-01', 90500)) })
    await openDetail()
    await findTrend(trendLabel('59.90', 3, '90,500', '90,500'))
    expectDots([
      [60, 72],
      [186, 72],
      [312, 72],
    ])
    expect(axisTexts()).toEqual(['2021-12', '2026-12', '90,500'])
  })

  /** 첫 면적의 추이만 500이다. 안내는 추이 자리에만 있고 거래 목록은 그대로다. */
  async function openWithFailedTrend() {
    server({ interest: true, trend: (area) => (area === '59.9' ? serverError : trendOf(deal('2025-02-11', 92000))) })
    await openDetail()
    await within(trendBox()).findByText(RETRY)
    expect(screen.getAllByText(RETRY)).toHaveLength(1)
    expect(trendBox().textContent).toBe(RETRY)
    expectNoTrendGraph()
    screen.getByText(AXIS_NOTE)
    screen.getByText(EXCLUDED_NOTE)
    expect(shownRows()).toEqual(rowsOf(1, 20))
  }

  /** 다른 면적을 고르면 그 추이의 응답이 오기 전에 안내가 사라지고, 오면 그래프가 보인다. */
  async function expectNoticeGoneOnNextArea() {
    within(trendBox()).getByText(RETRY)
    const hold = holdNext('GET', TREND_PATH)
    choose('84.97')
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    expect(screen.queryByText(RETRY)).toBeNull()
    expect(trendBox().childNodes).toHaveLength(0)
    act(() => hold.release())
    await findTrend(trendLabel('84.97', 1, '92,000', '92,000'))
  }

  it('006/US3-7, 006/FR-014: 관심 단지에서 추이만 500이면 추이 자리에만 안내가 보이고 거래와 매물 목록이 그대로이며, 빼기와 임장 후보로 추가가 되고, 다른 면적을 고르면 안내가 사라진다', async () => {
    await openWithFailedTrend()
    expectInterestView()
    press(REMOVE)
    await screen.findByRole('button', { name: ADD })
    await settle()
    expectNotInterestView()
    expect(shownRows()).toEqual(rowsOf(1, 20))
    within(trendBox()).getByText(RETRY)
    press(ADD)
    await screen.findByRole('button', { name: REMOVE })
    await settle()
    expectInterestView()
    expect(shownRows()).toEqual(rowsOf(1, 20))
    await expectNoticeGoneOnNextArea()
  })

  it('006/US3-8, 006/FR-012: 관심 단지가 아닌 단지에도 추이가 보이고, 더 보기와 추가, 빼기로 추이를 다시 요청하지 않는다', async () => {
    server({ trend: () => trendOf(deal('2024-06-03', 68000)) })
    const label = trendLabel('59.90', 1, '68,000', '68,000')
    await openDetail()
    expectNotInterestView()
    await findTrend(label)

    press(MORE)
    await screen.findByText(rowsOf(25, 1)[0])
    press(ADD)
    await screen.findByRole('button', { name: REMOVE })
    await settle()
    press(REMOVE)
    await screen.findByRole('button', { name: ADD })
    await settle()
    screen.getByRole('img', { name: label })
    expect(trendQueries()).toEqual([{ area: '59.9' }])
  })

  it('006/FR-012: 전용면적 구분이 없는 단지에는 추이 절, 면적 선택, 두 문구, 추이 요청이 없고 거래 없음 안내만 있다', async () => {
    server({ areas: [] })
    openPage(PAGE)
    await screen.findByText(NO_TRADES)
    await settle()
    screen.getByRole('heading', { name: TRADES })
    expect(screen.queryByRole('heading', { name: TREND })).toBeNull()
    expect(document.querySelectorAll('.trend')).toHaveLength(0)
    expect(screen.queryByRole('combobox')).toBeNull()
    for (const text of [AXIS_NOTE, EXCLUDED_NOTE, NO_TREND]) expect(screen.queryByText(text)).toBeNull()
    expect(callsOf(api, 'GET', TREND_PATH)).toEqual([])
  })
})

describe('관심 단지 여부, 추가, 빼기(US2-6, US2-7, US2-9)', () => {
  it('US2-6, FR-008: 관심 단지가 아니면 추가 버튼이 보이고 매물 목록과 등록 버튼, 남은 매물 안내가 없다', async () => {
    server()
    await openDetail()
    expectNotInterestView()
    expect(screen.queryByText(REMAINING)).toBeNull()
    expect(screen.queryByText(REMOVED_NOTICE)).toBeNull()
  })

  it('US2-6, FR-008: 남은 매물이 있으면 그 수를 담은 안내가 보인다', async () => {
    server({ remaining: 2 })
    await openDetail()
    screen.getByText('등록한 매물 2건이 남아 있습니다. 임장 후보로 다시 추가하면 보입니다.')
    expectNotInterestView()
  })

  /** 안내가 보이는 상태에서 다시 추가하면 관심 단지의 모습이 되고 두 안내가 모두 없다(expectInterestView의 REMAINING). */
  async function expectNoticeGoneAfterAdd() {
    press(ADD)
    await screen.findByRole('button', { name: REMOVE })
    await settle()
    expectInterestView()
  }

  it('007/US4-4 007/FR-018: 남은 임장 기록이 있으면 매물 수와 기록 수를 함께 담은 안내가 보이고, 다시 추가해 관심 단지가 되면 없다', async () => {
    server({ remaining: 2, remainingLogs: 3 })
    await openDetail()
    screen.getByText('등록한 매물 2건과 임장 기록 3개가 남아 있습니다. 임장 후보로 다시 추가하면 보입니다.')
    expect(screen.getAllByText(REMAINING)).toHaveLength(1)
    await expectNoticeGoneAfterAdd()
  })

  it('007/US4-4 007/FR-018: 남은 임장 기록이 1개여도 매물 수와 기록 수를 함께 담은 안내가 보인다', async () => {
    server({ remaining: 2, remainingLogs: 1 })
    await openDetail()
    screen.getByText('등록한 매물 2건과 임장 기록 1개가 남아 있습니다. 임장 후보로 다시 추가하면 보입니다.')
  })

  it('007/US4-4 007/FR-018: 남은 임장 기록이 0개면 매물 수만 담은 안내가 보이고 임장 기록이라는 글자가 없으며, 다시 추가해 관심 단지가 되면 없다', async () => {
    server({ remaining: 2, remainingLogs: 0 })
    await openDetail()
    screen.getByText('등록한 매물 2건이 남아 있습니다. 임장 후보로 다시 추가하면 보입니다.')
    expect(document.body.textContent).not.toContain('임장 기록')
    await expectNoticeGoneAfterAdd()
  })

  it('FR-009: 관심 단지이면 빼기, 등록한 매물 절, 매물 없음 문구, 매물 등록 버튼이 보인다', async () => {
    server({ interest: true })
    await openDetail()
    expectInterestView()
  })

  it('US2-7, FR-010: 추가를 누르면 PUT을 한 번 보내고 상세를 다시 읽어 관심 단지의 모습이 된다', async () => {
    server({ remaining: 2 })
    await openDetail()
    expectNotInterestView()

    press(ADD)
    await screen.findByRole('button', { name: REMOVE })
    await settle()
    expectInterestView()
    expect(window.location.pathname).toBe(PAGE)
    expect(callsOf(api, 'PUT', INTEREST_PATH)).toHaveLength(1)
    expect(callsOf(api, 'GET', DETAIL_PATH)).toHaveLength(2)
  })

  it.each([
    { label: '추가', interest: false, button: ADD, after: REMOVE },
    { label: '빼기', interest: true, button: REMOVE, after: ADD },
  ])('US2-7, US2-9: $label 뒤 상세를 다시 읽어도 고른 면적과 그 거래 목록이 그대로다', async ({ interest, button, after }) => {
    server({ interest })
    await openDetail()
    choose('84.97')
    await screen.findByText(rowsOf(31, 1, '84.97')[0])
    await settle()
    const sent = tradeQueries().length

    const reread = holdNext('GET', DETAIL_PATH)
    press(button)
    await waitFor(() => expect(reread.held).toBe(true))
    act(() => reread.release())
    await screen.findByRole('button', { name: after })
    await settle()
    expect(areaSelect().value).toBe('84.97')
    expect(shownRows()).toEqual(rowsOf(31, 20, '84.97'))
    expect(tradeQueries().slice(sent).filter((q) => q.area !== '84.97')).toEqual([])
  })

  it('US2-7, FR-011: 추가에 성공해도 빼기 알림은 보이지 않는다', async () => {
    server()
    await openDetail()
    const reread = holdNext('GET', DETAIL_PATH)
    press(ADD)
    await waitFor(() => expect(reread.held).toBe(true))
    await settle()
    expect(screen.queryByText(REMOVED_NOTICE)).toBeNull()

    act(() => reread.release())
    await screen.findByRole('button', { name: REMOVE })
    await settle()
    expectInterestView()
    expect(screen.queryByText(REMOVED_NOTICE)).toBeNull()
  })

  it('US2-9, FR-011: 빼기는 확인 창 없이 바로 DELETE를 보내고 알림과 관심 단지가 아닌 모습이 된다', async () => {
    server({ interest: true })
    await openDetail()
    expectInterestView()
    expect(screen.queryByText(REMOVED_NOTICE)).toBeNull()

    press(REMOVE)
    await screen.findByRole('button', { name: ADD })
    await settle()
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(screen.getByText(REMOVED_NOTICE).closest('[role="status"]')).not.toBeNull()
    expectNotInterestView()
    expect(window.location.pathname).toBe(PAGE)
    expect(callsOf(api, 'DELETE', INTEREST_PATH)).toHaveLength(1)
    expect(callsOf(api, 'GET', DETAIL_PATH)).toHaveLength(2)
  })

  it('US2-9, FR-011: 빼기 알림은 잠깐 보이고 사라진다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    server({ interest: true })
    await openDetail()
    press(REMOVE)
    await screen.findByText(REMOVED_NOTICE)

    // 보이는 시간은 문서가 정하지 않아 1분 안에 사라지는지만 본다
    await act(() => vi.advanceTimersByTimeAsync(60_000))
    expect(screen.queryByText(REMOVED_NOTICE)).toBeNull()
    screen.getByRole('button', { name: ADD })
  })
})

describe('오류(US2-13)', () => {
  it.each([
    {
      label: '없는 단지(404)',
      reply: {
        status: 404,
        body: {
          type: 'https://example.com/problems/not-found',
          title: '찾을 수 없습니다',
          status: 404,
          detail: '주소를 확인해 주세요.',
          code: 'NOT_FOUND',
        },
      } as Outcome,
    },
    { label: '500', reply: serverError as Outcome },
    { label: '네트워크 오류', reply: networkError as Outcome },
  ])('상세가 $label 이면 다시 시도 안내가 보이고 단지 내용과 실거래 요청이 없다', async ({ reply }) => {
    server({ detail: reply })
    openPage(PAGE)
    await screen.findByText(RETRY)
    await settle()
    for (const name of [ADD, REMOVE, MORE, CREATE_LISTING]) absent(name)
    expect(screen.queryByText(NO_TRADES)).toBeNull()
    expect(callsOf(api, 'GET', TRADES_PATH)).toEqual([])
  })

  it.each([
    { label: '500', reply: serverError as Outcome },
    { label: '네트워크 오류', reply: networkError as Outcome },
  ])('더 보기가 $label 이면 받은 20건이 남고 안내가 보이며 같은 커서로 다시 누를 수 있다', async ({ reply }) => {
    let failed = false
    server({
      trades: (area, cursor) => {
        if (cursor !== null && !failed) {
          failed = true
          return reply
        }
        return standardTrades(area, cursor)
      },
    })
    await openDetail()
    press(MORE)
    await screen.findByText(RETRY)
    await settle()
    expect(shownRows()).toEqual(rowsOf(1, 20))
    expect((screen.getByRole('button', { name: MORE }) as HTMLButtonElement).disabled).toBe(false)

    press(MORE)
    await screen.findByText(rowsOf(25, 1)[0])
    expect(shownRows()).toEqual(rowsOf(1, 25))
    expect(tradeQueries().map((q) => q.cursor)).toEqual([undefined, CURSOR, CURSOR])
  })
})

describe('이동', () => {
  it('"<"를 누르면 /의 관심 단지 목록이다', async () => {
    server()
    await openDetail()
    press(BACK)
    await screen.findByRole('heading', { name: HOME })
    expect(window.location.pathname).toBe('/')
  })

  it('FR-009: 매물 등록을 누르면 이 단지의 매물 등록 경로가 된다', async () => {
    server({ interest: true })
    await openDetail()
    press(CREATE_LISTING)
    await waitFor(() => expect(window.location.pathname).toBe(`${PAGE}/listings/new`))
    await settle()
    // 매물 등록 화면의 요청은 US3의 몫이다
    api.unmatched.length = 0
  })

  it('004/SC-002: 관심 단지가 없을 때 단지 추가 시트에서 단지 누르기와 추가 누르기 두 번으로 관심 단지가 된다', async () => {
    server({ list: noInterestComplexes })
    openPage('/')
    fireEvent.click(await screen.findByRole('button', { name: '단지 추가' }))
    const sheet = within(await screen.findByRole('dialog', { name: '단지 추가' }))

    fireEvent.click(await sheet.findByText(NAME))
    fireEvent.click(await screen.findByRole('button', { name: ADD }))
    await screen.findByRole('button', { name: REMOVE })
    await settle()
    expectInterestView()
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(window.location.pathname).toBe(PAGE)
    expect(callsOf(api, 'PUT', INTEREST_PATH)).toHaveLength(1)
  })

  it('목록에서 단지를 누르면 단지 상세에 도착해 이름과 거래가 보인다', async () => {
    server()
    openPage('/')
    fireEvent.click(await screen.findByText(NAME))
    await screen.findByText(rowsOf(1, 1)[0])
    expect(window.location.pathname).toBe(PAGE)
    screen.getByRole('heading', { name: NAME })
    screen.getByRole('button', { name: ADD })
  })
})
