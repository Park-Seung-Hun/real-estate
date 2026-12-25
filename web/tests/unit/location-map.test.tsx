/**
 * T021 US1 매물 상세의 지도(005 spec US1-1, US1-3~US1-6, FR-003, FR-005, FR-007, research R1, R8).
 * 위치 요청의 401, 403, 404, 409와 화면을 떠난 뒤의 응답은 listing-security.test.tsx가 확인한다.
 * jsdom은 이미지를 불러오지 않으므로 이미지는 요소와 주소만 본다.
 */
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { useLayoutEffect } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { getListingLocation } from '../../src/api/client'
import { LocationMap } from '../../src/pages/LocationMap'
import { callsOf, holdNext, me, members, mockApi, noContent, press, type Reply, settle } from './api-mock'
import {
  ADDRESS,
  complexBody,
  detailReady,
  EDIT,
  EDIT_PAGE,
  editReady,
  ID,
  LISTING_ID,
  LISTING_PAGE,
  LISTING_PATH,
  listingBody,
  LOCATION_PATH,
  MAP_ALT,
  MAP_NOT_FOUND,
  MAP_SOURCE,
  mapCells,
  mapFound,
  mapResult,
  openAt,
  STATUS_PATH,
  statusSelect,
} from './listing-page'

const MATCHED_LINE = `찾은 주소: 가상시 가상구 ${ADDRESS}`

let api: ReturnType<typeof mockApi>

beforeEach(() => {
  sessionStorage.clear()
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  sessionStorage.clear()
  localStorage.clear()
  expect(api.unmatched).toEqual([])
})

/** 저장된 매물 하나를 갖는 서버 흉내. 위치는 요청을 받은 순간의 저장된 주소로 답한다. saved를 고치면 다른 구성원이 고친 것이다. */
function server(locate: (address: string) => Reply = mapFound) {
  const saved = { ...listingBody }
  api = mockApi((call) => {
    if (call.method === 'PUT' && call.path === STATUS_PATH) {
      Object.assign(saved, JSON.parse(call.body ?? ''))
      return noContent
    }
    if (call.method !== 'GET') return undefined
    if (call.path === '/api/v1/me') return me
    if (call.path === '/api/v1/household') return members
    if (call.path === LISTING_PATH) return { status: 200, body: { ...saved } }
    if (call.path === LOCATION_PATH) return locate(saved.address)
    if (call.path === `/api/v1/complexes/${ID}`) return { status: 200, body: complexBody }
    return undefined
  })
  return saved
}

const without = (field: 'mapDomain' | 'matchedAddress') => (address: string): Reply => ({
  status: 200,
  body: { ...(mapFound(address).body as object), [field]: null },
})
const locations = () => callsOf(api, 'GET', LOCATION_PATH)
const findMap = async () => (await screen.findByRole('img', { name: MAP_ALT })) as HTMLImageElement
/** 칸마다 든 문단의 글. 그림 칸의 이미지는 빈 글이다. */
const cellTexts = () => mapCells().map((cell) => Array.from(cell.children, (child) => child.textContent))

/** 상태를 바꾸고, 저장한 뒤 매물을 다시 읽을 때까지 기다린다. */
async function changeStatus(status: string) {
  const reads = callsOf(api, 'GET', LISTING_PATH).length
  fireEvent.change(statusSelect(), { target: { value: status } })
  await waitFor(() => expect(callsOf(api, 'GET', LISTING_PATH)).toHaveLength(reads + 1))
  await settle()
  expect(callsOf(api, 'PUT', STATUS_PATH)).toHaveLength(1)
  expect([statusSelect().value, statusSelect().disabled]).toEqual([status, false])
}

describe('매물 상세의 지도(005/US1-1, 005/FR-003)', () => {
  it('005/US1-1, 005/SC-001: 매물 상세를 열면 주소 아래에 위치를 가운데에 표시한 지도와 출처, 찾은 주소가 보인다', async () => {
    server()
    openAt(LISTING_PAGE)
    const image = await findMap()

    const url = new URL(image.src)
    expect(url.origin + url.pathname).toBe('https://api.vworld.kr/req/image')
    // 경도가 먼저다
    expect(Object.fromEntries(url.searchParams)).toEqual({
      service: 'image',
      version: '2.0',
      request: 'GetMap',
      key: 'fake-map-key',
      domain: 'https://example.com',
      format: 'png',
      basemap: 'GRAPHIC',
      crs: 'EPSG:4326',
      center: '127.25,37.5',
      zoom: '16',
      size: '640,320',
      marker: 'point:127.25 37.5',
    })
    expect(screen.getByText(ADDRESS).nextElementSibling).toBe(document.querySelector('.map'))
    expect(mapCells()[0].contains(image)).toBe(true)
    expect(cellTexts()).toEqual([[''], [MAP_SOURCE, MATCHED_LINE]])
    expect(locations()).toHaveLength(1)
  })

  it('005/US1-1: 등록한 서비스 주소가 없으면 지도 이미지 주소에 domain이 없다', async () => {
    server(without('mapDomain'))
    openAt(LISTING_PAGE)
    const { searchParams } = new URL((await findMap()).src)
    expect(searchParams.get('key')).toBe('fake-map-key')
    expect(searchParams.has('domain')).toBe(false)
  })

  it('005/FR-003: 지도 서비스가 찾은 주소를 주지 않으면 지도와 출처만 보인다', async () => {
    server(without('matchedAddress'))
    openAt(LISTING_PAGE)
    await findMap()
    expect(cellTexts()).toEqual([[''], [MAP_SOURCE]])
  })
})

