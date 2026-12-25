/**
 * T021 US1 매물 상세의 호가 이력과 호가 추가 시트(006 spec US1-1, US1-3, US1-4, US1-6, US1-12~US1-14, FR-001, FR-002, FR-005, FR-018, research R5, R6, R9).
 * T025 US2 현재 호가와 최근 실거래의 비교(006 spec US2-1, US2-3, US2-5, US2-6, US2-8, FR-005, FR-008~FR-011, SC-002, research R9).
 * 공개 표면: 매물 상세의 "호가 추가"가 role="dialog" 시트를 열고, 시트의 "호가 추가"가 `POST /api/v1/household/listings/{id}/asking-prices`를 보낸다.
 * 201이면 시트를 닫고 `GET /api/v1/household/listings/{id}`로 다시 읽은 값을 보인다.
 * 호가 추가의 401, 403, 404, 409와 화면을 떠난 뒤의 응답은 listing-security.test.tsx가, 입력값의 경계는 listing-form.test.tsx가 확인한다.
 * 오늘은 Asia/Seoul 날짜다. 모든 테스트는 Date만 가짜로 두어 UTC 날짜와 한국 날짜가 다른 시각에서 돌고, 대기용 타이머는 진짜다.
 */
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  bodyText,
  callsOf,
  holdNext,
  is,
  me,
  members,
  mockApi,
  networkError,
  press,
  serverError,
  settle,
  watchNavigation,
} from './api-mock'
import {
  ADD_PRICE,
  complexBody,
  detailReady,
  expectMessages,
  field,
  fill,
  ID,
  invalidAt,
  LISTING_ID,
  LISTING_PAGE,
  LISTING_PATH,
  listingBody,
  openAt,
  openPriceSheet,
  PRICE_LINE,
  priceHistory,
  PRICES_PATH,
  priceSheet,
  RETRY,
  SAVE_FAILED,
  SERVER_DETAIL,
  submitPrice,
} from './listing-page'

const CANCEL = '취소'
const SOURCE = '네이버 부동산'

/** UTC로는 12월 1일, 한국은 12월 2일 */
const NOW = '2026-12-01T15:30:00Z'
const TODAY = '2026-12-02'
const TOMORROW = '2026-12-03'

/** 처음부터 있는 호가(PRICE_LINE)의 이력 줄 */
const FIRST_ROW = ['2026-12-01 92,000', SOURCE]
const ADDED_LINE = `95,000 (${SOURCE}, ${TODAY})`
const ADDED_ROW = [`${TODAY} 95,000`, SOURCE]
const ADDED_BODY = { askingPrice: 95000, priceSource: SOURCE, checkedOn: TODAY }

const COMPARE_TITLE = '같은 단지, 같은 면적의 최근 실거래'
const DIFFERENCE_NOTE = '차이는 호가에서 실거래가를 뺀 값'
const EXCLUDED_NOTE = '해제된 거래는 제외했습니다.'
const NO_TRADES = '같은 면적의 최근 실거래가 없습니다.'
/** spec US2-1의 두 거래 */
const SEPTEMBER = { tradeId: 31, dealDate: '2026-09-12', floor: 12, amount: 92000, sameKeyCount: 1 }
const AUGUST = { tradeId: 32, dealDate: '2026-08-03', floor: 7, amount: 90500, sameKeyCount: 1 }

type Outcome = ReturnType<Parameters<typeof mockApi>[0]>

let navigation: ReturnType<typeof watchNavigation>
let api: ReturnType<typeof mockApi>

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date(NOW))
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

/**
 * 저장된 호가 목록을 갖는 서버 흉내. 호가 추가는 본문의 호가를 확인 날짜, 번호의 내림차순 자리에 넣고, 매물 조회는 요청을 받은 순간의
 * 목록과 그 첫 호가를 현재 호가로, recentTrades를 그대로 준다. 돌려준 post와 read에 응답을 넣으면 다음 호가 추가와 매물 조회가 저장 없이 그 응답을 차례로 쓴다.
 */
