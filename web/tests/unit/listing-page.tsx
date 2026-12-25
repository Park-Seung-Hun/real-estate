// 매물 등록, 매물 상세, 매물 수정 화면 테스트의 공용 도우미. 서버 흉내는 아래 상수의 값을 돌려줘야 한다.
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { expect } from 'vitest'
import { App } from '../../src/App'
import { type ApiCall, type Reply, settle } from './api-mock'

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
export const DELETE_WARNING = '매물과 호가 기록이 삭제되고 되돌릴 수 없습니다.'

// 계약(specs/004-interest-listings/contracts/openapi.yaml)의 형식을 따른 가짜 값
export const ID = 11
export const NAME = '예시마을 1단지'
export const LISTING_ID = 501
export const PAGE = `/complexes/${ID}`
export const LISTING_PAGE = `${PAGE}/listings/${LISTING_ID}`
export const EDIT_PAGE = `${LISTING_PAGE}/edit`
export const LISTING_PATH = `/api/v1/household/listings/${LISTING_ID}`
export const STATUS_PATH = `${LISTING_PATH}/status`
export const LOCATION_PATH = `${LISTING_PATH}/location`
export const LOCATE_PATH = '/api/v1/household/listings/location'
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
}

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
export const wait = (ms: number) => act(() => new Promise<void>((resolve) => setTimeout(resolve, ms)))
