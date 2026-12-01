/**
 * T046 US3 매물 등록과 매물 상세 화면 시나리오(spec US3-1~US3-5, US2-8, FR-013~FR-016, FR-022, FR-027, research R8, R10, R11).
 * 공개 표면: `/complexes/:complexId/listings/new`는 `GET /api/v1/complexes/{id}`로 채우고 `POST /api/v1/household/listings`로 저장한다.
 * `/complexes/:complexId/listings/:listingId`는 `GET /api/v1/household/listings/{listingId}`를 보낸다.
 * 입력란은 접근성 이름으로 찾고, 입력란 아래 문구는 "문서 순서에서 그 문구 바로 앞의 입력 요소가 그 입력란"인지로 본다.
 * 오늘은 Asia/Seoul 날짜다. 모든 테스트는 Date만 가짜로 두어 UTC 날짜와 한국 날짜가 다른 시각에서 돌고, 대기용 타이머는 진짜다.
 */
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { App } from '../../src/App'
import {
  type ApiCall,
  holdNext,
  me,
  mockApi,
  networkError,
  noHousehold,
  type Reply,
  serverError,
  settle,
  unauthenticated,
  watchNavigation,
} from './api-mock'

const SUBMIT = '매물 등록'
const BACK = '<'
const HOME = '관심 단지'
const TRADES = '최근 실거래'
const LOGIN = 'Google 계정으로 로그인'
const SAVE_FAILED = '저장하지 못했습니다. 다시 시도하세요.'
const RETRY = '잠시 후 다시 시도해 주세요.'
const NO_VISIT = '방문 일시 없음'
const NO_LISTINGS = '등록한 매물이 없습니다.'
const SERVER_DETAIL = '서버가 보낸 다른 설명입니다.'
const NO_HOUSEHOLD = '아직 가구가 없습니다.'
const CREATE = '가구 만들기'
const HOUSEHOLD_PATH = '/api/v1/household'
const PRICE_LINE = '92,000 (네이버 부동산, 2026-12-01)'

const MESSAGES = {
  dong: '동은 1자 이상 20자 이하로 입력해 주세요.',
  ho: '호는 20자 이하로 입력해 주세요.',
  exclusiveArea: '전용면적은 1.00부터 999.99까지 입력해 주세요.',
  address: '주소는 1자 이상 100자 이하로 입력해 주세요.',
  visitAt: '방문 일시를 날짜와 시각으로 입력해 주세요.',
  askingPrice: '호가는 1만원부터 9,999,999만원까지 정수로 입력해 주세요.',
  priceSource: '호가 출처를 목록에서 골라 주세요.',
  checkedOn: '호가 확인 날짜는 오늘이나 그 이전 날짜로 입력해 주세요.',
}
type Field = keyof typeof MESSAGES
const FIELDS = Object.keys(MESSAGES) as Field[]
const LABELS: Record<Field, string> = {
  dong: '동',
  ho: '호',
  exclusiveArea: '전용면적',
  address: '주소',
  visitAt: '방문 일시',
  askingPrice: '호가(만원)',
  priceSource: '호가 출처',
  checkedOn: '호가 확인 날짜',
}
const CUSTOM = '직접 입력'

const ID = 11
const NAME = '예시마을 1단지'
const ADDRESS = '예시동 123-4'
const PAGE = `/complexes/${ID}`
const NEW_PAGE = `${PAGE}/listings/new`
const NEW_ID = 501
const NEW_LISTING_PAGE = `${PAGE}/listings/${NEW_ID}`
const DETAIL_PATH = `/api/v1/complexes/${ID}`
const TRADES_PATH = `/api/v1/complexes/${ID}/trades`
const POST_PATH = '/api/v1/household/listings'

/** UTC로는 12월 1일, 한국은 12월 2일 */
const NOW = '2026-12-01T15:30:00Z'
const TODAY = '2026-12-02'
const TOMORROW = '2026-12-03'

type Listing = {
  listingId: number
  dong: string
  ho: string | null
  exclusiveArea: number
  address: string
  visitAt: string | null
  status: string
  askingPrice: { amount: number; source: string; checkedOn: string }
}
const listingOf = (over: Partial<Listing> = {}): Reply => ({
  status: 200,
  body: {
    listingId: NEW_ID,
    complexId: ID,
    complexName: NAME,
    dong: '101동',
    ho: '1203호',
    exclusiveArea: 84.97,
    address: ADDRESS,
    visitAt: '2026-12-06T14:30',
    status: '검토 중',
    version: 0,
    askingPrice: { amount: 92000, source: '네이버 부동산', checkedOn: '2026-12-01' },
    ...over,
  },
})
const created: Reply = { ...listingOf(), status: 201 }

const problem = (status: number, code: string): Reply => ({
  status,
  body: { type: 'https://example.com/problems/test', title: '요청 실패', status, detail: SERVER_DETAIL, code },
})
const notFound = problem(404, 'NOT_FOUND')

const invalidAt = (pointer: string): Reply => ({
  status: 400,
  body: {
    type: 'https://example.com/problems/validation-failed',
    title: '입력값을 확인해 주세요',
    status: 400,
    detail: '입력값 하나를 확인해 주세요.',
    code: 'VALIDATION_FAILED',
    errors: [{ pointer, detail: SERVER_DETAIL }],
  },
})

