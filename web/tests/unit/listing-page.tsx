// 매물 등록, 매물 상세, 매물 수정 화면 테스트의 공용 도우미. 서버 흉내는 아래 상수의 값을 돌려줘야 한다.
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { expect } from 'vitest'
import { App } from '../../src/App'
import type { PickedPhoto } from '../../src/photo'
import { type ApiCall, press, type Reply, settle } from './api-mock'

export const ADDRESS = '예시동 123-4'
export const PRICE_LINE = '92,000 (네이버 부동산, 2026-12-01)'
export const EDIT = '매물 수정'
export const SAVE = '매물 저장'
export const DELETE = '매물 삭제'
export const RELOAD = '다시 불러오기'
export const CUSTOM = '직접 입력'
export const SAVE_FAILED = '저장하지 못했습니다. 다시 시도하세요.'
export const DELETED = '이미 삭제된 매물입니다.'
export const MODIFIED = '다른 구성원이 먼저 고쳤습니다. 다시 불러온 뒤 고치세요.'
export const DELETE_WARNING = '매물과 호가 기록, 내 임장 기록이 삭제되고 되돌릴 수 없습니다.'
export const OTHERS_LOG = '다른 구성원의 기록이 있어 지울 수 없습니다'
export const RETRY = '잠시 후 다시 시도해 주세요.'
export const ADD_PRICE = '호가 추가'
export const SERVER_DETAIL = '서버가 보낸 다른 설명입니다.'

/** UTC로는 12월 1일, 한국은 12월 2일 */
export const NOW = '2026-12-01T15:30:00Z'
export const TODAY = '2026-12-02'
export const TOMORROW = '2026-12-03'

/** 입력란마다 화면이 가진 문구 */
export const MESSAGES = {
  dong: '동은 1자 이상 20자 이하로 입력해 주세요.',
  ho: '호는 20자 이하로 입력해 주세요.',
  exclusiveArea: '전용면적은 1.00부터 999.99까지 입력해 주세요.',
  address: '주소는 1자 이상 100자 이하로 입력해 주세요.',
  visitAt: '방문 일시를 날짜와 시각으로 입력해 주세요.',
  askingPrice: '호가는 1만원부터 9,999,999만원까지 정수로 입력해 주세요.',
  priceSource: '호가 출처를 목록에서 골라 주세요.',
  checkedOn: '호가 확인 날짜는 오늘이나 그 이전 날짜로 입력해 주세요.',
}
export type Field = keyof typeof MESSAGES
export const FIELDS = Object.keys(MESSAGES) as Field[]
const LABELS: Record<Field, string> = {
  dong: '동',
  ho: '호',
  exclusiveArea: '전용면적',
  address: '주소',
  visitAt: '방문 일시',
  askingPrice: '호가(만원)',
  priceSource: '호가 출처',
  checkedOn: '호가 확인 날짜',
}

