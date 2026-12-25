/**
 * 007 T038 US2 임장 기록 수정 화면(007 spec US2-1~US2-5, FR-009, FR-010, research R10~R12)도 이 파일이 본다. 매물 상세의 내 기록 카드의 "수정"이
 * `.../visit-logs/{번호}/edit`를 열고, "기록 저장"이 `PUT /api/v1/household/visit-logs/{번호}`를, "기록 삭제"가 연 확인 창의 "삭제"가 같은 경로의 DELETE를 보낸다.
 * 007 T029 US1 임장 기록 작성 화면과 매물 상세의 "임장 기록" 절(007 spec US1-2~US1-9, US1-11, FR-002, FR-003, FR-007, FR-008, SC-001, research R4, R10~R12).
 * 공개 표면: 매물 상세의 "임장 기록 작성"이 `.../visit-logs/new`를 열고, "기록 저장"이 `POST /api/v1/household/listings/{id}/visit-logs`를 보낸다.
 * 매물 상세는 `GET /api/v1/household/listings/{id}/visit-logs`의 기록을 카드(.visit-log)로 보인다. 006의 호가 이력도 li라 카드는 클래스로 찾는다.
 * 401, 403, 404, 409 COMPLEX_NOT_INTEREST와 화면을 떠난 뒤의 응답은 listing-security.test.tsx가 확인한다.
 * 오늘은 Asia/Seoul 날짜다. 모든 테스트는 Date만 가짜로 두어 UTC 날짜와 한국 날짜가 다른 시각에서 돌고, 대기용 타이머는 진짜다.
 */
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  bodyText,
  button,
  callsOf,
  holdNext,
  is,
  leaveToHome,
  me,
  members,
  mockApi,
  networkError,
  noContent,
  openPage,
  press,
  type Reply,
  serverError,
  settle,
  watchNavigation,
} from './api-mock'
import {
  CHECKLIST_PATH,
  checklistBody,
  complexBody,
  controls,
  DELETE_LOG,
  detailReady,
  EDIT_LOG,
  EDIT_LOG_PAGE,
  EDIT_LOG_TITLE,
  editLogCard,
  field,
  fill,
  ID,
  invalidAt,
  LISTING_ID,
  LISTING_PAGE,
  LISTING_PATH,
  listingBody,
  LOG_DELETE_WARNING,
  LOG_ID,
  LOG_PATH,
  logCards,
  logDialogButton,
  logFormReady,
  LOGS_PATH,
  NEW_LOG_PAGE,
  NOW,
  openAt,
  openLogDialog,
  PAGE,
  PRICE_LINE,
  RETRY,
  SAVE_FAILED,
  SAVE_LOG,
  SCORE,
  SERVER_DETAIL,
  STATUS_PATH,
  statusSelect,
  TODAY,
  TOMORROW,
  visitLogOf,
  WRITE_LOG,
} from './listing-page'

const EDIT_ITEMS = '항목 편집'
const NO_ITEMS = '체크할 항목이 없습니다. 항목 편집에서 추가하세요.'
const LOGS = '임장 기록'
const NO_LOGS = '아직 임장 기록이 없습니다.'
const VISITED_ON_ERROR = '방문일은 오늘이나 그 이전 날짜로 입력해 주세요.'
const EXISTS_ERROR = '같은 방문일의 내 기록이 이미 있습니다. 그 기록을 수정하세요.'
const MEMO_ERROR = '메모는 2,000자 이하로 입력해 주세요.'

const visitLogExists: Reply = {
  status: 409,
  body: {
    type: 'https://example.com/problems/visit-log-exists',
    title: '같은 방문일의 내 기록이 있습니다',
    status: 409,
    detail: SERVER_DETAIL,
    code: 'VISIT_LOG_EXISTS',
  },
}

// 계약(specs/007-visit-log/contracts/openapi.yaml)의 permissionDenied 예시. detail은 화면에 보이지 않아야 한다
const permissionDenied: Reply = {
  status: 403,
  body: {
    type: 'https://example.com/problems/permission-denied',
    title: '할 수 없는 동작입니다',
    status: 403,
    detail: SERVER_DETAIL,
    code: 'PERMISSION_DENIED',
  },
}

