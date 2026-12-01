/**
 * T018 B11(목록 몫): 관심 단지 목록과 단지 추가 시트의 단지 목록 요청의 401, 403과 늦은 응답(research R11, 002 research R14).
 * 공개 표면: 가구 있음의 `/`는 제목(heading) "관심 단지"이고 마운트하면 `GET /api/v1/household/interest-complexes`를 보낸다.
 * 버튼 "단지 추가"를 누르면 같은 화면에 시트(제목 "단지 추가")가 열리고 `GET /api/v1/complexes`를 보낸다. 버튼 "가족 초대"는
 * `/household`(제목 "함께 보는 사람"이 보이는 가족 초대 화면)로 간다. 로그인 화면은 링크 "Google 계정으로 로그인", 가구 없음 화면은
 * "아직 가구가 없습니다."와 버튼 "가구 만들기"다.
 * 이 파일이 보는 규칙(research R11의 새 화면 늦은 응답 규칙, 002 research R14 흐름도 아래 문단):
 * 1. 401 UNAUTHENTICATED는 같은 로그인 세대면 어느 화면에서 받든, 그 화면을 떠난 뒤에 와도 로그인 화면이다.
 * 2. 403 NO_HOUSEHOLD는 목록(`GET /api/v1/household`)을 다시 읽는 신호다. 받은 것만으로 가구 없음 화면으로 바꾸지 않고, 다시 읽은
 *    응답이 가구 상태를 정한다. `/`에서는 화면을 내리지 않고, 가족 초대 화면(`/household`)에서는 화면을 옮기지 않고 그 자리에서 읽는다.
 * 3. 그 밖의 응답은 화면을 떠난 뒤에 오면 버린다.
 * 4. 로그인 화면으로 바뀐 뒤(로그아웃) 온 응답은 앱 상태를 바꾸지 않고 목록도 다시 읽지 않는다(002의 로그인 세대).
 * 흉내 서버는 요청을 받은 순간 상태를 정한다. 다시 읽기를 확인하는 테스트는 다시 읽는 요청도 붙잡아, 가구 없음 화면을 잠깐 그렸다가
 * 다시 읽은 200으로 곧 복구하는 구현이 가려지지 않게 한다.
 */
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { App } from '../../src/App'
import {
  type ApiCall,
  holdNext,
  me,
  members,
  mockApi,
  noContent,
  noHousehold,
  type Reply,
  settle,
  unauthenticated,
  watchNavigation,
} from './api-mock'

const LOGIN = 'Google 계정으로 로그인'
const LOGOUT = '로그아웃'
const NO_HOUSEHOLD = '아직 가구가 없습니다.'
const CREATE = '가구 만들기'
const HOME = '관심 단지'
const ADD = '단지 추가'
const FAMILY = '가족 초대'
const TITLE = '함께 보는 사람'
const RETRY = '잠시 후 다시 시도해 주세요.'
const HOUSEHOLD_PATH = '/api/v1/household'
const INVITATIONS_PATH = '/api/v1/household/invitations'
const LIST_PATH = '/api/v1/household/interest-complexes'
const SHEET_PATH = '/api/v1/complexes'

// 계약(specs/004-interest-listings/contracts/openapi.yaml)의 형식을 따른 가짜 값
const LISTED = '예시마을 1단지'
const CANDIDATE = '예시마을 3단지'
const interestList: Reply = {
  status: 200,
  body: {
    interestComplexes: [
      {
        complexId: 11,
        name: LISTED,
        listingCount: 2,
        latestTrade: { dealDate: '2026-09-12', exclusiveArea: 84.97, amount: 92000, canceled: false },
      },
    ],
  },
}
const candidates: Reply = { status: 200, body: { complexes: [{ complexId: 13, name: CANDIDATE, remainingListingCount: 0 }] } }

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

function openAt(path: string) {
  window.history.replaceState(null, '', path)
  render(<App />)
}

const is = (call: ApiCall, method: string, path: string) => call.method === method && call.path === path
const callsOf = (method: string, path: string) => api.calls.filter((c) => is(c, method, path))
const householdReads = () => callsOf('GET', HOUSEHOLD_PATH)
const bodyText = () => document.body.textContent ?? ''
const press = (name: string) => fireEvent.click(screen.getByRole('button', { name }))

type State = { session: boolean; household: Reply }

/**
 * 로그인과 가구 상태를 갖는 서버 흉내. routes(`'METHOD path'`)가 기본 응답보다 먼저다. 로그아웃 뒤에는 모든 요청이 401이다.
 * 401 UNAUTHENTICATED를 돌려주는 route는 세션을 끝내지 않는다(그 요청의 401만 흉내 내어, 다시 읽은 목록으로 복구되는 구현을 가려낸다).
 */