function server(saved = priceHistory.askingPrices, recentTrades = priceHistory.recentTrades) {
  let prices = saved
  const next = { post: [] as Outcome[], read: [] as Outcome[] }
  api = mockApi((call): Outcome => {
    if (is(call, 'POST', PRICES_PATH)) {
      const reply = next.post.shift()
      if (reply) return reply
      const body = JSON.parse(call.body ?? '') as typeof ADDED_BODY
      const added = {
        askingPriceId: Math.max(...prices.map((p) => p.askingPriceId)) + 1,
        amount: body.askingPrice,
        source: body.priceSource,
        checkedOn: body.checkedOn,
      }
      prices = [...prices, added].sort(
        (a, b) => b.checkedOn.localeCompare(a.checkedOn) || b.askingPriceId - a.askingPriceId,
      )
      return { status: 201, body: added }
    }
    if (is(call, 'GET', LISTING_PATH)) {
      const [{ amount, source, checkedOn }] = prices
      const body = { ...listingBody, askingPrice: { amount, source, checkedOn }, askingPrices: prices, recentTrades }
      return next.read.shift() ?? { status: 200, body }
    }
    if (is(call, 'GET', '/api/v1/me')) return me
    if (is(call, 'GET', '/api/v1/household')) return members
    if (is(call, 'GET', `/api/v1/complexes/${ID}`)) {
      const { dong, ho, exclusiveArea, status } = listingBody
      return { status: 200, body: { ...complexBody, listings: [{ listingId: LISTING_ID, dong, ho, exclusiveArea, status }] } }
    }
    if (is(call, 'GET', `/api/v1/complexes/${ID}/trades`)) return { status: 200, body: { items: [], nextCursor: null } }
    return undefined
  })
  return next
}

const posts = () => callsOf(api, 'POST', PRICES_PATH)
const sentBodies = () => posts().map((call) => JSON.parse(call.body ?? '') as unknown)
const reads = () => callsOf(api, 'GET', LISTING_PATH)
const sheetValues = () => ['호가(만원)', '호가 출처', '호가 확인 날짜'].map((label) => field(label).value)
const sheetButton = (name: string) => priceSheet().getByRole('button', { name }) as HTMLButtonElement
const buttonsDisabled = () => [sheetButton(ADD_PRICE).disabled, sheetButton(CANCEL).disabled]
const expectSheetClosed = () => expect(screen.queryByRole('dialog')).toBeNull()

async function openDetail() {
  openAt(LISTING_PAGE)
  await detailReady()
}

/** 시트의 세 값을 채운다. 날짜를 넘기지 않으면 처음 값(오늘)과 같다. */
function fillPrice(amount = '95000', source = SOURCE, checkedOn = TODAY) {
  fill('호가(만원)', amount)
  fill('호가 출처', source)
  fill('호가 확인 날짜', checkedOn)
}

/** 시트를 열어 호가를 저장하고 시트가 닫힐 때까지 기다린다. */
async function addPrice(amount?: string, source?: string, checkedOn?: string) {
  await openPriceSheet()
  fillPrice(amount, source, checkedOn)
  submitPrice()
  await waitFor(expectSheetClosed)
}

/** 현재 호가의 줄과 이력의 줄(날짜와 금액, 출처)이 이 순서로 보인다. */
function expectPrices(current: string, rows: string[][]) {
  expect(screen.getByText('현재 호가').nextElementSibling?.textContent).toBe(current)
  expect(screen.getAllByRole('listitem').map((row) => Array.from(row.children, (cell) => cell.textContent))).toEqual(rows)
}

/** 비교 표의 거래 줄(계약일, 층, 금액, 호가와 차이)이 이 순서로 보인다. */
function expectTrades(rows: string[][]) {
  const [head, ...trades] = within(screen.getByRole('table')).getAllByRole('row')
  expect(Array.from(head.children, (cell) => cell.textContent)).toEqual(['계약일', '층', '금액', '호가와 차이'])
  expect(trades.map((row) => Array.from(row.querySelectorAll('td'), (cell) => cell.textContent))).toEqual(rows)
}

describe('호가 이력(006/FR-001)', () => {
  it('006/FR-001: 매물의 모든 호가가 서버가 준 순서대로 확인 날짜, 금액, 저장한 출처로 보인다', async () => {
    // 번호, 금액, 이른 날짜 가운데 무엇으로 다시 정렬해도 순서가 달라지는 응답이다
    server([
      { askingPriceId: 702, amount: 92000, source: SOURCE, checkedOn: '2026-12-01' },
      { askingPriceId: 701, amount: 97000, source: '중개사무소', checkedOn: '2026-12-01' },
      { askingPriceId: 703, amount: 95000, source: 'KB부동산', checkedOn: '2026-11-20' },
    ])
    await openDetail()
    screen.getByRole('heading', { name: '호가와 최근 실거래' })
    screen.getByRole('heading', { name: '호가 이력' })
    expectPrices(PRICE_LINE, [FIRST_ROW, ['2026-12-01 97,000', '중개사무소'], ['2026-11-20 95,000', 'KB부동산']])
  })
})