type Log = { visitLogId: number; checks: { label: string; checked: boolean }[] }
type Outcome = ReturnType<Parameters<typeof mockApi>[0]>
type Options = {
  /** 저장된 기록. 서버가 주는 순서다. */
  logs?: object[]
  household?: Reply
  /** 기록 작성이 저장 없이 차례로 쓰는 응답. 다 쓰면 저장한다. */
  post?: Outcome[]
  /** 기록 수정이나 삭제가 처음 한 번 바꾸는 것 없이 쓰는 응답 */
  change?: Outcome
  /** 저장된 기록 대신 주는 목록 응답 */
  list?: Outcome
  /** 매물 조회의 본문에서 바꿀 값 */
  listing?: object
  /** 이 경로의 조회는 500이다 */
  broken?: string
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

/**
 * 저장된 기록 목록과 매물 상태를 갖는 서버 흉내. 기록 작성은 본문과 체크리스트로 오늘 작성한 기록을 만들어 목록 앞에 넣는다.
 * LOG_ID 기록의 수정은 값과 저장된 항목의 체크 여부를 본문대로, updatedAt을 오늘로 바꾸고, 삭제는 목록에서 뺀다.
 */
function server({ logs = [], household = members, post = [], change, list, listing, broken }: Options = {}) {
  let saved = logs as Log[]
  let status = listingBody.status
  api = mockApi((call): Outcome => {
    if (is(call, 'POST', LOGS_PATH)) {
      const reply = post.shift()
      if (reply) return reply
      const { checkedItemIds, ...body } = JSON.parse(call.body ?? '') as { checkedItemIds: number[] }
      const at = `${TODAY}T00:30:00+09:00`
      const checks = checklistBody.items.map(({ checklistItemId, label }) => ({ label, checked: checkedItemIds.includes(checklistItemId) }))
      saved = [visitLogOf({ visitLogId: 950, ...body, checks, createdAt: at, updatedAt: at }) as Log, ...saved]
      return { status: 201, body: { visitLogId: 950 } }
    }
    if (call.path === LOG_PATH && change) {
      const reply = change
      change = undefined
      return reply
    }
    if (is(call, 'PUT', LOG_PATH)) {
      const { checkedLabels, ...body } = JSON.parse(call.body ?? '') as { checkedLabels: string[] }
      saved = saved.map((log) => {
        if (log.visitLogId !== LOG_ID) return log
        const checks = log.checks.map(({ label }) => ({ label, checked: checkedLabels.includes(label) }))
        return { ...log, ...body, checks, updatedAt: `${TODAY}T00:30:00+09:00` }
      })
      return noContent
    }
    if (is(call, 'DELETE', LOG_PATH)) {
      saved = saved.filter((log) => log.visitLogId !== LOG_ID)
      return noContent
    }
    if (is(call, 'PUT', STATUS_PATH)) {
      status = (JSON.parse(call.body ?? '') as { status: string }).status
      return noContent
    }
    if (call.method !== 'GET') return undefined
    if (call.path === broken) return serverError
    if (call.path === LOGS_PATH) return list ?? { status: 200, body: { visitLogs: saved } }
    if (call.path === CHECKLIST_PATH) return { status: 200, body: checklistBody }
    if (call.path === LISTING_PATH) return { status: 200, body: { ...listingBody, ...listing, status } }
    if (call.path === '/api/v1/me') return me
    if (call.path === '/api/v1/household') return household
    if (call.path === `/api/v1/complexes/${ID}`) {
      const { dong, ho, exclusiveArea } = listingBody
      return { status: 200, body: { ...complexBody, listings: [{ listingId: LISTING_ID, dong, ho, exclusiveArea, status }] } }
    }
    if (call.path === `/api/v1/complexes/${ID}/trades`) return { status: 200, body: { items: [], nextCursor: null } }
    return undefined
  })
}

const posts = () => callsOf(api, 'POST', LOGS_PATH)
const updates = () => callsOf(api, 'PUT', LOG_PATH).map((call) => JSON.parse(call.body ?? '') as unknown)
const deletes = () => callsOf(api, 'DELETE', LOG_PATH)
const sentBodies = () => posts().map((call) => JSON.parse(call.body ?? '') as unknown)
const checkbox = (name: string) => screen.getByRole('checkbox', { name }) as HTMLInputElement
const values = () => controls().map((c) => (c.type === 'checkbox' ? c.checked : c.value))
/** 요소 안 체크박스의 이름, 체크 여부, 비활성 여부 */
const checksIn = (element: HTMLElement) =>
  (within(element).queryAllByRole('checkbox') as HTMLInputElement[]).map((c) => [c.labels?.[0].textContent, c.checked, c.disabled])

/** 카드의 이름, 문단(점수, 날짜, 메모), 체크 결과, 버튼 */
const cards = () =>
  logCards().map((card) => ({
    name: within(card).getByRole('heading').textContent,
    lines: Array.from(card.querySelectorAll('p'), (p) => p.textContent),
    checks: checksIn(card),
    buttons: within(card).queryAllByRole('button').map((b) => b.textContent),
  }))

/** 방문일, 메모, 점수의 문구. 문구는 입력란 바로 다음에 있고 입력란과 이어져 있어야 한다. */
const errors = () =>
  ['방문일', '메모', SCORE].map((label) => {
    const input = field(label)
    const message = document.getElementById(`${input.id}-error`)
    expect([label, input.getAttribute('aria-invalid'), input.getAttribute('aria-describedby')]).toEqual(
      message ? [label, 'true', message.id] : [label, null, null],
    )
    if (message) expect(input.nextElementSibling).toBe(message)
    return message && message.textContent
  })

async function openForm() {
  openAt(NEW_LOG_PAGE)
  await logFormReady()
}

async function openEdit() {
  openAt(EDIT_LOG_PAGE)
  await logFormReady(EDIT_LOG_TITLE)
}

/** 단지 상세에서 매물 상세를 거쳐 첫 기록의 수정 화면을 연다. */
async function openEditFromComplex() {
  openPage(PAGE)
  fireEvent.click(await screen.findByRole('button', { name: /101동 1203호/ }))
  await detailReady()
  await editLogCard()
}

async function openDetail() {
  openAt(LISTING_PAGE)
  await detailReady()
}

/** 모든 입력란을 처음 값과 다르게 채운다. */
function fillTyped() {
  fill('방문일', '2026-11-30')
  fireEvent.click(checkbox('주차'))
  fireEvent.click(checkbox('채광'))
  fill('메모', '거실이 밝음')
  fill(SCORE, '4')
}
const TYPED_BODY = { visitedOn: '2026-11-30', checkedItemIds: [1, 6], memo: '거실이 밝음', score: 4 }

/** 저장이 끝나 매물 상세에 기록 카드가 하나 보일 때까지 기다린다. */
async function savedToDetail() {
  await detailReady()
  await waitFor(() => expect(logCards()).toHaveLength(1))
  expect(window.location.pathname).toBe(LISTING_PAGE)
}

async function backTo(heading: string, path: string) {
  act(() => window.history.back())
  await screen.findByRole('heading', { name: heading })
  await settle()
  expect(window.location.pathname).toBe(path)
}

/** 구성원 목록의 첫 사람이 내가 아닌 가구 */
function otherFirst() {
  const [mine] = (members.body as { members: object[] }).members
  const other = { ...mine, userId: 2, displayName: '아빠', role: 'member', loginEmail: 'user2@example.com', me: false }
  return { household: { status: 200, body: { members: [other, mine] } } }
}

/** page의 화면을 열 때 path의 조회가 500이면 다시 시도 안내만 보이고 입력란이 없다. */
async function loadFails(path: string, page = NEW_LOG_PAGE) {
  server({ broken: path, logs: [visitLogOf()] })
  openAt(page)
  await screen.findByText(RETRY)
  await settle()
  expect(controls()).toEqual([])
  expect(screen.queryByRole('button', { name: SAVE_LOG })).toBeNull()
  expect(screen.queryByRole('button', { name: DELETE_LOG })).toBeNull()
}

describe('작성 화면(007/US1-2, 007/FR-002)', () => {
  it('007/US1-2 007/FR-002 007/SC-001: 매물 상세에서 버튼을 한 번 누르면 동호수와 작성자, 처음 값이 보이고 매물과 체크리스트만 요청한다', async () => {
    server()
    await openDetail()
    const at = api.calls.length
    press(WRITE_LOG)
    await logFormReady()
    expect(window.location.pathname).toBe(NEW_LOG_PAGE)
    screen.getByText('101동 1203호')
    screen.getByText('작성자: 엄마(나)')
    expect([field('방문일').type, field('방문일').value]).toEqual(['date', TODAY])
    screen.getByRole('heading', { name: '체크리스트' })
    expect(checksIn(document.body)).toEqual([
      ['채광', false, false],
      ['소음', false, false],
      ['주차', false, false],
      ['엘리베이터', false, false],
    ])
    expect([field('메모').tagName, field('메모').value]).toEqual(['TEXTAREA', ''])
    const score = screen.getByRole('combobox', { name: SCORE }) as HTMLSelectElement
    expect(score.value).toBe('')
    expect(Array.from(score.options, (o) => o.value)).toEqual(['', '1', '2', '3', '4', '5'])
    expect(button(SAVE_LOG).form?.noValidate).toBe(true)
    expect(errors()).toEqual([null, null, null])

    const sent = api.calls.slice(at).map((call) => `${call.method} ${call.path}`)
    expect(sent.sort()).toEqual([`GET ${CHECKLIST_PATH}`, `GET ${LISTING_PATH}`])
  })

  it('007/US1-2 007/FR-002: 표시 이름이 없는 사람의 작성자 문단은 "작성자: (나)"다', async () => {
    const [mine] = (members.body as { members: object[] }).members
    server({ household: { status: 200, body: { members: [{ ...mine, displayName: null }] } } })
    await openForm()
    screen.getByText('작성자: (나)')
  })

  it('007/US1-2 007/FR-002: 구성원 목록의 첫 사람이 내가 아니면 작성자 문단은 첫 사람이 아니라 내 표시 이름이다', async () => {
    server(otherFirst())
    await openForm()
    screen.getByText('작성자: 엄마(나)')
  })

  it('007/FR-010: 작성 화면에는 "기록 삭제"가 없다', async () => {
    server()
    await openForm()
    expect(screen.queryByRole('button', { name: DELETE_LOG })).toBeNull()
  })

  it('007/US1-2 007/FR-002: 호가 없는 매물의 동호수 문단은 동만 보인다', async () => {
    server({ listing: { ho: null } })
    await openForm()
    screen.getByText('101동')
    expect(bodyText()).not.toContain('null')
  })

  it('007/FR-002: 주소의 단지 번호가 매물의 단지와 다르면 매물의 단지 번호로 주소를 replace 한다', async () => {
    server()
    openAt(NEW_LOG_PAGE.replace(PAGE, '/complexes/99'))
    await logFormReady()
    expect(window.location.pathname).toBe(NEW_LOG_PAGE)
    await leaveToHome()
  })

  it('007/FR-002: 작성 화면의 "<"를 누르면 단지 상세가 아니라 매물 상세다', async () => {
    server()
    await openForm()
    press('<')
    await detailReady()
    expect(window.location.pathname).toBe(LISTING_PAGE)
  })

  it('007/FR-002 007 research R11: 작성 화면의 매물 조회가 500이면 다시 시도 안내가 보이고 입력란이 없다', () =>
    loadFails(LISTING_PATH))

  it('007/FR-002 007 research R11: 작성 화면의 체크리스트 조회가 500이면 다시 시도 안내가 보이고 입력란이 없다', () =>
    loadFails(CHECKLIST_PATH))
})

describe('저장(007/US1-3, 007/US1-4, 007/FR-007)', () => {
  it('007/US1-3 007/FR-007: 입력한 값을 보내고 매물 상세에 그 기록이 보이며, 뒤로 가면 작성 화면이 아니라 단지 상세다', async () => {
    server()
    openPage(PAGE)
    fireEvent.click(await screen.findByRole('button', { name: /101동 1203호/ }))
    await detailReady()
    press(WRITE_LOG)
    await logFormReady()
    fillTyped()
    fill('메모', '  거실이 밝음\n')
    // 체크했다가 풀면 체크하지 않은 것이다
    fireEvent.click(checkbox('소음'))
    fireEvent.click(checkbox('소음'))
    press(SAVE_LOG)

    await savedToDetail()
    expect(sentBodies()).toStrictEqual([TYPED_BODY])
    expect(cards()).toEqual([
      {
        name: '엄마(나)',
        lines: ['점수 4', '11월 30일 방문, 12월 2일 작성', '메모: 거실이 밝음'],
        checks: [
          ['채광', true, true],
          ['소음', false, true],
          ['주차', true, true],
          ['엘리베이터', false, true],
        ],
        buttons: [EDIT_LOG],
      },
    ])
    await backTo('최근 실거래', PAGE)
  })

  it('007/US1-3 007/FR-007: 주소로 바로 연 작성 화면도 저장하면 매물 상세이고, 뒤로 가면 작성 화면이 아니라 그 앞의 화면이다', async () => {
    server()
    await openForm()
    press(SAVE_LOG)
    await savedToDetail()
    await leaveToHome()
  })

  it('007/US1-4 007/SC-001: 처음 값 그대로 저장 버튼을 한 번 누르면 저장되고, 카드에 점수와 메모 줄이 없고 모든 항목이 체크되지 않았다', async () => {
    server()
    await openDetail()
    press(WRITE_LOG)
    await logFormReady()
    press(SAVE_LOG)

    await savedToDetail()
    expect(sentBodies()).toStrictEqual([{ visitedOn: TODAY, checkedItemIds: [], memo: null, score: null }])
    expect(cards()).toEqual([
      {
        name: '엄마(나)',
        lines: ['12월 2일 방문, 12월 2일 작성'],
        checks: [
          ['채광', false, true],
          ['소음', false, true],
          ['주차', false, true],
          ['엘리베이터', false, true],
        ],
        buttons: [EDIT_LOG],
      },
    ])
  })

  it('007/FR-002: 작성 화면을 연 뒤 한국 시간 0시를 넘겨 저장해도 화면에 보이던 방문일을 보낸다', async () => {
    server()
    await openForm()
    expect(field('방문일').value).toBe(TODAY)
    vi.setSystemTime(new Date(`${TOMORROW}T00:00:00+09:00`))
    press(SAVE_LOG)
    await savedToDetail()
    expect(sentBodies()).toStrictEqual([{ visitedOn: TODAY, checkedItemIds: [], memo: null, score: null }])
  })
})

describe('저장 전 확인(007/US1-5, 007/FR-003)', () => {
  it('007/US1-5 007/FR-003: 내일 방문일과 2,001자 메모는 저마다의 문구가 보이고 요청 없이 값이 남으며, 오늘과 2,000자로 고쳐 저장하면 요청이 하나 나간다', async () => {
    server()
    await openForm()
    fillTyped()
    // 이모지는 코드 포인트 하나, UTF-16 둘이다
    const longest = `${'가'.repeat(1999)}😀`
    fill('방문일', TOMORROW)
    fill('메모', `${longest}가`)
    const typed = values()
    press(SAVE_LOG)
    await screen.findByText(VISITED_ON_ERROR)
    await settle()
    expect(errors()).toEqual([VISITED_ON_ERROR, MEMO_ERROR, null])
    expect(values()).toEqual(typed)
    expect(posts()).toEqual([])

    fill('방문일', TODAY)
    fill('메모', longest)
    press(SAVE_LOG)
    await savedToDetail()
    expect(sentBodies()).toStrictEqual([{ ...TYPED_BODY, visitedOn: TODAY, memo: longest }])
  })

  it('007/US1-5 007/FR-003: 방문일이 비어 있으면 그 아래에 문구가 보이고 요청 없이 값이 남는다', async () => {
    server()
    await openForm()
    fillTyped()
    fill('방문일', '')
    const typed = values()
    press(SAVE_LOG)
    await screen.findByText(VISITED_ON_ERROR)
    await settle()
    expect(errors()).toEqual([VISITED_ON_ERROR, null, null])
    expect(values()).toEqual(typed)
    expect(posts()).toEqual([])
  })

  it('007/US1-5 007/FR-003: 저장할 수 없는 글자가 든 메모는 2,001자와 같은 문구가 보이고 요청 없이 값이 남는다', async () => {
    server()
    await openForm()
    fillTyped()
    const unstorable = '거실\ud83d'
    fill('메모', unstorable)
    expect(field('메모').value).toBe(unstorable)
    const typed = values()
    press(SAVE_LOG)
    await screen.findByText(MEMO_ERROR)
    await settle()
    expect(errors()).toEqual([null, MEMO_ERROR, null])
    expect(values()).toEqual(typed)
    expect(posts()).toEqual([])
  })
})

describe('저장 실패(007/US1-5, 007/US1-6, 007/US1-11, 007/FR-007)', () => {
  /** 값을 채워 저장하고 문구가 보일 때까지 기다린다. 작성 화면에 값이 그대로 남고 서버의 detail은 보이지 않는다. */
  async function saveFails(reply: Outcome, message: string) {
    server({ post: [reply] })
    await openForm()
    fillTyped()
    const typed = values()
    press(SAVE_LOG)
    await screen.findByText(message)
    await settle()
    expect(posts()).toHaveLength(1)
    expect(values()).toEqual(typed)
    expect(bodyText()).not.toContain(SERVER_DETAIL)
    expect(window.location.pathname).toBe(NEW_LOG_PAGE)
  }

  it('007/US1-5 007/FR-003: 서버 400의 pointer가 메모면 메모 아래에 화면의 문구가 보이고 값이 남는다', async () => {
    await saveFails(invalidAt('#/memo'), MEMO_ERROR)
    expect(errors()).toEqual([null, MEMO_ERROR, null])
    for (const text of [RETRY, SAVE_FAILED]) expect(bodyText()).not.toContain(text)
  })

  it('007/US1-5 007/FR-003: 서버 400의 pointer가 입력란이 아니면 다시 시도 안내가 보이고 값이 남는다', async () => {
    await saveFails(invalidAt('#/checkedItemIds'), RETRY)
    expect(errors()).toEqual([null, null, null])
    expect(bodyText()).not.toContain(SAVE_FAILED)
  })

  it('007/US1-5 007/FR-003: 서버 400의 pointer가 점수면 점수 아래에 화면의 문구가 보이고 값이 남는다', async () => {
    const message = '점수는 1에서 5 사이여야 합니다.'
    await saveFails(invalidAt('#/score'), message)
    expect(errors()).toEqual([null, null, message])
    for (const text of [RETRY, SAVE_FAILED]) expect(bodyText()).not.toContain(text)
  })

  it('007/US1-6 007/FR-004: 같은 방문일의 내 기록이 있어 409면 방문일 아래에 안내가 보이고 값이 남는다', async () => {
    await saveFails(visitLogExists, EXISTS_ERROR)
    expect(errors()).toEqual([EXISTS_ERROR, null, null])
    for (const text of [RETRY, SAVE_FAILED]) expect(bodyText()).not.toContain(text)
  })

  it('007/US1-11 007/FR-007: 서버 오류면 저장 실패 문구가 보이고 값이 남으며, 다시 누르면 저장된다', async () => {
    await saveFails(serverError, SAVE_FAILED)
    expect(errors()).toEqual([null, null, null])
    press(SAVE_LOG)
    await savedToDetail()
    expect(sentBodies()).toStrictEqual([TYPED_BODY, TYPED_BODY])
  })

  it('007/US1-11 007/FR-007: 네트워크가 끊기면 저장 실패 문구가 보이고 값이 남는다', async () => {
    await saveFails(networkError, SAVE_FAILED)
    expect(errors()).toEqual([null, null, null])
  })

  it('007/US1-11 007/FR-007: 응답을 기다리는 동안 저장 버튼은 비활성이고 다시 눌러도 요청이 하나다', async () => {
    server()
    await openForm()
    const hold = holdNext('POST', LOGS_PATH)
    press(SAVE_LOG)
    press(SAVE_LOG)
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    expect(button(SAVE_LOG).disabled).toBe(true)
    expect(posts()).toHaveLength(1)

    act(() => hold.release())
    await savedToDetail()
    expect(posts()).toHaveLength(1)
  })
})

describe('매물 상세의 임장 기록(007/FR-008)', () => {
  /** "임장 기록" 제목 바로 다음 요소 */
  const underTitle = () => screen.getByRole('heading', { name: LOGS }).nextElementSibling
  async function cardsReady(count: number) {
    await openDetail()
    await waitFor(() => expect(logCards()).toHaveLength(count))
  }

  it('007/US1-7 007/US1-8 007/FR-008: 서버가 준 순서대로 이름, 점수, 작성일이나 수정일, 메모, 체크 결과가 보이고 "수정" 버튼은 내 기록에만 있다', async () => {
    // 번호나 내 기록 여부로 다시 정렬하면 순서가 달라지는 응답이다
    server({
      logs: [
        visitLogOf({ visitLogId: 902 }),
        visitLogOf({
          visitLogId: 903,
          mine: false,
          authorDisplayName: '아빠',
          score: 2,
          memo: '주차가 좁음',
          checks: [
            { label: '주차', checked: false },
            { label: '채광', checked: true },
          ],
        }),
        // 작성한 날 다시 수정했다
        visitLogOf({
          visitLogId: 901,
          visitedOn: '2026-10-10',
          createdAt: '2026-10-20T09:30:00+09:00',
          updatedAt: '2026-10-20T21:05:00+09:00',
          checks: [],
        }),
      ],
    })
    await cardsReady(3)
    expect(cards()).toEqual([
      {
        name: '엄마(나)',
        lines: ['점수 4', '10월 18일 방문, 10월 19일 작성', '메모: 거실이 밝고 소음이 적음'],
        checks: [
          ['채광', true, true],
          ['소음', false, true],
          ['주차', true, true],
          ['엘리베이터', false, true],
        ],
        buttons: [EDIT_LOG],
      },
      {
        name: '아빠',
        lines: ['점수 2', '10월 18일 방문, 10월 19일 작성', '메모: 주차가 좁음'],
        checks: [
          ['주차', false, true],
          ['채광', true, true],
        ],
        buttons: [],
      },
      {
        name: '엄마(나)',
        lines: ['점수 4', '10월 10일 방문, 10월 20일 수정', '메모: 거실이 밝고 소음이 적음'],
        checks: [],
        buttons: [EDIT_LOG],
      },
    ])
  })

  it('007/US1-8 007/FR-008: 기록이 없으면 응답이 온 뒤 "임장 기록" 자리에 없다는 문구만 보인다', async () => {
    server()
    const hold = holdNext('GET', LOGS_PATH)
    await openDetail()
    await waitFor(() => expect(hold.held).toBe(true))
    expect(bodyText()).not.toContain(NO_LOGS)

    act(() => hold.release())
    await screen.findByText(NO_LOGS)
    expect(underTitle()?.textContent).toBe(NO_LOGS)
    expect(logCards()).toEqual([])
  })

  it('007/US1-9 007/FR-008: 메모의 줄바꿈이 한 요소 안에 그대로 있다', async () => {
    server({ logs: [visitLogOf({ memo: '첫 줄\n둘째 줄' })] })
    await cardsReady(1)
    expect(Array.from(document.querySelectorAll('.memo'), (memo) => memo.textContent)).toEqual(['메모: 첫 줄\n둘째 줄'])
  })

  it('007/FR-008: 올해가 아닌 방문일과 작성일에는 저마다 연도가 붙는다', async () => {
    server({
      logs: [
        visitLogOf({ visitLogId: 902, visitedOn: '2025-12-30', createdAt: '2026-01-02T09:30:00+09:00', updatedAt: '2026-01-02T09:30:00+09:00' }),
        visitLogOf({ visitLogId: 901, visitedOn: '2025-10-18', createdAt: '2025-10-19T09:30:00+09:00', updatedAt: '2025-10-19T09:30:00+09:00' }),
      ],
    })
    await cardsReady(2)
    expect(cards().map((card) => card.lines[1])).toEqual([
      '2025년 12월 30일 방문, 1월 2일 작성',
      '2025년 10월 18일 방문, 2025년 10월 19일 작성',
    ])
  })

  it('007/FR-008: 가구를 나간 사람은 "나간 구성원", 이름 없는 구성원은 "이름 없는 구성원", 이름 없는 내 기록은 "(나)"다', async () => {
    server({
      logs: [
        visitLogOf({ visitLogId: 903, authorDisplayName: null }),
        visitLogOf({ visitLogId: 902, mine: false, authorDisplayName: null }),
        visitLogOf({ visitLogId: 901, mine: false, authorLeft: true, authorDisplayName: null }),
      ],
    })
    await cardsReady(3)
    expect(cards().map((card) => [card.name, card.buttons])).toEqual([
      ['(나)', [EDIT_LOG]],
      ['이름 없는 구성원', []],
      ['나간 구성원', []],
    ])
  })

  it('007/FR-008: 기록 목록만 실패하면 "임장 기록" 자리에만 안내가 보이고 매물의 상태를 바꿀 수 있다', async () => {
    server({ list: serverError })
    await openDetail()
    await waitFor(() => expect(underTitle()?.textContent).toBe(RETRY))
    expect(screen.getAllByText(RETRY)).toHaveLength(1)
    screen.getByText(PRICE_LINE)

    fireEvent.change(statusSelect(), { target: { value: '보류' } })
    await detailReady('보류')
    await waitFor(() => expect(statusSelect().disabled).toBe(false))
    expect(callsOf(api, 'PUT', STATUS_PATH).map((call) => JSON.parse(call.body ?? '') as unknown)).toEqual([{ status: '보류' }])
    expect(statusSelect().value).toBe('보류')
    expect(underTitle()?.textContent).toBe(RETRY)
  })
})

describe('수정 화면(007/US2-1, 007/US2-2, 007/FR-009)', () => {
  it('007/US2-1 007/FR-009: 내 기록의 "수정"을 누르면 그 기록의 값이 채워져 보이고 "기록 저장"과 "기록 삭제"가 있으며, "항목 편집"이 없고 체크리스트를 요청하지 않는다', async () => {
    // 먼저 온 내 기록의 값은 모두 다르다
    const first = visitLogOf({ visitLogId: 902, visitedOn: '2026-10-25', score: 2, memo: '다른 방문', checks: [{ label: '채광', checked: false }] })
    server({ logs: [first, visitLogOf()] })
    await openDetail()
    await waitFor(() => expect(logCards()).toHaveLength(2))
    const at = api.calls.length
    await editLogCard(1)
    expect(window.location.pathname).toBe(EDIT_LOG_PAGE)
    screen.getByText('101동 1203호')
    screen.getByText('작성자: 엄마(나)')
    expect([field('방문일').value, field('메모').value, field(SCORE).value]).toEqual(['2026-10-18', '거실이 밝고 소음이 적음', '4'])
    expect(checksIn(document.body)).toEqual([
      ['채광', true, false],
      ['소음', false, false],
      ['주차', true, false],
      ['엘리베이터', false, false],
    ])
    expect(screen.queryByRole('heading', { name: WRITE_LOG })).toBeNull()
    expect(screen.queryByRole('button', { name: EDIT_ITEMS })).toBeNull()
    expect(button(SAVE_LOG).compareDocumentPosition(button(DELETE_LOG)) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(button(DELETE_LOG).form).toBeNull()
    expect(screen.queryByRole('dialog')).toBeNull()

    const sent = api.calls.slice(at).map((call) => `${call.method} ${call.path}`)
    expect(sent.sort()).toEqual([`GET ${LISTING_PATH}`, `GET ${LOGS_PATH}`])
  })

  it('007/US2-1 007/FR-009: 구성원 목록의 첫 사람이 내가 아니면 수정 화면의 작성자 문단은 첫 사람이 아니라 내 표시 이름이다', async () => {
    server({ ...otherFirst(), logs: [visitLogOf()] })
    await openEdit()
    screen.getByText('작성자: 엄마(나)')
  })

  it('007/US2-1 007/FR-009: 메모와 점수가 없는 기록은 두 입력란이 비어 있다', async () => {
    server({ logs: [visitLogOf({ memo: null, score: null })] })
    await openEdit()
    expect([field('방문일').value, field('메모').value, field(SCORE).value]).toEqual(['2026-10-18', '', ''])
  })

  it('007/US2-2 007/FR-009: 체크리스트가 지금 가구의 항목이 아니라 저장된 이름과 순서로 보이고, 체크한 항목을 저장된 순서의 이름으로 보낸다', async () => {
    // 이름과 순서가 지금 체크리스트(채광, 소음, 주차, 엘리베이터)와 다르다
    const checks = [
      { label: '주차', checked: false },
      { label: '예전 소음', checked: true },
      { label: '채광', checked: true },
    ]
    server({ logs: [visitLogOf({ checks })] })
    await openEdit()
    expect(checksIn(document.body)).toEqual([
      ['주차', false, false],
      ['예전 소음', true, false],
      ['채광', true, false],
    ])
    fireEvent.click(checkbox('채광'))
    fireEvent.click(checkbox('주차'))
    press(SAVE_LOG)

    await savedToDetail()
    expect(updates()).toStrictEqual([
      { visitedOn: '2026-10-18', checkedLabels: ['주차', '예전 소음'], memo: '거실이 밝고 소음이 적음', score: 4 },
    ])
    expect(cards()[0].checks).toEqual([
      ['주차', true, true],
      ['예전 소음', true, true],
      ['채광', false, true],
    ])
  })

  it('007/FR-009: 저장된 항목이 없는 기록의 수정 화면에는 체크할 항목도 항목을 추가하라는 안내도 없다', async () => {
    server({ logs: [visitLogOf({ checks: [] })] })
    await openEdit()
    expect(field('방문일').value).toBe('2026-10-18')
    expect(checksIn(document.body)).toEqual([])
    expect(bodyText()).not.toContain(NO_ITEMS)
  })

  it('007/FR-009: 수정 주소의 단지 번호가 매물의 단지와 다르면 매물의 단지 번호의 수정 주소로 replace 하고, "<"를 누르면 매물 상세다', async () => {
    server({ logs: [visitLogOf()] })
    openAt(EDIT_LOG_PAGE.replace(PAGE, '/complexes/99'))
    await waitFor(() => expect(window.location.pathname).toBe(EDIT_LOG_PAGE))
    await logFormReady(EDIT_LOG_TITLE)
    expect(window.location.pathname).toBe(EDIT_LOG_PAGE)
    press('<')
    await detailReady()
    expect(window.location.pathname).toBe(LISTING_PAGE)
  })

  it('007/FR-009 007 research R11: 수정 화면의 매물 조회가 500이면 다시 시도 안내가 보이고 입력란이 없다', () =>
    loadFails(LISTING_PATH, EDIT_LOG_PAGE))

  it('007/FR-009 007 research R11: 수정 화면의 기록 목록이 500이면 다시 시도 안내가 보이고 입력란이 없다', () =>
    loadFails(LOGS_PATH, EDIT_LOG_PAGE))
})

describe('수정 저장(007/US2-3, 007/US2-4, 007/FR-009)', () => {
  it('007/US2-3 007/FR-009: 바꾼 값을 보내고 매물 상세에 바뀐 값과 수정한 날이 보이며, 뒤로 가면 수정 화면이 아니라 단지 상세다', async () => {
    server({ logs: [visitLogOf()] })
    await openEditFromComplex()
    fill('방문일', '2026-10-17')
    fireEvent.click(checkbox('소음'))
    fill('메모', '주차장 진입로가 좁음')
    fill(SCORE, '3')
    press(SAVE_LOG)

    await savedToDetail()
    expect(updates()).toStrictEqual([
      { visitedOn: '2026-10-17', checkedLabels: ['채광', '소음', '주차'], memo: '주차장 진입로가 좁음', score: 3 },
    ])
    expect(cards()).toEqual([
      {
        name: '엄마(나)',
        lines: ['점수 3', '10월 17일 방문, 12월 2일 수정', '메모: 주차장 진입로가 좁음'],
        checks: [
          ['채광', true, true],
          ['소음', true, true],
          ['주차', true, true],
          ['엘리베이터', false, true],
        ],
        buttons: [EDIT_LOG],
      },
    ])
    expect(posts()).toEqual([])
    await backTo('최근 실거래', PAGE)
  })

  it('007/US2-3 007/FR-009: 주소로 바로 연 수정 화면에서 메모와 점수를 비워 저장하면 null을 보내고, 매물 상세의 카드에 두 줄이 없으며 뒤로 가면 첫 화면이다', async () => {
    server({ logs: [visitLogOf()] })
    await openEdit()
    fill('메모', '')
    fill(SCORE, '')
    press(SAVE_LOG)

    await savedToDetail()
    expect(updates()).toStrictEqual([{ visitedOn: '2026-10-18', checkedLabels: ['채광', '주차'], memo: null, score: null }])
    expect(cards()[0].lines).toEqual(['10월 18일 방문, 12월 2일 수정'])
    await leaveToHome()
  })

  /** 값을 바꿔 저장하고 문구가 보일 때까지 기다린다. 수정 화면에 값이 그대로 남고 서버의 detail은 보이지 않는다. */
  async function updateFails(change: Outcome, message: string) {
    server({ logs: [visitLogOf()], change })
    await openEdit()
    fillTyped()
    const typed = values()
    press(SAVE_LOG)
    await screen.findByText(message)
    await settle()
    expect(updates()).toHaveLength(1)
    expect(values()).toEqual(typed)
    expect(bodyText()).not.toContain(SERVER_DETAIL)
    expect(window.location.pathname).toBe(EDIT_LOG_PAGE)
  }

  it('007/US2-4 007/FR-004: 바꾼 방문일의 다른 내 기록이 있어 409면 방문일 아래에 안내가 보이고 값이 남는다', async () => {
    await updateFails(visitLogExists, EXISTS_ERROR)
    expect(errors()).toEqual([EXISTS_ERROR, null, null])
    for (const text of [RETRY, SAVE_FAILED]) expect(bodyText()).not.toContain(text)
  })

  it('007/FR-009 007 research R11: 수정이 403 PERMISSION_DENIED면 저장 실패 문구가 보이고 값이 남으며, 다시 누르면 저장된다', async () => {
    await updateFails(permissionDenied, SAVE_FAILED)
    expect(errors()).toEqual([null, null, null])
    press(SAVE_LOG)
    await savedToDetail()
    expect(updates()).toHaveLength(2)
  })
})

describe('기록 삭제(007/US2-5, 007/FR-010)', () => {
  it('007/US2-5 007/FR-010: "기록 삭제"를 누르면 확인 창이 열리고, 취소하면 요청 없이 창만 닫히며 입력한 값이 남는다', async () => {
    server({ logs: [visitLogOf()] })
    await openEdit()
    fillTyped()
    const typed = values()
    await openLogDialog()
    const dialog = screen.getByRole('dialog', { name: DELETE_LOG })
    expect(dialog.getAttribute('aria-modal')).toBe('true')
    within(dialog).getByText(LOG_DELETE_WARNING)
    expect(within(dialog).getAllByRole('button').map((b) => b.textContent)).toEqual(['삭제', '취소'])

    fireEvent.click(logDialogButton('취소'))
    await settle()
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(deletes()).toEqual([])
    expect(values()).toEqual(typed)
    expect(window.location.pathname).toBe(EDIT_LOG_PAGE)
  })

  it('007/US2-5 007/FR-010: 삭제는 요청 하나이고 응답 전 두 버튼이 비활성이며, 204 뒤 그 기록만 없는 매물 상세이고 뒤로 가면 단지 상세다', async () => {
    server({ logs: [visitLogOf(), visitLogOf({ visitLogId: 902, visitedOn: '2026-10-10' })] })
    await openEditFromComplex()
    await openLogDialog()
    const hold = holdNext('DELETE', LOG_PATH)
    const disabled = () => [logDialogButton('삭제').disabled, logDialogButton('취소').disabled]
    expect(disabled()).toEqual([false, false])
    fireEvent.click(logDialogButton('삭제'))
    fireEvent.click(logDialogButton('삭제'))
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    expect(disabled()).toEqual([true, true])
    expect(deletes()).toHaveLength(1)
    expect(window.location.pathname).toBe(EDIT_LOG_PAGE)

    act(() => hold.release())
    await savedToDetail()
    expect(cards()[0].lines[1]).toBe('10월 10일 방문, 10월 19일 작성')
    // 재인증 없이 변경 요청은 DELETE 하나다
    expect(api.calls.filter((call) => call.method !== 'GET')).toHaveLength(1)
    await backTo('최근 실거래', PAGE)
  })

  it('007/US2-5 007/FR-010: 주소로 바로 연 수정 화면에서 삭제해도 매물 상세이고, 뒤로 가면 수정 화면이 아니라 첫 화면이다', async () => {
    server({ logs: [visitLogOf()] })
    await openEdit()
    await openLogDialog()
    fireEvent.click(logDialogButton('삭제'))
    await detailReady()
    await screen.findByText(NO_LOGS)
    expect(window.location.pathname).toBe(LISTING_PAGE)
    await leaveToHome()
  })

  it('007/FR-010 007 research R11: 삭제가 500이면 확인 창이 닫히고 다시 시도 안내가 보이며 입력한 값이 남는다', async () => {
    server({ logs: [visitLogOf()], change: serverError })
    await openEdit()
    fillTyped()
    const typed = values()
    await openLogDialog()
    fireEvent.click(logDialogButton('삭제'))
    await screen.findByText(RETRY)
    await settle()
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(bodyText()).not.toContain(SAVE_FAILED)
    expect(values()).toEqual(typed)
    expect(deletes()).toHaveLength(1)
    expect(window.location.pathname).toBe(EDIT_LOG_PAGE)
  })
})