const twoMembers: Reply = {
  status: 200,
  body: {
    members: [
      { userId: 1, displayName: '엄마', role: 'owner', loginEmail: 'user1@example.com', emailVerified: true, me: true },
      { userId: 2, displayName: '아빠', role: 'member', loginEmail: 'user2@example.com', emailVerified: true, me: false },
    ],
  },
}

type Outcome = ReturnType<Parameters<typeof mockApi>[0]>
type Options = {
  interest?: boolean
  areas?: number[]
  listings?: object[]
  /** POST 응답. 차례로 쓰고 마지막 것을 되풀이한다. */
  post?: Outcome[]
  listing?: Reply
  /** 기본 응답보다 먼저 보는 응답. undefined면 기본 응답이다. */
  route?: (call: ApiCall) => Outcome
}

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

function server({ interest = true, areas = [59.98, 84.9], listings = [], post = [created], listing, route }: Options = {}) {
  let posts = 0
  api = mockApi((call: ApiCall): Outcome => {
    const routed = route?.(call)
    if (routed !== undefined) return routed
    if (call.method === 'POST' && call.path === POST_PATH) return post[Math.min(posts++, post.length - 1)]
    if (call.method !== 'GET') return undefined
    if (call.path === '/api/v1/me') return me
    if (call.path === '/api/v1/household') return twoMembers
    if (call.path === '/api/v1/household/invitations') return { status: 200, body: { invitations: [] } }
    if (call.path === DETAIL_PATH) {
      return {
        status: 200,
        body: {
          complexId: ID,
          name: NAME,
          address: ADDRESS,
          areas,
          interest,
          listings: interest ? listings : null,
          remainingListingCount: 0,
        },
      }
    }
    if (call.path === TRADES_PATH) return { status: 200, body: { items: [], nextCursor: null } }
    const id = /^\/api\/v1\/household\/listings\/(\d+)$/.exec(call.path)?.[1]
    if (id) return listing ?? listingOf({ listingId: Number(id) })
    return undefined
  })
}

function openAt(path: string) {
  window.history.replaceState(null, '', path)
  render(<App />)
}

const callsOf = (method: string, path: string) => api.calls.filter((c) => c.method === method && c.path === path)
const posts = () => callsOf('POST', POST_PATH)
const sentBody = (at = 0) => JSON.parse(posts()[at].body ?? '') as unknown
const bodyText = () => document.body.textContent ?? ''
const press = (name: string) => fireEvent.click(screen.getByRole('button', { name }))
const submitButton = () => screen.getByRole('button', { name: SUBMIT }) as HTMLButtonElement
const field = (label: string) => screen.getByLabelText(label) as HTMLInputElement
const fill = (label: string, value: string) => fireEvent.change(field(label), { target: { value } })
const controls = () => Array.from(document.querySelectorAll<HTMLInputElement>('input, select, textarea'))
const values = () => controls().map((c) => c.value)
const optionsOf = (label: string) =>
  Array.from((screen.getByLabelText(label) as HTMLSelectElement).options, (o) => [o.value, o.textContent])

/** 매물 등록 화면에 단지 상세의 값이 채워질 때까지 기다린다. */
async function formReady() {
  await screen.findByRole('heading', { name: SUBMIT })
  await waitFor(() => expect(field('주소').value).toBe(ADDRESS))
  await settle()
}

async function openForm() {
  openAt(NEW_PAGE)
  await formReady()
}

/** 필수 값 가운데 처음 값이 없는 것만 채운다. */
function fillRequired() {
  fill('동', '101동')
  fill('호', '1203호')
  fill('호가(만원)', '92000')
  fill('호가 출처', '네이버 부동산')
}

const baseBody = {
  complexId: ID,
  dong: '101동',
  ho: '1203호',
  exclusiveArea: 59.98,
  address: ADDRESS,
  visitAt: null,
  askingPrice: 92000,
  priceSource: '네이버 부동산',
  checkedOn: TODAY,
}

/** 모든 입력란을 처음 값과 다르게 채운다. 화면이 다시 만들어지면 값이 달라진다. */
function fillTyped() {
  fill('동', '103동')
  fill('호', '502호')
  fill('전용면적', 'custom')
  fill(CUSTOM, '74.5')
  fill('호가(만원)', '81500')
  fill('호가 출처', '직방')
  fill('호가 확인 날짜', '2026-11-20')
  fill('주소', '예시동 567-8')
  fill('방문 일시', '2026-12-06T14:30')
}

/** 일부만 입력한 datetime-local(값은 빈 문자열, validity.badInput). jsdom은 이 상태를 만들지 못해 validity를 바꿔 둔다. */
function makeVisitPartial() {
  Object.defineProperty(field('방문 일시'), 'validity', {
    configurable: true,
    get: () => ({ badInput: true, valid: false }),
  })
}

/** shown의 문구만 보이고, 각 문구 바로 앞의 입력 요소가 그 입력란이다. */
function expectMessages(shown: Field[]) {
  for (const name of FIELDS) {
    if (!shown.includes(name)) {
      expect(screen.queryByText(MESSAGES[name]), name).toBeNull()
      continue
    }
    const message = screen.getByText(MESSAGES[name])
    const above = controls()
      .filter((c) => c.compareDocumentPosition(message) & Node.DOCUMENT_POSITION_FOLLOWING)
      .at(-1)
    const own: (HTMLElement | null)[] = [screen.getByLabelText(LABELS[name])]
    if (name === 'exclusiveArea') own.push(screen.queryByLabelText(CUSTOM))
    expect(own, name).toContain(above)
  }
}

