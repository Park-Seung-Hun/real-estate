/**
 * T048 탈퇴 확인 화면 테스트(spec US3-1, US3-2, US3-3, FR-016, research R13, tasks T047).
 *
 * 공개 표면은 login.test.tsx 맨 위 주석과 같다(`App`을 경로를 정해 그림, 자료는 전역 fetch).
 * 이 파일이 더 기대하는 것:
 * - 탈퇴 확인 화면의 경로는 `/withdraw`이고(R13), 가구 없음 화면의 "탈퇴"는 문서 이동 없이 이 화면을 연다.
 * - 확인 화면의 "탈퇴"와 "취소"는 버튼이다. 탈퇴는 `DELETE /api/v1/me` 한 번, 취소는 요청 없이 가구 없음 화면이다.
 * - 탈퇴 요청 결과(메인 결정): 응답 전에 다시 눌러도 요청은 한 번, 오류로 끝나면 다시 누를 수 있음,
 *   401 UNAUTHENTICATED면 로그인 화면, 그 밖의 오류(403, 500, 네트워크 끊김)면 화면 글자에 안내
 *   "잠시 후 다시 시도해 주세요."만 더해짐(research R13, 저장소 소유자 2026-11-16 확정).
 */
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { App } from '../../src/App'
import {
  type ApiCall,
  hasHousehold,
  me,
  mockApi,
  networkError,
  noContent,
  noHousehold,
  originRejected,
  type Reply,
  serverError,
  settle,
  unauthenticated,
  watchNavigation,
} from './api-mock'

const NO_HOUSEHOLD = '아직 가구가 없습니다.'
const WITHDRAW = '탈퇴'
const CANCEL = '취소'
const WITHDRAW_NOTICE = '탈퇴하면 계정, 로그인 이메일, 표시 이름, 알림 설정, 알림 발송 기록과 모든 기기의 로그인 상태가 삭제되며 되돌릴 수 없습니다.'
const LOGIN = 'Google 계정으로 로그인'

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
  for (const call of api.calls) {
    expect(call.sameOrigin).toBe(true)
    expect([undefined, 'same-origin']).toContain(call.credentials)
  }
})

function openAt(path: string) {
  window.history.replaceState(null, '', path)
  render(<App />)
}

/** 가구 없음 화면의 "탈퇴"는 버튼이나 화면 안 이동 링크일 수 있다. */
function getControl(name: string) {
  return screen.queryByRole('button', { name }) ?? screen.getByRole('link', { name })
}

function deleteCalls() {
  return api.calls.filter((call) => call.method === 'DELETE' && call.path === '/api/v1/me')
}

/** 탈퇴하기 전에는 로그인 상태, DELETE 204 뒤에는 로그인 상태 없음. */
function withdrawable() {
  let session = true
  return (call: ApiCall) => {
    if (call.method === 'GET' && call.path === '/api/v1/me') return session ? me : unauthenticated
    if (call.method === 'GET' && call.path === '/api/v1/household') return noHousehold
    if (call.method === 'DELETE' && call.path === '/api/v1/me') {
      session = false
      return noContent
    }
    return undefined
  }
}

async function expectConfirmScreen() {
  await screen.findByText(WITHDRAW_NOTICE)
  screen.getByRole('button', { name: WITHDRAW })
  screen.getByRole('button', { name: CANCEL })
  expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()
}

