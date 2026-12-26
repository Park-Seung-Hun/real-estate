/**
 * T051 B11(매물 몫): 매물 상세와 매물 수정 화면의 다섯 요청(매물 조회, 수정, 상태 변경, 삭제, 호가 추가)의 404, 409, 401, 403과 늦은 응답
 * (spec FR-012, FR-021, research R11, 002 research R14).
 * 공개 표면: 매물 상세 `/complexes/:complexId/listings/:listingId`, 매물 수정 `.../edit`. 둘 다 `GET /api/v1/household/listings/{id}`로 읽는다.
 * 상태 변경은 매물 상세의 라벨 "상태" select를 고르면 `PUT .../status`, 수정은 "매물 저장"을 누르면 `PUT .../{id}`,
 * 삭제는 "매물 삭제"가 연 role="dialog" 창의 "삭제"를 누르면 `DELETE .../{id}`다.
 * 이 파일이 보는 규칙:
 * 1. 404는 "이미 삭제된 매물입니다."를 보이고(매물 내용, 입력란, 확인 창은 감춤) 2초 뒤 경로의 단지 상세로 replace. 2초 안에 떠나면 옮기지 않는다.
 * 2. 409 COMPLEX_NOT_INTEREST는 문구 없이 바로 경로의 단지 상세로 replace.
 * 3. 매물 조회의 complexId가 경로의 단지 번호와 다르면 매물의 단지 번호로 주소를 replace(수정 화면이면 /edit 유지).
 * 4. 401은 로그인 화면, 403 NO_HOUSEHOLD는 가구 목록 다시 읽기. 화면을 떠난 뒤 와도 같은 로그인 세션이면 처리한다.
 * 5. 그 밖의 응답은 화면을 떠난 뒤에 오면 버린다.
 * 매물 화면은 첫 화면(`/`) 다음 기록에 둔 주소로 연다. 그래서 브라우저 뒤로 가기가 "화면을 떠남"이고, replace 이동이면 뒤로 가기가 첫 화면이다.
 * 2초 이동은 진짜 타이머로 기다린다.
 * 006 B6(006 FR-017, US1-9~US1-11): 호가 추가(`POST .../asking-prices`)도 1, 2, 4, 5번과 같다. 매물 상세의 "호가 추가"가 연 시트를 채우고
 * 시트의 "호가 추가"를 누르면 보낸다. 404와 409, 401, 403이면 시트도 사라지고, 떠난 뒤 온 201은 매물을 다시 읽지 않는다.
 * 005 B6(매물 상세 몫, 005 FR-014, research R8): 위치 요청(`GET .../location`)의 401과 403은 4번과 같고, 404와 409는 화면을 옮기지 않고
 * 지도 자리에 안내만 보인다.
 * 005 B6(등록 화면 몫): 입력한 주소의 위치 요청(`POST .../listings/location`)은 앞 주소의 늦은 응답을 버리고, 401과 403은 4번과 같다.
 * 007 B8(목록과 작성 몫, 007 FR-007, FR-022, research R11): 매물 상세의 기록 목록(`GET .../visit-logs`)과 작성 화면(`.../visit-logs/new`)의
 * 매물 조회와 저장(`POST .../visit-logs`)은 1, 2, 4, 5번과 같다(저장에는 2번의 409가 없다). 체크리스트 조회(`GET /api/v1/household/checklist-items`)는
 * 4번과 같다. 입력한 메모는 브라우저 저장소와 주소, 방문 기록의 state에 남지 않는다.
 * 007 B8(수정과 삭제 몫, 007 FR-012, US2-8, US2-9, research R10, R11): 수정 화면(`.../visit-logs/{번호}/edit`)의 매물 조회와 기록 목록은 1, 2, 4, 5번과 같다.
 * 수정(`PUT /api/v1/household/visit-logs/{번호}`)과 삭제(같은 경로의 DELETE)는 2, 4, 5번과 같고, 404면 "이미 삭제된 임장 기록입니다."를 보이고
 * 2초 뒤 매물 상세로 replace 한다. 목록에 그 번호가 없어도 같다. 그 번호가 내 기록이 아니면 입력란 없이 바로 매물 상세로 replace 한다.
 * 007 B8(체크리스트 몫, 007 FR-022, research R11): 체크리스트 편집의 "완료"(`PUT /api/v1/household/checklist-items`)와 409 뒤의 "다시 불러오기"(같은 경로의 GET)는
 * 4, 5번과 같다. 편집 화면은 작성 화면과 같은 주소의 방문 기록 한 칸이라, 첫 화면으로 떠나려면 두 칸 뒤로 간다.
 * 008 B8(업로드 몫, 008 FR-021, research R10): 기록을 저장한 뒤 한 장씩 보내는 업로드(`POST /api/v1/household/visit-logs/{번호}/photos`)는 2, 4, 5번과 같고,
 * 404는 새 기록에서도 기록 수정의 404와 같다. 첫 응답 전에 화면을 떠나면 다음 사진을 보내지 않는다. 고른 파일의 이름과 원본은 어디에도 나가거나 남지 않는다.
 * 고른 파일을 줄이는 `web/src/photo.ts`는 모의로 바꾼다.
 * 008 B8(삭제 몫, 008 FR-021, US2-5, research R10): 수정 화면에서 저장된 사진의 "삭제"가 연 확인 창의 "삭제"를 누르면 보내는
 * 사진 삭제(`DELETE /api/v1/household/visit-photos/{번호}`)는 2, 4, 5번과 같다. 404는 visit-photo.test.tsx가 확인한다.
 */
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { App } from '../../src/App'
import { toPhoto } from '../../src/photo'
import {
  type ApiCall,
  bodyText,
  callsOf,
  holdNext,
  householdReads,
  is,
  leaveToHome,
  me,
  members,
  mockApi,
  noContent,
  noHousehold,
  once,
  press,
  type Reply,
  serverError,
  settle,
  unauthenticated,
  watchNavigation,
} from './api-mock'
import {
  addressOf,
  CHECKLIST_PATH,
  checklistBody,
  checklistModified,
  complexBody,
  complexNotInterest,
  controls,
  DELETE,
  DELETE_WARNING,
  DELETED,
  detailReady,
  DONE,
  EDIT,
  EDIT_LOG_PAGE,
  EDIT_LOG_TITLE,
  EDIT_PAGE,
  editLogCard,
  editReady,
  fakeToPhoto,
  field,
  fill,
  fillRequiredExceptAddress,
  ID,
  LISTING_PAGE,
  LISTING_PATH,
  listingBody,
  LOCATE_PATH,
  LOCATION_PATH,
  LOG_DELETED,
  LOG_ID,
  LOG_PATH,
  logCards,
  logDialogButton,
  logFormReady,
  LOGS_PATH,
  MAP_ALT,
  MAP_FAILED,
  MAP_NOT_FOUND,
  mapCells,
  mapFound,
  mapResult,
  MODIFIED,
  NAME,
  NEW_LOG_PAGE,
  notFound,
  openAt,
  openEditor,
  openLogDialog,
  openPhotoDialog,
  openPriceSheet,
  PAGE,
  photoDialogButton,
  photos,
  PHOTOS_PATH,
  pickPhotos,
  PRICE_LINE,
  PRICES_PATH,
  RELOAD,
  RETRY,
  SAVE,
  SAVE_FAILED,
  SAVE_LOG,
  STATUS_PATH,
  statusSelect,
  submitPrice,
  viewPath,
  visitLogOf,
  wait,
  WRITE_LOG,
} from './listing-page'

vi.mock('../../src/photo', () => ({ toPhoto: vi.fn() }))

const LOGIN = 'Google 계정으로 로그인'
const LOGOUT = '로그아웃'
const NO_HOUSEHOLD = '아직 가구가 없습니다.'
const CREATE = '가구 만들기'
const HOME = '관심 단지'
const TRADES = '최근 실거래'
const HOUSEHOLD_PATH = '/api/v1/household'
const LIST_PATH = '/api/v1/household/interest-complexes'

// 계약(specs/004-interest-listings/contracts/openapi.yaml)의 형식을 따른 가짜 값
const OTHER_ID = 12
const OTHER_NAME = '예시마을 2단지'
/** 사진 삭제가 지우는 저장된 사진의 번호 */
const PHOTO_ID = 21
const NAMES: Record<number, string> = { [ID]: NAME, [OTHER_ID]: OTHER_NAME }

const listingOf = (complexId: number): Reply => ({
  status: 200,
  body: { ...listingBody, complexId, complexName: NAMES[complexId] },
})
const complexOf = (complexId: number, interest: boolean): Reply => ({
  status: 200,
  body: {
    ...complexBody,
    complexId,
    name: NAMES[complexId],
    interest,
    listings: interest ? [] : null,
    remainingListingCount: interest ? 0 : 1,
  },
})
// 계약(specs/006-asking-price-compare/contracts/openapi.yaml)의 추가한 호가
const priceAdded: Reply = {
  status: 201,
  body: { askingPriceId: 702, amount: 95000, source: '호갱노노', checkedOn: '2026-12-01' },
}
const listingModified: Reply = {
  status: 409,
  body: {
    type: 'https://example.com/problems/listing-modified',
    title: '다른 구성원이 먼저 수정했습니다',
    status: 409,
    detail: '매물을 다시 불러온 뒤 수정해 주세요.',
    code: 'LISTING_MODIFIED',
  },
}

type Outcome = ReturnType<Parameters<typeof mockApi>[0]>
type Target =
  | 'read'
  | 'update'
  | 'status'
  | 'delete'
  | 'addPrice'
  | 'location'
  | 'create'
  | 'locate'
  | 'logs'
  | 'checklist'
  | 'saveChecklist'
  | 'saveLog'
  | 'saveEdit'
  | 'deleteLog'
  | 'upload'
  | 'deletePhoto'
