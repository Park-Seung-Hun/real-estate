import { crc32 } from 'node:zlib'
import { expect, test, type APIResponse, type Page } from '@playwright/test'
import {
  addSeedComplexToInterest,
  button,
  createInvite,
  expectMobileLayout,
  field,
  heading,
  joinWithLink,
  loginWithFakeGoogle,
  openFamily,
  registerListing,
  watchCspViolations,
} from './support'

// 그림에 넣는 가짜 메타데이터 글자
const FAKE_TEXT = 'fake-camera-008'
const UNUSABLE = '사용할 수 없는 사진입니다. 다른 사진을 골라 주세요.'
const BROKEN = '사진을 불러오지 못했습니다.'
const PHOTO_BOX = { width: 96, height: 72 }

test.setTimeout(180_000)

// 왼쪽 절반이 빨강, 오른쪽 절반이 파랑인 그림을 브라우저의 canvas로 만든다.
async function draw(page: Page, type: 'image/jpeg' | 'image/png', width: number, height: number) {
  const url = await page.evaluate(
    ([type, width, height]) => {
      const canvas = document.createElement('canvas')
      canvas.width = width
      canvas.height = height
      const context = canvas.getContext('2d')!
      context.fillStyle = '#f00'
      context.fillRect(0, 0, width / 2, height)
      context.fillStyle = '#00f'
      context.fillRect(width / 2, 0, width / 2, height)
      return canvas.toDataURL(type)
    },
    [type, width, height] as const,
  )
  return Buffer.from(url.split(',')[1], 'base64')
}

// JPEG의 시작 표시 뒤에 설명과 회전 정보가 든 APP1(EXIF)과 COM을 끼워 넣는다.
function withExif(jpeg: Buffer, orientation: number, text: string) {
  const segment = (marker: number, body: Buffer) => {
    const head = Buffer.from([0xff, marker, 0, 0])
    head.writeUInt16BE(body.length + 2, 2)
    return Buffer.concat([head, body])
  }
  const description = Buffer.from(`${text}\0`)
  const tiff = Buffer.alloc(38)
  tiff.write('MM\0*', 0, 'latin1')
  tiff.writeUInt32BE(8, 4)
  tiff.writeUInt16BE(2, 8)
  // ImageDescription(ASCII). 글자는 이 38바이트 바로 뒤에 있다
  tiff.writeUInt16BE(0x010e, 10)
  tiff.writeUInt16BE(2, 12)
  tiff.writeUInt32BE(description.length, 14)
  tiff.writeUInt32BE(38, 18)
  // Orientation(SHORT)
  tiff.writeUInt16BE(0x0112, 22)
  tiff.writeUInt16BE(3, 24)
  tiff.writeUInt32BE(1, 26)
  tiff.writeUInt16BE(orientation, 30)
  return Buffer.concat([
    jpeg.subarray(0, 2),
    segment(0xe1, Buffer.concat([Buffer.from('Exif\0\0'), tiff, description])),
    segment(0xfe, Buffer.from(text)),
    jpeg.subarray(2),
  ])
}

// PNG의 첫 구간(IHDR, 33바이트에서 끝남) 뒤에 설명(tEXt)을 끼워 넣는다.
function withPngText(png: Buffer, text: string) {
  const body = Buffer.from(`tEXtComment\0${text}`)
  const length = Buffer.alloc(4)
  length.writeUInt32BE(body.length - 4)
  const crc = Buffer.alloc(4)
  crc.writeUInt32BE(crc32(body))
  return Buffer.concat([png.subarray(0, 33), length, body, crc, png.subarray(33)])
}

// 받은 사진을 브라우저에서 풀어 크기와 오른쪽 위, 왼쪽 아래의 색을 돌려준다. 회전 전과 후, 반대 방향의 회전이 모두 갈린다.
async function decode(page: Page, response: APIResponse) {
  return page.evaluate(
    async (base64) => {
      const bytes = Uint8Array.from(atob(base64), (c) => c.charCodeAt(0))
      const image = await createImageBitmap(new Blob([bytes], { type: 'image/jpeg' }))
      const { width, height } = image
      const context = new OffscreenCanvas(width, height).getContext('2d')!
      context.drawImage(image, 0, 0)
      const color = (x: number, y: number) => {
        const [r, g, b] = context.getImageData(Math.floor(width * x), Math.floor(height * y), 1, 1).data
        if (g < 50 && r > 200 && b < 50) return 'red'
        if (g < 50 && b > 200 && r < 50) return 'blue'
        return `${r},${g},${b}`
      }
      return { width, height, topRight: color(0.9, 0.1), bottomLeft: color(0.1, 0.9) }
    },
    (await response.body()).toString('base64'),
  )
}