describe('탈퇴 확인 화면', () => {
  it('US3-1: 가구 없음 화면의 탈퇴를 누르면 요청 없이 확인 화면이 먼저 보인다', async () => {
    api = mockApi(withdrawable())
    openAt('/')
    await screen.findByText(NO_HOUSEHOLD)
    fireEvent.click(getControl(WITHDRAW))
    await expectConfirmScreen()
    expect(window.location.pathname).toBe('/withdraw')
    await settle()
    expect(deleteCalls()).toEqual([])
  })

  it('001/US3-1 009/FR-021: /withdraw 를 열면 확인 화면이고 열기만 해서는 탈퇴 요청을 보내지 않는다', async () => {
    api = mockApi(withdrawable())
    openAt('/withdraw')
    await expectConfirmScreen()
    await settle()
    expect(deleteCalls()).toEqual([])
  })

  it('US3-2: 취소하면 요청 없이 가구 없음 화면으로 돌아간다', async () => {
    api = mockApi(withdrawable())
    openAt('/')
    await screen.findByText(NO_HOUSEHOLD)
    fireEvent.click(getControl(WITHDRAW))
    await expectConfirmScreen()
    fireEvent.click(screen.getByRole('button', { name: CANCEL }))
    await screen.findByText(NO_HOUSEHOLD)
    expect(screen.queryByText(WITHDRAW_NOTICE)).toBeNull()
    await settle()
    expect(
      api.calls.filter((call) => !(call.method === 'GET' && ['/api/v1/me', '/api/v1/household'].includes(call.path))),
    ).toEqual([])
  })

  it('US3-3: 확인 화면에서 탈퇴하면 DELETE /api/v1/me 한 번 뒤 로그인 화면이다', async () => {
    api = mockApi(withdrawable())
    openAt('/')
    await screen.findByText(NO_HOUSEHOLD)
    fireEvent.click(getControl(WITHDRAW))
    await expectConfirmScreen()
    expect(deleteCalls()).toEqual([])
    fireEvent.click(screen.getByRole('button', { name: WITHDRAW }))
    await screen.findByRole('link', { name: LOGIN })
    expect(screen.queryByText(WITHDRAW_NOTICE)).toBeNull()
    expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()
    await settle()
    expect(deleteCalls()).toHaveLength(1)
  })
})

type Outcome = Reply | typeof networkError

/** DELETE 응답을 차례로 정한다. 비면 204. 로그인 상태는 204나 401 뒤에 없어진다. */
function deleteReplies(...replies: Outcome[]) {
  let session = true
  return (call: ApiCall): Outcome | undefined => {
    if (call.method === 'GET' && call.path === '/api/v1/me') return session ? me : unauthenticated
    if (call.method === 'GET' && call.path === '/api/v1/household') return noHousehold
    if (call.method === 'DELETE' && call.path === '/api/v1/me') {
      const reply = replies.shift() ?? noContent
      if (reply !== networkError && (reply.status === 204 || reply.status === 401)) session = false
      return reply
    }
    return undefined
  }
}

/** mockApi가 만든 fetch를 감싸 첫 DELETE 응답을 release()까지 미룬다(요청은 mockApi가 바로 기록한다). */
function holdFirstDelete() {
  const inner = globalThis.fetch
  let release!: () => void
  const gate = new Promise<void>((resolve) => (release = resolve))
  let held = false
  vi.stubGlobal('fetch', async (input: RequestInfo | URL, init?: RequestInit) => {
    const response = inner(input, init)
    const method = (init?.method ?? (input instanceof Request ? input.method : 'GET')).toUpperCase()
    if (method === 'DELETE' && !held) {
      held = true
      response.catch(() => {})
      await gate
    }
    return response
  })
  return { release }
}

async function openConfirm() {
  openAt('/withdraw')
  await expectConfirmScreen()
  await settle()
}