/** 저장을 누르면 name의 문구만 그 입력란 아래에 보이고, 요청은 없고, 입력값이 남는다. */
async function expectRejected(name: Field) {
  const before = values()
  press(SUBMIT)
  await screen.findByText(MESSAGES[name])
  await settle()
  expectMessages([name])
  expect(posts()).toEqual([])
  expect(values()).toEqual(before)
  expect(window.location.pathname).toBe(NEW_PAGE)
}

/** 저장을 누르면 POST 하나가 정확히 body를 보낸다. */
async function expectSent(body: object) {
  press(SUBMIT)
  await waitFor(() => expect(posts()).toHaveLength(1))
  expect(sentBody()).toStrictEqual(body)
  await waitFor(() => expect(window.location.pathname).toBe(NEW_LISTING_PAGE))
  await settle()
  expect(posts()).toHaveLength(1)
}

describe('매물 등록 화면(US3-1, FR-013)', () => {
  it('US3-1: 단지 상세에서 매물 등록을 누르면 입력란과 처음 값이 보이고 중개사 전화번호 입력란이 없다', async () => {
    server()
    openAt(PAGE)
    fireEvent.click(await screen.findByRole('button', { name: SUBMIT }))
    await formReady()
    expect(window.location.pathname).toBe(NEW_PAGE)
    screen.getByText(NAME)
    screen.getByRole('button', { name: BACK })

    const expected: [string, string, string, string][] = [
      ['동', 'INPUT', 'text', ''],
      ['호', 'INPUT', 'text', ''],
      ['전용면적', 'SELECT', 'select-one', '59.98'],
      ['호가(만원)', 'INPUT', 'text', ''],
      ['호가 출처', 'SELECT', 'select-one', ''],
      ['호가 확인 날짜', 'INPUT', 'date', TODAY],
      ['주소', 'INPUT', 'text', ADDRESS],
      ['방문 일시', 'INPUT', 'datetime-local', ''],
    ]
    for (const [label, tag, type, value] of expected) {
      const element = field(label)
      expect([label, element.tagName, element.type, element.value]).toEqual([label, tag, type, value])
    }
    // 입력 요소는 위 여덟 개뿐이다(중개사 전화번호 입력란 없음, 직접 입력은 아직 없음)
    expect(controls()).toHaveLength(expected.length)
    expect(new Set(expected.map(([label]) => field(label))).size).toBe(expected.length)
    expect(bodyText()).not.toContain('전화번호')
    expect(screen.queryByLabelText(CUSTOM)).toBeNull()

    expect(field('동').placeholder).toBe('예: 101동')
    expect(field('호').placeholder).toBe('예: 1203호')
    expect(field('호가(만원)').inputMode).toBe('numeric')
    expect(optionsOf('전용면적')).toEqual([
      ['59.98', '59.98m2'],
      ['84.9', '84.90m2'],
      ['custom', CUSTOM],
    ])
    expect(optionsOf('호가 출처')).toEqual([
      ['', ''],
      ['네이버 부동산', '네이버 부동산'],
      ['호갱노노', '호갱노노'],
      ['KB부동산', 'KB부동산'],
      ['직방', '직방'],
      ['중개사무소', '중개사무소(방문이나 전화)'],
      ['기타', '기타'],
    ])
    expect(submitButton().type).toBe('submit')
    expect(submitButton().form?.noValidate).toBe(true)
    expect(submitButton().disabled).toBe(false)
    for (const name of FIELDS) expect(screen.queryByText(MESSAGES[name])).toBeNull()
    expect(posts()).toEqual([])
  })

  it('전용면적에서 직접 입력을 고를 때만 직접 입력란이 있고, 목록을 다시 고르면 목록의 면적을 보낸다', async () => {
    server()
    await openForm()
    fillRequired()
    fill('전용면적', 'custom')
    expect([field(CUSTOM).type, field(CUSTOM).inputMode]).toEqual(['text', 'decimal'])
    fill(CUSTOM, '1000')
    fill('전용면적', '84.9')
    expect(screen.queryByLabelText(CUSTOM)).toBeNull()
    await expectSent({ ...baseBody, exclusiveArea: 84.9 })
  })

  it('면적 구분이 없는 단지는 처음부터 직접 입력이고 입력한 면적을 보낸다', async () => {
    server({ areas: [] })
    await openForm()
    expect(field('전용면적').value).toBe('custom')
    expect(optionsOf('전용면적')).toEqual([['custom', CUSTOM]])
    fillRequired()
    fill(CUSTOM, '74.5')
    await expectSent({ ...baseBody, exclusiveArea: 74.5 })
  })

  it('관심 단지가 아닌 단지의 등록 주소를 열면 단지 상세로 바뀌고 뒤로 가기는 등록 화면으로 가지 않는다', async () => {
    server({ interest: false })
    window.history.replaceState(null, '', '/')
    window.history.pushState(null, '', NEW_PAGE)
    render(<App />)
    await screen.findByRole('button', { name: '임장 후보로 추가' })
    await settle()
    expect(window.location.pathname).toBe(PAGE)
    expect(screen.queryByLabelText('동')).toBeNull()

    act(() => window.history.back())
    await screen.findByRole('heading', { name: HOME })
    await settle()
    expect(window.location.pathname).toBe('/')
    expect(posts()).toEqual([])
  })
})

