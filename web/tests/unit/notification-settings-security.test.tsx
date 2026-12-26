/**
 * 009 T030 B5: 알림 설정 화면의 조회와 저장이 받은 401, 403과 늦은 응답(009 spec US2-6, FR-025, research R10, R11, 004 research R11).
 * 010 T022 B5: 방문 알림과 시점을 바꿔 보낸 저장과 앞 사람의 시점이 담긴 조회에도 같은 규칙이 걸린다(010 spec US2-12, FR-015, research R11).
 * 공개 표면: `/notification-settings`(제목 "알림 설정")는 마운트하면 `GET /api/v1/me/notification-settings`를 보내고, 버튼 "저장"은 같은
 * 경로에 PUT을 보낸다. 버튼 "<"는 관심 단지 목록(`/`)으로 간다. 로그인 화면은 링크 "Google 계정으로 로그인", 가구 없음 화면은
 * "아직 가구가 없습니다."다.
 * 이 파일이 보는 규칙(interest-list-security.test.tsx의 규칙 1~4와 같다):
 * 1. 401 UNAUTHENTICATED는 같은 로그인 세션이면 화면을 떠난 뒤에 와도 로그인 화면이다.
 * 2. 403 NO_HOUSEHOLD는 가구 목록(`GET /api/v1/household`)을 다시 읽는 신호다. 다시 읽은 응답이 가구 상태를 정한다.
 * 3. 그 밖의 응답은 화면을 떠난 뒤에 오면 버린다.
 * 4. 로그아웃했거나 다른 사람이 로그인한 뒤 온 앞 사람의 응답은 401과 403도 버리고, 가구 목록도 다시 읽지 않는다.
 * 모든 사례가 대상 요청의 응답을 붙잡아, 요청이 나간 것과 옮겨 간 화면이 안정된 것을 본 뒤에 놓는다.
 */
import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  bodiesOf,
  bodyText,
  holdNext,
  householdReads,
  is,
  me,
  members,
  mockApi,
  noContent,
  noHousehold,
  once,
  openPage,
  press,
  type Reply,
  serverError,
  SETTINGS_PATH,
  settingsReply,
  settle,
  unauthenticated,
  watchNavigation,
} from './api-mock'
import { checkbox, interestList, RETRY } from './listing-page'

const PAGE = '/notification-settings'
const SETTINGS = '알림 설정'
const TRADE_ALERT = '거래 알림'
const VISIT_ALERT = '방문 알림'
const THREE_HOURS = '3시간 전'
const UNVERIFIED = '구글에서 검증되지 않은 이메일이라 알림을 보내지 않습니다'
const SAVE = '저장'
const SAVED = '저장했습니다.'
const BACK = '<'
const HOME = '관심 단지'
const LISTED = '예시마을 1단지'
const LOGIN = 'Google 계정으로 로그인'
const LOGOUT = '로그아웃'
const NO_HOUSEHOLD = '아직 가구가 없습니다.'
const FAMILY = '가족 초대'
const FAMILY_TITLE = '함께 보는 사람'
const HOUSEHOLD_PATH = '/api/v1/household'
const LIST_PATH = '/api/v1/household/interest-complexes'

type State = { session: boolean; household: Reply; settings: Reply; list: Reply }
type Answer = Reply | ((s: State) => Reply)

let navigation: ReturnType<typeof watchNavigation>
let api: ReturnType<typeof mockApi>

beforeEach(() => {
  navigation = watchNavigation()
})

afterEach(async () => {
  cleanup()
  await navigation.stop()
  vi.unstubAllGlobals()
  expect(navigation.attempts).toEqual([])
  expect(api.unmatched).toEqual([])
})

/** 다른 탭에서 가구가 삭제되었다. 이 응답부터 가구 목록도 403이다. */
const householdGone = (s: State): Reply => {
  s.household = noHousehold
  return noHousehold
}

/**
 * 알림 설정 화면을 열어 대상 요청(조회 GET, 저장 PUT)을 보내고 그 응답을 붙잡는다. 붙잡은 응답은 answer 하나뿐이고 나머지 요청은
 * 서버 상태대로 답한다. answer의 401은 세션을 끝내지 않아, 다른 요청이 대신 로그인 화면으로 보내지 못한다.
 * changeVisit이면 저장하기 전에 방문 알림을 끄고 "3시간 전"을 고르며, 나간 본문에 두 값이 있는지 본다.
 */
