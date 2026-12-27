// 측정용 가짜 서버 셋: 메일(SMTP, 1026), 실거래 API와 S3 호환 저장소(9092). perf.sh up 이 띄운다.
// 받은 것은 메모리에만 두고 밖으로 보내지 않는다. 만드는 파일도 지우는 파일도 없다.
//
// 앱에 줄 값
//   실거래 API   --estate.collector.base-url=http://localhost:9092/trade
//   원본 버킷    --estate.collector.raw.endpoint=http://localhost:9092
//   사진 버킷    --estate.photos.endpoint=http://localhost:9092 (개선 후보 S7의 겹친 정리에서만)
// 조절(POST)
//   /admin/smtp?delay=밀리초                 메일 한 통의 접수를 늦춘다
//   /admin/trades?delay=밀리초               실거래 응답을 늦춘다
//   /admin/trades?stage=base|change&round=N  응답 내용. change는 base에서 등기 5건, 사라짐 1건, 신규 1건, 해제 1건이 바뀐 것
//   /admin/barrier?count=2                   같은 범위의 원본 저장이 이 수만큼 모일 때까지 붙잡는다(최대 5초).
//                                            두 서버의 반영이 같은 순간에 시작하게 한다. 버킷의 목록도 같은 방법으로 붙잡는다(사진 정리)
//                                            수집 잠금이 있으면 한 서버만 저장하므로 저장마다 5초를 기다리기만 하고 겹침을 만들지 못한다. 겹침을 볼 때는 /admin/trades?delay=300을 쓴다
//   /admin/orphans?count=50                  사진 버킷에 이틀 전에 올린 것으로 된 파일을 넣는다
//   /admin/reset                             메일과 요청 기록을 비운다
// 조회(GET) /admin/stats                      메일 수, 같은 메일이 두 번 온 수, 실거래 호출, 원본 덮어쓰기, 삭제 요청
import { createServer } from 'node:http'
import { createServer as createTcpServer } from 'node:net'

const settings = { smtpDelay: 0, tradeDelay: 0, stage: 'base', round: 1, barrier: 1 }
let mails = []
let calls = []
let overwritten = []
let deletes = []
const objects = new Map()
const waiting = new Map()
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

// ---- SMTP: 접수만 하는 가장 작은 서버. 인증과 TLS는 없다(앱의 e2e 프로필과 같음)
createTcpServer((socket) => {
  let buffer = ''
  let data = null
  let to = ''
  const reply = (line) => socket.writable && socket.write(`${line}\r\n`)
  socket.setEncoding('latin1')
  socket.on('error', () => {})
  reply('220 perf')
  socket.on('data', (chunk) => {
    buffer += chunk
    let end
    while ((end = buffer.indexOf('\r\n')) >= 0) {
      const line = buffer.slice(0, end)
      buffer = buffer.slice(end + 2)
      if (data !== null) {
        if (line !== '.') {
          data.push(line)
          continue
        }
        // 같은 알림이 두 번 갔는지는 받는 사람과 본문으로 본다. 본문의 링크와 금액이 알림마다 다르다
        const body = data.slice(data.indexOf('') + 1).join('\n')
        const mail = { at: Date.now(), key: `${to}\n${data.find((l) => l.startsWith('Subject:'))}\n${body}` }
        data = null
        setTimeout(() => {
          mails.push(mail)
          reply('250 ok')
        }, settings.smtpDelay)
        continue
      }
      const verb = line.slice(0, 4).toUpperCase()
      if (verb === 'DATA') {
        data = []
        reply('354 go')
      } else if (verb === 'QUIT') {
        reply('221 bye')
        socket.end()
      } else {
        if (verb === 'RCPT') to = line
        reply('250 ok')
      }
    }
  })
}).listen(1026, '127.0.0.1')

// ---- 실거래 API
const tag = (name, value) => `<${name}>${value}</${name}>`

function trade(region, ym, day, extra = {}) {
  const fields = {
    aptSeq: `${region}-1`, aptNm: '예시마을 1단지', sggCd: region, umdNm: '예시동', jibun: '1-1',
    dealYear: ym.slice(0, 4), dealMonth: Number(ym.slice(4)), dealDay: day, floor: day,
    excluUseAr: '84.97', dealAmount: '90,000', ...extra,
  }
  return tag('item', Object.entries(fields).map(([name, value]) => tag(name, value)).join(''))
}

function trades(region, ym) {
  const seoul = new Date(Date.now() + 9 * 3_600_000)
  const back = (seoul.getUTCFullYear() - ym.slice(0, 4)) * 12 + seoul.getUTCMonth() + 1 - ym.slice(4)
  if (back < 0 || back > 5) return []
  const days = [1, 2, 3, 4, 5]
  const base = days.map((day) => trade(region, ym, day))
  if (settings.stage === 'base') return base
  if (back === 1) return days.map((day) => trade(region, ym, day, { rgstDate: `${ym.slice(2, 4)}.${ym.slice(4)}.28` }))
  if (back === 2) return base.slice(1)
  // 라운드마다 다른 층이라 매번 새 행이 된다
  if (back === 3) return [...base, trade(region, ym, 6, { floor: 100 + settings.round })]
  if (back === 4) return [...base, trade(region, ym, 6, { floor: 100 + settings.round, cdealType: 'O', cdealDay: `${ym.slice(2, 4)}.${ym.slice(4)}.28` })]
  return base
}