describe('저장과 매물 상세로 이동(US3-2, US3-4)', () => {
  it('US3-2, US3-4: 방문 일시를 비우고 저장하면 null을 보내고 매물 상세가 열리며 뒤로 가면 단지 상세다', async () => {
    server({ listing: listingOf({ visitAt: null }) })
    openAt(PAGE)
    fireEvent.click(await screen.findByRole('button', { name: SUBMIT }))
    await formReady()
    fillRequired()

    press(SUBMIT)
    await screen.findByText('92,000 (네이버 부동산, 2026-12-01)')
    await settle()
    expect(window.location.pathname).toBe(NEW_LISTING_PAGE)
    screen.getByRole('heading', { name: NAME })
    screen.getByText('101동 1203호')
    screen.getByText('검토 중')
    screen.getByText(NO_VISIT)
    expect(posts()).toHaveLength(1)
    expect(posts()[0].search).toBe('')
    expect(sentBody()).toStrictEqual(baseBody)
    expect(callsOf('GET', `${POST_PATH}/${NEW_ID}`)).not.toHaveLength(0)

    act(() => window.history.back())
    await screen.findByRole('heading', { name: TRADES })
    await settle()
    expect(window.location.pathname).toBe(PAGE)
    expect(screen.queryByLabelText('동')).toBeNull()
  })

  it('모든 입력란의 값을 계약의 이름과 타입으로 보낸다', async () => {
    server()
    await openForm()
    fillTyped()
    await expectSent({
      complexId: ID,
      dong: '103동',
      ho: '502호',
      exclusiveArea: 74.5,
      address: '예시동 567-8',
      visitAt: '2026-12-06T14:30',
      askingPrice: 81500,
      priceSource: '직방',
      checkedOn: '2026-11-20',
    })
  })
})

type Edit = [label: string, value: string]
const custom = (value: string): Edit[] => [
  ['전용면적', 'custom'],
  [CUSTOM, value],
]
const long = (n: number, char = '가') => char.repeat(n)