// 계약(specs/004-interest-listings/contracts/openapi.yaml)의 형식을 따른 가짜 값
export const ID = 11
export const NAME = '예시마을 1단지'
export const LISTING_ID = 501
export const PAGE = `/complexes/${ID}`
export const LISTING_PAGE = `${PAGE}/listings/${LISTING_ID}`
export const EDIT_PAGE = `${LISTING_PAGE}/edit`
export const LISTING_PATH = `/api/v1/household/listings/${LISTING_ID}`
export const STATUS_PATH = `${LISTING_PATH}/status`
export const PRICES_PATH = `${LISTING_PATH}/asking-prices`
export const LOCATION_PATH = `${LISTING_PATH}/location`
export const LOCATE_PATH = '/api/v1/household/listings/location'
export const LOGS_PATH = `${LISTING_PATH}/visit-logs`
export const CHECKLIST_PATH = '/api/v1/household/checklist-items'
export const NEW_LOG_PAGE = `${LISTING_PAGE}/visit-logs/new`
export const LOG_ID = 901
export const LOG_PATH = `/api/v1/household/visit-logs/${LOG_ID}`
export const PHOTOS_PATH = `${LOG_PATH}/photos`
/** 저장된 사진의 보기와 삭제 경로 */
export const viewPath = (id: number) => `/api/v1/household/visit-photos/${id}`
/** 저장된 사진의 축소본 보기 경로 */
export const thumbnailPath = (id: number) => `/api/v1/household/visit-photos/${id}/thumbnail`
export const EDIT_LOG_PAGE = `${LISTING_PAGE}/visit-logs/${LOG_ID}/edit`
export const WRITE_LOG = '임장 기록 작성'
export const EDIT_LOG_TITLE = '임장 기록 수정'
export const EDIT_LOG = '수정'
export const SAVE_LOG = '기록 저장'
export const DELETE_LOG = '기록 삭제'
const DELETE_PHOTO = '사진 삭제'
export const LOG_DELETED = '이미 삭제된 임장 기록입니다.'
export const LOG_DELETE_WARNING = '임장 기록이 삭제되고 되돌릴 수 없습니다.'
export const EDIT_ITEMS = '항목 편집'
export const EDITOR = '체크리스트 편집'
export const NO_ITEMS = '체크할 항목이 없습니다. 항목 편집에서 추가하세요.'
export const DONE = '완료'
export const TOO_MANY = '항목은 30개까지 둘 수 있습니다.'
export const LABEL_MESSAGE = '항목 이름은 1자 이상 20자 이하로 입력해 주세요.'
export const SCORE = '점수 (1에서 5, 비워도 됩니다)'
export const MAP_ALT = '매물 위치 지도'
export const MAP_SOURCE = '출처: 브이월드'
export const MAP_NOT_FOUND = '주소의 위치를 찾지 못했습니다. 주소를 확인하세요.'
export const MAP_LIMIT = '오늘은 지도를 더 볼 수 없습니다. 내일 다시 확인하세요.'
export const MAP_FAILED = '지도를 불러오지 못했습니다. 잠시 후 다시 시도하세요.'

type RecentTrade = { tradeId: number; dealDate: string; floor: number; amount: number; sameKeyCount: number }
/** 매물 조회의 호가 이력(PRICE_LINE과 같은 호가 한 건)과 비교할 실거래(없음). 계약은 specs/006-asking-price-compare/contracts/openapi.yaml */
export const priceHistory = {
  askingPrices: [{ askingPriceId: 701, amount: 92000, source: '네이버 부동산', checkedOn: '2026-12-01' }],
  recentTrades: [] as RecentTrade[],
}
/** 매물 조회의 본문 */
export const listingBody = {
  listingId: LISTING_ID,
  complexId: ID,
  complexName: NAME,
  dong: '101동',
  ho: '1203호',
  exclusiveArea: 84.97,
  address: ADDRESS,
  visitAt: '2026-12-06T14:30',
  status: '검토 중',
  version: 3,
  askingPrice: { amount: 92000, source: '네이버 부동산', checkedOn: '2026-12-01' },
  ...priceHistory,
}
/** 단지 상세의 본문(관심 단지, 매물 목록은 빔) */
export const complexBody = {
  complexId: ID,
  name: NAME,
  address: ADDRESS,
  areas: [59.98, 84.97],
  interest: true,
  listings: [],
  remainingListingCount: 0,
  remainingVisitLogCount: 0,
}
/** 관심 단지 목록의 응답(단지 하나, 매물과 거래는 없음) */
export const interestList: Reply = {
  status: 200,
  body: { interestComplexes: [{ complexId: ID, name: NAME, listingCount: 0, latestTrade: null }] },
}

// 계약(specs/007-visit-log/contracts/openapi.yaml)의 Checklist와 VisitLog 형식을 따른 가짜 값. visitPhotoIds는 specs/008-visit-photos/contracts/openapi.yaml
export const checklistBody = {
  version: 'v1',
  items: [
    { checklistItemId: 1, label: '채광' },
    { checklistItemId: 3, label: '소음' },
    { checklistItemId: 6, label: '주차' },
    { checklistItemId: 7, label: '엘리베이터' },
  ],
}
/** 내 기록 하나의 본문. 수정한 적이 없다. */
export const visitLogOf = (over: object = {}): object => ({
  visitLogId: LOG_ID,
  mine: true,
  authorLeft: false,
  authorDisplayName: '엄마',
  visitedOn: '2026-10-18',
  score: 4,
  memo: '거실이 밝고 소음이 적음',
  checks: [
    { label: '채광', checked: true },
    { label: '소음', checked: false },
    { label: '주차', checked: true },
    { label: '엘리베이터', checked: false },
  ],
  createdAt: '2026-10-19T09:30:00+09:00',
  updatedAt: '2026-10-19T09:30:00+09:00',
  visitPhotoIds: [],
  ...over,
})

