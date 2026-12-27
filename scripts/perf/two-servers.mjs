// 서버 두 대에서 요청마다 서버를 정해 보내는 확인. perf.sh up 2 와 perf.sh sql seed 뒤에 실행한다.
//   node scripts/perf/two-servers.mjs same            키가 같은 두 대. 기대와 다르면 종료 코드 1
//   node scripts/perf/two-servers.mjs split           --split-keys로 띄운 두 대. 어디까지 실패하는지 적기만 한다
//   node scripts/perf/two-servers.mjs limit --per 5   앱에 --estate.geocoder.daily-limit-per-user=5 를 주고 띄운 두 대(개선 후보의 S6)
//   same에 --wait-reauth를 주면 5분 10초를 기다려, 재인증하기 전의 탈퇴가 막히는 것까지 본다
// 만드는 것: 사용자 two-*, 가구, 매물, 임장 기록, 사진 한 장(build/perf/photos의 첫 jpg. same을 실행하기 전에 Photos.java로 만든다). 탈퇴 확인에 쓴 사용자는 삭제된다.
// 지우는 것: 그 밖에는 없음(perf.sh db-create로 처음부터 다시 만든다)
import { randomUUID } from 'node:crypto'
import { readdirSync, readFileSync } from 'node:fs'
import { parseArgs } from 'node:util'
import { createVisitLog, expectStatus, listingBody, login, loginOrThrow, request, STATE, uploadPhoto } from './lib.mjs'

const { values, positionals } = parseArgs({
  allowPositionals: true,
  options: { per: { type: 'string', default: '5' }, 'wait-reauth': { type: 'boolean', default: false } },
})
let failed = 0
function check(name, expected, actual) {
  const ok = JSON.stringify(expected) === JSON.stringify(actual)
  if (!ok) failed++
  console.log(`${ok ? '통과' : '실패'}\t${name}\t기대 ${JSON.stringify(expected)}\t실제 ${JSON.stringify(actual)}`)
}
const note = (name, actual) => console.log(`관찰\t${name}\t${JSON.stringify(actual)}`)
const id = (name) => `two-${name}-${randomUUID().slice(0, 8)}`
const status = async (method, path, options) => (await request(method, path, options)).status
const me = (session, server) => status('GET', '/api/v1/me', { session, server })
const rename = (session, server, displayName) =>
  request('PATCH', '/api/v1/me', { session, server, body: JSON.stringify({ displayName }) })

async function same() {
  const user = id('user')
  const first = await login(user, { start: 'a', callback: 'b' })
  check('로그인 시작은 A, 콜백은 B', { location: '/', servers: ['a', 'b'] }, { location: first.location, servers: first.servers })
  const session = first.session
  check('B가 만든 세션을 두 서버가 알아본다', [200, 200], [await me(session, 'a'), await me(session, 'b')])

  await rename(session, 'a', '가가가')
  check('A에서 고친 표시 이름을 B가 읽는다', '가가가', (await request('GET', '/api/v1/me', { session, server: 'b' })).body.displayName)
  const renamed = await Promise.all(Array.from({ length: 40 }, (_, n) => rename(session, 'ab'[n % 2], `이름${n}`)))
  check('두 서버에서 겹친 표시 이름 수정 40건', [200], [...new Set(renamed.map((response) => response.status))])
  const [nameA, nameB] = [(await request('GET', '/api/v1/me', { session, server: 'a' })).body.displayName,
    (await request('GET', '/api/v1/me', { session, server: 'b' })).body.displayName]
  check('겹친 뒤 두 서버의 이름이 같다', nameA, nameB)

  const newcomer = id('race')
  const race = await Promise.all([login(newcomer, { start: 'a', callback: 'a' }), login(newcomer, { start: 'b', callback: 'b' })])
  check('같은 사람의 첫 로그인이 두 서버에서 겹쳐도 둘 다 성공', ['/', '/'], race.map((result) => result.location))

  if (values['wait-reauth']) {
    await new Promise((resolve) => setTimeout(resolve, 310_000))
    check('마지막 인증이 5분을 넘으면 B가 탈퇴를 막는다', 401, await status('DELETE', '/api/v1/me', { session, server: 'b' }))
  }
  const again = await login(user, { start: 'a', callback: 'b', reauth: session })
  check('재인증 시작은 A, 콜백은 B', '/', again.location)
  check('재인증 뒤 옛 세션은 두 서버에서 401, 새 세션은 200', [401, 401, 200, 200],
    [await me(session, 'a'), await me(session, 'b'), await me(again.session, 'a'), await me(again.session, 'b')])
  const phone = await loginOrThrow(user, { start: 'b', callback: 'a' })
  check('재인증한 세션으로 A에서 탈퇴', 204, await status('DELETE', '/api/v1/me', { session: again.session, server: 'a' }))
  check('탈퇴 뒤 모든 세션이 두 서버에서 401', [401, 401, 401, 401],
    [await me(again.session, 'a'), await me(again.session, 'b'), await me(phone, 'a'), await me(phone, 'b')])

  const owner = await loginOrThrow(id('photo'), { start: 'b', callback: 'a' })
  await expectStatus(201, 'POST', '/api/v1/household', { session: owner, server: 'a' })
  const complexId = (await expectStatus(200, 'GET', '/api/v1/complexes', { session: owner, server: 'b' })).body.complexes[0].complexId
  const listing = await expectStatus(201, 'POST', '/api/v1/household/listings', { session: owner, server: 'a', body: listingBody(complexId, 84.97) })
  const path = `/api/v1/household/listings/${listing.body.listingId}`
  check('A가 암호화한 매물의 동을 B가 읽는다', '101', (await request('GET', path, { session: owner, server: 'b' })).body.dong)
  const file = readdirSync(`${STATE}/photos`).filter((name) => name.endsWith('.jpg')).sort()[0]
  const visitLogId = await createVisitLog(listing.body.listingId, owner, 'b')
  const photo = `/api/v1/household/visit-photos/${await uploadPhoto(visitLogId, owner, readFileSync(`${STATE}/photos/${file}`), 'a')}`
  const views = [await request('GET', photo, { session: owner, server: 'a' }), await request('GET', photo, { session: owner, server: 'b' })]
  check('A에 올린 사진을 두 서버가 같은 바이트로 준다', [200, 200, true], [...views.map((view) => view.status), views[0].raw.equals(views[1].raw)])
  const thumbnail = `${photo}/thumbnail`
  const small = [await request('GET', thumbnail, { session: owner, server: 'a' }), await request('GET', thumbnail, { session: owner, server: 'b' })]
  check('두 서버가 축소본을 같은 바이트로 주고 사진보다 작다', [200, 200, true, true],
    [...small.map((view) => view.status), small[0].raw.equals(small[1].raw), small[0].raw.length < views[0].raw.length])
  check('B에서 지우면 A의 사진과 두 서버의 축소본이 404', [204, 404, 404, 404],
    [await status('DELETE', photo, { session: owner, server: 'b' }), await status('GET', photo, { session: owner, server: 'a' }),
      await status('GET', thumbnail, { session: owner, server: 'a' }), await status('GET', thumbnail, { session: owner, server: 'b' })])
}

