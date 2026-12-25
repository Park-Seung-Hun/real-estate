/**
 * 007 T046 US3 체크리스트 편집 화면(007 spec US3-1~US3-9, Edge Cases, FR-013~FR-016, SC-005, research R4, R7, R10~R12).
 * 공개 표면: 작성 화면의 "항목 편집"이 같은 주소의 방문 기록 한 칸으로 편집 화면을 열고, "완료"가 `PUT /api/v1/household/checklist-items`,
 * 충돌 뒤의 "다시 불러오기"가 같은 경로의 GET을 보낸다. 편집은 작성 화면이 읽어 둔 목록과 버전으로 시작한다.
 * 401, 403과 첫 화면으로 떠난 뒤의 응답은 listing-security.test.tsx가 확인한다.
 * 작성 화면의 방문일을 고정된 값으로 채우므로 Date만 가짜로 둔다(visit-log.test.tsx와 같다).
 */
import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react'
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
  press,
  type Reply,
  serverError,
  settle,
  watchNavigation,
} from './api-mock'
import {
  CHECKLIST_PATH,
  checklistBody,
  checklistModified,
  controls,
  DELETED,
  detailReady,
  DONE,
  EDIT_ITEMS,
  field,
  fill,
  invalidAt,
  LABEL_MESSAGE,
  LISTING_PAGE,
  LISTING_PATH,
  listingBody,
  logFormReady,
  LOGS_PATH,
  MODIFIED,
  NEW_LOG_PAGE,
  notFound,
  NOW,
  openAt,
  openEditor,
  RELOAD,
  RETRY,
  SAVE_FAILED,
  SAVE_LOG,
  SCORE,
  SERVER_DETAIL,
  TOO_MANY,
  WRITE_LOG,
} from './listing-page'

const EDITOR = '체크리스트 편집'
const NEW_ITEM = '새 항목'
const ADD_ITEM = '항목 추가'
const NOTICE = '이미 저장한 기록의 체크 결과는 그대로 남습니다'
const SAME_LABEL = '같은 이름의 항목이 있습니다.'
const LABELS = ['채광', '소음', '주차', '엘리베이터']

type Item = { checklistItemId: number; label: string }

let navigation: ReturnType<typeof watchNavigation>
let api: ReturnType<typeof mockApi>
/** 서버에 저장된 체크리스트. 버전은 `v{version}`이다. 다른 구성원의 편집은 {@link othersEdit}이 바꾼다. */
let saved: { version: number; items: Item[] }
/** 이 메서드의 다음 체크리스트 요청이 상태를 바꾸지 않고 한 번 쓰는 응답 */
let next: { GET?: Reply; PUT?: Reply }
/** 매물 조회의 응답 */
let listing: Reply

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

/** 저장된 체크리스트를 갖는 서버 흉내. PUT의 version이 지금 버전과 다르면 409, 같으면 본문의 목록으로 바꾸고 새 항목에 100부터 번호를 주고 버전을 올린다. */
function server(items: Item[] = checklistBody.items) {
  let newId = 100
  saved = { version: 1, items }
  next = {}
  listing = { status: 200, body: listingBody }
  api = mockApi((call): Reply | undefined => {
    if (call.path === CHECKLIST_PATH && (call.method === 'GET' || call.method === 'PUT')) {
      const reply = next[call.method]
      next[call.method] = undefined
      if (reply) return reply
      if (call.method === 'PUT') {
        const body = JSON.parse(call.body ?? '') as { version: string; items: { checklistItemId?: number; label: string }[] }
        if (body.version !== `v${saved.version}`) return checklistModified
        saved = {
          version: saved.version + 1,
          items: body.items.map(({ checklistItemId, label }) => ({ checklistItemId: checklistItemId ?? newId++, label })),
        }
      }
      return { status: 200, body: { version: `v${saved.version}`, items: saved.items } }
    }
    if (is(call, 'POST', LOGS_PATH)) return { status: 201, body: { visitLogId: 950 } }
    if (call.method !== 'GET') return undefined
    if (call.path === LISTING_PATH) return listing
    if (call.path === '/api/v1/me') return me
    if (call.path === '/api/v1/household') return members
    return undefined
  })
}

