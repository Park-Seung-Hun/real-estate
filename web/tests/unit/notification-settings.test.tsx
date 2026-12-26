/**
 * 009 T038 US2 알림 설정 화면(009 spec US2-1, US2-2, US2-5, US2-8, US2-11, FR-017, FR-018, research R10).
 * 010 T030 US2 방문 알림과 시점(010 spec US2-1~US2-4, US2-9, US2-12, FR-014, FR-015, SC-006, research R10).
 * 공개 표면: `/notification-settings`는 버튼 "<"와 제목(heading) "알림 설정"이고, 마운트하면 `GET /api/v1/me/notification-settings`를
 * 한 번 보낸다. 응답이 오면 받는 주소 안내, 체크박스 "거래 알림"과 설명, 체크박스 "방문 알림"과 설명, 묶음(group) "방문 알림 시점"의
 * 라디오 버튼 셋, 버튼 "저장"이 생긴다. "저장"은 같은 경로에 `tradeAlertOn`, `visitAlertOn`, `visitAlertLeadHours`(3, 24, 48)를
 * 늘 모두 PUT으로 보낸다. R10 문구는 각각 한 요소의 글자 전체다.
 * 401, 403, 화면을 떠난 뒤 온 응답은 notification-settings-security.test.tsx가 본다.
 */
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  bodiesOf,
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
  openPage,
  press,
  serverError,
  SETTINGS_PATH,
  settingsReply,
  settle,
  watchNavigation,
} from './api-mock'
import { checkbox, RETRY } from './listing-page'

const PAGE = '/notification-settings'
const SETTINGS = '알림 설정'
const HOME = '관심 단지'
const BACK = '<'
const ADDRESS_NOTE = '알림은 구글 로그인 이메일로 보냅니다'
const UNVERIFIED = '구글에서 검증되지 않은 이메일이라 알림을 보내지 않습니다'
const TRADE_ALERT = '거래 알림'
const TRADE_ALERT_NOTE = '관심 단지에 새 거래나 해제가 신고되면 메일을 보냅니다'
const VISIT_ALERT = '방문 알림'
const VISIT_ALERT_NOTE = '방문 일시가 있는 매물이 있으면 고른 시점에 메일을 보냅니다'
const LEAD = '방문 알림 시점'
const THREE_HOURS = '3시간 전'
const ONE_DAY = '하루 전'
const TWO_DAYS = '이틀 전'
const SAVE = '저장'
const SAVED = '저장했습니다.'

type Outcome = ReturnType<Parameters<typeof mockApi>[0]>
/** read와 save는 있으면 조회와 저장의 응답을 대신한다. */
type State = { on: boolean; visitOn: boolean; hours: number; verified: boolean; read?: Outcome; save?: Outcome }
/** 화면에서 고른 세 값: 거래 알림, 방문 알림, 시점(시간) */
type Choice = [on: boolean, visitOn: boolean, hours: number]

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

/** 저장한 값을 기억하는 서버 흉내 */
function server(initial: Partial<State> = {}) {
  const state: State = { on: true, visitOn: true, hours: 24, verified: true, ...initial }
  api = mockApi((call) => {
    if (is(call, 'GET', '/api/v1/me')) return me
    if (is(call, 'GET', '/api/v1/household')) return members
    if (is(call, 'GET', SETTINGS_PATH)) return state.read ?? settingsReply(state.on, state.verified, state.visitOn, state.hours)
    if (is(call, 'PUT', SETTINGS_PATH)) {
      if (state.save) return state.save
      const saved = JSON.parse(call.body ?? '') as ReturnType<typeof body>
      Object.assign(state, { on: saved.tradeAlertOn, visitOn: saved.visitAlertOn, hours: saved.visitAlertLeadHours })
      return noContent
    }
    return undefined
  })
  return state
}

async function openSettings() {
  openPage(PAGE)
  await screen.findByRole('checkbox', { name: TRADE_ALERT })
}