// 키가 다른 두 대에서 무엇이 실패하는지. 결과를 적기만 하고 판정하지 않는다
async function split() {
  note('새 사용자의 로그인 시작 A, 콜백 B', (await login(id('split'), { start: 'a', callback: 'b' })).location)
  // 앞 결과가 뒤에 섞이지 않게 항목마다 A에서 새 사용자를 만든다
  const onA = async () => {
    const user = id('split')
    return { user, session: await loginOrThrow(user, { start: 'a', callback: 'a' }) }
  }
  const { session } = await onA()
  note('A에서 만든 사용자의 내 정보: A, B', [await me(session, 'a'), await me(session, 'b')])
  note('A에서 만든 사용자가 B에서 다시 로그인', (await login((await onA()).user, { start: 'b', callback: 'b' })).location)
  for (const start of ['b', 'a']) {
    const { user, session: old } = await onA()
    note(`A에서 만든 사용자의 재인증 시작 ${start.toUpperCase()}, 콜백 B`, (await login(user, { start, callback: 'b', reauth: old })).location)
  }
  const owner = await loginOrThrow(id('split-owner'), { start: 'a', callback: 'a' })
  await expectStatus(201, 'POST', '/api/v1/household', { session: owner, server: 'a' })
  const complexId = (await expectStatus(200, 'GET', '/api/v1/complexes', { session: owner, server: 'a' })).body.complexes[0].complexId
  const listing = await expectStatus(201, 'POST', '/api/v1/household/listings', { session: owner, server: 'a', body: listingBody(complexId, 84.97) })
  const path = `/api/v1/household/listings/${listing.body.listingId}`
  note('A에서 등록한 매물 상세: A, B', [await status('GET', path, { session: owner, server: 'a' }), await status('GET', path, { session: owner, server: 'b' })])
  note('구성원 목록(이메일 복호화): A, B', [await status('GET', '/api/v1/household', { session: owner, server: 'a' }),
    await status('GET', '/api/v1/household', { session: owner, server: 'b' })])
}

async function limit() {
  const per = Number(values.per)
  const session = await loginOrThrow(id('limit'), { start: 'a', callback: 'a' })
  await expectStatus(201, 'POST', '/api/v1/household', { session, server: 'a' })
  const found = { a: 0, b: 0 }
  for (let n = 0; n < per * 4; n++) {
    const server = 'ab'[n % 2]
    const response = await expectStatus(200, 'POST', '/api/v1/household/listings/location', { session, server, body: JSON.stringify({ address: '예시로 1' }) })
    if (response.body.result === 'FOUND') found[server]++
    else if (response.body.result !== 'LIMIT_EXCEEDED') throw new Error(`예상하지 않은 결과: ${response.body.result}`)
  }
  note(`상한 ${per}회일 때 찾은 횟수(합이 ${per}면 함께 세고, ${per * 2}면 서버마다 센다)`, { ...found, total: found.a + found.b })
}

const run = { same, split, limit }[positionals[0]]
if (!run) throw new Error('same, split, limit 가운데 하나를 주세요')
await run()
process.exit(failed === 0 ? 0 : 1)
