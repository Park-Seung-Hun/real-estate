import { expect, test, type Page } from '@playwright/test'
import { button, expectMobileLayout, field, heading, loginWithFakeGoogle, SEED_COMPLEX } from './support'

const NOT_FOUND = '주소의 위치를 찾지 못했습니다. 주소를 확인하세요.'
const FAILED = '지도를 불러오지 못했습니다. 잠시 후 다시 시도하세요.'
const IMAGE_URL = 'https://api.vworld.kr/**'
// 실제 요청 크기(640x320)의 검은 PNG
const PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAoAAAAFAAQAAAAAEtvCnAAAAMElEQVR42u3BMQEAAADCoPVPbQwfoAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA+BmVAAAE4YonqAAAAAElFTkSuQmCC',
  'base64',
)
// 입력란이 받는 가장 긴 100자
const LONG_ADDRESS = `가상동 ${'가'.repeat(96)}`

const mapImage = (page: Page) => page.getByRole('img', { name: '매물 위치 지도', exact: true })

// 이미지가 실제로 불러와졌는지까지 봐야 CSP가 막은 경우를 놓치지 않는다.
async function expectMap(page: Page, address: string) {
  await expect(page.getByText(`찾은 주소: 가상시 가상구 ${address}`, { exact: true })).toBeVisible()
  await expect(page.getByText('출처: 브이월드', { exact: true })).toBeVisible()
  await expect(mapImage(page)).toBeVisible()
  await expect.poll(() => mapImage(page).evaluate((img: HTMLImageElement) => img.naturalWidth)).toBeGreaterThan(0)
  // 그림 칸은 안에서 스크롤해, 넓게 그려진 그림이 문서의 가로 스크롤에 드러나지 않는다.
  expect((await mapImage(page).boundingBox())!.width).toBeLessThanOrEqual(page.viewportSize()!.width)
}

async function expectAllButtonsClickable(page: Page) {
  await expectMobileLayout(page)
  for (const target of await page.locator('button, a.button').all()) await target.click({ trial: true })
}

// 저장된 주소가 보이는 매물 상세
async function expectDetail(page: Page, address: string) {
  await expect(button(page, '매물 수정')).toBeVisible()
  await expect(page.getByText(address, { exact: true })).toBeVisible()
}

async function mapHeight(page: Page) {
  return (await page.locator('.map').boundingBox())!.height
}

// 주소를 뺀 필수 값. 나머지는 화면이 미리 채운다.
async function fillRequired(page: Page, dong: string) {
  await field(page, '동').fill(dong)
  await field(page, '호가(만원)').fill('92000')
  await field(page, '호가 출처').selectOption('네이버 부동산')
}

// 입력란을 벗어나지 않은 채 저장 버튼을 한 번 누른다. 누르고 있는 동안 위치 응답이 와서 지도 자리의 내용이 바뀌게 뗄 때까지 틈을 둔다.
async function changeAddressAndSave(page: Page, address: string, save: string) {
  await field(page, '주소').fill(address)
  await button(page, save).click({ delay: 500 })
}