const jpegFile = (buffer: Buffer) => ({ name: 'photo.jpg', mimeType: 'image/jpeg', buffer })

const previews = (page: Page) => page.locator('.photos img.photo')
// 저장된 사진의 링크. 매물 상세와 수정 화면이 같다
const saved = (page: Page) => page.locator('.photos a')
const savedPaths = (page: Page) => saved(page).evaluateAll((links) => links.map((link) => link.getAttribute('href')!))

const pick = (page: Page, files: ReturnType<typeof jpegFile>[]) => page.locator('input[type=file]').setInputFiles(files)

// 새 가구에 매물 하나를 등록하고 임장 기록 작성 화면을 연다.
async function openNewLog(page: Page) {
  await addSeedComplexToInterest(page)
  await button(page, '매물 등록').click()
  await registerListing(page, '101동', '1203호')
  await button(page, '임장 기록 작성').click()
  await expect(heading(page, '임장 기록 작성')).toBeVisible()
}

// 기록을 저장하고 사진을 모두 업로드한 뒤 열리는 매물 상세까지 간다.
async function saveLog(page: Page) {
  await button(page, '기록 저장').click()
  await expect(button(page, '매물 수정')).toBeVisible({ timeout: 30_000 })
}

// 저장된 사진이 이 순서로 이것뿐이고, 그림이 풀렸다. 사진은 작은 그림의 가로 크기(naturalWidth)로 구별한다.
async function expectSaved(page: Page, widths: number[]) {
  await expect(saved(page)).toHaveCount(widths.length)
  for (const [i, width] of widths.entries()) {
    const image = saved(page).nth(i).getByRole('img', { name: `${i + 1}번 사진`, exact: true })
    await image.scrollIntoViewIfNeeded()
    await expect(image).toHaveJSProperty('naturalWidth', width)
  }
}

test('008/FR-004 008/FR-006 008/SC-002 008/US1-5 008/US1-6 008/US1-8 011/US3-1 011/US3-2 011/US3-3 011/FR-009 회전을 반영하고 2,048로 줄이고 메타데이터를 삭제해 저장하며 사진이 아닌 파일은 뺌', async ({
  page,
}) => {
  const violations = watchCspViolations(page)
  const uploads: string[] = []
  page.on('request', (request) => {
    if (request.method() === 'POST' && request.url().endsWith('/photos')) uploads.push(request.url())
  })
  await openNewLog(page)
  const rotated = withExif(await draw(page, 'image/jpeg', 400, 200), 6, FAKE_TEXT)
  const large = withPngText(await draw(page, 'image/png', 4000, 3000), FAKE_TEXT)
  for (const file of [rotated, large]) expect(file.includes(FAKE_TEXT)).toBe(true)

  await test.step('사진이 아닌 파일만 빠지고 안내가 보임', async () => {
    await pick(page, [
      jpegFile(rotated),
      jpegFile(Buffer.from('not a photo')),
      { name: 'large.png', mimeType: 'image/png', buffer: large },
    ])
    await expect(page.getByRole('alert')).toHaveText(UNUSABLE)
    await expect(previews(page)).toHaveCount(2)
  })

  await test.step('저장하면 두 장이 고른 순서로 매물 상세에 보임', async () => {
    await saveLog(page)
    await expectSaved(page, [192, 384])
    expect(uploads).toHaveLength(2)
  })

  await test.step('보기 경로로 받은 사진과 축소본의 크기, 방향, 메타데이터', async () => {
    const responses: APIResponse[] = []
    const paths = await savedPaths(page)
    for (const path of [...paths, ...paths.map((path) => `${path}/thumbnail`)]) responses.push(await page.request.get(path))
    for (const response of responses) {
      expect(response.status()).toBe(200)
      expect((await response.body()).includes(FAKE_TEXT)).toBe(false)
    }
    // 오른쪽으로 90도 돌면 왼쪽의 빨강이 위로 간다
    expect(await decode(page, responses[0])).toEqual({ width: 200, height: 400, topRight: 'red', bottomLeft: 'blue' })
    expect(await decode(page, responses[1])).toEqual({ width: 2048, height: 1536, topRight: 'blue', bottomLeft: 'red' })
    expect(await decode(page, responses[2])).toEqual({ width: 192, height: 384, topRight: 'red', bottomLeft: 'blue' })
    expect(await decode(page, responses[3])).toEqual({ width: 384, height: 288, topRight: 'blue', bottomLeft: 'red' })
  })

  expect(violations).toEqual([])
})

