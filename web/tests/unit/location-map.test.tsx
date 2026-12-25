/**
 * T021 US1 매물 상세의 지도(005 spec US1-1, US1-3~US1-6, FR-003, FR-005, FR-007, research R1, R8).
 * T030 US2 매물 등록 화면과 수정 모드의 지도(005 spec US2-1~US2-5, US2-7, US2-10, FR-002, FR-006, FR-016, research R8).
 * T035 US3 상한과 오류의 안내, 그때의 매물 관리(005 spec US3-1, US3-5, US3-7, US3-8, SC-002, Edge Cases).
 * 위치 요청의 401, 403, 404, 409와 앞 주소의 늦은 응답, 화면을 떠난 뒤의 응답은 listing-security.test.tsx가 확인한다.
 * jsdom은 이미지를 불러오지 않으므로 이미지는 요소와 주소만 본다.
 */
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { useLayoutEffect } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { getListingLocation } from '../../src/api/client'
import { LocationMap } from '../../src/pages/LocationMap'
import { callsOf, holdNext, me, members, mockApi, networkError, noContent, press, type Reply, serverError, settle } from './api-mock'
import {
  ADDRESS,
  addressOf,
  complexBody,
  DELETE,
  detailReady,
  EDIT,
  EDIT_PAGE,
  editReady,
  field,
  fill,
  ID,
  LISTING_ID,
  LISTING_PAGE,
  LISTING_PATH,
  listingBody,
  LOCATE_PATH,
  LOCATION_PATH,
  MAP_ALT,
  MAP_FAILED,
  MAP_LIMIT,
  MAP_NOT_FOUND,
  MAP_SOURCE,
  mapCells,
  mapFound,
  mapResult,
  MODIFIED,
  openAt,
  PAGE,
  RELOAD,
  SAVE,
  STATUS_PATH,
  statusSelect,
} from './listing-page'

const MATCHED_LINE = `찾은 주소: 가상시 가상구 ${ADDRESS}`
const NEW_PAGE = `${PAGE}/listings/new`
const CREATE_PATH = '/api/v1/household/listings'
const SUBMIT = '매물 등록'
const ADDRESS_MESSAGE = '주소는 1자 이상 100자 이하로 입력해 주세요.'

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

/**
 * 저장된 매물 하나를 갖는 서버 흉내. 저장된 매물의 위치는 요청을 받은 순간의 저장된 주소로, 입력한 주소의 위치는 본문의 주소로 답한다.
 * 등록과 수정은 저장된 매물을 바꾸고 삭제는 204다. saved를 고치면 다른 구성원이 고친 것이고, 읽은 version이 다르면 수정은 409 LISTING_MODIFIED다.
 */