/** 다른 구성원이 "소음"을 "층간 소음"으로 바꾸고 "주차"를 삭제하고 "놀이터"를 추가해 저장했다. */
function othersEdit() {
  saved = {
    version: saved.version + 1,
    items: [
      { checklistItemId: 1, label: '채광' },
      { checklistItemId: 3, label: '층간 소음' },
      { checklistItemId: 7, label: '엘리베이터' },
      { checklistItemId: 50, label: '놀이터' },
    ],
  }
}
const OTHERS_LABELS = ['채광', '층간 소음', '엘리베이터', '놀이터']

const itemsOf = (count: number): Item[] => Array.from({ length: count }, (_, i) => ({ checklistItemId: i + 1, label: `항목 ${i + 1}` }))
const puts = () => callsOf(api, 'PUT', CHECKLIST_PATH).map((call) => JSON.parse(call.body ?? '') as unknown)
const reads = () => callsOf(api, 'GET', CHECKLIST_PATH)
const isBefore = (a: Element, b: Element) => Boolean(a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING)

/** 편집 화면의 이름 입력란. 화면의 순서대로 1번부터 라벨이 붙어 있어야 한다. */
function nameInputs() {
  const inputs = screen.queryAllByLabelText(/^\d+번 항목 이름$/) as HTMLInputElement[]
  inputs.forEach((input, i) => expect(field(`${i + 1}번 항목 이름`)).toBe(input))
  return inputs
}
const names = () => nameInputs().map((input) => input.value)
const rename = (order: number, value: string) => fill(`${order}번 항목 이름`, value)

/** 항목마다의 문구. 문구는 입력란 바로 다음에 있고 입력란과 이어져 있어야 한다. */
const itemErrors = () =>
  nameInputs().map((input) => {
    const message = document.getElementById(input.getAttribute('aria-describedby') ?? '')
    expect(input.getAttribute('aria-invalid') === 'true').toBe(message !== null)
    if (message) expect(input.nextElementSibling).toBe(message)
    return message && message.textContent
  })

/** 개수 문구가 항목 목록 아래, 새 항목 입력란 위에 보인다. */
function expectTooManyUnderList() {
  const message = screen.getByText(TOO_MANY)
  expect(isBefore(button(`${names().length}번 항목 삭제`), message)).toBe(true)
  expect(isBefore(message, field(NEW_ITEM))).toBe(true)
}

/** 작성 화면의 항목 이름과 체크 여부 */
const checks = () => controls().flatMap((c) => (c.type === 'checkbox' ? [`${c.labels?.[0].textContent} ${c.checked}`] : []))
const unchecked = (labels: string[]) => labels.map((label) => `${label} false`)
/** "소음"과 "주차"를 체크한 처음 목록 */
const TYPED_CHECKS = ['채광 false', '소음 true', '주차 true', '엘리베이터 false']

/** 작성 화면의 방문일, 메모, 점수를 처음 값과 다르게 채우고 "소음"과 "주차"를 체크한다. */
function typeLog() {
  fill('방문일', '2026-11-30')
  fill('메모', '거실이 밝음')
  fill(SCORE, '4')
  fireEvent.click(field('소음'))
  fireEvent.click(field('주차'))
}
const TYPED = { visitedOn: '2026-11-30', memo: '거실이 밝음', score: 4 }

/** 편집 화면이 닫혀 작성 화면만 보이고 {@link typeLog}의 방문일, 메모, 점수가 남아 있다. */
async function expectFormKept() {
  await logFormReady()
  expect(window.location.pathname).toBe(NEW_LOG_PAGE)
  expect(screen.queryByRole('heading', { name: EDITOR })).toBeNull()
  expect(screen.queryByRole('button', { name: DONE })).toBeNull()
  expect([field('방문일').value, field('메모').value, field(SCORE).value]).toEqual([TYPED.visitedOn, TYPED.memo, String(TYPED.score)])
}

/** 다른 오류 문구와 충돌 안내가 없다. */
function expectNoMessages() {
  for (const text of [MODIFIED, RELOAD, RETRY, SAVE_FAILED, SERVER_DETAIL]) expect(bodyText()).not.toContain(text)
}

async function openForm(items?: Item[]) {
  server(items)
  openAt(NEW_LOG_PAGE)
  await logFormReady()
}

/** 작성란을 채운 작성 화면에서 편집 화면을 연다. */
async function openEditorFromTyped() {
  await openForm()
  typeLog()
  await openEditor()
}

const goBack = () => act(() => window.history.back())