test('005/SC-001 005/SC-002 005/SC-006 005/FR-006 005/FR-015 005/FR-016 005/US2-10 005/US3-7 매물 등록, 수정, 상세에서 지도와 안내를 보고 저장(360px)', async ({
  page,
}) => {
  test.setTimeout(120_000)
  const cspViolations: string[] = []
  page.on('console', (message) => {
    if (message.text().includes('Content Security Policy')) cspViolations.push(message.text())
  })
  await page.route(IMAGE_URL, (route) => route.fulfill({ contentType: 'image/png', body: PNG }))

  await test.step('가구를 만들고 관심 단지 추가', async () => {
    await page.goto('/')
    await loginWithFakeGoogle(page)
    await button(page, '가구 만들기').click()
    await button(page, '단지 추가').click()
    const sheet = page.getByRole('dialog', { name: '단지 추가' })
    await sheet.getByPlaceholder('단지 이름').fill('예시마을')
    await sheet.getByRole('button', { name: SEED_COMPLEX }).click()
    await button(page, '임장 후보로 추가').click()
    await expect(button(page, '관심 단지에서 빼기')).toBeVisible()
  })

  await test.step('등록 화면: 단지 주소의 지도, 못 찾는 주소의 안내, 지도 자리의 높이는 같음', async () => {
    await button(page, '매물 등록').click()
    await expect(heading(page, '매물 등록')).toBeVisible()
    await expect(field(page, '주소')).toHaveValue('예시동 123-4')
    await expectMap(page, '예시동 123-4')
    await expectAllButtonsClickable(page)
    const withMap = await mapHeight(page)
    expect(withMap).toBeGreaterThan(0)

    await field(page, '주소').fill(LONG_ADDRESS)
    await field(page, '주소').blur()
    await expectMap(page, LONG_ADDRESS)
    expect(await mapHeight(page)).toBe(withMap)

    await field(page, '주소').fill('없는주소 1')
    await expect(mapImage(page)).toHaveCount(0)
    await expect(page.locator('.map')).toHaveText('')
    expect(await mapHeight(page)).toBe(withMap)

    await field(page, '주소').blur()
    await expect(page.getByText(NOT_FOUND, { exact: true })).toBeVisible()
    expect(await mapHeight(page)).toBe(withMap)
  })

  await test.step('안내가 보이는 채 저장하면 매물 상세에도 같은 안내', async () => {
    await fillRequired(page, '101동')
    await expect(page.getByText(NOT_FOUND, { exact: true })).toBeVisible()
    await button(page, '매물 등록').click()
    await expectDetail(page, '없는주소 1')
    await expect(page.getByText(NOT_FOUND, { exact: true })).toBeVisible()
  })

  await test.step('수정 모드에서 주소를 바꿔 저장하면 매물 상세에 지도와 찾은 주소', async () => {
    await button(page, '매물 수정').click()
    await expect(field(page, '주소')).toHaveValue('없는주소 1')
    await field(page, '주소').fill('예시로 12')
    await field(page, '주소').blur()
    await expectMap(page, '예시로 12')
    await button(page, '매물 저장').click()
    await expectDetail(page, '예시로 12')
    await expectMap(page, '예시로 12')
    await expectAllButtonsClickable(page)
  })

  await test.step('수정 모드: 지도가 보일 때 주소를 바꾸고 바로 매물 저장을 한 번 누르면 저장', async () => {
    await button(page, '매물 수정').click()
    await expect(heading(page, '매물 수정')).toBeVisible()
    await expectMap(page, '예시로 12')
    await expectAllButtonsClickable(page)
    await changeAddressAndSave(page, '예시동 567-8', '매물 저장')
    await expectDetail(page, '예시동 567-8')
    await expectMap(page, '예시동 567-8')
  })

  await test.step('등록 화면: 지도가 보일 때 주소를 바꾸고 바로 매물 등록을 한 번 누르면 등록', async () => {
    await button(page, '<').click()
    await button(page, '매물 등록').click()
    await expect(heading(page, '매물 등록')).toBeVisible()
    await fillRequired(page, '102동')
    await expectMap(page, '예시동 123-4')
    await changeAddressAndSave(page, '예시로 34', '매물 등록')
    await expectDetail(page, '예시로 34')
    await expect(page.getByText('102동', { exact: true })).toBeVisible()
    await expectMap(page, '예시로 34')
  })

  await test.step('지도 그림을 불러오지 못하면 그림 대신 안내', async () => {
    await page.unroute(IMAGE_URL)
    const failed = page.waitForEvent('requestfailed', (request) => request.url().startsWith('https://api.vworld.kr/'))
    await page.reload()
    // 가로채지 않은 요청은 playwright.config.ts의 규칙이 이름 찾기에서 막는다.
    expect((await failed).failure()?.errorText).toBe('net::ERR_NAME_NOT_RESOLVED')
    await expect(page.getByText(FAILED, { exact: true })).toBeVisible()
    await expect(mapImage(page)).toHaveCount(0)
    await expect(page.getByText('출처: 브이월드', { exact: true })).toHaveCount(0)
    await expect(page.getByText(/^찾은 주소: /)).toHaveCount(0)
  })

  expect(cspViolations).toEqual([])
})