describe('저장 전 확인(US3-3, FR-014, research R8)', () => {
  it.each<{ label: string; name: Field; edits: Edit[] }>([
    { label: '동 빈 값', name: 'dong', edits: [['동', '']] },
    { label: '동 공백만', name: 'dong', edits: [['동', '   ']] },
    { label: '동 21자', name: 'dong', edits: [['동', long(21)]] },
    { label: '호 21자', name: 'ho', edits: [['호', long(21)]] },
    { label: '주소 빈 값', name: 'address', edits: [['주소', '']] },
    { label: '주소 공백만', name: 'address', edits: [['주소', '   ']] },
    { label: '주소 101자', name: 'address', edits: [['주소', long(101)]] },
    { label: '호가 빈 값', name: 'askingPrice', edits: [['호가(만원)', '']] },
    { label: '호가 0', name: 'askingPrice', edits: [['호가(만원)', '0']] },
    { label: '호가 10000000', name: 'askingPrice', edits: [['호가(만원)', '10000000']] },
    { label: '호가 소수', name: 'askingPrice', edits: [['호가(만원)', '92000.5']] },
    { label: '호가 쉼표', name: 'askingPrice', edits: [['호가(만원)', '92,000']] },
    { label: '면적 빈 값', name: 'exclusiveArea', edits: custom('') },
    { label: '면적 999.995', name: 'exclusiveArea', edits: custom('999.995') },
    { label: '면적 0.9949', name: 'exclusiveArea', edits: custom('0.9949') },
    { label: '면적 소수 다섯째 자리', name: 'exclusiveArea', edits: custom('84.97501') },
    { label: '면적 지수 표기', name: 'exclusiveArea', edits: custom('8e1') },
    { label: '호가 출처 미선택', name: 'priceSource', edits: [['호가 출처', '']] },
    { label: '호가 확인 날짜 빈 값', name: 'checkedOn', edits: [['호가 확인 날짜', '']] },
    { label: '호가 확인 날짜 한국 내일', name: 'checkedOn', edits: [['호가 확인 날짜', TOMORROW]] },
  ])('$label: 그 입력란 아래에 문구가 보이고 요청이 없으며 값이 남는다', async ({ name, edits }) => {
    server()
    await openForm()
    fillRequired()
    for (const [label, value] of edits) fill(label, value)
    await expectRejected(name)
  })

  it('호가 확인 날짜의 연도가 다섯 자리면 글자 비교로 오늘 이전이 되지 않고 저장하지 않는다', async () => {
    server()
    await openForm()
    fillRequired()
    fill('호가 확인 날짜', '10000-01-01')
    // jsdom의 date 입력이 이 값을 버리면 빈 값 사례와 같아지므로, 값이 들어갔는지 먼저 본다.
    expect(field('호가 확인 날짜').value).toBe('10000-01-01')
    await expectRejected('checkedOn')
  })

  it('방문 일시를 일부만 입력하면 비움으로 보내지 않고 그 아래에 문구가 보인다', async () => {
    server()
    await openForm()
    fillRequired()
    makeVisitPartial()
    await expectRejected('visitAt')
  })

  it('틀린 입력란마다 문구가 한꺼번에 보이고, 고쳐서 다시 누르면 고친 입력란의 문구만 사라진다', async () => {
    server()
    await openForm()
    fill('호', long(21))
    for (const [label, value] of custom('1000')) fill(label, value)
    fill('호가(만원)', '0')
    fill('호가 확인 날짜', TOMORROW)
    fill('주소', '')
    makeVisitPartial()
    const before = values()

    press(SUBMIT)
    await screen.findByText(MESSAGES.dong)
    await settle()
    expectMessages(FIELDS)
    expect(values()).toEqual(before)
    expect(posts()).toEqual([])

    fill('동', '101동')
    press(SUBMIT)
    await waitFor(() => expect(screen.queryByText(MESSAGES.dong)).toBeNull())
    await settle()
    expectMessages(FIELDS.filter((name) => name !== 'dong'))
    expect(posts()).toEqual([])
  })

  it.each<{ label: string; edits: Edit[]; sent: object }>([
    { label: '동 1자', edits: [['동', '가']], sent: { dong: '가' } },
    { label: '주소 1자', edits: [['주소', '가']], sent: { address: '가' } },
    { label: '동 20자', edits: [['동', long(20)]], sent: { dong: long(20) } },
    { label: '동 코드 포인트 20개(UTF-16 40)', edits: [['동', long(20, '𠮷')]], sent: { dong: long(20, '𠮷') } },
    { label: '동 앞뒤 공백을 뺀 20자', edits: [['동', `  ${long(20)}  `]], sent: { dong: long(20) } },
    { label: '호 빈 값', edits: [['호', '']], sent: { ho: null } },
    { label: '호 공백만', edits: [['호', '   ']], sent: { ho: null } },
    { label: '호 앞뒤 공백을 뺀 20자', edits: [['호', `  ${long(20)}  `]], sent: { ho: long(20) } },
    { label: '주소 100자', edits: [['주소', long(100)]], sent: { address: long(100) } },
    { label: '주소 앞뒤 공백', edits: [['주소', '  예시동 567-8  ']], sent: { address: '예시동 567-8' } },
    { label: '호가 1', edits: [['호가(만원)', '1']], sent: { askingPrice: 1 } },
    { label: '호가 9999999', edits: [['호가(만원)', '9999999']], sent: { askingPrice: 9999999 } },
    { label: '면적 1.00', edits: custom('1.00'), sent: { exclusiveArea: 1 } },
    { label: '면적 0.995', edits: custom('0.995'), sent: { exclusiveArea: 0.995 } },
    { label: '면적 999.99', edits: custom('999.99'), sent: { exclusiveArea: 999.99 } },
    { label: '면적 999.994', edits: custom('999.994'), sent: { exclusiveArea: 999.994 } },
    { label: '면적 59.9832', edits: custom('59.9832'), sent: { exclusiveArea: 59.9832 } },
    { label: '면적 뒤쪽 0은 자릿수에서 제외', edits: custom('84.975000'), sent: { exclusiveArea: 84.975 } },
    { label: '중개사무소', edits: [['호가 출처', '중개사무소']], sent: { priceSource: '중개사무소' } },
    { label: '호가 확인 날짜 한국 오늘', edits: [['호가 확인 날짜', TODAY]], sent: { checkedOn: TODAY } },
    { label: '지난 호가 확인 날짜', edits: [['호가 확인 날짜', '2026-01-31']], sent: { checkedOn: '2026-01-31' } },
    { label: '지난 방문 일시(US3-4)', edits: [['방문 일시', '2026-01-05T09:05']], sent: { visitAt: '2026-01-05T09:05' } },
  ])('경계 안 $label: 계약의 본문 그대로 보낸다', async ({ edits, sent }) => {
    server()
    await openForm()
    fillRequired()
    for (const [label, value] of edits) fill(label, value)
    await expectSent({ ...baseBody, ...sent })
  })

  it.each([
    { now: '2026-12-01T14:59:59Z', today: '2026-12-01', tomorrow: '2026-12-02' },
    { now: '2026-12-01T15:00:00Z', today: '2026-12-02', tomorrow: '2026-12-03' },
    { now: '2026-12-31T15:30:00Z', today: '2027-01-01', tomorrow: '2027-01-02' },
  ])('$now 의 오늘은 한국 날짜 $today 다: 처음 값과 저장 전 확인', async ({ now, today, tomorrow }) => {
    vi.setSystemTime(new Date(now))
    server()
    await openForm()
    expect(field('호가 확인 날짜').value).toBe(today)
    fillRequired()
    fill('호가 확인 날짜', tomorrow)
    await expectRejected('checkedOn')

    fill('호가 확인 날짜', today)
    await expectSent({ ...baseBody, checkedOn: today })
  })
})

/** 모든 입력란을 채운 뒤 저장을 눌러 text가 보일 때까지 기다리고, 입력값이 남았는지 본다. */
async function submitAndExpectKept(text: string) {
  await openForm()
  fillTyped()
  const before = values()
  press(SUBMIT)
  await screen.findByText(text)
  await settle()
  expect(values()).toEqual(before)
  expect(window.location.pathname).toBe(NEW_PAGE)
  expect(posts()).toHaveLength(1)
  expect(submitButton().disabled).toBe(false)
}

