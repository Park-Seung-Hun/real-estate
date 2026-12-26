/**
 * 008 T031 US1 사진 고르기와 업로드와 보기(008 spec US1-1~US1-4, US1-7~US1-13, US1-19, FR-001~FR-003, FR-005~FR-007, FR-021, FR-024, SC-001, SC-003, research R9, R10).
 * 공개 표면: 작성 화면의 "사진 추가"가 숨긴 input[type="file"]을 누르고, "기록 저장"이 기록을 저장한 뒤 `POST /api/v1/household/visit-logs/{번호}/photos`를 한 장씩 보낸다.
 * 매물 상세의 기록 카드(.visit-log)와 작성 화면이 저장된 사진을 `GET /api/v1/household/visit-photos/{번호}`를 가리키는 링크와 그림으로 보인다.
 * 고른 파일을 줄이는 `web/src/photo.ts`는 모의로 바꾼다(jsdom에는 그림을 읽는 함수가 없다). 401, 403 NO_HOUSEHOLD, 404, 409 COMPLEX_NOT_INTEREST와
 * 화면을 떠난 뒤의 응답은 listing-security.test.tsx가 확인한다.
 * 008 T039 US2 저장된 사진의 삭제(008 spec US2-1~US2-3, US2-6, FR-008, FR-021, research R9, R10).
 * 공개 표면: 작성 화면의 저장된 사진마다 있는 "삭제"(aria-label "1번 사진 삭제")가 role="dialog" "사진 삭제" 확인 창을 열고, 창의 "삭제"가
 * `DELETE /api/v1/household/visit-photos/{번호}`를 보낸다. 사진 삭제의 404는 여기서 확인한다.
 */
import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { toPhoto } from '../../src/photo'
import {
  bodiesOf,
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
  press,
  type Reply,
  serverError,
  settle,
  watchNavigation,
} from './api-mock'
import {
  checkbox,
  CHECKLIST_PATH,
  checklistBody,
  controls,
  DELETE_LOG,
  DELETE_PHOTO,
  EDIT_ITEMS,
  fakeToPhoto,
  field,
  fillTyped,
  invalidAt,
  LISTING_PATH,
  listingBody,
  LOG_DELETED,
  LOG_ID,
  LOG_PATH,
  logCards,
  logFormReady,
  LOGS_PATH,
  notFound,
  NOW,
  openDetail,
  openEdit,
  openEditor,
  openForm,
  openPhotoDialog,
  permissionDenied,
  photoDialogButton,
  photos,
  PHOTOS_PATH,
  pick,
  pickPhotos,
  previewOf,
  RETRY,
  SAVE_FAILED,
  SAVE_LOG,
  savedToDetail,
  SCORE,
  SERVER_DETAIL,
  TYPED_BODY,
  values,
  viewPath,
  visitLogOf,
  WRITE_LOG,
} from './listing-page'

vi.mock('../../src/photo', () => ({ toPhoto: vi.fn() }))

const ADD_PHOTO = '사진 추가'
const LIMIT = '사진은 기록 하나에 10장까지 추가할 수 있습니다.'
const UNUSABLE = '사용할 수 없는 사진입니다. 다른 사진을 골라 주세요.'
const DELETE_WARNING = '사진이 삭제되고 되돌릴 수 없습니다.'
const BROKEN = '사진을 불러오지 못했습니다.'
const uploadFailed = (left: number) => `기록은 저장했습니다. 사진 ${left}장을 업로드하지 못했습니다. 다시 시도하세요.`
const uploading = (nth: number, total: number) => `사진을 업로드하고 있습니다. (${nth}/${total})`

/** 저장된 사진 여덟 장 */
const EIGHT = [11, 12, 13, 14, 15, 16, 17, 18]

// 계약(specs/008-visit-photos/contracts/openapi.yaml)의 VisitPhotoLimit 예시. detail은 화면에 보이지 않아야 한다
const visitPhotoLimit: Reply = {
  status: 409,
  body: {
    type: 'https://example.com/problems/visit-photo-limit',
    title: '사진을 더 추가할 수 없습니다',
    status: 409,
    detail: SERVER_DETAIL,
    code: 'VISIT_PHOTO_LIMIT',
  },
}

type Log = { visitLogId: number; visitPhotoIds: number[] }
type Outcome = ReturnType<Parameters<typeof mockApi>[0]>
type Options = {
  /** 저장된 기록 */
  logs?: object[]
  /** 기록 작성이나 수정이 처음 한 번 저장 없이 쓰는 응답 */
  save?: Outcome
  /** 업로드가 차례로 쓰는 응답. undefined이거나 다 쓰면 저장한다. */
  uploads?: Outcome[]
  /** 사진 삭제가 차례로 쓰는 응답. 다 쓰면 삭제한다. */
  deletes?: Outcome[]
}

let navigation: ReturnType<typeof watchNavigation>
let api: ReturnType<typeof mockApi>

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date(NOW))
  vi.mocked(toPhoto).mockReset().mockImplementation(fakeToPhoto)
  navigation = watchNavigation()
})

afterEach(async () => {
  vi.useRealTimers()
  cleanup()
  await navigation.stop()
  vi.unstubAllGlobals()
  expect(navigation.attempts).toEqual([])
  expect(api.unmatched).toEqual([])
})

