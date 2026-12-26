import { randomUUID } from 'node:crypto'
import { expect, test } from '@playwright/test'
import {
  addNewTrade,
  addSeedComplexToInterest,
  ALERT_COMPLEX,
  button,
  createAlertComplex,
  expectAllButtonsClickable,
  heading,
  item,
  loginWithFakeGoogle,
  mailsTo,
} from './support'

// application-e2e.yml의 estate.notification.interval
const INTERVAL = 5_000

test('009/US4-1 009/US4-2 009/FR-024 009/FR-026 009/SC-001 009/SC-006 009/SC-007 009/SC-008 새 거래 메일을 받고 링크로 단지 상세를 본 뒤 거래 알림을 끄기(360px)', async ({
  page,
}) => {
  test.setTimeout(90_000)
  const id = randomUUID()
  const tradeAlert = page.getByRole('checkbox', { name: '거래 알림', exact: true })
  let email = ''
  let complexId = 0
  let link = ''

  await test.step('가구를 만들고 거래 알림용 단지를 관심 단지로 추가', async () => {
    complexId = await createAlertComplex()
    email = await addSeedComplexToInterest(page, ALERT_COMPLEX, id)
  })

  await test.step('새 거래를 넣으면 발송 간격의 두 배 안에 메일 한 통(SC-001)', async () => {
    expect(await mailsTo(email)).toHaveLength(0)
    await addNewTrade(92000)
    await expect.poll(async () => (await mailsTo(email)).length, { timeout: 2 * INTERVAL }).toBe(1)
    const [mail] = await mailsTo(email)
    expect(mail.subject).toBe(`[거래 알림] ${ALERT_COMPLEX} 새 거래`)
    link = mail.text.match(/^단지 상세: (\S+)$/m)![1]
  })

  await test.step('다음 실행이 지나도 한 통', async () => {
    await page.waitForTimeout(INTERVAL + 1_000)
    expect(await mailsTo(email)).toHaveLength(1)
  })

  await test.step('로그인한 채 메일의 링크를 열면 단지 상세(US4-1)', async () => {
    await page.goto('/')
    await expect(heading(page, '관심 단지')).toBeVisible()
    await page.goto(link)
    await expect(heading(page, ALERT_COMPLEX)).toBeVisible()
  })

  await test.step('로그아웃한 뒤 메일의 링크를 열어 로그인하면 단지 상세(US4-2, SC-007)', async () => {
    await page.goto('/')
    await button(page, '로그아웃').click()
    const login = page.getByRole('link', { name: 'Google 계정으로 로그인' })
    await expect(login).toBeVisible()
    await page.goto(link)
    await expect(login).toBeVisible()
    await expect(heading(page, ALERT_COMPLEX)).toHaveCount(0)
    await loginWithFakeGoogle(page, undefined, id)
    await expect(heading(page, ALERT_COMPLEX)).toBeVisible()
    await expect(page).toHaveURL(`/complexes/${complexId}`)
  })

  await test.step('관심 단지 목록에서 버튼 셋으로 거래 알림 끄기(SC-006)', async () => {
    await page.goto('/')
    await button(page, '알림 설정').click()
    await expect(tradeAlert).toBeChecked()
    await tradeAlert.click()
    await button(page, '저장').click()
    await expect(page.getByText('저장했습니다.', { exact: true })).toBeVisible()
    await expect(tradeAlert).not.toBeChecked()
  })

  await test.step('끈 뒤의 새 거래는 메일이 오지 않음(SC-006)', async () => {
    await addNewTrade(93000)
    await page.waitForTimeout(2 * INTERVAL + 2_500)
    expect(await mailsTo(email)).toHaveLength(1)
  })

  await test.step('알림 설정 화면과 관심 단지 목록 360px(FR-026, SC-008)', async () => {
    await expect(heading(page, '알림 설정')).toBeVisible()
    await expectAllButtonsClickable(page)
    await button(page, '<').click()
    await expect(item(page, ALERT_COMPLEX)).toBeVisible()
    await expect(button(page, '알림 설정')).toBeVisible()
    await expectAllButtonsClickable(page)
  })
})