describe('저장 실패(US3-3, US3-5, FR-015)', () => {
  it.each(FIELDS)('서버 400의 #/%s 면 그 입력란 아래에 화면이 가진 문구가 보이고 detail은 보이지 않는다', async (name) => {
    server({ post: [invalidAt(`#/${name}`)] })
    await submitAndExpectKept(MESSAGES[name])
    expectMessages([name])
    expect(bodyText()).not.toContain(SERVER_DETAIL)
    expect(screen.queryByText(SAVE_FAILED)).toBeNull()
    expect(screen.queryByText(RETRY)).toBeNull()
  })

  it.each(['#', '#/complexId'])('서버 400의 pointer %s 는 다시 시도 안내다', async (pointer) => {
    server({ post: [invalidAt(pointer)] })
    await submitAndExpectKept(RETRY)
    expectMessages([])
    expect(bodyText()).not.toContain(SERVER_DETAIL)
    expect(screen.queryByText(SAVE_FAILED)).toBeNull()
  })

  it.each([
    { label: '404', reply: notFound as Outcome },
    { label: '500', reply: serverError as Outcome },
    { label: '네트워크 오류', reply: networkError as Outcome },
  ])('US3-5: $label 이면 저장 실패 문구가 보이고 값이 남으며 같은 값으로 다시 저장할 수 있다', async ({ reply }) => {
    server({ post: [reply, created] })
    await submitAndExpectKept(SAVE_FAILED)
    expectMessages([])
    expect(screen.queryByText(RETRY)).toBeNull()

    press(SUBMIT)
    await waitFor(() => expect(window.location.pathname).toBe(NEW_LISTING_PAGE))
    await settle()
    expect(posts()).toHaveLength(2)
    expect(sentBody(1)).toStrictEqual(sentBody(0))
  })

  it('응답을 기다리는 동안 버튼이 비활성이고 두 번 눌러도 요청은 하나다', async () => {
    server()
    await openForm()
    fillRequired()
    const hold = holdNext('POST', POST_PATH)
    press(SUBMIT)
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    expect(submitButton().disabled).toBe(true)
    press(SUBMIT)
    await settle()
    expect(posts()).toHaveLength(1)
    expect(window.location.pathname).toBe(NEW_PAGE)
    expect(screen.queryByText(SAVE_FAILED)).toBeNull()

    act(() => hold.release())
    await waitFor(() => expect(window.location.pathname).toBe(NEW_LISTING_PAGE))
    await settle()
    expect(posts()).toHaveLength(1)
  })

  it('등록의 401이면 로그인 화면이다', async () => {
    server({ post: [unauthenticated] })
    await openForm()
    fillRequired()
    press(SUBMIT)
    await screen.findByRole('link', { name: LOGIN })
    await settle()
    expect(screen.queryByLabelText('동')).toBeNull()
    expect(screen.queryByText(SAVE_FAILED)).toBeNull()
  })

  /** 저장 응답을 붙잡고, 요청이 나간 뒤 "<"로 단지 상세에 간다. */
  async function submitAndLeave() {
    await openForm()
    fillRequired()
    const hold = holdNext('POST', POST_PATH)
    press(SUBMIT)
    await waitFor(() => expect(hold.held).toBe(true))
    press(BACK)
    await screen.findByRole('heading', { name: TRADES })
    await settle()
    expect(window.location.pathname).toBe(PAGE)
    return hold
  }

  it('화면을 떠난 뒤 온 401도 로그인 화면이다', async () => {
    server({ post: [unauthenticated] })
    const hold = await submitAndLeave()
    expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()
    act(() => hold.release())
    await screen.findByRole('link', { name: LOGIN })
  })

  it('화면을 떠난 뒤 온 201은 화면을 바꾸지 않는다', async () => {
    server()
    const hold = await submitAndLeave()

    act(() => hold.release())
    await settle()
    expect(window.location.pathname).toBe(PAGE)
    screen.getByRole('heading', { name: TRADES })
    expect(callsOf('GET', `${POST_PATH}/${NEW_ID}`)).toEqual([])
    expect(posts()).toHaveLength(1)
  })
})

describe('매물 상세(FR-016, FR-027)', () => {
  it.each([
    {
      label: '호와 방문 일시가 있는 매물',
      over: {},
      lines: ['101동 1203호', '84.97m2', '2026-12-06 14:30', '검토 중'],
      absent: [NO_VISIT, '101동'],
    },
    {
      label: '호와 방문 일시가 없는 매물은 동만, "방문 일시 없음"',
      over: { ho: null, visitAt: null, exclusiveArea: 84.9, status: '보류' },
      lines: ['101동', '84.90m2', NO_VISIT, '보류'],
      absent: ['101동 1203호'],
    },
  ])('$label', async ({ over, lines, absent }) => {
    server({ listing: listingOf(over) })
    openAt(NEW_LISTING_PAGE)
    await screen.findByText('92,000 (네이버 부동산, 2026-12-01)')
    await settle()
    screen.getByRole('heading', { name: NAME })
    for (const line of [...lines, '주소', ADDRESS]) screen.getByText(line)
    for (const line of absent) expect(screen.queryByText(line)).toBeNull()
    expect(bodyText()).not.toContain('null')
    expect(callsOf('GET', `${POST_PATH}/${NEW_ID}`)).not.toHaveLength(0)

    press(BACK)
    await screen.findByRole('heading', { name: TRADES })
    expect(window.location.pathname).toBe(PAGE)
  })
})

describe('현재 호가의 출처(FR-016)', () => {
  it('출처는 선택 목록의 화면 이름이 아니라 value 그대로 보인다', async () => {
    server({ listing: listingOf({ askingPrice: { amount: 92000, source: '중개사무소', checkedOn: '2026-12-01' } }) })
    openAt(NEW_LISTING_PAGE)
    await screen.findByText('92,000 (중개사무소, 2026-12-01)')
    expect(bodyText()).not.toContain('방문이나 전화')
  })
})

