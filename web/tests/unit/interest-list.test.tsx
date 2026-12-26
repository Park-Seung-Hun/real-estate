/**
 * T024 US1 화면 시나리오(spec US1-1~US1-12, SC-001, FR-001~FR-004, FR-027, research R11).
 * 공개 표면: 가구 있음의 `/`는 제목(heading) "관심 단지", 버튼 "단지 추가", "알림 설정", "가족 초대", "로그아웃"이고 마운트하면
 * `GET /api/v1/household/interest-complexes`를 보낸다. 목록 항목 하나는 `<button>` 하나이고 누르면 `/complexes/{complexId}`다.
 * "단지 추가"는 접근성 이름이 "단지 추가"인 dialog를 열고 `GET /api/v1/complexes`를 보낸다. 시트는 제목(heading) "단지 추가",
 * 자리표시 "단지 이름" 입력란, 버튼 "닫기"이고 항목은 `<button>`이다. R11 문구는 각각 한 요소의 글자 전체다.
 * 401, 403, 화면을 떠난 뒤 온 응답은 interest-list-security.test.tsx가 본다.
 */
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  bodyText,
  button,
  callsOf,
  expectInOrder,
  holdNext,
  is,
  me,
  members,
  mockApi,
  networkError,
  noContent,
  noHousehold,
  openPage,
  press,
  type Reply,
  serverError,
  SETTINGS_PATH,
  settingsReply,
  settle,
  watchNavigation,
} from './api-mock'

const HOME = '관심 단지'
const ADD = '단지 추가'
const SETTINGS = '알림 설정'
const FAMILY = '가족 초대'
const LOGOUT = '로그아웃'
const CLOSE = '닫기'
const PLACEHOLDER = '단지 이름'
const TITLE = '함께 보는 사람'
const NO_HOUSEHOLD = '아직 가구가 없습니다.'
const CREATE = '가구 만들기'
const JOIN = '들어가기'
const CANCEL = '취소'
const RETRY = '잠시 후 다시 시도해 주세요.'
const EMPTY_LIST = '아직 관심 단지가 없습니다. 단지 추가를 눌러 임장 후보를 고르세요.'
const EMPTY_SHEET = '불러온 단지가 없습니다. 실거래 수집이 끝난 뒤 다시 열어 주세요.'
const NO_MATCH = '찾는 단지가 없습니다.'
const HOUSEHOLD_PATH = '/api/v1/household'
const LIST_PATH = '/api/v1/household/interest-complexes'
const SHEET_PATH = '/api/v1/complexes'
const TOKEN = 'a'.repeat(43)

// 계약(specs/004-interest-listings/contracts/openapi.yaml)의 형식을 따른 가짜 값. 서버가 준 순서가 화면 순서다.
const interested = [
  {
    complexId: 12,
    name: '예시마을 가단지',
    listingCount: 2,
    latestTrade: { dealDate: '2026-09-12', exclusiveArea: 84.97, amount: 92000, canceled: false },
  },
  {
    complexId: 11,
    name: '예시마을 나단지',
    listingCount: 0,
    latestTrade: { dealDate: '2026-08-02', exclusiveArea: 59.9, amount: 125000, canceled: true },
  },
  { complexId: 14, name: '예시마을 다단지', listingCount: 1, latestTrade: null },
]
const candidates = [
  { complexId: 13, name: '가짜마을 푸른단지', remainingListingCount: 2 },
  { complexId: 15, name: '예시마을 3단지', remainingListingCount: 0 },
  { complexId: 16, name: '예시푸른 4단지', remainingListingCount: 0 },
]
const interestList = (items: unknown[]): Reply => ({ status: 200, body: { interestComplexes: items } })
const sheetList = (items: unknown[]): Reply => ({ status: 200, body: { complexes: items } })

const asMember: Reply = {
  status: 200,
  body: {
    members: [
      { userId: 2, displayName: '아빠', role: 'owner', loginEmail: 'user2@example.com', emailVerified: true, me: false },
      { userId: 1, displayName: '엄마', role: 'member', loginEmail: 'user1@example.com', emailVerified: true, me: true },
    ],
  },
}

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


type State = { household: Reply; list: Outcome; sheet: Outcome; invitations: unknown[] }