const REQUESTS: Record<Target, [string, string]> = {
  read: ['GET', LISTING_PATH],
  update: ['PUT', LISTING_PATH],
  status: ['PUT', STATUS_PATH],
  delete: ['DELETE', LISTING_PATH],
  addPrice: ['POST', PRICES_PATH],
  location: ['GET', LOCATION_PATH],
  create: ['POST', '/api/v1/household/listings'],
  locate: ['POST', LOCATE_PATH],
  logs: ['GET', LOGS_PATH],
  checklist: ['GET', CHECKLIST_PATH],
  saveChecklist: ['PUT', CHECKLIST_PATH],
  saveLog: ['POST', LOGS_PATH],
  saveEdit: ['PUT', LOG_PATH],
  deleteLog: ['DELETE', LOG_PATH],
  upload: ['POST', PHOTOS_PATH],
  deletePhoto: ['DELETE', viewPath(PHOTO_ID)],
}

let navigation: ReturnType<typeof watchNavigation>
let api: ReturnType<typeof mockApi>

beforeEach(() => {
  vi.mocked(toPhoto).mockImplementation(fakeToPhoto)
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

const callsTo = (target: Target) => callsOf(api, ...REQUESTS[target])
const holdTarget = (target: Target) => holdNext(...REQUESTS[target])
/** 매물과 단지 자료 요청. 떠난 화면의 후속 요청을 센다. */
const isListingOrComplex = (c: ApiCall) => c.path.startsWith('/api/v1/household/listings') || c.path.startsWith('/api/v1/complexes')

type State = { session: boolean; household: Reply; interest: boolean }

/**
 * 로그인, 가구, 관심 단지 여부를 갖는 서버 흉내. routes(대상별)가 기본 응답보다 먼저다. 로그아웃 뒤에는 모든 요청이 401이고,
 * 가구가 없으면 가구가 필요한 요청이 403 NO_HOUSEHOLD다. 기본 응답은 매물 조회와 등록이 경로의 단지(ID)의 매물, 수정과 상태 변경과 삭제(기록의 수정과 삭제, 사진의 삭제 포함)가 204,
 * 호가 추가와 기록 작성과 사진 업로드가 201, 체크리스트 조회가 항목 넷, 체크리스트 저장이 같은 항목과 새 version이다.
 * 두 위치 요청은 mockApi의 기본 응답이다. 기록 목록도 route가 없으면 가구가 없어도 mockApi의 기본 응답(빈 목록)이다.
 */
function server(routes: Partial<Record<Target, (s: State, call: ApiCall) => Outcome>> = {}) {
  const state: State = { session: true, household: members, interest: true }
  const handler = (call: ApiCall): Outcome => {
    if (is(call, 'POST', '/api/v1/logout')) {
      state.session = false
      return noContent
    }
    if (!state.session) return unauthenticated
    if (is(call, 'GET', '/api/v1/me')) return me
    if (is(call, 'GET', HOUSEHOLD_PATH)) return state.household
    const target = (Object.keys(REQUESTS) as Target[]).find((t) => is(call, ...REQUESTS[t]))
    if (target === 'logs' && !routes.logs) return undefined
    if (state.household === noHousehold) return noHousehold
    const route = target && routes[target]
    const routed = route ? route(state, call) : undefined
    if (routed !== undefined) return routed
    if (target === 'read') return listingOf(ID)
    if (target === 'create') return { ...listingOf(ID), status: 201 }
    if (target === 'addPrice') return priceAdded
    if (target === 'checklist') return { status: 200, body: checklistBody }
    if (target === 'saveChecklist') return { status: 200, body: { ...checklistBody, version: 'v2' } }
    if (target === 'saveLog') return { status: 201, body: { visitLogId: 901 } }
    if (target === 'upload') return { status: 201, body: { visitPhotoId: 31 } }
    if (target && target !== 'location' && target !== 'locate') return noContent
    if (call.method !== 'GET') return undefined
    if (call.path === LIST_PATH) {
      return {
        status: 200,
        body: { interestComplexes: state.interest ? [{ complexId: ID, name: NAME, listingCount: 1, latestTrade: null }] : [] },
      }
    }
    const complexId = Number(/^\/api\/v1\/complexes\/(\d+)$/.exec(call.path)?.[1])
    if (NAMES[complexId]) return complexOf(complexId, complexId !== ID || state.interest)
    if (/^\/api\/v1\/complexes\/\d+\/trades$/.test(call.path)) return { status: 200, body: { items: [], nextCursor: null } }
    return undefined
  }
  return { state, handler }
}

/** editor는 작성 화면에서 연 체크리스트 편집 화면의 요청이다. target이 checklist면 완료의 409 뒤 "다시 불러오기"다. */
type Case = { label: string; target: Target; page: string; editor?: true }
const cases: Case[] = [
  { label: '매물 상세의 매물 조회', target: 'read', page: LISTING_PAGE },
  { label: '매물 수정의 매물 조회', target: 'read', page: EDIT_PAGE },
  { label: '상태 변경', target: 'status', page: LISTING_PAGE },
  { label: '매물 저장', target: 'update', page: EDIT_PAGE },
  { label: '매물 삭제', target: 'delete', page: EDIT_PAGE },
  { label: '호가 추가', target: 'addPrice', page: LISTING_PAGE },
]
const readCases = cases.filter((c) => c.target === 'read')

/** 대상 요청이 나가 붙잡힐 때까지 진행한다. */
async function reach({ target, page, editor }: Case) {
  if (editor) return reachEditor(target)
  const hold = holdTarget(target)
  openAt(page)
  if (target === 'status') {
    await detailReady('검토 중')
    fireEvent.change(statusSelect(), { target: { value: '보류' } })
  } else if (target === 'update') {
    await editReady()
    press(SAVE)
  } else if (target === 'delete') {
    await editReady()
    press(DELETE)
    fireEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: '삭제' }))
  } else if (target === 'addPrice') {
    await detailReady('검토 중')
    await openPriceSheet()
    fill('호가(만원)', '95000')
    fill('호가 출처', '호갱노노')
    submitPrice()
  } else if (target === 'saveLog') {
    await logFormReady()
    press(SAVE_LOG)
  } else if (target === 'saveEdit') {
    await logFormReady(EDIT_LOG_TITLE)
    press(SAVE_LOG)
  } else if (target === 'deleteLog') {
    await logFormReady(EDIT_LOG_TITLE)
    await openLogDialog()
    fireEvent.click(logDialogButton('삭제'))
  } else if (target === 'deletePhoto') {
    await logFormReady(EDIT_LOG_TITLE)
    await openPhotoDialog(1)
    fireEvent.click(photoDialogButton('삭제'))
  } else if (target === 'upload') {
    await logFormReady(page === EDIT_LOG_PAGE ? EDIT_LOG_TITLE : WRITE_LOG)
    await pickPhotos(1, 2, 3)
    press(SAVE_LOG)
  }
  await waitFor(() => expect(hold.held).toBe(true))
  expect(callsTo(target)).toHaveLength(1)
  return hold
}

/** 편집 화면에서 "완료"를, target이 checklist면 이어서 "다시 불러오기"를 눌러 그 요청이 붙잡힐 때까지 진행한다. */
async function reachEditor(target: Target) {
  openAt(NEW_LOG_PAGE)
  await logFormReady()
  await openEditor()
  if (target === 'checklist') {
    press(DONE)
    await screen.findByText(MODIFIED)
  }
  const sent = callsTo(target).length
  const hold = holdTarget(target)
  press(target === 'checklist' ? RELOAD : DONE)
  await waitFor(() => expect(hold.held).toBe(true))
  expect(callsTo(target)).toHaveLength(sent + 1)
  return hold
}

/** 첫 화면으로 떠난다. 편집 화면에서는 작성 화면을 지나 두 칸 뒤다. */
async function leave({ editor }: Case) {
  await leaveToHome(editor ? 2 : 1)
}

/** 뒤로 가기가 첫 화면이다. 매물 화면이 기록에 남지 않았다(replace 이동). */
async function expectBackIsHome() {
  act(() => window.history.back())
  await screen.findByRole('heading', { name: HOME })
  expect(window.location.pathname).toBe('/')
}

/** 매물 내용, 입력란, 확인 창, 매물 버튼이 없다. */
function expectNoListing() {
  for (const text of ['101동 1203호', PRICE_LINE, DELETE_WARNING]) expect(bodyText()).not.toContain(text)
  expect(document.querySelectorAll('input, select, textarea')).toHaveLength(0)
  expect(screen.queryByRole('dialog')).toBeNull()
  for (const name of [EDIT, SAVE, DELETE, RELOAD]) expect(screen.queryByRole('button', { name })).toBeNull()
}

/** 다른 오류 문구가 없다. */
function expectNoOtherMessages() {
  for (const text of [RETRY, SAVE_FAILED, MODIFIED]) expect(bodyText()).not.toContain(text)
}

/** 로그인 화면뿐이다. 가구 없음 화면, 관심 단지 목록, 매물 화면이 없다. */
async function expectOnlyLoginScreen() {
  await settle()
  screen.getByRole('link', { name: LOGIN })
  expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()
  expect(screen.queryByRole('button', { name: CREATE })).toBeNull()
  expect(screen.queryByRole('heading', { name: HOME })).toBeNull()
  expectNoListing()
  for (const text of [NAME, DELETED, 'user1@example.com']) expect(bodyText()).not.toContain(text)
}