const isDetailRead = (call: ApiCall) => call.method === 'GET' && call.path === DETAIL_PATH
const isSave = (call: ApiCall) => call.method === 'POST' && call.path === POST_PATH

/**
 * match에 맞는 첫 요청에만 403 NO_HOUSEHOLD로 답한다. gone이면 그때부터 가구 목록 조회도 403이다
 * (가구가 정말 없어진 서버).
 */
function noHouseholdOnce(match: (call: ApiCall) => boolean, gone: boolean) {
  let sent = false
  return (call: ApiCall): Outcome => {
    if (!sent && match(call)) {
      sent = true
      return noHousehold
    }
    return sent && gone && call.method === 'GET' && call.path === HOUSEHOLD_PATH ? noHousehold : undefined
  }
}

type Held = ReturnType<typeof holdNext>

/** 단지 상세 조회가 나가 붙잡힐 때까지 기다린다. */
async function reachDetailRead() {
  const hold = holdNext('GET', DETAIL_PATH)
  openAt(NEW_PAGE)
  await waitFor(() => expect(hold.held).toBe(true))
  return hold
}

/** 저장 요청이 나가 붙잡힐 때까지 기다린다. */
async function reachSave() {
  await openForm()
  fillRequired()
  const hold = holdNext('POST', POST_PATH)
  press(SUBMIT)
  await waitFor(() => expect(hold.held).toBe(true))
  return hold
}

/** 등록 화면의 "<"로 단지 상세에 간 뒤, 단지 상세의 "<"로 관심 단지 목록까지 간다. */
async function leaveToHome() {
  press(BACK)
  await screen.findByRole('button', { name: /^(임장 후보로 추가|관심 단지에서 빼기)$/ })
  await settle()
  expect(window.location.pathname).toBe(PAGE)
  press(BACK)
  await screen.findByRole('heading', { name: HOME })
  await settle()
  expect(window.location.pathname).toBe('/')
}

function expectNoHouseholdHidden() {
  expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()
  expect(screen.queryByRole('button', { name: CREATE })).toBeNull()
  expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()
}

/**
 * 붙잡힌 요청의 403을 풀고, 가구 목록을 한 번 다시 읽는지 본다. 다시 읽는 응답도 붙잡아, 그 응답이 오기 전에는
 * 가구 없음 화면이 아닌지 본 뒤 푼다.
 */
async function releaseAndReread(target: Held) {
  await settle()
  const reads = callsOf('GET', HOUSEHOLD_PATH).length
  const reread = holdNext('GET', HOUSEHOLD_PATH)
  act(() => target.release())
  await waitFor(() => expect(reread.held).toBe(true))
  await settle()
  expect(callsOf('GET', HOUSEHOLD_PATH)).toHaveLength(reads + 1)
  expectNoHouseholdHidden()
  act(() => reread.release())
  await settle()
  expect(callsOf('GET', HOUSEHOLD_PATH)).toHaveLength(reads + 1)
}

const forbiddenTargets = [
  { label: '단지 상세 조회', match: isDetailRead, reach: reachDetailRead, saves: 0 },
  { label: '저장', match: isSave, reach: reachSave, saves: 1 },
]

describe('등록 화면의 403 NO_HOUSEHOLD(research R11)', () => {
  it.each(forbiddenTargets)('$label 의 403 뒤 다시 읽은 목록이 가구 있음이면 가구 없음 화면이 되지 않는다', async (t) => {
    server({ route: noHouseholdOnce(t.match, false) })
    await releaseAndReread(await t.reach())
    expectNoHouseholdHidden()
    expect(posts()).toHaveLength(t.saves)
  })

  it.each(forbiddenTargets)('$label 의 403 뒤 다시 읽은 목록도 403이면 가구 없음 화면이다', async (t) => {
    server({ route: noHouseholdOnce(t.match, true) })
    await releaseAndReread(await t.reach())
    screen.getByText(NO_HOUSEHOLD)
    expect(screen.queryByLabelText('동')).toBeNull()
    expect(posts()).toHaveLength(t.saves)
  })

  it('저장의 403이 첫 화면으로 간 뒤 오면 목록을 다시 읽고 첫 화면을 내리지 않는다', async () => {
    server({ route: noHouseholdOnce(isSave, false) })
    const hold = await reachSave()
    await leaveToHome()
    await releaseAndReread(hold)
    expectNoHouseholdHidden()
    expect(window.location.pathname).toBe('/')
    screen.getByRole('heading', { name: HOME })
    expect(screen.queryByText(SAVE_FAILED)).toBeNull()
  })

  it('저장의 403이 첫 화면으로 간 뒤 오고 다시 읽은 목록도 403이면 가구 없음 화면이다', async () => {
    server({ route: noHouseholdOnce(isSave, true) })
    const hold = await reachSave()
    await leaveToHome()
    await releaseAndReread(hold)
    screen.getByText(NO_HOUSEHOLD)
  })
})

describe('매물 상세의 403 NO_HOUSEHOLD(research R11)', () => {
  it('조회의 403 뒤 다시 읽은 목록도 403이면 가구 없음 화면이다', async () => {
    const isListingRead = (call: ApiCall) => call.method === 'GET' && call.path === `${POST_PATH}/${NEW_ID}`
    server({ route: noHouseholdOnce(isListingRead, true) })
    openAt(NEW_LISTING_PAGE)
    await screen.findByText(NO_HOUSEHOLD)
  })
})

