import { execFile } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { fileURLToPath } from 'node:url'
import { promisify } from 'node:util'
import { expect, type Locator, type Page } from '@playwright/test'

// scripts/e2e.sh가 SQL로 넣는 가짜 단지와 그 단지의 84.97m2 거래 건수
export const SEED_COMPLEX = '예시마을 1단지'
export const SEED_TRADE_COUNT = 45
// 같은 단지의 다른 면적. 유효한 거래의 금액은 계약일이 늦은 것부터이고, 해제된 거래와 그 해제 전 행은 그보다 늦은 계약일이다.
export const SEED_TREND_AREA = '114.50m2'
export const SEED_TREND_AMOUNTS = [150000, 145000, 140000]
export const SEED_CANCELED_AMOUNT = 160000
// 거래 알림 e2e만 사용하는 가짜 단지. 새 거래는 이 단지에만 넣는다.
export const ALERT_COMPLEX = '예시마을 9단지'

// application-e2e.yml의 estate.notification.interval
export const INTERVAL = 5_000

export const button = (page: Page, name: string) => page.getByRole('button', { name, exact: true })
export const checkbox = (page: Page, name: string) => page.getByRole('checkbox', { name, exact: true })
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
// 실제 이메일 대신 example.com 주소를 사용하고, 그 주소를 돌려준다. id가 같으면 같은 사람이다.
export async function loginWithFakeGoogle(page: Page, name = '테스트 사용자', id: string = randomUUID()): Promise<string> {
  const email = `e2e-${id}@example.com`
  await page.getByRole('link', { name: 'Google 계정으로 로그인' }).click()
  await page.locator('input[name="username"]').fill(`e2e-${id}`)
  await page.locator('textarea[name="claims"]').fill(JSON.stringify({ email, email_verified: true, name }))
  await page.locator('input[type="submit"]').click()
  return email
}

// 로그아웃한 뒤 메일의 링크를 열어 로그인한다. 로그인하기 전에는 hidden이 보이지 않아야 하고, 로그인 뒤 화면은 호출하는 쪽이 확인한다.
export async function openLinkAfterLogout(page: Page, link: string, id: string, hidden: Locator): Promise<void> {
  await page.goto('/')
  await button(page, '로그아웃').click()
  const login = page.getByRole('link', { name: 'Google 계정으로 로그인' })
  await expect(login).toBeVisible()
  await page.goto(link)
  await expect(login).toBeVisible()
  await expect(hidden).toHaveCount(0)
  await loginWithFakeGoogle(page, undefined, id)
}

// 새로 로그인해 가구를 만들고 가짜 단지를 관심 단지로 추가한다. 그 단지의 단지 상세에서 끝나고, 로그인한 이메일을 돌려준다.
export async function addSeedComplexToInterest(page: Page, complex = SEED_COMPLEX, id: string = randomUUID()): Promise<string> {
  await page.goto('/')
  const email = await loginWithFakeGoogle(page, undefined, id)
  await button(page, '가구 만들기').click()
  await button(page, '단지 추가').click()
  const sheet = page.getByRole('dialog', { name: '단지 추가' })
  await sheet.getByPlaceholder('단지 이름').fill('예시마을')
  await sheet.getByRole('button', { name: complex }).click()
  await button(page, '임장 후보로 추가').click()
  await expect(button(page, '관심 단지에서 빼기')).toBeVisible()
  return email
}

// 지금부터 hours시간 뒤의 한국 시간. 방문 일시 입력란의 형식(YYYY-MM-DDTHH:mm)이고 분 아래는 버린다.
export function visitAtAfter(hours: number): string {
  const format = new Intl.DateTimeFormat('sv-SE', {
    timeZone: 'Asia/Seoul',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  })
  return format.format(Date.now() + hours * 3_600_000).replace(' ', 'T')
}

// 매물 등록 화면을 채워 저장하고 매물 상세까지 간다. 호는 비울 수 있다.
export async function registerListing(page: Page, dong: string, ho = '', visitAt = '2026-01-10T14:30'): Promise<void> {
  await field(page, '동').fill(dong)
  await field(page, '호').fill(ho)
  await field(page, '호가(만원)').fill('92000')
  await field(page, '호가 출처').selectOption('네이버 부동산')
  await field(page, '방문 일시').fill(visitAt)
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

// 누른 것으로 치지 않고, 모든 버튼이 다른 요소에 가려지지 않고 눌리는지까지 본다.
export async function expectAllButtonsClickable(page: Page) {
  await expectMobileLayout(page)
  for (const target of await page.locator('button, a.button').all()) await target.click({ trial: true })
}

// scripts/e2e.sh가 만든 estate_e2e에서만 실행한다. 결과 행의 값을 글자로 돌려준다.
async function runSql(sql: string) {
  const compose = fileURLToPath(new URL('../../../compose.yaml', import.meta.url))
  const { stdout } = await promisify(execFile)('docker', [
    'compose', '-f', compose, 'exec', '-T', 'postgres',
    'psql', '-v', 'ON_ERROR_STOP=1', '-U', 'estate', '-d', 'estate_e2e', '-qAt', '-c', sql,
  ])
  return stdout.trim()
}

// ALERT_COMPLEX를 만들고 단지 번호를 돌려준다. 이미 있으면 그 번호다.
export async function createAlertComplex(): Promise<number> {
  await runSql(`
    insert into complex (id, apt_seq, name, sgg_cd, umd_nm, jibun)
    values (nextval('complex_id_seq'), '99999-fake-alerts', '${ALERT_COMPLEX}', '99999', '예시동', '987-6')
    on conflict (apt_seq) do nothing`)
  return Number(await runSql(`select id from complex where apt_seq = '99999-fake-alerts'`))
}

// ALERT_COMPLEX에 거래 하나와 '신규' 이력을 넣는다. 금액이 거래를 구별하므로 부를 때마다 다르게 준다.
// 앱이 이 PC의 시계로 적는 시각과 비교되므로 컨테이너의 now()를 사용하지 않는다.
export async function addNewTrade(amount: number): Promise<void> {
  const observedAt = new Date().toISOString()
  const inserted = await runSql(`
    with t as (
      insert into trade (id, complex_id, deal_date, floor, exclusive_area, amount, canceled, same_key_count, first_seen_at)
      select nextval('trade_id_seq'), id, current_date - 3, 7, 84.97, ${amount}, false, 1, '${observedAt}'
      from complex where apt_seq = '99999-fake-alerts'
      returning id, first_seen_at)
    insert into trade_history (id, trade_id, change_type, observed_at)
    select nextval('trade_history_id_seq'), id, '신규', first_seen_at from t
    returning id`)
  // 단지가 없으면 오류 없이 0건이 들어간다
  expect(inserted).toMatch(/^\d+$/)
}

export type ReceivedMail = { subject: string; text: string }

const MAILPIT_API = 'http://localhost:8025/api/v1'

async function mailpit<T>(path: string): Promise<T> {
  const response = await fetch(MAILPIT_API + path)
  expect(response.status).toBe(200)
  return (await response.json()) as T
}

// 그 주소로 온 메일만 읽는다. 메일함은 나란히 도는 다른 e2e와 함께 사용하므로 삭제하지 않는다.
export async function mailsTo(address: string): Promise<ReceivedMail[]> {
  const { messages } = await mailpit<{ messages: { ID: string }[] }>(`/search?query=${encodeURIComponent(`to:${address}`)}`)
  return Promise.all(
    messages.map(async ({ ID }) => {
      const { Subject, Text } = await mailpit<{ Subject: string; Text: string }>(`/message/${ID}`)
      return { subject: Subject, text: Text }
    }),
  )
}