describe('호가 추가(006/US1-1, 006/FR-005)', () => {
  it('006/US1-1, 006/FR-005: 저장하면 시트가 닫히고, 다시 읽는 동안 앞의 값이 보이다가 다시 읽은 현재 호가와 이력이 보인다', async () => {
    server()
    await openDetail()
    const before = reads().length
    const reread = holdNext('GET', LISTING_PATH)
    await openPriceSheet()
    fillPrice()
    submitPrice()

    await waitFor(() => expect(reread.held).toBe(true))
    await settle()
    expectSheetClosed()
    expectPrices(PRICE_LINE, [FIRST_ROW])

    act(() => reread.release())
    await screen.findByText(ADDED_LINE)
    await settle()
    expectPrices(ADDED_LINE, [ADDED_ROW, FIRST_ROW])
    expect(sentBodies()).toStrictEqual([ADDED_BODY])
    expect(reads()).toHaveLength(before + 1)
    expect(bodyText()).not.toContain(RETRY)
  })

  it('006/US1-4, 006/FR-002, 006/FR-005: 지난 날짜의 호가를 이어 추가하면 앞 조회의 응답이 나중 조회보다 늦게 와도 나중 조회의 값이 남는다', async () => {
    server()
    await openDetail()
    const first = holdNext('GET', LISTING_PATH)
    await addPrice()
    await waitFor(() => expect(first.held).toBe(true))
    await settle()
    expectPrices(PRICE_LINE, [FIRST_ROW])

    await addPrice('94000', '중개사무소', '2026-11-20')
    const rows = [ADDED_ROW, FIRST_ROW, ['2026-11-20 94,000', '중개사무소']]
    await screen.findByText(ADDED_LINE)
    expectPrices(ADDED_LINE, rows)
    expect(sentBodies()).toStrictEqual([ADDED_BODY, { askingPrice: 94000, priceSource: '중개사무소', checkedOn: '2026-11-20' }])

    act(() => first.release())
    await settle()
    expectPrices(ADDED_LINE, rows)
  })

  it('006/FR-005: 연달아 추가하면 앞 조회의 실패가 나중 조회보다 늦게 와도 안내가 보이지 않고 나중 조회의 값이 남는다', async () => {
    const next = server()
    await openDetail()
    next.read.push(serverError)
    const first = holdNext('GET', LISTING_PATH)
    await addPrice()
    await waitFor(() => expect(first.held).toBe(true))

    await addPrice('94000')
    const latest = `94,000 (${SOURCE}, ${TODAY})`
    await screen.findByText(latest)

    act(() => first.release())
    await settle()
    expect(bodyText()).not.toContain(RETRY)
    expectPrices(latest, [[`${TODAY} 94,000`, SOURCE], ADDED_ROW, FIRST_ROW])
  })
})

describe('시트의 처음 값과 취소(006/US1-3, 006/FR-002)', () => {
  it('006/US1-3, 006/FR-002: 시트를 열면 금액과 출처가 비어 있고 날짜는 한국 시간 오늘이며, 취소를 누르면 요청 없이 닫힌다', async () => {
    server()
    await openDetail()
    const before = api.calls.length
    await openPriceSheet()
    expect(sheetValues()).toEqual(['', '', TODAY])

    fireEvent.click(sheetButton(CANCEL))
    await settle()
    expectSheetClosed()
    expect(api.calls.slice(before)).toEqual([])
    expectPrices(PRICE_LINE, [FIRST_ROW])
  })

  it('006/US1-3, 006/FR-002: 값을 넣고 취소한 뒤 다시 열면 처음 값이고 요청이 없다', async () => {
    server()
    await openDetail()
    const before = api.calls.length
    await openPriceSheet()
    fillPrice()
    fill('호가 확인 날짜', '2026-11-20')
    expect(sheetValues()).toEqual(['95000', SOURCE, '2026-11-20'])
    fireEvent.click(sheetButton(CANCEL))
    expectSheetClosed()

    await openPriceSheet()
    await settle()
    expect(sheetValues()).toEqual(['', '', TODAY])
    expect(api.calls.slice(before)).toEqual([])
  })

  it('006/FR-002, 006/FR-018: 저장 실패 문구가 보인 뒤 취소하고 다시 열면 문구가 없고 처음 값이다', async () => {
    const next = server()
    next.post.push(serverError)
    await openDetail()
    await openPriceSheet()
    fillPrice()
    submitPrice()
    await screen.findByText(SAVE_FAILED)
    fireEvent.click(sheetButton(CANCEL))
    expectSheetClosed()

    await openPriceSheet()
    expect(bodyText()).not.toContain(SAVE_FAILED)
    expect(sheetValues()).toEqual(['', '', TODAY])
  })
})