test('008/FR-001 008/FR-002 008/FR-007 008/FR-008 008/SC-001 008/US1-2 008/US1-12 008/US2-1 두 사람이 사진을 순서대로 보고 새 탭으로 열며 작성자가 한 장을 삭제함', async ({
  page: owner,
  context,
  browser,
}) => {
  const memberContext = await browser.newContext()
  const member = await memberContext.newPage()
  const violations = [watchCspViolations(owner), watchCspViolations(member)]
  await openNewLog(owner)

  await test.step('owner: 두 장을 골라 저장하면 고른 순서로 매물 상세에 보임', async () => {
    await pick(owner, [
      jpegFile(await draw(owner, 'image/jpeg', 80, 60)),
      jpegFile(await draw(owner, 'image/jpeg', 120, 90)),
    ])
    await expect(previews(owner)).toHaveCount(2)
    await saveLog(owner)
    await expectSaved(owner, [80, 120])
  })
  const detailUrl = owner.url()
  const [firstPath, secondPath] = await savedPaths(owner)

  await test.step('owner: 사진을 누르면 새 탭에 그림이 보이고 매물 상세는 그대로', async () => {
    const opened = context.waitForEvent('page')
    await saved(owner).first().click()
    const tab = await opened
    await expect(tab).toHaveURL(firstPath)
    await expect(tab.locator('img')).toHaveJSProperty('naturalWidth', 80)
    await tab.close()
    await expect(owner).toHaveURL(detailUrl)
    await expect(button(owner, '매물 수정')).toBeVisible()
    await expectSaved(owner, [80, 120])
  })

  await test.step('member: 같은 두 장을 같은 순서로 봄', async () => {
    await owner.goto('/')
    await openFamily(owner)
    const link = await createInvite(owner)
    await member.goto('/')
    await loginWithFakeGoogle(member, '이구성')
    await expect(button(member, '가구 만들기')).toBeVisible()
    await joinWithLink(member, link, '테스트 사용자')
    await member.goto(detailUrl)
    await expectSaved(member, [80, 120])
    expect(await savedPaths(member)).toEqual([firstPath, secondPath])
  })

  await test.step('owner: 수정 모드에서 첫 사진을 삭제하면 둘째만 남고 기록의 날짜는 "작성" 그대로', async () => {
    await owner.goto(detailUrl)
    await button(owner, '수정').click()
    await expect(heading(owner, '임장 기록 수정')).toBeVisible()
    await expectSaved(owner, [80, 120])
    await button(owner, '1번 사진 삭제').click()
    const dialog = owner.getByRole('dialog', { name: '사진 삭제' })
    await expect(dialog.getByText('사진이 삭제되고 되돌릴 수 없습니다.', { exact: true })).toBeVisible()
    await dialog.getByRole('button', { name: '삭제', exact: true }).click()
    await expect(dialog).toHaveCount(0)
    await expectSaved(owner, [120])

    await button(owner, '<').click()
    await expect(button(owner, '매물 수정')).toBeVisible()
    await expectSaved(owner, [120])
    expect(await savedPaths(owner)).toEqual([secondPath])
    await expect(owner.getByText(/ 방문, .+ 작성$/)).toBeVisible()
  })

  expect(violations).toEqual([[], []])
  await memberContext.close()
})

test('008/FR-007 008/US1-13 불러오지 못한 사진의 자리가 그림과 같은 96x72이고 다른 사진과 기록은 그대로 보임', async ({ page }) => {
  const violations = watchCspViolations(page)
  await openNewLog(page)
  await field(page, '메모').fill('낮에 다시 보기')
  await pick(page, [
    jpegFile(await draw(page, 'image/jpeg', 80, 60)),
    jpegFile(await draw(page, 'image/jpeg', 120, 90)),
  ])
  await expect(previews(page)).toHaveCount(2)
  await saveLog(page)
  await expectSaved(page, [80, 120])
  for (const i of [0, 1]) expect(await saved(page).nth(i).getByRole('img').boundingBox()).toMatchObject(PHOTO_BOX)

  const [firstPath, secondPath] = await savedPaths(page)
  await page.route(`**${firstPath}/thumbnail`, (route) => route.fulfill({ status: 500 }))
  await page.reload()
  const broken = page.getByText(BROKEN, { exact: true })
  await expect(broken).toHaveCount(1)
  expect(await broken.boundingBox()).toMatchObject(PHOTO_BOX)
  await expect(saved(page)).toHaveCount(1)
  expect(await savedPaths(page)).toEqual([secondPath])
  await expect(page.getByRole('img', { name: '2번 사진', exact: true })).toHaveJSProperty('naturalWidth', 120)
  await expect(page.getByText('메모: 낮에 다시 보기', { exact: true })).toBeVisible()
  await page.unroute(`**${firstPath}/thumbnail`)

  expect(violations).toEqual([])
})