/** 비활성인 입력은 사람이 누를 수 없는데 fireEvent는 비활성 묶음 안의 입력도 누른다. */
const click = (input: HTMLInputElement) => {
  expect(input.matches(':disabled')).toBe(false)
  fireEvent.click(input)
}
const toggle = () => click(checkbox(TRADE_ALERT))
const toggleVisit = () => click(checkbox(VISIT_ALERT))
const leadGroup = () => screen.getByRole('group', { name: LEAD }) as HTMLFieldSetElement
const leads = () => within(leadGroup()).getAllByRole('radio') as HTMLInputElement[]
const lead = (name: string) => within(leadGroup()).getByRole('radio', { name }) as HTMLInputElement
const choose = (name: string) => click(lead(name))
const saves = () => bodiesOf(api, 'PUT', SETTINGS_PATH)
/** 저장 요청의 본문 */
const body = (...[tradeAlertOn, visitAlertOn, visitAlertLeadHours]: Choice) => ({ tradeAlertOn, visitAlertOn, visitAlertLeadHours })

/** 화면의 세 입력이 이 값이고 시점은 하나만 골라져 있다. */
function expectChosen(...[on, visitOn, hours]: Choice) {
  expect(checkbox(TRADE_ALERT).checked).toBe(on)
  expect(checkbox(VISIT_ALERT).checked).toBe(visitOn)
  expect([lead(THREE_HOURS), lead(ONE_DAY), lead(TWO_DAYS)].map((radio) => radio.checked)).toEqual([3, 24, 48].map((h) => h === hours))
}

/** 저장을 눌러 요청이 나간 것까지 보고 응답을 붙잡는다. */
async function holdSave() {
  const hold = holdNext('PUT', SETTINGS_PATH)
  press(SAVE)
  await waitFor(() => expect(hold.held).toBe(true))
  return hold
}