describe('저장 전 확인(006/US1-6, 006/FR-003)', () => {
  it('006/US1-6, 006/FR-003: 셋 다 틀리면 저마다의 입력란 아래에 문구가 보이고 요청 없이 값이 남으며, 고쳐서 저장하면 요청이 하나 나간다', async () => {
    server()
    await openDetail()
    await openPriceSheet()
    fill('호가(만원)', '0')
    fill('호가 확인 날짜', TOMORROW)
    submitPrice()
    await settle()
    expectMessages(['askingPrice', 'priceSource', 'checkedOn'])
    expect(sheetValues()).toEqual(['0', '', TOMORROW])
    expect(posts()).toEqual([])

    fillPrice()
    submitPrice()
    await screen.findByText(ADDED_LINE)
    expectSheetClosed()
    expect(sentBodies()).toStrictEqual([ADDED_BODY])
  })
})

describe('저장 실패(006/US1-12, 006/FR-018)', () => {
  /** 첫 저장이 reply로 끝나 text가 보일 때까지 진행하고, 시트와 입력한 값, 매물 상세가 그대로인지 본다. */
  async function submitAndExpectKept(reply: Outcome, text: string) {
    const next = server()
    next.post.push(reply)
    await openDetail()
    const before = reads().length
    await openPriceSheet()
    fillPrice()
    submitPrice()
    await screen.findByText(text)
    await settle()
    priceSheet().getByText(text)
    expect(sheetValues()).toEqual(['95000', SOURCE, TODAY])
    expect(buttonsDisabled()).toEqual([false, false])
    expect(posts()).toHaveLength(1)
    expect(reads()).toHaveLength(before)
    expect(bodyText()).not.toContain(RETRY)
    expectPrices(PRICE_LINE, [FIRST_ROW])
  }

  /** 같은 값으로 다시 저장하면 시트가 닫히고 추가한 호가가 보인다. */
  async function expectSavedAgain() {
    submitPrice()
    await screen.findByText(ADDED_LINE)
    expectSheetClosed()
    expect(bodyText()).not.toContain(SAVE_FAILED)
    expect(sentBodies()).toStrictEqual([ADDED_BODY, ADDED_BODY])
  }

  it('006/US1-12, 006/FR-018: 서버 오류면 저장 실패 문구가 보이고 값이 남으며 다시 저장할 수 있다', async () => {
    await submitAndExpectKept(serverError, SAVE_FAILED)
    expectMessages([])
    await expectSavedAgain()
  })

  it('006/US1-12, 006/FR-018: 네트워크가 끊기면 저장 실패 문구가 보이고 값이 남으며 다시 저장할 수 있다', async () => {
    await submitAndExpectKept(networkError, SAVE_FAILED)
    expectMessages([])
    await expectSavedAgain()
  })

  it('006/FR-018: 서버 400이 호가 확인 날짜를 가리키면 그 입력란 아래에 그 입력란의 문구만 보이고 값이 남는다', async () => {
    await submitAndExpectKept(invalidAt('#/checkedOn'), '호가 확인 날짜는 오늘이나 그 이전 날짜로 입력해 주세요.')
    expectMessages(['checkedOn'])
    expect(bodyText()).not.toContain(SAVE_FAILED)
    expect(bodyText()).not.toContain(SERVER_DETAIL)
    await expectSavedAgain()
  })

  it('006/FR-018: 서버 400의 pointer가 #이면 저장 실패 문구만 보이고 값이 남는다', async () => {
    await submitAndExpectKept(invalidAt('#'), SAVE_FAILED)
    expectMessages([])
    expect(bodyText()).not.toContain(SERVER_DETAIL)
  })
})

