/**
 * T055 US4 매물 상세, 상태 변경, 매물 수정, 삭제 화면 시나리오(spec US4-1~US4-7, FR-014, FR-016~FR-020, research R11).
 * US4-8~US4-11(404, 409 COMPLEX_NOT_INTEREST, 401)은 listing-security.test.tsx가 확인한다.
 * 서버 흉내는 저장된 매물 하나와 version을 갖는다. 읽은 version이 다르면 수정은 409 LISTING_MODIFIED다.
 */
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  type ApiCall,
  holdNext,
  me,
  members,
  mockApi,
  networkError,
  noContent,
  type Reply,
  serverError,
  settle,
  watchNavigation,
} from './api-mock'
import { ADDRESS, complexNotInterest, detailReady, EDIT, editReady, notFound, openAt, PRICE_LINE, wait } from './listing-page'

const HOME = '관심 단지'
const TRADES = '최근 실거래'
const RETRY = '잠시 후 다시 시도해 주세요.'
const DELETED = '이미 삭제된 매물입니다.'
const SAVE_FAILED = '저장하지 못했습니다. 다시 시도하세요.'
const MODIFIED = '다른 구성원이 먼저 고쳤습니다. 다시 불러온 뒤 고치세요.'
const DELETE_WARNING = '매물과 호가 기록이 삭제되고 되돌릴 수 없습니다.'
const SAVE = '매물 저장'
const DELETE = '매물 삭제'
const RELOAD = '다시 불러오기'
const CUSTOM = '직접 입력'
const DONG_MESSAGE = '동은 1자 이상 20자 이하로 입력해 주세요.'
const AREA_MESSAGE = '전용면적은 1.00부터 999.99까지 입력해 주세요.'

const ID = 11
const NAME = '예시마을 1단지'
const LISTING_ID = 501
const PAGE = `/complexes/${ID}`
const LISTING_PAGE = `${PAGE}/listings/${LISTING_ID}`
const EDIT_PAGE = `${LISTING_PAGE}/edit`
const LISTING_PATH = `/api/v1/household/listings/${LISTING_ID}`
const STATUS_PATH = `${LISTING_PATH}/status`

const initial = {
  listingId: LISTING_ID,
  complexId: ID,
  complexName: NAME,
  dong: '101동',
  ho: '1203호' as string | null,
  exclusiveArea: 84.97,
  address: ADDRESS,
  visitAt: '2026-12-06T14:30' as string | null,
  status: '검토 중',
  version: 3,
  askingPrice: { amount: 92000, source: '네이버 부동산', checkedOn: '2026-12-01' },
}
/** 값을 바꾸지 않고 저장할 때의 본문 */
const unchanged = {
  dong: '101동',
  ho: '1203호',
  exclusiveArea: 84.97,
  address: ADDRESS,
  visitAt: '2026-12-06T14:30',
  version: 3,
}
const listingModified: Reply = { status: 409, body: { status: 409, code: 'LISTING_MODIFIED' } }
const invalidAt = (pointer: string): Reply => ({
  status: 400,
  body: { status: 400, code: 'VALIDATION_FAILED', errors: [{ pointer, detail: '서버가 보낸 다른 설명입니다.' }] },
})

type Outcome = ReturnType<Parameters<typeof mockApi>[0]>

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

/** route가 값을 돌려주면 기본 응답보다 먼저다. saved를 고치면 다른 구성원이 고친 것이다. */
function server(over: Partial<typeof initial> = {}, route?: (call: ApiCall) => Outcome) {
  const saved = { ...initial, ...over }
  api = mockApi((call): Outcome => {
    const routed = route?.(call)
    if (routed !== undefined) return routed
    if (call.path === LISTING_PATH) {
      if (call.method === 'GET') return { status: 200, body: { ...saved } }
      if (call.method === 'DELETE') return noContent
      if (call.method === 'PUT') {
        const body = JSON.parse(call.body ?? '') as typeof unchanged
        if (body.version !== saved.version) return listingModified
        Object.assign(saved, body, { version: saved.version + 1 })
        return noContent
      }
    }
    if (call.method === 'PUT' && call.path === STATUS_PATH) {
      Object.assign(saved, JSON.parse(call.body ?? ''), { version: saved.version + 1 })
      return noContent
    }
    if (call.method !== 'GET') return undefined
    if (call.path === '/api/v1/me') return me
    if (call.path === '/api/v1/household') return members
    if (call.path === `/api/v1/complexes/${ID}`) {
      const { listingId, dong, ho, exclusiveArea, status } = saved
      return {
        status: 200,
        body: {
          complexId: ID,
          name: NAME,
          address: ADDRESS,
          areas: [59.98, 84.97],
          interest: true,
          listings: [{ listingId, dong, ho, exclusiveArea, status }],
          remainingListingCount: 0,
        },
      }
    }
    if (call.path === `/api/v1/complexes/${ID}/trades`) return { status: 200, body: { items: [], nextCursor: null } }
    return undefined
  })
  return saved
}