// 계약(specs/005-map-location/contracts/openapi.yaml)의 MapLocation. 좌표와 키는 가짜다
export const mapFound = (address: string): Reply => ({
  status: 200,
  body: {
    result: 'FOUND',
    lat: 37.5,
    lng: 127.25,
    matchedAddress: `가상시 가상구 ${address}`,
    mapKey: 'fake-map-key',
    mapDomain: 'https://example.com',
  },
})
export const mapResult = (result: 'NOT_FOUND' | 'LIMIT_EXCEEDED' | 'UNAVAILABLE'): Reply => ({
  status: 200,
  body: { result, lat: null, lng: null, matchedAddress: null, mapKey: null, mapDomain: null },
})
/** 요청 본문의 주소 */
export const addressOf = (call: ApiCall) => (JSON.parse(call.body ?? '') as { address: string }).address
/** 지도 자리의 그림 칸과 글 칸 */
export const mapCells = () => Array.from(document.querySelector('.map')?.children ?? [])

export const field = (label: string) => screen.getByLabelText(label) as HTMLInputElement
export const fill = (label: string, value: string) => fireEvent.change(field(label), { target: { value } })
/** 매물 등록 화면에서 주소 말고 비어 있는 필수 값을 채운다. */
export function fillRequiredExceptAddress() {
  fill('동', '101동')
  fill('호가(만원)', '92000')
  fill('호가 출처', '네이버 부동산')
}
export const statusSelect = () => screen.getByRole('combobox', { name: '상태' }) as HTMLSelectElement
export const controls = () => Array.from(document.querySelectorAll<HTMLInputElement>('input, select, textarea'))

/** shown의 문구만 보이고, 각 문구 바로 앞의 입력 요소가 그 입력란이다. */
export function expectMessages(shown: Field[]) {
  for (const name of FIELDS) {
    if (!shown.includes(name)) {
      expect(screen.queryByText(MESSAGES[name]), name).toBeNull()
      continue
    }
    const message = screen.getByText(MESSAGES[name])
    const above = controls()
      .filter((c) => c.compareDocumentPosition(message) & Node.DOCUMENT_POSITION_FOLLOWING)
      .at(-1)
    const own: (HTMLElement | null)[] = [screen.getByLabelText(LABELS[name])]
    if (name === 'exclusiveArea') own.push(screen.queryByLabelText(CUSTOM))
    expect(own, name).toContain(above)
  }
}

export const priceSheet = () => within(screen.getByRole('dialog', { name: ADD_PRICE }))
/** "호가 추가"를 눌러 시트를 연다. */
export async function openPriceSheet() {
  press(ADD_PRICE)
  await screen.findByRole('dialog', { name: ADD_PRICE })
}
/** 시트의 "호가 추가"를 누른다. */
export const submitPrice = () => {
  fireEvent.click(priceSheet().getByRole('button', { name: ADD_PRICE }))
}

/** 첫 화면 다음 기록에 page를 두고 연다. */
export function openAt(page: string) {
  window.history.replaceState(null, '', '/')
  window.history.pushState(null, '', page)
  render(<App />)
}

/** status를 주면 상태 선택란이 그 값이 될 때까지도 기다린다. */
export async function detailReady(status?: string) {
  await screen.findByText(PRICE_LINE)
  if (status) {
    await waitFor(() => expect((screen.getByRole('combobox', { name: '상태' }) as HTMLSelectElement).value).toBe(status))
  }
  await settle()
}

