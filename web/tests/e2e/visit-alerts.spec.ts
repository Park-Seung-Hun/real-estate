import { randomUUID } from 'node:crypto'
import { expect, test } from '@playwright/test'
import {
  addSeedComplexToInterest,
  button,
  expectAllButtonsClickable,
  heading,
  item,
  loginWithFakeGoogle,
  mailsTo,
  registerListing,
  SEED_COMPLEX,
  visitAtAfter,
} from './support'

// application-e2e.yml의 estate.notification.interval
const INTERVAL = 5_000

test('010/US4-1 010/US4-2 010/FR-021 010/FR-022 010/SC-001 010/SC-006 010/SC-007 010/SC-008 시점을 고르고 방문 알림 메일을 받아 링크로 매물 상세 열기(360px)', async ({
  page,
}) => {
  test.setTimeout(90_000)
  const id = randomUUID()
  const checkbox = (name: string) => page.getByRole('checkbox', { name, exact: true })
  const radio = (name: string) => page.getByRole('radio', { name, exact: true })
  const saved = page.getByText('저장했습니다.', { exact: true })
  const unit = page.getByText('101동 1203호', { exact: true })
  let email = ''
  let visitAt = ''
  let listingUrl = ''
  let link = ''

  await test.step('가구를 만들고 가짜 단지를 관심 단지로 추가', async () => {
    email = await addSeedComplexToInterest(page, SEED_COMPLEX, id)
    expect(await mailsTo(email)).toHaveLength(0)
  })

  await test.step('관심 단지 목록에서 버튼 셋으로 3시간 전 고르기(SC-006)', async () => {
    await page.goto('/')
    await button(page, '알림 설정').click()
    await radio('3시간 전').click()
    await button(page, '저장').click()
    await expect(saved).toBeVisible()
    await expect(radio('3시간 전')).toBeChecked()
  })

  await test.step('알림 설정 화면 360px(FR-022, SC-008)', async () => {
    await expectAllButtonsClickable(page)
    for (const name of ['거래 알림', '방문 알림']) await checkbox(name).click({ trial: true })
    for (const name of ['3시간 전', '하루 전', '이틀 전']) await radio(name).click({ trial: true })
  })

  await test.step('방문 일시가 5시간 뒤인 매물 등록', async () => {
    const input = visitAtAfter(5)
    visitAt = input.replace('T', ' ')
    await page.goto('/')
    await item(page, SEED_COMPLEX).click()
    await button(page, '매물 등록').click()
    await registerListing(page, '101동', '1203호', input)
    await expect(page.getByText(visitAt)).toBeVisible()
    listingUrl = page.url()
  })

  await test.step('3시간 전을 고른 동안은 발송 간격의 세 배가 지나도 메일이 없음', async () => {
    await page.waitForTimeout(3 * INTERVAL + 2_000)
    expect(await mailsTo(email)).toHaveLength(0)
  })

  await test.step('하루 전으로 바꾸면 발송 간격의 세 배 안에 메일 한 통(SC-001)', async () => {
    await page.goto('/')
    await button(page, '알림 설정').click()
    await radio('하루 전').click()
    await button(page, '저장').click()
    await expect(saved).toBeVisible()
    await expect.poll(async () => (await mailsTo(email)).length, { timeout: 3 * INTERVAL }).toBe(1)
    const [mail] = await mailsTo(email)
    expect(mail.subject).toBe(`[방문 알림] ${SEED_COMPLEX} ${visitAt}`)
    link = mail.text.match(/^매물 상세: (\S+)$/m)![1]
  })

  await test.step('다음 실행이 지나도 한 통', async () => {
    await page.waitForTimeout(INTERVAL + 1_000)
    expect(await mailsTo(email)).toHaveLength(1)
  })

  await test.step('로그아웃한 뒤 메일의 링크를 열어 로그인하면 매물 상세(US4-2, SC-007)', async () => {
    await page.goto('/')
    await button(page, '로그아웃').click()
    const login = page.getByRole('link', { name: 'Google 계정으로 로그인' })
    await expect(login).toBeVisible()
    await page.goto(link)
    await expect(login).toBeVisible()
    await expect(unit).toHaveCount(0)
    await loginWithFakeGoogle(page, undefined, id)
    await expect(heading(page, SEED_COMPLEX)).toBeVisible()
    await expect(unit).toBeVisible()
    await expect(page.getByText(visitAt)).toBeVisible()
    await expect(page).toHaveURL(listingUrl)
  })

  await test.step('로그인한 채 메일의 링크를 열면 매물 상세(US4-1)', async () => {
    await page.goto('/')
    await expect(heading(page, '관심 단지')).toBeVisible()
    await page.goto(link)
    await expect(unit).toBeVisible()
    await expect(page.getByText(visitAt)).toBeVisible()
  })
})