/** 기록과 그 사진 번호를 갖는 서버 흉내. 새 기록의 번호는 LOG_ID이고, 업로드한 사진은 31번부터 LOG_ID 기록의 맨 뒤에 붙는다. */
function server({ logs = [], save, uploads = [], deletes = [] }: Options = {}) {
  let saved = logs as Log[]
  let nextPhotoId = 31
  api = mockApi((call): Outcome => {
    if (is(call, 'POST', LOGS_PATH) || is(call, 'PUT', LOG_PATH)) {
      const reply = save
      save = undefined
      if (reply) return reply
      if (call.method === 'PUT') return noContent
      saved = [visitLogOf() as Log]
      return { status: 201, body: { visitLogId: LOG_ID } }
    }
    if (is(call, 'POST', PHOTOS_PATH)) {
      const reply = uploads.shift()
      if (reply) return reply
      const visitPhotoId = nextPhotoId++
      saved = saved.map((log) => (log.visitLogId === LOG_ID ? { ...log, visitPhotoIds: [...log.visitPhotoIds, visitPhotoId] } : log))
      return { status: 201, body: { visitPhotoId } }
    }
    if (saved.some((log) => log.visitPhotoIds.some((id) => is(call, 'DELETE', viewPath(id))))) {
      const reply = deletes.shift()
      if (reply) return reply
      saved = saved.map((log) => ({ ...log, visitPhotoIds: log.visitPhotoIds.filter((id) => viewPath(id) !== call.path) }))
      return noContent
    }
    if (call.method !== 'GET') return undefined
    if (call.path === LOGS_PATH) return { status: 200, body: { visitLogs: saved } }
    if (call.path === CHECKLIST_PATH) return { status: 200, body: checklistBody }
    if (call.path === LISTING_PATH) return { status: 200, body: listingBody }
    if (call.path === '/api/v1/me') return me
    if (call.path === '/api/v1/household') return members
    return undefined
  })
}

/** 사진이 ids인 내 기록의 수정 화면을 연다. */
async function openEditWith(ids: number[], options: Options = {}) {
  server({ logs: [visitLogOf({ visitPhotoIds: ids })], ...options })
  await openEdit()
}

/** 상태를 바꾸는 요청. 보낸 순서다. */
const changes = () => api.calls.filter((call) => call.method !== 'GET').map((call) => `${call.method} ${call.path}`)
const CREATE = `POST ${LOGS_PATH}`
const UPDATE = `PUT ${LOG_PATH}`
const UPLOAD = `POST ${PHOTOS_PATH}`
const uploads = () => callsOf(api, 'POST', PHOTOS_PATH)
/** 업로드한 사진의 photos 번호. toPhoto가 준 Blob이 그대로 본문이 아니면 -1이다. */
const uploaded = () => uploads().map((call) => photos.findIndex((photo) => photo.picked !== null && photo.picked.blob === call.blob))

const deletion = (id: number) => `DELETE ${viewPath(id)}`
/** 요소 안 그림의 alt와 주소 */
const imagesIn = (element: Element) => Array.from(element.querySelectorAll('img'), (img) => [img.alt, img.getAttribute('src')])
/** 저장된 사진의 그림. 1번부터 센다. */
const savedImages = (ids: number[]) => ids.map((id, index) => [`${index + 1}번 사진`, viewPath(id)])
/** 보이는 글자가 text인 버튼의 이름 */
const namesOf = (text: string) =>
  screen
    .queryAllByRole('button')
    .filter((element) => element.textContent === text)
    .map((element) => element.getAttribute('aria-label'))
const removeNames = () => namesOf('빼기')
/** 저장된 사진의 "삭제" 버튼의 이름. 확인 창이 닫혀 있을 때 부른다. */
const deleteNames = () => namesOf('삭제')

/** 저장된 사진(saved는 사진 번호) 다음에 고른 사진(picked는 photos의 번호)이 이어지는 순서로 보이고, "빼기"는 고른 사진에만 있다. */
async function expectPhotos(saved: number[], picked: number[]) {
  const nth = (index: number) => `${saved.length + index + 1}번 사진`
  await waitFor(() =>
    expect([imagesIn(document.body), removeNames()]).toEqual([
      [...savedImages(saved), ...picked.map((number, index) => [nth(index), previewOf(number)])],
      picked.map((_, index) => `${nth(index)} 빼기`),
    ]),
  )
}

/** 사진 안내의 문구. 하나뿐이거나 없다. */
const notices = () => screen.queryAllByRole('alert').map((element) => element.textContent)
const progress = () => screen.queryByRole('status')?.textContent
/** 업로드 실패 안내가 점수와 "기록 저장" 사이에 하나 있고 진행 문구는 없다. */
async function expectUploadFailed(left: number) {
  const message = await screen.findByText(uploadFailed(left))
  await settle()
  expectInOrder(field(SCORE), message, button(SAVE_LOG))
  expect(screen.getAllByText(/업로드하지 못했습니다/)).toHaveLength(1)
  expect(progress()).toBeUndefined()
}