describe('응답을 기다리는 동안(006/US1-13, 006/FR-018)', () => {
  it('006/US1-13, 006/FR-018: 응답 전에는 두 버튼이 비활성이고 다시 눌러도 요청이 하나이며 시트가 열려 있다', async () => {
    server()
    await openDetail()
    await openPriceSheet()
    expect(buttonsDisabled()).toEqual([false, false])
    fillPrice()
    const hold = holdNext('POST', PRICES_PATH)
    submitPrice()
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    expect(buttonsDisabled()).toEqual([true, true])

    submitPrice()
    fireEvent.click(sheetButton(CANCEL))
    await settle()
    priceSheet()
    expect(posts()).toHaveLength(1)

    act(() => hold.release())
    await screen.findByText(ADDED_LINE)
    expectSheetClosed()
    expect(posts()).toHaveLength(1)
  })
})

describe('저장 뒤 다시 읽지 못함(006/US1-14, 006/FR-018, 006/FR-005)', () => {
  /** 호가는 저장되고 그 뒤의 매물 조회가 500인 상태까지 진행한다. */
  async function addWithFailedReread() {
    const next = server(undefined, [SEPTEMBER, AUGUST])
    await openDetail()
    next.read.push(serverError)
    await addPrice()
    await screen.findByText(RETRY)
    await settle()
  }

  it('006/US1-14, 006/FR-018, 006/FR-005: 시트가 닫히고 안내와 앞에 읽은 값이 보이며, 매물 목록에서 다시 열면 추가한 호가가 보인다', async () => {
    await addWithFailedReread()
    expectSheetClosed()
    screen.getByText(RETRY)
    expect(bodyText()).not.toContain(SAVE_FAILED)
    expectPrices(PRICE_LINE, [FIRST_ROW])
    expectTrades([
      ['2026-09-12', '12층', '92,000', '0'],
      ['2026-08-03', '7층', '90,500', '1,500'],
    ])

    press('<')
    fireEvent.click(await screen.findByRole('button', { name: /101동 1203호/ }))
    await screen.findByText(ADDED_LINE)
    await settle()
    expect(window.location.pathname).toBe(LISTING_PAGE)
    expectPrices(ADDED_LINE, [ADDED_ROW, FIRST_ROW])
    expect(bodyText()).not.toContain(RETRY)
    expect(posts()).toHaveLength(1)
  })

  it('006/US1-14, 006/FR-005: 다음 호가 추가가 저장되면 안내가 사라지고 다시 읽은 값이 보인다', async () => {
    await addWithFailedReread()
    screen.getByText(RETRY)

    const reread = holdNext('GET', LISTING_PATH)
    await addPrice('94000')
    await waitFor(() => expect(reread.held).toBe(true))
    await settle()
    expect(bodyText()).not.toContain(RETRY)

    act(() => reread.release())
    const latest = `94,000 (${SOURCE}, ${TODAY})`
    await screen.findByText(latest)
    await settle()
    expectPrices(latest, [[`${TODAY} 94,000`, SOURCE], ADDED_ROW, FIRST_ROW])
    expect(bodyText()).not.toContain(RETRY)
  })
})