describe('탈퇴 요청 결과 (메인 결정)', () => {
  it('US3-3: 응답 전에 다시 눌러도 DELETE 는 한 번이고, 오류로 끝나면 다시 눌러 두 번째 요청이 간다', async () => {
    api = mockApi(deleteReplies(serverError, noContent))
    const { release } = holdFirstDelete()
    await openConfirm()
    fireEvent.click(screen.getByRole('button', { name: WITHDRAW }))
    await settle()
    expect(deleteCalls()).toHaveLength(1)
    // 응답 전 다시 누름. 버튼이 사라졌거나 막혔어도 된다
    const again = screen.queryByRole('button', { name: WITHDRAW })
    if (again) fireEvent.click(again)
    await settle()
    expect(deleteCalls()).toHaveLength(1)

    release()
    await settle()
    await screen.findByText(WITHDRAW_NOTICE)
    fireEvent.click(screen.getByRole('button', { name: WITHDRAW }))
    await screen.findByRole('link', { name: LOGIN })
    await settle()
    expect(deleteCalls()).toHaveLength(2)
  })

  it('US3-3: 탈퇴 요청이 401 UNAUTHENTICATED 면 로그인 화면이다', async () => {
    api = mockApi(deleteReplies(unauthenticated))
    await openConfirm()
    fireEvent.click(screen.getByRole('button', { name: WITHDRAW }))
    await screen.findByRole('link', { name: LOGIN })
    expect(screen.queryByText(WITHDRAW_NOTICE)).toBeNull()
    await settle()
    expect(deleteCalls()).toHaveLength(1)
  })

  it.each([
    { label: '403 ORIGIN_REJECTED', reply: originRejected as Outcome },
    { label: '500', reply: serverError },
    { label: '네트워크 끊김', reply: networkError },
  ])('탈퇴 요청이 $label 로 끝나면 확인 화면의 글자는 요청 전에 오류 안내만 더해진다', async ({ reply }) => {
    api = mockApi(deleteReplies(reply))
    await openConfirm()
    const before = document.body.textContent
    expect(before).toContain(WITHDRAW_NOTICE)
    fireEvent.click(screen.getByRole('button', { name: WITHDRAW }))
    await settle()
    expect(deleteCalls()).toHaveLength(1)
    // research R13(2026-11-16): 오류면 안내 한 줄만 더한다. 2회차의 "안내 없음" 결정을 바꿨다
    expect(document.body.textContent).toBe(before!.replace(WITHDRAW_NOTICE, WITHDRAW_NOTICE + '잠시 후 다시 시도해 주세요.'))
    screen.getByText(WITHDRAW_NOTICE)
    screen.getByRole('button', { name: WITHDRAW })
    screen.getByRole('button', { name: CANCEL })
    expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()
    expect(window.location.pathname).toBe('/withdraw')
  })
})

const RETRY_NOTICE = '잠시 후 다시 시도해 주세요.'
const REAUTH_NOTICE = '탈퇴하려면 구글 계정을 한 번 더 확인해야 합니다.'
const reauthRequired: Reply = {
  status: 401,
  body: {
    type: 'https://example.com/problems/reauth-required',
    title: '구글 계정 확인이 필요합니다',
    status: 401,
    detail: '구글 계정을 한 번 더 확인한 뒤 다시 시도해 주세요.',
    code: 'REAUTH_REQUIRED',
  },
}

/** DELETE 응답을 차례로 정하고 로그인 상태는 항상 유지한다. */
function keepSession(...replies: Outcome[]) {
  return (call: ApiCall): Outcome | undefined => {
    if (call.method === 'GET' && call.path === '/api/v1/me') return me
    if (call.method === 'GET' && call.path === '/api/v1/household') return noHousehold
    if (call.method === 'DELETE' && call.path === '/api/v1/me') return replies.shift() ?? noContent
    return undefined
  }
}