// ---- S3
async function readBody(incoming) {
  const chunks = []
  for await (const chunk of incoming) chunks.push(chunk)
  const body = Buffer.concat(chunks)
  if (!String(incoming.headers['x-amz-content-sha256']).startsWith('STREAMING-')) return body
  // SDK가 서명을 끼워 나눠 보낸 본문(aws-chunked)에서 내용만 모은다: 크기(16진수);서명 CRLF 내용 CRLF
  const parts = []
  for (let at = 0; ; ) {
    const end = body.indexOf('\r\n', at)
    const size = parseInt(body.toString('latin1', at, end), 16)
    if (end < 0 || !(size > 0)) return Buffer.concat(parts)
    parts.push(body.subarray(end + 2, end + 2 + size))
    at = end + 2 + size + 2
  }
}

// 두 번째가 오면 함께 보낸다. 오지 않으면 5초 뒤 혼자 간다
async function holdForPeer(key) {
  if (settings.barrier < 2) return
  const peers = waiting.get(key) ?? []
  waiting.set(key, peers)
  await new Promise((resolve) => {
    peers.push(resolve)
    if (peers.length >= settings.barrier) {
      waiting.delete(key)
      peers.forEach((go) => go())
    } else {
      setTimeout(() => {
        if (waiting.get(key) === peers) waiting.delete(key)
        resolve()
      }, 5000)
    }
  })
}

const XML = { 'Content-Type': 'application/xml;charset=UTF-8' }

async function s3(incoming, outgoing, url) {
  const [bucket, ...rest] = decodeURIComponent(url.pathname).slice(1).split('/')
  const key = rest.join('/')
  const body = await readBody(incoming)
  if (incoming.method === 'PUT') {
    if (objects.has(`${bucket}/${key}`)) overwritten.push(key)
    objects.set(`${bucket}/${key}`, { body, at: new Date() })
    if (key.endsWith('.xml.gz')) await holdForPeer(key.split('/').pop())
    outgoing.writeHead(200, { ETag: '"0"' }).end()
  } else if (incoming.method === 'POST' && url.searchParams.has('delete')) {
    const keys = [...body.toString().matchAll(/<Key>([^<]*)<\/Key>/g)].map((match) => match[1])
    const found = keys.filter((name) => objects.delete(`${bucket}/${name}`)).length
    deletes.push({ at: new Date().toISOString(), requested: keys.length, found })
    outgoing.writeHead(200, XML).end('<DeleteResult/>')
  } else if (incoming.method === 'GET' && key === '') {
    const contents = [...objects].filter(([name]) => name.startsWith(`${bucket}/`)).map(([name, { body, at }]) =>
      tag('Contents', tag('Key', name.slice(bucket.length + 1)) + tag('LastModified', at.toISOString()) + tag('Size', body.length)))
    // 두 서버의 정리가 같은 목록을 보게 붙잡는다. 놓치면 늦은 쪽은 이미 빈 목록을 받아 겹치지 않는다
    await holdForPeer(`list ${bucket}`)
    outgoing.writeHead(200, XML).end(tag('ListBucketResult', tag('IsTruncated', false) + contents.join('')))
  } else if (incoming.method === 'GET' && objects.has(`${bucket}/${key}`)) {
    outgoing.writeHead(200, { ETag: '"0"' }).end(objects.get(`${bucket}/${key}`).body)
  } else {
    outgoing.writeHead(404, XML).end(tag('Error', tag('Code', 'NoSuchKey')))
  }
}

function stats() {
  const keys = new Set(mails.map((mail) => mail.key))
  return {
    settings,
    mails: mails.length,
    duplicateMails: mails.length - keys.size,
    firstMail: mails.length ? new Date(mails[0].at).toISOString() : null,
    lastMail: mails.length ? new Date(mails.at(-1).at).toISOString() : null,
    tradeCalls: calls.length,
    firstTradeCall: calls[0] ?? null,
    overwrittenRawFiles: overwritten.length,
    deletes,
  }
}

function admin(url) {
  const number = (name) => {
    const value = Number(url.searchParams.get(name))
    if (!Number.isInteger(value) || value < 0) throw new Error(`${name}이 0 이상의 정수가 아닙니다`)
    return value
  }
  const action = url.pathname.slice('/admin/'.length)
  if (action === 'smtp') settings.smtpDelay = number('delay')
  else if (action === 'barrier') settings.barrier = number('count')
  else if (action === 'trades') {
    if (url.searchParams.has('delay')) settings.tradeDelay = number('delay')
    if (url.searchParams.has('stage')) settings.stage = url.searchParams.get('stage')
    if (url.searchParams.has('round')) settings.round = number('round')
  } else if (action === 'orphans') {
    const at = new Date(Date.now() - 48 * 3_600_000)
    for (let i = number('count'); i > 0; i--) objects.set(`estate-photos-e2e/1/orphan-${i}`, { body: Buffer.alloc(1), at })
  } else if (action === 'reset') {
    mails = []
    calls = []
    overwritten = []
    deletes = []
  } else if (action !== 'stats') throw new Error('모르는 조절입니다')
}

createServer(async (incoming, outgoing) => {
  const url = new URL(incoming.url, 'http://localhost')
  try {
    if (url.pathname.startsWith('/admin/')) {
      admin(url)
      outgoing.writeHead(200, { 'Content-Type': 'application/json' }).end(`${JSON.stringify(stats(), null, 1)}\n`)
    } else if (url.pathname === '/trade') {
      calls.push(new Date().toISOString())
      await sleep(settings.tradeDelay)
      const items = trades(url.searchParams.get('LAWD_CD'), url.searchParams.get('DEAL_YMD'))
      outgoing.writeHead(200, XML).end(tag('response', tag('header', tag('resultCode', '000') + tag('resultMsg', 'OK'))
        + tag('body', tag('items', items.join('')) + tag('numOfRows', 1000) + tag('pageNo', 1) + tag('totalCount', items.length))))
    } else await s3(incoming, outgoing, url)
  } catch (error) {
    outgoing.writeHead(400).end(`${error.message}\n`)
  }
}).listen(9092, '127.0.0.1')
