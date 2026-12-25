import { expect, test, type Page } from '@playwright/test'
import {
  createInvite,
  expectMobileLayout,
  joinWithLink,
  loginWithFakeGoogle,
  openFamily,
  SEED_COMPLEX,
  SEED_TRADE_COUNT,
} from './support'

const EMPTY_LIST = '아직 관심 단지가 없습니다. 단지 추가를 눌러 임장 후보를 고르세요.'
const NO_HOUSEHOLD = '아직 가구가 없습니다.'
const OWNER = '김집주'

const button = (page: Page, name: string) => page.getByRole('button', { name, exact: true })
const field = (page: Page, label: string) => page.getByLabel(label, { exact: true })
// 관심 단지 목록, 시트, 매물 목록의 항목 버튼은 여러 글자를 이어 담아 앞부분으로 찾는다.
const item = (page: Page, text: string) => page.getByRole('button', { name: new RegExp(text) })
const heading = (page: Page, name: string) => page.getByRole('heading', { name, exact: true })

// 매물 등록 화면을 채워 저장하고 매물 상세까지 간다. 호는 비울 수 있다.
async function registerListing(page: Page, dong: string, ho = '') {
  await field(page, '동').fill(dong)
  await field(page, '호').fill(ho)
  await field(page, '호가(만원)').fill('92000')
  await field(page, '호가 출처').selectOption('네이버 부동산')
  await field(page, '방문 일시').fill('2026-01-10T14:30')
  await button(page, '매물 등록').click()
  await expect(button(page, '매물 수정')).toBeVisible()
}