function server(locate: (address: string) => Reply | typeof networkError = mapFound) {
  const saved = { ...listingBody }
  api = mockApi((call) => {
    if (call.method === 'PUT' && call.path === STATUS_PATH) {
      Object.assign(saved, JSON.parse(call.body ?? ''))
      return noContent
    }
    if (call.method === 'POST' && call.path === LOCATE_PATH) return locate(addressOf(call))
    if (call.method === 'POST' && call.path === CREATE_PATH) {
      saved.address = addressOf(call)
      return { status: 201, body: { ...saved } }
    }
    if (call.method === 'PUT' && call.path === LISTING_PATH) {
      const body = JSON.parse(call.body ?? '') as { version: number }
      if (body.version !== saved.version) return { status: 409, body: { status: 409, code: 'LISTING_MODIFIED' } }
      Object.assign(saved, body, { version: saved.version + 1 })
      return noContent
    }
    if (call.method === 'DELETE' && call.path === LISTING_PATH) return noContent
    if (call.method !== 'GET') return undefined
    if (call.path === '/api/v1/me') return me
    if (call.path === '/api/v1/household') return members
    if (call.path === LISTING_PATH) return { status: 200, body: { ...saved } }
    if (call.path === LOCATION_PATH) return locate(saved.address)
    if (call.path === `/api/v1/complexes/${ID}`) return { status: 200, body: complexBody }
    if (call.path === `/api/v1/complexes/${ID}/trades`) return { status: 200, body: { items: [], nextCursor: null } }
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

const NEXT = '예시로 12'
const NEXT_LINE = `찾은 주소: 가상시 가상구 ${NEXT}`
/** 코드 포인트는 하나이고 UTF-16으로는 둘인 글자 */
const WIDE = '\u{20BB7}'
/** 서버는 앞뒤 공백으로 보고 지우지만 자바스크립트의 trim()은 남기는 문자 */
const SEPARATORS = '\u001c\u001d\u001e\u001f'

/** 입력한 주소의 위치 요청이 보낸 주소(보낸 순서) */
const located = () => callsOf(api, 'POST', LOCATE_PATH).map(addressOf)
const blurAddress = () => fireEvent.blur(field('주소'))

/** 주소 말고 비어 있는 필수 값을 채운다. */
function fillRequired() {
  fill('동', '101동')
  fill('호가(만원)', '92000')
  fill('호가 출처', '네이버 부동산')
}

/** 저장 요청이 하나이고 그 주소를 보냈으며 매물 상세가 열렸다. */
async function expectSaved(method: string, path: string, address: string) {
  await detailReady()
  expect(window.location.pathname).toBe(LISTING_PAGE)
  expect(callsOf(api, method, path).map(addressOf)).toEqual([address])
}

/** 붙잡은 새 주소의 응답을 기다리는 동안 두 칸이 비고, 풀면 새 주소의 지도가 보인다. */
async function expectNextMap(hold: ReturnType<typeof holdNext>) {
  await waitFor(() => expect(hold.held).toBe(true))
  await settle()
  expect(cellTexts()).toEqual([[], []])
  act(() => hold.release())
  await findMap()
  expect(cellTexts()).toEqual([[''], [MAP_SOURCE, NEXT_LINE]])
}

describe('매물 등록 화면의 지도(005/US2-1, 005/US2-2, 005/US2-3, 005/FR-002)', () => {
  it('005/US2-1, 005/FR-002: 매물 등록 화면을 열면 주소 입력란 아래에 단지 주소의 지도와 출처, 찾은 주소가 보이고 위치 요청은 한 번이다', async () => {
    server()
    openAt(NEW_PAGE)
    await findMap()
    await settle()
    expect(field('주소').value).toBe(ADDRESS)
    expect(field('주소').nextElementSibling).toBe(document.querySelector('.map'))
    expect(cellTexts()).toEqual([[''], [MAP_SOURCE, MATCHED_LINE]])
    expect(located()).toEqual([ADDRESS])
  })

  it('005/US2-2, 005/FR-002: 첫 글자를 바꾸면 곧바로 지도가 사라지고 입력하는 동안 요청이 없으며, 벗어나면 앞뒤 공백을 뺀 새 주소로 한 번 요청한다', async () => {
    server()
    openAt(NEW_PAGE)
    await findMap()

    fill('주소', '예')
    expect(cellTexts()).toEqual([[], []])
    fill('주소', ` ${NEXT} `)
    await settle()
    expect(cellTexts()).toEqual([[], []])
    expect(located()).toEqual([ADDRESS])

    const hold = holdNext('POST', LOCATE_PATH)
    blurAddress()
    await expectNextMap(hold)
    await settle()
    expect(located()).toEqual([ADDRESS, NEXT])
  })

  it('005/US2-2, 005/FR-002: 못 찾음 안내가 보일 때 첫 글자를 바꾸면 곧바로 안내가 사라지고 요청이 없다', async () => {
    server(() => mapResult('NOT_FOUND'))
    openAt(NEW_PAGE)
    await screen.findByText(MAP_NOT_FOUND)

    fill('주소', '예')
    expect(cellTexts()).toEqual([[], []])
    await settle()
    expect(cellTexts()).toEqual([[], []])
    expect(located()).toEqual([ADDRESS])
  })

  it('005/US2-2, 005/FR-002: 주소를 바꾸지 않고 벗어나면 다시 요청하지 않고 지도가 그대로 보인다', async () => {
    server()
    openAt(NEW_PAGE)
    const { src } = await findMap()

    blurAddress()
    await settle()
    expect(located()).toEqual([ADDRESS])
    expect((await findMap()).src).toBe(src)
    expect(cellTexts()).toEqual([[''], [MAP_SOURCE, MATCHED_LINE]])
  })

  it('005/US2-2, 005/FR-002: 다른 주소로 바꿔 벗어난 뒤 원래 주소로 되돌려 벗어나면 원래 주소를 다시 요청해 지도가 보인다', async () => {
    server()
    openAt(NEW_PAGE)
    await findMap()
    fill('주소', NEXT)
    blurAddress()
    await screen.findByText(NEXT_LINE)

    fill('주소', ADDRESS)
    blurAddress()
    await screen.findByText(MATCHED_LINE)
    await settle()
    expect(cellTexts()).toEqual([[''], [MAP_SOURCE, MATCHED_LINE]])
    expect(located()).toEqual([ADDRESS, NEXT, ADDRESS])
  })

  it('005/US2-2, 005/FR-002: 글자를 바꿨다가 벗어나지 않고 되돌린 뒤 벗어나면 원래 주소를 한 번 다시 요청해 지도가 보인다', async () => {
    server()
    openAt(NEW_PAGE)
    await findMap()
    fill('주소', `${ADDRESS}5`)
    fill('주소', ADDRESS)
    await settle()
    expect(cellTexts()).toEqual([[], []])
    expect(located()).toEqual([ADDRESS])

    blurAddress()
    await findMap()
    await settle()
    expect(cellTexts()).toEqual([[''], [MAP_SOURCE, MATCHED_LINE]])
    expect(located()).toEqual([ADDRESS, ADDRESS])
  })

  it('005/US2-3, 005/FR-002: 빈 주소와 공백뿐인 주소는 벗어나도 요청 없이 지도 자리가 비고, 저장을 누르면 주소 입력 안내가 보인다', async () => {
    server()
    openAt(NEW_PAGE)
    await findMap()
    for (const empty of ['   ', '']) {
      fill('주소', empty)
      blurAddress()
      await settle()
      expect(cellTexts()).toEqual([[], []])
    }

    press(SUBMIT)
    await screen.findByText(ADDRESS_MESSAGE)
    await settle()
    expect(cellTexts()).toEqual([[], []])
    expect(located()).toEqual([ADDRESS])
    expect(callsOf(api, 'POST', CREATE_PATH)).toEqual([])
  })

  it('005/US2-3, 005/FR-002: 101자 주소는 벗어나도 요청 없이 지도 자리가 비고 저장을 누르면 주소 입력 안내가 보이며, 100자 주소는 요청한다', async () => {
    server()
    openAt(NEW_PAGE)
    await findMap()
    fill('주소', WIDE.repeat(101))
    blurAddress()
    await settle()
    expect(cellTexts()).toEqual([[], []])
    press(SUBMIT)
    await screen.findByText(ADDRESS_MESSAGE)
    await settle()
    expect(cellTexts()).toEqual([[], []])
    expect(located()).toEqual([ADDRESS])
    expect(callsOf(api, 'POST', CREATE_PATH)).toEqual([])

    fill('주소', WIDE.repeat(100))
    blurAddress()
    await findMap()
    expect(located()).toEqual([ADDRESS, WIDE.repeat(100)])
  })

  it('005/US2-3, 005/FR-002: 서버가 공백으로 보는 제어 문자뿐인 주소는 벗어나도 요청 없이 지도 자리가 비고, 저장을 누르면 주소 입력 안내가 보인다', async () => {
    server()
    openAt(NEW_PAGE)
    await findMap()
    for (const empty of [...SEPARATORS, SEPARATORS]) {
      fill('주소', empty)
      blurAddress()
      await settle()
      expect(cellTexts()).toEqual([[], []])
    }

    press(SUBMIT)
    await screen.findByText(ADDRESS_MESSAGE)
    await settle()
    expect(cellTexts()).toEqual([[], []])
    expect(located()).toEqual([ADDRESS])
    expect(callsOf(api, 'POST', CREATE_PATH)).toEqual([])
  })

  it('005/US2-3, 005/FR-002: 100자 주소의 앞뒤에 서버가 공백으로 보는 제어 문자가 붙으면 그 문자를 뺀 100자로 한 번 요청하고 저장한다', async () => {
    server()
    openAt(NEW_PAGE)
    await findMap()
    fillRequired()
    fill('주소', `${SEPARATORS}${WIDE.repeat(100)}${SEPARATORS}`)
    blurAddress()
    await settle()
    expect(located()).toEqual([ADDRESS, WIDE.repeat(100)])

    press(SUBMIT)
    await expectSaved('POST', CREATE_PATH, WIDE.repeat(100))
  })
})

describe('위치와 관계없는 저장(005/US2-4, 005/US2-5, 005/US2-10, 005/FR-006, 005/SC-002)', () => {
  const unknownNext = (address: string) => (address === NEXT ? mapResult('NOT_FOUND') : mapFound(address))

  it('005/US2-4, 005/FR-006, 005/SC-002: 못 찾음 안내가 보여도 매물 등록은 입력한 주소로 저장되어 매물 상세가 열린다', async () => {
    server(unknownNext)
    openAt(NEW_PAGE)
    await findMap()
    fillRequired()
    fill('주소', NEXT)
    blurAddress()
    await screen.findByText(MAP_NOT_FOUND)
    expect(cellTexts()).toEqual([[MAP_NOT_FOUND], []])

    press(SUBMIT)
    await expectSaved('POST', CREATE_PATH, NEXT)
    screen.getByText(NEXT)
  })

  it('005/US2-4, 005/FR-006, 005/SC-002: 못 찾음 안내가 보여도 매물 수정은 입력한 주소로 저장되어 매물 상세가 열린다', async () => {
    server(unknownNext)
    openAt(EDIT_PAGE)
    await findMap()
    fill('주소', NEXT)
    blurAddress()
    await screen.findByText(MAP_NOT_FOUND)

    press(SAVE)
    await expectSaved('PUT', LISTING_PATH, NEXT)
    screen.getByText(NEXT)
  })

  it('005/US2-5, 005/FR-006, 005/SC-002: 위치 응답이 오지 않아도 매물 등록이 저장되어 매물 상세가 열린다', async () => {
    server()
    const hold = holdNext('POST', LOCATE_PATH)
    openAt(NEW_PAGE)
    await waitFor(() => expect(hold.held).toBe(true))
    fillRequired()
    press(SUBMIT)
    await expectSaved('POST', CREATE_PATH, ADDRESS)
  })

  it('005/US2-5, 005/FR-006, 005/SC-002: 위치 응답이 오지 않아도 매물 수정이 저장되어 매물 상세가 열린다', async () => {
    server()
    const hold = holdNext('POST', LOCATE_PATH)
    openAt(EDIT_PAGE)
    await waitFor(() => expect(hold.held).toBe(true))
    press(SAVE)
    await expectSaved('PUT', LISTING_PATH, ADDRESS)
  })

  it('005/US2-10, 005/FR-016: 등록 화면에서 주소를 바꾸고 벗어나면서 저장을 누르면 새 주소의 저장 요청이 한 번 나간다', async () => {
    server()
    openAt(NEW_PAGE)
    await findMap()
    fillRequired()
    fill('주소', NEXT)
    blurAddress()
    press(SUBMIT)
    await expectSaved('POST', CREATE_PATH, NEXT)
    expect(located()).toEqual([ADDRESS, NEXT])
  })

  it('005/US2-10, 005/FR-016: 수정 모드에서 주소를 바꾸고 벗어나면서 저장을 누르면 새 주소의 저장 요청이 한 번 나간다', async () => {
    server()
    openAt(EDIT_PAGE)
    await findMap()
    fill('주소', NEXT)
    blurAddress()
    press(SAVE)
    await expectSaved('PUT', LISTING_PATH, NEXT)
    expect(located()).toEqual([ADDRESS, NEXT])
  })

  it('005/FR-016: 그림 칸과 글 칸은 비어 있을 때, 지도, 안내에서 모두 있다', async () => {
    server(unknownNext)
    const hold = holdNext('POST', LOCATE_PATH)
    openAt(NEW_PAGE)
    await waitFor(() => expect(hold.held).toBe(true))
    expect(cellTexts()).toEqual([[], []])

    act(() => hold.release())
    await findMap()
    expect(cellTexts()).toEqual([[''], [MAP_SOURCE, MATCHED_LINE]])

    fill('주소', NEXT)
    blurAddress()
    await screen.findByText(MAP_NOT_FOUND)
    expect(cellTexts()).toEqual([[MAP_NOT_FOUND], []])
  })
})

describe('수정 모드의 지도(005/US2-7)', () => {
  it('005/US2-7: 수정 모드를 열면 단지 주소가 아니라 저장된 주소로 한 번 요청해 지도가 보이고, 주소를 바꿔 벗어나면 새 주소의 지도가 보인다', async () => {
    const saved = server()
    saved.address = '예시동 567-8'
    openAt(EDIT_PAGE)
    await findMap()
    await settle()
    expect(field('주소').nextElementSibling).toBe(document.querySelector('.map'))
    expect(cellTexts()).toEqual([[''], [MAP_SOURCE, '찾은 주소: 가상시 가상구 예시동 567-8']])
    expect(located()).toEqual(['예시동 567-8'])

    fill('주소', NEXT)
    expect(cellTexts()).toEqual([[], []])
    const hold = holdNext('POST', LOCATE_PATH)
    blurAddress()
    await expectNextMap(hold)
    expect(located()).toEqual(['예시동 567-8', NEXT])
  })

  it('005/US2-7: 동시 수정 충돌 뒤 다시 불러오면 새로 채워진 주소로 요청해 그 지도가 보인다', async () => {
    const saved = server()
    openAt(EDIT_PAGE)
    await findMap()
    Object.assign(saved, { address: NEXT, version: saved.version + 1 })
    press(SAVE)
    await screen.findByText(MODIFIED)
    await settle()
    expect(located()).toEqual([ADDRESS])

    const hold = holdNext('POST', LOCATE_PATH)
    press(RELOAD)
    await expectNextMap(hold)
    expect(field('주소').value).toBe(NEXT)
    expect(located()).toEqual([ADDRESS, NEXT])
  })
})

describe('상한과 오류의 안내(005/US3-1, 005/US3-5, 005/US3-7, 005/US3-8, 005/SC-002)', () => {
  /** page를 열면 그림 칸에 안내만 보이고, 화면이 스스로 다시 요청하지 않아 위치 요청이 하나다. */
  async function expectOnlyNotice(page: string, notice: string) {
    openAt(page)
    await screen.findByText(notice)
    await settle()
    expect(cellTexts()).toEqual([[notice], []])
    expect([...locations(), ...located()]).toHaveLength(1)
  }

  it('005/US3-1, 005/FR-009, 005/SC-002: 상한 안내가 보여도 매물 등록이 저장되어 매물 상세가 열리고, 매물 상세에도 상한 안내가 보인다', async () => {
    server(() => mapResult('LIMIT_EXCEEDED'))
    await expectOnlyNotice(NEW_PAGE, MAP_LIMIT)
    fillRequired()
    press(SUBMIT)
    await expectSaved('POST', CREATE_PATH, ADDRESS)
    expect(cellTexts()).toEqual([[MAP_LIMIT], []])
  })

  it('005/US3-1, 005/FR-009, 005/SC-002: 상한 안내가 보여도 매물 수정이 저장되어 매물 상세가 열린다', async () => {
    server(() => mapResult('LIMIT_EXCEEDED'))
    await expectOnlyNotice(EDIT_PAGE, MAP_LIMIT)
    press(SAVE)
    await expectSaved('PUT', LISTING_PATH, ADDRESS)
  })

  it('005/US3-5, 005/FR-010, 005/SC-002: 호출 오류 안내가 보여도 매물 등록이 저장되어 매물 상세가 열린다', async () => {
    server(() => mapResult('UNAVAILABLE'))
    await expectOnlyNotice(NEW_PAGE, MAP_FAILED)
    fillRequired()
    press(SUBMIT)
    await expectSaved('POST', CREATE_PATH, ADDRESS)
  })

  it('005/US3-5, 005/FR-010, 005/SC-002: 호출 오류 안내가 보여도 매물 수정이 저장되어 매물 상세가 열린다', async () => {
    server(() => mapResult('UNAVAILABLE'))
    await expectOnlyNotice(EDIT_PAGE, MAP_FAILED)
    press(SAVE)
    await expectSaved('PUT', LISTING_PATH, ADDRESS)
  })

  it('005/US3-5, 005/FR-010: 매물 상세의 위치 요청이 500이면 호출 오류 안내가 보이고 스스로 다시 요청하지 않는다', async () => {
    server(() => serverError)
    await expectOnlyNotice(LISTING_PAGE, MAP_FAILED)
  })

  it('005/US3-5, 005/FR-010: 매물 상세의 위치 요청이 네트워크 오류면 호출 오류 안내가 보이고 스스로 다시 요청하지 않는다', async () => {
    server(() => networkError)
    await expectOnlyNotice(LISTING_PAGE, MAP_FAILED)
  })

  it('005/US3-5, 005/FR-010: 매물 등록 화면의 위치 요청이 500이면 호출 오류 안내가 보이고 스스로 다시 요청하지 않는다', async () => {
    server(() => serverError)
    await expectOnlyNotice(NEW_PAGE, MAP_FAILED)
  })

  it('005/US3-5, 005/FR-010: 매물 등록 화면의 위치 요청이 네트워크 오류면 호출 오류 안내가 보이고 스스로 다시 요청하지 않는다', async () => {
    server(() => networkError)
    await expectOnlyNotice(NEW_PAGE, MAP_FAILED)
  })

  it('005/US3-8, 005/FR-006: 키 없는 서버의 응답에서도 상태 바꾸기와 매물 삭제가 된다', async () => {
    server(() => mapResult('UNAVAILABLE'))
    await expectOnlyNotice(LISTING_PAGE, MAP_FAILED)
    await changeStatus('보류')
    expect(cellTexts()).toEqual([[MAP_FAILED], []])

    press(EDIT)
    await editReady()
    press(DELETE)
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: '삭제' }))
    await waitFor(() => expect(window.location.pathname).toBe(PAGE))
    await settle()
    expect(callsOf(api, 'DELETE', LISTING_PATH)).toHaveLength(1)
  })

  it('005/US3-7, 005/FR-010: 지도 이미지를 불러오지 못하면 그림 대신 호출 오류 안내가 보이고 출처와 찾은 주소가 사라지며 스스로 다시 요청하지 않는다', async () => {
    server()
    openAt(LISTING_PAGE)
    const image = await findMap()
    expect(cellTexts()).toEqual([[''], [MAP_SOURCE, MATCHED_LINE]])

    fireEvent.error(image)
    expect(cellTexts()).toEqual([[MAP_FAILED], []])
    await settle()
    expect(cellTexts()).toEqual([[MAP_FAILED], []])
    expect(locations()).toHaveLength(1)
  })
})
