import { expect, test, type Locator, type Page } from '@playwright/test'
import {
  addSeedComplexToInterest,
  button,
  createInvite,
  expectMobileLayout,
  field,
  heading,
  item,
  joinWithLink,
  loginWithFakeGoogle,
  openFamily,
  registerListing,
  SEED_COMPLEX,
} from './support'

const NO_HOUSEHOLD = '아직 가구가 없습니다.'
// addSeedComplexToInterest가 로그인하는 이름
const OWNER = '테스트 사용자'
const MEMBER = '이구성'
const LISTING = '101동 1203호'
const SCORE = '점수 (1에서 5, 비워도 됩니다)'

const DEFAULT_ITEMS = ['채광', '통풍', '소음', '누수와 결로', '수압과 배수', '주차', '엘리베이터', '조망과 향', '동 위치', '주변 환경']
// 띄어쓰기 없는 20자. "소음"의 새 이름이다.
const RENAMED = '층간소음과복도소음그리고외부도로소음확인'
const ADDED = '놀이터'
const ITEMS = [...DEFAULT_ITEMS.map((label) => (label === '소음' ? RENAMED : label)), ADDED]

// 둘째 줄은 띄어쓰기 없는 라틴 글자다. 한글은 글자 사이에서 줄이 바뀌어 넘침을 가르지 못한다.
const OWNER_MEMO = `거실이 넓음\n${'a'.repeat(200)}`
const MEMBER_MEMO = '낮에 다시 보기'

// 한국 시간 오늘
const TODAY = new Date(Date.now() + 9 * 60 * 60 * 1000).toISOString().slice(0, 10)
const DAY = `${Number(TODAY.slice(5, 7))}월 ${Number(TODAY.slice(8))}일`

const logs = (page: Page) => page.locator('.visit-log')
const checkbox = (page: Page, name: string) => page.getByRole('checkbox', { name, exact: true })

// 항목의 이름과 순서, 그 가운데 체크된 항목
async function expectChecks(scope: Locator, labels: string[], checked: string[]) {
  await expect(scope.locator('.check')).toHaveText(labels)
  await expect(scope.locator('.check:has(input:checked)')).toHaveText(checked)
}

type Log = { name: string; dates: string; checked: string[]; memo: string }

// 매물 상세의 기록이 이 순서로 이것뿐이다.
async function expectLogs(page: Page, expected: Log[]) {
  await expect(logs(page).locator('h3')).toHaveText(expected.map(({ name }) => name))
  for (const [i, { dates, checked, memo }] of expected.entries()) {
    const log = logs(page).nth(i)
    await expect(log.getByText(dates, { exact: true })).toBeVisible()
    await expectChecks(log, ITEMS, checked)
    // toHaveText는 줄바꿈을 공백으로 본다
    expect(await log.locator('.memo').textContent()).toBe(`메모: ${memo}`)
    await expect(log.locator('.memo')).toHaveCSS('white-space', 'pre-wrap')
  }
  // "수정"은 맨 앞의 내 기록에만 있다
  await expect(button(page, '수정')).toHaveCount(1)
  await expect(logs(page).first().getByRole('button', { name: '수정', exact: true })).toBeVisible()
}