test('011/US3-5 011/FR-012 축소본을 만들지 못해도 두 장 모두 저장되고 작은 그림 자리에 저장된 크기의 사진이 보임', async ({ page }) => {
  const violations = watchCspViolations(page)
  // 축소본(긴 변 384 이하)의 toBlob이 첫 장에서는 null을 주고 둘째 장에서는 예외를 던진다. 고르는 사진은 긴 변이 384보다 커야 사진의 canvas와 갈린다
  await page.addInitScript(() => {
    const state = window as unknown as { thumbnails: number }
    state.thumbnails = 0
    const original = HTMLCanvasElement.prototype.toBlob
    HTMLCanvasElement.prototype.toBlob = function (callback, type, quality) {
      if (Math.max(this.width, this.height) > 384) return original.call(this, callback, type, quality)
      state.thumbnails += 1
      if (state.thumbnails > 1) throw new Error('축소본을 만들지 못함')
      callback(null)
    }
  })
  await openNewLog(page)
  await pick(page, [
    jpegFile(await draw(page, 'image/jpeg', 600, 300)),
    jpegFile(await draw(page, 'image/jpeg', 500, 400)),
  ])
  await expect(previews(page)).toHaveCount(2)
  await expect(button(page, '기록 저장')).toBeEnabled()
  await expect(page.getByText(UNUSABLE, { exact: true })).toHaveCount(0)

  await saveLog(page)
  await expect(page.getByText(/업로드하지 못했습니다/)).toHaveCount(0)
  // 두 번의 실패가 실제로 일어났다. 문서를 새로 읽으면 0이 되어 실패한다
  expect(await page.evaluate(() => (window as unknown as { thumbnails: number }).thumbnails)).toBe(2)
  await expectSaved(page, [600, 500])

  expect(violations).toEqual([])
})

test('008/FR-022 008/SC-010 011/SC-009 011/FR-008 사진 10장이 있는 작성, 업로드 실패 안내, 매물 상세, 수정, 사진 삭제 확인 창(360px)', async ({ page }) => {
  const violations = watchCspViolations(page)
  await openNewLog(page)

  await test.step('작성 화면: 고른 사진 10장', async () => {
    const small = jpegFile(await draw(page, 'image/jpeg', 80, 60))
    await pick(page, Array(10).fill(small))
    await expect(previews(page)).toHaveCount(10)
    await expect(button(page, '기록 저장')).toBeEnabled()
    await expectMobileLayout(page)
  })

  await test.step('작성 화면: 업로드 실패 안내', async () => {
    const uploads = '**/api/v1/household/visit-logs/*/photos'
    await page.route(uploads, (route) => route.fulfill({ status: 500 }))
    await button(page, '기록 저장').click()
    await expect(
      page.getByText('기록은 저장했습니다. 사진 10장을 업로드하지 못했습니다. 다시 시도하세요.', { exact: true }),
    ).toBeVisible()
    await expect(button(page, '항목 편집')).toBeDisabled()
    await expectMobileLayout(page, ['항목 편집'])
    await page.unroute(uploads)
  })

  await test.step('매물 상세: 저장된 사진 10장', async () => {
    await saveLog(page)
    await expectSaved(page, Array(10).fill(80))
    await expectMobileLayout(page)
  })

  await test.step('수정 화면과 사진 삭제 확인 창', async () => {
    await button(page, '수정').click()
    await expect(heading(page, '임장 기록 수정')).toBeVisible()
    await expectSaved(page, Array(10).fill(80))
    await expectMobileLayout(page)
    await button(page, '10번 사진 삭제').click()
    await expect(page.getByRole('dialog', { name: '사진 삭제' })).toBeVisible()
    await expectMobileLayout(page)
  })

  expect(violations).toEqual([])
})