async function sendAndHold(method: 'GET' | 'PUT', answer: Answer, changeVisit = false) {
  const state: State = { session: true, household: members, settings: settingsReply(), list: interestList }
  const first = once<State>(answer)
  api = mockApi((call) => {
    if (is(call, 'POST', '/api/v1/logout')) {
      state.session = false
      return noContent
    }
    if (!state.session) return unauthenticated
    if (is(call, method, SETTINGS_PATH)) return first(state) ?? (method === 'GET' ? state.settings : noContent)
    if (is(call, 'GET', SETTINGS_PATH)) return state.settings
    if (is(call, 'GET', '/api/v1/me')) return me
    if (is(call, 'GET', HOUSEHOLD_PATH)) return state.household
    if (is(call, 'GET', '/api/v1/household/invitations')) return { status: 200, body: { invitations: [] } }
    if (is(call, 'GET', LIST_PATH)) return state.list
    return undefined
  })
  const hold = holdNext(method, SETTINGS_PATH)
  openPage(PAGE)
  await screen.findByRole('heading', { name: SETTINGS })
  if (method === 'PUT') {
    await screen.findByRole('checkbox', { name: TRADE_ALERT })
    if (changeVisit) {
      fireEvent.click(checkbox(VISIT_ALERT))
      fireEvent.click(screen.getByRole('radio', { name: THREE_HOURS }))
    }
    press(SAVE)
  }
  await waitFor(() => expect(hold.held).toBe(true))
  if (changeVisit) {
    expect(bodiesOf(api, 'PUT', SETTINGS_PATH)).toStrictEqual([{ tradeAlertOn: true, visitAlertOn: false, visitAlertLeadHours: 3 }])
  }
  await settle()
  return { state, hold }
}

/** "<"로 떠나 관심 단지 목록이 그려져 안정될 때까지 기다린다. */
async function leave() {
  press(BACK)
  await screen.findByText(LISTED)
  await settle()
  expect(window.location.pathname).toBe('/')
}

/** "<"로 떠난 뒤 로그아웃해 로그인 화면이 될 때까지 기다린다. */
async function leaveAndLogout() {
  await leave()
  press(LOGOUT)
  await screen.findByRole('link', { name: LOGIN })
  await settle()
}

async function expectLoginScreen() {
  await screen.findByRole('link', { name: LOGIN })
  await settle()
  screen.getByRole('link', { name: LOGIN })
  expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()
  for (const name of [SETTINGS, HOME]) expect(screen.queryByRole('heading', { name })).toBeNull()
  expect(bodyText()).not.toContain(LISTED)
}

/** 가구를 다시 읽은 뒤의 가구 없음 화면이다. */
async function expectNoHouseholdScreen(readsBefore: number) {
  await screen.findByText(NO_HOUSEHOLD)
  await settle()
  screen.getByText(NO_HOUSEHOLD)
  expect(householdReads(api)).toHaveLength(readsBefore + 1)
  expect(window.location.pathname).toBe('/')
  for (const name of [SETTINGS, HOME]) expect(screen.queryByRole('heading', { name })).toBeNull()
  expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()
}

/** 떠난 뒤 온 200, 204, 500은 관심 단지 목록을 바꾸지 않는다. */
async function expectLateIgnored(method: 'GET' | 'PUT', answer: Answer, changeVisit = false) {
  const { hold } = await sendAndHold(method, answer, changeVisit)
  await leave()
  act(() => hold.release())
  await settle()
  screen.getByRole('heading', { name: HOME })
  screen.getByText(LISTED)
  expect(window.location.pathname).toBe('/')
  for (const text of [SAVED, RETRY, NO_HOUSEHOLD, LOGIN]) expect(bodyText()).not.toContain(text)
  expect(screen.queryByRole('checkbox')).toBeNull()
}

/** 로그아웃한 뒤 온 응답은 로그인 화면을 바꾸지 않고 가구 목록을 다시 읽지 않는다. */
async function expectIgnoredAfterLogout(method: 'GET' | 'PUT', answer: Answer) {
  const { hold } = await sendAndHold(method, answer)
  await leaveAndLogout()
  const reads = householdReads(api).length
  act(() => hold.release())
  await settle()
  await expectLoginScreen()
  expect(window.location.pathname).toBe('/')
  expect(householdReads(api)).toHaveLength(reads)
}

/**
 * 로그아웃한 뒤 다른 사람이 로그인했다. 로그인은 문서를 새로 여는 일이라, 앞 사람의 App을 내리고 같은 문서에 새 App을 그려 만든다.
 * 새 사람은 거래 알림을 껐고 시점이 3시간 전이며 이메일이 검증되지 않아 앞 사람(켜짐, 다른 시점, 검증됨)의 값이 섞이면 화면이 달라진다.
 */