/** 가구 상태와 두 목록을 갖는 서버 흉내. 가구 만들기와 수락은 받은 순간 가구 상태를 바꾼다. */
function server(initial: Partial<State> = {}) {
  const state: State = { household: members, list: interestList(interested), sheet: sheetList(candidates), invitations: [], ...initial }
  api = mockApi((call) => {
    if (is(call, 'GET', '/api/v1/me')) return me
    if (is(call, 'GET', HOUSEHOLD_PATH)) return state.household
    if (is(call, 'GET', '/api/v1/household/invitations')) return { status: 200, body: { invitations: state.invitations } }
    if (is(call, 'GET', LIST_PATH)) return state.household === noHousehold ? noHousehold : state.list
    if (is(call, 'GET', SETTINGS_PATH)) return settingsReply()
    if (is(call, 'GET', SHEET_PATH)) return state.household === noHousehold ? noHousehold : state.sheet
    if (is(call, 'POST', HOUSEHOLD_PATH)) {
      state.household = members
      return { status: 201 }
    }
    if (is(call, 'POST', '/api/v1/invitations/preview')) return { status: 200, body: { inviterDisplayName: '민지' } }
    if (is(call, 'POST', '/api/v1/invitations/accept')) {
      state.household = asMember
      return noContent
    }
    return undefined
  })
  return state
}

/** 목록 항목 버튼. 단지 이름은 그 버튼 안 한 요소의 글자 전체다. */
function itemOf(scope: ReturnType<typeof within>, name: string) {
  const button = scope.getByText(name).closest('button')
  if (!button) throw new Error(`버튼이 아닙니다: ${name}`)
  return within(button)
}

const page = () => within(document.body)

async function openSheet() {
  openPage('/')
  await screen.findByRole('heading', { name: HOME })
  await settle()
  press(ADD)
  return within(await screen.findByRole('dialog', { name: ADD }))
}

/** 시트에 보이는 단지 이름을 화면 순서대로. */
function namesIn(sheet: ReturnType<typeof within>) {
  return sheet
    .queryAllByRole('button')
    .flatMap((button: HTMLElement) => candidates.filter((c) => (button.textContent ?? '').includes(c.name)).map((c) => c.name))
}

describe('첫 화면(US1-1)', () => {
  it('009/US2-1 004/US1-1 004/FR-002 004/SC-001: 가구 있음이면 다른 입력 없이 /가 관심 단지 목록이고 목록을 한 번 요청하며 버튼 넷이 있다', async () => {
    server()
    openPage('/')
    await screen.findByText('예시마을 가단지')
    await settle()
    screen.getByRole('heading', { name: HOME })
    for (const name of [ADD, SETTINGS, FAMILY, LOGOUT]) screen.getByRole('button', { name })
    expect(window.location.pathname).toBe('/')
    expect(callsOf(api, 'GET', LIST_PATH)).toHaveLength(1)
    expect(screen.queryByText(TITLE)).toBeNull()
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(callsOf(api, 'GET', SHEET_PATH)).toEqual([])
  })

  it('US1-1: 가구를 만든 직후에도 /의 관심 단지 목록이다', async () => {
    server({ household: noHousehold })
    openPage('/')
    fireEvent.click(await screen.findByRole('button', { name: CREATE }))
    await screen.findByText('예시마을 가단지')
    screen.getByRole('heading', { name: HOME })
    expect(window.location.pathname).toBe('/')
    expect(callsOf(api, 'POST', HOUSEHOLD_PATH)).toHaveLength(1)
  })

  it('US1-1: 초대 확인 화면에서 들어가기를 누른 직후에도 /의 관심 단지 목록이다', async () => {
    server({ household: noHousehold })
    openPage(`/invite#${TOKEN}`)
    fireEvent.click(await screen.findByRole('button', { name: JOIN }))
    await screen.findByText('예시마을 가단지')
    screen.getByRole('heading', { name: HOME })
    expect(window.location.pathname).toBe('/')
    expect(callsOf(api, 'POST', '/api/v1/invitations/accept')).toHaveLength(1)
  })
})