test('004/US1~US4, 004/FR-028, 004/SC-009 관심 단지 추가부터 가구 삭제까지 두 사람이 한 바퀴(360px)', async ({ browser }) => {
  test.setTimeout(180_000)
  const ownerContext = await browser.newContext()
  const memberContext = await browser.newContext()
  const owner = await ownerContext.newPage()
  const member = await memberContext.newPage()

  await test.step('owner와 member가 한 가구, 가족 초대 화면 360px', async () => {
    await owner.goto('/')
    await loginWithFakeGoogle(owner, OWNER)
    await button(owner, '가구 만들기').click()
    await openFamily(owner)
    const link = await createInvite(owner)
    await expectMobileLayout(owner)

    await member.goto('/')
    await loginWithFakeGoogle(member, '이구성')
    await expect(member.getByText(NO_HOUSEHOLD)).toBeVisible()
    await joinWithLink(member, link, OWNER)
    await expectMobileLayout(member)
  })

  await test.step('owner: 빈 목록, 단지 추가 시트, 관심 단지 추가', async () => {
    await button(owner, '<').click()
    await expect(owner.getByText(EMPTY_LIST)).toBeVisible()
    await expectMobileLayout(owner)
    await button(owner, '단지 추가').click()
    const sheet = owner.getByRole('dialog', { name: '단지 추가' })
    await sheet.getByPlaceholder('단지 이름').fill('예시마을')
    await expect(sheet.getByRole('button', { name: SEED_COMPLEX })).toBeVisible()
    await expectMobileLayout(owner)
    await sheet.getByRole('button', { name: SEED_COMPLEX }).click()
    await expect(heading(owner, SEED_COMPLEX)).toBeVisible()
    await button(owner, '임장 후보로 추가').click()
    await expect(button(owner, '관심 단지에서 빼기')).toBeVisible()
    await expect(owner.getByText('등록한 매물이 없습니다.')).toBeVisible()
  })

  await test.step('owner: 단지 상세의 더 보기를 끝까지', async () => {
    const trades = owner.getByRole('listitem').filter({ hasText: /\d+층 84\.97m2 90,000/ })
    await expect(trades).toHaveCount(20)
    await expectMobileLayout(owner)
    await button(owner, '더 보기').click()
    await expect(trades).toHaveCount(40)
    await button(owner, '더 보기').click()
    await expect(trades).toHaveCount(SEED_TRADE_COUNT)
    await expect(button(owner, '더 보기')).toHaveCount(0)
    expect(new Set(await trades.allTextContents()).size).toBe(SEED_TRADE_COUNT)
    await expectMobileLayout(owner)
  })

  await test.step('owner: 매물 둘 등록, member의 목록에 매물 수', async () => {
    await button(owner, '매물 등록').click()
    await expect(heading(owner, '매물 등록')).toBeVisible()
    await expect(field(owner, '주소')).toHaveValue('예시동 123-4')
    await expectMobileLayout(owner)
    await registerListing(owner, '101동', '1203호')
    await expect(heading(owner, SEED_COMPLEX)).toBeVisible()
    await expect(owner.getByText('101동 1203호', { exact: true })).toBeVisible()
    await expect(owner.getByText('2026-01-10 14:30')).toBeVisible()
    await expect(field(owner, '상태')).toHaveValue('검토 중')
    await expect(owner.getByText(/^92,000 \(네이버 부동산, \d{4}-\d{2}-\d{2}\)$/)).toBeVisible()
    await expectMobileLayout(owner)

    await button(owner, '<').click()
    await button(owner, '매물 등록').click()
    await registerListing(owner, '102동')
    await button(owner, '<').click()
    await expect(item(owner, '102동')).toBeVisible()

    await button(member, '<').click()
    await expect(item(member, SEED_COMPLEX)).toContainText('매물 2건')
    await expectMobileLayout(member)
  })

  await test.step('두 사람의 동시 수정, 나중 저장은 충돌 안내 뒤 다시 불러오기(US4-5)', async () => {
    await item(owner, '101동 1203호').click()
    await button(owner, '매물 수정').click()
    await expect(field(owner, '동')).toHaveValue('101동')
    await expectMobileLayout(owner)

    await item(member, SEED_COMPLEX).click()
    await item(member, '101동 1203호').click()
    await button(member, '매물 수정').click()
    await field(member, '방문 일시').fill('2026-01-17T11:00')
    await button(member, '매물 저장').click()
    await expect(member.getByText('2026-01-17 11:00')).toBeVisible()

    await field(owner, '호').fill('1204호')
    await button(owner, '매물 저장').click()
    await expect(owner.getByText('다른 구성원이 먼저 고쳤습니다. 다시 불러온 뒤 고치세요.')).toBeVisible()
    await expectMobileLayout(owner)
    await button(owner, '다시 불러오기').click()
    await expect(field(owner, '방문 일시')).toHaveValue('2026-01-17T11:00')
    await expect(field(owner, '호')).toHaveValue('1203호')
    await field(owner, '호').fill('1204호')
    await button(owner, '매물 저장').click()
    await expect(owner.getByText('101동 1204호', { exact: true })).toBeVisible()
    await expect(owner.getByText('2026-01-17 11:00')).toBeVisible()
  })

  await test.step('member: 상태 변경은 바로 저장되고 owner도 본다(US4-2)', async () => {
    await field(member, '상태').selectOption('보류')
    // 응답 전에는 목록이 비활성이고, 실패하면 이전 값으로 돌아간다
    await expect(field(member, '상태')).toBeEnabled()
    await expect(field(member, '상태')).toHaveValue('보류')
    await owner.reload()
    await expect(field(owner, '상태')).toHaveValue('보류')
  })

  await test.step('owner: 확인 창을 거쳐 매물 삭제(US4-7)', async () => {
    await button(owner, '매물 수정').click()
    await button(owner, '매물 삭제').click()
    const dialog = owner.getByRole('dialog', { name: '매물 삭제' })
    await expect(dialog.getByText('매물과 호가 기록이 삭제되고 되돌릴 수 없습니다.')).toBeVisible()
    await expectMobileLayout(owner)
    await dialog.getByRole('button', { name: '삭제', exact: true }).click()
    await expect(button(owner, '관심 단지에서 빼기')).toBeVisible()
    await expect(item(owner, '102동')).toBeVisible()
    await expect(item(owner, '101동')).toHaveCount(0)
  })

  await test.step('owner: 관심 단지 빼기와 다시 추가, 남은 매물은 그대로(US2)', async () => {
    await button(owner, '관심 단지에서 빼기').click()
    await expect(owner.getByRole('status')).toHaveText('등록한 매물은 남고, 다시 추가하면 보입니다.')
    await expect(owner.getByText('등록한 매물 1건이 남아 있습니다. 임장 후보로 다시 추가하면 보입니다.')).toBeVisible()
    await expect(item(owner, '102동')).toHaveCount(0)
    await expectMobileLayout(owner)

    await button(owner, '<').click()
    await expect(owner.getByText(EMPTY_LIST)).toBeVisible()
    await button(owner, '단지 추가').click()
    await expect(item(owner, SEED_COMPLEX)).toContainText('예전 관심 단지, 매물 1건')
    await expectMobileLayout(owner)
    await item(owner, SEED_COMPLEX).click()
    await button(owner, '임장 후보로 추가').click()
    await expect(item(owner, '102동')).toBeVisible()
  })

  await test.step('owner: 가구 삭제 뒤 새 가구의 관심 단지 목록은 비어 있음(FR-022)', async () => {
    await button(owner, '<').click()
    await expect(item(owner, SEED_COMPLEX)).toContainText('매물 1건')
    await openFamily(owner)
    await button(owner, '가구 삭제').click()
    await expect(owner).toHaveURL('/household/delete')
    await expect(owner.getByText(/^가구를 삭제하면/)).toBeVisible()
    await button(owner, '가구 삭제').click()
    await expect(owner.getByText(NO_HOUSEHOLD)).toBeVisible()
    await member.goto('/')
    await expect(member.getByText(NO_HOUSEHOLD)).toBeVisible()

    await button(owner, '가구 만들기').click()
    await expect(owner.getByText(EMPTY_LIST)).toBeVisible()
    await button(owner, '단지 추가').click()
    await expect(item(owner, SEED_COMPLEX)).toBeVisible()
    await expect(item(owner, SEED_COMPLEX)).not.toContainText('예전 관심 단지')
  })

  await ownerContext.close()
  await memberContext.close()
})