/** 이 메서드의 체크리스트 요청을 보내는 버튼을 두 번 누르고 요청 하나가 붙잡힐 때까지 기다린다. "완료"와 "다시 불러오기"가 비활성이다. */
async function pressAndHold(method: 'GET' | 'PUT') {
  const sent = callsOf(api, method, CHECKLIST_PATH).length
  const hold = holdNext(method, CHECKLIST_PATH)
  const name = method === 'GET' ? RELOAD : DONE
  press(name)
  press(name)
  await waitFor(() => expect(hold.held).toBe(true))
  await settle()
  expect(callsOf(api, method, CHECKLIST_PATH)).toHaveLength(sent + 1)
  expect(button(DONE).disabled).toBe(true)
  if (method === 'GET') expect(button(RELOAD).disabled).toBe(true)
  return hold
}

describe('편집 화면(007/US3-1, 007/FR-013)', () => {
  it('007/US3-1 007/FR-013: "항목 편집"을 누르면 다시 조회하지 않고 작성 화면이 읽어 둔 목록이 순서대로 보이며, 정해진 요소가 위에서부터 있고 첫 항목의 올리기와 마지막 항목의 내리기가 비활성이다', async () => {
    await openForm()
    const editItems = button(EDIT_ITEMS)
    expect(isBefore(screen.getByRole('heading', { name: '체크리스트' }), editItems)).toBe(true)
    expect(isBefore(editItems, field('채광'))).toBe(true)
    // 작성 화면을 연 뒤 다른 구성원이 바꿨다. 편집은 읽어 둔 목록으로 시작한다
    othersEdit()
    const at = api.calls.length
    await openEditor()
    expect(api.calls.slice(at)).toEqual([])
    expect(window.location.pathname).toBe(NEW_LOG_PAGE)

    expect(names()).toEqual(LABELS)
    expect(itemErrors()).toEqual([null, null, null, null])
    const buttonsOf = (action: string) => LABELS.map((_, i) => button(`${i + 1}번 항목 ${action}`))
    expect(buttonsOf('올리기').map((b) => [b.textContent, b.disabled])).toEqual([
      ['올리기', true],
      ['올리기', false],
      ['올리기', false],
      ['올리기', false],
    ])
    expect(buttonsOf('내리기').map((b) => [b.textContent, b.disabled])).toEqual([
      ['내리기', false],
      ['내리기', false],
      ['내리기', false],
      ['내리기', true],
    ])
    expect(buttonsOf('삭제').map((b) => [b.textContent, b.disabled])).toEqual(LABELS.map(() => ['삭제', false]))
    expect([field(NEW_ITEM).value, field(NEW_ITEM).placeholder]).toEqual(['', '새 항목 이름'])
    button(ADD_ITEM)
    expect(button(DONE).disabled).toBe(false)

    const order = [
      button('<'),
      screen.getByRole('heading', { name: EDITOR }),
      ...nameInputs(),
      field(NEW_ITEM),
      screen.getByText(NOTICE),
      button(DONE),
    ]
    expect(order.slice(1).map((element, i) => isBefore(order[i], element))).toEqual(order.slice(1).map(() => true))
    expect(screen.queryByText(TOO_MANY)).toBeNull()
    expectNoMessages()
    // 작성란 대신 보인다
    expect(screen.queryByLabelText('방문일')).toBeNull()
    expect(screen.queryByRole('button', { name: SAVE_LOG })).toBeNull()
  })

  it('007/US3-2 007/FR-013: 이름, 순서, 삭제, 추가를 "완료" 때 요청 하나로 보내고, 본문은 받은 version과 화면 순서의 항목이며 새 항목에는 번호가 없고, 작성 화면에 바뀐 항목이 보이며 뒤로 가면 첫 화면이다', async () => {
    await openForm()
    await openEditor()
    rename(2, '  층간 소음 ')
    press('4번 항목 올리기')
    press('1번 항목 내리기')
    expect(names()).toEqual(['  층간 소음 ', '채광', '엘리베이터', '주차'])
    press('2번 항목 삭제')
    fill(NEW_ITEM, ' 놀이터 ')
    press(ADD_ITEM)
    expect(names().map((name) => name.trim())).toEqual(['층간 소음', '엘리베이터', '주차', '놀이터'])
    expect(field(NEW_ITEM).value).toBe('')
    expect([button('1번 항목 올리기').disabled, button('4번 항목 내리기').disabled, button('3번 항목 내리기').disabled]).toEqual([true, true, false])
    expect(puts()).toEqual([])
    press(DONE)

    await logFormReady()
    expect(puts()).toStrictEqual([
      {
        version: 'v1',
        items: [
          { checklistItemId: 3, label: '층간 소음' },
          { checklistItemId: 7, label: '엘리베이터' },
          { checklistItemId: 6, label: '주차' },
          { label: '놀이터' },
        ],
      },
    ])
    expect(checks()).toEqual(unchecked(['층간 소음', '엘리베이터', '주차', '놀이터']))
    expect(screen.queryByRole('button', { name: DONE })).toBeNull()
    expect(reads()).toHaveLength(1)
    await leaveToHome()
  })

  it('007/US3-9 007/FR-013: 항목을 모두 삭제하고 완료하면 작성 화면에 항목이 없다는 문구가 보이고, 체크했던 항목 없이 기록이 저장된다', async () => {
    await openEditorFromTyped()
    for (let i = 0; i < LABELS.length; i++) press('1번 항목 삭제')
    expect(names()).toEqual([])
    press(DONE)

    await expectFormKept()
    expect(puts()).toStrictEqual([{ version: 'v1', items: [] }])
    screen.getByText('체크할 항목이 없습니다. 항목 편집에서 추가하세요.')
    expect(checks()).toEqual([])
    press(SAVE_LOG)
    await detailReady()
    expect(callsOf(api, 'POST', LOGS_PATH).map((call) => JSON.parse(call.body ?? '') as unknown)).toStrictEqual([{ ...TYPED, checkedItemIds: [] }])
  })
})