describe('관심 단지 목록(US1-2~US1-4)', () => {
  it('US1-2, FR-003: 서버 순서대로 단지마다 버튼 하나에 이름, 매물 수, 최근 거래 날짜, 면적과 금액이 보인다', async () => {
    server()
    openPage('/')
    await screen.findByText('예시마을 가단지')
    const first = itemOf(page(), '예시마을 가단지')
    first.getByText('매물 2건')
    first.getByText('최근 거래 2026-09-12')
    first.getByText('84.97m2 92,000')
    const order = screen
      .getAllByRole('button')
      .flatMap((b) => interested.filter((c) => (b.textContent ?? '').includes(c.name)).map((c) => c.name))
    expect(order).toEqual(interested.map((c) => c.name))
    expect(screen.queryByText(EMPTY_LIST)).toBeNull()
  })

  it('US1-3, FR-027: 해제 거래에는 (해제)가 붙고 면적은 소수 둘째 자리이며, 거래가 없으면 거래 없음만 보인다', async () => {
    server()
    openPage('/')
    await screen.findByText('예시마을 가단지')
    const canceled = itemOf(page(), '예시마을 나단지')
    canceled.getByText('매물 0건')
    canceled.getByText('최근 거래 2026-08-02')
    canceled.getByText('59.90m2 125,000 (해제)')
    const empty = itemOf(page(), '예시마을 다단지')
    empty.getByText('매물 1건')
    empty.getByText('거래 없음')
    expect(empty.queryByText(/최근 거래/)).toBeNull()
    expect(itemOf(page(), '예시마을 가단지').queryByText(/해제|거래 없음/)).toBeNull()
  })

  it('US1-4: 관심 단지가 없으면 빈 목록 안내가 보인다', async () => {
    server({ list: interestList([]) })
    openPage('/')
    await screen.findByText(EMPTY_LIST)
    screen.getByRole('button', { name: ADD })
  })

  it('목록 응답이 오기 전에는 빈 목록 안내가 보이지 않는다', async () => {
    server({ list: interestList([]) })
    const hold = holdNext('GET', LIST_PATH)
    openPage('/')
    await waitFor(() => expect(hold.held).toBe(true))
    await screen.findByRole('heading', { name: HOME })
    await settle()
    expect(screen.queryByText(EMPTY_LIST)).toBeNull()
    act(() => hold.release())
    await screen.findByText(EMPTY_LIST)
  })

  it.each([
    { label: '500', reply: serverError as Outcome },
    { label: '네트워크 오류', reply: networkError as Outcome },
  ])('목록이 $label 이면 다시 시도 안내가 보이고 빈 목록 안내는 없다', async ({ reply }) => {
    server({ list: reply })
    openPage('/')
    await screen.findByText(RETRY)
    screen.getByRole('heading', { name: HOME })
    expect(screen.queryByText(EMPTY_LIST)).toBeNull()
  })
})

describe('알림 설정 버튼(009/US2-1)', () => {
  it('009/US2-1 009/FR-017: 단지 추가와 가족 초대 사이의 알림 설정을 누르면 알림 설정 화면이다', async () => {
    server()
    openPage('/')
    await screen.findByText('예시마을 가단지')
    expectInOrder(button(ADD), button(SETTINGS), button(FAMILY))
    press(SETTINGS)
    await screen.findByRole('heading', { name: SETTINGS })
    await settle()
    expect(window.location.pathname).toBe('/notification-settings')
    expect(screen.queryByRole('heading', { name: HOME })).toBeNull()
  })

  it('009/US2-1 009/FR-017: 관심 단지가 없어도 알림 설정 버튼이 있다', async () => {
    server({ list: interestList([]) })
    openPage('/')
    await screen.findByText(EMPTY_LIST)
    button(SETTINGS)
  })
})