describe('화면(US2-1, US2-5)', () => {
  it('009/US2-1 009/US2-5 009/FR-017 009/FR-018: 알림이 켜진 검증된 사람에게 받는 주소 안내, 체크된 거래 알림과 설명, 저장이 보이고 검증 안내는 없다', async () => {
    server()
    await openSettings()
    await settle()
    screen.getByRole('heading', { name: SETTINGS })
    screen.getByText(ADDRESS_NOTE)
    screen.getByText(TRADE_ALERT_NOTE)
    button(SAVE)
    expect(checkbox(TRADE_ALERT).checked).toBe(true)
    expect(screen.queryByText(UNVERIFIED)).toBeNull()
    expect(screen.queryByText(SAVED)).toBeNull()
    expect(screen.queryByText(RETRY)).toBeNull()
    expect(callsOf(api, 'GET', SETTINGS_PATH)).toHaveLength(1)
  })

  it('009/FR-017: 조회 응답이 오기 전에는 뒤로 버튼과 제목만 있고 응답이 오면 내용이 보인다', async () => {
    server()
    const hold = holdNext('GET', SETTINGS_PATH)
    openPage(PAGE)
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    screen.getByRole('heading', { name: SETTINGS })
    button(BACK)
    expect(screen.queryByText(ADDRESS_NOTE)).toBeNull()
    expect(screen.queryByRole('checkbox')).toBeNull()
    expect(screen.queryByRole('button', { name: SAVE })).toBeNull()
    for (const text of [UNVERIFIED, TRADE_ALERT_NOTE, RETRY]) expect(screen.queryByText(text)).toBeNull()

    act(() => hold.release())
    await screen.findByRole('checkbox', { name: TRADE_ALERT })
    screen.getByText(ADDRESS_NOTE)
    button(SAVE)
  })

  it('009/US2-1: "<"를 누르면 관심 단지 목록이다', async () => {
    server()
    await openSettings()
    press(BACK)
    await screen.findByRole('heading', { name: HOME })
    await settle()
    expect(window.location.pathname).toBe('/')
    expect(screen.queryByRole('heading', { name: SETTINGS })).toBeNull()
  })

  it('009/US2-5 009/FR-018: 검증되지 않은 사람에게는 검증 안내가 보이고 거래 알림을 켜서 저장할 수 있다', async () => {
    server({ on: false, verified: false })
    await openSettings()
    screen.getByText(UNVERIFIED)
    toggle()
    press(SAVE)
    await screen.findByText(SAVED)
    expect(saves()).toStrictEqual([body(true, true, 24)])
    expect(checkbox(TRADE_ALERT).checked).toBe(true)
    screen.getByText(UNVERIFIED)
  })

  it('009/US2-8 009/FR-017: 조회가 500이면 안내가 보이고 체크박스와 저장은 없다', async () => {
    server({ read: serverError })
    openPage(PAGE)
    await screen.findByText(RETRY)
    screen.getByRole('heading', { name: SETTINGS })
    button(BACK)
    expect(screen.queryByRole('checkbox')).toBeNull()
    expect(screen.queryByRole('button', { name: SAVE })).toBeNull()
    expect(screen.queryByText(UNVERIFIED)).toBeNull()
  })

  it('010/US2-1 010/FR-014: 방문 알림이 켜지고 하루 전인 사람에게 거래 알림 아래로 방문 알림과 설명, 시점 셋, 저장이 차례로 보이고 저장된 값이 골라져 있다', async () => {
    server()
    await openSettings()
    expect(leads()).toHaveLength(3)
    expectInOrder(
      checkbox(TRADE_ALERT),
      screen.getByText(TRADE_ALERT_NOTE),
      checkbox(VISIT_ALERT),
      screen.getByText(VISIT_ALERT_NOTE),
      lead(THREE_HOURS),
      lead(ONE_DAY),
      lead(TWO_DAYS),
      button(SAVE),
    )
    expectChosen(true, true, 24)
  })

  it('010/US2-1 010/FR-014: 방문 알림이 꺼지고 이틀 전인 사람에게는 풀린 방문 알림과 골라진 이틀 전이 보인다', async () => {
    server({ visitOn: false, hours: 48 })
    await openSettings()
    expectChosen(true, false, 48)
  })

  it('010/US2-9: 검증되지 않은 사람에게는 검증 안내가 보이고 방문 알림과 시점을 바꿔 저장할 수 있다', async () => {
    server({ verified: false })
    await openSettings()
    screen.getByText(UNVERIFIED)
    toggleVisit()
    choose(THREE_HOURS)
    press(SAVE)
    await screen.findByText(SAVED)
    expect(saves()).toStrictEqual([body(true, false, 3)])
    expectChosen(true, false, 3)
    screen.getByText(UNVERIFIED)
  })
})