describe('작성하던 입력의 유지(007/US3-3, 007/US3-4, 007/FR-016, 007/SC-005)', () => {
  it('007/US3-3 007/FR-016 007/SC-005: 이름과 순서를 바꾸고 삭제하고 추가한 뒤 완료하면 방문일, 메모, 점수와 이름을 바꾼 항목의 체크가 남고, 저장 본문의 checkedItemIds에 삭제한 항목의 번호가 없다', async () => {
    await openEditorFromTyped()
    rename(2, '층간 소음')
    press('3번 항목 삭제')
    press('2번 항목 올리기')
    fill(NEW_ITEM, '놀이터')
    press(ADD_ITEM)
    press(DONE)

    await expectFormKept()
    expect(checks()).toEqual(['층간 소음 true', '채광 false', '엘리베이터 false', '놀이터 false'])
    press(SAVE_LOG)
    await detailReady()
    expect(callsOf(api, 'POST', LOGS_PATH).map((call) => JSON.parse(call.body ?? '') as unknown)).toStrictEqual([{ ...TYPED, checkedItemIds: [3] }])
  })

  /** 완료하지 않고 돌아가면 요청이 없고 작성 화면이 편집 전 그대로이며, 다시 연 편집 화면도 처음 목록이다. */
  async function returnsUnsaved(leaveEditor: () => void) {
    await openEditorFromTyped()
    rename(2, '층간 소음')
    press('3번 항목 삭제')
    fill(NEW_ITEM, '놀이터')
    press(ADD_ITEM)
    leaveEditor()

    await expectFormKept()
    expect(checks()).toEqual(TYPED_CHECKS)
    expect(puts()).toEqual([])
    await openEditor()
    expect(names()).toEqual(LABELS)
    leaveEditor()
    await expectFormKept()
    await leaveToHome()
  }

  it('007/US3-4 007/FR-016: 항목을 바꾸고 "<"로 돌아가면 요청 없이 작성 화면의 항목과 입력이 편집 전 그대로이고, 한 번 더 뒤로 가면 첫 화면이다', () =>
    returnsUnsaved(() => press('<')))

  it('007/US3-4 007/FR-016: 항목을 바꾸고 브라우저의 뒤로 가기로 돌아가면 요청 없이 작성 화면의 항목과 입력이 편집 전 그대로이고, 한 번 더 뒤로 가면 첫 화면이다', () =>
    returnsUnsaved(goBack))
})