describe('단지 추가 시트(US1-5~US1-9)', () => {
  it('US1-5, US1-7, FR-004: 시트에 서버가 준 단지가 순서대로 버튼으로 보이고, 남은 매물이 있는 단지에만 예전 관심 단지 표시가 붙는다', async () => {
    server()
    const sheet = await openSheet()
    await sheet.findByText('가짜마을 푸른단지')
    sheet.getByRole('heading', { name: ADD })
    sheet.getByPlaceholderText(PLACEHOLDER)
    sheet.getByRole('button', { name: CLOSE })
    expect(namesIn(sheet)).toEqual(candidates.map((c) => c.name))
    itemOf(sheet, '가짜마을 푸른단지').getByText('예전 관심 단지, 매물 2건')
    expect(sheet.getAllByText(/예전 관심 단지/)).toHaveLength(1)
    for (const name of ['예시마을 3단지', '예시푸른 4단지']) {
      expect(itemOf(sheet, name).queryByText(/예전 관심 단지|매물/)).toBeNull()
    }
    expect(sheet.queryByText(EMPTY_SHEET)).toBeNull()
    expect(sheet.queryByText(NO_MATCH)).toBeNull()
    expect(callsOf(api, 'GET', SHEET_PATH)).toHaveLength(1)
  })

  it('US1-6: 이름의 일부를 입력하면 그 글자가 든 단지만 남고, 서버에 다시 요청하지 않는다', async () => {
    server()
    const sheet = await openSheet()
    await sheet.findByText('가짜마을 푸른단지')
    await settle()
    const sent = api.calls.length
    const type = (value: string) => fireEvent.change(sheet.getByPlaceholderText(PLACEHOLDER), { target: { value } })

    type('푸른')
    await settle()
    expect(namesIn(sheet)).toEqual(['가짜마을 푸른단지', '예시푸른 4단지'])
    expect(sheet.queryByText(NO_MATCH)).toBeNull()

    type('없는이름')
    await settle()
    expect(namesIn(sheet)).toEqual([])
    sheet.getByText(NO_MATCH)
    expect(sheet.queryByText(EMPTY_SHEET)).toBeNull()

    type('')
    await settle()
    expect(namesIn(sheet)).toEqual(candidates.map((c) => c.name))
    expect(sheet.queryByText(NO_MATCH)).toBeNull()
    expect(api.calls).toHaveLength(sent)
  })

  it('US1-8: 수집한 단지가 없으면 불러온 단지가 없다는 안내가 보인다', async () => {
    server({ sheet: sheetList([]) })
    const sheet = await openSheet()
    await sheet.findByText(EMPTY_SHEET)
    expect(sheet.queryByText(NO_MATCH)).toBeNull()
  })

  it.each([
    { label: '500', reply: serverError as Outcome },
    { label: '네트워크 오류', reply: networkError as Outcome },
  ])('시트 목록이 $label 이면 시트에 다시 시도 안내가 보이고 빈 안내는 없다', async ({ reply }) => {
    server({ sheet: reply })
    const sheet = await openSheet()
    await sheet.findByText(RETRY)
    expect(sheet.queryByText(EMPTY_SHEET)).toBeNull()
    expect(sheet.queryByText(NO_MATCH)).toBeNull()
  })

  it.each([
    { label: '200', old: sheetList([candidates[0]]) as Outcome },
    { label: '500', old: serverError as Outcome },
  ])('닫고 다시 열면 목록을 다시 요청하고, 닫기 전 요청의 늦은 $label 응답은 새 시트에 섞이지 않는다', async ({ old }) => {
    // 새 요청의 응답보다 먼저 오는 경우와 나중에 오는 경우를 모두 본다
    for (const oldFirst of [true, false]) {
      const state = server({ sheet: old })
      const stale = holdNext('GET', SHEET_PATH)
      await openSheet()
      await waitFor(() => expect(stale.held).toBe(true))
      press(CLOSE)
      await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())

      state.sheet = sheetList([candidates[1]])
      const fresh = holdNext('GET', SHEET_PATH)
      press(ADD)
      const sheet = within(await screen.findByRole('dialog', { name: ADD }))
      await waitFor(() => expect(fresh.held).toBe(true))
      expect(callsOf(api, 'GET', SHEET_PATH)).toHaveLength(2)

      for (const hold of oldFirst ? [stale, fresh] : [fresh, stale]) {
        act(() => hold.release())
        await settle()
        if (oldFirst && hold === stale) {
          expect(namesIn(sheet)).toEqual([])
          expect(sheet.queryByText(RETRY)).toBeNull()
        }
      }
      expect(namesIn(sheet)).toEqual([candidates[1].name])
      expect(sheet.queryByText(RETRY)).toBeNull()
      expect(api.unmatched).toEqual([])
      cleanup()
    }
  })

  it('US1-9: 시트의 단지를 누르면 그 단지의 단지 상세 경로가 된다', async () => {
    server()
    const sheet = await openSheet()
    fireEvent.click(await sheet.findByText('예시마을 3단지'))
    await waitFor(() => expect(window.location.pathname).toBe('/complexes/15'))
    // 단지 상세 화면의 요청은 US2의 몫이라 흉내 내지 않는다
    await settle()
    expect(window.location.pathname).toBe('/complexes/15')
    api.unmatched.splice(0, api.unmatched.length, ...api.unmatched.filter((c) => !c.path.startsWith('/api/v1/complexes/15')))
  })

  it('목록의 단지를 누르면 그 단지의 단지 상세 경로가 된다', async () => {
    server()
    openPage('/')
    fireEvent.click(await screen.findByText('예시마을 나단지'))
    await waitFor(() => expect(window.location.pathname).toBe('/complexes/11'))
    await settle()
    expect(window.location.pathname).toBe('/complexes/11')
    api.unmatched.splice(0, api.unmatched.length, ...api.unmatched.filter((c) => !c.path.startsWith('/api/v1/complexes/11')))
  })
})