describe('조회 실패', () => {
  const failures = [
    { label: '404', reply: notFound as Outcome },
    { label: '500', reply: serverError as Outcome },
    { label: '네트워크 오류', reply: networkError as Outcome },
  ]

  it.each(failures)('등록 화면의 단지 상세 조회가 $label 이면 다시 시도 안내가 보이고 옮기지 않는다', async ({ reply }) => {
    server({ route: (call) => (isDetailRead(call) ? reply : undefined) })
    openAt(NEW_PAGE)
    await screen.findByText(RETRY)
    await settle()
    screen.getByText(RETRY)
    expect(window.location.pathname).toBe(NEW_PAGE)
    expectNoHouseholdHidden()
    expect(screen.queryByText(SAVE_FAILED)).toBeNull()
    expect(posts()).toEqual([])
  })

  it.each([...failures, { label: '409 COMPLEX_NOT_INTEREST', reply: problem(409, 'COMPLEX_NOT_INTEREST') as Outcome }])(
    '매물 상세의 매물 조회가 $label 이면 다시 시도 안내가 보이고 옮기지 않으며 매물 내용이 없다',
    async ({ reply }) => {
      server({
        route: (call) => (call.method === 'GET' && call.path === `${POST_PATH}/${NEW_ID}` ? reply : undefined),
      })
      openAt(NEW_LISTING_PAGE)
      await screen.findByText(RETRY)
      await settle()
      screen.getByText(RETRY)
      expect(window.location.pathname).toBe(NEW_LISTING_PAGE)
      expectNoHouseholdHidden()
      expect(screen.queryByText(PRICE_LINE)).toBeNull()
      expect(screen.queryByText(NO_VISIT)).toBeNull()
      expect(bodyText()).not.toContain(SERVER_DETAIL)
    },
  )
})

describe('화면을 떠난 뒤 온 단지 상세 응답', () => {
  it('관심 단지가 아니라는 응답이 첫 화면으로 간 뒤 오면 주소와 화면이 바뀌지 않는다', async () => {
    server({ interest: false })
    const hold = await reachDetailRead()
    await leaveToHome()
    const detailReads = callsOf('GET', DETAIL_PATH).length

    act(() => hold.release())
    await settle()
    expect(window.location.pathname).toBe('/')
    screen.getByRole('heading', { name: HOME })
    expect(screen.queryByRole('button', { name: '임장 후보로 추가' })).toBeNull()
    expect(screen.queryByText(RETRY)).toBeNull()
    expect(callsOf('GET', DETAIL_PATH)).toHaveLength(detailReads)
  })

  it('401이 첫 화면으로 간 뒤 와도 로그인 화면이다', async () => {
    let first = true
    server({
      route: (call) => {
        if (!first || !isDetailRead(call)) return undefined
        first = false
        return unauthenticated
      },
    })
    const hold = await reachDetailRead()
    await leaveToHome()
    expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()

    act(() => hold.release())
    await screen.findByRole('link', { name: LOGIN })
    await settle()
    expect(screen.queryByRole('heading', { name: HOME })).toBeNull()
  })
})

describe('단지 상세의 매물 목록(US2-8)', () => {
  const summary = (listingId: number, dong: string, ho: string | null, exclusiveArea: number, status: string) => ({
    listingId,
    dong,
    ho,
    exclusiveArea,
    status,
  })
  // 번호나 동 이름으로 다시 정렬하면 순서가 달라지는 응답이다.
  const listings = [
    summary(7, '102동', null, 84.9, '보류'),
    summary(9, '101동', '1203호', 59.98, '검토 중'),
    summary(3, '103동', '301호', 114, '계약'),
  ]
  const listingButtons = () => screen.queryAllByRole('button').filter((b) => /\d+동/.test(b.textContent ?? ''))

  it.each([
    { at: 0, listingId: 7 },
    { at: 1, listingId: 9 },
    { at: 2, listingId: 3 },
  ])('응답 순서대로 동호수, 면적, 상태가 보이고 $listingId번을 누르면 그 매물 상세가 열린다', async ({ at, listingId }) => {
    server({ listings })
    openAt(PAGE)
    await waitFor(() => expect(listingButtons()).toHaveLength(3))
    await settle()
    const expected = [
      ['102동', '84.90m2', '보류'],
      ['101동 1203호', '59.98m2', '검토 중'],
      ['103동 301호', '114.00m2', '계약'],
    ]
    listingButtons().forEach((button, i) => {
      for (const part of expected[i]) expect(button.textContent).toContain(part)
    })
    expect(listingButtons()[0].textContent).not.toMatch(/호|null/)
    expect(screen.queryByText(NO_LISTINGS)).toBeNull()

    fireEvent.click(listingButtons()[at])
    await screen.findByText('92,000 (네이버 부동산, 2026-12-01)')
    expect(window.location.pathname).toBe(`${PAGE}/listings/${listingId}`)
    expect(callsOf('GET', `${POST_PATH}/${listingId}`)).not.toHaveLength(0)
  })
})

describe('가구 삭제 확인 문구(FR-022)', () => {
  it('삭제 자료 안내에 관심 단지, 매물과 호가 기록이 들어 있다', async () => {
    server()
    openAt('/household/delete')
    await screen.findByText(
      '가구를 삭제하면 가구, 구성원 2명의 연결, 보낸 초대, 관심 단지, 매물과 호가 기록이 삭제되며 되돌릴 수 없습니다.',
    )
  })
})