describe('완료 전 확인(007/US3-5, 007/US3-6, 007/US3-7, 007/FR-013, 007/FR-014)', () => {
  // 이모지는 코드 포인트 하나, UTF-16 둘이다
  const longest = `${'가'.repeat(19)}😀`

  it('007/US3-5 007/FR-014: 빈 이름, 21자, 앞뒤 공백을 빼면 앞 항목과 같은 이름은 저마다 그 항목 아래에 문구가 보이고 요청이 없으며, 20자와 다른 이름으로 고치면 요청이 하나 나간다', async () => {
    await openForm()
    await openEditor()
    rename(1, '  ')
    rename(2, `${longest}가`)
    rename(4, ' 주차 ')
    press(DONE)
    await settle()
    expect(itemErrors()).toEqual([LABEL_MESSAGE, LABEL_MESSAGE, null, SAME_LABEL])
    expect(names()).toEqual(['  ', `${longest}가`, '주차', ' 주차 '])
    expect(puts()).toEqual([])

    rename(1, '창')
    rename(2, longest)
    rename(4, '승강기')
    press(DONE)
    await logFormReady()
    expect(puts()).toHaveLength(1)
    expect(checks()).toEqual(unchecked(['창', longest, '주차', '승강기']))
  })

  it('007/US3-5 007/FR-014: 저장할 수 없는 글자가 든 같은 이름 둘은 두 항목 모두 겹침이 아니라 길이와 같은 문구 하나가 보이고 요청이 없다', async () => {
    await openForm()
    await openEditor()
    const unstorable = '소음\ud83d'
    rename(1, unstorable)
    rename(2, unstorable)
    expect(names().slice(0, 2)).toEqual([unstorable, unstorable])
    press(DONE)
    await settle()
    expect(itemErrors()).toEqual([LABEL_MESSAGE, LABEL_MESSAGE, null, null])
    expect(bodyText()).not.toContain(SAME_LABEL)
    expect(puts()).toEqual([])
  })

  /** 완료의 400이 이 pointer면 편집 화면과 바꾼 이름이 남고 서버의 detail은 보이지 않는다. */
  async function rejectedAt(pointer: string) {
    await openForm()
    await openEditor()
    rename(1, '창')
    next.PUT = invalidAt(pointer)
    press(DONE)
    await waitFor(() => expect(puts()).toHaveLength(1))
    await settle()
    expect(names()).toEqual(['창', '소음', '주차', '엘리베이터'])
    for (const text of [SERVER_DETAIL, SAVE_FAILED, MODIFIED]) expect(bodyText()).not.toContain(text)
  }

  it('007/US3-5 007/FR-014: 서버 400의 pointer가 셋째 항목의 이름이면 그 항목 아래에 길이 문구가 보이고 편집하던 내용이 남는다', async () => {
    await rejectedAt('#/items/2/label')
    expect(itemErrors()).toEqual([null, null, LABEL_MESSAGE, null])
    for (const text of [RETRY, TOO_MANY]) expect(bodyText()).not.toContain(text)
  })

  it('007/FR-014: 서버 400의 pointer가 목록이면 목록 아래에 개수 문구가 보이고 편집하던 내용이 남는다', async () => {
    await rejectedAt('#/items')
    expectTooManyUnderList()
    expect(itemErrors()).toEqual([null, null, null, null])
    expect(bodyText()).not.toContain(RETRY)
  })

  it('007/FR-013 007 research R11: 서버 400의 pointer가 항목의 번호면 다시 시도 안내가 보이고 편집하던 내용이 남는다', async () => {
    await rejectedAt('#/items/2/checklistItemId')
    screen.getByText(RETRY)
    expect(itemErrors()).toEqual([null, null, null, null])
    expect(bodyText()).not.toContain(TOO_MANY)
  })

  it('007/US3-6 007/FR-014: 항목이 29개면 30번째는 추가되고, 31번째는 추가되지 않아 목록이 그대로이며 목록 아래에 개수 문구가 보이고 입력한 글자가 남는다', async () => {
    await openForm(itemsOf(29))
    await openEditor()
    fill(NEW_ITEM, '서른째')
    press(ADD_ITEM)
    expect(names()).toEqual([...itemsOf(29).map((item) => item.label), '서른째'])
    expect(field(NEW_ITEM).value).toBe('')
    expect(screen.queryByText(TOO_MANY)).toBeNull()

    fill(NEW_ITEM, '서른한째')
    press(ADD_ITEM)
    expect(names()).toHaveLength(30)
    expect(names()[29]).toBe('서른째')
    expectTooManyUnderList()
    expect(field(NEW_ITEM).value).toBe('서른한째')
    expect(puts()).toEqual([])
  })

  it('007/US3-7 007/FR-013: 새 항목 입력란에 남은 글자가 있으면 "완료"가 그 이름도 맨 아래 항목으로 보낸다', async () => {
    await openForm()
    await openEditor()
    fill(NEW_ITEM, ' 놀이터 ')
    press(DONE)
    await logFormReady()
    expect(puts()).toStrictEqual([{ version: 'v1', items: [...checklistBody.items, { label: '놀이터' }] }])
    expect(checks()).toEqual(unchecked([...LABELS, '놀이터']))
  })

  it('007/US3-7 007/FR-013: 새 항목 입력란에 공백만 남았으면 "항목 추가"는 아무것도 추가하지 않고 "완료"는 그 항목 없이 저장한다', async () => {
    await openForm()
    await openEditor()
    fill(NEW_ITEM, '   ')
    press(ADD_ITEM)
    expect(names()).toEqual(LABELS)
    expect(itemErrors()).toEqual([null, null, null, null])
    press(DONE)
    await logFormReady()
    expect(puts()).toStrictEqual([{ version: 'v1', items: checklistBody.items }])
  })

  /** 새 항목 입력란에 text를 남기고 완료하면 목록 끝의 항목으로 옮겨진 뒤 그 항목 아래에 message가 보이고 요청이 없다. */
  async function leftoverRejected(text: string, message: string) {
    await openForm()
    await openEditor()
    fill(NEW_ITEM, text)
    press(DONE)
    await settle()
    expect(names()).toEqual([...LABELS, text])
    expect(itemErrors()).toEqual([null, null, null, null, message])
    expect(field(NEW_ITEM).value).toBe('')
    expect(puts()).toEqual([])
  }

  it('007/US3-7 007/FR-013 007/FR-014: 새 항목 입력란에 남은 글자가 21자면 목록 끝의 항목으로 옮겨지고 그 항목 아래에 길이 문구가 보이며 요청이 없다', () =>
    leftoverRejected(`${longest}가`, LABEL_MESSAGE))

  it('007/US3-7 007/FR-013 007/FR-014: 새 항목 입력란에 남은 글자가 있던 항목과 겹치면 목록 끝의 항목으로 옮겨지고 그 항목 아래에 겹침 문구가 보이며 요청이 없다', () =>
    leftoverRejected('소음', SAME_LABEL))

  it('007/US3-7 007/FR-013 007/FR-014: 항목이 30개일 때 새 항목 입력란에 글자가 남았으면 "완료"가 옮기지도 보내지도 않고 목록 아래에 개수 문구를 보이며 글자가 남는다', async () => {
    await openForm(itemsOf(30))
    await openEditor()
    fill(NEW_ITEM, '서른한째')
    press(DONE)
    await settle()
    expect(names()).toEqual(itemsOf(30).map((item) => item.label))
    expectTooManyUnderList()
    expect(field(NEW_ITEM).value).toBe('서른한째')
    expect(puts()).toEqual([])
  })
})

