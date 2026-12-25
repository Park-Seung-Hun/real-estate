import { randomUUID } from 'node:crypto'
import { expect, type Page } from '@playwright/test'

// scripts/e2e.sh가 SQL로 넣는 가짜 단지와 그 단지의 84.97m2 거래 건수
export const SEED_COMPLEX = '예시마을 1단지'
export const SEED_TRADE_COUNT = 45
// 같은 단지의 다른 면적. 유효한 거래의 금액은 계약일이 늦은 것부터이고, 해제된 거래와 그 해제 전 행은 그보다 늦은 계약일이다.
export const SEED_TREND_AREA = '114.50m2'
export const SEED_TREND_AMOUNTS = [150000, 145000, 140000]
export const SEED_CANCELED_AMOUNT = 160000

export const button = (page: Page, name: string) => page.getByRole('button', { name, exact: true })
export const field = (page: Page, label: string) => page.getByLabel(label, { exact: true })
export const heading = (page: Page, name: string) => page.getByRole('heading', { name, exact: true })

// 관심 단지 목록, 시트, 매물 목록의 항목 버튼은 여러 글자를 이어 담아 앞부분으로 찾는다.
export const item = (page: Page, text: string) => page.getByRole('button', { name: new RegExp(text) })

// owner가 초대 링크를 만들어 화면에 보이는 링크 글자를 돌려준다.
export async function createInvite(owner: Page) {
  await owner.getByRole('button', { name: '초대 링크 만들기' }).click()
  const link = (await owner.getByText(/\/invite#\S+/).textContent())!
  expect(link).toMatch(/^http:\/\/localhost:\d+\/invite#\S+$/)
  return link
}

// 관심 단지 목록에서 가족 초대 화면을 연다.
export async function openFamily(page: Page) {
  await page.getByRole('button', { name: '가족 초대' }).click()
  await expect(page.getByRole('heading', { name: '함께 보는 사람' })).toBeVisible()
  await expect(page).toHaveURL('/household')
}

// 로그인한 사람이 링크를 열어 확인 화면에서 들어간 뒤 가족 초대 화면을 연다.
export async function joinWithLink(member: Page, link: string, inviter: string) {
  await member.goto(link)
  await expect(member.getByText(`${inviter}님의 가구에 들어갑니다. 가족에게 받은 링크가 맞을 때만 들어가세요.`)).toBeVisible()
  await member.getByRole('button', { name: '들어가기' }).click()
  await expect(member.getByRole('heading', { name: '관심 단지' })).toBeVisible()
  await expect(member).toHaveURL('/')
  await openFamily(member)
}

// 폭 360px(playwright.config.ts)에서 가로 스크롤이 없어야 한다(FR-021, SC-007).
export async function expectNoHorizontalScroll(page: Page) {
  const { scrollWidth, innerWidth } = await page.evaluate(() => ({
    scrollWidth: document.documentElement.scrollWidth,
    innerWidth: window.innerWidth,
  }))
  expect(scrollWidth).toBeLessThanOrEqual(innerWidth)
  // 시트와 확인 창은 position:fixed 안에서 따로 스크롤해 문서의 scrollWidth에 드러나지 않는다.
  for (const dialog of await page.getByRole('dialog').all()) {
    expect(await dialog.evaluate((el) => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(0)
  }
}

// 가짜 구글 서버(mock-oauth2-server)의 로그인 폼을 채운다. 로그인 화면에서 시작하고, 로그인 뒤 화면은 호출하는 쪽이 확인한다.
// 실제 이메일 대신 example.com 주소를 쓰고, 그 주소를 돌려준다.
export async function loginWithFakeGoogle(page: Page, name = '테스트 사용자') {
  const id = randomUUID()
  const email = `e2e-${id}@example.com`
  await page.getByRole('link', { name: 'Google 계정으로 로그인' }).click()
  await page.locator('input[name="username"]').fill(`e2e-${id}`)
  await page.locator('textarea[name="claims"]').fill(JSON.stringify({ email, email_verified: true, name }))
  await page.locator('input[type="submit"]').click()
  return email
}

// 새로 로그인해 가구를 만들고 가짜 단지를 관심 단지로 추가한다. 그 단지의 단지 상세에서 끝난다.
export async function addSeedComplexToInterest(page: Page) {
  await page.goto('/')
  await loginWithFakeGoogle(page)
  await button(page, '가구 만들기').click()
  await button(page, '단지 추가').click()
  const sheet = page.getByRole('dialog', { name: '단지 추가' })
  await sheet.getByPlaceholder('단지 이름').fill('예시마을')
  await sheet.getByRole('button', { name: SEED_COMPLEX }).click()
  await button(page, '임장 후보로 추가').click()
  await expect(button(page, '관심 단지에서 빼기')).toBeVisible()
}

// 매물 등록 화면을 채워 저장하고 매물 상세까지 간다. 호는 비울 수 있다.
export async function registerListing(page: Page, dong: string, ho = '') {
  await field(page, '동').fill(dong)
  await field(page, '호').fill(ho)
  await field(page, '호가(만원)').fill('92000')
  await field(page, '호가 출처').selectOption('네이버 부동산')
  await field(page, '방문 일시').fill('2026-01-10T14:30')
  await button(page, '매물 등록').click()
  await expect(button(page, '매물 수정')).toBeVisible()
}

// 콘솔에 나온 CSP 위반이 쌓이는 배열을 돌려준다. 첫 이동 전에 부르고, 비어 있는지는 호출하는 쪽이 마지막에 확인한다.
export function watchCspViolations(page: Page) {
  const violations: string[] = []
  page.on('console', (message) => {
    if (message.text().includes('Content Security Policy')) violations.push(message.text())
  })
  return violations
}

// 가로 스크롤이 없고, 화면 안 button과 a.button이 모두 보이고 누를 수 있으며 뷰포트 너비 안에 들어온다(FR-029, SC-010).
// disabled: 비활성이어도 되는 버튼의 접근 이름(aria-label이나 글자). 이 버튼도 보이는지와 화면 폭 안인지는 확인한다.
export async function expectMobileLayout(page: Page, disabled: string[] = []) {
  await expectNoHorizontalScroll(page)
  const width = page.viewportSize()!.width
  const buttons = await page.locator('button, a.button').all()
  expect(buttons.length).toBeGreaterThan(0)
  for (const button of buttons) {
    await expect(button).toBeVisible()
    const name = await button.evaluate((el) => el.getAttribute('aria-label') ?? el.textContent!.trim())
    if (!disabled.includes(name)) await expect(button).toBeEnabled()
    const box = (await button.boundingBox())!
    expect(box.x).toBeGreaterThanOrEqual(0)
    expect(box.x + box.width).toBeLessThanOrEqual(width)
  }
}