async function expectIgnoredAfterOtherLogin(method: 'GET' | 'PUT', answer: Answer) {
  const { state, hold } = await sendAndHold(method, answer)
  await leaveAndLogout()
  cleanup()
  Object.assign(state, { session: true, household: members, settings: settingsReply(false, false, true, 3) })
  openPage(PAGE)
  await screen.findByText(UNVERIFIED)
  await settle()
  const reads = householdReads(api).length

  act(() => hold.release())
  await settle()
  screen.getByRole('heading', { name: SETTINGS })
  screen.getByText(UNVERIFIED)
  expect(checkbox(TRADE_ALERT).checked).toBe(false)
  expect((screen.getByRole('radio', { name: THREE_HOURS }) as HTMLInputElement).checked).toBe(true)
  expect(window.location.pathname).toBe(PAGE)
  for (const text of [SAVED, RETRY, NO_HOUSEHOLD, LOGIN]) expect(bodyText()).not.toContain(text)
  expect(householdReads(api)).toHaveLength(reads)
}

/**
 * 앞 사람의 401이 같은 App에서 새 로그인 세션이 시작된 뒤 온다. 새 App을 그리는 위 방법으로는 앞 App의 상태가 화면에 없어 401을
 * 버렸는지 드러나지 않으므로, 앞 App이 살아 있는 채로 세션이 바뀌는 순서를 만든다. 다른 탭에서 앞 사람이 로그아웃하고 새 사람이
 * 로그인한 사이, 이 탭은 가구 조회 500의 "다시 시도"를 눌렀고(내 정보 요청이 나감) 앞 사람의 늦은 목록 401로 로그인 화면이 된다.
 * 그 뒤 온 내 정보 200이 새 로그인 세션의 화면을 연다.
 */
async function expect401IgnoredInNewSession(method: 'GET' | 'PUT') {
  const { state, hold } = await sendAndHold(method, unauthenticated)
  state.list = unauthenticated
  const list = holdNext('GET', LIST_PATH)
  press(BACK)
  await waitFor(() => expect(list.held).toBe(true))
  state.household = serverError
  press(FAMILY)
  const retry = await screen.findByRole('button', { name: '다시 시도' })
  state.household = members
  const nextMe = holdNext('GET', '/api/v1/me')
  act(() => retry.click())
  await waitFor(() => expect(nextMe.held).toBe(true))
  act(() => list.release())
  await screen.findByRole('link', { name: LOGIN })
  act(() => nextMe.release())
  await screen.findByText(FAMILY_TITLE)
  await settle()
  const reads = householdReads(api).length

  act(() => hold.release())
  await settle()
  screen.getByText(FAMILY_TITLE)
  expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()
  expect(householdReads(api)).toHaveLength(reads)
}

describe('화면에 있을 때(규칙 1, 2)', () => {
  it('009/FR-025 009/US2-6: 조회의 401은 로그인 화면이다', async () => {
    const { hold } = await sendAndHold('GET', unauthenticated)
    act(() => hold.release())
    await expectLoginScreen()
  })

  it('009/FR-025 009/US2-6: 저장의 401은 로그인 화면이다', async () => {
    const { hold } = await sendAndHold('PUT', unauthenticated)
    act(() => hold.release())
    await expectLoginScreen()
  })

  it('009/FR-025 009/US2-6: 조회의 403 NO_HOUSEHOLD 뒤 다시 읽은 가구도 403이면 가구 없음 화면이다', async () => {
    const { hold } = await sendAndHold('GET', householdGone)
    const reads = householdReads(api).length
    act(() => hold.release())
    await expectNoHouseholdScreen(reads)
  })

  it('009/FR-025 009/US2-6: 저장의 403 NO_HOUSEHOLD 뒤 다시 읽은 가구도 403이면 가구 없음 화면이다', async () => {
    const { hold } = await sendAndHold('PUT', householdGone)
    const reads = householdReads(api).length
    act(() => hold.release())
    await expectNoHouseholdScreen(reads)
  })
})