describe('404 이미 삭제된 매물(004/US4-8, 004/US4-9, 004/FR-021, research R11)', () => {
  it.each(cases)(
    '004/US4-8, 004/US4-9, 004/FR-021, 006/US1-10, 006/FR-017: $label 의 404면 문구를 보이고 1초 안에는 그대로이며 2초 뒤 경로의 단지 상세로 replace 한다',
    async (c) => {
      api = mockApi(server({ [c.target]: once(notFound) }).handler)
      const hold = await reach(c)
      act(() => hold.release())
      await screen.findByText(DELETED)
      expectNoListing()
      expectNoOtherMessages()

      // 문구가 보인 뒤 곧바로 옮기지 않는다
      await wait(1000)
      expect(window.location.pathname).toBe(c.page)
      screen.getByText(DELETED)

      await waitFor(() => expect(window.location.pathname).toBe(PAGE), { timeout: 2000 })
      await screen.findByRole('heading', { name: TRADES })
      expect(bodyText()).not.toContain(DELETED)
      expect(callsTo(c.target)).toHaveLength(1)
      await expectBackIsHome()
    },
    10_000,
  )

  it.each(cases)(
    '004/US4-8, 004/US4-9, 004/FR-021, 006/US1-10, 006/FR-017: $label 의 404 뒤 2초 안에 화면을 떠나면 단지 상세로 옮기지 않는다',
    async (c) => {
      api = mockApi(server({ [c.target]: once(notFound) }).handler)
      const hold = await reach(c)
      act(() => hold.release())
      await screen.findByText(DELETED)
      await leaveToHome()

      await wait(2500)
      expect(window.location.pathname).toBe('/')
      screen.getByRole('heading', { name: HOME })
      expect(screen.queryByRole('heading', { name: TRADES })).toBeNull()
      expect(bodyText()).not.toContain(DELETED)
    },
    10_000,
  )
})

describe('409 COMPLEX_NOT_INTEREST(004/US4-10, 004/FR-012, research R11)', () => {
  it.each(cases)('004/US4-10, 004/FR-012, 006/US1-9, 006/FR-017: $label 의 409면 문구 없이 바로 경로의 단지 상세로 replace 한다', async (c) => {
    // 화면이 매물을 읽은 뒤 다른 구성원이 그 단지를 관심 단지에서 뺐다
    api = mockApi(
      server({
        [c.target]: once((s: State) => {
          s.interest = false
          return complexNotInterest
        }),
      }).handler,
    )
    const hold = await reach(c)
    act(() => hold.release())
    // 404의 2초 대기 없이 바로 옮긴다
    await waitFor(() => expect(window.location.pathname).toBe(PAGE), { timeout: 1000 })
    await screen.findByRole('button', { name: '임장 후보로 추가' })
    await settle()
    expect(window.location.pathname).toBe(PAGE)
    expect(bodyText()).not.toContain(DELETED)
    expectNoOtherMessages()
    expect(screen.queryByRole('dialog')).toBeNull()
    for (const name of [EDIT, SAVE, DELETE, RELOAD]) expect(screen.queryByRole('button', { name })).toBeNull()
    await expectBackIsHome()
  })
})

describe('경로의 단지 번호와 매물의 단지가 다름(004/FR-012, research R11)', () => {
  it.each(readCases)('004/FR-012: $label 의 complexId가 경로와 다르면 매물의 단지 번호로 주소를 replace 한다', async (c) => {
    api = mockApi(server({ read: () => listingOf(OTHER_ID) }).handler)
    openAt(c.page)
    const moved = c.page.replace(PAGE, `/complexes/${OTHER_ID}`)
    await waitFor(() => expect(window.location.pathname).toBe(moved))
    if (c.page === EDIT_PAGE) {
      await editReady()
      // 수정 화면의 단지 이름과 면적 목록은 매물의 단지에서 읽는다
      expect(callsOf(api, 'GET', `/api/v1/complexes/${OTHER_ID}`)).not.toHaveLength(0)
    } else {
      await detailReady('검토 중')
    }
    await screen.findByText(OTHER_NAME)
    expect(window.location.pathname).toBe(moved)
    expect(bodyText()).not.toContain(NAME)
    expect(bodyText()).not.toContain(DELETED)
    await expectBackIsHome()
  })
})

describe('401 UNAUTHENTICATED(004/US4-11, research R11)', () => {
  it.each(cases)('004/US4-11, 006/US1-11, 006/FR-017: $label 의 401이면 로그인 화면이고 가구 목록을 다시 읽지 않는다', async (c) => {
    api = mockApi(server({ [c.target]: () => unauthenticated }).handler)
    const hold = await reach(c)
    const reads = householdReads(api).length
    act(() => hold.release())
    await screen.findByRole('link', { name: LOGIN })
    await expectOnlyLoginScreen()
    // 403처럼 다시 읽기 신호로 다루지 않는다
    expect(householdReads(api)).toHaveLength(reads)
  })

  it.each(cases)('004/US4-11, 006/US1-11, 006/FR-017: $label 의 401이 첫 화면으로 돌아간 뒤 와도 로그인 화면이다', async (c) => {
    api = mockApi(server({ [c.target]: () => unauthenticated }).handler)
    const hold = await reach(c)
    await leaveToHome()
    expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()

    act(() => hold.release())
    await screen.findByRole('link', { name: LOGIN })
    await expectOnlyLoginScreen()
    expect(callsTo(c.target)).toHaveLength(1)
  })
})

describe('403 NO_HOUSEHOLD는 다시 읽기 신호(004/FR-023, research R11)', () => {
  it.each(cases)('004/FR-023, 006/FR-017: $label 의 403 뒤 다시 읽은 목록이 가구 있음이면 가구 없음 화면이 되지 않는다', async (c) => {
    // 그 요청을 받은 순간에는 가구가 없었고, 다시 읽기 전에 다른 탭에서 가구를 다시 만든 경우다
    api = mockApi(server({ [c.target]: once(noHousehold) }).handler)
    const hold = await reach(c)
    await settle()
    const reads = householdReads(api).length
    const reread = holdNext('GET', HOUSEHOLD_PATH)
    act(() => hold.release())

    // 다시 읽는 요청이 나가고, 그 응답이 오기 전에는 가구 없음 화면도 로그인 화면도 아니다
    await waitFor(() => expect(reread.held).toBe(true))
    await settle()
    expect(householdReads(api)).toHaveLength(reads + 1)
    expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()
    expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()

    act(() => reread.release())
    await settle()
    expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()
    expect(screen.queryByRole('button', { name: CREATE })).toBeNull()
    expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()
    expect(bodyText()).not.toContain(DELETED)
    // 403은 goHome 신호라 첫 화면을 연다(research R11, 002 research R14)
    expect(window.location.pathname).toBe('/')
    screen.getByRole('heading', { name: HOME })
  })

  it.each(cases)('004/FR-023, 006/FR-017: $label 의 403 뒤 다시 읽은 목록도 403이면 가구 없음 화면이다', async (c) => {
    // 다른 탭에서 가구가 삭제되었다. 그 요청을 받은 순간부터 목록도 403이다
    api = mockApi(
      server({
        [c.target]: once((s: State) => {
          s.household = noHousehold
          return noHousehold
        }),
      }).handler,
    )
    const hold = await reach(c)
    const at = api.calls.length
    act(() => hold.release())
    await screen.findByText(NO_HOUSEHOLD)
    await settle()
    // 가구 없음 화면은 403을 받은 뒤 다시 읽은 목록이 정한 것이다
    expect(api.calls.slice(at).some((call) => is(call, 'GET', HOUSEHOLD_PATH))).toBe(true)
    expectNoListing()
    expect(screen.queryByRole('heading', { name: HOME })).toBeNull()
    expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()
  })

  it.each(cases)('004/FR-023, 006/FR-017: $label 의 403이 첫 화면으로 돌아간 뒤 오면 목록을 다시 읽고 첫 화면을 내리지 않는다', async (c) => {
    api = mockApi(server({ [c.target]: once(noHousehold) }).handler)
    const hold = await reach(c)
    await leaveToHome()
    const reads = householdReads(api).length
    const reread = holdNext('GET', HOUSEHOLD_PATH)

    act(() => hold.release())
    await waitFor(() => expect(reread.held).toBe(true))
    await settle()
    expect(householdReads(api)).toHaveLength(reads + 1)
    expect(window.location.pathname).toBe('/')
    expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()

    act(() => reread.release())
    await settle()
    expect(window.location.pathname).toBe('/')
    screen.getByRole('heading', { name: HOME })
    expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()
    expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()
  })

  it.each(cases)('004/FR-023, 006/FR-017: 로그아웃 뒤 늦게 온 $label 403은 로그인 화면을 바꾸지 않고 목록도 다시 읽지 않는다', async (c) => {
    api = mockApi(server({ [c.target]: () => noHousehold }).handler)
    const hold = await reach(c)
    await leaveToHome()
    press(LOGOUT)
    await screen.findByRole('link', { name: LOGIN })
    await settle()
    const reads = householdReads(api).length

    act(() => hold.release())
    await expectOnlyLoginScreen()
    expect(householdReads(api)).toHaveLength(reads)
    expect(callsOf(api, 'POST', '/api/v1/logout')).toHaveLength(1)
  })
})

const lateReplies = cases.flatMap((c) => [
  { ...c, reply: '성공', outcome: undefined as Reply | undefined },
  { ...c, reply: '404', outcome: notFound },
  { ...c, reply: '409 COMPLEX_NOT_INTEREST', outcome: complexNotInterest },
  { ...c, reply: '500', outcome: serverError },
  ...(c.target === 'read' ? [{ ...c, reply: '다른 단지의 매물', outcome: listingOf(OTHER_ID) }] : []),
  ...(c.target === 'update' ? [{ ...c, reply: '409 LISTING_MODIFIED', outcome: listingModified }] : []),
])

