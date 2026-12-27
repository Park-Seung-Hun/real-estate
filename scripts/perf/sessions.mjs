// 로그인한 사용자를 여럿 만들고 부하 생성기가 읽을 파일을 쓴다. perf.sh up 과 perf.sh sql seed 뒤에 실행한다.
//   node scripts/perf/sessions.mjs --count 300 [--interest 5] [--photos 10] [--parallel 8]
//   --interest  사용자마다의 관심 단지 수. 첫째는 모두 같은, 거래가 가장 많은 단지이고 나머지는 사용자마다 다르다
//   --photos    첫 사용자의 매물에 올릴 사진 수. build/perf/photos의 jpg를 쓴다(Photos.java로 만듦). 기본 0
// 만드는 것: 사용자 perf-1 ~ perf-N(메일은 example.com)과 가구, 관심 단지, 매물 하나씩, 첫 사용자의 임장 기록과 사진,
//            build/perf/sessions.tsv(권한 600). 열은 세션 쿠키, 단지, 면적, 매물, 사진 번호(쉼표)
// 지우는 것: 앞의 sessions.tsv를 덮어쓴다. 다시 실행하면 같은 사용자가 새로 로그인하고 가구와 매물은 있던 것을 쓴다
import { readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { parseArgs } from 'node:util'
import { createVisitLog, expectStatus, listingBody, loginOrThrow, request, STATE, uploadPhoto } from './lib.mjs'

const { values } = parseArgs({
  options: {
    count: { type: 'string' },
    interest: { type: 'string', default: '5' },
    photos: { type: 'string', default: '0' },
    parallel: { type: 'string', default: '8' },
  },
})
const [count, interest, photos, parallel] = [values.count, values.interest, values.photos, values.parallel].map(Number)
if (![count, interest, parallel].every((n) => Number.isInteger(n) && n > 0) || !(photos >= 0 && photos <= 10)) {
  throw new Error('--count, --interest, --parallel은 1 이상, --photos는 0부터 10까지의 정수입니다')
}
const files = photos === 0 ? [] : readdirSync(`${STATE}/photos`).filter((name) => name.endsWith('.jpg')).sort().slice(0, photos)
if (files.length < photos) throw new Error(`build/perf/photos에 사진이 ${files.length}장뿐입니다`)

let complexes
const rows = new Array(count)

async function prepare(index) {
  const session = await loginOrThrow(`perf-${index + 1}`)
  const created = await request('POST', '/api/v1/household', { session })
  if (![201, 409].includes(created.status)) throw new Error(`가구 만들기: ${created.status}`)
  if (!complexes) {
    // 이름 순서가 거래 수의 순서다(sql/seed.sql). 첫 사용자가 관심 단지를 넣기 전에 읽어야 모두 들어 있다
    const candidates = (await expectStatus(200, 'GET', '/api/v1/complexes', { session })).body.complexes
    const mine = (await expectStatus(200, 'GET', '/api/v1/household/interest-complexes', { session })).body.interestComplexes
    complexes = [...candidates, ...mine].sort((x, y) => (x.name < y.name ? -1 : 1)).map((complex) => complex.complexId)
    if (complexes.length <= interest) throw new Error('단지가 모자랍니다. perf.sh sql seed 를 먼저 실행하세요')
  }
  // 1 이상 length 미만에서 사용자마다 다른 단지를 고르게 고른다
  const others = Array.from({ length: interest - 1 }, (_, n) => 1 + ((index * 7919 + n * 104729) % (complexes.length - 1)))
  const chosen = [...new Set([0, ...others])].map((at) => complexes[at])
  for (const complexId of chosen) await expectStatus(204, 'PUT', `/api/v1/household/interest-complexes/${complexId}`, { session })
  const complexId = chosen.at(-1)
  const detail = (await expectStatus(200, 'GET', `/api/v1/complexes/${complexId}`, { session })).body
  // 84.97이 그 단지에서 거래가 가장 많은 면적이다
  const area = detail.areas.includes(84.97) ? 84.97 : detail.areas[0]
  const listingId = detail.listings[0]?.listingId
    ?? (await expectStatus(201, 'POST', '/api/v1/household/listings', { session, body: listingBody(complexId, area) })).body.listingId
  let photoIds = []
  if (index === 0 && photos > 0) {
    const logs = (await expectStatus(200, 'GET', `/api/v1/household/listings/${listingId}/visit-logs`, { session })).body.visitLogs
    const visitLogId = logs[0]?.visitLogId ?? (await createVisitLog(listingId, session))
    photoIds = logs[0]?.visitPhotoIds ?? []
    for (const file of files.slice(photoIds.length)) {
      photoIds.push(await uploadPhoto(visitLogId, session, readFileSync(`${STATE}/photos/${file}`)))
    }
  }
  rows[index] = [session, complexId, area.toFixed(2), listingId, photoIds.join(',')].join('\t')
}

const started = Date.now()
await prepare(0)
let next = 1
await Promise.all(Array.from({ length: parallel }, async () => {
  while (next < count) await prepare(next++)
}))
writeFileSync(`${STATE}/sessions.tsv`, `${rows.join('\n')}\n`, { mode: 0o600 })
console.log(`사용자 ${count}명, ${((Date.now() - started) / 1000).toFixed(1)}초, ${STATE}/sessions.tsv`)
process.exit(0)