describe('충돌과 다시 불러오기(007/US3-8, 007/FR-015)', () => {
  /** 다른 구성원이 먼저 저장한 뒤 "채광"을 "창"으로 바꿔 완료해 충돌 안내가 보인다. */
  async function conflict() {
    await openEditorFromTyped()
    othersEdit()
    rename(1, '창')
    expect(screen.queryByRole('button', { name: RELOAD })).toBeNull()
    press(DONE)
    await screen.findByText(MODIFIED)
    await settle()
    expectConflictKept()
    expect(puts()).toHaveLength(1)
    expect(saved.items.map((item) => item.label)).toEqual(OTHERS_LABELS)
  }
  /** 충돌 안내와 편집하던 내용이 남아 있고 다시 불러올 수 있다. */
  function expectConflictKept() {
    screen.getByText(MODIFIED)
    expect(button(RELOAD).disabled).toBe(false)
    expect(names()).toEqual(['창', '소음', '주차', '엘리베이터'])
    expect(bodyText()).not.toContain(SERVER_DETAIL)
  }

  it('007/US3-8 007/FR-015 007/FR-016: 다시 불러오면 충돌 안내가 사라지고 새 목록이 보이며, "<"로 돌아간 작성 화면에도 새 목록과 입력, 남은 항목의 체크가 있고, 다시 연 편집의 완료는 새 version을 보내 저장된다', async () => {
    await conflict()
    press(RELOAD)
    await waitFor(() => expect(names()).toEqual(OTHERS_LABELS))
    expectNoMessages()
    expect(reads()).toHaveLength(2)

    press('<')
    await expectFormKept()
    expect(checks()).toEqual(['채광 false', '층간 소음 true', '엘리베이터 false', '놀이터 false'])
    await openEditor()
    expect(names()).toEqual(OTHERS_LABELS)
    press('4번 항목 삭제')
    press(DONE)
    await expectFormKept()
    expect(puts()[1]).toStrictEqual({
      version: 'v2',
      items: [
        { checklistItemId: 1, label: '채광' },
        { checklistItemId: 3, label: '층간 소음' },
        { checklistItemId: 7, label: '엘리베이터' },
      ],
    })
    expect(checks()).toEqual(['채광 false', '층간 소음 true', '엘리베이터 false'])
  })

  it('007/FR-015: 다시 불러온 뒤 그 편집 화면에서 이어서 완료하면 새 version을 보내 저장된다', async () => {
    await conflict()
    press(RELOAD)
    await waitFor(() => expect(names()).toEqual(OTHERS_LABELS))
    rename(1, '창')
    press(DONE)
    await expectFormKept()
    expect(puts()[1]).toMatchObject({ version: 'v2' })
    expect(checks()).toEqual(['창 false', '층간 소음 true', '엘리베이터 false', '놀이터 false'])
  })

  it('007/US3-8 007/FR-015: 다시 불러오기를 두 번 눌러도 응답 전에는 비활성이고 요청이 하나이며, 500이면 다시 시도 안내와 충돌 안내와 편집하던 내용이 함께 남고 다시 눌러 새 목록을 받는다', async () => {
    await conflict()
    next.GET = serverError
    const hold = await pressAndHold('GET')
    act(() => hold.release())
    await screen.findByText(RETRY)
    await settle()
    expectConflictKept()
    expect(button(DONE).disabled).toBe(false)

    press(RELOAD)
    await waitFor(() => expect(names()).toEqual(OTHERS_LABELS))
    expectNoMessages()
  })

  /** 다시 불러오기의 응답 전에 작성 화면으로 돌아왔으면 늦게 온 응답이 작성 화면의 항목과 문구를 바꾸지 않는다. */
  async function lateReloadIgnored(reply?: Reply) {
    await conflict()
    next.GET = reply
    const hold = await pressAndHold('GET')
    goBack()
    await expectFormKept()
    expect(checks()).toEqual(TYPED_CHECKS)

    act(() => hold.release())
    await settle()
    await expectFormKept()
    expect(checks()).toEqual(TYPED_CHECKS)
    expectNoMessages()
    await leaveToHome()
  }

  it('007/FR-015: 다시 불러오기의 응답 전에 작성 화면으로 돌아오면 늦게 온 다른 목록의 200이 작성 화면의 항목을 바꾸지 않는다', () =>
    lateReloadIgnored())

  it('007/FR-015: 다시 불러오기의 응답 전에 작성 화면으로 돌아오면 늦게 온 500이 작성 화면의 항목을 바꾸지 않고 문구도 보이지 않는다', () =>
    lateReloadIgnored(serverError))
})

