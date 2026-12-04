// 매물 등록, 매물 상세, 매물 수정 화면 테스트의 공용 도우미. 서버 흉내는 아래 상수의 값을 돌려줘야 한다.
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { expect } from 'vitest'
import { App } from '../../src/App'
import { type Reply, settle } from './api-mock'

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

export const field = (label: string) => screen.getByLabelText(label) as HTMLInputElement
export const fill = (label: string, value: string) => fireEvent.change(field(label), { target: { value } })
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