describe('저장(US2-2, US2-8, US2-11)', () => {
  it('009/US2-2 009/FR-017: 체크를 풀고 저장하면 끈 값을 보내고 "저장했습니다."가 보이며 다시 조회하지 않는다', async () => {
    server()
    await openSettings()
    toggle()
    press(SAVE)
    await screen.findByText(SAVED)
    await settle()
    expect(screen.getByRole('status').textContent).toBe(SAVED)
    expect(saves()).toStrictEqual([body(false, true, 24)])
    expect(checkbox(TRADE_ALERT).checked).toBe(false)
    expect(screen.queryByText(RETRY)).toBeNull()
    expect(callsOf(api, 'GET', SETTINGS_PATH)).toHaveLength(1)
  })

  it('010/US2-2: 방문 알림을 풀고 저장하면 세 값을 모두 보내고 "저장했습니다."가 보이며 다시 조회하지 않는다', async () => {
    server()
    await openSettings()
    toggleVisit()
    press(SAVE)
    await screen.findByText(SAVED)
    await settle()
    expect(saves()).toStrictEqual([body(true, false, 24)])
    expectChosen(true, false, 24)
    expect(callsOf(api, 'GET', SETTINGS_PATH)).toHaveLength(1)
  })

  it('010/US2-3: "3시간 전"을 골라 저장하면 세 값을 모두 보내고 "저장했습니다."가 보이며 다시 조회하지 않는다', async () => {
    server()
    await openSettings()
    choose(THREE_HOURS)
    press(SAVE)
    await screen.findByText(SAVED)
    await settle()
    expect(saves()).toStrictEqual([body(true, true, 3)])
    expectChosen(true, true, 3)
    expect(callsOf(api, 'GET', SETTINGS_PATH)).toHaveLength(1)
  })

  it('010/US2-4 010/FR-014: 방문 알림을 풀어도 시점 셋을 고를 수 있고 끈 채로 고른 시점이 저장된다', async () => {
    server()
    await openSettings()
    toggleVisit()
    expect(leadGroup().disabled).toBe(false)
    expect(leads().map((radio) => radio.disabled)).toEqual([false, false, false])
    choose(TWO_DAYS)
    press(SAVE)
    await screen.findByText(SAVED)
    expect(saves()).toStrictEqual([body(true, false, 48)])
    expectChosen(true, false, 48)
  })

  it('010/SC-006: 관심 단지 목록에서 "알림 설정", "3시간 전", "저장" 세 번을 누르면 저장 요청 하나가 나간다', async () => {
    server()
    openPage('/')
    await screen.findByRole('heading', { name: HOME })
    press(SETTINGS)
    await screen.findByRole('group', { name: LEAD })
    choose(THREE_HOURS)
    press(SAVE)
    await screen.findByText(SAVED)
    expect(saves()).toStrictEqual([body(true, true, 3)])
  })

  it('009/FR-017: 저장의 응답이 오기 전에 다시 눌러도 요청은 하나다', async () => {
    server()
    await openSettings()
    const hold = await holdSave()
    press(SAVE)
    await settle()
    expect(saves()).toHaveLength(1)

    act(() => hold.release())
    await screen.findByText(SAVED)
    expect(saves()).toHaveLength(1)
  })

  it('010/US2-12 010/FR-015: 방문 알림과 시점을 바꾼 저장의 응답이 오기 전에 다시 눌러도 요청은 하나다', async () => {
    server()
    await openSettings()
    toggleVisit()
    choose(THREE_HOURS)
    const hold = await holdSave()
    press(SAVE)
    await settle()
    expect(saves()).toHaveLength(1)

    act(() => hold.release())
    await screen.findByText(SAVED)
    expect(saves()).toStrictEqual([body(true, false, 3)])
  })

  it('009/FR-017: 저장을 새로 시작하면 응답이 오기 전에 앞의 "저장했습니다."가 없어진다', async () => {
    server()
    await openSettings()
    press(SAVE)
    await screen.findByText(SAVED)
    const hold = await holdSave()
    await settle()
    expect(screen.queryByText(SAVED)).toBeNull()

    act(() => hold.release())
    await screen.findByText(SAVED)
  })

  /** change로 바꾼 저장이 실패한 뒤 안내와 고른 값 셋(chosen)이 남고, 다시 저장하면 안내가 없어지고 성공하는지 본다. */
  async function expectFailureThenSaved(failure: Outcome, change: () => void, ...chosen: Choice) {
    const state = server({ save: failure })
    await openSettings()
    change()
    press(SAVE)
    await screen.findByText(RETRY)
    expect(screen.queryByText(SAVED)).toBeNull()
    expectChosen(...chosen)

    state.save = undefined
    const hold = await holdSave()
    await settle()
    expect(screen.queryByText(RETRY)).toBeNull()
    act(() => hold.release())
    await screen.findByText(SAVED)
    expect(screen.queryByText(RETRY)).toBeNull()
    expectChosen(...chosen)
    expect(saves()).toStrictEqual([body(...chosen), body(...chosen)])
  }

  it('009/US2-8 009/FR-017: 저장이 500이면 안내가 보이고 고른 상태가 남아 다시 저장할 수 있다', () =>
    expectFailureThenSaved(serverError, toggle, false, true, 24))

  it('009/US2-8 009/FR-017: 저장 중 연결이 끊기면 안내가 보이고 고른 상태가 남아 다시 저장할 수 있다', () =>
    expectFailureThenSaved(networkError, toggle, false, true, 24))

  const changeVisit = () => {
    toggleVisit()
    choose(TWO_DAYS)
  }

  it('010/US2-12 010/FR-015: 방문 알림과 시점을 바꾼 저장이 500이면 안내가 보이고 고른 값이 남아 다시 저장할 수 있다', () =>
    expectFailureThenSaved(serverError, changeVisit, true, false, 48))

  it('010/US2-12 010/FR-015: 방문 알림과 시점을 바꾼 저장 중 연결이 끊기면 안내가 보이고 고른 값이 남아 다시 저장할 수 있다', () =>
    expectFailureThenSaved(networkError, changeVisit, true, false, 48))

  /** 저장을 붙잡은 동안 change로 입력을 바꾸고 성공 응답을 놓는다. */
  async function saveWhileToggling(change: () => void) {
    server()
    await openSettings()
    const hold = await holdSave()
    change()
    act(() => hold.release())
    await settle()
    expect(button(SAVE).disabled).toBe(false)
    expect(saves()).toStrictEqual([body(true, true, 24)])
  }

  it('009/US2-11 009/FR-017: 저장이 진행되는 동안 체크를 바꾸면 성공해도 "저장했습니다."가 없고 바꾼 상태가 남는다', async () => {
    await saveWhileToggling(toggle)
    expect(screen.queryByText(SAVED)).toBeNull()
    expect(checkbox(TRADE_ALERT).checked).toBe(false)
  })

  it('009/US2-11 009/FR-017: 저장이 진행되는 동안 체크를 바꿨다가 되돌려도 "저장했습니다."가 없다', async () => {
    await saveWhileToggling(() => {
      toggle()
      toggle()
    })
    expect(screen.queryByText(SAVED)).toBeNull()
    expect(checkbox(TRADE_ALERT).checked).toBe(true)
  })

  it('010/US2-12 010/FR-015: 저장이 진행되는 동안 시점을 바꾸면 성공해도 "저장했습니다."가 없고 바꾼 시점이 남는다', async () => {
    await saveWhileToggling(() => choose(THREE_HOURS))
    expect(screen.queryByText(SAVED)).toBeNull()
    expectChosen(true, true, 3)
  })

  it('010/US2-12 010/FR-014: 저장한 뒤 방문 알림을 바꾸면 "저장했습니다."가 사라진다', async () => {
    server()
    await openSettings()
    press(SAVE)
    await screen.findByText(SAVED)
    toggleVisit()
    expect(screen.queryByText(SAVED)).toBeNull()
    expectChosen(true, false, 24)
  })

  it('010/US2-12 010/FR-014: 저장한 뒤 시점을 바꾸면 "저장했습니다."가 사라진다', async () => {
    server()
    await openSettings()
    press(SAVE)
    await screen.findByText(SAVED)
    choose(TWO_DAYS)
    expect(screen.queryByText(SAVED)).toBeNull()
    expectChosen(true, true, 48)
  })

  it('009/US2-1 009/US2-2 009/US2-11 009/FR-017: 저장한 뒤 체크를 바꾸면 "저장했습니다."가 사라지고, 저장하지 않은 채 나갔다 다시 열면 앞에 저장한 상태다', async () => {
    server()
    await openSettings()
    toggle()
    press(SAVE)
    await screen.findByText(SAVED)
    toggle()
    expect(screen.queryByText(SAVED)).toBeNull()
    expect(checkbox(TRADE_ALERT).checked).toBe(true)

    press(BACK)
    await screen.findByRole('heading', { name: HOME })
    press(SETTINGS)
    await screen.findByRole('checkbox', { name: TRADE_ALERT })
    expect(checkbox(TRADE_ALERT).checked).toBe(false)
    expect(screen.queryByText(SAVED)).toBeNull()
    expect(saves()).toStrictEqual([body(false, true, 24)])
  })
})