export async function editReady() {
  await screen.findByRole('heading', { name: EDIT })
  await waitFor(() => expect((screen.getByLabelText('주소') as HTMLInputElement).value).toBe(ADDRESS))
  await settle()
}

/** 임장 기록 작성 화면(title을 주면 그 제목의 화면)의 제목과 입력란이 보일 때까지 기다린다. */
export async function logFormReady(title = WRITE_LOG) {
  await screen.findByRole('heading', { name: title })
  await screen.findByLabelText('방문일')
  await settle()
}
export const TYPED = { visitedOn: '2026-11-30', memo: '거실이 밝음', score: 4 }
/** 임장 기록 작성란의 방문일, 메모, 점수를 처음 값과 다른 {@link TYPED}로 채운다. */
export function typeLog() {
  fill('방문일', TYPED.visitedOn)
  fill('메모', TYPED.memo)
  fill(SCORE, String(TYPED.score))
}
export const checkbox = (name: string) => screen.getByRole('checkbox', { name }) as HTMLInputElement
/** 모든 입력 요소의 값. 체크박스는 체크 여부다. */
export const values = () => controls().map((c) => (c.type === 'checkbox' ? c.checked : c.value))
export async function openForm() {
  openAt(NEW_LOG_PAGE)
  await logFormReady()
}

export async function openEdit() {
  openAt(EDIT_LOG_PAGE)
  await logFormReady(EDIT_LOG_TITLE)
}

export async function openDetail() {
  openAt(LISTING_PAGE)
  await detailReady()
}

/** 모든 입력란을 처음 값과 다르게 채운다. */
export function fillTyped() {
  typeLog()
  fireEvent.click(checkbox('주차'))
  fireEvent.click(checkbox('채광'))
}
export const TYPED_BODY = { ...TYPED, checkedItemIds: [1, 6] }

/** 저장이 끝나 매물 상세에 기록 카드가 하나 보일 때까지 기다린다. */
export async function savedToDetail() {
  await detailReady()
  await waitFor(() => expect(logCards()).toHaveLength(1))
  expect(window.location.pathname).toBe(LISTING_PAGE)
}
/** 작성 화면에서 "항목 편집"을 눌러 편집 화면이 보일 때까지 기다린다. */
export async function openEditor() {
  press(EDIT_ITEMS)
  await screen.findByRole('heading', { name: EDITOR })
  await settle()
}
/** 매물 상세의 임장 기록 카드 */
export const logCards = () => Array.from(document.querySelectorAll<HTMLElement>('.visit-log'))
/** 매물 상세의 index번째 임장 기록 카드에서 "수정"을 눌러 수정 화면을 연다. */
export async function editLogCard(index = 0) {
  await waitFor(() => expect(logCards().length).toBeGreaterThan(index))
  fireEvent.click(within(logCards()[index]).getByRole('button', { name: EDIT_LOG }))
  await logFormReady(EDIT_LOG_TITLE)
}
/**
 * 고를 파일과 그 파일을 {@link fakeToPhoto}가 바꾼 사진. 번호가 자리이고 0번은 사진으로 읽을 수 없는 파일이다.
 * 파일의 이름과 내용, 바꾼 사진의 바이트를 모두 다르게 지어내 무엇이 나갔는지 가른다.
 */
export const photos = Array.from({ length: 6 }, (_, number) => {
  const small = `small-photo-${number}`
  return {
    file: new File([`original-photo-${number}`], `fake-file-${number}.heic`, { type: 'image/heic' }),
    picked:
      number === 0 ? null : { blob: new Blob([small], { type: 'image/jpeg' }), preview: `data:image/jpeg;base64,${btoa(small)}` },
  }
})
export const previewOf = (number: number) => photos[number].picked?.preview
/** web/src/photo.ts의 toPhoto 대신 쓴다. jsdom에는 그림을 읽는 함수가 없다(008 research R11). */
export const fakeToPhoto = async (file: File): Promise<PickedPhoto | null> =>
  photos.find((photo) => photo.file === file)?.picked ?? null