/** 문서에 이 순서로 있다. */
function expectInOrder(...elements: Element[]) {
  for (const [index, element] of elements.slice(1).entries()) {
    expect(elements[index].compareDocumentPosition(element) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
  }
}

/** 방문일, 체크박스 넷, 메모, 점수의 비활성 여부 */
const inputsDisabled = () =>
  controls()
    .filter((control) => control.type !== 'file')
    .map((control) => control.disabled)
const all = (disabled: boolean) => Array<boolean>(7).fill(disabled)

/** 다음에 읽는 파일 하나를 돌려준 함수를 부를 때까지 늦춘다. */
function holdPhoto() {
  let finish = () => {}
  vi.mocked(toPhoto).mockImplementationOnce(async (file) => {
    await new Promise<void>((resolve) => {
      finish = resolve
    })
    return fakeToPhoto(file)
  })
  return () => finish()
}

/** 새 기록에 사진 1번부터 count번까지 골라 저장하고, 업로드가 멈춘 안내가 보일 때까지 기다린다. */
async function saveUntilFailed(count: number, replies: Outcome[], left: number) {
  server({ uploads: replies })
  await openForm()
  await pickPhotos(...Array.from({ length: count }, (_, index) => index + 1))
  press(SAVE_LOG)
  await expectUploadFailed(left)
}

describe('고르기(008/US1-1, 008/US1-7, 008/US1-8, 008/US1-11, 008/FR-001, 008/FR-005, 008/FR-006)', () => {
  it('008/US1-1 008/FR-001: "사진 추가"가 여러 장을 고르는 입력란을 열고, 고른 순서대로 그림과 순서가 붙은 "빼기"가 체크리스트와 메모 사이에 보이며 저장 전에는 요청이 없다', async () => {
    server()
    await openForm()
    expectInOrder(checkbox('엘리베이터'), screen.getByRole('heading', { name: '사진' }), button(ADD_PHOTO), field('메모'))
    const input = document.querySelector<HTMLInputElement>('input[type="file"]')
    expect([input?.multiple, input?.accept]).toEqual([true, 'image/jpeg,image/png'])
    const opened = vi.fn()
    input?.addEventListener('click', opened)
    press(ADD_PHOTO)
    expect(opened).toHaveBeenCalledTimes(1)

    const at = api.calls.length
    pick(3, 1, 2)
    await expectPhotos([], [3, 1, 2])
    await settle()
    expectInOrder(checkbox('엘리베이터'), screen.getByRole('img', { name: '1번 사진' }), field('메모'))
    expect(notices()).toEqual([])
    expect(api.calls.slice(at)).toEqual([])
  })

  it('008/US1-7 008/FR-005: 저장된 사진이 여덟 장이면 고른 세 장 가운데 앞의 두 장만 추가되고 10장 안내가 사진 아래에 보인다', async () => {
    await openEditWith(EIGHT)
    pick(1, 2, 3)
    await screen.findByText(LIMIT)
    await expectPhotos(EIGHT, [1, 2])
    expect(notices()).toEqual([LIMIT])
    expectInOrder(screen.getByRole('img', { name: '10번 사진' }), screen.getByRole('alert'), field('메모'))
  })

  it('008/US1-8 008/FR-006: 읽을 수 없는 파일과 사진을 함께 고르면 사진만 추가되고 사용할 수 없는 사진 안내가 보인다', async () => {
    server()
    await openForm()
    pick(0, 1)
    await screen.findByText(UNUSABLE)
    await expectPhotos([], [1])
    expect(notices()).toEqual([UNUSABLE])
  })

  it('008/US1-8 008/FR-005 008/FR-006: 저장된 여덟 장에 읽을 수 없는 파일 하나와 사진 두 장을 고르면 파일은 세지 않아 두 장이 모두 추가되고 사용할 수 없는 사진 안내가 보인다', async () => {
    await openEditWith(EIGHT)
    pick(0, 1, 2)
    await screen.findByText(UNUSABLE)
    await expectPhotos(EIGHT, [1, 2])
    expect(notices()).toEqual([UNUSABLE])
  })

  it('008/US1-8 008/FR-005 008/FR-006: 저장된 여덟 장에 읽을 수 없는 파일 하나와 사진 세 장을 고르면 두 장만 추가되고 10장 안내만 보인다', async () => {
    await openEditWith(EIGHT)
    pick(0, 1, 2, 3)
    await screen.findByText(LIMIT)
    await expectPhotos(EIGHT, [1, 2])
    expect(notices()).toEqual([LIMIT])
  })

  it('008/FR-001 008/FR-005 008/FR-006 008 research R9: 저장된 여덟 장에 사진 세 장과 읽을 수 없는 파일을 이 순서로 고르면 앞 파일을 다 읽은 뒤 다음을 읽어 고른 순서대로 두 장이 추가되고, 넘친 사진에서 멈춰 나머지를 읽지 않으며 10장 안내만 보인다', async () => {
    await openEditWith(EIGHT)
    const finish = holdPhoto()
    pick(1, 2, 3, 0)
    await settle()
    expect(toPhoto).toHaveBeenCalledTimes(1)

    act(() => finish())
    await screen.findByText(LIMIT)
    await settle()
    await expectPhotos(EIGHT, [1, 2])
    expect(notices()).toEqual([LIMIT])
    expect(toPhoto).toHaveBeenCalledTimes(3)
  })

  it('008/FR-006 008 research R9: 사진 안내는 다음에 사진을 고르거나 빼거나 저장하면 사라진다', async () => {
    server()
    await openForm()
    const showNotice = async () => {
      pick(0)
      await screen.findByText(UNUSABLE)
      await settle()
    }
    await showNotice()
    await pickPhotos(1)
    expect(notices()).toEqual([])

    await showNotice()
    press('1번 사진 빼기')
    await expectPhotos([], [])
    expect(notices()).toEqual([])

    await showNotice()
    const hold = holdNext('POST', LOGS_PATH)
    press(SAVE_LOG)
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    expect(notices()).toEqual([])
    act(() => hold.release())
    await savedToDetail()
  })

  it('008/FR-001 008 research R9: 고른 사진을 뺀 뒤 같은 파일을 다시 고를 수 있다', async () => {
    server()
    await openForm()
    await pickPhotos(1)
    press('1번 사진 빼기')
    await expectPhotos([], [])
    pick(1)
    await expectPhotos([], [1])
  })

  it('008/US1-11 008/FR-001: "항목 편집"을 열었다가 돌아와도 고른 사진이 순서대로 남는다', async () => {
    server()
    await openForm()
    await pickPhotos(2, 1)
    await openEditor()
    expect(imagesIn(document.body)).toEqual([])
    press('<')
    await logFormReady()
    await expectPhotos([], [2, 1])
  })
})

describe('저장과 업로드(008/US1-2, 008/US1-4, 008/US1-10, 008/FR-002)', () => {
  it('008/US1-2 008/FR-002 008/SC-001: 기록을 저장한 뒤 줄인 사진을 앞 응답이 온 다음에 하나씩 보내며 몇 번째인지 보이고, 모두 끝나면 매물 상세의 그 기록에 고른 순서로 보이며 뒤로 가면 작성 화면이 아니다', async () => {
    server()
    await openDetail()
    press(WRITE_LOG)
    await logFormReady()
    fillTyped()
    await pickPhotos(3, 1, 2)

    let hold = holdNext('POST', LOGS_PATH)
    press(SAVE_LOG)
    for (const nth of [1, 2, 3]) {
      await waitFor(() => expect(hold.held).toBe(true))
      await settle()
      expect(uploads()).toHaveLength(nth - 1)
      const next = holdNext('POST', PHOTOS_PATH)
      const { release } = hold
      act(() => release())
      await waitFor(() => expect(next.held).toBe(true))
      await waitFor(() => expect(progress()).toBe(uploading(nth, 3)))
      expectInOrder(field(SCORE), screen.getByRole('status'), button(SAVE_LOG))
      hold = next
    }
    act(() => hold.release())

    await savedToDetail()
    expect(changes()).toEqual([CREATE, UPLOAD, UPLOAD, UPLOAD])
    expect(bodiesOf(api, 'POST', LOGS_PATH)).toStrictEqual([TYPED_BODY])
    expect(uploaded()).toEqual([3, 1, 2])
    expect(uploads().map((call) => call.headers.get('Content-Type'))).toEqual(['image/jpeg', 'image/jpeg', 'image/jpeg'])
    expect(imagesIn(logCards()[0])).toEqual(savedImages([31, 32, 33]))
    await leaveToHome()
  })

  it('008/US1-4 008/FR-002: 수정 화면에서 고른 사진은 저장된 사진 뒤에 이어서 번호가 붙고, 저장하면 수정 요청 뒤에 업로드되어 매물 상세에서도 그 뒤에 보인다', async () => {
    await openEditWith([11, 12])
    await expectPhotos([11, 12], [])
    pick(2, 1)
    await expectPhotos([11, 12], [2, 1])
    press(SAVE_LOG)

    await savedToDetail()
    expect(changes()).toEqual([UPDATE, UPLOAD, UPLOAD])
    expect(uploaded()).toEqual([2, 1])
    expect(imagesIn(logCards()[0])).toEqual(savedImages([11, 12, 31, 32]))
  })

  /** 기록 저장이 실패하면 007의 문구가 보이고 업로드 요청이 없으며 입력한 값과 고른 사진이 남는다. */
  async function saveFails(save: Reply, message: string) {
    server({ save })
    await openForm()
    fillTyped()
    await pickPhotos(1, 2)
    const typed = values()
    press(SAVE_LOG)
    await screen.findByText(message)
    await settle()
    expect(changes()).toEqual([CREATE])
    expect(values()).toEqual(typed)
    expect(inputsDisabled()).toEqual(all(false))
    await expectPhotos([], [1, 2])
    expect(bodyText()).not.toContain('업로드하지 못했습니다')
  }

  it('008/US1-10 008/FR-002: 기록 저장이 400이면 007의 안내가 보이고 사진을 업로드하지 않으며 입력한 값과 고른 사진이 남는다', () =>
    saveFails(invalidAt('#/checkedItemIds'), RETRY))
  it('008/US1-10 008/FR-002: 기록 저장이 500이면 007의 안내가 보이고 사진을 업로드하지 않으며 입력한 값과 고른 사진이 남는다', () =>
    saveFails(serverError, SAVE_FAILED))
})

describe('업로드 실패와 이어 하기(008/US1-9, 008/US1-19, 008/FR-003, 008/FR-024)', () => {
  it('008/US1-9 008/US1-19 008/FR-003 008/FR-024 008/SC-003: 다섯 장 가운데 세 번째가 500이면 멈추고 남은 세 장과 안내가 보이며 입력란이 비활성이고, 다시 누르면 기록 요청 없이 남은 셋만 보낸 뒤 매물 상세다', async () => {
    server({ uploads: [undefined, undefined, serverError] })
    await openForm()
    fillTyped()
    await pickPhotos(1, 2, 3, 4, 5)
    const typed = values()
    expect([...inputsDisabled(), button(EDIT_ITEMS).disabled]).toEqual([...all(false), false])
    press(SAVE_LOG)

    await expectUploadFailed(3)
    expect(uploaded()).toEqual([1, 2, 3])
    // 업로드한 두 장은 저장된 사진이 되었다
    await expectPhotos([31, 32], [3, 4, 5])
    expect(notices()).toEqual([])
    expect(values()).toEqual(typed)
    expect([...inputsDisabled(), button(EDIT_ITEMS).disabled]).toEqual([...all(true), true])

    const hold = holdNext('POST', PHOTOS_PATH)
    press(SAVE_LOG)
    await waitFor(() => expect(hold.held).toBe(true))
    // 이번에 보낼 장수로 다시 센다
    await waitFor(() => expect(progress()).toBe(uploading(1, 3)))
    expect(bodyText()).not.toContain('업로드하지 못했습니다')
    act(() => hold.release())

    await savedToDetail()
    expect(changes()).toEqual([CREATE, ...Array<string>(6).fill(UPLOAD)])
    expect(uploaded()).toEqual([1, 2, 3, 3, 4, 5])
    expect(imagesIn(logCards()[0])).toEqual(savedImages([31, 32, 33, 34, 35]))
    await leaveToHome()
  })

  it('008/FR-003: 실패한 뒤 사진을 빼면 안내의 장수를 다시 세고, 모두 빼면 안내가 사라지지만 입력란은 비활성이며, 저장을 누르면 요청 없이 매물 상세다', async () => {
    await saveUntilFailed(3, [serverError], 3)
    press('2번 사진 빼기')
    await expectUploadFailed(2)
    await expectPhotos([], [1, 3])

    press('1번 사진 빼기')
    await expectUploadFailed(1)
    press('1번 사진 빼기')
    await expectPhotos([], [])
    await settle()
    expect(bodyText()).not.toContain('업로드하지 못했습니다')
    expect([...inputsDisabled(), button(EDIT_ITEMS).disabled]).toEqual([...all(true), true])

    press(SAVE_LOG)
    await savedToDetail()
    expect(changes()).toEqual([CREATE, UPLOAD])
  })

  it('008/FR-003: 실패한 뒤 한 장을 더 고르면 안내의 장수가 늘고, 다시 누르면 기록 요청 없이 넷을 모두 업로드한다', async () => {
    await saveUntilFailed(3, [serverError], 3)
    pick(4)
    await expectUploadFailed(4)
    await expectPhotos([], [1, 2, 3, 4])

    press(SAVE_LOG)
    await savedToDetail()
    expect(changes()).toEqual([CREATE, ...Array<string>(5).fill(UPLOAD)])
    expect(uploaded()).toEqual([1, 1, 2, 3, 4])
    expect(imagesIn(logCards()[0])).toEqual(savedImages([31, 32, 33, 34]))
  })

  it('008/FR-003: 업로드 도중 네트워크가 끊기면 멈추고 남은 사진과 업로드 실패 안내가 보인다', async () => {
    await saveUntilFailed(2, [networkError], 2)
    await expectPhotos([], [1, 2])
    expect(uploads()).toHaveLength(1)
    expect(notices()).toEqual([])
  })

  it('008/FR-003: 수정 화면의 업로드가 403 PERMISSION_DENIED면 멈추고 남은 사진과 업로드 실패 안내가 보이며, 다시 눌러도 수정 요청은 하나다', async () => {
    await openEditWith([11], { uploads: [permissionDenied] })
    await pickPhotos(1, 2)
    press(SAVE_LOG)
    await expectUploadFailed(2)
    await expectPhotos([11], [1, 2])
    expect(notices()).toEqual([])
    expect(bodyText()).not.toContain(SERVER_DETAIL)
    expect(inputsDisabled()).toEqual(all(true))
    expect(changes()).toEqual([UPDATE, UPLOAD])

    press(SAVE_LOG)
    await savedToDetail()
    expect(changes()).toEqual([UPDATE, UPLOAD, UPLOAD, UPLOAD])
  })

  it('008/FR-003 008/FR-006: 업로드가 400이면 멈추고 업로드 실패 안내와 함께 사진 아래에 사용할 수 없는 사진 안내가 보인다', async () => {
    await saveUntilFailed(2, [invalidAt('#')], 2)
    await expectPhotos([], [1, 2])
    expect(uploads()).toHaveLength(1)
    expect(notices()).toEqual([UNUSABLE])
    expect(bodyText()).not.toContain(SERVER_DETAIL)
  })

  it('008/FR-003 008/FR-005: 업로드가 409 VISIT_PHOTO_LIMIT이면 멈추고 업로드 실패 안내와 함께 사진 아래에 10장 안내가 보인다', async () => {
    await saveUntilFailed(2, [visitPhotoLimit], 2)
    await expectPhotos([], [1, 2])
    expect(uploads()).toHaveLength(1)
    expect(notices()).toEqual([LIMIT])
    expect(bodyText()).not.toContain(SERVER_DETAIL)
  })
})

describe('기다리는 동안의 버튼과 입력란(008/FR-021, 008 research R9)', () => {
  /**
   * 사진 두 장을 고르고 저장하면서, 두 번째 사진을 줄이는 동안과 저장(method path)과 첫 업로드의 응답 전에 names와 모든 "빼기"가 비활성이고
   * 다시 눌러도 요청이 늘지 않는지 본다. 입력란은 사진을 줄이는 동안 활성이고 저장과 첫 업로드의 응답 전에 비활성이다.
   */
  async function expectDisabledWhileWaiting(names: string[], method: string, path: string, saved: number[]) {
    const disabled = () => [...names, ...removeNames().map(String)].map((name) => button(name).disabled)
    const none = [...names, '빼기'].map(() => false)
    const every = none.map(() => true)
    await pickPhotos(1)
    expect(disabled()).toEqual(none)

    const finish = holdPhoto()
    pick(2)
    await waitFor(() => expect(disabled()).toEqual(every))
    expect(inputsDisabled()).toEqual(all(false))
    press(SAVE_LOG)
    await settle()
    expect(changes()).toEqual([])
    act(() => finish())
    await expectPhotos(saved, [1, 2])
    await waitFor(() => expect(disabled()).toEqual([...none, false]))

    const saving = holdNext(method, path)
    press(SAVE_LOG)
    press(SAVE_LOG)
    await waitFor(() => expect(saving.held).toBe(true))
    await settle()
    expect(disabled()).toEqual([...every, true])
    expect(inputsDisabled()).toEqual(all(true))
    expect(changes()).toEqual([`${method} ${path}`])

    const upload = holdNext('POST', PHOTOS_PATH)
    act(() => saving.release())
    await waitFor(() => expect(upload.held).toBe(true))
    await settle()
    expect(disabled()).toEqual([...every, true])
    expect(inputsDisabled()).toEqual(all(true))
    press(SAVE_LOG)
    await settle()
    expect(changes()).toEqual([`${method} ${path}`, UPLOAD])

    act(() => upload.release())
    await savedToDetail()
    expect(changes()).toEqual([`${method} ${path}`, UPLOAD, UPLOAD])
  }

  it('008/FR-021 008 research R9: 새 기록에서 사진을 줄이는 동안과 저장과 업로드의 응답 전에 "기록 저장", "사진 추가", "빼기", "항목 편집"이 비활성이고 다시 눌러도 요청이 하나이며, 입력란은 사진을 줄이는 동안 활성이고 저장과 업로드의 응답 전에 비활성이다', async () => {
    server()
    await openForm()
    await expectDisabledWhileWaiting([SAVE_LOG, ADD_PHOTO, EDIT_ITEMS], 'POST', LOGS_PATH, [])
  })

  it('008/FR-021 008 research R9: 수정 화면에서 사진을 줄이는 동안과 저장과 업로드의 응답 전에 "기록 저장", "사진 추가", "빼기", "삭제", "기록 삭제"가 비활성이고 다시 눌러도 요청이 하나이며, 입력란은 사진을 줄이는 동안 활성이고 저장과 업로드의 응답 전에 비활성이다', async () => {
    await openEditWith([11])
    await expectDisabledWhileWaiting([SAVE_LOG, ADD_PHOTO, '1번 사진 삭제', DELETE_LOG], 'PUT', LOG_PATH, [11])
  })
})

describe('저장된 사진(008/US1-3, 008/US1-12, 008/US1-13, 008/FR-007)', () => {
  /** 내 기록의 사진은 셋, 다른 구성원의 기록은 하나, 마지막 기록은 없다. 번호는 글자로 정렬하면 순서가 달라진다. */
  async function openDetailWithPhotos() {
    server({
      logs: [
        visitLogOf({ visitPhotoIds: [9, 10, 21] }),
        visitLogOf({ visitLogId: 902, mine: false, authorDisplayName: '아빠', visitPhotoIds: [15] }),
        visitLogOf({ visitLogId: 903, visitedOn: '2026-10-10' }),
      ],
    })
    await openDetail()
    await waitFor(() => expect(logCards()).toHaveLength(3))
  }

  /** 저장된 사진마다 새 탭으로 여는 링크가 있고 그 안에 그림이 있다. */
  const expectLinks = (element: Element, ids: number[]) =>
    expect(
      Array.from(element.querySelectorAll('a img'), (img) => {
        const link = img.closest('a')
        return [link?.getAttribute('href'), link?.target, link?.rel, img.getAttribute('src'), img.getAttribute('loading')]
      }),
    ).toEqual(ids.map((id) => [viewPath(id), '_blank', 'noopener', viewPath(id), 'lazy']))

  it('008/US1-3 008/FR-007: 매물 상세의 두 사람의 기록마다 체크리스트 결과와 메모 사이에 사진이 저장된 순서대로 보이고, 사진이 없는 기록에는 자리가 없다', async () => {
    await openDetailWithPhotos()
    const [mine, others, empty] = logCards()
    expect([mine, others, empty].map(imagesIn)).toEqual([savedImages([9, 10, 21]), savedImages([15]), []])
    for (const card of [mine, others]) {
      const checks = card.querySelectorAll('input[type="checkbox"]')
      expectInOrder(checks[checks.length - 1], card.querySelector('.photos')!, card.querySelector('.memo')!)
    }
    expect(empty.querySelector('.photos')).toBeNull()
    expect(screen.queryByRole('heading', { name: '사진' })).toBeNull()
  })

  it('008/US1-12 008/FR-007: 매물 상세의 사진을 누르면 보기 경로를 새 탭으로 여는 링크다', async () => {
    await openDetailWithPhotos()
    expectLinks(logCards()[0], [9, 10, 21])
  })

  it('008/US1-12 008/FR-007: 수정 화면의 저장된 사진을 누르면 보기 경로를 새 탭으로 여는 링크이고, 고른 사진은 링크가 아니다', async () => {
    await openEditWith([9, 10])
    await pickPhotos(1)
    expectLinks(document.body, [9, 10])
  })

  it('008/US1-13 008/FR-007: 매물 상세에서 불러오지 못한 사진의 자리에만 문구가 보이고 다른 사진과 기록의 내용은 그대로다', async () => {
    await openDetailWithPhotos()
    const [mine, others] = logCards()
    const memo = mine.querySelector('.memo')?.textContent
    expect(mine.querySelectorAll('img.photo')).toHaveLength(3)
    fireEvent.error(mine.querySelectorAll('img')[1])
    const broken = await screen.findByText(BROKEN)
    // 그림과 같은 .photo 클래스를 쓴다. jsdom은 크기를 계산하지 않아 실제 크기는 여기서 볼 수 없다
    expect(broken.closest('.photo')).not.toBeNull()
    expectInOrder(screen.getAllByRole('img', { name: '1번 사진' })[0], broken, screen.getByRole('img', { name: '3번 사진' }))
    expectLinks(mine, [9, 21])
    expect(mine.querySelectorAll('a')).toHaveLength(2)
    expect(imagesIn(others)).toEqual(savedImages([15]))
    expect(mine.querySelector('.memo')?.textContent).toBe(memo)
  })

  it('008/US1-13 008/FR-007: 수정 화면에서 불러오지 못한 저장된 사진의 자리에만 문구가 보이고 다른 사진은 그대로다', async () => {
    await openEditWith([9, 10])
    await pickPhotos(1)
    fireEvent.error(screen.getByRole('img', { name: '1번 사진' }))
    const broken = await screen.findByText(BROKEN)
    expectInOrder(broken, screen.getByRole('img', { name: '2번 사진' }))
    expect(imagesIn(document.body)).toEqual([
      ['2번 사진', viewPath(10)],
      ['3번 사진', previewOf(1)],
    ])
  })
})

describe('저장된 사진의 삭제(008/US2-1, 008/US2-2, 008/US2-3, 008/US2-6, 008/FR-008, 008/FR-021)', () => {
  const dialog = () => screen.queryByRole('dialog')
  /** order번째 사진의 "삭제"를 누르고 확인 창의 "삭제"를 누른다. */
  async function confirmDelete(order: number) {
    await openPhotoDialog(order)
    fireEvent.click(photoDialogButton('삭제'))
  }

  it('008/US2-1 008/FR-008: 저장된 사진의 "삭제"가 확인 창을 열고, 취소하면 요청이 없으며, 확인하면 그 사진만 없어져 남은 사진의 순서를 다시 세고 입력한 값과 고른 사진은 그대로다', async () => {
    await openEditWith([11, 12, 13])
    fillTyped()
    await pickPhotos(1)
    const typed = values()
    // 고른 사진에는 "삭제"가 없다
    expect(deleteNames()).toEqual(['1번 사진 삭제', '2번 사진 삭제', '3번 사진 삭제'])

    await openPhotoDialog(2)
    expect(dialog()?.textContent).toContain(DELETE_WARNING)
    fireEvent.click(photoDialogButton('취소'))
    await waitFor(() => expect(dialog()).toBeNull())
    await settle()
    expect(changes()).toEqual([])
    await expectPhotos([11, 12, 13], [1])

    await confirmDelete(2)
    await expectPhotos([11, 13], [1])
    await settle()
    expect(dialog()).toBeNull()
    expect(deleteNames()).toEqual(['1번 사진 삭제', '2번 사진 삭제'])
    expect(changes()).toEqual([deletion(12)])
    expect(notices()).toEqual([])
    expect(values()).toEqual(typed)
  })

  it('008/US2-2 008/FR-008: 고른 사진의 "빼기"는 확인 창 없이 그 사진을 없애고, 저장해도 업로드되지 않는다', async () => {
    await openEditWith([11])
    await pickPhotos(1, 2)
    press('2번 사진 빼기')
    expect(dialog()).toBeNull()
    await expectPhotos([11], [2])
    expect(changes()).toEqual([])

    press(SAVE_LOG)
    await savedToDetail()
    expect(changes()).toEqual([UPDATE, UPLOAD])
    expect(uploaded()).toEqual([2])
  })

  it('008/US2-3 008/FR-008: 이미 삭제된 사진이라 404면 확인 창이 닫히고 안내 없이 그 사진만 화면에서 없어진다', async () => {
    await openEditWith([11, 12], { deletes: [notFound] })
    await confirmDelete(1)
    await expectPhotos([12], [])
    await settle()
    expect(changes()).toEqual([deletion(11)])
    expect(dialog()).toBeNull()
    expect(notices()).toEqual([])
    for (const text of [RETRY, LOG_DELETED]) expect(bodyText()).not.toContain(text)
    expect(inputsDisabled()).toEqual(all(false))
  })

  /** 삭제가 실패하면 확인 창이 닫히고 사진 아래에 안내가 보이며 사진과 입력한 값이 남는다. 다시 삭제하면 없어진다. */
  async function deleteFails(reply: Outcome) {
    await openEditWith([11, 12], { deletes: [reply] })
    fillTyped()
    await pickPhotos(1)
    const typed = values()
    await confirmDelete(2)
    await screen.findByText(RETRY)
    await settle()
    expect(dialog()).toBeNull()
    expect(notices()).toEqual([RETRY])
    expectInOrder(screen.getByRole('img', { name: '3번 사진' }), screen.getByRole('alert'), field('메모'))
    await expectPhotos([11, 12], [1])
    expect(values()).toEqual(typed)
    expect(inputsDisabled()).toEqual(all(false))

    await confirmDelete(2)
    await expectPhotos([11], [1])
    expect(changes()).toEqual([deletion(12), deletion(12)])
  }

  it('008/US2-6: 사진 삭제가 500이면 확인 창이 닫히고 사진 아래에 안내가 보이며 사진과 입력한 값이 남고, 다시 삭제할 수 있다', () =>
    deleteFails(serverError))
  it('008/US2-6: 사진 삭제가 네트워크 오류면 확인 창이 닫히고 사진 아래에 안내가 보이며 사진과 입력한 값이 남고, 다시 삭제할 수 있다', () =>
    deleteFails(networkError))

  it('008/FR-006 008 research R9: 사진 안내는 저장된 사진을 삭제하면 응답 전에 사라진다', async () => {
    await openEditWith([11, 12])
    pick(0)
    await screen.findByText(UNUSABLE)
    await settle()
    const hold = holdNext('DELETE', viewPath(11))
    await confirmDelete(1)
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    expect(notices()).toEqual([])
    act(() => hold.release())
    await expectPhotos([12], [])
  })

  /**
   * 1번 사진(번호 id)의 삭제를 두 번 눌러도 요청이 하나이고, 응답 전에는 활성이던 names와 이미 비활성인 locked, 확인 창의 두 버튼, 입력란이 비활성이다.
   * 응답이 오고 확인 창이 닫힐 때까지 기다린다.
   */
  async function expectDisabledWhileDeleting(id: number, names: string[], locked: string[] = []) {
    const disabled = () => [...names, ...locked].map((name) => button(name).disabled)
    expect(disabled()).toEqual([...names.map(() => false), ...locked.map(() => true)])
    const at = changes().length
    const hold = holdNext('DELETE', viewPath(id))
    await confirmDelete(1)
    fireEvent.click(photoDialogButton('삭제'))
    await waitFor(() => expect(hold.held).toBe(true))
    await settle()
    expect(disabled()).toEqual([...names, ...locked].map(() => true))
    expect(['삭제', '취소'].map((name) => photoDialogButton(name).disabled)).toEqual([true, true])
    expect(inputsDisabled()).toEqual(all(true))
    press(SAVE_LOG)
    await settle()
    expect(changes().slice(at)).toEqual([deletion(id)])

    act(() => hold.release())
    await waitFor(() => expect(dialog()).toBeNull())
    await settle()
  }

  it('008/FR-021 008 research R10: 수정 화면에서 사진 삭제의 응답 전에 두 번 눌러도 요청이 하나이고 "기록 저장", "사진 추가", "빼기", "삭제", "기록 삭제"와 입력란이 비활성이며, 응답이 오면 다시 활성이다', async () => {
    await openEditWith([11, 12])
    await pickPhotos(1)
    await expectDisabledWhileDeleting(11, [SAVE_LOG, ADD_PHOTO, '1번 사진 삭제', '2번 사진 삭제', '3번 사진 빼기', DELETE_LOG])
    await expectPhotos([12], [1])
    expect([SAVE_LOG, ADD_PHOTO, '1번 사진 삭제', '2번 사진 빼기', DELETE_LOG].map((name) => button(name).disabled)).toEqual(
      Array<boolean>(5).fill(false),
    )
    expect(inputsDisabled()).toEqual(all(false))
  })

  it('008/FR-008 008/FR-021 008 research R9: 새 기록의 업로드가 실패하면 이미 업로드한 사진에 "삭제"가 있고, 삭제의 응답 전에 두 번 눌러도 요청이 하나이며 "기록 저장", "사진 추가", "빼기", "삭제", "항목 편집"과 입력란이 비활성이고, 응답이 온 뒤에도 입력란과 "항목 편집"은 비활성이다', async () => {
    await saveUntilFailed(3, [undefined, undefined, serverError], 1)
    await expectPhotos([31, 32], [3])
    expect(deleteNames()).toEqual(['1번 사진 삭제', '2번 사진 삭제'])

    await expectDisabledWhileDeleting(31, [SAVE_LOG, ADD_PHOTO, '1번 사진 삭제', '2번 사진 삭제', '3번 사진 빼기'], [EDIT_ITEMS])
    await expectPhotos([32], [3])
    expect([SAVE_LOG, ADD_PHOTO, '1번 사진 삭제', '2번 사진 빼기'].map((name) => button(name).disabled)).toEqual(
      Array<boolean>(4).fill(false),
    )
    expect([...inputsDisabled(), button(EDIT_ITEMS).disabled]).toEqual([...all(true), true])
    // 삭제는 남은 고른 사진의 안내를 바꾸지 않는다
    await expectUploadFailed(1)
  })
})