function server(routes: Record<string, (s: State) => Outcome> = {}) {
  const state: State = { session: true, household: members }
  const handler = (call: ApiCall): Outcome => {
    if (is(call, 'POST', '/api/v1/logout')) {
      state.session = false
      return noContent
    }
    if (!state.session) return unauthenticated
    const route = routes[`${call.method} ${call.path}`]
    if (route) return route(state)
    if (is(call, 'GET', '/api/v1/me')) return me
    if (is(call, 'GET', HOUSEHOLD_PATH)) return state.household
    if (is(call, 'GET', INVITATIONS_PATH)) return { status: 200, body: { invitations: [] } }
    if (is(call, 'GET', LIST_PATH)) return interestList
    if (is(call, 'GET', SHEET_PATH)) return candidates
    return undefined
  }
  return { state, handler }
}

/** 처음 한 번만 reply, 그 뒤는 기본 응답 */
function once(reply: Reply | ((s: State) => Reply)) {
  let used = false
  return (s: State): Outcome => {
    if (used) return undefined
    used = true
    return typeof reply === 'function' ? reply(s) : reply
  }
}

/** 첫 화면을 열어 관심 단지 목록이 그려진 뒤 단지 추가를 누른다(시트 요청이 나간다). */
async function openSheet() {
  openAt('/')
  await screen.findByText(LISTED, { exact: false })
  await settle()
  press(ADD)
}

/** 대상 요청이 나가게 한다. list는 첫 화면을 열고, sheet는 목록이 그려진 뒤 단지 추가를 누른다. */
async function send(target: 'list' | 'sheet') {
  if (target === 'list') openAt('/')
  else await openSheet()
  await waitFor(() => expect(callsOf('GET', target === 'list' ? LIST_PATH : SHEET_PATH)).toHaveLength(1))
}

const targets = [
  { label: '관심 단지 목록', target: 'list' as const, route: `GET ${LIST_PATH}` },
  { label: '단지 추가 시트 목록', target: 'sheet' as const, route: `GET ${SHEET_PATH}` },
]

/** 로그인 화면뿐이다. 가구 없음 화면, 관심 단지 목록, 가족 초대 화면, 단지 이름, 이메일이 없다. */
async function expectOnlyLoginScreen() {
  await settle()
  screen.getByRole('link', { name: LOGIN })
  expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()
  expect(screen.queryByRole('button', { name: CREATE })).toBeNull()
  expect(screen.queryByRole('heading', { name: HOME })).toBeNull()
  expect(screen.queryByRole('heading', { name: ADD })).toBeNull()
  expect(screen.queryByText(TITLE)).toBeNull()
  for (const text of [LISTED, CANDIDATE, 'user1@example.com']) expect(bodyText()).not.toContain(text)
}

describe('401 UNAUTHENTICATED(규칙 1)', () => {
  it.each(targets)('$label 의 401이면 로그인 화면이다', async ({ target, route }) => {
    const { handler } = server({ [route]: () => unauthenticated })
    api = mockApi(handler)
    await send(target)
    await screen.findByRole('link', { name: LOGIN })
    await expectOnlyLoginScreen()
  })

  it('관심 단지 목록의 401이 가족 초대 화면으로 옮긴 뒤 와도 로그인 화면이다', async () => {
    const { handler } = server({ [`GET ${LIST_PATH}`]: () => unauthenticated })
    api = mockApi(handler)
    const hold = holdNext('GET', LIST_PATH)
    openAt('/')
    await screen.findByRole('heading', { name: HOME })
    await waitFor(() => expect(hold.held).toBe(true))
    press(FAMILY)
    await screen.findByText(TITLE)
    await settle()
    expect(window.location.pathname).toBe('/household')

    act(() => hold.release())
    await screen.findByRole('link', { name: LOGIN })
    await expectOnlyLoginScreen()
    expect(callsOf('GET', LIST_PATH)).toHaveLength(1)
  })
})