describe('가족 초대 화면(US1-10, US1-11)', () => {
  const pending = { id: 7, createdAt: '2026-11-18T10:00:00+09:00', expiresAt: '2026-11-21T10:00:00+09:00', remainingDays: 3 }

  it.each([
    { label: 'owner', household: members, invitations: [], shown: ['초대 링크 만들기', '가구 삭제'], hidden: ['가구 나가기'], texts: [] },
    {
      label: 'owner, 기다리는 초대 있음',
      household: members,
      invitations: [pending],
      shown: ['취소', '가구 삭제'],
      hidden: ['가구 나가기'],
      texts: ['보낸 초대', '11월 18일 만듦, 3일 남음'],
    },
    { label: 'member', household: asMember, invitations: [], shown: ['가구 나가기'], hidden: ['초대 링크 만들기', '가구 삭제'], texts: [] },
  ])('US1-10, 004/SC-001: [$label] 가족 초대 버튼 한 번으로 /household에 002의 내용이 보이고 로그아웃은 목록에만 있다', async ({ household, invitations, shown, hidden, texts }) => {
    server({ household, invitations })
    openPage('/')
    await screen.findByRole('heading', { name: HOME })
    screen.getByRole('button', { name: LOGOUT })
    press(FAMILY)
    await screen.findByText(TITLE)
    await settle()
    expect(window.location.pathname).toBe('/household')
    screen.getByRole('heading', { name: '내 표시 이름' })
    screen.getByRole('button', { name: '저장' })
    expect(bodyText()).toContain('user1@example.com')
    for (const name of shown) screen.getByRole('button', { name })
    for (const name of hidden) expect(screen.queryByRole('button', { name })).toBeNull()
    for (const text of texts) screen.getByText(text)
    expect(screen.queryByRole('button', { name: LOGOUT })).toBeNull()
    expect(screen.queryByRole('heading', { name: HOME })).toBeNull()
  })

  it.each([
    { path: '/household/delete', household: members, confirm: '가구 삭제' },
    { path: '/household/leave', household: asMember, confirm: '나가기' },
  ])('US1-11: $path 에서 취소하면 가족 초대 화면(/household)이다', async ({ path, household, confirm }) => {
    server({ household })
    openPage(path)
    await screen.findByRole('button', { name: confirm })
    press(CANCEL)
    await screen.findByText(TITLE)
    expect(window.location.pathname).toBe('/household')
    expect(screen.queryByRole('heading', { name: HOME })).toBeNull()
  })
})

describe('가구 없는 사람(US1-12)', () => {
  it.each(['/', '/household'])('US1-12: %s 를 열면 가구 없음 화면이고 관심 단지 목록은 없다', async (path) => {
    server({ household: noHousehold })
    openPage(path)
    await screen.findByText(NO_HOUSEHOLD)
    await settle()
    expect(screen.queryByRole('heading', { name: HOME })).toBeNull()
    expect(screen.queryByRole('button', { name: ADD })).toBeNull()
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(bodyText()).not.toContain('예시마을')
    expect(callsOf(api, 'GET', SHEET_PATH)).toEqual([])
  })

  it.each([
    { label: '관심 단지 목록', open: false },
    { label: '시트 목록', open: true },
  ])('US1-12: $label 요청이 403이고 다시 읽은 가구도 403이면 /의 가구 없음 화면이다', async ({ open }) => {
    // 화면을 연 뒤 다른 탭에서 가구가 삭제되었다
    const state = server()
    if (open) {
      openPage('/')
      await screen.findByText('예시마을 가단지')
      state.household = noHousehold
      press(ADD)
    } else {
      const hold = holdNext('GET', HOUSEHOLD_PATH)
      openPage('/')
      await waitFor(() => expect(hold.held).toBe(true))
      // 첫 가구 응답(있음)은 이미 정해졌고, 그 뒤 요청부터 가구가 없다
      state.household = noHousehold
      act(() => hold.release())
    }
    await screen.findByText(NO_HOUSEHOLD)
    expect(window.location.pathname).toBe('/')
    expect(screen.queryByRole('heading', { name: HOME })).toBeNull()
  })
})