const callsOf = (method: string, path: string) => api.calls.filter((c) => c.method === method && c.path === path)
const puts = () => callsOf('PUT', LISTING_PATH)
const deletes = () => callsOf('DELETE', LISTING_PATH)
const reads = () => callsOf('GET', LISTING_PATH)
const sentBody = (at = 0) => JSON.parse(puts()[at].body ?? '') as unknown
const press = (name: string) => fireEvent.click(screen.getByRole('button', { name }))
const button = (name: string) => screen.getByRole('button', { name }) as HTMLButtonElement
const field = (label: string) => screen.getByLabelText(label) as HTMLInputElement
const fill = (label: string, value: string) => fireEvent.change(field(label), { target: { value } })
const statusSelect = () => screen.getByRole('combobox', { name: '상태' }) as HTMLSelectElement
const controls = () => Array.from(document.querySelectorAll<HTMLInputElement>('input, select, textarea'))

async function openEdit() {
  openAt(EDIT_PAGE)
  await editReady()
}

async function back(heading: string) {
  act(() => window.history.back())
  await screen.findByRole('heading', { name: heading })
  await settle()
}

describe('매물 상세와 상태(004/US4-1, 004/US4-2)', () => {
  it('004/US4-1: 단지 이름, 동호수, 면적, 방문 일시, 상태, 주소, 현재 호가와 매물 수정 버튼이 보인다', async () => {
    server({ status: '보류' })
    openAt(LISTING_PAGE)
    await detailReady()
    screen.getByRole('heading', { name: NAME })
    for (const line of ['101동 1203호', '84.97m2', '2026-12-06 14:30', ADDRESS, PRICE_LINE]) screen.getByText(line)
    expect(statusSelect().value).toBe('보류')
    expect(Array.from(statusSelect().options, (o) => [o.value, o.textContent])).toEqual(
      ['검토 중', '보류', '포기', '계약'].map((s) => [s, s]),
    )
    expect(button(EDIT).disabled).toBe(false)
  })

  it('004/US4-2: 상태를 고르면 바로 저장하고 응답 전에는 비활성이며, 204 뒤 매물을 다시 읽는다', async () => {
    server()
    openAt(LISTING_PAGE)
    await detailReady()
    const hold = holdNext('PUT', STATUS_PATH)
    const before = reads().length

    fireEvent.change(statusSelect(), { target: { value: '포기' } })
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    expect([statusSelect().value, statusSelect().disabled]).toEqual(['포기', true])
    expect(JSON.parse(callsOf('PUT', STATUS_PATH)[0].body ?? '')).toStrictEqual({ status: '포기' })
    expect(reads()).toHaveLength(before)

    const reread = holdNext('GET', LISTING_PATH)
    act(() => hold.release())
    await waitFor(() => expect(reread.held).toBe(true))
    await settle()
    expect([statusSelect().value, statusSelect().disabled]).toEqual(['포기', false])
    act(() => reread.release())
    await settle()
    expect(statusSelect().value).toBe('포기')
    expect(callsOf('PUT', STATUS_PATH)).toHaveLength(1)
    expect(puts()).toEqual([])
    expect(screen.queryByText(RETRY)).toBeNull()
  })

  it.each([
    { label: '성공', late: undefined as Outcome },
    { label: '500', late: serverError as Outcome },
    { label: '404', late: notFound as Outcome },
    { label: '409 COMPLEX_NOT_INTEREST', late: complexNotInterest as Outcome },
  ])('004/FR-017: 상태를 연달아 두 번 바꾸면 늦게 도착한 첫 번째 조회의 $label 응답은 반영하지 않는다', async ({ late }) => {
    // 첫 번째 조회에만 쓰는 응답
    let next: Outcome
    const saved = server({}, (call) => {
      if (call.method !== 'GET' || call.path !== LISTING_PATH) return undefined
      const reply = next
      next = undefined
      return reply
    })
    openAt(LISTING_PAGE)
    await detailReady()

    const first = holdNext('GET', LISTING_PATH)
    next = late
    fireEvent.change(statusSelect(), { target: { value: '포기' } })
    await waitFor(() => expect(first.held).toBe(true))
    await settle()

    // 붙잡은 첫 번째 응답은 이전 주소이고, 두 번째 응답만 새 주소다.
    saved.address = '예시동 567-8'
    const before = reads().length
    fireEvent.change(statusSelect(), { target: { value: '계약' } })
    await screen.findByText('예시동 567-8')
    await settle()
    expect(callsOf('PUT', STATUS_PATH)).toHaveLength(2)
    expect(reads()).toHaveLength(before + 1)

    act(() => first.release())
    // 404의 2초 이동까지 기다린다
    await (late === notFound ? wait(2500) : settle())
    expect(window.location.pathname).toBe(LISTING_PAGE)
    expect(statusSelect().value).toBe('계약')
    screen.getByText('예시동 567-8')
    expect(screen.queryByText(ADDRESS)).toBeNull()
    expect(screen.queryByText(DELETED)).toBeNull()
    expect(screen.queryByText(RETRY)).toBeNull()
  }, 10_000)

  it.each([
    { label: '500', reply: serverError as Outcome },
    { label: '네트워크 오류', reply: networkError as Outcome },
  ])('004/FR-017: 상태 저장이 $label 이면 이전 값으로 돌아가고 다시 시도 안내가 보인다', async ({ reply }) => {
    server({}, (call) => (call.path === STATUS_PATH ? reply : undefined))
    openAt(LISTING_PAGE)
    await detailReady()
    fireEvent.change(statusSelect(), { target: { value: '계약' } })
    await screen.findByText(RETRY)
    expect([statusSelect().value, statusSelect().disabled]).toEqual(['검토 중', false])
    expect(window.location.pathname).toBe(LISTING_PAGE)
  })
})