describe('403 NO_HOUSEHOLD는 다시 읽기 신호(규칙 2)', () => {
  it.each(targets)('$label 의 403 뒤 다시 읽은 목록이 가구 있음이면 가구 없음 화면이 되지 않는다', async ({ target, route }) => {
    // 그 요청을 받은 순간에는 가구가 없었고, 다시 읽기 전에 다른 탭에서 가구를 다시 만든 경우다
    const { handler } = server({ [route]: once(noHousehold) })
    api = mockApi(handler)
    const first = target === 'list' ? holdNext('GET', LIST_PATH) : undefined
    if (first) {
      openAt('/')
      await waitFor(() => expect(first.held).toBe(true))
      await settle()
    } else {
      openAt('/')
      await screen.findByText(LISTED, { exact: false })
      await settle()
    }
    const reads = householdReads().length
    const reread = holdNext('GET', HOUSEHOLD_PATH)
    if (first) act(() => first.release())
    else press(ADD)

    // 다시 읽는 요청이 나가고, 그 응답이 오기 전에는 가구 없음 화면이 아니다
    await waitFor(() => expect(reread.held).toBe(true))
    await settle()
    expect(householdReads()).toHaveLength(reads + 1)
    expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()
    expect(screen.queryByRole('button', { name: CREATE })).toBeNull()
    expect(window.location.pathname).toBe('/')

    act(() => reread.release())
    await screen.findByRole('heading', { name: HOME })
    await settle()
    screen.getByRole('heading', { name: HOME })
    expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()
    expect(screen.queryByRole('button', { name: CREATE })).toBeNull()
    expect(window.location.pathname).toBe('/')
    // 403을 받은 그 목록 자리(시트면 시트 안)에 다시 시도 안내가 보인다. 빈 채로 남지 않는다
    within(target === 'list' ? document.body : screen.getByRole('dialog')).getByText(RETRY)
  })

  it.each(targets)('$label 의 403 뒤 다시 읽은 목록도 403이면 가구 없음 화면이다', async ({ target, route }) => {
    // 다른 탭에서 가구가 삭제되었다. 그 요청을 받은 순간부터 목록도 403이다
    const { handler } = server({
      [route]: once((s) => {
        s.household = noHousehold
        return noHousehold
      }),
    })
    api = mockApi(handler)
    await send(target)
    await screen.findByText(NO_HOUSEHOLD)
    await settle()
    // 가구 없음 화면은 403을 받은 뒤 다시 읽은 목록이 정한 것이다
    const at = api.calls.findIndex((c) => is(c, 'GET', target === 'list' ? LIST_PATH : SHEET_PATH))
    expect(api.calls.slice(at + 1).some((c) => is(c, 'GET', HOUSEHOLD_PATH))).toBe(true)
    expect(window.location.pathname).toBe('/')
    expect(screen.queryByRole('heading', { name: HOME })).toBeNull()
    expect(bodyText()).not.toContain(LISTED)
  })
})

describe('화면을 떠난 뒤 온 응답(규칙 2, 3)', () => {
  it('관심 단지 목록 200이 가족 초대 화면으로 옮긴 뒤 와도 그 화면 그대로다', async () => {
    const { handler } = server()
    api = mockApi(handler)
    const hold = holdNext('GET', LIST_PATH)
    openAt('/')
    await screen.findByRole('heading', { name: HOME })
    await waitFor(() => expect(hold.held).toBe(true))
    press(FAMILY)
    await screen.findByText(TITLE)
    await settle()

    act(() => hold.release())
    await settle()
    expect(window.location.pathname).toBe('/household')
    screen.getByText(TITLE)
    expect(screen.queryByRole('heading', { name: HOME })).toBeNull()
    expect(bodyText()).not.toContain(LISTED)
    expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()
  })

  it('관심 단지 목록 403이 가족 초대 화면으로 옮긴 뒤 오면 그 자리에서 다시 읽고 화면을 옮기지 않는다', async () => {
    const { handler } = server({ [`GET ${LIST_PATH}`]: once(noHousehold) })
    api = mockApi(handler)
    const hold = holdNext('GET', LIST_PATH)
    openAt('/')
    await screen.findByRole('heading', { name: HOME })
    await waitFor(() => expect(hold.held).toBe(true))
    press(FAMILY)
    await screen.findByText(TITLE)
    await settle()
    const reads = householdReads().length
    const reread = holdNext('GET', HOUSEHOLD_PATH)

    act(() => hold.release())
    await waitFor(() => expect(reread.held).toBe(true))
    await settle()
    expect(householdReads()).toHaveLength(reads + 1)
    expect(window.location.pathname).toBe('/household')
    screen.getByText(TITLE)
    expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()
    expect(screen.queryByRole('button', { name: CREATE })).toBeNull()

    act(() => reread.release())
    await settle()
    expect(window.location.pathname).toBe('/household')
    screen.getByText(TITLE)
    expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()
    expect(screen.queryByRole('heading', { name: HOME })).toBeNull()
  })
})

describe('로그인 화면으로 바뀐 뒤 온 응답(규칙 4)', () => {
  it('로그아웃 뒤 늦게 온 관심 단지 목록 403은 로그인 화면을 바꾸지 않고 목록도 다시 읽지 않는다', async () => {
    const { handler } = server({ [`GET ${LIST_PATH}`]: () => noHousehold })
    api = mockApi(handler)
    const hold = holdNext('GET', LIST_PATH)
    openAt('/')
    await screen.findByRole('heading', { name: HOME })
    await waitFor(() => expect(hold.held).toBe(true))
    press(LOGOUT)
    await screen.findByRole('link', { name: LOGIN })
    await settle()
    const reads = householdReads().length

    act(() => hold.release())
    await expectOnlyLoginScreen()
    expect(householdReads()).toHaveLength(reads)
    expect(callsOf('POST', '/api/v1/logout')).toHaveLength(1)
  })
})
