import { expect, test, type Page } from '@playwright/test'
import {
  addSeedComplexToInterest,
  button,
  expectMobileLayout,
  field,
  heading,
  SEED_CANCELED_AMOUNT,
  SEED_TRADE_COUNT,
  SEED_TREND_AMOUNTS,
  SEED_TREND_AREA,
  watchCspViolations,
} from './support'

const FIRST_AREA = '84.97m2'
const TREND_URL = /\/api\/v1\/complexes\/\d+\/trade-trend\?/

const won = (amount: number) => amount.toLocaleString('en-US')
const trend = (page: Page) => page.locator('.trend')
const points = (page: Page) => page.locator('.trend circle')
const selectArea = (page: Page, area: string) => field(page, '면적').selectOption({ label: area })
const tradesOf = (page: Page, area: string) => page.getByRole('listitem').filter({ hasText: `층 ${area} ` })

// 추이 자리의 높이와 그 아래 "최근 실거래" 제목의 문서 안 위치
async function measureTrend(page: Page) {
  const height = (await trend(page).boundingBox())!.height
  const below = await heading(page, '최근 실거래').evaluate((el) => el.getBoundingClientRect().top + window.scrollY)
  return { height, below }
}

// 비교 표의 금액은 유효한 거래 셋뿐이고, 차이는 줄마다 마지막 칸이다.
async function expectCompare(page: Page, askingPrice: string, differences: string[]) {
  await expect(page.getByText(new RegExp(`^${askingPrice} \\(`))).toBeVisible()
  const table = page.getByRole('table')
  await expect(table.locator('tbody td:nth-child(3)')).toHaveText(SEED_TREND_AMOUNTS.map(won))
  await expect(table.locator('tbody td:last-child')).toHaveText(differences)
}

test('006/FR-012 006/FR-013 006/FR-019 006/SC-002 006/SC-003 006/SC-006 006/SC-007 면적별 실거래 추이를 보고 매물의 호가를 추가해 최근 실거래와 비교(360px)', async ({
  page,
}) => {
  test.setTimeout(120_000)
  const cspViolations = watchCspViolations(page)

  await test.step('가구를 만들고 관심 단지 추가', async () => {
    await addSeedComplexToInterest(page)
  })

  await test.step('단지 상세: 면적을 바꾸면 추이와 최근 실거래가 함께 바뀌고 추이에는 유효한 거래만', async () => {
    await expect(field(page, '면적').locator('option:checked')).toHaveText(FIRST_AREA)
    await expect(points(page)).toHaveCount(SEED_TRADE_COUNT)

    await selectArea(page, SEED_TREND_AREA)
    const [high, , low] = SEED_TREND_AMOUNTS.map(won)
    await expect(
      page.getByRole('img', {
        name: `${SEED_TREND_AREA} 실거래 추이. 거래 3건, 가장 낮은 금액 ${low}, 가장 높은 금액 ${high}`,
        exact: true,
      }),
    ).toBeVisible()
    await expect(points(page)).toHaveCount(3)
    await expect(trend(page).getByText(high, { exact: true })).toBeVisible()

    // 해제된 거래와 그 해제 전 행은 목록에만 있다.
    const trades = tradesOf(page, SEED_TREND_AREA)
    await expect(trades).toHaveCount(5)
    await expect(trades.filter({ hasText: won(SEED_CANCELED_AMOUNT) })).toHaveCount(2)
    await expect(trades.filter({ hasText: '(해제)' })).toHaveCount(1)
    await expect(trend(page)).not.toContainText(won(SEED_CANCELED_AMOUNT))
    await expectMobileLayout(page)
  })

  await test.step('추이 자리의 높이와 아래 내용의 위치는 그래프, 응답 전, 거래 없음, 실패에서 같음', async () => {
    const withGraph = await measureTrend(page)
    expect(withGraph.height).toBeGreaterThan(0)

    let release = () => {}
    const held = new Promise<void>((resolve) => {
      release = resolve
    })
    await page.route(TREND_URL, async (route) => {
      await held
      await route.continue()
    })
    try {
      const requested = page.waitForRequest(TREND_URL)
      await selectArea(page, FIRST_AREA)
      await requested
      await expect(tradesOf(page, FIRST_AREA).first()).toBeVisible()
      await expect(trend(page).locator('*')).toHaveCount(0)
      expect(await measureTrend(page)).toEqual(withGraph)
    } finally {
      release()
    }
    await expect(points(page)).toHaveCount(SEED_TRADE_COUNT)
    await page.unroute(TREND_URL)

    await page.route(TREND_URL, (route) => route.fulfill({ json: { from: '2021-01-01', to: '2026-01-01', items: [] } }))
    await selectArea(page, SEED_TREND_AREA)
    await expect(trend(page).getByText('추이에 표시할 거래가 없습니다.', { exact: true })).toBeVisible()
    expect(await measureTrend(page)).toEqual(withGraph)
    await page.unroute(TREND_URL)

    await page.route(TREND_URL, (route) => route.fulfill({ status: 500 }))
    await selectArea(page, FIRST_AREA)
    await expect(trend(page).getByText('잠시 후 다시 시도해 주세요.', { exact: true })).toBeVisible()
    expect(await measureTrend(page)).toEqual(withGraph)
    await page.unroute(TREND_URL)
  })

  await test.step('매물을 등록하면 매물 상세에 현재 호가와 최근 실거래 세 줄의 차이', async () => {
    await button(page, '매물 등록').click()
    await expect(heading(page, '매물 등록')).toBeVisible()
    await field(page, '동').fill('101동')
    await field(page, '전용면적').selectOption({ label: SEED_TREND_AREA })
    await field(page, '호가(만원)').fill('148000')
    await field(page, '호가 출처').selectOption('네이버 부동산')
    await button(page, '매물 등록').click()
    await expectCompare(page, '148,000', ['-2,000', '3,000', '8,000'])
    await expect(page.getByRole('listitem')).toHaveText([/ 148,000 네이버 부동산$/])
  })

  await test.step('같은 날 호가를 추가하면 이력 두 줄과 새 현재 호가의 차이', async () => {
    await button(page, '호가 추가').click()
    const sheet = page.getByRole('dialog', { name: '호가 추가' })
    await expect(sheet).toBeVisible()
    await expectMobileLayout(page)
    await sheet.getByLabel('호가(만원)', { exact: true }).fill('155000')
    await sheet.getByLabel('호가 출처', { exact: true }).selectOption('호갱노노')
    await sheet.getByRole('button', { name: '호가 추가', exact: true }).click()
    await expect(sheet).toHaveCount(0)
    await expect(page.getByRole('listitem')).toHaveText([/ 155,000 호갱노노$/, / 148,000 네이버 부동산$/])
    await expectCompare(page, '155,000', ['5,000', '10,000', '15,000'])
    await expectMobileLayout(page)
  })

  expect(cspViolations).toEqual([])
})