describe('화면을 떠난 뒤 온 응답(004/FR-012, 004/FR-021, research R11)', () => {
  it.each(lateReplies)(
    '004/FR-012, 004/FR-021, 006/FR-017: $label 의 $reply 응답이 첫 화면으로 돌아간 뒤 오면 첫 화면 그대로다',
    async ({ outcome, ...c }) => {
      api = mockApi(server(outcome ? { [c.target]: once(outcome) } : {}).handler)
      const hold = await reach(c)
      await leaveToHome()
      // 풀기 전에는 응답이 오지 않아 화면이 첫 화면이다
      expect(hold.held).toBe(true)
      await settle()
      expect(window.location.pathname).toBe('/')
      const at = api.calls.length

      act(() => hold.release())
      // 404의 2초 이동까지 기다린다
      await (outcome === notFound ? wait(2500) : settle())
      expect(window.location.pathname).toBe('/')
      screen.getByRole('heading', { name: HOME })
      expect(screen.queryByRole('heading', { name: TRADES })).toBeNull()
      expect(bodyText()).not.toContain(DELETED)
      expectNoOtherMessages()
      expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()
      // 떠난 화면의 후속 요청(성공 뒤 매물 다시 읽기, 수정 화면의 단지 조회)이 나가지 않는다
      expect(api.calls.slice(at).filter(isListingOrComplex)).toEqual([])
    },
    10_000,
  )
})

describe('위치 요청의 응답(005/FR-014, 005/US1-9, 005 research R8)', () => {
  const location: Case = { label: '위치', target: 'location', page: LISTING_PAGE }

  /** 매물 상세가 그대로이고 지도 자리에만 호출 오류 안내가 있다. */
  function expectOnlyMapFailed() {
    expect(window.location.pathname).toBe(LISTING_PAGE)
    expect(mapCells().map((cell) => cell.textContent)).toEqual([MAP_FAILED, ''])
    for (const text of ['101동 1203호', PRICE_LINE]) screen.getByText(text)
    expect(statusSelect().value).toBe('검토 중')
    screen.getByRole('button', { name: EDIT })
    expect(screen.queryByText(DELETED)).toBeNull()
    expectNoOtherMessages()
  }

  it('005/FR-014, 005/US1-9: 위치 요청의 401이면 로그인 화면이다', async () => {
    api = mockApi(server({ location: () => unauthenticated }).handler)
    const hold = await reach(location)
    act(() => hold.release())
    await screen.findByRole('link', { name: LOGIN })
    await expectOnlyLoginScreen()
  })

  it('005/FR-014: 위치 요청의 401이 첫 화면으로 돌아간 뒤 와도 로그인 화면이다', async () => {
    api = mockApi(server({ location: () => unauthenticated }).handler)
    const hold = await reach(location)
    await leaveToHome()
    expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()

    act(() => hold.release())
    await screen.findByRole('link', { name: LOGIN })
    await expectOnlyLoginScreen()
  })

  it('005/FR-014, 005/US1-9: 위치 요청의 403 NO_HOUSEHOLD면 가구 목록을 다시 읽고 가구 없음 화면이다', async () => {
    api = mockApi(
      server({
        location: (s) => {
          s.household = noHousehold
          return noHousehold
        },
      }).handler,
    )
    const hold = await reach(location)
    await settle()
    const reads = householdReads(api).length
    const reread = holdNext('GET', HOUSEHOLD_PATH)
    act(() => hold.release())

    // 가구 없음 화면은 403이 아니라 다시 읽은 목록이 정한다
    await waitFor(() => expect(reread.held).toBe(true))
    await settle()
    expect(householdReads(api)).toHaveLength(reads + 1)
    expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()

    act(() => reread.release())
    await screen.findByText(NO_HOUSEHOLD)
    expectNoListing()
  })

  it('005/FR-014: 로그아웃 뒤 늦게 온 위치 요청의 403 NO_HOUSEHOLD는 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', async () => {
    api = mockApi(server({ location: () => noHousehold }).handler)
    const hold = await reach(location)
    await leaveToHome()
    press(LOGOUT)
    await screen.findByRole('link', { name: LOGIN })
    await settle()
    const reads = householdReads(api).length

    act(() => hold.release())
    await expectOnlyLoginScreen()
    expect(householdReads(api)).toHaveLength(reads)
  })

  it('005/FR-014: 첫 화면으로 돌아간 뒤 온 위치 응답은 첫 화면을 바꾸지 않는다', async () => {
    api = mockApi(server({ location: () => mapFound(listingBody.address) }).handler)
    const hold = await reach(location)
    await leaveToHome()
    const at = api.calls.length

    act(() => hold.release())
    await settle()
    expect(window.location.pathname).toBe('/')
    screen.getByRole('heading', { name: HOME })
    expect(screen.queryByRole('img', { name: MAP_ALT })).toBeNull()
    expect(api.calls.slice(at)).toEqual([])
  })

  it('005/FR-014: 위치 요청의 404는 2초가 지나도 화면을 옮기지 않고 지도 자리에 호출 오류 안내를 보인다', async () => {
    api = mockApi(server({ location: () => notFound }).handler)
    const hold = await reach(location)
    act(() => hold.release())
    await screen.findByText(MAP_FAILED)
    await wait(2500)
    expectOnlyMapFailed()
  }, 10_000)

  it('005/FR-014: 위치 요청의 409는 화면을 옮기지 않고 지도 자리에 호출 오류 안내를 보인다', async () => {
    api = mockApi(server({ location: () => complexNotInterest }).handler)
    const hold = await reach(location)
    act(() => hold.release())
    await screen.findByText(MAP_FAILED)
    await settle()
    expectOnlyMapFailed()
  })
})

describe('입력한 주소의 위치 요청의 응답(005/FR-014, 005/US2-6, 005/US2-9)', () => {
  const locate: Case = { label: '입력한 주소의 위치', target: 'locate', page: `${PAGE}/listings/new` }
  const NEXT = '예시로 12'
  const located = () => callsTo('locate').map(addressOf)
  const matched = (address: string) => `찾은 주소: 가상시 가상구 ${address}`

  /** 보낸 주소의 지도로 답하는 서버로 등록 화면을 열고, 단지 주소의 위치 응답을 붙잡는다. */
  async function openHoldingFirst() {
    api = mockApi(server({ locate: (_, call) => mapFound(addressOf(call)) }).handler)
    const hold = await reach(locate)
    expect(located()).toEqual([listingBody.address])
    return hold
  }

  /** 그림 칸과 글 칸이 있고 둘 다 비어 있다. */
  const expectEmptyMap = () => expect(mapCells().map((cell) => cell.childNodes.length)).toEqual([0, 0])

  it('005/FR-014, 005/US2-6: 새 주소를 입력하는 동안 온 앞 주소의 응답은 지도와 안내를 보이지 않고, 벗어나면 새 주소의 지도가 보인다', async () => {
    const first = await openHoldingFirst()
    fill('주소', NEXT)
    act(() => first.release())
    await settle()
    expectEmptyMap()
    expect(located()).toHaveLength(1)

    const next = holdNext('POST', LOCATE_PATH)
    fireEvent.blur(field('주소'))
    await waitFor(() => expect(next.held).toBe(true))
    await settle()
    expectEmptyMap()

    act(() => next.release())
    await screen.findByText(matched(NEXT))
    screen.getByRole('img', { name: MAP_ALT })
    expect(located()).toEqual([listingBody.address, NEXT])
  })

  it('005/FR-014, 005/US2-6: 앞 주소의 응답이 새 주소의 응답보다 늦게 와도 새 주소의 지도가 남는다', async () => {
    const first = await openHoldingFirst()
    fill('주소', NEXT)
    fireEvent.blur(field('주소'))
    await screen.findByText(matched(NEXT))

    act(() => first.release())
    await settle()
    screen.getByText(matched(NEXT))
    screen.getByRole('img', { name: MAP_ALT })
    expect(bodyText()).not.toContain(matched(listingBody.address))
    expect(located()).toEqual([listingBody.address, NEXT])
  })

  it('005/FR-014, 005/US2-9: 입력한 주소의 위치 요청의 401이면 로그인 화면이다', async () => {
    api = mockApi(server({ locate: () => unauthenticated }).handler)
    const hold = await reach(locate)
    act(() => hold.release())
    await screen.findByRole('link', { name: LOGIN })
    await expectOnlyLoginScreen()
  })

  it('005/FR-014: 입력한 주소의 위치 요청의 401이 첫 화면으로 돌아간 뒤 와도 로그인 화면이다', async () => {
    api = mockApi(server({ locate: () => unauthenticated }).handler)
    const hold = await reach(locate)
    await leaveToHome()
    expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()

    act(() => hold.release())
    await screen.findByRole('link', { name: LOGIN })
    await expectOnlyLoginScreen()
  })

  it('005/FR-014: 입력한 주소의 위치 요청의 403 NO_HOUSEHOLD가 첫 화면으로 돌아간 뒤 와도 가구 목록을 다시 읽고 가구 없음 화면이다', async () => {
    const { state, handler } = server({ locate: () => noHousehold })
    api = mockApi(handler)
    const hold = await reach(locate)
    await leaveToHome()
    const reads = householdReads(api).length
    const reread = holdNext('GET', HOUSEHOLD_PATH)
    // 첫 화면이 열린 뒤 다른 탭에서 가구가 삭제되었다
    state.household = noHousehold
    act(() => hold.release())

    // 가구 없음 화면은 403이 아니라 다시 읽은 목록이 정한다
    await waitFor(() => expect(reread.held).toBe(true))
    await settle()
    expect(householdReads(api)).toHaveLength(reads + 1)
    expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()

    act(() => reread.release())
    await screen.findByText(NO_HOUSEHOLD)
    expectNoListing()
  })

  it('005/FR-014: 로그아웃 뒤 늦게 온 입력한 주소의 위치 요청의 403 NO_HOUSEHOLD는 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', async () => {
    api = mockApi(server({ locate: () => noHousehold }).handler)
    const hold = await reach(locate)
    await leaveToHome()
    press(LOGOUT)
    await screen.findByRole('link', { name: LOGIN })
    await settle()
    const reads = householdReads(api).length

    act(() => hold.release())
    await expectOnlyLoginScreen()
    expect(householdReads(api)).toHaveLength(reads)
  })

  it('005/FR-014: 매물을 저장해 등록 화면을 떠난 뒤 온 위치 응답은 매물 상세를 바꾸지 않는다', async () => {
    api = mockApi(
      server({ locate: () => mapResult('NOT_FOUND'), location: () => mapFound(listingBody.address) }).handler,
    )
    const hold = await reach(locate)
    fillRequiredExceptAddress()
    press('매물 등록')
    await detailReady('검토 중')
    expect(window.location.pathname).toBe(LISTING_PAGE)
    await screen.findByText(matched(listingBody.address))
    const shown = document.body.innerHTML
    const at = api.calls.length

    act(() => hold.release())
    await settle()
    expect(window.location.pathname).toBe(LISTING_PAGE)
    expect(document.body.innerHTML).toBe(shown)
    expect(bodyText()).not.toContain(MAP_NOT_FOUND)
    expect(api.calls.slice(at)).toEqual([])
  })
})