describe('화면을 떠난 뒤, 같은 로그인 세션(규칙 1~3)', () => {
  it('009/FR-025: 떠난 뒤 온 조회 200은 관심 단지 목록을 바꾸지 않는다', () => expectLateIgnored('GET', settingsReply()))

  it('009/FR-025: 떠난 뒤 온 조회 500은 관심 단지 목록을 바꾸지 않는다', () => expectLateIgnored('GET', serverError))

  it('009/FR-025: 떠난 뒤 온 저장 204는 관심 단지 목록을 바꾸지 않는다', () => expectLateIgnored('PUT', noContent))

  it('009/FR-025: 떠난 뒤 온 저장 500은 관심 단지 목록을 바꾸지 않는다', () => expectLateIgnored('PUT', serverError))

  it('009/FR-025 009/US2-6: 떠난 뒤 온 조회 401은 로그인 화면이다', async () => {
    const { hold } = await sendAndHold('GET', unauthenticated)
    await leave()
    act(() => hold.release())
    await expectLoginScreen()
  })

  it('009/FR-025 009/US2-6: 떠난 뒤 온 저장 401은 로그인 화면이다', async () => {
    const { hold } = await sendAndHold('PUT', unauthenticated)
    await leave()
    act(() => hold.release())
    await expectLoginScreen()
  })

  it('009/FR-025 009/US2-6: 떠난 뒤 온 조회 403 NO_HOUSEHOLD는 가구를 다시 읽어 가구 없음 화면이다', async () => {
    const { hold } = await sendAndHold('GET', householdGone)
    await leave()
    const reads = householdReads(api).length
    act(() => hold.release())
    await expectNoHouseholdScreen(reads)
  })

  it('009/FR-025 009/US2-6: 떠난 뒤 온 저장 403 NO_HOUSEHOLD는 가구를 다시 읽어 가구 없음 화면이다', async () => {
    const { hold } = await sendAndHold('PUT', householdGone)
    await leave()
    const reads = householdReads(api).length
    act(() => hold.release())
    await expectNoHouseholdScreen(reads)
  })

  it('010/FR-015 010/US2-12: 방문 알림과 시점을 바꿔 저장하고 떠난 뒤 온 204는 관심 단지 목록을 바꾸지 않는다', () =>
    expectLateIgnored('PUT', noContent, true))

  it('010/FR-015 010/US2-12: 방문 알림과 시점을 바꿔 저장하고 떠난 뒤 온 500은 관심 단지 목록을 바꾸지 않는다', () =>
    expectLateIgnored('PUT', serverError, true))

  it('010/FR-015 010/US2-12: 방문 알림과 시점을 바꿔 저장하고 떠난 뒤 온 401은 로그인 화면이다', async () => {
    const { hold } = await sendAndHold('PUT', unauthenticated, true)
    await leave()
    act(() => hold.release())
    await expectLoginScreen()
  })

  it('010/FR-015 010/US2-12: 방문 알림과 시점을 바꿔 저장하고 떠난 뒤 온 403 NO_HOUSEHOLD는 가구를 다시 읽어 가구 없음 화면이다', async () => {
    const { hold } = await sendAndHold('PUT', householdGone, true)
    await leave()
    const reads = householdReads(api).length
    act(() => hold.release())
    await expectNoHouseholdScreen(reads)
  })
})

describe('로그아웃한 뒤(규칙 4)', () => {
  it('009/FR-025: 로그아웃한 뒤 온 조회 401은 버린다', () => expectIgnoredAfterLogout('GET', unauthenticated))

  it('009/FR-025: 로그아웃한 뒤 온 저장 401은 버린다', () => expectIgnoredAfterLogout('PUT', unauthenticated))

  it('009/FR-025: 로그아웃한 뒤 온 조회 403 NO_HOUSEHOLD는 버린다', () => expectIgnoredAfterLogout('GET', noHousehold))

  it('009/FR-025: 로그아웃한 뒤 온 저장 403 NO_HOUSEHOLD는 버린다', () => expectIgnoredAfterLogout('PUT', noHousehold))
})

describe('다른 사람이 로그인한 뒤(규칙 4)', () => {
  it('010/FR-015 010/US2-12 009/FR-025: 다른 사람이 로그인한 뒤 온 앞 사람의 조회 200은 버린다', () =>
    expectIgnoredAfterOtherLogin('GET', settingsReply(true, true, true, 48)))

  it('009/FR-025: 다른 사람이 로그인한 뒤 온 앞 사람의 저장 204는 버린다', () =>
    expectIgnoredAfterOtherLogin('PUT', noContent))

  it('009/FR-025: 다른 사람이 로그인한 뒤 온 앞 사람의 조회 401은 버린다', () =>
    expectIgnoredAfterOtherLogin('GET', unauthenticated))

  it('009/FR-025: 다른 사람이 로그인한 뒤 온 앞 사람의 저장 401은 버린다', () =>
    expectIgnoredAfterOtherLogin('PUT', unauthenticated))

  it('009/FR-025: 다른 사람이 로그인한 뒤 온 앞 사람의 조회 403 NO_HOUSEHOLD는 버린다', () =>
    expectIgnoredAfterOtherLogin('GET', noHousehold))

  it('009/FR-025: 다른 사람이 로그인한 뒤 온 앞 사람의 저장 403 NO_HOUSEHOLD는 버린다', () =>
    expectIgnoredAfterOtherLogin('PUT', noHousehold))

  it('009/FR-025: 앱이 살아 있는 채 새 로그인 세션이 시작된 뒤 온 앞 세션의 조회 401은 버린다', () =>
    expect401IgnoredInNewSession('GET'))

  it('009/FR-025: 앱이 살아 있는 채 새 로그인 세션이 시작된 뒤 온 앞 세션의 저장 401은 버린다', () =>
    expect401IgnoredInNewSession('PUT'))
})