describe('완료의 응답(007/FR-013, 007/FR-015, 007/FR-016)', () => {
  it('007/FR-013: "완료"를 두 번 눌러도 응답 전에는 비활성이고 요청이 하나이며, 200 뒤 작성 화면이다', async () => {
    await openEditorFromTyped()
    rename(2, '층간 소음')
    const hold = await pressAndHold('PUT')
    act(() => hold.release())
    await expectFormKept()
    expect(puts()).toHaveLength(1)
    await leaveToHome()
  })

  it('007/FR-013 007 research R11: 완료가 500이면 저장 실패 문구가 보이고 편집하던 내용이 남으며, 다시 누르면 저장된다', async () => {
    await openEditorFromTyped()
    rename(2, '층간 소음')
    next.PUT = serverError
    press(DONE)
    await screen.findByText(SAVE_FAILED)
    await settle()
    expect(names()).toEqual(['채광', '층간 소음', '주차', '엘리베이터'])
    for (const text of [RETRY, MODIFIED]) expect(bodyText()).not.toContain(text)

    press(DONE)
    await expectFormKept()
    expect(puts()).toHaveLength(2)
    expect(checks()).toEqual(['채광 false', '층간 소음 true', '주차 true', '엘리베이터 false'])
  })

  /** "소음"을 "층간 소음"으로 바꿔 완료하고 응답 전에 뒤로 가면 작성 화면이 편집 전 그대로다. */
  async function leaveBeforeReply(reply?: Reply) {
    await openEditorFromTyped()
    rename(2, '층간 소음')
    next.PUT = reply
    const hold = await pressAndHold('PUT')
    goBack()
    await expectFormKept()
    expect(checks()).toEqual(TYPED_CHECKS)
    return hold
  }

  it('007/FR-013 007/FR-016: 완료의 응답 전에 뒤로 가면 200 뒤에도 작성 화면에 남아 항목이 저장된 값으로 바뀌고, 다시 연 편집의 완료는 새 version을 보낸다', async () => {
    const hold = await leaveBeforeReply()
    act(() => hold.release())
    await waitFor(() => expect(checks()).toEqual(['채광 false', '층간 소음 true', '주차 true', '엘리베이터 false']))
    await expectFormKept()
    expectNoMessages()

    await openEditor()
    expect(names()).toEqual(['채광', '층간 소음', '주차', '엘리베이터'])
    press(DONE)
    await expectFormKept()
    expect(puts()[1]).toMatchObject({ version: 'v2' })
    await leaveToHome()
  })

  it('007/FR-013 007/FR-015: 완료의 응답 전에 돌아와 편집을 다시 열면 응답 전에는 "완료"가 비활성이고, 200이 와도 새 편집 화면과 편집하던 내용이 남으며, 이어서 완료하면 앞 버전을 보내 충돌 안내가 보인다', async () => {
    const hold = await leaveBeforeReply()
    await openEditor()
    expect(button(DONE).disabled).toBe(true)
    expect(names()).toEqual(LABELS)
    rename(1, '창')

    act(() => hold.release())
    await waitFor(() => expect(button(DONE).disabled).toBe(false))
    await settle()
    screen.getByRole('heading', { name: EDITOR })
    expect(names()).toEqual(['창', '소음', '주차', '엘리베이터'])
    expectNoMessages()

    press(DONE)
    await screen.findByText(MODIFIED)
    expect(puts()[1]).toMatchObject({ version: 'v1' })
    expect(names()).toEqual(['창', '소음', '주차', '엘리베이터'])
  })

  /** 완료의 응답 전에 작성 화면으로 돌아왔으면 늦게 온 실패는 안내 없이 항목이 편집 전 그대로다. */
  async function lateFailureIgnored(reply: Reply) {
    const hold = await leaveBeforeReply(reply)
    act(() => hold.release())
    await settle()
    await expectFormKept()
    expect(checks()).toEqual(TYPED_CHECKS)
    expectNoMessages()
    await leaveToHome()
  }

  it('007/FR-015: 완료의 응답 전에 뒤로 가면 늦게 온 409는 충돌 안내 없이 작성 화면의 항목이 편집 전 그대로다', () =>
    lateFailureIgnored(checklistModified))

  it('007/FR-013: 완료의 응답 전에 뒤로 가면 늦게 온 500은 문구 없이 작성 화면의 항목이 편집 전 그대로다', () =>
    lateFailureIgnored(serverError))
})