test('007/SC-001 007/SC-003 007/SC-005 007/SC-007 007/SC-010 007/FR-016 007/FR-025 010/US2-14 010/FR-017 두 사람이 임장 기록을 남기고 체크리스트 편집, 매물 삭제 거절, 가구 나가기를 거쳐도 기록이 남음(360px)', async ({
  browser,
}) => {
  test.setTimeout(180_000)
  const ownerContext = await browser.newContext()
  const memberContext = await browser.newContext()
  const owner = await ownerContext.newPage()
  const member = await memberContext.newPage()

  await test.step('owner와 member가 한 가구, 관심 단지와 매물 하나', async () => {
    await addSeedComplexToInterest(owner)
    await button(owner, '<').click()
    await openFamily(owner)
    const link = await createInvite(owner)

    await member.goto('/')
    await loginWithFakeGoogle(member, MEMBER)
    await expect(member.getByText(NO_HOUSEHOLD)).toBeVisible()
    await joinWithLink(member, link, OWNER)

    await button(owner, '<').click()
    await item(owner, SEED_COMPLEX).click()
    await button(owner, '매물 등록').click()
    await expect(heading(owner, '매물 등록')).toBeVisible()
    await registerListing(owner, '101동', '1203호')
    await expect(owner.getByText('아직 임장 기록이 없습니다.', { exact: true })).toBeVisible()
  })

  await test.step('owner: 매물 상세의 버튼 한 번으로 작성 화면, 메모와 점수와 체크 입력', async () => {
    await button(owner, '임장 기록 작성').click()
    await expect(heading(owner, '임장 기록 작성')).toBeVisible()
    await expect(owner.getByText(LISTING, { exact: true })).toBeVisible()
    await expect(owner.getByText(`작성자: ${OWNER}(나)`, { exact: true })).toBeVisible()
    await expect(field(owner, '방문일')).toHaveValue(TODAY)
    await expectChecks(owner.locator('form'), DEFAULT_ITEMS, [])
    await checkbox(owner, '소음').check()
    await checkbox(owner, '주차').check()
    await field(owner, '메모').fill(OWNER_MEMO)
    await field(owner, SCORE).selectOption('4')
  })

  await test.step('owner: 항목 편집에서 이름을 바꾸고 추가해 완료하면 작성하던 입력이 남음', async () => {
    await button(owner, '항목 편집').click()
    await expect(heading(owner, '체크리스트 편집')).toBeVisible()
    await expect(field(owner, '3번 항목 이름')).toHaveValue('소음')
    await field(owner, '3번 항목 이름').fill(RENAMED)
    await field(owner, '새 항목').fill(ADDED)
    await button(owner, '항목 추가').click()
    await expect(field(owner, '11번 항목 이름')).toHaveValue(ADDED)
    await expect(button(owner, '1번 항목 올리기')).toBeDisabled()
    await expect(button(owner, '11번 항목 내리기')).toBeDisabled()
    await expectMobileLayout(owner, ['1번 항목 올리기', '11번 항목 내리기'])
    await button(owner, '완료').click()

    await expect(heading(owner, '임장 기록 작성')).toBeVisible()
    await expectChecks(owner.locator('form'), ITEMS, [RENAMED, '주차'])
    await expect(field(owner, '방문일')).toHaveValue(TODAY)
    await expect(field(owner, '메모')).toHaveValue(OWNER_MEMO)
    await expect(field(owner, SCORE)).toHaveValue('4')
    await expectMobileLayout(owner)
  })

  const ownerLog = { name: `${OWNER}(나)`, dates: `${DAY} 방문, ${DAY} 작성`, checked: [RENAMED, '주차'], memo: OWNER_MEMO }
  const memberLog = { name: `${MEMBER}(나)`, dates: `${DAY} 방문, ${DAY} 작성`, checked: ['채광'], memo: MEMBER_MEMO }

  await test.step('owner: 방문일을 바꾸지 않고 저장하면 매물 상세에 기록', async () => {
    await button(owner, '기록 저장').click()
    await expectLogs(owner, [ownerLog])
    await expect(owner.getByText('점수 4', { exact: true })).toBeVisible()
  })

  await test.step('member: 바뀐 체크리스트로 자기 기록을 작성하고 두 사람 모두 두 기록을 봄', async () => {
    await button(member, '<').click()
    await item(member, SEED_COMPLEX).click()
    await item(member, LISTING).click()
    await expect(logs(member).locator('h3')).toHaveText([OWNER])
    await button(member, '임장 기록 작성').click()
    await expect(heading(member, '임장 기록 작성')).toBeVisible()
    await expectChecks(member.locator('form'), ITEMS, [])
    await checkbox(member, '채광').check()
    await field(member, '메모').fill(MEMBER_MEMO)
    await button(member, '기록 저장').click()
    // 방문일이 같으면 자기 기록이 먼저다
    await expectLogs(member, [memberLog, { ...ownerLog, name: OWNER }])

    await owner.reload()
    await expectLogs(owner, [ownerLog, { ...memberLog, name: MEMBER }])
    await expectMobileLayout(owner)
  })

  await test.step('owner: 수정 화면, 기록 삭제 확인 창은 취소', async () => {
    await button(owner, '수정').click()
    await expect(heading(owner, '임장 기록 수정')).toBeVisible()
    await expect(field(owner, '방문일')).toHaveValue(TODAY)
    await expect(field(owner, '메모')).toHaveValue(OWNER_MEMO)
    await expect(field(owner, SCORE)).toHaveValue('4')
    await expectChecks(owner.locator('form'), ITEMS, [RENAMED, '주차'])
    await expect(button(owner, '항목 편집')).toHaveCount(0)
    await expectMobileLayout(owner)

    await button(owner, '기록 삭제').click()
    const dialog = owner.getByRole('dialog', { name: '기록 삭제' })
    await expect(dialog.getByText('임장 기록이 삭제되고 되돌릴 수 없습니다.', { exact: true })).toBeVisible()
    await expectMobileLayout(owner)
    await dialog.getByRole('button', { name: '취소', exact: true }).click()
    await expect(dialog).toHaveCount(0)
  })

  const editedLog = { ...ownerLog, dates: `${DAY} 방문, ${DAY} 수정`, checked: ['통풍', RENAMED] }

  await test.step('owner: 체크를 바꾸고 점수를 비워 저장하면 두 사람 모두 바뀐 기록을 봄', async () => {
    await checkbox(owner, '주차').uncheck()
    await checkbox(owner, '통풍').check()
    await field(owner, SCORE).selectOption('')
    await button(owner, '기록 저장').click()
    await expectLogs(owner, [editedLog, { ...memberLog, name: MEMBER }])
    await expect(owner.getByText('점수 4', { exact: true })).toHaveCount(0)
    await member.reload()
    await expectLogs(member, [memberLog, { ...editedLog, name: OWNER }])
  })

  await test.step('owner: 다른 구성원의 기록이 있는 매물의 삭제는 거절되고 두 기록이 남음', async () => {
    await button(owner, '매물 수정').click()
    await button(owner, '매물 삭제').click()
    const dialog = owner.getByRole('dialog', { name: '매물 삭제' })
    await expect(
      dialog.getByText('매물과 호가 기록, 내 임장 기록이 삭제되고 되돌릴 수 없습니다.', { exact: true }),
    ).toBeVisible()
    await expectMobileLayout(owner)
    await dialog.getByRole('button', { name: '삭제', exact: true }).click()
    await expect(owner.getByText('다른 구성원의 기록이 있어 지울 수 없습니다', { exact: true })).toBeVisible()
    await expect(dialog).toHaveCount(0)
    await button(owner, '<').click()
    await expectLogs(owner, [editedLog, { ...memberLog, name: MEMBER }])
  })

  await test.step('owner: 관심 단지에서 빼면 남은 기록 안내, 다시 추가하면 기록이 그대로', async () => {
    await button(owner, '<').click()
    await button(owner, '관심 단지에서 빼기').click()
    await expect(owner.getByRole('status')).toHaveText('매물과 임장 기록은 남고, 다시 추가하면 보입니다. 이 단지의 거래 알림과 방문 알림은 멈춥니다.')
    const remaining = owner.getByText(
      '등록한 매물 1건과 임장 기록 2개가 남아 있습니다. 임장 후보로 다시 추가하면 보입니다.',
      { exact: true },
    )
    await expect(remaining).toBeVisible()
    await expect(item(owner, LISTING)).toHaveCount(0)
    await expectMobileLayout(owner)

    await button(owner, '임장 후보로 추가').click()
    await expect(item(owner, LISTING)).toBeVisible()
    await expect(remaining).toHaveCount(0)
    await item(owner, LISTING).click()
    await expectLogs(owner, [editedLog, { ...memberLog, name: MEMBER }])
  })

  await test.step('member: 가구 나가기', async () => {
    await button(member, '<').click()
    await expect(button(member, '매물 등록')).toBeVisible()
    await button(member, '<').click()
    await openFamily(member)
    await button(member, '가구 나가기').click()
    await expect(
      member.getByText(
        '가구를 나가면 이 가구의 기록을 볼 수 없습니다. 내가 작성한 임장 기록은 작성자 이름 없이 가구에 남습니다. 다시 들어오려면 새 초대 링크가 필요합니다.',
        { exact: true },
      ),
    ).toBeVisible()
    await expectMobileLayout(member)
    await button(member, '나가기').click()
    await expect(member.getByText(NO_HOUSEHOLD)).toBeVisible()
  })

  await test.step('owner: member의 기록이 날짜 그대로 "나간 구성원"으로 남음', async () => {
    await owner.reload()
    await expectLogs(owner, [editedLog, { ...memberLog, name: '나간 구성원' }])
  })

  await test.step('owner: 가구 삭제 확인 화면은 취소', async () => {
    await button(owner, '<').click()
    await expect(button(owner, '매물 등록')).toBeVisible()
    await button(owner, '<').click()
    await openFamily(owner)
    await button(owner, '가구 삭제').click()
    await expect(owner).toHaveURL('/household/delete')
    await expect(
      owner.getByText(
        '가구를 삭제하면 가구, 구성원 1명의 연결, 보낸 초대, 관심 단지, 매물과 호가 기록, 임장 기록, 체크리스트 항목이 삭제되며 되돌릴 수 없습니다.',
        { exact: true },
      ),
    ).toBeVisible()
    await expectMobileLayout(owner)
    await button(owner, '취소').click()
    await expect(heading(owner, '함께 보는 사람')).toBeVisible()
  })

  await ownerContext.close()
  await memberContext.close()
})