describe('지도가 없거나 늦을 때(005/US1-3, 005/US1-4)', () => {
  it('005/US1-3, 005/FR-005: 위치를 찾지 못하면 안내가 보이고 상태 바꾸기와 매물 수정을 그대로 쓸 수 있다', async () => {
    server(() => mapResult('NOT_FOUND'))
    openAt(LISTING_PAGE)
    await screen.findByText(MAP_NOT_FOUND)
    expect(cellTexts()).toEqual([[MAP_NOT_FOUND], []])
    expect(screen.queryByRole('img', { name: MAP_ALT })).toBeNull()

    await changeStatus('보류')
    press(EDIT)
    await editReady()
    expect(window.location.pathname).toBe(EDIT_PAGE)
  })

  it('005/US1-4: 위치 응답이 오기 전에 매물의 다른 값이 보이고 상태를 바꿀 수 있으며, 지도는 응답이 온 뒤에 보인다', async () => {
    server()
    const hold = holdNext('GET', LOCATION_PATH)
    openAt(LISTING_PAGE)
    await detailReady('검토 중')
    await waitFor(() => expect(hold.held).toBe(true))
    for (const line of ['101동 1203호', '84.97m2', ADDRESS]) screen.getByText(line)
    expect(cellTexts()).toEqual([[], []])

    await changeStatus('보류')
    expect(cellTexts()).toEqual([[], []])

    act(() => hold.release())
    await findMap()
    expect(cellTexts()).toEqual([[''], [MAP_SOURCE, MATCHED_LINE]])
  })
})

describe('다시 요청하는 때와 저장하지 않음(005/US1-5, 005/US1-6)', () => {
  it('005/US1-5, 005/FR-007: 상태를 바꿔 매물을 다시 읽어도 주소가 같으면 위치를 다시 요청하지 않고 지도가 그대로 보인다', async () => {
    server()
    openAt(LISTING_PAGE)
    const { src } = await findMap()

    await changeStatus('보류')
    expect(locations()).toHaveLength(1)
    expect((await findMap()).src).toBe(src)
    expect(cellTexts()).toEqual([[''], [MAP_SOURCE, MATCHED_LINE]])
  })

  it('005/US1-5: 다시 읽은 매물의 주소가 다르면 앞 주소의 지도를 비우고 위치를 한 번 더 요청해 새 주소의 지도를 보인다', async () => {
    const saved = server()
    openAt(LISTING_PAGE)
    await findMap()

    saved.address = '예시로 12'
    const hold = holdNext('GET', LOCATION_PATH)
    await changeStatus('보류')
    await waitFor(() => expect(hold.held).toBe(true))
    screen.getByText('예시로 12')
    expect(cellTexts()).toEqual([[], []])

    act(() => hold.release())
    await findMap()
    expect(cellTexts()).toEqual([[''], [MAP_SOURCE, '찾은 주소: 가상시 가상구 예시로 12']])
    expect(locations()).toHaveLength(2)
  })

  it('005/US1-5: 새 주소로 처음 그린 화면에도 앞 주소의 지도와 찾은 주소가 없다', async () => {
    const saved = server()
    const drawn: { address: string; cells: (string | null)[][] }[] = []
    // 부모의 layout effect는 지도가 DOM에 반영된 뒤, 지도의 useEffect보다 먼저 돈다
    function Parent({ address }: { address: string }) {
      useLayoutEffect(() => {
        drawn.push({ address, cells: cellTexts() })
      })
      return (
        <LocationMap
          address={address}
          locate={() => getListingLocation(LISTING_ID)}
          snapshot={() => () => true}
          onError={() => {}}
        />
      )
    }
    const { rerender } = render(<Parent address={ADDRESS} />)
    await findMap()
    expect(cellTexts()).toEqual([[''], [MAP_SOURCE, MATCHED_LINE]])

    saved.address = '예시로 12'
    rerender(<Parent address={saved.address} />)
    expect(drawn.filter(({ address }) => address === '예시로 12')).toEqual([{ address: '예시로 12', cells: [[], []] }])
    await screen.findByText('찾은 주소: 가상시 가상구 예시로 12')
  })

  it('005/US1-6, 005/FR-007, 005/SC-005: 지도가 보인 뒤 브라우저 저장소에 좌표와 찾은 주소가 없다', async () => {
    server()
    openAt(LISTING_PAGE)
    await findMap()
    await settle()
    const stored = JSON.stringify([{ ...localStorage }, { ...sessionStorage }])
    for (const value of ['37.5', '127.25', '가상시 가상구']) expect(stored).not.toContain(value)
  })
})