describe('탈퇴 요청 오류 안내', () => {
  it.each([
    { label: '403 ORIGIN_REJECTED', reply: originRejected as Outcome },
    { label: '500', reply: serverError },
    { label: '네트워크 끊김', reply: networkError },
  ])('탈퇴 요청이 $label 로 끝나면 확인 화면에 오류 안내가 보이고 다시 누를 수 있다', async ({ reply }) => {
    api = mockApi(keepSession(reply, reply))
    await openConfirm()
    fireEvent.click(screen.getByRole('button', { name: WITHDRAW }))
    await screen.findByText(RETRY_NOTICE)
    screen.getByText(WITHDRAW_NOTICE)
    screen.getByRole('button', { name: WITHDRAW })
    screen.getByRole('button', { name: CANCEL })
    expect(deleteCalls()).toHaveLength(1)
    fireEvent.click(screen.getByRole('button', { name: WITHDRAW }))
    await settle()
    expect(deleteCalls()).toHaveLength(2)
  })

  it('500 뒤에 REAUTH_REQUIRED 가 오면 재인증 안내만 보인다', async () => {
    api = mockApi(keepSession(serverError, reauthRequired))
    await openConfirm()
    fireEvent.click(screen.getByRole('button', { name: WITHDRAW }))
    await screen.findByText(RETRY_NOTICE)
    fireEvent.click(screen.getByRole('button', { name: WITHDRAW }))
    await screen.findByText(REAUTH_NOTICE)
    expect(screen.queryByText(RETRY_NOTICE)).toBeNull()
  })

  it('REAUTH_REQUIRED 뒤에 500 이 오면 오류 안내만 보인다', async () => {
    api = mockApi(keepSession(reauthRequired, serverError))
    await openConfirm()
    fireEvent.click(screen.getByRole('button', { name: WITHDRAW }))
    await screen.findByText(REAUTH_NOTICE)
    fireEvent.click(screen.getByRole('button', { name: WITHDRAW }))
    await screen.findByText(RETRY_NOTICE)
    expect(screen.queryByText(REAUTH_NOTICE)).toBeNull()
  })
})

const HAS_HOUSEHOLD_NOTICE = '가구를 나가거나 삭제한 뒤 탈퇴할 수 있습니다.'
const TITLE = '함께 보는 사람'
const HOME = '관심 단지'

// code만 HAS_HOUSEHOLD가 아닌 409
const otherConflict: Reply = {
  status: 409,
  body: {
    type: 'https://example.com/problems/conflict',
    title: '충돌했습니다',
    status: 409,
    detail: '계약 예시',
    code: 'SOMETHING_ELSE',
  },
}

const owner2: Reply = {
  status: 200,
  body: {
    members: [
      { userId: 1, displayName: '엄마', role: 'owner', loginEmail: 'user1@example.com', emailVerified: true, me: true },
      { userId: 2, displayName: '아빠', role: 'member', loginEmail: 'user2@example.com', emailVerified: false, me: false },
    ],
  },
}

const asMember: Reply = {
  status: 200,
  body: {
    members: [
      { userId: 1, displayName: '민지', role: 'owner', loginEmail: 'owner@example.com', emailVerified: true, me: false },
      { userId: 2, displayName: '엄마', role: 'member', loginEmail: 'user1@example.com', emailVerified: true, me: true },
    ],
  },
}

/** 가구가 있는 로그인 사람. DELETE /api/v1/me 응답을 차례로 정하고 비면 204다. */
function withHousehold(household: Reply, ...replies: Outcome[]) {
  return (call: ApiCall): Outcome | undefined => {
    if (call.method === 'GET' && call.path === '/api/v1/me') return me
    if (call.method === 'GET' && call.path === '/api/v1/household') return household
    if (call.method === 'GET' && call.path === '/api/v1/household/invitations') return { status: 200, body: { invitations: [] } }
    if (call.method === 'DELETE' && call.path === '/api/v1/me') return replies.shift() ?? noContent
    return undefined
  }
}