describe('수정 모드 입력란(004/US4-3, 004/FR-018)', () => {
  it('004/US4-3: 매물 수정을 누르면 저장된 값이 채워지고 호가 입력란이 없으며 매물 저장과 매물 삭제가 있다', async () => {
    server()
    openAt(LISTING_PAGE)
    await detailReady()
    press(EDIT)
    await editReady()
    expect(window.location.pathname).toBe(EDIT_PAGE)
    screen.getByText(NAME)
    const expected = [
      ['동', '101동'],
      ['호', '1203호'],
      ['전용면적', '84.97'],
      ['주소', ADDRESS],
      ['방문 일시', '2026-12-06T14:30'],
    ]
    for (const [label, value] of expected) expect([label, field(label).value]).toEqual([label, value])
    // 입력 요소는 위 다섯 개뿐이다(호가 셋과 직접 입력 없음)
    expect(controls()).toHaveLength(expected.length)
    for (const label of ['호가(만원)', '호가 출처', '호가 확인 날짜', CUSTOM]) {
      expect(screen.queryByLabelText(label)).toBeNull()
    }
    expect(button(SAVE).type).toBe('submit')
    expect(button(SAVE).compareDocumentPosition(button(DELETE)) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(screen.queryByRole('dialog')).toBeNull()

    press('<')
    await detailReady()
    expect(window.location.pathname).toBe(LISTING_PAGE)
    expect(puts()).toEqual([])
  })

  it('004/FR-018: 목록에 없는 면적은 직접 입력에 채우고, 없는 호와 방문 일시는 빈 값이다', async () => {
    server({ exclusiveArea: 74.5, ho: null, visitAt: null })
    await openEdit()
    expect(field('전용면적').value).toBe('custom')
    expect(field(CUSTOM).value).toBe('74.5')
    expect([field('호').value, field('방문 일시').value]).toEqual(['', ''])
    press(SAVE)
    await waitFor(() => expect(puts()).toHaveLength(1))
    expect(sentBody()).toStrictEqual({ ...unchanged, exclusiveArea: 74.5, ho: null, visitAt: null })
    await detailReady()
  })
})

describe('수정 저장(004/US4-4, 004/FR-018)', () => {
  it('004/US4-4: 상세에서 연 수정을 저장하면 다시 읽은 상세가 열리고 뒤로 가면 단지 상세다', async () => {
    server()
    openAt(PAGE)
    fireEvent.click(await screen.findByRole('button', { name: /101동/ }))
    await detailReady()
    press(EDIT)
    await editReady()
    fill('동', ' 102동 ')
    fill('호', '')
    fill('전용면적', '59.98')
    fill('주소', '예시동 567-8')
    fill('방문 일시', '')

    press(SAVE)
    await screen.findByText('102동')
    await settle()
    expect(window.location.pathname).toBe(LISTING_PAGE)
    for (const line of ['59.98m2', '방문 일시 없음', '예시동 567-8', PRICE_LINE]) screen.getByText(line)
    expect(puts()).toHaveLength(1)
    expect(sentBody()).toStrictEqual({
      dong: '102동',
      ho: null,
      exclusiveArea: 59.98,
      address: '예시동 567-8',
      visitAt: null,
      version: 3,
    })

    await back(TRADES)
    expect(window.location.pathname).toBe(PAGE)
  })

  it('004/FR-018: 주소로 바로 연 수정을 저장하면 상세가 열리고 뒤로 가기는 수정 화면이 아니다', async () => {
    server()
    await openEdit()
    press(SAVE)
    await detailReady()
    expect(window.location.pathname).toBe(LISTING_PAGE)
    await back(HOME)
    expect(window.location.pathname).toBe('/')
  })

  it('004/FR-018, 004/FR-020: 응답 전에는 저장 버튼과 삭제 버튼이 비활성이고 두 번 눌러도 PUT은 하나다', async () => {
    server()
    await openEdit()
    const hold = holdNext('PUT', LISTING_PATH)
    press(SAVE)
    press(SAVE)
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    expect(button(SAVE).disabled).toBe(true)
    expect(button(DELETE).disabled).toBe(true)
    press(SAVE)
    await settle()
    expect(puts()).toHaveLength(1)
    expect(window.location.pathname).toBe(EDIT_PAGE)

    act(() => hold.release())
    await detailReady()
    expect(puts()).toHaveLength(1)
  })

  it('004/FR-014: 범위를 벗어난 값은 입력란 아래 문구를 보이고 PUT을 보내지 않는다', async () => {
    server()
    await openEdit()
    fill('동', ' ')
    fill('전용면적', 'custom')
    fill(CUSTOM, '1000')
    press(SAVE)
    await screen.findByText(DONG_MESSAGE)
    screen.getByText(AREA_MESSAGE)
    await settle()
    expect(puts()).toEqual([])
    expect([field('동').value, field(CUSTOM).value]).toEqual([' ', '1000'])
  })

  it.each([
    { label: '400 #/dong', reply: invalidAt('#/dong') as Outcome, message: DONG_MESSAGE },
    { label: '400 #', reply: invalidAt('#') as Outcome, message: RETRY },
    { label: '400 #/version', reply: invalidAt('#/version') as Outcome, message: RETRY },
    { label: '500', reply: serverError as Outcome, message: SAVE_FAILED },
    { label: '네트워크 오류', reply: networkError as Outcome, message: SAVE_FAILED },
  ])('004/FR-014: 저장이 $label 이면 해당 문구가 보이고 입력한 값이 남는다', async ({ reply, message }) => {
    server({}, (call) => (call.method === 'PUT' ? reply : undefined))
    await openEdit()
    fill('호', '502호')
    press(SAVE)
    await screen.findByText(message)
    await settle()
    expect(field('호').value).toBe('502호')
    expect(window.location.pathname).toBe(EDIT_PAGE)
    for (const other of [DONG_MESSAGE, RETRY, SAVE_FAILED, MODIFIED].filter((m) => m !== message)) {
      expect(screen.queryByText(other)).toBeNull()
    }
    expect(button(SAVE).disabled).toBe(false)
  })
})

describe('동시 수정 충돌(004/US4-5, 004/US4-6, 004/FR-019)', () => {
  it.each([
    { id: '004/US4-5', what: '방문 일시를 바꾼', change: { visitAt: '2026-12-13T11:00' } },
    { id: '004/US4-6', what: '상태를 바꾼', change: { status: '보류' } },
  ])('$id: 다른 구성원이 $what 뒤의 저장은 거절되고, 다시 불러오면 새 값과 새 version으로 저장한다', async ({ change }) => {
    const saved = server()
    await openEdit()
    Object.assign(saved, change, { version: 4 })
    fill('호', '502호')
    press(SAVE)
    await screen.findByText(MODIFIED)
    await settle()
    expect(field('호').value).toBe('502호')
    expect(window.location.pathname).toBe(EDIT_PAGE)
    expect(saved).toMatchObject({ ...change, ho: '1203호' })
    expect(screen.queryByText(SAVE_FAILED)).toBeNull()

    press(RELOAD)
    await waitFor(() => expect(screen.queryByText(MODIFIED)).toBeNull())
    await waitFor(() => expect(field('호').value).toBe('1203호'))
    expect(field('방문 일시').value).toBe(saved.visitAt)
    expect(screen.queryByRole('button', { name: RELOAD })).toBeNull()

    fill('호', '502호')
    press(SAVE)
    await detailReady()
    expect(window.location.pathname).toBe(LISTING_PAGE)
    expect(puts()).toHaveLength(2)
    expect(sentBody(1)).toStrictEqual({ ...unchanged, ho: '502호', visitAt: saved.visitAt, version: 4 })
    expect(statusSelect().value).toBe(saved.status)
  })

  it('004/FR-019: 다시 불러오기가 500이면 다시 시도 안내가 보이고 다시 불러오기와 저장을 다시 누를 수 있다', async () => {
    let broken = false
    const saved = server({}, (call) => (broken && call.method === 'GET' && call.path === LISTING_PATH ? serverError : undefined))
    await openEdit()
    saved.version = 4
    press(SAVE)
    await screen.findByText(MODIFIED)
    await settle()

    broken = true
    press(RELOAD)
    await screen.findByText(RETRY)
    await settle()
    expect([button(RELOAD).disabled, button(SAVE).disabled]).toEqual([false, false])
  })
})

describe('매물 삭제(004/US4-7, 004/FR-020)', () => {
  const openDialog = () => {
    press(DELETE)
    return within(screen.getByRole('dialog'))
  }
  const dialogButton = (name: string) =>
    within(screen.getByRole('dialog')).getByRole('button', { name }) as HTMLButtonElement

  it('004/FR-020: 매물 등록 화면에는 매물 삭제 버튼이 없다', async () => {
    server()
    openAt(`${PAGE}/listings/new`)
    await screen.findByRole('heading', { name: '매물 등록' })
    await settle()
    screen.getByRole('button', { name: '매물 등록' })
    expect(screen.queryByRole('button', { name: DELETE })).toBeNull()
  })

  it('004/US4-7: 확인 창에서 취소하면 DELETE를 보내지 않고 창만 닫는다', async () => {
    server()
    await openEdit()
    const dialog = openDialog()
    dialog.getByText(DELETE_WARNING)
    fireEvent.click(dialogButton('취소'))
    await settle()
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(deletes()).toEqual([])
    expect(window.location.pathname).toBe(EDIT_PAGE)
    expect(field('호').value).toBe('1203호')
  })

  it('004/US4-7: 삭제는 DELETE 한 번이고 응답 전 두 버튼이 비활성이며, 204 뒤 수정 화면을 대신해 단지 상세다', async () => {
    server()
    await openEdit()
    openDialog()
    const hold = holdNext('DELETE', LISTING_PATH)
    fireEvent.click(dialogButton('삭제'))
    fireEvent.click(dialogButton('삭제'))
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    expect([dialogButton('삭제').disabled, dialogButton('취소').disabled]).toEqual([true, true])
    fireEvent.click(dialogButton('삭제'))
    fireEvent.click(dialogButton('취소'))
    await settle()
    screen.getByRole('dialog')
    expect(deletes()).toHaveLength(1)
    expect(window.location.pathname).toBe(EDIT_PAGE)

    act(() => hold.release())
    await screen.findByRole('heading', { name: TRADES })
    await settle()
    expect(window.location.pathname).toBe(PAGE)
    expect(deletes()).toHaveLength(1)
    // 재인증 없이 변경 요청은 DELETE 하나다
    expect(api.calls.filter((c) => c.method !== 'GET')).toHaveLength(1)
    await back(HOME)
    expect(window.location.pathname).toBe('/')
  })

  it.each([
    { label: '500', reply: serverError as Outcome },
    { label: '네트워크 오류', reply: networkError as Outcome },
  ])('004/FR-020: 삭제가 $label 이면 다시 시도 안내가 보이고 옮기지 않는다', async ({ reply }) => {
    server({}, (call) => (call.method === 'DELETE' ? reply : undefined))
    await openEdit()
    openDialog()
    fireEvent.click(dialogButton('삭제'))
    await screen.findByText(RETRY)
    await settle()
    expect(window.location.pathname).toBe(EDIT_PAGE)
    expect(field('호').value).toBe('1203호')
    expect(deletes()).toHaveLength(1)
  })
})