describe('기록 목록, 작성 화면, 수정 화면 요청의 응답(007/FR-007, 007/FR-012, 007/FR-022, 007/US1-13, 007/US2-8, 007/US2-9, 007 research R11)', () => {
  const logs: Case = { label: '기록 목록', target: 'logs', page: LISTING_PAGE }
  const read: Case = { label: '작성 화면의 매물 조회', target: 'read', page: NEW_LOG_PAGE }
  const checklist: Case = { label: '체크리스트 조회', target: 'checklist', page: NEW_LOG_PAGE }
  const save: Case = { label: '기록 저장', target: 'saveLog', page: NEW_LOG_PAGE }
  const editRead: Case = { label: '수정 화면의 매물 조회', target: 'read', page: EDIT_LOG_PAGE }
  const editLogs: Case = { label: '수정 화면의 기록 목록', target: 'logs', page: EDIT_LOG_PAGE }
  const saveEdit: Case = { label: '기록 수정', target: 'saveEdit', page: EDIT_LOG_PAGE }
  const saveChecklist: Case = { label: '체크리스트 저장', target: 'saveChecklist', page: NEW_LOG_PAGE, editor: true }
  const reload: Case = { label: '체크리스트 다시 불러오기', target: 'checklist', page: NEW_LOG_PAGE, editor: true }
  const deleteLog: Case = { label: '기록 삭제', target: 'deleteLog', page: EDIT_LOG_PAGE }

  const logsReply = (...visitLogs: object[]): Reply => ({ status: 200, body: { visitLogs } })
  /** 대상 요청만 route로 답하는 서버. 수정 화면이면 기록 목록이 내 기록 하나다(사진 삭제면 사진도 하나 있다). 다시 불러오기면 완료가 409이고 처음 조회는 기본 응답이다. */
  const serverFor = (c: Case, route: (s: State) => Outcome) =>
    server({
      ...(c.page === EDIT_LOG_PAGE ? { logs: () => logsReply(visitLogOf(c.target === 'deletePhoto' ? { visitPhotoIds: [PHOTO_ID] } : {})) } : {}),
      ...(c === reload ? { saveChecklist: () => checklistModified } : {}),
      [c.target]: c === reload ? (s: State) => (callsTo('checklist').length > 1 ? route(s) : undefined) : route,
    })

  async function expectLoginAfter401(c: Case) {
    api = mockApi(serverFor(c, () => unauthenticated).handler)
    const hold = await reach(c)
    act(() => hold.release())
    await screen.findByRole('link', { name: LOGIN })
    await expectOnlyLoginScreen()
  }

  async function expectLoginAfterLate401(c: Case) {
    api = mockApi(serverFor(c, () => unauthenticated).handler)
    const hold = await reach(c)
    await leave(c)
    expect(screen.queryByRole('link', { name: LOGIN })).toBeNull()

    act(() => hold.release())
    await screen.findByRole('link', { name: LOGIN })
    await expectOnlyLoginScreen()
  }

  /** leaving이면 첫 화면으로 돌아간 뒤 403이 온다. */
  async function expectRereadAfter403(c: Case, leaving = false) {
    const { state, handler } = serverFor(c, () => noHousehold)
    api = mockApi(handler)
    const hold = await reach(c)
    if (leaving) await leave(c)
    await settle()
    const reads = householdReads(api).length
    const reread = holdNext('GET', HOUSEHOLD_PATH)
    // 화면이 열린 뒤 다른 탭에서 가구가 삭제되었다
    state.household = noHousehold
    act(() => hold.release())

    // 가구 없음 화면은 403이 아니라 다시 읽은 목록이 정한다
    await waitFor(() => expect(reread.held).toBe(true))
    await settle()
    expect(householdReads(api)).toHaveLength(reads + 1)
    expect(screen.queryByText(NO_HOUSEHOLD)).toBeNull()

    act(() => reread.release())
    await screen.findByText(NO_HOUSEHOLD)
    expectNoListing()
  }

  async function expectLoginKeptAfterLogout(c: Case, reply: Reply) {
    api = mockApi(serverFor(c, () => reply).handler)
    const hold = await reach(c)
    await leave(c)
    press(LOGOUT)
    await screen.findByRole('link', { name: LOGIN })
    await settle()
    const reads = householdReads(api).length

    act(() => hold.release())
    await expectOnlyLoginScreen()
    expect(householdReads(api)).toHaveLength(reads)
  }

  /** 문구가 1초 안에는 그대로이고 2초 뒤 단지 상세로 replace 한다. */
  async function expectGoneAfter404(c: Case) {
    api = mockApi(serverFor(c, () => notFound).handler)
    const hold = await reach(c)
    act(() => hold.release())
    await screen.findByText(DELETED)
    expectNoListing()
    expectNoOtherMessages()

    await wait(1000)
    expect(window.location.pathname).toBe(c.page)
    screen.getByText(DELETED)

    await waitFor(() => expect(window.location.pathname).toBe(PAGE), { timeout: 2000 })
    await screen.findByRole('heading', { name: TRADES })
    expect(callsTo(c.target)).toHaveLength(1)
    await expectBackIsHome()
  }

  /** 문구 없이 바로 단지 상세로 replace 한다. */
  async function expectComplexAfter409(c: Case) {
    api = mockApi(
      serverFor(c, (s) => {
        s.interest = false
        return complexNotInterest
      }).handler,
    )
    const hold = await reach(c)
    act(() => hold.release())
    await waitFor(() => expect(window.location.pathname).toBe(PAGE), { timeout: 1000 })
    await screen.findByRole('button', { name: '임장 후보로 추가' })
    await settle()
    expect(bodyText()).not.toContain(DELETED)
    expectNoOtherMessages()
    await expectBackIsHome()
  }

  it('007/FR-022 007/US1-13: 기록 목록의 401이면 로그인 화면이다', () => expectLoginAfter401(logs))
  it('007/FR-022 007/US1-13: 작성 화면의 매물 조회의 401이면 로그인 화면이다', () => expectLoginAfter401(read))
  it('007/FR-022 007/US1-13: 체크리스트 조회의 401이면 로그인 화면이다', () => expectLoginAfter401(checklist))
  it('007/FR-022 007/US1-13: 기록 저장의 401이면 로그인 화면이다', () => expectLoginAfter401(save))

  it('007/FR-022 007/US1-13: 기록 목록의 401이 첫 화면으로 돌아간 뒤 와도 로그인 화면이다', () => expectLoginAfterLate401(logs))
  it('007/FR-022 007/US1-13: 작성 화면의 매물 조회의 401이 첫 화면으로 돌아간 뒤 와도 로그인 화면이다', () => expectLoginAfterLate401(read))
  it('007/FR-022 007/US1-13: 체크리스트 조회의 401이 첫 화면으로 돌아간 뒤 와도 로그인 화면이다', () => expectLoginAfterLate401(checklist))
  it('007/FR-022 007/US1-13: 기록 저장의 401이 첫 화면으로 돌아간 뒤 와도 로그인 화면이다', () => expectLoginAfterLate401(save))

  it('007/FR-022 007/US1-13: 기록 목록의 403 NO_HOUSEHOLD면 가구 목록을 다시 읽고 가구 없음 화면이다', () => expectRereadAfter403(logs))
  it('007/FR-022 007/US1-13: 작성 화면의 매물 조회의 403 NO_HOUSEHOLD면 가구 목록을 다시 읽고 가구 없음 화면이다', () => expectRereadAfter403(read))
  it('007/FR-022 007/US1-13: 체크리스트 조회의 403 NO_HOUSEHOLD면 가구 목록을 다시 읽고 가구 없음 화면이다', () => expectRereadAfter403(checklist))
  it('007/FR-022 007/US1-13: 기록 저장의 403 NO_HOUSEHOLD면 가구 목록을 다시 읽고 가구 없음 화면이다', () => expectRereadAfter403(save))

  it('007/FR-022: 로그아웃 뒤 늦게 온 기록 목록의 403은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(logs, noHousehold))
  it('007/FR-022: 로그아웃 뒤 늦게 온 작성 화면의 매물 조회의 403은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(read, noHousehold))
  it('007/FR-022: 로그아웃 뒤 늦게 온 체크리스트 조회의 403은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(checklist, noHousehold))
  it('007/FR-022: 로그아웃 뒤 늦게 온 기록 저장의 403은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(save, noHousehold))
  it('007/FR-022: 로그아웃 뒤 늦게 온 기록 저장의 401은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(save, unauthenticated))

  it('007/FR-008: 기록 목록의 404면 매물 상세 전체가 삭제 안내로 바뀌고 2초 뒤 단지 상세로 replace 한다', () => expectGoneAfter404(logs), 10_000)
  it('007/FR-002: 작성 화면의 매물 조회의 404면 삭제 안내를 보이고 2초 뒤 단지 상세로 replace 한다', () => expectGoneAfter404(read), 10_000)
  it('007/FR-007: 기록 저장의 404면 삭제 안내를 보이고 2초 뒤 단지 상세로 replace 한다', () => expectGoneAfter404(save), 10_000)

  it('007/FR-008: 기록 목록의 409 COMPLEX_NOT_INTEREST면 문구 없이 바로 단지 상세로 replace 한다', () => expectComplexAfter409(logs))
  it('007/FR-002: 작성 화면의 매물 조회의 409 COMPLEX_NOT_INTEREST면 문구 없이 바로 단지 상세로 replace 한다', () => expectComplexAfter409(read))

  /**
   * 매물 상세에서 연 화면(openForm)이 send로 보낸 대상 요청을 붙잡은 채 첫 화면으로 돌아가고, 응답이 온 뒤에도 첫 화면 그대로이며 후속 요청이 없다.
   * 첫 화면 앞에도 기록을 둔다. 성공 뒤 한 칸 뒤로 가면 첫 화면을 벗어난다.
   */
  async function expectHomeKept(target: Target, openForm: () => Promise<void>, send: () => Promise<void>, late = settle) {
    const hold = holdTarget(target)
    window.history.replaceState(null, '', PAGE)
    window.history.pushState(null, '', '/')
    window.history.pushState(null, '', LISTING_PAGE)
    render(<App />)
    await detailReady()
    await openForm()
    await send()
    await waitFor(() => expect(hold.held).toBe(true))

    await leaveToHome(2)
    const at = api.calls.length

    act(() => hold.release())
    await late()
    expect(window.location.pathname).toBe('/')
    screen.getByRole('heading', { name: HOME })
    for (const text of [DELETED, LOG_DELETED]) expect(bodyText()).not.toContain(text)
    expectNoOtherMessages()
    expect(api.calls.slice(at).filter(isListingOrComplex)).toEqual([])
  }

  /** 수정 화면이 보낸 저장이나 삭제의 응답이 첫 화면으로 돌아간 뒤 온다. 404면 2초 이동까지 기다린다. */
  async function expectHomeKeptAfterChange(c: Case, reply: Reply) {
    api = mockApi(serverFor(c, () => reply).handler)
    await expectHomeKept(
      c.target,
      () => editLogCard(),
      async () => {
        if (c.target === 'saveEdit') {
          press(SAVE_LOG)
        } else if (c.target === 'deletePhoto') {
          await openPhotoDialog(1)
          fireEvent.click(photoDialogButton('삭제'))
        } else {
          await openLogDialog()
          fireEvent.click(logDialogButton('삭제'))
        }
      },
      reply === notFound ? () => wait(2500) : settle,
    )
  }

  it('007/FR-007: 첫 화면으로 돌아간 뒤 온 기록 저장의 201은 화면을 옮기지 않고 매물과 단지를 다시 읽지 않는다', async () => {
    api = mockApi(server().handler)
    await expectHomeKept(
      'saveLog',
      async () => {
        press(WRITE_LOG)
        await logFormReady()
      },
      async () => {
        press(SAVE_LOG)
      },
    )
  })

  it('007/FR-008: 첫 화면으로 돌아간 뒤 온 기록 목록은 첫 화면을 바꾸지 않는다', async () => {
    api = mockApi(server({ logs: () => ({ status: 200, body: { visitLogs: [visitLogOf()] } }) }).handler)
    const hold = await reach(logs)
    await leaveToHome()
    const at = api.calls.length

    act(() => hold.release())
    await settle()
    expect(window.location.pathname).toBe('/')
    screen.getByRole('heading', { name: HOME })
    expect(logCards()).toEqual([])
    expect(api.calls.slice(at)).toEqual([])
  })

  it('007/FR-007: 입력한 메모는 저장을 기다리는 동안 localStorage, sessionStorage, 주소, 방문 기록의 state에 없다', async () => {
    // 주소에서 다른 글자로 바뀌지 않는 메모
    const memo = 'fake-memo-1234'
    api = mockApi(server().handler)
    const hold = holdTarget('saveLog')
    openAt(NEW_LOG_PAGE)
    await logFormReady()
    fill('메모', memo)
    press(SAVE_LOG)
    await waitFor(() => expect(hold.held).toBe(true))
    expect(field('메모').value).toBe(memo)
    expect(callsTo('saveLog')[0].body).toContain(memo)

    const kept = [{ ...localStorage }, { ...sessionStorage }, window.location.href, window.history.state as unknown]
    expect(JSON.stringify(kept)).not.toContain(memo)
    act(() => hold.release())
    await settle()
  })

  it('007/FR-002: 첫 화면으로 돌아간 뒤 온 작성 화면의 다른 단지의 매물은 첫 화면과 주소를 바꾸지 않는다', async () => {
    api = mockApi(server({ read: () => listingOf(OTHER_ID) }).handler)
    const hold = await reach(read)
    await leaveToHome()
    const at = api.calls.length

    act(() => hold.release())
    await settle()
    expect(window.location.pathname).toBe('/')
    screen.getByRole('heading', { name: HOME })
    expect(api.calls.slice(at)).toEqual([])
  })

  it('007/FR-022: 수정 화면의 매물 조회의 401이면 로그인 화면이다', () => expectLoginAfter401(editRead))
  it('007/FR-022: 수정 화면의 기록 목록의 401이면 로그인 화면이다', () => expectLoginAfter401(editLogs))
  it('007/FR-022: 기록 수정의 401이면 로그인 화면이다', () => expectLoginAfter401(saveEdit))
  it('007/FR-022: 기록 삭제의 401이면 로그인 화면이다', () => expectLoginAfter401(deleteLog))

  it('007/FR-022: 수정 화면의 매물 조회의 401이 첫 화면으로 돌아간 뒤 와도 로그인 화면이다', () => expectLoginAfterLate401(editRead))
  it('007/FR-022: 수정 화면의 기록 목록의 401이 첫 화면으로 돌아간 뒤 와도 로그인 화면이다', () => expectLoginAfterLate401(editLogs))
  it('007/FR-022: 기록 수정의 401이 첫 화면으로 돌아간 뒤 와도 로그인 화면이다', () => expectLoginAfterLate401(saveEdit))
  it('007/FR-022: 기록 삭제의 401이 첫 화면으로 돌아간 뒤 와도 로그인 화면이다', () => expectLoginAfterLate401(deleteLog))

  it('007/FR-022: 수정 화면의 매물 조회의 403 NO_HOUSEHOLD면 가구 목록을 다시 읽고 가구 없음 화면이다', () => expectRereadAfter403(editRead))
  it('007/FR-022: 수정 화면의 기록 목록의 403 NO_HOUSEHOLD면 가구 목록을 다시 읽고 가구 없음 화면이다', () => expectRereadAfter403(editLogs))
  it('007/FR-022: 기록 수정의 403 NO_HOUSEHOLD면 가구 목록을 다시 읽고 가구 없음 화면이다', () => expectRereadAfter403(saveEdit))
  it('007/FR-022: 기록 삭제의 403 NO_HOUSEHOLD면 가구 목록을 다시 읽고 가구 없음 화면이다', () => expectRereadAfter403(deleteLog))

  it('007/FR-022: 로그아웃 뒤 늦게 온 수정 화면의 매물 조회의 403은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(editRead, noHousehold))
  it('007/FR-022: 로그아웃 뒤 늦게 온 수정 화면의 기록 목록의 403은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(editLogs, noHousehold))
  it('007/FR-022: 로그아웃 뒤 늦게 온 기록 수정의 403은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(saveEdit, noHousehold))
  it('007/FR-022: 로그아웃 뒤 늦게 온 기록 삭제의 403은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(deleteLog, noHousehold))
  it('007/FR-022: 로그아웃 뒤 늦게 온 기록 수정의 401은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(saveEdit, unauthenticated))
  it('007/FR-022: 로그아웃 뒤 늦게 온 기록 삭제의 401은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(deleteLog, unauthenticated))

  it('007/FR-009: 수정 화면의 매물 조회의 404면 매물 삭제 안내를 보이고 2초 뒤 단지 상세로 replace 한다', () => expectGoneAfter404(editRead), 10_000)
  it('007/FR-009: 수정 화면의 기록 목록의 404면 매물 삭제 안내를 보이고 2초 뒤 단지 상세로 replace 한다', () => expectGoneAfter404(editLogs), 10_000)

  it('007/FR-018 007/US2-9: 수정 화면의 매물 조회의 409 COMPLEX_NOT_INTEREST면 문구 없이 바로 단지 상세로 replace 한다', () => expectComplexAfter409(editRead))
  it('007/FR-018 007/US2-9: 수정 화면의 기록 목록의 409 COMPLEX_NOT_INTEREST면 문구 없이 바로 단지 상세로 replace 한다', () => expectComplexAfter409(editLogs))
  it('007/FR-018 007/US2-9: 기록 수정의 409 COMPLEX_NOT_INTEREST면 문구 없이 바로 단지 상세로 replace 한다', () => expectComplexAfter409(saveEdit))
  it('007/FR-018 007/US2-9: 기록 삭제의 409 COMPLEX_NOT_INTEREST면 문구 없이 바로 단지 상세로 replace 한다', () => expectComplexAfter409(deleteLog))

  /** 기록 삭제 안내만 보인다. 입력란, 확인 창, 매물 삭제 안내가 없다. */
  async function expectLogDeleted(c: Case, reply: Reply) {
    api = mockApi(serverFor(c, () => reply).handler)
    const hold = await reach(c)
    act(() => hold.release())
    await screen.findByText(LOG_DELETED)
    expect(controls()).toEqual([])
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(bodyText()).not.toContain(DELETED)
    expectNoOtherMessages()
  }

  /** 문구가 1초 안에는 그대로이고 2초 뒤 매물 상세로 replace 한다. 매물은 삭제되지 않았으므로 매물 내용이 보인다. */
  async function expectDetailAfterLogDeleted(c: Case, reply: Reply) {
    await expectLogDeleted(c, reply)
    await wait(1000)
    expect(window.location.pathname).toBe(c.page)
    screen.getByText(LOG_DELETED)

    await waitFor(() => expect(window.location.pathname).toBe(LISTING_PAGE), { timeout: 2000 })
    await detailReady()
    for (const text of [DELETED, LOG_DELETED]) expect(bodyText()).not.toContain(text)
    await expectBackIsHome()
  }

  async function expectHomeKeptAfterLogDeleted(c: Case) {
    await expectLogDeleted(c, notFound)
    await leaveToHome()
    await wait(2500)
    expect(window.location.pathname).toBe('/')
    screen.getByRole('heading', { name: HOME })
    expect(bodyText()).not.toContain(LOG_DELETED)
  }

  it('007/FR-012 007/US2-8: 기록 수정의 404면 기록 삭제 안내를 보이고 2초 뒤 매물 상세로 replace 한다', () => expectDetailAfterLogDeleted(saveEdit, notFound), 10_000)
  it('007/FR-012 007/US2-8: 기록 삭제의 404면 확인 창이 닫히고 기록 삭제 안내를 보이며 2초 뒤 매물 상세로 replace 한다', () => expectDetailAfterLogDeleted(deleteLog, notFound), 10_000)
  it('007/FR-012 007/US2-8: 기록 목록에 없는 번호의 수정 주소를 열면 기록 삭제 안내를 보이고 2초 뒤 매물 상세로 replace 한다', () => expectDetailAfterLogDeleted(editLogs, logsReply(visitLogOf({ visitLogId: 902 }))), 10_000)

  it('007/FR-012 007/US2-8: 기록 수정의 404 뒤 2초 안에 화면을 떠나면 매물 상세로 옮기지 않는다', () => expectHomeKeptAfterLogDeleted(saveEdit), 10_000)
  it('007/FR-012 007/US2-8: 기록 삭제의 404 뒤 2초 안에 화면을 떠나면 매물 상세로 옮기지 않는다', () => expectHomeKeptAfterLogDeleted(deleteLog), 10_000)

  const othersLogs = logsReply(visitLogOf({ visitLogId: 902 }), visitLogOf({ mine: false, authorDisplayName: '아빠' }))

  it('007/FR-009 007/FR-011: 남의 기록 번호의 수정 주소를 열면 입력란 없이 바로 매물 상세로 replace 하고, 같은 목록의 내 기록 번호는 입력란이 보인다', async () => {
    api = mockApi(server({ logs: () => othersLogs }).handler)
    openAt(EDIT_LOG_PAGE.replace(`${LOG_ID}`, '902'))
    await logFormReady(EDIT_LOG_TITLE)
    cleanup()

    const hold = holdTarget('logs')
    openAt(EDIT_LOG_PAGE)
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    expect(controls()).toEqual([])
    expect(window.location.pathname).toBe(EDIT_LOG_PAGE)

    act(() => hold.release())
    // 삭제된 기록의 2초 대기 없이 바로 옮긴다. 옮기기 전까지 입력란이 한 번도 보이지 않는다
    let shown = false
    await waitFor(
      () => {
        shown ||= screen.queryByLabelText('방문일') !== null
        expect(window.location.pathname).toBe(LISTING_PAGE)
      },
      { timeout: 1000 },
    )
    await detailReady()
    expect(shown).toBe(false)
    expect(screen.queryByLabelText('방문일')).toBeNull()
    expect(bodyText()).not.toContain(LOG_DELETED)
    await expectBackIsHome()
  })

  it('007/FR-009 007/FR-011: 첫 화면으로 돌아간 뒤 온 수정 화면의 기록 목록에서 그 번호가 남의 기록이어도 첫 화면 그대로다', async () => {
    api = mockApi(server({ logs: () => othersLogs }).handler)
    const hold = await reach(editLogs)
    await leaveToHome()
    const at = api.calls.length

    act(() => hold.release())
    await settle()
    expect(window.location.pathname).toBe('/')
    screen.getByRole('heading', { name: HOME })
    expect(api.calls.slice(at)).toEqual([])
  })

  it('007/FR-009: 첫 화면으로 돌아간 뒤 온 기록 수정의 204는 화면을 옮기지 않고 매물과 단지를 다시 읽지 않는다', () => expectHomeKeptAfterChange(saveEdit, noContent))
  it('007/FR-012: 첫 화면으로 돌아간 뒤 온 기록 수정의 404는 화면을 옮기지 않고 매물과 단지를 다시 읽지 않는다', () => expectHomeKeptAfterChange(saveEdit, notFound), 10_000)
  it('007/FR-018: 첫 화면으로 돌아간 뒤 온 기록 수정의 409는 화면을 옮기지 않고 매물과 단지를 다시 읽지 않는다', () => expectHomeKeptAfterChange(saveEdit, complexNotInterest))
  it('007/FR-009: 첫 화면으로 돌아간 뒤 온 기록 수정의 500은 문구를 보이지 않고 매물과 단지를 다시 읽지 않는다', () => expectHomeKeptAfterChange(saveEdit, serverError))
  it('007/FR-010: 첫 화면으로 돌아간 뒤 온 기록 삭제의 204는 화면을 옮기지 않고 매물과 단지를 다시 읽지 않는다', () => expectHomeKeptAfterChange(deleteLog, noContent))
  it('007/FR-012: 첫 화면으로 돌아간 뒤 온 기록 삭제의 404는 화면을 옮기지 않고 매물과 단지를 다시 읽지 않는다', () => expectHomeKeptAfterChange(deleteLog, notFound), 10_000)
  it('007/FR-018: 첫 화면으로 돌아간 뒤 온 기록 삭제의 409는 화면을 옮기지 않고 매물과 단지를 다시 읽지 않는다', () => expectHomeKeptAfterChange(deleteLog, complexNotInterest))
  it('007/FR-010: 첫 화면으로 돌아간 뒤 온 기록 삭제의 500은 문구를 보이지 않고 매물과 단지를 다시 읽지 않는다', () => expectHomeKeptAfterChange(deleteLog, serverError))

  it('007/FR-022: 체크리스트 저장의 401이면 로그인 화면이다', () => expectLoginAfter401(saveChecklist))
  it('007/FR-022: 체크리스트 다시 불러오기의 401이면 로그인 화면이다', () => expectLoginAfter401(reload))

  it('007/FR-022: 체크리스트 저장의 401이 첫 화면으로 돌아간 뒤 와도 로그인 화면이다', () => expectLoginAfterLate401(saveChecklist))
  it('007/FR-022: 체크리스트 다시 불러오기의 401이 첫 화면으로 돌아간 뒤 와도 로그인 화면이다', () => expectLoginAfterLate401(reload))

  it('007/FR-022: 체크리스트 저장의 403 NO_HOUSEHOLD면 가구 목록을 다시 읽고 가구 없음 화면이다', () => expectRereadAfter403(saveChecklist))
  it('007/FR-022: 체크리스트 다시 불러오기의 403 NO_HOUSEHOLD면 가구 목록을 다시 읽고 가구 없음 화면이다', () => expectRereadAfter403(reload))

  it('007/FR-022: 로그아웃 뒤 늦게 온 체크리스트 저장의 403은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(saveChecklist, noHousehold))
  it('007/FR-022: 로그아웃 뒤 늦게 온 체크리스트 다시 불러오기의 403은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(reload, noHousehold))
  it('007/FR-022: 로그아웃 뒤 늦게 온 체크리스트 저장의 401은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(saveChecklist, unauthenticated))
  it('007/FR-022: 로그아웃 뒤 늦게 온 체크리스트 다시 불러오기의 401은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(reload, unauthenticated))

  /** 편집 화면이 보낸 요청의 응답이 첫 화면으로 떠난 뒤 와도 첫 화면 그대로이고 후속 요청이 없다. */
  async function expectHomeKeptAfterEditor(c: Case, reply: Reply) {
    api = mockApi(serverFor(c, () => reply).handler)
    // 첫 화면 앞에도 기록을 둔다. 떠난 뒤에도 한 칸 뒤로 가면 첫 화면을 벗어난다
    window.history.replaceState(null, '', PAGE)
    window.history.pushState(null, '', '/')
    const hold = await reach(c)
    await leave(c)
    const at = api.calls.length

    act(() => hold.release())
    await settle()
    expect(window.location.pathname).toBe('/')
    screen.getByRole('heading', { name: HOME })
    expectNoOtherMessages()
    expect(api.calls.slice(at)).toEqual([])
  }
  const newChecklist: Reply = { status: 200, body: { ...checklistBody, version: 'v2' } }

  it('007/FR-013: 첫 화면으로 돌아간 뒤 온 체크리스트 저장의 200은 화면과 방문 기록을 옮기지 않는다', () => expectHomeKeptAfterEditor(saveChecklist, newChecklist))
  it('007/FR-015: 첫 화면으로 돌아간 뒤 온 체크리스트 저장의 409는 화면과 방문 기록을 옮기지 않고 충돌 안내도 보이지 않는다', () => expectHomeKeptAfterEditor(saveChecklist, checklistModified))
  it('007/FR-013: 첫 화면으로 돌아간 뒤 온 체크리스트 저장의 500은 화면과 방문 기록을 옮기지 않고 문구도 보이지 않는다', () => expectHomeKeptAfterEditor(saveChecklist, serverError))
  it('007/FR-015: 첫 화면으로 돌아간 뒤 온 체크리스트 다시 불러오기의 200은 화면과 방문 기록을 옮기지 않는다', () => expectHomeKeptAfterEditor(reload, newChecklist))
  it('007/FR-015: 첫 화면으로 돌아간 뒤 온 체크리스트 다시 불러오기의 500은 화면과 방문 기록을 옮기지 않고 문구도 보이지 않는다', () => expectHomeKeptAfterEditor(reload, serverError))

  describe('사진 업로드의 응답(008/FR-021, 008/FR-004, 008 research R10)', () => {
    const upload: Case = { label: '새 기록의 사진 업로드', target: 'upload', page: NEW_LOG_PAGE }
    const uploadEdit: Case = { label: '수정 화면의 사진 업로드', target: 'upload', page: EDIT_LOG_PAGE }

    /** 고른 사진은 셋인데 업로드는 붙잡았던 하나뿐이다. */
    const expectOneUpload = () => expect(callsTo('upload')).toHaveLength(1)

    it('008/FR-021 008/US1-16: 업로드의 401이면 로그인 화면이고 남은 사진을 보내지 않는다', async () => {
      await expectLoginAfter401(upload)
      expectOneUpload()
    })

    it('008/FR-021 008/US1-16: 업로드의 401이 첫 화면으로 돌아간 뒤 와도 로그인 화면이고 남은 사진을 보내지 않는다', async () => {
      await expectLoginAfterLate401(upload)
      expectOneUpload()
    })

    it('008/FR-021 008/US1-16: 업로드의 403 NO_HOUSEHOLD면 가구 목록을 다시 읽고 가구 없음 화면이며 남은 사진을 보내지 않는다', async () => {
      await expectRereadAfter403(upload)
      expectOneUpload()
    })

    it('008/FR-021 008/US1-16: 업로드의 403 NO_HOUSEHOLD가 첫 화면으로 돌아간 뒤 와도 가구 목록을 다시 읽고 가구 없음 화면이며 남은 사진을 보내지 않는다', async () => {
      await expectRereadAfter403(upload, true)
      expectOneUpload()
    })

    it('008/FR-021: 로그아웃 뒤 늦게 온 업로드의 403은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(upload, noHousehold))
    it('008/FR-021: 로그아웃 뒤 늦게 온 업로드의 401은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(upload, unauthenticated))

    it('008/FR-021: 새 기록의 업로드가 404면 매물이 아니라 기록의 삭제 안내를 보이고 2초 뒤 매물 상세로 replace 하며 남은 사진을 보내지 않는다', async () => {
      await expectDetailAfterLogDeleted(upload, notFound)
      expectOneUpload()
    }, 10_000)

    it('008/FR-021: 수정 화면의 업로드가 404면 기록의 삭제 안내를 보이고 2초 뒤 매물 상세로 replace 하며 남은 사진을 보내지 않는다', async () => {
      await expectDetailAfterLogDeleted(uploadEdit, notFound)
      expectOneUpload()
    }, 10_000)

    it('008/FR-021 008/US1-17: 새 기록의 업로드가 409 COMPLEX_NOT_INTEREST면 문구 없이 바로 단지 상세로 replace 하고 남은 사진을 보내지 않는다', async () => {
      await expectComplexAfter409(upload)
      expectOneUpload()
    })

    it('008/FR-021 008/US1-17: 수정 화면의 업로드가 409 COMPLEX_NOT_INTEREST면 문구 없이 바로 단지 상세로 replace 하고 남은 사진을 보내지 않는다', async () => {
      await expectComplexAfter409(uploadEdit)
      expectOneUpload()
    })

    const openNewLog = async () => {
      press(WRITE_LOG)
      await logFormReady()
    }

    /** 사진 세 장 가운데 첫 업로드의 응답이 첫 화면으로 돌아간 뒤 온다. */
    async function expectHomeKeptAfterUpload(reply: Reply) {
      api = mockApi(server({ upload: () => reply }).handler)
      await expectHomeKept(
        'upload',
        openNewLog,
        async () => {
          await pickPhotos(1, 2, 3)
          press(SAVE_LOG)
        },
      )
      expect(bodyText()).not.toContain('업로드')
      expectOneUpload()
    }

    it('008/FR-021: 첫 업로드의 응답 전에 첫 화면으로 돌아가면 늦게 온 201은 화면을 옮기지 않고 남은 두 장을 보내지 않는다', () =>
      expectHomeKeptAfterUpload({ status: 201, body: { visitPhotoId: 31 } }))
    it('008/FR-021: 첫 업로드의 응답 전에 첫 화면으로 돌아가면 늦게 온 500은 문구를 보이지 않고 남은 두 장을 보내지 않는다', () =>
      expectHomeKeptAfterUpload(serverError))

    it('008/FR-021: 사진을 고르고 누른 기록 저장의 응답 전에 첫 화면으로 돌아가면 늦게 온 201은 화면을 옮기지 않고 고른 사진을 한 장도 보내지 않는다', async () => {
      api = mockApi(server().handler)
      await expectHomeKept('saveLog', openNewLog, async () => {
        await pickPhotos(1, 2)
        press(SAVE_LOG)
      })
      expect(callsTo('upload')).toEqual([])
    })

    it('008/FR-004 008/FR-021: 고른 파일의 이름과 내용은 주소, localStorage, sessionStorage, 방문 기록의 state, 요청의 주소와 머리글과 본문에 없고, 업로드의 본문은 줄인 사진이다', async () => {
      api = mockApi(server().handler)
      const hold = await reach(upload)
      const kept = JSON.stringify([{ ...localStorage }, { ...sessionStorage }, window.location.href, window.history.state as unknown])
      act(() => hold.release())
      await detailReady()

      const uploads = callsTo('upload')
      expect(uploads).toHaveLength(3)
      // 고른 파일을 그대로 보내면 원본의 위치 정보가 나간다. 같은 객체인지 본다
      uploads.forEach((call, index) => expect(call.blob).toBe(photos[index + 1].picked?.blob))
      const sent = api.calls.map((call) => [call.path, call.search, call.body, ...call.headers].join('\n')).join('\n')
      // 머리글까지 펼쳐졌는지 먼저 확인한다
      expect(sent).toContain('image/jpeg')
      for (const { file } of photos.slice(1, 4)) {
        for (const text of [file.name, await file.text()]) {
          expect(kept).not.toContain(text)
          expect(sent).not.toContain(text)
        }
      }
    })
  })

  describe('사진 삭제의 응답(008/FR-021, 008/US2-5, 008 research R10)', () => {
    const deletePhoto: Case = { label: '사진 삭제', target: 'deletePhoto', page: EDIT_LOG_PAGE }

    it('008/FR-021: 사진 삭제의 401이면 로그인 화면이다', () => expectLoginAfter401(deletePhoto))
    it('008/FR-021: 사진 삭제의 401이 첫 화면으로 돌아간 뒤 와도 로그인 화면이다', () => expectLoginAfterLate401(deletePhoto))
    it('008/FR-021: 사진 삭제의 403 NO_HOUSEHOLD면 가구 목록을 다시 읽고 가구 없음 화면이다', () => expectRereadAfter403(deletePhoto))
    it('008/FR-021: 사진 삭제의 403 NO_HOUSEHOLD가 첫 화면으로 돌아간 뒤 와도 가구 목록을 다시 읽고 가구 없음 화면이다', () => expectRereadAfter403(deletePhoto, true))
    it('008/FR-021: 로그아웃 뒤 늦게 온 사진 삭제의 403은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(deletePhoto, noHousehold))
    it('008/FR-021: 로그아웃 뒤 늦게 온 사진 삭제의 401은 로그인 화면을 바꾸지 않고 가구 목록도 다시 읽지 않는다', () => expectLoginKeptAfterLogout(deletePhoto, unauthenticated))

    it('008/US2-5: 사진 삭제의 409 COMPLEX_NOT_INTEREST면 문구 없이 바로 단지 상세로 replace 한다', () => expectComplexAfter409(deletePhoto))

    it('008/FR-021: 첫 화면으로 돌아간 뒤 온 사진 삭제의 204는 화면을 옮기지 않고 매물과 단지를 다시 읽지 않는다', () => expectHomeKeptAfterChange(deletePhoto, noContent))
    it('008/FR-021: 첫 화면으로 돌아간 뒤 온 사진 삭제의 409는 화면을 옮기지 않고 매물과 단지를 다시 읽지 않는다', () => expectHomeKeptAfterChange(deletePhoto, complexNotInterest))
    it('008/FR-021: 첫 화면으로 돌아간 뒤 온 사진 삭제의 500은 문구를 보이지 않고 매물과 단지를 다시 읽지 않는다', () => expectHomeKeptAfterChange(deletePhoto, serverError))
  })
})
