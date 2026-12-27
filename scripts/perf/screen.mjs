// 실제 브라우저(저장소에 이미 있는 Playwright의 Chromium)로 화면을 열어 요청 수, 받은 바이트, 시간을 적는다(개선 후보의 P2, P4).
// sessions.mjs 뒤에 실행한다. Chromium이 없으면 cd web && npx playwright install chromium
//   node scripts/perf/screen.mjs home      관심 단지 목록을 처음 열 때와 다시 열 때
//   node scripts/perf/screen.mjs listing   첫 사용자의 매물 상세(사진)를 처음 열 때와 다시 열 때. 끝까지 스크롤해 사진을 모두 받는다
// 브라우저는 favicon 요청을 알려 주지 않는다. favicon은 perf.sh loglines와 sqlcount, curl로 따로 본다.
// 만드는 것과 지우는 것: 없음(perf-1이 한 번 더 로그인해 세션 하나가 는다)
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { ORIGIN, ROOT, STATE } from './lib.mjs'

const { chromium } = createRequire(`${ROOT}web/package.json`)('@playwright/test')
const kind = process.argv[2]
if (!['home', 'listing'].includes(kind)) throw new Error('home이나 listing을 주세요')
const [, complexId, , listingId] = readFileSync(`${STATE}/sessions.tsv`, 'utf8').split('\n')[0].split('\t')
const path = kind === 'home' ? '/' : `/complexes/${complexId}/listings/${listingId}`
const logLines = () => readFileSync(`${STATE}/app-a.log`, 'utf8').split('\n').length - 1

const browser = await chromium.launch({ args: ['--host-resolver-rules=MAP api.vworld.kr ~NOTFOUND'] })
const page = await (await browser.newContext({ viewport: { width: 360, height: 740 } })).newPage()
await page.goto(ORIGIN)
await page.getByRole('link', { name: 'Google 계정으로 로그인' }).click()
await page.locator('input[name="username"]').fill('perf-1')
await page.locator('textarea[name="claims"]').fill(JSON.stringify({ email: 'perf-1@example.com', email_verified: true, name: '예시 사용자' }))
await page.locator('input[type="submit"]').click()
await page.getByRole('heading', { name: '관심 단지', exact: true }).waitFor()

const cdp = await page.context().newCDPSession(page)
await cdp.send('Network.enable')
const seen = new Map()
cdp.on('Network.requestWillBeSent', ({ requestId, request }) => seen.set(requestId, { path: new URL(request.url).pathname, bytes: 0, cached: false }))
cdp.on('Network.requestServedFromCache', ({ requestId }) => { if (seen.has(requestId)) seen.get(requestId).cached = true })
cdp.on('Network.responseReceived', ({ requestId, response }) => { if (response.fromDiskCache && seen.has(requestId)) seen.get(requestId).cached = true })
cdp.on('Network.loadingFinished', ({ requestId, encodedDataLength }) => { if (seen.has(requestId)) seen.get(requestId).bytes = encodedDataLength })

for (const visit of ['처음', '다시']) {
  // 로그인하면서 이미 화면 하나를 열었으므로 '처음'은 보관한 것을 비우고 연다
  if (visit === '처음') await cdp.send('Network.clearBrowserCache')
  seen.clear()
  const from = logLines()
  const started = performance.now()
  await page.goto(ORIGIN + path, { waitUntil: 'networkidle' })
  // networkidle은 마지막 요청 뒤 500ms를 기다린다
  const shown = performance.now() - started - 500
  const photos = page.locator('img.photo')
  const placed = await photos.count()
  for (const photo of await photos.all()) await photo.scrollIntoViewIfNeeded()
  // 받지 못한 사진은 화면이 글자로 바꾸므로 남은 img가 모두 그려질 때까지 기다린 뒤 줄어든 수를 센다
  const pending = () => photos.evaluateAll((images) => images.filter((image) => !image.complete || image.naturalWidth === 0).length)
  for (const limit = performance.now() + 60_000; (await pending()) > 0; await page.waitForTimeout(20)) {
    if (performance.now() > limit) throw new Error('사진이 60초 안에 다 그려지지 않았습니다')
  }
  const broken = placed - (await photos.count())
  const requests = [...seen.values()]
  const group = (name, pick) => ({ [name]: { 요청: requests.filter(pick).length, 바이트: requests.filter(pick).reduce((sum, r) => sum + r.bytes, 0),
    캐시: requests.filter(pick).filter((r) => r.cached).length } })
  console.log(JSON.stringify({ 화면: path, 방문: visit, 화면시간ms: Math.round(shown), 전체ms: Math.round(performance.now() - started - 500),
    ...group('정적', (r) => r.path.startsWith('/assets/')), ...group('사진', (r) => r.path.includes('/visit-photos/')),
    ...group('전체', () => true), 못그린사진: broken, 로그시작줄: from }, null, 1))
}
await browser.close()