describe('편집 화면의 방문 기록 칸(007/US1-3, 007/FR-007, 007 research R10)', () => {
  it('007/US1-3 007/FR-007: 기록 저장의 응답 전에는 "항목 편집"이 비활성이고, 응답이 오면 매물 상세가 열리며 뒤로 가면 작성 화면이 아니라 첫 화면이다', async () => {
    server()
    openAt(LISTING_PAGE)
    await detailReady()
    press(WRITE_LOG)
    await logFormReady()
    expect(button(EDIT_ITEMS).disabled).toBe(false)

    const hold = holdNext('POST', LOGS_PATH)
    press(SAVE_LOG)
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    expect(button(EDIT_ITEMS).disabled).toBe(true)

    act(() => hold.release())
    await detailReady()
    expect(window.location.pathname).toBe(LISTING_PAGE)
    await leaveToHome()
  })

  it('007/FR-007: 편집 화면에서 첫 화면으로 떠난 사이 매물이 삭제되었으면, 앞으로 가기로 돌아와 체크리스트를 먼저 받아도 편집 화면이 아니라 삭제 안내가 보인다', async () => {
    await openForm()
    await openEditor()
    act(() => window.history.go(-2))
    await screen.findByRole('heading', { name: '관심 단지' })
    await settle()

    listing = notFound
    const hold = holdNext('GET', LISTING_PATH)
    act(() => window.history.go(2))
    await waitFor(() => expect(hold.held).toBe(true))
    // 체크리스트의 200이 먼저 처리된다
    await waitFor(() => expect(reads()).toHaveLength(2))
    await settle()

    act(() => hold.release())
    await screen.findByText(DELETED)
    await settle()
    screen.getByText(DELETED)
    expect(window.location.pathname).toBe(NEW_LOG_PAGE)
    expect(screen.queryByRole('heading', { name: EDITOR })).toBeNull()
    expect(screen.queryByRole('button', { name: DONE })).toBeNull()
  })
})