describe('현재 호가와 최근 실거래(006/US2, 006/FR-008~FR-011)', () => {
  it('006/US2-1, 006/FR-008, 006/FR-010, 006/SC-002: 매물 상세를 여는 것만으로 현재 호가와 호가 이력 사이에 거래마다 계약일, 층, 금액, 차이가 서버가 준 순서대로 보인다', async () => {
    server([{ askingPriceId: 701, amount: 95000, source: SOURCE, checkedOn: '2026-12-01' }], [SEPTEMBER, AUGUST])
    openAt(LISTING_PAGE)
    const current = await screen.findByText(`95,000 (${SOURCE}, 2026-12-01)`)
    await settle()
    expectTrades([
      ['2026-09-12', '12층', '92,000', '3,000'],
      ['2026-08-03', '7층', '90,500', '4,500'],
    ])
    const inOrder = [
      current,
      screen.getByRole('heading', { name: COMPARE_TITLE }),
      screen.getByRole('table'),
      screen.getByRole('heading', { name: '호가 이력' }),
    ]
    const byDocument = [...inOrder].sort((a, b) => (a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING ? -1 : 1))
    expect(byDocument).toEqual(inOrder)
  })

  it('006/US2-3, 006/FR-008, 006/FR-010: 계약일이 늦은 거래가 먼저 보이고, 실거래 금액이 현재 호가보다 높으면 차이에 빼기 기호가 붙고 같으면 0이다', async () => {
    // 늦은 계약이 금액과 층은 낮고 번호는 커서, 금액이나 층의 내림차순, 번호의 오름차순으로 다시 정렬하면 순서가 달라진다
    server(undefined, [
      { ...SEPTEMBER, tradeId: 32, floor: 7, amount: 92000 },
      { ...AUGUST, tradeId: 31, floor: 12, amount: 93500 },
    ])
    await openDetail()
    expectTrades([
      ['2026-09-12', '7층', '92,000', '0'],
      ['2026-08-03', '12층', '93,500', '-1,500'],
    ])
  })

  it('006/US2-8, 006/FR-008: 건수가 2인 거래에만 금액 뒤에 (2건)이 붙고 건수가 1인 거래에는 붙지 않는다', async () => {
    server(undefined, [{ ...SEPTEMBER, sameKeyCount: 2 }, AUGUST])
    await openDetail()
    expectTrades([
      ['2026-09-12', '12층', '92,000 (2건)', '0'],
      ['2026-08-03', '7층', '90,500', '1,500'],
    ])
  })

  it('006/FR-009, 006/FR-010, 006/FR-011: 비교할 거래가 있으면 차이의 뜻과 제외 안내가 보이고 빈 안내는 없다', async () => {
    server(undefined, [SEPTEMBER])
    await openDetail()
    screen.getByRole('table')
    screen.getByText(DIFFERENCE_NOTE)
    screen.getByText(EXCLUDED_NOTE)
    expect(bodyText()).not.toContain(NO_TRADES)
  })

  it('006/US2-5, 006/FR-009, 006/FR-011: 비교할 거래가 없으면 표와 차이의 뜻 대신 빈 안내가 보이고 제외 안내, 현재 호가, 호가 이력은 보인다', async () => {
    server()
    await openDetail()
    screen.getByRole('heading', { name: COMPARE_TITLE })
    screen.getByText(NO_TRADES)
    screen.getByText(EXCLUDED_NOTE)
    expect(screen.queryByRole('table')).toBeNull()
    expect(bodyText()).not.toContain(DIFFERENCE_NOTE)
    expectPrices(PRICE_LINE, [FIRST_ROW])
  })

  it('006/US2-6, 006/FR-005: 호가를 추가하면 다시 읽는 동안 앞의 차이가 보이다가 모든 차이가 새 현재 호가로 바뀐다', async () => {
    server(undefined, [{ ...SEPTEMBER, amount: 93500 }, AUGUST])
    await openDetail()
    const before = [
      ['2026-09-12', '12층', '93,500', '-1,500'],
      ['2026-08-03', '7층', '90,500', '1,500'],
    ]
    expectTrades(before)
    const reread = holdNext('GET', LISTING_PATH)
    await addPrice()
    await waitFor(() => expect(reread.held).toBe(true))
    await settle()
    expectTrades(before)

    act(() => reread.release())
    await screen.findByText(ADDED_LINE)
    await settle()
    expectTrades([
      ['2026-09-12', '12층', '93,500', '1,500'],
      ['2026-08-03', '7층', '90,500', '4,500'],
    ])
  })

  it('006/US2-6, 006/FR-005: 이른 날짜의 호가를 추가해 현재 호가가 그대로면 이력만 늘고 차이는 그대로다', async () => {
    server(undefined, [SEPTEMBER, AUGUST])
    await openDetail()
    const rows = [
      ['2026-09-12', '12층', '92,000', '0'],
      ['2026-08-03', '7층', '90,500', '1,500'],
    ]
    expectTrades(rows)

    await addPrice('94000', SOURCE, '2026-11-20')
    await waitFor(() => expectPrices(PRICE_LINE, [FIRST_ROW, ['2026-11-20 94,000', SOURCE]]))
    await settle()
    expectTrades(rows)
  })
})