/**
 * 작성 화면의 파일 입력란에서 photos의 번호대로 고른다. 브라우저처럼 입력란에 남아 있는 파일을 그대로 다시 고르면 change가 오지 않고,
 * 화면이 입력란의 값을 비우면 files도 비워진다.
 */
export function pick(...numbers: number[]) {
  const input = document.querySelector<HTMLInputElement>('input[type="file"]')
  if (!input) throw new Error('사진을 고르는 입력란이 없습니다.')
  const files = numbers.map((number) => photos[number].file)
  let value = files.map((file) => file.name).join()
  if (input.value === value) return
  Object.defineProperty(input, 'value', {
    configurable: true,
    get: () => value,
    set: (next: string) => {
      value = next
      files.length = 0
    },
  })
  fireEvent.change(input, { target: { files } })
}
/** photos의 번호대로 고르고 그 그림이 모두 보일 때까지 기다린다. */
export async function pickPhotos(...numbers: number[]) {
  pick(...numbers)
  await waitFor(() => {
    const shown = Array.from(document.querySelectorAll('img'), (img) => img.getAttribute('src'))
    for (const number of numbers) expect(shown).toContain(previewOf(number))
  })
  await settle()
}
/** 기록 삭제 확인 창의 버튼 */
export const logDialogButton = (name: string) =>
  within(screen.getByRole('dialog', { name: DELETE_LOG })).getByRole('button', { name }) as HTMLButtonElement
/** "기록 삭제"를 눌러 확인 창을 연다. */
export async function openLogDialog() {
  press(DELETE_LOG)
  await screen.findByRole('dialog', { name: DELETE_LOG })
}
/** 사진 삭제 확인 창의 버튼 */
export const photoDialogButton = (name: string) =>
  within(screen.getByRole('dialog', { name: DELETE_PHOTO })).getByRole('button', { name }) as HTMLButtonElement
/** 저장된 order번째(1부터) 사진의 "삭제"를 눌러 확인 창을 연다. */
export async function openPhotoDialog(order: number) {
  press(`${order}번 사진 삭제`)
  await screen.findByRole('dialog', { name: DELETE_PHOTO })
}
/** 저장된 order번째 사진의 "삭제"를 누르고 확인 창의 "삭제"를 누른다. */
export async function confirmPhotoDelete(order: number) {
  await openPhotoDialog(order)
  fireEvent.click(photoDialogButton('삭제'))
}

export const notFound: Reply = {
  status: 404,
  body: { type: 'https://example.com/problems/not-found', title: '찾을 수 없습니다', status: 404, detail: '주소를 확인해 주세요.', code: 'NOT_FOUND' },
}
export const complexNotInterest: Reply = {
  status: 409,
  body: {
    type: 'https://example.com/problems/complex-not-interest',
    title: '관심 단지가 아닌 단지의 매물입니다',
    status: 409,
    detail: '임장 후보로 다시 추가하면 볼 수 있습니다.',
    code: 'COMPLEX_NOT_INTEREST',
  },
}
export const checklistModified: Reply = {
  status: 409,
  body: {
    type: 'https://example.com/problems/checklist-modified',
    title: '다른 구성원이 먼저 수정했습니다',
    status: 409,
    detail: SERVER_DETAIL,
    code: 'CHECKLIST_MODIFIED',
  },
}
// 계약(specs/007-visit-log/contracts/openapi.yaml)의 permissionDenied 예시. detail은 화면에 보이지 않아야 한다
export const permissionDenied: Reply = {
  status: 403,
  body: {
    type: 'https://example.com/problems/permission-denied',
    title: '할 수 없는 동작입니다',
    status: 403,
    detail: SERVER_DETAIL,
    code: 'PERMISSION_DENIED',
  },
}
export const invalidAt = (pointer: string): Reply => ({
  status: 400,
  body: {
    type: 'https://example.com/problems/validation-failed',
    title: '입력값을 확인해 주세요',
    status: 400,
    detail: '입력값 하나를 확인해 주세요.',
    code: 'VALIDATION_FAILED',
    errors: [{ pointer, detail: SERVER_DETAIL }],
  },
})
export const wait = (ms: number) => act(() => new Promise<void>((resolve) => setTimeout(resolve, ms)))