describe('가구가 있는 사람의 탈퇴 (US4-7)', () => {
  it.each([
    { label: 'owner', household: owner2 },
    { label: 'member', household: asMember },
  ])('US4-7: $label 의 관심 단지 목록과 가족 초대 화면에는 탈퇴 버튼이나 링크가 없다', async ({ household }) => {
    api = mockApi(withHousehold(household))
    openAt('/')
    await screen.findByRole('heading', { name: HOME })
    await settle()
    expect(screen.queryByRole('button', { name: /탈퇴/ })).toBeNull()
    expect(screen.queryByRole('link', { name: /탈퇴/ })).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: '가족 초대' }))
    await screen.findByText(TITLE)
    await settle()
    expect(screen.queryByRole('button', { name: /탈퇴/ })).toBeNull()
    expect(screen.queryByRole('link', { name: /탈퇴/ })).toBeNull()
    expect(deleteCalls()).toEqual([])
  })

  it.each([
    { label: 'owner', household: owner2 },
    { label: 'member', household: asMember },
  ])('US4-7: $label 가 /withdraw 를 열면 탈퇴 확인 화면이고 열기만 해서는 요청을 보내지 않는다', async ({ household }) => {
    api = mockApi(withHousehold(household))
    openAt('/withdraw')
    await expectConfirmScreen()
    await settle()
    expect(screen.queryByText(TITLE)).toBeNull()
    expect(screen.queryByRole('heading', { name: HOME })).toBeNull()
    expect(deleteCalls()).toEqual([])
  })

  it.each([
    { label: 'owner', household: owner2 },
    { label: 'member', household: asMember },
  ])('US4-7: $label 가 탈퇴해 409 HAS_HOUSEHOLD 를 받으면 안내가 보이고 확인 화면과 로그인 상태가 그대로다', async ({ household }) => {
    api = mockApi(withHousehold(household, hasHousehold))
    openAt('/withdraw')
    await expectConfirmScreen()
    fireEvent.click(screen.getByRole('button', { name: WITHDRAW }))
    await screen.findByText(HAS_HOUSEHOLD_NOTICE)
    await expectConfirmScreen()
    expect(screen.queryByText(RETRY_NOTICE)).toBeNull()
    expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()
    expect(window.location.pathname).toBe('/withdraw')
    await settle()
    expect(deleteCalls()).toHaveLength(1)
  })

  it.each([
    { label: '다른 code 의 409', reply: otherConflict as Outcome },
    { label: '500', reply: serverError },
    { label: '네트워크 끊김', reply: networkError },
  ])('$label 는 001대로 "잠시 후 다시 시도해 주세요."이고 가구 안내는 없다', async ({ reply }) => {
    api = mockApi(withHousehold(owner2, reply))
    openAt('/withdraw')
    await expectConfirmScreen()
    fireEvent.click(screen.getByRole('button', { name: WITHDRAW }))
    await screen.findByText(RETRY_NOTICE)
    expect(screen.queryByText(HAS_HOUSEHOLD_NOTICE)).toBeNull()
    await expectConfirmScreen()
    expect(deleteCalls()).toHaveLength(1)
  })

  const HAS = { reply: hasHousehold, notice: HAS_HOUSEHOLD_NOTICE }
  const RETRY = { reply: serverError, notice: RETRY_NOTICE }
  const REAUTH = { reply: reauthRequired, notice: REAUTH_NOTICE }
  it.each([
    { label: '409 HAS_HOUSEHOLD 뒤 500', first: HAS, second: RETRY },
    { label: '500 뒤 409 HAS_HOUSEHOLD', first: RETRY, second: HAS },
    { label: '재인증 뒤 409 HAS_HOUSEHOLD', first: REAUTH, second: HAS },
    { label: '409 HAS_HOUSEHOLD 뒤 재인증', first: HAS, second: REAUTH },
  ])('안내는 한 번에 하나만 보인다: $label 이면 마지막 응답의 안내만 남는다', async ({ first, second }) => {
    api = mockApi(withHousehold(owner2, first.reply, second.reply))
    openAt('/withdraw')
    await expectConfirmScreen()
    fireEvent.click(screen.getByRole('button', { name: WITHDRAW }))
    await screen.findByText(first.notice)
    fireEvent.click(screen.getByRole('button', { name: WITHDRAW }))
    await screen.findByText(second.notice)
    expect(screen.queryByText(first.notice)).toBeNull()
    expect(deleteCalls()).toHaveLength(2)
  })
})
